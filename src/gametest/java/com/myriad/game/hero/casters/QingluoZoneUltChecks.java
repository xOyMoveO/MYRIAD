package com.myriad.game.hero.casters;

import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.character.skills.qingluo.QingluoRework;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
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
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/** Comprehensive server GameTest for Qingluo Issues #292 (E-A/R-A), #293 (R-B BorrowedLife), and #294 (8-build smoke). */
public final class QingluoZoneUltChecks {
    private static final float BASE_HP = 1000f;
    private static final int BUILD_DURATION = 132;
    private static final int BUILD_START = 145;
    private static final int FINISH_TICK = BUILD_START + 8 * BUILD_DURATION;

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final boolean prevNaturalRegen;
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private int arenaIndex;
    private boolean done;

    private QingluoZoneUltChecks(GameTestHelper h) {
        this.h = h;
        this.prevNaturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new QingluoZoneUltChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());

        try {
            // --- Z0 (#292): E-A HeartPillArray (2 symmetric buds, 2x growth inside vs outside,
            // stomp immunity inside vs disappears after expiry, 1s shield refresh).
            Vec3 o0 = arena();
            ServerPlayer z0 = hero(o0, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer z0Ally = hero(o0.add(0, 0, 6), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z0Enemy = hero(o0.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(z0, 2, 3, 4);
            SpiritBuds.Bud z0OutsideBud = SpiritBuds.spawn(z0, o0.add(0, 0, -6), 0f);

            // --- Z1 (#292): R-A SpringGrove: 3 spawned buds + cap 5, <1.5s recast rejected vs >=1.5s early detonate,
            // 50% overlap decay, buds near grove center / near Qingluo / outside both, and cap trim 5->3 without bloom.
            Vec3 o1 = arena();
            ServerPlayer z1 = hero(o1, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer z1Ally = hero(o1.add(0, 0, 6), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z1Enemy = hero(o1.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer z1Auto = hero(o1.add(10, 0, 0), "qingluo", Faction.GUARDIAN, true);
            learn(z1, 2, 3, 6);
            learn(z1Auto, 2, 3, 6);
            SpiritBuds.spawn(z1, o1.add(-2, 0, 6), 0f);
            SpiritBuds.spawn(z1, o1.add(2, 0, 6), 0f);

            // --- Z2 (#293): R-B BorrowedLife target selection (12b aimed outside 8b AoE, unaimed lowest-HP-ratio incl self,
            // solo self), 4s natural ward expiry, lethal interception -> 1 HP + 3s overdraft + progress + repeat lethal no extend,
            // kill / assist / non-participant / heal (below 25%, exact 25%, damaged between heals, expiry-tick heal),
            // timeout death with originalKiller credit, and cleanup on clear.
            Vec3 o2 = arena();
            ServerPlayer z2 = hero(o2, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer z2AimedFar = hero(o2.add(0, 0, 11), "shuo", Faction.GUARDIAN, true); // 11b > 8b AoE, <= 12b aim
            ServerPlayer z2Solo = hero(o2.add(-10, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer z2Unaimed = hero(o2.add(10, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer z2Healthy = hero(o2.add(10, 0, 3), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2LowAlly = hero(o2.add(10, 0, -3), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2Killer = hero(o2.add(0, 0, 4), "chixiao", Faction.DESTRUCTION, true);
            ServerPlayer z2KillVictim = hero(o2.add(2, 0, 4), "chixiao", Faction.DESTRUCTION, true);
            ServerPlayer z2AssistVictim = hero(o2.add(-2, 0, 4), "chixiao", Faction.DESTRUCTION, true);
            ServerPlayer z2OtherVictim = hero(o2.add(-4, 0, 4), "chixiao", Faction.DESTRUCTION, true);
            ServerPlayer z2KillAlly = hero(o2.add(4, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2AssistAlly = hero(o2.add(-4, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2NonPartAlly = hero(o2.add(-6, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2DieAlly = hero(o2.add(6, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2HealBelow = hero(o2.add(0, 0, -6), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2HealExact = hero(o2.add(3, 0, -6), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2HealDmg = hero(o2.add(-3, 0, -6), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2HealExpiry = hero(o2.add(6, 0, -6), "shuo", Faction.GUARDIAN, true);
            ServerPlayer z2WardExpire = hero(o2.add(-6, 0, -6), "shuo", Faction.GUARDIAN, true);
            learn(z2, 2, 3, 7);
            learn(z2Solo, 2, 3, 7);
            learn(z2Unaimed, 2, 3, 7);

            // --- Z3 (#294): 8-build smoke matrix (P-A/B × E-A/B × R-A/B)
            Vec3 o3 = arena();
            ServerPlayer z3 = hero(o3, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer z3Ally = hero(o3.add(0, 0, 3), "shuo", Faction.GUARDIAN, true);

            ServerPlayer z3Enemy = hero(o3.add(8, 0, -2), "shuo", Faction.DESTRUCTION, true);
            Vec3 replacement = arena();
            var owner = hero(replacement, "qingluo", Faction.GUARDIAN, true);
            var previous = hero(replacement.add(0, 0, 6), "shuo", Faction.GUARDIAN, true);
            var current = hero(replacement.add(0, 0, -6), "shuo", Faction.GUARDIAN, true);
            learn(owner, 4);
            checkBudPlacement();
            var pressure = new QingluoPressureChecks(h, this);
            final float[] saved = new float[8];
            final SpiritBuds.Bud[] arrayBud = new SpiritBuds.Bud[2];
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

                    checkArrayReplacement(age, owner, previous, current);
                    pressure.tick((int)age - BUILD_START);

                    // --- Tick 1 ---
                    if (age == 1) {
                        // Z0: E-A spawns 2 symmetric buds; verify stomp immunity inside
                        castPoint(z0, 4, o0.add(0, 0, 6));
                        h.assertTrue(SpiritBuds.count(z0) == 3, "E-A spawned 2 buds alongside 1 outside bud");
                        var snap = SpiritBuds.snapshot(z0);
                        arrayBud[0] = snap.stream().filter(b -> b.id != z0OutsideBud.id).findFirst().orElseThrow();
                        z0Enemy.setPos(arrayBud[0].pos.add(0.4, 0, 0));
                        h.assertTrue(SpiritBuds.isStompProtected(z0, arrayBud[0]), "E-A bud reports stomp protection");
                        saved[0] = ModShieldSystem.value(z0Ally);
                        h.assertTrue(saved[0] > 0f, "E-A grants immediate shield inside 4.5b");

                        // Z1: R-A spawns 3 buds (cap 5), instant ripen 24b, recast rejected before 1.5s
                        castPoint(z1, 6, o1.add(0, 0, 6));
                        h.assertTrue(SpiritBuds.count(z1) == 5 && SpiritBuds.ripeCount(z1) == 5,
                                "R-A spawns 3 buds (cap 5) and ripens all 5: total=" + SpiritBuds.count(z1));
                        h.assertTrue(!SpiritBuds.canDetonateGrove(z1)
                                && PlayerDataProvider.get(z1).getBuff("g2_qingluo_ua_recast") == 0,
                                "R-A recast rejected before 1.5s delay and HUD recast flag is 0");
                        // Auto-detonate grove at o1+(10,0,0): spawn 5 far buds (>24b from center & owner) to verify 5->3 trim without bloom
                        z1Auto.setHealth(100);
                        saved[1] = z1Auto.getHealth();
                        castPoint(z1Auto, 6, o1.add(10, 0, 0));
                        for (int k = 0; k < 5; k++) {
                            SpiritBuds.spawn(z1Auto, o1.add(10, 0, 30 + k), 0f);
                        }
                        h.assertTrue(SpiritBuds.count(z1Auto) == 5, "R-A cap allows 5 buds before expiry");

                        // The exact same nominal amount must be reduced for self support, not the teammate.
                        var supportCast = AbilityRuntime.context(z2, FirstGroupSkills.node("qingluo", 2));
                        float selfBefore = z2.getHealth();
                        float allyBefore = z2AimedFar.getHealth();
                        z2.setHealth(100f);
                        z2AimedFar.setHealth(100f);
                        supportCast.heal(z2, 100f);
                        supportCast.heal(z2AimedFar, 100f);
                        h.assertTrue(Math.abs(z2.getHealth() - 145f) < .01f
                                        && Math.abs(z2AimedFar.getHealth() - 200f) < .01f,
                                "Qingluo self heal is 45% while teammate heal remains full");
                        supportCast.shield(z2, 100f, 20);
                        supportCast.shield(z2AimedFar, 100f, 20);
                        h.assertTrue(Math.abs(ModShieldSystem.value(z2) - 45f) < .01f
                                        && Math.abs(ModShieldSystem.value(z2AimedFar) - 100f) < .01f,
                                "Qingluo self shield is 45% while teammate shield remains full");
                        ModShieldSystem.clearFor(z2);
                        ModShieldSystem.clearFor(z2AimedFar);
                        z2.setHealth(selfBefore);
                        z2AimedFar.setHealth(allyBefore);

                        // Z2 target selection: aimed 11b (>8b AoE) gets ward WITHOUT AoE heal/shield
                        float farBefore = z2AimedFar.getMaxHealth() * 0.50f;
                        z2AimedFar.setHealth(farBefore);
                        face(z2, z2AimedFar.position());
                        castSkill(z2, 7);
                        h.assertTrue(BorrowedLife.isWarded(z2AimedFar)
                                && Math.abs(z2AimedFar.getHealth() - farBefore) < 0.5f
                                && ModShieldSystem.value(z2AimedFar) == 0f,
                                "R-B 11b aimed ally gets sole ward without 8b AoE heal/shield");
                        // Caster AND target both receive synced g2_qingluo_ub_ward
                        h.assertTrue(PlayerDataProvider.get(z2).getBuff("g2_qingluo_ub_ward") > 0
                                && PlayerDataProvider.get(z2AimedFar).getBuff("g2_qingluo_ub_ward") > 0,
                                "R-B syncs g2_qingluo_ub_ward to both caster and warded target");

                        // Solo self ward
                        castSkill(z2Solo, 7);
                        h.assertTrue(BorrowedLife.isWarded(z2Solo), "R-B solo cast wards self");
                        h.assertTrue(BorrowedLife.interceptLethal(z2Solo, z2Solo.damageSources().playerAttack(z2Killer), z2Killer),
                                "Self Borrowed Life still intercepts lethal damage");
                        z2Solo.setHealth(.25f * z2Solo.getMaxHealth());
                        BorrowedLife.tick(z2Solo);
                        h.assertTrue(!BorrowedLife.isOverdraft(z2Solo)
                                        && Math.abs(z2Solo.getHealth() - (.25f + .1125f * .45f) * z2Solo.getMaxHealth()) < .01f,
                                "Self Borrowed Life survivor bonus is only 45% of the ally bonus");

                        // Unaimed lowest-HP-ratio pre-heal
                        z2Unaimed.setHealth(z2Unaimed.getMaxHealth() * 0.90f);
                        z2Healthy.setHealth(z2Healthy.getMaxHealth() * 0.95f);
                        z2LowAlly.setHealth(z2LowAlly.getMaxHealth() * 0.30f);
                        z2Unaimed.setYRot(180); z2Unaimed.setXRot(-30);
                        castSkill(z2Unaimed, 7);
                        h.assertTrue(BorrowedLife.isWarded(z2LowAlly) && !BorrowedLife.isWarded(z2Healthy),
                                "R-B unaimed wards lowest pre-heal HP ratio ally");

                        // Natural 4s expiry target
                        BorrowedLife.apply(z2, z2WardExpire);

                        double baseSpeed = z2KillAlly.getAttributeValue(Attributes.MOVEMENT_SPEED);
                        double baseAttack = z2KillAlly.getAttributeValue(ModAttributes.ATTACK_SPEED);
                        // Overdraft matrix targets
                        for (ServerPlayer t : new ServerPlayer[] {
                                z2KillAlly, z2AssistAlly, z2NonPartAlly, z2DieAlly,
                                z2HealBelow, z2HealExact, z2HealDmg, z2HealExpiry}) {
                            BorrowedLife.apply(z2, t);
                            boolean intercepted = BorrowedLife.interceptLethal(
                                    t, t.damageSources().playerAttack(z2Killer), z2Killer);
                            h.assertTrue(intercepted && t.getHealth() == 1.0f && BorrowedLife.isOverdraft(t),
                                    "BorrowedLife intercepts lethal -> 1 HP overdraft");
                        }
                        // Progress synced on overdraft entry
                        h.assertTrue(PlayerDataProvider.get(z2KillAlly).getBuff("g2_qingluo_ub_progress") == 0
                                && PlayerDataProvider.get(z2KillAlly).getBuff("g2_qingluo_ub_overdraft") == BorrowedLife.OVERDRAFT_TICKS,
                                "Overdraft syncs g2_qingluo_ub_overdraft and g2_qingluo_ub_progress");

                        h.assertTrue(z2KillAlly.getAttributeValue(Attributes.MOVEMENT_SPEED) > baseSpeed * 1.24
                                && z2KillAlly.getAttributeValue(ModAttributes.ATTACK_SPEED) > baseAttack * 1.19,
                                "Overdraft grants movement and attack speed");
                        // 1. Kill survival
                        BorrowedLife.onHeroKilled(z2KillAlly, z2KillVictim);
                        h.assertTrue(!BorrowedLife.isOverdraft(z2KillAlly)
                                && BorrowedLife.lastSurviveReason(z2KillAlly.getUUID()) == BorrowedLife.SurviveReason.KILL,
                                "Kill during overdraft survives with SurviveReason.KILL");

                        h.assertTrue(Math.abs(z2KillAlly.getHealth() - (1 + .1125f * z2KillAlly.getMaxHealth())) < .01f
                                && Math.abs(z2KillAlly.getAttributeValue(Attributes.MOVEMENT_SPEED) - baseSpeed) < 1e-5
                                && Math.abs(z2KillAlly.getAttributeValue(ModAttributes.ATTACK_SPEED) - baseAttack) < 1e-5,
                                "Kill grants 11.25% bonus and removes both modifiers");
                        // 2. Assist survival
                        BorrowedLife.onHeroDamaged(z2AssistVictim, z2AssistAlly);
                        BorrowedLife.onHeroKilled(z2Killer, z2AssistVictim);
                        h.assertTrue(!BorrowedLife.isOverdraft(z2AssistAlly)
                                && BorrowedLife.lastSurviveReason(z2AssistAlly.getUUID()) == BorrowedLife.SurviveReason.ASSIST,
                                "Assist during overdraft survives with SurviveReason.ASSIST");

                        // 3. Non-participant kill does NOT survive
                        BorrowedLife.onHeroKilled(z2Killer, z2OtherVictim);
                        h.assertTrue(BorrowedLife.isOverdraft(z2NonPartAlly),
                                "Non-participant kill does NOT survive overdraft");

                        // 4. Heal survival scripts (log initial 1 HP, cumulative effective heal, current HP)
                        // Check relative to each player's actual maxHealth (hero stats override base MAX_HEALTH to 640).
                        float belowMax = z2HealBelow.getMaxHealth();
                        float belowHp = belowMax * 0.25f - 1f;
                        z2HealBelow.setHealth(belowHp);
                        BorrowedLife.tick(z2HealBelow);
                        h.assertTrue(BorrowedLife.isOverdraft(z2HealBelow),
                                belowHp + "/" + belowMax + " HP (<25%) does NOT survive overdraft (hp=" + z2HealBelow.getHealth() + ")");
                        z2HealBelow.setHealth(belowMax * .25f - .1f);
                        BorrowedLife.tick(z2HealBelow);
                        h.assertTrue(BorrowedLife.isOverdraft(z2HealBelow)
                                && PlayerDataProvider.get(z2HealBelow).getBuff("g2_qingluo_ub_progress") == 99,
                                "Fractional HP shortfall cannot show 100%");
                        float exactMax = z2HealExact.getMaxHealth();
                        float exactHp = exactMax * 0.25f;
                        z2HealExact.setHealth(exactHp);
                        BorrowedLife.tick(z2HealExact);
                        h.assertTrue(Math.abs(z2HealExact.getHealth() - .3625f * exactMax) < .01f,
                                "Threshold survival includes the extra 11.25% heal");
                        float dmgMax = z2HealDmg.getMaxHealth();
                        float step1 = dmgMax * 0.20f;
                        float step2 = dmgMax * 0.10f;
                        z2HealDmg.setHealth(step1);   // cumulative ~19.8%
                        z2HealDmg.setHealth(step2);   // damaged back down
                        z2HealDmg.setHealth(step1);   // +10% (cumulative ~29.8% >= 25%, current 20% < 25%)
                        BorrowedLife.tick(z2HealDmg);
                        h.assertTrue(BorrowedLife.isOverdraft(z2HealDmg) && BorrowedLife.overdraftProgress(z2HealDmg) == 80,
                                "Cumulative healing cannot replace current health");
                        var casterData = PlayerDataProvider.get(z2);
                        casterData.tickBuffs();
                        h.assertTrue(casterData.getBuff("g2_qingluo_ub_progress") == 80
                                && PlayerDataProvider.get(z2HealDmg).getBuff("g2_qingluo_ub_progress") == 80
                                && PlayerDataProvider.get(z2Killer).getBuff("g2_qingluo_ub_progress") == 0,
                                "Both participants keep the same percentage across buff ticks, enemy gets none");
                        System.out.printf("[MYRIAD-QINGLUO-UB] healCheck below=%.1f/%.1f exact=%.1f/%.1f/%s damagedCum=%.1f/cur=%.1f overdraft=%s%n",
                                belowHp, belowMax, exactHp, exactMax, BorrowedLife.lastSurviveReason(z2HealExact.getUUID()),
                                (step1 - 1f) + (step1 - step2), z2HealDmg.getHealth(), BorrowedLife.isOverdraft(z2HealDmg));
                    }

                    // --- Tick 2: Verify heal thresholds ---
                    if (age == 2) {
                        h.assertTrue(!BorrowedLife.isOverdraft(z2HealExact)
                                && BorrowedLife.lastSurviveReason(z2HealExact.getUUID()) == BorrowedLife.SurviveReason.HEAL,
                                "Exact 25% HP survives overdraft with SurviveReason.HEAL");
                        System.out.printf("[MYRIAD-QINGLUO-UB] damagedBetweenHeals overdraft=%s hp=%.1f (impl checks current HP >= 25%%)%n",
                                BorrowedLife.isOverdraft(z2HealDmg), z2HealDmg.getHealth());
                    }

                    // --- Tick 15: Verify repeat lethal does NOT extend overdraft timer ---
                    if (age == 15) {
                        int before = PlayerDataProvider.get(z2DieAlly).getBuff("g2_qingluo_ub_overdraft");
                        BorrowedLife.interceptLethal(z2DieAlly, z2DieAlly.damageSources().playerAttack(z2Killer), z2Killer);
                        int after = PlayerDataProvider.get(z2DieAlly).getBuff("g2_qingluo_ub_overdraft");
                        h.assertTrue(after <= before && z2DieAlly.getHealth() == 1.0f,
                                "Repeat lethal hit locks 1 HP and does NOT reset overdraft timer: before=" + before + " after=" + after);
                    }

                    if (age >= 20 && age <= 80 && age % 20 == 0) {
                        ModShieldSystem.consume(z0Ally, saved[0] / 2);
                        h.assertTrue(ModShieldSystem.value(z0Ally) < saved[0], "Spend shield before each refresh");
                    }
                    if (age >= 21 && age <= 101 && age % 20 == 1) {
                        if (age <= 81) {
                            // The first half-shield is stronger than a refresh. Later hits spend the remainder.
                            float expected = saved[0] * (age == 21 ? .50f : .22f);
                            h.assertTrue(Math.abs(ModShieldSystem.value(z0Ally) - expected) < .01,
                                    "E-A refresh at tick " + age);
                        }
                        var grove = FirstGroupSkills.node("qingluo", 6);
                        float selfPulse = grove.supportAmounts().getFirst().value(AbilityRuntime.context(z1Auto, grove))
                                * QingluoRework.SELF_SUPPORT_RATIO;
                        h.assertTrue(Math.abs(z1Auto.getHealth() - Math.min(z1Auto.getMaxHealth(), saved[1] + selfPulse)) < .1f,
                                "R-A reduced self periodic heal at tick " + age);
                        saved[1] = z1Auto.getHealth();
                    }
                    if (age == 52) arrayBud[1] = SpiritBuds.spawn(z0, o0.add(0, 0, 3), 0);
                    if (age == 80) {
                        h.assertTrue(SpiritBuds.isStompProtected(z0, arrayBud[1]), "Array still protects after spawn grace");
                        saved[2] = arrayBud[1].growth;
                    }
                    if (age == 81) {
                        h.assertTrue(!SpiritBuds.isStompProtected(z0, arrayBud[1]) && arrayBud[1].growth == saved[2] + 1,
                                "Expiry removes array protection and returns to normal growth on the same tick");
                    }
                    if (age == 105) h.assertTrue(ModShieldSystem.value(z0Ally) > 0, "Final shield survives 24 ticks");
                    if (age == 106) h.assertTrue(ModShieldSystem.value(z0Ally) == 0, "Final shield expires at 25 ticks");
                    // --- Tick 25: Z0 E-A 2x growth inside vs outside & stomp immunity ---
                    if (age == 25) {
                        h.assertTrue(arrayBud[0].growth > z0OutsideBud.growth * 1.8f,
                                "E-A bud grows at 2x speed inside array: in=" + arrayBud[0].growth + " out=" + z0OutsideBud.growth);
                        h.assertTrue(SpiritBuds.snapshot(z0).contains(arrayBud[0]),
                                "E-A bud survives enemy stomp past 20t grace");
                    }

                    // --- Tick 32: Z1 R-A recast available & early detonate (50% overlap decay) ---
                    if (age == 32) {
                        h.assertTrue(SpiritBuds.canDetonateGrove(z1)
                                && PlayerDataProvider.get(z1).getBuff("g2_qingluo_ua_recast") > 0,
                                "R-A recast available and synced after 1.5s (30t)");
                        z1Ally.setHealth(100);
                        float enemyHpBefore = z1Enemy.getHealth();
                        castSkill(z1, 6);
                        h.assertTrue(Math.abs(z1Ally.getHealth() - 100 - SpiritBuds.bloomBaseHeal(z1) * 3) < 1,
                                "Five overlapping blooms apply 1 + 4 x 50% healing");
                        float dmg = enemyHpBefore - z1Enemy.getHealth();
                        float single = SpiritBuds.bloomBaseDamage(z1);
                        double magicDef = Math.max(0.0, z1Enemy.getAttributeValue(ModAttributes.MAGIC_RESISTANCE));
                        float expected = (float) (single * 3.0 * (100.0 / (100.0 + magicDef)));
                        h.assertTrue(SpiritBuds.count(z1) == 0 && Math.abs(dmg - expected) < 1.5f
                                && PlayerDataProvider.get(z1).getBuff("g2_qingluo_ua_recast") == 0,
                                "R-A recast blooms 5 buds with 50% overlap decay & clears recast flag: dmg=" + dmg + " exp=" + expected);
                    }

                    // --- Tick 60: Z2 heal reaches 25% right before expiry-tick 61 (OVERDRAFT_TICKS=60) ---
                    if (age == 60) {
                        z2HealExpiry.setHealth(z2HealExpiry.getMaxHealth() * 0.25f);
                    }

                    // --- Tick 63: Z2 overdraft death & expiry-tick heal result ---
                    if (age == 63) {
                        BorrowedLife.OverdraftDeath death = BorrowedLife.lastOverdraftDeath(z2DieAlly.getUUID());
                        h.assertTrue(death != null && z2Killer.getUUID().equals(death.killerId()),
                                "Overdraft timeout death credits originalKiller: " + death);
                        h.assertTrue(BorrowedLife.lastSurviveReason(z2HealExpiry.getUUID()) == BorrowedLife.SurviveReason.HEAL,
                                "Expiry-tick heal reaching 25% survives overdraft");
                    }

                    // --- Tick 85: Z2 natural 4s ward expiry (silent, no revive/death) ---
                    if (age == 85) {
                        h.assertTrue(!BorrowedLife.isWarded(z2WardExpire)
                                && !BorrowedLife.isOverdraft(z2WardExpire)
                                && z2WardExpire.isAlive()
                                && PlayerDataProvider.get(z2WardExpire).getBuff("g2_qingluo_ub_ward") == 0,
                                "4s natural ward expires cleanly without revive or stale HUD buff");
                    }

                    // --- Tick 105: Z1 auto-detonate & cap trim 5->3 without bloom ---
                    if (age == 105) {
                        h.assertTrue(SpiritBuds.count(z1Auto) == SpiritBuds.BASE_CAP,
                                "R-A auto-detonate trims surviving buds down to base cap 3: count=" + SpiritBuds.count(z1Auto));
                        // Verify E-A protection disappeared after expiry
                        h.assertTrue(!SpiritBuds.isStompProtected(z0, arrayBud[0]),
                                "E-A stomp immunity disappears after array expires");

                    }
                    if (age == 107) {
                        BorrowedLife.apply(z2, z2AimedFar);
                        BorrowedLife.interceptLethal(z2AimedFar, z2AimedFar.damageSources().playerAttack(z2Killer), z2Killer);
                        AbilityRuntime.clear(z2);
                        h.assertTrue(!BorrowedLife.isOverdraft(z2AimedFar)
                                && PlayerDataProvider.get(z2AimedFar).getBuff("g2_qingluo_ub_overdraft") == 0,
                                "Caster role reset removes recipient's active overdraft");
                        BorrowedLife.apply(z2, z2AimedFar);
                        BorrowedLife.clearAll();
                        h.assertTrue(!BorrowedLife.isWarded(z2AimedFar)
                                && PlayerDataProvider.get(z2).getBuff("g2_qingluo_ub_ward") == 0
                                && PlayerDataProvider.get(z2AimedFar).getBuff("g2_qingluo_ub_ward") == 0,
                                "Match reset clears both HUDs");
                    }
                    if (age == 108) {
                        SpiritBuds.clear(z1Auto);
                        var center = o1.add(10, 0, 0);
                        var nearCenter = SpiritBuds.spawn(z1Auto, center.add(-22, 0, 0), 0);
                        var nearCaster = SpiritBuds.spawn(z1Auto, center.add(28, 0, 0), 0);
                        var beyond = SpiritBuds.spawn(z1Auto, center.add(0, 0, 32), 0);
                        SpiritBuds.registerGrove(z1Auto, center, 100);
                        z1Auto.setPos(center.add(8, 0, 0));
                        h.assertTrue(nearCenter.isRipe() && !nearCaster.isRipe() && !beyond.isRipe(),
                                "Initial ripening uses grove center only");
                    }
                    if (age == 139) {
                        var ctx = AbilityRuntime.context(z1Auto, FirstGroupSkills.node("qingluo", 6));
                        h.assertTrue(SpiritBuds.detonateGrove(ctx) == 2 && SpiritBuds.count(z1Auto) == 1
                                && SpiritBuds.snapshot(z1Auto).getFirst().pos.distanceToSqr(o1.add(10, 0, 32)) < .01,
                                "Detonation includes either center and leaves only the out-of-range bud");
                    }
                    if (age >= BUILD_START && age < FINISH_TICK) {
                        int elapsed = (int)age - BUILD_START;
                        checkBuild(z3, z3Ally, z3Enemy, elapsed / BUILD_DURATION, elapsed % BUILD_DURATION);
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

    private SpiritBuds.Bud growthProbe;
    private float beforePulse;
    private void checkBuild(ServerPlayer caster, ServerPlayer ally, ServerPlayer enemy, int index, int tick) {
        boolean pa = (index & 4) == 0, array = (index & 2) == 0, grove = (index & 1) == 0;
        var data = PlayerDataProvider.get(caster);
        var recipient = PlayerDataProvider.get(ally);
        var origin = caster.position();
        String label = "B" + (index + 1) + " ";
        if (tick == 0) {
            data.refundAllSkillPointsForTraining();
            data.clearSkillCooldowns();
            data.setMana(500);
            learn(caster, pa ? 0 : 1, 2, 3, array ? 4 : 5, grove ? 6 : 7);
            growthProbe = SpiritBuds.spawn(caster, origin.add(-6, 0, 0), 0);
            ally.setHealth(200);
            face(caster, ally.position());
            castSkill(caster, 2);
            h.assertTrue(ally.getHealth() > 200 && data.getCooldown("g2_qingluo_n1") > 0, label + "Q direct heal");
        }
        if (tick == 10) {
            face(caster, origin.add(0, 0, -12));
            castSkill(caster, 3);
            h.assertTrue(data.getCooldown("g2_qingluo_n2") > 0, label + "W launches");
        }
        if (!pa && (tick == 20 || tick == 25 || tick == 30)) {
            float before = growthProbe.growth;
            AbilityRuntime.hit(caster, enemy, 20f, true, "", true, 0);
            h.assertTrue(growthProbe.growth == before + 20, label + "hero hit advances growth");
        }
        if (tick == 31) {
            h.assertTrue(SpiritBuds.count(caster) == 2, label + "W landed");
            if (!pa) h.assertTrue(data.getBuff("g2_qingluo_pb_stacks") == 3, label + "three dew");
        }
        if (tick == 79 && pa) h.assertTrue(!growthProbe.isRipe(), label + "not ripe before 80t");
        if (tick == 80) {
            h.assertTrue(growthProbe.isRipe(), label + "ripe");
            ally.setHealth(180);
            data.setMana(200);
            face(caster, ally.position());
            castPoint(caster, array ? 4 : 5, ally.position());
            h.assertTrue(ModShieldSystem.value(ally) > 0, label + "E shield");
            if (pa) h.assertTrue(ally.getHealth() > 180, label + "P-A low HP shield triggers heal");
            else h.assertTrue(data.getBuff("g2_qingluo_pb_stacks") == 0 && data.getMana() == 236,
                    label + "P-B consumes three dew once");
            if (array) {
                h.assertTrue(SpiritBuds.snapshot(caster).stream().filter(b -> SpiritBuds.isStompProtected(caster, b)).count() == 2,
                        label + "E-A paired protected buds");
            } else {
                float hp = ally.getHealth();
                SpiritBuds.forceBloom(AbilityRuntime.context(caster, FirstGroupSkills.node("qingluo", 2)), growthProbe);
                h.assertTrue(ally.getHealth() > hp, label + "E-B relay");
                ally.setHealth(100);
            }
        }
        if (tick == 81 && !array) {
            float rescue = ally.getHealth() - 100;
            h.assertTrue(Math.abs(rescue - SpiritBuds.bloomBaseHeal(caster) * .60f) < 1,
                    label + "E-B rescue restores 60% of a ripe bloom, got " + rescue);
            beforePulse = ally.getHealth();
        }
        if (tick == 101) {
            if (!array) h.assertTrue(ally.getHealth() > beforePulse, label + "E-B periodic heal");
            face(caster, ally.position());
            castPoint(caster, grove ? 6 : 7, ally.position());
            if (grove) {
                h.assertTrue(SpiritBuds.cap(caster) == 5 && SpiritBuds.ripeCount(caster) >= 3, label + "R-A active");
            } else {
                h.assertTrue(BorrowedLife.isWarded(ally), label + "R-B ally ward");
                h.assertTrue(BorrowedLife.interceptLethal(ally, ally.damageSources().playerAttack(enemy), enemy),
                        label + "R-B lethal interception");
                ally.setHealth(ally.getMaxHealth() * .125f);
            }
        }
        if (tick == 102 && !grove) {
            h.assertTrue(data.getBuff("g2_qingluo_ub_progress") == 50 && recipient.getBuff("g2_qingluo_ub_progress") == 50,
                    label + "both participants see 50 percent");
            ally.setHealth(ally.getMaxHealth() * .25f);
        }
        if (tick == 103 && !grove) {
            h.assertTrue(BorrowedLife.lastSurviveReason(ally.getUUID()) == BorrowedLife.SurviveReason.HEAL
                    && !BorrowedLife.isOverdraft(ally) && recipient.getBuff("g2_qingluo_ub_overdraft") == 0,
                    label + "R-B heal survival");
        }
        if (tick == BUILD_DURATION - 1) {
            if (grove) {
                h.assertTrue(SpiritBuds.canDetonateGrove(caster), label + "R-A recast window");
                castSkill(caster, 6);
                h.assertTrue(SpiritBuds.cap(caster) == 3 && !SpiritBuds.canDetonateGrove(caster), label + "R-A detonation");
            }
            AbilityRuntime.clear(caster);
            ModShieldSystem.clearFor(ally);
            ModShieldSystem.clearFor(caster);
            h.assertTrue(SpiritBuds.count(caster) == 0 && !BorrowedLife.isWarded(ally)
                    && data.getBuff("g2_qingluo_q_aim") == 0 && data.getBuff("g2_qingluo_ua_recast") == 0
                    && data.getBuff("g2_qingluo_ub_ward") == 0 && data.getBuff("g2_qingluo_ub_overdraft") == 0
                    && data.getBuff("g2_qingluo_ub_progress") == 0, label + "cleanup");
            System.out.println("[MYRIAD-QINGLUO-BUILD] " + label + "PASS");
        }
    }

    /** Training permits a second placement before the first field expires. */
    private void checkArrayReplacement(long age, ServerPlayer owner, ServerPlayer previous, ServerPlayer current) {
        float opening = 46 + .13f * 30; // Rank one, no purchases.
        if (age == 1 || age == 8) {
            ServerPlayer recipient = age == 1 ? previous : current;
            boolean noCooldown = TrainingMode.isNoCooldown();
            try {
                TrainingMode.setNoCooldown(true);
                face(owner, recipient.position());
                castSkill(owner, 4);
                AbilityRuntime.confirm(owner);
            } finally {
                TrainingMode.setNoCooldown(noCooldown);
            }
            h.assertTrue(Math.abs(ModShieldSystem.value(recipient) - opening) < .01, "New field grants full opening shield");
            ModShieldSystem.consume(recipient, age == 1 ? opening / 2 : opening);
        }
        if (age == 21) {
            h.assertTrue(Math.abs(ModShieldSystem.value(previous) - opening / 2) < .01,
                    "Replacing an array neither erases nor replenishes the old occupant's shield");
        }
        if (age == 26 || age == 41 || age == 81) {
            h.assertTrue(ModShieldSystem.value(previous) == 0, "Replaced field must not shield again at " + age);
        }
        if (age == 28 || age == 88) {
            h.assertTrue(Math.abs(ModShieldSystem.value(current) - opening * .22) < .01,
                    "Replacement field still refreshes on schedule at " + age);
        }
    }

    private void checkBudPlacement() {
        Vec3 center = arena().add(0, .025, 0);
        var caster = hero(center.add(0, 0, -5), "qingluo", Faction.GUARDIAN, true);
        learn(caster, 4, 6);
        BlockPos base = BlockPos.containing(center);
        for (int y = 0; y < 3; y++) {
            for (int z = -4; z <= 4; z++) {
                for (int x = 2; x <= 4; x++) setBlock(base.offset(x, y, z), Blocks.STONE.defaultBlockState());
            }
        }
        castPoint(caster, 4, center);
        var buds = SpiritBuds.snapshot(caster);
        h.assertTrue(buds.size() == 2 && buds.stream().anyMatch(b -> b.pos.distanceTo(center.add(-3.5, 0, 0)) < .001),
                "E-A preserves the open side at 3.5 blocks");
        var right = buds.stream().map(b -> b.pos).filter(pos -> pos.x > center.x).findFirst().orElseThrow();
        h.assertTrue(right.x <= center.x + 1.2 && right.x >= center.x + .75 && Math.abs(right.z - center.z) < .001,
                "E-A pushes the blocked bud just inside the outer wall, offset=" + right.subtract(center));

        SpiritBuds.clear(caster);
        for (int y = 0; y < 3; y++) {
            for (int x = -4; x < 2; x++) setBlock(base.offset(x, y, 2), Blocks.BARRIER.defaultBlockState());
        }
        caster.setYRot(-45);
        castPoint(caster, 4, center);
        buds = SpiritBuds.snapshot(caster);
        h.assertTrue(buds.size() == 2 && buds.stream().allMatch(b -> b.pos.x <= center.x + 1.2
                        && b.pos.z <= center.z + 1.2 && b.pos.y == center.y)
                        && buds.get(0).pos.distanceTo(buds.get(1).pos) > 2,
                "E-A stops before a diagonal corner even when the endpoint beyond a thin barrier is clear");

        SpiritBuds.clear(caster);
        caster.setYRot(0);
        castPoint(caster, 4, center.add(1.45, 0, 1.45));
        buds = SpiritBuds.snapshot(caster);
        h.assertTrue(buds.size() == 2 && buds.stream().allMatch(b -> b.pos.x <= center.x + 1.2
                        && b.pos.z <= center.z + 1.2) && buds.get(0).pos.distanceTo(buds.get(1).pos) >= 3.49,
                "E-A makes room for both buds when the center itself hugs a corner");

        SpiritBuds.clear(caster);
        caster.setYRot(-45);
        castPoint(caster, 4, center.add(1.45, 0, 1.45));
        buds = SpiritBuds.snapshot(caster);
        h.assertTrue(buds.size() == 2 && buds.get(0).pos.distanceTo(buds.get(1).pos) > 2
                        && buds.stream().allMatch(b -> b.pos.x <= center.x + 1.2 && b.pos.z <= center.z + 1.2),
                "E-A keeps the two buds separate when both sides face a wall");

        SpiritBuds.clear(caster);
        castPoint(caster, 6, center);
        buds = SpiritBuds.snapshot(caster);
        h.assertTrue(buds.size() == 3 && buds.stream().allMatch(b -> b.isRipe() && b.pos.x <= center.x + 1.2
                        && b.pos.z <= center.z + 1.2) && buds.stream().map(b -> b.pos).distinct().count() == 3,
                "R-A plants three separate ripe buds inside the stone wall and barrier");

        SpiritBuds.clear(caster);
        var nudged = SpiritBuds.spawn(caster, center.add(1.55, 0, 0), 40);
        h.assertTrue(nudged != null && nudged.pos.x <= center.x + 1.2 && nudged.growth == 40,
                "A blocked direct planting finds space without changing initial growth");
        SpiritBuds.spawn(caster, center, 0);
        SpiritBuds.spawn(caster, center.add(-2, 0, 0), 0);
        var before = SpiritBuds.snapshot(caster);
        h.assertTrue(SpiritBuds.spawn(caster, center.add(3, 0, 0), 0) == null
                        && SpiritBuds.snapshot(caster).equals(before),
                "A fully enclosed planting cannot evict an existing bud");
    }

    Vec3 arena() {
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

    ServerPlayer hero(Vec3 pos, String role, Faction faction, boolean addToLevel) {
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
            @Override public void send(Packet<?> packet) {}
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

    private void castPoint(ServerPlayer p, int index, Vec3 point) {
        var data = PlayerDataProvider.get(p);
        var skill = FirstGroupSkills.node(data.getCharacterId(), index);
        var cast = AbilityRuntime.context(p, skill);
        cast.point = point;
        skill.release(cast);
    }

    static void face(ServerPlayer from, Vec3 target) {
        Vec3 d = target.subtract(from.getEyePosition());
        double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
        from.setYRot((float) (Math.toDegrees(Math.atan2(-d.x, d.z))));
        from.setXRot((float) (Math.toDegrees(-Math.atan2(d.y, horiz))));
    }

    private void cleanup() {
        for (ServerPlayer p : actors) {
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            WindWallSystem.clearFor(p.getUUID());
            if (levelPlayers.contains(p)) {
                p.remove(Entity.RemovalReason.DISCARDED);
            }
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
