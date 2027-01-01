package com.myriad.game.realm;

import java.nio.ByteBuffer;
import java.util.UUID;

/** Isolated binary projection for one authorized observer. No plan, hidden contacts or seat history. */
public final class RealmChannel {
    public record Audience(UUID match, UUID viewer, long session, int mapVersion) {}
    public record PublicState(long elapsed, int routes, int warning, int dock) {
        public PublicState {
            if (elapsed<0 || routes<0 || routes>255 || warning<0 || warning>65535 || dock<0 || dock>255)
                throw new IllegalArgumentException("Invalid public state");
        }
    }
    public enum Result { ACCEPTED, STALE, NEED_FULL, INVALID }
    private static final int ROUTES=1, WARNING=2, DOCK=4, FULL=8;
    private static final int HEADER=4+16+16+8+4+8+8+1;
    private final Audience audience;
    private long sequence, observed;
    private PublicState current;
    private boolean gap;

    public RealmChannel(Audience audience) { this.audience = audience; }
    public PublicState visible() { return gap ? null : current; }

    private static void uuid(ByteBuffer b, UUID value) {
        b.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits());
    }

    private static UUID uuid(ByteBuffer b) { return new UUID(b.getLong(),b.getLong()); }

    public static byte[] encode(Audience audience, long sequence, PublicState previous, PublicState state) {
        if (sequence<=0) throw new IllegalArgumentException("Bad sequence");
        int mask = previous==null ? FULL|ROUTES|WARNING|DOCK : 0;
        if (previous!=null) {
            if (state.routes!=previous.routes) mask|=ROUTES;
            if (state.warning!=previous.warning) mask|=WARNING;
            if (state.dock!=previous.dock) mask|=DOCK;
        }
        ByteBuffer b = ByteBuffer.allocate(HEADER+4);
        b.putInt(1);
        uuid(b,audience.match);
        uuid(b,audience.viewer);
        b.putLong(audience.session).putInt(audience.mapVersion).putLong(sequence).putLong(state.elapsed);
        b.put((byte)mask);
        if ((mask&ROUTES)!=0) b.put((byte)state.routes);
        if ((mask&WARNING)!=0) b.putShort((short)state.warning);
        if ((mask&DOCK)!=0) b.put((byte)state.dock);
        return java.util.Arrays.copyOf(b.array(),b.position());
    }

    public Result receive(byte[] payload) {
        if (payload.length<HEADER || payload.length>HEADER+4) return Result.INVALID;
        ByteBuffer b = ByteBuffer.wrap(payload);
        if (b.getInt()!=1) return Result.INVALID;
        if (!audience.equals(new Audience(uuid(b),uuid(b),b.getLong(),b.getInt()))) return Result.STALE;
        long serial=b.getLong(), elapsed=b.getLong();
        int mask=Byte.toUnsignedInt(b.get());
        if (serial<=sequence || elapsed>=0 && elapsed<observed) return Result.STALE;
        if (elapsed<0 || mask>7 && mask!=15 || b.remaining()!=
                ((mask&ROUTES)!=0 ? 1 : 0)+((mask&WARNING)!=0 ? 2 : 0)+((mask&DOCK)!=0 ? 1 : 0))
            return Result.INVALID;
        // A valid delta beyond a gap supersedes earlier full packets even while the view is hidden.
        observed=elapsed;
        if ((mask&FULL)==0 && (gap || current==null || serial!=sequence+1)) {
            sequence=serial;
            gap=true;
            return Result.NEED_FULL;
        }
        int routes=(mask&ROUTES)!=0 ? Byte.toUnsignedInt(b.get()) : current.routes;
        int warning=(mask&WARNING)!=0 ? Short.toUnsignedInt(b.getShort()) : current.warning;
        int dock=(mask&DOCK)!=0 ? Byte.toUnsignedInt(b.get()) : current.dock;
        current=new PublicState(elapsed,routes,warning,dock);
        sequence=serial;
        gap=false;
        return Result.ACCEPTED;
    }
}
