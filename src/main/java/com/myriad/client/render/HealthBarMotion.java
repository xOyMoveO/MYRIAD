package com.myriad.client.render;

/**
 * 通用血条掉血 / 治疗 / 破盾动画状态机（纯数值，无客户端类依赖，便于服务端无头测试验证）。
 *
 * <p>掉血节奏遵循「受击瞬闪 (0~120ms) → 残影停顿 (0~140ms) → 三次缓出追赶 (140~520ms)」，
 * 连续受击时保持残影平滑衔接不卡死；大额掉血触发有界阻尼微震，并在结束时精确归零。
 */
public final class HealthBarMotion {
    public static final long HOLD_MS = 140L;
    public static final long CHASE_MS = 380L;
    public static final long FLASH_MS = 120L;
    public static final long SHAKE_MS = 150L;
    public static final long HEAL_MS = 260L;
    public static final long SHIELD_BREAK_MS = 160L;

    private float previousHealth = -1.0F;
    private float previousShield = 0.0F;
    private float trailFrom = 0.0F;
    private long chaseStart = 0L;

    private long flashStart = Long.MIN_VALUE;
    private float flashStrength = 0.0F;

    private long shakeStart = Long.MIN_VALUE;
    private float shakeTrauma = 0.0F;

    private float healedFrom = 0.0F;
    private long healAt = Long.MIN_VALUE;

    private float brokenShield = 0.0F;
    private long brokenAt = Long.MIN_VALUE;

    /** 推进一次生命/护盾采样，仅在数值变化时触发对应动画。 */
    public void sample(float health, float maxHealth, float shield, long nowMs) {
        if (!Float.isFinite(health) || !Float.isFinite(maxHealth) || maxHealth <= 0.0F) {
            clear();
            return;
        }
        float clampedHp = Math.max(0.0F, health);
        float clampedShield = Float.isFinite(shield) ? Math.max(0.0F, shield) : 0.0F;

        if (previousHealth >= 0.0F) {
            if (previousHealth > clampedHp + 0.01F) {
                float lost = previousHealth - clampedHp;
                float ratio = Math.clamp(lost / maxHealth, 0.0F, 1.0F);
                onDamage(previousHealth, ratio, nowMs);
            } else if (clampedHp > previousHealth + 0.01F) {
                healedFrom = previousHealth;
                healAt = nowMs;
                trailFrom = 0.0F;
                chaseStart = 0L;
            }
            if (previousShield > 0.01F && clampedShield <= 0.01F) {
                brokenShield = previousShield;
                brokenAt = nowMs;
            }
        }
        previousHealth = clampedHp;
        previousShield = clampedShield;
    }

    /** 外部显式触发一次掉血脉冲（用于仅追踪生命值的场景）。 */
    public void onDamage(float previousHp, float lossRatio, long nowMs) {
        float edge = trailValue(previousHp, nowMs);
        // 首次受击停顿 HOLD_MS 让玩家看清掉血量；连击期间无缝衔接当前拖尾前沿不重复卡停。
        chaseStart = edge > previousHp + 0.01F ? Math.max(chaseStart, nowMs) : nowMs + HOLD_MS;
        trailFrom = edge;

        float strength = Math.clamp(0.45F + lossRatio * 4.5F, 0.45F, 1.0F);
        float currentFlash = flashAlpha(nowMs);
        // 限制高频闪烁叠加强度，避免刺眼频闪。
        flashStrength = Math.min(1.0F, Math.max(currentFlash * 0.85F, strength));
        flashStart = nowMs;

        if (lossRatio >= 0.025F) {
            float existing = shakeIntensity(nowMs);
            shakeTrauma = Math.clamp(existing + Math.min(0.65F, 0.24F + lossRatio * 2.2F), 0.0F, 1.0F);
            shakeStart = nowMs;
        }
    }

    /** 当前残影对应的生命值前沿（三次缓出：先快后稳，精准贴合当前血量）。 */
    public float trailValue(float currentHp, long nowMs) {
        if (trailFrom <= currentHp) {
            return currentHp;
        }
        if (nowMs <= chaseStart) {
            return trailFrom;
        }
        float elapsed = (nowMs - chaseStart) / (float) CHASE_MS;
        if (elapsed >= 1.0F) {
            return currentHp;
        }
        float inv = 1.0F - elapsed;
        float remaining = inv * inv * inv;
        return currentHp + (trailFrom - currentHp) * remaining;
    }

    /** 受击瞬闪强度（0~1），120ms 内二次缓出归零。 */
    public float flashAlpha(long nowMs) {
        if (flashStart == Long.MIN_VALUE || nowMs < flashStart) {
            return 0.0F;
        }
        long dt = nowMs - flashStart;
        if (dt >= FLASH_MS) {
            return 0.0F;
        }
        float inv = 1.0F - dt / (float) FLASH_MS;
        return flashStrength * inv * inv;
    }

    /** 当前剩余震动创伤强度（0~1），150ms 内归零。 */
    public float shakeIntensity(long nowMs) {
        if (shakeStart == Long.MIN_VALUE || nowMs < shakeStart) {
            return 0.0F;
        }
        long dt = nowMs - shakeStart;
        if (dt >= SHAKE_MS) {
            return 0.0F;
        }
        return shakeTrauma * (1.0F - dt / (float) SHAKE_MS);
    }

    /** 平滑阻尼正弦水平微震像素偏移（绝不使用逐帧随机抖动），静止后恒为 0。 */
    public int shakeOffsetPx(long nowMs, float maxPixels) {
        float trauma = shakeIntensity(nowMs);
        if (trauma <= 0.0F || maxPixels <= 0.0F) {
            return 0;
        }
        long dt = nowMs - shakeStart;
        float amplitude = maxPixels * trauma * trauma;
        return Math.round(amplitude * (float) Math.sin(dt * 0.095D));
    }

    /** 治疗高亮脉冲强度（0~1），260ms 内二次缓出归零。 */
    public float healAlpha(long nowMs) {
        if (healAt == Long.MIN_VALUE || nowMs < healAt) {
            return 0.0F;
        }
        long dt = nowMs - healAt;
        if (dt >= HEAL_MS) {
            return 0.0F;
        }
        float inv = 1.0F - dt / (float) HEAL_MS;
        return inv * inv;
    }

    public float healedFrom() {
        return healedFrom;
    }

    /** 破盾残影剩余比例（0~1），160ms 内线性收缩并淡出。 */
    public float shieldBreakRemaining(long nowMs) {
        if (brokenAt == Long.MIN_VALUE || brokenShield <= 0.0F || nowMs < brokenAt) {
            return 0.0F;
        }
        long dt = nowMs - brokenAt;
        if (dt >= SHIELD_BREAK_MS) {
            return 0.0F;
        }
        return 1.0F - dt / (float) SHIELD_BREAK_MS;
    }

    public float brokenShield() {
        return brokenShield;
    }

    public void clear() {
        previousHealth = -1.0F;
        previousShield = 0.0F;
        trailFrom = 0.0F;
        chaseStart = 0L;
        flashStart = Long.MIN_VALUE;
        flashStrength = 0.0F;
        shakeStart = Long.MIN_VALUE;
        shakeTrauma = 0.0F;
        healedFrom = 0.0F;
        healAt = Long.MIN_VALUE;
        brokenShield = 0.0F;
        brokenAt = Long.MIN_VALUE;
    }
}
