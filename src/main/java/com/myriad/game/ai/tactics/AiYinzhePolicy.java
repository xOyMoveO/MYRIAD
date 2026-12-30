package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.phys.Vec3;

/** Build poison with outer sweeps and the four-hit chain. Spend it on a pull, heal or execution. */
final class AiYinzhePolicy extends AiHeroPolicy {
    private static final int RELEASE_W = 6;
    private static final double HOOK_SPEED = 1 / HeroProjectileTuning.SPEED;
    private boolean pulling;
    private long lastLeap = -1;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.YINZHE, b, b ? "BBB" : "AAA",
                b ? "defense" : "strength", b ? "strength" : "speed", "movement_speed",
                b ? "speed" : "defense", "cooldown");
    }

    @Override String unlockOrder(boolean b) { return "QEW"; }
    @Override double clearRange(Context c) {
        return c.ready(0) && c.obs().self().manaRatio() > .39
                && PlayerDataProvider.get(c.player()).getBuff("yz_chain") == 0 ? 3.95 : 0;
    }
    @Override void reset() { pulling = false; lastLeap = -1; }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        var data = PlayerDataProvider.get(c.player());
        double d = c.distance();
        // Reticle and mature-host hit prompts belong to the same delayed frame as the target.
        var hints = c.obs().ownerHints();
        int layers = hints.venomLayers(), prompt = hints.venomAim();
        boolean deep = layers >= 10, mature = layers == 15;
        boolean transforming = data.getBuff("yz_ready") > 0;
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean shell = data.getBuff("yz_shell") > 0;
        boolean jump = hints.venomJump() && c.obs().tick() > lastLeap;
        boolean leapReady = !c.majorB() && c.ready(2) && (self.skillReady(2) || jump);
        boolean thrust = data.getBuff("yz_chain") > 0;
        if (data.getBuff("yz_hook") > 0) {
            if (pulling && (!c.retreat() || d > 4)) return c.enemy() ? track(HOOK_SPEED) : idle();
            return custom(RELEASE_W, null);
        }

        if (c.majorB() && c.ready(2)) {
            // Preserve an intact shell for its natural explosion. Shed it only to break a slow.
            if (shell && !easy && c.retreat() && AbilityRuntime.isSlowed(c.player())) return cast(2);
            if (!shell && (c.incoming() || c.enemy() && d <= 4.8 && (peel || c.commit() || self.hpRatio() < .68))) {
                return cast(2);
            }
        }
        boolean tap = c.enemy() && c.ready(1) && (prompt & 7) != 0 && layers > 0 && d <= 3.9;
        if (tap && (self.hpRatio() < .34 || c.retreat() && layers >= 5)) return shot(1, 0);
        if (c.retreat()) {
            if (leapReady && !self.rooted() && (c.incoming() || d < 7)) {
                Vec3 out = c.escape();
                double range = jump ? 3 : 5;
                if (out.lengthSqr() > .5 && c.safe(self.pos().add(out.scale(range)))) {
                    return aim(2, self.eyePos().add(out.scale(range)));
                }
            }
            return idle();
        }
        if (!c.enemy()) {
            if (c.farm() != null && c.farm().waveClear() && d <= clearRange(c)) return shot(0, 0);
            return basic(0);
        }

        float hp = (c.focus().lastKnownHp + c.focus().lastKnownShield) / Math.max(1, c.focus().lastKnownMaxHp);
        boolean secure = c.focus().crowdControlled || c.focus().lastKnownVel.horizontalDistanceSqr() < .018;
        if (c.ready(3)) {
            if (!c.ultimateB() && (prompt & 8) != 0 && d <= (secure ? 4.8 : 4.2)
                    && (mature || transforming || hp < .36 || deep && (easy || hp < .64 || peel))) {
                return shot(3, 0);
            }
            if (c.ultimateB() && d <= 5.7 && (peel || c.commit()) && (data.getBuff("yz_power") >= 30
                    || self.hpRatio() < .64 || c.obs().visibleEnemies().size() >= 2)) return cast(3);
        }

        if (c.ready(1) && (prompt & 7) == 2 && d > 3.85 && d < 6.85 && (peel || c.commit())) {
            return shot(1, HOOK_SPEED);
        }
        if (tap && (transforming || hp < .18 || layers >= 5 && self.hpRatio() < .54
                || c.ultimateB() && mature && !peel)) return shot(1, 0);
        // Completing the fourth strike restores health. Don't interrupt it for an ordinary gap closer.
        if (!easy && d < 2.9 && data.getBuff("yz_stage") == 3 && c.player().getAttackStrengthScale(.5f) >= 1) {
            return basic(0);
        }
        if (c.ready(0) && d <= 3.96 && !thrust) return shot(0, 0);
        if (!self.rooted() && (c.commit() || peel)) {
            Vec3 toward = c.aim().subtract(self.pos()).multiply(1, 0, 1).normalize();
            if (thrust && c.ready(0) && d <= 4.2 && c.safe(self.pos().add(toward.scale(4)))) return shot(0, 0);
            double leap = jump ? 3 : deep ? 7 : 5;
            boolean isolated = AiCasterTargeting.nearby(c, c.focus().lastKnownPos, 7) <= 1;
            if (leapReady && (peel || isolated || c.alliedFollowUp(c.focus().lastKnownPos)) && d <= leap + .2 && (d > 3.2 || mature || hp < .27)
                    && c.safe(self.pos().add(toward.scale(leap)))) return shot(2, 0);
        }
        if (tap && layers >= (easy ? 3 : 5) && !deep && !c.ready(3) && self.hpRatio() < .73) {
            return shot(1, 0);
        }
        return basic(0);
    }

    @Override void accepted(Context c, Plan p) {
        if (p.slot() == 1) pulling = p.speed() > 0;
        if (p.slot() == 2 && !c.majorB()) lastLeap = c.now();
    }

    @Override boolean custom(Context c, AiActionGateway actions, int code) {
        if (code != RELEASE_W || PlayerDataProvider.get(c.player()).getBuff("yz_hook") <= 0) return false;
        actions.yinzheRelease(c.player());
        return true; // W was already recorded on key-down.
    }
}
