package com.myriad.game.match;

import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiNavigator;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Prescribe only the destination. The live navigator chooses the bridge and drives a real seat. */
final class BridgePassage implements AiSeatController {
    static final int DURATION = 860;
    static final int TRIPS = 4;
    private final AiNavigator navigator = new AiNavigator();
    final Vec3 start;
    private final Vec3 destination;
    private int tick, bridge, hit, back, returned;
    private boolean fell, attacked;
    private float hp;
    private final boolean denyNear;
    private final Map<BlockPos, BlockState> original = new HashMap<>();
    private String crossed;

    BridgePassage(Vec3 start, Vec3 destination, boolean denyNear) {
        this.start = start;
        this.destination = destination;
        this.denyNear = denyNear;
    }

    // Only in a one-use imported test world. After the seat starts moving,
    // close the near span with a solid cross-section and force a fresh terrain scan.
    private void closeNearBridge(ServerLevel level) {
        int z = start.x < 0 ? 43 : 31;
        int center = start.x < 0 ? 11 : 32;
        for (int x = center - 5; x <= center + 5; x++) {
            for (int y = 81; y <= 84; y++) {
                var p = new BlockPos(x, y, z);
                original.put(p, level.getBlockState(p));
                level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
            }
        }
        AiArenaNavGrid.clear();
        navigator.reset();
    }

    void reopen(ServerLevel level) {
        if (original.isEmpty()) return;
        original.forEach(level::setBlockAndUpdate);
        AiArenaNavGrid.clear();
        original.clear();
    }

    @Override
    public void tick(net.minecraft.server.level.ServerPlayer player, MatchSeat seat, AiMotionController motion, AiActionGateway actions, long now) {
        if (returned > 0) return;
        tick++;
        var level = player.level();
        if (denyNear && tick == 12) closeNearBridge(level);
        var obs = AiPerceptionBuilder.observe(level, player, seat, now);
        var position = player.position();
        if (position.y < 80) fell = true;
        boolean west = position.distanceToSqr(new Vec3(11.5, 81, 43.5)) < 25;
        boolean east = position.distanceToSqr(new Vec3(32, 81, 31)) < 25;
        if ((west || east) && (!denyNear || west != (start.x < 0))) {
            if (bridge == 0) {
                bridge = tick;
                crossed = west ? "west" : "east";
            }
            if (hit > 0 && back == 0) back = tick;
        }
        var boss = obs.camps().stream().filter(c -> c.riftCrab() && c.alive()).findFirst().orElse(null);
        Vec3 goal = destination;
        if (boss != null && hit == 0) {
            if (attacked && boss.health() < hp) {
                hit = tick;
                navigator.reset();
            } else if (position.distanceToSqr(boss.pos()) < 21 && AiPerceptionBuilder.clearRay(level, player, boss.pos().add(0, 1, 0))) {
                var toward = boss.pos().subtract(position);
                motion.submitMove(AiMotionController.MoveInput.NONE, now);
                motion.submitAim((float) Math.toDegrees(Math.atan2(-toward.x, toward.z)), 0, 40, now);
                if (!attacked) hp = boss.health();
                if (actions.basicAttack(player).accepted()) attacked = true;
                return;
            } else {
                goal = boss.pos();
            }
        }
        if (hit > 0) {
            goal = start;
            if (position.distanceToSqr(start) < 9) {
                returned = tick;
                motion.submitMove(AiMotionController.MoveInput.NONE, now);
                return;
            }
        }
        var path = navigator.step(level, player, obs, goal, true, true, now);
        motion.submitNavigation(path.move(), player.getYRot(), now);
        motion.submitAim(path.desiredYaw(), 0, 40, now);
    }

    boolean success() {
        return !fell && bridge > 0 && hit > bridge && back > hit && returned > back;
    }

    @Override public String toString() {
        return "blocked=" + denyNear + " via=" + crossed + " ticks=" + tick + " bridge=" + bridge + " hit=" + hit + " back=" + back
                + " returned=" + returned + " fell=" + fell;
    }
}
