package com.myriad.client.overlay;

import java.util.UUID;
import java.util.ArrayDeque;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.hud.CombatHudOverlay;
import com.myriad.client.hud.HudGeometry;
import com.myriad.network.payload.KillAnnouncementPayload;

import com.myriad.registry.ModSounds;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerSkin;

/** 屏幕顶端英雄击杀播报：击杀者头像、击杀文字、阵亡者头像及多杀称号。 */
public final class KillAnnouncementOverlay {
    private static final int DURATION_TICKS = 40;
    private record Event(UUID killer, String from, UUID victim, String to, long created) {}
    private static final ArrayDeque<Event> feed = new ArrayDeque<>();
    private static int priority;
    private static String headline;
    private static UUID killerId;
    private static UUID victimId;
    private static String killerName = "";
    private static String victimName = "";
    private static int multiKill = 1;
    private static long startTick = Long.MIN_VALUE;

    private KillAnnouncementOverlay() { }

    public static void show(UUID newKillerId, String newKillerName, UUID newVictimId,
                            String newVictimName, int newMultiKill, int flags) {
        Minecraft minecraft = Minecraft.getInstance();
        com.myriad.client.firstperson.dagger.CenduMotion.kill(newKillerId);
        if (newKillerId != null && com.myriad.client.ClientDataHolder.modEnabled()) {
            com.myriad.client.firstperson.heavy.RivetHeldView.salute(newKillerId);
        }
        if (!com.myriad.client.state.ClientPreferences.Option.KILLS.on()) { clear(); return; }
        long now = minecraft.level == null ? 0 : minecraft.level.getGameTime();
        if (Astral.enabled()) {
            feed.addFirst(new Event(newKillerId, newKillerName, newVictimId, newVictimName, now));
            if (feed.size() > 3) feed.removeLast();
            int incoming = (flags & KillAnnouncementPayload.WIPE) != 0 ? 9
                    : (flags & KillAnnouncementPayload.FIRST) != 0 ? 8
                    : newMultiKill >= 2 ? Math.min(5, newMultiKill) + 1
                    : (flags & KillAnnouncementPayload.SHUTDOWN) != 0 ? 2 : 0;
            if (incoming == 0 || isActive() && priority > incoming) return;
            priority = incoming;
            headline = switch (incoming) {
                case 9 -> "hud.myriad.ace";
                case 8 -> "hud.myriad.first_blood";
                case 2 -> "hud.myriad.shutdown";
                default -> null;
            };
        } else headline = null;
        killerId = newKillerId;
        victimId = newVictimId;
        killerName = newKillerName == null ? "" : newKillerName;
        victimName = newVictimName == null ? "" : newVictimName;
        multiKill = Math.max(1, Math.min(5, newMultiKill));
        startTick = minecraft.level == null ? 0 : minecraft.level.getGameTime();
        if (com.myriad.client.gui.astral.Astral.enabled()) return; // InterfaceAudio owns the single voice channel.
        var sound = switch (multiKill) {
            case 2 -> ModSounds.KILL_DOUBLE;
            case 3 -> ModSounds.KILL_TRIPLE;
            case 4 -> ModSounds.KILL_QUADRA;
            case 5 -> ModSounds.KILL_PENTA;
            default -> ModSounds.KILL_SINGLE;
        };
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(sound.get(), 1.0F, 0.9F));
    }

    public static void clear() {
        startTick = Long.MIN_VALUE;
        feed.clear();
        priority = 0;
        headline = null;
        killerId = null;
        victimId = null;
    }

    public static boolean isActive() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || startTick == Long.MIN_VALUE) return false;
        long age = minecraft.level.getGameTime() - startTick;
        return age >= 0 && age < DURATION_TICKS;
    }

    public static void drawFeed(GuiGraphicsExtractor gui, Font font) {
        var mc = Minecraft.getInstance();
        if (!Astral.enabled() || mc.level == null || feed.isEmpty()) return;
        long now = mc.level.getGameTime();
        feed.removeIf(e -> now < e.created || now - e.created >= 80);
        float scale = HudGeometry.viewportScale(gui.guiWidth(), gui.guiHeight());
        int w = Math.min(150, (int)(gui.guiWidth() * .32f / scale));
        gui.pose().pushMatrix();
        gui.pose().translate(gui.guiWidth() - 6 - w * scale, 5);
        gui.pose().scale(scale);
        int y = 0;
        for (var event : feed) {
            CombatHudOverlay.plate(gui, 0, y, w, 20);
            drawFace(gui, event.killer, 4, y + 4, 12, Astral.JADE);
            drawFace(gui, event.victim, w - 16, y + 4, 12, Astral.RED);
            int available = Math.max(12, w / 2 - 29);
            drawCenteredTrimmed(gui, font, event.from, 20 + available / 2, y + 6, available, Astral.WHITE);
            drawCenteredTrimmed(gui, font, event.to, w - 20 - available / 2, y + 6, available, Astral.WHITE);
            gui.centeredText(font,"⚔",w / 2,y + 6,Astral.GOLD);
            y += 22;
        }
        gui.pose().popMatrix();
    }

    public static void render(GuiGraphicsExtractor gui, Font font) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!isActive()) return;
        long age = minecraft.level.getGameTime() - startTick;
        float fade = age < 30 ? 1.0F : Math.max(0.0F, (DURATION_TICKS - age) / 10.0F);
        int alpha = Math.round(224 * fade);
        int textAlpha = Math.round(255 * fade);
        int centerX = minecraft.getWindow().getGuiScaledWidth() / 2;
        int y = Math.max(35, Math.round(minecraft.getWindow().getGuiScaledHeight() * .10F) - 12);
        boolean showTitle = multiKill >= 2 || headline != null;
        int height = showTitle ? 58 : 48;
        int width = 218;
        int left = centerX - width / 2;
        int faceY = y + (showTitle ? 20 : 9);
        int killerX = centerX - 67;
        int victimX = centerX + 41;

        gui.fill(left, y, left + width, y + height, (alpha << 24) | 0x130C12);
        gui.fill(left, y, left + width, y + 2, (textAlpha << 24) | 0xD4A84D);
        gui.fill(left + 7, y + height - 2, left + width - 7, y + height, (textAlpha << 24) | 0x7A2735);
        if (showTitle) {
            Component title = Component.translatable(headline != null ? headline : "hud.myriad.multi_kill." + multiKill);
            gui.text(font, title, centerX - font.width(title) / 2, y + 6,
                    (textAlpha << 24) | 0xFFD76A);
        }

        drawFace(gui, killerId, killerX, faceY, 24, 0xFF62B8FF);
        drawFace(gui, victimId, victimX, faceY, 24, 0xFFFF5968);
        Component killed = Component.translatable("hud.myriad.killed");
        gui.text(font, killed, centerX - font.width(killed) / 2, faceY + 8,
                (textAlpha << 24) | 0xF4E7CF);
        drawCenteredTrimmed(gui, font, killerName, killerX + 12, faceY + 27, 82,
                (textAlpha << 24) | 0x8FD0FF);
        drawCenteredTrimmed(gui, font, victimName, victimX + 12, faceY + 27, 82,
                (textAlpha << 24) | 0xFF9098);
    }

    private static void drawFace(GuiGraphicsExtractor gui, UUID playerId, int x, int y, int size, int border) {
        gui.fill(x - 2, y - 2, x + size + 2, y + size + 2, 0xE0080B10);
        gui.fill(x - 1, y - 1, x + size + 1, y + size + 1, border);
        PlayerFaceExtractor.extractRenderState(gui, skin(playerId), x, y, size);
    }

    private static PlayerSkin skin(UUID playerId) {
        Minecraft minecraft = Minecraft.getInstance();
        if (playerId != null && minecraft.player != null && minecraft.player.getUUID().equals(playerId)) {
            return minecraft.player.getSkin();
        }
        if (playerId != null && minecraft.getConnection() != null) {
            var info = minecraft.getConnection().getPlayerInfo(playerId);
            if (info != null && info.getSkin() != null) return info.getSkin();
        }
        return DefaultPlayerSkin.get(playerId == null ? new UUID(0L, 0L) : playerId);
    }

    private static void drawCenteredTrimmed(GuiGraphicsExtractor gui, Font font, String value,
                                            int centerX, int y, int maxWidth, int color) {
        String shown = font.plainSubstrByWidth(value, maxWidth);
        gui.text(font, shown, centerX - font.width(shown) / 2, y, color);
    }
}
