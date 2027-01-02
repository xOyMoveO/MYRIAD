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
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.Util;

/** The HUD, sounds and character motions consume the same ordered stream of credited hero kills. */
public final class KillAnnouncementOverlay {
    private static final KillFeed FEED = new KillFeed();
    private static ClientLevel world;
    private static final int GOLD = 0xFFFFD280, ALLY = 0xFF80D9FF, ENEMY = 0xFFFF8E85;
    private static final int ROW_MS = 4_000, SINGLE_MS = 2_000, FOCUS_MS = 1_600;
    private static final int PENTA_GRAND_MS = 3_400, ACE_GRAND_MS = 2_400;
    private static final Component FIRST = Component.translatable("hud.myriad.first_blood");

    private record GrandNotice(KillAnnouncementPayload kill, KillBannerArt.Tier tier, long at, int durationMs, boolean friendly) {}
    private static GrandNotice grand;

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
        grand = null;
        TowerAlertOverlay.clear();
        InterfaceAudio.stopKill();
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
        long now = Util.getMillis();
        int cap = capacity(mc);
        FEED.receive(kill, mc.player.getUUID(), now, cap,
                Option.KILL_SOUND.on(), k -> {
                    onKill(k);
                    maybePromoteGrand(k, now, cap);
                });
    }

    private static void maybePromoteGrand(KillAnnouncementPayload kill, long now, int cap) {
        if (cap <= 1 || !Astral.enabled()) return;
        boolean penta = kill.multiKill() >= 5;
        boolean ace = (kill.flags() & KillAnnouncementPayload.WIPE) != 0;
        if (!penta && !ace) return;
        // Never downgrade an active Penta Kill grand broadcast to a plain Ace banner.
        if (!penta && grand != null && grand.tier() == KillBannerArt.Tier.PENTA
                && now - grand.at() < grand.durationMs()) return;
        boolean friendly = kill.killerFaction() == ClientDataHolder.get().factionId();
        grand = new GrandNotice(kill, penta ? KillBannerArt.Tier.PENTA : KillBannerArt.Tier.ACE,
                now, penta ? PENTA_GRAND_MS : ACE_GRAND_MS, friendly);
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
        grand = null;
        InterfaceAudio.stopKill();
    }

    public static void tick(Minecraft mc) {
        updateWorld(mc);
        if (!inMatch(mc)) return;
        long now = Util.getMillis();
        int cap = capacity(mc);
        FEED.expire(now, cap);
        if (grand != null && (cap <= 1 || now - grand.at() >= grand.durationMs())) grand = null;
        boolean audible = Option.KILL_SOUND.on();
        if (!audible) InterfaceAudio.stopKill();
        var entry = FEED.poll(now, audible);
        if (entry != null) InterfaceAudio.kill(entry.kill(), ClientDataHolder.get().factionId());
    }

    public static boolean isActive() {
        return FEED.size() > 0 && world == Minecraft.getInstance().level && Option.KILLS.on();
    }

    public static boolean hasGrand() {
        return grand != null && world == Minecraft.getInstance().level
                && Option.KILLS.on() && HudLayoutConfig.state(Element.KILL_FEED).visible()
                && Astral.enabled() && Util.getMillis() - grand.at() < grand.durationMs();
    }

    public static void render(GuiGraphicsExtractor gui, Font font) {
        // Yield the stage cleanly while the monumental Penta Kill / Ace centerpiece is celebrating.
        if (hasGrand() && !TowerAlertOverlay.isActive()) return;
        var base = HudGeometry.base(Element.KILL_FEED, gui.guiWidth(), gui.guiHeight());
        int x = (int) base.x(), y = (int) base.y(), width = (int) base.w();
        boolean astral = Astral.enabled();
        // Leave clean margin for ornate right wings when docked beside the top-right minimap.
        int drawX = astral && x > 14 ? x - 8 : x;
        int stride = astral ? 25 : 22;
        long now = Util.getMillis();
        boolean animate = !LobbyClient.reducedMotion() && (!astral || Astral.motion());
        int ownFaction = ClientDataHolder.get().factionId();
        int rowLife = Option.KILL_SINGLE.on() ? SINGLE_MS : ROW_MS;
        for (int i = 0; i < FEED.size(); i++) {
            var entry = FEED.row(i);
            var kill = entry.kill();
            long age = Math.max(0L, now - entry.at());
            int slide = animate && !entry.upgrade() ? (int) Math.max(0, 3 - age / 35) : 0;
            float alpha = animate ? fadeEnvelope(age, rowLife, 90, 320) : 1f;
            row(gui, font, drawX, y + stride * i - slide, width, kill.killerId(), kill.killerName(),
                    kill.victimId(), kill.victimName(), kill.killerFaction() == ownFaction,
                    entry.involved(), kill.multiKill(), kill.flags(), age, alpha, animate);
        }
        if (FEED.focus() != null) {
            var focusEntry = FEED.focus();
            var kill = focusEntry.kill();
            long age = Math.max(0L, now - focusEntry.at());
            float alpha = animate ? fadeEnvelope(age, FOCUS_MS, 80, 260) : 1f;
            focus(gui, font, drawX, y + stride * FEED.size() + (astral ? 7 : 0), width, kill.killerName(),
                    kill.multiKill(), kill.flags(), age, alpha, animate);
        }
    }

    /** Monumental screen-top-center broadcast for Penta Kill (五杀) and Team Wipe (团灭). */
    public static void renderGrand(GuiGraphicsExtractor gui, Font font, int reservedTop) {
        if (!hasGrand() || TowerAlertOverlay.isActive()) return;
        var g = grand;
        long now = Util.getMillis();
        long age = Math.max(0L, now - g.at());
        if (age >= g.durationMs()) {
            grand = null;
            return;
        }
        boolean animate = !LobbyClient.reducedMotion() && Astral.motion();
        float alpha = animate ? fadeEnvelope(age, g.durationMs(), 130, 440) : 1f;
        int gw = gui.guiWidth();
        int gh = gui.guiHeight();
        int centerX = gw / 2;
        boolean penta = g.tier() == KillBannerArt.Tier.PENTA;
        int desiredW = penta ? (gw <= 680 ? 296 : 344) : (gw <= 680 ? 236 : 268);
        int maxW = Math.min(gw - 24, desiredW);
        int topY = Math.max(reservedTop + 2, Math.min(Math.round(gh * 0.045f), gh / 6));

        // Silky understated scale settle on entrance (1.07 -> 1.00 over 260ms)
        float scale = 1f;
        if (animate && age < 260) {
            float p = age / 260f;
            float inv = 1f - p;
            scale = 1f + 0.07f * inv * inv;
        }

        int estH = Math.round(maxW * (g.tier().texH / (float) g.tier().texW));
        int pivotY = topY + estH / 2;
        gui.pose().pushMatrix();
        if (scale != 1f) {
            gui.pose().translate(centerX, pivotY).scale(scale, scale).translate(-centerX, -pivotY);
        }

        var inner = KillBannerArt.drawGrandBanner(gui, g.tier(), centerX, topY, maxW, age, alpha, animate);

        // Centered hero portrait + Noto Serif SC killer name + gilded brush calligraphy title
        boolean calligraphy = KillBannerArt.useChineseCalligraphy();
        var titleSprite = KillBannerArt.titleFor(g.tier());
        var titleComp = KillBannerArt.styledTitle(penta
                ? Component.translatable("hud.myriad.multi_kill.5")
                : Component.translatable("hud.myriad.ace"));
        int portraitSize = Math.clamp(inner.h() - 6, 14, penta ? 22 : 18);
        int calH = penta ? Math.clamp(inner.h() + 2, 22, 28) : Math.clamp(inner.h(), 18, 24);
        float titleK = penta ? 1.75f : 1.35f;
        int titleW = calligraphy ? KillBannerArt.spriteWidth(titleSprite, calH)
                : Math.round(font.width(titleComp) * titleK);
        int nameMax = Math.max(36, inner.w() - portraitSize - titleW - 10);
        Component killerComp = KillBannerArt.fitName(font, g.kill().killerName(), nameMax);
        int nameW = font.width(killerComp);

        int totalW = portraitSize + 5 + nameW + 5 + titleW;
        int startX = inner.x() + (inner.w() - totalW) / 2;
        int midY = inner.y() + inner.h() / 2;
        int faceY = midY - portraitSize / 2;

        // Hero portrait with double gold/faction rim
        drawGrandFace(gui, g.kill().killerId(), startX, faceY, portraitSize, g.friendly(), alpha);

        int textX = startX + portraitSize + 5;
        int nameCol = withAlpha(g.friendly() ? ALLY : ENEMY, alpha);
        gui.text(font, killerComp, textX, midY - 4, nameCol);

        int titleX = textX + nameW + 5;
        if (calligraphy) {
            KillBannerArt.drawSprite(gui, titleSprite, titleX, midY, calH, alpha);
        } else {
            int goldCol = withAlpha(penta ? 0xFFFFEA96 : GOLD, alpha);
            int shadowCol = withAlpha(penta ? 0xFF6B3A00 : 0xFF281A08, alpha * 0.90f);
            gui.pose().pushMatrix();
            gui.pose().translate(titleX, midY - Math.round(4.0f * titleK)).scale(titleK, titleK);
            gui.text(font, titleComp, 1, 1, shadowCol, false);
            gui.text(font, titleComp, 0, 0, goldCol, false);
            gui.pose().popMatrix();
        }

        gui.pose().popMatrix();
    }

    public static void preview(GuiGraphicsExtractor gui, Font font, int width) {
        long t = Util.getMillis();
        boolean animate = !LobbyClient.reducedMotion() && (!Astral.enabled() || Astral.motion());
        row(gui, font, 0, 0, width, null, "Aster", null, "Echo", true, true, 3, 0, t % 3000, 1f, animate);
        row(gui, font, 0, 22, width, null, "Echo", null, "Rain", false, false, 1, KillAnnouncementPayload.FIRST,
                (t + 600) % 3000, 1f, animate);
        focus(gui, font, 0, 46, width, "Aster", 3, 0, t % 3000, 1f, animate);
    }

    private static void row(GuiGraphicsExtractor g, Font font, int x, int y, int width,
            UUID killer, String killerName, UUID victim, String victimName, boolean friendly,
            boolean involved, int multiKill, int flags, long ageMs, float alpha, boolean animate) {
        int right = x + width, mid = x + width / 2;
        boolean first = (flags & KillAnnouncementPayload.FIRST) != 0;
        boolean astral = Astral.enabled();
        if (astral) {
            KillBannerArt.drawRowBanner(g, KillBannerArt.Tier.forRow(multiKill, flags),
                    x, y, width, 20, ageMs, alpha, involved, animate);
        } else {
            card(g, x, y, right, 20, involved ? GOLD : 0xFF536982, 0xE7112035);
        }
        face(g, killer, x + 3, y + 3, friendly, "cendu", alpha);
        face(g, victim, right - 17, y + 3, !friendly, "rivet", alpha);

        var badgeSprite = astral && KillBannerArt.useChineseCalligraphy()
                ? KillBannerArt.badgeFor(multiKill, first) : null;
        int badgeH = 11;
        String badge = multiKill > 1 ? "×" + multiKill : first ? FIRST.getString() : "";
        int badgeW = badgeSprite != null ? KillBannerArt.spriteWidth(badgeSprite, badgeH)
                : (badge.isEmpty() ? 0 : font.width(astral ? KillBannerArt.styledName(badge) : Component.literal(badge)));
        int bladeW = astral ? 7 : 10;
        int group = bladeW + 1 + (badgeW > 0 ? badgeW + 3 : 0);
        int icon = mid - group / 2;
        int goldCol = withAlpha(GOLD, alpha);
        if (astral) {
            // Sleek minimalist 1px gilded cross-blade with ivory diamond glint at center
            for (int n = 0; n < 7; n++) {
                g.fill(icon + n, y + 6 + n, icon + n + 1, y + 7 + n, goldCol);
                g.fill(icon + 6 - n, y + 6 + n, icon + 7 - n, y + 7 + n, goldCol);
            }
            g.fill(icon + 3, y + 9, icon + 4, y + 10, withAlpha(0xFFFFF8E2, alpha));
        } else {
            // Classic crossed blades remain readable with fonts that lack a crossed-swords glyph.
            for (int n = 0; n < 9; n++) {
                g.fill(icon + n, y + 5 + n, icon + n + 2, y + 7 + n, goldCol);
                g.fill(icon + 8 - n, y + 5 + n, icon + 10 - n, y + 7 + n, goldCol);
            }
        }
        int badgeX = icon + bladeW + 3;
        if (badgeSprite != null) {
            KillBannerArt.drawSprite(g, badgeSprite, badgeX, y + 10, badgeH, alpha);
        } else if (!badge.isEmpty()) {
            Component badgeText = astral ? KillBannerArt.styledName(badge) : Component.literal(badge);
            g.text(font, badgeText, badgeX, y + 6, goldCol);
        }
        int space = Math.max(8, icon - x - 23);
        if (astral) {
            Component kComp = KillBannerArt.fitName(font, killerName, space);
            Component vComp = KillBannerArt.fitName(font, victimName, space);
            g.text(font, kComp, x + 20, y + 6, withAlpha(friendly ? ALLY : ENEMY, alpha));
            g.text(font, vComp, right - 20 - font.width(vComp), y + 6, withAlpha(friendly ? ENEMY : ALLY, alpha));
        } else {
            g.text(font, font.plainSubstrByWidth(killerName, space), x + 20, y + 6,
                    withAlpha(friendly ? ALLY : ENEMY, alpha));
            String name = font.plainSubstrByWidth(victimName, space);
            g.text(font, name, right - 20 - font.width(name), y + 6,
                    withAlpha(friendly ? ENEMY : ALLY, alpha));
        }
    }

    private static void face(GuiGraphicsExtractor g, UUID id, int x, int y, boolean ally, String preview, float alpha) {
        int color = withAlpha(ally ? ALLY : ENEMY, alpha);
        g.fill(x - 1, y - 1, x + 15, y + 15, color);
        CharacterType role = resolveRole(id, preview);
        if (!CharacterPortrait.draw(g, role, x, y, 14, alpha) && id != null) {
            var connection = Minecraft.getInstance().getConnection();
            var info = connection == null ? null : connection.getPlayerInfo(id);
            PlayerFaceExtractor.extractRenderState(g, info == null ? DefaultPlayerSkin.get(id) : info.getSkin(), x, y, 14);
        }
        // Allies wear a square tab, enemies a downward pennant.
        g.fill(x - 1, y - 1, x + 5, y + 5, withAlpha(0xFF0B1421, alpha));
        g.fill(x, y, x + 4, y + (ally ? 4 : 2), color);
        if (!ally) g.fill(x + 1, y + 2, x + 3, y + 4, color);
    }

    private static void drawGrandFace(GuiGraphicsExtractor g, UUID id, int x, int y, int size, boolean ally, float alpha) {
        int goldRim = withAlpha(GOLD, alpha);
        int sideRim = withAlpha(ally ? ALLY : ENEMY, alpha);
        g.fill(x - 2, y - 2, x + size + 2, y + size + 2, goldRim);
        g.fill(x - 1, y - 1, x + size + 1, y + size + 1, sideRim);
        CharacterType role = resolveRole(id, "tianxing");
        if (!CharacterPortrait.draw(g, role, x, y, size, alpha) && id != null) {
            var connection = Minecraft.getInstance().getConnection();
            var info = connection == null ? null : connection.getPlayerInfo(id);
            PlayerFaceExtractor.extractRenderState(g, info == null ? DefaultPlayerSkin.get(id) : info.getSkin(), x, y, size);
        }
    }

    private static CharacterType resolveRole(UUID id, String fallback) {
        if (id == null) return CharacterType.byId(fallback);
        for (var seat : MatchTabOverlay.players()) {
            if (id.equals(seat.id())) return CharacterType.byId(seat.character());
        }
        return null;
    }

    private static void focus(GuiGraphicsExtractor g, Font font, int x, int y, int width,
                              String name, int count, int flags, long ageMs, float alpha, boolean animate) {
        var tier = KillBannerArt.Tier.forFocus(count, flags);
        boolean astral = Astral.enabled();
        var rawTitle = count >= 5 ? Component.translatable("hud.myriad.multi_kill.5")
                : (flags & KillAnnouncementPayload.WIPE) != 0 ? Component.translatable("hud.myriad.ace")
                : (flags & KillAnnouncementPayload.FIRST) != 0 ? FIRST
                : count >= 2 ? Component.translatable("hud.myriad.multi_kill." + count)
                : Component.translatable("hud.myriad.shutdown");
        if (astral) {
            KillBannerArt.drawFocusBanner(g, tier, x, y, width, 18, ageMs, alpha, animate);
            boolean calligraphy = KillBannerArt.useChineseCalligraphy();
            var sprite = KillBannerArt.titleFor(tier);
            int calH = 15;
            Component styledTitle = KillBannerArt.styledTitle(rawTitle);
            int span = calligraphy ? KillBannerArt.spriteWidth(sprite, calH) : font.width(styledTitle);
            Component shortName = KillBannerArt.fitName(font, name, Math.max(12, width - span - 22));
            int nameW = font.width(shortName);
            int left = x + (width - span - nameW - 6) / 2;
            g.text(font, shortName, left, y + 5, withAlpha(0xFFFFF5DC, alpha));
            if (calligraphy) {
                KillBannerArt.drawSprite(g, sprite, left + nameW + 6, y + 9, calH, alpha);
            } else {
                g.text(font, styledTitle, left + nameW + 6, y + 5, withAlpha(GOLD, alpha));
            }
            return;
        }
        int span = font.width(rawTitle);
        String shortName = font.plainSubstrByWidth(name, Math.max(12, width - span - 20));
        int left = x + (width - span - font.width(shortName) - 6) / 2;
        card(g, x, y, x + width, 17, GOLD, 0xEE38281B);
        g.text(font, shortName, left, y + 5, withAlpha(0xFFFFF5DC, alpha));
        g.text(font, rawTitle, left + font.width(shortName) + 6, y + 5, withAlpha(GOLD, alpha));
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

    private static float fadeEnvelope(long ageMs, int durationMs, int fadeInMs, int fadeOutMs) {
        if (ageMs < 0 || ageMs >= durationMs) return 0f;
        float in = fadeInMs > 0 ? Math.min(1f, ageMs / (float) fadeInMs) : 1f;
        long left = durationMs - ageMs;
        float out = fadeOutMs > 0 ? Math.min(1f, left / (float) fadeOutMs) : 1f;
        return Math.clamp(Math.min(in, out), 0f, 1f);
    }

    private static int withAlpha(int argb, float factor) {
        int baseA = (argb >>> 24) & 0xFF;
        int a = Math.clamp(Math.round(baseA * factor), 0, 255);
        return (a << 24) | (argb & 0xFFFFFF);
    }
}
