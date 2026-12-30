package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.qinuo.OrbitRules.Gun;
import com.myriad.character.skills.qinuo.QinuoControls;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Mobile escort + armor, or staggered crossfire + fortress. Each weapon owns its firing clock. */
final class AiQinuoPolicy extends AiHeroPolicy {
    private static final int Q = 0, W = 1, E = 2, R = 3, RELOAD = 4, FIRE = 5, VOLLEY = 6;
    // OrbitShot integrates flight directly. The shared prediction layer applies the global multiplier.
    private static final double MARKER_SPEED = 2.6;
    private static final double BULLET = MARKER_SPEED / HeroProjectileTuning.SPEED;
    private static final double BEAM = 5 / HeroProjectileTuning.SPEED;
    private long nextDeploy, nextPilot, nextAbility, nextBoost, lastShot = -1000;
    private int reloads;
    private UUID intendedTarget;
    private long expectedImpact;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.QINUO, b, b ? "BBB" : "AAA",
                "strength", b ? "cooldown" : "speed", b ? "speed" : "movement_speed",
                b ? "movement_speed" : "cooldown", "defense");
    }

    @Override String unlockOrder(boolean b) { return b ? "WQE" : "QEW"; }
    @Override String upgradeOrder(boolean b) { return b ? "WQE" : "QEW"; }
    @Override double basicRange(Context c) {
        var view = QinuoControls.read(c.player());
        return view == null ? Gun.RAPID.range : view.range();
    }

    @Override void reset() {
        nextDeploy = nextPilot = nextAbility = nextBoost = 0;
        lastShot = -1000;
        reloads = 0;
        intendedTarget = null;
    }

    @Override Plan decide(Context c) {
        var q = QinuoControls.read(c.player());
        var self = c.obs().self();
        if (q == null || self.stunned() || self.dashing() || self.casting()) return idle();
        if (q.busy()) return q.mode() == 3 ? idle() : idle().move(MoveInput.NONE);
        if (q.mode() == 1 || q.mode() == 2 || q.mode() == 4) return pilot(c, q).move(MoveInput.NONE);
        if (q.mode() == 3) return armor(c, q);

        double d = c.distance();
        boolean danger = c.enemy() && d < 4.6 || c.incoming();
        if (!c.majorB() && danger && c.ready(E) && !self.rooted() && c.now() >= nextBoost
                && (!q.boosting() || q.energy() >= 20 && (c.retreat() || d < 3.4))) {
            var boost = escape(c, 5);
            if (boost != null) return boost;
        }
        if (!self.silenced()) {
            if (q.loading()) {
                // One latch per magazine. Beginners often let the full reload play out.
                double lead = switch (c.difficulty()) {
                    case HARD -> 3;
                    case NORMAL -> reloads % 4 == 2 ? -1 : 2;
                    case EASY -> reloads % 3 == 0 ? 1 : -1;
                };
                if (q.reloadLead() <= lead) return custom(RELOAD, null);
            } else if (!danger && !c.target() && q.rounds() * 2 <= q.rifle().capacity) {
                return custom(RELOAD, null);
            }
        }
        if (c.retreat() || !c.target()) return idle();
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean protect = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean fight = c.enemy() && (c.commit() || protect || danger);
        boolean canCast = !self.silenced() && c.now() >= nextAbility;
        if (canCast && c.enemy() && d <= 21.5) {
            if (c.ready(Q) && self.skillReady(Q)) return customShot(Q, BULLET);
            // The operator has no marked-target ID. Wait for the delayed frame at the estimated
            // impact time and try one follow-up on the intended visible target. The shot may miss.
            boolean reserve = !c.ultimateB() && c.ready(R) && q.energy() < 60 && q.energy() >= 40;
            if (c.focus().id.equals(intendedTarget) && c.obs().tick() >= expectedImpact
                    && c.now() < expectedImpact + 20 && !self.rooted() && !self.skillReady(Q)
                    && q.droneReady() && q.energy() >= 20 && !reserve && (!easy || d < 10)) {
                return custom(VOLLEY, null);
            }
        }
        if (canCast && fight && c.ready(R)) {
            if (!c.ultimateB() && q.usable() > 0 && d < 13
                    && (q.energy() >= 40 || danger || self.hpRatio() < .59)) return custom(R, null);
            if (c.ultimateB() && d <= 19 && q.canFortify()) return custom(R, null).move(MoveInput.NONE);
        }
        // Fire before moving the next drone. Repeated W presses otherwise starve the rifle.
        boolean fired = c.now() - lastShot <= 34;
        if (canCast && d >= 5 && d < 21 && (fired || q.loading() || d > q.range())
                && (c.enemy() || (c.ultimateB() || c.majorB()) && c.farm().waveClear())) {
            if (c.ready(W) && c.now() >= nextDeploy && q.canDeploy()
                    && (c.ultimateB() || c.majorB() || d > 12 && q.placed(0) == null && q.placed(1) == null)) {
                Vec3 forward = c.aim().subtract(self.pos()).multiply(1, 0, 1).normalize();
                Vec3 side = new Vec3(forward.z, 0, -forward.x);
                Vec3 flank = self.pos().add(forward.scale(3.8)).add(side.scale(q.selected() == 0 ? 4.4 : -4.4));
                if (c.safe(flank)) return custom(W, flank).move(MoveInput.NONE);
            }
            if ((c.majorB() || c.ultimateB()) && fight && !danger && d > 8 && c.now() >= nextPilot) {
                if (c.ultimateB() && q.core() != null && self.pos().distanceToSqr(q.core()) < 9 && c.clear(q.core().add(0,-1,0))) {
                    return custom(R, null).move(MoveInput.NONE);
                }
                if (c.majorB() && q.core() == null && c.ready(E) && (q.loading() || !c.ready(R) || !q.canDeploy())) {
                    int index = q.linkReady(1) ? 1 : q.linkReady(0) ? 0 : -1;
                    if (index >= 0) return custom(E, q.placed(index)).move(MoveInput.NONE);
                }
            }
        }
        return primary(c, q);
    }

    private Plan armor(Context c, QinuoControls q) {
        var self = c.obs().self();
        if (!self.silenced() && c.now() >= nextAbility) {
            // A low reserve can end armor before the timer. Do not assume a
            // particular rank or initial capacity, or queue a dash for after it breaks.
            boolean fragile = self.shield() < self.maxHealth() * .15 && self.hpRatio() < .70;
            if ((c.retreat() || c.incoming() && fragile) && q.armorDash()
                    && !self.rooted() && c.now() >= nextBoost) {
                var boost = escape(c, 6);
                if (boost != null) return boost;
            }
            if (c.enemy() && !c.retreat()) {
                if (q.duration() <= 26 && c.distance() < 17.8) return customShot(R, BEAM);
                if (q.derivedReady(W) && c.distance() < 3) return customShot(W, 0);
                if (q.derivedReady(Q) && c.distance() < 14.5) return customShot(Q, BEAM);
            }
        }
        return c.retreat() ? idle() : primary(c, q);
    }

    private Plan pilot(Context c, QinuoControls q) {
        if (c.obs().self().silenced()) return idle();
        boolean base = q.mode() == 4;
        // A clear gun ray says nothing about the unattended operator.
        boolean exposed = c.obs().nearDanger(c.obs().self().pos(), 1);
        for (var enemy : c.obs().visibleEnemies()) {
            if (!enemy.lineOfSight() || enemy.crowdControlled()) continue;
            var delta = c.obs().self().pos().subtract(enemy.pos());
            if (delta.lengthSqr() < 30 || delta.lengthSqr() < 64 && delta.dot(enemy.velocity()) > .6) exposed = true;
        }
        if (exposed || !c.enemy() || c.retreat() || c.incoming() || c.distance() < 5.5
                || !base && q.duration() < 93 || base && c.now() + 25 >= nextPilot) {
            return custom(E, null);
        }
        if (c.now() >= nextAbility && q.eye().distanceTo(c.aim()) < (base ? 21 : q.range())) {
            // Fortress shells detonate at the first block, so lower the aim by the chest offset.
            if (base && q.duration() < 25) return customShot(R, BULLET, q.eye().add(0, 1, 0));
            if (q.derivedReady(Q)) return customShot(Q, q.mode() == 1 ? BULLET : BEAM,
                    base ? q.eye().add(0, 1, 0) : q.eye());
        }
        return primary(c, q);
    }

    private static Plan primary(Context c, QinuoControls q) {
        double speed = q.mode() == 0 && q.rifle() == Gun.PIERCE ? BEAM : BULLET;
        // AiFarmTarget preflights the hitbox edge, which can be much closer than the aim point.
        if (!c.target() || !q.canFire() || c.enemy() && q.eye().distanceTo(c.aim()) > q.range() + .12) {
            return c.target() ? track(speed) : idle();
        }
        return customShot(FIRE, speed, q.eye());
    }

    @Override Plan pressureBasic(Context c, double speed) {
        var q = QinuoControls.read(c.player());
        if (q == null || !q.canFire()) return null;
        // Remote turrets are skills. Only the body can fire a basic, and
        // keep at least half the current magazine in reserve for real contact.
        if (q.mode() != 3 && (q.mode() != 0 || q.rounds() * 2 <= q.rifle().capacity)) return null;
        return customShot(FIRE, speed, q.eye());
    }

    private static Plan escape(Context c, int range) {
        Vec3 out = c.escape();
        if (out.lengthSqr() < .5 || !c.safe(c.obs().self().pos().add(out.scale(range)))) return null;
        return custom(E, c.obs().self().eyePos().add(out.scale(range))).afterMove(MoveInput.NONE);
    }

    @Override int customSlot(int code) {
        return switch (code) { case FIRE -> BASIC; case RELOAD -> CUSTOM; case VOLLEY -> Q; default -> code; };
    }

    @Override boolean custom(Context c, AiActionGateway actions, int code) {
        var q = QinuoControls.read(c.player());
        if (q == null) return false;
        int before = q.mode();
        if (code == VOLLEY) intendedTarget = null;
        boolean accepted = actions.qinuoInput(c.player(), code == VOLLEY ? Q : code);
        if (accepted && code == Q && before == 0 && c.enemy()) {
            intendedTarget = c.focus().id;
            expectedImpact = c.now() + 3 + (long) Math.ceil(q.eye().distanceTo(c.aim()) / MARKER_SPEED);
        }
        if (code == FIRE) {
            if (accepted) lastShot = c.now();
        } else if (code == RELOAD) {
            if (accepted && q.reloadLead() == Double.POSITIVE_INFINITY) reloads++;
        } else {
            nextAbility = c.now() + switch (c.difficulty()) { case EASY -> 8; case NORMAL -> 5; case HARD -> 3; };
            if (code == W && before == 0) nextDeploy = c.now() + (accepted ? 16 : 24);
            if (code == E && (before == 3 || !c.majorB())) nextBoost = c.now() + 14;
            if (before == 0 && (code == E && c.majorB() || code == R && q.core() != null)) {
                nextPilot = c.now() + (accepted ? 68 : 18);
            }
        }
        return accepted;
    }
}
