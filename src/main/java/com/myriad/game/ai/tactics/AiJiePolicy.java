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
import net.minecraft.world.phys.Vec3;

/** Moon Hook into a duel/three cuts, or a ranged seam folded across the enemy front. */
final class AiJiePolicy extends AiHeroPolicy {
    // RiftBarrier advances this many blocks per action tick without projectile tuning.
    private static final double WAVE_SPEED = 1.1 / HeroProjectileTuning.SPEED;
    private static final MoveInput FORWARD = new MoveInput(1, 0, false, false, false);
    private static final MoveInput BACK = new MoveInput(-1, 0, false, false, false);

    private UUID hookAim;
    private boolean pursuing;
    private long hookAt = -1000, riftAt = -1000, huntAt = -1000, waveAt = -1000;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.JIE, b, b ? "BBB" : "AAA",
                "strength", b ? "speed" : "cooldown", b ? "cooldown" : "defense", "movement_speed");
    }

    @Override String unlockOrder(boolean b) { return b ? "EQW" : "QEW"; }
    @Override String upgradeOrder(boolean b) { return "EQW"; }

    @Override void reset() {
        hookAim = null;
        pursuing = false;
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
            case 1 -> {
                riftAt = c.now();
                pursuing = !c.retreat() && c.enemy() && !c.incoming() && c.obs().self().hpRatio() > .55f;
            }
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
        if (JieState.outside(c.player())) return inRift(c, duel);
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
        boolean hard = c.difficulty() == AiDifficulty.HARD;
        boolean lastHit = c.focus().lastKnownHp + c.focus().lastKnownShield < c.focus().lastKnownMaxHp * .35f;
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean engage = duel || c.commit();
        double d = c.distance();
        boolean hook = data.getBuff("jie_hook_recast") > 0;
        boolean hunt = data.getBuff("jie_hunt_recast") > 0;
        boolean swing = d <= basicRange(c) && JieBlade.remaining(c.player()) == 0;
        if (hunt && c.ready(2) && c.now() - huntAt >= (easy ? 9 : hard ? 4 : 5)) {
            if (data.getBuff("jie_hunt_second") > 0) {
                Vec3 dir = c.focus().lastKnownPos.subtract(self.pos()).multiply(1, 0, 1).normalize();
                // E2 follows the movement keys. Do not step through a retreating frontline into a tower.
                if (self.rooted() && d <= 3.2) return shot(2, 0);
                double dashDist = Math.min(7.0, Math.max(0.0, d - .9));
                if (engage && !self.rooted() && d <= (easy ? 6 : 9.5)
                        && c.safe(self.pos().add(dir.scale(dashDist)))
                        && safeOverrun(c, dir)) {
                    return shot(2, 0).afterMove(FORWARD);
                }
            } else if (d <= 3.8) return shot(2, 0);
        }
        if (!c.majorB() && c.now() - huntAt <= 4) return track(0);
        if (swing && (wave && c.now() - waveAt >= 20 || data.getBuff("jie_crescent") > 0
                || data.getBuff("jie_third") > 0 || lastHit)) return strike(c);
        if (hook && c.ready(0) && !self.rooted() && c.focus().id.equals(hookAim)
                && engage && c.now() - hookAt >= (easy ? 14 : hard ? 5 : 7) && d < 13.5) {
            Vec3 back = c.focus().lastKnownPos.subtract(Vec3.directionFromRotation(0, c.focus().lastKnownYaw).scale(1.5));
            if (c.safe(back)) return cast(0);
        }
        if (c.ultimateB()) {
            // A seam lasts 50 ticks. Leave the 24-tick windup+collapse to resonate with the previous shot.
            long age = c.now() - waveAt;
            boolean seam = wave && age <= 24 && (!easy || age >= 10);
            // Mixed builds cannot make a seam. Use an exposed target without interrupting Moon Hunt.
            boolean opening = !hunt && engage && !c.majorB() && d >= 3 && d <= 7
                    && c.focus().lastKnownVel.horizontalDistanceSqr() < .04;
            boolean punish = hard && engage && !hunt && c.focus().recentOpening(c.now());
            if (c.ready(3) && d > 1.6 && d < 8.8 && (seam || c.focus().crowdControlled || peel || opening || punish)
                    && !c.incoming() && self.hpRatio() > .4f) {
                if (hard && !c.focus().crowdControlled) {
                    // Give the standard, visibility-gated aim predictor six ticks of lead before the walls lock.
                    return shot(3, d / (6 * HeroProjectileTuning.SPEED));
                }
                return shot(3, 0);
            }
        } else if (!hunt && !wave) {
            if (c.ready(3) && !JieState.isolated(c.player()) && !hook && d < 3.65 && !lastHit
                    && (engage || peel) && self.hpRatio() > (peel ? .42 : .56)
                    && !insideTarget(c)) return shot(3, 0);
        }
        if (phase && !easy && !hunt && !hook && !wave && engage && self.hpRatio() > .55f) {
            boolean approach = !c.passiveB() && d > 6.5 && d <= (hard ? 10 : 8)
                    && (lastHit || hard && (c.focus().recentOpening(c.now()) || c.alliedFollowUp(c.focus().lastKnownPos)));
            boolean trap = c.passiveB() && d < 3.25 && !c.ready(2)
                    && (!c.ready(0) || hard && c.focus().recentOpening(c.now()));
            if ((approach || trap) && AiSkillPlacement.safeEngage(c.obs(), c.focus().lastKnownPos, false))
                return cast(1);
        }
        if (c.majorB()) {
            if (!wave && c.ready(2) && d <= 10.5 && (!lastHit || d > 6.45 || !c.ready(0))) return cast(2);
        } else if (!hunt && c.ready(2) && d < 3.45) return shot(2, 0);
        if (c.ready(0) && !hook && d < 6.45 && firstInLine(c) && (!wave || peel || d < 4 || lastHit)) return shot(0, 0);
        if (phase && !hunt && !hook && !wave && !lastHit && (c.incoming() || pressure && self.hpRatio() < .45f)) {
            return cast(1);
        }
        if (!swing && d < 1.9 && !easy && !hunt) {
            Vec3 away = self.pos().subtract(c.focus().lastKnownPos).multiply(1, 0, 1).normalize();
            if (c.safe(self.pos().add(away))) return track(0).move(BACK);
        }
        return strike(c);
    }

    /** The victim may dodge after the last visible frame, leaving all seven blocks open. */
    static boolean safeOverrun(Context c, Vec3 direction) {
        var here = c.obs().self().pos();
        var end = here.add(direction.scale(7));
        return !c.obs().unsafeDash(end) && AiSkillPlacement.safeEngage(c.obs(), end, false);
    }

    private Plan inRift(Context c, boolean duel) {
        var self = c.obs().self();
        if (c.retreat() || self.hpRatio() <= .45f) pursuing = false;
        if (c.retreat() || PlayerDataProvider.get(c.player()).getBuff("jie_return") > 0) return idle();
        long elapsed = c.now() - riftAt;
        boolean hard = c.difficulty() == AiDifficulty.HARD;
        var cue = c.obs().ownerHints().riftCue();
        // This is a delayed, position-only cue. Never turn it into a target or a live track.
        boolean follow = pursuing && !duel && c.difficulty() != AiDifficulty.EASY;
        if (follow && cue != null
                && cue.tick() >= riftAt && c.now() - cue.tick() < (cue.ripple() ? 18 : 12)
                && elapsed < (hard ? 56 : 40)) {
            var delta = cue.point().subtract(self.pos()).multiply(1, 0, 1);
            double distance = delta.length();
            double stop = cue.ripple() ? 3.05 : 1.0;
            var next = self.pos().add(delta.normalize().scale(Math.min(.85, distance)));
            if (distance > stop && AiSkillPlacement.safeEngage(c.obs(), next, false)
                    && !c.obs().unsafeDash(next)) {
                var look = cue.point().add(0, 1, 0);
                boolean facing = Vec3.directionFromRotation(0, self.yaw()).dot(delta.normalize()) > .85;
                return watch(look).move(facing ? FORWARD : MoveInput.NONE);
            }
            if (distance <= stop && elapsed >= (hard ? 10 : 16) && c.ready(1)) return cast(1);
        }
        // Entry takes six ticks. Give one 16-tick pulse and the delayed observation time to arrive.
        int returnAfter = duel ? 9 : follow ? 30 : 21;
        if (elapsed >= returnAfter && c.ready(1)) return cast(1);
        return idle();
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
