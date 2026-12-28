package com.myriad.game.lobby;

import com.myriad.game.GuideBook;
import com.myriad.game.VanillaSession;
import com.google.gson.JsonParser;
import com.myriad.Myriad;
import java.nio.file.Files;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/** Routes players to an optional map-owned overworld lobby or the built-in myriad:lobby dimension. */
public final class LobbySystem {
    private record OverridePos(double x, double y, double z, float yaw) {}

    private LobbySystem() {}

    public static boolean hasCustomLobbyOverride(MinecraftServer server) {
        return server != null && !com.myriad.integration.RealmSession.isManaged()
                && readCustomOverride(server) != null;
    }

    public static boolean isInBuiltinLobby(Entity entity) {
        return entity != null && LobbyMap.isLobby(entity.level());
    }

    public static boolean isInBuiltinLobby(Level level) {
        return LobbyMap.isLobby(level);
    }

    public static boolean teleportToLobby(ServerPlayer p) {
        var server = p.level().getServer();
        boolean watching = MatchSpectators.watching(p);
        GuideBook.removeLegacy(p);
        OverridePos override = com.myriad.integration.RealmSession.isManaged() ? null : readCustomOverride(server);
        if (override != null) {
            p.setCamera(p);
            p.setDeltaMovement(Vec3.ZERO);
            p.resetFallDistance();
            boolean moved = p.teleportTo(server.overworld(), override.x(), override.y(), override.z(),
                    Set.of(), override.yaw(), 0F, true);
            p.setYRot(override.yaw());
            if (moved && watching) MatchSpectators.restoreMode(p);
            p.setXRot(0F);
            return moved;
        }
        ServerLevel lobby = server.getLevel(LobbyMap.KEY);
        if (lobby == null || !LobbyMap.prepare(lobby)) {
            Myriad.LOGGER.error("Built-in lobby dimension {} is unavailable", LobbyMap.KEY);
            return false;
        }
        if (!watching) VanillaSession.recordPreLobbyLocation(p);
        p.setCamera(p);
        p.setDeltaMovement(Vec3.ZERO);
        p.resetFallDistance();
        boolean moved = p.teleportTo(lobby, LobbyMap.SPAWN_POS.x, LobbyMap.SPAWN_POS.y, LobbyMap.SPAWN_POS.z,
                Set.of(), LobbyMap.SPAWN_YAW, LobbyMap.SPAWN_PITCH, true);
        p.setYRot(LobbyMap.SPAWN_YAW);
        if (moved && watching) MatchSpectators.restoreMode(p);
        p.setXRot(LobbyMap.SPAWN_PITCH);
        return moved;
    }

    private static OverridePos readCustomOverride(MinecraftServer server) {
        var path = server.getWorldPath(LevelResource.ROOT).resolve("myriad_lobby.json");
        if (!Files.isRegularFile(path)) return null;
        try (var reader = Files.newBufferedReader(path)) {
            var o = JsonParser.parseReader(reader).getAsJsonObject();
            double x = o.get("x").getAsDouble();
            double y = o.get("y").getAsDouble();
            double z = o.get("z").getAsDouble();
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || Math.abs(x) > 29_000_000 || Math.abs(z) > 29_000_000 || y < -63 || y > 318) {
                return null;
            }
            float yaw = o.has("yaw") && o.get("yaw").isJsonPrimitive() ? o.get("yaw").getAsFloat() : 0F;
            if (!Float.isFinite(yaw)) yaw = 0F;
            return new OverridePos(x, y, z, yaw);
        } catch (Exception e) {
            Myriad.LOGGER.warn("Unable to read map lobby {}", path, e);
            return null;
        }
    }
}
