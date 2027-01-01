package com.myriad.client.gui.lobby;

import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import net.minecraft.client.Minecraft;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;

/** 服务端同步的训练模式悬浮控制面板：左侧分类项名，右侧玄石古铜操作键与拨动开关。 */
public final class TrainScreen extends Screen {
    private final Screen parent;
    private final long openedAtMs = MenuMotion.nowMs();
    private int scroll, restoreIndex = -1;
    private final TrainingConsole.LevelTarget level = new TrainingConsole.LevelTarget();
    private boolean inside;
    private Button keyGuide;
    private QueueStrip queueStrip;
    private final List<Control> controls = new ArrayList<>();
    private record Control(TrainControlButton button, int row, int column, int columns, boolean requiresTraining, boolean groundOnly) {}
    private TrainControlButton levelLabel, travel, resetSkills;
    private static final String[] ROW_KEYS = {
            "ground", "apply_level", "reset_skills", "refresh", "health", "nocooldown", "nomana", "nogold",
            "level", "gold", "team", "team", "mana", "dummy", "friendly_dummy", "sparring", "choose",
            "remove_dummy", "clear_owned_dummies"
    };
    static {
        if (ROW_KEYS.length != TrainLayout.ROWS) {
            throw new IllegalStateException("TrainScreen rows (" + ROW_KEYS.length + ") != TrainLayout.ROWS (" + TrainLayout.ROWS + ")");
        }
    }

    public TrainScreen() { this(null); }

    public TrainScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
        inside = inGround();
        LobbyClient.send("refresh", "");
        level.sync();
        Packets.sendToServer(new NetworkSetup.RequestSyncPayload());
    }
    private boolean inGround() {
        var s = LobbyClient.snapshot();
        return s != null && s.training();
    }
    static boolean canUseSandbox() {
        var player = Minecraft.getInstance().player;
        return ClientDataHolder.isTraining() && player != null
                && player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_MODERATOR);
    }

    @Override public void onClose() { Minecraft.getInstance().setScreenAndShow(parent); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void removed() {
        restoreIndex = -1;
        for (int i = 0; i < controls.size(); i++) {
            if (controls.get(i).button() == getFocused()) restoreIndex = i;
        }
        super.removed();
    }
    @Override protected void setInitialFocus() {
        if (restoreIndex >= 0 && restoreIndex < controls.size() && controls.get(restoreIndex).button().active) {
            setInitialFocus(controls.get(restoreIndex).button());
        } else super.setInitialFocus();
    }
    private static Component label(String key) { return Component.translatable("screen.myriad.train." + key); }
    private void send(String action, boolean value) { Packets.sendToServer(new NetworkSetup.TrainActionPayload(action, value)); }

    private TrainControlButton control(int row, int column, int columns, Component text,
                                       boolean needsTraining, boolean groundOnly, boolean primary,
                                       BooleanSupplier state, Button.OnPress press) {
        var b = addRenderableWidget(new TrainControlButton(text, state, primary, press));
        controls.add(new Control(b, row, column, columns, needsTraining, groundOnly));
        return b;
    }

    private TrainControlButton action(int row, Component text, Button.OnPress press) {
        return control(row, 0, 1, text, true, false, false, null, press);
    }

    private TrainControlButton toggle(int row, String key, boolean training, boolean groundOnly, BooleanSupplier state) {
        return control(row, 0, 1, label(key), training, groundOnly, false, state, b -> send(key, !state.getAsBoolean()));
    }

    @Override protected void init() {
        controls.clear();
        travel = control(0, 0, 1, label("enter"), false, false, true, null,
                b -> {
                    if (inGround()) LobbyClient.send("return", "");
                    else SkillKeyGuide.before(this, () -> LobbyClient.send("train", ""));
                });
        control(1, 0, 4, Component.literal("−"), true, false, false, null, b -> { level.select(level.target - 1); refresh(); });
        levelLabel = control(1, 1, 4, Component.literal("" + level.target), true, false, false, null,
                b -> { level.select(level.target == 20 ? 1 : 20); refresh(); });
        control(1, 2, 4, Component.literal("+"), true, false, false, null, b -> { level.select(level.target + 1); refresh(); });
        control(1, 3, 4, label("apply"), true, false, true, null, b -> { level.apply(this); refresh(); });
        levelLabel.setTooltip(Tooltip.create(TrainingConsole.t("jumpHint")));
        resetSkills = action(2, label("reset"), b -> TrainingConsole.resetSkills(this, () -> send("reset_skills", true)));
        resetSkills.setTooltip(Tooltip.create(TrainingConsole.t("resetHint")));
        action(3, label("execute"), b -> send("refresh", true));
        action(4, label("execute"), b -> send("health", true));
        toggle(5, "nocooldown", true, false, ClientDataHolder::noCooldown);
        toggle(6, "nomana", true, false, ClientDataHolder::noMana);
        toggle(7, "nogold", true, false, ClientDataHolder::noGoldCost);
        action(8, Component.literal("+1"), b -> send("level", true));
        action(9, Component.literal("+10000"), b -> send("gold", true));
        action(10, label("faction_guardian"), b -> send("faction_guardian", true))
                .textColor = com.myriad.game.Faction.GUARDIAN.argb();
        action(11, label("faction_destruction"), b -> send("faction_destruction", true))
                .textColor = com.myriad.game.Faction.DESTRUCTION.argb();
        action(12, label("execute"), b -> send("mana", true));
        action(13, label("spawn"), b -> send("dummy", true));
        action(14, label("spawn"), b -> send("friendly_dummy", true));
        toggle(15, "sparring", true, true, () -> LobbyClient.snapshot() != null && LobbyClient.snapshot().sparring())
                .setTooltip(Tooltip.create(label("sparring_hint")));
        action(16, label("choose"), b -> Minecraft.getInstance().setScreenAndShow(new CharacterSelectScreen(this, false)));
        action(17, label("remove_dummy"), b -> TrainingConsole.review(this, label("remove_dummy"),
                TrainingConsole.t(inGround() ? "nearbyHint" : "sandboxHint"), label("remove_dummy"), () -> send("remove_dummy", true)));
        action(18, label("clear_all"), b -> TrainingConsole.clearDummies(this, () -> send("clear_owned_dummies", true)))
                .setTooltip(Tooltip.create(label("clear_owned_dummies_hint")));

        var p = layout().panel();
        keyGuide = addRenderableWidget(LobbyTheme.button(p.x() + 12, p.bottom() - 25, Math.max(1, p.w() - 203), 18,
                SkillKeyGuide.entry(), b -> SkillKeyGuide.open(this, null)));
        keyGuide.visible = SkillKeyGuide.offer();
        addRenderableWidget(LobbyTheme.button(p.right() - 186, p.bottom() - 25, 92, 18,
                Component.translatable("myriad.ui.open"),
                b -> LobbyClient.openLobby()));
        addRenderableWidget(LobbyTheme.primaryButton(p.right() - 88, p.bottom() - 25, 76, 18,
                Component.translatable(parent instanceof TrainingConsole ? "myriad.ui.console"
                        : parent instanceof com.myriad.client.gui.choice.FirstGroupScreen ? "myriad.ui.hub_back" : "myriad.ui.close"), b -> onClose()));
        queueStrip = addRenderableWidget(new QueueStrip(p.right() - 10, p.y() + 5, Math.min(165, p.w()/2), 18));
        refresh();
    }

    private TrainLayout layout() { return TrainLayout.create(width, height, scroll); }

    private void refresh() {
        level.sync();
        levelLabel.setMessage(Component.literal("" + level.target));
        boolean ground = inGround();
        travel.setMessage(label(ground ? "leave" : "enter"));
        travel.primary = !ground;
        boolean sandbox = !ground && canUseSandbox();
        var l = layout();
        scroll = l.scroll();
        var lobby = LobbyClient.snapshot();
        var data = ClientDataHolder.get();
        boolean hasRole = data != null && com.myriad.character.FirstGroupSkills.active(data.characterId());
        for (var c : controls) {
            var row = l.row(c.row());
            var a = l.actions(c.row());
            int w = c.button().state != null ? Math.min(58, a.w()) : (a.w() - 3 * (c.columns() - 1)) / c.columns();
            int x = c.button().state != null ? a.right() - w : a.x() + c.column() * (w + 3);
            c.button().setPosition(x, a.y());
            c.button().setWidth(w);
            c.button().setHeight(a.h());
            c.button().visible = row.y() >= l.viewport().y() && row.bottom() <= l.viewport().bottom();
            c.button().danger = c.button() == resetSkills || c.row() >= 17
                    || c.row() == 1 && c.column() == 3 && (level.lowering() || level.resetXp());
            c.button().active = c.button().visible && lobby != null && !lobby.participant() && ClientDataHolder.modEnabled()
                    && (!c.requiresTraining() || ground || (sandbox && !c.groundOnly()))
                    && (c.row() != 1 || hasRole && !level.pending() && switch (c.column()) {
                        case 0 -> level.target > 1;
                        case 2 -> level.target < 20;
                        case 3 -> level.enabled();
                        default -> true;
                    })
                    && (c.button() != resetSkills || hasRole);
            if (!c.button().active && getFocused() == c.button()) setFocused(null);
        }
    }

    @Override public void tick() {
        queueStrip.refresh();
        if (keyGuide.visible != SkillKeyGuide.offer()) {
            keyGuide.visible = !keyGuide.visible;
            keyGuide.setMessage(SkillKeyGuide.entry());
        }
        boolean now = inGround();
        if (inside && !now) { LobbyClient.openLobby(); return; }
        inside = now;
        refresh();
    }

    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (minecraft != null && minecraft.options.keyInventory.matches(event)) {
            onClose();
            return true;
        }
        int step = Math.max(1, layout().viewport().h() / TrainLayout.STEP) * TrainLayout.STEP;
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEUP) {
            scroll = Math.max(0, scroll - step); refresh(); return true;
        }
        if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_PAGEDOWN) {
            scroll = Math.min(layout().maximum(), scroll + step); refresh(); return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        var l = layout();
        if (!l.viewport().contains(x, y)) return super.mouseScrolled(x, y, dx, dy);
        scroll = Math.clamp(scroll - (int) Math.round(dy * TrainLayout.STEP), 0, l.maximum());
        refresh();
        return true;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        refresh();
        var l = layout();
        var p = l.panel();
        var v = l.viewport();

        LobbyTheme.beginFloating(g, openedAtMs, width, height);
        TrainingGlass.panel(g, p);

        var data = ClientDataHolder.get();
        boolean ground = inGround();
        if (p.h() >= 107) {
            Component badge = ground && !queueStrip.visible && data != null ? Component.literal("Lv." + data.level()) : null;
            LobbyTheme.header(g, font, p.x(), p.y(), p.w() - (queueStrip.visible ? queueStrip.getWidth() : 0), title, badge, LobbyTheme.JADE);
        } else {
            g.text(font, title, p.x() + 12, p.y() + 6, LobbyTheme.GOLD);
        }

        String status = !ClientDataHolder.modEnabled() ? label("require_mod").getString()
                : level.pending() ? TrainingConsole.t("waiting", level.target).getString()
                : level.timedOut ? TrainingConsole.t("timeout").getString()
                : !ground ? label("enter_hint").getString()
                : data == null ? label("choose").getString()
                : Component.translatable("screen.myriad.train.current", data.level()).getString();
        if (v.y() - p.y() >= 36) {
            int statusY = p.y() + (p.h() >= 144 ? 30 : 25);
            int statusColor = !ClientDataHolder.modEnabled() ? LobbyTheme.CRIMSON
                    : ground ? LobbyTheme.JADE : LobbyTheme.MUTED;
            g.text(font, font.plainSubstrByWidth(status, p.w() - 26), p.x() + 13, statusY, statusColor);
        }

        g.enableScissor(v.x(), v.y(), v.right(), v.bottom());
        for (int i = 0; i < ROW_KEYS.length; i++) {
            var row = l.row(i);
            if (row.bottom() < v.y() || row.y() > v.bottom()) continue;
            boolean fullyVisible = row.y() >= v.y() && row.bottom() <= v.bottom();
            TrainingGlass.rowSurface(g, row, fullyVisible && row.contains(mx, my), TrainingGlass.categoryAccent(i));
            var b = l.label(i);
            var rowLabel = i == 1 ? (level.resetXp() ? TrainingConsole.t("resetXp") : TrainingConsole.t("target", level.target))
                    : label(ROW_KEYS[i]);
            String full = rowLabel.getString();
            g.text(font, font.plainSubstrByWidth(full, b.w()), b.x(), b.y(), TrainingGlass.TEXT);
            if (fullyVisible && b.contains(mx, my)) {
                g.setComponentTooltipForNextFrame(font, List.of(rowLabel), mx, my);
            }
            if (TrainingGlass.hasGroupBreakAfter(i) && row.bottom() + 2 < v.bottom()) {
                g.fill(row.x() + 4, row.bottom() + 2, row.right() - 4, row.bottom() + 3, 0x45B09362);
            }
        }
        g.disableScissor();

        if (l.maximum() > 0) {
            LobbyTheme.scrollbar(g, p.right() - 10, v.y(), v.h(), scroll, l.maximum(), v.h());
        }

        LobbyTheme.divider(g, p.x() + 10, p.bottom() - 30, p.w() - 20);
        if (!keyGuide.visible) g.text(font, font.plainSubstrByWidth(label("scroll").getString(), Math.max(0, p.w() - 203)),
                p.x() + 13, p.bottom() - 19, TrainingGlass.MUTED);
        super.extractRenderState(g, mx, my, partial);
        LobbyTheme.endFloating(g);
    }

    private final class TrainControlButton extends Button {
        final BooleanSupplier state;
        boolean primary, danger;
        int textColor = TrainingGlass.TEXT;
        private float hoverLevel;
        private long lastFrameMs;
        private long clickFlashMs;

        TrainControlButton(Component label, BooleanSupplier state, boolean primary, OnPress press) {
            super(0, 0, 1, 18, label, btn -> {
                ((TrainControlButton) btn).clickFlashMs = MenuMotion.nowMs();
                press.onPress(btn);
            }, DEFAULT_NARRATION);
            this.state = state;
            this.primary = primary;
        }

        @Override public Component getMessage() {
            return state == null ? super.getMessage()
                    : super.getMessage().copy().append(": ").append(Component.translatable(state.getAsBoolean() ? "options.on" : "options.off"));
        }

        @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
            int bx = getX(), by = getY(), bw = getWidth(), bh = getHeight();
            boolean hot = active && isHoveredOrFocused();
            long now = MenuMotion.nowMs();
            float dt = lastFrameMs == 0L ? 0.016f : Math.clamp((now - lastFrameMs) / 1000f, 0.001f, 0.1f);
            lastFrameMs = now;
            hoverLevel = com.myriad.client.gui.polish.PolishMotion.reduced() ? (hot ? 1f : 0f)
                    : hoverLevel + ((hot ? 1f : 0f) - hoverLevel) * Math.min(1f, dt * 14f);

            if (state != null) {
                boolean on = state.getAsBoolean();
                ButtonSkin.draw(g,Face.TOGGLE,bx,by,bw,bh,active,hoverLevel,on,clickFlashMs!=0 && now-clickFlashMs<95,isFocused());
                LobbyTheme.toggleAnimated(g, bx + bw - 29, by + (bh - 13) / 2, on, active, this);
                Component stateText = Component.translatable(on ? "options.on" : "options.off");
                int color = !active ? TrainingGlass.MUTED : on ? LobbyTheme.JADE : TrainingGlass.MUTED;
                g.text(font, stateText, bx + 6, by + (bh - 8) / 2, color);
            } else {
                Face face = danger ? Face.DANGER : ButtonSkin.fitFace(ButtonSkin.action(getMessage(),primary),bw,bh,font.width(getMessage()));
                ButtonSkin.draw(g,face,bx,by,bw,bh,active,
                        hoverLevel,false,clickFlashMs!=0 && now-clickFlashMs<95,isFocused());
                String text = font.plainSubstrByWidth(getMessage().getString(), Math.max(1, bw - 8));
                int color = !active ? TrainingGlass.MUTED
                        : danger ? com.myriad.client.gui.polish.PolishDraw.DANGER
                        : hot ? LobbyTheme.GOLD
                        : (primary && textColor == TrainingGlass.TEXT ? 0xFFFAFAD2 : textColor);
                g.text(font, text, bx + (bw - font.width(text)) / 2, by + (bh - 8) / 2, color);
            }
        }
    }
}
