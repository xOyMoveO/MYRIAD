package com.myriad.client.gui.realm;

import com.myriad.game.realm.SkyEncounter.Phase;
import com.myriad.game.realm.exploration.JournalFile;
import com.myriad.game.realm.exploration.RealmJournal.Entry;
import com.myriad.game.realm.exploration.RealmJournal.Observation;
import com.myriad.game.realm.exploration.RealmJournal.World;
import com.myriad.game.realm.worlds.RealmScene;
import com.myriad.network.payload.SkyBattlePayload;
import java.util.EnumSet;
import java.util.UUID;
import net.minecraft.client.Minecraft;

/** Only the recipient's visible trial snapshots. No coordinates, private payloads, inferred plan or live intents. */
public final class RealmJournalClient {
    private static UUID profile, session;
    private static JournalFile file;
    private static World active;
    private static final EnumSet<Observation> seen = EnumSet.noneOf(Observation.class);
    private static long latest = -1;

    private RealmJournalClient() {}

    static JournalFile file() {
        var mc = Minecraft.getInstance();
        var user = mc.getUser().getProfileId();
        if (!user.equals(profile)) {
            clear();
            profile = user;
            file = new JournalFile(mc.gameDirectory.toPath(), profile);
        }
        return file;
    }

    public static void clear() {
        session = null;
        active = null;
        seen.clear();
        latest = -1;
    }

    private static void observe(UUID id, long tick, World world, Observation event) {
        if (id == null || tick < 0 || Minecraft.getInstance().player == null) return;
        var store = file();
        if (!id.equals(session) || active != world) {
            clear();
            active = world;
            session = id;
        }
        if (tick < latest || !seen.add(event)) return;
        latest = tick;
        if (!store.readOnly() && store.journal().observe(new Entry(id, tick, world, event))) store.save();
    }

    public static void sky(SkyBattlePayload next) {
        if (next == null || next.phase() == Phase.FINISHED) return;
        if (!next.session().equals(session) && next.phase()==Phase.SEALED && Minecraft.getInstance().player!=null) {
            var journal=file().journal();
            if (journal.recording() && journal.snapshot().entries().stream().anyMatch(e->
                    e.world()==World.SKY && e.event()==Observation.RESTORED && !e.session().equals(next.session())))
                Minecraft.getInstance().player.sendSystemMessage(
                        net.minecraft.network.chat.Component.translatable("realmfall.sky.remembered"));
        }
        observe(next.session(), next.tick(), World.SKY, Observation.ARRIVAL);
        if (next.phase()==Phase.SEALED) return;
        if (next.action() != SkyBattlePayload.Action.NONE)
            observe(next.session(), next.tick(), World.SKY, Observation.OFFER);
        if (next.phase() == Phase.WARDEN) observe(next.session(), next.tick(), World.SKY, Observation.WARDEN);
        if (next.phase() == Phase.FORTRESS) observe(next.session(), next.tick(), World.SKY, Observation.FORTRESS);
        if (next.restored()) observe(next.session(), next.tick(), World.SKY, Observation.RESTORED);
    }

    public static void hint(UUID session, long tick, RealmScene.Hint hint) {
        if (hint == null || hint.key() == null) return;
        int dot = hint.key().indexOf('.');
        if (dot < 1 || dot > 16) return;
        World world = switch (hint.key().substring(0, dot)) {
            case "whale" -> World.WHALE;
            case "gate", "gates" -> World.GATES;
            case "machine" -> World.MACHINE;
            case "ghost", "market" -> World.GHOST;
            case "time" -> World.TIME;
            case "tree", "life" -> World.TREE;
            case "star" -> World.STAR;
            case "inversion" -> World.INVERSION;
            case "bearer", "worldbearer", "colossus" -> World.BEARER;
            case "end", "convergence" -> World.END;
            default -> null;
        };
        if (world == null) return;
        observe(session, tick, world, Observation.ARRIVAL);
        if (hint.actionable()) observe(session, tick, world, Observation.OFFER);
    }
}
