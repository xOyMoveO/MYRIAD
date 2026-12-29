package com.myriad.game.lane;

import com.myriad.character.skills.huzuo.ActorEntity;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.character.skills.jie.JieState;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.arena.TacticalSupplySystem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Shares knowledge, never attack range or a shot through cover. No state outlives a query. */
final class BrushSight {
    private BrushSight() {}

    static boolean hidden(Entity target) {
        return target.isInvisible() || target instanceof LivingEntity living && living.hasEffect(MobEffects.INVISIBILITY);
    }

    static boolean trueSight(ServerPlayer viewer, Entity target) {
        if (viewer.level() != target.level() || !JieState.together(viewer, target)) return false;
        var manager = GameManager.get();
        Faction team = manager.factionOf(viewer);
        if (team == null || !enemy(target, team)) return false;
        for (ServerPlayer source : viewer.level().players()) {
            if (manager.factionOf(source) == team && TacticalSupplySystem.hasActiveTrueSight(source)
                    && VisionSystem.activeObserver(source) && detects(source, target)) return true;
        }
        return false;
    }

    private static boolean detects(ServerPlayer source, Entity target) {
        return source.distanceToSqr(target) <= TacticalSupplySystem.tacticalTrueSightRadiusSqr()
                && JieState.together(source, target)
                && VisionSystem.clearSight(source.level(), source.getEyePosition(), target.getEyePosition());
    }

    private static boolean enemy(Entity target, Faction team) {
        ServerPlayer hero = target instanceof ServerPlayer p ? p
                : target instanceof ActorEntity ? TwinState.owner(target) : null;
        var manager = GameManager.get();
        return hero != null && manager.isParticipant(hero.getUUID()) && manager.factionOf(hero) != team
                && manager.factionOf(hero) != null && target.isAlive() && !target.isSpectator();
    }

    static boolean shared(ServerPlayer viewer, Entity target) {
        var manager = GameManager.get();
        var team = manager.factionOf(viewer);
        if (team == null || !JieState.together(viewer, target) || viewer.level() != target.level()) return false;
        if (!enemy(target, team)) {
            ServerPlayer owner = target instanceof ServerPlayer p ? p : TwinState.owner(target);
            return owner != null && manager.factionOf(owner) == team;
        }
        if (hidden(target)) return trueSight(viewer, target);
        return point(viewer, target.position(), target.getEyePosition(), VisionSystem.revealed(target), target);
    }

    static boolean point(ServerPlayer viewer, Vec3 position, Vec3 end, boolean revealed, Entity target) {
        var manager = GameManager.get();
        Faction team = manager.factionOf(viewer);
        if (team == null) return false;
        String brush = revealed ? null : VisionSystem.brushAt(position);
        for (ServerPlayer source : viewer.level().players()) {
            double distance = source.distanceToSqr(position);
            if (distance > VisionSystem.PLAYER_VISION_RADIUS * VisionSystem.PLAYER_VISION_RADIUS) continue;
            if (manager.factionOf(source) == team && VisionSystem.activeObserver(source)
                    && (target == null ? !JieState.isolated(source) : JieState.together(source, target))
                    && clearFrom(source, distance, end, brush)) return true;
        }
        if (target != null && JieState.isolated(target)) return false;
        for (Vec3 ward : TacticalSupplySystem.wardPositions(viewer.level(), team)) {
            if (ward.distanceToSqr(position) <= TacticalSupplySystem.wardVisionRadiusSqr()
                    && (brush == null || brush.equals(VisionSystem.brushAt(ward)))
                    && VisionSystem.clearSight(viewer.level(), ward.add(0, .5, 0), end)) return true;
        }
        return false;
    }

    static boolean personal(ServerPlayer source, Entity target) {
        if (hidden(target)) return TacticalSupplySystem.hasActiveTrueSight(source) && detects(source, target);
        return sees(source, target.position(), target.getEyePosition(),
                VisionSystem.revealed(target) ? null : VisionSystem.brushAt(target.position()));
    }

    static boolean sees(ServerPlayer source, Vec3 feet, Vec3 end, String brush) {
        double distance = source.distanceToSqr(feet);
        if (distance > VisionSystem.PLAYER_VISION_RADIUS * VisionSystem.PLAYER_VISION_RADIUS) return false;
        return clearFrom(source, distance, end, brush);
    }

    private static boolean clearFrom(ServerPlayer source, double distance, Vec3 end, String brush) {
        if (brush != null && !brush.equals(VisionSystem.brushAt(source.position()))
                && !(distance <= TacticalSupplySystem.tacticalTrueSightRadiusSqr()
                && TacticalSupplySystem.hasActiveTrueSight(source))) return false;
        return VisionSystem.clearSight(source.level(), source.getEyePosition(), end);
    }
}
