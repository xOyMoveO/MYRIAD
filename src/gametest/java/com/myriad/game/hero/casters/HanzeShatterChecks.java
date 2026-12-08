package com.myriad.game.hero.casters;

import com.myriad.game.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.TrainingMode;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.rework.FirstGroupGrowth;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.character.skills.hanze.rework.FrostShatter;
import com.myriad.character.skills.hanze.rework.IceBarriers;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.MagicBullet;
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
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Comprehensive server GameTest for Hanze's Issue #155 Brittle Freeze & Ice Barrier Shatter rework. */
public final class HanzeShatterChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINISH_TICK = 165;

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

    private HanzeShatterChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void run(GameTestHelper h) {
        new HanzeShatterChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);

        try {
            // Arena 0: Frost 3-stack Brittle Freeze, 100t immunity slow, 120t expiry & cleanup.
            Vec3 o0 = arena();
            ServerPlayer a0 = hero(o0, "hanze", Faction.GUARDIAN, false);
            ServerPlayer a0Expire = hero(o0.add(-4, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a0Freeze = hero(o0.add(0, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a0Switch = hero(o0.add(4, 0, 0), "hanze", Faction.GUARDIAN, false);
            learn(a0, 2, 3);
            var a0Cast = AbilityRuntime.context(a0, FirstGroupSkills.node("hanze", 2));
            FrostShatter.addStacks(a0Cast, a0Expire, 1);
            h.assertTrue(FrostShatter.stacks(a0, a0Expire) == 1, "Initial 1 Frost stack tracked");
            boolean froze = FrostShatter.addStacks(a0Cast, a0Freeze, 3);
            h.assertTrue(froze && FrostShatter.stacks(a0, a0Freeze) == 0
                    && FrostShatter.isBrittle(a0, a0Freeze)
                    && FrostShatter.inRootImmunity(a0, a0Freeze)
                    && PlayerDataProvider.get(a0Freeze).getBuff("g1_root") == FrostShatter.FREEZE_ROOT_TICKS,
                    "3 Frost stacks trigger Brittle Freeze (24t root + 50t brittle + 100t immunity)");

            IceBarriers.spawnWall(AbilityRuntime.context(a0Switch, FirstGroupSkills.node("hanze", 3)),
                    o0.add(4, 0, 4), new Vec3(0, 0, 1));
            FrostShatter.addStacks(AbilityRuntime.context(a0Switch, FirstGroupSkills.node("hanze", 2)), a0Freeze, 2);
            PlayerDataProvider.get(a0Switch).setCharacterId("sulan");
            AbilityRuntime.tick(a0Switch);
            h.assertTrue(!IceBarriers.hasWall(a0Switch) && FrostShatter.stacks(a0Switch, a0Freeze) == 0,
                    "Role switch clears barriers and Frost ledger");

            // Arena 1: Q (g2_hanze_n1) 3-shard stacking + Heavy 3rd Shard shattering Brittle with 4.5b 60% splash.
            Vec3 o1 = arena();
            ServerPlayer a1a = hero(o1.add(-4, 0, 0), "hanze", Faction.GUARDIAN, false);
            ServerPlayer a1Fresh = hero(o1.add(-4, 0, 3), "shuo", Faction.DESTRUCTION, true);
            learn(a1a, 2);
            ServerPlayer a1b = hero(o1.add(3, 0, 0), "hanze", Faction.GUARDIAN, false);
            ServerPlayer a1Pre = hero(o1.add(3, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a1Splash = hero(o1.add(6.5, 0, 3), "shuo", Faction.DESTRUCTION, true);
            learn(a1b, 2);
            FrostShatter.addStacks(AbilityRuntime.context(a1b, FirstGroupSkills.node("hanze", 2)), a1Pre, 1);

            // Arena 2: W (g2_hanze_n2) 5x3 Frost Wall + 163 shield + blocks enemy walk/dash, passes ally, leap clears, Q3 shatters wall.
            Vec3 o2 = arena();
            ServerPlayer a2 = hero(o2, "hanze", Faction.GUARDIAN, false);
            learn(a2, 2, 3);
            ServerPlayer a2WallEnemy = hero(o2.add(2.0, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a2Mover = hero(o2.add(-1.5, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a2DashEnemy = hero(o2.add(-2, 0, 4.0), "chixiao", Faction.DESTRUCTION, true);
            ServerPlayer a2DashAlly = hero(o2.add(2, 0, 4.0), "chixiao", Faction.GUARDIAN, true);

            // Arena 3: E-A (g2_hanze_ma) 17t charge + direct freeze + shatters pre-brittle + expands 4.5 -> 6.0 when hitting own wall.
            Vec3 o3 = arena();
            ServerPlayer a3 = hero(o3, "hanze", Faction.GUARDIAN, false);
            learn(a3, 3, 4);
            ServerPlayer a3PreBrittle = hero(o3.add(0, 0, 5.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a3Expanded = hero(o3.add(0, 0, 10.6), "shuo", Faction.DESTRUCTION, true);

            // Arena 4: E-B (g2_hanze_mb) 2x crit + 60deg/6b behind shotgun on Brittle; pierces W wall for 6x7 super shotgun.
            Vec3 o4 = arena();
            ServerPlayer a4a = hero(o4.add(-5, 0, 0), "hanze", Faction.GUARDIAN, false);
            learn(a4a, 5);
            ServerPlayer a4Brittle = hero(o4.add(-5, 0, 4.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a4Behind = hero(o4.add(-3.0, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a4a, FirstGroupSkills.node("hanze", 5)), a4Brittle);

            ServerPlayer a4b = hero(o4.add(4, 0, 0), "hanze", Faction.GUARDIAN, false);
            learn(a4b, 3, 5);
            ServerPlayer a4WallTarget = hero(o4.add(6.0, 0, 9.0), "shuo", Faction.DESTRUCTION, true);

            // Arena 5: P-A (basic on slowed + shatter bonus & Q/W -40t CD) and P-B (freeze/shatter shield + shielded retaliation slow/+1 Frost).
            Vec3 o5 = arena();
            ServerPlayer a5a = hero(o5.add(-4, 0, 0), "hanze", Faction.GUARDIAN, false);
            learn(a5a, 0, 2, 3);
            ServerPlayer a5aEnemy = hero(o5.add(-4, 0, 3), "shuo", Faction.DESTRUCTION, true);

            ServerPlayer a5b = hero(o5.add(4, 0, 0), "hanze", Faction.GUARDIAN, true);
            learn(a5b, 1, 3);
            ServerPlayer a5bFreezeVictim = hero(o5.add(4, 0, -1.5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a5bAttacker = hero(o5.add(4, 0, 2.5), "shuo", Faction.DESTRUCTION, true);

            // Arena 6: U-A (g2_hanze_ua) blizzard pulses + 30t recast gate -> shatter all Brittle & walls with 45% overlap decay.
            Vec3 o6 = arena();
            ServerPlayer a6 = hero(o6, "hanze", Faction.GUARDIAN, false);
            learn(a6, 3, 6);
            ServerPlayer a6Enemy = hero(o6.add(0, 0, 6.0), "shuo", Faction.DESTRUCTION, true);

            // Arena 7: U-B (g2_hanze_ub) ally 6b shield + 5b direct Brittle freeze + 8b curved Winter Bastion & collapse + clear().
            Vec3 o7 = arena();
            ServerPlayer a7 = hero(o7, "hanze", Faction.GUARDIAN, true);
            learn(a7, 2, 5, 7);
            ServerPlayer a7Ally = hero(o7.add(3, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a7CloseEnemy = hero(o7.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a7BastionVictim = hero(o7.add(3.0, 0, 8.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a7DashEnemy = hero(o7.add(0, 0, 3.0), "chixiao", Faction.DESTRUCTION, true);

            final int[] ticksDone = {0};
            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                final int age = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer p : actors) {
                            PlayerDataProvider.get(p).tickBuffs();
                            AbilityRuntime.tick(p);
                            MagicBullet.tickBullets(p, PlayerDataProvider.get(p));
                        }
                        // Tick damage cooldowns clean.
                        for (ServerPlayer p : actors) p.damageCooldownTime = 0;

                        if (age == 1) {
                            // Arena 1 Q casts
                            SkillSystem.cast(a1a, FirstGroupSkills.node("hanze", 2).slot());
                            SkillSystem.cast(a1b, FirstGroupSkills.node("hanze", 2).slot());

                            // Arena 2 W wall at (0,0,6)
                            aimGround(a2, 6.0);
                            SkillSystem.cast(a2, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a2);
                            h.assertTrue(IceBarriers.hasWall(a2)
                                    && PlayerDataProvider.get(a2).getDirectBuff(IceBarriers.BUFF_WALL) > 0,
                                    "A2: W spawns Frost Wall & syncs g2_hanze_wall");
                            near(ModShieldSystem.value(a2), 163.0, 0.2, "A2: W grants 163 Frost Shield (lv1 S=30)");

                            // Dash blocking & ally pass & overhead leap check
                            a2.setXRot(0);
                            h.assertTrue(!AbilityTargeting.clearSweep(a2DashEnemy, new Vec3(0, 0, 3.5)),
                                    "A2: Enemy ground dash is blocked by Frost Wall");
                            h.assertTrue(AbilityTargeting.clearSweep(a2DashAlly, new Vec3(0, 0, 3.5)),
                                    "A2: Allied ground dash passes smoothly through Frost Wall");
                            h.assertTrue(AbilityTargeting.clearArc(a2DashEnemy, o2.add(-2, 0, 8.5), 10, 4.0),
                                    "A2: High arc leap clears overhead of 3-block Frost Wall");

                            // Arena 3: plant W wall at z=4 on tick 1; pre-brittle target at z=7; E-A at z=5 on tick 3
                            aimGround(a3, 4.0);
                            SkillSystem.cast(a3, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a3);
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a3, FirstGroupSkills.node("hanze", 4)), a3PreBrittle);

                            // Arena 4: E-B on Brittle target on tick 1; a4b plants W wall on tick 1 and casts E-B on tick 3
                            SkillSystem.cast(a4a, FirstGroupSkills.node("hanze", 5).slot());
                            aimGround(a4b, 4.0);
                            SkillSystem.cast(a4b, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a4b);

                            // Arena 5a: slow enemy, shoot basic -> P-A stacks; repeat inside 50t ICD -> no stack
                            AbilityRuntime.context(a5a, FirstGroupSkills.node("hanze", 2)).slow(a5aEnemy, 0.25f, 80);
                            basic(a5a, a5aEnemy);

                            // Arena 5b: freeze enemy -> P-B grants 87 shield (120t ICD) & cooldown buff
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a5b, FirstGroupSkills.node("hanze", 1)), a5bFreezeVictim);
                            near(ModShieldSystem.value(a5b), 87.0, 0.2, "A5b: P-B grants 87 shield on freezing enemy hero");
                            h.assertTrue(PlayerDataProvider.get(a5b).getBuff("g2_hanze_pb_cd") > 110,
                                    "A5b: P-B sets 120t cooldown buff");
                            // Attacker hits shielded Hanze -> 25% slow + 1 Frost stack (50t ICD)
                            DamageCalc.dealSkillDamage(a5bAttacker, a5b, 20f, DamageCalc.Kind.PHYSICAL, 0);

                            // Arena 6: W wall at z=5 on tick 1; U-A at z=5 on tick 3
                            aimGround(a6, 5.0);
                            SkillSystem.cast(a6, FirstGroupSkills.node("hanze", 3).slot());
                            AbilityRuntime.confirm(a6);

                            // Arena 7: U-B Winter Bastion
                            SkillSystem.cast(a7, FirstGroupSkills.node("hanze", 7).slot());
                            near(ModShieldSystem.value(a7), 240.4, 0.2, "A7: U-B shields caster 240.4");
                            near(ModShieldSystem.value(a7Ally), 240.4, 0.2, "A7: U-B shields 6b ally 240.4");
                            near(BASE_HP - a7CloseEnemy.getHealth(), 108.5, 0.2, "A7: U-B damages 5b enemy 108.5");
                            h.assertTrue(FrostShatter.isBrittle(a7, a7CloseEnemy) && IceBarriers.hasBastion(a7),
                                    "A7: U-B direct Brittle freezes & spawns curved Winter Bastion");
                            h.assertTrue(!AbilityTargeting.clearSweep(a7DashEnemy, new Vec3(0, 0, 3.0)),
                                    "A7: Winter Bastion blocks enemy ground dash across z=4.5");
                        }

                        if (age == 4) {
                            aimGround(a3, 5.0);
                            SkillSystem.cast(a3, FirstGroupSkills.node("hanze", 4).slot());
                            AbilityRuntime.confirm(a3);
                            a4b.setXRot(0);
                            SkillSystem.cast(a4b, FirstGroupSkills.node("hanze", 5).slot());
                            aimGround(a6, 5.0);
                            SkillSystem.cast(a6, FirstGroupSkills.node("hanze", 6).slot());
                            AbilityRuntime.confirm(a6);
                        }

                        if (age == 5) {
                            // Arena 2: walk enemy across z=6 -> tick pushes back out of wall!
                            a2Mover.teleportTo(o2.x - 1.5, o2.y, o2.z + 5.8);
                            AbilityRuntime.tick(a2);
                            h.assertTrue(a2Mover.getZ() > o2.z + 6.3,
                                    "A2: Walking into Frost Wall pushes enemy back to entry side; z=" + a2Mover.getZ());

                            // Arena 5b: second hit inside 50t ICD does not add Frost; first added 1 stack
                            h.assertTrue(FrostShatter.stacks(a5b, a5bAttacker) == 1,
                                    "A5b: Shielded retaliation adds +1 Frost stack on hero hit");
                            near(speedRatio(a5bAttacker), 0.75, 0.02, "A5b: Shielded retaliation slows attacker 25%");
                            DamageCalc.dealSkillDamage(a5bAttacker, a5b, 20f, DamageCalc.Kind.PHYSICAL, 0);
                            h.assertTrue(FrostShatter.stacks(a5b, a5bAttacker) == 1,
                                    "A5b: Retaliate ICD prevents duplicate Frost within 50t");
                        }

                        if (age == 12) {
                            // Arena 5a: first basic hit slowed target -> +1 stack; second basic within 50t ICD -> still 1
                            h.assertTrue(FrostShatter.stacks(a5a, a5aEnemy) == 1,
                                    "A5a: P-A basic adds +1 Frost on slowed target");
                            basic(a5a, a5aEnemy);
                            // Arena 6: U-A recast must fail before 30t
                            h.assertTrue(!FirstGroupSkills.node("hanze", 6).recastAvailable(
                                    AbilityRuntime.context(a6, FirstGroupSkills.node("hanze", 6))),
                                    "A6: U-A recast locked before 1.5s (30t)");
                        }

                        if (age == 24) {
                            // Arena 1 verify: Q fresh froze (3 shards = 103.8), Q pre-1 froze at shard 2 & shattered at shard 3!
                            near(BASE_HP - a1Fresh.getHealth(), 103.8, 0.2, "A1: Q 3 shards hit & freeze fresh target");
                            h.assertTrue(FrostShatter.isBrittle(a1a, a1Fresh), "A1: Q 3 shards make fresh target Brittle");
                            near(BASE_HP - a1Pre.getHealth(), 167.3, 0.3, "A1: Q 3rd shard shatters pre-1 Brittle target (103.8 + 63.5)");
                            h.assertTrue(!FrostShatter.isBrittle(a1b, a1Pre)
                                    && PlayerDataProvider.get(a1Pre).getBuff("g1_root") > 0,
                                    "A1: Shatter consumes Brittle WITHOUT removing remaining root");
                            near(BASE_HP - a1Splash.getHealth(), 38.1, 0.2, "A1: Shatter splashes 60% (38.1) to 3.5b enemy");
                            h.assertTrue(FrostShatter.stacks(a1b, a1Splash) == 1, "A1: Shatter splash adds +1 Frost stack");

                            // Arena 3 verify: E-A expanded to 6b & hit both a3PreBrittle (shatter + nuke) & a3Expanded (5.4b)
                            h.assertTrue(!IceBarriers.hasWall(a3), "A3: E-A shattered overlapping Frost Wall");
                            near(BASE_HP - a3Expanded.getHealth(), 135.4, 0.3, "A3: Wall-shatter expands E-A radius to 6.0b (hits 5.4b target)");
                            h.assertTrue(FrostShatter.isBrittle(a3, a3Expanded) && PlayerDataProvider.get(a3Expanded).getBuff("g1_root") > 0,
                                    "A3: E-A directly Brittle-freezes enemies");
                            near(BASE_HP - a3PreBrittle.getHealth(), 63.5 + 63.5 + 135.4, 0.4,
                                    "A3: Pre-brittle target suffers Wall Shatter (63.5) + Brittle Shatter (63.5) + E-A (135.4)");
                            h.assertTrue(FrostShatter.isBrittle(a3, a3PreBrittle), "A3: E-A refreshes Brittle after shatter");

                            // Arena 4 verify: E-B 2x Brittle crit + behind 60deg shotgun + piercing W wall 6x7 super shotgun
                            near(BASE_HP - a4Brittle.getHealth(), 195.2, 0.3, "A4: E-B 2x crits Brittle target (195.2)");
                            near(BASE_HP - a4Behind.getHealth(), 63.44, 0.3, "A4: E-B sprays 65% shotgun behind Brittle target");
                            h.assertTrue(FrostShatter.stacks(a4a, a4Behind) == 2, "A4: E-B behind shotgun adds +2 Frost");
                            h.assertTrue(!IceBarriers.hasWall(a4b), "A4: E-B piercing wall shatters Frost Wall");
                            near(BASE_HP - a4WallTarget.getHealth(), 113.0, 0.3, "A4: E-B wall pierce deals 113.0 super shotgun across 6x7");
                            h.assertTrue(FrostShatter.stacks(a4b, a4WallTarget) == 2, "A4: Wall pierce shotgun adds +2 Frost");

                            // Arena 5a verify: second basic within ICD kept 1 stack; now set Q/W 100t CD + Brittle & fire Q to trigger P-A shatter bonus + CD refund
                            h.assertTrue(FrostShatter.stacks(a5a, a5aEnemy) == 1, "A5a: P-A basic respects 50t ICD");
                            FrostShatter.directBrittleFreeze(AbilityRuntime.context(a5a, FirstGroupSkills.node("hanze", 2)), a5aEnemy);
                            var a5Data = PlayerDataProvider.get(a5a);
                            a5Data.setCooldown("g2_hanze_n1", 0);
                            a5aEnemy.setHealth(BASE_HP);
                            SkillSystem.cast(a5a, FirstGroupSkills.node("hanze", 2).slot());
                            a5Data.setCooldown("g2_hanze_n1", 100);
                            a5Data.setCooldown("g2_hanze_n2", 100);

                            // Arena 2: clear Q cooldown and fire Q directly at W wall center
                            a2WallEnemy.setHealth(BASE_HP);
                            PlayerDataProvider.get(a2).setCooldown("g2_hanze_n1", 0);
                            a2.setXRot(0);
                            SkillSystem.cast(a2, FirstGroupSkills.node("hanze", 2).slot());
                        }

                        if (age == 37) {
                            // Arena 2 verify: Q 3rd shard shattered W wall (wall gone, wall enemy hit 63.5 + 2 Frost -> total 3 stacks -> Freeze!)
                            h.assertTrue(!IceBarriers.hasWall(a2)
                                    && PlayerDataProvider.get(a2).getDirectBuff(IceBarriers.BUFF_WALL) == 0,
                                    "A2: Q 3rd Heavy Shard shatters own Frost Wall");
                            near(BASE_HP - a2WallEnemy.getHealth(), 63.5, 0.3, "A2: Wall shatter blasts 5b enemy for 63.5");
                            h.assertTrue(FrostShatter.isBrittle(a2, a2WallEnemy),
                                    "A2: Wall 1 stack + wall shatter +2 stacks freezes wall enemy into Brittle");

                            // Arena 5a verify: Q hit Brittle enemy with P-A (base 63.5 + PA 27.5 = 91.0) & refunded Q & W CD by 40t!
                            near(BASE_HP - a5aEnemy.getHealth(), 3 * 34.6 + 91.0, 0.4,
                                    "A5a: P-A adds 27.5 Shatter magic damage");
                            h.assertTrue(PlayerDataProvider.get(a5a).getCooldown("g2_hanze_n1") <= 60
                                    && PlayerDataProvider.get(a5a).getCooldown("g2_hanze_n2") <= 60,
                                    "A5a: Shatter refunds Q and W cooldowns by 40t each");

                            // Arena 6: verify recast buff unlocked at 30t (started tick 4 -> tick 34)
                            h.assertTrue(PlayerDataProvider.get(a6).getBuff("g2_hanze_ua_recast") > 0,
                                    "A6: U-A recast unlocks after 30t");
                        }

                        if (age == 56) {
                            // Arena 0: check immunity window re-stack (Brittle + 40% slow, NO root!)
                            a0Freeze.removeEffect(net.minecraft.world.effect.MobEffects.SLOWNESS);
                            PlayerDataProvider.get(a0Freeze).setBuff("g1_root", 0);
                            boolean frozeImm = FrostShatter.addStacks(a0Cast, a0Freeze, 3);
                            h.assertTrue(frozeImm && FrostShatter.isBrittle(a0, a0Freeze)
                                    && PlayerDataProvider.get(a0Freeze).getBuff("g1_root") == 0,
                                    "A0: Repeat 3-stack within 100t immunity grants Brittle without extending root");
                            near(speedRatio(a0Freeze), 0.60, 0.02, "A0: Immunity window turns freeze root into 40% slow");
                        }

                        if (age == 67) {
                            // Arena 6: after U-A pulse 3 (tick 64) made a6Enemy Brittle, recast U-A -> shatters wall + Brittle with 45% overlap decay!
                            h.assertTrue(FrostShatter.isBrittle(a6, a6Enemy), "A6: U-A pulse 3 froze enemy into Brittle");
                            float hpBeforeRecast = a6Enemy.getHealth();
                            SkillSystem.cast(a6, FirstGroupSkills.node("hanze", 6).slot());
                            float recastDmg = hpBeforeRecast - a6Enemy.getHealth();
                            near(recastDmg, 63.5 + 63.5 * 0.45, 0.4,
                                    "A6: U-A recast shatters wall + Brittle enemy with 45% overlap decay");
                            h.assertTrue(!IceBarriers.hasWall(a6) && !FrostShatter.isBrittle(a6, a6Enemy),
                                    "A6: U-A recast consumes both wall and Brittle");

                            // Arena 7: shatter Winter Bastion with E-B lance -> 8b Bastion super shotgun hits a7BastionVictim & clears Bastion!
                            a7.setXRot(0);
                            SkillSystem.cast(a7, FirstGroupSkills.node("hanze", 5).slot());
                        }

                        if (age == 75) {
                            h.assertTrue(!IceBarriers.hasBastion(a7), "A7: E-B shatters Winter Bastion");
                            near(BASE_HP - a7BastionVictim.getHealth(), 113.0, 0.3,
                                    "A7: Bastion collapse hits 8b wide zone for 113.0 & +2 Frost");
                            h.assertTrue(FrostShatter.stacks(a7, a7BastionVictim) == 2,
                                    "A7: Bastion collapse adds +2 Frost");
                        }

                        if (age == 125) {
                            // Arena 0: 120t expiry cleared a0Expire stacks
                            h.assertTrue(FrostShatter.stacks(a0, a0Expire) == 0,
                                    "A0: Frost stacks expire after 120 real ticks");
                        }

                        if (age == FINISH_TICK) {
                            // Clear lifecycle verification on a7
                            AbilityRuntime.clear(a7);
                            h.assertTrue(!IceBarriers.hasBastion(a7) && !IceBarriers.hasWall(a7)
                                    && FrostShatter.stacks(a7, a7BastionVictim) == 0,
                                    "A7: AbilityRuntime.clear removes all barriers and Frost entries");
                            ticksDone[0] = age;
                            cleanup();
                            System.out.println("[MYRIAD-HANZE-SHATTER] PASS: all 8 Brittle Freeze & Ice Barrier Shatter arenas verified");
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
        int i = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(4, 90 + i * 18, 4));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -10; x <= 10; x++) {
            for (int z = -2; z <= 18; z++) {
                setBlock(base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 4; y++) {
                    BlockPos airPos = base.offset(x, y, z);
                    if (!h.getLevel().getBlockState(airPos).isAir()) {
                        setBlock(airPos, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private void setBlock(BlockPos pos, BlockState state) {
        savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {}
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(1);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(p, data);
        FirstGroupGrowth.initialize(p, data);
        data.setModMaxHealth(BASE_HP);
        data.setModHealthInitialized(true);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(BASE_HP);
        p.setHealth(BASE_HP);
        data.setMana(900);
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

    private static void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node("hanze", idx).getId(), 1);
        }
    }

    private static void aimGround(ServerPlayer p, double distance) {
        p.setYRot(0);
        p.setXRot((float) Math.toDegrees(Math.atan2(p.getEyeHeight(), distance)));
    }

    private static void basic(ServerPlayer actor, LivingEntity target) {
        if (MagicBullet.isMage(actor)) {
            actor.setYRot(0);
            actor.setXRot(0);
            MagicBullet.tryFire(actor, actor.getMainHandItem());
            return;
        }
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
        actor.attack(target);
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
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            MagicBullet.clearFor(p.getUUID());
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
