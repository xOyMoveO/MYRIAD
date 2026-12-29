package com.myriad.client.render;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.hud.CombatHudState;
import com.myriad.client.hud.TeamHudOverlay;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.state.MapKnowledge;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.arena.MapSystem;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.network.NetworkSetup.MinimapSnapshotPayload;
import com.myriad.network.payload.MapIntelPayload;
import com.myriad.network.payload.TeamStatusPayload.Member;
import com.myriad.network.payload.TeamStatusPayload.UltState;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** The only inputs are the server's map, team and personal HUD snapshots. */
public final class MapDetails {
    private static final int GOLD = 0xFFFFDC7C, DIM = 0xFFBBC9D0;
    private MapDetails() {}

    static void layers(GuiGraphicsExtractor g, Font font, MinimapSnapshotPayload data, MinimapOverlay.Area area,
            MapLayout layout, MapKnowledge intel, MapLayout.Labels labels, Map<MinimapMarker, MapLayout.CampPin> camps) {
        boolean compact = labels != null;
        var view = area.view();
        long now = Minecraft.getInstance().level.getGameTime();
        float scale = Option.MAP_PORTRAITS.value() / 100f;
        double time = now + (double) Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var pins = compact
                ? layout.compactPins(area.projection(), data.markers(), intel, time, 2 * Math.round(7 * scale) + 4)
                : layout.pins(area.projection(), data.markers(), intel == null ? null : intel.frame());
        if (compact) for (var pin : pins) labels.reserve(pin.center(), Math.round(7*scale)+3);
        if (Option.MAP_TIMERS.on()) for (var m : data.markers()) {
            if (m.kind() != MinimapMarker.CAMP && m.kind() != MinimapMarker.BOSS) continue;
            var p = view.project(area.projection(), m.x(), m.z());
            if (p == null) continue;
            var camp = camps.get(m);
            var pos = camp == null ? layout.pixel(p) : camp.pixel();
            boolean badgeLeft = camp != null && camp.badgeLeft();
            var site = intel == null ? null : intel.site(m.x(), m.z(), now);
            boolean live = site != null && site.tick() == intel.frame().tick();
            long left = site == null ? 0 : site.camp().spawnAt() - intel.time(now);
            String text = site == null || !site.camp().alive() && left <= 0 ? "?"
                    : site.camp().alive() ? live ? "•" : "◦" : Math.ceilDiv(left, 20) + "s";
            if (compact && (site == null || site.camp().alive())) {
                if (site != null) {
                    int x = pos.x() + (badgeLeft ? -4 : 4), y = pos.y()-5;
                    g.fill(x-2, y-2, x+3, y+3, 0xFF071421);
                    g.fill(x-1, y-1, x+2, y+2, live ? GOLD : DIM);
                    if (!live) g.fill(x, y, x+1, y+1, 0xFF071421);
                }
                continue;
            }
            int width = font.width(text);
            int x = (badgeLeft && pos.x() - width - 7 >= layout.bounds().left() || pos.x() + width + 7 > layout.bounds().right())
                    ? pos.x() - width - 6 : pos.x() + 6;
            var timer = compact ? labels.timer(pos, width, badgeLeft) : null;
            badge(g, font, text, timer == null ? x : timer.x(), timer == null ? pos.y()-4 : timer.y(),
                    live ? GOLD : DIM);
        }
        if (intel != null) {
            for (var b : intel.frame().buildings()) {
                var p = view.project(area.projection(), b.x(), b.z());
                if (p == null) continue;
                var pos = layout.pixel(p);
                int x = pos.x(), y = pos.y();
                if (b.percent() == 0) { badge(g, font, "×", x - 3, y - 4, DIM); continue; }
                int color = b.attacked() ? 0xFFFF8255 : b.vulnerable() ? GOLD : 0xFF89D4BD;
                if (!compact || b.percent() < 100 || b.attacked()) {
                    g.fill(x - 7, y + 5, x + 7, y + 9, 0xE0081520);
                    g.fill(x - 6, y + 6, x - 6 + Math.ceilDiv(12*b.percent(), 100), y + 8, color);
                }
                if (b.vulnerable()) g.fill(x - 2, y - 8, x + 3, y - 6, GOLD);
                if (b.attacked() && (Option.MAP_LOW.on() || !Option.ANIMATIONS.on() || com.myriad.client.LobbyClient.reducedMotion() || now % 10 < 7))
                    badge(g, font, "!", x - 1, y - 13, 0xFFFF8255);
            }
            for (var last : intel.memory(now)) {
                var p = view.project(area.projection(), last.x(), last.z());
                if (p == null) continue;
                var pos = layout.pixel(p);
                int alpha = Math.clamp((int) ((MapIntelPayload.MEMORY - intel.time(now) + last.tick()) * 7), 24, 255);
                g.text(font, "?", pos.x() - 2, pos.y() - 4, alpha << 24 | 0xBBC9D0);
            }
        }
        for (var pin : pins) {
            var p = layout.pixel(pin.anchor());
            if (!p.equals(pin.pixel())) MinimapOverlay.drawLine(g, p.x(), p.y(), pin.pixel().x(), pin.pixel().y(), 1, 0xBFD5DFE4);
        }
        for (var pin : pins.reversed()) {
            g.pose().pushMatrix();
            g.pose().translate(pin.center().x(), pin.center().y());
            drawPin(g, font, area, layout, intel, pin, Math.round((compact ? 7 : 5) * scale));
            g.pose().popMatrix();
        }
    }

    private static void drawPin(GuiGraphicsExtractor g, Font font, MinimapOverlay.Area area,
            MapLayout layout, MapKnowledge intel, MapLayout.Pin pin, int radius) {
        var m = pin.ally();
        var member = member(pin);
        boolean self = m != null && m.playerId().equals(Minecraft.getInstance().player.getUUID());
        if (m != null && m.kind() == MapSystem.RESPAWNING) {
            long ticks = self ? ClientDataHolder.buffTicks("hero_respawn")
                    : member == null ? -1 : member.respawnTick() - TeamHudOverlay.mapTime();
            badge(g, font, ticks > 0 ? Long.toString(Math.ceilDiv(ticks, 20)) : "?", -3, -4, DIM);
            return;
        }
        String role = m == null ? pin.enemy().role() : self ? ClientDataHolder.characterId()
                : member == null ? "" : member.characterId();
        int side = m == null ? 3 - intel.frame().faction() : m.factionId();
        int color = self ? GOLD : MapPalette.side(side);
        int r = self ? radius + 1 : radius;
        g.fill(-r-2, -r-2, r+2, r+2, 0xFF050F19);
        int frame = self ? r+1 : r;
        g.fill(-frame, -frame, frame, frame, color);
        if (!CharacterPortrait.draw(g, CharacterType.byId(role), 1-r, 1-r, 2*r-2, 1))
            g.centeredText(font, "?", 0, -4, DIM);
        if (m == null) {
            // Side tabs remain distinguishable with identical custom colors.
            g.fill(-r-2, -3, 1-r, 3, color);
            g.fill(r-1, -3, r+2, 3, color);
            return;
        }
        if (member != null && member.maxHealth() > 0 && member.health() > 0) {
            if (Option.MAP_HEALTH.on()) health(g, r+1, member.health() / member.maxHealth());
            if (Option.MAP_ULT.on() && member.ultState() != UltState.LOCKED)
                g.fill(r-2, -r-1, r+1, 2-r, member.ultState() == UltState.READY ? GOLD : DIM);
        }
        var view = area.view();
        MinimapOverlay.renderHeading(g, area.projection(), m, 0, 0, r*2, view.width(), view.height(),
                color, layout.angle(), pin.yaw());
    }

    /** Clockwise perimeter. Keep team color and health outside the portrait itself. */
    private static void health(GuiGraphicsExtractor g, int r, double ratio) {
        int left = (int)Math.ceil(Math.min(1, ratio) * 8*r);
        int color = ratio < .25 ? 0xFFFFAD54 : 0xFF80EBC2;
        int edge = r*2;
        g.fill(-r, -r, Math.min(r, left-r), 1-r, color);
        if ((left -= edge) > 0) g.fill(r-1, -r, r, Math.min(r, left-r), color);
        if ((left -= edge) > 0) g.fill(Math.max(-r, r-left), r-1, r, r, color);
        if ((left -= edge) > 0) g.fill(-r, Math.max(-r, r-left), 1-r, r, color);
    }

    private static Member member(MapLayout.Pin pin) {
        if (pin.ally() == null || TeamHudOverlay.mapElapsed() > 25) return null;
        for (var m : TeamHudOverlay.members()) if (m.id().equals(pin.id()) && m.online()) return m;
        return null;
    }

    private static void badge(GuiGraphicsExtractor g, Font font, String text, int x, int y, int color) {
        g.fill(x-1, y-1, x+font.width(text)+1, y+9, 0xE5081520);
        g.text(font, text, x, y, color);
    }

    private static String text(String key, Object... args) {
        return Component.translatable("signal.myriad.map." + key, args).getString();
    }

    public static String detail(MinimapSnapshotPayload data, MinimapOverlay.Area area, int x, int y) {
        var intel = MinimapClientState.intel();
        if (intel == null) return null;
        var view = area.view();
        var layout = MapLayout.fixed(view);
        for (var pin : layout.pins(area.projection(), data.markers(), intel.frame())) {
            if (Math.abs(pin.pixel().x() - x) > 6 || Math.abs(pin.pixel().y() - y) > 6) continue;
            if (pin.enemy() != null) return name(pin.enemy().role());
            if (pin.ally().kind() == 1) {
                var self = CombatHudState.current();
                if (self == null) return name(ClientDataHolder.characterId());
                String resource = self.character() == CharacterType.FENJUE
                        ? text("heat", ClientDataHolder.syncedCounter(FurnaceHeat.HEAT_KEY))
                        : text("mana", Math.round(self.mana()), Math.round(self.maxMana()));
                var result = new StringBuilder(name(self.character().getId())).append(" · ").append(resource);
                for (var slot : self.activeSlots()) result.append(" ").append(switch (slot.status()) {
                    case READY -> "✓";
                    case COOLDOWN -> Math.ceilDiv(slot.cooldownTicks(), 20) + "s";
                    default -> "–";
                });
                return result.toString();
            }
            var m = member(pin);
            if (m == null) return text("unknown");
            if (m.isDead(TeamHudOverlay.mapTime())) return name(m.characterId()) + " · " + m.respawnSeconds(TeamHudOverlay.mapTime()) + "s";
            int cd = m.ultCooldownTicks() - TeamHudOverlay.mapElapsed();
            String ult = !Option.MAP_ULT.on() ? "" : switch (m.ultState()) {
                case READY -> text("status.ready");
                case COOLDOWN -> cd > 0 ? text("status.cooldown", Math.ceilDiv(cd, 20)) : text("unknown");
                case NO_MANA -> text("status.low_mana");
                default -> "";
            };
            return name(m.characterId()) + (ult.isEmpty() ? "" : " · " + ult);
        }
        long now = Minecraft.getInstance().level.getGameTime();
        if (!Option.MAP_TIMERS.on()) return null;
        var camps = layout.campPins(area.projection(), data.markers());
        MinimapMarker closest = null;
        int distance = 50; // Same seven-pixel pick radius as TacticalMapGesture.
        for (var m : data.markers()) {
            if (m.kind() != MinimapMarker.CAMP && m.kind() != MinimapMarker.BOSS) continue;
            var p = view.project(area.projection(), m.x(), m.z());
            if (p == null) continue;
            var pos = camps.containsKey(m) ? camps.get(m).pixel() : layout.pixel(p);
            int dx = pos.x()-x, dy = pos.y()-y;
            int squared = dx*dx + dy*dy;
            if (squared < distance) {
                distance = squared;
                closest = m;
            }
        }
        if (closest == null) return null;
        var known = intel.site(closest.x(), closest.z(), now);
        if (known == null || !known.camp().alive() && known.camp().spawnAt() <= intel.time(now)) return text("unknown");
        String state = known.camp().alive() ? text("alive") : Math.ceilDiv(known.camp().spawnAt() - intel.time(now), 20) + "s";
        return known.tick() == intel.frame().tick() ? state : text("last", state, Math.ceilDiv(intel.time(now)-known.tick(), 20));
    }

    private static String name(String role) {
        var type = CharacterType.byId(role);
        return type == null ? "?" : Component.translatable(type.nameKey()).getString();
    }
}
