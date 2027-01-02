package com.myriad.game.ai.tactics;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.character.skills.jie.JieState;
import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiReactionBuffer.TrackedEnemy;
import com.myriad.game.ai.engine.AiTacticalBrain.HeroCombatPlugin.AimAndMoveOverride;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.tactics.AiHeroPolicy.Context;
import com.myriad.game.ai.tactics.AiHeroPolicy.Plan;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntPredicate;
import net.minecraft.world.phys.Vec3;

/**
 * Single-consumption combat decisions. Selection uses delayed reports plus the owner's own state.
 * The gateway alone may resolve a hit. Facing, charge and placement span multiple actual ticks.
 */
final class AiPolicyExecutor {
    private final CharacterType hero;
    private final AiProgressionManager progression;
    private final AiHeroPolicy policy;
    private final long[] retryAt = new long[4];
    private long lastCast = -1_000_000L;
    private long basicRetry;
    private final AiPressureShot pressure = new AiPressureShot();
    private boolean pressuring;
    private Context current;
    private Plan plan;
    private Vec3 aim;
    private Plan held;
    private UUID heldTarget;
    private AiFarmTarget heldFarm;
    private final AiSkillPlacement.Selection selection = new AiSkillPlacement.Selection();
    private boolean defensive;
    private Vec3 intendedPoint;

    AiPolicyExecutor(CharacterType hero, AiProgressionManager progression) {
        this.hero = hero;
        this.progression = progression;
        policy = progression.policy;
    }

    void reset() {
        policy.reset();
        pressure.reset();
        pressuring = false;
        Arrays.fill(retryAt, 0);
        lastCast = -1_000_000L;
        basicRetry = 0;
        current = null;
        plan = null;
        clearHold();
    }

    private void clearHold() {
        held = null;
        heldTarget = null;
        heldFarm = null;
        intendedPoint = null;
        selection.reset();
    }

    private static boolean busy(ServerPlayer player) {
        return SkillChargeSystem.active(player) || AbilityRuntime.channeling(player)
                || !AbilityRuntime.preparingSkill(player).isEmpty();
    }

    UUID lockedTarget(ServerPlayer player) {
        if (held != null && !selection.active() && !busy(player)) clearHold();
        return heldTarget;
    }

    boolean targetingCamp() {
        return current != null && current.farm() != null && current.farm().kind() == AiFarmTarget.Kind.CAMP;
    }

    boolean wantsJumpCrit() {
        return current != null && !current.retreat() && plan.slot() == AiHeroPolicy.BASIC
                && VanillaMeleeAttack.usesVanilla(hero) && current.target()
                && (current.farm() == null || current.farm().kind() != AiFarmTarget.Kind.STRUCTURE);
    }

    AimAndMoveOverride prepare(ServerPlayer player, PlayerData data, AiObservation obs, AiReactionBuffer memory,
            AiMicroEngine.Decision micro, long now, TrackedEnemy focus, boolean retreat,
            boolean commit, AiMacroPlanner.Directive directive, boolean allowPressure, String raidSite, boolean securing) {
        pressuring = false;
        int type = data.getPlacementType();
        if (selection.active() && type == 0) clearHold();
        var ready = new Readiness(player, data, obs, now,
                AiCombatTiming.spellGap(memory.difficulty(), obs, focus, retreat));
        String wingSite = directive == AiMacroPlanner.Directive.CLEAR_WING_CAMP && !securing ? raidSite : null;
        var c = new Context(player, obs, micro, now, memory.difficulty(),
                progression.build(), focus, null, retreat, commit, ready, wingSite);
        if(hero==CharacterType.KEHENG&&type==0&&held==null&&!securing){
            focus=AiKehengPolicy.choose(memory,focus,c);
            c=new Context(player,obs,micro,now,memory.difficulty(),progression.build(),focus,null,retreat,commit,ready, wingSite);
        }
        AiFarmTarget farm = chooseFarm(c, directive, raidSite, securing);
        if (farm != null) c = new Context(player, obs, micro, now, c.difficulty(),
                c.build(), focus, farm, retreat, false, ready, wingSite);
        current = c;
        if (type != 0) {
            plan = held == null ? AiHeroPolicy.idle() : held;
            aim = intendedPoint;
            return aim == null ? AimAndMoveOverride.NONE : override(c, 1);
        }

        plan = policy.decide(c);
        if (farm != null && farm.kind() == AiFarmTarget.Kind.MINION && plan.targeted() && plan.slot() >= 0
                && directive != AiMacroPlanner.Directive.DEFEND_BASE && !ready.recasting(plan.slot())
                && !AiCombatTiming.affordClear(hero, data, obs, c.difficulty(), plan.slot())) {
            plan = AiHeroPolicy.basic(0);
        }
        // Keep the reticle on the original victim until release. A legal recast or custom
        // gesture still takes precedence, including cutting a channel short to retreat.
        if (held != null && held.targeted() && (plan.slot() == AiHeroPolicy.BASIC
                || plan.slot() == AiHeroPolicy.IDLE && plan.point() == null && !plan.targeted())) {
            plan = AiHeroPolicy.track(held.speed()).move(plan.moveOverride());
        }
        if (allowPressure && c.enemy() && !retreat && held == null && plan.targeted()
                && (plan.slot() == AiHeroPolicy.BASIC || plan.slot() == AiHeroPolicy.IDLE)
                && now >= basicRetry && !player.isUsingItem() && !busy(player)) {
            // A chosen spell, rescue or chain always wins. The conservative
            // farming distances remain unchanged; use the actual weapon here.
            double reach = rangedReach(c);
            if (reach > 0 && pressure.ready(obs, focus, micro, directive, reach, now)) {
                Plan shot = plan.slot() == AiHeroPolicy.BASIC ? plan : policy.pressureBasic(c, plan.speed());
                if (shot != null) {
                    plan = shot;
                    pressuring = true;
                }
            }
        }
        double flight = plan.speed() > 0 ? plan.speed() * HeroProjectileTuning.SPEED : 100;
        aim = plan.point();
        if (plan.targeted()) {
            aim = c.aim();
            Vec3 eye = plan.origin() != null ? plan.origin() : player.getEyePosition();
            if (c.enemy()) {
                double height = plan.speed() <= 0 && c.distance() < 5 ? 1.25 : 1;
                // A returning dart must clear the floor after passing through a nearby target.
                if (hero == CharacterType.HUZUO && plan.slot() == AiHeroPolicy.CUSTOM
                        && policy.customSlot(plan.code()) == AiHeroPolicy.BASIC && plan.speed() > 0) height = 1.25;
                aim = memory.predictedAimPoint(focus.id, eye, focus.lastKnownPos.add(0, height, 0),
                        focus.lastKnownVel, flight);
            }
            if (hero == CharacterType.YIKE && c.enemy() && (plan.slot() == 0
                    || plan.slot() == AiHeroPolicy.IDLE && held != null && held.slot() == 0)) {
                aim = AiYikePolicy.throughPrism(c, aim);
            }
            if (aim != null && plan.origin() != null) {
                // Remote control uses the operator's angles but the deployed weapon's muzzle.
                aim = player.getEyePosition().add(aim.subtract(eye));
            }
        }
        if (plan.slot() >= 0 && c.ready(plan.slot()) && aim != null) {
            var skill = ready.skill(plan.slot());
            if (skill.needsPoint() && !ready.recasting(plan.slot())) {
                Vec3 feet = plan.targeted() ? new Vec3(aim.x, c.enemy() ? focus.lastKnownPos.y
                        : aim.y - (obs.self().role().isRanged() ? .8 : 1.15), aim.z) : aim;
                if (c.enemy() && !retreat && plan.beneficiary() == null) {
                    feet = AiSkillPlacement.coverGroup(hero, 100 + skill.index(), obs, c.difficulty(), focus, feet);
                }
                double range = AiSkillPlacement.placementRange(player, 100 + skill.index());
                aim = AiSkillPlacement.groundAim(player.position(), feet, range);
            }
        }
        return override(c, flight);
    }

    private AimAndMoveOverride override(Context c, double flight) {
        boolean enemy = plan.targeted() && c.enemy();
        return new AimAndMoveOverride(aim, Vec3.ZERO, flight, enemy, plan.moveOverride(),
                enemy ? c.focus().id : null);
    }

    private AiFarmTarget chooseFarm(Context c, AiMacroPlanner.Directive directive, String raidSite, boolean securing) {
        boolean elevatedSkySafe = c.obs().self().pos().y >= 90.0
                && com.myriad.game.GameManager.skyBattle() != null
                && c.obs().visibleEnemies().stream().noneMatch(e ->
                        Math.abs(e.pos().y - c.obs().self().pos().y) <= 5.0
                        && e.pos().distanceToSqr(c.obs().self().pos()) <= 12.0 * 12.0);
        if ((c.retreat() && !elevatedSkySafe) || heldTarget != null || JieState.isolated(c.player())) return null;
        if (hero == CharacterType.YIKE && c.enemy()
                && com.myriad.character.skills.yike.YikeStance.active(c.player())) return null;
        if (heldFarm != null) {
            Vec3 point = heldFarm.releasedAim(c.obs(), directive, raidSite);
            if (point == null) return null;
            return new AiFarmTarget(heldFarm.kind(), point, c.obs().self().pos().distanceTo(point),
                    heldFarm.waveClear(), heldFarm.targetId());
        }
        double distance = c.distance();
        boolean protect = c.micro() != null && (c.micro().stance() == AiMicroEngine.Stance.PEEL_ALLY
                && distance <= 14 || c.micro().stance() == AiMicroEngine.Stance.ENGAGE
                && distance <= 10.5 && (c.commit() || c.focus().crowdControlled));
        return AiFarmTarget.choose(c.obs(), hero, c.difficulty(), directive, distance,
                c.focus() == null ? 1 : AiHeroCombatRouter.effectiveLife(c.focus()), protect,
                policy.basicRange(c), policy.clearRange(c),
                point -> AiPerceptionBuilder.clearRay(c.player().level(), c.player(), point), raidSite, securing);
    }

    /** Some authoritative Q validators inspect a marked enemy's current position or life.
     * Decide from the owner's prompt only. The actual press can still fail on the server. */
    private boolean canRecast(AbilityRuntime.Cast cast, AiObservation obs) {
        var skill = cast.skill;
        if (hero == CharacterType.YINZHE && skill.index() == 4) return obs.ownerHints().venomJump();
        if (skill.slot() == 0) {
            if (hero == CharacterType.JIE) return cast.data.getBuff("jie_hook_recast") > 0;
            if (hero == CharacterType.QINUO || hero == CharacterType.HUZUO) return false;
        }
        return skill.recastAvailable(cast);
    }

    /** A single decision can check a slot many times or none at all while travelling.
     * Resolve just the requested slots, sharing one defensive copy of this frame's ranks. */
    private final class Readiness implements IntPredicate {
        private final ServerPlayer player;
        private final PlayerData data;
        private final AiObservation obs;
        private final long now;
        private final int gap;
        private Map<String, Integer> ranks;
        private int checked, ready, recasts;

        Readiness(ServerPlayer player, PlayerData data, AiObservation obs, long now, int gap) {
            this.player = player;
            this.data = data;
            this.obs = obs;
            this.now = now;
            this.gap = gap;
        }

        @Override public boolean test(int slot) {
            int bit = 1 << slot;
            if ((checked & bit) == 0) {
                checked |= bit;
                if (available(slot)) ready |= bit;
            }
            return (ready & bit) != 0;
        }

        boolean recasting(int slot) { return (recasts & (1 << slot)) != 0; }

        AbilitySkill skill(int slot) {
            if (ranks == null) ranks = data.getSkillLevels();
            return (AbilitySkill) FirstGroupSkills.resolve(hero, slot, ranks);
        }

        private boolean available(int slot) {
            if (now < retryAt[slot] || data.getPlacementType() != 0) return false;
            AbilitySkill skill = skill(slot);
            if (skill == null || !skill.baseAvailable() && data.skillLevel(skill.getId()) <= 0
                    && !JieState.innerKey(player, skill)) return false;
            if (!skill.canCastWhileControlled() && (obs.self().stunned() || obs.self().silenced())) return false;
            if(hero==CharacterType.KEHENG && com.myriad.character.skills.keheng.KehengState.busy(player,skill.index()))return false;
            var cast = AbilityRuntime.context(player, skill);
            if (canRecast(cast, obs)) {
                if (SkillChargeSystem.active(player) && !skill.recastDuringChannel()) return false;
                if ((obs.self().rooted() && !skill.recastWhileRooted()
                        || AbilityRuntime.moving(player) && !skill.recastWhileMoving())) return false;
                recasts |= 1 << slot;
                return true;
            }
            if (now - lastCast < gap && !(skill.canCastWhileControlled() && obs.self().isCrowdControlled())) return false;
            if (!skill.cooldownReady(cast) && !TrainingMode.isNoCooldown(player)) return false;
            if (data.getMana() < skill.manaCost(cast) && !TrainingMode.isNoMana(player)) return false;
            return AbilityRuntime.canStartManualCast(player, skill);
        }
    }

    void act(ServerPlayer player, AiActionGateway actions, long now) {
        Context c = current;
        current = null;
        if (c == null || c.player() != player || c.now() != now) return;
        if (PlayerDataProvider.get(player).getPlacementType() != 0) {
            confirm(c, actions);
            return;
        }
        int slot = plan.slot();
        if (slot == AiHeroPolicy.IDLE || plan.targeted() && aim == null) return;
        // Motion consumes the submitted keys after combat. On a conflict let that step run,
        // then decide afresh next tick so a retreat or loss of sight can cancel the dash.
        if (plan.alignKeys() && !directionReady(player, plan)) return;
        // The final yaw can still differ from the planned ray after this tick's capped turn.
        if (plan.alignKeys() && hero == CharacterType.JIE
                && !AiJiePolicy.safeOverrun(c, Vec3.directionFromRotation(0, player.getYRot()))) return;
        if (pressuring) {
            if (!AiPressureShot.canRelease(player, c.focus().id)) return;
        } else if (plan.targeted() && c.enemy() && !AiPerceptionBuilder.mayCommitTarget(player, c.focus().id)) return;
        if (aim != null) {
            double tolerance = c.distance() <= 4 ? 22 : c.farm() != null ? 9
                    : switch (c.difficulty()) { case EASY -> 21; case NORMAL -> 16; case HARD -> 13; };
            if (plan.targeted() && c.enemy() && plan.speed() > 0) {
                tolerance = AiCombatTiming.releaseAngle(c.difficulty(), c.distance(), tolerance);
            }
            if (pressuring) tolerance = Math.min(5, tolerance);
            if (!AiSkillPlacement.isAimAligned(player, aim, tolerance)) return;
        }
        if (!policy.aligned(c,plan))return;
        if (slot == AiHeroPolicy.CUSTOM) {
            int mapped = policy.customSlot(plan.code());
            boolean accepted = policy.custom(c, actions, plan.code());
            if (mapped >= AiHeroPolicy.BASIC) {
                AiMatchTelemetry.recordAction(player.getUUID(), mapped < 0 ? "basic" : "skill",
                        mapped, accepted, accepted ? "" : "gesture_rejected");
                if (accepted && mapped >= 0) lastCast = now;
            }
            if (accepted) {
                if (pressuring) pressure.fired(player, now);
                policy.accepted(c, plan);
            } else if (pressuring) basicRetry = now + retryDelay(c);
        } else if (slot == AiHeroPolicy.BASIC) {
            basic(c, actions);
        } else if (c.ready(slot)) {
            if (!actions.castSkill(player, slot).accepted()) {
                retryAt[slot] = now + retryDelay(c);
                return;
            }
            if (PlayerDataProvider.get(player).getPlacementType() != 0) {
                hold(c);
                selection.begin(now);
                intendedPoint = aim;
                defensive = c.retreat();
            } else accepted(c);
        }
    }

    private static boolean directionReady(ServerPlayer player, Plan plan) {
        var keys = player.getLastClientInput();
        if (!keys.forward() && !keys.backward() && !keys.left() && !keys.right()) return true;
        var move = plan.moveOverride();
        return keys.forward() == (move.forward() > .05f) && keys.backward() == (move.forward() < -.05f)
                && keys.left() == (move.strafe() > .05f) && keys.right() == (move.strafe() < -.05f);
    }

    private void hold(Context c) {
        held = plan;
        heldTarget = plan.targeted() && c.enemy() ? c.focus().id : null;
        heldFarm = plan.targeted() ? c.farm() : null;
    }

    private void accepted(Context c) {
        lastCast = c.now();
        clearHold();
        if (busy(c.player())) hold(c);
        policy.accepted(c, plan);
    }

    private double rangedReach(Context c) {
        return switch (hero) {
            case XUANCHEN, YUNSHENG -> MagicBullet.MAX_RANGE;
            case KEHENG -> com.myriad.character.skills.keheng.KehengBasic.RANGE;
            case YIKE -> YikeBasicAttack.RANGE;
            case QINUO, HUZUO -> policy.basicRange(c);
            default -> 0;
        };
    }

    private void basic(Context c, AiActionGateway actions) {
        ServerPlayer p = c.player();
        if (c.now() < basicRetry || !c.target() || c.obs().self().stunned() || busy(p)
                || p.isUsingItem() || !BasicAttackSystem.canAttackNow(p, PlayerDataProvider.get(p))) return;
        double margin = c.farm() == null || hero == CharacterType.JIE ? 0 : switch (c.farm().kind()) {
            case CRAB -> 1.85; case CAMP -> .6; default -> 0;
        };
        double range = c.enemy() ? rangedReach(c) : 0;
        if (range <= 0) range = policy.basicRange(c);
        if (!pressuring && c.distance() > range + margin) return;
        boolean melee = VanillaMeleeAttack.usesVanilla(hero);
        if (melee) {
            if (p.getAttackStrengthScale(.5f) < 1 || !p.onGround() && p.fallDistance <= 0
                    && p.getDeltaMovement().y > .04 && c.distance() <= 3.15) return;
            if (c.farm() != null && c.farm().kind() == AiFarmTarget.Kind.MINION
                    && AiTerritorySafety.meleeScreened(c.obs(), aim, policy.basicRange(c))) return;
        } else if (BasicAttackSystem.cooldownRemaining(p) > 0) return;
        var result = melee ? actions.meleeAttackBuffered(p) : actions.basicAttack(p);
        if (result.accepted()) {
            if (pressuring) pressure.fired(p, c.now());
            policy.accepted(c, plan);
        } else basicRetry = c.now() + retryDelay(c);
    }

    private static int retryDelay(Context c) {
        return switch (c.difficulty()) { case HARD -> 3; case NORMAL -> 5; case EASY -> 7; };
    }

    private void confirm(Context c, AiActionGateway actions) {
        var player = c.player();
        var data = PlayerDataProvider.get(player);
        var skill = FirstGroupSkills.node(hero.getId(), data.getPlacementType() - 100);
        boolean valid = skill != null && plan.slot() == skill.slot()
                && (!c.retreat() || defensive) && (heldTarget == null
                        || c.enemy() && AiPerceptionBuilder.mayCommitTarget(player, heldTarget))
                && (heldFarm == null || c.farm() != null);
        boolean landing = skill != null && skill.requiresStandingPoint();
        var result = selection.step(player, c.obs(), actions, c.now(), valid ? aim : null, landing, false,
                point -> (!landing || c.safe(point)) && (plan.beneficiary() == null
                        || AiSkillPlacement.covers(c.obs(), plan.beneficiary(), point,
                                skill.previewRadius(AbilityRuntime.context(player, skill)))));
        switch (result.status()) {
            case WAITING -> { }
            case CONFIRMED -> accepted(c);
            case CANCELLED -> {
                if (skill != null) retryAt[skill.slot()] = result.retryAt();
                clearHold();
            }
        }
    }
}
