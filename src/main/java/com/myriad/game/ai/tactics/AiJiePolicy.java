package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.jie.JieBlade;
import com.myriad.character.skills.jie.JieState;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.player.PlayerDataProvider;
import java.util.UUID;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Moon Hook into a duel/three cuts, or a ranged seam folded across the enemy front. */
final class AiJiePolicy extends AiHeroPolicy {
    // RiftBarrier advances this many blocks per action tick without projectile tuning.
    private static final double WAVE_SPEED = 1.1 / HeroProjectileTuning.SPEED;
    private static final MoveInput FORWARD = new MoveInput(1, 0, false, false, false);
    private static final MoveInput BACK = new MoveInput(-1, 0, false, false, false);

    private UUID hookAim;
    private long hookAt = -1000, riftAt = -1000, huntAt = -1000, waveAt = -1000;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.JIE, b, b ? "BBB" : "AAA",
                "strength", b ? "cooldown" : "movement_speed", b ? "movement_speed" : "defense", b ? "defense" : "cooldown");
    }

    @Override String unlockOrder(boolean b) { return b ? "EQW" : "QEW"; }
    @Override String upgradeOrder(boolean b) { return "EQW"; }

    @Override void reset() {
        hookAim = null;
        hookAt = riftAt = huntAt = waveAt = -1000;
    }

    @Override void accepted(Context c, Plan p) {
        switch (p.slot()) {
            case BASIC -> {
                if (wave(c)) waveAt = c.now();
            }
            case 0 -> {
                hookAim = p.targeted() && c.enemy() ? c.focus().id : null;
                hookAt = c.now();
            }
            case 1 -> riftAt = c.now();
            case 2 -> huntAt = c.now();
        }
    }

    private static boolean wave(Context c) {
        return c.majorB() && PlayerDataProvider.get(c.player()).getBuff("jie_barrier_wave") > 0;
    }

    @Override double basicRange(Context c) {
        if (wave(c)) return 10.8;
        return PlayerDataProvider.get(c.player()).getBuff("jie_crescent") > 0 ? 4.5 : 3.5;
    }

    @Override double clearRange(Context c) {
        if (c.obs().self().manaRatio() < .45f) return 0;
        if (c.majorB() && c.ready(2) && !wave(c)) return 10;
        return c.ready(0) && PlayerDataProvider.get(c.player()).getBuff("jie_hook_recast") == 0 ? 6.3 : 0;
    }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        var data = PlayerDataProvider.get(c.player());
        boolean duel = data.getBuff("jie_master") > 0;
        if (JieState.outside(c.player())) {
            // Neither a stale body from before the transition nor an unseen target is attackable here.
            if (!c.retreat() && c.now() - riftAt >= (duel ? 9 : 21) && data.getBuff("jie_return") == 0
                    && c.ready(1)) return cast(1);
            return idle();
        }
        if (data.getBuff("jie_fold_lock") > 0) return c.enemy() ? track(0) : idle();
        boolean pressure = c.incoming() || c.enemy() && c.distance() <= 5;
        boolean phase = c.ready(1) && !self.rooted() && (!JieState.isolated(c.player())
                || duel && data.getBuff("jie_used") == 0);
        if (c.retreat()) {
            if (phase && (pressure || c.enemy() && c.distance() < 10)) return cast(1);
            return idle();
        }
        if (!c.target()) return idle();
        if (!c.enemy()) return JieState.isolated(c.player()) ? idle() : farm(c);

        boolean wave = wave(c);
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean lastHit = c.focus().lastKnownHp + c.focus().lastKnownShield < c.focus().lastKnownMaxHp * .35f;
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean engage = duel || c.commit();
        double d = c.distance();
        boolean hook = data.getBuff("jie_hook_recast") > 0;
        boolean hunt = data.getBuff("jie_hunt_recast") > 0;
        boolean swing = d <= basicRange(c) && JieBlade.remaining(c.player()) == 0;
        if (hunt && c.ready(2) && c.now() - huntAt >= (easy ? 9 : 5)) {
            if (data.getBuff("jie_hunt_second") > 0) {
                Vec3 dir = c.focus().lastKnownPos.subtract(self.pos()).multiply(1, 0, 1).normalize();
                // E2 follows the movement keys. Do not step through a retreating frontline into a tower.
                if (self.rooted() && d <= 3.2) return shot(2, 0);
                double dashDist = Math.min(7.0, Math.max(0.0, d - .9));
                if (engage && !self.rooted() && d <= 9.5 && c.safe(self.pos().add(dir.scale(dashDist)))) {
                    return shot(2, 0).afterMove(FORWARD);
                }
            } else if (d <= 3.8) return shot(2, 0);
        }
        if (!c.majorB() && c.now() - huntAt <= 4) return track(0);
        if (swing && (wave && c.now() - waveAt >= 20 || data.getBuff("jie_crescent") > 0
                || data.getBuff("jie_third") > 0 || lastHit)) return strike(c);
        if (hook && c.ready(0) && !self.rooted() && c.focus().id.equals(hookAim)
                && engage && c.now() - hookAt >= (easy ? 14 : 7) && d < 13.5) {
            Vec3 back = c.focus().lastKnownPos.subtract(Vec3.directionFromRotation(0, c.focus().lastKnownYaw).scale(1.5));
            if (c.safe(back)) return cast(0);
        }
        if (c.ultimateB()) {
            // A seam lasts 50 ticks. Leave the 24-tick windup+collapse to resonate with the previous shot.
            boolean seam = wave && c.now() - waveAt <= 24;
            if (c.ready(3) && d > 1.6 && d < 8.8 && (seam || c.focus().crowdControlled || peel)
                    && !c.incoming() && self.hpRatio() > .4f) return shot(3, 0);
        } else if (!hunt) {
            if (c.ready(3) && !JieState.isolated(c.player()) && !hook && d < 3.65 && !lastHit
                    && (engage || peel) && self.hpRatio() > (peel ? .42 : .56)
                    && !insideDuelTarget(c)) return shot(3, 0);
        }
        if (c.majorB()) {
            if (!wave && c.ready(2) && d <= 10.5 && (!lastHit || d > 6.45 || !c.ready(0))) return cast(2);
        } else if (!hunt && c.ready(2) && d < 3.45) return shot(2, 0);
        if (c.ready(0) && !hook && d < 6.45 && firstHookTarget(c) && (!wave || peel || d < 4 || lastHit)) return shot(0, 0);
        if (phase && !hunt && !hook && !wave && !lastHit && (c.incoming() || pressure && self.hpRatio() < .45f)) {
            return cast(1);
        }
        if (!swing && d < 1.9 && !easy && !hunt) {
            Vec3 away = self.pos().subtract(c.focus().lastKnownPos).multiply(1, 0, 1).normalize();
            if (c.safe(self.pos().add(away))) return track(0).move(BACK);
        }
        return strike(c);
    }

    private static boolean firstHookTarget(Context c) {
        Vec3 from = c.obs().self().pos();
        Vec3 line = c.focus().lastKnownPos.subtract(from).multiply(1, 0, 1);
        double length = line.length();
        Vec3 direction = line.normalize();
        for (var body : c.obs().visibleEnemies()) {
            if (!body.id().equals(c.focus().id) && body.lineOfSight()
                    && inFront(from, direction, length, body.pos())) return false;
        }
        for (var unit : c.obs().objectives()) {
            if (unit.isMinion() && unit.health() > 0 && unit.faction() != c.obs().self().faction()
                    && inFront(from, direction, length, unit.pos())) return false;
        }
        return true;
    }

    private static boolean inFront(Vec3 from, Vec3 direction, double length, Vec3 body) {
        var offset = body.subtract(from);
        double along = offset.dot(direction);
        return along > 0 && along < length - .3 && Math.abs(offset.y) < 1.8
                && Math.abs(offset.x * direction.z - offset.z * direction.x) < .9;
    }

    private static boolean insideDuelTarget(Context c) {
        // Cast.target needs an entering face. Estimate the standing hitbox from released sight only.
        var center = c.focus().lastKnownPos.add(0, .9, 0);
        return AABB.ofSize(center, .6, 1.8, .6).inflate(.65).contains(c.obs().self().eyePos());
    }

    private Plan farm(Context c) {
        if (c.farm().kind() == AiFarmTarget.Kind.STRUCTURE) {
            // The wave filters out buildings. A normal crescent tests the center, not the near face.
            if (wave(c)) return idle();
            for (var objective : c.obs().objectives()) {
                if (objective.id().equals(c.farm().targetId()) && objective.pos().subtract(c.obs().self().pos())
                        .horizontalDistance() <= basicRange(c)) return basic(0);
            }
            return idle();
        }
        if (c.farm().waveClear() && c.distance() <= clearRange(c) && !wave(c)) {
            if (c.majorB() && c.ready(2)) return cast(2);
            if (c.ready(0) && c.distance() > basicRange(c)) return shot(0, 0);
        }
        return strike(c);
    }

    private static Plan strike(Context c) { return basic(wave(c) ? WAVE_SPEED : 0); }
}
