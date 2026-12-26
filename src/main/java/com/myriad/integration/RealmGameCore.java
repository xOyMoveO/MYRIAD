package com.myriad.integration;

import java.lang.reflect.Method;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;

/** Optional Zero Realm SavedData API. The host owns the data type, its codec and its lifetime. */
final class RealmGameCore {
    private record Api(Method mode, Method setMode) {}
    private static final Api API = resolve();

    private RealmGameCore() {}

    private static Api resolve() {
        if (!FabricLoader.getInstance().isModLoaded("zero_realm")) return null;
        try {
            Class<?> core = Class.forName("realm.GameCore", false, RealmGameCore.class.getClassLoader());
            return new Api(core.getMethod("mode", MinecraftServer.class),
                    core.getMethod("setMode", MinecraftServer.class, int.class));
        } catch (ClassNotFoundException legacy) {
            return null;
        } catch (NoSuchMethodException incompatible) {
            throw new IllegalStateException("Unsupported Zero Realm GameCore API", incompatible);
        }
    }

    static boolean available() {
        return API != null;
    }

    static int mode(MinecraftServer server) {
        try {
            return (int) API.mode().invoke(null, server);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Cannot read Zero Realm game mode", error);
        }
    }

    static void setMode(MinecraftServer server, int mode) {
        try {
            API.setMode().invoke(null, server, mode);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Cannot update Zero Realm game mode", error);
        }
    }
}
