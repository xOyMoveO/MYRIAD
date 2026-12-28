package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.lobby.AiLobbyConfig;
import com.myriad.network.payload.AiLobbySnapshotPayload;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Floating UI for Cherry Front 3v3 AI-fill matches:
 * - Singleplayer (not published to LAN): 1-click default start + expandable per-seat role pin / difficulty / assist.
 * - Dedicated/Multiplayer: 15s voluntary AI-fill invite with full pre-join disclosure, side switching, and alerts.
 */
public final class AiLobbyScreen extends Screen {
    private static final int ASSIST_HIGHLIGHT = 0xFFF2B649;
    private static final int ALERT_BANNER = 0xFFE6674F;

    private final Screen parent;
    private final long openedAtMs = MenuMotion.nowMs();
    private AiLobbyConfig draftConfig = AiLobbyConfig.defaults();
    private AiLobbyConfig.TeamSplitMode draftSplitMode = AiLobbyConfig.TeamSplitMode.MANUAL_SIDES;
    private boolean expandedSolo;
    private boolean initializedFromServer;
    private int left, top, panelWidth, panelHeight;

    public AiLobbyScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
        LobbyClient.sendAiAction("refresh", 0L, "", "");
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("lobby.myriad.ai." + key, args);
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() {
        Minecraft.getInstance().setScreenAndShow(parent);
    }

    public void update() {
        syncDraftFromSnapshot();
        rebuildWidgets();
    }

    private void syncDraftFromSnapshot() {
        AiLobbySnapshotPayload snap = LobbyClient.aiSnapshot();
        if (snap == null) return;
        if (!initializedFromServer || snap.inviteActive()) {
            AiLobbyConfig parsed = AiLobbyConfig.parseStrict(snap.configJson());
            if (parsed != null) draftConfig = parsed;
            draftSplitMode = AiLobbyConfig.TeamSplitMode.byId(snap.splitMode());
            initializedFromServer = true;
        }
    }

    @Override protected void init() {
        syncDraftFromSnapshot();
        AiLobbySnapshotPayload snap = LobbyClient.aiSnapshot();
        boolean solo = snap != null && snap.soloMode();
        boolean inviteActive = snap != null && snap.inviteActive();

        panelWidth = Math.min(460, Math.max(260, width - 28));
        panelHeight = Math.min(expandedSolo && solo ? 290 : 254, Math.max(180, height - 22));
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;

        int x = left + 12;
        int w = panelWidth - 24;
        int footerY = top + panelHeight - 25;

        if (solo) {
            buildSoloWidgets(snap, x, top + 34, w);
        } else if (inviteActive) {
            buildActiveInviteWidgets(snap, x, top + 34, w);
        } else {
            buildCreateInviteWidgets(snap, x, top + 34, w);
        }

        addRenderableWidget(LobbyTheme.button(left + panelWidth - 90, footerY, 78, 18,
                Component.translatable("gui.back"), b -> onClose()));
    }

    private void buildSoloWidgets(AiLobbySnapshotPayload snap, int x, int y, int w) {
        boolean avail = snap != null && snap.aiAvailable();
        int halfW = (w - 6) / 2;

        // Row 1: Unified difficulty + Expand custom toggle
        addRenderableWidget(LobbyTheme.button(x, y, halfW, 20,
                label("difficulty_btn", diffLabel(draftConfig.globalDifficulty())), b -> {
                    draftConfig.setGlobalDifficulty(nextDifficulty(draftConfig.globalDifficulty()));
                    pushSoloConfig();
                }));
        addRenderableWidget(LobbyTheme.button(x + halfW + 6, y, halfW, 20,
                label(expandedSolo ? "collapse_custom" : "expand_custom"), b -> {
                    expandedSolo = !expandedSolo;
                    rebuildWidgets();
                }));

        // Row 2: Unified stat assist ("综合强弱") + Reset all auto
        int y2 = y + 24;
        int thirdW = (w - 12) / 3;
        addRenderableWidget(LobbyTheme.button(x, y2, thirdW, 18,
                label("assist_minus"), b -> {
                    adjustUnifiedAssist(-AiStatAssist.STEP_PERCENT);
                    pushSoloConfig();
                }));
        addRenderableWidget(LobbyTheme.button(x + thirdW + 6, y2, thirdW, 18,
                label("assist_plus"), b -> {
                    adjustUnifiedAssist(AiStatAssist.STEP_PERCENT);
                    pushSoloConfig();
                }));
        addRenderableWidget(LobbyTheme.button(x + (thirdW + 6) * 2, y2, thirdW, 18,
                label("reset_auto"), b -> {
                    draftConfig.resetAllAuto();
                    LobbyClient.sendAiAction("solo_reset_auto", 0L, "", "");
                    rebuildWidgets();
                }));

        if (expandedSolo) {
            // Individual stat assist row (Dmg / Dur / Eco)
            int y3 = y2 + 22;
            assistChoices(x, y3, thirdW, this::pushSoloConfig);

            // 5 AI slots (slots 1..5): Pin role + per-slot difficulty
            int slotY = y3 + 22;
            for (int slot = 1; slot < AiLobbyConfig.TOTAL_SLOTS; slot++) {
                final int idx = slot;
                String sideTag = AiLobbyConfig.isAlpha(idx) ? label("ally_short").getString() : label("enemy_short").getString();
                String pin = draftConfig.slotPinnedRole(idx);
                String pinText = pin.isEmpty() ? label("auto_role").getString() : shortHeroName(pin);
                AiDifficulty eff = draftConfig.effectiveDifficulty(idx);
                boolean overridden = draftConfig.slotDifficulty(idx) != null;

                int pinW = (w - 6) * 58 / 100;
                int diffW = w - 6 - pinW;
                var roles = availableRoles(idx);
                addRenderableWidget(Dropdown.button(x, slotY, pinW, 18,
                        Component.literal(sideTag + " #" + idx + " · " + pinText), roles.size(), roles.indexOf(pin),
                        i -> i == 0 ? label("auto_role") : Component.translatable(CharacterType.byId(roles.get(i)).nameKey()),
                        i -> { draftConfig.setSlotPinnedRole(idx, roles.get(i)); pushSoloConfig(); }));
                var tiers = AiDifficulty.values();
                addRenderableWidget(Dropdown.button(x + pinW + 6, slotY, diffW, 18,
                        Component.literal((overridden ? "*" : "") + diffLabel(eff).getString()),
                        tiers.length + 1, overridden ? eff.ordinal() + 1 : 0,
                        i -> i == 0 ? label("inherit", diffLabel(draftConfig.globalDifficulty())) : diffLabel(tiers[i - 1]),
                        i -> { draftConfig.setSlotDifficulty(idx, i == 0 ? null : tiers[i - 1]); pushSoloConfig(); }));
                slotY += 20;
            }
        }

        // Primary 1-click start button in footer left
        Button start = addRenderableWidget(LobbyTheme.primaryButton(x, top + panelHeight - 26, Math.min(180, w - 92), 20,
                label("solo_start"), b -> SkillKeyGuide.before(this,
                        () -> LobbyClient.sendAiAction("solo_start", 0L, "", draftConfig.toJsonString()))));
        start.active = avail;
    }

    private void buildCreateInviteWidgets(AiLobbySnapshotPayload snap, int x, int y, int w) {
        boolean avail = snap != null && snap.aiAvailable();
        int halfW = (w - 6) / 2;
        addRenderableWidget(LobbyTheme.button(x, y, halfW, 20,
                label("split_mode_btn", label("split." + draftSplitMode.id)), b -> {
                    draftSplitMode = draftSplitMode == AiLobbyConfig.TeamSplitMode.MANUAL_SIDES
                            ? AiLobbyConfig.TeamSplitMode.RANDOM_BALANCED
                            : AiLobbyConfig.TeamSplitMode.MANUAL_SIDES;
                    rebuildWidgets();
                }));
        addRenderableWidget(LobbyTheme.button(x + halfW + 6, y, halfW, 20,
                label("difficulty_btn", diffLabel(draftConfig.globalDifficulty())), b -> {
                    draftConfig.setGlobalDifficulty(nextDifficulty(draftConfig.globalDifficulty()));
                    rebuildWidgets();
                }));

        int y2 = y + 24;
        int thirdW = (w - 12) / 3;
        assistChoices(x, y2, thirdW, this::rebuildWidgets);

        Button create = addRenderableWidget(LobbyTheme.primaryButton(x, top + panelHeight - 26, Math.min(200, w - 92), 20,
                label("invite_create"), b -> {
                    // Multiplayer strictly disallows pinned roles.
                    AiLobbyConfig clean = draftConfig.copy();
                    for (int i = 0; i < AiLobbyConfig.TOTAL_SLOTS; i++) clean.setSlotPinnedRole(i, "");
                    SkillKeyGuide.before(this, () -> LobbyClient.sendAiAction("invite_create", 0L, draftSplitMode.id, clean.toJsonString()));
                }));
        create.active = avail;
    }

    private void buildActiveInviteWidgets(AiLobbySnapshotPayload snap, int x, int y, int w) {
        int footerY = top + panelHeight - 26;
        int btnX = x;
        if (snap.inInvite()) {
            if (!"random".equals(snap.splitMode())) {
                Button sw = addRenderableWidget(LobbyTheme.button(btnX, footerY, 100, 20,
                        snap.switchCooldownSeconds() > 0
                                ? label("switch_cd", snap.switchCooldownSeconds())
                                : label("switch_side"),
                        b -> LobbyClient.sendAiAction("invite_switch", snap.inviteToken(), "", "")));
                sw.active = !snap.switchLocked();
                btnX += 106;
            }
            addRenderableWidget(LobbyTheme.button(btnX, footerY, 100, 20,
                    label(snap.isHost() ? "cancel_invite" : "withdraw_invite"),
                    b -> LobbyClient.sendAiAction("invite_leave", snap.inviteToken(), "", "")));
        } else if (snap.queueFullRedirect()) {
            addRenderableWidget(LobbyTheme.primaryButton(btnX, footerY, 170, 20,
                    label("goto_pure_queue"), b -> SkillKeyGuide.before(this, () -> {
                        LobbyClient.send("join", "");
                        onClose();
                    })));
        } else {
            Button join = addRenderableWidget(LobbyTheme.primaryButton(btnX, footerY, 140, 20,
                    label("join_invite"),
                    b -> SkillKeyGuide.before(this, () -> LobbyClient.sendAiAction("invite_join", snap.inviteToken(), "", ""))));
            join.active = snap.canJoinInvite();
        }
    }

    private void pushSoloConfig() {
        LobbyClient.sendAiAction("solo_update", 0L, "", draftConfig.toJsonString());
        rebuildWidgets();
    }

    private void adjustUnifiedAssist(int delta) {
        AiStatAssist cur = draftConfig.globalAssist();
        int next = Math.clamp(cur.damagePercent() + delta, AiStatAssist.MIN_PERCENT, AiStatAssist.MAX_PERCENT);
        next = (next / AiStatAssist.STEP_PERCENT) * AiStatAssist.STEP_PERCENT;
        draftConfig.setGlobalAssist(AiStatAssist.uniform(next));
    }

    private void assistChoices(int x, int y, int width, Runnable changed) {
        var cur = draftConfig.globalAssist();
        int[] values = {cur.damagePercent(), cur.tankinessPercent(), cur.incomePercent()};
        String[] keys = {"assist_dmg", "assist_dur", "assist_eco"};
        int min = AiStatAssist.MIN_PERCENT, step = AiStatAssist.STEP_PERCENT;
        int count = (AiStatAssist.MAX_PERCENT - min) / step + 1;
        for (int axis = 0; axis < values.length; axis++) {
            int a = axis;
            addRenderableWidget(Dropdown.button(x + axis * (width + 6), y, width, 18,
                    label(keys[a], values[a]), count, (values[a] - min) / step, i -> label(keys[a], min + step * i),
                    i -> {
                        values[a] = min + step * i;
                        draftConfig.setGlobalAssist(new AiStatAssist(values[0], values[1], values[2]));
                        changed.run();
                    }));
        }
    }

    private List<String> availableRoles(int slot) {
        Set<String> usedByOthers = new HashSet<>();
        for (int i = 1; i < AiLobbyConfig.TOTAL_SLOTS; i++) {
            if (i == slot) continue;
            String role = draftConfig.slotPinnedRole(i);
            if (!role.isEmpty()) usedByOthers.add(role);
        }
        List<String> options = new ArrayList<>();
        options.add("");
        for (CharacterType hero : AiHeroPool.POOL) {
            if (!usedByOthers.contains(hero.getId())) options.add(hero.getId());
        }
        return options;
    }

    private static AiDifficulty nextDifficulty(AiDifficulty current) {
        return switch (current) {
            case EASY -> AiDifficulty.NORMAL;
            case NORMAL -> AiDifficulty.HARD;
            case HARD -> AiDifficulty.EASY;
        };
    }

    private static Component diffLabel(AiDifficulty diff) {
        return Component.translatable("lobby.myriad.ai.diff." + (diff == null ? "normal" : diff.id()));
    }

    private static String shortHeroName(String id) {
        CharacterType type = CharacterType.byId(id);
        if (type == null) return id;
        String full = Component.translatable(type.nameKey()).getString();
        int sep = full.indexOf('·');
        return sep >= 0 && sep + 1 < full.length() ? full.substring(sep + 1) : full;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        LobbyTheme.beginFloating(g, openedAtMs, width, height);
        LobbyTheme.panel(g, false, left, top, panelWidth, panelHeight);

        AiLobbySnapshotPayload snap = LobbyClient.aiSnapshot();
        boolean solo = snap != null && snap.soloMode();
        Component badge = snap == null ? null
                : snap.inviteActive()
                        ? label("countdown_badge", snap.remainingSeconds())
                        : label(solo ? "badge_solo" : "badge_multi");
        LobbyTheme.header(g, font, left, top, panelWidth, title, badge,
                snap != null && snap.inviteActive() ? LobbyTheme.GOLD : LobbyTheme.JADE);

        int x = left + 14;
        int w = panelWidth - 28;
        int infoY = top + (solo ? (expandedSolo ? 204 : 84) : (snap != null && snap.inviteActive() ? 38 : 84));

        if (snap == null) {
            g.text(font, label("syncing"), x, infoY, LobbyTheme.MUTED);
        } else if (snap.inviteActive()) {
            drawActiveInviteBody(g, snap, x, infoY, w);
        } else {
            drawIdleSummary(g, snap, x, infoY, w);
        }

        LobbyTheme.divider(g, left + 10, top + panelHeight - 31, panelWidth - 20);
        super.extractRenderState(g, mx, my, partial);
        LobbyTheme.endFloating(g);
    }

    private void drawIdleSummary(GuiGraphicsExtractor g, AiLobbySnapshotPayload snap, int x, int y, int w) {
        if (!snap.aiUnavailableReason().isEmpty()) {
            Component msg = "cancel_cooldown".equals(snap.aiUnavailableReason())
                    ? label("reason.cancel_cooldown", snap.cancelCooldownSeconds())
                    : label("reason." + snap.aiUnavailableReason());
            g.text(font, font.plainSubstrByWidth(msg.getString(), w), x, y, LobbyTheme.CRIMSON);
            y += 14;
        }
        if (snap.activeMatchHumans() + snap.activeMatchAis() > 0 && !"WAITING".equals(snap.activeMatchPhase())) {
            Component occ = snap.activeMatchAis() > 0
                    ? label("match_occupied_ai", snap.activeMatchHumans(), snap.activeMatchAis(), snap.activeMatchPhase())
                    : label("match_occupied_human", snap.activeMatchHumans(), snap.activeMatchPhase());
            g.text(font, font.plainSubstrByWidth(occ.getString(), w), x, y, LobbyTheme.GOLD);
            y += 14;
        }
        AiStatAssist a = draftConfig.globalAssist();
        boolean nonDefaultAssist = !a.isDefault();
        Component assistText = nonDefaultAssist
                ? label("assist_summary_custom", a.damagePercent(), a.tankinessPercent(), a.incomePercent())
                : label("assist_summary_off");
        g.text(font, font.plainSubstrByWidth(assistText.getString(), w), x, y,
                nonDefaultAssist ? ASSIST_HIGHLIGHT : LobbyTheme.TEXT);
        y += 14;
        if (!snap.soloMode()) {
            g.text(font, font.plainSubstrByWidth(label("multi_rule_hint").getString(), w), x, y, LobbyTheme.MUTED);
        } else if (!expandedSolo) {
            g.text(font, font.plainSubstrByWidth(label("solo_rule_hint").getString(), w), x, y, LobbyTheme.MUTED);
        }
    }

    private void drawActiveInviteBody(GuiGraphicsExtractor g, AiLobbySnapshotPayload snap, int x, int y, int w) {
        if (snap.opposingHumansAlert()) {
            g.fill(x - 2, y - 2, x + w + 2, y + 13, 0xCC4A1914);
            g.text(font, font.plainSubstrByWidth(label("opposing_alert").getString(), w), x + 2, y + 1, ALERT_BANNER);
            y += 17;
        }
        g.text(font, font.plainSubstrByWidth(
                label("invite_header", snap.hostName(), label("split." + snap.splitMode()), snap.remainingSeconds()).getString(),
                w), x, y, LobbyTheme.GOLD);
        y += 13;
        g.text(font, font.plainSubstrByWidth(label("faction_random_notice").getString(), w), x, y, LobbyTheme.MUTED);
        y += 14;

        // Alpha & Beta side-by-side slot disclosure
        int colW = (w - 8) / 2;
        drawTeamColumn(g, snap, "alpha", label("team_alpha"), x, y, colW);
        drawTeamColumn(g, snap, "beta", label("team_beta"), x + colW + 8, y, colW);
        y += 66;

        // Explicit assist transparency banner
        boolean anyAssist = snap.slots().stream().anyMatch(AiLobbySnapshotPayload.SlotView::hasNonDefaultAssist);
        Component assistNotice = anyAssist ? label("assist_active_warning") : label("assist_summary_off");
        g.text(font, font.plainSubstrByWidth(assistNotice.getString(), w), x, y,
                anyAssist ? ASSIST_HIGHLIGHT : LobbyTheme.JADE);
        y += 13;
        g.text(font, font.plainSubstrByWidth(label("lock_occupy_notice").getString(), w), x, y, LobbyTheme.MUTED);
    }

    private void drawTeamColumn(GuiGraphicsExtractor g, AiLobbySnapshotPayload snap,
            String team, Component title, int x, int y, int w) {
        LobbyTheme.subpanel(g, x, y, w, 60, false);
        g.text(font, title, x + 5, y + 4, "alpha".equals(team) ? 0xFF85C8E1 : 0xFFE18E74);
        int rowY = y + 17;
        for (var slot : snap.slots()) {
            if (!team.equals(slot.team())) continue;
            String line;
            int color;
            if (slot.human()) {
                line = "• " + slot.playerName();
                color = LobbyTheme.TEXT;
            } else {
                String diff = Component.translatable("lobby.myriad.ai.diff." + slot.effectiveDifficulty()).getString();
                if (slot.hasNonDefaultAssist()) {
                    line = "[AI] " + diff + " " + slot.damagePercent() + "/" + slot.durabilityPercent() + "/" + slot.economyPercent();
                    color = ASSIST_HIGHLIGHT;
                } else {
                    line = "[AI] " + diff;
                    color = LobbyTheme.MUTED;
                }
            }
            g.text(font, font.plainSubstrByWidth(line, w - 10), x + 5, rowY, color);
            rowY += 13;
        }
    }
}
