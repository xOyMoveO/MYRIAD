package com.myriad.game.lobby;

import com.google.gson.Gson;
import com.myriad.game.arena.ArenaConfigFile;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.storage.LevelResource;

/** World-local access control, independent of the active arena and of volatile room membership. */
final class RoomPolicy {
    private static final Gson JSON = new Gson();
    boolean restricted, cloud;
    Set<UUID> creators = new HashSet<>(), organizers = new HashSet<>();

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("myriad-rooms.json");
    }
    static RoomPolicy load(MinecraftServer server) {
        return ArenaConfigFile.readForEdit(file(server), root -> {
            var policy = JSON.fromJson(root, RoomPolicy.class);
            if (policy.creators == null || policy.organizers == null) throw new IllegalArgumentException();
            return policy;
        }, RoomPolicy::new).orElse(null);
    }
    boolean save(MinecraftServer server) {
        return ArenaConfigFile.save(file(server),JSON.toJsonTree(this).getAsJsonObject());
    }
    boolean create(ServerPlayer p) {
        return p != null && (!restricted || creators.contains(p.getUUID()) || MatchRooms.admin(p));
    }
    boolean organize(ServerPlayer p) {
        return p != null && (organizers.contains(p.getUUID()) || MatchRooms.admin(p));
    }
}
