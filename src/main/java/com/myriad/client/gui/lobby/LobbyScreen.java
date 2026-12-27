package com.myriad.client.gui.lobby;

import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.LobbyClient;
import com.myriad.network.LobbyNetworking;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 非全屏悬浮居中万象主菜单；关闭窗口不会退出对局队列。 */
public final class LobbyScreen extends Screen {
    private final boolean afterRemake;
    private String shownOffer = "";
    private final List<Button> actions = new ArrayList<>();
    private boolean showSpectate, watching, offerKeys;
    private boolean queued, training, showProposal, realmManaged;
    private Button main, aiMatch, propose, train, exitRealm;
    private int scroll, maximum;
    private String previewArena = "";
    private Identifier previewTexture;
    private Component keyConflict;
    private int left, top, panelWidth, panelHeight, bodyHeight, actionWidth;
    private boolean wide;
    private final long openedAtMs = MenuMotion.nowMs();

    public LobbyScreen() { this(false); }
    public LobbyScreen(boolean afterRemake) {
        super(label(afterRemake ? "remake.result" : "title"));
        this.afterRemake = afterRemake;
    }
    private static Component label(String key, Object... args) { return Component.translatable("lobby.myriad." + key, args); }
    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        keyConflict = LobbyClient.conflict();
        var s = LobbyClient.snapshot();
        queued = s != null && s.position() > 0;
        training = s != null && s.training();
        showProposal = queued && s.capacity() == 6;
        realmManaged = s != null && s.realmManaged();

        // 紧凑悬浮窗口尺寸（绝不占满全屏，四边留出世界视野呼吸感）
        wide = width >= 340;
        panelWidth = wide ? Math.min(436, width - 36) : Math.max(180, Math.min(310, width - 24));
        panelHeight = Math.min(244, Math.max(150, height - 24));
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        bodyHeight = Math.max(36, panelHeight - 68);
        actionWidth = wide ? Math.min(156, (panelWidth - 36) * 40 / 100) : panelWidth - 24;

        int footerY = top + panelHeight - 26;
        int motionW = Math.min(132, (panelWidth - 32) / 2);
        actions.clear();
        watching = s != null && "watching".equals(s.reason());
        showSpectate = canSpectate(s);
        if (showSpectate) {
            action(watching ? "stop_spectating" : "spectate", true, () -> {
                LobbyClient.send(watching ? "stop_spectating" : "spectate", "");
                onClose();
            });
        }
        String joinLabel = afterRemake ? "results.requeue" : "join";
        main = action(queued ? "leave" : joinLabel, !queued, () -> {
            if (queued) LobbyClient.send("leave", "");
            else SkillKeyGuide.before(this, () -> LobbyClient.send("join", ""));
        });
        var aiSnap = LobbyClient.aiSnapshot();
        String aiBtnKey = aiSnap != null && aiSnap.inviteActive() ? "ai_invite_open"
                : (aiSnap != null && aiSnap.soloMode() ? "ai_solo" : "ai_fill");
        aiMatch = action(aiBtnKey, false, () -> Minecraft.getInstance().setScreenAndShow(new AiLobbyScreen(this)));
        shownOffer = s == null ? "" : s.remakeOfferId();
        if (!shownOffer.isEmpty()) {
            String offer = shownOffer;
            action("remake.action", true, () -> LobbyClient.send("remake", offer));
        }
        propose = showProposal ? action("propose", true, () -> LobbyClient.send("propose", "")) : null;
        train = action(training ? "training_controls" : "train", false, () -> {
            if (training) Minecraft.getInstance().setScreenAndShow(new TrainScreen(this));
            else SkillKeyGuide.before(this, () -> LobbyClient.send("train", ""));
        });
        offerKeys = SkillKeyGuide.offer();
        if (offerKeys) action("train", false, () -> SkillKeyGuide.open(this, null)).setMessage(SkillKeyGuide.entry());
        action("guide", false, () -> Minecraft.getInstance().setScreenAndShow(new CharacterSelectScreen(this, true)));
        action("tutorial", false, () -> Minecraft.getInstance().setScreenAndShow(new TutorialScreen(this, false)));
        exitRealm = realmManaged ? action("exit_realm", false, () -> LobbyClient.send("exit_realm", "")) : null;

        addRenderableWidget(LobbyTheme.button(left + 12, footerY, motionW, 18, motionLabel(), b -> {
            HudLayoutConfig.toggleMenuAnimations();
            b.setMessage(motionLabel());
        }));
        int doneWidth = Math.min(78, (panelWidth - 32) / 2);
        addRenderableWidget(LobbyTheme.button(left + panelWidth - 12 - doneWidth, footerY, doneWidth, 18,
                afterRemake ? label("results.lobby") : Component.translatable("gui.done"), b -> onClose()));
        update();
    }

    private Component motionLabel() {
        return label("motion", Component.translatable(LobbyClient.reducedMotion() ? "options.off" : "options.on"));
    }

    private Button action(String text, boolean primary, Runnable press) {
        var b = addRenderableWidget(primary
                ? LobbyTheme.primaryButton(left + 12, 0, actionWidth, 21, label(text), ignored -> press.run())
                : LobbyTheme.button(left + 12, 0, actionWidth, 21, label(text), ignored -> press.run()));
        actions.add(b);
        return b;
    }

    private static boolean canSpectate(LobbyNetworking.Snapshot s) {
        var match = LobbyClient.aiSnapshot();
        return s != null && !s.participant() && !s.training() && !"disabled".equals(s.reason())
                && ("watching".equals(s.reason()) || match != null && "PLAYING".equals(match.activeMatchPhase()));
    }

    public void update() {
        if (main == null) return;
        var s = LobbyClient.snapshot();
        String newArena = s == null ? "" : s.position() > 0 ? s.queuedArena() : s.arena();
        if (!previewArena.equals(newArena)) {
            previewArena = newArena;
            var resource = Identifier.fromNamespaceAndPath("myriad", "textures/gui/lobby/map_" + newArena + ".png");
            previewTexture = Minecraft.getInstance().getResourceManager().getResource(resource).isPresent() ? resource : null;
        }
        if (offerKeys != SkillKeyGuide.offer() || ((s != null && s.position() > 0) != queued) || ((s != null && s.training()) != training)
                || ((s != null && s.realmManaged()) != realmManaged)
                || showSpectate != canSpectate(s) || watching != (s != null && "watching".equals(s.reason()))
                || !shownOffer.equals(s == null ? "" : s.remakeOfferId())
                || (queued && (s.capacity() == 6) != showProposal)) {
            boolean enteredTraining = s != null && s.training() && !training;
            if (enteredTraining) {
                Minecraft.getInstance().setScreenAndShow(new TrainScreen(this));
            } else {
                scroll = 0;
                rebuildWidgets();
            }
            return;
        }
        main.active = s != null && (queued || !s.participant() && !"disabled".equals(s.reason()));
        if (aiMatch != null) {
            var aiSnap = LobbyClient.aiSnapshot();
            String aiBtnKey = aiSnap != null && aiSnap.inviteActive() ? "ai_invite_open"
                    : (aiSnap != null && aiSnap.soloMode() ? "ai_solo" : "ai_fill");
            aiMatch.setMessage(label(aiBtnKey));
            aiMatch.active = s != null && !s.participant() && !"disabled".equals(s.reason());
        }
        train.active = !watching && s != null && !s.participant() && !"disabled".equals(s.reason());
        if (propose != null) propose.active = s.canPropose();
        if (exitRealm != null) exitRealm.active = s != null && !s.participant();

        int summaryWidth = wide ? panelWidth - actionWidth - 44 : panelWidth - 36;
        int summaryH = mapHeight() + 14;
        for (var row : rows(s)) summaryH += 3 + font.split(row, Math.max(12, summaryWidth - 8)).size() * 11;
        int actionsH = actions.size() * 25;
        int total = wide ? Math.max(actionsH, summaryH) : actionsH + summaryH + 8;
        maximum = Math.max(0, total - bodyHeight);
        scroll = Math.clamp(scroll, 0, maximum);

        int bodyY = top + 34;
        for (int i = 0; i < actions.size(); i++) {
            var button = actions.get(i);
            int y = bodyY + i * 25 - scroll;
            button.setPosition(left + 12, y);
            button.visible = y >= bodyY && y + 21 <= bodyY + bodyHeight;
        }
    }

    private int mapHeight() { return Math.clamp(bodyHeight / 2 - 10, 42, 70); }

    private void scrollBy(int pixels) {
        scroll = Math.clamp(scroll + pixels, 0, maximum);
        update();
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0) return super.mouseScrolled(x, y, dx, dy);
        scrollBy(-(int) Math.round(dy * 25));
        return true;
    }

    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        int step = Math.max(1, bodyHeight / 25) * 25;
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP) { scrollBy(-step); return true; }
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEDOWN) { scrollBy(step); return true; }
        return super.keyPressed(event);
    }

    private List<Component> rows(LobbyNetworking.Snapshot s) {
        List<Component> result = new ArrayList<>();
        if (s == null) {
            result.add(label("sync"));
        } else {
            var remake = LobbyClient.remakeNotice(s);
            if (remake != null) result.add(remake);
            result.add(label("count", s.count(), s.capacity()));
            if (queued) result.add(label("position", s.position(), s.waitedSeconds() / 60,
                    String.format(java.util.Locale.ROOT, "%02d", s.waitedSeconds() % 60)));
            if (s.voteSeconds() >= 0) result.add(label("proposal", s.count() / 2, s.count() / 2, s.voteSeconds()));
            var aiSnap = LobbyClient.aiSnapshot();
            if (aiSnap != null) {
                if (aiSnap.inviteActive()) {
                    result.add(Component.translatable("lobby.myriad.ai.banner_active",
                            aiSnap.hostName(), aiSnap.remainingSeconds()));
                } else if (aiSnap.activeMatchHumans() + aiSnap.activeMatchAis() > 0
                        && !"WAITING".equals(aiSnap.activeMatchPhase())) {
                    result.add(aiSnap.activeMatchAis() > 0
                            ? Component.translatable("lobby.myriad.ai.match_occupied_ai",
                                    aiSnap.activeMatchHumans(), aiSnap.activeMatchAis(), aiSnap.activeMatchPhase())
                            : Component.translatable("lobby.myriad.ai.match_occupied_human",
                                    aiSnap.activeMatchHumans(), aiSnap.activeMatchPhase()));
                }
            }
            if (!s.reason().isEmpty()) result.add(label("reason." + s.reason()));
            if (queued && !showProposal && s.voteSeconds() < 0) result.add(label("full_only"));
            if (queued && showProposal && s.voteSeconds() < 0 && s.reason().isEmpty()) result.add(label("early_rule"));
        }
        if (keyConflict != null) result.add(keyConflict);
        return result;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        // 半透明压暗背景 + 丝滑上浮入场，保持万象主菜单为悬浮居中面板而非全屏遮挡
        LobbyTheme.beginFloating(g, openedAtMs, width, height);
        LobbyTheme.panel(g, false, left, top, panelWidth, panelHeight);

        var s = LobbyClient.snapshot();
        String arena = s == null ? "" : queued ? s.queuedArena() : s.arena();
        Component badge = queued ? Component.literal(s.count() + " / " + s.capacity())
                : training ? label("training_controls")
                : !arena.isEmpty() ? Component.translatable("arena.myriad." + arena) : null;
        int badgeColor = queued ? LobbyTheme.JADE : training ? LobbyTheme.GOLD : LobbyTheme.MUTED;
        LobbyTheme.header(g, font, left, top, panelWidth, queued ? label("queue") : title, badge, badgeColor);

        int bodyY = top + 34;
        int summaryBoxX = wide ? left + actionWidth + 20 : left + 12;
        int summaryBoxW = wide ? panelWidth - actionWidth - 32 : panelWidth - 24;
        if (wide) {
            LobbyTheme.subpanel(g, summaryBoxX, bodyY, summaryBoxW, bodyHeight, false);
        }

        g.enableScissor(left + 10, bodyY + 1, left + panelWidth - 10, bodyY + bodyHeight - 1);
        int innerX = summaryBoxX + 6;
        int innerW = Math.max(24, summaryBoxW - 12);
        int summaryY = bodyY + 6 - scroll + (wide ? 0 : actions.size() * 25 + 6);
        drawMap(g, arena, innerX, summaryY, innerW, mapHeight());
        int y = summaryY + mapHeight() + 7;
        for (var row : rows(s)) {
            int color = row == keyConflict ? LobbyTheme.CRIMSON : LobbyTheme.TEXT;
            for (var line : font.split(row, Math.max(12, innerW - 4))) {
                g.text(font, line, innerX + 2, y, color);
                y += 11;
            }
            y += 3;
        }
        g.disableScissor();

        if (maximum > 0) {
            LobbyTheme.scrollbar(g, left + panelWidth - 9, bodyY + 2, bodyHeight - 4, scroll, maximum, bodyHeight);
        }

        // 底部分隔线（内置于主面板，按钮不再悬空）
        LobbyTheme.divider(g, left + 10, top + panelHeight - 31, panelWidth - 20);
        super.extractRenderState(g, mx, my, partial);
        LobbyTheme.endFloating(g);
    }

    private void drawMap(GuiGraphicsExtractor g, String arena, int x, int y, int w, int h) {
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xCC967A52);
        g.fill(x, y, x + w, y + h, 0xFF122429);
        if (!arena.isEmpty()) {
            if (previewTexture != null) {
                g.blit(previewTexture, x, y, x + w, y + h, 0, 1, 0, 1);
            } else {
                int a = x + 12, b = x + w - 13, near = y + h - 13, far = y + 8;
                for (int i = a; i <= b; i++) {
                    int laneY = near + (far - near) * (i - a) / Math.max(1, b - a);
                    g.fill(i, laneY, i + 1, laneY + 2, 0xFF789F92);
                }
                if ("5v5".equals(arena)) {
                    g.fill(a, far, b, far + 1, 0xFF64796F); g.fill(a, far, a + 1, near, 0xFF64796F);
                    g.fill(a, near, b, near + 1, 0xFF64796F); g.fill(b, far, b + 1, near, 0xFF64796F);
                }
                float pulse = MenuMotion.breath(0.0);
                int haloA = Math.round(0x28 + pulse * 0x48);
                g.fill(a - 4, near - 4, a + 5, near + 5, (haloA << 24) | 0x0085C8E1);
                g.fill(b - 4, far - 4, b + 5, far + 5, (haloA << 24) | 0x00E18E74);
                g.fill(a - 2, near - 2, a + 3, near + 3, 0xFF85C8E1);
                g.fill(b - 2, far - 2, b + 3, far + 3, 0xFFE18E74);
            }
            Component name = Component.translatable("arena.myriad." + arena);
            g.fill(x, y + h - 13, x + w, y + h, 0xD60C181C);
            g.fill(x, y + h - 13, x + w, y + h - 12, 0x70C4A06A);
            g.text(font, font.plainSubstrByWidth(name.getString(), Math.max(8, w - 8)), x + 4, y + h - 10, LobbyTheme.GOLD);
        }
    }
}
