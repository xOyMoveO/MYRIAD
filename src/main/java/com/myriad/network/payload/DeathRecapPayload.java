package com.myriad.network.payload;

import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Owner-only, immutable death snapshot. No locations, live enemy state or client write endpoint. */
public record DeathRecapPayload(boolean present, boolean limited, List<Hit> hits, List<Control> controls,
                                String voidKiller, Life life)
        implements CustomPacketPayload {
    public static final int WINDOW = 200, MAX_HITS = 256, MAX_CONTROLS = 128, MAX_VITALS = 256;
    public static final UUID ENVIRONMENT = new UUID(0, 0);
    public static final Type<DeathRecapPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("myriad", "death_recap"));
    public record Source(UUID id, String name, String role, String skill, int category, boolean basic) {}
    public sealed interface Receipt permits Hit, Control, Vital {
        int before();
        int order();
    }
    /** Kind: 0 physical, 1 magic, 2 true, 3 unclassified environmental damage. */
    public record Hit(int before, Source source, int kind, float health, float shield, boolean fatal,
                      int order, float healthAfter) implements Receipt {
        public Hit(int before, Source source, int kind, float health, float shield, boolean fatal) {
            this(before, source, kind, health, shield, fatal, 0, 0);
        }
        public double total() { return (double)health + shield; }
    }
    /** Kind: 1 slow, 2 local action slow, 3 forced movement, 4 root, 5 stun, 6 silence. */
    public record Control(int before, int ticks, Source source, int kind, int order) implements Receipt {
        public Control(int before, int ticks, Source source, int kind) { this(before, ticks, source, kind, 0); }
    }

    public enum Change { HEAL, SHIELD, HEALTH }

    /** Effective values before and after settlement, never an advertised heal or raw shield grant. */
    public record Vital(int before, int order, Change change, float from, float to) implements Receipt {
        public Vital {
            if (before < 0 || before > WINDOW || order < 1 || change == null || !valid(from) || !valid(to)
                    || from == to || change != Change.HEALTH && from > to)
                throw new IllegalArgumentException("Invalid vital receipt");
        }
        public float delta() { return to - from; }
    }

    /** Missing on old history files. Do not infer a zero heal or invent an order for them. */
    public record Life(UUID owner, long tick, List<Vital> vitals) {
        public Life {
            vitals = List.copyOf(vitals);
            if (owner == null || tick < 0 || vitals.size() > MAX_VITALS)
                throw new IllegalArgumentException("Invalid recap life");
        }
    }
    public boolean belongsTo(UUID owner) { return owner != null && (life == null || owner.equals(life.owner)); }

    public DeathRecapPayload(boolean present, boolean limited, List<Hit> hits, List<Control> controls, String voidKiller) {
        this(present, limited, hits, controls, voidKiller, null);
    }

    public DeathRecapPayload(boolean present, boolean limited, List<Hit> hits, List<Control> controls) {
        this(present, limited, hits, controls, null);
    }

    public DeathRecapPayload {
        hits = List.copyOf(hits); controls = List.copyOf(controls);
        if (hits.size() > MAX_HITS || controls.size() > MAX_CONTROLS || !present && (!hits.isEmpty() || !controls.isEmpty() || voidKiller != null || life != null))
            throw new IllegalArgumentException("Invalid recap size");
        if (life != null) {
            var orders = new java.util.HashSet<Integer>();
            for (var hit : hits)
                if (hit.order < 1 || !orders.add(hit.order) || !valid(hit.healthAfter))
                    throw new IllegalArgumentException("Invalid damage receipt");
            for (var control : controls)
                if (control.order < 1 || !orders.add(control.order))
                    throw new IllegalArgumentException("Invalid control receipt");
            for (var vital : life.vitals)
                if (!orders.add(vital.order)) throw new IllegalArgumentException("Duplicate recap receipt");
        }
    }
    public static DeathRecapPayload empty() { return new DeathRecapPayload(false, false, List.of(), List.of()); }
    public static final StreamCodec<FriendlyByteBuf, DeathRecapPayload> CODEC = StreamCodec.of((b, p) -> {
        b.writeBoolean(p.present); b.writeBoolean(p.limited);
        b.writeNullable(p.voidKiller, (buf, name) -> buf.writeUtf(name, 96));
        b.writeVarInt(p.hits.size());
        for (var h : p.hits) {
            b.writeVarInt(h.before); source(b, h.source); b.writeVarInt(h.kind);
            b.writeFloat(h.health); b.writeFloat(h.shield); b.writeBoolean(h.fatal); b.writeVarInt(h.order); b.writeFloat(h.healthAfter);
        }
        b.writeVarInt(p.controls.size());
        for (var c : p.controls) { b.writeVarInt(c.before); b.writeVarInt(c.ticks); source(b, c.source); b.writeVarInt(c.kind); b.writeVarInt(c.order); }
        b.writeNullable(p.life, (buf, life) -> {
            buf.writeUUID(life.owner); buf.writeLong(life.tick); buf.writeVarInt(life.vitals.size());
            for (var v : life.vitals) {
                buf.writeVarInt(v.before); buf.writeVarInt(v.order); buf.writeVarInt(v.change.ordinal());
                buf.writeFloat(v.from); buf.writeFloat(v.to);
            }
        });
    }, b -> {
        boolean present = b.readBoolean(), limited = b.readBoolean();
        String voidKiller = b.readNullable(buf -> buf.readUtf(96));
        int n = count(b, MAX_HITS); var hits = new java.util.ArrayList<Hit>(n);
        for (int i = 0; i < n; i++) {
            int before = range(b.readVarInt(), 0, WINDOW); var source = source(b);
            int kind = range(b.readVarInt(), 0, 3); float health = amount(b), shield = amount(b);
            hits.add(new Hit(before, source, kind, health, shield, b.readBoolean(), b.readVarInt(), amount(b)));
        }
        n = count(b, MAX_CONTROLS); var controls = new java.util.ArrayList<Control>(n);
        for (int i = 0; i < n; i++) {
            int before = range(b.readVarInt(), 0, WINDOW), ticks = range(b.readVarInt(), 1, WINDOW + 1);
            var source = source(b); int kind = range(b.readVarInt(), 1, 6);
            controls.add(new Control(before, ticks, source, kind, b.readVarInt()));
        }
        var life = b.readNullable(buf -> {
            UUID owner = buf.readUUID();
            long tick = buf.readLong();
            int size = count(buf, MAX_VITALS);
            var vitals = new java.util.ArrayList<Vital>(size);
            var changes = Change.values();
            for (int i = 0; i < size; i++) {
                int before = range(buf.readVarInt(), 0, WINDOW), order = buf.readVarInt();
                var change = changes[range(buf.readVarInt(), 0, changes.length - 1)];
                vitals.add(new Vital(before, order, change, amount(buf), amount(buf)));
            }
            return new Life(owner, tick, vitals);
        });
        return new DeathRecapPayload(present, limited, hits, controls, voidKiller, life);
    });
    private static int count(FriendlyByteBuf b, int max) { return range(b.readVarInt(), 0, max); }
    private static int range(int n, int min, int max) {
        if (n < min || n > max) throw new io.netty.handler.codec.DecoderException("Invalid death recap range");
        return n;
    }
    private static boolean valid(float n) { return Float.isFinite(n) && n >= 0; }
    private static float amount(FriendlyByteBuf b) {
        float n = b.readFloat();
        if (!valid(n)) throw new io.netty.handler.codec.DecoderException("Invalid death recap amount");
        return n;
    }
    private static void source(FriendlyByteBuf b, Source s) {
        b.writeUUID(s.id); b.writeUtf(s.name, 96); b.writeUtf(s.role, 64); b.writeUtf(s.skill, 128);
        b.writeVarInt(s.category); b.writeBoolean(s.basic);
    }
    private static Source source(FriendlyByteBuf b) {
        return new Source(b.readUUID(), b.readUtf(96), b.readUtf(64), b.readUtf(128), range(b.readVarInt(), 0, 5), b.readBoolean());
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
