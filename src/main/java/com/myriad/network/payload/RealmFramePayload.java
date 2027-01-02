package com.myriad.network.payload;

import com.myriad.game.realm.TideBasin;
import com.myriad.game.realm.RealmGate;
import com.myriad.game.realm.worlds.RealmScene.Hint;
import java.util.UUID;
import com.myriad.game.realm.Worldbearer;
import net.minecraft.core.Direction;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** A per-seat view. Deltas only replace clock fields and current transport positions. */
public record RealmFramePayload(Scope scope, long sequence, long tick, Kind kind, SkyBattlePayload sky,
        Hint hint, Transit transit, int progress, int impact, int remaining,TideBasin.View water,
        RealmGate.Window window, Direction up, Worldbearer.Pose beast) implements CustomPacketPayload {
    public RealmFramePayload(Scope scope,long sequence,long tick,Kind kind,SkyBattlePayload sky,Hint hint,
                             Transit transit,int progress,int impact,int remaining) {
        this(scope,sequence,tick,kind,sky,hint,transit,progress,impact,remaining,null,null,null,null);
    }
    public record Scope(UUID session, UUID viewer, long view, String dimension, long version) {}
    public enum Kind { SKY, HINT, CLOCK, HIDE, CLEAR }
    /** CF-1 north/south ferry X and 16-bit route/warning/core status. Fixed Z and deck height are shared with calibrated routes. */
    public record Transit(int open, float north, float south, int northState, int southState) {
        public Transit(int open, float north, float south) { this(open, north, south, 0, 0); }
        public Transit {
            if ((open&~255)!=0 || !(Math.abs(north)<=26 && Math.abs(south)<=26)
                    || (northState&~0xffff)!=0 || (southState&~0xffff)!=0)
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
                || water!=null && (transit!=null || kind!=Kind.HINT && kind!=Kind.CLOCK
                        || hint!=null && !hint.key().startsWith("whale."))
                || window!=null && (transit!=null || water!=null || kind!=Kind.HINT && kind!=Kind.CLOCK
                        || hint!=null && !hint.key().equals("gate.beam"))
                || up!=null && (transit!=null || water!=null || window!=null || kind!=Kind.HINT && kind!=Kind.CLOCK
                        || hint!=null && !hint.key().startsWith("inversion."))
                || beast!=null && (transit!=null || water!=null || window!=null || up!=null
                        || kind!=Kind.HINT && kind!=Kind.CLOCK || hint!=null && !hint.key().startsWith("colossus."))
                || remaining<0 || progress<0 || progress>60 || impact < -1 || impact>127)
            throw new IllegalArgumentException("Invalid realm frame");
        if (hint!=null && (hint.key().length()>96 || !KEY.matcher(hint.key()).matches()
                || hint.remaining()<0 || !Double.isFinite(hint.point().lengthSqr())))
            throw new IllegalArgumentException("Invalid realm hint");
    }

    public static final Type<RealmFramePayload> TYPE=new Type<>(Identifier.parse("myriad:realm_frame_v7"));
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
        b.writeByte(transit!=null?1:water!=null?2:window!=null?3:up!=null?4:beast!=null?5:0);
        if (beast!=null) b.writeVarInt(beast.packed());
        if (up!=null) b.writeEnum(up);
        if (window!=null) {
            b.writeBoolean(window.cherry());
            b.writeByte(window.entry()).writeByte(window.exit()).writeByte(window.hops());
            b.writeByte(window.x()).writeByte(window.y()).writeByte(window.height());
        }
        if (transit!=null) b.writeByte(transit.open).writeFloat(transit.north).writeFloat(transit.south)
                .writeShort(transit.northState).writeShort(transit.southState);
        if (water!=null) {
            b.writeByte((water.cherry()?1:0)|(water.strong()?2:0));
            b.writeEnum(water.phase());
            b.writeByte(water.shoal()).writeByte(water.trench()).writeByte(water.crossing());
            b.writeByte(water.depth()).writeShort(water.pressure());
        }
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
        int layer=b.readUnsignedByte();
        if (layer>5) throw new IllegalArgumentException("Unknown realm overlay");
        var ferry=layer==1 ? new Transit(b.readUnsignedByte(),b.readFloat(),b.readFloat(),
                b.readUnsignedShort(),b.readUnsignedShort()) : null;
        TideBasin.View water=null;
        if (layer==2) {
            int flags=b.readUnsignedByte();
            if (flags>3) throw new IllegalArgumentException("Unknown basin");
            water=new TideBasin.View((flags&1)!=0,(flags&2)!=0,b.readEnum(TideBasin.Phase.class),
                    b.readUnsignedByte(),b.readUnsignedByte(),b.readUnsignedByte(),b.readUnsignedByte(),b.readUnsignedShort());
        }
        var window=layer==3 ? new RealmGate.Window(b.readBoolean(),b.readUnsignedByte(),b.readUnsignedByte(),
                b.readUnsignedByte(),b.readByte(),b.readByte(),b.readUnsignedByte()) : null;
        return new RealmFramePayload(scope,sequence,tick,kind,sky,hint,ferry,progress,impact,remaining,water,window,
                layer==4 ? b.readEnum(Direction.class) : null, layer==5 ? Worldbearer.Pose.unpack(b.readVarInt()) : null);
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
