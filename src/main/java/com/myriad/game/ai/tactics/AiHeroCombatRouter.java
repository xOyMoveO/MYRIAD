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
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * High-skill 6-hero combat router using live 0-tick self-state, privileged enemy cooldown/windup
 * reads on HARD, true skill ranges, ground-feet placement prediction, active lowest-HP minion
 * last-hitting, rapid Rift Crab / wing-camp clearing, and crisp combo execution:
 * <ul>
 *   <li>Chixiao (赤霄): long-range gap-close W, reactive windup/projectile Parry, RendingWave poke,
 *       execute leap R-A + free recast</li>
 *   <li>Fenjue (焚诀): aggressive gap-close W + escape W, LavaCage punish on escape-down/CC,
 *       Red-Blade Q/R-A fire-trail detonation, heat-locked Armor</li>
 *   <li>Hanze (寒泽): 3-stack frost-shatter burst, trap/peel ally-safe Ice Wall, E-B wall shotgun,
 *       FrozenExpanse recast</li>
 *   <li>Luoxia (落霞): relentless sweet-spot bow cycling, W-kite + instant sweet-spot snap shot,
 *       Dusk Mark before E/R</li>
 *   <li>Qingluo (青萝): proactive ally sustain/buds, clutch <50% HP lifesaving Ult + Grove recast,
 *       15b Briar root peel/pick + continuous MagicBullet weave</li>
 *   <li>Tianxing (天刑): aggressive 6.5..14b forward Q blink gap-close + retreat Q blink escape,
 *       20b E-B root/wedge -> 18b W Paralysis chain -> Q/R burst</li>
 * </ul>
 */
public final class AiHeroCombatRouter implements AiTacticalBrain.HeroCombatPlugin {
    private final CharacterType hero;
    private final AiProgressionManager progression;
    private final AiMacroPlanner macro;
    private final AiTeamSignalCoordinator signals;

    private long luoxiaDrawStartedTick = -1L;
    private long luoxiaSweetEnteredTick = -1L;
    private long luoxiaNextDrawTick = -1L;
    private int luoxiaShotSeq = 0;
    private long placementBackoffUntilTick = -1L;
    private boolean luoxiaShotOverdrawsSweet = false;
    private int luoxiaSweetHoldTicks = 2;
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

    @Override
    public AimAndMoveOverride prepareAimAndMove(
            AiHeroPlayer player,
            MatchSeat seat,
            AiObservation obs,
            AiReactionBuffer memory,
            AiMicroEngine.Decision micro,
            long now) {
        if (obs == null || !obs.self().alive()) return AimAndMoveOverride.NONE;
        AiDifficulty diff = seat == null || seat.difficulty() == null ? AiDifficulty.NORMAL : seat.difficulty();
        AiReactionBuffer.TrackedEnemy focus = micro == null ? null : memory.trackedEnemy(micro.focusEnemyId());
        boolean hasVisibleFocus = focus != null && focus.isCurrentlyVisible();
        AiObservation.EnemyIntelView focusIntel = focus == null ? null : obs.intelFor(focus.id);
        Vec3 focusPos = (diff == AiDifficulty.HARD && focusIntel != null && focusIntel.alive())
                ? focusIntel.pos()
                : (hasVisibleFocus ? focus.lastKnownPos : null);
        Vec3 focusVel = (diff == AiDifficulty.HARD && focusIntel != null && focusIntel.alive())
                ? focusIntel.velocity()
                : (hasVisibleFocus ? focus.lastKnownVel : Vec3.ZERO);

        // 1. Pending ground-targeted placement: aim at predicted GROUND FEET!
        PlayerData selfData = PlayerDataProvider.get(player);
        if (selfData != null && selfData.getPlacementType() != 0) {
            if (hero == CharacterType.QINGLUO) {
                AiObservation.AllyHeroView ally = findMostEndangeredAlly(obs, player.position(), 14.0, 0.90f);
                Vec3 groundPt = ally != null ? ally.pos().add(0, -0.05, 0) : player.position().add(0, -0.05, 0);
                return new AimAndMoveOverride(groundPt, Vec3.ZERO, 10.0, false, null);
            }
            Vec3 groundBase = focusPos;
            if (groundBase == null) {
                Vec3 pve = findBestPveAimPoint(player, obs);
                if (pve != null) groundBase = new Vec3(pve.x, player.position().y, pve.z);
            }
            if (groundBase != null) {
                Vec3 predictedFeet = groundBase.add(0, -0.05, 0);
                if (hero == CharacterType.HANZE && selfData.getPlacementType() == 100 + 1 && focusPos != null) {
                    // Hanze W wall: place between self & diver if close, or slightly behind fleeing target!
                    double d = player.position().distanceTo(focusPos);
                    if (d <= 6.5) {
                        predictedFeet = player.position().lerp(focusPos, 0.55).add(0, -0.05, 0);
                    } else if (diff == AiDifficulty.HARD) {
                        Vec3 away = focusPos.subtract(player.position()).multiply(1, 0, 1);
                        if (away.lengthSqr() > 1.0E-4) {
                            predictedFeet = focusPos.add(away.normalize().scale(1.6)).add(0, -0.05, 0);
                        }
                    }
                } else if (diff == AiDifficulty.HARD && focusPos != null && focusVel != null && focusVel.horizontalDistanceSqr() > 0.002) {
                    Vec3 lead = new Vec3(focusVel.x, 0, focusVel.z).scale(4.0);
                    if (lead.length() > 3.0) lead = lead.normalize().scale(3.0);
                    predictedFeet = predictedFeet.add(lead);
                }
                // Clamp ground placement target strictly inside the active skill's authoritative pointRange!
                double maxPlaceRange = placementMaxRange(hero, selfData.getPlacementType());
                double clampRange = Math.max(8.5, maxPlaceRange - 0.5);
                Vec3 fromSelf = predictedFeet.subtract(player.position());
                double horizDist = Math.hypot(fromSelf.x, fromSelf.z);
                if (horizDist > clampRange) {
                    double scale = clampRange / horizDist;
                    predictedFeet = new Vec3(
                            player.position().x + fromSelf.x * scale,
                            predictedFeet.y,
                            player.position().z + fromSelf.z * scale);
                }
                var grid = com.myriad.game.ai.engine.AiArenaNavGrid.active();
                if (grid != null && !grid.isFineTileWalkable(predictedFeet)) {
                    predictedFeet = grid.snapToWalkable(predictedFeet).add(0, -0.05, 0);
                }
                return new AimAndMoveOverride(predictedFeet, Vec3.ZERO, 10.0, false, null);
            }
            return AimAndMoveOverride.NONE;
        }

        // 2. Retreat defensive & escape-mobility aim overrides!
        if (micro != null && micro.stance() == AiMicroEngine.Stance.RETREAT) {
            if (focusPos != null) {
                double dist = player.position().distanceTo(focusPos);
                if (dist <= 10.0) {
                    switch (hero) {
                        case CHIXIAO, FENJUE -> {
                            if (canCastSlot(obs, seat, 1, now) && dist <= 8.0) {
                                return new AimAndMoveOverride(
                                        obs.arena().ownFountain().add(0, 0.5, 0), Vec3.ZERO, 10.0, false, null);
                            }
                        }
                        case TIANXING -> {
                            if (canCastSlot(obs, seat, 0, now) && dist <= 8.5) {
                                Vec3 escapeDir = obs.arena().ownFountain().subtract(player.position()).multiply(1, 0, 1);
                                Vec3 blinkPt = escapeDir.lengthSqr() > 1.0E-4
                                        ? player.position().add(escapeDir.normalize().scale(6.0)).add(0, -0.05, 0)
                                        : obs.arena().ownFountain();
                                return new AimAndMoveOverride(blinkPt, Vec3.ZERO, 10.0, false, null);
                            }
                        }
                        case HANZE -> {
                            if (canCastSlot(obs, seat, 1, now) && !IceBarriers.hasWall(player) && dist <= 8.5
                                    && isWallPlacementAllySafe(obs, focusPos)) {
                                Vec3 midGround = player.position().lerp(focusPos, 0.5).add(0, -0.05, 0);
                                return new AimAndMoveOverride(midGround, Vec3.ZERO, 10.0, false, null);
                            }
                        }
                        case QINGLUO -> {
                            if (canCastSlot(obs, seat, 1, now) && dist <= 10.0) {
                                return new AimAndMoveOverride(focusPos.add(0, 1.0, 0), focusVel, 1.2, true, null);
                            }
                        }
                        case LUOXIA -> {
                            if (canCastSlot(obs, seat, 1, now) && dist <= 8.0) {
                                return new AimAndMoveOverride(
                                        focusPos.add(0, 1.0, 0), focusVel, 2.5, true,
                                        new AiMotionController.MoveInput(-1.0f, 0.0f, false, false, false));
                            }
                        }
                        default -> { }
                    }
                }
            }
            return AimAndMoveOverride.NONE;
        }

        // 3. Hybrid lane priority: if a dying/lane minion is in our attack range (or focus hero is out of
        // reach / blocked behind a wall while minions/towers/camps have clear LOS), aim at PVE first!
        if (focusPos != null) {
            double dist = player.position().distanceTo(focusPos);
            boolean hasLos = hasClearLos(player, focusPos);
            float focusHpRatio = focusIntel != null
                    ? focusIntel.hpRatio()
                    : (focus == null ? 1.0f : focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp));
            Vec3 urgentPveAim = findPriorityHybridPveAim(player, obs, focusPos, focusHpRatio, dist, hasLos);
            if (urgentPveAim != null) {
                return new AimAndMoveOverride(urgentPveAim, Vec3.ZERO, 10.0, false, null);
            }
            if (!hasLos) {
                return AimAndMoveOverride.NONE;
            }
            boolean allowDive = micro != null && micro.allowTowerDive();
            // CRITICAL (fixes Tianxing 206-damage aim deadlock!): only look down at blinkGround for Q
            // when NOT rooted AND higher-priority ranged chest-aim skills (E-B 20b / W 18b) are NOT ready!
            boolean tianxingHigherRangedReady = hero == CharacterType.TIANXING
                    && (("g1_tianxing_mb".equals(progression.build().majorId())
                            && canCastSlot(obs, seat, 2, now) && dist <= 19.5)
                        || (canCastSlot(obs, seat, 1, now) && dist <= 17.8));
            if (hero == CharacterType.TIANXING
                    && !obs.self().rooted()
                    && !tianxingHigherRangedReady
                    && canCastSlot(obs, seat, 0, now)
                    && dist >= 2.6 && dist <= 13.5
                    && !isBlindSuicideDive(obs, player.position(), focus)
                    && isDashDestinationSafe(obs, player.position(), focusPos, Math.min(dist, 6.2), allowDive)) {
                // Gap-close blink! Only aim at floor when blinking from >= 2.6b (never block melee chest hits < 2.6b!).
                Vec3 blinkGround;
                if (dist <= 6.2) {
                    blinkGround = focusPos.add(0, -0.05, 0);
                } else {
                    Vec3 dir = focusPos.subtract(player.position()).multiply(1, 0, 1);
                    blinkGround = dir.lengthSqr() > 1.0E-4
                            ? player.position().add(dir.normalize().scale(6.0)).add(0, -0.05, 0)
                            : focusPos.add(0, -0.05, 0);
                }
                return new AimAndMoveOverride(blinkGround, dist <= 6.2 ? focusVel : Vec3.ZERO, 8.0, false, null);
            }
            if (hero == CharacterType.LUOXIA && canCastSlot(obs, seat, 1, now) && dist <= 7.2) {
                return new AimAndMoveOverride(
                        focusPos.add(0, 1.0, 0), focusVel, 2.5, true,
                        new AiMotionController.MoveInput(-1.0f, 0.0f, false, false, false));
            }
            double projSpeed = switch (hero) {
                case TIANXING -> 3.0;
                case LUOXIA -> 2.6;
                case HANZE -> 1.75;
                case CHIXIAO, QINGLUO -> 1.35;
                case FENJUE -> 1.8;
                default -> 1.6;
            };
            return new AimAndMoveOverride(focusPos.add(0, 1.0, 0), focusVel, projSpeed, true, null);
        }

        // 4. PVE targeting override (enemy crystal/tower -> LOWEST-HP enemy minion -> live camp/crab)!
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
        // 1. Dynamic progression (skill upgrades, Rank-4 attribute rush, supplies) + clean non-spam supply usage.
        progression.tickProgression(player, seat, obs, actions, now);
        progression.tickSupplies(player, obs, actions, now);

        // 2. Team signals & disciplined recall.
        if (signals != null) {
            var sigResp = signals.evaluateIncomingSignals(obs, seat, now);
            if (sigResp.replyKind() != null) {
                signals.maybeReplyToSignal(player, seat, obs, sigResp, now, actions);
            }
            if (seat.difficulty() != AiDifficulty.EASY && macro != null && hasHumanTeammate(seat)) {
                var plan = macro.lastPlan();
                if (plan.directive() == AiMacroPlanner.Directive.DEFEND_BASE) {
                    signals.tryEmitSignal(player, seat, obs, TeamSignalKind.HELP, plan.goal(), now, actions);
                } else if (plan.directive() == AiMacroPlanner.Directive.CONTEST_CRAB
                        || plan.directive() == AiMacroPlanner.Directive.PUSH_CRYSTAL) {
                    signals.tryEmitSignal(player, seat, obs, TeamSignalKind.OBJECTIVE, plan.goal(), now, actions);
                }
            }
        }
        long recallCooldown = (macro != null && macro.lastPlan().directive() == AiMacroPlanner.Directive.DEFEND_BASE)
                ? 40L : 140L;
        if (macro != null && now - lastRecallAttemptTick >= recallCooldown
                && AiMacroPlanner.shouldRecallNow(obs, macro.lastPlan())
                && !RecallSystem.isChanneling(player)) {
            lastRecallAttemptTick = now;
            actions.requestRecall(player);
            return;
        }

        AiDifficulty diff = seat == null || seat.difficulty() == null ? AiDifficulty.NORMAL : seat.difficulty();
        AiReactionBuffer.TrackedEnemy focus = micro == null ? null : memory.trackedEnemy(micro.focusEnemyId());
        boolean hasVisibleFocus = focus != null && focus.isCurrentlyVisible();
        AiObservation.EnemyIntelView focusIntel = focus == null ? null : obs.intelFor(focus.id);
        Vec3 focusPos = (diff == AiDifficulty.HARD && focusIntel != null && focusIntel.alive())
                ? focusIntel.pos()
                : (hasVisibleFocus ? focus.lastKnownPos : null);

        // 3. Confirm pending ground placement once look vector aligns with predicted feet!
        PlayerData selfData = PlayerDataProvider.get(player);
        if (selfData != null && selfData.getPlacementType() != 0) {
            Vec3 expectedGround = null;
            if (hero == CharacterType.QINGLUO) {
                AiObservation.AllyHeroView ally = findMostEndangeredAlly(obs, player.position(), 14.0, 0.90f);
                expectedGround = ally != null ? ally.pos() : player.position();
            } else if (focusPos != null) {
                expectedGround = focusPos;
            } else {
                Vec3 pve = findBestPveAimPoint(player, obs);
                if (pve != null) expectedGround = new Vec3(pve.x, player.position().y, pve.z);
            }
            double maxPlaceRange = placementMaxRange(hero, selfData.getPlacementType());
            if (expectedGround == null || player.position().distanceTo(expectedGround) > maxPlaceRange + 2.0
                    || (hero == CharacterType.HANZE && !hasClearLos(player, expectedGround))) {
                actions.cancelPlacement(player);
                placementBackoffUntilTick = now + 10L;
            } else {
                double clampRange = Math.max(8.5, maxPlaceRange - 0.5);
                Vec3 fromSelf = expectedGround.subtract(player.position());
                double horizDist = Math.hypot(fromSelf.x, fromSelf.z);
                Vec3 clamped = horizDist > clampRange
                        ? new Vec3(player.position().x + fromSelf.x * (clampRange / horizDist),
                                expectedGround.y,
                                player.position().z + fromSelf.z * (clampRange / horizDist))
                        : expectedGround;
                if (isAimAligned(player, clamped.add(0, -0.05, 0), 26.0)) {
                    var res = actions.confirmPlacement(player);
                    if (!res.accepted() && "point".equals(res.reason())) {
                        actions.cancelPlacement(player);
                        placementBackoffUntilTick = now + 12L;
                    }
                }
            }
            return;
        }

        // 4. During RETREAT: cancel bow draw, fire escape dashes/blinks/peel tools cleanly!
        // If safely holding under own tower (not recovering to fountain) with no close diver, clear minions!
        if (micro != null && micro.stance() == AiMicroEngine.Stance.RETREAT) {
            if (hero == CharacterType.LUOXIA && LuoxiaBow.drawing(player)) {
                actions.luoxiaBowInput(player, LuoxiaBow.CANCEL, 0);
                luoxiaDrawStartedTick = -1L;
            }
            double pursuerDist = focusPos == null ? Double.POSITIVE_INFINITY : player.position().distanceTo(focusPos);
            if (focusPos != null && pursuerDist <= 10.0) {
                tickRetreatDefensives(player, seat, obs, focusPos, pursuerDist, actions, now);
                return;
            }
            if ((macro == null || !macro.isRecoveringToFountain()) && pursuerDist > 7.5 && isNearOwnStructure(obs)) {
                tickObjectiveOrMinionAttack(player, seat, obs, actions, now);
            }
            return;
        }

        // 5. PVE farming / Rift Crab melting / Tower & Crystal pushing when no enemy hero is in combat range!
        if (focusPos == null) {
            if (micro != null && micro.blindCastOpportunity() && focus != null) {
                if (isAimAligned(player, focus.lastKnownPos.add(0, 1.0, 0), alignmentCap(diff))
                        && tryBlindCast(player, seat, obs, actions, now)) {
                    focus.blindCastUsed = true;
                }
                return;
            }
            tickObjectiveOrMinionAttack(player, seat, obs, actions, now);
            if (hero == CharacterType.LUOXIA && LuoxiaBow.drawing(player) && findBestPveAimPoint(player, obs) == null) {
                actions.luoxiaBowInput(player, LuoxiaBow.CANCEL, 0);
                luoxiaDrawStartedTick = -1L;
            }
            return;
        }

        // 6. Hybrid laning CS & wave/structure clearing EVEN when an enemy hero is visible:
        // - Always last-hit dying minions (<=45% HP) or clear active minions when hero is healthy & outside close brawl!
        // - If enemy hero is out of reach or blocked by a wall while minions/tower/camp have clear LOS, farm them!
        double dist = player.position().distanceTo(focusPos);
        boolean hasLos = hasClearLos(player, focusPos);
        float focusHpRatio = focusIntel != null
                ? focusIntel.hpRatio()
                : (focus == null ? 1.0f : focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp));
        if (findPriorityHybridPveAim(player, obs, focusPos, focusHpRatio, dist, hasLos) != null) {
            tickObjectiveOrMinionAttack(player, seat, obs, actions, now);
            return;
        }

        // 7. 3D Projectile Line-of-Sight Gate: NEVER waste arrows, magic bullets, or linear dashes into solid rock/pillars!
        if (!hasLos) {
            if (hero == CharacterType.LUOXIA && LuoxiaBow.drawing(player)) {
                actions.luoxiaBowInput(player, LuoxiaBow.CANCEL, 0);
                luoxiaDrawStartedTick = -1L;
            }
            if (hero == CharacterType.QINGLUO) {
                // Qingluo can still heal/shield/ult endangered allies even while repositioning around a pillar!
                AiObservation.AllyHeroView lowestAlly = findMostEndangeredAlly(obs, player.position(), 16.0, 0.85f);
                if (lowestAlly != null) {
                    if (lowestAlly.hpRatio() < 0.52f && canCastSlot(obs, seat, 3, now)) { cast(player, 3, actions, now); return; }
                    if (canCastSlot(obs, seat, 2, now)) { cast(player, 2, actions, now); return; }
                    if (canCastSlot(obs, seat, 0, now)) { cast(player, 0, actions, now); return; }
                }
            }
            return;
        }

        // 8. Hero-specific high-skill combat!
        boolean allowDive = micro != null && micro.allowTowerDive();
        switch (hero) {
            case CHIXIAO -> tickChixiao(player, seat, obs, focus, focusIntel, focusPos, dist, allowDive, actions, now);
            case FENJUE -> tickFenjue(player, seat, obs, focus, focusIntel, focusPos, dist, allowDive, actions, now);
            case HANZE -> tickHanze(player, seat, obs, focus, focusIntel, focusPos, dist, actions, now);
            case LUOXIA -> tickLuoxia(player, seat, obs, focus, focusIntel, focusPos, dist, actions, now);
            case QINGLUO -> tickQingluo(player, seat, obs, focus, focusIntel, focusPos, dist, actions, now);
            case TIANXING -> tickTianxing(player, seat, obs, focus, focusIntel, focusPos, dist, allowDive, actions, now);
            default -> {
                if (dist <= 3.05) actions.meleeAttackBuffered(player);
            }
        }
    }

    private void tickRetreatDefensives(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs, Vec3 pursuerPos,
            double dist, AiActionGateway actions, long now) {
        if (dist > 10.0) return;
        switch (hero) {
            case CHIXIAO -> {
                if ("g2_chixiao_ma".equals(progression.build().majorId())
                        && canCastSlot(obs, seat, 2, now) && (dist <= 6.5 || isThreatIncomingAtSelf(obs))) {
                    cast(player, 2, actions, now);
                } else if (canCastSlot(obs, seat, 1, now) && dist <= 8.0
                        && isAimAligned(player, obs.arena().ownFountain().add(0, 0.5, 0), 34.0)) {
                    cast(player, 1, actions, now);
                }
            }
            case FENJUE -> {
                if ("g1_fenjue_ub".equals(progression.build().ultimateId()) && canCastSlot(obs, seat, 3, now) && dist <= 7.0) {
                    cast(player, 3, actions, now);
                } else if (canCastSlot(obs, seat, 1, now) && dist <= 8.0
                        && isAimAligned(player, obs.arena().ownFountain().add(0, 0.5, 0), 34.0)) {
                    cast(player, 1, actions, now);
                }
            }
            case TIANXING -> {
                if (canCastSlot(obs, seat, 0, now) && dist <= 8.5) {
                    cast(player, 0, actions, now);
                } else if ("g1_tianxing_ma".equals(progression.build().majorId()) && canCastSlot(obs, seat, 2, now) && dist <= 6.5) {
                    cast(player, 2, actions, now);
                }
            }
            case HANZE -> {
                if (canCastSlot(obs, seat, 1, now) && !IceBarriers.hasWall(player) && dist <= 8.5
                        && isWallPlacementAllySafe(obs, pursuerPos)) {
                    cast(player, 1, actions, now);
                } else if ("g2_hanze_ub".equals(progression.build().ultimateId()) && canCastSlot(obs, seat, 3, now) && dist <= 6.0) {
                    cast(player, 3, actions, now);
                }
            }
            case LUOXIA -> {
                if (canCastSlot(obs, seat, 1, now) && dist <= 8.0) {
                    cast(player, 1, actions, now);
                }
            }
            case QINGLUO -> {
                if (canCastSlot(obs, seat, 0, now) && obs.self().hpRatio() < 0.70f) {
                    cast(player, 0, actions, now);
                } else if (canCastSlot(obs, seat, 1, now) && dist <= 10.0
                        && isAimAligned(player, pursuerPos.add(0, 1.0, 0), 25.0)) {
                    cast(player, 1, actions, now);
                }
            }
            default -> { }
        }
    }

    // ==================== 1. 破军·赤霄 (CHIXIAO) ====================
    private void tickChixiao(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiReactionBuffer.TrackedEnemy focus, AiObservation.EnemyIntelView intel, Vec3 focusPos,
            double dist, boolean allowDive, AiActionGateway actions, long now) {
        int valor = ChixiaoValor.valor(player);
        float targetHpRatio = intel != null ? intel.hpRatio() : focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp);
        boolean enemyHasShield = (intel != null ? intel.shield() : focus.lastKnownShield) > 25f;
        boolean escapeDown = intel != null && !intel.escapeSkillReady();
        Vec3 targetChest = focusPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());

        // Free R-A recast (破军无回再跃) immediately when available AND landing safely!
        if ("g2_chixiao_ua".equals(progression.build().ultimateId())
                && ChixiaoValor.hasUaRecast(player) && dist <= 11.8
                && isDashDestinationSafe(obs, player.position(), focusPos, Math.min(dist, 11.8), allowDive)) {
            cast(player, 3, actions, now);
            return;
        }

        // Reactive E-A (赤霄反锋 Parry): pop immediately when an enemy is winding up/bow-drawing at us or projectile incoming!
        boolean buildParry = "g2_chixiao_ma".equals(progression.build().majorId());
        if (buildParry && canCastSlot(obs, seat, 2, now)) {
            boolean reactiveTrigger = isThreatIncomingAtSelf(obs)
                    || (intel != null && intel.facingSelf() && (intel.drawingBow() || intel.casting()) && dist <= 16.0);
            if (reactiveTrigger || (dist <= 6.5 && (obs.self().hpRatio() < 0.85f || obs.visibleEnemies().size() >= 2))) {
                cast(player, 2, actions, now);
                return;
            }
        }

        // W (追魂踏, 7.5b dash): close gap aggressively from up to 12.5b ONLY if landing is territory/tower-safe!
        if (!obs.self().rooted() && canCastSlot(obs, seat, 1, now) && dist >= 3.2 && dist <= (escapeDown ? 13.0 : 11.5)
                && isDashDestinationSafe(obs, player.position(), focusPos, 7.5, allowDive)
                && isAimAligned(player, targetChest, 22.0)) {
            cast(player, 1, actions, now);
            return;
        }

        // E-B (裂阵刀罡, 15b ranged wave): poke & burst up to 14.8b once aligned!
        if (!buildParry && canCastSlot(obs, seat, 2, now) && dist <= 14.8
                && (valor >= 30 || dist >= 5.0 || targetHpRatio < 0.65f || enemyHasShield || escapeDown)
                && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 2, actions, now);
            return;
        }

        // R: Build A (破军无回, 12b ground leap execute) / Build B (横刀镇岳, 6b brawl ult)!
        if (canCastSlot(obs, seat, 3, now)) {
            boolean buildReaper = "g2_chixiao_ua".equals(progression.build().ultimateId());
            if (buildReaper) {
                if (dist <= 11.8
                        && isDashDestinationSafe(obs, player.position(), focusPos, Math.min(dist, 11.8), allowDive)
                        && (targetHpRatio <= 0.54f || focus.crowdControlled || (escapeDown && targetHpRatio <= 0.68f))) {
                    cast(player, 3, actions, now);
                    return;
                }
            } else if (dist <= 6.2 && (valor >= 35 || obs.visibleEnemies().size() >= 2 || enemyHasShield || targetHpRatio < 0.65f)) {
                cast(player, 3, actions, now);
                return;
            }
        }

        // Q (断岳斩, 6.0b 100° cone): cast reliably in melee/mid range!
        if (canCastSlot(obs, seat, 0, now) && dist <= 5.9 && isAimAligned(player, targetChest, 38.0)) {
            cast(player, 0, actions, now);
            return;
        }

        if (dist <= 2.95 && isAimAligned(player, targetChest, 36.0)) {
            tryMeleeBasic(player, actions, dist);
        }
    }

    // ==================== 2. 火部·焚诀 (FENJUE) ====================
    private void tickFenjue(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiReactionBuffer.TrackedEnemy focus, AiObservation.EnemyIntelView intel, Vec3 focusPos,
            double dist, boolean allowDive, AiActionGateway actions, long now) {
        int heat = FurnaceHeat.heat(player);
        boolean overheated = FurnaceHeat.isOverheated(player);
        boolean ultReady = obs.self().skillReady(3);
        boolean buildArmor = "g1_fenjue_ub".equals(progression.build().ultimateId());
        boolean escapeDown = intel != null && !intel.escapeSkillReady();
        float targetHpRatio = intel != null ? intel.hpRatio() : focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp);
        Vec3 targetChest = focusPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());

        // Overheat guard: dump into ult if ready, otherwise weave autos while cooling down!
        if (overheated || (heat >= 85 && !ultReady)) {
            if (ultReady && dist <= (buildArmor ? 9.0 : 13.8)
                    && (buildArmor || isDashDestinationSafe(obs, player.position(), focusPos, Math.min(dist, 13.8), allowDive))) {
                cast(player, 3, actions, now);
                return;
            }
            if (dist <= 3.45 && isAimAligned(player, targetChest, 40.0)) tryMeleeBasic(player, actions, dist);
            return;
        }

        // W (炎步, 8.0b dash + fire trail): aggressively close gap ONLY if landing is territory/tower-safe!
        if (!obs.self().rooted() && canCastSlot(obs, seat, 1, now) && dist >= 2.8 && dist <= (escapeDown ? 13.5 : 11.8) && heat < 82
                && isDashDestinationSafe(obs, player.position(), focusPos, 8.0, allowDive)
                && isAimAligned(player, targetChest, 22.0)) {
            cast(player, 1, actions, now);
            return;
        }

        // E: Build A (熔岩牢笼, 12b ground trap — lethal punish on escape-down/CC/bow-draw!) / Build B (焚诀爆发, 6.2b AoE)!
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

        // R: Build A (焚天火海, 14b ground leap/AoE) / Build B (赤焰战甲 shield + heat lock)!
        if (canCastSlot(obs, seat, 3, now)) {
            if (buildArmor && dist <= 9.0 && (obs.self().hpRatio() < 0.78f || heat >= 60)) {
                cast(player, 3, actions, now);
                return;
            }
            if (!buildArmor && dist <= 13.8
                    && isDashDestinationSafe(obs, player.position(), focusPos, Math.min(dist, 13.8), allowDive)
                    && (focus.crowdControlled || escapeDown || obs.visibleEnemies().size() >= 2
                        || targetHpRatio < 0.78f || heat >= 65)) {
                cast(player, 3, actions, now);
                return;
            }
        }

        // Q (烈焰斩, 10.0b wave + melee sweep): poke & burst up to 9.8b once aligned!
        if (canCastSlot(obs, seat, 0, now) && dist <= 9.8 && heat < 85
                && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 0, actions, now);
            return;
        }

        if (dist <= 2.95 && isAimAligned(player, targetChest, 36.0)) {
            tryMeleeBasic(player, actions, dist);
        }
    }

    // ==================== 3. 霜部·寒泽 (HANZE) ====================
    private void tickHanze(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiReactionBuffer.TrackedEnemy focus, AiObservation.EnemyIntelView intel, Vec3 focusPos,
            double dist, AiActionGateway actions, long now) {
        ServerPlayer targetEntity = AiMatchRuntime.resolveHero(player.level().getServer(), focus.id);
        int frostStacks = targetEntity == null ? 0 : FrostShatter.stacks(player, targetEntity);
        boolean enemyFrozenOrBrittle = frostStacks >= 3 || focus.crowdControlled;
        boolean escapeDown = intel != null && !intel.escapeSkillReady();
        Vec3 targetChest = focusPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());

        // R-A (千里冰封) recast shatter immediately when available!
        PlayerData selfData = PlayerDataProvider.get(player);
        if (selfData != null && selfData.getBuff(FrozenExpanseSkill.RECAST_BUFF) > 0
                && (enemyFrozenOrBrittle || dist <= 14.0)) {
            if (cast(player, 3, actions, now)) return;
        }

        boolean buildLance = "g2_hanze_mb".equals(progression.build().majorId());
        double eRange = buildLance ? 17.5 : 13.2;
        boolean placementReady = now >= placementBackoffUntilTick;

        // Instant shatter burst on frozen / 3-stack / CC'd target!
        if (enemyFrozenOrBrittle && dist <= eRange) {
            if (canCastSlot(obs, seat, 2, now)
                    && (buildLance ? isAimAligned(player, targetChest, alignDeg) : placementReady)) {
                cast(player, 2, actions, now);
                return;
            }
            if (placementReady && canCastSlot(obs, seat, 3, now) && dist <= 13.2) {
                cast(player, 3, actions, now);
                return;
            }
        }

        // Self-shatter own ice wall with E-B (裂冰长棱) shotgun when enemy is near wall!
        if (buildLance && IceBarriers.hasWall(player) && canCastSlot(obs, seat, 2, now)) {
            for (var b : IceBarriers.activeBarriers(player)) {
                if (b.center.distanceToSqr(focusPos) <= 36.0) {
                    cast(player, 2, actions, now);
                    return;
                }
            }
        }

        // W (玄霜冰墙, 12b): peel diving melees OR cut off fleeing escape-down targets (ally-safe)!
        if (placementReady && canCastSlot(obs, seat, 1, now) && !IceBarriers.hasWall(player) && dist >= 3.0 && dist <= 11.4
                && (dist <= 7.0 || escapeDown || focus.crowdControlled)
                && isWallPlacementAllySafe(obs, focusPos)) {
            cast(player, 1, actions, now);
            return;
        }

        // E (裂冰长棱 18b / 绝对零度 14b): cast actively at >= 2 stacks or escape-down/close!
        if (canCastSlot(obs, seat, 2, now) && dist <= eRange && (frostStacks >= 2 || escapeDown || dist <= 12.5)) {
            if (buildLance ? isAimAligned(player, targetChest, alignDeg) : placementReady) {
                cast(player, 2, actions, now);
                return;
            }
        }

        // R: 千里冰封 (14b) / 凛冬壁垒 (ally shield when dived)!
        boolean buildBastion = "g2_hanze_ub".equals(progression.build().ultimateId());
        if (canCastSlot(obs, seat, 3, now)) {
            if (buildBastion && (obs.self().hpRatio() < 0.78f || dist <= 6.5 || isThreatIncomingAtSelf(obs))) {
                cast(player, 3, actions, now);
                return;
            }
            if (!buildBastion && placementReady && dist <= 13.2
                    && (obs.visibleEnemies().size() >= 2 || frostStacks >= 2 || escapeDown)) {
                cast(player, 3, actions, now);
                return;
            }
        }

        // Q (冰锥术, 15b 3-shot volley)
        if (canCastSlot(obs, seat, 0, now) && dist <= 14.8 && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 0, actions, now);
            return;
        }

        if (dist <= 14.8 && isAimAligned(player, targetChest, alignDeg + 5.0)) {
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
            AiReactionBuffer.TrackedEnemy focus, AiObservation.EnemyIntelView intel, Vec3 focusPos,
            double dist, AiActionGateway actions, long now) {
        // LuoxiaSkill.canRelease strictly rejects any skill/bow input while FeatherBurst/ThousandFeathers volley runs!
        if (LuoxiaBow.sequence(player) || obs.self().stunned()) {
            return;
        }
        Vec3 targetChest = focusPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());
        float targetHpRatio = intel != null ? intel.hpRatio() : focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp);

        // Instant sweet-spot shot right after W (斜照撤步), with human-like snap-aim cadence!
        AiDifficulty diff = seat == null || seat.difficulty() == null ? AiDifficulty.NORMAL : seat.difficulty();
        if (LuoxiaBow.hasInstantSweetSpot(player) && dist <= 22.0 && isAimAligned(player, targetChest, alignDeg + 6.0)) {
            int snapDelay = switch (diff) {
                case HARD -> 3;
                case NORMAL -> 5;
                case EASY -> 7;
            };
            if (!LuoxiaBow.drawing(player)) {
                if (now >= luoxiaNextDrawTick && actions.luoxiaBowInput(player, LuoxiaBow.PRESS, 0).accepted()) {
                    luoxiaDrawStartedTick = now;
                    luoxiaSweetEnteredTick = now;
                }
            } else if (now - luoxiaDrawStartedTick >= snapDelay) {
                actions.luoxiaBowInput(player, LuoxiaBow.RELEASE, 0);
                finishLuoxiaShot(diff, now);
            }
            return;
        }

        // Kite-away W (斜照撤步): dash away immediately when melee closes <= 7.2b (skip while rooted)!
        if (!obs.self().rooted() && canCastSlot(obs, seat, 1, now) && dist <= 7.2) {
            if (LuoxiaBow.drawing(player)) {
                actions.luoxiaBowInput(player, LuoxiaBow.CANCEL, 0);
                resetLuoxiaDraw();
            }
            cast(player, 1, actions, now);
            return;
        }

        // Q (雁过霞痕): mark target before dumping E/R!
        if (canCastSlot(obs, seat, 0, now) && dist <= 19.0 && !LuoxiaBow.drawing(player)
                && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 0, actions, now);
            return;
        }

        // E (飞羽连弦 / 一点残阳)
        boolean buildLastSun = "luoxia_last_sun".equals(progression.build().majorId());
        if (canCastSlot(obs, seat, 2, now) && dist <= (buildLastSun ? 24.0 : 18.0) && !LuoxiaBow.drawing(player)
                && isAimAligned(player, targetChest, alignDeg)) {
            if (!buildLastSun || targetHpRatio < 0.78f || !obs.self().skillReady(0)) {
                cast(player, 2, actions, now);
                return;
            }
        }

        // R (千羽照野 / 霞沉一线): punish < 68% HP, CC'd, or grouped targets!
        if (canCastSlot(obs, seat, 3, now) && dist <= 22.0 && !LuoxiaBow.drawing(player)
                && isAimAligned(player, targetChest, alignDeg)
                && (targetHpRatio < 0.68f || focus.crowdControlled || obs.visibleEnemies().size() >= 2)) {
            cast(player, 3, actions, now);
            return;
        }

        // Human-paced bow cycling with realistic re-nock cooldown & sweet-spot reaction timing!
        if (dist <= 22.0) {
            stepLuoxiaBowCycle(player, diff, targetChest, alignDeg + 6.0, actions, now);
        } else if (LuoxiaBow.drawing(player)) {
            actions.luoxiaBowInput(player, LuoxiaBow.CANCEL, 0);
            resetLuoxiaDraw();
        }
    }

    // ==================== 5. 丹心·青萝 (QINGLUO) ====================
    private void tickQingluo(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiReactionBuffer.TrackedEnemy focus, AiObservation.EnemyIntelView intel, Vec3 focusPos,
            double dist, AiActionGateway actions, long now) {
        Vec3 targetChest = focusPos.add(0, 1.0, 0);
        double alignDeg = alignmentCap(seat.difficulty());
        AiObservation.AllyHeroView lowestAlly = findMostEndangeredAlly(obs, player.position(), 16.0, 0.88f);

        // Detonate SpringGrove recast cleanly!
        if (SpiritBuds.canDetonateGrove(player) && (lowestAlly != null || dist <= 14.0)) {
            if (cast(player, 3, actions, now)) return;
        }

        // Clutch lifesaving Ult (<52% ally HP or <42% self HP when isolated — NEVER when team is full HP!).
        boolean emergencyAlly = lowestAlly != null && lowestAlly.hpRatio() < 0.52f;
        boolean emergencySelf = obs.self().hpRatio() < 0.42f && lowestAlly == null;
        if (canCastSlot(obs, seat, 3, now) && (emergencyAlly || emergencySelf)) {
            cast(player, 3, actions, now);
            return;
        }

        // W (缚生藤, 15b root): peel diver OR root focus/escape-down/bow-drawing enemy to start team CC-chain!
        boolean highValueRoot = dist <= 10.5 || emergencyAlly
                || (intel != null && (!intel.escapeSkillReady() || intel.drawingBow() || intel.casting()))
                || focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) < 0.78f;
        if (canCastSlot(obs, seat, 1, now) && dist <= 14.8 && highValueRoot
                && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 1, actions, now);
            return;
        }

        // E (护心丹阵 / 千丝渡厄): proactive shield/buds/tether in fights!
        if (canCastSlot(obs, seat, 2, now) && (lowestAlly != null || obs.self().hpRatio() < 0.80f)) {
            cast(player, 2, actions, now);
            return;
        }

        // Q (青藤玉露): sustain injured allies & mature buds!
        if (canCastSlot(obs, seat, 0, now) && (lowestAlly != null || obs.self().hpRatio() < 0.82f)) {
            cast(player, 0, actions, now);
            return;
        }

        if (dist <= 14.8 && isAimAligned(player, targetChest, alignDeg + 5.0)) {
            tryMagicBasic(player, actions);
        }
    }

    // ==================== 6. 雷部·天刑 (TIANXING) ====================
    private void tickTianxing(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs,
            AiReactionBuffer.TrackedEnemy focus, AiObservation.EnemyIntelView intel, Vec3 focusPos,
            double dist, boolean allowDive, AiActionGateway actions, long now) {
        Vec3 targetChest = focusPos.add(0, 1.0, 0);
        Vec3 targetFeet = focusPos.add(0, -0.05, 0);
        double alignDeg = alignmentCap(seat.difficulty());
        boolean blindSuicideDive = isBlindSuicideDive(obs, player.position(), focus);
        int wedgesNear = ThunderCircuit.wedgesInRange(player, focusPos, 10.0, false).size();
        boolean buildSlash = "g1_tianxing_mb".equals(progression.build().majorId());
        boolean buildNineThunder = "g1_tianxing_ua".equals(progression.build().ultimateId());
        boolean escapeDown = intel != null && !intel.escapeSkillReady();
        float targetHpRatio = intel != null ? intel.hpRatio() : focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp);

        // E-B (斩雷, 20b ultra-fast blade that roots & plants wedge behind hero!): fire first to set up W chain!
        if (buildSlash && canCastSlot(obs, seat, 2, now) && dist <= 19.5
                && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 2, actions, now);
            return;
        }

        // W (雷电劫, 18b fast lightning arc): poke/slow & detonate Thunder Wedges for Paralysis stun + Q refund!
        if (canCastSlot(obs, seat, 1, now) && dist <= 17.8 && isAimAligned(player, targetChest, alignDeg)) {
            cast(player, 1, actions, now);
            return;
        }

        // Q (闪雷, 6.5b blink + wedge): blink ONLY if landing is territory/tower-safe!
        if (!obs.self().rooted() && !blindSuicideDive && canCastSlot(obs, seat, 0, now) && dist >= 2.6 && dist <= 13.5
                && isDashDestinationSafe(obs, player.position(), focusPos, Math.min(dist, 6.2), allowDive)) {
            Vec3 aimPoint;
            if (dist <= 6.2) {
                aimPoint = targetFeet;
            } else {
                Vec3 dir = focusPos.subtract(player.position()).multiply(1, 0, 1);
                aimPoint = dir.lengthSqr() > 1.0E-4
                        ? player.position().add(dir.normalize().scale(6.0)).add(0, -0.05, 0)
                        : targetFeet;
            }
            if (isAimAligned(player, aimPoint, 24.0)) {
                cast(player, 0, actions, now);
                return;
            }
        }

        // E-A (天雷护体, 4.5b pulse + 9b wedge link shield): activate in melee, near wedge, or under threat!
        if (!buildSlash && canCastSlot(obs, seat, 2, now)
                && (dist <= 5.5 || (wedgesNear > 0 && dist <= 9.0) || isThreatIncomingAtSelf(obs))) {
            cast(player, 2, actions, now);
            return;
        }

        // R: NineThunder (R-A, 14b ground AoE) / ThunderJudgment (R-B, 8b cone + 16b wedge detonate)!
        if (canCastSlot(obs, seat, 3, now)) {
            if (buildNineThunder && dist <= 13.8
                    && (focus.crowdControlled || wedgesNear > 0 || escapeDown || obs.visibleEnemies().size() >= 2
                        || targetHpRatio < 0.78f)) {
                cast(player, 3, actions, now);
                return;
            }
            if (!buildNineThunder && (dist <= 7.8 || (wedgesNear > 0 && dist <= 15.5))
                    && isAimAligned(player, targetChest, 45.0)
                    && (focus.crowdControlled || wedgesNear > 0 || escapeDown || targetHpRatio < 0.78f)) {
                cast(player, 3, actions, now);
                return;
            }
        }

        if (dist <= 2.95 && isAimAligned(player, targetChest, 36.0)) {
            tryMeleeBasic(player, actions, dist);
        }
    }

    private static boolean isThreatIncomingAtSelf(AiObservation obs) {
        if (obs == null || obs.visibleHazards().isEmpty()) return false;
        Vec3 selfPos = obs.self().pos();
        for (var h : obs.visibleHazards()) {
            Vec3 dir = h.approxDirection().multiply(1, 0, 1);
            if (dir.lengthSqr() < 1.0E-4) continue;
            dir = dir.normalize();
            Vec3 toSelf = selfPos.subtract(h.center()).multiply(1, 0, 1);
            double along = toSelf.dot(dir);
            if (along < 0.2 || along > 9.0) continue;
            double miss = toSelf.subtract(dir.scale(along)).length();
            if (miss <= h.radius() + 1.0) return true;
        }
        return false;
    }

    private static boolean isBlindSuicideDive(AiObservation obs, Vec3 selfPos, AiReactionBuffer.TrackedEnemy focus) {
        return obs.visibleEnemies().size() >= 3
                && focus.lastKnownHp / Math.max(1f, focus.lastKnownMaxHp) > 0.70f
                && !focus.crowdControlled
                && obs.allies().stream().noneMatch(a -> a.alive() && a.pos().distanceToSqr(selfPos) <= 225.0);
    }

    /**
     * Prevents gap-closing dashes/leaps/blinks from launching an AI into enemy fountain, behind alive
     * enemy front towers, or into an unescorted enemy defense structure when diving is not authorized!
     */
    private static boolean isDashDestinationSafe(
            AiObservation obs, Vec3 selfPos, Vec3 targetPos, double dashDist, boolean allowDive) {
        if (obs == null || selfPos == null || targetPos == null) return false;
        Vec3 delta = targetPos.subtract(selfPos).multiply(1, 0, 1);
        double d = delta.length();
        Vec3 land = d > 1.0E-4
                ? selfPos.add(delta.scale(Math.min(dashDist, d) / d))
                : targetPos;
        Vec3 mid = selfPos.lerp(land, 0.5);
        if (AiTerritorySafety.isInEnemyFountainZone(obs, land, 1.0)
                || AiTerritorySafety.isInEnemyFountainZone(obs, mid, 0.5)) {
            return false;
        }
        if (AiTerritorySafety.isBehindFrontEnemyTower(obs, land, AiTerritorySafety.BEHIND_FRONT_TOWER_STRICT_MARGIN)
                || AiTerritorySafety.isBehindFrontEnemyTower(obs, mid, AiTerritorySafety.BEHIND_FRONT_TOWER_MARGIN)) {
            return false;
        }
        if (!allowDive && (AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, land, 0.5)
                || AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, mid, 0.5))) {
            return false;
        }
        return true;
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

    /**
     * Hybrid laning target resolver: determines when an AI should prioritize a PVE target (last-hit
     * dying minion, actively clear lane wave, hit tower/crystal, finish camp) EVEN while an enemy hero
     * is visible. Prevents tunnel-visioning on distant/kiting/wall-blocked heroes while waves die uncollected!
     */
    private Vec3 findPriorityHybridPveAim(
            AiHeroPlayer player, AiObservation obs, Vec3 focusPos, float focusHpRatio, double focusDist, boolean focusHasLos) {
        if (obs == null || focusPos == null) return null;
        // Never interrupt an imminent kill-confirm (<28% HP with LOS) or close-range melee brawl (<4.5b)!
        if (focusHasLos && focusHpRatio <= 0.28f && focusDist <= 18.0) return null;
        if (focusHasLos && focusDist <= 4.5) return null;

        boolean ranged = obs.self().role().isRanged();
        double attackRange = ranged ? 14.8 : 3.2;
        double effectiveHeroRange = switch (hero) {
            case LUOXIA -> 21.0;
            case HANZE, QINGLUO -> 15.5;
            case TIANXING -> obs.self().skillReady(1) || obs.self().skillReady(2) ? 16.0 : 10.5;
            case CHIXIAO, FENJUE -> obs.self().skillReady(1) ? 11.5 : 8.5;
            default -> 9.0;
        };

        // Priority A: Secure dying / low-HP enemy minion (<=45% HP or <=140 HP) right inside our attack range!
        AiObservation.ObjectiveView lastHit = null;
        float lowestHp = Float.POSITIVE_INFINITY;
        AiObservation.ObjectiveView anyWaveMinion = null;
        float lowestAnyHp = Float.POSITIVE_INFINITY;
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction() || !obj.isMinion()) continue;
            if (obj.pos().distanceTo(player.position()) > attackRange) continue;
            if (ranged && !hasClearLos(player, obj.pos())) continue;
            if (AiMacroPlanner.shouldYieldMinionLastHit(obs, obj)) continue;
            if ((obj.hpRatio() <= 0.45f || obj.health() <= 140f) && obj.health() < lowestHp) {
                lowestHp = obj.health();
                lastHit = obj;
            }
            if (obj.health() < lowestAnyHp) {
                lowestAnyHp = obj.health();
                anyWaveMinion = obj;
            }
        }
        if (lastHit != null) return lastHit.pos().add(0, 0.8, 0);

        // Priority B: Active lane-wave clearing when focus hero is healthy (>38% HP) and outside active trade range!
        // Last-hits (Priority A) always happen; healthy minion clearing pauses when enemy steps into close trade range.
        double closeBrawlCut = ranged ? 14.5 : 5.5;
        if (anyWaveMinion != null && (!focusHasLos || (focusHpRatio > 0.38f && focusDist > closeBrawlCut))) {
            return anyWaveMinion.pos().add(0, 0.8, 0);
        }

        // Priority C: Focus hero is out of reach or blocked by a wall -> farm wave/tower/camp with clear LOS!
        if (!focusHasLos || focusDist > effectiveHeroRange) {
            return findBestPveAimPoint(player, obs);
        }

        // Priority D: When explicitly pushing crystal/tower with allied wave and enemy hero is > 10b away, melt structure!
        if (macro != null && (macro.lastPlan().directive() == AiMacroPlanner.Directive.PUSH_CRYSTAL
                || macro.lastPlan().directive() == AiMacroPlanner.Directive.PUSH_TOWER)
                && focusDist > 10.0) {
            for (var obj : obs.objectives()) {
                if (obj.faction() != obs.self().faction() && (obj.isCrystal() || obj.isTower())
                        && obj.pos().distanceTo(player.position()) <= attackRange + 2.0
                        && (!ranged || hasClearLos(player, obj.pos()))) {
                    return obj.pos().add(0, 1.2, 0);
                }
            }
        }
        return null;
    }

    /** Selects best PVE target with clear LOS: attackable crystal/tower -> LOWEST-HP minion -> live camp/crab. */
    private Vec3 findBestPveAimPoint(AiHeroPlayer player, AiObservation obs) {
        boolean ranged = obs.self().role().isRanged();
        double range = ranged ? 15.0 : 3.6;
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction()) continue;
            if ((obj.isCrystal() || obj.isTower()) && obj.pos().distanceTo(player.position()) <= range + 2.0
                    && (!ranged || hasClearLos(player, obj.pos()))) {
                return obj.pos().add(0, 1.2, 0);
            }
        }
        // True last-hitting: pick the LOWEST-HP enemy minion in attack range!
        AiObservation.ObjectiveView lowestMinion = null;
        float lowestHp = Float.POSITIVE_INFINITY;
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction() || !obj.isMinion()) continue;
            if (obj.pos().distanceTo(player.position()) <= range) {
                if (ranged && !hasClearLos(player, obj.pos())) continue;
                if (AiMacroPlanner.shouldYieldMinionLastHit(obs, obj)) continue;
                if (obj.health() < lowestHp) {
                    lowestHp = obj.health();
                    lowestMinion = obj;
                }
            }
        }
        if (lowestMinion != null) return lowestMinion.pos().add(0, 0.8, 0);

        AiObservation.CampView nearestCamp = null;
        double bestCampD2 = (range + 2.0) * (range + 2.0);
        for (var camp : obs.camps()) {
            if (!camp.alive()) continue;
            double d2 = camp.pos().distanceToSqr(player.position());
            if (d2 <= bestCampD2 && (!ranged || hasClearLos(player, camp.pos()))) {
                bestCampD2 = d2;
                nearestCamp = camp;
            }
        }
        return nearestCamp == null ? null : nearestCamp.pos().add(0, 0.9, 0);
    }

    private void tickObjectiveOrMinionAttack(
            AiHeroPlayer player, MatchSeat seat, AiObservation obs, AiActionGateway actions, long now) {
        boolean ranged = obs.self().role().isRanged();
        double attackRange = ranged ? 14.5 : 2.95;
        boolean spareMana = obs.self().maxMana() <= 1f || obs.self().manaRatio() >= 0.35f;

        AiDifficulty diff = seat == null || seat.difficulty() == null ? AiDifficulty.NORMAL : seat.difficulty();

        // 1. Melt attackable enemy crystal / tower relentlessly!
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction()) continue;
            if ((obj.isCrystal() || obj.isTower())
                    && obj.pos().distanceTo(player.position()) <= (ranged ? 16.0 : 3.6)
                    && (!ranged || hasClearLos(player, obj.pos()))) {
                attackBasicOrBow(player, diff, obj.pos().add(0, 1.0, 0), actions, now);
                return;
            }
        }

        // 2. Last-hit lowest-HP enemy minion (and weave Q wave-clear when >=2 minions clustered)!
        AiObservation.ObjectiveView lowestMinion = null;
        float lowestHp = Float.POSITIVE_INFINITY;
        int minionsInRange = 0;
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction() || !obj.isMinion()) continue;
            double d = obj.pos().distanceTo(player.position());
            if (d <= (ranged ? 15.0 : 5.8)) {
                if (ranged && !hasClearLos(player, obj.pos())) continue;
                minionsInRange++;
                if (AiMacroPlanner.shouldYieldMinionLastHit(obs, obj)) continue;
                if (obj.health() < lowestHp) {
                    lowestHp = obj.health();
                    lowestMinion = obj;
                }
            }
        }
        if (lowestMinion != null) {
            double d = lowestMinion.pos().distanceTo(player.position());
            boolean useWaveClear = spareMana && hero != CharacterType.QINGLUO && hero != CharacterType.TIANXING
                    && (minionsInRange >= 2 || lowestMinion.hpRatio() > 0.40f);
            if (useWaveClear && canCastSlot(obs, seat, 0, now)
                    && d <= (ranged ? 13.0 : 5.5)
                    && isAimAligned(player, lowestMinion.pos().add(0, 0.8, 0), 26.0)) {
                cast(player, 0, actions, now);
                return;
            }
            if (d <= attackRange && isAimAligned(player, lowestMinion.pos().add(0, 0.8, 0), 36.0)) {
                attackBasicOrBow(player, diff, lowestMinion.pos().add(0, 0.8, 0), actions, now);
            }
            return;
        }

        // 3. Melt neutral camps & Rift Crab rapidly (weave Q + W + E on Crab/heavy monsters!).
        AiObservation.CampView nearestCamp = null;
        double bestDist = ranged ? 15.5 : 5.5;
        for (var camp : obs.camps()) {
            if (!camp.alive()) continue;
            double d = camp.pos().distanceTo(player.position());
            if (d <= bestDist && (!ranged || hasClearLos(player, camp.pos()))) {
                bestDist = d;
                nearestCamp = camp;
            }
        }
        if (nearestCamp != null) {
            boolean burstCamp = nearestCamp.riftCrab() || nearestCamp.maxHealth() >= 900f;
            Vec3 campAim = nearestCamp.pos().add(0, 0.9, 0);
            if (spareMana && hero != CharacterType.QINGLUO) {
                if (canCastSlot(obs, seat, 0, now)
                        && bestDist <= (ranged ? 13.0 : 5.5)
                        && isAimAligned(player, campAim, 28.0)) {
                    cast(player, 0, actions, now);
                    return;
                }
                if (burstCamp && hero != CharacterType.HANZE && hero != CharacterType.LUOXIA
                        && canCastSlot(obs, seat, 1, now)
                        && bestDist <= (ranged ? 13.0 : 6.5)
                        && isAimAligned(player, campAim, 28.0)) {
                    cast(player, 1, actions, now);
                    return;
                }
                if (nearestCamp.riftCrab() && canCastSlot(obs, seat, 2, now)
                        && !(hero == CharacterType.HANZE && "g2_hanze_ma".equals(progression.build().majorId()))
                        && bestDist <= (ranged ? 13.0 : 5.8)
                        && isAimAligned(player, campAim, 30.0)) {
                    cast(player, 2, actions, now);
                    return;
                }
            }
            // Rift Crab is 5.87b wide (~2.9b shell radius), so melee hits cleanly from ~4.8b center distance!
            double campMeleeReach = nearestCamp.riftCrab() ? 4.8 : (burstCamp ? 3.6 : 3.1);
            if (bestDist <= (ranged ? 14.5 : campMeleeReach) && isAimAligned(player, campAim, 38.0)) {
                attackBasicOrBow(player, diff, campAim, actions, now);
            }
        }
    }

    private static boolean hasClearLos(AiHeroPlayer player, Vec3 targetFeetPos) {
        return AiPerceptionBuilder.hasClearLineOfSight(player.level(), player, targetFeetPos);
    }

    private static boolean hasHumanTeammate(MatchSeat seat) {
        if (seat == null) return false;
        for (MatchSeat s : AiMatchRuntime.seats()) {
            if (s.faction() == seat.faction() && s.type() == ParticipantType.HUMAN) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNearOwnStructure(AiObservation obs) {
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction() && (obj.isTower() || obj.isCrystal())
                    && obs.self().pos().distanceToSqr(obj.pos()) <= 121.0) {
                return true;
            }
        }
        return false;
    }

    private void attackBasicOrBow(
            AiHeroPlayer player, AiDifficulty diff, Vec3 aimTarget, AiActionGateway actions, long now) {
        if (hero == CharacterType.LUOXIA) {
            if (!LuoxiaBow.sequence(player)) {
                stepLuoxiaBowCycle(player, diff, aimTarget, 36.0, actions, now);
            }
        } else if (hero == CharacterType.CHIXIAO || hero == CharacterType.FENJUE || hero == CharacterType.TIANXING) {
            double dist = aimTarget == null ? 0.0 : player.position().distanceTo(aimTarget);
            tryMeleeBasic(player, actions, dist);
        } else {
            tryMagicBasic(player, actions);
        }
    }

    /**
     * Human-paced Luoxia bow cadence replacing zero-latency robotic 100%-sweet-spot polling:
     * - Enforces realistic re-nock interval between shots (HARD 4t, NORMAL 6t, EASY 9t).
     * - Reacts to sweet-spot entry after human visual/audio reaction delay (2-7t) and naturally
     *   overdraws past the 6-tick sweet-spot window on a difficulty-scaled fraction of shots
     *   (HARD ~65% sweet-spot rate, NORMAL ~45%, EASY ~22%) so Luoxia AI hits hard like a strong
     *   human marksman instead of a 5-arrow/sec 100%-sweet-spot machine gun!
     */
    private void stepLuoxiaBowCycle(
            AiHeroPlayer player, AiDifficulty diff, Vec3 aimTarget, double maxAlignDeg,
            AiActionGateway actions, long now) {
        AiDifficulty effective = diff == null ? AiDifficulty.NORMAL : diff;
        if (!LuoxiaBow.drawing(player)) {
            if (now < luoxiaNextDrawTick) return;
            if (actions.luoxiaBowInput(player, LuoxiaBow.PRESS, 0).accepted()) {
                luoxiaDrawStartedTick = now;
                luoxiaSweetEnteredTick = -1L;
                luoxiaShotSeq++;
                int h = Math.floorMod((player.getUUID().hashCode() * 31) ^ (luoxiaShotSeq * 1103515245), 100);
                int sweetHitPct = switch (effective) {
                    case HARD -> 65;
                    case NORMAL -> 45;
                    case EASY -> 22;
                };
                luoxiaShotOverdrawsSweet = h >= sweetHitPct;
                luoxiaSweetHoldTicks = switch (effective) {
                    case HARD -> luoxiaShotOverdrawsSweet ? (7 + (h % 3)) : (2 + (h % 2));
                    case NORMAL -> luoxiaShotOverdrawsSweet ? (8 + (h % 3)) : (3 + (h % 2));
                    case EASY -> luoxiaShotOverdrawsSweet ? (9 + (h % 4)) : (4 + (h % 2));
                };
            }
            return;
        }

        if (luoxiaSweetEnteredTick < 0L && LuoxiaBow.inSweetSpot(player)) {
            luoxiaSweetEnteredTick = now;
        }
        long drawn = now - luoxiaDrawStartedTick;
        boolean aligned = aimTarget == null || isAimAligned(player, aimTarget, maxAlignDeg);
        boolean readyBySweetTiming = luoxiaSweetEnteredTick >= 0L
                && (now - luoxiaSweetEnteredTick) >= luoxiaSweetHoldTicks
                && aligned;
        // Safety release cap if sweet spot already passed or held long enough to finish full draw.
        long hardCap = effective == AiDifficulty.HARD ? 26L : 30L;
        if (readyBySweetTiming || drawn >= hardCap) {
            actions.luoxiaBowInput(player, LuoxiaBow.RELEASE, 0);
            finishLuoxiaShot(effective, now);
        }
    }

    private void finishLuoxiaShot(AiDifficulty diff, long now) {
        resetLuoxiaDraw();
        long renockTicks = switch (diff == null ? AiDifficulty.NORMAL : diff) {
            case HARD -> 4L;
            case NORMAL -> 6L;
            case EASY -> 9L;
        };
        luoxiaNextDrawTick = now + renockTicks;
    }

    private void resetLuoxiaDraw() {
        luoxiaDrawStartedTick = -1L;
        luoxiaSweetEnteredTick = -1L;
    }

    private static void tryMeleeBasic(AiHeroPlayer player, AiActionGateway actions, double targetDist) {
        if (com.myriad.character.ability.AbilityRuntime.channeling(player)
                || com.myriad.character.ability.AbilityRuntime.controlled(player)
                || player.getAttackStrengthScale(0.0f) < 0.99f) {
            return;
        }
        // Jump-Crit falling-window sync: when airborne and still ascending near a comfortably-in-reach
        // target, wait 1-3 ticks until apex crosses into fallDistance > 0 (+10% melee damage bonus!).
        if (!player.onGround()
                && player.fallDistance <= 0.0f
                && player.getDeltaMovement().y > 0.04
                && targetDist <= 3.15) {
            return;
        }
        actions.meleeAttackBuffered(player);
    }

    private static void tryMagicBasic(AiHeroPlayer player, AiActionGateway actions) {
        if (com.myriad.character.ability.AbilityRuntime.channeling(player)
                || com.myriad.character.ability.AbilityRuntime.controlled(player)
                || com.myriad.combat.MagicBullet.remaining(player) > 0) {
            return;
        }
        actions.basicAttack(player);
    }

    /** Authoritative ground-placement range per hero/placementType so open-cast & cancel gates NEVER contradict! */
    public static double placementMaxRange(CharacterType hero, int placementType) {
        if (hero == CharacterType.HANZE) {
            // FrostShieldSkill (W, slot 1 -> index 2 -> 102) has pointRange 12.0; AbsoluteZero & FrozenExpanse have 14.0!
            if (placementType == 101 || placementType == 102) return 11.8;
            return 13.8;
        }
        if (hero == CharacterType.QINGLUO) return 13.8;
        return 11.8;
    }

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
            case HARD -> 14.0;
            case NORMAL -> 20.0;
            case EASY -> 28.0;
        };
    }

    private boolean canCastSlot(AiObservation obs, MatchSeat seat, int slot, long now) {
        if (obs.self().casting() || obs.self().stunned() || obs.self().silenced()) return false;
        long minGap = switch (seat == null || seat.difficulty() == null ? AiDifficulty.NORMAL : seat.difficulty()) {
            case HARD -> 1L;
            case NORMAL -> 3L;
            case EASY -> 7L;
        };
        if (now - lastCastTick < minGap || !obs.self().skillReady(slot)) return false;
        AiHeroPlayer selfPlayer = AiMatchRuntime.aiPlayer(obs.self().playerId());
        if (selfPlayer != null) {
            if (com.myriad.character.ability.AbilityRuntime.moving(selfPlayer)) return false;
            PlayerData d = PlayerDataProvider.get(selfPlayer);
            if (d != null) {
                if (d.getPlacementType() != 0) return false;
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
