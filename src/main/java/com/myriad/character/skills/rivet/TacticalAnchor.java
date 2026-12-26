package com.myriad.character.skills.rivet;

import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.PlayerDataProvider;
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
    public static final double PLACEMENT_RANGE = 10, STRIKE_RADIUS = 1.5, PERFECT_STRIKE_RADIUS = 0.5;
    public static final int LIFETIME_TICKS = 360, BARRICADE_LIFETIME_TICKS = RivetBarricades.LIFETIME_TICKS,
            STRIKE_RECOVERY_TICKS = 100, PERFECT_STRIKE_RECOVERY_TICKS = 80,
            RECLAIM_TICKS = 7, BARRICADE_RECLAIM_LOCK_TICKS = 20;
    public enum StrikeResult { NONE, ANCHOR, PERFECT }
    public static final double RECLAIM_COOLDOWN_REFUND_RATIO = 0.30;
    public static final String BUFF_RECLAIM = "g1_rivet_reclaim";

    private record Reclaim(ServerLevel level, long anchorUntil, int barricadeId, long finishesAt) {}
    private static final Map<UUID, Anchor> ANCHORS = new HashMap<>();
    private static final Map<UUID, Long> RECOVERY = new HashMap<>();
    private static final Map<UUID, Float> PENDING_YAW = new HashMap<>();
    private static final Map<UUID, Reclaim> RECLAIMS = new HashMap<>();
    private static final ThreadLocal<Boolean> DEPLOY_COMMITTED = ThreadLocal.withInitial(() -> false);

    public static boolean deployWithRotation(ServerPlayer player, float yawOffsetDeg) {
        if (player == null) return false;
        UUID id = player.getUUID();
        PENDING_YAW.put(id, RivetInputState.normalizeDeg(yawOffsetDeg));
        DEPLOY_COMMITTED.set(false);
        try {
            SkillSystem.cast(player, 1);
            return Boolean.TRUE.equals(DEPLOY_COMMITTED.get());
        } finally {
            PENDING_YAW.remove(id);
            DEPLOY_COMMITTED.remove();
        }
    }

    public static boolean isReclaiming(ServerPlayer player) {
        return player != null && RECLAIMS.containsKey(player.getUUID());
    }

    public static boolean startReclaim(ServerPlayer player) {
        if (player == null || !AbilityRuntime.valid(player)) return false;
        var data = PlayerDataProvider.get(player);
        if (!"rivet".equals(data.getCharacterId())) return false;
        if (data.getBuff("g1_stun") > 0 || SilenceSystem.isSilenced(player)) return false;
        if (RECLAIMS.containsKey(player.getUUID())) return false;
        Anchor a = anchor(player);
        if (a == null) return false;
        RivetBarricades.Barricade b = a.barricade() ? RivetBarricades.active(player) : null;
        long now = player.level().getGameTime();
        if (a.barricade()) {
            if (b == null || now - b.createdAt < BARRICADE_RECLAIM_LOCK_TICKS) return false;
        }
        if (!canSeeOwnDevice(player, a, b)) return false;
        RECLAIMS.put(player.getUUID(), new Reclaim(player.level(), a.until(), b != null ? b.id : -1, now + RECLAIM_TICKS));
        data.setBuff(BUFF_RECLAIM, RECLAIM_TICKS);
        RivetAudio.playAt(player, a.point(), "anchor_reclaim");
        if (player.connection != null) PlayerDataProvider.syncToClient(player);
        return true;
    }

    public static boolean canSeeOwnDevice(ServerPlayer player, Anchor a, RivetBarricades.Barricade b) {
        if (player == null || a == null || a.level() != player.level()) return false;
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 targetPoint = b != null ? b.visualCenter() : a.point();
        double maxDist2 = PLACEMENT_RANGE * PLACEMENT_RANGE + 0.01;
        boolean inRange = eye.distanceToSqr(a.point()) <= maxDist2
                || (b != null && b.distanceToSurfaceSqr(eye) <= maxDist2);
        if (!inRange) return false;
        boolean aimed = false;
        if (b != null && b.segmentHit(eye, eye.add(look.scale(PLACEMENT_RANGE + 0.5)), 0.45) != null) {
            aimed = true;
        }
        if (!aimed) {
            Vec3 toAnchor = a.point().subtract(eye);
            if (toAnchor.lengthSqr() > 1e-6 && toAnchor.normalize().dot(look) >= 0.85) aimed = true;
        }
        if (!aimed && b != null) {
            Vec3 toCenter = b.visualCenter().subtract(eye);
            if (toCenter.lengthSqr() > 1e-6 && toCenter.normalize().dot(look) >= 0.85) aimed = true;
        }
        if (!aimed) return false;
        var blocks = loadedBlocks(player.level());
        var hit = blocks.clip(new ClipContext(eye, targetPoint, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() == HitResult.Type.MISS) return true;
        if (!a.barricade() && hit.getBlockPos().equals(a.block())
                && hit.getLocation().distanceToSqr(a.point()) <= 0.06) {
            return true;
        }
        return false;
    }

    private static Vec3 rotateHorizontal(Vec3 vec, float degrees) {
        if (Math.abs(degrees) < 1e-4f) return vec;
        double rad = Math.toRadians(degrees);
        double cos = Math.cos(rad);
        double sin = Math.sin(rad);
        return new Vec3(vec.x * cos - vec.z * sin, 0, vec.x * sin + vec.z * cos).normalize();
    }
    public TacticalAnchor(Definition definition) { super(definition); }
    @Override public boolean baseAvailable() { return true; }
    @Override public int getCooldownTicks(int paidRank) { return 160 - 8 * Math.clamp(paidRank, 0, 5); }
    @Override public int cooldownTicks(AbilityRuntime.Cast c) { return getCooldownTicks(c.data.skillLevel(getId())); }
    /** Read-only collision context: even shape-dependent neighbour lookups must not create chunk tickets. */
    static net.minecraft.world.level.BlockGetter loadedBlocks(net.minecraft.world.level.Level level) {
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
        return aimed(player, PENDING_YAW.getOrDefault(player.getUUID(), 0f));
    }

    private static Anchor aimed(ServerPlayer player, float yawOffsetDeg) {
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
            Vec3 toCaster = player.position().subtract(ground).multiply(1, 0, 1);
            Vec3 baseNormal = toCaster.lengthSqr() < 1e-4
                    ? Vec3.directionFromRotation(0, player.getYRot()).scale(-1)
                    : toCaster.normalize();
            Vec3 facingNormal = rotateHorizontal(baseNormal, yawOffsetDeg);
            if (!RivetBarricades.isFootprintValid(player.level(), ground, facingNormal)) {
                return null;
            }
            Vec3 anchorPoint = ground.add(0, 1.15, 0).add(facingNormal.scale(RivetBarricades.HALF_DEPTH + .035));
            Direction approx = Direction.getApproximateNearest(facingNormal.x, 0, facingNormal.z);
            return new Anchor(player.level(), hit.getBlockPos().immutable(), block,
                    anchorPoint, approx, facingNormal, player.level().getGameTime() + BARRICADE_LIFETIME_TICKS, true);
        }
        BlockPos frontPos = hit.getBlockPos().relative(hit.getDirection());
        if (player.level().getChunkSource().getChunkNow(frontPos.getX() >> 4, frontPos.getZ() >> 4) == null
                || !player.level().getWorldBorder().isWithinBounds(frontPos)) return null;
        Vec3 outward = Vec3.atLowerCornerOf(hit.getDirection().getUnitVec3i()).scale(.035);
        return new Anchor(player.level(), hit.getBlockPos().immutable(), block,
                hit.getLocation().add(outward), hit.getDirection(), player.level().getGameTime() + LIFETIME_TICKS);
    }
    @Override public boolean canRelease(AbilityRuntime.Cast c) { return aimed(c.player) != null; }
    @Override public void release(AbilityRuntime.Cast c) {
        Anchor anchor = aimed(c.player);
        if (anchor == null) return;
        cancelReclaim(c.player);
        if (anchor.barricade()) {
            Vec3 groundCenter = anchor.point().subtract(0, 1.15, 0)
                    .subtract(anchor.normalVec().scale(RivetBarricades.HALF_DEPTH + .035));
            RivetBarricades.spawn(c.player, groundCenter, anchor.normalVec(), anchor.until());
        } else {
            RivetBarricades.remove(c.player, RivetBarricades.RemovalReason.REPLACED);
        }
        ANCHORS.put(c.player.getUUID(), anchor);
        DEPLOY_COMMITTED.set(true);
        if (!anchor.barricade()) {
            RivetVfx.anchor(c, anchor.point(), anchor.normalVec(), anchorState(c.player));
        }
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
    public static StrikeResult consumeStrikeResult(ServerPlayer player, Vec3 wallContact,
            RivetBarricades.Barricade hitBarricade, boolean guardrail) {
        if (recovery(player) > 0 || !TrainingGround.canFight(player)) return StrikeResult.NONE;
        var anchor = anchor(player);
        if (anchor != null && wallContact != null
                && anchor.point().distanceToSqr(wallContact) <= PERFECT_STRIKE_RADIUS * PERFECT_STRIKE_RADIUS + 1e-6) {
            RECOVERY.put(player.getUUID(), player.level().getGameTime() + PERFECT_STRIKE_RECOVERY_TICKS);
            return StrikeResult.PERFECT;
        }
        if (guardrail) {
            RECOVERY.put(player.getUUID(), player.level().getGameTime() + STRIKE_RECOVERY_TICKS);
            return StrikeResult.ANCHOR;
        }
        if (anchor == null) return StrikeResult.NONE;
        boolean barricadeMatch = hitBarricade != null && hitBarricade.ownerId.equals(player.getUUID());
        if (!barricadeMatch && (wallContact == null
                || anchor.point().distanceToSqr(wallContact) > STRIKE_RADIUS * STRIKE_RADIUS + .000001)) {
            return StrikeResult.NONE;
        }
        RECOVERY.put(player.getUUID(), player.level().getGameTime() + STRIKE_RECOVERY_TICKS);
        return StrikeResult.ANCHOR;
    }
    public static boolean consumeStrike(ServerPlayer player, Vec3 wallContact) {
        return consumeStrikeResult(player, wallContact, null, false) != StrikeResult.NONE;
    }
    public static boolean consumeStrike(ServerPlayer player, Vec3 wallContact,
            RivetBarricades.Barricade hitBarricade, boolean guardrail) {
        return consumeStrikeResult(player, wallContact, hitBarricade, guardrail) != StrikeResult.NONE;
    }
    private static void cancelReclaim(ServerPlayer player) {
        if (RECLAIMS.remove(player.getUUID()) != null) {
            PlayerDataProvider.get(player).setBuff(BUFF_RECLAIM, 0);
        }
    }

    private static void tickReclaim(ServerPlayer player) {
        Reclaim rec = RECLAIMS.get(player.getUUID());
        if (rec == null) return;
        var data = PlayerDataProvider.get(player);
        long now = player.level().getGameTime();
        Anchor a = anchor(player);
        RivetBarricades.Barricade b = a != null && a.barricade() ? RivetBarricades.active(player) : null;
        boolean invalid = !AbilityRuntime.valid(player)
                || rec.level() != player.level()
                || data.getBuff("g1_stun") > 0
                || SilenceSystem.isSilenced(player)
                || a == null
                || a.until() != rec.anchorUntil()
                || (rec.barricadeId() >= 0 && (b == null || b.id != rec.barricadeId()))
                || player.getEyePosition().distanceToSqr(a.point()) > (PLACEMENT_RANGE + 0.5) * (PLACEMENT_RANGE + 0.5);
        if (invalid) {
            cancelReclaim(player);
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
            return;
        }
        int remainingTicks = (int) Math.max(0, rec.finishesAt() - now);
        if (remainingTicks > 0) {
            data.setBuff(BUFF_RECLAIM, remainingTicks);
            return;
        }
        RECLAIMS.remove(player.getUUID());
        data.setBuff(BUFF_RECLAIM, 0);
        if (a.barricade()) {
            RivetBarricades.remove(player, RivetBarricades.RemovalReason.RECLAIMED);
        }
        ANCHORS.remove(player.getUUID());
        RivetVfx.anchorInactive(player);
        var wSkill = FirstGroupSkills.node("rivet", 3);
        if (wSkill != null) {
            int curCd = data.getCooldown(wSkill.getId());
            if (curCd > 0) {
                int refund = (int) Math.round(curCd * RECLAIM_COOLDOWN_REFUND_RATIO);
                data.setCooldown(wSkill.getId(), Math.max(0, curCd - refund));
            }
        }
        if (player.connection != null) PlayerDataProvider.syncToClient(player);
    }

    public static int anchorState(ServerPlayer player) {
        if (player == null) return 0;
        if (RivetInertia.isTowing(player)) return 2;
        return anchorReady(player) ? 1 : 0;
    }

    public static void tick(ServerPlayer player) {
        tickReclaim(player);
        var anchor = anchor(player);
        var data = com.myriad.player.PlayerDataProvider.get(player);
        data.setBuff("g1_rivet_anchor_remaining", remaining(player));
        data.setBuff("g1_rivet_anchor_recovery", recovery(player));
        data.setBuff("g1_rivet_anchor_active", anchor == null ? 0 : 1);
        data.setBuff("g1_rivet_tow_reachable", anchor != null && TowCable.canReach(player) ? 1 : 0);
        int distTenths = anchor == null || anchor.level() != player.level()
                ? 0 : (int) Math.min(999, Math.round(anchor.point().distanceTo(player.position()) * 10.0));
        data.setBuff("g1_rivet_anchor_dist", distTenths);
        if (anchor == null) { RivetVfx.anchorInactive(player); return; }
        if (anchor.barricade()) return;
        if (player.level().getGameTime() % 4 != 0) return;
        var skill = FirstGroupSkills.node("rivet", 3);
        int state = anchorState(player);
        if (skill != null) RivetVfx.anchor(AbilityRuntime.context(player, skill), anchor.point(),
                anchor.normalVec(), state);
    }
    public static void clear(ServerPlayer player) {
        ANCHORS.remove(player.getUUID()); RECOVERY.remove(player.getUUID());
        PENDING_YAW.remove(player.getUUID()); RECLAIMS.remove(player.getUUID());
        var data = com.myriad.player.PlayerDataProvider.get(player);
        data.setBuff("g1_rivet_anchor_remaining", 0);
        data.setBuff("g1_rivet_anchor_recovery", 0);
        data.setBuff("g1_rivet_anchor_active", 0);
        data.setBuff("g1_rivet_tow_reachable", 0);
        data.setBuff("g1_rivet_anchor_dist", 0);
        data.setBuff(BUFF_RECLAIM, 0);
    }
}
