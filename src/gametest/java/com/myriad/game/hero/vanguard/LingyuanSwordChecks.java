package com.myriad.game.hero.vanguard;

import com.myriad.game.lane.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVfxMaterials;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.character.skills.lingyuan.SwordResonanceSkill;
import com.myriad.character.skills.lingyuan.SwordVfxGeometry;
import com.myriad.character.skills.lingyuan.ThousandSwordsSkill;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Comprehensive server GameTest for Lingyuan's Issue #152 Embedded Flying Swords rework across all 8 skills. */
public final class LingyuanSwordChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINISH_TICK = 165;

    private final Map<ServerPlayer, List<String>> sounds = new LinkedHashMap<>();
    private record Cue(String path, Vec3 pos, long tick) {}
    private final List<Cue> heard = new ArrayList<>();
    private long heard(String path, Vec3 point) {
        return heard.stream().filter(c -> c.path().equals(path) && c.pos().distanceTo(point)<1.5).count();
    }
    private final List<Vec3> landingsHeard = new ArrayList<>();
    private final java.util.function.Consumer<com.myriad.game.GameTestSounds.PlayedSound> landingListener = e -> {
        if (e.getSound()!=null) heard.add(new Cue(e.getSound().value().location().getPath(),
                e.getPosition(), e.getLevel().getGameTime()));
        if (e.getSound()!=null && e.getSound().value().location().getPath().equals("block.anvil.land"))
            landingsHeard.add(e.getPosition());
    };
    private final Map<AbilityVfxPayload,Integer> hitTargets = new LinkedHashMap<>();
    private final List<AbilityVfxPayload> effects = new ArrayList<>();
    private List<AbilityVfxPayload> effects(ServerPlayer owner, int variant, int kind) {
        return effects.stream().filter(v -> v.owner()==owner.getId() && v.variant()==variant && v.kind()==kind).toList();
    }

    private boolean ended(ServerPlayer owner, AbilityVfxPayload effect) {
        var lifetime = new com.myriad.character.ability.AbilityVisualLifetime();
        for (var end : effects(owner,effect.variant(),AbilityVfxGeometry.CANCEL)) {
            if (end.angle()==2) lifetime.end(end, owner.level().getGameTime());
        }
        return lifetime.finished(effect, owner.level().getGameTime());
    }

    private final List<AbilityVfxPayload> markers = new ArrayList<>();
    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private int arenaIndex;
    private boolean done;

    private LingyuanSwordChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void run(GameTestHelper h) {
        LingyuanModelChecks.verify(h);
        new LingyuanSwordChecks(h).start();
    }

    private static double bladeZ(AbilityVfxPayload v,float age,boolean reduced) {
        return AbilityVfxGeometry.build(v,age,reduced).stream()
                .filter(q->q.material()==AbilityVfxMaterials.LINGYUAN_PIXEL_MODEL)
                .mapToDouble(q->q.a().z).min().orElseThrow();
    }

    private static double bladeWidth(AbilityVfxPayload effect, float age) {
        var xs = AbilityVfxGeometry.build(effect, age, true).stream()
                .filter(q -> q.material() == AbilityVfxMaterials.LINGYUAN_PIXEL_MODEL)
                .mapToDouble(q -> q.a().x).summaryStatistics();
        return xs.getMax() - xs.getMin();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);

        try {
            h.assertTrue(com.myriad.character.skills.lingyuan.SwordVisuals.ticks(3, 6).equals("|||···")
                    && com.myriad.character.skills.lingyuan.SwordVisuals.ticks(7, 8).equals("|||||||·"),
                    "One short HUD tick per active sword, including temporary capacity");
            var heavy = new AbilityVfxPayload(1, -1, 5, 1, AbilityVfxGeometry.ARC,
                    Vec3.ZERO, new Vec3(0,0,1), 6, 110, 8, 0, false);
            h.assertTrue(bladeWidth(heavy, 0) > bladeWidth(heavy, 4) + 1,
                    "Empowered blades converge visibly even at reduced detail");
            // 1. Embedded Swords lifecycle: 6 FIFO cap, 160 real-tick expiry under ActionTime 0.5x, clear/switch/death cleanup.
            Vec3 lifeOrigin = arena();
            ServerPlayer lifeActor = hero(lifeOrigin, "lingyuan", Faction.GUARDIAN, true);
            List<Integer> spawnedIds = new ArrayList<>();
            for (int i = 0; i < 7; i++) {
                var s = EmbeddedSwords.embedAt(lifeActor, lifeOrigin.add(i - 3, 0, 3));
                h.assertTrue(s != null, "Sword spawn " + i + " succeeds");
                spawnedIds.add(s.id());
            }
            var activeIds = EmbeddedSwords.active(lifeActor).stream().map(EmbeddedSwords.Sword::id).toList();
            h.assertTrue(activeIds.equals(spawnedIds.subList(1, 7))
                    && PlayerDataProvider.get(lifeActor).getFlyingSwords() == 6,
                    "Embedded sword cap is 6 FIFO with synced flyingSwords counter: " + activeIds);
            ActionTime.apply(lifeActor.getUUID(), lifeActor.getUUID(), "lingyuan_sword_realtime", 0.5,
                    h.getLevel().getGameTime() + 200);

            Vec3 cleanOrigin = arena();
            ServerPlayer observer = hero(cleanOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ally = hero(cleanOrigin.add(1,0,0), "lingyuan", Faction.GUARDIAN, false);
            Vec3 step = cleanOrigin.add(0,0,3);
            buildWall(cleanOrigin, 0, 0, 3, 3, 0, 0);
            var first = EmbeddedSwords.embedAt(observer, step);
            var second = EmbeddedSwords.embedAt(ally, step);
            h.assertTrue(first.pos().equals(second.pos()) && !first.owner().equals(second.owner())
                    && Math.abs(first.pos().y-step.y-1.05)<.001
                    && markers.stream().anyMatch(v -> v.owner()==observer.getId() && v.instance()==first.id())
                    && markers.stream().anyMatch(v -> v.owner()==ally.getId() && v.instance()==second.id()),
                    "Two visible owners share the exact raised root but receive independent hilt markers");
            var a = markers.stream().filter(v -> v.instance()==first.id()).findFirst().orElseThrow();
            var b = markers.stream().filter(v -> v.instance()==second.id()).findFirst().orElseThrow();
            h.assertTrue(a.from().equals(first.pos()) && a.to().equals(first.pos()),
                    "A planted marker carries its exact root without a raised generic seal");
            var nearBlade = AbilityVfxGeometry.build(a, 0, false);
            var farBlade = AbilityVfxGeometry.build(a, 3, true);
            for (var mesh : List.of(nearBlade, farBlade)) {
                double root = mesh.stream().filter(q -> q.material()==AbilityVfxMaterials.LINGYUAN_PIXEL_MODEL)
                        .flatMap(q -> java.util.stream.Stream.of(q.a(),q.b(),q.c(),q.d()))
                        .mapToDouble(v -> v.y).min().orElseThrow();
                near(root, first.pos().y, .001, "Blade stays planted from spawn through low-detail renewal");
            }
            h.assertTrue(nearBlade.size()>farBlade.size() && !farBlade.equals(AbilityVfxGeometry.build(b, 3, true)),
                    "Far view sheds detail but preserves owner colors");
            var placed = SwordVfxGeometry.placeHilt(b, List.of(a));
            var eye = a.from().add(0,1.62,.06);
            float midway= SwordVfxGeometry.markerOpacity(a, eye.add(.46,0,0));
            h.assertTrue(SwordVfxGeometry.markerOpacity(a,eye)==0 && midway>0 && midway<1
                    && SwordVfxGeometry.markerOpacity(placed,placed.from().add(0,1.85,0))==0
                    && SwordVfxGeometry.markerOpacity(a,eye.add(0,0,2))==1,
                    "Lens overlap fades before the hilt can fill the screen, other viewers keep it");
            var shifted = AbilityVfxGeometry.build(placed, 3, true);
            h.assertTrue(shifted.stream().filter(q -> q.material()==AbilityVfxMaterials.LINGYUAN_PIXEL_MODEL).toList()
                    .equals(farBlade.stream().filter(q -> q.material()==AbilityVfxMaterials.LINGYUAN_PIXEL_MODEL).toList())
                    && shifted.stream().mapToDouble(q -> q.a().y).max().orElseThrow()
                    > farBlade.stream().mapToDouble(q -> q.a().y).max().orElseThrow()+.15
                    && SwordVfxGeometry.placeHilt(b, List.of(a,placed)).equals(placed),
                    "Renewed overlapping markers keep their lane above identical blade geometry");
            var token = EmbeddedSwords.beginDomainCap(ally);
            for (int i=0; i<7; i++) EmbeddedSwords.embedAt(ally, step);
            EmbeddedSwords.endDomainCap(ally, token);
            h.assertTrue(EmbeddedSwords.count(ally)==6 && !EmbeddedSwords.active(ally).contains(second)
                    && EmbeddedSwords.active(observer).equals(List.of(first)), "Capacity rollback only evicts the owner's oldest swords");
            h.assertTrue(markers.stream().anyMatch(v -> v.owner()==ally.getId() && v.instance()==second.id()
                    && AbilityVfxGeometry.build(v,0,false).isEmpty()),
                    "Capacity rollback immediately retires the displaced marker");
            var tombstone = markers.stream().filter(v->v.instance()==second.id() && v.radius()==0).findFirst().orElseThrow();
            var visibleMarkers = new ArrayList<>(List.of(a,placed));
            h.assertTrue(SwordVfxGeometry.mergeMarker(tombstone,visibleMarkers,v->v,v->{})==null
                    && visibleMarkers.equals(List.of(a)),"Retirement discards just one marker with no replacement");
            buildWall(cleanOrigin, 2, 2, 4, 4, 0, 1);
            var impacts = new ArrayList<com.myriad.game.GameTestSounds.PlayedSound>();
            java.util.function.Consumer<com.myriad.game.GameTestSounds.PlayedSound> listener = impacts::add;
            com.myriad.game.GameTestSounds.addListener(listener);
            try {
                var wall = EmbeddedSwords.embed(observer, cleanOrigin.add(2,0,5), cleanOrigin.add(2,0,3));
                near(wall.pos().z-cleanOrigin.z, 3.1, .001, "Wall clips insertion before stone");
                h.assertTrue(impacts.stream().filter(e -> e.getSound()!=null
                        && e.getSound().value().location().getPath().equals("block.anvil.land")
                        && e.getPosition().distanceToSqr(wall.pos()) < .001).count()==1,
                        "One metallic strike at the resolved wall landing");
            } finally {
                com.myriad.game.GameTestSounds.removeListener(listener);
            }
            var far = EmbeddedSwords.embed(observer, cleanOrigin.add(-2,0,8), cleanOrigin.add(-2,0,6));
            near(far.pos().z-cleanOrigin.z, 8, .001, "Unblocked long insertion retains the requested endpoint");
            EmbeddedSwords.clear(observer);
            h.assertTrue(markers.stream().anyMatch(v->v.instance()==first.id() && v.radius()==0),
                    "Direct sword cleanup retires visible markers without a runtime reset");
            ServerPlayer clearActor = hero(cleanOrigin, "lingyuan", Faction.GUARDIAN, false);
            EmbeddedSwords.embedAt(clearActor, cleanOrigin.add(0, 0, 2));
            EmbeddedSwords.embedAt(clearActor, cleanOrigin.add(0, 0, 4));
            AbilityRuntime.clear(clearActor);
            h.assertTrue(EmbeddedSwords.count(clearActor) == 0
                    && PlayerDataProvider.get(clearActor).getFlyingSwords() == 0
                    && PlayerDataProvider.get(clearActor).getSwordQi() == 0,
                    "AbilityRuntime.clear removes all embedded swords and resets counters");

            ServerPlayer switchActor = hero(cleanOrigin.add(4, 0, 0), "lingyuan", Faction.GUARDIAN, false);
            EmbeddedSwords.embedAt(switchActor, cleanOrigin.add(4, 0, 2));
            PlayerDataProvider.get(switchActor).setCharacterId("sulan");
            AbilityRuntime.tick(switchActor);
            h.assertTrue(EmbeddedSwords.count(switchActor) == 0
                    && PlayerDataProvider.get(switchActor).getFlyingSwords() == 0,
                    "Switching role removes all embedded swords");

            ServerPlayer deadActor = hero(cleanOrigin.add(-4, 0, 0), "lingyuan", Faction.GUARDIAN, false);
            EmbeddedSwords.embedAt(deadActor, cleanOrigin.add(-4, 0, 2));
            deadActor.setHealth(0);
            AbilityRuntime.tick(deadActor);
            h.assertTrue(EmbeddedSwords.count(deadActor) == 0
                    && PlayerDataProvider.get(deadActor).getFlyingSwords() == 0,
                    "Death removes all embedded swords");

            // 2. P-A (g2_lingyuan_pa): 3rd valid basic fires 8b piercing sword wave (43.6) + embeds 1 sword ~2b behind primary.
            Vec3 paOrigin = arena();
            ServerPlayer paActor = hero(paOrigin, "lingyuan", Faction.GUARDIAN, false);
            ServerPlayer paPrimary = hero(paOrigin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer paBehind = hero(paOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(paActor, 0);

            // 3. P-B (g2_lingyuan_pb): +3%/sword move speed (cap 6=+18%), >=3 recall -> primed 6b arc (54) + shield (64) + W -40t CD.
            Vec3 pbOrigin = arena();
            ServerPlayer pbActor = hero(pbOrigin, "lingyuan", Faction.GUARDIAN, false);
            ServerPlayer pbPrimary = hero(pbOrigin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer pbSide = hero(pbOrigin.add(2.0, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer pbCtrlActor = hero(pbOrigin.add(-5, 0, 0), "lingyuan", Faction.GUARDIAN, false);
            ServerPlayer pbCtrlEnemy = hero(pbOrigin.add(-5, 0, 2), "shuo", Faction.DESTRUCTION, true);
            learn(pbActor, 1, 3);
            ServerPlayer expire = hero(pbOrigin.add(-7, 0, -2), "lingyuan", Faction.GUARDIAN, false);
            learn(expire, 1);
            SwordResonanceSkill.onMassRecall(expire, 2);
            h.assertTrue(PlayerDataProvider.get(expire).getBuff(SwordResonanceSkill.READY_BUFF) == 0,
                    "Two blades cannot prime the next hit");
            SwordResonanceSkill.onMassRecall(expire, 3);
            for (int i = 0; i < 6; i++) {
                EmbeddedSwords.embedAt(pbActor, pbOrigin.add(i - 2.5, 0, -3));
            }
            AbilityRuntime.tick(pbActor);
            near(speedRatio(pbActor), 1.18, 0.01, "P-B grants +3% move speed per embedded sword (6 -> +18%)");
            int[] pbWBefore = {0};

            // 4. Q (g2_lingyuan_n1): embeds at start + ~2b behind first enemy hero hit (max 2); empty dash embeds 1.
            Vec3 qHeroOrigin = arena();
            ServerPlayer qHeroActor = hero(qHeroOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer qHeroTarget = hero(qHeroOrigin.add(0, 0, 4), "shuo", Faction.DESTRUCTION, true);
            var nextHero = hero(qHeroOrigin.add(0,0,6.5), "shuo", Faction.DESTRUCTION, true);
            learn(qHeroActor, 2);
            var wallOrigin = qHeroOrigin.add(6,0,0);
            var qWall = hero(wallOrigin, "lingyuan", Faction.GUARDIAN, true);
            buildWall(wallOrigin,0,0,4,4,0,2);
            var rooted = hero(qHeroOrigin.add(-5,0,0), "lingyuan", Faction.GUARDIAN, true);
            learn(qWall,2);
            learn(rooted,2);

            Vec3 qEmptyOrigin = arena();
            ServerPlayer qEmptyActor = hero(qEmptyOrigin, "lingyuan", Faction.GUARDIAN, false);
            learn(qEmptyActor, 2);

            // 5. W (g2_lingyuan_n2): 0-sword block; 3-sword recall (55% repeat, 1.2s root, Q -30% CD, +20%/sword shield, 15% DR);
            //    W->Q live redirect; solid wall & enemy Wind Wall stop.
            Vec3 wZeroOrigin = arena();
            ServerPlayer wZeroActor = hero(wZeroOrigin, "lingyuan", Faction.GUARDIAN, false);
            learn(wZeroActor, 3);

            Vec3 wLockOrigin = arena();
            ServerPlayer wLockActor = hero(wLockOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer wLockEnemy = hero(wLockOrigin.add(0, 0, 4), "shuo", Faction.DESTRUCTION, true);
            learn(wLockActor, 2, 3);
            EmbeddedSwords.embedAt(wLockActor, wLockOrigin.add(0, 0, 8));
            EmbeddedSwords.embedAt(wLockActor, wLockOrigin.add(0, 0, 9));
            EmbeddedSwords.embedAt(wLockActor, wLockOrigin.add(0, 0, 10));

            Vec3 wRedirOrigin = arena();
            ServerPlayer wRedirActor = hero(wRedirOrigin, "lingyuan", Faction.GUARDIAN, true);
            // Enemy at (1.4, 0, 1.8): missed by straight W (x=0, dist 1.4 > 1.15) AND Q dash (z=0, dist 1.8 > 1.5),
            // hit cleanly by live-tracking W->Q curved recall from (0,0,16) when Q starts at tick 4!
            ServerPlayer wRedirEnemy = hero(wRedirOrigin.add(1.4, 0, 1.8), "shuo", Faction.DESTRUCTION, true);
            learn(wRedirActor, 2, 3);
            EmbeddedSwords.embedAt(wRedirActor, wRedirOrigin.add(0, 0, 16));

            Vec3 wWallOrigin = arena();
            ServerPlayer wWallActor = hero(wWallOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer wWallEnemy = hero(wWallOrigin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
            buildWall(wWallOrigin, -2, 2, 4, 4, 0, 2);
            learn(wWallActor, 3);
            EmbeddedSwords.embedAt(wWallActor, wWallOrigin.add(0, 0, 8));

            Vec3 wWindOrigin = arena();
            ServerPlayer wWindActor = hero(wWindOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer wWindEnemy = hero(wWindOrigin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer wWindSulan = hero(wWindOrigin.add(0, 0, 4), "sulan", Faction.DESTRUCTION, false);
            wWindSulan.setYRot(180);
            PlayerDataProvider.get(wWindSulan).setSkillLevel("g1_sulan_ma", 1);
            SkillSystem.cast(wWindSulan, CharacterType.SLOT_E);
            learn(wWindActor, 3);
            EmbeddedSwords.embedAt(wWindActor, wWindOrigin.add(0, 0, 8));

            // 6. E-A (g2_lingyuan_ma): 3 piercing swords behind hero + enemy Wind Wall destroys without embedding.
            Vec3 eaHeroOrigin = arena();
            ServerPlayer eaHeroActor = hero(eaHeroOrigin, "lingyuan", Faction.GUARDIAN, false);
            ServerPlayer eaHeroEnemy = hero(eaHeroOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(eaHeroActor, 4);
            Vec3 pivot = eaHeroOrigin.add(4,0,-3);
            var turn = hero(pivot, "lingyuan", Faction.GUARDIAN, true);
            learn(turn,4);
            turn.setYRot(90);
            var pierced = hero(pivot.add(-4,0,0), "shuo", Faction.DESTRUCTION, true);
            buildWall(pivot,4,4,0,0,0,2);

            Vec3 eaWindOrigin = arena();
            ServerPlayer eaWindActor = hero(eaWindOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer eaWindSulan = hero(eaWindOrigin.add(0, 0, 4), "sulan", Faction.DESTRUCTION, false);
            eaWindSulan.setYRot(180);
            PlayerDataProvider.get(eaWindSulan).setSkillLevel("g1_sulan_ma", 1);
            SkillSystem.cast(eaWindSulan, CharacterType.SLOT_E);
            learn(eaWindActor, 4);
            com.myriad.game.GameTestSounds.addListener(landingListener);

            // 7. E-B (g2_lingyuan_mb): 4 formation swords on 4b ring + full 4 pulses vs early stop when W pulls swords (<2 remain).
            Vec3 ebFullOrigin = arena();
            ServerPlayer ebFullActor = hero(ebFullOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ebFullEnemy = hero(ebFullOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ebFullActor, 5);

            Vec3 ebEarlyOrigin = arena();
            ServerPlayer ebEarlyActor = hero(ebEarlyOrigin, "lingyuan", Faction.GUARDIAN, true);
            // Place enemy at (2.2, 0, 6): inside 4b array centered at (0,0,6), outside W recall paths from cardinal ring points to (0,0,0)!
            ServerPlayer ebEarlyEnemy = hero(ebEarlyOrigin.add(2.2, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ebEarlyActor, 3, 5);
            var partial = hero(ebEarlyOrigin.add(7,0,0), "lingyuan", Faction.GUARDIAN, true);
            learn(partial,5);

            // 8. U-A (g2_lingyuan_ua): 4 outer swords + cap 8 (g2_lingyuan_ua_cap=8) + recast after 15t converges all <=16b + root + P-B.
            Vec3 uaOrigin = arena();
            ServerPlayer uaActor = hero(uaOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer uaEnemy = hero(uaOrigin.add(0, 0, 8), "shuo", Faction.DESTRUCTION, true);
            learn(uaActor, 1, 6);
            for (int i = 0; i < 4; i++) {
                EmbeddedSwords.embedAt(uaActor, uaOrigin.add((i - 1.5) * 1.5, 0, 12));
            }

            var autoActor=hero(arena(),"lingyuan",Faction.GUARDIAN,true);
            learn(autoActor,6);
            var autoRoots=new ArrayList<Vec3>();

            // 9. U-B (g2_lingyuan_ub): width 3.0 vs 4.5, 22-block edge, 2 vs 3 vs 6 vs 7(+60% cap),
            //    gather sword-count shifts, stun cue only when enhanced, locked aim, and staged interrupts.
            Vec3 ubZeroOrigin = arena();
            ServerPlayer ubZeroActor = hero(ubZeroOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubZeroCenter = hero(ubZeroOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer ubZeroWide = hero(ubZeroOrigin.add(1.95, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubZeroActor, 7);

            Vec3 ubTwoOrigin = arena();
            ServerPlayer ubTwoActor = hero(ubTwoOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubTwoCenter = hero(ubTwoOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer ubTwoWide = hero(ubTwoOrigin.add(1.95, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubTwoActor, 1, 7);
            EmbeddedSwords.embedAt(ubTwoActor, ubTwoOrigin.add(-1, 0, 4));
            EmbeddedSwords.embedAt(ubTwoActor, ubTwoOrigin.add(1, 0, 4));

            Vec3 ubThreeOrigin = arena();
            ServerPlayer ubThreeActor = hero(ubThreeOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubThreeCenter = hero(ubThreeOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer ubThreeWide = hero(ubThreeOrigin.add(1.95, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubThreeActor, 1, 7);
            for (int i = 0; i < 3; i++) {
                EmbeddedSwords.embedAt(ubThreeActor, ubThreeOrigin.add(i - 1, 0, 4));
            }

            Vec3 ubEnhOrigin = arena();
            ServerPlayer ubEnhActor = hero(ubEnhOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubEnhCenter = hero(ubEnhOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer ubEnhWide = hero(ubEnhOrigin.add(1.95, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubEnhActor, 1, 7);
            for (int i = 0; i < 6; i++) {
                EmbeddedSwords.embedAt(ubEnhActor, ubEnhOrigin.add(i - 2.5, 0, 4));
            }

            Vec3 ubCapOrigin = arena();
            ServerPlayer ubCapActor = hero(ubCapOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubCapCenter = hero(ubCapOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer ubCapWide = hero(ubCapOrigin.add(1.95, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubCapActor, 1, 7);
            EmbeddedSwords.beginDomainCap(ubCapActor);
            var ubEdgeOut = EmbeddedSwords.embedAt(ubCapActor, ubCapOrigin.add(0, 0, 22.1));
            var ubEdgeIn = EmbeddedSwords.embedAt(ubCapActor, ubCapOrigin.add(0, 0, 22.0));
            for (int i = 0; i < 6; i++) {
                EmbeddedSwords.embedAt(ubCapActor, ubCapOrigin.add(i - 2.5, 0, 4));
            }

            Vec3 ubShiftUpOrigin = arena();
            ServerPlayer ubShiftUpActor = hero(ubShiftUpOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubShiftUpWide = hero(ubShiftUpOrigin.add(1.95, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubShiftUpActor, 7);
            EmbeddedSwords.embedAt(ubShiftUpActor, ubShiftUpOrigin.add(-1, 0, 4));
            EmbeddedSwords.embedAt(ubShiftUpActor, ubShiftUpOrigin.add(1, 0, 4));

            Vec3 ubShiftDownOrigin = arena();
            ServerPlayer ubShiftDownActor = hero(ubShiftDownOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubShiftDownCenter = hero(ubShiftDownOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer ubShiftDownWide = hero(ubShiftDownOrigin.add(1.95, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubShiftDownActor, 7);
            EmbeddedSwords.embedAt(ubShiftDownActor, ubShiftDownOrigin.add(-1, 0, 4));
            EmbeddedSwords.embedAt(ubShiftDownActor, ubShiftDownOrigin.add(0, 0, 4));
            var ubDropSword = EmbeddedSwords.embedAt(ubShiftDownActor, ubShiftDownOrigin.add(1, 0, 4));

            Vec3 ubMissOrigin = arena();
            ServerPlayer ubMissActor = hero(ubMissOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubMissOutside = hero(ubMissOrigin.add(3.5, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubMissActor, 7);
            for (int i = 0; i < 3; i++) {
                EmbeddedSwords.embedAt(ubMissActor, ubMissOrigin.add(i - 1, 0, 4));
            }

            Vec3 ubIntOrigin = arena();
            ServerPlayer ubIntActor = hero(ubIntOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubIntEnemy = hero(ubIntOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubIntActor, 1, 7);
            for (int i = 0; i < 3; i++) {
                EmbeddedSwords.embedAt(ubIntActor, ubIntOrigin.add(i - 1, 0, 4));
            }

            Vec3 ubDispGatherOrigin = arena();
            ServerPlayer ubDispGatherActor = hero(ubDispGatherOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubDispGatherEnemy = hero(ubDispGatherOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubDispGatherActor, 1, 7);
            for (int i = 0; i < 3; i++) {
                EmbeddedSwords.embedAt(ubDispGatherActor, ubDispGatherOrigin.add(i - 1, 0, 4));
            }

            Vec3 ubIntChopOrigin = arena();
            ServerPlayer ubIntChopActor = hero(ubIntChopOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubIntChopEnemy = hero(ubIntChopOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubIntChopActor, 1, 7);
            for (int i = 0; i < 3; i++) {
                EmbeddedSwords.embedAt(ubIntChopActor, ubIntChopOrigin.add(i - 1, 0, 4));
            }

            Vec3 ubDispChopOrigin = arena();
            ServerPlayer ubDispChopActor = hero(ubDispChopOrigin, "lingyuan", Faction.GUARDIAN, true);
            ServerPlayer ubDispChopEnemy = hero(ubDispChopOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(ubDispChopActor, 1, 7);
            for (int i = 0; i < 3; i++) {
                EmbeddedSwords.embedAt(ubDispChopActor, ubDispChopOrigin.add(i - 1, 0, 4));
            }
            var ubEdgeSwords = new java.util.HashMap<String, Vec3>();
            ubEdgeSwords.put("in", ubEdgeIn.pos());
            ubEdgeSwords.put("out", ubEdgeOut.pos());
            int[] ubChopAbsorbed = {0, 0};
            long[] ubChopTick = {0, 0};

            var two = recallCase(new int[]{0,0},false,0);
            var split = recallCase(new int[]{-6,0,6},false,-3,0,3);
            var intercepted = recallCase(new int[]{0,0,2},true,0);
            var same = recallCase(new int[]{0,0,2},false,0);
            var missed = recallCase(new int[]{0,0,6},false,0);
            var cases = List.of(two,split,intercepted,missed,same);

            Vec3 slow = arena();
            var slowActor = hero(slow,"lingyuan",Faction.GUARDIAN,true);
            learn(slowActor,3);
            ActionTime.apply(slowActor.getUUID(),slowActor.getUUID(),"recall",.5,h.getLevel().getGameTime()+30);
            EmbeddedSwords.beginDomainCap(slowActor);
            var outside = EmbeddedSwords.embedAt(slowActor, slow.add(0,0,22.1));
            var edgeSword = EmbeddedSwords.embedAt(slowActor, slow.add(0,0,22));
            for (int i=0;i<6;i++) EmbeddedSwords.embedAt(slowActor,slow.add(i-3,0,9));
            boolean[] ebSlowObserved = {false};
            float[] ebEarlyAfterW = {BASE_HP};

            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                int age = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer p : actors) {
                            if (p == clearActor || p == switchActor || p == deadActor) continue;
                            if (AbilityRuntime.moving(p)) {
                                p.move(MoverType.SELF, p.getDeltaMovement());
                                p.setOnGround(true);
                            }
                            AbilityRuntime.tick(p);
                        }
                        WindWallSystem.tick(wWindSulan, PlayerDataProvider.get(wWindSulan));
                        WindWallSystem.tick(eaWindSulan, PlayerDataProvider.get(eaWindSulan));

                        // --- Tick 1: kick off core scenarios ---
                        if (age == 1) {
                            for (var sample:cases) {
                                PlayerDataProvider.get(sample.owner()).setCooldown("g2_lingyuan_n1",100);
                                SkillSystem.cast(sample.owner(),CharacterType.SLOT_W);
                            }
                            SkillSystem.cast(slowActor, CharacterType.SLOT_W);
                            h.assertTrue(EmbeddedSwords.active(slowActor).equals(List.of(outside)),
                                    "W takes seven including 22, leaves 22.1");
                            near(ModShieldSystem.value(slowActor),93.5*2.2,.1,"Seven drawn, shield caps at six");
                            h.assertTrue(heard("item.trident.return",slow)==0,"No arrival at extraction");
                            // P-A basic #1
                            basic(paActor, paPrimary);
                            h.assertTrue(PlayerDataProvider.get(paActor).getSwordQi() == 1
                                    && paBehind.getHealth() == BASE_HP && EmbeddedSwords.count(paActor) == 0,
                                    "P-A basic #1 stacks to 1 with no wave/sword");

                            // P-B cast W (recalls 6 swords -> primes P-B)
                            SkillSystem.cast(pbActor, CharacterType.SLOT_W);
                            pbWBefore[0] = PlayerDataProvider.get(pbActor).getCooldown("g2_lingyuan_n2");
                            h.assertTrue(PlayerDataProvider.get(pbActor).getBuff(SwordResonanceSkill.READY_BUFF) > 0,
                                    "W recalling >=3 swords primes P-B ready buff");

                            // Q hero & Q empty
                            SkillSystem.cast(qHeroActor, CharacterType.SLOT_Q);
                            SkillSystem.cast(qEmptyActor, CharacterType.SLOT_Q);
                            SkillSystem.cast(qWall, CharacterType.SLOT_Q);
                            PlayerDataProvider.get(rooted).setBuff("g1_root", 20);
                            SkillSystem.cast(rooted, CharacterType.SLOT_Q);

                            // W 0-sword refusal
                            SkillSystem.cast(wZeroActor, CharacterType.SLOT_W);
                            var wzData = PlayerDataProvider.get(wZeroActor);
                            h.assertTrue(wzData.getMana() == 700 && wzData.getCooldown("g2_lingyuan_n2") == 0
                                    && ModShieldSystem.value(wZeroActor) == 0,
                                    "W is refused when 0 embedded swords exist within 22 blocks");

                            // W 3-sword lock + shield + DR + Q -30% CD
                            PlayerDataProvider.get(wLockActor).setCooldown("g2_lingyuan_n1", 100);
                            SkillSystem.cast(wLockActor, CharacterType.SLOT_W);
                            near(ModShieldSystem.value(wLockActor), 149.6, 0.15,
                                    "W shield scales +20% per recalled sword (93.5 * 1.6 = 149.6)");
                            ModShieldSystem.clearFor(wLockActor);
                            float beforePhys = wLockActor.getHealth();
                            DamageCalc.dealDamage(wLockEnemy, wLockActor, 100, DamageCalc.Kind.PHYSICAL);
                            near(beforePhys - wLockActor.getHealth(), 85.0, 0.1,
                                    "W grants 15% non-true damage reduction");
                            wLockActor.damageCooldownTime = 0;
                            float beforeTrue = wLockActor.getHealth();
                            DamageCalc.dealDamage(wLockEnemy, wLockActor, 100, DamageCalc.Kind.TRUE);
                            near(beforeTrue - wLockActor.getHealth(), 100.0, 0.1,
                                    "W DR does NOT reduce true damage");

                            // W->Q redirect start & W solid-wall block
                            SkillSystem.cast(wRedirActor, CharacterType.SLOT_W);
                            SkillSystem.cast(wWallActor, CharacterType.SLOT_W);

                            // E-A hero
                            SkillSystem.cast(eaHeroActor, CharacterType.SLOT_E);
                            SkillSystem.cast(turn, CharacterType.SLOT_E);

                            // E-B full & early pull
                            aimGround(ebFullActor, 6);
                            SkillSystem.cast(ebFullActor, CharacterType.SLOT_E);
                            AbilityRuntime.confirm(ebFullActor);
                            ebFullActor.setXRot(0);
                            h.assertTrue(EmbeddedSwords.count(ebFullActor) == 4, "E-B embeds 4 symmetric formation swords");

                            var stakes = EmbeddedSwords.active(ebFullActor);
                            var edges = effects(ebFullActor,5,AbilityVfxGeometry.TRAIL);
                            h.assertTrue(edges.size()==4 && stakes.getFirst().formationId()>0
                                    && stakes.stream().allMatch(s -> s.formationId()==stakes.getFirst().formationId()
                                    && edges.stream().anyMatch(e -> e.from().equals(s.pos()))
                                    && edges.stream().anyMatch(e -> e.to().equals(s.pos()))),
                                    "Four connected array edges follow the actual planted sword positions");
                            aimGround(ebEarlyActor, 6);
                            SkillSystem.cast(ebEarlyActor, CharacterType.SLOT_E);
                            AbilityRuntime.confirm(ebEarlyActor);
                            ebEarlyActor.setXRot(0);
                            aimGround(partial, 6);
                            SkillSystem.cast(partial, CharacterType.SLOT_E);
                            AbilityRuntime.confirm(partial);
                            partial.setXRot(0);

                            // U-A open (4 pre-embedded + 4 outer = 8!)
                            aimGround(autoActor,8);
                            SkillSystem.cast(autoActor,CharacterType.SLOT_R);
                            AbilityRuntime.confirm(autoActor);
                            var center=AbilityRuntime.context(autoActor,FirstGroupSkills.node("lingyuan",6)).memory().point;
                            h.assertTrue(EmbeddedSwords.count(autoActor)==4,"Four outer blades before rain");
                            EmbeddedSwords.embedAt(autoActor,center.add(0,0,15.99));
                            EmbeddedSwords.embedAt(autoActor,center.add(0,0,16.1));
                            EmbeddedSwords.withinRange(autoActor,center,16).forEach(s->autoRoots.add(s.pos().add(0,.85,0)));
                            h.assertTrue(autoRoots.size()==5,"Five blades inside, one outside");
                            autoActor.setPos(autoActor.position().add(6,0,0));
                            aimGround(uaActor, 8);
                            SkillSystem.cast(uaActor, CharacterType.SLOT_R);
                            AbilityRuntime.confirm(uaActor);
                            uaActor.setXRot(0);
                            h.assertTrue(EmbeddedSwords.cap(uaActor) == 8
                                    && EmbeddedSwords.count(uaActor) == 8
                                    && PlayerDataProvider.get(uaActor).getFlyingSwords() == 8
                                    && PlayerDataProvider.get(uaActor).getBuff(EmbeddedSwords.UA_CAP_KEY) == 8,
                                    "U-A embeds 4 outer swords and raises cap to 8 with synced counter");

                            // U-B: baseline, 2 vs 3, 6, 7(+60% cap, 22b edge), charge shifts, miss, staged interrupts
                            for (var p : List.of(ubZeroActor, ubTwoActor, ubThreeActor, ubEnhActor, ubCapActor,
                                    ubShiftUpActor, ubShiftDownActor, ubMissActor,
                                    ubIntActor, ubDispGatherActor, ubIntChopActor, ubDispChopActor)) {
                                SkillSystem.cast(p, CharacterType.SLOT_R);
                            }
                            // Turn caster right after cast to confirm locked heading (+Z) and 15b strip.
                            ubZeroActor.setYRot(180);
                            ubZeroActor.setXRot(-60);
                            ubThreeActor.setYRot(-90);
                            ubThreeActor.setXRot(-40);
                            near(effects(ubZeroActor, 7, AbilityVfxGeometry.CHARGE).getFirst().radius(), 1.5, 0.001,
                                    "U-B tick-0 charge strip uses 3.0 width for 0 swords");
                            near(effects(ubTwoActor, 7, AbilityVfxGeometry.CHARGE).getFirst().radius(), 1.5, 0.001,
                                    "U-B tick-0 charge strip uses 3.0 width for 2 swords");
                            near(effects(ubThreeActor, 7, AbilityVfxGeometry.CHARGE).getFirst().radius(), 2.25, 0.001,
                                    "U-B tick-0 charge strip uses 4.5 width for 3 swords");
                            near(effects(ubShiftUpActor, 7, AbilityVfxGeometry.CHARGE).getFirst().radius(), 1.5, 0.001,
                                    "U-B shift-up starts at 3.0 width with 2 swords");
                            near(effects(ubShiftDownActor, 7, AbilityVfxGeometry.CHARGE).getFirst().radius(), 2.25, 0.001,
                                    "U-B shift-down starts at 4.5 width with 3 swords");
                        }

                        if (age == 2) {
                            SkillSystem.cast(wWindActor, CharacterType.SLOT_W);
                            SkillSystem.cast(eaWindActor, CharacterType.SLOT_E);
                        }

                        if (age == 2) turn.setYRot(-90);
                        if (age == 5) turn.setYRot(0);
                        if (age == 35) {
                            var landings = EmbeddedSwords.active(turn);
                            h.assertTrue(landings.size()==3 && pierced.getHealth()<BASE_HP
                                    && landings.stream().anyMatch(s -> s.pos().x < pivot.x-5 && s.pos().x > pivot.x-7)
                                    && landings.stream().anyMatch(s -> Math.abs(s.pos().x-pivot.x-3.15)<.05)
                                    && landings.stream().anyMatch(s -> Math.abs(s.pos().z-pivot.z-16.4)<.05),
                                    "Turning volley places behind hero, before wall, then at full travel: "+landings);
                            var gates = effects(turn,4,AbilityVfxGeometry.SEAL);
                            h.assertTrue(gates.size()==3 && gates.get(0).to().x<pivot.x && gates.get(1).to().x>pivot.x
                                    && gates.get(2).to().z>pivot.z && gates.get(0).started()<gates.get(1).started()
                                    && gates.get(1).started()<gates.get(2).started(),
                                    "Each launch gate follows that shot's actual direction: "+gates);
                            h.assertTrue(effects(eaWindActor,3,AbilityVfxGeometry.SEAL).isEmpty()
                                    && EmbeddedSwords.count(eaWindActor)==0
                                    && landingsHeard.stream().noneMatch(pos -> pos.distanceToSqr(eaWindOrigin)<17*17)
                                    && landings.stream().allMatch(s -> landingsHeard.contains(s.pos())),
                                    "Each real landing sounds, wind intercept leaves neither hilt nor landing sound");
                        }
                        // P-A basic #2 at tick 3
                        if (age == 3) {
                            basic(paActor, paPrimary);
                            h.assertTrue(PlayerDataProvider.get(paActor).getSwordQi() == 2
                                    && paBehind.getHealth() == BASE_HP,
                                    "P-A basic #2 stacks to 2");
                        }

                        // Mid-recall W->Q dash at tick 4 (after 3t input recovery) toward +X to curve sword through (1.4, 0, 1.8)!
                        if (age == 4) {
                            wRedirActor.setYRot(-90);
                            SkillSystem.cast(wRedirActor, CharacterType.SLOT_Q);
                        }

                        // P-A basic #3 at tick 5 -> wave + behind sword!
                        if (age == 5) {
                            basic(paActor, paPrimary);
                            h.assertTrue(PlayerDataProvider.get(paActor).getSwordQi() == 0,
                                    "P-A basic #3 resets stacks to 0");
                            near(BASE_HP - paBehind.getHealth(), 43.6, 0.1,
                                    "P-A 3rd basic fires 8-block piercing sword wave (43.6 magic)");
                            AbilityRuntime.hit(paActor, paBehind, 1, true, "", true, 0);
                            var cues = sounds.getOrDefault(paActor, List.of());
                            h.assertTrue(java.util.Collections.frequency(cues, "block.amethyst_block.hit") == 2
                                    && java.util.Collections.frequency(cues, "entity.player.attack.sweep") == 1
                                    && PlayerDataProvider.get(paActor).getSwordQi() == 0,
                                    "Two heart ticks and one piercing accent despite repeated hit receipts: " + cues);
                            var paSwords = EmbeddedSwords.active(paActor);
                            h.assertTrue(paSwords.size() == 1
                                    && Math.abs(paSwords.getFirst().pos().z - (paOrigin.z + 4.0)) < 0.75,
                                    "P-A 3rd basic embeds 1 sword ~2 blocks behind primary enemy: " + paSwords);
                        }

                        if (age==7) slowActor.setPos(slow.add(2,0,0));
                        if (age==12) {
                            var paths=effects(slowActor,3,AbilityVfxGeometry.FLIGHT);
                            h.assertTrue(paths.size()==70,"Half speed seven swords x ten ticks "+paths.size());
                            var firstStep=paths.getFirst();
                            near(firstStep.from().distanceTo(edgeSword.pos().add(0,.85,0)),0,.001,"Starts at edge sword");
                            var path=paths.stream().filter(v->v.instance()==firstStep.instance()).toList();
                            for (boolean reduced : List.of(true,false)) {
                                var startZ = bladeZ(firstStep,.2f,reduced);
                                near(startZ-bladeZ(firstStep,.8f,reduced),firstStep.from().distanceTo(firstStep.to())*.6,
                                        .005,"Sword travels down the segment at both detail levels");
                            }
                            Vec3 prev=firstStep.from();
                            for(int i=0;i<10;i++) {
                                var v=path.get(i);
                                var goal=slow.add(i<6?0:2,.85,0);
                                near(v.from().distanceTo(prev),0,.001,"Continuous recall");
                                near(v.to().distanceTo(prev.lerp(goal,1.0/(10-i))),0,.001,"Live goal step "+i);
                                prev=v.to();
                            }
                            h.assertTrue(heard("item.trident.return",slowActor.position())==1
                                    && heard.stream().anyMatch(c->c.path().equals("item.trident.return")
                                    && c.pos().distanceTo(slowActor.position())<1.5 && c.tick()==path.getLast().started()),
                                    "Seven arrivals share a single sound on last step");
                        }
                        // Tick 8: verify Q, W lock/Q-refund, W->Q redirect, W wall/wind block, P-B primed basic!
                        if (age == 8) {
                            // Q hero & Q empty
                            near(BASE_HP - qHeroTarget.getHealth(), 75.0, 0.1,
                                    "Q dash deals spell-power-to-physical damage (75.0)");
                            var qSwords = EmbeddedSwords.active(qHeroActor);
                            h.assertTrue(qSwords.size() == 2
                                    && Math.abs(qSwords.get(0).pos().z - qHeroOrigin.z) < 0.6
                                    && Math.abs(qSwords.get(1).pos().z - (qHeroOrigin.z + 6.0)) < 0.75,
                                    "Q hitting enemy hero embeds at start and ~2 blocks behind hero: " + qSwords);
                            h.assertTrue(EmbeddedSwords.count(qEmptyActor) == 1,
                                    "Q empty dash embeds only 1 sword at start");

                            h.assertTrue(nextHero.getHealth()<BASE_HP && EmbeddedSwords.count(qWall)==1
                                    && qWall.getZ()<wallOrigin.z+4 && qWall.getZ()>wallOrigin.z
                                    && EmbeddedSwords.count(rooted)==0 && effects(rooted,2,AbilityVfxGeometry.SEAL).isEmpty(),
                                    "Q hits both heroes, stops at stone and refuses root");
                            var beats = effects(qHeroActor,2,AbilityVfxGeometry.SEAL);
                            h.assertTrue(beats.size()==2 && beats.getFirst().started()<beats.getLast().started()
                                    && beats.getFirst().from().equals(qSwords.getFirst().pos())
                                    && beats.getLast().from().equals(qSwords.getLast().pos())
                                    && effects(qWall,2,AbilityVfxGeometry.SEAL).size()==1,
                                    "Q marks exactly the confirmed departure and first-hero sockets: "+beats);
                            for (var sample:cases) {
                                var owner=sample.owner();
                                int expected=sample==split?1:sample==same?3:2;
                                for (var target:sample.targets()) {
                                    near(BASE_HP-target.getHealth(),54.6*(1+.55*(expected-1)),.2,"Distinct sword hits");
                                    checkLock(owner,3,target,expected);
                                }
                                h.assertTrue(PlayerDataProvider.get(owner).getCooldown("g2_lingyuan_n1")==
                                        (sample==same?70:100),"Only three hits on one target refund Q");
                                long arrived=effects(owner,3,AbilityVfxGeometry.FLIGHT).stream()
                                        .filter(v->v.to().distanceTo(owner.position().add(0,.85,0))<.001).count();
                                h.assertTrue(arrived==(sample==intercepted||sample==two?2:3),"Actual arrivals "+arrived);
                            }
                            for(var actor:List.of(wRedirActor,wWallActor,wWindActor)) {
                                var path=effects(actor,3,AbilityVfxGeometry.FLIGHT);
                                boolean arrives=actor==wRedirActor;
                                h.assertTrue((arrives?path.size()==5:!path.isEmpty()&&path.size()<5)
                                        && path.stream().allMatch(v->v.life()==1)
                                        && effects(actor,3,AbilityVfxGeometry.BEAM).isEmpty(),
                                        "No overlapping segments or stale beams "+path.size());
                                var last=path.getLast();
                                h.assertTrue(arrives?last.to().x>wRedirOrigin.x+.1:last.to().z>actor.getZ()+2,
                                        "Last point follows Q or stops before target");
                                h.assertTrue(heard("item.trident.return",last.to())==(arrives?1:0)
                                        && (arrives||heard("item.trident.return",actor.position())==0),
                                        "Only actual returns sound");
                            }
                            h.assertTrue(heard("item.trident.hit",wLockEnemy.position())==3,
                                    "One contact sound per piercing sword");
                            // W 3-sword lock + 55% repeat + Q -30% CD
                            near(BASE_HP - wLockEnemy.getHealth(), 114.66, 0.2,
                                    "W 3-sword recall deals 54.6 + 2*(54.6*0.55) = 114.66");
                            h.assertTrue(PlayerDataProvider.get(wLockEnemy).getBuff("g1_root") == 24,
                                    "W >=3 sword hits trigger 1.2s (24t) Sword Lock root");
                            int qCdAfter = PlayerDataProvider.get(wLockActor).getCooldown("g2_lingyuan_n1");
                            h.assertTrue(qCdAfter == 70,
                                    "W Sword Lock refunds 30% of Q remaining CD (100 -> 70); actual=" + qCdAfter);

                            // W->Q live redirect
                            near(BASE_HP - wRedirEnemy.getHealth(), 54.6, 0.15,
                                    "W->Q live-tracking redirect curves recalled sword through side enemy");

                            // W solid wall & enemy Wind Wall interception
                            near(BASE_HP - wWallEnemy.getHealth(), 0.0, 0.01,
                                    "Recalled W sword stopped by solid wall deals 0 damage behind wall");
                            near(BASE_HP - wWindEnemy.getHealth(), 0.0, 0.01,
                                    "Recalled W sword intercepted by enemy Wind Wall deals 0 damage");

                            // P-B primed basic: bonus 54 magic + 6b arc + shield 64 + W CD -40t
                            float pbSideBefore = pbSide.getHealth();
                            float pbLoss = basic(pbActor, pbPrimary);
                            float ctrlLoss = basic(pbCtrlActor, pbCtrlEnemy);
                            near(pbLoss - ctrlLoss, 54.0, 0.15,
                                    "P-B primed basic deals 54.0 bonus magic damage");
                            near(pbSideBefore - pbSide.getHealth(), 54.0, 0.15,
                                    "P-B primed basic sweeps 6-block arc hitting side enemy");
                            near(ModShieldSystem.sourceValue(pbActor, "g2_lingyuan_pb/" + pbActor.getUUID()), 64.0, 0.15,
                                    "P-B primed basic grants 64.0 spell-power shield");
                            h.assertTrue(PlayerDataProvider.get(pbActor).getBuff(SwordResonanceSkill.READY_BUFF) == 0,
                                    "P-B ready buff consumed on basic");
                            h.assertTrue(PlayerDataProvider.get(pbActor).getCooldown("g2_lingyuan_n2") == pbWBefore[0] - 40,
                                    "P-B primed basic refunds W remaining CD by 40t");
                        }

                        // Mid-charge sword count changes at tick 5
                        if (age == 5) {
                            EmbeddedSwords.embedAt(ubShiftUpActor, ubShiftUpOrigin.add(0, 0, 4));
                            EmbeddedSwords.absorbWithinRange(ubShiftDownActor, ubDropSword.pos(), 0.25);
                        }

                        // Interrupt U-B gather at tick 10 (stun & forced displacement)
                        if (age == 10) {
                            PlayerDataProvider.get(ubIntActor).setBuff("g1_stun", 20);
                            ubDispGatherActor.setPos(ubDispGatherOrigin.add(2.0, 0, 0));
                            var ua = FirstGroupSkills.node("lingyuan", 6);
                            h.assertTrue(!ua.recastAvailable(AbilityRuntime.context(uaActor, ua)),
                                    "U-A recast is unavailable before 15 ticks");
                        }

                        // Tick 16: U-A recast (converges all 8 swords, drops cap to 6, triggers root & P-B); verify E-A!
                        if (age == 16) {
                            near(BASE_HP - eaHeroEnemy.getHealth(), 131.4, 0.2,
                                    "E-A 3 piercing swords hit enemy hero for 3*43.8 = 131.4");
                            var eaSwords = EmbeddedSwords.active(eaHeroActor);
                            h.assertTrue(eaSwords.size() == 3
                                    && eaSwords.stream().allMatch(s -> Math.abs(s.pos().z - (eaHeroOrigin.z + 8.5)) < 1.2),
                                    "E-A embeds 3 swords ~2.5 blocks behind pierced hero: " + eaSwords);
                            h.assertTrue(EmbeddedSwords.count(eaWindActor) == 0,
                                    "Enemy Wind Wall destroys E-A swords and embeds 0 swords");

                            var uaData = PlayerDataProvider.get(uaActor);
                            h.assertTrue(uaData.getBuff(ThousandSwordsSkill.RECAST_BUFF) > 0,
                                    "U-A recast buff active after 15t delay");
                            var activeDomain=domain(uaActor);
                            h.assertTrue(!ended(uaActor,activeDomain),"Domain visible until recast");
                            uaData.setCooldown("g2_lingyuan_n1",100);
                            float uaManaBefore = uaData.getMana();
                            SkillSystem.cast(uaActor, CharacterType.SLOT_R);
                            h.assertTrue(uaData.getMana() == uaManaBefore
                                    && EmbeddedSwords.count(uaActor) == 0
                                    && EmbeddedSwords.cap(uaActor) == 6
                                    && uaData.getBuff(EmbeddedSwords.UA_CAP_KEY) == 0
                                    && uaData.getBuff(ThousandSwordsSkill.RECAST_BUFF) == 0,
                                    "U-A recast converges all 8 swords free, restores cap 6 and clears recast buff");
                            checkLock(uaActor,6,uaEnemy,8);
                            h.assertTrue(uaData.getCooldown("g2_lingyuan_n1")==100,"Domain lock leaves Q unchanged");
                            checkDomain(uaActor,8,15);
                            h.assertTrue(!ended(autoActor,domain(autoActor)),"Other owner's field remains");
                            near(BASE_HP - uaEnemy.getHealth(), 240.3, 0.25,
                                    "U-A 8-sword convergence deals 53.4*(1 + 7*0.50) = 240.3");
                            h.assertTrue(PlayerDataProvider.get(uaEnemy).getBuff("g1_root") == 24,
                                    "U-A convergence >=3 hits triggers 1.2s (24t) Sword Lock root");
                            h.assertTrue(uaData.getBuff(SwordResonanceSkill.READY_BUFF) > 0,
                                    "U-A converging >=3 swords triggers P-B ready buff");
                        }

                        // Observe E-B slow after pulse 1 (tick 21)
                        if (age >= 22 && age <= 30 && speedRatio(ebFullEnemy) < 0.80) {
                            ebSlowObserved[0] = true;
                        }

                        if (age == 22) {
                            var four = EmbeddedSwords.active(partial);
                            var mid = four.get(0).pos().lerp(four.get(1).pos(),.5);
                            EmbeddedSwords.absorbWithinRange(partial,mid,3);
                            var livePulse = effects(partial,5,AbilityVfxGeometry.BURST).getFirst();
                            h.assertTrue(!ended(partial,livePulse), "Reconnecting viable stakes must preserve a playing pulse");
                            var links = effects(partial,5,AbilityVfxGeometry.TRAIL);
                            h.assertTrue(EmbeddedSwords.count(partial)==2 && links.size()==5
                                    && links.subList(0,4).stream().allMatch(e -> ended(partial,e))
                                    && !ended(partial,links.getLast())
                                    && links.getLast().from().equals(four.get(2).pos())
                                    && links.getLast().to().equals(four.get(3).pos()),
                                    "Absorbing two stakes immediately replaces the four edges with one live link");
                        }
                        if (age == 24) {
                            var pair = EmbeddedSwords.active(partial);
                            var pulses = effects(partial,5,AbilityVfxGeometry.BURST);
                            h.assertTrue(pulses.size()==1 && !ended(partial,pulses.getFirst()),
                                    "Two remaining blades still pulse once at the real damage tick");
                            var other = pair.getLast().pos().add(1,0,0);
                            EmbeddedSwords.embedAt(partial,other);
                            EmbeddedSwords.embed(partial,other,other,EmbeddedSwords.nextFormationId());
                            EmbeddedSwords.embed(ally,other,other,pair.getFirst().formationId());
                            EmbeddedSwords.absorbWithinRange(ally,other,.2);
                            h.assertTrue(!ended(partial,pulses.getFirst()) && effects(partial,5,AbilityVfxGeometry.TRAIL).size()==5,
                                    "Removing a different owner's sword cannot reset this formation or interrupt its pulse");
                            EmbeddedSwords.embed(ally,other,other,pair.getFirst().formationId());
                            EmbeddedSwords.absorbWithinRange(partial,pair.getFirst().pos(),.2);
                            var links = effects(partial,5,AbilityVfxGeometry.TRAIL);
                            h.assertTrue(EmbeddedSwords.count(partial)==3 && ended(partial,links.getLast())
                                    && ended(partial,pulses.getFirst()),
                                    "Two to one cancels immediately despite ordinary, other formation and allied blades");
                        }

                        // Tick 25: pull formation swords out of ebEarlyActor's E-B via W so <2 remain -> early stop!
                        if (age == 25) {
                            near(BASE_HP - ebEarlyEnemy.getHealth(), 43.8, 0.1,
                                    "E-B delivered 1st pulse before W pulled its formation swords");
                            SkillSystem.cast(ebEarlyActor, CharacterType.SLOT_W);
                            h.assertTrue(ended(ebEarlyActor,effects(ebEarlyActor,5,AbilityVfxGeometry.BURST).getFirst()),
                                    "W cancels the active pulse on the recall tick");
                            h.assertTrue(EmbeddedSwords.count(ebEarlyActor) == 0,
                                    "W pulled all 4 formation swords");
                        }

                        // Tick 32: record ebEarlyEnemy HP after W recall finishes so tick 85 verifies 0 further E-B pulses
                        if (age == 32) {
                            ebEarlyAfterW[0] = ebEarlyEnemy.getHealth();
                        }

                        // Tick 26: record tick-24 chop extraction & interrupt U-B chop via stun / forced displacement
                        if (age == 26) {
                            ubChopAbsorbed[0] = 3 - EmbeddedSwords.count(ubIntChopActor);
                            ubChopAbsorbed[1] = 3 - EmbeddedSwords.count(ubDispChopActor);
                            ubChopTick[0] = h.getLevel().getGameTime();
                            ubChopTick[1] = h.getLevel().getGameTime();
                            PlayerDataProvider.get(ubIntChopActor).setBuff("g1_stun", 20);
                            ubDispChopActor.setPos(ubDispChopOrigin.add(2.0, 0, 0));
                        }

                        // Tick 35: verify U-B widths, gather/absorb separation, stun cues, edge/cap, and staged interrupts
                        if (age == 35) {
                            verifyHeavenSword(ubZeroActor, ubZeroOrigin, 0, false, ubZeroCenter, ubZeroWide, 336.0);
                            verifyHeavenSword(ubTwoActor, ubTwoOrigin, 2, false, ubTwoCenter, ubTwoWide, 336.0 * 1.2);
                            verifyHeavenSword(ubThreeActor, ubThreeOrigin, 3, true, ubThreeCenter, ubThreeWide, 336.0 * 1.3);
                            verifyHeavenSword(ubEnhActor, ubEnhOrigin, 6, true, ubEnhCenter, ubEnhWide, 336.0 * 1.6);
                            verifyHeavenSword(ubCapActor, ubCapOrigin, 7, true, ubCapCenter, ubCapWide, 336.0 * 1.6);
                            verifyHeavenSword(ubShiftUpActor, ubShiftUpOrigin, 3, true, null, ubShiftUpWide, 336.0 * 1.3);
                            verifyHeavenSword(ubShiftDownActor, ubShiftDownOrigin, 2, false, ubShiftDownCenter, ubShiftDownWide, 336.0 * 1.2);

                            // Mid-charge width transitions
                            var upCharges = effects(ubShiftUpActor, 7, AbilityVfxGeometry.CHARGE);
                            var downCharges = effects(ubShiftDownActor, 7, AbilityVfxGeometry.CHARGE);
                            h.assertTrue(upCharges.getFirst().radius() == 1.5f && upCharges.getLast().radius() == 2.25f,
                                    "Shift-up charge warning widens from 1.5 to 2.25");
                            h.assertTrue(downCharges.getFirst().radius() == 2.25f && downCharges.getLast().radius() == 1.5f,
                                    "Shift-down charge warning narrows from 2.25 to 1.5");

                            // 22-block edge: 22.0 absorbed (preview + flight), 22.1 preserved (neither)
                            h.assertTrue(EmbeddedSwords.active(ubCapActor).equals(List.of(ubEdgeOut)),
                                    "U-B absorbs 7 swords including 22.0 and leaves 22.1 on the ground");
                            Vec3 capSky = ubCapOrigin.add(0, 4.5, 0);
                            var capPreviews = effects(ubCapActor, 7, AbilityVfxGeometry.TRAIL);
                            var capFlights = effects(ubCapActor, 7, AbilityVfxGeometry.FLIGHT);
                            h.assertTrue(capFlights.size() == 7
                                    && capFlights.stream().anyMatch(v -> v.from().distanceTo(ubEdgeSwords.get("in").add(0, 0.85, 0)) < 0.01)
                                    && capFlights.stream().noneMatch(v -> v.from().distanceTo(ubEdgeSwords.get("out").add(0, 0.85, 0)) < 0.01)
                                    && capFlights.stream().allMatch(v -> v.to().distanceTo(capSky) < 0.01)
                                    && capPreviews.stream().noneMatch(v -> v.from().distanceTo(ubEdgeSwords.get("out").add(0, 0.85, 0)) < 0.01),
                                    "22.0 gets gather preview and ascending fusion flight; 22.1 gets neither");

                            // Enhanced miss emits 0 stun cues
                            near(BASE_HP - ubMissOutside.getHealth(), 0.0, 0.01, "Miss target outside 15x4.5 takes 0 damage");
                            h.assertTrue(heavenStunCues(ubMissActor).isEmpty(), "Enhanced miss emits 0 stun cues");

                            // Two-sword & zero-sword emit 0 stun cues and 0 P-B ready buff
                            h.assertTrue(PlayerDataProvider.get(ubTwoActor).getBuff(SwordResonanceSkill.READY_BUFF) == 0,
                                    "Two absorbed swords do NOT trigger P-B");
                            h.assertTrue(PlayerDataProvider.get(ubEnhActor).getBuff(SwordResonanceSkill.READY_BUFF) > 0,
                                    "U-B absorbs 6 swords on release and triggers P-B");
                            h.assertTrue(PlayerDataProvider.get(ubCapActor).getBuff(SwordResonanceSkill.READY_BUFF) > 0,
                                    "U-B absorbing 7 swords triggers P-B while capping damage at +60%");

                            // Gather-phase interrupts (stun & forced displacement): retain all 3 swords, revoke warning, no sweep/impact/damage
                            for (var entry : List.of(
                                    Map.entry(ubIntActor, ubIntEnemy),
                                    Map.entry(ubDispGatherActor, ubDispGatherEnemy))) {
                                var actor = entry.getKey();
                                var enemy = entry.getValue();
                                near(BASE_HP - enemy.getHealth(), 0.0, 0.01, "Interrupted U-B gather deals 0 damage");
                                h.assertTrue(EmbeddedSwords.count(actor) == 3, "Interrupted U-B gather consumes 0 embedded swords");
                                h.assertTrue(PlayerDataProvider.get(actor).getBuff(SwordResonanceSkill.READY_BUFF) == 0,
                                        "Interrupted U-B gather does NOT trigger P-B");
                                h.assertTrue(effects(actor, 7, AbilityVfxGeometry.ARC).isEmpty()
                                        && effects(actor, 7, AbilityVfxGeometry.BEAM).isEmpty()
                                        && effects(actor, 7, AbilityVfxGeometry.FLIGHT).isEmpty()
                                        && heavenStunCues(actor).isEmpty()
                                        && !effects(actor, 7, AbilityVfxGeometry.CANCEL).isEmpty(),
                                        "Interrupted U-B gather sends cancel and emits no chop/impact/fusion/stun");
                                h.assertTrue(heard("lingyuan_heaven_sweep", actor.position()) == 0
                                        && heard("combat_impact_structure", actor.position().add(0, 0, 7.5)) == 0,
                                        "Interrupted U-B gather plays neither sweep nor landing sound");
                            }

                            // Chop-phase interrupts (stun & forced displacement): cancel visual, no impact/damage/stun/landing sound;
                            // Option B: swords are absorbed when entering chop (tick 24) and are not refunded if interrupted mid-chop.
                            String ubDesc = FirstGroupSkills.byId("g2_lingyuan_ub").description();
                            h.assertTrue(ubDesc.contains("蓄力期间打断不消耗插地飞剑")
                                            && ubDesc.contains("进入下劈后已吸收的飞剑不返还")
                                            && ubDesc.contains("进入下劈时吸收"),
                                    "U-B tooltip reflects Option B chop-start absorb and no refund after entering chop");
                            for (int i = 0; i < 2; i++) {
                                var actor = i == 0 ? ubIntChopActor : ubDispChopActor;
                                var enemy = i == 0 ? ubIntChopEnemy : ubDispChopEnemy;
                                var origin = i == 0 ? ubIntChopOrigin : ubDispChopOrigin;
                                String label = i == 0 ? "chop-stun" : "chop-displace";
                                near(BASE_HP - enemy.getHealth(), 0.0, 0.01, "Interrupted U-B " + label + " deals 0 damage");
                                h.assertTrue(PlayerDataProvider.get(enemy).getBuff("g1_stun") == 0,
                                        "Interrupted U-B " + label + " applies 0 stun");
                                var cancels = effects(actor, 7, AbilityVfxGeometry.CANCEL);
                                var arcs = effects(actor, 7, AbilityVfxGeometry.ARC);
                                h.assertTrue(!arcs.isEmpty()
                                        && cancels.stream().anyMatch(c -> c.started() > arcs.getFirst().started())
                                        && effects(actor, 7, AbilityVfxGeometry.BEAM).isEmpty()
                                        && heavenStunCues(actor).isEmpty(),
                                        "Interrupted U-B " + label + " revokes ARC with CANCEL and emits no impact/stun");
                                h.assertTrue(heard("combat_impact_structure", origin.add(0, 0, 7.5)) == 0,
                                        "Interrupted U-B " + label + " never plays landing sound");
                                long absorbTick = effects(actor, 7, AbilityVfxGeometry.FLIGHT).getFirst().started();
                                int remaining = EmbeddedSwords.count(actor);
                                int pbReady = PlayerDataProvider.get(actor).getBuff(SwordResonanceSkill.READY_BUFF);
                                h.assertTrue(remaining == 0 && ubChopAbsorbed[i] == 3 && pbReady > 0,
                                        "Option B: " + label + " keeps 3 swords absorbed at chop start without refunding them");
                                System.out.printf(java.util.Locale.ROOT,
                                        "[LY-UB-CHOP-INT] %s cast=%d absorb=%d interrupt=%d remaining=%d pbReady=%d origin=%.2f,%.2f,%.2f target=%.2f,%.2f,%.2f dmg=0 impactSound=0%n",
                                        label, effects(actor, 7, AbilityVfxGeometry.CHARGE).getFirst().started(),
                                        absorbTick, ubChopTick[i], remaining, pbReady,
                                        origin.x, origin.y, origin.z, enemy.getX(), enemy.getY(), enemy.getZ());
                            }
                        }

                        // Tick 85: verify E-B full 4 pulses vs early-stopped 1 pulse
                        if (age==82) {
                            checkDomain(autoActor,5,80);
                            var rain=effects(autoActor,6,AbilityVfxGeometry.PILLAR);
                            h.assertTrue(rain.size()==12 && rain.stream().allMatch(v->v.from().y>v.to().y)
                                    && rain.stream().map(AbilityVfxPayload::started).distinct().count()==4
                                    && effects(uaActor,6,AbilityVfxGeometry.PILLAR).isEmpty(),
                                    "Auto four descending showers, manual no late rain");
                            var flights=effects(autoActor,6,AbilityVfxGeometry.FLIGHT);
                            for (var root:autoRoots) h.assertTrue(flights.stream().anyMatch(v->v.from().distanceTo(root)<.001),
                                    "Real ground sword start "+root);
                            h.assertTrue(EmbeddedSwords.count(autoActor)==1,"Outside sword remains");
                        }

                        if (age == 85) {
                            var rounds = effects(ebFullActor,5,AbilityVfxGeometry.BURST);
                            var fullEdges = effects(ebFullActor,5,AbilityVfxGeometry.TRAIL);
                            h.assertTrue(fullEdges.stream().allMatch(edge ->
                                    AbilityVfxGeometry.build(edge,1,true).stream().anyMatch(q ->
                                            q.a().y>edge.from().y+1 && q.color()==0xFFD987))
                                    && effects(ebFullActor,5,AbilityVfxGeometry.SEAL).stream()
                                    .noneMatch(v -> v.life()==5),
                                    "Low detail retains gold stake caps and never draws extra pulse swords");
                            long caps = fullEdges.stream().flatMap(v->AbilityVfxGeometry.build(v,1,true).stream())
                                    .filter(q->q.color()==0xFFD987 && q.a().y>fullEdges.getFirst().from().y+1).count();
                            h.assertTrue(caps==16,"One two-bar cap per stake: "+caps);
                            h.assertTrue(rounds.size()==4 && rounds.get(0).started()==fullEdges.getFirst().started()+20
                                    && rounds.get(3).started()==fullEdges.getFirst().started()+80
                                    && rounds.get(3).life()<=4 && fullEdges.stream().allMatch(e -> ended(ebFullActor,e))
                                    && effects(ebEarlyActor,5,AbilityVfxGeometry.BURST).size()==1
                                    && effects(partial,5,AbilityVfxGeometry.BURST).size()==1
                                    && effects(ebEarlyActor,5,AbilityVfxGeometry.TRAIL).stream().allMatch(e -> ended(ebEarlyActor,e)),
                                    "Natural completion gives four pulses, W and absorption stop after one without stale edges");
                            for(var owner:List.of(ebFullActor,ebEarlyActor,partial)){
                                var rims=effects(owner,5,AbilityVfxGeometry.SEAL).stream().filter(v->v.angle()==360).toList();
                                h.assertTrue(rims.size()==1 && ended(owner,rims.getFirst()),
                                        "Exactly one circular boundary per cast, removed on expiry or early collapse");
                                var rim=rims.getFirst();
                                var mesh=AbilityVfxGeometry.build(rim,12,false);
                                h.assertTrue(mesh.size()>AbilityVfxGeometry.build(rim,12,true).size() && mesh.size()<768
                                        && mesh.stream().allMatch(q->q.material()==0)
                                        && !mesh.equals(AbilityVfxGeometry.build(rim,13,false)),
                                        "Moving jade border fits its budget and never duplicates planted swords");
                            }
                            LingyuanModelChecks.exportArray(effects.stream().filter(v->v.owner()==ebFullActor.getId()).toList());
                            h.assertTrue(ebSlowObserved[0], "E-B pulses apply 25% slow");
                            near(BASE_HP - ebFullEnemy.getHealth(), 175.2, 0.2,
                                    "Uninterrupted E-B delivers all 4 pulses (4*43.8 = 175.2)");
                            near(ebEarlyEnemy.getHealth(), ebEarlyAfterW[0], 0.01,
                                    "E-B stops pulsing early when <2 formation swords remain (0 further pulses after W pull)");
                        }

                        if (age == 79) {
                            h.assertTrue(PlayerDataProvider.get(expire).getBuff(SwordResonanceSkill.READY_BUFF) > 0,
                                    "Three blades keep the edge through tick 79");
                        }
                        if (age == 80) {
                            h.assertTrue(PlayerDataProvider.get(expire).getBuff(SwordResonanceSkill.READY_BUFF) == 0
                                    && ModShieldSystem.value(expire) == 0
                                    && !sounds.getOrDefault(expire, List.of()).contains("entity.player.attack.crit")
                                    && java.util.Collections.frequency(sounds.getOrDefault(pbActor, List.of()),
                                            "entity.player.attack.crit") == 1,
                                    "Only the consumed edge sounds once, expiry is silent at tick 80");
                        }
                        // 160 real-tick embedded sword expiry (independent of ActionTime 0.5x)
                        if (age == 159) {
                            h.assertTrue(EmbeddedSwords.count(lifeActor) == 6
                                    && PlayerDataProvider.get(lifeActor).getFlyingSwords() == 6,
                                    "Embedded swords remain alive at real tick 159");
                        }
                        if (age == 160) {
                            h.assertTrue(activeIds.stream().allMatch(id->markers.stream()
                                    .anyMatch(v->v.instance()==id && v.radius()==0)), "Expired swords explicitly retire");
                            h.assertTrue(EmbeddedSwords.count(lifeActor) == 0
                                    && PlayerDataProvider.get(lifeActor).getFlyingSwords() == 0,
                                    "Embedded swords expire at real tick 160 regardless of ActionTime 0.5x");
                        }

                        if (age == FINISH_TICK) {
                            h.assertTrue(effects(uaActor,6,AbilityVfxGeometry.TRAIL).isEmpty()
                                    && effects(same.owner(),3,AbilityVfxGeometry.BEAM).isEmpty(),"No independent lock lines");
                            trace("two",two.owner(),3);
                            trace("split",split.owner(),3);
                            trace("intercepted",intercepted.owner(),3);
                            trace("missed",missed.owner(),3);
                            trace("same",same.owner(),3);
                            trace("redirect",wRedirActor,3);
                            trace("wall",wWallActor,3);
                            trace("wind",wWindActor,3);
                            trace("slow",slowActor,3);
                            trace("manual",uaActor,6);
                            trace("auto",autoActor,6);
                            cleanup();
                            System.out.println("[MYRIAD-LINGYUAN-SWORDS] PASS: 6 FIFO/160t/U-A 8 cap, clear/switch/death cleanup, P-A 3rd basic wave+sword, P-B +18% ms + >=3 recall arc/shield/W-40t, Q start+behind-hero 2 swords + lock Q-30%, W 0-block/55% repeat/root/shield+DR/W->Q redirect/wall+WindWall stop, E-A 3 behind-hero/WindWall no-embed, E-B 4 swords + early stop <2, U-A 8 cap+recast converge root, U-B 0-base/+60% 4.5w stun/interrupt 0-consume");
                            h.succeed();
                        }
                    } catch (Throwable failure) {
                        cleanup();
                        throw failure;
                    }
                });
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private List<AbilityVfxPayload> heavenStunCues(ServerPlayer owner) {
        return effects(owner, 7, AbilityVfxGeometry.BURST).stream()
                .filter(v -> v.anchor() >= 0 && v.angle() == com.myriad.character.skills.lingyuan.HeavenSwordSkill.STUN_TICKS)
                .toList();
    }

    private static double footprintWidth(AbilityVfxPayload p, float age, boolean reduced) {
        var xs = AbilityVfxGeometry.build(p, age, reduced).stream()
                .filter(q -> q.material() == 0 && q.a().y < p.from().y + 0.15 && q.b().y < p.from().y + 0.15
                        && q.c().y < p.from().y + 0.15 && q.d().y < p.from().y + 0.15)
                .flatMap(q -> java.util.stream.Stream.of(q.a(), q.b(), q.c(), q.d()))
                .mapToDouble(v -> v.x - p.from().x)
                .summaryStatistics();
        return xs.getMax() - xs.getMin();
    }

    private void verifyHeavenSword(ServerPlayer owner, Vec3 origin, int expectedAbsorbed, boolean enhanced,
            ServerPlayer center, ServerPlayer wide, double expectedDmg) {
        double expectedWidth = enhanced ? 4.5 : 3.0;
        double expectedRadius = expectedWidth / 2.0;
        Vec3 expectedEnd = origin.add(0, 0, 15.0);
        Vec3 sky = origin.add(0, 4.5, 0);

        if (center != null) {
            near(BASE_HP - center.getHealth(), expectedDmg, 0.25, "U-B center dmg for " + expectedAbsorbed + " swords");
            h.assertTrue(PlayerDataProvider.get(center).getBuff("g1_stun") == (enhanced ? 16 : 0),
                    "U-B center stun for " + expectedAbsorbed + " swords");
        }
        if (wide != null) {
            near(BASE_HP - wide.getHealth(), enhanced ? expectedDmg : 0.0, 0.25,
                    "U-B wide x=1.95 dmg for " + expectedAbsorbed + " swords");
            h.assertTrue(PlayerDataProvider.get(wide).getBuff("g1_stun") == (enhanced ? 16 : 0),
                    "U-B wide stun for " + expectedAbsorbed + " swords");
        }

        // Verify locked strip heading (+Z, 15b), width (3.0 vs 4.5), and no hijacked BEAM fissures
        var arc = effects(owner, 7, AbilityVfxGeometry.ARC).getFirst();
        var impactBeams = effects(owner, 7, AbilityVfxGeometry.BEAM);
        h.assertTrue(impactBeams.size() == 1,
                "Only the single ground fissure BEAM should be emitted, not sword gather streams; got=" + impactBeams.size());
        var fissure = impactBeams.getFirst();
        for (var v : List.of(arc, fissure)) {
            near(v.from().distanceTo(origin), 0, 0.01, "Locked strip origin");
            near(v.to().distanceTo(expectedEnd), 0, 0.01, "Locked strip 15b +Z endpoint");
            near(v.radius(), expectedRadius, 0.001, "Strip half-width matches absorbed count " + expectedAbsorbed);
            for (boolean reduced : List.of(false, true)) {
                double meshWidth = footprintWidth(v, 1.0f, reduced);
                h.assertTrue(Math.abs(meshWidth - expectedWidth) < 0.35,
                        "Rendered ground strip width expected~" + expectedWidth + " actual=" + meshWidth
                                + " kind=" + v.kind() + " low=" + reduced);
            }
        }
        // Verify gather preview TRAILs (no sword models) vs ascending fusion FLIGHTs (with sword models)
        var flights = effects(owner, 7, AbilityVfxGeometry.FLIGHT);
        // Replay the client skill epoch in receive order. A skill cancel invalidates all prior kinds.
        var visible = new ArrayList<AbilityVfxPayload>();
        for (var packet : effects) {
            if (packet.owner()!=owner.getId() || packet.variant()!=7) continue;
            if (packet.kind()==AbilityVfxGeometry.CANCEL && packet.angle()==1) visible.clear();
            if (packet.kind()==AbilityVfxGeometry.FLIGHT) visible.add(packet);
        }
        h.assertTrue(visible.size()==expectedAbsorbed, "Fusion must survive gather cancellation: "+visible.size());
        h.assertTrue(flights.size() == expectedAbsorbed,
                "Expected " + expectedAbsorbed + " ascending fusion flights, got=" + flights.size());
        for (var fl : flights) {
            near(fl.to().distanceTo(sky), 0, 0.01, "Fusion flight converges overhead into giant sword pivot");
            h.assertTrue(fl.from().y < sky.y - 2.0, "Fusion ascends distinctly from ground root");
            h.assertTrue(com.myriad.character.skills.lingyuan.HeavenSwordVfx.owns(fl),
                    "HeavenSwordVfx owns fusion flight");
            var mesh = AbilityVfxGeometry.build(fl, 1.5f, false);
            h.assertTrue(mesh.stream().anyMatch(q -> q.material() == AbilityVfxMaterials.LINGYUAN_PIXEL_MODEL),
                    "Actual absorption flight renders a sword silhouette");
            for (var q : mesh) for (var pt : List.of(q.a(), q.b(), q.c(), q.d()))
                h.assertTrue(com.myriad.character.skills.lingyuan.HeavenSwordVfx.bounds(fl).contains(pt),
                        "Fusion flight bounds contain vertices");
        }
        for (var preview : effects(owner, 7, AbilityVfxGeometry.TRAIL)) {
            near(preview.to().distanceTo(sky), 0, 0.01, "Gather preview targets overhead sky pivot");
            h.assertTrue(com.myriad.character.skills.lingyuan.HeavenSwordVfx.owns(preview),
                    "HeavenSwordVfx owns gather preview");
            var mesh = AbilityVfxGeometry.build(preview, 1.0f, false);
            h.assertTrue(!mesh.isEmpty()
                    && mesh.stream().noneMatch(q -> q.material() == AbilityVfxMaterials.LINGYUAN_PIXEL_MODEL),
                    "Gather preview shows eligibility without sword model");
        }
        // Stun cues: exactly one per hit target iff enhanced
        var stunCues = heavenStunCues(owner);
        int expectedStuns = enhanced ? ((center != null ? 1 : 0) + (wide != null ? 1 : 0)) : 0;
        h.assertTrue(stunCues.size() == expectedStuns,
                "Stun cue count expected=" + expectedStuns + " actual=" + stunCues.size());
        if (enhanced) {
            for (var cue : stunCues) {
                h.assertTrue(!AbilityVfxGeometry.build(cue, 1.0f, true).isEmpty(),
                        "Enhanced stun cue renders at reduced detail");
            }
        }
        h.assertTrue(heard("lingyuan_heaven_sweep", origin) == 1
                && heard("combat_impact_structure", origin.add(0, 0, 7.5)) == 1,
                "Completed U-B plays sweep and landing sound once each");
    }

    private void trace(String scenario,ServerPlayer owner,int variant) {
        var contacts=effects(owner,variant,AbilityVfxGeometry.BURST);
        var paths=effects(owner,variant,AbilityVfxGeometry.FLIGHT);
        Vec3 origin=paths.getFirst().from();
        for (var path:paths) {
            h.assertTrue(com.myriad.character.ability.AbilityVisualLifetime.expired(path,owner.level().getGameTime()),
                    "No residual flight after settlement");
            var targets=contacts.stream().filter(v->v.instance()==path.instance() && v.started()==path.started())
                    .map(hitTargets::get).toList();
            Vec3 a=path.from().subtract(origin), b=path.to().subtract(origin);
            System.out.printf(java.util.Locale.ROOT,"[LY-SEG] %s %d %d %.3f,%.3f,%.3f %.3f,%.3f,%.3f %s%n",
                    scenario,path.instance(),path.started(),a.x,a.y,a.z,b.x,b.y,b.z,targets);
        }
    }

    private record RecallCase(ServerPlayer owner,List<ServerPlayer> targets) {}

    private RecallCase recallCase(int[] swords,boolean wall,int... targets) {
        Vec3 pos=arena();
        var owner=hero(pos,"lingyuan",Faction.GUARDIAN,true);
        learn(owner,2,3);
        if (wall) buildWall(pos,2,2,8,8,0,2);
        for (int x:swords) EmbeddedSwords.embedAt(owner,pos.add(x,0,10));
        var enemies=new ArrayList<ServerPlayer>();
        for (int x:targets) enemies.add(hero(pos.add(x,0,5),"shuo",Faction.DESTRUCTION,true));
        return new RecallCase(owner,enemies);
    }

    private void checkLock(ServerPlayer owner,int variant,ServerPlayer target,int count) {
        var bursts=effects(owner,variant,AbilityVfxGeometry.BURST);
        var locks=bursts.stream().filter(v->v.anchor()==target.getId() && v.angle()==3).toList();
        h.assertTrue(locks.size()==(count>=3?1:0)
                && PlayerDataProvider.get(target).getBuff("g1_root")== (count>=3?24:0),
                "Only qualifying target shows one lock at "+count+" hits");
        var contacts=bursts.stream().filter(v->v.instance()>0 && v.from().distanceTo(target.position().add(0,.66,0))<.001).toList();
        h.assertTrue(contacts.size()==count && contacts.stream().map(AbilityVfxPayload::instance).distinct().count()==count,
                "One contact per sword per target, expected "+count+" got "+contacts.size());
        for (var hit:contacts) h.assertTrue(effects(owner,variant,AbilityVfxGeometry.FLIGHT).stream()
                .anyMatch(v->v.instance()==hit.instance() && v.started()==hit.started()),"Matched settlement segment");
        if (!locks.isEmpty()) h.assertTrue(locks.getFirst().started()==contacts.get(2).started()
                && !AbilityVfxGeometry.build(locks.getFirst(),1,true).isEmpty(),"Visible lock on third contact");
    }

    private AbilityVfxPayload domain(ServerPlayer p) {
        return effects(p,6,AbilityVfxGeometry.SEAL).stream().filter(v->v.life()==80).findFirst().orElseThrow();
    }

    private void checkDomain(ServerPlayer p,int count,int elapsed) {
        var field=domain(p);
        h.assertTrue(ended(p,field) && EmbeddedSwords.cap(p)==6,"End field instance and restore capacity");
        var flights=effects(p,6,AbilityVfxGeometry.FLIGHT);
        h.assertTrue(flights.size()==count && flights.stream().allMatch(v->v.started()==field.started()+elapsed
                && v.to().distanceTo(field.from().add(0,.79,0))<.001 && v.life()<=4 && !ended(p,v)),
                "Convergence ends at stationary domain center on settlement tick "+elapsed);
    }

    private Vec3 arena() {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 4) * 34, 76 + (idx / 4) * 18, 6));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -8; x <= 10; x++) {
            for (int z = -4; z <= 18; z++) {
                for (int y = -1; y <= 4; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private void buildWall(Vec3 origin, int xMin, int xMax, int zMin, int zMax, int yMin, int yMax) {
        BlockPos base = BlockPos.containing(origin);
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                for (int y = yMin; y <= yMax; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                }
            }
        }
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket event
                        && event.payload() instanceof AbilityVfxPayload cue && cue.owner()==p.getId() && cue.theme()==5
                        && !cue.personal()) {
                    effects.add(cue);
                    if (cue.kind()==AbilityVfxGeometry.BURST && cue.instance()>0) {
                        actors.stream().filter(actor->actor.position().add(0,.66,0).distanceTo(cue.from())<.001)
                                .findFirst().ifPresent(actor->hitTargets.put(cue,actor.getId()));
                    }
                }
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload v && v.theme()==5 && v.variant()==3
                        && v.kind()==AbilityVfxGeometry.SEAL && v.instance()>0) markers.add(v);
                if (packet instanceof net.minecraft.network.protocol.game.ClientboundSoundPacket sound) {
                    sounds.computeIfAbsent(p, ignored -> new ArrayList<>()).add(sound.getSound().value().location().getPath());
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(1);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(p, data);
        data.setModMaxHealth(BASE_HP);
        data.setModHealthInitialized(true);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(BASE_HP);
        p.setHealth(BASE_HP);
        data.setMana(700);
        p.getAttribute(ModAttributes.CRIT_CHANCE).removeModifiers();
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        p.setNoGravity(true);
        p.setPos(at);
        p.setOnGround(true);
        p.setYRot(0);
        p.setXRot(0);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        if (addToLevel) {
            h.getLevel().addNewPlayer(p);
            levelPlayers.add(p);
        }
        actors.add(p);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node("lingyuan", idx).getId(), 1);
        }
    }

    private static void aimGround(ServerPlayer p, double distance) {
        p.setYRot(0);
        p.setXRot((float) Math.toDegrees(Math.atan2(p.getEyeHeight(), distance)));
    }

    private float basic(ServerPlayer actor, LivingEntity target) {
        try {
            Field ticker = LivingEntity.class.getDeclaredField("attackStrengthTicker");
            ticker.setAccessible(true);
            ticker.setInt(actor, 200);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        actor.setOnGround(true);
        actor.fallDistance = 0;
        actor.getRandom().setSeed(689L);
        target.damageCooldownTime = 0;
        float before = target.getHealth();
        actor.attack(target);
        return before - target.getHealth();
    }

    private static double speedRatio(LivingEntity e) {
        var attr = e.getAttribute(Attributes.MOVEMENT_SPEED);
        return attr.getValue() / attr.getBaseValue();
    }

    private void near(double actual, double expected, double tolerance, String label) {
        h.assertTrue(Math.abs(actual - expected) <= tolerance,
                label + " expected=" + expected + " actual=" + actual);
    }

    private void cleanup() {
        done = true;
        com.myriad.game.GameTestSounds.removeListener(landingListener);
        for (ServerPlayer p : actors) {
            AbilityRuntime.clear(p);
            ActionTime.clearTarget(p.getUUID());
            ModShieldSystem.clearFor(p);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            if (levelPlayers.contains(p) && h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
                h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            } else if (!p.isRemoved()) {
                p.discard();
            }
        }
        actors.clear();
        levelPlayers.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }
}
