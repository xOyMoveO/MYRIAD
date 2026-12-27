package com.myriad.network.payload;

import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** One attacker-only contact. No entity, position, amount, count, skill or server timestamp. */
public record HitFeedbackPayload(Target target, Contact contact, boolean critical, Strength strength)
        implements CustomPacketPayload {
    public enum Target {
        GENERIC(0, 180), UNIT(1, 120), STRUCTURE(2, 160), BOSS(2, 160), HERO(3, 180);

        final int priority;
        final int duration;

        Target(int priority, int duration) {
            this.priority = priority;
            this.duration = duration;
        }
    }

    public enum Contact { HIT, BLOCK, BREAK }
    public enum Strength { DIRECT, FIRST_PULSE, WEAK }

    public HitFeedbackPayload {
        Objects.requireNonNull(target);
        Objects.requireNonNull(contact);
        Objects.requireNonNull(strength);
        if (target == Target.GENERIC && contact != Contact.HIT) {
            throw new IllegalArgumentException("Generic hit cannot disclose shield state");
        }
    }

    /** Compare complete receipts. Never promote just one flag from another target. */
    public int priority() {
        if (strength == Strength.WEAK) return -1;
        int detail = contact == Contact.BREAK ? 3 : critical ? 2 : contact == Contact.BLOCK ? 1 : 0;
        return target.priority * 8 + (strength == Strength.DIRECT ? 4 : 0) + detail;
    }

    public int durationMillis() {
        if (strength == Strength.WEAK) return 100;
        if (critical) return 260;
        return switch (contact) {
            case HIT -> target.duration;
            case BLOCK -> 180;
            case BREAK -> 220;
        };
    }

    public static final Type<HitFeedbackPayload> TYPE = new Type<>(Identifier.parse("myriad:hit_feedback"));
    // 3 target bits, 2 contact bits, 1 critical bit, 2 strength bits.
    public static final StreamCodec<FriendlyByteBuf, HitFeedbackPayload> CODEC = StreamCodec.ofMember(
            (p, b) -> b.writeByte(p.target.ordinal() | p.contact.ordinal() << 3
                    | (p.critical ? 32 : 0) | p.strength.ordinal() << 6), HitFeedbackPayload::decode);

    private static HitFeedbackPayload decode(FriendlyByteBuf buf) {
        int bits = buf.readUnsignedByte();
        int target = bits & 7, contact = (bits >> 3) & 3, strength = bits >> 6;
        if (target >= Target.values().length || contact >= Contact.values().length
                || strength >= Strength.values().length) throw new IllegalArgumentException("Invalid hit marker");
        return new HitFeedbackPayload(Target.values()[target], Contact.values()[contact],
                (bits & 32) != 0, Strength.values()[strength]);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
