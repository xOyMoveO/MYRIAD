package com.myriad.game.realm;

import com.myriad.game.ModEntityTracker;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** Durable, single-arena obligations. Never trust a checkpoint to supply a file path or block position. */
record RealmCleanup(List<String> terrain, List<UUID> generated, Map<UUID, Boolean> gravity) {
    static final RealmCleanup EMPTY = new RealmCleanup(List.of(), List.of(), Map.of());

    RealmCleanup {
        terrain = List.copyOf(terrain);
        generated = List.copyOf(generated);
        gravity = Map.copyOf(gravity);
        if (new HashSet<>(terrain).size() != terrain.size() || new HashSet<>(generated).size() != generated.size())
            throw new IllegalArgumentException("Duplicate realm cleanup operation");
    }

    RealmCleanup reserve(String binding) {
        var items = new ArrayList<>(terrain);
        items.add(binding);
        return new RealmCleanup(items, generated, gravity);
    }

    RealmCleanup spawn(UUID actor) {
        var actors = new ArrayList<>(generated);
        actors.add(actor);
        return new RealmCleanup(terrain, actors, gravity);
    }

    RealmCleanup remember(Player player) {
        var seats = new HashMap<>(gravity);
        seats.putIfAbsent(player.getUUID(), player.isNoGravity());
        return new RealmCleanup(terrain, generated, seats);
    }

    static String tag(UUID match) { return "myriad_realmfall_" + match; }

    boolean restore(Path file, RealmClock.Snapshot owner, ServerLevel level, List<RealmTerrain> templates)
            throws IOException {
        if (templates.size() != terrain.size()) return false;
        for (int i = 0; i < terrain.size(); i++) {
            if (!terrain.get(i).equals(templates.get(i).binding(file, owner, level))) return false;
        }
        for (var id : generated) {
            // Generated proxies are filtered on chunk load. A loaded proxy may have changed dimensions.
            for (var world : level.getServer().getAllLevels()) {
                Entity actor = world.getEntity(id);
                if (actor == null) continue;
                if (actor instanceof Player || !actor.entityTags().contains(ModEntityTracker.GENERATED_TAG)
                        || !actor.entityTags().contains(tag(owner.match()))) return false;
                actor.discard();
                if (!actor.isRemoved()) return false;
            }
        }
        for (var seat : gravity.entrySet()) {
            if (!(level.getEntity(seat.getKey()) instanceof Player player)) return false;
            player.setNoGravity(seat.getValue());
            if (player.isNoGravity() != seat.getValue()) return false;
        }
        boolean clean = true;
        for (var patch : templates.reversed()) clean &= patch.restore() == TerrainPatch.Result.CLEAN;
        if (!clean || !level.getServer().saveEverything(true, true, true)) return false;
        for (var patch : templates.reversed()) patch.releaseAfterSave();
        return true;
    }
}
