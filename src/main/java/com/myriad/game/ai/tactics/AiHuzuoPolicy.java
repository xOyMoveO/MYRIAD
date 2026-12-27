package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.engine.AiObservation.TwinQ;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Hu Zuo sets up a mark and pulls. Hu Wei takes the relay only with a viable entry and exit. */
final class AiHuzuoPolicy extends AiHeroPolicy {
    private static final int Q = 0, W = 1, E = 2, R = 3, SWAP = 4, HIT = 5, FOLLOW = 6;
    private static final double DART = .86 / HeroProjectileTuning.SPEED;
    private static final MoveInput CROUCH = new MoveInput(0, 0, false, false, true);
    private long nextSkill, nextSwap, nextFollow, invitationUntil;
    private long lastQPress = -1;
    private UUID invited;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.HUZUO, b, b ? "BBB" : "AAA",
                "strength", b ? "movement_speed" : "speed", "cooldown", "defense",
                b ? "speed" : "movement_speed");
    }

    @Override double basicRange(Context c) {
        var t = TwinControls.read(c.player());
        return t != null && t.wei() ? 3.15 : 5;
    }

    @Override void reset() {
        nextSkill = nextSwap = nextFollow = invitationUntil = 0;
        lastQPress = -1;
        invited = null;
    }

    @Override Plan decide(Context c) {
        var t = TwinControls.read(c.player());
        var self = c.obs().self();
        if (t == null || self.stunned() || self.dashing() || AbilityRuntime.moving(c.player())) return idle();
        if (self.casting() || AbilityRuntime.winding(c.player()) != null) return c.enemy() ? track(t.wei() ? 0 : 1.2) : idle();
        if (!t.free()) return idle().move(MoveInput.NONE);
        if (t.solo() && t.mask() != null && !c.enemy() && !c.incoming() && c.safe(t.mask())) {
            double distance = self.pos().distanceTo(t.mask());
            if (distance < 1.9) return idle().move(MoveInput.NONE);
            if (distance < 7 && !c.retreat()) {
                return watch(t.mask().add(0, 1, 0)).move(new MoveInput(1, 0, false, false, false));
            }
        }
        boolean skill = c.now() >= nextSkill && !self.silenced();
        boolean swap = t.canSwap() && c.now() >= nextSwap && !c.player().isShiftKeyDown()
                && self.pos().distanceToSqr(t.partner()) < 100;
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
        if (t.canAttack() && (c.farm() != null || c.distance() <= (t.wei() ? 3.15 : 5))) {
            return customShot(HIT, t.wei() ? 0 : DART);
        }
        // Swap leaves the previous body on hold. Restoring follow needs a real Shift+F input.
        if (t.canFollow() && c.now() >= nextFollow && !self.rooted()
                && (!c.enemy() || self.pos().distanceToSqr(t.partner()) > 25)) {
            return c.player().isShiftKeyDown() ? custom(FOLLOW, null) : idle().move(CROUCH);
        }
        if (!c.enemy() && t.wei() && swap && t.reserve() > .53 && c.safe(t.partner())
                && (c.farm() == null || c.distance() > 3.2)) return custom(SWAP, null);
        return c.target() ? track(t.wei() ? 0 : DART) : idle();
    }

    private Plan duel(Context c, TwinControls t, boolean swap, boolean skill, boolean threat) {
        var self = c.obs().self();
        var enemy = c.focus();
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean fight = c.commit() || peel;
        double d = c.distance();
        // The recast icon is target-dependent. Never reuse it across a swap or a newer Q press.
        boolean second = c.obs().tick() > lastQPress && !self.skillReady(Q) && !self.rooted()
                && c.obs().ownerHints().twinQ() == (t.wei() ? TwinQ.LEAP : TwinQ.PULL);
        if (!t.wei() && second && enemy.id.equals(invited)) invitationUntil = c.now() + 45;
        boolean marked = enemy.id.equals(invited) && invitationUntil > c.now();
        Vec3 toward = enemy.lastKnownPos.subtract(self.pos()).multiply(1, 0, 1).normalize();
        if (!t.wei() && skill) {
            if (c.ready(Q) && d < 10.7) return customShot(Q, 1.2);
            if (second && marked && fight && d > 3.2) return custom(Q, null);
        }
        if (!t.wei() && swap && fight && t.reserve() > .48 && t.partner().distanceTo(enemy.lastKnownPos) < 5.7
                && (marked && !second || d < 3.2 && !t.canAttack()) && c.safe(t.partner())) {
            return custom(SWAP, null);
        }
        if (t.wei() && marked && t.arriving() && fight && d < 5 && t.canAttack()
                && c.safe(enemy.lastKnownPos)) return customShot(HIT, 0);
        if (!skill) return null;
        if (!t.solo() && t.partner() != null && t.canUlt() && c.ready(R) && self.skillReady(R) && fight) {
            if (!c.alternate() && !self.rooted() && d < 7.9 && t.reserve() > .28 && c.safe(enemy.lastKnownPos)
                    && t.partner().distanceTo(enemy.lastKnownPos) < 15.8 && (enemy.crowdControlled
                    || marked || peel || d < 4 || easy)) return customShot(R, 0);
            if (c.alternate() && self.pos().distanceToSqr(t.partner()) <= 400 && d < 6
                    && (c.incoming() || self.hpRatio() < .72 || c.obs().visibleEnemies().size() > 1)) {
                return custom(R, null);
            }
        }
        if (t.wei()) {
            if (t.canAttack() && d < 3 && (t.third() || t.veiled())) return customShot(HIT, 0);
            double dash = second ? 3 : 4;
            if (fight && d <= dash + .25 && (c.ready(Q) || second) && !self.rooted()
                    && c.safe(self.pos().add(toward.scale(dash)))) return customShot(Q, 0);
            if (fight && c.ready(W) && d > 3.4 && d < 7 && !t.veiled()) return custom(W, null);
            if (!c.alternate() && fight && c.ready(E) && !self.rooted() && d > 5 && d < 7.6
                    && !easy && t.bridgeEnd() == null && c.safe(self.pos().add(toward.scale(5)))) return customShot(E, 0);
            if (swap && t.reserve() > .4 && d > 4.4 && !t.veiled() && !c.ready(Q)
                    && t.partner().distanceTo(enemy.lastKnownPos) < 8 && c.safe(t.partner())) return custom(SWAP, null);
        } else {
            if (t.partner() != null && c.alternate() && c.ready(E) && self.pos().distanceToSqr(t.partner()) < 625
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
                && c.safe(t.partner())) return custom(SWAP, null);
        if (!skill || !threat) return null;
        if (!t.wei() && t.solo() && t.canUlt() && c.ready(R) && !t.veiled()) return custom(R, null);
        if (t.wei() && c.ready(W) && !t.veiled()) return custom(W, null);
        if (c.ready(E) && !self.rooted()) {
            if (!c.alternate()) {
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
        boolean ok = actions.twinInput(c.player(), code == FOLLOW ? SWAP : code);
        if (code == SWAP) nextSwap = c.now() + 10;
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
