package com.myriad.game.hero.casters;

import com.myriad.game.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.TrainingMode;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.rework.FirstGroupGrowth;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.character.skills.qingluo.rework.BorrowedLife;
import com.myriad.character.skills.qingluo.rework.SpiritBuds;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.WindWallSystem;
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
import net.minecraft.world.phys.Vec3;

/** Comprehensive server GameTest for Qingluo's Issue #156 Spirit Buds & Borrowed Life rework. */
public final class QingluoBudChecks {
    private static final float BASE_HP = 1000f;
    private static final int FINISH_TICK = 315;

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

    private QingluoBudChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void run(GameTestHelper h) {
        new QingluoBudChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);

        try {
            // A0: 3-bud FIFO, 6-block combat damage absorption (+25/100 dmg), 5s natural ripeness,
            // ripe enemy stomp triggers 4.5b bloom (heal + cleanse slow/root + 20% haste + enemy dmg & 0.8s root),
            // and 15s (300t) bud expiry.
            Vec3 o0 = arena();
            ServerPlayer a0 = hero(o0, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a0Ally = hero(o0.add(0, 0, 7), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a0Enemy = hero(o0.add(0, 0, 12), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a0ExpireOwner = hero(o0.add(-8, 0, 0), "qingluo", Faction.GUARDIAN, true);
            learn(a0, 2, 3);
            learn(a0ExpireOwner, 2, 3);
            // FIFO 4 buds -> max 3
            SpiritBuds.Bud b0First = SpiritBuds.spawn(a0, o0.add(-6, 0, 0), 0f);
            SpiritBuds.spawn(a0, o0.add(0, 0, 5), 0f);
            SpiritBuds.spawn(a0, o0.add(5, 0, 0), 0f);
            SpiritBuds.spawn(a0, o0.add(0, 0, -5), 0f);
            h.assertTrue(SpiritBuds.count(a0) == 3
                    && SpiritBuds.snapshot(a0).stream().noneMatch(b -> b.id.equals(b0First.id)),
                    "FIFO caps Spirit Buds at 3 and evicts oldest");
            // 6-block combat damage absorption: 200 dmg -> +50 growth
            SpiritBuds.clear(a0);
            SpiritBuds.Bud combatBud = SpiritBuds.spawn(a0, o0.add(0, 0, 6), 0f);
            SpiritBuds.Bud naturalBud = SpiritBuds.spawn(a0, o0.add(0, 0, -6), 0f);
            a0Enemy.setPos(o0.add(0, 0, 10)); // 4 blocks from combatBud
            SpiritBuds.onCombatDamage(a0Enemy, a0Ally, 200f);
            h.assertTrue(combatBud.growth >= 49.9f && naturalBud.growth < 1f,
                    "Combat damage within 6b accelerates bud growth (+25/100 dmg): " + combatBud.growth);
            // Expire bud test (300t)
            SpiritBuds.spawn(a0ExpireOwner, o0.add(-8, 0, -4), 0f);

            // A1: Unripe bud ally 45% emergency heal vs enemy 1.5b stomp destruction.
            Vec3 o1 = arena();
            ServerPlayer a1 = hero(o1, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a1Ally = hero(o1.add(0, 0, 8), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a1Enemy = hero(o1.add(6, 0, 0), "shuo", Faction.DESTRUCTION, true);
            learn(a1, 2, 3);
            SpiritBuds.spawn(a1, o1.add(0, 0, 4), 0f); // for ally pickup after 10t
            SpiritBuds.spawn(a1, o1.add(4, 0, 0), 0f); // for enemy stomp
            a1Ally.setHealth(300f);
            a1Enemy.setPos(o1.add(4.5, 0, 0)); // within 1.5b of second bud

            // A2: W BriarSeed hit -> 40% bud + root; miss -> 0% bud; wind wall -> blocked, no bud.
            Vec3 o2 = arena();
            ServerPlayer a2Hit = hero(o2, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a2Target = hero(o2.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a2Miss = hero(o2.add(-8, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a2Wind = hero(o2.add(8, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a2WallOwner = hero(o2.add(9.5, 0, 4), "sulan", Faction.DESTRUCTION, true);
            learn(a2Hit, 2, 3);
            learn(a2Miss, 2, 3);
            learn(a2Wind, 2, 3);
            face(a2Hit, a2Target.position());
            a2Miss.setYRot(0); a2Miss.setXRot(0);
            a2Wind.setYRot(0); a2Wind.setXRot(0);
            face(a2WallOwner, o2.add(9.5, 0, 0));
            WindWallSystem.createWall(a2WallOwner, PlayerDataProvider.get(a2WallOwner), 60, false);

            // A3: Q dual mode: ally heal +50% nearby bud growth; aim bud -> instant bloom + 40t CD refund.
            Vec3 o3 = arena();
            ServerPlayer a3 = hero(o3, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a3Ally = hero(o3.add(0, 0, 5), "shuo", Faction.GUARDIAN, true);
            learn(a3, 2, 3);
            a3Ally.setHealth(300f);
            SpiritBuds.Bud a3Bud = SpiritBuds.spawn(a3, o3.add(2, 0, 5), 0f); // 2b from ally, not on aim line
            face(a3, a3Ally.position());

            // A4: E-A HeartPillArray: spawns 2 symmetric buds + 2x growth (2.5s = 50t) + enemy stomp immunity.
            Vec3 o4 = arena();
            ServerPlayer a4 = hero(o4, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a4Enemy = hero(o4.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(a4, 2, 3, 4);
            a4.setYRot(0); a4.setXRot(0);

            // A5: E-B LifeThread: 60% remote bloom relay + cleanse; <30% HP auto-detonates nearest bud at 80%.
            Vec3 o5 = arena();
            ServerPlayer a5 = hero(o5, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a5Ally = hero(o5.add(0, 0, 4), "shuo", Faction.GUARDIAN, true);
            learn(a5, 2, 3, 5);
            a5Ally.setHealth(300f);
            face(a5, a5Ally.position());

            // A6: P-A (4s maturity + ripe rescue <60% reseeds bud) & P-B (hero hit +20% 18b buds + mana 12/stack).
            Vec3 o6 = arena();
            ServerPlayer a6Pa = hero(o6, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a6PaAlly = hero(o6.add(0, 0, 5), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a6Pb = hero(o6.add(10, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a6PbEnemy = hero(o6.add(10, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer a6PbAlly = hero(o6.add(10, 0, -3), "shuo", Faction.GUARDIAN, true);
            learn(a6Pa, 0, 2, 3);
            learn(a6Pb, 1, 2, 3);
            SpiritBuds.Bud paGrowBud = SpiritBuds.spawn(a6Pa, o6.add(-5, 0, 0), 0f);
            SpiritBuds.Bud pbGrowBud = SpiritBuds.spawn(a6Pb, o6.add(10, 0, 10), 0f);

            // A7: U-A SpringGrove: +3 buds (cap 5) + instant ripen 24b + 1.5s recast mass bloom (50% overlap decay).
            Vec3 o7 = arena();
            ServerPlayer a7 = hero(o7, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a7Enemy = hero(o7.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(a7, 2, 3, 6);
            SpiritBuds.spawn(a7, o7.add(-2, 0, 6), 0f);
            SpiritBuds.spawn(a7, o7.add(2, 0, 6), 0f);

            // A8: U-B BorrowedLife: 4s cheat-death -> 1 HP + 3s overdraft (+25% MS/+20% AS) ->
            // (1) kill survival +15% HP; (2) heal >=25% survival +15% HP; (3) 3s expiry death crediting original killer;
            // plus clear() cleanup check.
            Vec3 o8 = arena();
            ServerPlayer a8 = hero(o8, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer a8KillAlly = hero(o8.add(0, 0, 3), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a8HealAlly = hero(o8.add(4, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a8DieAlly = hero(o8.add(-4, 0, 0), "shuo", Faction.GUARDIAN, true);
            ServerPlayer a8Killer = hero(o8.add(0, 0, 7), "chixiao", Faction.DESTRUCTION, true);
            learn(a8, 2, 3, 7);

            // State holders for assertions across ticks
            final boolean[] flags = new boolean[16];
            final float[] saved = new float[8];

            long startTick = h.getLevel().getGameTime();
            h.onEachTick(() -> {
                if (done) return;
                try {
                    long age = h.getLevel().getGameTime() - startTick;
                    for (ServerPlayer actor : actors) {
                        if (actor.isAlive()) {
                            AbilityRuntime.tick(actor);
                            PlayerDataProvider.get(actor).tickBuffs();
                            PlayerDataProvider.get(actor).tickCooldowns();
                        }
                    }

                    // --- Tick 1: Fire initial casts ---
                    if (age == 1) {
                        // A2: cast W on hit, miss, and wind-walled actors
                        castSkill(a2Hit, 3);
                        castSkill(a2Miss, 3);
                        castSkill(a2Wind, 3);

                        // A3: Q aimed at ally -> +50% growth to nearby bud
                        castSkill(a3, 2);
                        h.assertTrue(a3Bud.growth >= 50f,
                                "Q ally heal grants +50% growth to bud within 3.5b: " + a3Bud.growth);

                        // A4: cast E-A at o4 + (0,0,6)
                        castPoint(a4, 4, o4.add(0, 0, 6));
                        h.assertTrue(SpiritBuds.count(a4) == 2, "E-A spawns 2 symmetric buds: " + SpiritBuds.count(a4));
                        // Move enemy directly onto first E-A bud to verify stomp immunity
                        Vec3 bPos = SpiritBuds.snapshot(a4).get(0).pos;
                        a4Enemy.setPos(bPos.add(0.4, 0, 0));

                        // A5: cast E-B on a5Ally, apply slow, spawn distant ripe bud
                        castSkill(a5, 5);
                        var slowCtx = AbilityRuntime.context(a5, FirstGroupSkills.node("qingluo", 2));
                        slowCtx.slow(a5Ally, 0.30f, 60);
                        SpiritBuds.Bud remoteBud = SpiritBuds.spawn(a5, o5.add(0, 0, 12), 100f);
                        float hpBeforeRelay = a5Ally.getHealth();
                        SpiritBuds.forceBloom(slowCtx, remoteBud);
                        float relayHeal = a5Ally.getHealth() - hpBeforeRelay;
                        float expectedRelay = SpiritBuds.bloomBaseHeal(a5) * SpiritBuds.THREAD_RELAY_RATIO;
                        h.assertTrue(Math.abs(relayHeal - expectedRelay) < 1.0f && !AbilityRuntime.isSlowed(a5Ally),
                                "E-B relays 60% bloom heal & cleanses slow: got=" + relayHeal + " exp=" + expectedRelay);
                        // Now spawn an unripe bud and drop ally below 30% HP for auto-rescue
                        SpiritBuds.spawn(a5, o5.add(0, 0, 12), 0f);
                        a5Ally.setHealth(a5Ally.getMaxHealth() * 0.25f);
                        saved[0] = a5Ally.getHealth();

                        // A6 P-B: hit enemy hero twice -> +40% bud growth & 2 dew stacks -> Q heal refunds 24 mana
                        var pbCtx = AbilityRuntime.context(a6Pb, FirstGroupSkills.node("qingluo", 2));
                        AbilityRuntime.hit(a6Pb, a6PbEnemy, 20f, true, "", true, 0);
                        h.assertTrue(pbGrowBud.growth >= 20f,
                                "P-B hero hit adds +20% to buds within 18b: " + pbGrowBud.growth);
                        a6PbAlly.setHealth(300f);
                        PlayerDataProvider.get(a6Pb).setMana(200f);
                        pbCtx.heal(a6PbAlly, 10f);
                        h.assertTrue(Math.abs(PlayerDataProvider.get(a6Pb).getMana() - 212f) < 0.5f,
                                "P-B consuming 1 dew refunds 12 mana: " + PlayerDataProvider.get(a6Pb).getMana());

                        // A7: cast U-A at o7 + (0,0,6) -> 2 existing + 3 new = 5 ripe buds
                        castPoint(a7, 6, o7.add(0, 0, 6));
                        h.assertTrue(SpiritBuds.count(a7) == 5 && SpiritBuds.ripeCount(a7) == 5,
                                "U-A spawns 3 buds (cap 5) and instantly ripens all 5: total="
                                        + SpiritBuds.count(a7) + " ripe=" + SpiritBuds.ripeCount(a7));

                        // A8: apply U-B BorrowedLife to 3 allies & trigger lethal hits from a8Killer
                        face(a8, a8KillAlly.position());
                        castSkill(a8, 7);
                        h.assertTrue(BorrowedLife.isWarded(a8KillAlly), "U-B wards aimed ally");
                        BorrowedLife.apply(a8, a8HealAlly);
                        BorrowedLife.apply(a8, a8DieAlly);

                        double baseMs = a8KillAlly.getAttributeValue(Attributes.MOVEMENT_SPEED);
                        double baseAs = a8KillAlly.getAttributeValue(ModAttributes.ATTACK_SPEED);
                        boolean saved1 = BorrowedLife.interceptLethal(a8KillAlly, a8KillAlly.damageSources().playerAttack(a8Killer), a8Killer);
                        boolean saved2 = BorrowedLife.interceptLethal(a8HealAlly, a8HealAlly.damageSources().playerAttack(a8Killer), a8Killer);
                        boolean saved3 = BorrowedLife.interceptLethal(a8DieAlly, a8DieAlly.damageSources().playerAttack(a8Killer), a8Killer);
                        h.assertTrue(saved1 && saved2 && saved3
                                && a8KillAlly.getHealth() == 1.0F && BorrowedLife.isOverdraft(a8KillAlly),
                                "BorrowedLife intercepts lethal damage, locks 1 HP and enters overdraft");
                        h.assertTrue(a8KillAlly.getAttributeValue(Attributes.MOVEMENT_SPEED) > baseMs * 1.24
                                && a8KillAlly.getAttributeValue(ModAttributes.ATTACK_SPEED) > baseAs * 1.19,
                                "Overdraft grants +25% MS and +20% AS");

                        // Branch 1: kill survival -> clears overdraft + heals 15% max HP
                        BorrowedLife.onHeroKilled(a8KillAlly, a8Killer);
                        h.assertTrue(!BorrowedLife.isOverdraft(a8KillAlly)
                                && a8KillAlly.getHealth() >= 1f + a8KillAlly.getMaxHealth() * 0.14f,
                                "Kill during overdraft revives and heals +15% max HP: hp=" + a8KillAlly.getHealth());

                        // Branch 2: heal >= 25% max HP -> survives on next tick + heals +15% max HP
                        a8HealAlly.setHealth(a8HealAlly.getMaxHealth() * 0.26f);
                        saved[1] = a8HealAlly.getHealth();
                    }

                    // --- Tick 2: Verify A5 auto-rescue & A8 heal survival ---
                    if (age == 2) {
                        float expectedAuto = SpiritBuds.bloomBaseHeal(a5) * SpiritBuds.THREAD_RESCUE_RATIO;
                        h.assertTrue(a5Ally.getHealth() >= saved[0] + expectedAuto - 1.0f && SpiritBuds.count(a5) == 0,
                                "E-B <30% HP auto-detonates nearest bud for 80% bloom heal: got="
                                        + (a5Ally.getHealth() - saved[0]) + " exp=" + expectedAuto);
                        h.assertTrue(!BorrowedLife.isOverdraft(a8HealAlly)
                                && a8HealAlly.getHealth() >= saved[1] + a8HealAlly.getMaxHealth() * 0.14f,
                                "Healing >=25% max HP during overdraft revives and grants +15% max HP: hp=" + a8HealAlly.getHealth());
                    }

                    // --- Tick 5: A3 Q aimed at bud -> instant bloom + 40t CD refund ---
                    if (age == 5) {
                        PlayerDataProvider.get(a3).setCooldown("g2_qingluo_n1", 0);
                        face(a3, a3Bud.pos.add(0, 0.55, 0));
                        castSkill(a3, 2);
                        int cdAfter = PlayerDataProvider.get(a3).getCooldown("g2_qingluo_n1");
                        h.assertTrue(SpiritBuds.count(a3) == 0 && cdAfter <= 110 && cdAfter > 0,
                                "Q aimed at bud blooms it and refunds 40t CD: count=" + SpiritBuds.count(a3) + " cd=" + cdAfter);
                    }

                    // --- Tick 12: A1 ally picks up unripe bud (age >= 10t) ---
                    if (age == 12) {
                        saved[2] = a1Ally.getHealth();
                        a1Ally.setPos(o1.add(0, 0, 4.5)); // within 1.8b
                    }
                    if (age == 13) {
                        float expectedUnripe = SpiritBuds.bloomBaseHeal(a1) * SpiritBuds.UNRIPE_HEAL_RATIO;
                        h.assertTrue(SpiritBuds.count(a1) == 1
                                && Math.abs((a1Ally.getHealth() - saved[2]) - expectedUnripe) < 1.0f,
                                "Ally pickup of unripe bud heals 45% bloom base: got="
                                        + (a1Ally.getHealth() - saved[2]) + " exp=" + expectedUnripe);
                    }

                    // --- Tick 22: A1 enemy stomps unripe bud after 1s sprout grace ---
                    if (age == 22) {
                        h.assertTrue(SpiritBuds.count(a1) == 0,
                                "Enemy within 1.5b destroys unripe bud after grace: count=" + SpiritBuds.count(a1));
                    }

                    // --- Tick 20: Verify A2 W projectiles finished ---
                    if (age == 20) {
                        h.assertTrue(SpiritBuds.count(a2Hit) == 1
                                && SpiritBuds.snapshot(a2Hit).get(0).growth >= 40f
                                && a2Target.getHealth() < a2Target.getMaxHealth(),
                                "W hit damages enemy and spawns bud with >=40% initial growth");
                        h.assertTrue(SpiritBuds.count(a2Miss) == 1,
                                "W miss still spawns a bud at max range");
                        h.assertTrue(SpiritBuds.count(a2Wind) == 0,
                                "W blocked by wind wall spawns no bud: count=" + SpiritBuds.count(a2Wind));
                    }

                    // --- Tick 32: A7 U-A recast mass bloom (50% overlap decay) ---
                    if (age == 32) {
                        h.assertTrue(SpiritBuds.canDetonateGrove(a7), "U-A recast available after 1.5s (30t)");
                        float enemyHpBefore = a7Enemy.getHealth();
                        castSkill(a7, 6); // recast!
                        float dmg = enemyHpBefore - a7Enemy.getHealth();
                        float single = SpiritBuds.bloomBaseDamage(a7);
                        double magicDef = Math.max(0.0, a7Enemy.getAttributeValue(ModAttributes.MAGIC_RESISTANCE));
                        float expectedMitigated = (float) (single * 3.0 * (100.0 / (100.0 + magicDef)));
                        // 5 buds all within 4.5b of a7Enemy -> 1.0 + 4 * 0.5 = 3.0x single (after magic defense)
                        h.assertTrue(SpiritBuds.count(a7) == 0 && Math.abs(dmg - expectedMitigated) < 1.5f,
                                "U-A recast mass blooms all 5 buds with 50% overlap decay: dmg=" + dmg + " exp=" + expectedMitigated);
                    }

                    // --- Tick 52: A4 E-A greenhouse buds mature in 2.5s (50t) despite enemy standing on them ---
                    if (age == 52) {
                        h.assertTrue(SpiritBuds.count(a4) >= 1 && SpiritBuds.ripeCount(a4) >= 1,
                                "E-A buds survive enemy stomp and ripen in 2.5s (50t): count="
                                        + SpiritBuds.count(a4) + " ripe=" + SpiritBuds.ripeCount(a4));
                    }

                    // --- Tick 63: A8 Branch 3 overdraft expiry -> death crediting original killer ---
                    if (age == 63) {
                        BorrowedLife.OverdraftDeath death = BorrowedLife.lastOverdraftDeath(a8DieAlly.getUUID());
                        h.assertTrue(death != null && a8Killer.getUUID().equals(death.killerId()),
                                "Overdraft expiry kills ally and credits original killer: " + death);
                        // Cleanup verification
                        AbilityRuntime.clear(a8);
                        h.assertTrue(SpiritBuds.count(a8) == 0, "AbilityRuntime.clear wipes Qingluo state");
                    }

                    // --- Tick 82: A6 P-A 4s maturity (80t) & ripe rescue <60% reseeds bud ---
                    if (age == 82) {
                        h.assertTrue(paGrowBud.isRipe(), "P-A ripens bud in 4s (80t): growth=" + paGrowBud.growth);
                        SpiritBuds.Bud rescueBud = SpiritBuds.spawn(a6Pa, o6.add(0, 0, 5), 100f);
                        a6PaAlly.setHealth(a6PaAlly.getMaxHealth() * 0.40f);
                        int before = SpiritBuds.count(a6Pa);
                        SpiritBuds.forceBloom(AbilityRuntime.context(a6Pa, FirstGroupSkills.node("qingluo", 2)), rescueBud);
                        // consumed 1, reseeded 1 -> count unchanged!
                        h.assertTrue(SpiritBuds.count(a6Pa) == before,
                                "P-A ripe bloom rescuing <60% ally reseeds 1 new bud: before="
                                        + before + " after=" + SpiritBuds.count(a6Pa));
                    }

                    // --- Tick 102: A0 natural 5s maturity + ripe enemy stomp triggers bloom ---
                    if (age == 102) {
                        h.assertTrue(naturalBud.isRipe(), "Natural bud ripens in 5s (100t): growth=" + naturalBud.growth);
                        a0Ally.setPos(naturalBud.pos.add(0, 0, 2.5));
                        a0Ally.setHealth(300f);
                        var ctx0 = AbilityRuntime.context(a0, FirstGroupSkills.node("qingluo", 2));
                        ctx0.slow(a0Ally, 0.30f, 60);
                        ctx0.root(a0Ally, 40, false);
                        saved[3] = a0Ally.getHealth();
                        saved[4] = a0Enemy.getHealth();
                        a0Enemy.setPos(naturalBud.pos.add(0.5, 0, 0)); // stomp ripe bud!
                    }
                    if (age == 103) {
                        h.assertTrue(a0Ally.getHealth() > saved[3] + 60f
                                && !AbilityRuntime.isSlowed(a0Ally)
                                && PlayerDataProvider.get(a0Ally).getBuff("g1_root") == 0
                                && a0Enemy.getHealth() < saved[4] - 30f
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
    }
}
