package com.myriad.game.intro;

import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** In-process capability. A world name, save metadata or a remote packet cannot start a trial. */
public final class Trial {
    private Trial() {}
    private record Launch(Path path, UUID owner) {}
    private static volatile Launch pending;
    private static volatile MinecraftServer active;

    public static void prepare(Path path, UUID owner) { pending = new Launch(path, owner); }
    public static boolean finished() { return active == null && pending == null; }
    public static void cancel() { pending = null; }
    public static boolean active(MinecraftServer server) { return server != null && server == active; }

    public static void starting(MinecraftServer server) {
        var request = pending;
        if (request == null || server.isDedicatedServer()
                || !server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(request.path)) return;
        if (server.getSingleplayerProfile() == null || !request.owner.equals(server.getSingleplayerProfile().id()))
            throw new IllegalStateException("Trial profile changed during launch");
        active = server;
        pending = null;
    }

    public static void stopped(MinecraftServer server) {
        if (active(server)) active = null;
    }
}
