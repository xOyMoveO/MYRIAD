package com.myriad.network.payload;

import com.myriad.game.realm.worlds.RealmScene.Hint;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** A per-seat view. Deltas only replace clock fields and current transport positions. */
public record RealmFramePayload(Scope scope, long sequence, long tick, Kind kind, SkyBattlePayload sky,
        Hint hint, Transit transit, int progress, int impact, int remaining) implements CustomPacketPayload {
    public record Scope(UUID session, UUID viewer, long view, String dimension, long version) {}
    public enum Kind { SKY, HINT, CLOCK, HIDE, CLEAR }
    /** CF-1 north/south ferry X. Fixed Z and deck height are shared with the calibrated routes. */
    public record Transit(int open, float north, float south) {
        public Transit {
            if ((open&~255)!=0 || !(Math.abs(north)<=26 && Math.abs(south)<=26))
                throw new IllegalArgumentException("Invalid ferry projection");
        }
    }
    private static final Pattern KEY=Pattern.compile("[a-z0-9_]+(?:[.][a-z0-9_]+)*");
    private static final LongAdder BYTES=new LongAdder();
    public static long encodedBytes() { return BYTES.sum(); }

    public RealmFramePayload {
        if (scope.view<=0 || scope.version<0 || sequence<=0 || tick<0 || (kind==Kind.SKY)!=(sky!=null)
                || (kind==Kind.HINT)!=(hint!=null) || sky!=null && (!sky.session().equals(scope.session) || tick!=sky.tick())
                || transit!=null && (kind!=Kind.SKY && kind!=Kind.CLOCK || sky!=null && sky.cherry())
                || remaining<0 || progress<0 || progress>60 || impact < -1 || impact>127)
            throw new IllegalArgumentException("Invalid realm frame");
        if (hint!=null && (hint.key().length()>96 || !KEY.matcher(hint.key()).matches()
                || hint.remaining()<0 || !Double.isFinite(hint.point().lengthSqr())))
            throw new IllegalArgumentException("Invalid realm hint");
    }

    public static final Type<RealmFramePayload> TYPE=new Type<>(Identifier.parse("myriad:realm_frame_v1"));
    public static final StreamCodec<FriendlyByteBuf,RealmFramePayload> CODEC=
            StreamCodec.ofMember(RealmFramePayload::write,RealmFramePayload::read);
    @Override public Type<RealmFramePayload> type() { return TYPE; }

    private void write(FriendlyByteBuf b) {
        int start=b.writerIndex();
        b.writeUUID(scope.session);
        b.writeUUID(scope.viewer);
        b.writeVarLong(scope.view);
        b.writeUtf(scope.dimension,256);
        b.writeVarLong(scope.version);
        b.writeVarLong(sequence);
        b.writeVarLong(tick);
        b.writeEnum(kind);
        switch (kind) {
            case SKY -> SkyBattlePayload.CODEC.encode(b,sky);
            case HINT -> {
                b.writeUtf(hint.key(),96);
                var point=hint.point();
                b.writeDouble(point.x).writeDouble(point.y).writeDouble(point.z);
                b.writeVarInt(hint.remaining());
                b.writeBoolean(hint.actionable());
            }
            case CLOCK -> {
                b.writeByte(progress).writeByte(impact);
                b.writeVarInt(remaining);
            }
            default -> {}
        }
        b.writeBoolean(transit!=null);
        if (transit!=null) b.writeByte(transit.open).writeFloat(transit.north).writeFloat(transit.south);
        BYTES.add(b.writerIndex()-start);
    }

    private static RealmFramePayload read(FriendlyByteBuf b) {
        var scope=new Scope(b.readUUID(),b.readUUID(),b.readVarLong(),b.readUtf(256),b.readVarLong());
        long sequence=b.readVarLong(), tick=b.readVarLong();
        var kind=b.readEnum(Kind.class);
        SkyBattlePayload sky=null;
        Hint hint=null;
        int progress=0,impact=-1,remaining=0;
        switch (kind) {
            case SKY -> sky=SkyBattlePayload.CODEC.decode(b);
            case HINT -> hint=new Hint(b.readUtf(96),new Vec3(b.readDouble(),b.readDouble(),b.readDouble()),
                    b.readVarInt(),b.readBoolean());
            case CLOCK -> { progress=b.readByte(); impact=b.readByte(); remaining=b.readVarInt(); }
            default -> {}
        }
        var ferry=b.readBoolean() ? new Transit(b.readUnsignedByte(),b.readFloat(),b.readFloat()) : null;
        return new RealmFramePayload(scope,sequence,tick,kind,sky,hint,ferry,progress,impact,remaining);
    }

    /** No client coordinates, target, hint key or nominated recipient. */
    public record Press(UUID session,long view,long sequence,long tick) implements CustomPacketPayload {
        public static final Type<Press> TYPE=new Type<>(Identifier.parse("myriad:realm_action_v1"));
        public static final StreamCodec<FriendlyByteBuf,Press> CODEC=StreamCodec.ofMember((s,b)->{
            b.writeUUID(s.session);
            b.writeVarLong(s.view);
            b.writeVarLong(s.sequence);
            b.writeVarLong(s.tick);
        },b->new Press(b.readUUID(),b.readVarLong(),b.readVarLong(),b.readVarLong()));
        @Override public Type<Press> type() { return TYPE; }
    }

    public record Sync(UUID session,long view) implements CustomPacketPayload {
        public static final Type<Sync> TYPE=new Type<>(Identifier.parse("myriad:realm_sync_v1"));
        public static final StreamCodec<FriendlyByteBuf,Sync> CODEC=StreamCodec.ofMember((s,b)->{
            b.writeUUID(s.session);
            b.writeVarLong(s.view);
        },b->new Sync(b.readUUID(),b.readVarLong()));
        @Override public Type<Sync> type() { return TYPE; }
    }
}
