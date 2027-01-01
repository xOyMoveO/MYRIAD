package com.myriad.game.ai.tactics;

import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.tactics.AiHeroPolicy.Context;
import com.myriad.game.ai.tactics.AiHeroPolicy.Plan;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** A wheel order is an aim request, never a destination written directly to the actor. */
final class AiTwinOrders {
    static final int PRESS = 7, PLACE = 8, CANCEL = 9;
    private Vec3 goal;
    private UUID opponent;
    private String camp;
    private long returnUntil;
    private long opened, retry, holdUntil;

    void reset() {
        goal = null;
        opponent = null;
        camp = null;
        returnUntil = 0;
        opened = retry = holdUntil = 0;
    }

    boolean keep(Context c, TwinControls t) {
        return c.enemy() && c.focus().id.equals(opponent) && c.now() < holdUntil && t.partner() != null
                && !t.blocked() && t.reserve() > .34 && !c.retreat()
                && c.obs().self().pos().distanceToSqr(t.partner()) < 14 * 14
                && AiSkillPlacement.safeEngage(c.obs(), t.partner(), false);
    }

    private static boolean safe(Context c, TwinControls t, Vec3 at) {
        if (at == null || t == null || !t.canPosition() || !AiSkillPlacement.safeEngage(c.obs(), at, false)
                || !AbilityTargeting.legalGround(c.player(), at, 32, true)
                || AiArenaNavGrid.segmentHitsHostileBarrier(t.partner(), at, c.obs(), .5)) return false;
        var grid = AiArenaNavGrid.active();
        if (grid != null && grid.contains(t.partner()) && grid.contains(at)
                && !grid.isPointFineConnected(t.partner(), at)) return false;
        // The route starts at the reserve, which may be on the other side of a tower.
        for (int i = 1; i <= 3; ++i) {
            if (!AiSkillPlacement.safeEngage(c.obs(), t.partner().lerp(at, i / 4.0), false)) return false;
        }
        return true;
    }

    private static boolean eligible(Context c, TwinControls t) {
        return c.enemy() && !c.retreat() && !c.incoming() && !c.obs().self().isCrowdControlled()
                && c.obs().self().hpRatio() > .45 && t.reserve() > .48 && t.canPosition()
                && c.distance() > TwinRules.DART_RANGE && c.distance() <= 17
                && (c.micro() == null || c.micro().protectAllyId() == null);
    }

    /** Stage Hu Wei off the line of fire. Keep Hu Zuo on the friendly side for the return swap. */
    Plan begin(Context c, TwinControls t) {
        if (c.difficulty() == AiDifficulty.EASY || c.now() < retry || c.player().isShiftKeyDown()
                || t.positioning() || !eligible(c, t) || keep(c, t)
                || c.obs().self().pos().distanceToSqr(t.partner()) > 12 * 12) return null;
        boolean hard = c.difficulty() == AiDifficulty.HARD;
        if (!hard && (t.wei() || c.distance() < 11)) return null;
        Vec3 from = c.obs().self().pos();
        Vec3 enemy = c.focus().lastKnownPos;
        if (hard && !c.focus().crowdControlled) enemy = enemy.add(c.focus().lead(10, 2, c.difficulty()));
        Vec3 forward = enemy.subtract(from).multiply(1, 0, 1).normalize();
        Vec3 side = new Vec3(-forward.z, 0, forward.x);
        if (t.partner().subtract(from).dot(side) < 0) side = side.scale(-1);
        // At a three-block lateral offset a five-block longitudinal gap leaves
        // almost no margin for the reserve's stopping radius. Stay inside the
        // nine-block bridge radius and budget room for the full six-block lunge.
        double lateral = hard ? 3 : 2;
        // In team play stay on the friendly side and let the rope bring the victim in.
        boolean closeForRelay = hard && com.myriad.game.duel.Duels.fighting();
        double gap = closeForRelay ? 4.25 : 5;
        double limit = closeForRelay ? Math.sqrt(9 * 9 - lateral * lateral) - .05 : 7;
        double advance = t.wei() ? -3 : Math.clamp(from.distanceTo(enemy) - gap, 2, limit);
        Vec3 base = from.add(forward.scale(advance));
        for (int sign : new int[]{1, -1}) {
            Vec3 point = base.add(side.scale(sign * lateral));
            if (point.distanceToSqr(t.partner()) < 4) return null;
            if (!safe(c, t, point)) continue;
            goal = point;
            opponent = c.focus().id;
            return AiHeroPolicy.custom(PRESS, null);
        }
        retry = c.now() + 14;
        return null;
    }

    private static boolean canStage(Context c, TwinControls t) {
        return c.difficulty() == AiDifficulty.HARD && c.wingSite() != null && !c.enemy()
                && !c.incoming() && !c.retreat() && c.obs().visibleEnemies().isEmpty()
                && c.obs().self().hpRatio() > .55 && t.reserve() > .65 && t.canPosition()
                && !c.obs().self().isCrowdControlled() && !AiInvasion.enemySide(c.obs(), c.obs().self().pos());
    }

    /** Stage toward the friendly lane while the controlled body clears its assigned camp. */
    Plan stageReturn(Context c, TwinControls t) {
        if (camp != null || c.now() < retry || !t.following() || c.player().isShiftKeyDown()
                || !canStage(c, t)) return null;
        var self = c.obs().self().pos();
        var site = c.obs().camps().stream().filter(m -> c.wingSite().equals(m.spawnPointId())).findFirst().orElse(null);
        if (site == null || site.riftCrab() || self.distanceToSqr(site.marker()) > 11 * 11
                || AiInvasion.enemySide(c.obs(), site.marker())) return null;
        Vec3 lane = AiMacroPlanner.nearestLanePoint(c.obs(), self);
        if (lane == null || lane.distanceTo(self) < 14) return null;
        // Leave room for collision checks and avoid planting the reserve in the wave itself.
        Vec3 toward = lane.subtract(self).normalize();
        for (int setback : new int[]{4, 7, 10}) {
            Vec3 at = self.add(toward.scale(Math.min(27, lane.distanceTo(self) - setback)));
            if (self.distanceToSqr(at) < 100 || !safe(c, t, at)) continue;
            goal = at;
            opponent = null;
            camp = c.wingSite();
            return AiHeroPolicy.custom(PRESS, null);
        }
        retry = c.now() + 20;
        return null;
    }

    void completeTransfer() { camp = null; }

    boolean returning(Context c, TwinControls t) {
        if (camp == null) return false;
        if (c.now() >= returnUntil || !t.canPosition() || t.reserve() < .55 || t.blocked()
                || t.following() || c.retreat() || c.incoming() || c.enemy()
                || c.wingSite() != null && !camp.equals(c.wingSite())
                || !AiSkillPlacement.safeEngage(c.obs(), t.partner(), false)) {
            camp = null;
            return false;
        }
        return true;
    }

    Plan pending(Context c, TwinControls t) {
        long age = c.now() - opened;
        boolean valid = camp != null ? canStage(c, t) && camp.equals(c.wingSite())
                : eligible(c, t) && c.focus().id.equals(opponent);
        if (goal == null || age > 15 || !valid || !safe(c, t, goal)
                || c.obs().self().pos().distanceToSqr(goal) > (camp == null ? 100 : 32 * 32)) {
            return AiHeroPolicy.custom(CANCEL, null);
        }
        Vec3 aim = AiSkillPlacement.groundAim(c.player().position(), goal, 32);
        return age < TwinRules.HOLD_TICKS ? AiHeroPolicy.watch(aim) : AiHeroPolicy.custom(PLACE, aim);
    }

    boolean act(Context c, AiActionGateway actions, int code) {
        if (code == PRESS) {
            if (!actions.twinOrder(c.player(), 4)) {
                camp = null;
                return false;
            }
            opened = c.now();
            return true;
        }
        if (code == PLACE) {
            var at = AbilityTargeting.ground(c.player(), 32, true);
            if (at == null || at.distanceToSqr(goal) > 1 || !safe(c, TwinControls.read(c.player()), at)) return false;
        }
        boolean ok = actions.twinOrder(c.player(), code == PLACE ? TwinRules.wheelKey(1) : TwinRules.DISMISS);
        if (ok) {
            goal = null;
            boolean placed = code == PLACE;
            if (!placed) camp = null;
            if (camp != null) returnUntil = c.now() + 45 * 20;
            retry = c.now() + (placed ? 40 : 14);
            holdUntil = placed ? c.now() + 85 : 0;
        }
        return ok;
    }
}
