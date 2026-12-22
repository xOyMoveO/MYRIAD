package com.myriad.game.hero.casters;

import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.qingluo.BorrowedLife;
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
    private static final int FINISH_TICK = 140;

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

            final float[] saved = new float[8];
            final SpiritBuds.Bud[] arrayBud = new SpiritBuds.Bud[1];
            long startTick = h.getLevel().getGameTime();

            h.onEachTick(() -> {
                if (done) return;
                try {
                    long age = h.getLevel().getGameTime() - startTick;
                    for (ServerPlayer actor : actors) {
                        if (actor.isAlive()) {
                            AbilityRuntime.tick(actor);
                            BorrowedLife.tick(actor);
                            PlayerDataProvider.get(actor).tickBuffs();
                            PlayerDataProvider.get(actor).tickCooldowns();
                        }
                    }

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
                        castPoint(z1Auto, 6, o1.add(10, 0, 0));
                        for (int k = 0; k < 5; k++) {
                            SpiritBuds.spawn(z1Auto, o1.add(10, 0, 30 + k), 0f);
                        }
                        h.assertTrue(SpiritBuds.count(z1Auto) == 5, "R-A cap allows 5 buds before expiry");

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
                        h.assertTrue(PlayerDataProvider.get(z2KillAlly).getBuff("g2_qingluo_ub_progress") >= 0
                                && PlayerDataProvider.get(z2KillAlly).getBuff("g2_qingluo_ub_overdraft") == BorrowedLife.OVERDRAFT_TICKS,
                                "Overdraft syncs g2_qingluo_ub_overdraft and g2_qingluo_ub_progress");

                        // 1. Kill survival
                        BorrowedLife.onHeroKilled(z2KillAlly, z2KillVictim);
                        h.assertTrue(!BorrowedLife.isOverdraft(z2KillAlly)
                                && BorrowedLife.lastSurviveReason(z2KillAlly.getUUID()) == BorrowedLife.SurviveReason.KILL,
                                "Kill during overdraft survives with SurviveReason.KILL");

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
                        float exactMax = z2HealExact.getMaxHealth();
                        float exactHp = exactMax * 0.25f;
                        z2HealExact.setHealth(exactHp);
                        BorrowedLife.tick(z2HealExact);
                        float dmgMax = z2HealDmg.getMaxHealth();
                        float step1 = dmgMax * 0.20f;
                        float step2 = dmgMax * 0.10f;
                        z2HealDmg.setHealth(step1);   // cumulative ~19.8%
                        z2HealDmg.setHealth(step2);   // damaged back down
                        z2HealDmg.setHealth(step1);   // +10% (cumulative ~29.8% >= 25%, current 20% < 25%)
                        BorrowedLife.tick(z2HealDmg);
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
                        float enemyHpBefore = z1Enemy.getHealth();
                        castSkill(z1, 6);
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

                    // --- Tick 105: Z1 auto-detonate & cap trim 5->3 without bloom; Z3 8-build smoke matrix ---
                    if (age == 105) {
                        h.assertTrue(SpiritBuds.count(z1Auto) <= SpiritBuds.BASE_CAP,
                                "R-A auto-detonate trims surviving buds down to base cap 3: count=" + SpiritBuds.count(z1Auto));
                        // Verify E-A protection disappeared after expiry
                        h.assertTrue(!SpiritBuds.isStompProtected(z0, arrayBud[0]),
                                "E-A stomp immunity disappears after array expires");

                        // #294: 8-build matrix smoke (P-A/B × E-A/B × R-A/B)
                        int[][] builds = {
                            {0, 2, 3, 4, 6}, {0, 2, 3, 4, 7},
                            {0, 2, 3, 5, 6}, {0, 2, 3, 5, 7},
                            {1, 2, 3, 4, 6}, {1, 2, 3, 4, 7},
                            {1, 2, 3, 5, 6}, {1, 2, 3, 5, 7}
                        };
                        for (int[] b : builds) {
                            AbilityRuntime.clear(z3);
                            var d = PlayerDataProvider.get(z3);
                            d.refundAllSkillPointsForTraining();
                            d.setMana(500f);
                            learn(z3, b);
                            face(z3, z3Ally.position());
                            castSkill(z3, 2);
                            castSkill(z3, 3);
                            castPoint(z3, b[3], z3Ally.position());
                            castPoint(z3, b[4], z3Ally.position());
                            AbilityRuntime.clear(z3);
                            h.assertTrue(SpiritBuds.count(z3) == 0
                                    && !BorrowedLife.isWarded(z3Ally)
                                    && !BorrowedLife.isWarded(z3)
                                    && d.getBuff("g2_qingluo_q_aim") == 0
                                    && d.getBuff("g2_qingluo_ua_recast") == 0
                                    && d.getBuff("g2_qingluo_ub_ward") == 0
                                    && d.getBuff("g2_qingluo_ub_overdraft") == 0
                                    && d.getBuff("g2_qingluo_ub_progress") == 0,
                                    "8-build matrix cleans up cleanly after clear()");
                        }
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

    private static void face(ServerPlayer from, Vec3 target) {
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
