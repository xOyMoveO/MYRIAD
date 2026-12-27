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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** The only inputs are the server's map, team and personal HUD snapshots. */
public final class MapDetails {
    private static final int GOLD = 0xFFFFDC7C, DIM = 0xFFBBC9D0;
    private MapDetails() {}

    static void fog(GuiGraphicsExtractor gui, MinimapViewport v, MapKnowledge intel) {
        int size = MapIntelPayload.SIZE;
        for (int y = 0; y < size; y++) {
            int row = intel == null ? 0 : intel.row(y);
            for (int x = 0; x < size;) {
                if ((row & 1 << x) != 0) {
                    if (!Option.MAP_LOW.on()) {
                        int a = v.left()+v.width()*x/size, b = v.left()+v.width()*(x+1)/size;
                        int c = v.top()+v.height()*y/size, d = v.top()+v.height()*(y+1)/size;
                        // Feather strictly inside a granted cell. Unknown cells never become transparent.
                        if (x > 0 && (row & 1 << (x-1)) == 0) gui.fill(a,c,a+1,d,0x50030D1E);
                        if (x < size-1 && (row & 1 << (x+1)) == 0) gui.fill(b-1,c,b,d,0x50030D1E);
                        if (y > 0 && (intel.row(y-1) & 1 << x) == 0) gui.fill(a,c,b,c+1,0x50030D1E);
                        if (y < size-1 && (intel.row(y+1) & 1 << x) == 0) gui.fill(a,d-1,b,d,0x50030D1E);
                    }
                    x++;
                    continue;
                }
                int start = x++;
                while (x < size && (row & 1 << x) == 0) x++;
                gui.fill(v.left() + v.width()*start/size, v.top() + v.height()*y/size,
                        v.left() + v.width()*x/size, v.top() + v.height()*(y+1)/size, 0xAC030D1E);
            }
        }
    }

    static void layers(GuiGraphicsExtractor g, Font font, MinimapSnapshotPayload data, MinimapOverlay.Area area,
            MapLayout layout, MapKnowledge intel) {
        var view = area.view();
        long now = Minecraft.getInstance().level.getGameTime();
        if (Option.MAP_TIMERS.on()) for (var m : data.markers()) {
            if (m.kind() != MinimapMarker.CAMP && m.kind() != MinimapMarker.BOSS) continue;
            var p = view.project(area.projection(), m.x(), m.z());
            if (p == null) continue;
            var pos = layout.pixel(p);
            var site = intel == null ? null : intel.site(m.x(), m.z(), now);
            boolean live = site != null && site.tick() == intel.frame().tick();
            long left = site == null ? 0 : site.camp().spawnAt() - intel.time(now);
            String text = site == null || !site.camp().alive() && left <= 0 ? "?"
                    : site.camp().alive() ? live ? "•" : "◦" : Math.ceilDiv(left, 20) + "s";
            int width = font.width(text);
            int x = pos.x() + width + 7 > view.right() ? pos.x() - width - 6 : pos.x() + 6;
            badge(g, font, text, x, pos.y() - 4, live ? GOLD : DIM);
        }
        if (intel != null) {
            for (var b : intel.frame().buildings()) {
                var p = view.project(area.projection(), b.x(), b.z());
                if (p == null) continue;
                var pos = layout.pixel(p);
                int x = pos.x(), y = pos.y();
                if (b.percent() == 0) { badge(g, font, "×", x - 3, y - 4, DIM); continue; }
                int color = b.attacked() ? 0xFFFF8255 : b.vulnerable() ? GOLD : 0xFF89D4BD;
                g.fill(x - 7, y + 5, x + 7, y + 9, 0xE0081520);
                g.fill(x - 6, y + 6, x - 6 + Math.ceilDiv(12*b.percent(), 100), y + 8, color);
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
        var pins = layout.pins(area.projection(), data.markers(), intel == null ? null : intel.frame());
        for (var pin : pins) {
            var p = layout.pixel(pin.anchor());
            if (!p.equals(pin.pixel())) MinimapOverlay.drawLine(g, p.x(), p.y(), pin.pixel().x(), pin.pixel().y(), 1, 0xBFD5DFE4);
        }
        for (var pin : pins.reversed()) {
            int x = pin.pixel().x(), y = pin.pixel().y();
            var m = pin.ally();
            var member = member(pin);
            boolean self = m != null && m.playerId().equals(Minecraft.getInstance().player.getUUID());
            if (m != null && m.kind() == MapSystem.RESPAWNING) {
                long ticks = self ? ClientDataHolder.buffTicks("hero_respawn")
                        : member == null ? -1 : member.respawnTick() - TeamHudOverlay.mapTime();
                badge(g, font, ticks > 0 ? Long.toString(Math.ceilDiv(ticks, 20)) : "?", x - 3, y - 4, DIM);
                continue;
            }
            String role = m == null ? pin.enemy().role() : self ? ClientDataHolder.characterId()
                    : member == null ? "" : member.characterId();
            int side = m == null ? 3 - intel.frame().faction() : m.factionId();
            int color = self ? GOLD : MapPalette.side(side);
            int r = Math.round((self ? 6 : 5) * Option.MAP_PORTRAITS.value() / 100f);
            g.fill(x-r-1, y-r-1, x+r+1, y+r+1, 0xFF071421);
            if (m == null) {
                g.fill(x-r+2, y-r, x+r-2, y+r, color);
                g.fill(x-r, y-r+2, x+r, y+r-2, color);
            } else {
                for (int i=-r; i<=r; i++) {
                    int span=(int)Math.round(Math.sqrt(r*r-i*i));
                    g.fill(x-span, y+i, x+span+1, y+i+1, color);
                }
            }
            if (!CharacterPortrait.draw(g, CharacterType.byId(role), x-r+1, y-r+1, 2*r-2, 1))
                g.centeredText(font, "?", x, y-4, DIM);
            if (m == null) {
                for (int d : new int[]{-1, 1}) g.fill(x+d*6-1, y-2, x+d*6+1, y+2, color);
                continue;
            }
            if (member != null && member.maxHealth() > 0 && member.health() > 0) {
                double ratio = member.health() / member.maxHealth();
                if (Option.MAP_HEALTH.on()) for (int i = 0; i < 24 * ratio; i++) {
                    double theta = Math.PI * i / 12;
                    int px = x + (int) Math.round((r+1)*Math.sin(theta)), py = y - (int) Math.round((r+1)*Math.cos(theta));
                    g.fill(px-1, py-1, px+1, py+1, ratio < .25 ? 0xFFFFAD54 : 0xFF80EBC2);
                }
                if (Option.MAP_ULT.on() && member.ultState() != UltState.LOCKED)
                    g.fill(x+4, y-7, x+7, y-4, member.ultState() == UltState.READY ? GOLD : DIM);
            }
            MinimapOverlay.renderHeading(g, area.projection(), m, x, y, r*2, view.width(), view.height(), color, layout.angle());
        }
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
        if (Option.MAP_TIMERS.on()) for (var m : data.markers()) {
            if (m.kind() != MinimapMarker.CAMP && m.kind() != MinimapMarker.BOSS) continue;
            var p = view.project(area.projection(), m.x(), m.z());
            if (p == null || Math.abs(p.x(view)-x) > 6 || Math.abs(p.y(view)-y) > 6) continue;
            var known = intel.site(m.x(), m.z(), now);
            if (known == null || !known.camp().alive() && known.camp().spawnAt() <= intel.time(now)) return text("unknown");
            String state = known.camp().alive() ? text("alive") : Math.ceilDiv(known.camp().spawnAt() - intel.time(now), 20) + "s";
            return known.tick() == intel.frame().tick() ? state : text("last", state, Math.ceilDiv(intel.time(now)-known.tick(), 20));
        }
        return null;
    }

    private static String name(String role) {
        var type = CharacterType.byId(role);
        return type == null ? "?" : Component.translatable(type.nameKey()).getString();
    }
}
