package com.myriad.game;

import com.myriad.integration.RealmSession;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;

/**
 * 仙凡劫模组全局开关（/myriad mod on|off|status）。
 * 关闭后模组所有功能（技能、伤害重写、汲取、等级、命数、角色等）均不生效，
 * 恢复原版 Minecraft 行为；HUD 等模组界面一并隐藏。
 */
public final class ModState {
    private ModState() {}

    private static boolean enabled = false;
    private static String session = "";

    public static String session() { return session; }

    public static void resume(boolean value, String savedSession) {
        enabled = value;
        session = !value ? "" : savedSession.isEmpty() ? java.util.UUID.randomUUID().toString() : savedSession;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** Per-player active gate: in Zero Realm sessions, only joined Myriad human members or registered match AI are active. */
    public static boolean isActiveFor(Player player) {
        if (!enabled || player == null) return false;
        if (!RealmSession.isManaged()) return true;
        return RealmSession.isMember(player.getUUID())
                || com.myriad.game.ai.AiMatchRuntime.isRegisteredAi(player);
    }

    public static void setEnabled(boolean value) {
        if (enabled != value) resume(value, "");
    }

    /** Opens a managed session without capturing unrelated online players (used by Zero Realm entry). */
    public static void openManagedSession(MinecraftServer server) {
        boolean opening = !enabled;
        setEnabled(true);
        if (opening && server != null) {
            com.myriad.player.PlayerLifecycleSystem.clearModGeneratedState(server);
            ModEntityTracker.clearMyriadDimensions(server);
        }
    }

    /** 开启新一轮模组玩法前，先回收上一轮遗留的临时实体与服务端技能状态。 */
    public static void setEnabled(boolean value, MinecraftServer server) {
        boolean opening = value && !enabled;
        setEnabled(value);
        if (opening) {
            for (var p : RealmSession.onlineParticipants(server)) VanillaSession.capture(p);
            com.myriad.player.PlayerLifecycleSystem.clearModGeneratedState(server);
            ModEntityTracker.clearGenerated(server);
        }
    }
}
