package com.myriad.combat;

import com.myriad.network.payload.HitFeedbackPayload.Target;
import com.myriad.player.ModShieldSystem;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/** Mutable server damage transaction, entered once at vanilla's accepted damage boundary. */
public final class DamageContext {
    /** Server-only facts. A non-player source (including a tower) never needs an attacker receipt. */
    public record Settlement(LivingEntity target, DamageSource source, float healthLoss, float absorbed,
                             boolean shieldBroken, boolean shieldBreakSound, boolean critical,
                             boolean periodic, String abilitySource) {}

    record Attack(int type, boolean crit, boolean skill, String abilitySource, boolean direct, boolean directBasic) {
        boolean periodic() { return skill && !direct; }
    }

    private static final ScopedValue<DamageContext> ABSORBING = ScopedValue.newInstance();
    private final LivingEntity entity;
    private final DamageSource source;
    private float amount;
    float postDefense;
    private boolean cancelled;
    private boolean shieldBreakSound;
    private boolean shieldBroken;
    private float absorbed;
    private boolean settled;
    private Settlement result;
    Attack attack;
    Target visibleTarget;
    IncomingDamage.Bearing incoming = IncomingDamage.Bearing.UNKNOWN;

    public DamageContext(LivingEntity entity, DamageSource source, float amount) { this.entity=entity; this.source=source; this.amount=amount; }
    public LivingEntity getEntity() { return entity; }
    public DamageSource getSource() { return source; }
    public float getAmount() { return amount; }
    public void setAmount(float amount) { this.amount=amount; }
    public boolean hasShieldBreakSound() { return shieldBreakSound; }
    public void markShieldBreakSound() { shieldBreakSound = true; }
    public boolean isCanceled() { return cancelled; }
    public void setCanceled(boolean value) { cancelled=value; }

    /** Shield callbacks can deal nested damage. A role cue belongs to the innermost consume only. */
    public static void playedShieldBreak(LivingEntity target) {
        if (!ABSORBING.isBound()) return;
        var current = ABSORBING.get();
        if (current.entity == target) current.markShieldBreakSound();
    }

    float consumeShield() {
        if (!ModShieldSystem.hasLayers(entity)) return 0;
        ScopedValue.where(ABSORBING, this).run(() -> absorbed = ModShieldSystem.consume(entity, amount, source));
        shieldBroken = absorbed > 0 && ModShieldSystem.displayValue(entity) == 0;
        return absorbed;
    }

    /** Independent pools finish before vanilla's lethal sentinel. That later callback must be a no-op. */
    Settlement finish(float healthLoss) {
        if (settled) return null;
        settled = true;
        float health = Float.isFinite(healthLoss) ? Math.max(0, healthLoss) : 0;
        float shield = Float.isFinite(absorbed) ? Math.max(0, absorbed) : 0;
        if (health == 0 && shield == 0) return null;
        result = new Settlement(entity, source, health, shield, shieldBroken, shieldBreakSound,
                attack != null && attack.crit(), attack != null && attack.periodic(),
                attack == null ? "" : attack.abilitySource());
        return result;
    }

    public boolean mayShowTarget() { return visibleTarget != null; }
    public Settlement result() { return result; }
}
