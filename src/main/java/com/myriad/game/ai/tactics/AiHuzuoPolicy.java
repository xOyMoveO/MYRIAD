package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.TwinQ;
import java.util.UUID;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/** Hu Zuo sets up a mark and pulls. Hu Wei takes the relay only with a viable entry and exit. */
final class AiHuzuoPolicy extends AiHeroPolicy {
    private static final int Q = 0, W = 1, E = 2, R = 3, SWAP = 4, HIT = 5, FOLLOW = 6, RELAY = 7;
    private static final double DART = TwinRules.DART_SPEED / HeroProjectileTuning.SPEED;
    private static final MoveInput CROUCH = new MoveInput(0, 0, false, false, true);
    private long nextSkill, nextSwap, nextFollow, invitationUntil;
    private long lastQPress = -1;
    private long pacingTick = -1, rendezvousUntil, partnerSince, lastPartnerTick;
    private Vec3 partnerAnchor;
    private float pace;
    private UUID invited;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.HUZUO, b, b ? "BBB" : "AAA",
                "strength", b ? "movement_speed" : "speed", "cooldown", "defense",
                b ? "speed" : "movement_speed");
    }

    @Override double basicRange(Context c) {
        var t = TwinControls.read(c.player());
        return t != null && t.wei() ? TwinRules.BLADE_RANGE : TwinRules.DART_RANGE;
    }

    @Override void reset() {
        nextSkill = nextSwap = nextFollow = invitationUntil = 0;
        lastQPress = pacingTick = -1;
        rendezvousUntil = partnerSince = lastPartnerTick = 0;
        partnerAnchor = null;
        invited = null;
    }

    @Override boolean needsFountain(AiHeroPlayer player, AiObservation obs) {
        var t = TwinControls.read(player);
        // Forced takeover can leave the healthy body back near spawn, far from the mask.
        // The normal recovery route walks the final stretch or channels a safe recall.
        return t != null && t.solo() && t.mask() != null && obs.self().pos().distanceToSqr(t.mask()) >= 49
                && obs.self().pos().distanceToSqr(obs.arena().ownFountain()) <= 75 * 75;
    }

    @Override MoveInput travel(MoveInput step, long now) {
        if (pacingTick != now || step.sneak() || step.forward() <= 0) return step;
        // Preserve the navigator's step-up and heading, even while matching a slower partner.
        float scale = step.jump() ? 1 : pace;
        return new MoveInput(step.forward() * scale, step.strafe() * scale, step.jump(), false, false);
    }

    private static boolean nearbyEnemy(Context c, TwinControls t) {
        for (var enemy : c.obs().visibleEnemies()) {
            if (enemy.pos().distanceToSqr(c.obs().self().pos()) < 26 * 26
                    || enemy.pos().distanceToSqr(t.partner()) < 20 * 20) return true;
        }
        return false;
    }

    // The released body stays at the exchange point. Don't leave it mid-jump or on the edge
    // of a drop. Predict the last few ticks of coasting with no further movement input.
    private static boolean grounded(Context c) {
        if (!c.player().onGround()) return false;
        Vec3 feet = c.obs().self().pos();
        Vec3 drift = c.player().getDeltaMovement().multiply(2, 0, 2);
        return AbilityTargeting.supported(c.player(), feet) && AbilityTargeting.supported(c.player(), feet.add(drift));
    }

    /** Cross a difficult step with one body at a time. The blocked icon can arrive forty ticks
     * after progress stops, by which time the lead body may already be out of short-swap range. */
    private Plan march(Context c, TwinControls t) {
        Vec3 partner = t.partner();
        if (partner == null || c.target() || c.micro() == null || c.micro().stance() != Stance.POKE
                || c.micro().protectAllyId() != null || c.micro().moveGoal() == null
                || nearbyEnemy(c, t) || c.incoming()) {
            rendezvousUntil = 0;
            partnerAnchor = null;
            return null;
        }
        Vec3 self = c.obs().self().pos();
        double gap = self.distanceToSqr(partner);
        boolean trailing = self.subtract(partner).dot(c.micro().moveGoal().subtract(self)) > 0;
        // F leaves the leading body on hold. Let the rescued one cross first, so following
        // doesn't send the leader straight back into the same obstacle.
        if (c.now() < rendezvousUntil && !trailing && gap > 16 && !t.following()) return idle();
        rendezvousUntil = 0;
        if (!trailing || gap < 25 || gap > 625 || !t.following() && !t.blocked()) {
            partnerAnchor = null;
            return null;
        }
        if (partnerAnchor == null || c.now() != lastPartnerTick + 1 || partner.distanceToSqr(partnerAnchor) > .36) {
            partnerAnchor = partner;
            partnerSince = c.now();
        }
        lastPartnerTick = c.now();
        if ((t.blocked() || c.now() - partnerSince >= 9) && gap >= 49
                && !c.player().isShiftKeyDown() && c.now() >= nextSwap
                && t.canSwap() && t.reserve() > .53 && c.obs().self().hpRatio() > .53
                && AiSkillPlacement.safeEngage(c.obs(), partner, false) && grounded(c)) {
            return custom(RELAY, null).move(MoveInput.NONE);
        }
        // Sprint and fountain haste can outrun a walking body even at 80% input. Adjust for
        // our own speed, and stop slowing down if neither a swap nor progress is possible.
        if (!c.player().horizontalCollision && c.now() - partnerSince < 80) {
            pace = (float) Math.clamp(.085 / c.player().getAttributeValue(Attributes.MOVEMENT_SPEED), .25, .95);
            pacingTick = c.now();
        }
        return null;
    }

    @Override Plan decide(Context c) {
        var t = TwinControls.read(c.player());
        var self = c.obs().self();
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
        Plan march = march(c, t);
        if (march != null) return march;
        // A swap, reunion or blocked path leaves the other body on hold. Resume even while
        // returning safely, before another farm shot can take the second half of Shift+F.
        boolean follow = t.canFollow() && c.now() >= nextFollow && !self.rooted();
        boolean exposedPartner = follow && com.myriad.game.duel.Duels.fighting()
                && com.myriad.game.duel.Duels.elapsed() >= 1000
                && t.partner().subtract(com.myriad.game.duel.DuelArena.center()).horizontalDistance()
                        > com.myriad.game.duel.Duels.radius() - 2;
        if (exposedPartner || follow && !c.enemy() && !c.incoming()) return follow(c);
        boolean skill = c.now() >= nextSkill && !self.silenced();
        boolean swap = t.canSwap() && c.now() >= nextSwap && !c.player().isShiftKeyDown()
                && self.pos().distanceToSqr(t.partner()) < 100 && grounded(c);
        boolean threat = c.enemy() && c.distance() <= 5 || c.incoming();
        if (c.retreat() || threat && self.hpRatio() < .34) {
            Plan out = retreat(c, t, swap, skill, threat);
            if (out != null) return out;
            if (c.retreat()) return idle();
        }
        if (c.enemy()) {
            Plan duel = duel(c, t, swap, skill, threat);
            if (duel != null) return duel;
        }
        // The farm selector accounts for the outer surface of large camps and structures.
        if (t.canAttack() && (c.farm() != null || c.distance() <= (t.wei() ? TwinRules.BLADE_RANGE : TwinRules.DART_RANGE))) {
            return customShot(HIT, t.wei() ? 0 : DART);
        }
        if (follow && c.enemy() && !threat && self.pos().distanceToSqr(t.partner()) > 25) return follow(c);
        if (c.farm() != null && t.wei() && swap && t.reserve() > .53 && c.distance() > 3.2
                && t.partner().distanceToSqr(c.aim()) < 25 && c.safe(t.partner())) return custom(SWAP, null).move(MoveInput.NONE);
        return c.target() ? track(t.wei() ? 0 : DART) : idle();
    }

    @Override Plan pressureBasic(Context c, double speed) {
        var twin = TwinControls.read(c.player());
        if (twin == null || twin.wei() || !twin.canAttack() || !twin.free() || twin.solo()
                || twin.third() || twin.veiled() || twin.arriving() || c.incoming()) return null;
        return customShot(HIT, speed);
    }

    private Plan follow(Context c) {
        return c.player().isShiftKeyDown() ? custom(FOLLOW, null) : idle().move(CROUCH);
    }

    private Plan duel(Context c, TwinControls t, boolean swap, boolean skill, boolean threat) {
        var self = c.obs().self();
        var enemy = c.focus();
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean fight = c.commit() || peel;
        double d = c.distance();
        // The recast icon is target-dependent. Never reuse it across a swap or a newer Q press.
        boolean second = !t.wei() && c.obs().tick() > lastQPress && !self.skillReady(Q) && !self.rooted()
                && c.obs().ownerHints().twinQ() == TwinQ.PULL;
        if (!t.wei() && second && enemy.id.equals(invited)) invitationUntil = c.now() + 70;
        boolean marked = enemy.id.equals(invited) && invitationUntil > c.now();
        Vec3 toward = enemy.lastKnownPos.subtract(self.pos()).multiply(1, 0, 1).normalize();
        if (!t.wei() && skill) {
            if (c.ready(Q) && d < 10.7) return customShot(Q, TwinRules.ROPE_SPEED);
            if (second && marked && fight && d > 4.1) return custom(Q, null);
        }
        if (!t.wei() && swap && fight && t.reserve() > .48 && t.partner().distanceTo(enemy.lastKnownPos) < 6.2
                && (marked && (!second || d <= 4.1) || d < 3.2 && !t.canAttack()) && c.safe(t.partner())) {
            return custom(SWAP, null).move(MoveInput.NONE);
        }
        if (t.wei() && marked && t.arriving() && fight && d < 5 && t.canAttack()
                && c.safe(enemy.lastKnownPos)) return customShot(HIT, 0);
        if (!skill) return null;
        if (!t.solo() && t.partner() != null && t.canUlt() && c.ready(R) && self.skillReady(R) && fight) {
            if (!c.ultimateB() && !self.rooted() && d < 7.9 && t.reserve() > .28 && c.safe(enemy.lastKnownPos)
                    && t.partner().distanceTo(enemy.lastKnownPos) < 15.8 && (enemy.crowdControlled
                    || marked || peel || d < 4 || easy)) return customShot(R, 0);
            if (c.ultimateB() && self.pos().distanceToSqr(t.partner()) <= 400 && d < 6
                    && (c.incoming() || self.hpRatio() < .72 || c.obs().visibleEnemies().size() > 1)) {
                return custom(R, null);
            }
        }
        if (t.wei()) {
            if (t.canAttack() && d < 3 && (t.third() || t.veiled())) return customShot(HIT, 0);
            if (fight && d <= TwinRules.WEI_Q_DASH_RANGE + .25 && c.ready(Q) && !self.rooted()
                    && c.safe(self.pos().add(toward.scale(TwinRules.WEI_Q_DASH_RANGE)))) return customShot(Q, 0);
            if (fight && c.ready(W) && d > 3.4 && d < 7 && !t.veiled()) return custom(W, null);
            if (!c.majorB() && fight && c.ready(E) && !self.rooted() && d > 5 && d < 7.6
                    && !easy && t.bridgeEnd() == null && c.safe(self.pos().add(toward.scale(5)))) return customShot(E, 0);
            if (swap && t.reserve() > .4 && d > 4.4 && !t.veiled() && !c.ready(Q)
                    && t.partner().distanceTo(enemy.lastKnownPos) < 8 && c.safe(t.partner())) return custom(SWAP, null).move(MoveInput.NONE);
        } else {
            if (t.partner() != null && c.majorB() && c.ready(E) && self.pos().distanceToSqr(t.partner()) < 625
                    && (threat || peel || marked)) return custom(E, null);
            if (c.ready(W) && self.skillReady(W) && threat && !t.veiled() && self.manaRatio() > .28) {
                return customShot(W, 0);
            }
        }
        return null;
    }

    private Plan retreat(Context c, TwinControls t, boolean swap, boolean skill, boolean threat) {
        var self = c.obs().self();
        Vec3 out = c.escape();
        if (swap && t.reserve() > self.hpRatio() + .16 && t.partner().subtract(self.pos()).dot(out) > .8
                && c.safe(t.partner())) return custom(SWAP, null).move(MoveInput.NONE);
        if (!skill || !threat) return null;
        if (!t.wei() && t.solo() && t.canUlt() && c.ready(R) && !t.veiled()) return custom(R, null);
        if (t.wei() && c.ready(W) && !t.veiled()) return custom(W, null);
        if (c.ready(E) && !self.rooted()) {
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
        boolean ok = actions.twinInput(c.player(), code == FOLLOW || code == RELAY ? SWAP : code);
        if (code == SWAP || code == RELAY) nextSwap = c.now() + 10;
        if (ok && (code == RELAY || code == SWAP)) {
            // After a body change, wait for the new HUD before interpreting Q as a second press.
            lastQPress = c.now();
            if (invitationUntil <= c.now()) invited = null;
        }
        if (ok && code == RELAY) rendezvousUntil = c.now() + 75;
        if (code == FOLLOW) nextFollow = c.now() + 20;
        if (code == Q) lastQPress = c.now();
        if (code <= R) {
            nextSkill = c.now() + switch (c.difficulty()) { case EASY -> 8; case NORMAL -> 5; case HARD -> 3; };
            if (ok && code == Q && c.enemy() && AbilityRuntime.winding(c.player()) != null
                    && !TwinControls.read(c.player()).wei()) {
                invited = c.focus().id;
                invitationUntil = 0;
            }
        }
        return ok;
    }
}
