package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.arena.MonsterType;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

/** Independent, deliberately greedy opponent in the isolated full match. No team
 * reports, stat grants, teleport, damage script, invisible bodies or enemy timers. */
public final class RaidOpponent extends AiMacroPlanner {
    private final Map<String, Long> retry = new HashMap<>();
    private String target;
    private long deadline;
    private boolean healing;

    private RaidOpponent(AiTeamSignalCoordinator signals) { super(signals); }

    public static AiTacticalBrain create(MatchSeat seat, long seed, boolean buildB) {
        var hero = CharacterType.byId(seat.lockedCharacterId());
        var signals = new AiTeamSignalCoordinator();
        var script = new RaidOpponent(signals);
        var progression = new AiProgressionManager(hero, buildB);
        return new AiTacticalBrain(seat, seed ^ seat.seatIndex() * 0x9E3779B97F4A7C15L)
                .withMacroAdvisor(script).withHeroPlugin(new AiHeroCombatRouter(hero, progression, script, signals));
    }

    @Override public void observe(AiObservation delayed, MatchSeat seat, long now) {}
    @Override public boolean interrupt(AiObservation obs, long now) { return false; }
    @Override public boolean isRecoveringToFountain() { return healing; }
    @Override public String wingDestination() { return target; }
    @Override public void reset() {
        super.reset();
        target = null;
        healing = false;
    }

    @Override Plan choosePlan(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long now) {
        var me = obs.self();
        if (me.hpRatio() < .35 || me.manaRatio() < .07) healing = true;
        if (me.hpRatio() > .86 && me.manaRatio() > .55) healing = false;
        if (healing) {
            target = null;
            return new Plan(Directive.RECALL_SAFETY, obs.arena().ownFountain(), "script_heal");
        }
        var base = AiTeamCoordinator.findThreatenedBase(obs, me.faction());
        if (base != null) {
            target = null;
            return new Plan(Directive.DEFEND_BASE, base.pos(), "script_base");
        }
        Vec3 here = me.pos();
        AiObservation.CampView pick = null;
        double best = Double.NEGATIVE_INFINITY;
        boolean raid = me.level() >= 3 || obs.arena().matchElapsedTicks() > 1700;
        for (var c : obs.camps()) {
            var kind = MonsterType.byId(c.typeId());
            String id = c.spawnPointId();
            if (id == null || kind == null || !kind.isSmallMonster() && !kind.isMediumMonster()) continue;
            if (retry.getOrDefault(id, 0L) > now) continue;
            boolean away = AiInvasion.enemySide(obs, c.marker());
            boolean keep = id.equals(target);
            if (keep && now >= deadline || !c.alive() && c.respawnAtTick() > now + 40
                    || c.unscouted() && here.distanceToSqr(c.marker()) < 4 * 4) {
                retry.put(id, Math.max(c.respawnAtTick(), now + (keep ? 400 : 140)));
                continue;
            }
            if (AiTerritorySafety.isInForbiddenEnemyTerritory(obs, c.marker())
                    || AiTerritorySafety.isInsideEnemyDefenseRange(obs, c.marker(), 1.5)
                    || AiRouteEstimate.disconnected(here, c.marker())) continue;
            if (AiTeamCoordinator.countNearbyActiveEnemies(obs, c.marker(), 14) >= 2) {
                retry.put(id, now + 160);
                continue;
            }
            double distance = here.distanceTo(c.marker());
            double value = (raid == away ? 105 : 0) - distance + (keep ? 42 : 0)
                    + (c.alive() ? 16 : 0) + (kind.isSmallMonster() ? 14 : 0);
            if (value > best) {
                pick = c;
                best = value;
            }
        }
        if (pick != null) {
            if (!pick.spawnPointId().equals(target)) deadline = now + 640;
            target = pick.spawnPointId();
            return new Plan(Directive.CLEAR_WING_CAMP, pick.pos(), AiInvasion.enemySide(obs, pick.marker())
                    ? "script_raid" : "script_clear");
        }
        target = null;
        var wave = AiMacroPlanner.frontMinion(obs);
        return new Plan(Directive.HOLD_MID_LANE, wave == null ? obs.arena().ownCrystal()
                .lerp(obs.arena().enemyCrystal(), .5) : wave.pos(), "script_lane");
    }
}
