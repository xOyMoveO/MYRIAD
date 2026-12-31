package com.myriad.game.hero.fenjue;

import com.myriad.game.lane.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.fenjue.vfx.FlameTrails;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.combat.DamageCalc;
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

/** Comprehensive server GameTest for Fenjue's Issue #151 zero-mana Furnace Heat rework across all 8 skills. */
public final class FenjueFurnaceChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINISH_TICK = 150;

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

    private FenjueFurnaceChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void run(GameTestHelper h) {
        h.assertTrue(FirstGroupGrowth.health("fenjue", 1) == 700
                        && FirstGroupGrowth.health("fenjue", 12) == 1745
                        && FirstGroupGrowth.health("fenjue", 20) == 2505,
                "Fenjue base health is unchanged and innate level growth is 95");
        com.myriad.client.firstperson.FlameDaoViewChecks.verify(h);
        new FenjueFurnaceChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);

        try {
            // 1. Zero-mana buildup (Q +25, W +25, E-A +30, normal E-B +30), 80t delay + -10/s decay, counters, cleanup.
            Vec3 zeroQOrigin = arena();
            ServerPlayer zeroQ = hero(zeroQOrigin, "fenjue", Faction.GUARDIAN, false);
            PlayerDataProvider.get(zeroQ).setMana(0);
            learn(zeroQ, 2);

            Vec3 zeroWOrigin = arena();
            ServerPlayer zeroW = hero(zeroWOrigin, "fenjue", Faction.GUARDIAN, false);
            PlayerDataProvider.get(zeroW).setMana(0);
            learn(zeroW, 3);

            Vec3 zeroEAOrigin = arena();
            ServerPlayer zeroEA = hero(zeroEAOrigin, "fenjue", Faction.GUARDIAN, false);
            PlayerDataProvider.get(zeroEA).setMana(0);
            learn(zeroEA, 4);

            Vec3 zeroEBOrigin = arena();
            ServerPlayer zeroEB = hero(zeroEBOrigin, "fenjue", Faction.GUARDIAN, false);
            PlayerDataProvider.get(zeroEB).setMana(0);
            learn(zeroEB, 5);

            // Cleanup checks: AbilityRuntime.clear, role switch, death.
            Vec3 cleanOrigin = arena();
            ServerPlayer clearActor = hero(cleanOrigin, "fenjue", Faction.GUARDIAN, false);
            learn(clearActor, 3);
            for (int initial : new int[]{49, 50, 99}) {
                FurnaceHeat.setHeat(clearActor, initial);
                boolean red = FurnaceHeat.spendRedBladeAndAddHeat(clearActor, 1);
                h.assertTrue(red == (initial >= 50), "Cast uses pre-gain heat at " + initial);
                var buffs = Map.of(FurnaceHeat.STATE_KEY, PlayerDataProvider.get(clearActor).getBuff(FurnaceHeat.STATE_KEY));
                for (int index = 2; index <= 7; index++) {
                    var skill = FirstGroupSkills.node("fenjue", index);
                    h.assertTrue(com.myriad.client.hud.CombatHudSkillRules.furnaceBlocked(skill, buffs)
                            == (initial == 99 && index < 6), "Overheat blocks only Q/W/E on HUD: " + index);
                }
            }
            FurnaceHeat.setHeat(clearActor, 75);
            FlameTrails.spawn(AbilityRuntime.context(clearActor, FirstGroupSkills.node("fenjue", 3)),
                    cleanOrigin, cleanOrigin.add(0, 0, 5), true, 16f);
            h.assertTrue(FurnaceHeat.heat(clearActor) == 75
                    && PlayerDataProvider.get(clearActor).getBuff(FurnaceHeat.HEAT_KEY) == 75
                    && PlayerDataProvider.get(clearActor).getBuff(FurnaceHeat.STATE_KEY) == FurnaceHeat.STATE_RED_BLADE
                    && FlameTrails.count(clearActor) == 1,
                    "Heat, state counter, and trail active before clear");
            AbilityRuntime.clear(clearActor);
            h.assertTrue(FurnaceHeat.heat(clearActor) == 0 && FurnaceHeat.state(clearActor) == 0
                    && PlayerDataProvider.get(clearActor).getBuff(FurnaceHeat.HEAT_KEY) == 0
                    && PlayerDataProvider.get(clearActor).getBuff(FurnaceHeat.STATE_KEY) == 0
                    && FlameTrails.count(clearActor) == 0,
                    "AbilityRuntime.clear resets heat, state, counters, and trails");

            ServerPlayer switchActor = hero(cleanOrigin.add(4, 0, 0), "fenjue", Faction.GUARDIAN, false);
            FurnaceHeat.setHeat(switchActor, 65);
            PlayerDataProvider.get(switchActor).setCharacterId("");
            AbilityRuntime.tick(switchActor);
            h.assertTrue(FurnaceHeat.heat(switchActor) == 0
                    && PlayerDataProvider.get(switchActor).getBuff(FurnaceHeat.HEAT_KEY) == 0
                    && PlayerDataProvider.get(switchActor).getBuff(FurnaceHeat.STATE_KEY) == 0,
                    "Switching role resets Furnace Heat and counters");

            ServerPlayer deadActor = hero(cleanOrigin.add(-4, 0, 0), "fenjue", Faction.GUARDIAN, false);
            FurnaceHeat.setHeat(deadActor, 80);
            deadActor.setHealth(0);
            AbilityRuntime.tick(deadActor);
            h.assertTrue(FurnaceHeat.heat(deadActor) == 0
                    && PlayerDataProvider.get(deadActor).getBuff(FurnaceHeat.HEAT_KEY) == 0,
                    "Death resets Furnace Heat and counters");

            // 2. Classic Rumble boundary: 85 heat + Q (+25) fires Red Blade Q (2 cross cuts + 3rd Fissure Wave) -> 100 Overheat.
            Vec3 rumbleOrigin = arena();
            ServerPlayer rumbleActor = hero(rumbleOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer rumbleClose = hero(rumbleOrigin.add(0, 0, 4), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer rumbleFar = hero(rumbleOrigin.add(0, 0, 9), "fenjue", Faction.DESTRUCTION, true);
            learn(rumbleActor, 2);

            // 3. Overheat: blocks Q/W/E, +25% AS, 2.5b molten cleave, resets heat to 0 after 70t.
            Vec3 ohOrigin = arena();
            ServerPlayer ohActor = hero(ohOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer ohPrimary = hero(ohOrigin.add(0, 0, 2), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer ohSplash = hero(ohOrigin.add(2.0, 0, 2), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer ohFar = hero(ohOrigin.add(3.0, 0, 2), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer ohCtrlActor = hero(ohOrigin.add(-5, 0, 0), "fenjue", Faction.GUARDIAN, false);
            ServerPlayer ohCtrlEnemy = hero(ohOrigin.add(-5, 0, 2), "fenjue", Faction.DESTRUCTION, true);
            learn(ohActor, 2, 3, 4);
            double ohBaseAs = ohActor.getAttributeValue(ModAttributes.ATTACK_SPEED);

            // 4. Q + W loop: normal trail, Red Blade Magma trail, Q sweeping & detonating trail once.
            Vec3 wNormOrigin = arena();
            ServerPlayer wNormActor = hero(wNormOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer wNormEnemy = hero(wNormOrigin.add(0, 0, 5), "fenjue", Faction.DESTRUCTION, true);
            learn(wNormActor, 3);

            Vec3 wRedOrigin = arena();
            ServerPlayer wRedActor = hero(wRedOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer wRedEnemy = hero(wRedOrigin.add(0, 0, 5), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer wRedRingEnemy = hero(wRedOrigin.add(0, 0, 10), "fenjue", Faction.DESTRUCTION, true);
            learn(wRedActor, 3);

            Vec3 wqOrigin = arena();
            ServerPlayer wqActor = hero(wqOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer wqEnemy = hero(wqOrigin.add(0, 0, 4), "fenjue", Faction.DESTRUCTION, true);
            learn(wqActor, 2, 3);

            // 5. E-A (g1_fenjue_ma): normal rim root (0.7s) & max once per hero; Red Blade 1.0s root + 35% rim burst.
            Vec3 eaNormOrigin = arena();
            ServerPlayer eaNormActor = hero(eaNormOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer eaNormEnemy = hero(eaNormOrigin.add(0, 0, 4), "fenjue", Faction.DESTRUCTION, true);
            learn(eaNormActor, 4);

            Vec3 eaRedOrigin = arena();
            ServerPlayer eaRedActor = hero(eaRedOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer eaRedEnemy = hero(eaRedOrigin.add(0, 0, 4), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer eaRedBystander = hero(eaRedOrigin.add(0, 0, 8.8), "fenjue", Faction.DESTRUCTION, true);
            learn(eaRedActor, 4);

            // 6. E-B (g1_fenjue_mb): normal (+30 heat, 6b) vs Red Blade (vents to 0, +6%/10 heat up to +54%, 7b, inner 3.8b 40% slow).
            Vec3 ebNormOrigin = arena();
            ServerPlayer ebNormActor = hero(ebNormOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer ebNormClose = hero(ebNormOrigin.add(0, 0, 5), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer ebNormFar = hero(ebNormOrigin.add(0, 0, 6.5), "fenjue", Faction.DESTRUCTION, true);
            learn(ebNormActor, 5);

            Vec3 ebRedOrigin = arena();
            ServerPlayer ebRedActor = hero(ebRedOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer ebRedInner = hero(ebRedOrigin.add(0, 0, 3.0), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer ebRedOuter = hero(ebRedOrigin.add(0, 0, 6.5), "fenjue", Faction.DESTRUCTION, true);
            learn(ebRedActor, 5);

            // 7. R-A (g1_fenjue_ua): Red Blade vent (+25%, 6b, 40% slow, auto-ignite trail) & Overheat vent (+45%, 6b, 0.6s stun).
            Vec3 raRedOrigin = arena();
            ServerPlayer raRedActor = hero(raRedOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer raRedTarget = hero(raRedOrigin.add(0, 0, 12), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer raRedOuter = hero(raRedOrigin.add(5.6, 0, 12), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer raRedTrailEnemy = hero(raRedOrigin.add(0, 0, 3), "fenjue", Faction.DESTRUCTION, true);
            learn(raRedActor, 3, 6);

            Vec3 raOhOrigin = arena();
            ServerPlayer raOhActor = hero(raOhOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer raOhTarget = hero(raOhOrigin.add(0, 0, 6), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer raOhOuter = hero(raOhOrigin.add(5.6, 0, 6), "fenjue", Faction.DESTRUCTION, true);
            learn(raOhActor, 6);

            // 8. R-B (g1_fenjue_ub): BONUS_PHYSICAL shield, normal -> 50 heat; Overheat -> clears Overheat, +30% shield, 75 lock (state=3) for 100t.
            Vec3 rbNormOrigin = arena();
            ServerPlayer rbNormActor = hero(rbNormOrigin, "fenjue", Faction.GUARDIAN, false);
            var rbNormData = PlayerDataProvider.get(rbNormActor);
            rbNormData.setFirstGroupAttribute("strength", 1);
            FirstGroupGrowth.apply(rbNormActor, rbNormData);
            learn(rbNormActor, 7);

            Vec3 rbLockOrigin = arena();
            ServerPlayer rbLockActor = hero(rbLockOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer rbLockFar = hero(rbLockOrigin.add(0, 0, 9), "fenjue", Faction.DESTRUCTION, true);
            learn(rbLockActor, 2, 3, 7);

            // 9. Passives: PA (Red Blade true burn + lost HP heal on burning hero / vent with 100t ICD); PB (heat basic + Overheat haste/DR/3.2b cleave).
            Vec3 paOrigin = arena();
            ServerPlayer paActor = hero(paOrigin, "fenjue", Faction.GUARDIAN, false);
            var paData = PlayerDataProvider.get(paActor);
            paData.setFirstGroupAttribute("strength", 2);
            FirstGroupGrowth.apply(paActor, paData);
            paData.setModMaxHealth(BASE_HP);
            paActor.getAttribute(Attributes.MAX_HEALTH).setBaseValue(BASE_HP);
            paActor.setHealth(5000f);
            ServerPlayer paEnemy = hero(paOrigin.add(0, 0, 4), "fenjue", Faction.DESTRUCTION, true);
            learn(paActor, 0, 2, 5);

            Vec3 pbOrigin = arena();
            ServerPlayer pbActor = hero(pbOrigin, "fenjue", Faction.GUARDIAN, false);
            ServerPlayer pbEnemy = hero(pbOrigin.add(0, 0, 2), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer pbWideSplash = hero(pbOrigin.add(2.9, 0, 2), "fenjue", Faction.DESTRUCTION, true);
            ServerPlayer pbCtrlActor = hero(pbOrigin.add(-5, 0, 0), "fenjue", Faction.GUARDIAN, false);
            ServerPlayer pbCtrlEnemy = hero(pbOrigin.add(-5, 0, 2), "fenjue", Faction.DESTRUCTION, true);
            learn(pbActor, 1);

            // Mirror-match fixtures keep training isolated to this role. Half-speed actions must
            // never stretch either of the two real-time heat windows.
            var slow = hero(cleanOrigin.add(0, 0, 6), "fenjue", Faction.GUARDIAN, false);
            var locked = hero(cleanOrigin.add(0, 0, 8), "fenjue", Faction.GUARDIAN, false);
            var cooling = hero(cleanOrigin.add(0, 0, 10), "fenjue", Faction.GUARDIAN, false);
            var slowOrigin = arena();
            var slowSlash = hero(slowOrigin, "fenjue", Faction.GUARDIAN, false);
            learn(slowSlash, 2);
            var farTarget = hero(slowOrigin.add(0, 0, 9), "fenjue", Faction.DESTRUCTION, true);
            var resetActor = hero(cleanOrigin.add(-3, 0, 6), "fenjue", Faction.GUARDIAN, false);
            FurnaceHeat.setHeat(resetActor, 100);
            com.myriad.player.PlayerLifecycleSystem.clearMatchPlayerState(resetActor);
            h.assertTrue(FurnaceHeat.canCastMinor(resetActor) && FurnaceHeat.heat(resetActor) == 0,
                    "Match reset removes overheat");
            FurnaceHeat.lockRedBlade(resetActor, 100);
            com.myriad.player.PlayerLifecycleSystem.onPlayerLoggedOut(resetActor);
            h.assertTrue(FurnaceHeat.lockRemaining(resetActor) == 0
                    && PlayerDataProvider.get(resetActor).getBuff(FurnaceHeat.STATE_KEY) == 0,
                    "Logout drops locked heat and counters");
            // Independent Fenjue owners crossing the same ground. Only the first owner's wave
            // intersects the remote segment; repeated sweep / line requests must not resurrect it.
            var routeOrigin = arena();
            var routeOwner = hero(routeOrigin, "fenjue", Faction.GUARDIAN, false);
            var crossing = hero(routeOrigin.add(-4, 0, 4), "fenjue", Faction.DESTRUCTION, false);
            var routeCast = AbilityRuntime.context(routeOwner, FirstGroupSkills.node("fenjue", 2));
            var crossCast = AbilityRuntime.context(crossing, FirstGroupSkills.node("fenjue", 3));
            Vec3 east = routeOrigin.add(5, 0, 4), west = routeOrigin.add(-5, 0, 4);
            FlameTrails.spawn(crossCast, west, east, false, 16);
            FlameTrails.spawn(routeCast, routeOrigin, routeOrigin.add(0, 0, 8), true, 16);
            var heading = com.myriad.character.skills.fenjue.FlameSlashAim.recipe(routeOwner.getId(),
                    routeOwner.getEyePosition(), new Vec3(0, 0, 1), 0, routeCast.now());
            for (int cut = 0; cut < 2; cut++) {
                var sweep = com.myriad.character.skills.fenjue.FlameSlashAim.sweep(heading, cut);
                h.assertTrue(FlameTrails.detonateIntersectingSweep(routeCast, sweep, 35) == (cut == 0 ? 1 : 0),
                        "A second crossing slash cannot consume the same path twice");
            }
            Vec3 far = routeOrigin.add(0, 0, 10);
            h.assertTrue(FlameTrails.detonateIntersectingLine(routeCast, routeOrigin, far, 1.6, 35) == 0
                    && FlameTrails.count(crossing) == 1, "A third stroke cannot ignite another owner's path");
            FlameTrails.spawn(routeCast, far.add(-1, 0, 1), far.add(1, 0, 1), false, 16);
            var first = com.myriad.character.skills.fenjue.FlameSlashAim.sweep(heading, 0);
            h.assertTrue(FlameTrails.detonateIntersectingSweep(routeCast, first, 35) == 0
                    && FlameTrails.detonateIntersectingLine(routeCast, routeOrigin, far, 1.6, 35) == 1,
                    "The wave alone consumes a distant crossing");
            FlameTrails.spawn(routeCast, routeOrigin.add(3.11, 0, 0), far.add(3.11, 0, 0), true, 16);
            h.assertTrue(FlameTrails.detonateIntersectingLine(routeCast, routeOrigin, far, 1.6, 35) == 0,
                    "Outside the 3.1-block combined half widths");
            var stopOrigin = arena();
            var stopped = hero(stopOrigin, "fenjue", Faction.GUARDIAN, false);
            var interrupted = hero(stopOrigin.add(-5, 0, 0), "fenjue", Faction.GUARDIAN, false);
            var rooted = hero(stopOrigin.add(5, 0, 0), "fenjue", Faction.GUARDIAN, false);
            for (var actor : java.util.List.of(stopped, interrupted, rooted)) learn(actor, 3);
            for (int y = 0; y < 3; y++)
                h.getLevel().setBlockAndUpdate(BlockPos.containing(stopOrigin.add(0, y, 4)), Blocks.STONE.defaultBlockState());
            boolean[] rumbleWaveSlow = {false};
            boolean[] wNormSlow = {false};
            boolean[] wRedSlow = {false};
            boolean[] wRedHaste = {false};
            boolean[] ebInnerSlow = {false};
            boolean[] raRedSlow = {false};
            float[] paEnemyAfterNormalQ = {BASE_HP};
            float[] paEnemyBeforeBurn = {BASE_HP};

            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                int age = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer p : actors) {
                            if (p == clearActor || p == switchActor || p == deadActor || p == resetActor) continue;
                            if (AbilityRuntime.moving(p)) {
                                p.move(MoverType.SELF, p.getDeltaMovement());
                                p.setOnGround(true);
                            }
                            AbilityRuntime.tick(p);
                        }

                        if (age > 1 && age <= 102) {
                            int elapsed = age - 1;
                            h.assertTrue(FurnaceHeat.overheatRemaining(slow) == Math.max(0, 70 - elapsed)
                                    && FurnaceHeat.lockRemaining(locked) == Math.max(0, 100 - elapsed),
                                    "Half-speed heat deadlines at " + elapsed);
                            if (elapsed == 19 || elapsed == 20)
                                h.assertTrue((farTarget.getHealth() < BASE_HP) == (elapsed == 20)
                                        && FurnaceHeat.overheatRemaining(slowSlash) == 70 - elapsed,
                                        "Half-speed fissure hits on tick 20 without slowing the fuse");
                            if (elapsed == 70) h.assertTrue(FurnaceHeat.heat(slow) == 0 && FurnaceHeat.canCastMinor(slow),
                                    "Half-speed unlocks minor skills on real tick 70");
                            if (elapsed == 100) h.assertTrue(FurnaceHeat.state(locked) == FurnaceHeat.STATE_RED_BLADE,
                                    "Half-speed releases locked blade on real tick 100");
                            if (elapsed == 81 || elapsed == 82)
                                h.assertTrue(FurnaceHeat.heat(cooling) == (elapsed == 81 ? 50 : 49),
                                        "Natural cooling leaves red on the first decay step");
                        }
                        if (age == 3) PlayerDataProvider.get(interrupted).setBuff("g1_root", 10);
                        if (age == 14) {
                            for (var actor : java.util.List.of(stopped, interrupted)) {
                                var routes = FlameTrails.active(actor);
                                h.assertTrue(!AbilityRuntime.moving(actor) && routes.size() == 1
                                        && routes.getFirst().end.distanceTo(actor.position()) < .1
                                        && routes.getFirst().end.z < stopOrigin.z + 6,
                                        "W wall stop and mid-dash root end at recorded position");
                            }
                        }
                        if (age == 65) {
                            h.assertTrue(FlameTrails.count(crossing) == 0 && FlameTrails.count(routeOwner) == 0
                                    && FlameTrails.detonateIntersectingSweep(crossCast, first, 35) == 0,
                                    "Expired paths cannot detonate");
                        }
                        // --- Tick 1: start core scenarios ---
                        if (age == 1) {
                            for (var actor : java.util.List.of(slow, locked, slowSlash))
                                com.myriad.character.ability.ActionTime.apply(actor.getUUID(), actor.getUUID(),
                                        "fenjue_test", .5, actor.level().getGameTime() + 120);
                            FurnaceHeat.setHeat(slowSlash, 85);
                            SkillSystem.cast(slowSlash, CharacterType.SLOT_Q);
                            FurnaceHeat.setHeat(slow, 99);
                            FurnaceHeat.addHeat(slow, 1);
                            FurnaceHeat.lockRedBlade(locked, FurnaceHeat.LOCKED_RED_TICKS);
                            FurnaceHeat.setHeat(cooling, 50);
                            SkillSystem.cast(stopped, CharacterType.SLOT_W);
                            SkillSystem.cast(interrupted, CharacterType.SLOT_W);
                            PlayerDataProvider.get(rooted).setBuff("g1_root", 20);
                            SkillSystem.cast(rooted, CharacterType.SLOT_W);
                            h.assertTrue(!AbilityRuntime.moving(rooted) && FlameTrails.count(rooted) == 0
                                    && FurnaceHeat.heat(rooted) == 0, "Rooted W is silent and starts no trail");
                            // Place a real projectile wall on the half-speed wave line. This fixture
                            // only uses Fenjue owners and does not invoke another role's loadout.
                            var blocker = hero(slowOrigin.add(0, 0, 4), "fenjue", Faction.DESTRUCTION, false);
                            com.myriad.combat.effect.WindWallSystem.createWall(blocker, PlayerDataProvider.get(blocker), 42, false);
                            h.assertTrue(com.myriad.combat.effect.WindWallSystem.blocksProjectile(h.getLevel(),
                                    slowOrigin.add(0, 1, 0), slowOrigin.add(0, 1, 9)), "Wall covers the tested path");
                            // 1. Zero-mana casts
                            SkillSystem.cast(zeroQ, CharacterType.SLOT_Q);
                            h.assertTrue(PlayerDataProvider.get(zeroQ).getMana() == 0
                                    && FurnaceHeat.heat(zeroQ) == 25
                                    && PlayerDataProvider.get(zeroQ).getBuff(FurnaceHeat.HEAT_KEY) == 25
                                    && PlayerDataProvider.get(zeroQ).getBuff(FurnaceHeat.STATE_KEY) == FurnaceHeat.STATE_NORMAL,
                                    "Q casts at 0 mana and adds +25 heat");

                            SkillSystem.cast(zeroW, CharacterType.SLOT_W);
                            h.assertTrue(PlayerDataProvider.get(zeroW).getMana() == 0 && FurnaceHeat.heat(zeroW) == 25,
                                    "W casts at 0 mana and adds +25 heat");

                            aimGround(zeroEA, 4);
                            SkillSystem.cast(zeroEA, CharacterType.SLOT_E);
                            AbilityRuntime.confirm(zeroEA);
                            h.assertTrue(PlayerDataProvider.get(zeroEA).getMana() == 0 && FurnaceHeat.heat(zeroEA) == 30,
                                    "E-A casts at 0 mana and adds +30 heat");

                            SkillSystem.cast(zeroEB, CharacterType.SLOT_E);
                            h.assertTrue(PlayerDataProvider.get(zeroEB).getMana() == 0 && AbilityRuntime.channeling(zeroEB),
                                    "E-B starts windup at 0 mana");

                            // 2. Classic Rumble boundary (85 heat + Q -> Red Blade Q + 100 Overheat)
                            FurnaceHeat.setHeat(rumbleActor, 85);
                            SkillSystem.cast(rumbleActor, CharacterType.SLOT_Q);
                            h.assertTrue(FurnaceHeat.heat(rumbleActor) == 100
                                    && FurnaceHeat.isOverheated(rumbleActor)
                                    && PlayerDataProvider.get(rumbleActor).getBuff(FurnaceHeat.STATE_KEY) == FurnaceHeat.STATE_OVERHEAT
                                    && FurnaceHeat.overheatRemaining(rumbleActor) == FurnaceHeat.OVERHEAT_TICKS,
                                    "85 heat + Q (+25) pushes directly to 100 Overheat (70t)");

                            // 3. Overheat: blocks Q/W/E, +25% AS, 2.5b molten cleave
                            FurnaceHeat.setHeat(ohActor, 100);
                            near(ohActor.getAttributeValue(ModAttributes.ATTACK_SPEED) / ohBaseAs, 1.25, 0.01,
                                    "Overheat grants +25% attack speed");
                            SkillSystem.cast(ohActor, CharacterType.SLOT_Q);
                            SkillSystem.cast(ohActor, CharacterType.SLOT_W);
                            SkillSystem.cast(ohActor, CharacterType.SLOT_E);
                            var ohData = PlayerDataProvider.get(ohActor);
                            h.assertTrue(ohData.getCooldown("g1_fenjue_n1") == 0
                                    && ohData.getCooldown("g1_fenjue_n2") == 0
                                    && ohData.getCooldown("g1_fenjue_ma") == 0
                                    && !AbilityRuntime.moving(ohActor) && !AbilityRuntime.channeling(ohActor),
                                    "Overheat blocks Q, W, and E");
                            float ohLoss = basic(ohActor, ohPrimary);
                            float ctrlLoss = basic(ohCtrlActor, ohCtrlEnemy);
                            near(ohLoss - ctrlLoss, 28.0, 0.1, "Overheat basic triggers 28 molten cleave on primary target");
                            near(BASE_HP - ohSplash.getHealth(), 28.0, 0.1, "Overheat molten cleave hits enemy within 2.5 blocks");
                            near(BASE_HP - ohFar.getHealth(), 0.0, 0.01, "Overheat molten cleave excludes enemy beyond 2.5 blocks");

                            // 4. W normal, W Red Blade, W+Q combo
                            SkillSystem.cast(wNormActor, CharacterType.SLOT_W);
                            FurnaceHeat.setHeat(wRedActor, 50);
                            SkillSystem.cast(wRedActor, CharacterType.SLOT_W);
                            SkillSystem.cast(wqActor, CharacterType.SLOT_W);

                            // 5. E-A normal & Red Blade
                            aimGround(eaNormActor, 4);
                            SkillSystem.cast(eaNormActor, CharacterType.SLOT_E);
                            AbilityRuntime.confirm(eaNormActor);
                            eaNormActor.setXRot(0);

                            FurnaceHeat.setHeat(eaRedActor, 50);
                            aimGround(eaRedActor, 4);
                            SkillSystem.cast(eaRedActor, CharacterType.SLOT_E);
                            AbilityRuntime.confirm(eaRedActor);
                            eaRedActor.setXRot(0);

                            // 6. E-B normal & Red Blade vent
                            SkillSystem.cast(ebNormActor, CharacterType.SLOT_E);
                            FurnaceHeat.setHeat(ebRedActor, 90);
                            SkillSystem.cast(ebRedActor, CharacterType.SLOT_E);

                            // 7. R-A Red Blade setup (cast W first to leave real trail) & R-A Overheat cast
                            SkillSystem.cast(raRedActor, CharacterType.SLOT_W);
                            FurnaceHeat.setHeat(raOhActor, 100);
                            aimGround(raOhActor, 6);
                            SkillSystem.cast(raOhActor, CharacterType.SLOT_R);
                            AbilityRuntime.confirm(raOhActor);
                            raOhActor.setXRot(0);
                            h.assertTrue(!FurnaceHeat.isOverheated(raOhActor) && FurnaceHeat.heat(raOhActor) == 0
                                    && AbilityRuntime.moving(raOhActor),
                                    "R-A is allowed during Overheat and immediately clears Overheat & vents heat");

                            // 8. R-B normal (sets heat to 50) & R-B Overheat (clears Overheat, +30% shield, locks 75)
                            SkillSystem.cast(rbNormActor, CharacterType.SLOT_R);
                            near(ModShieldSystem.value(rbNormActor), 191.25, 0.1,
                                    "R-B normal shield uses BONUS_PHYSICAL (180 + 15*0.75 = 191.25)");
                            h.assertTrue(FurnaceHeat.heat(rbNormActor) == 50
                                    && FurnaceHeat.state(rbNormActor) == FurnaceHeat.STATE_RED_BLADE,
                                    "R-B normal pushes heat directly to 50 (Red Blade)");

                            FurnaceHeat.setHeat(rbLockActor, 100);
                            SkillSystem.cast(rbLockActor, CharacterType.SLOT_R);
                            near(ModShieldSystem.value(rbLockActor), 234.0, 0.1,
                                    "R-B in Overheat grants +30% BONUS_PHYSICAL shield (180 * 1.30 = 234.0)");
                            h.assertTrue(!FurnaceHeat.isOverheated(rbLockActor)
                                    && FurnaceHeat.heat(rbLockActor) == 75
                                    && FurnaceHeat.state(rbLockActor) == FurnaceHeat.STATE_LOCKED_RED
                                    && PlayerDataProvider.get(rbLockActor).getBuff(FurnaceHeat.HEAT_KEY) == 75
                                    && PlayerDataProvider.get(rbLockActor).getBuff(FurnaceHeat.STATE_KEY) == FurnaceHeat.STATE_LOCKED_RED,
                                    "R-B in Overheat clears Overheat and locks heat at 75 (state=3)");

                            // 9. PA normal Q (0 heat -> no Ember Burn) & PB 60 heat basic
                            SkillSystem.cast(paActor, CharacterType.SLOT_Q);

                            FurnaceHeat.setHeat(pbActor, 60);
                            float pbLoss60 = basic(pbActor, pbEnemy);
                            float pbCtrlLoss = basic(pbCtrlActor, pbCtrlEnemy);
                            near(pbLoss60 - pbCtrlLoss, 12.0, 0.1,
                                    "PB at 60 heat adds 3 tiers * 4 = 12 physical basic damage");
                        }

                        // R-B locked red blade: cast Q at tick 5 -> stays locked at 75 (no Overheat!) & fires Red Blade Fissure Wave
                        if (age == 5) {
                            SkillSystem.cast(rbLockActor, CharacterType.SLOT_Q);
                            h.assertTrue(FurnaceHeat.heat(rbLockActor) == 75
                                    && FurnaceHeat.state(rbLockActor) == FurnaceHeat.STATE_LOCKED_RED
                                    && !FurnaceHeat.isOverheated(rbLockActor),
                                    "Q during R-B 75 lock stays locked at 75 and cannot Overheat");

                            // PB Overheat verification: +15% haste, 15% non-true DR, true dmg unreduced, 3.2b widened molten cleave (+25)
                            FurnaceHeat.setHeat(pbActor, 100);
                            near(speedRatio(pbActor), 1.15, 0.02, "PB during Overheat grants +15% move speed");
                            float beforePhys = pbActor.getHealth();
                            DamageCalc.dealDamage(pbEnemy, pbActor, 100, DamageCalc.Kind.PHYSICAL);
                            near(beforePhys - pbActor.getHealth(), 85.0, 0.1,
                                    "PB during Overheat reduces incoming physical damage by 15%");
                            pbActor.damageCooldownTime = 0;
                            float beforeTrue = pbActor.getHealth();
                            DamageCalc.dealDamage(pbEnemy, pbActor, 100, DamageCalc.Kind.TRUE);
                            near(beforeTrue - pbActor.getHealth(), 100.0, 0.1,
                                    "PB during Overheat does NOT reduce incoming true damage");
                            basic(pbActor, pbEnemy);
                            near(BASE_HP - pbWideSplash.getHealth(), 53.0, 0.1,
                                    "PB widens Overheat molten cleave to 3.2 blocks and adds +25 bonus (28+25=53)");
                        }

                        // Observe transient slows/hastes
                        if (age >= 2 && age <= 20) {
                            if (speedRatio(rumbleFar) < 0.80) rumbleWaveSlow[0] = true;
                            if (speedRatio(wNormEnemy) < 0.90) wNormSlow[0] = true;
                            if (speedRatio(wRedEnemy) < 0.75) wRedSlow[0] = true;
                            if (speedRatio(wRedActor) > 1.10) wRedHaste[0] = true;
                            if (speedRatio(ebRedInner) < 0.65) ebInnerSlow[0] = true;
                        }
                        if (age >= 26 && age <= 34) {
                            if (speedRatio(raRedTarget) < 0.65) raRedSlow[0] = true;
                        }

                        // After W dashes finish (tick 8): verify trails, launch Q detonation & R-A Red Blade leap
                        if (age == 8) {
                            var normTrails = FlameTrails.active(wNormActor);
                            h.assertTrue(normTrails.size() == 1 && !normTrails.getFirst().isMagma(),
                                    "Normal W leaves 1 non-magma Flame Trail");
                            var redTrails = FlameTrails.active(wRedActor);
                            h.assertTrue(redTrails.size() == 1 && redTrails.getFirst().isMagma(),
                                    "Red Blade W upgrades trail to Magma Trail");
                            near(BASE_HP - wRedRingEnemy.getHealth(), 40.0, 0.1,
                                    "Red Blade W finish ring hits enemy within 3 blocks of endpoint");
                            h.assertTrue(wRedHaste[0], "Red Blade W hitting enemy hero grants +15% haste");

                            // Turn wqActor back toward trail and cast Q to ignite it
                            h.assertTrue(FlameTrails.count(wqActor) == 1, "W left trail before Q sweep");
                            wqActor.setYRot(180);
                            SkillSystem.cast(wqActor, CharacterType.SLOT_Q);

                            // Cast R-A Red Blade from raRedActor (at z=8) to z=12 (dist 4), igniting trail behind at z=0..8
                            h.assertTrue(FlameTrails.count(raRedActor) == 1, "W left trail for R-A ignition");
                            FurnaceHeat.setHeat(raRedActor, 60);
                            aimGround(raRedActor, 4);
                            SkillSystem.cast(raRedActor, CharacterType.SLOT_R);
                            AbilityRuntime.confirm(raRedActor);
                            raRedActor.setXRot(0);
                            h.assertTrue(FurnaceHeat.heat(raRedActor) == 0 && FurnaceHeat.state(raRedActor) == 0,
                                    "R-A in Red Blade vents heat to 0");
                        }

                        // Tick 12: verify Rumble boundary Q, zero-mana E-B windup completion, E-B normal/Red Blade
                        if (age == 12) {
                            near(BASE_HP - rumbleClose.getHealth(), 134.0, 0.1,
                                    "85-heat Rumble Q delivers full Red Blade (46+46+42=134) before/while entering Overheat");
                            near(BASE_HP - rumbleFar.getHealth(), 42.0, 0.1,
                                    "Red Blade Q 3rd Fissure Wave hits enemy at 9 blocks for 42");
                            h.assertTrue(rumbleWaveSlow[0], "Red Blade Q Fissure Wave applies 25% slow");

                            // PA normal Q: record enemy HP after normal Q finishes (t=8), no burn should follow
                            paEnemyAfterNormalQ[0] = paEnemy.getHealth();
                        }

                        if (age == 13) {
                            h.assertTrue(FurnaceHeat.heat(zeroEB) == 30 && PlayerDataProvider.get(zeroEB).getMana() == 0,
                                    "Normal E-B adds +30 heat at 0 mana upon detonation");

                            h.assertTrue(FurnaceHeat.heat(ebNormActor) == 30, "Normal E-B adds +30 heat");
                            near(BASE_HP - ebNormClose.getHealth(), 95.0, 0.1, "Normal E-B deals 95 within 6 blocks");
                            near(BASE_HP - ebNormFar.getHealth(), 0.0, 0.01, "Normal E-B excludes enemy at 6.5 blocks");

                            h.assertTrue(FurnaceHeat.heat(ebRedActor) == 0 && !FurnaceHeat.isOverheated(ebRedActor),
                                    "Red Blade E-B vents 90 heat to 0 without Overheating");
                            near(BASE_HP - ebRedInner.getHealth(), 146.3, 0.15,
                                    "Red Blade E-B venting 90 heat deals +54% bonus (95*1.54=146.3)");
                            near(BASE_HP - ebRedOuter.getHealth(), 146.3, 0.15,
                                    "Red Blade E-B widens radius to 7 blocks");
                            h.assertTrue(ebInnerSlow[0], "Red Blade E-B applies 40% slow within inner 3.8 blocks");
                        }

                        // Tick 14: E-A cage is open (opened at tick 11); cross rim on both cages
                        if (age == 14) {
                            eaNormEnemy.setPos(eaNormOrigin.add(0, 0, 7.9));
                            eaRedEnemy.setPos(eaRedOrigin.add(0, 0, 7.9));
                        }
                        if (age == 15) {
                            h.assertTrue(PlayerDataProvider.get(eaNormEnemy).getBuff("g1_root") == 14,
                                    "Normal E-A rim crossing applies 0.7s (14t) root: "
                                            + PlayerDataProvider.get(eaNormEnemy).getBuff("g1_root"));
                            near(BASE_HP - eaNormEnemy.getHealth(), 55.0, 0.1,
                                    "Normal E-A rim crossing deals 55 rim burn");

                            h.assertTrue(PlayerDataProvider.get(eaRedEnemy).getBuff("g1_root") == 20,
                                    "Red Blade E-A rim crossing extends root to 1.0s (20t): "
                                            + PlayerDataProvider.get(eaRedEnemy).getBuff("g1_root"));
                            near(BASE_HP - eaRedEnemy.getHealth(), 74.25, 0.15,
                                    "Red Blade E-A rim crossing deals 55 + 35% rim burst (74.25)");
                            near(BASE_HP - eaRedBystander.getHealth(), 19.25, 0.1,
                                    "Red Blade E-A rim burst splashes 35% (19.25) to bystander within 2.5 blocks");

                            // Move back inside for duplicate-crossing check
                            eaNormEnemy.setPos(eaNormOrigin.add(0, 0, 4.0));
                        }
                        if (age == 16) {
                            // Verify W+Q detonation consumed trail once (40 W + 46*2 Q + 35 trail = 167)
                            h.assertTrue(FlameTrails.count(wqActor) == 0, "Q sweep consumes friendly W trail");
                            near(BASE_HP - wqEnemy.getHealth(), 167.0, 0.15,
                                    "W dash (40) + Q two cuts (92) + single trail detonation (35) = 167");

                            // Verify R-B locked Q fired 3rd Red Blade Fissure Wave
                            near(BASE_HP - rbLockFar.getHealth(), 42.0, 0.1,
                                    "Q during R-B 75 lock fires Red Blade 3rd Fissure Wave");

                            // Cross rim a 2nd time on normal E-A
                            eaNormEnemy.setPos(eaNormOrigin.add(0, 0, 7.9));
                        }
                        if (age == 17) {
                            near(BASE_HP - eaNormEnemy.getHealth(), 55.0, 0.1,
                                    "E-A rim crossing triggers at most once per hero per cage");
                        }

                        // Tick 20: R-A Overheat landed at tick 19; R-B locked W cast; PA Red Blade Q cast
                        if (age == 20) {
                            near(BASE_HP - raOhTarget.getHealth(), 195.75, 0.15,
                                    "Overheat R-A deals +45% landing damage (135*1.45=195.75)");
                            near(BASE_HP - raOhOuter.getHealth(), 195.75, 0.15,
                                    "Overheat R-A expands radius to 6 blocks");
                            h.assertTrue(PlayerDataProvider.get(raOhTarget).getBuff("g1_stun") > 0,
                                    "Overheat R-A stuns enemies on landing (0.6s)");

                            // Cast W during R-B 75 lock -> stays 75 & spawns Magma Trail
                            SkillSystem.cast(rbLockActor, CharacterType.SLOT_W);
                            h.assertTrue(FurnaceHeat.heat(rbLockActor) == 75
                                    && FurnaceHeat.state(rbLockActor) == FurnaceHeat.STATE_LOCKED_RED,
                                    "W during R-B 75 lock stays locked at 75");

                            // Verify PA normal Q did NOT apply Ember Burn (still same HP after >20t)
                            near(paEnemy.getHealth(), paEnemyAfterNormalQ[0], 0.01,
                                    "PA does NOT apply Ember Burn on normal (non-Red-Blade) Q hit");
                            // Now set heat 60 (Red Blade) and cast Q -> sweep 1 applies burn, sweep 2 heals 6% lost HP (300)
                            PlayerDataProvider.get(paActor).setCooldown("g1_fenjue_n1", 0);
                            FurnaceHeat.setHeat(paActor, 60);
                            SkillSystem.cast(paActor, CharacterType.SLOT_Q);
                        }

                        // Tick 27: R-A Red Blade landed at tick 26; R-B locked W trail check; PA burning-hero heal check
                        if (age == 27) {
                            h.assertTrue(FlameTrails.count(raRedActor) == 0,
                                    "R-A landing auto-ignites and consumes nearby friendly W trail");
                            near(BASE_HP - raRedTrailEnemy.getHealth(), 75.0, 0.15,
                                    "Trail enemy takes W dash (40) + R-A trail ignition (35) = 75");
                            near(BASE_HP - raRedTarget.getHealth(), 168.75, 0.15,
                                    "Red Blade R-A deals +25% landing damage (135*1.25=168.75)");
                            near(BASE_HP - raRedOuter.getHealth(), 168.75, 0.15,
                                    "Red Blade R-A expands radius to 6 blocks");

                            var lockTrails = FlameTrails.active(rbLockActor);
                            h.assertTrue(lockTrails.size() == 1 && lockTrails.getFirst().isMagma(),
                                    "W during R-B 75 lock spawns upgraded Magma Trail");

                            // PA second Q sweep (tick 27) hit burning hero -> healed 6% of 5000 = 300 HP
                            near(paActor.getHealth(), 5300.0, 0.2,
                                    "PA heals 6% lost HP (300) when Red Blade skill hits already-burning hero");
                        }

                        if (age == 30) {
                            h.assertTrue(raRedSlow[0], "Red Blade R-A applies 40% slow on landing");
                        }

                        // Tick 32: record paEnemy HP after Red Blade Q finishes; tick 44 verifies 1st bonus-AD true burn pulse (13.6)
                        if (age == 32) {
                            paEnemyBeforeBurn[0] = paEnemy.getHealth();
                        }
                        if (age == 44) {
                            near(paEnemyBeforeBurn[0] - paEnemy.getHealth(), 13.6, 0.1,
                                    "PA Red Blade Ember Burn deals bonus-AD true damage pulse (10 + 30*0.12 = 13.6)");
                        }

                        // Tick 35: PA vents via E-B while 100t heal ICD is active (should NOT heal again)
                        if (age == 35) {
                            SkillSystem.cast(paActor, CharacterType.SLOT_E);
                        }
                        if (age == 48) {
                            near(paActor.getHealth(), 5300.0, 0.2,
                                    "PA respects 5s (100t) heal internal cooldown on vent");
                        }

                        // Tick 68: W normal & Magma trail full 3-pulse DoT check (spawned at tick 7 -> pulses 27/47/67)
                        if (age == 68) {
                            h.assertTrue(wNormSlow[0] && FlameTrails.count(wNormActor) == 0,
                                    "Normal W trail slowed 15% and expired after 3s");
                            near(BASE_HP - wNormEnemy.getHealth(), 88.0, 0.15,
                                    "Normal W dash (40) + 3 trail ticks (3*16=48) = 88");
                            h.assertTrue(wRedSlow[0] && FlameTrails.count(wRedActor) == 0,
                                    "Red Blade Magma Trail slowed 30% and expired after 3s");
                            near(BASE_HP - wRedEnemy.getHealth(), 112.0, 0.15,
                                    "Red Blade W dash (40) + 3 Magma ticks (3*24=72) = 112");
                        }

                        // Overheat 70-tick boundary (entered at tick 1 -> still overheated at 70, resets to 0 at 71)
                        if (age == 70) {
                            h.assertTrue(FurnaceHeat.isOverheated(ohActor) && FurnaceHeat.heat(ohActor) == 100,
                                    "Overheat persists through tick 69 of its 70-tick duration");
                        }
                        if (age == 71) {
                            h.assertTrue(!FurnaceHeat.isOverheated(ohActor)
                                    && FurnaceHeat.heat(ohActor) == 0
                                    && FurnaceHeat.state(ohActor) == FurnaceHeat.STATE_NORMAL
                                    && PlayerDataProvider.get(ohActor).getBuff(FurnaceHeat.HEAT_KEY) == 0
                                    && PlayerDataProvider.get(ohActor).getBuff(FurnaceHeat.STATE_KEY) == 0,
                                    "Overheat ends after 70 ticks and resets heat to 0");
                            near(ohActor.getAttributeValue(ModAttributes.ATTACK_SPEED) / ohBaseAs, 1.0, 0.01,
                                    "Attack speed restores after Overheat ends");
                        }

                        // Natural decay check on zeroQ (gained 25 heat at tick 1 -> delay 80t -> -1 every 2t)
                        if (age == 81) {
                            h.assertTrue(FurnaceHeat.heat(zeroQ) == 25,
                                    "Heat does not decay before 4s (80t) delay: " + FurnaceHeat.heat(zeroQ));
                        }
                        if (age == 83) {
                            h.assertTrue(FurnaceHeat.heat(zeroQ) == 24,
                                    "Heat decays by 1 after 80t delay + 2t interval: " + FurnaceHeat.heat(zeroQ));
                        }
                        if (age == 101) {
                            h.assertTrue(FurnaceHeat.heat(zeroQ) == 15,
                                    "Heat decays at -10/s (-10 over 20t): " + FurnaceHeat.heat(zeroQ));
                        }

                        // R-B 100-tick lock expiry (started tick 1 -> unlocked at tick 102)
                        if (age == 102) {
                            h.assertTrue(!FurnaceHeat.isLockedRed(rbLockActor)
                                    && FurnaceHeat.state(rbLockActor) == FurnaceHeat.STATE_RED_BLADE
                                    && FurnaceHeat.heat(rbLockActor) == 75,
                                    "R-B 75 lock expires after 100t and transitions back to Red Blade 75");
                        }

                        // PA 2nd heal after 100t ICD (previous heal at tick 27 -> ready at 127; vent E-B at 130 -> triggers at 141)
                        if (age == 130) {
                            PlayerDataProvider.get(paActor).setCooldown("g1_fenjue_mb", 0);
                            FurnaceHeat.setHeat(paActor, 60);
                            SkillSystem.cast(paActor, CharacterType.SLOT_E);
                        }
                        if (age == 131) {
                            h.assertTrue(FurnaceHeat.heat(zeroQ) == 0
                                    && PlayerDataProvider.get(zeroQ).getBuff(FurnaceHeat.HEAT_KEY) == 0,
                                    "Heat decays smoothly all the way to 0");
                        }
                        if (age == 145) {
                            // Lost HP was 10000 - 5300 = 4700; 6% = 282 -> 5582
                            near(paActor.getHealth(), 5582.0, 0.3,
                                    "PA heals 6% lost HP (282) on active E-B vent once 100t ICD has elapsed");
                        }

                        if (age == FINISH_TICK) {
                            cleanup();
                            System.out.println("[MYRIAD-FENJUE-FURNACE] PASS: Fenjue-only mirror fixtures, half-speed wave/real-time heat, logout and match reset, 0-mana heat buildup, 80t delay + -10/s decay, clear/switch/death cleanup, 85+25 Rumble boundary, 70t Overheat lock/AS/2.5b cleave/reset, W normal+Magma trail + Q single detonation, E-A rim root/Red burst/once-per-hero, E-B normal+Red vent scaling/7b/slow, R-A Red/Overheat vent+stun+trail ignition, R-B physical shield+100t 75-lock, PA burn+ICD heal, PB heat basic+Overheat haste/DR/3.2b cleave");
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

    private Vec3 arena() {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 4) * 32, 76 + (idx / 4) * 20, 6));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -8; x <= 8; x++) {
            for (int z = -4; z <= 18; z++) {
                for (int y = -1; y <= 8; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {}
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
            data.setSkillLevel(FirstGroupSkills.node("fenjue", idx).getId(), 1);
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
        for (ServerPlayer p : actors) {
            com.myriad.combat.effect.WindWallSystem.clearFor(p.getUUID());
            AbilityRuntime.clear(p);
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
