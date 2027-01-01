package com.myriad.game.hero.casters;

import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.StaffHandCues;
import com.myriad.character.skills.qingluo.HerbVfxGeometry;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.character.skills.qingluo.HerbalEssenceSkill;
import com.myriad.character.skills.qingluo.LifeThreadSkill;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.character.skills.qingluo.VerdantDewSkill;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.Faction;
import com.myriad.game.GameTestSounds;
import net.minecraft.sounds.SoundEvents;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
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
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/** Comprehensive server GameTest for Qingluo Issues #290 (SpiritBuds/P-A/P-B) & #291 (W/Q/E-B). */
public final class QingluoBudChecks {
    private static final float BASE_HP = 1000f;
    private static final int FINISH_TICK = 315;

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final boolean prevNaturalRegen;
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final List<Entity> spawnedEntities = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final List<GameTestSounds.PlayedSound> sounds = new ArrayList<>();
    private final java.util.function.Consumer<GameTestSounds.PlayedSound> listener = sounds::add;
    private long soundsAt(ServerPlayer player, net.minecraft.sounds.SoundEvent sound) {
        return sounds.stream().filter(e -> e.getSound().value() == sound
                && e.getPosition().distanceToSqr(player.position()) < .1).count();
    }
    private final List<AbilityVfxPayload> ownerEffects = new ArrayList<>();
    private long effects(ServerPlayer owner, int variant, int kind, int angle) {
        return ownerEffects.stream().filter(e -> e.owner() == owner.getId() && e.variant() == variant
                && e.kind() == kind && e.angle() == angle).count();
    }
    private int arenaIndex;
    private boolean done;

    private QingluoBudChecks(GameTestHelper h) {
        this.h = h;
        this.prevNaturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new QingluoBudChecks(h).start();
    }

    private void start() {
        GameTestSounds.addListener(listener);
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());

        try {
            // --- A0 (#290): FIFO 4th-bud eviction, 6b combat damage absorption, 5s natural ripeness,
            // ripe enemy stomp bloom, and 15s (300t) expiry.
            Vec3 o0 = arena();
            ServerPlayer a0 = hero(o0, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a0Ally = hero(o0.add(0, 0, 7), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a0Enemy = hero(o0.add(0, 0, 12), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a0ExpireOwner = hero(o0.add(-8, 0, 0), "qingluo", Faction.GUARDIAN, true);
            learn(a0, 2, 3);
            learn(a0ExpireOwner, 2, 3);
            SpiritBuds.Bud b0First = SpiritBuds.spawn(a0, o0.add(-6, 0, 0), 0f);
            SpiritBuds.spawn(a0, o0.add(0, 0, 5), 0f);
            SpiritBuds.spawn(a0, o0.add(5, 0, 0), 0f);
            SpiritBuds.spawn(a0, o0.add(0, 0, -5), 0f);
            h.assertTrue(SpiritBuds.count(a0) == 3
                    && SpiritBuds.snapshot(a0).stream().noneMatch(b -> b.id.equals(b0First.id)),
                    "FIFO caps Spirit Buds at 3 and evicts oldest");
            SpiritBuds.clear(a0);
            SpiritBuds.Bud combatBud = SpiritBuds.spawn(a0, o0.add(0, 0, 6), 0f);
            SpiritBuds.Bud naturalBud = SpiritBuds.spawn(a0, o0.add(0, 0, -6), 0f);
            a0Enemy.setPos(o0.add(0, 0, 10));
            SpiritBuds.onCombatDamage(a0Enemy, a0Ally, 200f);
            h.assertTrue(combatBud.growth >= 49.9f && naturalBud.growth < 1f,
                    "Combat damage within 6b accelerates bud growth (+25/100 dmg): " + combatBud.growth);
            SpiritBuds.spawn(a0ExpireOwner, o0.add(-8, 0, -4), 0f);

            // --- A1 (#290): 10t ally pickup grace, 20t enemy stomp grace, unripe vs ripe ally pickup
            // (full HP no-cleanse vs full HP needs-cleanse vs injured), enemy stomp unripe.
            Vec3 o1 = arena();
            ServerPlayer a1 = hero(o1, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a1Ally = hero(o1.add(0, 0, 4.3), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a1FullAlly = hero(o1.add(-4.2, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a1Enemy = hero(o1.add(4.4, 0, 0), "shuo", Faction.DESTRUCTION, true);
            learn(a1, 2, 3);
            a1Ally.setHealth(300f);
            a1FullAlly.setHealth(a1FullAlly.getMaxHealth());
            SpiritBuds.Bud a1UnripeAlly = SpiritBuds.spawn(a1, o1.add(0, 0, 4), 0f);
            SpiritBuds.Bud a1FullRipe = SpiritBuds.spawn(a1, o1.add(-4, 0, 0), 100f);
            SpiritBuds.Bud a1EnemyUnripe = SpiritBuds.spawn(a1, o1.add(4, 0, 0), 0f);

            // --- A2 (#291): W empty ground planting, hit first enemy (root + 3b splash heal + 40% bud),
            // wind-wall block (no bud).
            Vec3 o2 = arena();
            ServerPlayer a2Hit = hero(o2, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a2Target = hero(o2.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a2SplashAlly = hero(o2.add(2, 0, 5), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a2Miss = hero(o2.add(-8, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a2Solid = hero(o2.add(-4, 0, 0), "qingluo", Faction.GUARDIAN, true);
            learn(a2Solid, 3);
            for (int y = 0; y < 3; y++) {
                setBlock(BlockPos.containing(o2.add(-4, y, 4)), Blocks.STONE.defaultBlockState());
            }
            ServerPlayer a2Wind = hero(o2.add(8, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a2WallOwner = hero(o2.add(9.5, 0, 4), "sulan", Faction.DESTRUCTION, true);
            learn(a2Hit, 2, 3);
            learn(a2Miss, 2, 3);
            learn(a2Wind, 2, 3);
            a2SplashAlly.setHealth(400f);
            face(a2Hit, a2Target.position());
            a2Miss.setYRot(0); a2Miss.setXRot(0);
            a2Wind.setYRot(0); a2Wind.setXRot(0);
            face(a2WallOwner, o2.add(9.5, 0, 0));
            WindWallSystem.createWall(a2WallOwner, PlayerDataProvider.get(a2WallOwner), 60, false);

            // --- A3 (#291): Q dual-mode crosshair cue (g2_qingluo_q_aim == 1 bud / 2 ally / 0 self),
            // ally blocking bud, bud stomped before cast, bloom 4.5b cleanse/root + 2s CD refund, direct heal +50% growth.
            Vec3 o3 = arena();
            ServerPlayer a3 = hero(o3, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a3Ally = hero(o3.add(0, 0, 5), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a3Enemy = hero(o3.add(4.0, 0, 5), "shuo", Faction.DESTRUCTION, true);
            learn(a3, 2, 3);
            a3Ally.setHealth(300f);
            SpiritBuds.Bud a3Bud = SpiritBuds.spawn(a3, o3.add(2, 0, 5), 0f);
            face(a3, a3Ally.position());

            // --- A4 (#291): E-B LifeThread: 4s shield, 1s periodic heal, 60% remote bloom relay & dedup
            // when linked ally already inside 4.5b bloom, exact 30% vs <30% auto-rescue nearest bud,
            // break on >15b / wall LOS / death.
            Vec3 o4 = arena();
            ServerPlayer a4 = hero(o4, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a4Ally = hero(o4.add(0, 0, 4), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a4Wall = hero(o4.add(10, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a4WallAlly = hero(o4.add(10, 0, 6), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a4Range = hero(o4.add(-10, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a4RangeAlly = hero(o4.add(-10, 0, 6), "shuo", Faction.GUARDIAN, true);
            learn(a4, 2, 3, 5);
            learn(a4Wall, 2, 3, 5);
            learn(a4Range, 2, 3, 5);
            a4Ally.setHealth(300f);
            a4WallAlly.setHealth(500f);
            a4RangeAlly.setHealth(500f);
            face(a4, a4Ally.position());
            face(a4Wall, a4WallAlly.position());
            face(a4Range, a4RangeAlly.position());

            // --- A5 (#290): P-A (4s maturity, <60% threshold extra heal/haste/4s ICD, ripe bloom rescue reseed & 8s CD
            // logging exact reseed position relative to caster & ally) & P-B (3 dew cap, non-hero vs hero hit,
            // consumption + 12 mana/stack, AoE heal single consumption).
            Vec3 o5 = arena();
            ServerPlayer a5Pa = hero(o5, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a5PaAlly = hero(o5.add(0, 0, 5), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a5Pb = hero(o5.add(10, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a5PbEnemy = hero(o5.add(10, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a5PbAlly1 = hero(o5.add(10, 0, -3), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a5PbAlly2 = hero(o5.add(12, 0, -3), "shuo", Faction.GUARDIAN, true);
            learn(a5Pa, 0, 2, 3);
            learn(a5Pb, 1, 2, 3);
            SpiritBuds.Bud paGrowBud = SpiritBuds.spawn(a5Pa, o5.add(-5, 0, 0), 0f);
            SpiritBuds.Bud pbGrowBud = SpiritBuds.spawn(a5Pb, o5.add(10, 0, 10), 0f);
            Zombie pbMinion = EntityTypes.ZOMBIE.create(h.getLevel(), EntitySpawnReason.COMMAND);
            if (pbMinion != null) {
                pbMinion.setPos(o5.add(12, 0, 3));
                pbMinion.setNoAi(true);
                pbMinion.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500.0);
                pbMinion.setHealth(500f);
                h.getLevel().addFreshEntity(pbMinion);
                spawnedEntities.add(pbMinion);
            }

            final float[] saved = new float[12];
            long startTick = h.getLevel().getGameTime();
            h.onEachTick(() -> {
                if (done) return;
                try {
                    long age = h.getLevel().getGameTime() - startTick;
                    for (ServerPlayer actor : actors) {
                        if (actor.isAlive()) {
                            PlayerDataProvider.get(actor).tickBuffs();
                            PlayerDataProvider.get(actor).tickCooldowns();
                            AbilityRuntime.tick(actor);
                        }
                    }

                    // --- Tick 1 ---
                    if (age == 1) {
                        // A2: cast W
                        castSkill(a2Hit, 3);
                        castSkill(a2Miss, 3);
                        castSkill(a2Solid, 3);
                        castSkill(a2Wind, 3);

                        // A3: Q aim indicator == 2 (ally) + heal grants +50% growth to nearby bud without full bloom
                        SpiritBuds.tick(a3);
                        h.assertTrue(PlayerDataProvider.get(a3).getBuff("g2_qingluo_q_aim") == 2,
                                "Q aim cue == 2 when aiming visible ally: " + PlayerDataProvider.get(a3).getBuff("g2_qingluo_q_aim"));
                        castSkill(a3, 2);
                        h.assertTrue(a3Bud.growth >= 50f && !a3Bud.isRipe() && SpiritBuds.count(a3) == 1,
                                "Q ally heal grants +50% growth within 3.5b without full bloom: " + a3Bud.growth);

                        // A4: E-B shield + 60% remote bloom relay + dedup when inside 4.5b
                        castSkill(a4, 5);
                        h.assertTrue(ModShieldSystem.value(a4Ally) > 0f, "E-B grants 4s shield on cast");
                        var slowCtx = AbilityRuntime.context(a4, FirstGroupSkills.node("qingluo", 2));
                        slowCtx.slow(a4Ally, 0.30f, 60);
                        SpiritBuds.Bud remoteBud = SpiritBuds.spawn(a4, o4.add(0, 0, 12), 100f);
                        float hpBeforeRelay = a4Ally.getHealth();
                        SpiritBuds.forceBloom(slowCtx, remoteBud);
                        float relayHeal = a4Ally.getHealth() - hpBeforeRelay;
                        float expectedRelay = SpiritBuds.bloomBaseHeal(a4) * SpiritBuds.THREAD_RELAY_RATIO;
                        h.assertTrue(Math.abs(relayHeal - expectedRelay) < 1.0f && !AbilityRuntime.isSlowed(a4Ally),
                                "E-B relays 60% bloom heal & cleanses slow: got=" + relayHeal + " exp=" + expectedRelay);
                        // Dedup check: ripe bud right next to linked ally (inside 4.5b) -> only 100%, NOT 160%!
                        SpiritBuds.Bud nearBud = SpiritBuds.spawn(a4, o4.add(0, 0, 6), 100f);
                        float hpBeforeDedup = a4Ally.getHealth();
                        SpiritBuds.forceBloom(slowCtx, nearBud);
                        float dedupHeal = a4Ally.getHealth() - hpBeforeDedup;
                        float expectedFull = SpiritBuds.bloomBaseHeal(a4);
                        h.assertTrue(Math.abs(dedupHeal - expectedFull) < 1.0f,
                                "E-B deduplicates bloom heal when linked ally is inside 4.5b: got=" + dedupHeal + " exp=" + expectedFull);
                        // Exact 30% HP must NOT auto-rescue (strict < 30%)
                        SpiritBuds.spawn(a4, o4.add(0, 0, 12), 0f);
                        a4Ally.setHealth(a4Ally.getMaxHealth() * 0.30f);
                        saved[0] = a4Ally.getHealth();

                        // Also cast wall & range break E-B links
                        castSkill(a4Wall, 5);
                        castSkill(a4Range, 5);
                        saved[8] = a4WallAlly.getHealth();
                        saved[9] = a4RangeAlly.getHealth();

                        // A5 P-B: non-hero hit vs hero hit (+20% within 18b) & 4t ICD (hits 2/3 spaced at ages 6 & 11)
                        if (pbMinion != null) {
                            AbilityRuntime.hit(a5Pb, pbMinion, 20f, true, "", true, 0);
                            h.assertTrue(pbGrowBud.growth < 1.0f
                                    && PlayerDataProvider.get(a5Pb).getBuff("g2_qingluo_pb_stacks") == 1,
                                    "P-B non-hero hit stores 1 dew without growing buds: stacks="
                                            + PlayerDataProvider.get(a5Pb).getBuff("g2_qingluo_pb_stacks") + " growth=" + pbGrowBud.growth);
                        }
                        // Same-tick hit respects 4t ICD (still 1 stack if minion hit already fired)
                        AbilityRuntime.hit(a5Pb, a5PbEnemy, 20f, true, "", true, 0);
                        int stacksAfterTick1 = PlayerDataProvider.get(a5Pb).getBuff("g2_qingluo_pb_stacks");
                        h.assertTrue(stacksAfterTick1 == 1,
                                "P-B 4t ICD prevents same-tick double stack: stacks=" + stacksAfterTick1);

                        // A5 P-A: <60% threshold extra heal & haste (15%) + 4s ICD
                        var paCtx = AbilityRuntime.context(a5Pa, FirstGroupSkills.node("qingluo", 2));
                        double paBaseMs = a5PaAlly.getAttributeValue(Attributes.MOVEMENT_SPEED);
                        float paMax = a5PaAlly.getMaxHealth();
                        float paStart = paMax * 0.50f;
                        a5PaAlly.setHealth(paStart); // 50% < 60%
                        paCtx.heal(a5PaAlly, 10f);
                        float afterFirstPa = a5PaAlly.getHealth();
                        h.assertTrue(Math.abs(afterFirstPa - paStart - 23.5f) < .01f
                                && a5PaAlly.getAttributeValue(Attributes.MOVEMENT_SPEED) > paBaseMs * 1.10,
                                "P-A <60% heal triggers extra heal & 15% haste: start=" + paStart + " max=" + paMax + " after=" + afterFirstPa);
                        a5PaAlly.setHealth(paStart);
                        paCtx.heal(a5PaAlly, 10f);
                        h.assertTrue(Math.abs(a5PaAlly.getHealth() - (paStart + 10f)) < 1.0f,
                                "P-A 4s ICD prevents back-to-back extra heal: hp=" + a5PaAlly.getHealth());
                    }

                    // --- Tick 2: Verify exact 30% did NOT rescue, then drop to 25% for auto-rescue ---
                    if (age == 2) {
                        h.assertTrue(SpiritBuds.count(a4) == 1 && Math.abs(a4Ally.getHealth() - saved[0]) < 1.0f,
                                "E-B exact 30% HP does NOT auto-rescue (strict <30%): count=" + SpiritBuds.count(a4));
                        a4Ally.setHealth(a4Ally.getMaxHealth() * 0.25f);
                        saved[1] = a4Ally.getHealth();
                    }
                    if (age == 3) {
                        float expectedAuto = SpiritBuds.bloomBaseHeal(a4) * .60f;
                        h.assertTrue(Math.abs(a4Ally.getHealth() - saved[1] - expectedAuto) < 1.0f && SpiritBuds.count(a4) == 0,
                                "E-B <30% HP auto-detonates nearest bud for 60% bloom heal: got="
                                        + (a4Ally.getHealth() - saved[1]) + " exp=" + expectedAuto);
                        SpiritBuds.spawn(a4, o4.add(0, 0, 11), 0f);
                        a4Ally.setHealth(100f);
                        // Place stone wall between a4Wall & a4WallAlly, and move a4RangeAlly > 15b away
                        for (int dx = -1; dx <= 1; dx++) {
                            for (int dy = 0; dy <= 2; dy++) {
                                setBlock(BlockPos.containing(o4.add(10 + dx, dy, 3)), Blocks.STONE.defaultBlockState());
                            }
                        }
                        a4RangeAlly.setPos(o4.add(-10, 0, 17)); // >15b break
                        // Record periodic heal baseline before tick 21
                        saved[2] = a4Ally.getHealth();
                    }

                    if (age == 4) {
                        h.assertTrue(SpiritBuds.count(a4) == 1 && a4Ally.getHealth() == 100f,
                                "A second low-HP event cannot spend a second bud on the same tether");
                        h.assertTrue(effects(a4, 5, AbilityVfxGeometry.BEAM, HerbVfxGeometry.ANGLE_THREAD_RESCUE) == 1
                                && effects(a4, 5, AbilityVfxGeometry.BEAM, HerbVfxGeometry.ANGLE_THREAD_RELAY) == 1,
                                "Relay and single rescue produce distinct packets");
                        h.assertTrue(soundsAt(a4Wall, SoundEvents.AMETHYST_BLOCK_BREAK) == 1
                                        && soundsAt(a4Range, SoundEvents.AMETHYST_BLOCK_BREAK) == 1,
                                "Wall and range breaks each play one snap");
                    }
                    if (age == 26) {
                        a4RangeAlly.setPos(o4.add(-10, 0, 5));
                        face(a4Range, a4RangeAlly.position());
                        PlayerDataProvider.get(a4Range).clearSkillCooldowns();
                        castSkill(a4Range, 5);
                        a4RangeAlly.setHealth(0);
                    }
                    if (age == 27) {
                        h.assertTrue(soundsAt(a4Range, SoundEvents.AMETHYST_BLOCK_BREAK) == 2,
                                "Ally death immediately breaks the new link");
                    }
                    if (age == 81) {
                        saved[10] = a4Ally.getHealth();
                        h.assertTrue(effects(a4, 5, AbilityVfxGeometry.CHARGE, StaffHandCues.STOP) == 1
                                && effects(a4, 5, AbilityVfxGeometry.CANCEL, 2) == 1,
                                "Natural tether completion retires the beam and stops the staff exactly once");
                        h.assertTrue(soundsAt(a4, SoundEvents.AMETHYST_BLOCK_BREAK) == 0,
                                "Natural completion has no early break sound");
                    }
                    if (age == 100) {
                        PlayerDataProvider.get(a4).clearSkillCooldowns();
                        face(a4, a4Ally.position());
                        castSkill(a4, 5);
                        a4.setHealth(0);
                        AbilityRuntime.tick(a4);
                        h.assertTrue(effects(a4, 5, AbilityVfxGeometry.CHARGE, StaffHandCues.STOP) == 2,
                                "Caster death cancels the live tether");
                    }
                    if (age == 102) {
                        h.assertTrue(a4Ally.getHealth() == saved[10], "Natural completion stops periodic healing");
                    }
                    // --- Tick 5: A1 grace checks (age 5 < 10t ally grace, < 20t enemy grace) ---
                    if (age == 5) {
                        h.assertTrue(SpiritBuds.snapshot(a1).contains(a1UnripeAlly),
                                "Ally pickup grace prevents consumption before 10t");
                        h.assertTrue(SpiritBuds.snapshot(a1).contains(a1EnemyUnripe),
                                "Enemy stomp grace prevents destruction before 20t");
                        saved[3] = a1Ally.getHealth(); // record pre-pickup HP before age 10!
                    }

                    // --- Tick 6 & 11 & 16: A5 P-B hero hits spaced past 4t ICD -> +20% growth & cap 3 & AoE single consumption ---
                    if (age == 6) {
                        AbilityRuntime.hit(a5Pb, a5PbEnemy, 20f, true, "", true, 0);
                        h.assertTrue(pbGrowBud.growth >= 20f,
                                "P-B hero hit adds +20% to buds within 18b: " + pbGrowBud.growth);
                        h.assertTrue(PlayerDataProvider.get(a5Pb).getBuff("g2_qingluo_pb_stacks") == 2,
                                "P-B stores 2nd dew stack after 4t ICD: " + PlayerDataProvider.get(a5Pb).getBuff("g2_qingluo_pb_stacks"));
                    }
                    if (age == 11) {
                        AbilityRuntime.hit(a5Pb, a5PbEnemy, 20f, true, "", true, 0);
                    }
                    if (age == 16) {
                        AbilityRuntime.hit(a5Pb, a5PbEnemy, 20f, true, "", true, 0);
                        h.assertTrue(PlayerDataProvider.get(a5Pb).getBuff("g2_qingluo_pb_stacks") == HerbalEssenceSkill.MAX_STACKS,
                                "P-B dew stacks cap at 3: " + PlayerDataProvider.get(a5Pb).getBuff("g2_qingluo_pb_stacks"));
                        var pbCtx = AbilityRuntime.context(a5Pb, FirstGroupSkills.node("qingluo", 2));
                        a5PbAlly1.setHealth(300f);
                        a5PbAlly2.setHealth(300f);
                        PlayerDataProvider.get(a5Pb).setMana(200f);
                        SpiritBuds.Bud pbBloom = SpiritBuds.spawn(a5Pb, o5.add(11, 0, -3), 100f);
                        SpiritBuds.forceBloom(pbCtx, pbBloom);
                        h.assertTrue(soundsAt(a5Pb, SoundEvents.AMETHYST_CLUSTER_BREAK) == 1,
                                "One clear sound for a multi-target bloom");
                        float manaAfter = PlayerDataProvider.get(a5Pb).getMana();
                        h.assertTrue(Math.abs(manaAfter - 236f) < 0.5f
                                && PlayerDataProvider.get(a5Pb).getBuff("g2_qingluo_pb_stacks") == 0,
                                "P-B AoE bloom consumes 3 dew ONCE and refunds 36 mana: mana=" + manaAfter);
                    }

                    if (age == 22) {
                        var data = PlayerDataProvider.get(a5Pb);
                        AbilityRuntime.hit(a5Pb, a5PbEnemy, 20f, true, "", true, 0);
                        var ctx = AbilityRuntime.context(a5Pb, FirstGroupSkills.node("qingluo", 2));
                        float mana = data.getMana();
                        SpiritBuds.forceBloom(ctx, SpiritBuds.spawn(a5Pb, o5.add(-9, 0, -10), 100f));
                        h.assertTrue(data.getBuff("g2_qingluo_pb_stacks") == 1 && data.getMana() == mana
                                && soundsAt(a5Pb, SoundEvents.AMETHYST_CLUSTER_BREAK) == 1,
                                "Empty bloom preserves dew and mana without another clear sound");
                        ctx.shield(a5PbAlly1, 50, 30);
                        h.assertTrue(data.getBuff("g2_qingluo_pb_stacks") == 0 && data.getMana() == mana + 12
                                && soundsAt(a5Pb, SoundEvents.AMETHYST_CLUSTER_BREAK) == 2,
                                "Shield consumes one dew, refunds 12 mana and plays one sound");
                    }
                    // --- Tick 6: A3 Q aim cue == 1 (bud) & bloom + 40t CD refund & ally blocking bud & self-heal cue == 0 ---
                    if (age == 6) {
                        PlayerDataProvider.get(a3).setCooldown("g2_qingluo_n1", 0);
                        a3Ally.setPos(o3.add(-2, 0, 5)); // move ally off aim line to test bud aim
                        face(a3, a3Bud.pos.add(0, 0.55, 0));
                        SpiritBuds.tick(a3);
                        h.assertTrue(PlayerDataProvider.get(a3).getBuff("g2_qingluo_q_aim") == 1,
                                "Q aim cue == 1 when aiming bud within 14b: " + PlayerDataProvider.get(a3).getBuff("g2_qingluo_q_aim"));
                        // Put slow/root on ally and verify bloom cleanses + roots enemy + refunds 40t CD
                        var ctx3 = AbilityRuntime.context(a3, FirstGroupSkills.node("qingluo", 2));
                        ctx3.slow(a3Ally, 0.30f, 60);
                        ctx3.root(a3Ally, 60, false);
                        castSkill(a3, 2);
                        h.assertTrue(!AbilityRuntime.isSlowed(a3Ally) && PlayerDataProvider.get(a3Ally).getBuff("g1_root") == 0,
                                "Q bloom cleanses slow and root within 4.5 blocks");
                        int cdAfter = PlayerDataProvider.get(a3).getCooldown("g2_qingluo_n1");
                        h.assertTrue(SpiritBuds.count(a3) == 0 && cdAfter == 110
                                && PlayerDataProvider.get(a3Enemy).getBuff("g1_root") > 0,
                                "Q aimed at bud blooms (roots enemy) and refunds 40t CD: cd=" + cdAfter);
                        // Aim at empty sky -> cue == 0 (self-heal)
                        a3.setYRot(180); a3.setXRot(-20);
                        SpiritBuds.tick(a3);
                        h.assertTrue(PlayerDataProvider.get(a3).getBuff("g2_qingluo_q_aim") == 0,
                                "Q aim cue == 0 when aiming empty space (self-heal)");
                        // An aligned bud retains priority over the ally, including behind terrain.
                        SpiritBuds.Bud blockedBud = SpiritBuds.spawn(a3, o3.add(0, 0, 8), 0f);
                        a3Ally.setPos(o3.add(0, 0, 4));
                        face(a3, blockedBud.pos.add(0, 0.55, 0));
                        SpiritBuds.tick(a3);
                        int blockedCue = PlayerDataProvider.get(a3).getBuff("g2_qingluo_q_aim");
                        System.out.printf("[MYRIAD-QINGLUO-Q] allyBlockingBud aimCue=%d%n", blockedCue);
                        h.assertTrue(blockedCue == 1,
                                "Q aim cue resolves deterministically with ally & bud aligned: " + blockedCue);
                        setBlock(BlockPos.containing(o3.add(0, 1, 2)), Blocks.STONE.defaultBlockState());
                        h.assertTrue(SpiritBuds.findAimedBud(a3, 14) == blockedBud, "Preserve original bud targeting through terrain");
                        setBlock(BlockPos.containing(o3.add(0, 1, 2)), Blocks.AIR.defaultBlockState());
                        a3Enemy.setPos(blockedBud.pos);
                    }
                    if (age == 27) {
                        h.assertTrue(SpiritBuds.count(a3) == 0 && PlayerDataProvider.get(a3).getBuff("g2_qingluo_q_aim") == 2,
                                "Enemy stomp removes aimed bud and exposes ally cue");
                        a3Ally.setHealth(200);
                        PlayerDataProvider.get(a3).setCooldown("g2_qingluo_n1", 0);
                        castSkill(a3, 2);
                        h.assertTrue(a3Ally.getHealth() >= 245.89f && PlayerDataProvider.get(a3).getCooldown("g2_qingluo_n1") == 150,
                                "Q resolves to ally without bloom refund after stomp");
                    }

                    // --- Tick 13: A1 ally picked up unripe bud at age >= 10t; full HP ally does NOT waste ripe bud ---
                    if (age == 13) {
                        float expectedUnripe = SpiritBuds.bloomBaseHeal(a1) * SpiritBuds.UNRIPE_HEAL_RATIO;
                        h.assertTrue(!SpiritBuds.snapshot(a1).contains(a1UnripeAlly)
                                && Math.abs((a1Ally.getHealth() - saved[3]) - expectedUnripe) < 1.0f,
                                "Ally pickup of unripe bud after 10t heals 45% bloom base: got="
                                        + (a1Ally.getHealth() - saved[3]) + " exp=" + expectedUnripe);
                        h.assertTrue(SpiritBuds.snapshot(a1).contains(a1FullRipe),
                                "Full-HP ally without debuff does NOT waste ripe bud");
                        // Apply slow to full-HP ally -> now SHOULD consume ripe bud and cleanse!
                        AbilityRuntime.context(a1, FirstGroupSkills.node("qingluo", 2)).slow(a1FullAlly, 0.30f, 60);
                    }
                    if (age == 15) {
                        h.assertTrue(!SpiritBuds.snapshot(a1).contains(a1FullRipe)
                                && !AbilityRuntime.isSlowed(a1FullAlly),
                                "Full-HP ally WITH slow consumes ripe bud and cleanses");
                    }

                    // --- Tick 10: A2 W hit projectile finished (check root while ROOT_TICKS=15 is active!) ---
                    if (age == 10) {
                        h.assertTrue(SpiritBuds.count(a2Hit) == 1
                                && SpiritBuds.snapshot(a2Hit).get(0).growth >= 40f
                                && a2Target.getHealth() < a2Target.getMaxHealth()
                                && PlayerDataProvider.get(a2Target).getBuff("g1_root") > 0
                                && a2SplashAlly.getHealth() > 400f,
                                "W hit damages/roots enemy, splash-heals ally within 3b, spawns >=40% bud: buds="
                                        + SpiritBuds.count(a2Hit) + " hp=" + a2Target.getHealth()
                                        + " root=" + PlayerDataProvider.get(a2Target).getBuff("g1_root")
                                        + " splash=" + a2SplashAlly.getHealth());
                    }

                    // --- Tick 20: A2 W miss & wind-wall projectiles finished ---
                    if (age == 20) {
                        var wallBuds = SpiritBuds.snapshot(a2Solid);
                        h.assertTrue(wallBuds.size() == 1 && wallBuds.getFirst().pos.z <= o2.z + 3.15
                                        && wallBuds.getFirst().pos.z >= o2.z + 2.9,
                                "W plants just before the solid wall on the incoming side");
                        h.assertTrue(SpiritBuds.count(a2Miss) == 1, "W miss spawns bud at max range");
                        h.assertTrue(effects(a2Wind, 3, AbilityVfxGeometry.BURST, 1) == 1,
                                "Wind intercept emits exactly one dissipate");
                        h.assertTrue(SpiritBuds.count(a2Wind) == 0, "W blocked by wind wall spawns no bud");
                    }

                    // --- Tick 22: A1 enemy stomps unripe bud after 20t grace ---
                    if (age == 22) {
                        h.assertTrue(!SpiritBuds.snapshot(a1).contains(a1EnemyUnripe),
                                "Enemy within 1.5b destroys unripe bud after 20t grace");
                    }

                    // --- Tick 25: A4 E-B 1s periodic heal + wall LOS & >15b break verified ---
                    if (age == 25) {
                        h.assertTrue(a4Ally.getHealth() > saved[2] + 5f,
                                "E-B heals linked ally periodically every 1s: delta=" + (a4Ally.getHealth() - saved[2]));
                        // Wall & >15b links broke before getting a periodic heal tick at t=21
                        h.assertTrue(Math.abs(a4WallAlly.getHealth() - saved[8]) < 0.5f,
                                "E-B breaks on wall LOS obstruction (no periodic heal): hp=" + a4WallAlly.getHealth());
                        h.assertTrue(Math.abs(a4RangeAlly.getHealth() - saved[9]) < 0.5f,
                                "E-B breaks beyond 15b range (no periodic heal): hp=" + a4RangeAlly.getHealth());
                    }

                    // --- Tick 82: A5 P-A 4s maturity (80t) & ripe rescue <60% reseed + 8s CD ---
                    if (age == 82) {
                        h.assertTrue(paGrowBud.isRipe(), "P-A ripens bud in 4s (80t): growth=" + paGrowBud.growth);
                        SpiritBuds.clear(a5Pa);
                        a5Pa.setHealth(a5Pa.getMaxHealth() * .40f);
                        SpiritBuds.Bud selfBud = SpiritBuds.spawn(a5Pa, o5, 100f);
                        SpiritBuds.forceBloom(AbilityRuntime.context(a5Pa, FirstGroupSkills.node("qingluo", 2)), selfBud);
                        h.assertTrue(SpiritBuds.count(a5Pa) == 0, "P-A ripe bloom on low-health self cannot reseed");
                        a5Pa.setHealth(a5Pa.getMaxHealth());
                        a5Pa.setYRot(-90);
                        setBlock(BlockPos.containing(o5.add(1, 0, 0)), Blocks.STONE.defaultBlockState());
                        SpiritBuds.Bud rescueBud = SpiritBuds.spawn(a5Pa, o5.add(0, 0, 5), 100f);
                        a5PaAlly.setHealth(a5PaAlly.getMaxHealth() * 0.40f);
                        SpiritBuds.forceBloom(AbilityRuntime.context(a5Pa, FirstGroupSkills.node("qingluo", 2)), rescueBud);
                        h.assertTrue(SpiritBuds.count(a5Pa) == 1,
                                "P-A ripe bloom rescuing <60% ally reseeds 1 new bud");
                        Vec3 reseedPos = SpiritBuds.snapshot(a5Pa).get(0).pos;
                        h.assertTrue(reseedPos.x <= o5.x + .15 && reseedPos.distanceTo(o5) < .5,
                                "P-A reseeds on the caster's side when facing a wall");
                        System.out.printf("[MYRIAD-QINGLUO-PA] reseedPos=(%.2f,%.2f,%.2f) distToCaster=%.2f distToAlly=%.2f%n",
                                reseedPos.x, reseedPos.y, reseedPos.z,
                                reseedPos.distanceTo(a5Pa.position()), reseedPos.distanceTo(a5PaAlly.position()));
                        // Second rescue within 8s CD must NOT reseed
                        SpiritBuds.Bud rescueBud2 = SpiritBuds.spawn(a5Pa, o5.add(0, 0, 5), 100f);
                        a5PaAlly.setHealth(a5PaAlly.getMaxHealth() * 0.40f);
                        SpiritBuds.forceBloom(AbilityRuntime.context(a5Pa, FirstGroupSkills.node("qingluo", 2)), rescueBud2);
                        h.assertTrue(SpiritBuds.count(a5Pa) == 1,
                                "P-A 8s reseed ICD prevents second reseed immediately: count=" + SpiritBuds.count(a5Pa));
                    }

                    // --- Tick 102: A0 natural 5s maturity + ripe enemy stomp triggers bloom ---
                    if (age == 102) {
                        h.assertTrue(naturalBud.isRipe(), "Natural bud ripens in 5s (100t): growth=" + naturalBud.growth);
                        a0Ally.setPos(naturalBud.pos.add(0, 0, 2.5));
                        a0Ally.setHealth(300f);
                        var ctx0 = AbilityRuntime.context(a0, FirstGroupSkills.node("qingluo", 2));
                        ctx0.slow(a0Ally, 0.30f, 60);
                        ctx0.root(a0Ally, 40, false);
                        saved[4] = a0Ally.getHealth();
                        saved[5] = a0Enemy.getHealth();
                        a0Enemy.setPos(naturalBud.pos.add(0.5, 0, 0));
                    }
                    if (age == 103) {
                        h.assertTrue(a0Ally.getHealth() >= saved[4] + SpiritBuds.bloomBaseHeal(a0) - .01f
                                && !AbilityRuntime.isSlowed(a0Ally)
                                && PlayerDataProvider.get(a0Ally).getBuff("g1_root") == 0
                                && a0Enemy.getHealth() < saved[5] - 30f
                                && PlayerDataProvider.get(a0Enemy).getBuff("g1_root") > 0,
                                "Ripe bud stomp blooms: heals/cleanses ally & damages/roots enemy");
                    }

                    // --- Tick 305: A0 15s (300t) expiry ---
                    if (age == 305) {
                        h.assertTrue(SpiritBuds.count(a0ExpireOwner) == 0,
                                "Unpicked bud expires after 15s (300t): count=" + SpiritBuds.count(a0ExpireOwner));
                    }

                    if (age >= FINISH_TICK) {
                        done = true;
                        cleanup();
                        h.succeed();
                    }
                } catch (RuntimeException | AssertionError e) {
                    done = true;
                    cleanup();
                    throw e;
                }
            });
        } catch (RuntimeException | AssertionError e) {
            cleanup();
            throw e;
        }
    }

    private Vec3 arena() {
        int i = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(10, 90 + i * 18, 10));
        CombatChunks.prepare(h.getLevel(), base);
        for (int dx = -14; dx <= 14; dx++) {
            for (int dz = -14; dz <= 14; dz++) {
                setBlock(base.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 4; dy++) {
                    setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        return new Vec3(base.getX() + 0.5, base.getY(), base.getZ() + 0.5);
    }

    private void setBlock(BlockPos pos, BlockState state) {
        savedBlocks.putIfAbsent(pos.immutable(), h.getLevel().getBlockState(pos));
        h.getLevel().setBlock(pos, state, 2);
    }

    private ServerPlayer hero(Vec3 pos, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = h.makeMockServerPlayerInLevel();
        EmbeddedChannel channel = new EmbeddedChannel();
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        try {
            Field f = Connection.class.getDeclaredField("channel");
            f.setAccessible(true);
            f.set(conn, channel);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload vfx && vfx.owner() == p.getId()) {
                    ownerEffects.add(vfx);
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setGameMode(GameType.SURVIVAL);
        if (addToLevel && !h.getLevel().players().contains(p)) {
            h.getLevel().addNewPlayer(p);
            levelPlayers.add(p);
        }
        p.setPos(pos);
        p.setYRot(0);
        p.setXRot(0);

        var data = PlayerDataProvider.get(p);
        data.setFaction(faction);
        data.setCharacterId(role);
        data.setLevel(1);
        data.refundAllSkillPointsForTraining();
        FirstGroupGrowth.initialize(p, data);
        PlayerDataProvider.applyChosenCharacter(p, data);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(BASE_HP);
        p.setHealth(BASE_HP);
        data.setMana(500f);

        actors.add(p);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        String role = data.getCharacterId();
        for (int idx : indices) {
            var skill = FirstGroupSkills.node(role, idx);
            data.setSkillLevel(skill.getId(), 1);
        }
    }

    private void castSkill(ServerPlayer p, int index) {
        var data = PlayerDataProvider.get(p);
        var skill = FirstGroupSkills.node(data.getCharacterId(), index);
        AbilityRuntime.request(p, data, skill);
    }

    private static void face(ServerPlayer from, Vec3 target) {
        Vec3 d = target.subtract(from.getEyePosition());
        double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
        from.setYRot((float) (Math.toDegrees(Math.atan2(-d.x, d.z))));
        from.setXRot((float) (Math.toDegrees(-Math.atan2(d.y, horiz))));
    }

    private void cleanup() {
        GameTestSounds.removeListener(listener);
        for (ServerPlayer p : actors) {
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            WindWallSystem.clearFor(p.getUUID());
            if (levelPlayers.contains(p)) {
                p.remove(Entity.RemovalReason.DISCARDED);
            }
        }
        for (Entity e : spawnedEntities) {
            if (!e.isRemoved()) e.discard();
        }
        SpiritBuds.clearAll();
        BorrowedLife.clearAll();
        for (var e : savedBlocks.entrySet()) {
            h.getLevel().setBlock(e.getKey(), e.getValue(), 2);
        }
        ModState.setEnabled(prevMod);
        TrainingMode.setEnabled(prevTraining);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setNoCooldown(prevNoCooldown);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, prevNaturalRegen, h.getLevel().getServer());
    }
}
