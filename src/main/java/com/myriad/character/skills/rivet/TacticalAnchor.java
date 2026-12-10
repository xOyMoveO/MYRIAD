package com.myriad.character.skills.rivet;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.training.TrainingGround;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A side-face attachment or temporary Steel Nail Barricade, never a block entity or chunk ticket. */
public final class TacticalAnchor extends RivetSkill {
    public record Anchor(ServerLevel level, BlockPos block, BlockState attached, Vec3 point,
            Direction normal, Vec3 normalVec, long until, boolean barricade) {
        public Anchor(ServerLevel level, BlockPos block, BlockState attached, Vec3 point, Direction normal, long until) {
            this(level, block, attached, point, normal, Vec3.atLowerCornerOf(normal.getUnitVec3i()), until, false);
        }
    }
    public static final double PLACEMENT_RANGE = 8, STRIKE_RADIUS = 1.5;
    public static final int LIFETIME_TICKS = 360, BARRICADE_LIFETIME_TICKS = RivetBarricades.LIFETIME_TICKS,
            STRIKE_RECOVERY_TICKS = 100;
    private static final Map<UUID, Anchor> ANCHORS = new HashMap<>();
    private static final Map<UUID, Long> RECOVERY = new HashMap<>();
    public TacticalAnchor(Definition definition) { super(definition); }
    @Override public boolean baseAvailable() { return true; }
    @Override public int getCooldownTicks(int paidRank) { return 160 - 8 * Math.clamp(paidRank, 0, 5); }
    @Override public int cooldownTicks(AbilityRuntime.Cast c) { return getCooldownTicks(c.data.skillLevel(getId())); }
    /** Read-only collision context: even shape-dependent neighbour lookups must not create chunk tickets. */
    static net.minecraft.world.level.BlockGetter loadedBlocks(ServerLevel level) {
        return new net.minecraft.world.level.BlockGetter() {
            private net.minecraft.world.level.chunk.LevelChunk chunk(BlockPos position) {
                return level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
            }
            @Override public BlockState getBlockState(BlockPos position) {
                var chunk = chunk(position);
                // Unloaded space is opaque to a targeting ray; it cannot select a distant loaded island.
                return chunk == null ? net.minecraft.world.level.block.Blocks.BARRIER.defaultBlockState()
                        : chunk.getBlockState(position);
            }
            @Override public net.minecraft.world.level.material.FluidState getFluidState(BlockPos position) {
                var chunk = chunk(position);
                return chunk == null ? net.minecraft.world.level.material.Fluids.EMPTY.defaultFluidState()
                        : chunk.getFluidState(position);
            }
            @Override public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(BlockPos position) {
                var chunk = chunk(position);
                return chunk == null ? null : chunk.getBlockEntity(position,
                        net.minecraft.world.level.chunk.LevelChunk.EntityCreationType.CHECK);
            }
            @Override public int getHeight() { return level.getHeight(); }
            @Override public int getMinY() { return level.getMinY(); }
        };
    }
    private static Anchor aimed(ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        var blocks = loadedBlocks(player.level());
        var hit = blocks.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(PLACEMENT_RANGE)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK
                || eye.distanceToSqr(hit.getLocation()) > PLACEMENT_RANGE * PLACEMENT_RANGE + .0001
                || !player.level().getWorldBorder().isWithinBounds(hit.getBlockPos())) return null;
        var chunk = player.level().getChunkSource().getChunkNow(hit.getBlockPos().getX() >> 4, hit.getBlockPos().getZ() >> 4);
        if (chunk == null) return null;
        var block = chunk.getBlockState(hit.getBlockPos());
        if (block.getCollisionShape(blocks, hit.getBlockPos()).isEmpty()) return null;
        if (hit.getDirection() == Direction.DOWN) return null;
        if (hit.getDirection() == Direction.UP) {
            Vec3 ground = hit.getLocation();
            BlockPos abovePos = BlockPos.containing(ground.add(0, .5, 0));
            var aboveChunk = player.level().getChunkSource().getChunkNow(abovePos.getX() >> 4, abovePos.getZ() >> 4);
            if (aboveChunk == null || !aboveChunk.getBlockState(abovePos).getCollisionShape(blocks, abovePos).isEmpty()) {
                return null;
            }
            Vec3 toCaster = player.position().subtract(ground).multiply(1, 0, 1);
            Vec3 facingNormal = toCaster.lengthSqr() < 1e-4
                    ? Vec3.directionFromRotation(0, player.getYRot()).scale(-1)
                    : toCaster.normalize();
            Vec3 anchorPoint = ground.add(0, 1.15, 0).add(facingNormal.scale(RivetBarricades.HALF_DEPTH + .035));
            Direction approx = Direction.getApproximateNearest(facingNormal.x, 0, facingNormal.z);
            return new Anchor(player.level(), hit.getBlockPos().immutable(), block,
                    anchorPoint, approx, facingNormal, player.level().getGameTime() + BARRICADE_LIFETIME_TICKS, true);
        }
        Vec3 outward = Vec3.atLowerCornerOf(hit.getDirection().getUnitVec3i()).scale(.035);
        return new Anchor(player.level(), hit.getBlockPos().immutable(), block,
                hit.getLocation().add(outward), hit.getDirection(), player.level().getGameTime() + LIFETIME_TICKS);
    }
    @Override public boolean canRelease(AbilityRuntime.Cast c) { return aimed(c.player) != null; }
    @Override public void release(AbilityRuntime.Cast c) {
        Anchor anchor = aimed(c.player);
        if (anchor == null) return;
        if (anchor.barricade()) {
            Vec3 groundCenter = anchor.point().subtract(0, 1.15, 0)
                    .subtract(anchor.normalVec().scale(RivetBarricades.HALF_DEPTH + .035));
            RivetBarricades.spawn(c.player, groundCenter, anchor.normalVec(), anchor.until());
        } else {
            RivetBarricades.remove(c.player, false);
        }
        ANCHORS.put(c.player.getUUID(), anchor);
        RivetVfx.anchor(c, anchor.point(), anchor.normalVec(), anchorReady(c.player));
    }
    public static Anchor anchor(ServerPlayer player) {
        Anchor anchor = ANCHORS.get(player.getUUID());
        if (anchor == null) return null;
        if (anchor.level() != player.level() || player.level().getGameTime() >= anchor.until()) {
            ANCHORS.remove(player.getUUID()); return null;
        }
        if (anchor.barricade()) {
            if (RivetBarricades.active(player) == null) {
                ANCHORS.remove(player.getUUID());
                return null;
            }
            return anchor;
        }
        // Level.getBlockState refreshes an UNKNOWN ticket even after hasChunkAt succeeds.
        // Read the already loaded chunk directly, retaining the original lifetime while inactive.
        var chunk = player.level().getChunkSource().getChunkNow(anchor.block().getX() >> 4, anchor.block().getZ() >> 4);
        if (chunk == null) return null;
        var block = chunk.getBlockState(anchor.block());
        if (block.getBlock() != anchor.attached().getBlock()
                || block.getCollisionShape(loadedBlocks(player.level()), anchor.block()).isEmpty()) {
            ANCHORS.remove(player.getUUID()); return null;
        }
        return anchor;
    }
    public static boolean nearAnchor(ServerPlayer player, double radius) {
        Anchor anchor = anchor(player);
        if (anchor == null) return false;
        double r2 = radius * radius + .0001;
        if (player.position().distanceToSqr(anchor.point()) <= r2) return true;
        if (anchor.barricade()) {
            var b = RivetBarricades.active(player);
            return b != null && b.distanceToSurfaceSqr(player.position()) <= r2;
        }
        return false;
    }
    public static void onBarricadeLost(ServerPlayer player) {
        Anchor anchor = ANCHORS.get(player.getUUID());
        if (anchor != null && anchor.barricade()) {
            ANCHORS.remove(player.getUUID());
            RivetVfx.anchorInactive(player);
        }
    }
    public static int remaining(ServerPlayer player) {
        var anchor = ANCHORS.get(player.getUUID());
        return anchor == null ? 0 : (int) Math.max(0, anchor.until() - player.level().getGameTime());
    }
    public static int recovery(ServerPlayer player) {
        return (int) Math.max(0, RECOVERY.getOrDefault(player.getUUID(), 0L) - player.level().getGameTime());
    }
    public static boolean anchorReady(ServerPlayer player) {
        return anchor(player) != null && recovery(player) == 0 && TrainingGround.canFight(player);
    }
    public static boolean consumeStrike(ServerPlayer player, Vec3 wallContact) {
        return consumeStrike(player, wallContact, null, false);
    }
    public static boolean consumeStrike(ServerPlayer player, Vec3 wallContact,
            RivetBarricades.Barricade hitBarricade, boolean guardrail) {
        if (recovery(player) > 0 || !TrainingGround.canFight(player)) return false;
        if (guardrail) {
            RECOVERY.put(player.getUUID(), player.level().getGameTime() + STRIKE_RECOVERY_TICKS);
            return true;
        }
        var anchor = anchor(player);
        if (anchor == null) return false;
        boolean barricadeMatch = hitBarricade != null && hitBarricade.ownerId.equals(player.getUUID());
        if (!barricadeMatch && anchor.point().distanceToSqr(wallContact) > STRIKE_RADIUS * STRIKE_RADIUS + .000001) {
            return false;
        }
        RECOVERY.put(player.getUUID(), player.level().getGameTime() + STRIKE_RECOVERY_TICKS);
        return true;
    }
    public static void tick(ServerPlayer player) {
        var anchor = anchor(player);
        var data = com.myriad.player.PlayerDataProvider.get(player);
        data.setBuff("g1_rivet_anchor_remaining", remaining(player));
        data.setBuff("g1_rivet_anchor_recovery", recovery(player));
        data.setBuff("g1_rivet_anchor_active", anchor == null ? 0 : 1);
        if (anchor == null) { RivetVfx.anchorInactive(player); return; }
        if (player.level().getGameTime() % 4 != 0) return;
        var skill = FirstGroupSkills.node("rivet", 3);
        if (skill != null) RivetVfx.anchor(AbilityRuntime.context(player, skill), anchor.point(),
                anchor.normalVec(), anchorReady(player));
    }
    public static void clear(ServerPlayer player) {
        ANCHORS.remove(player.getUUID()); RECOVERY.remove(player.getUUID());
        var data = com.myriad.player.PlayerDataProvider.get(player);
        data.setBuff("g1_rivet_anchor_remaining", 0);
        data.setBuff("g1_rivet_anchor_recovery", 0);
        data.setBuff("g1_rivet_anchor_active", 0);
    }
}
