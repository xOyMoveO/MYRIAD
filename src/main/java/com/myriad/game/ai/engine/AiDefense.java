package com.myriad.game.ai.engine;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.cendu.MeasureTide;
import com.myriad.character.skills.cendu.TideRange;
import com.myriad.character.skills.chixiao.RendingWaveSkill;
import com.myriad.character.skills.fenjue.FlameSlashSkill;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.character.skills.fenjue.LavaCageSkill;
import com.myriad.character.skills.hanze.GlacierLanceSkill;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.character.skills.lingyuan.SwordArraySkill;
import com.myriad.character.skills.luoxia.LastSun;
import com.myriad.character.skills.keheng.DelayedNeedleSkill;
import com.myriad.character.skills.lingyuan.SwordVolleySkill;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.luoxia.LuoxiaRework;
import com.myriad.character.skills.qinuo.QinuoControls;
import com.myriad.character.skills.shuo.DuanLiuSkill;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.player.PlayerDataProvider;
import com.myriad.character.skills.sulan.ReturningWindBladeSkill;
import com.myriad.character.skills.sulan.SpiritWindMarkSkill;
import com.myriad.character.skills.tianxing.ThunderArcSkill;
import com.myriad.character.skills.tianxing.ThunderSlashSkill;
import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.character.skills.yike.YikeStance;
import com.myriad.character.skills.yingxiao.ShadowDaggerSkill;
import com.myriad.combat.MagicBullet;
import com.myriad.game.ai.engine.AiObservation.EnemyHeroView;
import com.myriad.game.ai.engine.AiObservation.ObjectiveView;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

/** Compare our actual available attacks to public threat envelopes, never an opponent's loadout. */
public final class AiDefense {
    private AiDefense() {}

    static double weapon(ServerPlayer player, CharacterType hero, Map<String,Integer> ranks) {
        if (hero == null) return 0;
        return switch (hero) {
            case LUOXIA -> ranks.getOrDefault("luoxia_steady_dusk", 0) > 0
                    ? LuoxiaRework.STEADY_RANGE : LuoxiaBow.NORMAL_RANGE;
            case HANZE, QINGLUO, XUANCHEN, YUNSHENG -> MagicBullet.MAX_RANGE;
            case KEHENG -> com.myriad.character.skills.keheng.KehengBasic.RANGE;
            case YIKE -> YikeStance.active(player) ? 0 : YikeBasicAttack.RANGE;
            case QINUO -> {
                var view = QinuoControls.read(player);
                yield view != null && view.canFire() ? view.range() : 0;
            }
            case CENDU -> TideRange.REACH;
            case JIE -> {
                var data = PlayerDataProvider.get(player);
                yield data.getBuff("jie_barrier_wave") > 0 ? 10.8 : data.getBuff("jie_crescent") > 0 ? 4.5 : 3.5;
            }
            case HUZUO -> {
                var twins = TwinControls.read(player);
                yield twins != null && twins.wei() ? TwinRules.BLADE_RANGE : TwinRules.DART_RANGE;
            }
            default -> 3.3;
        };
    }

    // A ready spell may extend counterReach. It must not make ordinary attacks reach farther.
    static double tradeRange(AiObservation.SelfState self) {
        return switch (self.characterId()) {
            case "hanze", "qingluo", "xuanchen", "yunsheng" -> MagicBullet.MAX_RANGE - .25;
            case "yike" -> YikeBasicAttack.RANGE - .25;
            case "luoxia" -> LuoxiaBow.NORMAL_RANGE - .5;
            default -> 14.5;
        };
    }

    // Attacks which can answer from cover. Do not count a dash, a ward, a shield or a tether to an ally.
    static double poke(ServerPlayer player, String skill) {
        return switch (skill) {
            case "g1_yingxiao_n1" -> ShadowDaggerSkill.RANGE;
            case "g1_tianxing_n2" -> ThunderArcSkill.RANGE;
            case "g1_tianxing_mb" -> ThunderSlashSkill.RANGE;
            case "g2_chixiao_mb" -> RendingWaveSkill.RANGE;
            case "g2_lingyuan_ma" -> SwordVolleySkill.RANGE;
            case "g2_lingyuan_mb" -> SwordArraySkill.POINT_RANGE;
            case "g2_hanze_mb" -> GlacierLanceSkill.RANGE;
            case "huzuo_dart" -> {
                var twins = TwinControls.read(player);
                yield twins != null && !twins.wei() && !twins.secondQ() ? 10.7 : 0;
            }
            case "g1_sulan_n2" -> SpiritWindMarkSkill.RANGE;
            case "g1_sulan_mb" -> ReturningWindBladeSkill.RANGE;
            case "keheng_chizhen" -> DelayedNeedleSkill.RANGE;
            case "yike_rainbow_shell" -> YikeStance.active(player) && (YikeStance.shots(player) == 0
                    || YikeStance.nextShotTicks(player) > YikeStance.SHOT_REQUEST_BUFFER_TICKS) ? 0 : YikeStance.shotRange(player);
            case "luoxia_last_sun" -> LastSun.RANGE;
            case "luoxia_dusk_mark" -> 19.8;
            case "cendu_measure_tide" -> MeasureTide.MAX_RANGE;
            case "g1_fenjue_ma" -> LavaCageSkill.RANGE;
            case "g1_fenjue_n1" -> FurnaceHeat.isRedBlade(player) ? FlameSlashSkill.WAVE_RANGE : 0;
            case "shuo_duanliu" -> ShuoCombat.drawn(player) ? 0 : DuanLiuSkill.SHEATHED_RANGE;
            default -> 0;
        };
    }

    /** Public reach of a plausible interrupt. Long skill shots also need windup and flight time. */
    static double interruptReach(EnemyHeroView enemy) {
        return switch (enemy.characterId()) {
            case "luoxia" -> LuoxiaRework.STEADY_RANGE;
            case "qinuo" -> 24;
            case "yike" -> 22;
            case "tianxing" -> ThunderArcSkill.RANGE;
            case "lingyuan" -> SwordVolleySkill.RANGE;
            case "yingxiao", "chixiao" -> 15;
            case "sulan" -> SpiritWindMarkSkill.RANGE;
            case "keheng" -> 7;
            case "fenjue" -> 12;
            case "cendu", "rivet" -> 10;
            case "huzuo" -> 11;
            case "jie" -> 6.5;
            case "shuo" -> DuanLiuSkill.SHEATHED_RANGE;
            case "yinzhe" -> 5;
            default -> enemy.role().isRanged() ? MagicBullet.MAX_RANGE : 3.7;
        };
    }

    public static boolean unsafeRecall(AiObservation obs, int ticks) {
        Vec3 here = obs.self().pos();
        if (obs.nearDanger(here, .5)) return true;
        for (var e : obs.visibleEnemies()) {
            Vec3 delta = here.subtract(e.pos());
            double distance = delta.length();
            double closing = e.velocity().dot(delta.normalize());
            // A stationary opponent can start sprinting after seeing the channel. Do not
            // extrapolate knockback as sustained speed. Count the time to turn or recover.
            double speed = Math.clamp(closing, .26, .40);
            int delay = (e.crowdControlled() ? 10 : 0) + (closing < -.08 ? 6 : 0);
            double reach = interruptReach(e);
            double flight = reach > 6 ? Math.ceil(Math.min(reach, distance) / 2.5) : 1;
            if ("luoxia".equals(e.characterId())) {
                var cue = obs.cueFor(e.id());
                if (cue == null || !cue.drawingBow()) flight += 7;
            }
            double travel = (ticks - delay - flight) * speed;
            if (travel < 0 || distance > reach + travel) continue;
            if (e.lineOfSight() && distance <= reach) return true;
            var grid = AiArenaNavGrid.active();
            if (grid == null || !grid.contains(here) || !grid.contains(e.pos())) {
                if (e.lineOfSight()) return true;
                continue;
            }
            // A shooter can stop short of a cliff. Sample reachable firing positions on
            // the approach and either flank, without requesting an A* search every tick.
            Vec3 side = new Vec3(-delta.z, 0, delta.x).normalize();
            Vec3 near = here.subtract(delta.normalize().scale(Math.min(distance, reach)));
            for (int offset : new int[]{0, -3, 3}) {
                Vec3 candidate = near.add(side.scale(offset));
                if (offset != 0) candidate = candidate.lerp(here, .25);
                if (e.pos().distanceTo(candidate) > travel || !grid.isPointFineConnected(e.pos(), candidate)) continue;
                if (grid.estimateWalkDistance(e.pos(), candidate, obs) > travel) continue;
                if (e.lineOfSight() || grid.hasSweptClearLine(candidate, here, obs, false, null, obs.tick(), .1))
                    return true;
            }
        }
        return false;
    }

    /** Null leaves the existing attack, peel and wave-clear decisions in control. */
    public static Vec3 towerCover(AiObservation obs, ObjectiveView tower) {
        var self = obs.self();
        if (!tower.isTower() || tower.faction() != self.faction() || tower.health() <= 0
                || self.pos().distanceToSqr(tower.pos()) > 18 * 18) return null;
        EnemyHeroView threat = null;
        double risk = 0;
        int attackers = 0;
        for (var foe : obs.visibleEnemies()) {
            if (!foe.lineOfSight() || foe.pos().distanceToSqr(tower.pos()) > 27 * 27) continue;
            double d = foe.pos().distanceTo(self.pos());
            if (d <= 4.5 || d <= self.counterReach() && !self.stunned()) return null;
            double range = interruptReach(foe);
            if (d > range + 4 && tower.pos().distanceTo(foe.pos()) > range + 6) continue;
            if (foe.crowdControlled() && d <= 9 && self.hpRatio() > .45f) return null;
            if (range <= self.counterReach() + 1) continue;
            attackers++;
            double score = range + 7 - Math.min(d, tower.pos().distanceTo(foe.pos()));
            if (score > risk) { threat = foe; risk = score; }
        }
        if (threat == null) return null;
        int backup = 0;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.crowdControlled() || ally.hpRatio() < .4f) continue;
            double reach = ally.role().isRanged() ? 15 : 6;
            if (ally.pos().distanceToSqr(threat.pos()) <= reach * reach) backup++;
        }
        if (backup > 0 && backup + 1 >= attackers && self.hpRatio() >= .55f) return null;
        // Already in reach of the siege wave on the protected side: clear it without stepping out.
        if (self.hpRatio() >= .5f && self.pos().distanceToSqr(threat.pos()) > interruptReach(threat) * interruptReach(threat)) {
            for (var unit : obs.objectives()) {
                if (unit.isMinion() && unit.faction() != self.faction() && unit.health() > 0
                        && unit.pos().distanceToSqr(self.pos()) <= self.counterReach() * self.counterReach()) return null;
            }
        }
        Vec3 center = tower.pos();
        Vec3 back = center.subtract(threat.pos()).multiply(1, 0, 1).normalize();
        if (back.lengthSqr() < .1) return null;
        Vec3 side = new Vec3(-back.z, 0, back.x);
        double depth = Math.clamp(interruptReach(threat) + 1.5 - center.distanceTo(threat.pos()), 3, 10);
        var grid = AiArenaNavGrid.active();
        for (int offset : new int[]{3, -3, 0}) {
            Vec3 goal = center.add(back.scale(depth)).add(side.scale(offset));
            if (grid != null && grid.contains(center)) {
                goal = grid.snapToWalkableInComp(goal, self.pos());
                if (goal == null || goal.subtract(center).dot(back) < 1) continue;
            }
            if (!obs.nearDanger(goal, .75) && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, goal)
                    && !AiArenaNavGrid.segmentHitsHostileBarrier(self.pos(), goal, obs, .4)) return goal;
        }
        return null;
    }
}
