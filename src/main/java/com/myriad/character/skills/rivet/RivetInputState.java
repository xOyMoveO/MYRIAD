package com.myriad.character.skills.rivet;

/** Headless client input state machine for Rivet W tap/preview/rotate/cancel/reclaim. */
public final class RivetInputState {
    public static final int HOLD_PREVIEW_TICKS = 4;
    public static final float SCROLL_STEP_DEG = 15f;
    public static final float SNEAK_SCROLL_STEP_DEG = 45f;

    public enum Mode { IDLE, PENDING_W, PREVIEW_W, RECLAIM_W, CANCELLED_W }
    public enum OutputKind { NONE, DEPLOY_W, RECLAIM_W }
    public record Output(OutputKind kind, float yawOffsetDeg) {
        public static final Output NONE = new Output(OutputKind.NONE, 0f);
    }

    private Mode mode = Mode.IDLE;
    private long pressTick;
    private float yawOffsetDeg;

    public Mode mode() { return mode; }
    public float yawOffsetDeg() { return yawOffsetDeg; }
    public boolean isPreviewing() { return mode == Mode.PREVIEW_W; }

    public Output pressW(long tick, boolean sneaking, boolean aimingOwnDevice, boolean reclaimable) {
        if (sneaking && aimingOwnDevice) {
            mode = Mode.RECLAIM_W;
            yawOffsetDeg = 0f;
            return reclaimable ? new Output(OutputKind.RECLAIM_W, 0f) : Output.NONE;
        }
        mode = Mode.PENDING_W;
        pressTick = tick;
        yawOffsetDeg = 0f;
        return Output.NONE;
    }

    public void tickW(long tick) {
        if (mode == Mode.PENDING_W && tick - pressTick >= HOLD_PREVIEW_TICKS) {
            mode = Mode.PREVIEW_W;
        }
    }

    public boolean scroll(double deltaY, boolean sneaking) {
        if (mode != Mode.PREVIEW_W || deltaY == 0.0) return false;
        float step = sneaking ? SNEAK_SCROLL_STEP_DEG : SCROLL_STEP_DEG;
        float dir = deltaY > 0.0 ? 1f : -1f;
        yawOffsetDeg = normalizeDeg(yawOffsetDeg + dir * step);
        return true;
    }

    public boolean rightClick() {
        if (mode != Mode.PREVIEW_W && mode != Mode.PENDING_W) return false;
        mode = Mode.CANCELLED_W;
        yawOffsetDeg = 0f;
        return true;
    }

    public Output releaseW() {
        Mode current = mode;
        float yaw = yawOffsetDeg;
        mode = Mode.IDLE;
        yawOffsetDeg = 0f;
        if (current == Mode.PENDING_W) {
            return new Output(OutputKind.DEPLOY_W, 0f);
        }
        if (current == Mode.PREVIEW_W) {
            return new Output(OutputKind.DEPLOY_W, yaw);
        }
        return Output.NONE;
    }

    public void reset() {
        mode = Mode.IDLE;
        yawOffsetDeg = 0f;
    }

    public static float normalizeDeg(float deg) {
        if (!Float.isFinite(deg)) return 0f;
        float wrapped = deg % 360f;
        if (wrapped > 180f) wrapped -= 360f;
        if (wrapped <= -180f) wrapped += 360f;
        return Math.abs(wrapped) < 1e-4f ? 0f : wrapped;
    }
}
