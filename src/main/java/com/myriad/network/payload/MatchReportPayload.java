package com.myriad.network.payload;

import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.PayloadBuffers;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Server evidence paired with the immediately following, unchanged result sheet.
 * Seat numbers refer to the frozen order of MatchResultsPayload.entries. */
public record MatchReportPayload(UUID round, int sheetHash, String arena, int self, String privateGrade,
        List<Seat> seats, List<Event> events, boolean truncated) implements CustomPacketPayload {
    public static final int MAX_EVENTS = 256;
    public static final int MAX_SAMPLES = 120;
    public static final int MAX_SEATS = 10;
    // Frozen map identifiers are shared by the wire codec and the local match archive.
    public static final Set<String> ARENAS = Set.of("3v3", "5v5", "cherry", "cloudforge");
    private static final int MAX_ARENA_LENGTH = ARENAS.stream().mapToInt(String::length).max().orElseThrow();
    public static final Type<MatchReportPayload> TYPE = new Type<>(Identifier.parse("myriad:match_report"));
    public static final StreamCodec<FriendlyByteBuf, MatchReportPayload> CODEC = StreamCodec.ofMember(
            MatchReportPayload::write, b -> new MatchReportPayload(b.readUUID(), b.readInt(), b.readUtf(MAX_ARENA_LENGTH),
                    b.readVarInt(), b.readUtf(4), read(b, MAX_SEATS, Seat::read),
                    read(b, MAX_EVENTS, Event::read), b.readBoolean()));

    public MatchReportPayload {
        seats = List.copyOf(seats);
        events = List.copyOf(events);
        if (seats.size() > MAX_SEATS || events.size() > MAX_EVENTS)
            throw new IllegalArgumentException("Oversized match report");
    }

    public record Sample(int second, int gold, int xp) {}

    /** -1 means that the match began before recording was available. */
    /** Subset of the original seat totals. Null in pre-room archives and for seats without a takeover. */
    public record Contribution(int kills, int deaths, int assists, int gold, int damage, int taken, int healing) {
        private void write(FriendlyByteBuf b) {
            b.writeVarInt(kills);
            b.writeVarInt(deaths);
            b.writeVarInt(assists);
            b.writeVarInt(gold);
            b.writeVarInt(damage);
            b.writeVarInt(taken);
            b.writeVarInt(healing);
        }
        private static Contribution read(FriendlyByteBuf b) {
            return new Contribution(b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(),
                    b.readVarInt(), b.readVarInt(), b.readVarInt());
        }
    }

    public record Seat(UUID id, int healing, int shielding, int control, int building, int camps,
                       int casts, int skillDamage, int basicDamage, List<Sample> samples, List<String> honors,
                       Contribution takeover) {
        public Seat(UUID id, int healing, int shielding, int control, int building, int camps,
                    int casts, int skillDamage, int basicDamage, List<Sample> samples, List<String> honors) {
            this(id,healing,shielding,control,building,camps,casts,skillDamage,basicDamage,samples,honors,null);
        }
        public Seat {
            samples = List.copyOf(samples);
            honors = List.copyOf(honors);
            if (samples.size() > MAX_SAMPLES || honors.size() > 10) throw new IllegalArgumentException();
        }

        private void write(FriendlyByteBuf b) {
            b.writeUUID(id);
            b.writeVarInt(healing);
            b.writeVarInt(shielding);
            b.writeVarInt(control);
            b.writeVarInt(building);
            b.writeVarInt(camps);
            b.writeVarInt(casts);
            b.writeVarInt(skillDamage);
            b.writeVarInt(basicDamage);
            PayloadBuffers.writeCollection(b, samples, (buf, sample) -> {
                buf.writeVarInt(sample.second);
                buf.writeVarInt(sample.gold);
                buf.writeVarInt(sample.xp);
            });
            PayloadBuffers.writeCollection(b, honors, (buf, key) -> buf.writeUtf(key, 16));
            b.writeBoolean(takeover!=null);
            if (takeover!=null) takeover.write(b);
        }

        private static Seat read(FriendlyByteBuf b) {
            return new Seat(b.readUUID(), b.readVarInt(), b.readVarInt(), b.readVarInt(),
                    b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(),
                    MatchReportPayload.read(b, MAX_SAMPLES, v -> new Sample(v.readVarInt(), v.readVarInt(), v.readVarInt())),
                    MatchReportPayload.read(b, 10, v -> v.readUtf(16)), b.readBoolean()?Contribution.read(b):null);
        }
    }

    public enum Kind { START, FIRST, KILL, DEATH, TOWER, RESOURCE, WIPE, END }

    public record Event(int second, Kind kind, int actor, int victim, List<Integer> helpers, int x, int z,
                        String source, int gold) {
        public Event { helpers = List.copyOf(helpers); }
        private void write(FriendlyByteBuf b) {
            b.writeVarInt(second);
            b.writeEnum(kind);
            b.writeVarInt(actor);
            b.writeVarInt(victim);
            PayloadBuffers.writeCollection(b, helpers, (buf, i) -> buf.writeVarInt(i));
            b.writeInt(x);
            b.writeInt(z);
            b.writeUtf(source, 80);
            b.writeVarInt(gold);
        }
        private static Event read(FriendlyByteBuf b) {
            return new Event(b.readVarInt(), b.readEnum(Kind.class), b.readVarInt(), b.readVarInt(),
                    MatchReportPayload.read(b, MAX_SEATS, FriendlyByteBuf::readVarInt),
                    b.readInt(), b.readInt(), b.readUtf(80), b.readVarInt());
        }
    }

    private void write(FriendlyByteBuf b) {
        b.writeUUID(round);
        b.writeInt(sheetHash);
        b.writeUtf(arena, MAX_ARENA_LENGTH);
        b.writeVarInt(self);
        b.writeUtf(privateGrade, 4);
        PayloadBuffers.writeCollection(b, seats, (buf, seat) -> seat.write(buf));
        PayloadBuffers.writeCollection(b, events, (buf, event) -> event.write(buf));
        b.writeBoolean(truncated);
    }

    private static <T> List<T> read(FriendlyByteBuf b, int limit, Function<FriendlyByteBuf,T> decode) {
        int count = b.readVarInt();
        if (count < 0 || count > limit) throw new IllegalArgumentException("Invalid match report count");
        var items = new ArrayList<T>(count);
        for (int i = 0; i < count; i++) items.add(decode.apply(b));
        return items;
    }

    public boolean matches(MatchResultsPayload sheet) {
        return sheetHash == sheet.hashCode() && seats.size() == sheet.entries().size()
                && self >= 0 && self < seats.size() && !sheet.entries().get(self).ai();
    }

    @Override public Type<MatchReportPayload> type() { return TYPE; }

    /** Sent C2S as an intent. S2C echoes only an accepted or already credited vote. */
    public record Praise(UUID round, UUID target, int kind) implements CustomPacketPayload {
        public static final int KINDS = 6;
        public Praise(UUID round, UUID target) { this(round, target, 0); }
        public boolean validKind() { return kind >= 0 && kind < KINDS; }
        public static final Type<Praise> TYPE = new Type<>(Identifier.parse("myriad:result_praise"));
        public static final StreamCodec<FriendlyByteBuf, Praise> CODEC = StreamCodec.ofMember(
                (p, b) -> { b.writeUUID(p.round); b.writeUUID(p.target); b.writeByte(p.kind); },
                b -> new Praise(b.readUUID(), b.readUUID(), b.readUnsignedByte()));
        @Override public Type<Praise> type() { return TYPE; }
    }
}
