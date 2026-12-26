package com.myriad.client.state;

import com.myriad.network.payload.ShadowClonesPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Client-side cache of server-authorized Yingxiao shadow clone snapshots. */
public final class ShadowClonesClientState {
    public record LiveClone(int ownerId, UUID ownerUuid, int id, double x, double y, double z,
                            float yawDeg, int kind, float remainingTicks) {}

    private record Entry(ShadowClonesPayload payload, long receivedTick) {}

    private static final Map<Integer, Entry> BY_OWNER = new HashMap<>();

    private ShadowClonesClientState() {}

    public static synchronized void receive(ShadowClonesPayload payload, long clientGameTime) {
        if (payload == null || !payload.valid()) return;
        Entry prev = BY_OWNER.get(payload.ownerId());
        if (prev != null && payload.seq() < prev.payload().seq()) return;
        if (payload.clones().isEmpty()) {
            BY_OWNER.remove(payload.ownerId());
        } else {
            BY_OWNER.put(payload.ownerId(), new Entry(payload, clientGameTime));
        }
    }

    public static synchronized List<LiveClone> activeClones(long clientGameTime, float partialTick) {
        if (BY_OWNER.isEmpty()) return List.of();
        List<LiveClone> out = new ArrayList<>(BY_OWNER.size() * 2);
        Iterator<Map.Entry<Integer, Entry>> it = BY_OWNER.entrySet().iterator();
        while (it.hasNext()) {
            Entry entry = it.next().getValue();
            float elapsed = Math.max(0.0f, (clientGameTime - entry.receivedTick()) + partialTick);
            boolean anyAlive = false;
            for (ShadowClonesPayload.CloneEntry c : entry.payload().clones()) {
                float rem = c.remainingTicks() - elapsed;
                if (rem <= 0.0f) continue;
                anyAlive = true;
                out.add(new LiveClone(
                        entry.payload().ownerId(),
                        entry.payload().ownerUuid(),
                        c.id(),
                        c.x(), c.y(), c.z(),
                        c.yawDeg(),
                        c.kind(),
                        rem));
            }
            if (!anyAlive && elapsed > 2.0f) {
                it.remove();
            }
        }
        return out;
    }

    public static synchronized void reset() {
        BY_OWNER.clear();
    }
}
