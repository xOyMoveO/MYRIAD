package com.myriad.client.overlay;

import com.myriad.character.CharacterType;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.dagger.CenduMotion;
import com.myriad.client.firstperson.heavy.RivetHeldView;
import com.myriad.client.audio.InterfaceAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.hud.CombatHudOverlay;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.KillFeed;
import com.myriad.game.GameManager;
import com.myriad.network.NetworkSetup.MatchStartedPayload;
import com.myriad.network.payload.KillAnnouncementPayload;
import com.myriad.registry.ModSounds;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.Util;

/** The HUD, sounds and character motions consume the same ordered stream of credited hero kills. */
public final class KillAnnouncementOverlay {
    private static final KillFeed FEED = new KillFeed();
    private static ClientLevel world;
    private static SimpleSoundInstance playing;
    private static final int GOLD = 0xFFFFD280, ALLY = 0xFF80D9FF, ENEMY = 0xFFFF8E85;
    private static final Component FIRST = Component.translatable("hud.myriad.first_blood");

    private KillAnnouncementOverlay() {}

    public static void begin(MatchStartedPayload packet) {
        clearPresentation();
        world = Minecraft.getInstance().level;
        FEED.begin(packet.round(), packet.completedKills());
    }

    public static void clear() {
        clearPresentation();
        world = null;
        FEED.clear();
    }

    private static void clearPresentation() {
        FEED.clearPresentation();
        TowerAlertOverlay.clear();
        stopSound();
    }

    private static void updateWorld(Minecraft mc) {
        if (mc.level == world) return;
        clearPresentation();
        world = mc.level;
    }

    private static boolean inMatch(Minecraft mc) {
        return mc.player != null && mc.level != null && ClientDataHolder.modEnabled()
                && ClientDataHolder.phase() == GameManager.Phase.PLAYING && !ClientDataHolder.isTraining()
                && ClientDataHolder.faction() != null
                && mc.level.dimension().identifier().equals(ClientDataHolder.get().dimension());
    }

    private static int capacity(Minecraft mc) {
        if (!Option.KILLS.on() || !HudLayoutConfig.state(Element.KILL_FEED).visible()) return 0;
        var window = mc.getWindow();
        return Option.KILL_SINGLE.on() ? 1 : HudGeometry.killRows(window.getGuiScaledWidth(), window.getGuiScaledHeight());
    }

    public static void show(KillAnnouncementPayload kill) {
        var mc = Minecraft.getInstance();
        updateWorld(mc);
        if (!inMatch(mc)) return;
        FEED.receive(kill, mc.player.getUUID(), Util.getMillis(), capacity(mc),
                Option.KILL_SOUND.on(), KillAnnouncementOverlay::onKill);
    }

    private static void onKill(KillAnnouncementPayload kill) {
        CenduMotion.kill(kill.killerId());
        RivetHeldView.salute(kill.killerId());
    }

    /** The server already sends a styled, translated action bar immediately before the building bell. */
    public static void onMessage(Component message, boolean overlay) {
        if (overlay && buildingWarning(message)) interrupt();
    }

    public static boolean buildingWarning(Component message) {
        if (message.getContents() instanceof TranslatableContents text
                && (text.getKey().equals("message.myriad.crystal_under_attack")
                || text.getKey().equals("message.myriad.tower_under_attack"))) return true;
        for (var part : message.getSiblings()) if (buildingWarning(part)) return true;
        return false;
    }

    public static void interrupt() {
        FEED.interrupt(Util.getMillis());
        stopSound();
    }

    private static void stopSound() {
        InterfaceAudio.stopKill();
        if (playing == null) return;
        Minecraft.getInstance().getSoundManager().stop(playing);
        playing = null;
    }

    public static void tick(Minecraft mc) {
        updateWorld(mc);
        if (!inMatch(mc)) return;
        long now = Util.getMillis();
        FEED.expire(now, capacity(mc));
        boolean audible = Option.KILL_SOUND.on();
        if (!audible || playing != null && (!Option.ANNOUNCER_VOLUME.on() || Astral.enabled())) stopSound();
        var entry = FEED.poll(now, audible);
        if (entry == null) return;
        stopSound();
        if (Astral.enabled()) {
            InterfaceAudio.kill(entry.kill().multiKill(), entry.kill().firstBlood());
            return;
        }
        // With the vanilla shell there is no interface voice channel.
        var sound = switch (entry.kill().multiKill()) {
            case 2 -> ModSounds.KILL_DOUBLE;
            case 3 -> ModSounds.KILL_TRIPLE;
            case 4 -> ModSounds.KILL_QUADRA;
            case 5 -> ModSounds.KILL_PENTA;
            default -> ModSounds.KILL_SINGLE;
        };
        if (!Option.ANNOUNCER_VOLUME.on()) return;
        playing = SimpleSoundInstance.forUI(sound.get(), 1.0F, .009F * Option.ANNOUNCER_VOLUME.value());
        mc.getSoundManager().play(playing);
    }

    public static boolean isActive() {
        return FEED.size() > 0 && world == Minecraft.getInstance().level && Option.KILLS.on();
    }

    public static void render(GuiGraphicsExtractor gui, Font font) {
        var base = HudGeometry.base(Element.KILL_FEED, gui.guiWidth(), gui.guiHeight());
        int x = (int) base.x(), y = (int) base.y(), width = (int) base.w();
        long now = Util.getMillis();
        boolean animate = !LobbyClient.reducedMotion() && (!Astral.enabled() || Astral.motion());
        int ownFaction = ClientDataHolder.get().factionId();
        for (int i = 0; i < FEED.size(); i++) {
            var entry = FEED.row(i);
            var kill = entry.kill();
            int slide = animate && !entry.upgrade() ? (int) Math.max(0, 3 - (now - entry.at()) / 35) : 0;
            row(gui, font, x, y + 22 * i - slide, width, kill.killerId(), kill.killerName(),
                    kill.victimId(), kill.victimName(), kill.killerFaction() == ownFaction,
                    entry.involved(), kill.multiKill(), kill.firstBlood());
        }
        if (FEED.focus() != null) {
            var kill = FEED.focus().kill();
            focus(gui, font, x, y + 22 * FEED.size(), width, kill.killerName(), kill.multiKill(), kill.flags());
        }
    }

    public static void preview(GuiGraphicsExtractor gui, Font font, int width) {
        row(gui, font, 0, 0, width, null, "Aster", null, "Echo", true, true, 3, false);
        row(gui, font, 0, 22, width, null, "Echo", null, "Rain", false, false, 1, false);
        focus(gui, font, 0, 44, width, "Aster", 3, 0);
    }

    private static void row(GuiGraphicsExtractor g, Font font, int x, int y, int width,
            UUID killer, String killerName, UUID victim, String victimName, boolean friendly,
            boolean involved, int multiKill, boolean first) {
        int right = x + width, mid = x + width / 2;
        card(g, x, y, right, 20, involved ? GOLD : 0xFF536982, 0xE7112035);
        face(g, killer, x + 3, y + 3, friendly, "cendu");
        face(g, victim, right - 17, y + 3, !friendly, "rivet");
        String badge = multiKill > 1 ? "×" + multiKill : first ? FIRST.getString() : "";
        int group = 11 + (badge.isEmpty() ? 0 : font.width(badge) + 2);
        int icon = mid - group / 2;
        // Crossed blades remain readable with fonts that lack a crossed-swords glyph.
        for (int n = 0; n < 9; n++) {
            g.fill(icon + n, y + 5 + n, icon + n + 2, y + 7 + n, GOLD);
            g.fill(icon + 8 - n, y + 5 + n, icon + 10 - n, y + 7 + n, GOLD);
        }
        if (!badge.isEmpty()) g.text(font, badge, icon + 12, y + 6, GOLD);
        int space = icon - x - 24;
        g.text(font, font.plainSubstrByWidth(killerName, space), x + 21, y + 6, friendly ? ALLY : ENEMY);
        String name = font.plainSubstrByWidth(victimName, space);
        g.text(font, name, right - 21 - font.width(name), y + 6, friendly ? ENEMY : ALLY);
    }

    private static void face(GuiGraphicsExtractor g, UUID id, int x, int y, boolean ally, String preview) {
        int color = ally ? ALLY : ENEMY;
        g.fill(x - 1, y - 1, x + 15, y + 15, color);
        CharacterType role = id == null ? CharacterType.byId(preview) : null;
        if (id != null) for (var seat : MatchTabOverlay.players()) {
            if (id.equals(seat.id())) { role = CharacterType.byId(seat.character()); break; }
        }
        if (!CharacterPortrait.draw(g, role, x, y, 14, 1) && id != null) {
            var connection = Minecraft.getInstance().getConnection();
            var info = connection == null ? null : connection.getPlayerInfo(id);
            PlayerFaceExtractor.extractRenderState(g, info == null ? DefaultPlayerSkin.get(id) : info.getSkin(), x, y, 14);
        }
        // Allies wear a square tab, enemies a downward pennant.
        g.fill(x - 1, y - 1, x + 5, y + 5, 0xFF0B1421);
        g.fill(x, y, x + 4, y + (ally ? 4 : 2), color);
        if (!ally) g.fill(x + 1, y + 2, x + 3, y + 4, color);
    }

    private static void focus(GuiGraphicsExtractor g, Font font, int x, int y, int width, String name, int count, int flags) {
        var title = (flags & KillAnnouncementPayload.WIPE) != 0 ? Component.translatable("hud.myriad.ace")
                : (flags & KillAnnouncementPayload.FIRST) != 0 ? FIRST
                : count >= 2 ? Component.translatable("hud.myriad.multi_kill." + count)
                : Component.translatable("hud.myriad.shutdown");
        int span = font.width(title);
        String shortName = font.plainSubstrByWidth(name, width - span - 20);
        int left = x + (width - span - font.width(shortName) - 6) / 2;
        card(g, x, y, x + width, 17, GOLD, 0xEE38281B);
        g.text(font, shortName, left, y + 5, 0xFFFFF5DC);
        g.text(font, title, left + font.width(shortName) + 6, y + 5, GOLD);
    }

    private static void card(GuiGraphicsExtractor g, int x, int y, int right, int h, int border, int fill) {
        if (Astral.enabled()) {
            CombatHudOverlay.eventPlate(g, x, y, right - x, h);
            if (border == GOLD) {
                g.fill(x, y, right, y + 1, GOLD);
                g.fill(x, y + h - 1, right, y + h, GOLD);
            }
            return;
        }
        g.fill(x + 2, y, right - 2, y + h, border);
        g.fill(x, y + 2, right, y + h - 2, border);
        g.fill(x + 1, y + 1, right - 1, y + h - 1, fill);
    }
}
