package com.myriad.game.hero.casters;

import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.qingluo.BorrowedLife;
import com.myriad.character.skills.qingluo.HerbVfxGeometry;
import com.myriad.character.skills.qingluo.QingluoRework;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #294 acceptance suite: structured event telemetry (effective/overflow heal, shield granted/absorbed,
 * cleanses, stomps, BorrowedLife recovery time & #92 classification) and anomaly checks (ActionTime slow,
 * wind wall, corners & stairs, CC interrupt, sound dedup, wall visibility isolation, death/swap/reset cleanup).
 */
public final class QingluoAcceptanceChecks {
    private static final float BASE_HP = 1000f;
    private static final int FINISH_TICK = 120;

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final boolean prevNaturalRegen;
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final Map<ServerPlayer, List<Packet<?>>> packets = new LinkedHashMap<>();
    private int arenaIndex;
    private boolean done;

    private QingluoAcceptanceChecks(GameTestHelper h) {
        this.h = h;
        this.prevNaturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new QingluoAcceptanceChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());

        try {
            // === A0: Event Telemetry (effective/overflow heal, shield granted/absorbed, cleanse, stomp, #92) ===
            Vec3 o0 = arena();
            ServerPlayer evPa = hero(o0, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer evPb = hero(o0.add(0, 0, -8), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer evAlly1 = hero(o0.add(0, 0, 4), "shuo", Faction.GUARDIAN, true);
            ServerPlayer evAlly2 = hero(o0.add(3, 0, 4), "shuo", Faction.GUARDIAN, true);
            ServerPlayer evEnemy = hero(o0.add(0, 0, 7), "shuo", Faction.DESTRUCTION, true);
            learn(evPa, 0, 2, 3, 4, 6);
            learn(evPb, 1, 2, 3, 5, 7);

            // 1. Q direct heal: near-full ally (missing 30 HP) -> verify effective + overflow split
            float maxHp = evAlly1.getMaxHealth();
            evAlly1.setHealth(maxHp - 30f);
            face(evPa, evAlly1.position().add(0, 1.0, 0));
            float qBefore = evAlly1.getHealth();
            castSkill(evPa, 2);
            float qEffective = evAlly1.getHealth() - qBefore;
            var q = FirstGroupSkills.node("qingluo", 2);
            float qNominal = q.supportAmounts().getFirst().value(AbilityRuntime.context(evPa, q));
            float qOverflow = Math.max(0f, qNominal - qEffective);
            h.assertTrue(Math.abs(qEffective - 30f) < 0.5f && Math.abs(qOverflow - 15.9f) < .01f,
                    "Q direct heal effective/overflow split: eff=" + qEffective + " ovf=" + qOverflow);
            logEvent("q_direct_heal", "EFFECTIVE_SUPPORT", qEffective, qOverflow, 0f, 0f, 0, 0, "none", 0);

            // 2. E-A shield granted vs absorbed + P-A low-HP extra heal
            evAlly1.setHealth(maxHp * 0.40f);
            float eaHpBefore = evAlly1.getHealth();
            castPoint(evPa, 4, evAlly1.position());
            float eaShieldGranted = ModShieldSystem.value(evAlly1);
            float paExtraHeal = evAlly1.getHealth() - eaHpBefore;
            h.assertTrue(eaShieldGranted > 0f && paExtraHeal > 0f,
                    "E-A grants shield and triggers P-A low-HP extra heal: shield=" + eaShieldGranted + " paHeal=" + paExtraHeal);
            // Deal 50 magic damage from evEnemy to absorb part of E-A shield
            float shieldBeforeHit = ModShieldSystem.value(evAlly1);
            AbilityRuntime.context(evEnemy, FirstGroupSkills.node("shuo", 2))
                    .damage(evAlly1, 50f, DamageCalc.Kind.TRUE);
            float eaShieldAbsorbed = Math.max(0f, shieldBeforeHit - ModShieldSystem.value(evAlly1));
            h.assertTrue(eaShieldAbsorbed >= 49.0f,
                    "E-A shield absorbs incoming damage: absorbed=" + eaShieldAbsorbed);
            logEvent("ea_shield_and_pa_extra", "EFFECTIVE_SUPPORT", paExtraHeal, 0f, eaShieldGranted, eaShieldAbsorbed, 0, 0, "none", 0);

            // 3. Ripe bloom: heal + overflow + slow/root cleanse + enemy burst dmg/root (#92 BURST + CONTROL + EFFECTIVE_SUPPORT)
            SpiritBuds.clear(evPa);
            ModShieldSystem.clearFor(evAlly1);
            evAlly1.setHealth(maxHp * 0.55f);
            evAlly2.setHealth(maxHp - 10f); // near full -> overflow
            evEnemy.setPos(evAlly1.position().add(1.5, 0, 0));
            float enemyBefore = evEnemy.getHealth();
            var paCtx = AbilityRuntime.context(evPa, FirstGroupSkills.node("qingluo", 2));
            paCtx.slow(evAlly1, 0.30f, 60);
            paCtx.root(evAlly1, 40, false);
            SpiritBuds.Bud ripeBud = SpiritBuds.spawn(evPa, evAlly1.position().add(0.5, 0, 0), 100f);
            float a1Before = evAlly1.getHealth();
            float a2Before = evAlly2.getHealth();
            SpiritBuds.forceBloom(paCtx, ripeBud);
            float bloomEff1 = evAlly1.getHealth() - a1Before;
            float bloomEff2 = evAlly2.getHealth() - a2Before;
            float bloomBase = SpiritBuds.bloomBaseHeal(evPa);
            float bloomOvf2 = Math.max(0f, bloomBase - bloomEff2);
            float bloomDmg = enemyBefore - evEnemy.getHealth();
            boolean slowCleansed = !AbilityRuntime.isSlowed(evAlly1);
            boolean rootCleansed = PlayerDataProvider.get(evAlly1).getBuff("g1_root") == 0;
            boolean enemyRooted = PlayerDataProvider.get(evEnemy).getBuff("g1_root") > 0;
            h.assertTrue(Math.abs(bloomEff1 - bloomBase) < .01f && Math.abs(bloomOvf2 - 26.5f) < .01f && slowCleansed && rootCleansed && bloomDmg > 20f && enemyRooted,
                    "Bloom telemetry: eff1=" + bloomEff1 + " ovf2=" + bloomOvf2 + " dmg=" + bloomDmg);
            logEvent("bud_ripe_bloom", "BURST+CONTROL+EFFECTIVE_SUPPORT", bloomEff1 + bloomEff2, bloomOvf2, 0f, 0f, 2, 0, "none", 0);

            // 4. P-B 3-stack AoE heal single dew-clear sound check (no triple chime!)
            clearPackets();
            var pbSkill = FirstGroupSkills.node("qingluo", 1);
            var pbCtx = AbilityRuntime.context(evPb, pbSkill);
            var pbMem = pbCtx.memory();
            pbMem.count = 3;
            PlayerDataProvider.get(evPb).setBuff("g2_qingluo_pb_stacks", 3);
            evPb.setPos(evAlly1.position().add(0, 0, -3));
            float pbManaBefore = PlayerDataProvider.get(evPb).getMana();
            // A shield on a full-health recipient can also spend dew. Injure every recipient so
            // the effective heal is independent of server iteration order.
            var recipients = List.of(evPa, evPb, evAlly1, evAlly2);
            for (var ally : recipients) ally.setHealth(maxHp * .50f);
            PlayerDataProvider.get(evPb).setMana(200f);
            float manaStart = PlayerDataProvider.get(evPb).getMana();
            castSkill(evPb, 7); // R-B AoE heals evPb, evAlly1, evAlly2 simultaneously!
            long dewClearSounds = countSound(evPb, SoundEvents.AMETHYST_CLUSTER_BREAK);
            float pbManaGain = PlayerDataProvider.get(evPb).getMana() - (manaStart - 160f);
            h.assertTrue(dewClearSounds == 1,
                    "P-B AoE heal plays single dew-clear sound (never 3x): sounds=" + dewClearSounds);
            h.assertTrue(Math.abs(pbManaGain - 36f) < 1.0f,
                    "P-B consumes 3 stacks once for +36 mana: gain=" + pbManaGain);
            var r = FirstGroupSkills.node("qingluo", 7);
            float direct = r.supportAmounts().getFirst().value(AbilityRuntime.context(evPb, r));
            float dewHeal = 0;
            float expectedDew = 3 * pbSkill.supportAmounts().getFirst().value(pbCtx);
            int dewRecipients = 0;
            for (var ally : recipients) {
                // Both the direct heal and any dew spent on Qingluo herself use the self-support ratio.
                float ratio = ally == evPb ? QingluoRework.SELF_SUPPORT_RATIO : 1f;
                float extra = ally.getHealth() - maxHp * .50f - direct * ratio;
                if (Math.abs(extra) < .02f) continue;
                h.assertTrue(Math.abs(extra - expectedDew * ratio) < .02f,
                        "The dew recipient receives exactly three stacks: " + extra);
                dewRecipients++;
                dewHeal += extra;
            }
            h.assertTrue(dewRecipients == 1, "Three dew stacks heal once across the group");
            logEvent("pb_aoe_dew_consume", "EFFECTIVE_SUPPORT", dewHeal, 0f, 0f, 0f, 0, 0, "none", 0);
            PlayerDataProvider.get(evPb).setMana(pbManaBefore);

            // 5. BorrowedLife recovery-to-combat time & sound dedup (KILL, ASSIST, HEAL, TIMEOUT_DEATH, NATURAL_EXPIRE)
            Vec3 o1 = arena();
            ServerPlayer blCaster = hero(o1, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer blKill = hero(o1.add(0, 0, 4), "shuo", Faction.GUARDIAN, true);
            ServerPlayer blAssist = hero(o1.add(3, 0, 4), "shuo", Faction.GUARDIAN, true);
            ServerPlayer blHeal = hero(o1.add(-3, 0, 4), "shuo", Faction.GUARDIAN, true);
            ServerPlayer blTimeout = hero(o1.add(6, 0, 4), "shuo", Faction.GUARDIAN, true);
            ServerPlayer blExpire = hero(o1.add(-6, 0, 4), "shuo", Faction.GUARDIAN, true);
            ServerPlayer blEnemy = hero(o1.add(0, 0, 8), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer blWallEnemy = hero(o1.add(0, 0, -5), "shuo", Faction.DESTRUCTION, true);
            // Solid wall at z = -2 between blCaster/blKill and blWallEnemy
            for (int dx = -4; dx <= 4; dx++) {
                for (int dy = 0; dy <= 3; dy++) {
                    setBlock(BlockPos.containing(o1.add(dx, dy, -2)), Blocks.STONE.defaultBlockState());
                }
            }
            learn(blCaster, 2, 3, 5, 7);
            clearPackets();
            BorrowedLife.apply(blCaster, blKill);
            BorrowedLife.apply(blCaster, blAssist);
            BorrowedLife.apply(blCaster, blHeal);
            BorrowedLife.apply(blCaster, blTimeout);
            BorrowedLife.apply(blCaster, blExpire);

            // Intercept lethal on kill/assist/heal/timeout (NOT blExpire)
            BorrowedLife.interceptLethal(blKill, blKill.damageSources().playerAttack(blEnemy), blEnemy);
            BorrowedLife.interceptLethal(blAssist, blAssist.damageSources().playerAttack(blEnemy), blEnemy);
            BorrowedLife.interceptLethal(blHeal, blHeal.damageSources().playerAttack(blEnemy), blEnemy);
            clearPackets();
            BorrowedLife.interceptLethal(blTimeout, blTimeout.damageSources().playerAttack(blEnemy), blEnemy);
            // Repeat lethal on blTimeout must NOT play TOTEM_USE again
            long totemBeforeRepeat = countSound(blTimeout, SoundEvents.TOTEM_USE);
            BorrowedLife.interceptLethal(blTimeout, blTimeout.damageSources().playerAttack(blEnemy), blEnemy);
            long totemAfterRepeat = countSound(blTimeout, SoundEvents.TOTEM_USE);
            h.assertTrue(totemBeforeRepeat == 1 && totemAfterRepeat == 1,
                    "Repeat lethal hit plays 0 extra TOTEM_USE sounds: before=" + totemBeforeRepeat + " after=" + totemAfterRepeat);
            // Wall-hidden enemy receives ZERO BorrowedLife ward/overdraft VFX packets
            long wallLeaks = countVfx(blWallEnemy, 7, HerbVfxGeometry.ANGLE_WARD_RING)
                    + countVfx(blWallEnemy, 7, HerbVfxGeometry.ANGLE_OVERDRAFT_RING);
            h.assertTrue(wallLeaks == 0, "Wall-occluded enemy receives 0 BorrowedLife VFX packets: leaks=" + wallLeaks);

            // === A1: Anomalies — Keheng slow-time field, Wind Wall, Corner/Stairs, CC Interrupt ===
            Vec3 o2 = arena();
            ServerPlayer slowNormal = hero(o2, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer slowAffected = hero(o2.add(6, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer slowKeheng = hero(o2.add(6, 0, 12), "keheng", Faction.DESTRUCTION, true);
            ServerPlayer windCaster = hero(o2.add(12, 0, 0), "qingluo", Faction.GUARDIAN, true);
            ServerPlayer windSulan = hero(o2.add(12, 0, 4), "sulan", Faction.DESTRUCTION, true);
            ServerPlayer ccCaster = hero(o2.add(-8, 0, 0), "qingluo", Faction.GUARDIAN, true);
            learn(slowNormal, 2, 3);
            learn(slowAffected, 2, 3);
            learn(slowKeheng, 4);
            learn(windCaster, 2, 3);
            learn(windSulan, 4);
            learn(ccCaster, 2, 3, 4, 5, 6);

            // Real enemy Keheng time-slow field (0.35x flightRate) across slowAffected's W flight path
            KehengTimeFields.ground(AbilityRuntime.context(slowKeheng, FirstGroupSkills.node("keheng", 4)),
                    o2.add(6, 0, 6), 6.0, 0, 100, 0.35, 0.35, 0f, 0f);
            slowNormal.setYRot(0); slowNormal.setXRot(0);
            slowAffected.setYRot(0); slowAffected.setXRot(0);
            castSkill(slowNormal, 3);
            castSkill(slowAffected, 3);

            // Wind wall in front of windCaster
            windSulan.setYRot(180); windSulan.setXRot(0);
            WindWallSystem.createWall(windSulan, PlayerDataProvider.get(windSulan), 60, false);
            windCaster.setYRot(0); windCaster.setXRot(0);
            castSkill(windCaster, 3);

            // CC interrupt: stun + silence blocks W/E-A/E-B/R-A cleanly with 0 buds & 0 mana spent
            PlayerDataProvider.get(ccCaster).setBuff("g1_stun", 20);
            SilenceSystem.apply(ccCaster, 20);
            float ccManaBefore = PlayerDataProvider.get(ccCaster).getMana();
            castSkill(ccCaster, 3);
            castSkill(ccCaster, 5);
            h.assertTrue(SpiritBuds.count(ccCaster) == 0 && PlayerDataProvider.get(ccCaster).getMana() == ccManaBefore,
                    "Stunned/silenced Qingluo cannot cast W/E-B and leaves 0 buds");

            // === A2: Corner & Stairs terrain anomaly ===
            Vec3 o3 = arena();
            ServerPlayer terrainQ = hero(o3, "qingluo", Faction.GUARDIAN, true);
            ServerPlayer terrainAlly = hero(o3.add(0, 0, 5), "shuo", Faction.GUARDIAN, true);
            ServerPlayer terrainEnemy = hero(o3.add(6, 2, 6), "shuo", Faction.DESTRUCTION, true);
            learn(terrainQ, 2, 3, 5);
            // Corner wall at z = 2, x = -2..2
            for (int dx = -2; dx <= 2; dx++) {
                for (int dy = 0; dy <= 3; dy++) {
                    setBlock(BlockPos.containing(o3.add(dx, dy, 2)), Blocks.STONE.defaultBlockState());
                }
            }
            // Stairs rising at x = 6, z = 4..6 (y+1, y+2)
            setBlock(BlockPos.containing(o3.add(6, 0, 4)), Blocks.STONE_BRICKS.defaultBlockState());
            setBlock(BlockPos.containing(o3.add(6, 0, 5)), Blocks.STONE_BRICKS.defaultBlockState());
            setBlock(BlockPos.containing(o3.add(6, 1, 5)), Blocks.STONE_BRICKS.defaultBlockState());
            setBlock(BlockPos.containing(o3.add(6, 0, 6)), Blocks.STONE_BRICKS.defaultBlockState());
            setBlock(BlockPos.containing(o3.add(6, 1, 6)), Blocks.STONE_BRICKS.defaultBlockState());
            // Ally behind solid corner wall (no bud aimed): Q ally aim respects wall occlusion (g2_qingluo_q_aim == 0)
            face(terrainQ, terrainAlly.position().add(0, 1.0, 0));
            AbilityRuntime.tick(terrainQ);
            h.assertTrue(PlayerDataProvider.get(terrainQ).getBuff("g2_qingluo_q_aim") == 0,
                    "Q ally cue does not leak through solid corner wall");
            // Bud behind corner wall preserves original 14b bud-aim priority per commit 3b4868fd
            SpiritBuds.Bud behindWallBud = SpiritBuds.spawn(terrainQ, o3.add(0, 0, 4), 0f);
            face(terrainQ, behindWallBud.pos.add(0, 0.55, 0));
            h.assertTrue(SpiritBuds.findAimedBud(terrainQ, 14.0) != null,
                    "Q retains original 14b bud-aim priority (3b4868fd)");
            SpiritBuds.clear(terrainQ);
            // Bud on raised stair (y + 2): visible from corner edge -> Q aims & blooms cleanly
            terrainQ.setPos(o3.add(4, 0, 1));
            SpiritBuds.Bud stairBud = SpiritBuds.spawn(terrainQ, o3.add(6, 2, 6), 0f);
            face(terrainQ, stairBud.pos.add(0, 0.55, 0));
            h.assertTrue(SpiritBuds.findAimedBud(terrainQ, 14.0) != null,
                    "Q aims at bud on raised stairs when unobstructed");
            float stairEnemyBefore = terrainEnemy.getHealth();
            castSkill(terrainQ, 2);
            h.assertTrue(terrainEnemy.getHealth() < stairEnemyBefore
                            && PlayerDataProvider.get(terrainEnemy).getBuff("g1_root") > 0,
                    "Stair bud bloom hits and roots enemy on elevated step");
            // E-B tether broken when ally steps behind corner wall -> remote bloom does NOT relay
            terrainQ.setPos(o3.add(0, 0, 0));
            terrainAlly.setPos(o3.add(3.5, 0, 0)); // unobstructed first
            face(terrainQ, terrainAlly.position().add(0, 1.0, 0));
            castSkill(terrainQ, 5);
            terrainAlly.setPos(o3.add(0, 0, 5)); // move behind wall at z=2
            terrainAlly.setHealth(terrainAlly.getMaxHealth() * 0.50f);

            // Stomp counter bud (for event telemetry)
            SpiritBuds.Bud stompTarget = SpiritBuds.spawn(evPa, o0.add(-5, 0, 0), 0f);
            ServerPlayer stomper = hero(o0.add(-5, 0, 4), "shuo", Faction.DESTRUCTION, true);

            final int[] normalLandTick = {-1};
            final int[] slowLandTick = {-1};
            final int[] stompCount = {0};
            final float[] allyBehindWallHp = {terrainAlly.getHealth()};
            final long startTick = h.getLevel().getGameTime();

            h.onEachTick(() -> {
                if (done) return;
                long now = h.getLevel().getGameTime();
                int age = (int) (now - startTick);
                try {
                    KehengTimeFields.tick(h.getLevel());
                    for (ServerPlayer actor : actors) {
                        if (!actor.isRemoved()) {
                            AbilityRuntime.tick(actor);
                            ModShieldSystem.tick(actor);
                        }
                    }

                    // Track ActionTime slow landing ticks
                    if (normalLandTick[0] < 0 && SpiritBuds.count(slowNormal) > 0) normalLandTick[0] = age;
                    if (slowLandTick[0] < 0 && SpiritBuds.count(slowAffected) > 0) slowLandTick[0] = age;

                    // Tick 5: trigger BorrowedLife KILL (recovery=5t), ASSIST (recovery=5t), HEAL (recovery=8t)
                    if (age == 5) {
                        float untouched = blEnemy.getHealth();
                        blEnemy.setYRot(180);
                        blEnemy.setXRot(0);
                        com.myriad.character.skills.shuo.ShuoCombat.guard(
                                AbilityRuntime.context(blEnemy, FirstGroupSkills.byId("shuo_qiaofan")));
                        DamageCalc.dealBasicDamage(blTimeout, blEnemy, 40f, DamageCalc.Kind.PHYSICAL);
                        h.assertTrue(blEnemy.getHealth() == untouched
                                && PlayerDataProvider.get(blEnemy).getBuff("shuo_qiaofan_recast") > 0,
                                "Shuo parried the entire attack");
                        blEnemy.damageCooldownTime = 0;
                        ModShieldSystem.grant(blEnemy, "test_assist", 100f, 30);
                        DamageCalc.dealBasicDamage(blAssist, blEnemy, 40f, DamageCalc.Kind.TRUE);
                        h.assertTrue(blEnemy.getHealth() == untouched && ModShieldSystem.value(blEnemy) < 100f,
                                "Shield-only attack absorbs damage without health loss");
                        blEnemy.damageCooldownTime = 0;
                        DamageCalc.dealBasicDamage(blKill, blEnemy, 100000f, DamageCalc.Kind.TRUE);
                        h.assertTrue(BorrowedLife.isOverdraft(blTimeout), "A completely parried attack grants no assist");
                        h.assertTrue(!BorrowedLife.isOverdraft(blKill)
                                && BorrowedLife.lastSurviveReason(blKill.getUUID()) == BorrowedLife.SurviveReason.KILL,
                                "BorrowedLife KILL recovery at t=5");
                        h.assertTrue(!BorrowedLife.isOverdraft(blAssist)
                                && BorrowedLife.lastSurviveReason(blAssist.getUUID()) == BorrowedLife.SurviveReason.ASSIST,
                                "BorrowedLife ASSIST recovery at t=5");
                        logEvent("rb_overdraft_kill", "EFFECTIVE_SUPPORT", blKill.getHealth() - 1f, 0f, 0f, 0f, 0, 0, "KILL", age);
                        logEvent("rb_overdraft_assist", "EFFECTIVE_SUPPORT", blAssist.getHealth() - 1f, 0f, 0f, 0f, 0, 0, "ASSIST", age);
                    }
                    if (age == 8) {
                        float need = blHeal.getMaxHealth() * BorrowedLife.SURVIVE_HP_RATIO;
                        blHeal.setHealth(need);
                    }
                    if (age == 9) {
                        h.assertTrue(!BorrowedLife.isOverdraft(blHeal)
                                && BorrowedLife.lastSurviveReason(blHeal.getUUID()) == BorrowedLife.SurviveReason.HEAL,
                                "BorrowedLife HEAL recovery at t=9");
                        logEvent("rb_overdraft_heal", "EFFECTIVE_SUPPORT", blHeal.getHealth() - 1f, 0f, 0f, 0f, 0, 0, "HEAL", age);
                    }
                    // Tick 10: verify corner-broken E-B tether does NOT relay remote bloom
                    if (age == 10) {
                        SpiritBuds.Bud farBud = SpiritBuds.spawn(terrainQ, o3.add(5, 0, 0), 100f);
                        allyBehindWallHp[0] = terrainAlly.getHealth();
                        SpiritBuds.forceBloom(AbilityRuntime.context(terrainQ, FirstGroupSkills.node("qingluo", 2)), farBud);
                        h.assertTrue(Math.abs(terrainAlly.getHealth() - allyBehindWallHp[0]) < 0.01f,
                                "Corner-broken E-B tether does NOT relay remote bloom through wall");
                    }
                    // Tick 22: enemy stomps unripe bud after 20t grace
                    if (age == 22) {
                        stomper.setPos(stompTarget.pos);
                    }
                    if (age == 24) {
                        if (SpiritBuds.snapshot(evPa).stream().noneMatch(b -> b.id.equals(stompTarget.id))) {
                            stompCount[0]++;
                        }
                        h.assertTrue(stompCount[0] == 1, "Unripe bud stomped after 20t grace");
                        logEvent("enemy_stomp_unripe", "CONTROL", 0f, 0f, 0f, 0f, 0, stompCount[0], "none", 0);
                    }
                    // Tick 65: verify timeout death & wind wall blocked 0 buds
                    if (age == 65) {
                        h.assertTrue(BorrowedLife.lastOverdraftDeath(blTimeout.getUUID()) != null
                                && blEnemy.getUUID().equals(BorrowedLife.lastOverdraftDeath(blTimeout.getUUID()).killerId()),
                                "BorrowedLife timeout death credits original killer");
                        logEvent("rb_overdraft_timeout", "EFFECTIVE_SUPPORT", 0f, 0f, 0f, 0f, 0, 0, "TIMEOUT_DEATH", 60);
                        h.assertTrue(SpiritBuds.count(windCaster) == 0, "Wind wall blocked W spawns 0 buds");
                    }
                    // Tick 85: verify 4s natural ward expiry silent (no SurviveReason)
                    if (age == 85) {
                        h.assertTrue(!BorrowedLife.isWarded(blExpire) && !BorrowedLife.isOverdraft(blExpire)
                                && BorrowedLife.lastSurviveReason(blExpire.getUUID()) == BorrowedLife.SurviveReason.NONE,
                                "4s natural ward expiry settles silently with SurviveReason.NONE");
                        logEvent("rb_ward_natural_expire", "EFFECTIVE_SUPPORT", 0f, 0f, 0f, 0f, 0, 0, "NATURAL_EXPIRE", 0);
                    }
                    if (age >= FINISH_TICK) {
                        h.assertTrue(normalLandTick[0] > 0 && slowLandTick[0] > normalLandTick[0] + 4,
                                "ActionTime slow delays W projectile cleanly and still spawns bud: normal="
                                        + normalLandTick[0] + " slow=" + slowLandTick[0]);
                        System.out.printf(Locale.ROOT,
                                "[MYRIAD-QINGLUO-ANOMALY] actionSlow normalLand=%dt slowLand=%dt windBuds=%d wallLeaks=%d dewSounds=%d repeatTotem=%d%n",
                                normalLandTick[0], slowLandTick[0], SpiritBuds.count(windCaster),
                                wallLeaks, dewClearSounds, totemAfterRepeat);
                        // Final death/swap/reset cleanup check
                        KehengTimeFields.tick(h.getLevel());
                    for (ServerPlayer actor : actors) {
                            AbilityRuntime.clear(actor);
                            h.assertTrue(SpiritBuds.count(actor) == 0
                                            && !BorrowedLife.isWarded(actor)
                                            && !BorrowedLife.isOverdraft(actor)
                                            && PlayerDataProvider.get(actor).getBuff("g2_qingluo_q_aim") == 0
                                            && PlayerDataProvider.get(actor).getBuff("g2_qingluo_ub_progress") == 0,
                                    "Reset clears all Qingluo buds, BorrowedLife, and HUD buffs");
                        }
                        done = true;
                        cleanup();
                        h.succeed();
                    }
                } catch (Throwable t) {
                    done = true;
                    cleanup();
                    throw t;
                }
            });
        } catch (Throwable t) {
            done = true;
            cleanup();
            throw t;
        }
    }

    private static void logEvent(String source, String category92, float effHeal, float ovfHeal,
                                 float shieldGrant, float shieldAbsorb, int cleanses, int stomps,
                                 String surviveReason, int recoveryTicks) {
        System.out.printf(Locale.ROOT,
                "[MYRIAD-QINGLUO-EVENTS] source=%s cat92=%s effHeal=%.1f ovfHeal=%.1f shieldGrant=%.1f shieldAbsorb=%.1f cleanses=%d stomps=%d survive=%s recoverTicks=%d%n",
                source, category92, effHeal, ovfHeal, shieldGrant, shieldAbsorb, cleanses, stomps, surviveReason, recoveryTicks);
    }

    private void clearPackets() {
        for (List<Packet<?>> list : packets.values()) list.clear();
    }

    private long countSound(ServerPlayer viewer, Object soundEvent) {
        return packets.getOrDefault(viewer, List.of()).stream()
                .filter(ClientboundSoundPacket.class::isInstance)
                .map(ClientboundSoundPacket.class::cast)
                .filter(p -> p.getSound().value().equals(soundEvent))
                .count();
    }

    private long countVfx(ServerPlayer viewer, int variant, int angle) {
        return packets.getOrDefault(viewer, List.of()).stream()
                .filter(ClientboundCustomPayloadPacket.class::isInstance)
                .map(p -> ((ClientboundCustomPayloadPacket) p).payload())
                .filter(AbilityVfxPayload.class::isInstance)
                .map(AbilityVfxPayload.class::cast)
                .filter(v -> v.theme() == 7 && v.variant() == variant && Math.round(v.angle()) == angle)
                .count();
    }

    private Vec3 arena() {
        int i = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(10, 90 + i * 18, 10));
        CombatChunks.prepare(h.getLevel(), base);
        for (int dx = -12; dx <= 16; dx++) {
            for (int dz = -12; dz <= 16; dz++) {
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
        List<Packet<?>> log = new ArrayList<>();
        packets.put(p, log);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                log.add(packet);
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
            KehengTimeFields.clear(p);
            ModShieldSystem.clearFor(p);
            WindWallSystem.clearFor(p.getUUID());
            SilenceSystem.cleanse(p);
            if (levelPlayers.contains(p)) {
                p.remove(Entity.RemovalReason.DISCARDED);
            }
        }
        ActionTime.clearAll();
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
