package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.hanze.FrostShatter;
import com.myriad.character.skills.hanze.FrozenExpanseSkill;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.qingluo.SpiritBuds;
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
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * First-batch 6-hero signature combat router with true skill ranges, ground-feet placement aiming,
 * facing-alignment gates (prevents firing skillshots sideways while turning), recasts, PVE wave/camp
 * clearing, and explicit anti-pattern guards:
 * - Chixiao (赤霄): valor-gated E/R, 15b RendingWave, 12b ground-targeted execute leap, reactive parry
 * - Fenjue (焚诀): heat management into red-blade, 10b FlameSlash wave, 8b FlameStep, 12b LavaCage, 14b FireSea
 * - Hanze (寒泽): 3-stack frost shatter, 18b GlacierLance, ally-safe 12b wall, FrozenExpanse recast shatter
 * - Luoxia (落霞): bow draw to sweet spot, mark before E/R, kite-away slant-step for instant sweet-spot
 * - Qingluo (青萝): ally-centered buds/healing (equal human/AI priority), 15b root peel, SpringGrove recast
 * - Tianxing (天刑): ground-feet 6.5b ThunderBlink, 18b ThunderArc, 20b ThunderSlash, 14b NineThunder, no blind 1v3 suicide blink
 */
public final class AiHeroCombatRouter implements AiTacticalBrain.HeroCombatPlugin {
    private final CharacterType hero;
    private final AiProgressionManager progression;
    private final AiMacroPlanner macro;
    private final AiTeamSignalCoordinator signals;

    private long luoxiaDrawStartedTick = -1L;
    private long lastCastTick = -1_000_000L;
    private long lastRecallAttemptTick = -1_000_000L;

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

    public String buildName() {
        return progression == null ? "" : progression.build().buildName();
    }

    @Override
    public void onTickWhileRespawning(AiHeroPlayer player, MatchSeat seat, AiActionGateway actions, long now) {
        progression.tickProgression(player, seat, null, actions, now);
    }

    /**
     * Supplies pre-motion aim & move overrides BEFORE {@link AiTacticalBrain} performs its single
     * authoritative {@code submitMove} / {@code submitAim} for this tick.
     * Ensures ground-targeted skills aim at target FEET (not horizontal head height), retreat tools
     * aim accurately, and PVE targets (minions/towers/camps) are actually aimed at!
     */
    @Override
    public AimAndMoveOverride prepareAimAndMove(
            AiHeroPlayer player,
            MatchSeat seat,
            AiObservation obs,
            AiReactionBuffer memory,
            AiMicroEngine.Decision micro,
            long now) {
        if (obs == null || !obs.self().alive()) return AimAndMoveOverride.NONE;
        AiReactionBuffer.TrackedEnemy focus = micro == null ? null : memory.trackedEnemy(micro.focusEnemyId());
        boolean hasVisibleFocus = focus != null && focus.isCurrentlyVisible();

        // 1. Pending ground-targeted placement (LavaCage, HeavenFireSea, FrostShield, AbsoluteZero,
        // FrozenExpanse, NineThunder, UnreturningLeap, HeartPillArray, SpringGrove): aim at GROUND FEET!
        PlayerData selfData = PlayerDataProvider.get(player);
        if (selfData != null && selfData.getPlacementType() != 0) {
            if (hero == CharacterType.QINGLUO) {
                AiObservation.AllyHeroView ally = findMostEndangeredAlly(obs, player.position(), 14.0, 0.90f);
                Vec3 groundPt = ally != null ? ally.pos().add(0, -0.05, 0) : player.position().add(0, -0.05, 0);
                return new AimAndMoveOverride(groundPt, Vec3.ZERO, 10.0, false, null);
            }
            if (hasVisibleFocus) {
                return new AimAndMoveOverride(
                        focus.lastKnownPos.add(0, -0.05, 0),
                        focus.lastKnownVel,
                        4.0,
                        true,
                        null);
            }
            return AimAndMoveOverride.NONE;
        }

        // 2. Retreat defensive overrides (only when a pursuer is close and our defensive tool is ready!).
        if (micro != null && micro.stance() == AiMicroEngine.Stance.RETREAT) {
            if (hasVisibleFocus) {
                double dist = player.position().distanceTo(focus.lastKnownPos);
                if (dist <= 8.5) {
                    switch (hero) {
                        case CHIXIAO -> {
                            if (canCastSlot(obs, seat, 1, now) && dist <= 6.5) {
                                return new AimAndMoveOverride(obs.arena().ownFountain().add(0, 0.5, 0), Vec3.ZERO, 10.0, false, null);
                            }
                        }
                        case HANZE -> {
                            if (canCastSlot(obs, seat, 1, now) && !IceBarriers.hasWall(player) && dist <= 7.5
                                    && isWallPlacementAllySafe(obs, focus.lastKnownPos)) {
                                Vec3 midGround = player.position().lerp(focus.lastKnownPos, 0.5).add(0, -0.05, 0);
                                return new AimAndMoveOverride(midGround, Vec3.ZERO, 10.0, false, null);
                            }
                        }
                        case QINGLUO -> {
                            if (canCastSlot(obs, seat, 1, now) && dist <= 8.0) {
                                return new AimAndMoveOverride(focus.lastKnownPos.add(0, 1.0, 0), focus.lastKnownVel, 1.2, true, null);
                            }
                        }
                        case LUOXIA -> {
                            if (canCastSlot(obs, seat, 1, now) && dist <= 6.5) {
                                return new AimAndMoveOverride(
                                        focus.lastKnownPos.add(0, 1.0, 0), focus.lastKnownVel, 2.2, true,
                                        new AiMotionController.MoveInput(-1.0f, 0.0f, false, false, false));
                            }
                        }
                        default -> { }
                    }
                }
            }
            return AimAndMoveOverride.NONE;
        }

        // 3. Active enemy-hero combat overrides (accurate projectile speeds, feet aim for blink, Luoxia kite step).
        if (hasVisibleFocus) {
            double dist = player.position().distanceTo(focus.lastKnownPos);
            if (hero == CharacterType.TIANXING
                    && canCastSlot(obs, seat, 0, now)
                    && dist <= 6.6
                    && !isBlindSuicideDive(obs, player.position(), focus)
                    && ThunderCircuit.wedgesInRange(player, focus.lastKnownPos, 6.5, false).isEmpty()) {
                // Aim at enemy's FEET so ThunderBlinkSkill.landing hits the exact ground block beneath them!
                return new AimAndMoveOverride(focus.lastKnownPos.add(0, -0.05, 0), focus.lastKnownVel, 6.0, true, null);
            }
            if (hero == CharacterType.LUOXIA && canCastSlot(obs, seat, 1, now) && dist <= 5.5) {
                return new AimAndMoveOverride(
                        focus.lastKnownPos.add(0, 1.0, 0), focus.lastKnownVel, 2.2, true,
                        new AiMotionController.MoveInput(-1.0f, 0.0f, false, false, false));
            }
            double projSpeed = switch (hero) {
                case TIANXING -> 2.5;
                case LUOXIA -> 2.2;
                case HANZE -> 1.5;
                case CHIXIAO, QINGLUO -> 1.2;
                case FENJUE -> 1.6;
                default -> 1.5;
            };
            return new AimAndMoveOverride(focus.lastKnownPos.add(0, 1.0, 0), focus.lastKnownVel, projSpeed, true, null);
        }

        // 4. PVE targeting override (enemy crystal/tower -> minion -> neutral camp) so AIs actually aim at PVE targets!
        Vec3 pveTarget = findBestPveAimPoint(player, obs);
        if (pveTarget != null) {
            return new AimAndMoveOverride(pveTarget, Vec3.ZERO, 10.0, false, null);
        }
        return AimAndMoveOverride.NONE;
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
        if (macro != null && now - lastRecallAttemptTick >= 100L
                && AiMacroPlanner.shouldRecallNow(obs, macro.lastPlan())
                && !RecallSystem.isChanneling(player)) {
            lastRecallAttemptTick = now;
            actions.requestRecall(player);
            return;
        }

        AiReactionBuffer.TrackedEnemy focus = micro == null ? null : memory.trackedEnemy(micro.focusEnemyId());
        boolean hasVisibleFocus = focus != null && focus.isCurrentlyVisible();

        // 3. Confirm pending ground placement ONLY once look vector has turned onto the target's feet!
        PlayerData selfData = PlayerDataProvider.get(player);
        if (selfData != null && selfData.getPlacementType() != 0) {
            Vec3 expectedGround = null;
            if (hero == CharacterType.QINGLUO) {
                AiObservation.AllyHeroView ally = findMostEndangeredAlly(obs, player.position(), 14.0, 0.90f);
                expectedGround = ally != null ? ally.pos() : player.position();
            } else if (hasVisibleFocus) {
                expectedGround = focus.lastKnownPos;
            }
            if (expectedGround == null) {
                actions.cancelPlacement(player);
            } else if (isAimAligned(player, expectedGround.add(0, -0.05, 0), 22.0)) {
                actions.confirmPlacement(player);
            }
            return;
        }

        // 4. During RETREAT: NEVER dive forward or pause to trade basic attacks!
        if (micro != null && micro.stance() == AiMicroEngine.Stance.RETREAT) {
            // Cancel Luoxia bow draw immediately when retreating so she doesn't slow-walk with a drawn bow!
            if (hero == CharacterType.LUOXIA && LuoxiaBow.drawing(player)) {
                actions.luoxiaBowInput(player, LuoxiaBow.CANCEL, 0);
                luoxiaDrawStartedTick = -1L;
            }
            if (hasVisibleFocus) {
                tickRetreatDefensives(player, seat, obs, focus, player.position().distanceTo(focus.lastKnownPos), actions, now);
            }
            return;
        }

        // 5. Handle PVE objectives (enemy structures / minions / camps) when no enemy hero is visible.
        if (!hasVisibleFocus) {
            if (micro != null && micro.blindCastOpportunity() && focus != null) {
                if (isAimAligned(player, focus.lastKnownPos.add(0, 1.0, 0), alignmentCap(seat.difficulty()))
                        && tryBlindCast(player, seat, obs, actions, now)) {
                    focus.blindCastUsed = true;
                }
                return;
            }
            tickObjectiveOrMinionAttack(player, seat, obs, actions, now);
            // If Luoxia has no enemy hero and no PVE target in reach, never walk around holding a drawn bow!
            if (hero == CharacterType.LUOXIA && LuoxiaBow.drawing(player) && findBestPveAimPoint(player, obs) == null) {
                actions.luoxiaBowInput(player, LuoxiaBow.CANCEL, 0);
                luoxiaDrawStartedTick = -1L;
            }
            return;
        }

        // 6. Dispatch hero-specific combat logic strictly via AiActionGateway!
        double dist = player.position().distanceTo(focus.lastKnownPos);
        switch (hero) {
            case CHIXIAO -> tickChixiao(player, seat, obs, micro, focus, dist, actions, now);
            case FENJUE -> tickFenjue(player, seat, obs, micro, focus, dist, actions, now);
            case HANZE -> tickHanze(player, seat, obs, micro, focus, dist, actions, now);
            case LUOXIA -> tickLuoxia(player, seat, obs, micro, focus, dist, actions, now);
            case QINGLUO -> tickQingluo(player, seat, obs, micro, focus, dist, actions, now);
            case TIANXING -> tickTianxing(player, seat, obs, micro, focus, dist, actions, now);
            default -> {
                if (dist <= 3.6) actions.meleeAttackBuffered(player);
            }
        }
    }

    /** Retreat-only defensive & disengage tools: never casts forward dive skills while escaping! */
    private void tickRetreatDefensives(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs, AiReactionBuffer.TrackedEnemy pursuer,
            double dist, AiActionGateway actions, long now) {
        if (dist > 8.5) return;
        switch (hero) {
            case CHIXIAO -> {
                if ("g2_chixiao_ma".equals(progression.build().majorId()) && canCastSlot(obs, seat, 2, now) && dist <= 5.5) {
                    cast(player, 2, actions, now);
                } else if (canCastSlot(obs, seat, 1, now) && dist <= 6.5
                        && isAimAligned(player, obs.arena().ownFountain().add(0, 0.5, 0), 30.0)) {
                    cast(player, 1, actions, now);
                }
            }
            case FENJUE -> {
                if ("g1_fenjue_ub".equals(progression.build().ultimateId()) && canCastSlot(obs, seat, 3, now) && dist <= 6.0) {
                    cast(player, 3, actions, now);
                }
            }
            case HANZE -> {
                if (canCastSlot(obs, seat, 1, now) && !IceBarriers.hasWall(player) && dist <= 7.5
                        && isWallPlacementAllySafe(obs, pursuer.lastKnownPos)) {
                    cast(player, 1, actions, now);
                }
            }
            case LUOXIA -> {
                if (canCastSlot(obs, seat, 1, now) && dist <= 6.5) {
                    cast(player, 1, actions, now);
                }
            }
            case QINGLUO -> {
                if (canCastSlot(obs, seat, 0, now) && obs.self().hpRatio() < 0.60f) {
                    cast(player, 0, actions, now);
                } else if (canCastSlot(obs, seat, 1, now) && dist <= 8.0
                        && isAimAligned(player, pursuer.lastKnownPos.add(0, 1.0, 0), 25.0)) {
                    cast(player, 1, actions, now);
                }
            }
            case TIANXING -> {
                if ("g1_tianxing_ma".equals(progression.build().majorId()) && canCastSlot(obs, seat, 2, now) && dist <= 6.0) {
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
        Vec3 targetChest = focus.lastKnownPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());

        // W (追魂踏, 7.5b dash): close gap cleanly onto ranged carries once aligned!
        if (canCastSlot(obs, seat, 1, now) && dist >= 3.2 && dist <= 8.5 && isAimAligned(player, targetChest, 22.0)) {
            cast(player, 1, actions, now);
            return;
        }

        // E: Build A (赤霄反锋, 7b) under real pressure; Build B (裂阵刀罡, 15b ranged wave!) at up to 14.5b!
        if (canCastSlot(obs, seat, 2, now)) {
            boolean buildParry = "g2_chixiao_ma".equals(progression.build().majorId());
            if (buildParry) {
                if (dist <= 6.5 && (obs.self().hpRatio() < 0.85f || obs.visibleEnemies().size() >= 2)
                        && isAimAligned(player, targetChest, 40.0)) {
                    cast(player, 2, actions, now);
                    return;
                }
            } else if (dist <= 14.5 && (valor >= 40 || dist >= 5.0 || targetHpRatio < 0.55f || enemyHasShield)
                    && isAimAligned(player, targetChest, alignDeg)) {
                cast(player, 2, actions, now);
                return;
            }
        }

        // Ultimate: Build A (破军无回, 12b ground leap execute) on <=48% HP target; Build B (横刀镇岳, 5.5b) in brawls!
        if (canCastSlot(obs, seat, 3, now)) {
            boolean buildReaper = "g2_chixiao_ua".equals(progression.build().ultimateId());
            if (buildReaper) {
                if (dist <= 11.8 && targetHpRatio <= 0.48f && (valor >= 40 || targetHpRatio <= 0.34f)) {
                    cast(player, 3, actions, now);
                    return;
                }
            } else if (dist <= 6.2 && (valor >= 40 || obs.visibleEnemies().size() >= 2 || enemyHasShield)) {
                cast(player, 3, actions, now);
                return;
            }
        }

        // Q (断岳斩, 6.0b 100° cone): cast reliably in melee/mid range once facing target!
        if (canCastSlot(obs, seat, 0, now) && dist <= 5.8 && isAimAligned(player, targetChest, 38.0)) {
            cast(player, 0, actions, now);
            return;
        }

        if (dist <= 3.25 && isAimAligned(player, targetChest, 35.0)) {
            tryMeleeBasic(player, actions);
        }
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
        Vec3 targetChest = focus.lastKnownPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());

        // Anti-pattern guard: avoid pushing into overheat without ult backup!
        if (overheated || (heat >= 85 && !ultReady)) {
            if (ultReady && dist <= (buildArmor ? 8.0 : 13.5)) {
                cast(player, 3, actions, now);
                return;
            }
            if (dist <= 3.25 && isAimAligned(player, targetChest, 35.0)) tryMeleeBasic(player, actions);
            return;
        }

        // W (炎步, 8.0b dash + fire trail): align first so dash lands cleanly through target!
        if (canCastSlot(obs, seat, 1, now) && dist >= 2.8 && dist <= 8.5 && heat < 80
                && isAimAligned(player, targetChest, 20.0)) {
            cast(player, 1, actions, now);
            return;
        }

        // E: Build A (熔岩牢笼, 12b ground-targeted) / Build B (焚诀爆发, 6-7b AoE)!
        boolean buildCage = "g1_fenjue_ma".equals(progression.build().majorId());
        if (canCastSlot(obs, seat, 2, now) && heat < 85) {
            if (buildCage && dist <= 11.8) {
                cast(player, 2, actions, now);
                return;
            }
            if (!buildCage && dist <= 6.2) {
                cast(player, 2, actions, now);
                return;
            }
        }

        // Q (烈焰斩, 10.0b wave + melee sweep!): cast up to 9.8b once aligned!
        if (canCastSlot(obs, seat, 0, now) && dist <= 9.8 && heat < 85
                && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 0, actions, now);
            return;
        }

        // R: Build A (焚天火海, 14b ground-targeted) / Build B (赤焰战甲, self shield + heat lock)!
        if (canCastSlot(obs, seat, 3, now)) {
            if (buildArmor && dist <= 8.0 && (obs.self().hpRatio() < 0.72f || heat >= 65)) {
                cast(player, 3, actions, now);
                return;
            }
            if (!buildArmor && dist <= 13.8 && (focus.crowdControlled || obs.visibleEnemies().size() >= 2
                    || focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.70f)) {
                cast(player, 3, actions, now);
                return;
            }
        }

        if (dist <= 3.25 && isAimAligned(player, targetChest, 35.0)) {
            tryMeleeBasic(player, actions);
        }
    }

    // ==================== 3. 霜部·寒泽 (HANZE) ====================
    private void tickHanze(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiReactionBuffer.TrackedEnemy focus,
            double dist, AiActionGateway actions, long now) {
        ServerPlayer targetEntity = AiMatchRuntime.resolveHero(player.level().getServer(), focus.id);
        int frostStacks = targetEntity == null ? 0 : FrostShatter.stacks(player, targetEntity);
        boolean enemyFrozenOrBrittle = frostStacks >= 3 || focus.crowdControlled;
        Vec3 targetChest = focus.lastKnownPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());

        // Check R-A (千里冰封) recast to shatter brittle targets!
        PlayerData selfData = PlayerDataProvider.get(player);
        if (selfData != null && selfData.getBuff(FrozenExpanseSkill.RECAST_BUFF) > 0
                && (enemyFrozenOrBrittle || dist <= 14.0)) {
            if (cast(player, 3, actions, now)) return;
        }

        boolean buildLance = "g2_hanze_mb".equals(progression.build().majorId());
        double eRange = buildLance ? 17.5 : 13.8;

        // Anti-pattern guard: shatter frozen/3-stack brittle target immediately!
        if (enemyFrozenOrBrittle && dist <= eRange) {
            if (canCastSlot(obs, seat, 2, now) && (!buildLance || isAimAligned(player, targetChest, alignDeg))) {
                cast(player, 2, actions, now);
                return;
            }
            if (canCastSlot(obs, seat, 3, now) && dist <= 13.8) {
                cast(player, 3, actions, now);
                return;
            }
        }

        // Self-shatter own wall with 裂冰长棱 (Build B) when enemy is near our wall (shotgun)!
        if (buildLance && IceBarriers.hasWall(player) && canCastSlot(obs, seat, 2, now)) {
            for (var b : IceBarriers.activeBarriers(player)) {
                if (b.center.distanceToSqr(focus.lastKnownPos) <= 36.0) {
                    cast(player, 2, actions, now);
                    return;
                }
            }
        }

        // E (裂冰长棱 18b / 绝对零度 14b): don't sit on E forever if target is in range!
        if (canCastSlot(obs, seat, 2, now) && dist <= eRange && (frostStacks >= 2 || dist <= 12.0)) {
            if (!buildLance || isAimAligned(player, targetChest, alignDeg)) {
                cast(player, 2, actions, now);
                return;
            }
        }

        // W (玄霜冰墙, 12b ground-targeted): check ally retreat safety BEFORE placing wall!
        if (canCastSlot(obs, seat, 1, now) && !IceBarriers.hasWall(player) && dist >= 4.0 && dist <= 11.8) {
            if (isWallPlacementAllySafe(obs, focus.lastKnownPos)) {
                cast(player, 1, actions, now);
                return;
            }
        }

        // R: 千里冰封 (14b) / 凛冬壁垒 (6b ally shield) in teamfights!
        boolean buildBastion = "g2_hanze_ub".equals(progression.build().ultimateId());
        if (canCastSlot(obs, seat, 3, now)) {
            if (buildBastion && (obs.self().hpRatio() < 0.72f || dist <= 6.0)) {
                cast(player, 3, actions, now);
                return;
            }
            if (!buildBastion && dist <= 13.8 && (obs.visibleEnemies().size() >= 2 || frostStacks >= 2)) {
                cast(player, 3, actions, now);
                return;
            }
        }

        // Q (冰锥术, 15b 3-shot volley): require facing alignment so cones actually land!
        if (canCastSlot(obs, seat, 0, now) && dist <= 14.8 && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 0, actions, now);
            return;
        }

        if (dist <= 14.5 && isAimAligned(player, targetChest, alignDeg + 4.0)) {
            tryMagicBasic(player, actions);
        }
    }

    /** True iff placing a wall between self/target does not cut off a low-HP retreating ally behind enemy lines. */
    public static boolean isWallPlacementAllySafe(AiObservation obs, Vec3 wallCenter) {
        Vec3 ownBase = obs.arena().ownFountain();
        double wallToBase = wallCenter.distanceToSqr(ownBase);
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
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
            double dist, AiActionGateway actions, long now) {
        Vec3 targetChest = focus.lastKnownPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());

        // Kite-away W (斜照撤步): move override was already submitted in prepareAimAndMove!
        if (canCastSlot(obs, seat, 1, now) && dist <= 5.5) {
            cast(player, 1, actions, now);
            return;
        }

        // Q (雁过霞痕): apply Dusk Mark BEFORE firing E/R!
        if (canCastSlot(obs, seat, 0, now) && dist <= 19.0 && !LuoxiaBow.drawing(player)
                && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 0, actions, now);
            return;
        }

        // E (飞羽连弦 / 一点残阳)
        boolean buildLastSun = "luoxia_last_sun".equals(progression.build().majorId());
        if (canCastSlot(obs, seat, 2, now) && dist <= (buildLastSun ? 24.0 : 18.0) && !LuoxiaBow.drawing(player)
                && isAimAligned(player, targetChest, alignDeg)) {
            if (!buildLastSun || focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.72f || !obs.self().skillReady(0)) {
                cast(player, 2, actions, now);
                return;
            }
        }

        // R (千羽照野 / 霞沉一线)
        if (canCastSlot(obs, seat, 3, now) && dist <= 22.0 && !LuoxiaBow.drawing(player)
                && isAimAligned(player, targetChest, alignDeg)
                && (focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.60f || obs.visibleEnemies().size() >= 2)) {
            cast(player, 3, actions, now);
            return;
        }

        // Bow drawing: hold to sweet spot (LuoxiaBow.inSweetSpot) and release when aligned; cancel if target ran out of range!
        if (dist <= 22.0) {
            if (!LuoxiaBow.drawing(player)) {
                if (actions.luoxiaBowInput(player, LuoxiaBow.PRESS, 0).accepted()) {
                    luoxiaDrawStartedTick = now;
                }
            } else {
                long drawn = now - luoxiaDrawStartedTick;
                boolean sweetReady = LuoxiaBow.inSweetSpot(player) && isAimAligned(player, targetChest, alignDeg + 4.0);
                if (sweetReady || drawn >= 28L) {
                    actions.luoxiaBowInput(player, LuoxiaBow.RELEASE, 0);
                    luoxiaDrawStartedTick = -1L;
                }
            }
        } else if (LuoxiaBow.drawing(player)) {
            actions.luoxiaBowInput(player, LuoxiaBow.CANCEL, 0);
            luoxiaDrawStartedTick = -1L;
        }
    }

    // ==================== 5. 丹心·青萝 (QINGLUO) ====================
    private void tickQingluo(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiReactionBuffer.TrackedEnemy focus,
            double dist, AiActionGateway actions, long now) {
        Vec3 targetChest = focus.lastKnownPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());
        AiObservation.AllyHeroView lowestAlly = findMostEndangeredAlly(obs, player.position(), 16.0, 0.85f);

        // Detonate SpringGrove recast when available!
        if (SpiritBuds.canDetonateGrove(player) && (lowestAlly != null || dist <= 14.0)) {
            if (cast(player, 3, actions, now)) return;
        }

        // Anti-pattern guard: NEVER cast Ult when team is full HP!
        boolean emergencyAlly = lowestAlly != null && lowestAlly.hpRatio() < 0.45f;
        boolean emergencySelf = obs.self().hpRatio() < 0.40f && lowestAlly == null;
        if (canCastSlot(obs, seat, 3, now) && (emergencyAlly || emergencySelf)) {
            cast(player, 3, actions, now);
            return;
        }

        // W (缚生藤, 15b root): peel diver or root exposed enemy once aligned!
        if (canCastSlot(obs, seat, 1, now) && dist <= 14.8 && isAimAligned(player, targetChest, alignDeg)
                && (dist <= 10.0 || emergencyAlly || focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.70f)) {
            cast(player, 1, actions, now);
            return;
        }

        // E (护心丹阵 / 千丝渡厄): plant buds / link near injured ally!
        if (canCastSlot(obs, seat, 2, now) && (lowestAlly != null || obs.self().hpRatio() < 0.75f)) {
            cast(player, 2, actions, now);
            return;
        }

        // Q (青藤玉露): mature buds / heal endangered ally!
        if (canCastSlot(obs, seat, 0, now) && (lowestAlly != null || obs.self().hpRatio() < 0.78f)) {
            cast(player, 0, actions, now);
            return;
        }

        if (dist <= 14.0 && isAimAligned(player, targetChest, alignDeg + 4.0)) {
            tryMagicBasic(player, actions);
        }
    }

    // ==================== 6. 雷部·天刑 (TIANXING) ====================
    private void tickTianxing(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiReactionBuffer.TrackedEnemy focus,
            double dist, AiActionGateway actions, long now) {
        Vec3 targetChest = focus.lastKnownPos.add(0, 1.0, 0);
        Vec3 targetFeet = focus.lastKnownPos.add(0, -0.05, 0);
        double alignDeg = alignmentCap(seat.difficulty());
        boolean blindSuicideDive = isBlindSuicideDive(obs, player.position(), focus);
        int wedgesNear = ThunderCircuit.wedgesInRange(player, focus.lastKnownPos, 10.0, false).size();
        boolean buildSlash = "g1_tianxing_mb".equals(progression.build().majorId());
        boolean buildNineThunder = "g1_tianxing_ua".equals(progression.build().ultimateId());

        // E-B (斩雷, 20b fast blade that roots & plants wedge behind hero!): fire at long range once aligned!
        if (buildSlash && canCastSlot(obs, seat, 2, now) && dist <= 19.0
                && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 2, actions, now);
            return;
        }

        // W (雷电劫, 18b fast lightning arc!): ALWAYS poke/chain/slow up to 17.5b once aligned!
        if (canCastSlot(obs, seat, 1, now) && dist <= 17.5 && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 1, actions, now);
            return;
        }

        // Q (闪雷, 6.5b blink + 3.0b AoE + Thunder Wedge): blink onto target's feet (never blind 1v3 suicide dive!).
        if (!blindSuicideDive && canCastSlot(obs, seat, 0, now) && dist <= 8.5) {
            Vec3 aimPoint = dist <= 6.6 ? targetFeet : targetChest;
            if (isAimAligned(player, aimPoint, 22.0)) {
                cast(player, 0, actions, now);
                return;
            }
        }

        // E-A (天雷护体, 4.5b pulse + 9b wedge link shield): activate in melee or near wedge!
        if (!buildSlash && canCastSlot(obs, seat, 2, now) && (dist <= 5.5 || (wedgesNear > 0 && dist <= 9.0))) {
            cast(player, 2, actions, now);
            return;
        }

        // R: NineThunder (R-A, 14b ground-targeted!) / ThunderJudgment (R-B, 8b 120° cone + 16b wedge detonate)!
        if (canCastSlot(obs, seat, 3, now)) {
            if (buildNineThunder && dist <= 13.8
                    && (focus.crowdControlled || wedgesNear > 0 || obs.visibleEnemies().size() >= 2
                        || focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.72f)) {
                cast(player, 3, actions, now);
                return;
            }
            if (!buildNineThunder && dist <= 7.8 && isAimAligned(player, targetChest, 42.0)
                    && (focus.crowdControlled || wedgesNear > 0
                        || focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.75f)) {
                cast(player, 3, actions, now);
                return;
            }
        }

        if (dist <= 3.25 && isAimAligned(player, targetChest, 35.0)) {
            tryMeleeBasic(player, actions);
        }
    }

    private static boolean isBlindSuicideDive(AiObservation obs, Vec3 selfPos, AiReactionBuffer.TrackedEnemy focus) {
        return obs.visibleEnemies().size() >= 3
                && focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) > 0.70f
                && !focus.crowdControlled
                && obs.allies().stream().noneMatch(a -> a.alive() && a.pos().distanceToSqr(selfPos) <= 196.0);
    }

    private static AiObservation.AllyHeroView findMostEndangeredAlly(
            AiObservation obs, Vec3 selfPos, double maxRange, float maxHpRatio) {
        AiObservation.AllyHeroView lowest = null;
        float lowestRatio = maxHpRatio;
        double r2 = maxRange * maxRange;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.pos().distanceToSqr(selfPos) > r2) continue;
            if (ally.hpRatio() < lowestRatio) {
                lowestRatio = ally.hpRatio();
                lowest = ally;
            }
        }
        return lowest;
    }

    private boolean tryBlindCast(AiHeroPlayer player, MatchSeat seat, AiObservation obs, AiActionGateway actions, long now) {
        if (!canCastSlot(obs, seat, 0, now)) return false;
        return cast(player, 0, actions, now);
    }

    private Vec3 findBestPveAimPoint(AiHeroPlayer player, AiObservation obs) {
        double range = obs.self().role().isRanged() ? 14.5 : 4.6;
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction()) continue;
            if ((obj.isCrystal() || obj.isTower()) && obj.pos().distanceTo(player.position()) <= range + 1.5) {
                return obj.pos().add(0, 1.2, 0);
            }
        }
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction() || !obj.isMinion()) continue;
            if (obj.pos().distanceTo(player.position()) <= range) {
                if (AiMacroPlanner.shouldYieldMinionLastHit(obs, obj)) return null;
                return obj.pos().add(0, 0.8, 0);
            }
        }
        for (var camp : obs.camps()) {
            if (camp.alive() && camp.pos().distanceTo(player.position()) <= range + 1.5) {
                return camp.pos().add(0, 0.9, 0);
            }
        }
        return null;
    }

    private void tickObjectiveOrMinionAttack(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs, AiActionGateway actions, long now) {
        double attackRange = obs.self().role().isRanged() ? 14.0 : 3.6;
        boolean spareMana = obs.self().maxMana() <= 1f || obs.self().manaRatio() >= 0.45f;

        // 1. Prioritize attackable enemy crystal / tower within reach (always finish crystal!).
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction()) continue;
            if ((obj.isCrystal() || obj.isTower()) && obj.pos().distanceTo(player.position()) <= attackRange + 1.5) {
                attackBasicOrBow(player, actions, now);
                return;
            }
        }

        // 2. Enemy minion within reach (respect support/tank last-hit yielding "让刀"!).
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction() || !obj.isMinion()) continue;
            double d = obj.pos().distanceTo(player.position());
            if (d <= attackRange + 1.0) {
                if (AiMacroPlanner.shouldYieldMinionLastHit(obs, obj)) return;
                // Use cheap Q wave-clear when healthy on mana and aligned (except Qingluo heal Q or Tianxing blink Q).
                if (spareMana && hero != CharacterType.QINGLUO && hero != CharacterType.TIANXING
                        && canCastSlot(obs, seat, 0, now) && d <= (obs.self().role().isRanged() ? 12.0 : 5.5)
                        && isAimAligned(player, obj.pos().add(0, 0.8, 0), 25.0)) {
                    cast(player, 0, actions, now);
                    return;
                }
                if (d <= attackRange) attackBasicOrBow(player, actions, now);
                return;
            }
        }

        // 3. Live neutral camp / Rift Crab within reach: weave Q/W skills so camps actually die fast!
        for (var camp : obs.camps()) {
            if (!camp.alive()) continue;
            double d = camp.pos().distanceTo(player.position());
            if (d <= attackRange + 2.0) {
                if (spareMana && hero != CharacterType.QINGLUO && canCastSlot(obs, seat, 0, now)
                        && d <= (obs.self().role().isRanged() ? 12.0 : 5.8)
                        && isAimAligned(player, camp.pos().add(0, 0.9, 0), 28.0)) {
                    cast(player, 0, actions, now);
                    return;
                }
                if (d <= attackRange + 0.8) attackBasicOrBow(player, actions, now);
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
        } else if (hero == CharacterType.CHIXIAO || hero == CharacterType.FENJUE || hero == CharacterType.TIANXING) {
            tryMeleeBasic(player, actions);
        } else {
            tryMagicBasic(player, actions);
        }
    }

    private static void tryMeleeBasic(AiHeroPlayer player, AiActionGateway actions) {
        if (player.getAttackStrengthScale(1.5f) < 1.0f) return;
        actions.meleeAttackBuffered(player);
    }

    private static void tryMagicBasic(AiHeroPlayer player, AiActionGateway actions) {
        if (com.myriad.combat.MagicBullet.remaining(player) > 0) return;
        actions.basicAttack(player);
    }

    /** Checks whether the player's current authoritative look vector is aligned within {@code maxAngleDeg}. */
    private static boolean isAimAligned(AiHeroPlayer player, Vec3 targetPoint, double maxAngleDeg) {
        Vec3 toTarget = targetPoint.subtract(player.getEyePosition());
        double len = toTarget.length();
        if (len < 1.0E-4) return true;
        Vec3 look = player.getLookAngle();
        double dot = Mth.clamp(look.dot(toTarget.scale(1.0 / len)), -1.0, 1.0);
        return Math.toDegrees(Math.acos(dot)) <= maxAngleDeg;
    }

    private static double alignmentCap(AiDifficulty difficulty) {
        return switch (difficulty == null ? AiDifficulty.NORMAL : difficulty) {
            case HARD -> 16.0;
            case NORMAL -> 22.0;
            case EASY -> 28.0;
        };
    }

    private boolean canCastSlot(AiObservation obs, MatchSeat seat, int slot, long now) {
        if (obs.self().casting()) return false;
        long minGap = switch (seat == null || seat.difficulty() == null ? AiDifficulty.NORMAL : seat.difficulty()) {
            case HARD -> 3L;
            case NORMAL -> 5L;
            case EASY -> 9L;
        };
        if (now - lastCastTick < minGap || !obs.self().skillReady(slot)) return false;
        // Exact per-skill mana check (safe for manaless heroes whose skills have manaCost == 0!).
        AiHeroPlayer selfPlayer = AiMatchRuntime.aiPlayer(obs.self().playerId());
        if (selfPlayer != null) {
            PlayerData d = PlayerDataProvider.get(selfPlayer);
            if (d != null) {
                var resolved = com.myriad.character.FirstGroupSkills.resolve(hero, slot, d.getSkillLevels());
                if (resolved instanceof com.myriad.character.ability.AbilitySkill ab) {
                    int rank = Math.max(1, d.skillLevel(ab.getId()));
                    float cost = ab.manaCost(rank);
                    if (cost > 0f && obs.self().mana() < cost) return false;
                }
            }
        }
        return true;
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
