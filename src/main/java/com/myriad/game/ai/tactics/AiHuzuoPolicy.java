package com.myriad.game.ai.tactics;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.TwinQ;
import com.myriad.game.duel.Duels;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Hu Zuo sets up a mark and pulls. Hu Wei takes the relay only with a viable entry and exit. */
final class AiHuzuoPolicy extends AiHeroPolicy {
    private static final int Q = 0, W = 1, E = 2, R = 3, SWAP = 4, HIT = 5, FOLLOW = 6;
    private static final double DART = TwinRules.DART_SPEED / HeroProjectileTuning.SPEED;
    private static final MoveInput CROUCH = new MoveInput(0, 0, false, false, true);
    private long nextSkill, nextSwap, nextFollow, nextOpening, invitationUntil;
    private long lastQPress = -1;
    private final AiTwinOrders orders = new AiTwinOrders();
    private long lastWeiQ = -1, lastDart = -1;
    private boolean lunged;
    private UUID bladeTarget;
    private UUID invited;
    private double lastReserve;
    private boolean lastWei;
    private long partnerHitUntil;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.HUZUO, b, b ? "BBB" : "AAA",
                "strength", "defense", "speed", "cooldown", "movement_speed");
    }

    @Override double basicRange(Context c) {
        var t = TwinControls.read(c.player());
        return t != null && t.wei() ? TwinRules.BLADE_RANGE : TwinRules.DART_RANGE;
    }

    @Override void reset() {
        nextSkill = nextSwap = nextFollow = nextOpening = invitationUntil = 0;
        lastQPress = lastWeiQ = lastDart = -1;
        lastReserve = 0;
        lastWei = false;
        partnerHitUntil = 0;
        orders.reset();
        lunged = false;
        invited = bladeTarget = null;
    }

    @Override boolean needsFountain(ServerPlayer player, AiObservation obs) {
        var t = TwinControls.read(player);
        // Forced takeover can leave the healthy body back near spawn, far from the mask.
        // The normal recovery route walks the final stretch or channels a safe recall.
        return t != null && t.solo() && t.mask() != null && obs.self().pos().distanceToSqr(t.mask()) >= 49
                && obs.self().pos().distanceToSqr(obs.arena().ownFountain()) <= 75 * 75;
    }

    // The released body stays at the exchange point. Don't leave it mid-jump or on the edge
    // of a drop. Predict the last few ticks of coasting with no further movement input.
    private static boolean grounded(Context c) {
        if (!c.player().onGround()) return false;
        Vec3 feet = c.obs().self().pos();
        Vec3 drift = c.player().getDeltaMovement().multiply(2, 0, 2);
        return AbilityTargeting.supported(c.player(), feet) && AbilityTargeting.supported(c.player(), feet.add(drift));
    }

    @Override Plan decide(Context c) {
        var t = TwinControls.read(c.player());
        var self = c.obs().self();
        boolean hardDuel = c.difficulty() == AiDifficulty.HARD && Duels.fighting() && Duels.participant(c.player().getUUID());
        if (hardDuel && t != null) {
            if (lastWei != t.wei() || t.partner() == null) partnerHitUntil = 0;
            else if (t.reserve() < lastReserve) partnerHitUntil = c.now() + 16;
            lastWei = t.wei();
            lastReserve = t.reserve();
        }
        if (t == null || self.stunned() || self.dashing() || AbilityRuntime.moving(c.player())) return idle();
        if (self.casting() || AbilityRuntime.winding(c.player()) != null) return c.enemy() ? track(t.wei() ? 0 : TwinRules.ROPE_SPEED) : idle();
        if (!t.free()) return idle().move(MoveInput.NONE);
        if (t.solo() && t.mask() != null && !c.enemy() && !c.incoming() && c.safe(t.mask())) {
            double distance = self.pos().distanceTo(t.mask());
            if (distance < 1.9) return idle().move(MoveInput.NONE);
            if (distance < 7 && !c.retreat()) {
                return watch(t.mask().add(0, 1, 0)).move(new MoveInput(1, 0, false, false, false));
            }
        }
        if (t.ordering()) return orders.pending(c, t);
        boolean staged = orders.returning(c, t);
        if (staged && c.wingSite() == null) {
            double saving = AiMacroPlanner.distanceToLane(c.obs(), self.pos())
                    - AiMacroPlanner.distanceToLane(c.obs(), t.partner());
            if (saving >= 9 && t.canSwap() && grounded(c) && !c.player().isShiftKeyDown()
                    && c.now() >= nextSwap && self.pos().distanceToSqr(t.partner()) <= 40 * 40)
                return custom(SWAP, null).move(MoveInput.NONE);
            staged = t.positioning() || saving >= 9 && t.canSwap();
        }
        if (!staged && c.wingSite() != null) {
            Plan setup = orders.stageReturn(c, t);
            if (setup != null) return setup;
        }
        // Following has its own route and recovery. Never brake or swap backwards to escort it.
        boolean follow = t.canFollow() && c.now() >= nextFollow && !self.rooted();
        boolean exposedPartner = follow && t.partner() != null && Duels.fighting()
                && Duels.elapsed() >= 1000
                && t.partner().subtract(com.myriad.game.duel.DuelArena.center()).horizontalDistance()
                        > Duels.radius() - 2;
        boolean unsafe = follow && (exposedPartner || t.unavailable() || t.blocked()
                || !AiSkillPlacement.safeEngage(c.obs(), t.partner(), false));
        if (unsafe || !staged && follow && !c.enemy() && !c.incoming()) return follow(c);
        boolean skill = c.now() >= nextSkill && !self.silenced();
        boolean swap = t.canSwap() && c.now() >= nextSwap && !c.player().isShiftKeyDown()
                && self.pos().distanceTo(t.partner()) <= (c.difficulty() == AiDifficulty.HARD ? 25 : 10)
                && grounded(c);
        boolean threat = c.enemy() && c.distance() <= 5 || c.incoming();
        if (hardDuel && swap && coverPartner(c, t)) return custom(SWAP, null).move(MoveInput.NONE);
        if (c.retreat() || threat && self.hpRatio() < .34) {
            Plan out = retreat(c, t, swap, skill, threat);
            if (out != null) return out;
            if (c.retreat()) return follow && t.positioning() ? follow(c) : idle();
        }
        if (c.enemy()) {
            Plan duel = duel(c, t, swap, skill, threat, hardDuel);
            if (duel != null) return duel;
        }
        if (skill && c.farm() != null && c.farm().kind() == AiFarmTarget.Kind.CAMP
                && c.difficulty() != AiDifficulty.EASY && !c.incoming() && !c.retreat()
                && c.obs().visibleEnemies().isEmpty()) {
            Plan camp = clearCamp(c, t);
            if (camp != null) return camp;
        }
        // The farm selector accounts for the outer surface of large camps and structures.
        if (t.canAttack() && (c.farm() != null || c.distance() <= basicRange(c))) {
            return customShot(HIT, t.wei() ? 0 : DART);
        }
        Plan stage = orders.begin(c, t);
        if (stage != null) return stage;
        if (follow && c.enemy() && !threat && !orders.keep(c, t) && self.pos().distanceToSqr(t.partner()) > 25)
            return follow(c);
        if (c.farm() != null && t.wei() && swap && t.reserve() > .53 && c.distance() > TwinRules.BLADE_RANGE
                && t.partner().distanceTo(c.aim()) <= TwinRules.DART_RANGE && c.safe(t.partner())) return custom(SWAP, null).move(MoveInput.NONE);
        return c.target() ? track(t.wei() ? 0 : DART) : idle();
    }

    /** The team planner has already selected a visible camp. Keep mana for the next fight. */
    private Plan clearCamp(Context c, TwinControls t) {
        var self = c.obs().self();
        if (!t.wei() && landPaper(c, t, c.aim())) return custom(W, null);
        if (self.manaRatio() < .35 || self.hpRatio() < .40) return null;
        if (c.ready(Q) && !t.secondQ()) {
            if (!t.wei()) return customShot(Q, TwinRules.ROPE_SPEED);
            if (!self.rooted() && c.distance() < TwinRules.WEI_Q_DASH_RANGE
                    && c.safe(c.aim().multiply(1, 0, 1).add(0, self.pos().y, 0))) return customShot(Q, 0);
        }
        if (t.wei() || c.difficulty() != AiDifficulty.HARD || self.manaRatio() < .50) return null;
        if (c.majorB() && c.ready(E) && c.distance() < TwinRules.MASK_RADIUS) return custom(E, null);
        if (c.ready(W) && self.skillReady(W) && t.runner() == null && c.distance() > 3)
            return customShot(W, 0);
        return null;
    }

    private static boolean landPaper(Context c, TwinControls t, Vec3 target) {
        Vec3 runner = t.runner();
        return runner != null && c.ready(W) && runner.distanceTo(target) < TwinRules.PAPER_RADIUS - .25
                && c.safe(runner);
    }

    /** Only spend the handoff if the new body can fight from its actual landing point. */
    private boolean coverPartner(Context c, TwinControls t) {
        if (c.retreat() || !c.enemy() || t.reserve() <= .30 || c.incoming()) return false;
        // Keep the landing strike and the refreshed lunge before reacting to a hit on the reserve.
        if (t.wei() && c.now() - lastWeiQ <= 22) return false;
        var prompts = c.obs().ownerHints().twins();
        boolean finishRelay = !t.wei() && t.reserve() <= .48 && c.focus().id.equals(invited)
                && prompts != null && prompts.markTicks() > c.now() - c.obs().tick();
        boolean underFire = c.now() < partnerHitUntil && !t.canAttack() && !c.ready(Q)
                && c.now() - lastQPress > 15;
        double hp = c.obs().self().hpRatio();
        boolean pressed = hp < .42 && t.reserve() > hp + .16;
        double reach = t.wei() ? TwinRules.DART_RANGE : TwinRules.WEI_Q_DASH_RANGE;
        return (pressed || underFire || finishRelay) && t.partner().distanceTo(c.focus().lastKnownPos) <= reach
                && c.safe(t.partner());
    }

    @Override Plan pressureBasic(Context c, double speed) {
        var twin = TwinControls.read(c.player());
        if (twin == null || twin.wei() || !twin.canAttack() || !twin.free() || twin.solo()
                || twin.third() || twin.veiled() || twin.arriving() || c.incoming()) return null;
        // Don't spend the next in-range dart on a warning shot while closing on a live invitation.
        if (c.difficulty() == AiDifficulty.HARD && c.enemy() && c.focus().id.equals(invited)
                && (invitationUntil > c.now() || lastDart >= 0 && c.now() - lastDart <= 18)) return null;
        return customShot(HIT, speed);
    }

    private Plan follow(Context c) {
        return c.player().isShiftKeyDown() ? custom(FOLLOW, null) : idle().move(CROUCH);
    }

    private Plan duel(Context c, TwinControls t, boolean swap, boolean skill, boolean threat, boolean hardDuel) {
        var self = c.obs().self();
        var enemy = c.focus();
        boolean chase = hardDuel && enemy.role.isRanged();
        // In Solo Hu Wei can hunt the visible melee attacker without a partner.
        if (hardDuel && !enemy.role.isRanged() && t.solo() && t.wei() && skill && t.canUlt() && c.ready(R)
                && !self.rooted() && c.distance() <= TwinRules.WEI_Q_DASH_RANGE + TwinRules.BLADE_RANGE
                && c.safe(enemy.lastKnownPos)) return custom(R, null);
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean fight = c.commit() || peel;
        double d = c.distance();
        // The recast icon is target-dependent. Never reuse it across a swap or a newer Q press.
        boolean second = !t.wei() && c.obs().tick() > lastQPress && !self.skillReady(Q) && !self.rooted()
                && c.obs().ownerHints().twinQ() == TwinQ.PULL;
        var prompts = c.obs().ownerHints().twins();
        boolean hard = c.difficulty() == AiDifficulty.HARD;
        boolean liveMark = prompts != null && prompts.markTicks() > c.now() - c.obs().tick();
        // A third dart can set up the same relay. Require a newly released mark timer
        // on our intended contact, never inspect the server's mark-to-victim map.
        boolean newDartMark = hard && !t.wei() && lastDart >= 0 && c.obs().tick() > lastDart
                && c.now() - lastDart <= 18 && liveMark && c.obs().tick() + prompts.markTicks() >= lastDart + TwinRules.MARK_TICKS;
        if ((second || newDartMark) && enemy.id.equals(invited) && liveMark)
            invitationUntil = c.obs().tick() + prompts.markTicks();
        boolean marked = enemy.id.equals(invited) && invitationUntil > c.now() && liveMark;
        if (hard && prompts != null && prompts.finaleTicks() > c.now() - c.obs().tick()
                && t.third() && t.canAttack() && d <= basicRange(c)) return customShot(HIT, t.wei() ? 0 : DART);
        Vec3 toward = enemy.lastKnownPos.subtract(self.pos()).multiply(1, 0, 1).normalize();
        // Easy opens with a dart in reach. Normal pulls into an arrival strike.
        // Hard spends the mark on the lunge and keeps the refreshed cast for a second hit.
        if (easy && !t.wei() && !marked && !second && t.canAttack() && d <= TwinRules.DART_RANGE)
            return customShot(HIT, DART);
        boolean relay = !easy && fight && !peel && !c.incoming() && self.hpRatio() > .4 && !t.solo();
        boolean weave = hard && relay;
        if (!t.wei() && skill) {
            if (c.ready(Q) && d < 10.7) return customShot(Q, TwinRules.ROPE_SPEED);
            if (second && enemy.id.equals(invited) && fight && d > TwinRules.ROPE_STOP_DISTANCE + .1) return custom(Q, null);
        }
        // Wait for the delayed impact before starting the 30-tick ultimate or spending W.
        // The ordinary weapon has its own independent clock and can fire in the gap.
        if (relay && !t.wei() && lastDart >= 0 && c.now() - lastDart < 15 && enemy.id.equals(invited)
                && !marked && !second && !enemy.crowdControlled)
            return t.canAttack() && d <= TwinRules.DART_RANGE ? customShot(HIT, DART) : track(DART);
        if (!t.wei() && swap && fight && t.reserve() > .48
                && t.partner().distanceTo(enemy.lastKnownPos) <= (easy ? TwinRules.BLADE_RANGE : TwinRules.WEI_Q_DASH_RANGE + 1e-6)
                && (marked && (!second || d <= TwinRules.ROPE_STOP_DISTANCE + .1)
                    || d < TwinRules.BLADE_RANGE && !t.canAttack() && (!weave || AiHeroCombatRouter.effectiveLife(enemy) < .3)) && c.safe(t.partner())) {
            return custom(SWAP, null).move(MoveInput.NONE);
        }
        // A retreating carry can leave both weapons behind. Take over a staged partner
        // with a clear approach even when the first dart missed.
        if (chase && !t.wei() && swap && fight && !second && !c.ready(Q) && d > TwinRules.DART_RANGE
                && t.reserve() > .48 && t.partner().distanceTo(enemy.lastKnownPos) < Math.min(d - 1, 8)
                && c.safe(t.partner())) return custom(SWAP, null).move(MoveInput.NONE);
        // On a laugh mark, spend the lunge first so that the relay immediately refunds it.
        // Take the landing basic between lunges, then put a cry mark on the same opponent.
        boolean lunge = t.wei() && skill && fight && d <= TwinRules.WEI_Q_DASH_RANGE + 1e-6 && c.ready(Q)
                && !self.rooted() && c.safe(self.pos().add(toward.scale(TwinRules.WEI_Q_DASH_RANGE)));
        if (hard && lunge && marked && t.arriving() && c.now() - lastWeiQ > 10) return customShot(Q, 0);
        // On the next exchange Q may still be cooling down. Veil before the first slash.
        if (weave && t.wei() && !lunged && !lunge && t.canAttack() && d <= TwinRules.BLADE_RANGE
                && skill && !t.veiled() && c.ready(W) && self.manaRatio() > .4 && c.now() - lastWeiQ > 16)
            return custom(W, null);
        if (t.wei() && fight && t.canAttack() && (marked && d <= t.arrivalRange()
                || enemy.id.equals(bladeTarget) && c.now() - lastWeiQ <= 16 && d <= TwinRules.BLADE_RANGE)
                && c.safe(enemy.lastKnownPos)) return customShot(HIT, 0);
        if (hard && lunge && enemy.id.equals(bladeTarget) && c.now() - lastWeiQ <= 22 && !liveMark)
            return customShot(Q, 0);
        // Spend a ready blade before giving control back. In particular, the third
        // slash after Opening is often the next source of a cry mark.
        if (weave && t.wei() && lunged && t.canAttack() && d <= TwinRules.BLADE_RANGE)
            return customShot(HIT, 0);
        // Normal waits a full relay lockout. Hard starts the return in time for the flight.
        if (t.wei() && swap && relay && enemy.id.equals(bladeTarget) && liveMark && !marked
                && c.now() - lastWeiQ >= (hard ? 34 : 50) && t.reserve() > .48
                && t.partner().distanceTo(enemy.lastKnownPos) <= TwinRules.DART_RANGE && c.safe(t.partner()))
            return custom(SWAP, null).move(MoveInput.NONE);
        if (weave) {
            if (lunge && !t.veiled()) return customShot(Q, 0);
            if (t.canAttack() && d <= basicRange(c)) return customShot(HIT, t.wei() ? 0 : DART);
            if (t.wei() && enemy.id.equals(bladeTarget) && c.now() - lastWeiQ < 15
                    && !enemy.crowdControlled && d <= TwinRules.WEI_Q_DASH_RANGE) return track(0);
        }
        if (!skill) return null;
        if (!t.solo() && t.partner() != null && t.canUlt() && c.ready(R) && self.skillReady(R) && fight) {
            int rank = self.skillLevels()[R];
            if (!c.ultimateB() && !self.rooted() && c.now() >= nextOpening && t.canPosition()
                    && d <= 7 + rank - .1 && t.reserve() > .28 && c.safe(enemy.lastKnownPos)
                    && t.partner().distanceTo(enemy.lastKnownPos) <= 14 + 2 * rank - .2
                    && (enemy.crowdControlled || marked || peel || d < 4 || easy)
                    && (!weave || enemy.crowdControlled || t.wei() || !marked || c.now() - lastDart >= 15)
                    && !insideTarget(c) && firstInLine(c)) return customShot(R, 0);
            // Peeling can still use the paper screen before an approaching enemy enters the circle.
            if (c.ultimateB() && self.pos().distanceToSqr(t.partner()) <= 400
                    && (d <= TwinRules.STAGE_RADIUS || peel && d < 6)
                    && (c.incoming() || self.hpRatio() < .72 || c.obs().visibleEnemies().size() > 1)) {
                return custom(R, null);
            }
        }
        if (t.wei()) {
            if (t.canAttack() && d <= TwinRules.BLADE_RANGE && (t.third() || t.veiled())) return customShot(HIT, 0);
            if (lunge) return customShot(Q, 0);
            if (fight && c.ready(W) && d > 3.4 && d < (chase ? 11 : 7) && !t.veiled()) return custom(W, null);
            if (!c.majorB() && fight && c.ready(E) && !self.rooted() && d > 5 && d < (chase ? 10 : 7.6)
                    && !easy && t.bridgeEnd() == null && c.safe(self.pos().add(toward.scale(5)))) return customShot(E, 0);
            if (swap && t.reserve() > .4 && d > 4.4 && !t.veiled() && !c.ready(Q)
                    && t.partner().distanceTo(enemy.lastKnownPos) < 8 && c.safe(t.partner())) return custom(SWAP, null).move(MoveInput.NONE);
        } else {
            if (!easy && fight && !c.incoming() && self.hpRatio() > .4 && landPaper(c, t, enemy.lastKnownPos))
                return custom(W, null);
            // Use the staged body as an E anchor only if the actual stop (one block short)
            // opens a basic attack. Keep the bridge for disengagement when merely poking.
            if (hard && c.commit() && !c.majorB() && !self.rooted() && !threat && !marked
                    && !second && (lastQPress < 0 || c.now() - lastQPress > 20)
                    && !t.positioning() && orders.keep(c, t) && c.ready(E) && d > TwinRules.DART_RANGE
                    && self.pos().distanceTo(t.partner()) <= 9 && c.safe(t.partner())) {
                Vec3 stop = t.partner().add(self.pos().subtract(t.partner()).normalize());
                if (stop.distanceTo(enemy.lastKnownPos) <= TwinRules.DART_RANGE && c.safe(stop))
                    return custom(E, t.partner().add(0, 1, 0));
            }
            // On a poke, keep the original disguise even when the target is outside the pulse.
            boolean disguise = !fight && t.partner() != null && self.pos().distanceToSqr(t.partner()) <= 625;
            if (c.majorB() && c.ready(E) && (d <= TwinRules.MASK_RADIUS || disguise) && (threat || peel || marked))
                return custom(E, null);
            if (hard && !c.majorB() && fight && !marked && !second && !self.rooted() && c.ready(E)
                    && d > TwinRules.DART_RANGE && d < 8.8 && self.hpRatio() > .55
                    && firstInLine(c) && c.safe(enemy.lastKnownPos)) return customShot(E, 0);
            if ((!weave || c.passiveB()) && c.ready(W) && self.skillReady(W) && threat && !t.veiled() && self.manaRatio() > .28) {
                return customShot(W, 0);
            }
        }
        return null;
    }

    private Plan retreat(Context c, TwinControls t, boolean swap, boolean skill, boolean threat) {
        var self = c.obs().self();
        Vec3 out = c.escape();
        if (skill && c.difficulty() == AiDifficulty.HARD && c.ultimateB() && !self.rooted()
                && !self.skillReady(R) && out.lengthSqr() > .5) {
            // Swap with a decoy before leaving a wounded real body next to the pursuer.
            Vec3 escape = null;
            double best = 2.5;
            for (Vec3 paper : t.curtainPapers()) {
                double gain = paper.subtract(self.pos()).dot(out);
                if (gain <= best || !c.safe(paper)
                        || c.enemy() && paper.distanceTo(c.focus().lastKnownPos) < c.distance() + 1) continue;
                escape = paper;
                best = gain;
            }
            if (escape != null) return custom(R, escape.add(0, 1, 0));
        }
        if (swap && t.reserve() > self.hpRatio() + .16 && t.partner().subtract(self.pos()).dot(out) > .8
                && c.safe(t.partner())) return custom(SWAP, null).move(MoveInput.NONE);
        if (!skill || !threat) return null;
        if (!t.wei() && t.solo() && t.canUlt() && c.ready(R) && !t.veiled()) return custom(R, null);
        if (t.wei() && c.ready(W) && !t.veiled()) return custom(W, null);
        if (c.difficulty() != AiDifficulty.EASY && c.ready(E) && !self.rooted()) {
            if (!c.majorB()) {
                Vec3 end = t.wei() ? t.bridgeEnd() : t.partner();
                if (end == null && t.wei()) end = self.pos().add(out.scale(5));
                if (end != null && end.subtract(self.pos()).dot(out) > 1.75
                        && end.distanceToSqr(self.pos()) < 81 && c.safe(end)) {
                    return custom(E, end.add(0, 1, 0)).move(MoveInput.NONE);
                }
            } else if (t.wei() && out.lengthSqr() > .5 && c.safe(self.pos().add(out.scale(3)))) {
                Vec3 forward = new Vec3(-out.z, 0, out.x);
                return custom(E, self.eyePos().add(forward)).afterMove(MoveInput.NONE);
            }
        }
        if (!t.wei() && c.ready(W) && out.lengthSqr() > .5) {
            Vec3 runner = t.runner();
            if (runner != null && runner.subtract(self.pos()).dot(out) > 1.5 && c.safe(runner)) return custom(W, null);
            if (runner == null && self.skillReady(W)) return custom(W, self.eyePos().add(out));
        }
        return null;
    }

    @Override int customSlot(int code) { return code == HIT ? BASIC : code <= R ? code : CUSTOM; }

    @Override boolean custom(Context c, AiActionGateway actions, int code) {
        if (code >= AiTwinOrders.PRESS) return orders.act(c, actions, code);
        var body = TwinControls.read(c.player());
        boolean third = code == HIT && body != null && body.third() && c.enemy()
                && c.difficulty() == AiDifficulty.HARD;
        boolean ok = actions.twinInput(c.player(), code == FOLLOW ? SWAP : code);
        if (ok && third) {
            if (body.wei()) bladeTarget = c.focus().id;
            else {
                lastDart = c.now();
                invited = c.focus().id;
            }
        }
        // The server can still reject a moved target or a blocked partner. Allow a new angle
        // before trying the same ultimate again, without holding back the other buttons.
        if (!ok && code == R && !c.ultimateB()) nextOpening = c.now() + 14;
        if (code == SWAP) nextSwap = c.now() + 10;
        if (ok && code == SWAP) {
            orders.completeTransfer();
            // After a body change, wait for the new HUD before interpreting Q as a second press.
            lastQPress = c.now();
            lunged = false;
            if (invitationUntil <= c.now()) invited = null;
        }
        if (code == FOLLOW) nextFollow = c.now() + 20;
        if (ok && code == Q) {
            lastQPress = c.now();
            if (TwinControls.read(c.player()).wei() && c.enemy()) {
                bladeTarget = c.focus().id;
                lastWeiQ = c.now();
                lunged = true;
                invitationUntil = 0;
            }
        }
        if (code <= R) {
            nextSkill = c.now() + switch (c.difficulty()) { case EASY -> 8; case NORMAL -> 5; case HARD -> 3; };
            if (ok && code == Q && c.enemy() && AbilityRuntime.winding(c.player()) != null
                    && !TwinControls.read(c.player()).wei()) {
                lastDart = c.now();
                invited = c.focus().id;
                invitationUntil = 0;
            }
        }
        return ok;
    }
}
