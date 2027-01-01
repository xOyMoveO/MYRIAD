package com.myriad.game.ai;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.character.skills.rivet.RivetPush;
import com.myriad.network.payload.AbilityMotionPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.component.UseEffects;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * Server-authoritative per-tick movement and turn-rate controller for one clientless AI hero.
 *
 * <p>Consumes at most one movement and bounded-turn command per tick, preserving vanilla gravity,
 * block collision, knockback, local ActionTime movement modifiers, server-owned leaps, and
 * skill-initiated motion impulses without double-applying forces.
 */
public final class AiMotionController {
    public static final float DEFAULT_MAX_TURN_DEG_PER_TICK = 28.0F;
    private static final double DASH_SPEED = 1.0;

    public record MoveInput(float forward, float strafe, boolean jump, boolean sprint, boolean sneak) {
        public static final MoveInput NONE = new MoveInput(0.0F, 0.0F, false, false, false);

        public MoveInput {
            forward = Float.isFinite(forward) ? Mth.clamp(forward, -1.0F, 1.0F) : 0.0F;
            strafe = Float.isFinite(strafe) ? Mth.clamp(strafe, -1.0F, 1.0F) : 0.0F;
            if (sneak) {
                sprint = false;
            }
            if (forward <= 0.0F) {
                sprint = false;
            }
        }
    }

    public record AimCommand(float targetYaw, float targetPitch, float maxYawDegPerTick, float maxPitchDegPerTick) {
        public AimCommand {
            targetYaw = Float.isFinite(targetYaw) ? Mth.wrapDegrees(targetYaw) : 0.0F;
            targetPitch = Float.isFinite(targetPitch) ? Mth.clamp(targetPitch, -90.0F, 90.0F) : 0.0F;
            maxYawDegPerTick = Float.isFinite(maxYawDegPerTick) && maxYawDegPerTick > 0.0F
                    ? maxYawDegPerTick : DEFAULT_MAX_TURN_DEG_PER_TICK;
            maxPitchDegPerTick = Float.isFinite(maxPitchDegPerTick) && maxPitchDegPerTick > 0.0F
                    ? maxPitchDegPerTick : DEFAULT_MAX_TURN_DEG_PER_TICK;
        }
    }

    private MoveInput pendingMove = MoveInput.NONE;
    private float navigationYaw = Float.NaN;
    private AimCommand pendingAim;
    private long lastSubmittedMoveTick = Long.MIN_VALUE;
    private long lastSubmittedAimTick = Long.MIN_VALUE;

    // Client-cooperative dash / parabola / star-pull motion state (mirrors DashController / StarPullController).
    private float dashDirX;
    private float dashDirY;
    private float dashDirZ;
    private int dashRemainingTicks;
    private int dashTotalTicks;
    private boolean parabolic;
    private Vec3 boundedTarget;
    private float paraDeltaX;
    private float paraDeltaY;
    private float paraDeltaZ;
    private float paraArcHeight;

    private double starCenterX;
    private double starCenterZ;
    private double starStrength;
    private double starBlend;
    private int starRemainingTicks;

    /** Submits movement input for the current tick; at most one input is accepted per tick. */
    public boolean submitMove(MoveInput input, long gameTime) {
        if (lastSubmittedMoveTick == gameTime) {
            return false;
        }
        lastSubmittedMoveTick = gameTime;
        pendingMove = input == null ? MoveInput.NONE : input;
        navigationYaw = Float.NaN;
        return true;
    }

    /**
     * The navigator computed keys relative to the camera at planning time. Preserve its world
     * direction even when tracking a combat target turns the camera before travel this tick.
     * Explicit skill inputs (e.g. a backstep) remain camera-relative via {@link #submitMove}.
     */
    public boolean submitNavigation(MoveInput input, float plannedYaw, long gameTime) {
        if (!submitMove(input, gameTime)) return false;
        navigationYaw = plannedYaw;
        return true;
    }

    private static MoveInput reorient(MoveInput move, float yawChange) {
        if (yawChange == 0 || (move.forward() == 0 && move.strafe() == 0)) return move;
        float angle = (float) Math.toRadians(Mth.wrapDegrees(yawChange));
        float cos = Mth.cos(angle), sin = Mth.sin(angle);
        float forward = move.forward() * cos - move.strafe() * sin;
        float strafe = move.strafe() * cos + move.forward() * sin;
        float scale = 1.0f / Math.max(1.0f, Mth.sqrt(forward * forward + strafe * strafe));
        // A sprint jump also imparts a vanilla impulse along the view axis. Don't launch
        // sideways into a wall when we turn away from the route on the takeoff tick.
        boolean sprint = move.sprint() && forward * scale > (move.jump() ? 0.94f : 0.52f);
        return new MoveInput(forward * scale, strafe * scale, move.jump(), sprint, move.sneak());
    }

    /** Submits a turn-rate-limited look command for the current tick; at most one per tick. */
    public boolean submitAim(float targetYaw, float targetPitch, float maxDegPerTick, long gameTime) {
        return submitAim(new AimCommand(targetYaw, targetPitch, maxDegPerTick, maxDegPerTick), gameTime);
    }

    public boolean submitAim(AimCommand aim, long gameTime) {
        if (lastSubmittedAimTick == gameTime || aim == null) {
            return false;
        }
        lastSubmittedAimTick = gameTime;
        pendingAim = aim;
        return true;
    }

    public boolean isDashing() {
        return dashRemainingTicks > 0;
    }

    /** Clears all pending movement, aiming, and transient motion states (used on death or cleanup). */
    public void clearLifeState() {
        pendingMove = MoveInput.NONE;
        navigationYaw = Float.NaN;
        pendingAim = null;
        lastSubmittedMoveTick = Long.MIN_VALUE;
        lastSubmittedAimTick = Long.MIN_VALUE;
        dashRemainingTicks = 0;
        dashTotalTicks = 0;
        parabolic = false;
        boundedTarget = null;
        starRemainingTicks = 0;
    }

    void acceptDash(float x, float y, float z, int ticks) {
        boundedTarget = null;
        if (ticks < 0) {
            dashRemainingTicks = 0;
            dashTotalTicks = 0;
            parabolic = false;
            return;
        }
        dashDirX = x;
        dashDirY = y;
        dashDirZ = z;
        dashRemainingTicks = ticks;
        dashTotalTicks = ticks;
        parabolic = false;
    }

    void acceptBoundedMotion(AbilityMotionPayload motion) {
        acceptDash(motion.x(), motion.y(), motion.z(), Mth.clamp(motion.ticks(), 1, 3));
        boundedTarget = new Vec3(motion.tx(), motion.ty(), motion.tz());
    }

    void acceptParabola(float dx, float dy, float dz, float arcHeight, int ticks) {
        boundedTarget = null;
        paraDeltaX = dx;
        paraDeltaY = dy;
        paraDeltaZ = dz;
        paraArcHeight = arcHeight;
        dashRemainingTicks = ticks;
        dashTotalTicks = Math.max(1, ticks);
        parabolic = true;
    }

    void acceptStarPull(float centerX, float centerZ, float strength, float blend, int ticks) {
        starCenterX = centerX;
        starCenterZ = centerZ;
        starStrength = strength;
        starBlend = blend;
        starRemainingTicks = Math.max(0, ticks);
    }

    void onLeapFinished(Vec3 velocity) {
        dashRemainingTicks = 0;
        dashTotalTicks = 0;
        parabolic = false;
        boundedTarget = null;
    }

    /**
     * Executes one authoritative physics & simulation step for {@code player}.
     * Consumes the pending move and aim commands once and resets them for the next tick.
     */
    void step(ServerPlayer player, long gameTime) {
        MoveInput move = pendingMove;
        float plannedYaw = navigationYaw;
        AimCommand aim = pendingAim;
        pendingMove = MoveInput.NONE;
        navigationYaw = Float.NaN;
        pendingAim = null;

        if (!player.isAlive() || player.isSpectator()) {
            player.xxa = 0.0F;
            player.zza = 0.0F;
            player.setJumping(false);
            player.setSprinting(false);
            player.setShiftKeyDown(false);
            player.setLastClientInput(Input.EMPTY);
            if (player instanceof AiHeroPlayer) player.doTick();
            syncAfterTick(player);
            return;
        }

        applyBoundedTurn(player, aim);
        if (Float.isFinite(plannedYaw)) {
            move = reorient(move, player.getYRot() - plannedYaw);
        }

        boolean leapOwned = AbilityRuntime.ownsLeapPosition(player);
        PlayerData data = PlayerDataProvider.get(player);
        boolean stunned = data != null && data.getBuff("g1_stun") > 0;
        boolean rooted = data != null && (data.getBuff("g1_root") > 0 || RivetPush.rootRemaining(player) > 0);
        SkillChargeSystem.View charge = SkillChargeSystem.view(player);
        boolean chargeFrozen = charge != null && charge.walkFactor() <= 0.0F;
        boolean chargeWalking = charge != null && charge.walkFactor() > 0.0F;

        boolean motionDriven = false;
        if (!leapOwned) {
            motionDriven = applySkillMotion(player);
        } else {
            dashRemainingTicks = 0;
            boundedTarget = null;
        }

        if (leapOwned || motionDriven || stunned || rooted || chargeFrozen) {
            player.xxa = 0.0F;
            player.zza = 0.0F;
            player.setJumping(false);
            player.setSprinting(false);
            player.setShiftKeyDown(false);
            player.setLastClientInput(Input.EMPTY);
        } else {
            boolean allowJump = !chargeWalking && move.jump();
            boolean allowSprint = !chargeWalking && !move.sneak() && move.sprint()
                    && move.forward() > 0.0F && (!player.isUsingItem() || useEffects(player).canSprint());
            player.setShiftKeyDown(move.sneak());
            player.setSprinting(allowSprint);
            player.setJumping(allowJump);

            Vec2 scaled = modifyInput(player, new Vec2(move.strafe(), move.forward()));
            player.xxa = scaled.x;
            player.zza = scaled.y;
            player.setLastClientInput(new Input(
                    move.forward() > 0.05F,
                    move.forward() < -0.05F,
                    move.strafe() > 0.05F,
                    move.strafe() < -0.05F,
                    allowJump,
                    move.sneak(),
                    allowSprint));
        }

        // Player.aiStep updates setSpeed AFTER super.aiStep(); prime it beforehand so tick 1 matches LocalPlayer.
        player.setSpeed((float) player.getAttributeValue(Attributes.MOVEMENT_SPEED));
        player.yHeadRot = player.getYRot();

        player.xo = player.getX();
        player.yo = player.getY();
        player.zo = player.getZ();
        if (player instanceof AiHeroPlayer) player.doTick();

        if (!(player instanceof AiHeroPlayer)) {
            // Vanilla already ticks connected players. Integrate the controller movement only.
            if (!leapOwned) {
                if (move.jump() && player.onGround() && !motionDriven && !rooted && !stunned) player.jumpFromGround();
                player.travel(new Vec3(player.xxa,0,player.zza));
            }
            player.connection.teleport(player.getX(),player.getY(),player.getZ(),player.getYRot(),player.getXRot());
        }
        if (!leapOwned) {
            applyStarPull(player);
        }

        player.yHeadRot = player.getYRot();
        syncAfterTick(player);
    }

    private void applyBoundedTurn(ServerPlayer player, AimCommand aim) {
        if (aim == null) return;
        float currentYaw = player.getYRot();
        float currentPitch = player.getXRot();
        float yawDelta = Mth.wrapDegrees(aim.targetYaw() - currentYaw);
        float pitchDelta = aim.targetPitch() - currentPitch;
        float nextYaw = currentYaw + Mth.clamp(yawDelta, -aim.maxYawDegPerTick(), aim.maxYawDegPerTick());
        float nextPitch = Mth.clamp(
                currentPitch + Mth.clamp(pitchDelta, -aim.maxPitchDegPerTick(), aim.maxPitchDegPerTick()),
                -90.0F, 90.0F);
        player.setYRot(nextYaw);
        player.setXRot(nextPitch);
        player.setYHeadRot(nextYaw);
    }

    private boolean applySkillMotion(ServerPlayer player) {
        if (dashRemainingTicks <= 0) {
            return false;
        }
        if (parabolic) {
            int age = dashTotalTicks - dashRemainingTicks;
            double t0 = age / (double) dashTotalTicks;
            double t1 = (age + 1) / (double) dashTotalTicks;
            double arcStep = 4.0 * paraArcHeight * (t1 * (1.0 - t1) - t0 * (1.0 - t0));
            player.setDeltaMovement(paraDeltaX / dashTotalTicks,
                    paraDeltaY / dashTotalTicks + arcStep,
                    paraDeltaZ / dashTotalTicks);
        } else {
            Vec3 velocity = new Vec3(dashDirX * DASH_SPEED, dashDirY * DASH_SPEED, dashDirZ * DASH_SPEED);
            if (boundedTarget != null) {
                velocity = AbilityTargeting.clampPrediction(player.position(), boundedTarget, velocity);
                if (velocity.lengthSqr() == 0.0) {
                    dashRemainingTicks = 0;
                    boundedTarget = null;
                    player.setDeltaMovement(Vec3.ZERO);
                    return true;
                }
            }
            player.setDeltaMovement(velocity);
        }
        dashRemainingTicks--;
        if (dashRemainingTicks <= 0) {
            boundedTarget = null;
            parabolic = false;
        }
        return true;
    }

    private void applyStarPull(ServerPlayer player) {
        if (starRemainingTicks <= 0) return;
        starRemainingTicks--;
        if (dashRemainingTicks > 0) return;
        Vec3 delta = new Vec3(starCenterX - player.getX(), 0.0, starCenterZ - player.getZ());
        if (delta.horizontalDistanceSqr() <= 0.12) return;
        Vec3 pull = delta.normalize().scale(starStrength);
        Vec3 velocity = player.getDeltaMovement();
        player.setDeltaMovement(velocity.x * starBlend + pull.x, velocity.y, velocity.z * starBlend + pull.z);
    }

    private static UseEffects useEffects(ServerPlayer player) {
        return player.getUseItem().getOrDefault(DataComponents.USE_EFFECTS, UseEffects.DEFAULT);
    }

    /** Match LocalPlayer. For example the Guixia bow allows full speed during draw;
     * the separate full-draw passive slow is already on the movement attribute. */
    public static float itemUseSpeedMultiplier(ServerPlayer player) {
        return player.isUsingItem() && !player.isPassenger() ? useEffects(player).speedMultiplier() : 1.0f;
    }

    private static Vec2 modifyInput(ServerPlayer player, Vec2 input) {
        if (input.lengthSquared() == 0.0F) {
            return input;
        }
        Vec2 scaled = input.scale(0.98F * itemUseSpeedMultiplier(player) / Math.max(1f, input.length()));
        if (player.isCrouching() || player.isVisuallyCrawling()) {
            float sneakFactor = (float) player.getAttributeValue(Attributes.SNEAKING_SPEED);
            scaled = scaled.scale(sneakFactor);
        }
        float maxComponent = Math.max(Math.abs(scaled.x), Math.abs(scaled.y));
        if (maxComponent <= 0.0F) {
            return scaled;
        }
        float norm = scaled.length();
        // LocalPlayer's distance from the origin to the unit square along this input
        // direction is norm / maxComponent. Cap the resulting movement at unit length.
        return scaled.scale(Math.min(norm / maxComponent, 1.0f / norm));
    }

    private static void syncAfterTick(ServerPlayer player) {
        if (player.connection != null) {
            player.connection.resetPosition();
        }
        if (player.level().players().contains(player)) {
            player.level().getChunkSource().move(player);
        }
    }
}
