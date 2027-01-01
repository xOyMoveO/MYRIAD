package com.myriad.game.ai;

/**
 * Per-seat AI numeric assist configuration (damage output, tankiness via incoming damage division,
 * and gold/XP income scaling). Bounded to [50%, 200%] in 5% steps; default is 100% (disabled).
 *
 * <p>Human seats are strictly forbidden from carrying non-default assist values.
 */
public record AiStatAssist(int damagePercent, int tankinessPercent, int incomePercent, int xpPercent) {
    public AiStatAssist(int damagePercent, int tankinessPercent, int incomePercent) {
        this(damagePercent,tankinessPercent,incomePercent,incomePercent);
    }

    public static final int MIN_PERCENT = 50;
    public static final int MAX_PERCENT = 200;
    public static final int STEP_PERCENT = 5;
    public static final int DEFAULT_PERCENT = 100;

    public static final AiStatAssist NONE = new AiStatAssist(DEFAULT_PERCENT, DEFAULT_PERCENT, DEFAULT_PERCENT);

    public record Validation(boolean valid, AiStatAssist value, String reason) {
        public static Validation ok(AiStatAssist value) {
            return new Validation(true, value, "");
        }

        public static Validation fail(String reason) {
            return new Validation(false, null, reason);
        }
    }

    public AiStatAssist {
        if (!isValidPercent(damagePercent) || !isValidPercent(tankinessPercent) || !isValidPercent(incomePercent) || !isValidPercent(xpPercent)) {
            throw new IllegalArgumentException("AI stat assist must be within [50, 200] in steps of 5: "
                    + damagePercent + "/" + tankinessPercent + "/" + incomePercent);
        }
    }

    public static boolean isValidPercent(int percent) {
        return percent >= MIN_PERCENT
                && percent <= MAX_PERCENT
                && (percent - MIN_PERCENT) % STEP_PERCENT == 0;
    }

    public static Validation validate(int damagePercent, int tankinessPercent, int incomePercent) {
        if (!isValidPercent(damagePercent)) {
            return Validation.fail("invalid_damage_percent:" + damagePercent);
        }
        if (!isValidPercent(tankinessPercent)) {
            return Validation.fail("invalid_tankiness_percent:" + tankinessPercent);
        }
        if (!isValidPercent(incomePercent)) {
            return Validation.fail("invalid_income_percent:" + incomePercent);
        }
        return Validation.ok(new AiStatAssist(damagePercent, tankinessPercent, incomePercent));
    }

    public static Validation validateUniform(int percent) {
        return validate(percent, percent, percent);
    }

    public static Validation validateForSeat(ParticipantType seatType, int damagePercent, int tankinessPercent, int incomePercent) {
        if (seatType == null) {
            return Validation.fail("missing_seat_type");
        }
        Validation base = validate(damagePercent, tankinessPercent, incomePercent);
        if (!base.valid()) {
            return base;
        }
        if (seatType == ParticipantType.HUMAN && !base.value().isDefault()) {
            return Validation.fail("human_seat_assist_forbidden");
        }
        return base;
    }

    public static Validation validateForSeat(ParticipantType seatType, AiStatAssist assist) {
        if (seatType == null) {
            return Validation.fail("missing_seat_type");
        }
        AiStatAssist resolved = assist == null ? NONE : assist;
        if (seatType == ParticipantType.HUMAN && !resolved.isDefault()) {
            return Validation.fail("human_seat_assist_forbidden");
        }
        return Validation.ok(resolved);
    }

    public static AiStatAssist uniform(int percent) {
        return new AiStatAssist(percent, percent, percent);
    }

    public boolean isDefault() {
        return damagePercent == DEFAULT_PERCENT
                && tankinessPercent == DEFAULT_PERCENT
                && incomePercent == DEFAULT_PERCENT && xpPercent == DEFAULT_PERCENT;
    }

    /** Applies outgoing damage scaling once; 100% returns the exact original float. */
    public float scaleOutgoingDamage(float damage) {
        if (damagePercent == DEFAULT_PERCENT || !Float.isFinite(damage) || damage <= 0.0F) {
            return damage;
        }
        return (float) (damage * (damagePercent / 100.0));
    }

    /**
     * Converts tankiness multiplier into incoming damage scaling (damage / (tankiness / 100)).
     * 200% tankiness halves incoming damage; 50% tankiness doubles incoming damage; 100% is identity.
     */
    public float scaleIncomingDamage(float damage) {
        if (tankinessPercent == DEFAULT_PERCENT || !Float.isFinite(damage) || damage <= 0.0F) {
            return damage;
        }
        return (float) (damage / (tankinessPercent / 100.0));
    }

    public int scaleXp(int amount) {
        return amount <= 0 ? amount : (int)Math.min(Integer.MAX_VALUE, Math.round(amount * (xpPercent / 100.0)));
    }

    /** Applies gold income scaling once for this seat only; 100% returns the exact original integer. */
    public int scaleIncome(int amount) {
        if (incomePercent == DEFAULT_PERCENT || amount <= 0) {
            return amount;
        }
        long scaled = Math.round(amount * (incomePercent / 100.0));
        return (int) Math.clamp(scaled, 0L, Integer.MAX_VALUE);
    }
}
