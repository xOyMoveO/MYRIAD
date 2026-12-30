package com.myriad.client.gui.choice;

import com.myriad.client.gui.CultivationIcons;
import com.myriad.client.gui.ShopPurchaseRules;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillHoverDetails;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.hud.TacticalBeltOverlay;
import com.myriad.client.UiFeedback;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.lobby.TrainScreen;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.state.TacticalBeltClient;
import com.myriad.client.state.HubShortcut;
import static com.myriad.client.state.ClientPreferences.Option.HUB_DOUBLE_APPLY;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import static com.myriad.client.gui.choice.SkillChoiceTheme.*;

/** Character skills, attributes and supplies share a frame and keep server-validated purchases. */
public final class FirstGroupScreen extends Screen {
    private static final int SKILLS = 0, ATTRIBUTES = 1, SUPPLIES = 2;
    private static final int LINE_HEIGHT = 11;
    private static final String ATTRIBUTE_PREFIX = "g1_attribute_";
    private static final String[] GROUPS = {"passive", "regular", "main", "ultimate"};
    private static final String[] TABS = {"skills", "attributes", "supplies"};
    private static final String[] TAB_LABELS = {"screen.myriad.g1.tab_skills",
            "screen.myriad.g1.tab_attributes", "screen.myriad.shop.tab_supply"};

    private int page, scroll, tooltipScroll, labelWidth;
    private boolean draggingContent, activationHeld;
    private double dragOffset;
    private String role = "", focused = "", keyboardTooltip = "", lastClicked = "";
    private final SkillChoiceInteraction selection = new SkillChoiceInteraction();
    private final List<Action> actions = new ArrayList<>();
    private TooltipTarget tooltip, nextTooltip;
    private SkillChoiceTooltipLayout tooltipLayout;
    private static final SkillChoiceInteraction.SubmissionGate PROGRESS = new SkillChoiceInteraction.SubmissionGate();
    private NetworkSetup.PlayerDataPayload displayedSnapshot;
    private BattleHub hub;
    final BuildApplication application = new BuildApplication();
    private static long feedbackUntil;
    private static String feedbackKey;
    private static String submittedId;

    public static void onReceipt(boolean applied) {
        String reason = !applied && submittedId != null ? error(submittedId) : null;
        feedbackKey = applied ? "screen.myriad.nexus.applied"
                : reason != null ? reason : "screen.myriad.nexus.rejected";
        feedbackUntil = System.nanoTime() + 1_200_000_000L;
        if (!applied && !(net.minecraft.client.Minecraft.getInstance().gui.screen() instanceof FirstGroupScreen))
            notifyError(feedbackKey);
    }

    static String feedback() {
        if (pending()) return "screen.myriad.g1.wait_server";
        return System.nanoTime() < feedbackUntil ? feedbackKey : null;
    }

    private static void notifyError(String reason) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(Component.translatable(reason));
    }

    public static FirstGroupScreen quick() {
        var screen = new FirstGroupScreen(false);
        screen.hub = new BattleHub(screen, SKILLS, BattleHub.PREPARE);
        return screen;
    }

    boolean isFullView(){return hub!=null&&hub.fullMode();}
    public boolean isQuick() { return hub != null && hub.preparing(); }

    /** Branch selection is explicit even if a saved recommendation exists. */
    public static void upgrade(int slot) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        var data = ClientDataHolder.currentPlayerSnapshot(mc);
        if (data == null || !FirstGroupSkills.active(data.characterId()) || pending()) return;
        int index = switch (slot) { case 0 -> 2; case 1 -> 3; case 2 -> 4; case 3 -> 6; default -> -1; };
        if (index < 0) return;
        var skill = FirstGroupSkills.node(data.characterId(), index);
        if (index >= 4) {
            var chosen = FirstGroupSkills.selected(data.characterId(), index, data.skillLevels());
            if (data.skillLevels().getOrDefault(chosen.getId(), 0) == 0) {
                var screen = new FirstGroupScreen(false);
                screen.hub = new BattleHub(screen, SKILLS, index);
                mc.setScreenAndShow(screen);
                return;
            }
            skill = chosen;
        }
        String reason = error(skill.getId());
        if (reason != null) notifyError(reason);
        else send(data, skill.getId());
    }
    private long openedAtMs;
    private long lastActionFlashMs;
    private String lastActionFlashId = "";

    public static SkillChoiceInteraction.SubmissionGate progressGate() {
        PROGRESS.connect(net.minecraft.client.Minecraft.getInstance().getConnection());
        return PROGRESS;
    }

    @Override public void removed() {
        shortcut.cancel();
        application.leave();
        super.removed();
    }

    private boolean seenAlive;
    @Override public void tick() {
        super.tick();
        if(isFullView() && minecraft.player!=null){
            if(seenAlive&&!minecraft.player.isAlive()||com.myriad.client.state.MatchScene.cinematic()){onClose();return;}
            seenAlive=minecraft.player.isAlive();
        }
        application.tick();
        if (!minecraft.isWindowActive()) {
            shortcut.cancel();
            selection.clearPair();
            if (hub != null) hub.resetInput();
        }
    }

    private enum ActionKind { CLOSE, TRAIN, PAGE, ITEM, CONFIRM, SUPPLY, SPECIALIZATION }
    private record Action(Box box, String id, ActionKind kind, boolean content) {}
    private record TooltipTarget(String id, Box anchor, List<String> lines) {}
    private record TextLine(FormattedCharSequence text, int color) {}

    public FirstGroupScreen(boolean attributes) {
        this(attributes ? ATTRIBUTES : SKILLS);
    }

    public FirstGroupScreen(int initialPage) {
        super(Component.translatable("screen.myriad.g1.title"));
        page = Math.clamp(initialPage, SKILLS, SUPPLIES);
        Packets.sendToServer(new NetworkSetup.RequestSyncPayload());
    }

    private static int lastPage = -1;
    private final HubShortcut shortcut = new HubShortcut();
    private String shortcutRole;

    static void remember(int tab) { lastPage = tab; }

    static FirstGroupScreen full() {
        return new FirstGroupScreen(HubShortcut.restore(lastPage, TABS.length, TacticalBeltClient.resolveSmartHubTab()));
    }

    public static FirstGroupScreen fromBinding() {
        var screen = openSmart();
        if (HUB_DOUBLE_APPLY.on()) {
            screen.shortcut.arm(MenuMotion.nowMs());
            screen.shortcutRole = ClientDataHolder.characterId();
        }
        return screen;
    }

    // Before vanilla dispatch, so an OS repeat cannot close, reopen or buy through the screen.
    public static boolean intercept(com.myriad.client.platform.KeyInput input) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof FirstGroupScreen view) || !input.matches(MyriadClient.KEY_INFO)
                || !HUB_DOUBLE_APPLY.on() || view.shortcutRole == null) return false;
        if (input.getAction() == InputConstants.RELEASE) {
            view.shortcut.release();
            return false;
        }
        if (input.getAction() != InputConstants.PRESS || view.application.running()) return true;
        if (!view.shortcut.press(MenuMotion.nowMs())) return false;
        var snapshot = ClientDataHolder.currentPlayerSnapshot(mc);
        if (mc.isWindowActive() && BuildPanel.available(snapshot) && view.shortcutRole.equals(snapshot.characterId()))
            view.application.start(snapshot);
        return true;
    }

    public static FirstGroupScreen openSmart() {
        return com.myriad.client.state.MatchScene.preparing() ? quick()
                : full();
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        if (hub == null)
            hub = new BattleHub(this, page, BattleHub.FULL);
        if (hub != null) hub.resetInput();
        openedAtMs = MenuMotion.nowMs();
        actions.clear();
        draggingContent = activationHeld = false;
        lastClicked = "";
        selection.clearPair();
        clearTooltip();
        labelWidth = Math.max(font.width(text("screen.myriad.g1.one_short")),
                font.width(text("screen.myriad.g1.both_short")));
        for (String group : GROUPS) labelWidth = Math.max(labelWidth, font.width(groupName(group)));
        clampScroll();
    }

    private static String text(String key, Object... args) { return Component.translatable(key, args).getString(); }
    private static String groupName(String group) { return text("screen.myriad.g1." + group); }

    private SkillChoiceLayout layout() { return SkillChoiceLayout.create(width, height, scroll, labelWidth); }

    private int maximum(SkillChoiceLayout layout) {
        return switch (page) {
            case SKILLS -> layout.maxY();
            case ATTRIBUTES -> layout.attributeMaximum();
            default -> layout.supplyMaximum(TacticalSupplySystem.supplyIds().size());
        };
    }

    private void clampScroll() { scroll = Math.clamp(scroll, 0, maximum(layout())); }

    private void clearTooltip() {
        tooltip = nextTooltip = null;
        tooltipLayout = null;
        tooltipScroll = 0;
        keyboardTooltip = "";
    }

    private static boolean pending() { return progressGate().pending(); }

    static String error(String id) {
        var data = ClientDataHolder.get();
        if (data == null) return "screen.myriad.g1.loading";
        if (pending()) return "screen.myriad.g1.wait_server";
        var option = AttributeSpecializations.fromAction(id);
        if (option != null) {
            if (!UiFeedback.shopAccess().attributes()) return "screen.myriad.shop.unavailable";
            return AttributeSpecializations.choiceError(data.buffs().getOrDefault(ATTRIBUTE_PREFIX + option.attribute, 0),
                    data.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX + option.attribute, 0));
        }
        if (id.startsWith(ATTRIBUTE_PREFIX)) {
            String key = id.substring(ATTRIBUTE_PREFIX.length());
            if (!FirstGroupGrowth.ATTRIBUTES.contains(key)) return "message.myriad.g1.invalid_skill";
            return ShopPurchaseRules.attributeError(UiFeedback.shopAccess(), CharacterType.byId(data.characterId()), data.level(),
                    key, data.buffs().getOrDefault(id, 0), data.gold(), data.training() && data.noGoldCost(),
                    data.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX + key, 0), movementSpeedPerPoint(data));
        }
        if (TacticalSupplySystem.isSupply(id)) {
            return ShopPurchaseRules.supplyError(UiFeedback.shopAccess(), id, data.gold(),
                    data.training() && data.noGoldCost());
        }
        return FirstGroupSkills.learnError(data.characterId(), data.skillLevels(), data.skillPoints(), data.level(), id, !data.buffs().containsKey("g1_legacy_skill_budget"));
    }

    private void submit(String id) {
        if (displayedSnapshot != null && error(id) == null) send(displayedSnapshot, id);
        actions.clear();
    }

    static void send(NetworkSetup.PlayerDataPayload data, String id) {
        var current = ClientDataHolder.currentPlayerSnapshot(net.minecraft.client.Minecraft.getInstance());
        if (current == null || !current.modEnabled() || !current.characterId().equals(data.characterId())
                || !net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.canSend(com.myriad.network.ProgressAction.TYPE)) {
            feedbackKey = "screen.myriad.nexus.rejected";
            feedbackUntil = System.nanoTime() + 1_200_000_000L;
            return;
        }
        long sequence = progressGate().begin();
        if (sequence == 0) return;
        submittedId = id;
        feedbackUntil = 0;
        boolean attribute = id.startsWith(ATTRIBUTE_PREFIX);
        var option = AttributeSpecializations.fromAction(id);
        int previous = option != null ? data.buffs().getOrDefault(ATTRIBUTE_PREFIX + option.attribute, 0)
                : attribute ? data.buffs().getOrDefault(id, 0) : data.skillLevels().getOrDefault(id, 0);
        long quote = data.training() && data.noGoldCost() ? 0
                : attribute ? FirstGroupGrowth.price(id.substring(ATTRIBUTE_PREFIX.length()), previous)
                : TacticalSupplySystem.supplyPrice(id);
        HubOrder.submitted(sequence,data,id,previous,quote);
        Packets.sendToServer(new com.myriad.network.ProgressAction(sequence, data.characterId(), id, previous, quote));
    }

    private boolean perform(Action action, boolean twice, boolean keyboard) {
        lastActionFlashId = action.id;
        lastActionFlashMs = MenuMotion.nowMs();
        switch (action.kind) {
            case CLOSE -> onClose();
            case TRAIN -> {
                if (minecraft != null) minecraft.setScreenAndShow(new TrainScreen(this));
            }
            case PAGE -> {
                int next = Integer.parseInt(action.id.substring(5));
                if (next != page) {
                    page = next;
                    scroll = 0;
                    selection.reset();
                    clearTooltip();
                    actions.clear();
                }
            }
            case ITEM -> {
                String previous = selection.selected();
                boolean buy = selection.select(action.id, twice, error(action.id) == null);
                if (!action.id.equals(previous)) clearTooltip();
                if (keyboard) selection.clearPair();
                if (keyboard && page == ATTRIBUTES) keyboardTooltip = action.id + ":tile";
                if (buy) submit(action.id);
            }
            case CONFIRM -> {
                String id = selection.selected();
                if (selection.confirm(id, !id.isEmpty() && error(id) == null)) submit(id);
            }
            case SUPPLY, SPECIALIZATION -> {
                if (!twice && error(action.id) == null) submit(action.id);
            }
        }
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (MyriadClient.KEY_INFO.matchesMouse(event)
                || (minecraft != null && minecraft.options.keyInventory.matchesMouse(event))) return closeFromBinding();
        if (event.buttonInfo().button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, twice);
        if (hub != null) return hub.click(event.x(), event.y(), twice,event.hasShiftDown());
        keyboardTooltip = "";
        var layout = layout();
        double x = event.x(), y = event.y();
        boolean insideTooltip = tooltipLayout != null && tooltipLayout.box().contains(x, y)
                && tooltip != null && !tooltip.anchor.contains(x, y);
        if (insideTooltip && !layout.close().contains(x, y)) {
            lastClicked = "";
            selection.clearPair();
            return true;
        }
        int maximum = maximum(layout);
        if (maximum > 0 && layout.verticalTrack().contains(x, y)) {
            lastClicked = "";
            selection.clearPair();
            draggingContent = true;
            return startDrag(layout.verticalThumb(maximum, scroll), y);
        }
        for (var action : actions) {
            if (!action.box.contains(x, y) || action.content && !layout.canHit(action.box, x, y)) continue;
            focused = action.id;
            boolean sameActionTwice;
            if (action.kind == ActionKind.ITEM) {
                sameActionTwice = selection.pair(action.id, System.nanoTime());
            } else {
                selection.clearPair();
                sameActionTwice = SkillChoiceInteraction.sameActionTwice(lastClicked, action.id, twice);
            }
            lastClicked = action.id;
            return perform(action, sameActionTwice, false);
        }
        lastClicked = "";
        selection.clearPair();
        return super.mouseClicked(event, twice);
    }

    private boolean startDrag(Box thumb, double y) {
        if (y >= thumb.y() && y < thumb.bottom()) {
            dragOffset = y - thumb.y();
            return true;
        }
        dragOffset = thumb.h() / 2.0;
        return drag(y);
    }

    private boolean drag(double y) {
        var layout = layout();
        if (draggingContent) {
            setScroll(SkillChoiceLayout.scrollTo(layout.verticalTrack(), y, maximum(layout), dragOffset));
        }
        return true;
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return draggingContent && event.buttonInfo().button() == InputConstants.MOUSE_BUTTON_LEFT
                ? drag(event.y()) : super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingContent && event.buttonInfo().button() == InputConstants.MOUSE_BUTTON_LEFT) {
            draggingContent = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (hub != null) return hub.scroll(dy);
        if (tooltip != null && tooltipLayout != null && tooltipLayout.maximum() > 0
                && (tooltip.anchor.contains(x, y) || tooltipLayout.box().contains(x, y))) {
            tooltipScroll = Math.clamp(tooltipScroll - (int) Math.round(dy * 3), 0, tooltipLayout.maximum());
            return true;
        }
        var layout = layout();
        int delta = (int) Math.round(dy * 24);
        if (!layout.viewport().contains(x, y) && !layout.verticalTrack().contains(x, y)) return super.mouseScrolled(x, y, dx, dy);
        setScroll(scroll - delta);
        return true;
    }

    private void setScroll(int requested) {
        int next = Math.clamp(requested, 0, maximum(layout()));
        if (next != scroll) {
            scroll = next;
            clearTooltip();
            actions.clear();
        }
    }

    private boolean closeFromBinding() {
        MyriadClient.KEY_INFO.consumeClick();
        if (minecraft != null) {
            while (minecraft.options.keyInventory.consumeClick()) {}
        }
        onClose();
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (MyriadClient.KEY_INFO.matches(event)
                || (minecraft != null && minecraft.options.keyInventory.matches(event))) return closeFromBinding();
        if (hub != null) {
            if (isActivationKey(event)) {
                if (!activationHeld) hub.activate();
                activationHeld = true;
                return true;
            }
            if (hub.key(event)) return true;
            return super.keyPressed(event);
        }
        if (event.key() == InputConstants.KEY_TAB && !actions.isEmpty()) {
            selection.clearPair();
            var ids = actions.stream().map(Action::id).toList();
            Action action = actions.get(SkillChoiceInteraction.stepFocus(ids, focused, event.hasShiftDown()));
            focused = action.id;
            if (action.content) {
                var layout = layout();
                setScroll(layout.reveal(action.box, scroll, maximum(layout)));
            }
            clearTooltip();
            return true;
        }
        if (isActivationKey(event)) {
            if (activationHeld) return true;
            for (var action : actions) {
                if (action.id.equals(focused)) {
                    activationHeld = true;
                    return perform(action, false, true);
                }
            }
        }
        if (event.key() == InputConstants.KEY_PAGEDOWN || event.key() == InputConstants.KEY_PAGEUP) {
            int delta = event.key() == InputConstants.KEY_PAGEDOWN ? 1 : -1;
            if (tooltipLayout != null && tooltipLayout.maximum() > 0) {
                tooltipScroll = Math.clamp(tooltipScroll + delta * Math.max(1, tooltipLayout.visibleLines() - 1), 0, tooltipLayout.maximum());
            } else {
                setScroll(scroll + delta * layout().viewport().h());
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean keyReleased(KeyEvent event) {
        if (isActivationKey(event)) activationHeld = false;
        return super.keyReleased(event);
    }

    private static boolean isActivationKey(KeyEvent event) {
        return event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER
                || event.key() == InputConstants.KEY_SPACE;
    }

    private String fit(String value, int maxWidth) {
        if (font.width(value) <= maxWidth) return value;
        int remaining = maxWidth - font.width("…");
        return remaining <= 0 ? font.plainSubstrByWidth(value, Math.max(1, maxWidth))
                : font.plainSubstrByWidth(value, remaining) + "…";
    }

    private void textIn(GuiGraphicsExtractor g, String value, int x, int y, int maxWidth, int color) {
        if (maxWidth > 0) g.text(font, fit(value, maxWidth), x, y, color);
    }

    private void wrapped(GuiGraphicsExtractor g, String value, Box box, int lines, int color) {
        var rows = font.split(Component.literal(value), Math.max(1, box.w()));
        int size = Math.min(lines, rows.size());
        int top = box.y() + Math.max(0, (box.h() - size * LINE_HEIGHT) / 2);
        for (int i = 0; i < size; i++) g.text(font, rows.get(i), box.x(), top + i * LINE_HEIGHT, color);
    }

    private void button(GuiGraphicsExtractor g, Action action, String label, boolean enabled,
            boolean selected, SkillChoiceLayout layout, int mx, int my) {
        var b = action.box;
        boolean hover = action.content ? layout.canHit(b, mx, my) : b.contains(mx, my);
        long flash = action.id.equals(lastActionFlashId) ? lastActionFlashMs : 0L;
        Face face = switch (action.kind) {
            case CLOSE -> Face.ICON;
            case CONFIRM, SUPPLY -> Face.PRIMARY;
            case SPECIALIZATION -> Face.TOGGLE;
            default -> Face.SECONDARY;
        };
        SkillChoiceTheme.panelButton(g, font, b, label, enabled, hover, selected, flash, face, focused.equals(action.id));
        actions.add(action);
    }

    private void offer(String id, Box anchor, Supplier<List<String>> details, int mx, int my, Box clip) {
        boolean sameSource = tooltip != null && tooltip.id.equals(id) && tooltip.anchor.equals(anchor);
        boolean over = anchor.contains(mx, my) && (clip == null || clip.contains(mx, my));
        boolean retained = tooltipLayout != null && tooltipLayout.keepsOpen(anchor, mx, my);
        if (tooltip != null && tooltipLayout != null && tooltipLayout.box().contains(mx, my) && !sameSource) return;
        if (keyboardTooltip.equals(id) && (clip == null || anchor.overlaps(clip)) || over || sameSource && retained) {
            if (nextTooltip == null || !keyboardTooltip.equals(nextTooltip.id)) nextTooltip = new TooltipTarget(id, anchor, details.get());
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractRenderState(g, mx, my, partial);
        actions.clear();
        nextTooltip = null;
        var data = page == SKILLS ? ClientDataHolder.currentPlayerSnapshot(minecraft) : ClientDataHolder.get();
        displayedSnapshot = data;
        if (data != null && !FirstGroupSkills.active(data.characterId())) {
            onClose();
            return;
        }
        if (data != null && !role.equals(data.characterId())) {
            role = data.characterId();
            selection.reset();
            scroll = 0;
            clearTooltip();
        }
        if (hub != null) {
            hub.draw(g, font, mx, my, ClientDataHolder.currentPlayerSnapshot(minecraft));
            return;
        }
        if (data == null) clearTooltip();
        clampScroll();
        var layout = layout();
        var panel = layout.panel();
        var header = layout.headerText();
        var view = layout.viewport();
        g.fill(0, 0, width, height, MenuMotion.scrimColor(openedAtMs));
        g.pose().pushMatrix();
        float dy = MenuMotion.openOffsetY(openedAtMs);
        if (dy > 0.05f) g.pose().translate(0f, dy);
        backdrop(g, layout, openedAtMs);
        g.nextStratum();
        drawHeader(g, layout, header, data, mx, my);
        SkillChoiceTheme.divider(g, header.x(), panel.right() - (header.x() - panel.x()), layout.headerDividerY(), 0xFF52837B);
        drawTabs(g, layout, mx, my);
        drawHeroShowcase(g, layout, data, mx, my, dy);
        g.enableScissor(view.x(), view.y(), view.right(), view.bottom());
        AbilitySkill hoveredSkill = null;
        if (data == null) textIn(g, text("screen.myriad.g1.loading"), view.x() + 6, view.y() + 6, view.w() - 12, JADE);
        else if (page == SKILLS) hoveredSkill = drawSkills(g, layout, mx, my);
        else if (page == ATTRIBUTES) drawAttributes(g, layout, mx, my);
        else drawSupplies(g, layout, mx, my);
        g.disableScissor();
        int maximum = maximum(layout);
        if (data != null && maximum > 0) scrollbar(g, layout.verticalTrack(), layout.verticalThumb(maximum, scroll));
        SkillChoiceTheme.divider(g, layout.body().x(), layout.body().right(), layout.footerDividerY(), 0xFF52837B);
        if (data != null) {
            if (page == SUPPLIES) drawHint(g, layout, "screen.myriad.g1.supply_hint");
            else drawSelected(g, layout, mx, my);
        }
        if (data != null && data.training() && header.w() >= 190) {
            String trainLabel = text("screen.myriad.g1.open_training");
            int trainW = Math.min(54, Math.max(30, font.width(trainLabel) + 10));
            Box trainBox = new Box(layout.close().x() - trainW - 4, layout.close().y(), trainW, layout.close().h());
            button(g, new Action(trainBox, "train", ActionKind.TRAIN, false), trainLabel, true, false, layout, mx, my);
        }
        button(g, new Action(layout.close(), "close", ActionKind.CLOSE, false), "×", true, false, layout, mx, my);
        g.pose().popMatrix();
        if (hoveredSkill == null) {
            drawTooltip(g);
        } else {
            clearTooltip();
            var info = SkillHoverDetails.describe(hoveredSkill, data);
            SkillHoverCard.draw(g, font, layout, width, hoveredSkill, info);
        }
    }

    private void drawHeader(GuiGraphicsExtractor g, SkillChoiceLayout layout, Box header,
            NetworkSetup.PlayerDataPayload data, int mx, int my) {
        int tx = header.x();
        int tw = header.w();
        if (data != null && data.training() && tw >= 190) {
            int trainW = Math.min(54, Math.max(30, font.width(text("screen.myriad.g1.open_training")) + 10));
            tw = Math.max(40, tw - trainW - 8);
        }
        boolean showPortrait = data != null && tw >= 160 && header.h() >= 20;
        if (showPortrait) {
            Box frame = new Box(header.x(), layout.titleY(), 20, 20);
            SkillChoiceTheme.iconFrame(g, frame, true, false);
            CharacterPortrait.draw(g, CharacterType.byId(role), frame.x() + 2, frame.y() + 2, 16, 1f);
            tx += 25;
            tw -= 25;
        } else if (tw >= 40) {
            SkillChoiceTheme.diamond(g, tx + 3, layout.titleY() + 4, GOLD);
            tx += 9;
            tw -= 9;
        }
        if (data == null) {
            textIn(g, getTitle().getString(), tx, layout.titleY(), tw, GOLD_BRIGHT);
            return;
        }
        String baseTitle = getTitle().getString();
        String heroName = text("character.myriad." + role);
        String combined = baseTitle + " · " + heroName;
        if (font.width(combined) <= tw) {
            g.text(font, baseTitle, tx, layout.titleY(), GOLD_BRIGHT);
            int sepX = tx + font.width(baseTitle);
            g.text(font, " · ", sepX, layout.titleY(), MUTED);
            g.text(font, heroName, sepX + font.width(" · "), layout.titleY(), JADE);
        } else {
            textIn(g, combined, tx, layout.titleY(), tw, GOLD_BRIGHT);
        }

        String compact = text("screen.myriad.g1.status_compact", data.level(), data.skillPoints(), data.gold());
        String[] parts = compact.split(" · ");
        String lvLabel = parts.length >= 1 ? parts[0] : "Lv." + data.level() + "/20";
        String spLabel = parts.length >= 2 ? parts[1] : String.valueOf(data.skillPoints());
        String goldLabel = parts.length >= 3 ? parts[2] : data.gold() + "G";
        int pillsNeeded = (font.width(lvLabel) + 10) + (font.width(spLabel) + 17) + (font.width(goldLabel) + 10) + 10;
        int sy = layout.statusY() - 1;
        if (tw >= pillsNeeded) {
            int cx = tx;
            cx += SkillChoiceTheme.pill(g, font, cx, sy, lvLabel, JADE, false) + 4;
            boolean hasPts = data.skillPoints() > 0;
            cx += SkillChoiceTheme.pill(g, font, cx, sy, spLabel, hasPts ? GOLD_BRIGHT : MUTED, hasPts) + 4;
            cx += SkillChoiceTheme.pill(g, font, cx, sy, goldLabel, GOLD_COIN, false) + 6;
            int rem = tx + tw - cx;
            if (rem >= 76) {
                int barW = Math.min(86, rem);
                float hpRatio = data.maxHealth() > 0 ? (float) (data.health() / data.maxHealth()) : 0f;
                float mpMax = Math.max(1f, (float) Math.max(data.mana(), 100.0));
                if (minecraft != null && minecraft.player != null) {
                    double attrMp = ClientDataHolder.attrValue(
                            com.myriad.registry.ModAttributes.MAX_MANA.value().getDescriptionId());
                    if (!Double.isNaN(attrMp) && attrMp > 0) mpMax = (float) attrMp;
                }
                SkillChoiceTheme.progressBar(g, cx, sy + 1, barW, 4, hpRatio, HP_FILL, HP_HI);
                SkillChoiceTheme.progressBar(g, cx, sy + 6, barW, 4, (float) (data.mana() / mpMax), MANA_FILL, MANA_HI);
            }
        } else {
            String status = text("screen.myriad.g1.status", data.level(), data.skillPoints(), data.gold());
            if (font.width(status) > tw) status = text("screen.myriad.g1.status_compact", data.level(), data.skillPoints(), data.gold());
            textIn(g, status, tx, layout.statusY(), tw, JADE);
        }
        offer("vitals", header, () -> List.of(text("screen.myriad.g1.vitals", Math.round(data.health()),
                        Math.round(data.maxHealth()), AbilityFormulaText.amount(data.mana()))),
                mx, my, null);
    }

    private void drawTabs(GuiGraphicsExtractor g, SkillChoiceLayout layout, int mx, int my) {
        var body = layout.body();
        if (!layout.topTabs()) {
            int x = layout.navigationDividerX();
            g.fill(x, body.y() + 4, x + 1, body.bottom() - 4, 0x70C6A268);
            g.fill(x + 1, body.y() + 4, x + 2, body.bottom() - 4, 0x80070F14);
            SkillChoiceTheme.diamond(g, x, body.y() + 3, GOLD);
            SkillChoiceTheme.diamond(g, x, body.bottom() - 4, GOLD);
        }
        for (int i = 0; i < TABS.length; i++) {
            var b = layout.tab(i);
            String label = text(TAB_LABELS[i]);
            String actionId = "page:" + i;
            boolean active = page == i;
            boolean hot = b.contains(mx, my);
            boolean focus = focused.equals(actionId);
            boolean hover = hot || focus;
            tile(g, Face.TAB, b, active, false, false, hot, focus);
            actions.add(new Action(b, actionId, ActionKind.PAGE, false));
            if (b.h() >= 30) {
                int size = Math.min(16, b.h() - 20);
                int ix = b.x() + (b.w() - size) / 2;
                int iy = b.y() + 4;
                if (active) {
                    float pulse = MenuMotion.breath(i * 0.9);
                    int glowA = Math.round(0x20 + pulse * 0x24);
                    g.fill(ix - 1, iy - 1, ix + size + 1, iy + size + 1, (glowA << 24) | 0x00F3D492);
                }
                CultivationIcons.navigation(g, TABS[i], new Box(ix, iy, size, size), active ? GOLD_BRIGHT : JADE);
                String fitted = fit(label, b.w() - 6);
                int labelColor = active ? GOLD_BRIGHT : hover ? JADE : TEXT;
                g.text(font, fitted, b.x() + (b.w() - font.width(fitted)) / 2, b.bottom() - 12, labelColor);
            } else {
                String fitted = fit(label, b.w() - (b.w() >= 48 ? 20 : 8));
                int textW = font.width(fitted);
                if (b.w() >= 48) {
                    int totalW = 12 + 3 + textW;
                    int sx = b.x() + (b.w() - totalW) / 2;
                    CultivationIcons.navigation(g, TABS[i], new Box(sx, b.y() + (b.h() - 12) / 2, 12, 12), active ? GOLD_BRIGHT : JADE);
                    g.text(font, fitted, sx + 15, b.y() + (b.h() - font.lineHeight) / 2, active ? GOLD_BRIGHT : hover ? JADE : TEXT);
                } else {
                    g.text(font, fitted, b.x() + (b.w() - textW) / 2, b.y() + (b.h() - font.lineHeight) / 2, active ? GOLD_BRIGHT : hover ? JADE : TEXT);
                }
            }
            int index = i;
            if (font.width(label) > b.w() - 8) offer("nav:" + i, b, () -> List.of(text(TAB_LABELS[index])), mx, my, null);
        }
    }

    /** Renders a live mouse-following 3D hero showcase and compact stats in the left rail below tabs. */
    private void drawHeroShowcase(GuiGraphicsExtractor g, SkillChoiceLayout layout,
            NetworkSetup.PlayerDataPayload data, int mx, int my, float slideOffsetY) {
        if (layout.topTabs() || data == null || minecraft == null || minecraft.player == null) return;
        Box lastTab = layout.tab(TABS.length - 1);
        int x = lastTab.x();
        int w = lastTab.w();
        int y = lastTab.bottom() + 6;
        int bottom = layout.panel().bottom() - 10;
        int h = bottom - y;
        if (w < 46 || h < 64) return;
        Box box = new Box(x, y, w, h);
        SkillChoiceTheme.plate(g, box, 0xFF5D7670, 0xC807141B);
        g.fill(x + 2, y + 1, x + w - 2, y + 2, 0x70C6A268);
        boolean showStats = h >= 98;
        int statsH = showStats ? 24 : 0;
        int modelH = h - statsH;
        // Pedestal highlight under hero feet
        g.fill(x + 6, y + modelH - 5, x + w - 6, y + modelH - 4, 0x4891D9CA);
        int scale = Math.clamp(Math.min(w - 8, modelH - 12) * 30 / 62, 14, 30);
        int slideY = Math.round(slideOffsetY);
        InventoryScreen.extractEntityInInventoryFollowsMouse(
                g, x + 2, y + 2 + slideY, x + w - 2, y + modelH - 2 + slideY, scale, 0.0625f, mx, my, minecraft.player);

        double ad = attrOrZero(ModAttributes.PHYSICAL_ATTACK.value().getDescriptionId());
        double ap = attrOrZero(ModAttributes.SPELL_POWER.value().getDescriptionId());
        double armor = attrOrZero(ModAttributes.PHYSICAL_DEFENSE.value().getDescriptionId());
        double mr = attrOrZero(ModAttributes.MAGIC_RESISTANCE.value().getDescriptionId());
        double as = attrOrZero(ModAttributes.ATTACK_SPEED.value().getDescriptionId());
        if (showStats) {
            int sy = y + modelH;
            g.fill(x + 4, sy, x + w - 4, sy + 1, 0x44C6A268);
            String line1 = text("screen.myriad.g1.hero_offense_short", Math.round(ad), Math.round(ap));
            String line2 = text("screen.myriad.g1.hero_defense_short", Math.round(armor), Math.round(mr));
            textIn(g, line1, x + 3, sy + 3, w - 6, GOLD);
            textIn(g, line2, x + 3, sy + 13, w - 6, JADE);
        }
        offer("hero:showcase", box, () -> List.of(
                text("character.myriad." + role),
                text("screen.myriad.g1.hero_stat_ad_ap", Math.round(ad), Math.round(ap)),
                text("screen.myriad.g1.hero_stat_def_mr", Math.round(armor), Math.round(mr)),
                text("screen.myriad.g1.hero_stat_as", String.format(java.util.Locale.ROOT, "%.2f", as)),
                text("screen.myriad.g1.hero_showcase_hint")), mx, my, null);
    }

    private static double attrOrZero(String key) {
        double v = ClientDataHolder.attrValue(key);
        return Double.isNaN(v) ? 0.0 : v;
    }

    private AbilitySkill drawSkills(GuiGraphicsExtractor g, SkillChoiceLayout layout, int mx, int my) {
        var data = ClientDataHolder.get();
        var candidates = FirstGroupSkills.candidates(data.characterId());
        var view = layout.viewport();
        AbilitySkill hoveredSkill = null;
        for (int row = 0; row < 4; row++) {
            int first = SkillChoiceLayout.firstIndex(row);
            int group = first / 2;
            Box category = layout.category(group);
            if (category.overlaps(view)) {
                int accent = switch (group) {
                    case 3 -> GOLD_BRIGHT;
                    case 2 -> JADE;
                    case 0 -> GOLD;
                    default -> 0xFF72C6DC;
                };
                g.fill(category.x(), category.y() + 2, category.right(), category.bottom() - 2, 0x7A09171E);
                g.fill(category.x(), category.y() + 2, category.x() + 2, category.bottom() - 2, accent);
                g.fill(category.x() + 2, category.y() + 2, category.right(), category.y() + 3, 0x4488A69E);
                g.fill(category.x() + 2, category.bottom() - 3, category.right(), category.bottom() - 2, 0x55060C10);
                String name = groupName(GROUPS[group]);
                String rule = text(group == 1 ? "screen.myriad.g1.both_short" : "screen.myriad.g1.one_short");
                int y = category.y() + (category.h() - 2 * LINE_HEIGHT) / 2;
                textIn(g, name, category.x() + 6, y, category.w() - 8, accent);
                textIn(g, rule, category.x() + 6, y + LINE_HEIGHT, category.w() - 8, MUTED);
            }
            for (int index = first; index <= first + 1; index++) {
                var skill = candidates.get(index);
                Box b = layout.card(index);
                actions.add(new Action(b, skill.getId(), ActionKind.ITEM, true));
                if (!b.overlaps(view)) continue;
                int rank = data.skillLevels().getOrDefault(skill.getId(), 0);
                int other = FirstGroupSkills.opposite(index);
                boolean locked = other >= 0 && data.skillLevels().getOrDefault(candidates.get(other).getId(), 0) > 0;
                boolean selected = selection.selected().equals(skill.getId());
                boolean hovered = layout.canHit(b, mx, my);
                boolean upgradeable = !locked && error(skill.getId()) == null;
                tile(g, Face.CARD, b, selected, rank > 0, locked, hovered, focused.equals(skill.getId()));
                Box icon = layout.skillIcon(index);
                int size = icon.w(), iconX = icon.x(), iconY = icon.y();
                SkillChoiceTheme.iconFrame(g, icon, rank > 0 || selected, locked);
                int inset = size >= 18 ? 2 : 1;
                SkillIcon.drawArtwork(g, font, iconX + inset, iconY + inset, Math.max(1, size - inset * 2), skill);
                if (other >= 0 && size >= 14) {
                    String branch = (index & 1) == 0 ? "A" : "B";
                    int badgeEdge = locked ? 0xFF42545B : (rank > 0 || selected ? GOLD : 0xFF6FA89E);
                    g.fill(iconX, iconY, iconX + 10, iconY + 10, badgeEdge);
                    g.fill(iconX + 1, iconY + 1, iconX + 9, iconY + 9, 0xF409171E);
                    g.text(font, branch, iconX + 2, iconY + 1, locked ? MUTED : GOLD_BRIGHT);
                }
                if (upgradeable && b.w() >= 48) {
                    float pulse = MenuMotion.breath(index * 0.7);
                    int dotA = Math.round(0x8A + pulse * 0x75);
                    int dx = b.right() - 7, dy = b.y() + 5;
                    SkillChoiceTheme.diamond(g, dx, dy, (dotA << 24) | (GOLD_BRIGHT & 0x00FFFFFF));
                }
                int start = iconX + size + 5;
                int textWidth = b.right() - 5 - start;
                if (textWidth > 0) {
                    int nameLimit = upgradeable ? Math.max(8, textWidth - 9) : textWidth;
                    if (b.h() >= 35) wrapped(g, SkillTooltipDescriptions.abilityName(skill), new Box(start, b.y() + 2, nameLimit, b.h() - 12), 2, locked ? MUTED : (selected ? GOLD_BRIGHT : GOLD));
                    else textIn(g, SkillTooltipDescriptions.abilityName(skill), start, b.y() + 4, nameLimit, locked ? MUTED : (selected ? GOLD_BRIGHT : GOLD));
                    String rankText = locked ? text("screen.myriad.g1.locked") : skill.isPassive() && !data.buffs().containsKey("g1_legacy_skill_budget")
                            ? SkillHoverDetails.passiveStatus(rank, data.level()) : rank + "/" + skill.maxRank();
                    int rankW = font.width(rankText);
                    textIn(g, rankText, start, b.bottom() - 11, textWidth, locked ? MUTED : (rank >= skill.maxRank() ? GOLD_BRIGHT : JADE));
                    int maxRank = skill.maxRank();
                    if (!locked && maxRank > 0 && maxRank <= 7) {
                        int pipStep = 5;
                        int pipsW = maxRank * pipStep - 1;
                        if (rankW + pipsW + 8 <= textWidth) {
                            int px = b.right() - 5 - pipsW;
                            int py = b.bottom() - 8;
                            for (int p = 0; p < maxRank; p++) {
                                boolean lit = p < rank;
                                g.fill(px + p * pipStep, py, px + p * pipStep + 4, py + 3, 0xFF071015);
                                g.fill(px + p * pipStep + 1, py + 1, px + p * pipStep + 3, py + 2,
                                        lit ? (selected || rank >= maxRank ? GOLD_BRIGHT : JADE) : 0xFF284148);
                            }
                        }
                    }
                }
                if (layout.canHit(icon, mx, my)) hoveredSkill = skill;
            }
        }
        return hoveredSkill;
    }

    private long attributeTotal() {
        return FirstGroupGrowth.ATTRIBUTES.stream().mapToLong(key -> ClientDataHolder.syncedCounter(ATTRIBUTE_PREFIX + key)).sum();
    }

    private int supplyCost(String id) {
        var data = ClientDataHolder.get();
        return data.training() && data.noGoldCost() ? 0 : TacticalSupplySystem.supplyPrice(id);
    }

    private static String nextAttributePrice(String key, int rank) {
        long price = FirstGroupGrowth.price(key, rank);
        return price == FirstGroupGrowth.PRICE_OVERFLOW ? text("message.myriad.g1.attribute_price_overflow")
                : text("screen.myriad.g1.attribute_next_price", price);
    }

    static double movementSpeedPerPoint(NetworkSetup.PlayerDataPayload data) {
        return data.attrs().getOrDefault(FirstGroupGrowth.MOVEMENT_SPEED_RATE_KEY, FirstGroupGrowth.OPENING_MOVEMENT_SPEED_GAIN);
    }

    private static String attributeDetail(String key, int rank) {
        if (key.equals(FirstGroupGrowth.ATTACK_SPEED)) {
            var data = ClientDataHolder.get();
            int selected = ClientDataHolder.syncedCounter(AttributeSpecializations.COUNTER_PREFIX + key);
            double gain = FirstGroupGrowth.nextAttackSpeedGain(CharacterType.byId(data.characterId()), data.level(), rank, selected);
            return text("screen.myriad.g1.attribute_attack_speed_next",
                    String.format(java.util.Locale.ROOT, "%.3f", gain));
        }
        if (key.equals(FirstGroupGrowth.MOVEMENT_SPEED)) {
            double perPoint = movementSpeedPerPoint(ClientDataHolder.get());
            return text("screen.myriad.g1.attribute_movement_speed_next",
                    String.format(java.util.Locale.ROOT, "%.4f", FirstGroupGrowth.nextMovementSpeedGain(rank, perPoint)));
        }
        if (key.equals("cooldown")) {
            int selected = ClientDataHolder.syncedCounter(AttributeSpecializations.COUNTER_PREFIX + key);
            return text("screen.myriad.g1.attribute_haste_current", AbilityFormulaText.amount(
                    AttributeSpecializations.skillHaste(rank, selected)));
        }
        return "";
    }

    List<String> attributeLines(String key) {
        var data = ClientDataHolder.get();
        String id = ATTRIBUTE_PREFIX + key;
        int rank = ClientDataHolder.syncedCounter(id);
        var lines = new ArrayList<String>();
        lines.add(text("screen.myriad.g1.attribute." + key));
        lines.add(text("screen.myriad.g1.attribute_rank", rank));
        if (key.equals("cooldown")) lines.add(text("screen.myriad.g1.attribute_effect.cooldown",
                AbilityFormulaText.amount(FirstGroupGrowth.HASTE_PER_POINT), AbilityRuntime.SKILL_HASTE_REFERENCE,
                AbilityRuntime.MIN_POSITIVE_COOLDOWN));
        else if (!key.equals(FirstGroupGrowth.ATTACK_SPEED)) lines.add(text("screen.myriad.g1.attribute_effect." + key));
        String detail = attributeDetail(key, rank);
        if (!detail.isEmpty()) lines.add(detail);
        lines.add(nextAttributePrice(key, rank));
        var options = AttributeSpecializations.choices(key);
        if (!options.isEmpty()) lines.add(text("screen.myriad.specialization.rules",
                AttributeSpecializations.UNLOCK_RANK, AttributeSpecializations.UPGRADE_RANK));
        int selected = ClientDataHolder.syncedCounter(AttributeSpecializations.COUNTER_PREFIX + key);
        for (var option : options) {
            lines.add(text(option.nameKey()) + " · " + specializationEffect(option)
                    + (selected == option.choice ? " · " + text("screen.myriad.specialization.active") : ""));
        }
        if (data.training() && data.noGoldCost()) lines.add(text("screen.myriad.g1.attribute_free"));
        String reason = error(id);
        if (reason != null && !reason.equals("message.myriad.g1.attribute_price_overflow")) lines.add(text(reason));
        lines.add(text("screen.myriad.g1.attribute_click_hint"));
        return lines;
    }

    private static String specializationEffect(Option option) {
        return text(option.nameKey() + ".effect", specializationNumber(option.initial), specializationNumber(option.improved));
    }

    private static String specializationNumber(double value) {
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private void drawAttributes(GuiGraphicsExtractor g, SkillChoiceLayout layout, int mx, int my) {
        var view = layout.viewport();
        int bannerY = view.y() + 1 - scroll;
        g.fill(view.x(), bannerY, view.right(), bannerY + 17, 0x860A1820);
        g.fill(view.x(), bannerY, view.right(), bannerY + 1, 0x58C6A268);
        g.fill(view.x(), bannerY + 16, view.right(), bannerY + 17, 0x66060D12);
        SkillChoiceTheme.diamond(g, view.x() + 7, bannerY + 8, GOLD);
        textIn(g, text("screen.myriad.g1.attribute_budget_compact", attributeTotal()), view.x() + 15, bannerY + 4, view.w() - 20, GOLD_BRIGHT);
        for (int i = 0; i < FirstGroupGrowth.ATTRIBUTES.size(); i++) {
            String key = FirstGroupGrowth.ATTRIBUTES.get(i);
            String id = ATTRIBUTE_PREFIX + key;
            var row = layout.attributeRow(i, scroll);
            var icon = layout.attribute(i, scroll);
            actions.add(new Action(icon, id, ActionKind.ITEM, true));
            if (!row.overlaps(view)) continue;
            int rank = ClientDataHolder.syncedCounter(id);
            boolean selected = selection.selected().equals(id);
            boolean hovered = layout.canHit(icon, mx, my) || layout.canHit(row, mx, my);
            tile(g, Face.ROW, row, selected, rank > 0, false, hovered, focused.equals(id));
            SkillChoiceTheme.iconFrame(g, icon, rank > 0 || selected, false);
            CultivationIcons.attribute(g, key, icon.inset(icon.w() >= 18 ? 2 : 1));
            var details = layout.attributeDetails(i, scroll);
            String name = text("screen.myriad.g1.attribute." + key);
            String acquired = text("screen.myriad.g1.attribute_rank", rank);
            int acquiredWidth = font.width(acquired);
            boolean sameLine = font.width(name) + acquiredWidth + 14 <= details.w();
            textIn(g, name, details.x(), details.y() + 1, details.w(), selected ? GOLD_BRIGHT : GOLD);
            int lineY = details.y() + LINE_HEIGHT;
            if (sameLine) textIn(g, acquired, details.right() - acquiredWidth, details.y() + 1, acquiredWidth, JADE);
            else {
                textIn(g, acquired, details.x(), lineY, details.w(), JADE);
                lineY += LINE_HEIGHT;
            }
            var options = AttributeSpecializations.choices(key);
            boolean showSpecializations = !options.isEmpty() && rank >= AttributeSpecializations.UNLOCK_RANK;
            int reserved = showSpecializations ? 17 : 0;
            int quoteLines = Math.max(1, (details.bottom() - reserved - lineY + 2) / LINE_HEIGHT);
            String quote = nextAttributePrice(key, rank);
            wrapped(g, quote, new Box(details.x(), lineY, details.w(), quoteLines * LINE_HEIGHT), quoteLines, GOLD_COIN);
            if (!showSpecializations && sameLine && quoteLines > 1 && font.width(quote) <= details.w()) {
                String detail = attributeDetail(key, rank);
                if (!detail.isEmpty()) {
                    textIn(g, detail, details.x(), details.bottom() - font.lineHeight, details.w(), MUTED);
                } else if (!options.isEmpty() && details.h() >= 38) {
                    int barW = Math.min(116, details.w() - 4);
                    float ratio = Math.clamp(rank / (float) Math.max(1, AttributeSpecializations.UNLOCK_RANK), 0f, 1f);
                    SkillChoiceTheme.progressBar(g, details.x(), details.bottom() - 6, barW, 4, ratio, 0xFF3E9C8B, 0xFF9AF0D6);
                }
            }
            if (showSpecializations) {
                int chosen = ClientDataHolder.syncedCounter(AttributeSpecializations.COUNTER_PREFIX + key);
                for (var option : options) {
                    var control = layout.specializationButton(details, option.choice);
                    String action = option.actionId();
                    boolean active = chosen == option.choice;
                    String optionName = text(option.nameKey());
                    String label = active && rank >= AttributeSpecializations.UPGRADE_RANK ? optionName + " II" : optionName;
                    button(g, new Action(control, action, ActionKind.SPECIALIZATION, true),
                            label, active || error(action) == null, active, layout, mx, my);
                    offer(action, control, () -> List.of(optionName, specializationEffect(option),
                            text(active ? "screen.myriad.specialization.active" : chosen != 0
                                    ? "screen.myriad.specialization.chosen" : "screen.myriad.specialization.choose")),
                            mx, my, view);
                }
            }
            offer(id + ":tile", icon, () -> attributeLines(key), mx, my, view);
        }
    }

    private void drawSupplies(GuiGraphicsExtractor g, SkillChoiceLayout layout, int mx, int my) {
        int index = 0;
        var view = layout.viewport();
        for (String id : TacticalSupplySystem.supplyIds()) {
            var row = layout.supply(index, scroll);
            var buy = layout.supplyAction(index++, scroll);
            var action = new Action(buy, id, ActionKind.SUPPLY, true);
            if (!row.overlaps(view)) {
                actions.add(action);
                continue;
            }
            boolean affordable = error(id) == null;
            boolean rowHover = layout.canHit(row, mx, my);
            tile(g, Face.ROW, row, false, false, !affordable, rowHover, focused.equals(id));
            Box iconBox = new Box(row.x() + 5, row.y() + 4, 22, 22);
            SkillChoiceTheme.iconFrame(g, iconBox, affordable, !affordable);
            CultivationIcons.supply(g, id, iconBox.inset(2));
            int owned = supplyOwnedCount(id);
            if (owned > 0) {
                String countText = "×" + owned;
                int cw = font.width(countText);
                g.fill(iconBox.right() - cw - 2, iconBox.bottom() - 9, iconBox.right() - 1, iconBox.bottom() - 1, 0xCC071016);
                g.text(font, countText, iconBox.right() - cw - 1, iconBox.bottom() - 8, GOLD_BRIGHT);
            }
            int titleX = row.x() + 33;
            int titleW = Math.max(1, buy.x() - titleX - 5);
            String keyCap = TacticalBeltOverlay.keyCap(supplyKey(id));
            String meta = keyCap.isEmpty()
                    ? (owned > 0 ? text("screen.myriad.g1.supply_owned", owned) : "")
                    : (owned > 0 ? text("screen.myriad.g1.supply_belt_owned", keyCap, owned)
                            : text("screen.myriad.g1.supply_belt_key", keyCap));
            if (!meta.isEmpty() && row.h() >= 24) {
                textIn(g, text("item.myriad." + id), titleX, row.y() + 4, titleW, affordable ? GOLD_BRIGHT : MUTED);
                textIn(g, meta, titleX, row.y() + 16, titleW, owned > 0 ? JADE : MUTED);
            } else {
                wrapped(g, text("item.myriad." + id), new Box(titleX, row.y(), titleW, row.h()), 2, affordable ? GOLD_BRIGHT : MUTED);
            }
            button(g, action, text("screen.myriad.g1.buy", supplyCost(id)), affordable, affordable && rowHover, layout, mx, my);
            offer(id + ":supply", row, () -> {
                var lines = new ArrayList<String>();
                lines.add(text("item.myriad." + id));
                lines.add(TacticalSupplySystem.supplyDescription(id).getString());
                if (!keyCap.isEmpty()) lines.add(text("screen.myriad.g1.supply_belt_tip", keyCap));
                lines.add(text("screen.myriad.g1.buy", supplyCost(id)));
                String reason = error(id);
                if (reason != null) lines.add(text(reason));
                return lines;
            }, mx, my, view);
        }
    }

    int supplyOwnedCount(String id) {
        if (minecraft == null || minecraft.player == null) return 0;
        var offer = TacticalSupplySystem.offer(id);
        return offer == null ? 0 : TacticalBeltClient.countItem(minecraft.player, offer.item().get());
    }

    static KeyMapping supplyKey(String id) {
        return switch (id) {
            case "blood_pill", "mana_pill" -> MyriadClient.KEY_SUPPLY_POTION;
            case "scout_totem", "true_sight_charm" -> MyriadClient.KEY_SUPPLY_VISION;
            case "spirit_snare" -> MyriadClient.KEY_SUPPLY_TRAP;
            default -> null;
        };
    }

    private void drawHint(GuiGraphicsExtractor g, SkillChoiceLayout layout, String key) {
        var body = layout.body();
        wrapped(g, text(key), new Box(body.x(), layout.footerDividerY() + 3, body.w(), layout.primary().h()), 2, MUTED);
    }

    private void drawSelected(GuiGraphicsExtractor g, SkillChoiceLayout layout, int mx, int my) {
        String id = selection.selected();
        if (id.isEmpty()) {
            drawHint(g, layout, page == SKILLS ? "screen.myriad.g1.icon_hint" : "screen.myriad.g1.attribute_hint");
            return;
        }
        String name;
        String label;
        String reason = error(id);
        String hint = "";
        if (page == SKILLS) {
            var skill = FirstGroupSkills.byId(id);
            if (skill == null || !skill.role().equals(role)) return;
            int rank = ClientDataHolder.get().skillLevels().getOrDefault(id, 0);
            name = SkillTooltipDescriptions.abilityName(skill);
            if (rank >= skill.maxRank()) label = text("screen.myriad.g1.maxed");
            else if (skill.isPassive() && !ClientDataHolder.get().buffs().containsKey("g1_legacy_skill_budget"))
                label = rank == 0 ? text("screen.myriad.hover.choose_passive") : SkillHoverDetails.passiveStatus(rank, ClientDataHolder.get().level());
            else if (skill.baseAvailable()) label = text("screen.myriad.hover.reinforce");
            else label = text(rank == 0 ? "screen.myriad.g1.learn" : "screen.myriad.g1.rank_up");
            if (reason != null) hint = switch (reason) {
                case "message.myriad.g1.branch_locked" -> text("screen.myriad.hover.other_branch");
                case "message.myriad.no_skill_points" -> text("screen.myriad.hover.no_points");
                case "message.myriad.g1.level_gate" -> text("screen.myriad.hover.level_gate");
                default -> "";
            };

        } else {
            String key = id.substring(ATTRIBUTE_PREFIX.length());
            name = text("screen.myriad.g1.attribute." + key);
            var data = ClientDataHolder.get();
            long price = FirstGroupGrowth.price(key, ClientDataHolder.syncedCounter(id));
            if (data.training() && data.noGoldCost()) label = text("screen.myriad.g1.buy", 0);
            else if (price == FirstGroupGrowth.PRICE_OVERFLOW) label = text("screen.myriad.g1.attribute_price_limit");
            else label = text("screen.myriad.g1.buy", price);
            offer(id + ":selected", layout.selectedLabel(), () -> attributeLines(key), mx, my, null);
        }
        var confirm = page == SKILLS ? layout.skillConfirm() : layout.primary();
        var nameBox = layout.selectedLabel(confirm);
        String selected = text("screen.myriad.g1.selected", name);
        if (!hint.isEmpty() && font.width(selected) <= nameBox.w() && font.width(hint) <= nameBox.w()) {
            g.text(font, selected, nameBox.x(), nameBox.y(), GOLD);
            g.text(font, hint, nameBox.x(), nameBox.y() + font.lineHeight + 1, MUTED);
        } else {
            wrapped(g, selected, nameBox, 2, GOLD);
        }
        button(g, new Action(confirm, "confirm", ActionKind.CONFIRM, false),
                pending() ? text("screen.myriad.g1.wait_server") : label, reason == null, true, layout, mx, my);
    }

    private List<TextLine> wrapLines(List<String> description, int width) {
        var wrapped = new ArrayList<TextLine>();
        for (int i = 0; i < description.size(); i++) {
            for (var line : font.split(Component.literal(description.get(i)), Math.max(1, width))) {
                wrapped.add(new TextLine(line, i == 0 ? GOLD : JADE));
            }
        }
        return wrapped;
    }

    private void drawTooltip(GuiGraphicsExtractor g) {
        if (nextTooltip == null) {
            tooltip = null;
            tooltipLayout = null;
            tooltipScroll = 0;
            return;
        }
        if (tooltip == null || !tooltip.id.equals(nextTooltip.id)) tooltipScroll = 0;
        tooltip = nextTooltip;
        Box anchor = tooltip.anchor;
        int widest = 0, total = 0;
        for (String line : tooltip.lines) {
            int measured = font.width(line);
            widest = Math.max(widest, measured);
            total += measured;
        }
        int balanced = (int) Math.ceil(Math.sqrt(total * font.lineHeight * 1.7)) + 14;
        int preferred = Math.clamp(Math.min(widest + 14, balanced), 48, 240);
        var wrapped = wrapLines(tooltip.lines, SkillChoiceTooltipLayout.width(width, anchor, preferred) - 14);
        tooltipLayout = SkillChoiceTooltipLayout.create(width, height, anchor, wrapped.size(), tooltipScroll, preferred, layout().footerDividerY() - 3);
        tooltipScroll = tooltipLayout.scroll();
        var box = tooltipLayout.box();
        g.nextStratum();
        SkillChoiceTheme.tooltipPanel(g, box);
        g.nextStratum();
        g.enableScissor(box.x() + 2, box.y() + 2, box.right() - 2, box.bottom() - 2);
        int end = Math.min(wrapped.size(), tooltipScroll + tooltipLayout.visibleLines());
        for (int i = tooltipScroll; i < end; i++) {
            var line = wrapped.get(i);
            int ly = box.y() + 6 + (i - tooltipScroll) * SkillChoiceTooltipLayout.LINE_HEIGHT;
            g.text(font, line.text, box.x() + 7, ly, line.color);
            if (i == 0 && tooltipScroll == 0 && end > 1) {
                g.fill(box.x() + 7, ly + 10, box.right() - 7, ly + 11, 0x56C8A268);
            }
        }
        if (tooltipLayout.maximum() > 0) {
            textIn(g, text("screen.myriad.g1.tooltip_scroll", tooltipScroll + 1, end, wrapped.size()),
                    box.x() + 7, box.bottom() - 12, box.w() - 14, MUTED);
        }
        g.disableScissor();
    }
}
