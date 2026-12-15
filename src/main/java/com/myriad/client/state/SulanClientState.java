package com.myriad.client.state;

import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.network.payload.SulanEyesPayload;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

/**
 * Pure client-side cache of synced Wind Eye snapshots. No rendering or packet authority.
 * Each owner has a strict sequence fence so late, duplicate or out-of-order packets cannot resurrect old eyes.
 */
public final class SulanClientState {
    private record Entry(SulanEyesPayload payload, long receivedAt) {}

    private static final Map<Integer, Entry> STATES = new HashMap<>();
    private static final Map<Integer, Long> LAST_SEQ = new HashMap<>();

    private SulanClientState() {}

    /** Accepts a snapshot anchored at tick 0 (useful for pure/offline callers). */
    public static boolean receive(SulanEyesPayload payload) {
        return receive(payload, 0L);
    }

    /**
     * Accepts a valid snapshot only if its sequence advances past the owner's last accepted sequence.
     * {@code nowTicks} anchors the snapshot's exact remaining ticks for later local preview decay.
     */
    public static boolean receive(SulanEyesPayload payload, long nowTicks) {
        if (payload == null || !payload.valid()) return false;
        long last = LAST_SEQ.getOrDefault(payload.ownerId(), Long.MIN_VALUE);
        if (payload.seq() <= last) return false;
        LAST_SEQ.put(payload.ownerId(), payload.seq());
        STATES.put(payload.ownerId(), new Entry(payload, nowTicks));
        return true;
    }

    /** Latest accepted snapshot for an owner, or null if cleared/reset. */
    public static SulanEyesPayload get(int ownerId) {
        Entry entry = STATES.get(ownerId);
        return entry == null ? null : entry.payload();
    }

    public static SulanEyesPayload latest(int ownerId) {
        return get(ownerId);
    }

    public static List<SulanEyesPayload.EyeEntry> eyes(int ownerId) {
        SulanEyesPayload state = get(ownerId);
        return state == null ? List.of() : state.eyes();
    }

    public static boolean hasState(int ownerId) {
        return STATES.containsKey(ownerId);
    }

    /** Highest accepted sequence for the owner; 0 when none has been received in this session. */
    public static long lastSeq(int ownerId) {
        return LAST_SEQ.getOrDefault(ownerId, 0L);
    }

    public static Map<Integer, SulanEyesPayload> snapshot() {
        Map<Integer, SulanEyesPayload> out = new LinkedHashMap<>();
        STATES.forEach((owner, entry) -> out.put(owner, entry.payload()));
        return Collections.unmodifiableMap(out);
    }

    /**
     * Clears the visible eyes for one owner (e.g. CANCEL(0) or an empty snapshot) while keeping the
     * sequence fence so a delayed older snapshot cannot resurrect removed eyes.
     */
    public static void clearOwner(int ownerId) {
        STATES.remove(ownerId);
    }

    /** Clears all owners and fences. Used on client disconnect, world reset and gameplay shutdown. */
    public static void reset() {
        STATES.clear();
        LAST_SEQ.clear();
    }

    /**
     * Converts a cached snapshot into shared query candidates for client-side previews.
     * Server-confirmed hits still govern authoritative results; previews use only local cached data.
     */
    public static List<WindEyes.EyeRef> previewEyes(int ownerId, long nowTicks) {
        Entry cached = STATES.get(ownerId);
        if (cached == null || cached.payload().eyes().isEmpty()) return List.of();
        SulanEyesPayload state = cached.payload();
        long elapsed = Math.max(0L, nowTicks - cached.receivedAt());
        List<WindEyes.EyeRef> out = new ArrayList<>(state.eyes().size());
        for (SulanEyesPayload.EyeEntry entry : state.eyes()) {
            long remaining = entry.remainingTicks() - elapsed;
            if (remaining <= 0) continue;
            remaining = Math.min(SulanEyesPayload.MAX_LIFETIME_TICKS, remaining);
            long createdAt = entry.id();
            out.add(new WindEyes.EyeRef(entry.id(), entry.pos(), createdAt, nowTicks + remaining));
        }
        return out;
    }

    /** Client preview helper sharing WindEyes' stable segment selection and boundary rules. */
    public static WindEyes.EyeRef firstEyeOnSegment(int ownerId, Vec3 from, Vec3 to, long nowTicks, int excludeId) {
        return WindEyes.selectFirstOnSegment(previewEyes(ownerId, nowTicks), from, to,
                WindEyes.TRIGGER_RADIUS, nowTicks, excludeId);
    }
}
