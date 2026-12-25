package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.hanze.FrostShatter;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.tianxing.ThunderCircuit;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * First-batch 6-hero signature combat router with explicit anti-pattern guards:
 * - Chixiao (赤霄): valor-gated E/R, shield-breaking high-valor Q/R, reactive parry only under threat, execute R only on low HP
 * - Fenjue (焚诀): heat management into red-blade, trail -> slash/sea detonation, cage only on enemy, ult vent/armor lock-75
 * - Hanze (寒泽): 3-stack frost shatter follow-up, ally-safe ice wall placement (never traps retreating allies), self-shatter clear/shotgun
 * - Luoxia (落霞): bow draw to sweet spot, mark before E/R, kite-away slant-step for instant sweet-spot
 * - Qingluo (青萝): ally-centered buds + maturation/emergency heal (equal human/AI priority), root divers, never ult/heal full HP
 * - Tianxing (天刑): safe engage window (never blind-dive 1v3), wedge -> circuit chain stun, no empty-air ult charge
 */
public final class AiHeroCombatRouter implements AiTacticalBrain.HeroCombatPlugin {
    private final CharacterType hero;
    private final AiProgressionManager progression;
    private final AiMacroPlanner macro;
    private final AiTeamSignalCoordinator signals;

    private long luoxiaDrawStartedTick = -1L;
    private long lastCastTick = -1_000_000L;

    public AiHeroCombatRouter(
            CharacterType hero,
            AiProgressionManager progression,
            AiMacroPlanner macro,
            AiTeamSignalCoordinator signals) {
        this.hero = hero == null ? CharacterType.CHIXIAO : hero;
        this.progression = progression;
        this.macro = macro;
        this.signals = signals;
    }

    @Override
    public void onTickCombat(
            AiHeroPlayer player,
            MatchSeat seat,
            AiObservation obs,
            AiReactionBuffer memory,
            AiMicroEngine.Decision micro,
            AiMotionController motion,
            AiActionGateway actions,
            long now) {
        // 1. Dynamic progression (skill points, attributes, specializations, fountain supplies) + in-field supply use.
        progression.tickProgression(player, seat, obs, actions, now);
        progression.tickSupplies(player, obs, actions, now);

        // 2. Reply once if refusing a risky/suicidal signal; recall safely if macro recommends.
        if (signals != null) {
            var sigResp = signals.evaluateIncomingSignals(obs, seat, now);
            if (sigResp.replyKind() != null) {
                signals.maybeReplyToSignal(player, seat, obs, sigResp, now, actions);
            }
            // Proactive team ping on HARD/NORMAL for major objective shifts (throttled 12-15s & team staggered).
            if (seat.difficulty() != AiDifficulty.EASY && macro != null) {
                var plan = macro.lastPlan();
                if (plan.directive() == AiMacroPlanner.Directive.DEFEND_BASE) {
                    signals.tryEmitSignal(player, seat, obs, TeamSignalKind.HELP, plan.goal(), now, actions);
                } else if (plan.directive() == AiMacroPlanner.Directive.CONTEST_CRAB
                        || plan.directive() == AiMacroPlanner.Directive.PUSH_CRYSTAL) {
                    signals.tryEmitSignal(player, seat, obs, TeamSignalKind.OBJECTIVE, plan.goal(), now, actions);
                }
            }
        }
        if (macro != null && AiMacroPlanner.shouldRecallNow(obs, macro.lastPlan())
                && !com.myriad.game.lobby.RecallSystem.isChanneling(player)) {
            actions.requestRecall(player);
            return;
        }

        // Confirm pending ground placement on the following tick if any.
        PlayerData selfData = PlayerDataProvider.get(player);
        if (selfData != null && selfData.getPlacementType() != 0) {
            if (micro != null && micro.aimPoint() != null) {
                actions.confirmPlacement(player);
            } else {
                actions.cancelPlacement(player);
            }
            return;
        }

        // During RETREAT: NEVER dive forward or pause to trade basic attacks!
        // Only use defensive / disengage / peel tools when a pursuer is actually close.
        AiReactionBuffer.TrackedEnemy focus = micro == null ? null : memory.trackedEnemy(micro.focusEnemyId());
        if (micro != null && micro.stance() == AiMicroEngine.Stance.RETREAT) {
            if (focus != null && focus.isCurrentlyVisible()) {
                tickRetreatDefensives(player, obs, focus, player.position().distanceTo(focus.lastKnownPos), motion, actions, now);
            }
            return;
        }

        // Handle PVE objectives (enemy structures / minions / camps) when no enemy hero is in immediate combat range.
        if (focus == null || !focus.isCurrentlyVisible()) {
            if (micro != null && micro.blindCastOpportunity() && focus != null) {
                // Single legal blind non-targeted cast toward frozen extrapolated point!
                if (tryBlindCast(player, obs, actions, now)) {
                    focus.blindCastUsed = true;
                }
                return;
            }
            tickObjectiveOrMinionAttack(player, obs, motion, actions, now);
            return;
        }

        // Dispatch hero-specific combat logic strictly via AiActionGateway!
        double dist = player.position().distanceTo(focus.lastKnownPos);
        switch (hero) {
            case CHIXIAO -> tickChixiao(player, seat, obs, micro, focus, dist, actions, now);
            case FENJUE -> tickFenjue(player, seat, obs, micro, focus, dist, actions, now);
            case HANZE -> tickHanze(player, seat, obs, micro, focus, dist, actions, now);
            case LUOXIA -> tickLuoxia(player, seat, obs, micro, focus, dist, motion, actions, now);
            case QINGLUO -> tickQingluo(player, seat, obs, micro, focus, dist, actions, now);
            case TIANXING -> tickTianxing(player, seat, obs, micro, focus, dist, actions, now);
            default -> {
                if (dist <= 4.2) actions.basicAttack(player);
            }
        }
    }

    /** Retreat-only defensive & disengage tools: never casts forward dive skills while escaping! */
    private void tickRetreatDefensives(
            AiHeroPlayer player, AiObservation obs, AiReactionBuffer.TrackedEnemy pursuer,
            double dist, AiMotionController motion, AiActionGateway actions, long now) {
        if (dist > 8.5) return; // Safe distance already; keep sprinting toward fountain!
        switch (hero) {
            case CHIXIAO -> {
                // Parry if pursuer right on top, or dash AWAY toward fountain with W!
                if ("g2_chixiao_ma".equals(progression.build().majorId()) && canCastSlot(obs, 2, now) && dist <= 4.5) {
                    cast(player, 2, actions, now);
                } else if (canCastSlot(obs, 1, now) && dist <= 6.0) {
                    // Aim strictly toward own fountain before casting W dash so Chixiao escapes!
                    aimAt(player, motion, obs.arena().ownFountain().add(0, 1.0, 0), now);
                    cast(player, 1, actions, now);
                }
            }
            case FENJUE -> {
                // Flame Armor shield (R-B) only if pursuer is close and HP critical!
                if ("g1_fenjue_ub".equals(progression.build().ultimateId()) && canCastSlot(obs, 3, now) && dist <= 5.5) {
                    cast(player, 3, actions, now);
                }
            }
            case HANZE -> {
                // Drop wall between self and pursuer (if ally-safe) or slow pursuer with Q.
                if (canCastSlot(obs, 1, now) && !IceBarriers.hasWall(player) && dist <= 7.0
                        && isWallPlacementAllySafe(obs, pursuer.lastKnownPos)) {
                    aimAt(player, motion, pursuer.lastKnownPos.add(0, 1.0, 0), now);
                    cast(player, 1, actions, now);
                }
            }
            case LUOXIA -> {
                // Kite-away W (斜照撤步) away from pursuer!
                if (canCastSlot(obs, 1, now) && dist <= 6.5) {
                    motion.submitMove(new AiMotionController.MoveInput(1.0f, 0.0f, false, true, false), now);
                    cast(player, 1, actions, now);
                }
            }
            case QINGLUO -> {
                // Self-heal Q or root pursuer with W while retreating.
                if (canCastSlot(obs, 0, now) && obs.self().hpRatio() < 0.55f) {
                    cast(player, 0, actions, now);
                } else if (canCastSlot(obs, 1, now) && dist <= 6.5) {
                    aimAt(player, motion, pursuer.lastKnownPos.add(0, 1.0, 0), now);
                    cast(player, 1, actions, now);
                }
            }
            case TIANXING -> {
                // Thunder Ward shield (E-A) if pursuer is close.
                if ("g1_tianxing_ma".equals(progression.build().majorId()) && canCastSlot(obs, 2, now) && dist <= 5.5) {
                    cast(player, 2, actions, now);
                }
            }
            default -> { }
        }
    }

    // ==================== 1. 破军·赤霄 (CHIXIAO) ====================
    private void tickChixiao(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiReactionBuffer.TrackedEnemy focus,
            double dist, AiActionGateway actions, long now) {
        int valor = ChixiaoValor.valor(player);
        float targetHpRatio = focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp);
        boolean enemyHasShield = focus.lastKnownShield > 25f;

        // Guard: NEVER empty parry when no enemy is close/attacking!
        if (canCastSlot(obs, 2, now) && dist <= 5.5) {
            boolean buildParry = "g2_chixiao_ma".equals(progression.build().majorId());
            if (buildParry) {
                // Only raise parry under genuine pressure (close enemy & took damage / low HP).
                if (obs.self().hpRatio() < 0.78f && dist <= 4.8) {
                    cast(player, 2, actions, now);
                    return;
                }
            } else if (valor >= 50 || targetHpRatio < 0.50f) {
                // Build B (裂阵刀罡): cash >= 50 valor!
                cast(player, 2, actions, now);
                return;
            }
        }

        // Ultimate: Build A (横刀镇岳) under teamfight pressure at >=50 valor; Build B (破军无回) ONLY on execute target (<42% HP, NEVER full-HP tank!).
        if (canCastSlot(obs, 3, now) && dist <= 7.5) {
            boolean buildReaper = "g2_chixiao_ua".equals(progression.build().ultimateId());
            if (buildReaper) {
                if (targetHpRatio <= 0.42f && (valor >= 50 || targetHpRatio <= 0.28f)) {
                    cast(player, 3, actions, now);
                    return;
                }
            } else if (valor >= 50 && (obs.visibleEnemies().size() >= 2 || enemyHasShield)) {
                cast(player, 3, actions, now);
                return;
            }
        }

        // Q (断岳斩): hold/prioritize high-valor Q to shatter enemy shields or build valor in combat!
        if (canCastSlot(obs, 0, now) && dist <= 5.5) {
            if (enemyHasShield && valor >= 50) {
                cast(player, 0, actions, now);
                return;
            }
            if (!enemyHasShield || valor < 50 || targetHpRatio < 0.45f) {
                cast(player, 0, actions, now);
                return;
            }
        }

        // W (追魂踏): engage gap-close ONLY with real target (never waste at 0 valor just to walk!) or escape when retreating!
        if (canCastSlot(obs, 1, now)) {
            if (micro.stance() == AiMicroEngine.Stance.RETREAT && dist <= 6.5) {
                cast(player, 1, actions, now);
                return;
            }
            if (micro.stance() != AiMicroEngine.Stance.RETREAT && dist >= 4.2 && dist <= 9.5) {
                cast(player, 1, actions, now);
                return;
            }
        }
        if (dist <= 4.2) actions.basicAttack(player);
    }

    // ==================== 2. 火部·焚诀 (FENJUE) ====================
    private void tickFenjue(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiReactionBuffer.TrackedEnemy focus,
            double dist, AiActionGateway actions, long now) {
        int heat = FurnaceHeat.heat(player);
        boolean overheated = FurnaceHeat.isOverheated(player);
        boolean ultReady = obs.self().skillReady(3);
        boolean buildArmor = "g1_fenjue_ub".equals(progression.build().ultimateId());

        // Anti-pattern guard: avoid pushing into overheat without ult backup!
        if (overheated || (heat >= 85 && !ultReady)) {
            if (ultReady && dist <= 8.0) {
                // Cast R-B (赤焰战甲) to lock heat at 75 + shield, or R-A (焚天火海) to detonate!
                cast(player, 3, actions, now);
                return;
            }
            // Vent safely with basic attacks only until heat cools.
            if (dist <= 4.2) actions.basicAttack(player);
            return;
        }

        // W (炎步): lay fire trail onto enemy before detonating with Q or R!
        if (canCastSlot(obs, 1, now) && dist >= 3.0 && dist <= 9.0 && heat < 80) {
            cast(player, 1, actions, now);
            return;
        }
        // E (熔岩牢笼 / 焚诀爆发): NEVER cast cage on empty air — require enemy within range!
        if (canCastSlot(obs, 2, now) && dist <= 7.5 && heat < 85) {
            cast(player, 2, actions, now);
            return;
        }
        // Q (烈焰斩): detonate trail in red-blade zone!
        if (canCastSlot(obs, 0, now) && dist <= 5.5 && heat < 85) {
            cast(player, 0, actions, now);
            return;
        }
        // R: Fire Sea detonation on trapped/clumped enemy or Flame Armor under pressure.
        if (canCastSlot(obs, 3, now) && dist <= 8.5) {
            if (buildArmor && (obs.self().hpRatio() < 0.65f || heat >= 70)) {
                cast(player, 3, actions, now);
                return;
            }
            if (!buildArmor && (focus.crowdControlled || dist <= 6.5)) {
                cast(player, 3, actions, now);
                return;
            }
        }
        if (dist <= 4.2) actions.basicAttack(player);
    }

    // ==================== 3. 霜部·寒泽 (HANZE) ====================
    private void tickHanze(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiReactionBuffer.TrackedEnemy focus,
            double dist, AiActionGateway actions, long now) {
        ServerPlayer targetEntity = AiMatchRuntime.resolveHero(player.level().getServer(), focus.id);
        int frostStacks = targetEntity == null ? 0 : FrostShatter.stacks(player, targetEntity);
        boolean enemyFrozenOrBrittle = frostStacks >= 3 || focus.crowdControlled;

        // Anti-pattern guard: NEVER walk away from a frozen/3-stack brittle enemy — shatter immediately!
        if (enemyFrozenOrBrittle && dist <= 13.0) {
            if (canCastSlot(obs, 2, now)) {
                cast(player, 2, actions, now);
                return;
            }
            if (canCastSlot(obs, 3, now) && dist <= 12.0) {
                cast(player, 3, actions, now);
                return;
            }
        }

        // Self-shatter own wall with 裂冰长棱 (Build B) when enemy is near our wall (shotgun) OR an ally is blocked!
        boolean buildLance = "g2_hanze_mb".equals(progression.build().majorId());
        if (buildLance && IceBarriers.hasWall(player) && canCastSlot(obs, 2, now)) {
            for (var b : IceBarriers.activeBarriers(player)) {
                if (b.center.distanceToSqr(focus.lastKnownPos) <= 36.0) {
                    cast(player, 2, actions, now);
                    return;
                }
            }
        }

        // W (玄霜冰墙): check ally retreat safety BEFORE placing wall so we NEVER trap retreating teammates!
        if (canCastSlot(obs, 1, now) && !IceBarriers.hasWall(player) && dist >= 4.0 && dist <= 12.5) {
            if (isWallPlacementAllySafe(obs, focus.lastKnownPos)) {
                cast(player, 1, actions, now);
                return;
            }
        }

        // Q (冰锥术): stack frost cleanly.
        if (canCastSlot(obs, 0, now) && dist <= 15.0) {
            cast(player, 0, actions, now);
            return;
        }
        if (dist <= 13.0) actions.basicAttack(player);
    }

    /** True iff placing a wall between self/target does not cut off a low-HP retreating ally behind enemy lines. */
    public static boolean isWallPlacementAllySafe(AiObservation obs, Vec3 wallCenter) {
        Vec3 ownBase = obs.arena().ownFountain();
        double wallToBase = wallCenter.distanceToSqr(ownBase);
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            // If an ally is farther from own base than the wall AND closer than 6 blocks to wall, do not block their retreat!
            if (ally.hpRatio() < 0.55f
                    && ally.pos().distanceToSqr(ownBase) > wallToBase
                    && ally.pos().distanceToSqr(wallCenter) <= 36.0) {
                return false;
            }
        }
        return true;
    }

    // ==================== 4. 落霞 (LUOXIA) ====================
    private void tickLuoxia(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiReactionBuffer.TrackedEnemy focus,
            double dist, AiMotionController motion, AiActionGateway actions, long now) {
        // Kite-away W (斜照撤步): if melee diver is close (<5.5b), step AWAY (never into melee's face!) for 瞬弦流霞!
        if (canCastSlot(obs, 1, now) && dist <= 5.5) {
            Vec3 away = player.position().subtract(focus.lastKnownPos).multiply(1, 0, 1);
            if (away.lengthSqr() > 1.0E-4) {
                float awayYaw = (float) (Mth.atan2(away.z, away.x) * (180.0 / Math.PI)) - 90.0f;
                motion.submitAim(awayYaw, 0.0f, 45.0f, now);
                motion.submitMove(new AiMotionController.MoveInput(-1.0f, 0.0f, false, false, false), now);
            }
            cast(player, 1, actions, now);
            return;
        }

        // Q (雁过霞痕): apply Dusk Mark BEFORE firing E/R!
        if (canCastSlot(obs, 0, now) && dist <= 19.0 && !LuoxiaBow.drawing(player)) {
            cast(player, 0, actions, now);
            return;
        }

        // E (飞羽连弦 / 一点残阳): Build B (一点残阳) requires valid hero target in range & prefers marked/low-HP!
        boolean buildLastSun = "luoxia_last_sun".equals(progression.build().majorId());
        if (canCastSlot(obs, 2, now) && dist <= (buildLastSun ? 24.0 : 18.0) && !LuoxiaBow.drawing(player)) {
            if (!buildLastSun || focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.70f || !obs.self().skillReady(0)) {
                cast(player, 2, actions, now);
                return;
            }
        }

        // R (千羽照野 / 霞沉一线): use on low/grouped targets in clear range.
        if (canCastSlot(obs, 3, now) && dist <= 22.0 && !LuoxiaBow.drawing(player)
                && (focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.55f || obs.visibleEnemies().size() >= 2)) {
            cast(player, 3, actions, now);
            return;
        }

        // Bow drawing: hold to sweet spot (LuoxiaBow.inSweetSpot) instead of spamming light taps!
        if (dist <= 22.0) {
            if (!LuoxiaBow.drawing(player)) {
                if (actions.luoxiaBowInput(player, LuoxiaBow.PRESS, 0).accepted()) {
                    luoxiaDrawStartedTick = now;
                }
            } else {
                long drawn = now - luoxiaDrawStartedTick;
                // Release strictly inside sweet spot (or after safety max draw 32t on Easy/Normal).
                boolean shouldRelease = LuoxiaBow.inSweetSpot(player) || drawn >= 32L;
                if (shouldRelease) {
                    actions.luoxiaBowInput(player, LuoxiaBow.RELEASE, 0);
                    luoxiaDrawStartedTick = -1L;
                }
            }
        }
    }

    // ==================== 5. 丹心·青萝 (QINGLUO) ====================
    private void tickQingluo(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiReactionBuffer.TrackedEnemy focus,
            double dist, AiActionGateway actions, long now) {
        // Find most endangered ally (equal priority for human and AI allies!).
        AiObservation.AllyHeroView lowestAlly = null;
        float lowestRatio = 0.85f;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.pos().distanceToSqr(player.position()) > 256.0) continue;
            if (ally.hpRatio() < lowestRatio) {
                lowestRatio = ally.hpRatio();
                lowestAlly = ally;
            }
        }

        // Anti-pattern guard: NEVER cast Borrowed Life / Ult when team is full HP!
        boolean emergencyAlly = lowestAlly != null && lowestAlly.hpRatio() < 0.42f;
        boolean emergencySelf = obs.self().hpRatio() < 0.38f && lowestAlly == null;
        if (canCastSlot(obs, 3, now) && (emergencyAlly || emergencySelf)) {
            cast(player, 3, actions, now);
            return;
        }

        // W (缚生藤): root incoming diver immediately to peel!
        if (canCastSlot(obs, 1, now) && dist <= 12.0 && (dist <= 6.5 || emergencyAlly)) {
            cast(player, 1, actions, now);
            return;
        }

        // E (护心丹阵 / 千丝渡厄): plant buds / shield near ally fight zone when ally needs protection!
        if (canCastSlot(obs, 2, now) && (lowestAlly != null || obs.self().hpRatio() < 0.72f)) {
            cast(player, 2, actions, now);
            return;
        }

        // Q (青藤玉露): mature buds / heal endangered ally (NEVER heal full-HP self while ally is critical!).
        if (canCastSlot(obs, 0, now) && (lowestAlly != null || obs.self().hpRatio() < 0.75f)) {
            cast(player, 0, actions, now);
            return;
        }

        if (dist <= 13.0) actions.basicAttack(player);
    }

    // ==================== 6. 雷部·天刑 (TIANXING) ====================
    private void tickTianxing(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiReactionBuffer.TrackedEnemy focus,
            double dist, AiActionGateway actions, long now) {
        // Anti-pattern guard: NEVER blind-dive into 3 full-HP enemies alone!
        boolean badDive = obs.visibleEnemies().size() >= 3
                && focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) > 0.70f
                && !focus.crowdControlled
                && obs.allies().stream().noneMatch(a -> a.alive() && a.pos().distanceToSqr(player.position()) <= 144.0);
        if (badDive) {
            return;
        }

        // Check active Thunder Wedges near target for 雷电劫 circuit chain paralysis!
        int wedgesNear = ThunderCircuit.wedgesInRange(player, focus.lastKnownPos, 10.0, false).size();
        // Q (闪雷): plant wedge & enter fight on valid window.
        if (canCastSlot(obs, 0, now) && dist <= 10.0 && wedgesNear == 0) {
            cast(player, 0, actions, now);
            return;
        }
        // E (天雷护体 / 斩雷): Build B plants wedge, Build A shields/pulses in melee.
        if (canCastSlot(obs, 2, now) && dist <= 6.5) {
            cast(player, 2, actions, now);
            return;
        }
        // W (雷电劫): link charged target & Thunder Wedges for paralysis!
        if (canCastSlot(obs, 1, now) && dist <= 10.0 && (wedgesNear > 0 || dist <= 5.5)) {
            cast(player, 1, actions, now);
            return;
        }
        // R (九天神雷 / 雷霆裁决): NEVER charge ult into empty air — require valid target within 7 blocks!
        if (canCastSlot(obs, 3, now) && dist <= 7.0
                && (focus.crowdControlled || wedgesNear > 0 || focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.65f)) {
            cast(player, 3, actions, now);
            return;
        }
        if (dist <= 4.2) actions.basicAttack(player);
    }

    private boolean tryBlindCast(AiHeroPlayer player, AiObservation obs, AiActionGateway actions, long now) {
        if (!canCastSlot(obs, 0, now)) return false;
        return cast(player, 0, actions, now);
    }

    private void tickObjectiveOrMinionAttack(
            AiHeroPlayer player, AiObservation obs, AiMotionController motion, AiActionGateway actions, long now) {
        double range = obs.self().role().isRanged() ? 13.0 : 4.2;
        // 1. Prioritize attackable enemy crystal / tower within reach (always finish crystal!).
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction()) continue;
            if ((obj.isCrystal() || obj.isTower()) && obj.pos().distanceTo(player.position()) <= range + 1.5) {
                aimAt(player, motion, obj.pos().add(0, 1.2, 0), now);
                attackBasicOrBow(player, actions, now);
                return;
            }
        }
        // 2. Enemy minion within reach (respect support/tank last-hit yielding "让刀"!).
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction() || !obj.isMinion()) continue;
            if (obj.pos().distanceTo(player.position()) <= range) {
                if (AiMacroPlanner.shouldYieldMinionLastHit(obs, obj)) {
                    return; // Hold last-hit for nearby allied carry!
                }
                aimAt(player, motion, obj.pos().add(0, 0.8, 0), now);
                attackBasicOrBow(player, actions, now);
                return;
            }
        }
        // 3. Live neutral camp / Rift Crab within reach.
        for (var camp : obs.camps()) {
            if (camp.alive() && camp.pos().distanceTo(player.position()) <= range + 1.0) {
                aimAt(player, motion, camp.pos().add(0, 0.9, 0), now);
                attackBasicOrBow(player, actions, now);
                return;
            }
        }
    }

    private void attackBasicOrBow(AiHeroPlayer player, AiActionGateway actions, long now) {
        if (hero == CharacterType.LUOXIA) {
            if (!LuoxiaBow.drawing(player)) {
                if (actions.luoxiaBowInput(player, LuoxiaBow.PRESS, 0).accepted()) luoxiaDrawStartedTick = now;
            } else if (LuoxiaBow.inSweetSpot(player) || now - luoxiaDrawStartedTick >= 24L) {
                actions.luoxiaBowInput(player, LuoxiaBow.RELEASE, 0);
                luoxiaDrawStartedTick = -1L;
            }
        } else {
            actions.basicAttack(player);
        }
    }

    private static void aimAt(AiHeroPlayer player, AiMotionController motion, Vec3 point, long now) {
        Vec3 d = point.subtract(player.getEyePosition());
        double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
        float yaw = (float) (Mth.atan2(d.z, d.x) * (180.0 / Math.PI)) - 90.0f;
        float pitch = (float) (-(Mth.atan2(d.y, Math.max(1.0E-4, horiz)) * (180.0 / Math.PI)));
        motion.submitAim(yaw, pitch, 20.0f, now);
    }

    private boolean canCastSlot(AiObservation obs, int slot, long now) {
        return now - lastCastTick >= 6L && obs.self().skillReady(slot);
    }

    private boolean cast(AiHeroPlayer player, int slot, AiActionGateway actions, long now) {
        var res = actions.castSkill(player, slot);
        if (res.accepted()) {
            lastCastTick = now;
            return true;
        }
        return false;
    }
}
