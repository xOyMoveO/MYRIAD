package com.myriad.game.ai.tactics;

import net.minecraft.server.level.ServerPlayer;

import static com.myriad.game.ai.tactics.AiSkillPlacement.isAimAligned;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.character.skills.chixiao.ChixiaoValor;
import com.myriad.character.skills.chixiao.SoulPursuitSkill;
import com.myriad.character.skills.chixiao.UnreturningLeapSkill;
import com.myriad.character.skills.fenjue.FlameSlashSkill;
import com.myriad.character.skills.fenjue.FlameStepSkill;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.fenjue.LavaCageSkill;
import com.myriad.character.skills.hanze.FrozenExpanseSkill;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.hanze.WinterBastionSkill;
import com.myriad.character.skills.jie.JieState;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.luoxia.LuoxiaRework;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.character.skills.tianxing.ThunderArcSkill;
import com.myriad.character.skills.tianxing.ThunderBlinkSkill;
import com.myriad.character.skills.tianxing.ThunderCircuit;
import com.myriad.character.skills.tianxing.ThunderSlashSkill;
import com.myriad.combat.BasicAttackAssist;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.MagicBullet;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiReactionBuffer.TrackedEnemy;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.UUID;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * One seated controller. Aiming and input use the same choice, including support and lane targets.
 * All opponents come from delayed observations. Only local state and terrain are read at submission.
 */
public final class AiHeroCombatRouter implements AiTacticalBrain.HeroCombatPlugin {
    private final CharacterType hero;
    private final AiProgressionManager progression;
    private final AiMacroPlanner macro;
    private final AiTeamSignalCoordinator signals;
    private final AiPolicyExecutor executor;
    private final AiPressureShot pressure = new AiPressureShot();

    private enum BowUse { HERO, FARM, PRESSURE }
    private UUID pressureDrawTarget;
    private long luoxiaDrawStartedTick = -1L;
    private long luoxiaSweetEnteredTick = -1L;
    private long luoxiaNextDrawTick = -1L;
    private long luoxiaAlignSince = -1L;
    private int luoxiaSweetHoldTicks;
    private long lastCastTick = -1_000_000L;
    private long lastRecallAttemptTick = -1_000_000L;
    private long brakingSince = -1L;
    private final AiSkillPlacement.Selection selection = new AiSkillPlacement.Selection();
    private long placementBackoffUntilTick = -1L;
    private long meleeRetryAfter;
    private long blinkRetryAfter;
    private long dashRetryAfter;
    private long retryRecallAfter;
    private long skillRetryAfter;
    private long holdAimThrough;
    private UUID heldEnemy;
    private AiFarmTarget chargingArc;
    private UUID lastMarkTarget;
    private long markArrival;
    private UUID supportRecipient;
    private Vec3 expanseCenter;

    // Rebuilt for each prepareAimAndMove, then consumed exactly once by onTickCombat.
    private TrackedEnemy focus;
    private AiFarmTarget farm;
    private AiSupportPlan support;
    private Vec3 placement;
    private Vec3 blinkAim;
    private Vec3 escapeAim;
    private Vec3 predictedChest;
    private boolean hasSight;
    private boolean retreat;
    private boolean dive;
    private boolean holdEntry;
    private boolean screened;
    private boolean holdAim;
    private int readyMask;
    private AiDifficulty difficulty = AiDifficulty.DEFAULT;

    public AiHeroCombatRouter(CharacterType hero, AiProgressionManager progression,
            AiMacroPlanner macro, AiTeamSignalCoordinator signals) {
        this.hero = hero == null ? CharacterType.CHIXIAO : hero;
        this.progression = progression;
        this.macro = macro;
        this.signals = signals;
        executor = progression.policy == null ? null : new AiPolicyExecutor(this.hero, progression);
    }

    public AiProgressionManager.HeroBuild build() { return progression.build(); }

    private boolean policyCamp;
    public boolean targetingCamp() {
        return policyCamp || farm != null && farm.kind() == AiFarmTarget.Kind.CAMP;
    }

    public String buildName() {
        return progression.build().buildName();
    }

    @Override
    public void reset() {
        if (executor != null) executor.reset();
        pressure.reset();
        resetLuoxiaDraw();
        luoxiaNextDrawTick = brakingSince = placementBackoffUntilTick = -1L;
        selection.reset();
        luoxiaAlignSince = -1L;
        meleeRetryAfter = skillRetryAfter = blinkRetryAfter = dashRetryAfter = retryRecallAfter = holdAimThrough = 0;
        lastCastTick = lastRecallAttemptTick = -1_000_000L;
        supportRecipient = heldEnemy = lastMarkTarget = null;
        chargingArc = null;
        markArrival = 0;
        expanseCenter = null;
        clearChoice();
    }

    private void clearChoice() {
        policyCamp = false;
        focus = null;
        farm = null;
        support = null;
        placement = blinkAim = escapeAim = predictedChest = null;
        hasSight = retreat = dive = holdEntry = holdAim = screened = false;
        readyMask = 0;
    }

    @Override
    public AiMotionController.MoveInput travel(AiMotionController.MoveInput step, long now) {
        if (progression.policy == null || macro != null && macro.isDefendingBase()) return step;
        return progression.policy.travel(step, now);
    }

    @Override
    public boolean wantsJumpCrit() {
        if (executor != null) return brakingSince < 0 && executor.wantsJumpCrit();
        return !retreat && !holdAim && brakingSince < 0 && !selection.active() && blinkAim == null
                && (hasSight || farm != null) && (farm == null || farm.kind() != AiFarmTarget.Kind.STRUCTURE);
    }

    @Override
    public void onProgressionTick(ServerPlayer player, MatchSeat seat, AiActionGateway actions, long now) {
        progression.tickProgression(player, seat, null, actions, now);
    }

    @Override
    public void onConcealmentTick(ServerPlayer player, MatchSeat seat, AiObservation obs,
            AiMicroEngine.Decision micro, AiActionGateway actions, long now) {
        clearChoice();
        cancelBow(player, actions);
        if (PlayerDataProvider.get(player).getPlacementType() != 0) actions.cancelPlacement(player);
        selection.reset();
        brakingSince = -1;
        progression.tickProgression(player, seat, obs, actions, now);
        progression.tickSupplies(player, obs, actions, now, micro);
    }

    @Override
    public AimAndMoveOverride prepareAimAndMove(ServerPlayer player, MatchSeat seat, AiObservation obs,
            AiReactionBuffer memory, AiMicroEngine.Decision micro, long now) {
        clearChoice();
        if (obs == null || !obs.self().alive()) return AimAndMoveOverride.NONE;
        if (macro != null && progression.policy != null) {
            macro.requestRescue(progression.policy.needsFountain(player, obs));
        }
        difficulty = memory.difficulty();
        PlayerData data = PlayerDataProvider.get(player);
        int type = data.getPlacementType();
        retreat = micro != null && micro.stance() == AiMicroEngine.Stance.RETREAT;
        if (retreat && hero == CharacterType.LUOXIA) heldEnemy = null;
        if (retreat || !obs.self().casting()) chargingArc = null;
        dive = micro != null && micro.allowTowerDive();
        // A staged melee seat may still poke, farm, or retreat. Keep offensive mobility in reserve.
        holdEntry = !obs.self().role().isRanged() && !dive && micro != null
                && micro.stance() == AiMicroEngine.Stance.POKE && micro.focusEnemyId() != null;
        // Crimson Parry locks attacks until its counter samples the final facing.
        boolean bracing = hero == CharacterType.CHIXIAO && ChixiaoValor.isBracing(player);
        holdAim = bracing || heldEnemy != null && (now <= holdAimThrough || AbilityRuntime.channeling(player)
                || LuoxiaBow.sequence(player) || !AbilityRuntime.preparingSkill(player).isEmpty());
        if (!holdAim && type == 0) heldEnemy = null;
        UUID locked = executor == null ? heldEnemy : executor.lockedTarget(player);
        focus = memory.trackedEnemy(locked != null ? locked : micro == null ? null : micro.focusEnemyId());
        if (retreat && type == 0 && !holdAim && !visible(focus)) {
            for (var e : memory.trackedEnemies()) {
                if (visible(e) && e.hasLineOfSight && (!visible(focus)
                        || e.lastKnownPos.distanceToSqr(player.position()) < focus.lastKnownPos.distanceToSqr(player.position()))) {
                    focus = e;
                }
            }
        }
        hasSight = visible(focus) && focus.hasLineOfSight && hasClearLos(player, focus.lastKnownPos);
        if (!holdEntry && hasSight && difficulty == AiDifficulty.HARD && !retreat && !dive
                && micro != null && micro.protectAllyId() == null)
            holdEntry = AiHardTrade.unsupported(obs, focus, now);
        if (type != 0 && executor == null) {
            brakingSince = -1;
            selection.begin(now);
            if (hero == CharacterType.QINGLUO) {
                support = triage(player, obs, false, type == AiSkillPlacement.E_A, type == AiSkillPlacement.R_A);
            }
            placement = AiSkillPlacement.predict(hero, type, obs, difficulty, focus, support);
            return placement == null ? AimAndMoveOverride.NONE : direct(placement);
        }
        selection.reset();
        if (holdAim && hasSight) return aimAtEnemy(player, memory, null);
        if (bracing) return AimAndMoveOverride.NONE;
        if (type == 0 && !SkillChargeSystem.active(player) && shouldBrakeForRecall(player, obs, now)) {
            if (brakingSince < 0) brakingSince = now;
            return new AimAndMoveOverride(null, Vec3.ZERO, 1, false, AiMotionController.MoveInput.NONE);
        }
        brakingSince = -1;
        String raidSite = macro == null ? null : macro.assignedSite();
        boolean securing = macro != null && macro.contestingLastHit();
        if (executor != null) {
            var override = executor.prepare(player, data, obs, memory, micro, now, hasSight ? focus : null,
                    retreat, !retreat && hasSight && canCommit(obs, focus),
                    directive(), allowPressure(), raidSite, securing);
            policyCamp = executor.targetingCamp();
            return override;
        }
        readyMask = readySkills(player, data, obs, now);
        // Slant Step follows the movement keys. Keep the camera on the escape route
        // instead of aiming at a pursuer or picking a minion to shoot under our tower.
        if (retreat && hero == CharacterType.LUOXIA) return AimAndMoveOverride.NONE;
        if (hero == CharacterType.QINGLUO) {
            support = triage(player, obs, ready(0), ready(2), ready(3));
            supportRecipient = support == null ? null : support.recipient();
            if (support != null) return direct(support.aim());
        }
        double distance = hasSight ? player.position().distanceTo(focus.lastKnownPos) : Double.POSITIVE_INFINITY;
        if (retreat && distance <= 10) {
            if (dashOnW() && ready(1)) {
                escapeAim = escapeDirection(player, obs, micro.moveGoal());
                if (escapeAim != null) return direct(escapeAim);
            }
            if (hero == CharacterType.TIANXING && ready(0) && now >= blinkRetryAfter) {
                Vec3 escape = obs.arena().ownFountain() != null ? obs.arena().ownFountain() : micro.moveGoal();
                blinkAim = blinkPoint(player.position(), escape);
                return direct(blinkAim);
            }
            if (obs.self().role().isRanged()) return aimAtEnemy(player, memory, null);
            if (distance <= 3 || difficulty == AiDifficulty.EASY) return AimAndMoveOverride.NONE;
        }
        if (retreat && distance <= Math.max(18.8, basicRange(player)) && difficulty != AiDifficulty.EASY) {
            // Backpedalling prevents sprinting. Turn toward safety when there is no
            // ranged answer, but start tracking again before our shot is ready.
            boolean canWatch = distance <= 10 || !AiTerritorySafety.isInEnemyDefenseDanger(obs, player.position());
            if (canWatch && coverAvailable(player, obs, distance, memory)) return aimAtEnemy(player, memory, null);
            return AimAndMoveOverride.NONE;
        }
        if (retreat && (macro != null && macro.isRecoveringToFountain() || !isNearOwnStructure(obs))) {
            return AimAndMoveOverride.NONE;
        }
        if (chargingArc == null && micro != null && micro.blindCastOpportunity() && !visible(focus) && focus != null) {
            return direct(focus.extrapolatedPos(now, 4).add(0, 1, 0));
        }
        boolean melee = !obs.self().role().isRanged();
        boolean protect = micro != null && (micro.stance() == AiMicroEngine.Stance.PEEL_ALLY && distance <= 14
                || melee && micro.stance() == AiMicroEngine.Stance.ENGAGE && distance <= 10.5
                    && (focus.crowdControlled || obs.self().escapeReady() && canCommit(obs, focus)));
        // Do not retarget a minion in the middle of a short, reachable team burst.
        // Protect the base and dedicated objective work before entering this window.
        if (!protect && hasSight && difficulty == AiDifficulty.HARD && !retreat && !dive && macro != null
                && !macro.isDefendingBase() && !macro.isDedicatedPveTask()
                && (hero == CharacterType.LUOXIA && distance <= basicRange(player)
                    || hero == CharacterType.TIANXING && ready(1) && distance <= ThunderArcSkill.RANGE - .2
                    || hero == CharacterType.FENJUE && ready(0) && distance <= slashRange(FurnaceHeat.isRedBlade(player))))
            protect = AiHardTrade.follow(obs, focus, now);
        // W samples the reticle six action ticks after pressing. Its cooldown makes
        // the ordinary farm selector lose targets outside melee range during that gap.
        if (chargingArc != null) {
            var winding = AbilityRuntime.winding(player);
            if (!protect && distance > 7 && winding != null && winding.skill instanceof ThunderArcSkill) {
                Vec3 point = chargingArc.releasedAim(obs, directive(), raidSite);
                if (point != null && player.position().distanceToSqr(point) <= ThunderArcSkill.RANGE * ThunderArcSkill.RANGE
                        && AiPerceptionBuilder.clearRay(player.level(), player, point)) return direct(point);
            }
            chargingArc = null;
        }
        double reach = basicRange(player);
        farm = JieState.isolated(player) ? null : AiFarmTarget.choose(obs, hero, difficulty,
                directive(), distance, visible(focus) ? effectiveLife(focus) : 1,
                protect, reach, clearRange(player, obs),
                point -> AiPerceptionBuilder.clearRay(player.level(), player, point), raidSite, securing);
        if (farm != null) {
            if (melee && farm.kind() == AiFarmTarget.Kind.MINION) {
                screened = AiTerritorySafety.meleeScreened(obs, farm.aim(), player.entityInteractionRange());
            }
            return direct(farm.aim());
        }
        if (!hasSight) return AimAndMoveOverride.NONE;

        // Spend an extended native swing before using the blink to close an already
        // covered gap. Rescue and retreat blinks keep their usual priority.
        boolean extendedSwing = melee && reach > BasicAttackSystem.MELEE_REACH && distance <= reach
                && micro != null && micro.stance() == AiMicroEngine.Stance.ENGAGE && micro.protectAllyId() == null
                && canSwing(player, now)
                && !AiTerritorySafety.meleeScreened(obs, focus.lastKnownPos.add(0, 1.25, 0), reach);
        if (!extendedSwing && hero == CharacterType.TIANXING && ready(0)
                && now >= blinkRetryAfter && distance >= 2.6 && distance <= 12
                && !(ready(1) || ready(2) && thunderSlash())
                && canCommit(obs, focus) && (distance <= 9 || effectiveLife(focus) < .4f || focus.crowdControlled)) {
            Vec3 point = blinkPoint(player.position(), focus.lastKnownPos);
            if (AiSkillPlacement.safeEngage(obs, point, dive)) {
                blinkAim = point;
                return direct(point);
            }
        }
        var aim = aimAtEnemy(player, memory, stepBack(distance));
        if (melee) screened = AiTerritorySafety.meleeScreened(obs, predictedChest, player.entityInteractionRange() + .1);
        return aim;
    }

    private AiMacroPlanner.Directive directive() {
        return macro == null ? AiMacroPlanner.Directive.HOLD_MID_LANE : macro.lastPlan().directive();
    }

    private boolean allowPressure() {
        return macro == null || !macro.isAmbushing() && !macro.scoutingCamp()
                && !macro.isDisengaging() && !macro.isRecoveringToFountain();
    }

    private boolean canPressure(ServerPlayer player, AiObservation obs, AiMicroEngine.Decision micro,
            double reach, long now) {
        return allowPressure() && pressure.ready(obs, focus, micro, directive(), reach, now)
                && AiPressureShot.canRelease(player, focus.id);
    }

    private boolean shouldBrakeForRecall(ServerPlayer player, AiObservation obs, long now) {
        return macro != null && now >= retryRecallAfter && now - lastRecallAttemptTick >= (macro.isDefendingBase() ? 40 : 140)
                && !obs.self().casting() && !obs.self().dashing() && !RecallSystem.isChanneling(player)
                && !obs.nearDanger(obs.self().pos(), .5)
                // Neither side of a duel nor a player in Rift Walk can channel a recall.
                && !JieState.isolated(player) && AiMacroPlanner.shouldRecallNow(obs, macro.lastPlan());
    }

    private static boolean visible(TrackedEnemy e) {
        return e != null && e.isCurrentlyVisible();
    }

    static float effectiveLife(TrackedEnemy e) {
        return (e.lastKnownHp + Math.max(0, e.lastKnownShield)) / Math.max(1, e.lastKnownMaxHp);
    }

    private static AimAndMoveOverride direct(Vec3 point) {
        return new AimAndMoveOverride(point, Vec3.ZERO, 1, false, null);
    }

    private static Vec3 blinkPoint(Vec3 from, Vec3 target) {
        Vec3 delta = target.subtract(from).multiply(1, 0, 1);
        // Stop slightly short of the target's occupied feet.
        double d = Math.clamp(delta.length() - .8, .8, 6.1);
        return from.add(delta.normalize().scale(d)).add(0, -.04, 0);
    }

    private AiMotionController.MoveInput stepBack(double distance) {
        return hero == CharacterType.LUOXIA && ready(1) && distance <= 7.2
                ? new AiMotionController.MoveInput(-1, 0, false, false, false) : null;
    }

    private AimAndMoveOverride aimAtEnemy(ServerPlayer player, AiReactionBuffer memory, AiMotionController.MoveInput move) {
        double speed = switch (hero) {
            case TIANXING -> {
                // Both shots sample the reticle at release. During windup readiness is
                // cleared, so use the actual cast even if the other shot is learned.
                var winding = AbilityRuntime.winding(player);
                boolean slash = winding != null ? winding.skill instanceof ThunderSlashSkill
                        : !retreat && ready(2) && thunderSlash();
                yield slash ? ThunderSlashSkill.SPEED : ThunderArcSkill.SPEED;
            }
            case LUOXIA -> {
                if (LuoxiaBow.drawing(player)) {
                    yield (steadyBow() ? LuoxiaBow.FULL_DRAW_ARROW_SPEED : LuoxiaBow.NORMAL_ARROW_SPEED)
                            * (LuoxiaBow.inSweetSpot(player) ? LuoxiaBow.SWEET_SPOT_VELOCITY_MULTIPLIER : 1.0);
                }
                var winding = AbilityRuntime.winding(player);
                if (winding != null) {
                    String id = winding.skill.getId();
                    if ("luoxia_sunset_line".equals(id)) yield LuoxiaRework.SUNSET_LINE_SPEED;
                    if ("luoxia_last_sun".equals(id)) yield LuoxiaRework.LAST_SUN_SPEED;
                    if ("luoxia_thousand_feathers".equals(id)) yield LuoxiaRework.THOUSAND_FEATHERS_SPEED;
                }
                if (LuoxiaBow.sequence(player)) {
                    yield !ready(3) && !sunsetLine() ? LuoxiaRework.THOUSAND_FEATHERS_SPEED : LuoxiaRework.FEATHER_BURST_SPEED;
                }
                boolean marked = PlayerDataProvider.get(player).getBuff("g1_luoxia_dusk_mark") > 0;
                if (ready(0) && !marked) yield LuoxiaRework.DUSK_MARK_SPEED;
                if (ready(3)) yield sunsetLine() ? LuoxiaRework.SUNSET_LINE_SPEED : LuoxiaRework.THOUSAND_FEATHERS_SPEED;
                if (ready(2)) yield lastSun() ? LuoxiaRework.LAST_SUN_SPEED : LuoxiaRework.FEATHER_BURST_SPEED;
                yield steadyBow() ? LuoxiaBow.FULL_DRAW_ARROW_SPEED : LuoxiaBow.NORMAL_ARROW_SPEED;
            }
            case HANZE -> ready(2) && lance() ? 1.2 : 1.5;
            case QINGLUO -> ready(1) ? 1.2 : 1.5;
            case CHIXIAO -> ready(2) && !parry() ? 1.2 : 3;
            default -> 3;
        };
        double flight = speed * HeroProjectileTuning.SPEED;
        // Aim and release must agree: a good lead can be several degrees off a stale chest.
        // Apply lead once here. The brain still adds the seat's acquisition error and turn limit.
        double near = Math.max(5, player.entityInteractionRange());
        boolean closeMelee = !AiHeroPool.roleOf(hero).isRanged() && player.position().distanceToSqr(focus.lastKnownPos) <= near * near;
        predictedChest = memory.predictedAimPoint(focus.id, player.getEyePosition(),
                focus.lastKnownPos.add(0, closeMelee ? 1.25 : 1, 0), focus.lastKnownVel, closeMelee ? 100 : flight);
        return new AimAndMoveOverride(predictedChest, Vec3.ZERO, flight, true, move, focus.id);
    }

    private AiSupportPlan triage(ServerPlayer player, AiObservation obs, boolean heal, boolean shield, boolean rescue) {
        return AiSupportPlan.choose(obs, difficulty, groundSupport(), grove(), heal, shield, rescue, supportRecipient,
                point -> hasClearLos(player, point));
    }

    @Override
    public void onTickCombat(ServerPlayer player, MatchSeat seat, AiObservation obs, AiReactionBuffer memory,
            AiMicroEngine.Decision micro, AiMotionController motion, AiActionGateway actions, long now) {
        if (retreat) cancelBow(player, actions);
        // 1. Dynamic progression (skill upgrades, Rank-4 attribute rush, supplies) + clean non-spam supply usage.
        progression.tickProgression(player, seat, obs, actions, now);
        progression.tickSupplies(player, obs, actions, now, micro);

        // 2. Team signals & disciplined recall.
        if (macro != null) macro.mapOrders.answer(player, actions, now);
        if (signals != null) {
            var sigResp = signals.evaluateIncomingSignals(obs, seat, now);
            if (sigResp.replyKind() != null) {
                signals.maybeReplyToSignal(player, seat, obs, sigResp, now, actions);
            }
            if (seat.difficulty() != AiDifficulty.EASY && macro != null && hasHumanTeammate(seat)) {
                var prompt = micro == null ? null : AiIntent.prompt(obs, micro, macro.lastPlan());
                if (prompt != null) signals.tryEmitSignal(player, seat, obs, prompt.kind(), prompt.point(), now, actions);
            }
        }
        // Only veto a new offensive lock. Keep the delayed aim and steering unchanged,
        // allow point-only blind casts, and leave already launched attacks to their skills.
        if (executor == null && hasSight && farm == null && support == null
                && !AiPerceptionBuilder.mayCommitTarget(player, focus.id)) {
            if (selection.active()) {
                actions.cancelPlacement(player);
                selection.reset();
            }
            cancelBow(player, actions);
            return;
        }
        if (selection.active()) {
            confirmPlacement(player, obs, actions, now);
            return;
        }
        if (brakingSince >= 0) {
            if (!shouldBrakeForRecall(player, obs, now)) {
                brakingSince = -1;
                return;
            }
            if (player.onGround() && player.getDeltaMovement().horizontalDistanceSqr() < .0016) {
                cancelBow(player, actions);
                if (actions.requestRecall(player).accepted()) lastRecallAttemptTick = now;
                else retryRecallAfter = now + 20;
                brakingSince = -1;
            } else if (now - brakingSince > 18) {
                // Knockback or a fall prevented settling. Resume walking before trying again.
                retryRecallAfter = now + 20;
                brakingSince = -1;
            }
            return;
        }
        if (executor != null) {
            executor.act(player, actions, now);
            return;
        }
        if (holdAim || obs.self().stunned() || obs.self().casting() || SkillChargeSystem.active(player)
                || !AbilityRuntime.preparingSkill(player).isEmpty() || LuoxiaBow.sequence(player)) return;

        if (hero == CharacterType.QINGLUO) {
            if (SpiritBuds.canDetonateGrove(player) && shouldBloomNow(obs)) {
                cast(player, 3, actions, now);
                return;
            }
            if (support != null) {
                boolean area = support.slot() == 2 && groundSupport() || support.slot() == 3 && grove();
                if (area || aimedAtSupport(player)) cast(player, support.slot(), actions, now);
                return;
            }
        }
        if (farm != null) {
            attackFarmTarget(player, obs, actions, now);
            return;
        }
        if (retreat) {
            if (hasSight) defendWhileRetreating(player, obs, actions, now);
            return;
        }
        if (!hasSight) {
            cancelBow(player, actions);
            if (focus != null && !focus.isCurrentlyVisible() && micro != null && micro.blindCastOpportunity()
                    && !focus.blindCastUsed && isAimAligned(player, focus.extrapolatedPos(now, 4).add(0, 1, 0), 10)) {
                // A blind shot may miss. Never spend the escape, heal or ultimate into fog.
                int slot = switch (hero) {
                    case TIANXING, QINGLUO -> 1;
                    case CHIXIAO -> parry() ? -1 : 2;
                    case FENJUE -> -1;
                    default -> 0;
                };
                if (slot >= 0 && ready(slot) && obs.self().manaRatio() > .45 && cast(player, slot, actions, now)) {
                    focus.blindCastUsed = true;
                }
            }
            return;
        }
        double d = player.position().distanceTo(focus.lastKnownPos);
        switch (hero) {
            case CHIXIAO -> chixiao(player, obs, d, actions, now);
            case FENJUE -> fenjue(player, obs, d, actions, now);
            case HANZE -> hanze(player, obs, micro, d, actions, now);
            case LUOXIA -> luoxia(player, obs, micro, d, actions, now);
            case QINGLUO -> qingluo(player, obs, micro, d, actions, now);
            case TIANXING -> tianxing(player, obs, d, actions, now);
            default -> { }
        }
    }

    private void confirmPlacement(ServerPlayer player, AiObservation obs, AiActionGateway actions, long now) {
        int type = PlayerDataProvider.get(player).getPlacementType();
        if (type == 0) return;
        boolean leap = AiSkillPlacement.leap(hero, type);
        boolean wall = hero == CharacterType.HANZE && type == AiSkillPlacement.W;
        boolean invalid = leap && (retreat || holdEntry || obs.self().rooted())
                || hero != CharacterType.QINGLUO && (!hasSight || retreat && !wall);
        var result = selection.step(player, obs, actions, now, invalid ? null : placement, leap, wall,
                point -> (!leap || AiSkillPlacement.safeEngage(obs, point, dive))
                        && (!wall || isWallPlacementAllySafe(obs, point))
                        && (hero != CharacterType.QINGLUO || support != null && AiSkillPlacement.covers(
                                obs, support.recipient(), point, type == AiSkillPlacement.E_A
                                        ? com.myriad.character.skills.qingluo.HeartPillArraySkill.RADIUS
                                        : com.myriad.character.skills.qingluo.SpringGroveSkill.RADIUS)));
        switch (result.status()) {
            case WAITING -> { }
            case CANCELLED -> placementBackoffUntilTick = result.retryAt();
            case CONFIRMED -> {
                lastCastTick = now;
                if (hero == CharacterType.HANZE && type == AiSkillPlacement.R_A) expanseCenter = result.point();
            }
        }
    }

    private boolean aimedAtSupport(ServerPlayer player) {
        // The ability uses a 0.65-block inflated box, not the whole camera cone.
        Vec3 delta = support.aim().subtract(player.getEyePosition());
        double along = player.getLookAngle().dot(delta);
        return along > 0 && delta.lengthSqr() - along * along < .64;
    }

    private static boolean shouldBloomNow(AiObservation obs) {
        if (obs.self().hpRatio() < .42f) return true;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.hpRatio() < .55f && ally.pos().distanceToSqr(obs.self().pos()) <= 24 * 24) {
                return true;
            }
        }
        return false;
    }

    private int coverSlot(ServerPlayer player, AiObservation obs, double d, double margin) {
        if (d < 7 - margin || d > 17.8 + margin) return -1;
        return switch (hero) {
            case TIANXING -> blinkAim == null && (obs.self().rooted() || isNearOwnStructure(obs)
                    || difficulty == AiDifficulty.HARD && d > 12 - margin) ? 1 : -1;
            case CHIXIAO -> !parry() && d < 14.5 + margin ? 2 : -1;
            case FENJUE -> d < 9.8 + margin && FurnaceHeat.isRedBlade(player)
                    && canHeat(player, FlameSlashSkill.HEAT_GAIN) ? 0 : -1;
            case HANZE -> d < 14.8 + margin ? 0 : -1;
            case QINGLUO -> d < 14.8 + margin ? 1 : -1;
            default -> -1;
        };
    }

    private boolean coverAvailable(ServerPlayer player, AiObservation obs, double d, AiReactionBuffer memory) {
        // Allow a few steps either side of the launch boundary while turning. This
        // margin only affects the camera. A cast still requires the actual range.
        boolean watching = isAimAligned(player, chest(), 90);
        double margin = watching ? 1.5 : .75;
        boolean staff = hero == CharacterType.HANZE || hero == CharacterType.QINGLUO;
        if (d <= 10 + margin && (staff || hero == CharacterType.CHIXIAO && parry()
                && (ChixiaoValor.isBracing(player) || ready(2)))) return true;
        int slot = coverSlot(player, obs, d, margin);
        if (slot < 0) return false;
        var self = obs.self();
        int turn = (int) Math.ceil(180 / memory.profile().maxTurnDegPerTick());
        // Keep a useful angle until we have enough time to turn away and back.
        int window = watching ? 2 * turn : turn;
        if (staff && d <= MagicBullet.MAX_RANGE + margin && MagicBullet.remaining(player) <= window) return true;
        if (staff && self.manaRatio() <= .22f) return false;
        if (ready(slot)) return true;
        return slot < self.skillLevels().length && self.skillLevels()[slot] > 0
                && slot < self.skillCooldowns().length && self.skillCooldowns()[slot] > 0
                && self.skillCooldowns()[slot] <= window && self.mana() > 0;
    }

    private void defendWhileRetreating(ServerPlayer player, AiObservation obs, AiActionGateway actions, long now) {
        double d = player.position().distanceTo(focus.lastKnownPos);
        // Backpedal while firing at pursuit. Never turn a retreat into a forward dash or a long windup.
        boolean canTrade = predictedChest != null && difficulty != AiDifficulty.EASY
                && !AiTerritorySafety.isInEnemyDefenseDanger(obs, player.position());
        if (canTrade && aligned(player, d)) {
            int slot = coverSlot(player, obs, d, 0);
            boolean staff = hero == CharacterType.HANZE || hero == CharacterType.QINGLUO;
            if (slot >= 0 && ready(slot) && (!staff || obs.self().manaRatio() > .22f)) {
                cast(player, slot, actions, now);
                return;
            }
            if (slot >= 0 && staff && d <= MagicBullet.MAX_RANGE) {
                magic(player, actions);
                return;
            }
        }
        if (d > 10) return;
        switch (hero) {
            case CHIXIAO, FENJUE -> {
                if (hero == CharacterType.CHIXIAO && parry() && ready(2) && isThreatIncomingAtSelf(obs, now)) {
                    cast(player, 2, actions, now);
                } else if (hero == CharacterType.FENJUE && armor() && ready(3) && d <= 7
                        && (obs.self().hpRatio() < .45 || FurnaceHeat.isOverheated(player))) {
                    cast(player, 3, actions, now);
                } else if (ready(1) && escapeAim != null && isAimAligned(player, escapeAim, 24)
                        && escapePathOpen(player, obs, player.getLookAngle())) {
                    cast(player, 1, actions, now);
                }
            }
            case TIANXING -> {
                if (blinkAim != null && ready(0)) {
                    tryBlink(player, obs, actions, now, true);
                } else if (!thunderSlash() && ready(2) && d <= 6.5) {
                    cast(player, 2, actions, now);
                }
            }
            case HANZE -> {
                if (ready(1) && !IceBarriers.hasWall(player) && d <= 8.5 && isWallPlacementAllySafe(obs, focus.lastKnownPos)) {
                    cast(player, 1, actions, now);
                } else if (bastion() && ready(3) && d <= 5.5) {
                    cast(player, 3, actions, now);
                }
            }
            case LUOXIA -> {
                if (ready(1) && d <= 7.2 && safeStepBack(player, obs)) cast(player, 1, actions, now);
            }
            case QINGLUO -> {
                if (ready(1) && aligned(player, d)) cast(player, 1, actions, now);
            }
            default -> { }
        }
    }

    private boolean parry() { return "g2_chixiao_ma".equals(progression.build().majorId()); }
    private boolean armor() { return "g1_fenjue_ub".equals(progression.build().ultimateId()); }
    private boolean lance() { return "g2_hanze_mb".equals(progression.build().majorId()); }
    private boolean bastion() { return "g2_hanze_ub".equals(progression.build().ultimateId()); }
    private boolean steadyBow() { return "luoxia_steady_dusk".equals(progression.build().passiveId()); }
    private boolean sunsetLine() { return "luoxia_sunset_line".equals(build().ultimateId()); }
    private boolean lastSun() { return "luoxia_last_sun".equals(build().majorId()); }
    private boolean grove() { return "g2_qingluo_ua".equals(build().ultimateId()); }
    private boolean groundSupport() { return "g2_qingluo_ma".equals(progression.build().majorId()); }
    private boolean thunderSlash() { return "g1_tianxing_mb".equals(progression.build().majorId()); }

    private void chixiao(ServerPlayer p, AiObservation obs, double d, AiActionGateway a, long now) {
        int valor = ChixiaoValor.valor(p);
        boolean incoming = isThreatIncomingAtSelf(obs, now);
        boolean shield = focus.lastKnownShield > 25;
        boolean melee = d <= 5.9;
        var cue = obs.cueFor(focus.id);
        boolean facing = cue != null && cue.facingSelf();
        boolean screen = protectBackline(obs, focus);
        if (parry() && ready(2) && (incoming || facing && d <= 6.8 && aligned(p, d)
                && (valor >= 35 || obs.self().hpRatio() < .60 || committedAttack(obs)))) {
            cast(p, 2, a, now);
            return;
        }
        if (ready(3)) {
            if ("g2_chixiao_ua".equals(progression.build().ultimateId())) {
                double line = UnreturningLeapSkill.EXECUTE_BASE_RATIO
                        + UnreturningLeapSkill.EXECUTE_PER_10_VALOR * (valor / 10.0);
                boolean execute = focus.lastKnownHp < line * focus.lastKnownMaxHp;
                if (!screen && !holdEntry && d <= 11.8 && (execute || ChixiaoValor.hasUaRecast(p)
                        || valor >= 40 && (effectiveLife(focus) < .58f || clustered(obs, 4)))
                        && AiSkillPlacement.safeEngage(obs, focus.lastKnownPos, dive)) {
                    cast(p, 3, a, now);
                    return;
                }
            } else if (d <= 5 && (clustered(obs, 5) || shield || effectiveLife(focus) <= .65f
                    || incoming || obs.self().hpRatio() < .65f)) {
                cast(p, 3, a, now);
                return;
            }
        }
        // Do not spend momentum on a wave if Q can break the shield and build toward a leap.
        if (ready(0) && melee && isAimAligned(p, chest(), 30)) {
            cast(p, 0, a, now);
        } else if (!screen && ready(1) && d >= 4.3 && d <= 10.5 && safeDash(p, obs, SoulPursuitSkill.DASH_RANGE)) {
            cast(p, 1, a, now);
        } else if (!parry() && ready(2) && d <= 14.8 && aligned(p, d)
                && (valor >= 30 || effectiveLife(focus) < .36f || shield || committedAttack(obs))) {
            cast(p, 2, a, now);
        } else {
            meleeIfClose(p, d, a, now);
        }
    }

    private void fenjue(ServerPlayer p, AiObservation obs, double d, AiActionGateway a, long now) {
        int heat = FurnaceHeat.heat(p);
        boolean red = FurnaceHeat.isRedBlade(p);
        boolean reserveStep = difficulty != AiDifficulty.EASY && (protectBackline(obs, focus)
                || obs.self().hpRatio() < .48f && effectiveLife(focus) > .28f
                || !clustered(obs, 5) && red && ready(0) && d <= slashRange(true));
        boolean cage = "g1_fenjue_ma".equals(progression.build().majorId());
        if (!reserveStep && difficulty == AiDifficulty.HARD && d < FlameStepSkill.DISTANCE - 2
                && ready(0) && d <= slashRange(red) && canHeat(p, FlameSlashSkill.HEAT_GAIN)
                && AiHardTrade.follow(obs, focus, now)) reserveStep = true;
        if (!cage && ready(2) && red && d <= 6.5 && (heat >= 70 || clustered(obs, 5) || focus.crowdControlled)) {
            cast(p, 2, a, now); // vent while hot, before another Q/W would lock the furnace
        } else if (armor() && ready(3) && d <= 7 && (heat >= 65 || obs.self().hpRatio() < .60)) {
            cast(p, 3, a, now);
        } else if (!reserveStep && !armor() && ready(3) && d <= 13.8
                && (heat >= 70 || focus.crowdControlled || clustered(obs, 5) || effectiveLife(focus) < .48f)
                && AiSkillPlacement.safeEngage(obs, focus.lastKnownPos, dive) && canCommit(obs, focus)) {
            cast(p, 3, a, now);
        } else if (cage && ready(2) && d <= 11.8
                && (holdEntry || committedAttack(obs) || d < 7 || red || !ready(1)) && canHeat(p, LavaCageSkill.HEAT_GAIN)) {
            cast(p, 2, a, now);
        } else if (!reserveStep && ready(1) && d >= 4.2 && d <= 10.8 && canHeat(p, FlameStepSkill.HEAT_GAIN)
                && safeDash(p, obs, FlameStepSkill.DISTANCE)) {
            cast(p, 1, a, now);
        } else if (ready(0) && d <= slashRange(red) && canHeat(p, FlameSlashSkill.HEAT_GAIN)
                && isAimAligned(p, chest(), d > 4.5 ? 14 : 24)) {
            cast(p, 0, a, now);
        } else if (!cage && ready(2) && d <= 5.5) {
            cast(p, 2, a, now);
        } else {
            meleeIfClose(p, d, a, now);
        }
    }

    private static boolean canHeat(ServerPlayer p, int gain) {
        return FurnaceHeat.isLockedRed(p) || FurnaceHeat.heat(p) + gain < FurnaceHeat.MAX_HEAT;
    }

    public static double slashRange(boolean redBlade) {
        return redBlade ? FlameSlashSkill.WAVE_RANGE - .2 : 4.1;
    }

    private void hanze(ServerPlayer p, AiObservation obs, AiMicroEngine.Decision micro,
            double d, AiActionGateway a, long now) {
        // Three stacks clear immediately at freeze. Read the visible control window, not live enemy state.
        boolean frozen = focus.crowdControlled;
        if (expanseCenter != null && PlayerDataProvider.get(p).getBuff(FrozenExpanseSkill.RECAST_BUFF) > 0
                && frozen && focus.lastKnownPos.distanceToSqr(expanseCenter) < 49) {
            cast(p, 3, a, now);
            expanseCenter = null;
        } else if (bastion() && ready(3) && needsBastion(obs, d, now)) {
            cast(p, 3, a, now);
        } else if (lance() && ready(2) && d <= 17.6 && aligned(p, d)
                && (frozen || IceBarriers.firstFriendlyHit(p, p.getEyePosition(), chest(), .5) != null)) {
            cast(p, 2, a, now);
        } else if (ready(1) && !IceBarriers.hasWall(p) && d >= 2.5 && d <= 11.6
                && (d <= 6.8 || committedAttack(obs) || fleeing(p))
                && isWallPlacementAllySafe(obs, focus.lastKnownPos)) {
            cast(p, 1, a, now);
        } else if (!bastion() && ready(3) && d <= 13.7
                && (clustered(obs, 6) || frozen || effectiveLife(focus) < .48f)) {
            cast(p, 3, a, now);
        } else if (!lance() && ready(2) && d <= 13.7
                && (IceBarriers.hasWall(p) || committedAttack(obs) || clustered(obs, 4) || !ready(0))) {
            cast(p, 2, a, now);
        } else if (ready(0) && d <= 14.8 && aligned(p, d)) {
            cast(p, 0, a, now);
        } else if (lance() && ready(2) && d <= 17.6 && aligned(p, d)
                && (d > 14.8 || d <= 6.5 || !ready(0) && effectiveLife(focus) < .7)) {
            cast(p, 2, a, now);
        } else if (aligned(p, d)) {
            mageAttack(p, obs, micro, d, a, now);
        }
    }

    private static boolean needsBastion(AiObservation obs, double d, long now) {
        if (d <= WinterBastionSkill.ENEMY_RADIUS
                || (isThreatIncomingAtSelf(obs, now) && obs.self().hpRatio() < .65f)) return true;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.hpRatio() < .5f && ally.pos().distanceToSqr(obs.self().pos()) <= 36
                    && (ally.crowdControlled() || d < 10)) return true;
        }
        return false;
    }

    private void luoxia(ServerPlayer p, AiObservation obs, AiMicroEngine.Decision micro,
            double d, AiActionGateway a, long now) {
        if (LuoxiaBow.hasInstantSweetSpot(p) && d <= basicRange(p)) {
            drawBow(p, chest(), BowUse.HERO, a, now);
            return;
        }
        boolean covered = false;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.immobilized() || ally.hpRatio() < .4) continue;
            var intent = AiIntent.read(obs, ally, now);
            if (intent != null && intent.kind() == AiIntent.Kind.LEAVE) continue;
            if ((ally.role().isFrontline() || intent != null && obs.self().playerId().equals(intent.beneficiary()))
                    && ally.pos().distanceToSqr(focus.lastKnownPos) < 4 * 4
                    && ally.pos().distanceToSqr(p.position()) < d * d) covered = true;
        }
        if (covered && d > 5 && LuoxiaBow.drawing(p) && obs.self().hpRatio() > .58
                && !isThreatIncomingAtSelf(obs, now) && !obs.nearDanger(p.position(), .6)) {
            drawBow(p, chest(), BowUse.HERO, a, now);
            return;
        }
        if (ready(1) && d <= 7.2 && safeStepBack(p, obs)) {
            if (LuoxiaBow.drawing(p)) {
                if (LuoxiaBow.inSweetSpot(p) && d >= 4.5 && aligned(p, d)) {
                    releaseBow(p, a, now);
                } else {
                    cancelBow(p, a);
                }
                return;
            }
            cast(p, 1, a, now);
            return;
        }
        if (!LuoxiaBow.drawing(p)) {
            boolean marked = PlayerDataProvider.get(p).getBuff("g1_luoxia_dusk_mark") > 0;
            boolean mark = ready(0) && d <= 19.8 && !marked;
            boolean punish = difficulty == AiDifficulty.HARD && AiHardTrade.follow(obs, focus, now);
            boolean ult = ready(3) && d <= (sunsetLine() ? 30 : 21.8)
                    && (focus.crowdControlled || effectiveLife(focus) < .56 || clustered(obs, 4) || punish && marked);
            boolean follow = ready(2) && d <= (lastSun() ? 25.6 : 18.8)
                    && (!lastSun() || marked || effectiveLife(focus) < .75 || !ready(0));
            boolean aimed = aligned(p, d);
            if (!aimed && difficulty != AiDifficulty.EASY && (mark || ult || follow)) {
                // Starting a draw locks out the whole marker sequence. Give the bounded
                // camera turn a short chance to settle before falling back to a basic.
                if (luoxiaAlignSince < 0 || now - luoxiaAlignSince > 6) luoxiaAlignSince = now;
                if (now - luoxiaAlignSince < (difficulty == AiDifficulty.HARD ? 2 : 3)) return;
            } else luoxiaAlignSince = -1;
            if (aimed && mark) {
                cast(p, 0, a, now);
                return;
            }
            // Let a recently launched mark reach its victim before starting the follow-up.
            if (!marked && lastMarkTarget != null && lastMarkTarget.equals(focus.id)
                    && now < markArrival && difficulty != AiDifficulty.EASY) return;
            if (aimed && ult) {
                cast(p, 3, a, now);
                return;
            }
            if (aimed && follow) {
                cast(p, 2, a, now);
                return;
            }
        }
        // A retreating target can cross the ordinary aim margin while the bow
        // is held. Use its actual reach right up to the pressure band.
        double reach = PlayerDataProvider.get(p).skillLevel("luoxia_steady_dusk") > 0
                ? LuoxiaRework.STEADY_RANGE : LuoxiaBow.NORMAL_RANGE;
        if (d <= reach) {
            drawBow(p, chest(), BowUse.HERO, a, now);
            return;
        }
        // Only continue a deliberate pressure draw. An ordinary draw may have spent an instant charge.
        if ((!LuoxiaBow.drawing(p) || focus.id.equals(pressureDrawTarget)) && !LuoxiaBow.hasInstantSweetSpot(p)
                && canPressure(p, obs, micro, reach, now) && isAimAligned(p, chest(), 5)) {
            drawBow(p, chest(), BowUse.PRESSURE, a, now);
        } else {
            cancelBow(p, a);
        }
    }

    private boolean safeStepBack(ServerPlayer p, AiObservation obs) {
        if (!retreat && !isAimAligned(p, chest(), 24)) return false;
        // W runs before this tick's movement. A stale chase input or a no-input
        // backstep while facing home can launch us toward the pursuer.
        Vec3 move = p.getLastClientMoveIntent().multiply(1, 0, 1);
        Vec3 away = p.position().subtract(focus.lastKnownPos).multiply(1, 0, 1).normalize();
        if (retreat && move.dot(away) < 0.5) return false;
        if (move.lengthSqr() < .01) move = p.getLookAngle().multiply(-1, 0, -1);
        Vec3 next = p.position().add(move.normalize().scale(LuoxiaRework.SLANT_STEP_RANGE));
        return next.distanceToSqr(focus.lastKnownPos) > p.position().distanceToSqr(focus.lastKnownPos)
                && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, next)
                && !AiTerritorySafety.isInEnemyDefenseDanger(obs, next)
                && isDashPathOpen(p, obs, next);
    }

    private void qingluo(ServerPlayer p, AiObservation obs, AiMicroEngine.Decision micro,
            double d, AiActionGateway a, long now) {
        if (ready(1) && d <= 14.8 && aligned(p, d)
                && (difficulty == AiDifficulty.EASY || d > 8 || !focus.freshControl(5))
                && (d < 10.5 || committedAttack(obs) || fleeing(p) || effectiveLife(focus) < .7f)) {
            cast(p, 1, a, now);
        } else if (aligned(p, d)) {
            mageAttack(p, obs, micro, d, a, now);
        }
    }

    private void tianxing(ServerPlayer p, AiObservation obs, double d, AiActionGateway a, long now) {
        if (blinkAim != null) {
            tryBlink(p, obs, a, now, false);
            return;
        }
        boolean blade = thunderSlash();
        boolean verdict = "g1_tianxing_ub".equals(build().ultimateId());
        boolean wedge = ready(3) || ready(2) && !blade
                ? !ThunderCircuit.wedgesInRange(p, focus.lastKnownPos, 4.5, false).isEmpty()
                : false;
        if (verdict && ready(3) && difficulty == AiDifficulty.HARD && d <= 7.6
                && effectiveLife(focus) < .45 && isAimAligned(p, chest(), 30)
                && (wedge || AiHardTrade.follow(obs, focus, now))
                && obs.cueFor(focus.id) != null && obs.cueFor(focus.id).publicLead() >= 0) {
            cast(p, 3, a, now);
        } else if (blade && ready(2) && d <= 19.7 && aligned(p, d)) {
            cast(p, 2, a, now);
        } else if (ready(1) && d <= 17.8 && aligned(p, d)) {
            cast(p, 1, a, now);
        } else if (!blade && ready(2)
                && (d <= 4.8 || wedge && d <= 9 || isThreatIncomingAtSelf(obs, now))) {
            cast(p, 2, a, now);
        } else if (ready(3) && !verdict && d <= 13.8
                && (committedAttack(obs) || wedge || clustered(obs, 5) || effectiveLife(focus) < .63f)) {
            cast(p, 3, a, now);
        } else if (ready(3) && verdict && isAimAligned(p, chest(), 36)
                && (d <= 7.6 && (wedge || committedAttack(obs) || effectiveLife(focus) < .75f)
                    || d <= 15 && wedge && effectiveLife(focus) < .27f)) {
            cast(p, 3, a, now);
        } else {
            meleeIfClose(p, d, a, now);
        }
    }

    private void tryBlink(ServerPlayer p, AiObservation obs, AiActionGateway a, long now, boolean escaping) {
        if (!isAimAligned(p, blinkAim, 12)) return;
        Vec3 actual = ThunderBlinkSkill.landing(p);
        if (actual == null || actual.distanceToSqr(blinkAim) > 6.25) {
            blinkRetryAfter = now + 9;
            return;
        }
        if (escaping ? actual.distanceToSqr(focus.lastKnownPos) > p.position().distanceToSqr(focus.lastKnownPos)
                && !obs.nearDanger(actual, .35)
                && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, actual)
                : AiSkillPlacement.safeEngage(obs, actual, dive)) {
            cast(p, 0, a, now);
        } else {
            blinkRetryAfter = now + 9;
        }
    }

    private boolean committedAttack(AiObservation obs) {
        var seen = obs.cueFor(focus.id);
        return focus.crowdControlled || difficulty != AiDifficulty.EASY && seen != null
                && (seen.drawingBow() || seen.casting()) && seen.facingSelf();
    }

    private boolean fleeing(ServerPlayer p) {
        return difficulty != AiDifficulty.EASY && focus.lastKnownVel.multiply(1, 0, 1)
                .dot(focus.lastKnownPos.subtract(p.position()).normalize()) > .08;
    }

    private boolean clustered(AiObservation obs, double radius) {
        for (var other : obs.visibleEnemies()) {
            if (other.lineOfSight() && !other.id().equals(focus.id)
                    && other.pos().distanceToSqr(focus.lastKnownPos) < radius * radius) return true;
        }
        return false;
    }

    /** Stay within reach of the threatened backline unless already fighting its attacker. */
    private static boolean protectBackline(AiObservation obs, TrackedEnemy focus) {
        for (var ally : obs.allies()) {
            if (!ally.alive() || !ally.role().isRanged() || ally.pos().distanceToSqr(obs.self().pos()) > 144) continue;
            for (var threat : obs.visibleEnemies()) {
                if (!threat.lineOfSight() || threat.role().isRanged() || threat.crowdControlled()
                        || threat.id().equals(focus.id)) continue;
                var gap = ally.pos().subtract(threat.pos());
                if (gap.lengthSqr() < 25 || gap.lengthSqr() < 81 && gap.dot(threat.velocity()) > .45) return true;
            }
        }
        return false;
    }

    private boolean canCommit(AiObservation obs, TrackedEnemy enemy) {
        if (holdEntry || obs.nearDanger(enemy.lastKnownPos, .35)) return false;
        int allies = 0;
        int threats = 0;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.hpRatio() < .24f || ally.immobilized()) continue;
            var proposal = AiIntent.read(obs, ally, obs.tick());
            if (proposal != null && (proposal.kind() == AiIntent.Kind.LEAVE
                    || proposal.kind() == AiIntent.Kind.COVER && !enemy.id.equals(proposal.target()))) continue;
            double reach = switch (ally.role()) {
                case RANGED_DPS -> 22;
                case MAGE -> 18;
                case SUPPORT -> 15;
                default -> 14;
            };
            if (ally.pos().distanceToSqr(enemy.lastKnownPos) > reach * reach) continue;
            if (hero != CharacterType.TIANXING || AiArrival.ticks(obs, ally.pos(), ally.role(), enemy.lastKnownPos) <= 16)
                allies++;
        }
        for (var e : obs.visibleEnemies()) {
            if (e.pos().distanceToSqr(enemy.lastKnownPos) < 144) threats++;
        }
        if (allies == 0 && threats >= 3) return false;
        if (difficulty == AiDifficulty.EASY) return true;
        float health = obs.self().hpRatio();
        if (health < .30f && effectiveLife(enemy) > .28f) return false;
        if (hero == CharacterType.TIANXING && threats > allies + 1 && !enemy.crowdControlled) return false;
        return allies + 1 >= threats || effectiveLife(enemy) < .34 || health > .75f && enemy.crowdControlled;
    }

    private boolean safeDash(ServerPlayer p, AiObservation obs, double range) {
        if (!canCommit(obs, focus) || !isAimAligned(p, chest(), 17)) return false;
        Vec3 forward = p.getLookAngle().multiply(1, 0, 1).normalize();
        Vec3 landing = p.position().add(forward.scale(range));
        return AiSkillPlacement.safeEngage(obs, landing, dive)
                && isDashPathOpen(p, obs, landing);
    }

    // An escape is still useful outnumbered or at low HP. Try the retreat route if the
    // direct path home is blocked, without applying the offensive commitment checks.
    private Vec3 escapeDirection(ServerPlayer p, AiObservation obs, Vec3 route) {
        Vec3 home = obs.arena().ownFountain() != null ? obs.arena().ownFountain() : route;
        if (home == null) return null;
        Vec3 back = home.subtract(p.position()).multiply(1, 0, 1);
        if (escapePathOpen(p, obs, back)) return home.add(0, .5, 0);
        if (route == null || route.equals(home)) return null;
        Vec3 via = route.subtract(p.position()).multiply(1, 0, 1);
        if (via.lengthSqr() < 1 || back.normalize().dot(via.normalize()) < .5) return null;
        return escapePathOpen(p, obs, via) ? route.add(0, .5, 0) : null;
    }

    private boolean escapePathOpen(ServerPlayer p, AiObservation obs, Vec3 direction) {
        double distance = hero == CharacterType.CHIXIAO ? SoulPursuitSkill.DASH_RANGE : FlameStepSkill.DISTANCE;
        Vec3 flat = direction.multiply(1, 0, 1).normalize();
        return flat.lengthSqr() > .01 && isDashPathOpen(p, obs, p.position().add(flat.scale(distance)));
    }

    /** Preflight may read static terrain and released barrier clues only. Actual dash collision
     * is still checked by the skill against current walls, barricades and bodies on every step. */
    public static boolean isDashPathOpen(ServerPlayer player, AiObservation obs, Vec3 landing) {
        if (landing == null || !com.myriad.game.ai.engine.AiDuelTactics.permitsTravel(obs, landing)
                || obs.unsafeDash(landing)) return false;
        Vec3 firstStep = landing.subtract(player.position()).scale(1.0 / 6.0);
        var area = player.getBoundingBox().expandTowards(firstStep);
        var level = player.level();
        return level.getWorldBorder().isWithinBounds(area)
                && level.noBlockCollision(null, area, true)
                && !AiArenaNavGrid.segmentHitsHostileBarrier(player.position(), landing, obs,
                        player.getBbWidth() * .5 + .05);
    }

    /** True iff placing a wall between self/target does not cut off a low-HP retreating ally behind enemy lines. */
    public static boolean isWallPlacementAllySafe(AiObservation obs, Vec3 wallCenter) {
        Vec3 ownBase = obs.arena().ownFountain();
        if (ownBase == null) return true;
        double wallToBase = wallCenter.distanceToSqr(ownBase);
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            Vec3 next = ally.pos().add(ally.velocity().multiply(1, 0, 1).scale(6));
            if (next.distanceToSqr(wallCenter) < 2.25 && next.distanceToSqr(ownBase) < ally.pos().distanceToSqr(ownBase))
                return false;
            if (ally.hpRatio() < 0.55f
                    && ally.pos().distanceToSqr(ownBase) > wallToBase
                    && ally.pos().distanceToSqr(wallCenter) <= 36.0) {
                return false;
            }
        }
        return true;
    }

    static boolean isThreatIncomingAtSelf(AiObservation obs, long now) {
        for (var h : obs.visibleHazards()) {
            if (h.threatEta(obs.self().pos(), 1.8, .45, now) <= 6.0) return true;
        }
        return false;
    }

    private static boolean hasClearLos(ServerPlayer player, Vec3 targetFeetPos) {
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


    private double basicRange(ServerPlayer player) {
        return switch (hero) {
            case LUOXIA -> steadyBow() ? LuoxiaRework.STEADY_RANGE - .5 : LuoxiaBow.NORMAL_RANGE - .25;
            case HANZE, QINGLUO -> MagicBullet.MAX_RANGE - .25;
            default -> Math.max(0, player.entityInteractionRange() - .05);
        };
    }

    private double clearRange(ServerPlayer p, AiObservation obs) {
        if (!ready(clearSlot()) || (hero != CharacterType.FENJUE && obs.self().manaRatio() <
                (difficulty == AiDifficulty.EASY ? .35 : .25))) return 0;
        if ((macro == null || !macro.isDefendingBase()) && !AiCombatTiming.affordClear(
                hero, PlayerDataProvider.get(p), obs, difficulty, clearSlot())) return 0;
        return switch (hero) {
            case CHIXIAO -> 5.8;
            case FENJUE -> canHeat(p, FlameSlashSkill.HEAT_GAIN) ? slashRange(FurnaceHeat.isRedBlade(p)) : 0;
            case TIANXING -> 12;
            case HANZE -> 14.5;
            case LUOXIA -> LuoxiaBow.drawing(p) ? 0 : LuoxiaBow.NORMAL_RANGE - .5;
            default -> 0;
        };
    }

    private int clearSlot() {
        // Q is mobility on Tianxing and healing on Qingluo.
        return hero == CharacterType.TIANXING ? 1 : 0;
    }

    private void attackFarmTarget(ServerPlayer p, AiObservation obs, AiActionGateway a, long now) {
        if (hero == CharacterType.LUOXIA && LuoxiaBow.drawing(p)) {
            drawBow(p, farm.aim(), BowUse.FARM, a, now);
            return;
        }
        if (!isAimAligned(p, farm.aim(), farm.distance() > 6 ? 8 : 19)) return;
        if (farm.waveClear() && farm.distance() <= clearRange(p, obs)) {
            cast(p, clearSlot(), a, now);
            return;
        }
        if (farm.kind() == AiFarmTarget.Kind.CRAB && ready(2)
                && (hero == CharacterType.FENJUE || obs.self().manaRatio() > .4)) {
            boolean damaging = switch (hero) {
                case CHIXIAO -> !parry() && farm.distance() < 14;
                case FENJUE -> armor() && farm.distance() < 6 && FurnaceHeat.isRedBlade(p);
                case TIANXING -> thunderSlash() || farm.distance() < 4.5;
                case HANZE -> lance();
                case LUOXIA -> true;
                default -> false;
            };
            if (damaging) {
                cast(p, 2, a, now);
                return;
            }
        }
        switch (hero) {
            case LUOXIA -> drawBow(p, farm.aim(), BowUse.FARM, a, now);
            case HANZE, QINGLUO -> magic(p, a);
            default -> melee(p, farm.distance(), a, now);
        }
    }

    private void drawBow(ServerPlayer p, Vec3 aim, BowUse use, AiActionGateway a, long now) {
        boolean farming = use == BowUse.FARM;
        if (use != BowUse.PRESSURE) pressureDrawTarget = null;
        if (!LuoxiaBow.drawing(p)) {
            if (now < luoxiaNextDrawTick || !BasicAttackSystem.canAttackNow(p, PlayerDataProvider.get(p))) return;
            boolean instant = LuoxiaBow.hasInstantSweetSpot(p);
            if (a.luoxiaBowInput(p, LuoxiaBow.PRESS, 0).accepted()) {
                if (use == BowUse.PRESSURE) pressureDrawTarget = focus.id;
                luoxiaDrawStartedTick = now;
                luoxiaSweetEnteredTick = instant ? now : -1;
                // All tiers try to hit the window. Reaction, tracking and actual aim decide the result.
                luoxiaSweetHoldTicks = switch (difficulty) { case HARD -> 1; case NORMAL -> 2; case EASY -> 4; };
            }
            return;
        }
        if (luoxiaSweetEnteredTick < 0 && LuoxiaBow.inSweetSpot(p)) luoxiaSweetEnteredTick = now;
        if (luoxiaSweetEnteredTick >= 0 && now - luoxiaSweetEnteredTick >= luoxiaSweetHoldTicks
                && isAimAligned(p, aim, farming ? 10 : 18)) {
            boolean released = releaseBow(p, a, now);
            if (released && use == BowUse.PRESSURE) pressure.fired(p, now);
        } else if (now - luoxiaDrawStartedTick >= 48) {
            cancelBow(p, a); // avoid shooting into the ground when the target evades the turn
        }
    }

    private boolean releaseBow(ServerPlayer p, AiActionGateway a, long now) {
        boolean released = a.luoxiaBowInput(p, LuoxiaBow.RELEASE, 0).accepted();
        resetLuoxiaDraw();
        luoxiaNextDrawTick = now + switch (difficulty) { case HARD -> 3; case NORMAL -> 4; case EASY -> 6; };
        return released;
    }

    private void cancelBow(ServerPlayer p, AiActionGateway a) {
        if (hero == CharacterType.LUOXIA && LuoxiaBow.drawing(p)) {
            a.luoxiaBowInput(p, LuoxiaBow.CANCEL, 0);
            resetLuoxiaDraw();
        }
    }

    private void resetLuoxiaDraw() {
        pressureDrawTarget = null;
        luoxiaDrawStartedTick = -1L;
        luoxiaSweetEnteredTick = -1L;
    }

    private void meleeIfClose(ServerPlayer p, double d, AiActionGateway a, long now) {
        double reach = p.entityInteractionRange();
        Vec3 aim = chest();
        double distance = p.getEyePosition().distanceTo(aim);
        if (distance > reach || d >= reach + 1.5 || !isAimAligned(p, aim, 19)) return;
        // The queued turn takes effect after combat. At extended reach the usual 12-degree
        // gate can miss even a stationary player and consume a full rejected-input retry.
        if (distance > BasicAttackSystem.MELEE_REACH && !extendedRayReaches(p, aim, reach)) return;
        melee(p, distance, a, now);
    }

    private boolean extendedRayReaches(ServerPlayer p, Vec3 aim, double reach) {
        // Project only the released track's horizontal lead. Do not query the live target.
        double feet = focus.lastKnownPos.y;
        double half = EntityTypes.PLAYER.getWidth() * .5;
        var body = new AABB(aim.x - half, feet, aim.z - half,
                aim.x + half, feet + EntityTypes.PLAYER.getHeight(), aim.z + half);
        Vec3 eye = p.getEyePosition();
        Vec3 end = eye.add(p.getLookAngle().scale(reach));
        return body.contains(eye) || body.clip(eye, end).isPresent()
                || BasicAttackAssist.enabled() && BasicAttackAssist.meleeConeContact(eye, end, false, reach,
                        body, reach > 4.5, BasicAttackAssist.DEFAULT_FRACTION) != null;
    }

    private boolean canSwing(ServerPlayer p, long now) {
        return now >= meleeRetryAfter && !p.isUsingItem() && p.getAttackStrengthScale(.5f) >= 1
                && BasicAttackSystem.canAttackNow(p, PlayerDataProvider.get(p));
    }

    private void melee(ServerPlayer p, double d, AiActionGateway a, long now) {
        if (screened || !canSwing(p, now)) return;
        if (!p.onGround() && p.fallDistance <= 0 && p.getDeltaMovement().y > .04 && d <= 3.15) return;
        Vec3 aim = farm != null ? farm.aim() : chest();
        if (d > 2.1 && !isAimAligned(p, aim, 12)) return;
        if (!a.meleeAttackBuffered(p).accepted()) {
            meleeRetryAfter = now + switch (difficulty) { case HARD -> 3; case NORMAL -> 5; case EASY -> 7; };
        }
    }

    private void mageAttack(ServerPlayer p, AiObservation obs, AiMicroEngine.Decision micro,
            double distance, AiActionGateway a, long now) {
        boolean outside = distance > MagicBullet.MAX_RANGE;
        if (outside && (!isAimAligned(p, chest(), 5) || !canPressure(p, obs, micro, MagicBullet.MAX_RANGE, now))) return;
        if (magic(p, a) && outside) pressure.fired(p, now);
    }

    private static boolean magic(ServerPlayer p, AiActionGateway a) {
        return MagicBullet.remaining(p) <= 0 && BasicAttackSystem.canAttackNow(p, PlayerDataProvider.get(p))
                && a.basicAttack(p).accepted();
    }

    public static double placementMaxRange(CharacterType hero, int placementType) {
        return AiSkillPlacement.range(hero, placementType);
    }

    private Vec3 chest() {
        return predictedChest == null ? focus.lastKnownPos.add(0, 1, 0) : predictedChest;
    }

    private boolean aligned(ServerPlayer p, double distance) {
        double tolerance = switch (difficulty) { case EASY -> 22; case NORMAL -> 17; case HARD -> 14; };
        return isAimAligned(p, chest(), distance < 4 ? 24
                : AiCombatTiming.releaseAngle(difficulty, distance, tolerance));
    }

    private boolean ready(int slot) {
        return (readyMask & (1 << slot)) != 0;
    }

    private int readySkills(ServerPlayer p, PlayerData data, AiObservation obs, long now) {
        var self = obs.self();
        if (self.casting() || self.stunned() || self.silenced() || self.dashing()
                || AbilityRuntime.moving(p) || SkillChargeSystem.active(p) || now < skillRetryAfter) return 0;
        int gap = AiCombatTiming.spellGap(difficulty, obs, focus, retreat);
        if (now - lastCastTick < gap) return 0;
        int mask = 0;
        java.util.Map<String, Integer> ranks = null;
        for (int slot = 0; slot < 4; slot++) {
            if (slot == 1 && dashOnW() && now < dashRetryAfter) continue;
            boolean freeLeap = slot == 3 && hero == CharacterType.CHIXIAO && ChixiaoValor.hasUaRecast(p);
            if (!freeLeap && !self.skillReady(slot)) continue;
            if (hero == CharacterType.FENJUE && slot < 3 && FurnaceHeat.isOverheated(p)) continue;
            if ((self.rooted() || data.getBuff("g1_root") > 0) && mobility(slot)) continue;
            if (ranks == null) ranks = data.getSkillLevels();
            if (!(FirstGroupSkills.resolve(hero, slot, ranks) instanceof AbilitySkill skill)) continue;
            if (skill.needsPoint() && now < placementBackoffUntilTick || AbilityRuntime.inputRecoveryRemaining(p, skill) > 0) continue;
            if (!freeLeap && self.mana() < skill.manaCost(data.skillLevel(skill.getId()))) continue;
            mask |= 1 << slot;
        }
        return mask;
    }

    private boolean dashOnW() {
        return hero == CharacterType.CHIXIAO || hero == CharacterType.FENJUE;
    }

    private boolean mobility(int slot) {
        return switch (hero) {
            case CHIXIAO, FENJUE -> slot == 1 || slot == 3 && progression.build().ultimateId().endsWith("_ua");
            case TIANXING -> slot == 0;
            case LUOXIA -> slot == 1;
            default -> false;
        };
    }

    private boolean cast(ServerPlayer p, int slot, AiActionGateway actions, long now) {
        if (!actions.castSkill(p, slot).accepted()) {
            // A collision can still occur after the observation. Let movement change the
            // angle before trying W again, without delaying a parry or counterattack.
            if (slot == 1 && dashOnW()) dashRetryAfter = now + 10;
            else skillRetryAfter = now + 4;
            return false;
        }
        if (PlayerDataProvider.get(p).getPlacementType() != 0) selection.begin(now);
        else lastCastTick = now;
        if (hero == CharacterType.TIANXING && slot == 1) chargingArc = farm;
        if (visible(focus) && farm == null && support == null) {
            heldEnemy = focus.id;
            // The third heavy icicle uses the live reticle eight action ticks after the first.
            holdAimThrough = now + (hero == CharacterType.HANZE && slot == 0 ? 8 : 1);
            if (hero == CharacterType.LUOXIA && slot == 0) {
                lastMarkTarget = focus.id;
                markArrival = now + (long) Math.ceil(p.position().distanceTo(focus.lastKnownPos)
                        / (LuoxiaRework.DUSK_MARK_SPEED * HeroProjectileTuning.SPEED));
            }
        }
        return true;
    }
}
