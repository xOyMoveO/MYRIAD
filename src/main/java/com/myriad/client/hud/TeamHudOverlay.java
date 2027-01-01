package com.myriad.client.hud;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.hud.CombatHudLayout.Bounds;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.render.HealthBarFx;
import com.myriad.client.render.HealthBarMotion;
import com.myriad.client.render.HealthBarSkin;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.LobbyHudPolicy;
import com.myriad.network.payload.EnemyHealthPayload.Resource;
import com.myriad.network.payload.TeamStatusPayload;
import com.myriad.network.payload.TeamStatusPayload.Member;
import com.myriad.network.payload.TeamStatusPayload.UltState;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

/** 左上角队伍信息面板（仅显示同阵营队友的血量、护盾、蓝量/热量与大招状态）。 */
public final class TeamHudOverlay {
    public static final int WIDTH = HudGeometry.TEAM_WIDTH;
    public static final int CARD_HEIGHT = HudGeometry.TEAM_CARD_HEIGHT;
    public static final int CARD_GAP = HudGeometry.TEAM_CARD_GAP;
    private static final int PORTRAIT = 24;
    private static final int ULT_SIZE = 20;
    private static final int BAR_X = 29;
    private static final int BAR_W = 94;
    private static final int ULT_X = 126;

    private static final int BG_ALIVE = 0xEA182429;
    private static final int BG_DEAD = 0xD012181C;
    private static final int BORDER_NORMAL = 0xFF65766E;
    private static final int BORDER_LOW_HP = 0xFFCA6772;
    private static final int BORDER_DEAD = 0xFF4A555B;
    private static final int BORDER_SPECTATE = 0xFFFFD78C;
    private static final int GOLD = 0xFFA99B7C;
    private static final int GOLD_ULT = 0xFFD4B781;
    private static final int TEXT_PRIMARY = 0xFFF6F0DF;
    private static final int TEXT_DIM = 0xFFC2CCCF;
    private static final int TEXT_DEAD = 0xFF96A3AA;
    private static final int RESPAWN_COLOR = 0xFFFFA295;
    private static final int HP_ALLY = 0xFF45DB91;
    private static final int HP_LOW = 0xFFE05865;
    private static final int HP_TRAIL = 0xFFFFEEE0;
    private static final int SHIELD_BASE = 0xFF73DAFF;
    private static final int SHIELD_STRIPE = 0xFFE8FFFF;
    private static final int MANA_COLOR = 0xFF46B8FF;
    private static final int HEAT_COLOR = 0xFFFF902C;
    private static final int OVERHEAT_COLOR = 0xFFFF3948;
    private static final int READY_COLOR = 0xFF84CCAD;
    private static final int AMBER = 0xFFFFD78C;

    private static TeamStatusPayload snapshot;
    private static ClientLevel snapshotLevel;
    private static int receivedTick;
    private static final Map<UUID, HealthBarMotion> MOTIONS = new HashMap<>();

    private TeamHudOverlay() {}

    public static void update(TeamStatusPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc == null ? null : mc.level;
        if (snapshotLevel != level) {
            MOTIONS.clear();
        }
        snapshot = payload;
        snapshotLevel = level;
        receivedTick = mc != null && mc.player != null ? mc.player.tickCount : 0;
        HudGeometry.setTeamCount(payload.members().size());
        long now = Util.getMillis();
        Set<UUID> seen = new HashSet<>();
        for (Member m : payload.members()) {
            seen.add(m.id());
            HealthBarMotion motion = MOTIONS.computeIfAbsent(m.id(), k -> new HealthBarMotion());
            if (!m.online() || m.isDead(payload.serverTick())) {
                motion.clear();
            } else {
                motion.sample(m.health(), m.maxHealth(), m.shield(), now);
            }
        }
        MOTIONS.keySet().retainAll(seen);
    }

    public static void clear() {
        snapshot = null;
        snapshotLevel = null;
        receivedTick = 0;
        HudGeometry.setTeamCount(0);
        MOTIONS.clear();
    }

    public static List<Member> members() {
        Minecraft mc = Minecraft.getInstance();
        if (snapshot == null || mc == null || snapshotLevel != mc.level) return List.of();
        return snapshot.members();
    }

    public static int mapElapsed() {
        var player = Minecraft.getInstance().player;
        return player == null ? Integer.MAX_VALUE : Math.max(0, player.tickCount - receivedTick);
    }

    public static long mapTime() {
        return snapshot == null ? 0 : snapshot.serverTick() + mapElapsed();
    }

    public static int heightFor(int count) {
        return count <= 0 ? 0 : count * CARD_HEIGHT + (count - 1) * CARD_GAP;
    }

    public static int panelHeight() {
        List<Member> live = members();
        return heightFor(live.isEmpty() ? 2 : live.size());
    }

    public static boolean visibleNow() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gui.hud.isHidden() || LobbyHudPolicy.isInLobby()) return false;
        if (!ClientDataHolder.modEnabled() || !ClientDataHolder.inGame()) return false;
        if (!HudLayoutConfig.state(HudLayoutConfig.Element.TEAM).visible()) return false;
        var data = ClientDataHolder.get();
        if (data == null || data.training() || (!data.combatActive() && !data.combatPreparing())) return false;
        return !members().isEmpty();
    }

    public static Bounds activeBounds(int width, int height) {
        if (!visibleNow()) return null;
        var box = HudGeometry.at(HudLayoutConfig.Element.TEAM,
                HudLayoutConfig.state(HudLayoutConfig.Element.TEAM), width, height);
        return new Bounds(box.x(), box.y(), box.w(), box.h());
    }

    public static void render(GuiGraphicsExtractor gui, Font font) {
        if (!visibleNow()) return;
        Minecraft mc = Minecraft.getInstance();
        int elapsed = mc.player == null ? 0 : Math.max(0, mc.player.tickCount - receivedTick);
        drawAtBase(gui, font, members(), snapshot.serverTick() + elapsed, elapsed, true);
    }

    public static void preview(GuiGraphicsExtractor gui, Font font) {
        List<Member> live = members();
        if (!live.isEmpty()) {
            Minecraft mc = Minecraft.getInstance();
            int elapsed = mc != null && mc.player != null ? Math.max(0, mc.player.tickCount - receivedTick) : 0;
            drawAtBase(gui, font, live, snapshot.serverTick() + elapsed, elapsed, true);
            return;
        }
        drawAtBase(gui, font, editorSamples(), 0L, 0, false);
    }

    private static List<Member> editorSamples() {
        return List.of(
                new Member(new UUID(0, 101), "Qinghe", "yunsheng", 10, 1480F, 1750F, 260F,
                        Resource.MANA, 460F, 640F, "g2_yunsheng_ua", UltState.READY, 0, 1600, 0, -1L, true, 0),
                new Member(new UUID(0, 102), "RagingFire", "fenjue", 11, 460F, 2350F, 0F,
                        Resource.HEAT, 82F, 100F, "g1_fenjue_ua", UltState.COOLDOWN, 560, 1400, 0, -1L, true,
                        TeamStatusPayload.CONTROL_STUN));
    }

    private static void drawAtBase(GuiGraphicsExtractor gui, Font font, List<Member> list,
                                   long estimatedServerTick, int elapsedTicks, boolean liveTrails) {
        if (list.isEmpty()) return;
        var base = HudGeometry.base(HudLayoutConfig.Element.TEAM, gui.guiWidth(), gui.guiHeight());
        boolean skin = SkillIcon.hasResource(CombatHudSkin.PATH);
        boolean showNumbers = Option.TEAM_NUMBERS.on();
        long nowMs = Util.getMillis();
        String spectating = RespawnSpectatorView.isActive() ? RespawnSpectatorView.targetName() : "";

        gui.pose().pushMatrix();
        gui.pose().translate(base.x(), base.y());
        int y = 0;
        for (Member member : list) {
            drawCard(gui, font, member, y, estimatedServerTick, elapsedTicks, liveTrails,
                    skin, showNumbers, nowMs, !spectating.isEmpty() && spectating.equals(member.name()));
            y += CARD_HEIGHT + CARD_GAP;
        }
        gui.pose().popMatrix();
    }

    private static void drawCard(GuiGraphicsExtractor gui, Font font, Member m, int y,
                                 long serverTick, int elapsedTicks, boolean liveTrails,
                                 boolean skin, boolean showNumbers, long nowMs, boolean spectated) {
        boolean offline = !m.online();
        boolean dead = !offline && m.isDead(serverTick);
        boolean inactive = offline || dead;
        boolean lowHp = !inactive && m.maxHealth() > 0 && (m.health() / m.maxHealth()) < 0.25F;

        boolean barSkin = HealthBarSkin.available();
        if (skin) {
            CombatHudSkin.Slice cardSlice = spectated ? CombatHudSkin.TEAM_SPECTATE
                    : lowHp ? CombatHudSkin.TEAM_LOW_HP
                    : inactive ? CombatHudSkin.TEAM_DEAD : CombatHudSkin.TEAM_PANEL;
            cardSlice.teamFrame(gui, 0, y, WIDTH, CARD_HEIGHT);
        } else {
            gui.fill(0, y, WIDTH, y + CARD_HEIGHT, inactive ? BG_DEAD : BG_ALIVE);
            int frameColor = spectated ? BORDER_SPECTATE
                    : lowHp ? BORDER_LOW_HP
                    : inactive ? BORDER_DEAD : BORDER_NORMAL;
            border(gui, 0, y, WIDTH, CARD_HEIGHT, frameColor);
        }

        // 1. Portrait (24x24) at (2, y + 2)
        int px = 2;
        int py = y + 2;
        gui.fill(px, py, px + PORTRAIT, py + PORTRAIT, 0xE3152026);
        CharacterType role = CharacterType.byId(m.characterId());
        if (!CharacterPortrait.draw(gui, role, px + 1, py + 1, PORTRAIT - 2, inactive ? 0.45F : 1.0F)) {
            String fallback = role == null ? "—"
                    : firstGlyph(Component.translatable("character.myriad." + role.getId()).getString());
            centered(gui, font, fallback, px, py + 8, PORTRAIT, inactive ? TEXT_DEAD : TEXT_PRIMARY);
        }
        if (skin && !inactive) CombatHudSkin.PORTRAIT.frame9(gui, px, py, PORTRAIT, PORTRAIT);
        else border(gui, px, py, PORTRAIT, PORTRAIT, inactive ? 0xFF566066 : GOLD);

        if (dead) {
            gui.fill(px + 1, py + 1, px + PORTRAIT - 1, py + PORTRAIT - 1, 0xA80C1116);
            long secs = m.respawnSeconds(serverTick);
            if (secs > 0) {
                centered(gui, font, secs + "s", px, py + 8, PORTRAIT, RESPAWN_COLOR);
            }
        } else if (offline) {
            gui.fill(px + 1, py + 1, px + PORTRAIT - 1, py + PORTRAIT - 1, 0xB80C1116);
            String off = Component.translatable("hud.myriad.team.offline").getString();
            centered(gui, font, fitText(font, off, PORTRAIT - 2), px, py + 8, PORTRAIT, TEXT_DEAD);
        } else if (m.controlFlags() != 0) {
            gui.fill(px, py, px + 8, py + 8, 0xE63A2839);
            if (skin) CombatHudSkin.CONTROL.draw(gui, px, py, 8, 8);
            else gui.fill(px + 2, py + 2, px + 6, py + 6, AMBER);
        }

        // 2. Middle: Player Name + Level, HP + Shield + Trail, Mana/Heat
        String lvText = m.level() > 0 ? "Lv." + m.level() : "";
        int lvWidth = lvText.isEmpty() ? 0 : font.width(lvText);
        int nameBudget = BAR_W - (lvWidth > 0 ? lvWidth + 3 : 0);
        var controller = com.myriad.client.gui.lobby.SeatMarks.controller(m.id());
        boolean automated = controller != null;
        String nameText=fitText(font,automated?com.myriad.client.gui.lobby.SeatMarks.display(m.name()):m.name(),
                Math.max(8,nameBudget-(automated?12:0)));
        if (automated) controller.draw(gui,BAR_X+font.width(nameText)+2,y+2);
        gui.text(font, nameText, BAR_X, y + 2, inactive ? TEXT_DEAD : TEXT_PRIMARY);
        if (!lvText.isEmpty()) {
            gui.text(font, lvText, BAR_X + BAR_W - lvWidth, y + 2, dead ? RESPAWN_COLOR : TEXT_DIM);
        }

        // HP bar: y + 13 .. y + 20 (7px tall: 1px metallic bezel + 5px fill)
        int hpY = y + 13;
        int hpH = 7;
        if (barSkin) {
            HealthBarSkin.drawFrame(gui, HealthBarSkin.Frame.TEAM_HP, BAR_X, hpY, BAR_W, hpH, inactive);
        } else {
            gui.fill(BAR_X, hpY, BAR_X + BAR_W, hpY + hpH, 0xFF0E171E);
            border(gui, BAR_X, hpY, BAR_W, hpH, 0x66A99B7C);
        }
        int innerX = BAR_X + 1;
        int innerY = hpY + 1;
        int innerW = BAR_W - 2;
        int innerH = hpH - 2;
        if (!inactive && m.maxHealth() > 0) {
            float cap = m.capacity();
            int hpW = m.health() > 0 ? Math.clamp(Math.round(innerW * (m.health() / cap)), 1, innerW) : 0;
            int shieldW = m.shield() > 0 ? Math.clamp(Math.round(innerW * (m.shield() / cap)), 1, innerW) : 0;
            if (shieldW > 0 && hpW == innerW) hpW = innerW - 1;
            HealthBarMotion motion = liveTrails ? MOTIONS.get(m.id()) : null;
            boolean trailOn = Option.TRAIL.on();
            int hpEnd = innerX + hpW;
            if (motion != null && trailOn) {
                float trailHp = motion.trailValue(m.health(), nowMs);
                int trailW = Math.min(innerW, Math.round(innerW * (trailHp / cap)));
                if (trailW > hpW) {
                    HealthBarFx.drawDamageTrail(gui, innerX, innerY, innerH, hpEnd, innerX + trailW,
                            motion.flashAlpha(nowMs), false);
                }
            }
            if (hpW > 0) {
                if (barSkin) {
                    HealthBarSkin.drawFill(gui, lowHp ? HealthBarSkin.Fill.LOW_HP : HealthBarSkin.Fill.ALLY,
                            innerX, innerY, hpW, innerH, false);
                } else {
                    gui.fill(innerX, innerY, hpEnd, innerY + innerH, lowHp ? HP_LOW : HP_ALLY);
                    gui.fill(innerX, innerY, hpEnd, innerY + 1, 0x44FFFFFF);
                }
            }
            if (motion != null && trailOn) {
                float healAlpha = motion.healAlpha(nowMs);
                if (healAlpha > 0.0F && motion.healedFrom() < m.health()) {
                    int healX = innerX + Math.round(innerW * (motion.healedFrom() / cap));
                    HealthBarFx.drawHealPulse(gui, innerX, innerY, innerH, healX, hpEnd, healAlpha, false);
                }
            }
            if (shieldW > 0) {
                int shStart = hpEnd;
                int shEnd = Math.min(innerX + innerW, shStart + shieldW);
                if (shEnd > shStart) {
                    if (barSkin) {
                        HealthBarSkin.drawShield(gui, HealthBarSkin.Shield.CYAN,
                                shStart, innerY, shEnd - shStart, innerH, false);
                        gui.fill(shStart, innerY, shStart + 1, innerY + innerH, 0xDDE8FFFF);
                    } else {
                        gui.fill(shStart, innerY, shEnd, innerY + innerH, SHIELD_BASE);
                        for (int row = 0; row < innerH; row++) {
                            for (int col = shStart + Math.floorMod(innerH - row, 5); col < shEnd; col += 5) {
                                gui.fill(col, innerY + row, Math.min(shEnd, col + 2), innerY + row + 1, SHIELD_STRIPE);
                            }
                        }
                    }
                }
            } else if (motion != null && trailOn) {
                float shRem = motion.shieldBreakRemaining(nowMs);
                if (shRem > 0.0F) {
                    HealthBarFx.drawShieldBreak(gui, innerY, innerH, hpEnd, innerX + innerW,
                            innerW * (motion.brokenShield() / cap), shRem);
                }
            }
            if (showNumbers) {
                String num = compactNumber(m.health()) + (m.shield() > 0 ? "+" + compactNumber(m.shield()) : "");
                gui.pose().pushMatrix();
                gui.pose().translate(BAR_X + BAR_W - 2, hpY + 1);
                gui.pose().scale(0.65F);
                gui.text(font, num, -font.width(num), 0, 0xFFFFFFFF);
                gui.pose().popMatrix();
            }
        }

        // Resource bar: y + 22 .. y + 26 (4px tall, bottom-aligned with portrait)
        if (m.resource() != Resource.NONE && m.resourceMax() > 0) {
            int resY = y + 22;
            if (barSkin) HealthBarSkin.drawFrame(gui, HealthBarSkin.Frame.SLIM_RES, BAR_X, resY, BAR_W, 4, inactive);
            else gui.fill(BAR_X, resY, BAR_X + BAR_W, resY + 4, 0xFF0E161D);
            if (!inactive && m.resourceValue() > 0) {
                float frac = Math.clamp(m.resourceValue() / m.resourceMax(), 0F, 1F);
                int fillW = Math.clamp(Math.round((BAR_W - 2) * frac), 1, BAR_W - 2);
                if (barSkin) {
                    HealthBarSkin.Fill resFill = switch (m.resource()) {
                        case HEAT -> HealthBarSkin.Fill.HEAT;
                        case OVERHEAT -> HealthBarSkin.Fill.OVERHEAT;
                        default -> HealthBarSkin.Fill.MANA;
                    };
                    HealthBarSkin.drawFill(gui, resFill, BAR_X + 1, resY + 1, fillW, 2, false);
                } else {
                    int color = switch (m.resource()) {
                        case HEAT -> HEAT_COLOR;
                        case OVERHEAT -> OVERHEAT_COLOR;
                        default -> MANA_COLOR;
                    };
                    gui.fill(BAR_X + 1, resY + 1, BAR_X + 1 + fillW, resY + 3, color);
                }
            }
        }

        // 3. Ultimate slot (20x20) at (126, y + 4)
        drawUltimate(gui, font, m, ULT_X, y + 4, elapsedTicks, inactive, skin);
    }

    private static void drawUltimate(GuiGraphicsExtractor gui, Font font, Member m,
                                     int x, int y, int elapsedTicks, boolean inactive, boolean skin) {
        gui.fill(x, y, x + ULT_SIZE, y + ULT_SIZE, 0xFF152228);
        Skill ultSkill = m.ultimateSkillId().isEmpty() ? null : FirstGroupSkills.byId(m.ultimateSkillId());
        if (ultSkill != null) {
            SkillIcon.drawArtwork(gui, font, x + 1, y + 1, ULT_SIZE - 2, ultSkill);
        }
        if (skin) CombatHudSkin.ULTIMATE.frame9(gui, x, y, ULT_SIZE, ULT_SIZE);
        else border(gui, x, y, ULT_SIZE, ULT_SIZE, GOLD_ULT);

        UltState state = m.ultState();
        int cdTicks = state == UltState.COOLDOWN ? Math.max(0, m.ultCooldownTicks() - elapsedTicks) : 0;
        int activeTicks = state == UltState.ACTIVE ? Math.max(0, m.ultActiveTicks() - elapsedTicks) : 0;
        if (state == UltState.COOLDOWN && cdTicks <= 0) {
            state = UltState.READY;
        }

        switch (state) {
            case LOCKED -> {
                gui.fill(x + 1, y + 1, x + ULT_SIZE - 1, y + ULT_SIZE - 1, 0xB010171C);
                if (skin) CombatHudSkin.LOCK.draw(gui, x + 5, y + 5, 10, 10);
                else {
                    border(gui, x + 7, y + 4, 6, 5, TEXT_DIM);
                    gui.fill(x + 6, y + 9, x + 14, y + 15, TEXT_DIM);
                }
            }
            case READY -> {
                if (!inactive) {
                    if (skin) CombatHudSkin.READY.frame9(gui, x + 1, y + 1, ULT_SIZE - 2, ULT_SIZE - 2);
                    else border(gui, x + 1, y + 1, ULT_SIZE - 2, ULT_SIZE - 2, READY_COLOR);
                    // Bright emerald corner dot for instant peripheral readability
                    gui.fill(x + ULT_SIZE - 4, y - 1, x + ULT_SIZE + 1, y + 4, 0xFF0D161C);
                    gui.fill(x + ULT_SIZE - 3, y, x + ULT_SIZE, y + 3, READY_COLOR);
                }
            }
            case NO_MANA -> {
                gui.fill(x + 1, y + 1, x + ULT_SIZE - 1, y + ULT_SIZE - 1, 0xAA0A2334);
                if (skin) CombatHudSkin.NO_MANA.draw(gui, x + 6, y + 6, 8, 8);
                else centered(gui, font, "蓝", x, y + 6, ULT_SIZE, 0xFFB8EBFA);
            }
            case ACTIVE -> {
                border(gui, x, y, ULT_SIZE, ULT_SIZE, AMBER);
                if (activeTicks > 0) {
                    gui.fill(x + 1, y + 1, x + ULT_SIZE - 1, y + ULT_SIZE - 1, 0x70261C12);
                    drawCenteredCompact(gui, font, CombatHudSkillRules.cooldownText(activeTicks), x, y, AMBER);
                }
            }
            case COOLDOWN -> {
                gui.fill(x + 1, y + 1, x + ULT_SIZE - 1, y + ULT_SIZE - 1, 0x900A141C);
                int total = Math.max(cdTicks, m.ultCooldownTotal());
                if (total > 0) {
                    int fillH = Math.clamp(Math.round((ULT_SIZE - 2) * (cdTicks / (float) total)), 1, ULT_SIZE - 2);
                    gui.fill(x + 1, y + ULT_SIZE - 1 - fillH, x + ULT_SIZE - 1, y + ULT_SIZE - 1, 0x700A141C);
                }
                drawCenteredCompact(gui, font, CombatHudSkillRules.cooldownText(cdTicks), x, y, AMBER);
            }
        }
        if (inactive && state != UltState.COOLDOWN) {
            gui.fill(x + 1, y + 1, x + ULT_SIZE - 1, y + ULT_SIZE - 1, 0x8010171C);
        }
    }

    private static void drawCenteredCompact(GuiGraphicsExtractor gui, Font font, String text,
                                            int x, int y, int color) {
        int tw = font.width(text);
        if (tw <= ULT_SIZE - 2) {
            centered(gui, font, text, x, y + 6, ULT_SIZE, color);
            return;
        }
        float scale = (ULT_SIZE - 2) / (float) tw;
        gui.pose().pushMatrix();
        gui.pose().translate(x + ULT_SIZE * 0.5F, y + (ULT_SIZE - font.lineHeight * scale) * 0.5F);
        gui.pose().scale(scale);
        gui.text(font, text, -tw / 2, 0, color);
        gui.pose().popMatrix();
    }

    private static String compactNumber(float value) {
        int n = Math.max(0, Math.round(value));
        if (n >= 1000) {
            int tenths = Math.round(n / 100F);
            return (tenths / 10) + "." + (tenths % 10) + "k";
        }
        return Integer.toString(n);
    }

    private static String firstGlyph(String text) {
        return text == null || text.isEmpty() ? "?" : text.substring(0, 1);
    }

    private static void border(GuiGraphicsExtractor gui, int x, int y, int w, int h, int color) {
        gui.fill(x, y, x + w, y + 1, color);
        gui.fill(x, y + h - 1, x + w, y + h, color);
        gui.fill(x, y + 1, x + 1, y + h - 1, color);
        gui.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    private static void centered(GuiGraphicsExtractor gui, Font font, String text, int x, int y,
                                 int width, int color) {
        gui.text(font, text, x + (width - font.width(text)) / 2, y, color);
    }

    private static String fitText(Font font, String text, int width) {
        if (text == null || text.isEmpty()) return "";
        if (font.width(text) <= width) return text;
        int ellipsis = font.width("…");
        if (width <= ellipsis) return "";
        return font.plainSubstrByWidth(text, width - ellipsis) + "…";
    }
}
