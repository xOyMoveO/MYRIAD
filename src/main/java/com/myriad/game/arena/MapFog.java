package com.myriad.game.arena;

import com.myriad.character.skills.jie.JieState;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.intro.Trial;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.MinimapProjection;
import com.myriad.network.payload.MapIntelPayload;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Terrain only. Each cell needs one friendly source with sight to its center and all four corners. */
final class MapFog {
    private static final int SIZE = MapIntelPayload.SIZE;
    private final int[] visible = new int[SIZE];
    private final ServerLevel level;
    private final MinimapProjection map;

    private MapFog(ServerLevel level, MinimapProjection map) {
        this.level = level;
        this.map = map;
    }

    static int[] rows(ServerLevel level, Faction team, MinimapProjection map, List<LaneSystem.MinimapUnit> units) {
        var fog = new MapFog(level, map);
        var game = GameManager.get();
        for (var p : level.players()) {
            boolean seat = Trial.active(level.getServer()) ? Trial.mapMember(p) : game.hasCurrentQueueSeat(p);
            if (game.factionOf(p) != team || !seat || !ModState.isActiveFor(p)
                    || !p.isAlive() || p.isSpectator() || JieState.isolated(p)) continue;
            fog.reveal(p.getEyePosition(), p.position(), VisionSystem.PLAYER_VISION_RADIUS, TacticalSupplySystem.hasActiveTrueSight(p));
        }
        for (var pos : TacticalSupplySystem.wardPositions(level, team))
            fog.reveal(pos.add(0, .5, 0), pos, Math.sqrt(TacticalSupplySystem.wardVisionRadiusSqr()), false);
        for (var unit : units) {
            if (unit.faction() != team) continue;
            if (unit.sightPoint() != null) {
                fog.reveal(unit.sightPoint(), unit.sightPoint(), 12, false);
            }
        }
        for (var unit : LaneSystem.activeUnitSnapshots()) {
            if (unit.faction() == team && unit.towerRange() > 0)
                fog.reveal(unit.pos().add(0, 1.5, 0), unit.pos(), unit.towerRange(), false);
        }
        return fog.visible;
    }

    private void reveal(Vec3 eye, Vec3 feet, double radius, boolean trueSight) {
        var center = map.project(eye.x, eye.z);
        // Bound the scan using the inverse affine transform, including mirrored and skewed layouts.
        double ru = radius * Math.hypot(map.vx(), map.vz()) / Math.abs(map.determinant());
        double rv = radius * Math.hypot(map.ux(), map.uz()) / Math.abs(map.determinant());
        int left = Math.max(0, (int) Math.floor((center[0] - ru) * SIZE));
        int right = Math.min(SIZE, (int) Math.ceil((center[0] + ru) * SIZE));
        int top = Math.max(0, (int) Math.floor((center[1] - rv) * SIZE));
        int bottom = Math.min(SIZE, (int) Math.ceil((center[1] + rv) * SIZE));
        String brush = VisionSystem.brushAt(feet);
        for (int y = top; y < bottom; y++) for (int x = left; x < right; x++) {
            if ((visible[y] & 1 << x) != 0) continue;
            boolean clear = true;
            for (int sample = 0; sample < 5; sample++) {
                double u = (x + (sample == 4 ? .5 : sample & 1)) / SIZE;
                double v = (y + (sample == 4 ? .5 : sample >> 1)) / SIZE;
                var point = new Vec3(map.originX() + map.ux()*u + map.vx()*v, feet.y + .25,
                        map.originZ() + map.uz()*u + map.vz()*v);
                double distance = eye.distanceToSqr(point);
                String at = VisionSystem.brushAt(point);
                if (distance > radius * radius || at != null && !at.equals(brush)
                        && !(trueSight && distance <= TacticalSupplySystem.trueSightRadiusSqr(level))
                        || !VisionSystem.clearSight(level, eye, point)) {
                    clear = false;
                    break;
                }
            }
            if (clear) visible[y] |= 1 << x;
        }
    }
}
