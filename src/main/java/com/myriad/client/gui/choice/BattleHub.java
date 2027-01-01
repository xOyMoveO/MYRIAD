package com.myriad.client.gui.choice;

import static com.myriad.client.hud.CombatHudOverlay.skillCap;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.client.gui.CultivationIcons;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.UiSounds;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.lobby.HeroJournal;
import com.myriad.client.gui.lobby.HeroStage;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.lobby.TrainScreen;
import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.polish.PolishMotion;
import com.myriad.client.hud.SkillHoverDetails;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.hud.TacticalBeltOverlay;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.state.MatchScene;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.ProgressAction;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.world.entity.ai.attributes.Attributes;

import static com.myriad.client.gui.astral.Astral.*;

/** Three related views use the same live snapshot, learning rules and single in-flight transaction. */
final class BattleHub {
    static final int FULL = -2, PREPARE = -1;
    private static final String[] GROUPS = {"passive", "regular", "main", "ultimate"};
    private static final String[] TABS = {"screen.myriad.g1.tab_skills", "screen.myriad.g1.tab_attributes",
            "screen.myriad.shop.tab_supply"};
    private static final String ATTR = ProgressAction.ATTRIBUTE;
    private final FirstGroupScreen screen;
    private final List<Target> targets = new ArrayList<>();
    private final SkillChoiceInteraction interaction = new SkillChoiceInteraction();
    private final HeroStage heroStage = new HeroStage();
    private final long openedAtMs = MenuMotion.nowMs();
    private final int mode;
    private int page, mx, my, offset, maxOffset;
    private float smoothOffset, smoothTab = -1f;
    private long lastFrameMs;
    private String focused = "", hovered = "", lastClick = "", role = "", detailId = "";
    private NexusLayout layout;
    private PlayerDataPayload data;
    private PlayerDataPayload quotedData;
    private HeroJournal.BattlePlan quotedPlan;
    private com.myriad.network.payload.UiFeedbackPayload.ShopAccess quotedAccess;
    private BuildSteps quote;

    private BuildSteps preview() {
        var plan = BuildPanel.current(role);
        var access = com.myriad.client.UiFeedback.shopAccess();
        if (data != quotedData || plan != quotedPlan || !access.equals(quotedAccess)) {
            quotedData = data;
            quotedPlan = plan;
            quotedAccess = access;
            quote = BuildPanel.preview(data);
        }
        return quote;
    }
    private Font font;

    private record Target(String id, Box box) {}

    BattleHub(FirstGroupScreen screen, int page, int mode) {
        this.screen = screen;
        this.page = page;
        if (mode == FULL) FirstGroupScreen.remember(page);
        this.mode = mode;
    }

    boolean preparing() { return mode == PREPARE; }

    void resetInput() {
        targets.clear();
        interaction.clearPair();
        lastClick = "";
    }

    boolean fullMode(){return mode==FULL;}
    boolean click(double x, double y, boolean twice,boolean shift) {
        if (layout == null) return false;
        for (var target : targets) {
            if (target.box.contains(layout.localX(x), layout.localY(y))) {
                focused = "";
                if (screen.application.running() && !target.id.equals("close")) return true;
                if (shift && mode == FULL && target.id.startsWith(ATTR)) {
                    interaction.reset();
                    interaction.select(target.id, false, false);
                    if (FirstGroupScreen.error(target.id) == null)
                        Minecraft.getInstance().gui.setScreen(new HubOrder(screen, data, target.id, true));
                    return true;
                }
                boolean duplicate = SkillChoiceInteraction.sameActionTwice(lastClick, target.id, twice);
                lastClick = target.id;
                perform(target.id, duplicate, false);
                return true;
            }
        }
        interaction.clearPair();
        lastClick = "";
        return false;
    }

    boolean key(KeyEvent event) {
        if (mode == FULL && !targets.isEmpty() && (event.isLeft() || event.isRight() || event.isUp() || event.isDown())) {
            var cards = targets.stream().map(Target::id).filter(id -> id.startsWith(ATTR)
                    || FirstGroupSkills.byId(id) != null || TacticalSupplySystem.isSupply(id)).toList();
            if (cards.isEmpty()) return false;
            int index = cards.indexOf(focused);
            if (index < 0) index = Math.max(0, cards.indexOf(interaction.selected()));
            int columns = page == 2 ? 1 : 2;
            int delta = event.isLeft() ? -1 : event.isRight() ? 1 : event.isDown() ? columns : -columns;
            focused = cards.get(Math.clamp(index + delta, 0, cards.size() - 1));
            interaction.clearPair();
            interaction.select(focused, false, false);
            lastClick = "";
            return true;
        }
        if (event.key() == InputConstants.KEY_TAB && !targets.isEmpty()) {
            var ids = targets.stream().map(Target::id).toList();
            focused = ids.get(SkillChoiceInteraction.stepFocus(ids, focused, event.hasShiftDown()));
            interaction.clearPair();
            return true;
        }
        if (event.key() == InputConstants.KEY_PAGEDOWN || event.key() == InputConstants.KEY_PAGEUP)
            return scroll(event.key() == InputConstants.KEY_PAGEDOWN ? -3 : 3);
        return false;
    }

    boolean scroll(double direction) {
        offset = Math.clamp(offset - (int) Math.round(direction * 22), 0, maxOffset);
        return true;
    }

    void activate() {
        if (targets.stream().anyMatch(t -> t.id.equals(focused))) perform(focused, false, true);
    }

    private void perform(String id, boolean twice, boolean keyboard) {
        var mc = Minecraft.getInstance();
        if (screen.application.running() && !id.equals("close")) return;
        if (!id.equals("apply")) screen.application.dismiss();
        // Commands belong to the object actually painted on the right. A new selection needs a new frame.
        if (mode == FULL && (id.equals("confirm") || id.equals("more")) &&
                (interaction.selected().isEmpty() || !interaction.selected().equals(detailId))) return;
        if (id.startsWith("tab.")) {
            UiSounds.confirm.run();
            page = Integer.parseInt(id.substring(4));
            if (mode == FULL) FirstGroupScreen.remember(page);
            interaction.reset();
            offset = 0;
            resetInput();
            return;
        }
        switch (id) {
            case "build", "apply" -> {
                if (!twice && BuildPanel.available(data) && !FirstGroupScreen.progressGate().pending()) {
                    interaction.clearPair();
                    if (id.equals("apply")) screen.application.start(data);
                    else mc.gui.setScreen(new BuildPanel(screen, data));
                }
            }
            case "orders" -> mc.gui.setScreen(new HubOrder(screen,data,"",false));
            case "more" -> {
                String selection = interaction.selected();
                if (selection.startsWith(ATTR) && FirstGroupScreen.error(selection) == null) {
                    interaction.clearPair();
                    if (keyboard) focused = selection;
                    mc.gui.setScreen(new HubOrder(screen, data, selection, true));
                }
            }
            case "close" -> screen.onClose();
            case "full" -> mc.setScreenAndShow(FirstGroupScreen.full());
            case "quick" -> { if (MatchScene.preparing()) mc.setScreenAndShow(FirstGroupScreen.quick()); }
            case "train" -> mc.setScreenAndShow(new TrainScreen(screen));
            case "archive" -> mc.setScreenAndShow(new HeroArchiveScreen(screen));
            default -> {
                if (data == null || MatchScene.cinematic() || (preparing() && !MatchScene.preparing())) return;
                boolean confirm = id.equals("confirm");
                String action = confirm ? interaction.selected() : id;
                if (action.isEmpty()) return;
                boolean available = FirstGroupScreen.error(action) == null;
                if (mode == FULL && !confirm) {
                    boolean pair = !keyboard && interaction.pair(id, System.nanoTime());
                    if (!interaction.select(id, pair, available)) {
                        if (keyboard && available) focused = "confirm";
                        UiSounds.confirm.run();
                        return;
                    }
                } else if (!available || twice) return;
                if(mode==FULL && HubOrder.exclusive(data,action)){
                    interaction.clearPair();
                    if (keyboard) focused = action;
                    mc.gui.setScreen(new HubOrder(screen,data,action,false));
                    return;
                }
                FirstGroupScreen.send(data, action);
                interaction.clearPair();
                if (mode >= 0) screen.onClose();
            }
        }
    }

    private static String text(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }
    private static String label(String key, Object... args) { return text("screen.myriad.nexus." + key, args); }

    void draw(GuiGraphicsExtractor g, Font font, int x, int y, PlayerDataPayload snapshot) {
        this.font = font;
        data = snapshot;
        if (data != null && !role.equals(data.characterId())) {
            role = data.characterId();
            interaction.reset();
            resetInput();
            focused = "";
        }
        targets.clear();
        String previousHover = hovered;
        hovered = "";
        layout = NexusLayout.create(screen.width, screen.height, preparing(), mode >= 0);
        mx = layout.localX(x);
        my = layout.localY(y);
        long nowMs = MenuMotion.nowMs();
        float dt = lastFrameMs == 0L ? 0.016f : Math.clamp((nowMs - lastFrameMs) / 1000f, 0.001f, 0.1f);
        lastFrameMs = nowMs;
        if (MenuMotion.reducedMotion() || mode == FULL && PolishMotion.reduced()) {
            smoothOffset = offset;
            smoothTab = page;
        } else {
            smoothOffset += (offset - smoothOffset) * Math.min(1f, dt * 16f);
            if (Math.abs(smoothOffset - offset) < 0.35f) smoothOffset = offset;
            if (smoothTab < 0f) smoothTab = page;
            else smoothTab += (page - smoothTab) * Math.min(1f, dt * 15f);
        }
        float openP = mode == FULL && PolishMotion.reduced() ? 1 : MenuMotion.openProgress(openedAtMs);
        int scrimAlpha = Math.round((mode == FULL ? 0x99 : 0x56) * openP);
        g.fill(0, 0, screen.width, screen.height, (scrimAlpha << 24) | 0x051020);
        g.pose().pushMatrix();
        // Full-view confirmation hit targets stay aligned from the first frame.
        float dy = mode == FULL ? 0 : MenuMotion.openOffsetY(openedAtMs);
        g.pose().translate(layout.x(), layout.y() + dy);
        g.pose().scale(layout.scale());
        if (data == null || !FirstGroupSkills.active(role)) {
            panel(g, 0, 0, layout.w(), layout.h());
            center(g, text("screen.myriad.g1.loading"), 0, layout.h() / 2, layout.w(), MUTED);
        } else if (preparing()) quick(g);
        else if (mode >= 0) branch(g);
        else full(g);
        g.pose().popMatrix();
        if (!hovered.isEmpty() && !previousHover.equals(hovered)) UiSounds.hover.run();
    }

    private String fit(String value, int width) {
        if (font.width(value) <= width) return value;
        return font.plainSubstrByWidth(value, Math.max(0, width - font.width("…"))) + "…";
    }
    private void line(GuiGraphicsExtractor g, String value, int x, int y, int width, int color) {
        if (width <= 0) return;
        if (font.width(value) <= width) g.text(font, value, x, y, color);
        else Astral.label(g, Component.literal(value), x + width / 2, y + 4, width, 1, color);
    }
    private void center(GuiGraphicsExtractor g, String value, int x, int y, int width, int color) {
        String shown = fit(value, width);
        g.text(font, shown, x + (width - font.width(shown)) / 2, y, color);
    }
    private void heading(GuiGraphicsExtractor g, String title, int x, int y) {
        image(g, "mark", x - 2, y - 2, 30, 30);
        g.pose().pushMatrix();
        g.pose().translate(x + 32, y + 5);
        g.pose().scale(1.55f);
        g.text(font, Astral.heading(Component.literal(title)), 0, 0, GOLD);
        g.pose().popMatrix();
    }

    private void frame(GuiGraphicsExtractor g, String id, Box box, boolean active, boolean selected) {
        if (mode != FULL || active) targets.add(new Target(id, box));
        boolean hot = box.contains(mx, my);
        if (hot) hovered = id;
        boolean focus = focused.equals(id);
        boolean down = hot && Minecraft.getInstance().mouseHandler.isLeftPressed();
        // The quick preparation and in-combat branch picker keep their original surfaces.
        if (mode == FULL) {
            Face face = switch (id) {
                case "confirm", "quick" -> Face.PRIMARY;
                case "close" -> Face.BACK;
                case "more" -> Face.COMPACT;
                default -> {
                    if (id.startsWith("tab.")) yield Face.TAB;
                    if (id.startsWith(AttributeSpecializations.ACTION_PREFIX)) yield Face.COMPACT;
                    if (id.startsWith(ATTR) || FirstGroupSkills.byId(id) != null) yield Face.CARD;
                    if (TacticalSupplySystem.isSupply(id)) yield Face.CARD;
                    yield Face.SECONDARY;
                }
            };
            ButtonSkin.draw(g, face, box.x(), box.y(), box.w(), box.h(), active, hot,
                    selected && face != Face.PRIMARY, down, focus);
            return;
        }
        // Card content needs the full width. Reserve the ornamental side jewels for command buttons.
        if (id.startsWith(ATTR) || FirstGroupSkills.byId(id) != null || TacticalSupplySystem.isSupply(id)) {
            int x = box.x(), y = box.y(), right = box.right(), bottom = box.bottom();
            int edge = focus ? WHITE : selected || hot ? JADE : active ? 0xFFA8926D : 0xFF536780;
            int top = !active ? 0xFF0E1D2D : down ? 0xFF0B3B4D : selected ? 0xFF197881 : hot ? 0xFF225064 : 0xFF162F48;
            int base = selected ? 0xFF0B3946 : 0xFF061324;
            g.fillGradient(x + 1, y + 1, right - 1, bottom - 1, top, base);
            g.fill(x + 4, y, right - 4, y + 1, edge);
            g.fill(x + 4, bottom - 1, right - 4, bottom, edge);
            g.fill(x, y + 4, x + 1, bottom - 4, edge);
            g.fill(right - 1, y + 4, right, bottom - 4, edge);
            for (int i=1; i<4; i++) {
                g.fill(x + i, y + 4 - i, x + i + 1, y + 5 - i, edge);
                g.fill(right - i - 1, y + 4 - i, right - i, y + 5 - i, edge);
                g.fill(x + i, bottom - 5 + i, x + i + 1, bottom - 4 + i, edge);
                g.fill(right - i - 1, bottom - 5 + i, right - i, bottom - 4 + i, edge);
            }
            if (focus || selected) g.fill(x + 4, y + 1, right - 4, y + 2, GOLD);
        } else button(g, box.x(), box.y(), box.w(), box.h(), active, hot, selected, down, focus);
    }
    private void action(GuiGraphicsExtractor g, String id, Box box, String title, boolean active, boolean main) {
        frame(g, id, box, active, main);
        int room = box.w() - Math.min(box.w() / 3, box.h() * 4 / 3);
        Astral.label(g, Component.literal(title), box.x() + box.w() / 2, box.y() + box.h() / 2,
                room, 1, active ? WHITE : MUTED);
    }

    private boolean suggests(String key) {
        return BuildPanel.available(data) ? BuildPanel.current(role).suggests(key) : HeroJournal.recommends(role, key);
    }

    private void buildActions(GuiGraphicsExtractor g, int left, int y, int width) {
        boolean ready = !screen.application.running() && !FirstGroupScreen.progressGate().pending();
        var plan = BuildPanel.current(role);
        action(g, "build", new Box(left, y, width - 78, 21), BuildPanel.label(plan).getString(), ready, false);
        String apply = data.training() && data.noGoldCost() ? "apply_skills" : "apply";
        action(g, "apply", new Box(left + width - 74, y, 74, 21), BuildPanel.t(apply).getString(), ready, true);
    }

    private void quick(GuiGraphicsExtractor g) {
        panel(g, 0, 0, layout.w(), layout.h());
        if (BuildPanel.available(data)) {
            HubOrder.observe(data);
            buildActions(g, 16, 13, 238);
        } else heading(g, label("prepare"), 15, 12);
        var lobby = com.myriad.client.LobbyClient.snapshot();
        int ticks = MatchScene.remainingTicks();
        int duration = com.myriad.network.payload.MatchScenePayload.shopTicks(
                lobby == null ? 0 : lobby.seats().size());
        line(g, label("unlock"), 263, 21, 75, MUTED);
        g.pose().pushMatrix();
        g.pose().translate(337, 14);
        g.pose().scale(2f);
        int tenths = Math.ceilDiv(ticks, 2);
        g.text(font, digits(Component.literal((tenths / 10) + "." + (tenths % 10))), 0, 0, ticks <= 60 ? RED : GOLD);
        g.pose().popMatrix();
        g.fill(20, 49, 376, 53, 0xFF020E18);
        g.fill(21, 50, 21 + 354 * Math.min(ticks, duration) / duration, 52, JADE);
        line(g, label("passive"), 19, 77, 64, GOLD);
        line(g, label("skill"), 19, 129, 64, GOLD);
        line(g, label("points", data.skillPoints()), 19, 143, 64, JADE);
        line(g, label("attribute"), 19, 187, 64, GOLD);
        line(g, text("hud.myriad.combat.gold", data.gold()), 19, 202, 64, GOLD);
        for (int i = 0; i < 2; i++) skill(g, layout.quickItem(0, i), i, true);
        // Both main branches cost a point at level one, alongside Q and W.
        for (int i = 0; i < 4; i++) skill(g, layout.quickItem(1, i), 2 + i, true);
        for (int i = 0; i < FirstGroupGrowth.ATTRIBUTES.size(); i++) {
            String key = FirstGroupGrowth.ATTRIBUTES.get(i);
            String id = ATTR + key;
            Box cell = layout.quickItem(2, i);
            boolean active = FirstGroupScreen.error(id) == null;
            frame(g, id, cell, active, active && suggests(key));
            attributeIcon(g, key, new Box(cell.x() + (cell.w() - 18) / 2, cell.y() + 3, 18, 18));
            center(g, text("screen.myriad.g1.attribute." + key), cell.x() + 2, cell.y() + 23, cell.w() - 4, active ? WHITE : MUTED);
            center(g, cost(id), cell.x() + 2, cell.y() + 35, cell.w() - 4, active ? GOLD : MUTED);
        }
        String focus = !focused.isEmpty() ? focused : hovered;
        String hint = FirstGroupScreen.feedback();
        if (hint == null && (focus.startsWith(ATTR) || FirstGroupSkills.byId(focus) != null))
            hint = FirstGroupScreen.error(focus);
        g.fill(20, 231, 376, 232, 0x776E644D);
        if (screen.application.visible()) {
            line(g, screen.application.amount().getString(), 19, 239, 148, JADE);
            line(g, screen.application.status().getString(), 19, 253, 148, GOLD);
        } else if (BuildPanel.available(data) && hint == null) {
            var quote = preview();
            line(g, text("myriad.ui.quote", quote.actions().size(), quote.cost(),
                    quote.pointsLeft(data.skillPoints(), data.buffs().containsKey("g1_legacy_skill_budget"))), 19, 239, 148, JADE);
            var next = quote.obstacle();
            line(g, next == null ? label("tap") : next.getString(), 19, 253, 148, next == null ? MUTED : GOLD);
        } else line(g, hint == null ? label("tap") : text(hint), 19, 247, 148, hint == null ? MUTED : GOLD);
        action(g, "full", new Box(175, 239, 94, 25), label("full"), true, false);
        action(g, "close", new Box(276, 239, 100, 25), label("done"), true, true);
    }

    private void branch(GuiGraphicsExtractor g) {
        panel(g, 0, 0, layout.w(), layout.h());
        heading(g, label("branch"), 11, 7);
        action(g, "close", new Box(layout.w() - 35, 10, 23, 19), "×", true, false);
        for (int i = 0; i < 2; i++)
            skill(g, NexusLayout.cell(12, 43, layout.w() - 24, 44, 5, 2, i), mode + i, true);
        String id = focused.isEmpty() ? hovered : focused;
        var skill = FirstGroupSkills.byId(id);
        String reason = skill == null ? null : FirstGroupScreen.error(id);
        String help = reason != null ? text(reason) : skill == null ? label("tap") : SkillTooltipDescriptions.previewSummary(skill);
        var rows = font.split(SkillTextFormatter.format(help, MUTED), layout.w() - 28);
        for (int i = 0; i < Math.min(2, rows.size()); i++) g.text(font, rows.get(i), 14, 94 + 11 * i, MUTED);
    }

    private void skill(GuiGraphicsExtractor g, Box box, int index, boolean direct) {
        var skill = FirstGroupSkills.node(role, index);
        String id = skill.getId();
        int rank = data.skillLevels().getOrDefault(id, 0);
        String reason = FirstGroupScreen.error(id);
        boolean active = reason == null;
        boolean suggested = active && (mode!=FULL || com.myriad.client.state.ClientPreferences.Option.HUB_SUGGEST.on()) && suggests(id);
        boolean selected = direct ? rank > 0 : interaction.selected().equals(id);
        frame(g, id, box, !direct || active, selected);
        boolean compact = box.w() < 86;
        int iconSize = Math.min(box.h() - 8, compact ? 22 : 32);
        int iconX = box.x() + 5;
        int iconY = compact ? box.y() + 4 : box.y() + (box.h() - iconSize) / 2;
        SkillIcon.drawArtwork(g, font, iconX, iconY, iconSize, skill);
        int tx = iconX + iconSize + 4;
        int available = box.right() - tx - 3;
        String name = SkillTooltipDescriptions.abilityName(skill);
        int color = active || rank > 0 ? WHITE : MUTED;
        if (compact) {
            String slot = skillCap(skill.slot()) + (index < 4 ? "" : index == 4 ? "·A" : "·B");
            line(g, slot, tx, box.y() + 9, available, suggested ? JADE : GOLD);
            center(g, name, box.x() + 2, box.bottom() - 13, box.w() - 4, color);
        } else {
            int textY = box.y() + (box.h() - 20) / 2;
            line(g, name, tx, textY, available, color);
            String status = rank > 0 ? rank + " / " + skill.maxRank()
                    : "message.myriad.g1.branch_locked".equals(reason) ? text("screen.myriad.g1.locked")
                    : skill.baseAvailable() ? text("screen.myriad.hover.reinforce") : text("screen.myriad.g1.learn");
            if (suggested) status += " · " + label("recommended");
            line(g, status, tx, textY + 11, available, active ? JADE : MUTED);
        }
        if (suggested) g.fill(box.x() + 7, box.bottom() - 2, box.right() - 7, box.bottom() - 1, JADE);
    }

    private static void attributeIcon(GuiGraphicsExtractor g, String key, Box box) {
        String name = "stats/" + switch (key) {
            case FirstGroupGrowth.ATTACK_SPEED -> "attack_speed";
            case FirstGroupGrowth.MOVEMENT_SPEED -> "movement";
            case "cooldown" -> "haste";
            default -> key;
        };
        if (SkillIcon.hasResource("textures/gui/astral/" + name + ".png"))
            image(g, name, box.x(), box.y(), box.w(), box.h());
        else CultivationIcons.attribute(g, key, box);
    }

    private String cost(String id) {
        if (data.training() && data.noGoldCost()) return "0";
        long gold = id.startsWith(ATTR)
                ? FirstGroupGrowth.price(id.substring(ATTR.length()), data.buffs().getOrDefault(id, 0))
                : TacticalSupplySystem.supplyPrice(id);
        return gold < 0 ? "—" : Long.toString(gold);
    }

    private void full(GuiGraphicsExtractor g) {
        int w = layout.w();
        HubOrder.observe(data);
        selectDefault();
        boolean builds = BuildPanel.available(data);
        int orders = data.training() && builds ? w - 250 : builds && !MatchScene.preparing() ? w - 193 : w - 272;
        if (builds && w < 450 && MatchScene.preparing()) {
            orders = w - 228;
            buildActions(g, 4, 4, orders - 8);
        } else if (builds) {
            int start = orders >= 302 ? 112 : 4;
            if (start > 4) heading(g, label("title"), 4, 1);
            buildActions(g, start, 4, orders - start - 4);
        } else heading(g, label("title"), 4, 1);
        action(g,"orders",new Box(orders,4,62,21),text("myriad.order.ledger"),true,false);
        action(g, "close", new Box(w - 68, 4, 68, 21), label("back"), true, false);
        action(g, "archive", new Box(w - 126, 4, 54, 21), label("archive"), true, false);
        if (data.training()) action(g, "train", new Box(w - 184, 4, 54, 21),
                text("screen.myriad.g1.open_training"), true, false);
        if (MatchScene.preparing()) action(g, "quick", new Box(orders + 66, 4, w - 196 - orders, 21),
                label("quick", (MatchScene.remainingTicks() + 19) / 20), true, true);
        String response = FirstGroupScreen.feedback();
        var receipt = HubOrder.status();
        boolean compact = layout.hero().w() == 0;
        String prefix = compact ? text("screen.myriad.g1.status_compact", data.level(),
                data.skillPoints(), data.gold()) + "   " : "";
        String tips = text("myriad.order." + (compact ? "short_" : "") + (page == 1 ? "bulk_help" : "help"));
        if (builds && ("apply".equals(hovered) || "apply".equals(focused))) {
            var next = preview();
            var obstacle = next.obstacle();
            tips = text("myriad.ui.quote", next.actions().size(), next.cost(),
                    next.pointsLeft(data.skillPoints(), data.buffs().containsKey("g1_legacy_skill_budget")))
                    + (obstacle == null ? "" : " · " + obstacle.getString());
        }
        String status = receipt != null ? receipt.getString() : response != null ? text(response) : prefix + tips;
        int color = receipt != null ? HubOrder.statusColor() : response == null ? MUTED : JADE;
        if (screen.application.visible()) {
            status = screen.application.amount().getString() + "  ·  " + screen.application.status().getString();
            color = screen.application.running() ? GOLD : JADE;
        }
        if (HubOrder.warning()) { status = text("myriad.order.hit") + "   " + status; color = 0xffff958b; }
        line(g, status, 8, 30, w - 16, color);
        g.fill(4, 40, w - 4, 41, 0x8CC6A968);
        if (layout.hero().w() > 0) hero(g, layout.hero());
        Box list = layout.list();
        panel(g, list.x(), list.y(), list.w(), list.h());
        int tabWidth = (list.w() - 62) / 3;
        for (int i = 0; i < TABS.length; i++) {
            Box tab = new Box(list.x() + 6 + i * tabWidth, list.y() + 7, tabWidth - 2, 21);
            action(g, "tab." + i, tab, text(TABS[i]), true, page == i);
        }
        int indX = list.x() + 6 + Math.round((smoothTab < 0 ? page : smoothTab) * tabWidth);
        g.fill(indX + 6, list.y() + 27, indX + tabWidth - 8, list.y() + 29, GOLD);
        line(g, page == 0 ? label("points", data.skillPoints()) : text("hud.myriad.combat.gold", data.gold()),
                list.right() - 52, list.y() + 13, 48, page == 0 ? JADE : GOLD);
        Box grid = new Box(list.x() + 8, list.y() + 32, list.w() - 16, list.h() - 38);
        if (page == 0) {
            int stride = grid.h() / 4;
            for (int row = 0; row < 4; row++) {
                int top = grid.y() + stride * row;
                String group = text("screen.myriad.g1." + GROUPS[row]) + " · "
                        + text(row == 1 ? "screen.myriad.g1.both_short" : "screen.myriad.g1.one_short");
                line(g, group, grid.x() + 1, top + 1, grid.w(), GOLD);
                if (font.width(group) + 10 < grid.w())
                    g.fill(grid.x() + font.width(group) + 6, top + 4, grid.right(), top + 5, 0x807D704B);
                for (int i = 0; i < 2; i++) {
                    Box cell = NexusLayout.cell(grid.x(), top + 12, grid.w(), stride - 14, 5, 2, i);
                    skill(g, cell, 2 * row + i, false);
                }
            }
        } else if (page == 1) attributes(g, grid);
        else supplies(g, grid);
        details(g, layout.details());
    }

    private void hero(GuiGraphicsExtractor g, Box box) {
        panel(g, box.x(), box.y(), box.w(), box.h());
        int pad = 7;
        int innerW = box.w() - pad * 2;
        int portraitH = Math.clamp(box.h() - 154, 62, innerW + 12);
        int px = box.x() + pad, py = box.y() + pad;
        var heroType = CharacterType.byId(role);
        boolean hoverPortrait = new Box(px, py, innerW, portraitH).contains(mx, my);
        g.fillGradient(px, py, px + innerW, py + portraitH, 0xFF0A1B30, 0xFF05101F);
        if (hoverPortrait && heroType != null) {
            float targetYaw = Math.clamp((mx - (px + innerW * 0.5f)) * 0.85f, -45f, 45f);
            heroStage.setYaw(targetYaw);
            heroStage.drawStill(g, heroType, px + 2, py + 2, innerW - 4, portraitH - 20);
        } else {
            int artSize = Math.min(innerW, portraitH);
            CharacterPortrait.draw(g, heroType, px + (innerW - artSize) / 2, py + (portraitH - artSize) / 2, artSize, 1f);
        }
        if (!hoverPortrait) g.fillGradient(px, py + portraitH * 45 / 100, px + innerW, py + portraitH, 0x00071525, 0xF2051222);
        g.outline(px, py, innerW, portraitH, hoverPortrait ? JADE : 0xAA9E865B);
        String lv = "Lv." + data.level();
        int lvW = font.width(lv) + 6;
        int nameWidth = innerW - lvW - 11;
        Astral.label(g, Component.translatable("character.myriad." + role), px + 5 + nameWidth / 2,
                py + portraitH - 10, nameWidth, 1, GOLD);
        g.fill(px + innerW - lvW - 3, py + portraitH - 15, px + innerW - 3, py + portraitH - 5, 0xCC0C2634);
        g.outline(px + innerW - lvW - 3, py + portraitH - 15, lvW, 10, 0xAA51E6DA);
        g.text(font, digits(Component.literal(lv)), px + innerW - lvW, py + portraitH - 14, JADE);

        int y = py + portraitH + 6;
        // 1. Vitals bars (HP & Mana)
        int curHp = Math.max(0, (int) Math.ceil(data.health()));
        int maxHp = Math.max(1, Math.round(data.maxHealth()));
        drawVitalBar(g, px, y, innerW, 13, curHp / (float) maxHp,
                "HP", curHp + " / " + maxHp, 0xFF1A5B44, SkillTextFormatter.HEAL);
        y += 16;
        int curMp = Math.max(0, Math.round(data.mana()));
        int maxMp = Math.max(1, (int) Math.round(stat(ModAttributes.MAX_MANA)));
        drawVitalBar(g, px, y, innerW, 13, curMp / (float) maxMp,
                "MP", curMp + " / " + maxMp, 0xFF1A4672, SkillTextFormatter.MANA);
        y += 17;

        // 2. Section divider
        g.fill(px, y, px + innerW, y + 1, 0x66C6A968);
        y += 5;

        // 3. Structured 2-column semantic stat grid
        int cellGap = 4;
        int cellW = (innerW - cellGap) / 2;
        int cellH = Math.max(22, (box.bottom() - pad - y - 28) / 3);
        drawStatCell(g, px, y, cellW, cellH, label("attack"),
                Long.toString(Math.round(stat(ModAttributes.PHYSICAL_ATTACK))), SkillTextFormatter.PHYSICAL);
        drawStatCell(g, px + cellW + cellGap, y, cellW, cellH, label("power"),
                Long.toString(Math.round(stat(ModAttributes.SPELL_POWER))), SkillTextFormatter.MAGIC);
        y += cellH + 3;
        drawStatCell(g, px, y, cellW, cellH, label("armor"),
                Long.toString(Math.round(stat(ModAttributes.PHYSICAL_DEFENSE))), 0xFFAEC7E0);
        drawStatCell(g, px + cellW + cellGap, y, cellW, cellH, label("resist"),
                Long.toString(Math.round(stat(ModAttributes.MAGIC_RESISTANCE))), 0xFFB0B8FF);
        y += cellH + 3;
        drawStatCell(g, px, y, cellW, cellH, label("speed"),
                number(stat(ModAttributes.ATTACK_SPEED)), 0xFFF2C879);
        int haste = Math.round((float) AttributeSpecializations.skillHaste(
                data.buffs().getOrDefault(ATTR + "cooldown", 0),
                data.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX + "cooldown", 0)));
        drawStatCell(g, px + cellW + cellGap, y, cellW, cellH, text("screen.myriad.g1.attribute.cooldown"),
                Integer.toString(haste), SkillTextFormatter.COOLDOWN);

        // 4. Gold balance bar anchored at panel bottom
        int goldY = box.bottom() - pad - 20;
        g.fillGradient(px, goldY, px + innerW, goldY + 20, 0xD8202634, 0xE60B1522);
        g.fill(px, goldY, px + innerW, goldY + 1, 0xAAE8C17A);
        g.fill(px, goldY, px + 2, goldY + 20, GOLD);
        g.text(font, Component.literal(label("gold")).withStyle(Style.EMPTY.withColor(MUTED)), px + 7, goldY + 6, MUTED);
        String goldText = Long.toString(data.gold());
        g.text(font, digits(Component.literal(goldText)), px + innerW - font.width(goldText) - 6, goldY + 6, GOLD);
    }

    private void drawVitalBar(GuiGraphicsExtractor g, int x, int y, int w, int h, float ratio,
                              String tag, String value, int fillColor, int accent) {
        g.fill(x, y, x + w, y + h, 0xCC061321);
        int fillW = Math.clamp(Math.round((w - 2) * ratio), 0, Math.max(0, w - 2));
        if (fillW > 0) {
            g.fill(x + 1, y + 1, x + 1 + fillW, y + h - 1, fillColor);
            g.fill(x + 1, y + 1, x + 1 + fillW, y + 2, (0x88 << 24) | (accent & 0x00FFFFFF));
        }
        g.outline(x, y, w, h, 0x666E8EA8);
        g.text(font, tag, x + 4, y + (h - 8) / 2, accent);
        int vw = font.width(value);
        g.text(font, digits(Component.literal(value)), x + w - vw - 4, y + (h - 8) / 2, WHITE);
    }

    private void drawStatCell(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, String val, int accent) {
        g.fillGradient(x, y, x + w, y + h, 0xB80E2034, 0xCC081524);
        g.fill(x, y, x + 2, y + h, accent);
        g.fill(x, y, x + w, y + 1, 0x337EC5DF);
        line(g, label, x + 5, y + 3, w - 7, MUTED);
        line(g, val, x + 5, y + h - 10, w - 7, accent);
    }

    private void attributes(GuiGraphicsExtractor g, Box grid) {
        for (int i = 0; i < FirstGroupGrowth.ATTRIBUTES.size(); i++) {
            String key = FirstGroupGrowth.ATTRIBUTES.get(i);
            String id = ATTR + key;
            int stride = grid.h() / 3;
            Box box = NexusLayout.cell(grid.x(), grid.y() + i / 2 * stride, grid.w(), stride - 4, 5, 2, i % 2);
            frame(g, id, box, true, interaction.selected().equals(id));
            int size = Math.min(25, box.h() - 14);
            attributeIcon(g, key, new Box(box.x() + 5, box.y() + (box.h() - size) / 2, size, size));
            int tx = box.x() + size + 9;
            int y = box.y() + (box.h() - 21) / 2;
            line(g, text("screen.myriad.g1.attribute." + key) + " ×" + data.buffs().getOrDefault(id, 0),
                    tx, y, box.right() - tx - 3, com.myriad.client.state.ClientPreferences.Option.HUB_SUGGEST.on()&&suggests(key) ? JADE : WHITE);
            line(g, text("hud.myriad.combat.gold", cost(id)), tx, y + 12, box.right() - tx - 3,
                    FirstGroupScreen.error(id) == null ? GOLD : MUTED);
        }
    }

    private void supplies(GuiGraphicsExtractor g, Box grid) {
        var ids = TacticalSupplySystem.supplyIds();
        int stride = grid.h() / ids.size();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            Box box = new Box(grid.x(), grid.y() + i * stride, grid.w(), stride - 3);
            frame(g, id, box, true, interaction.selected().equals(id));
            int size = Math.min(28, box.h() - 7);
            CultivationIcons.supply(g, id, new Box(box.x() + 5, box.y() + (box.h() - size) / 2, size, size));
            int y = box.y() + (box.h() - 8) / 2;
            line(g, text("item.myriad." + id) + " ×" + screen.supplyOwnedCount(id),
                    box.x() + size + 9, y, box.w() - size - 76, WHITE);
            line(g, text("hud.myriad.combat.gold", cost(id)), box.right() - 61, y, 56,
                    FirstGroupScreen.error(id) == null ? GOLD : MUTED);
        }
    }

    private void selectDefault() {
        String id = interaction.selected();
        if (id.isEmpty()) {
            id = switch (page) {
                case 0 -> FirstGroupSkills.candidates(role).stream()
                        .filter(skill -> FirstGroupScreen.error(skill.getId()) == null)
                        .findFirst().orElse(FirstGroupSkills.node(role, 2)).getId();
                case 1 -> ATTR + FirstGroupGrowth.ATTRIBUTES.getFirst();
                default -> TacticalSupplySystem.supplyIds().getFirst();
            };
            interaction.select(id, false, false);
        }
    }

    private void details(GuiGraphicsExtractor g, Box box) {
        panel(g, box.x(), box.y(), box.w(), box.h());
        Box inner = box.inset(10);
        String id = interaction.selected();
        // The right column always describes the confirmation target, never a different hovered tile.
        if (!detailId.equals(id)) {
            detailId = id;
            offset = 0;
            smoothOffset = 0f;
        }
        var skill = FirstGroupSkills.byId(id);
        var option = AttributeSpecializations.fromAction(id);
        String reason = FirstGroupScreen.error(id);
        var doc = new StructuredDetailView(font, inner.w() - 5);
        String name, subtitle = "", button;
        int bottom = inner.bottom() - ("message.myriad.g1.branch_locked".equals(reason) ? 29 : 48);
        if (skill != null) {
            g.fill(inner.x() - 1, inner.y() - 1, inner.x() + 33, inner.y() + 33, 0xCC061322);
            g.outline(inner.x() - 1, inner.y() - 1, 34, 34, 0xAAC6A268);
            SkillIcon.drawArtwork(g, font, inner.x(), inner.y(), 32, skill);
            var info = SkillHoverDetails.describe(skill, data);
            name = info.name();
            // Live numbers share the fixed icon header. Changing digit count must never reflow the document.
            subtitle = info.timer().isEmpty() ? info.group() : info.timer();
            int rank = data.skillLevels().getOrDefault(id, 0);
            boolean passive = skill.isPassive() && !data.buffs().containsKey("g1_legacy_skill_budget");
            String nextHead = null;
            List<String> nextLines = null;
            if (rank < skill.maxRank() && !info.locked() && !(passive && rank > 0)) {
                int next = passive ? FirstGroupSkills.passiveRank(data.level()) : rank + 1;
                nextHead = label("rank", rank, next);
                var current=rank==0?List.<String>of():SkillTooltipDescriptions.describeLines(skill,rank);
                nextLines = SkillTooltipDescriptions.describeLines(skill, next).stream().filter(line->!current.contains(line)).toList();
            }
            doc.addSkillDetails(info, nextHead, nextLines);
            button = text(passive ? "screen.myriad.hover.choose_passive"
                    : skill.baseAvailable() ? "screen.myriad.hover.reinforce"
                    : rank == 0 ? "screen.myriad.g1.learn" : "screen.myriad.g1.rank_up");
        } else if (page == 1) {
            String key = option != null ? option.attribute : id.substring(ATTR.length());
            name = option == null ? text("screen.myriad.g1.attribute." + key) : text(option.nameKey());
            g.fill(inner.x() - 1, inner.y() - 1, inner.x() + 33, inner.y() + 33, 0xCC061322);
            g.outline(inner.x() - 1, inner.y() - 1, 34, 34, 0xAAC6A268);
            attributeIcon(g, key, new Box(inner.x(), inner.y(), 32, 32));
            String counter = ATTR + key;
            int rank = data.buffs().getOrDefault(counter, 0);
            subtitle = text("screen.myriad.g1.attribute_rank", rank);

            String priceBadge = data.training() && data.noGoldCost()
                    ? text("screen.myriad.g1.attribute_free")
                    : text("screen.myriad.g1.attribute_next_price", cost(counter));
            doc.gainStrip(label("current"), preview(key, rank), preview(key, rank + 1), priceBadge, attributeAccent(key));

            if(rank<Integer.MAX_VALUE){
                long next=data.training()&&data.noGoldCost()?0:FirstGroupGrowth.price(key,rank+1);
                if(next>=0)doc.formattedParagraph(text("myriad.order.next",next,data.gold()),JADE,false);
            }
            if(key.equals("wisdom")||key.equals("strength")){
                var related=FirstGroupSkills.candidates(role).stream().filter(a->a.damageFormulas().stream().anyMatch(f->
                        f.scaling().name().endsWith(key.equals("wisdom")?"SPELL":"PHYSICAL")))
                        .map(SkillTooltipDescriptions::abilityName).toList();
                if(!related.isEmpty())doc.formattedParagraph(text("myriad.order.related",String.join(" · ",related)),MUTED,false);
            }
            doc.sectionTitle(label("effect"), attributeAccent(key));
            String effectText = key.equals("cooldown")
                    ? text("screen.myriad.g1.attribute_effect.cooldown",
                            AbilityFormulaText.amount(FirstGroupGrowth.HASTE_PER_POINT),
                            AbilityRuntime.SKILL_HASTE_REFERENCE, AbilityRuntime.MIN_POSITIVE_COOLDOWN)
                    : key.equals(FirstGroupGrowth.ATTACK_SPEED)
                            ? text("screen.myriad.g1.attribute_attack_speed_next",
                                    number(FirstGroupGrowth.nextAttackSpeedGain(CharacterType.byId(role), data.level(), rank,
                                            data.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX + key, 0))))
                            : text("screen.myriad.g1.attribute_effect." + key);
            doc.formattedParagraph(effectText, SkillTextFormatter.BASE_TEXT, true);

            var options = AttributeSpecializations.choices(key);
            int selected = data.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX + key, 0);
            if (!options.isEmpty()) {
                doc.sectionTitle(label("specialize"), GOLD);
                doc.formattedParagraph(text("screen.myriad.specialization.rules",
                        AttributeSpecializations.UNLOCK_RANK, AttributeSpecializations.UPGRADE_RANK),
                        SkillTextFormatter.MUTED, false);
                bottom -= 24;
                for (int i = 0; i < options.size(); i++) {
                    var branch = options.get(i);
                    boolean isActive = selected == branch.choice;
                    boolean isFocusedBranch = branch == option;
                    String branchEffect = text(branch.nameKey() + ".effect",
                            trimNum(branch.initial), trimNum(branch.improved));
                    doc.card(text(branch.nameKey()),
                            isActive ? text("screen.myriad.specialization.active") : null,
                            branchEffect, isActive || isFocusedBranch, isActive ? JADE : GOLD);
                    action(g, branch.actionId(), NexusLayout.cell(inner.x(), bottom + 2, inner.w(), 20, 3, 2, i),
                            text(branch.nameKey()), true, isFocusedBranch || isActive);
                }
            }
            button = option == null ? text("myriad.order.buy", cost(id)) : text("screen.myriad.g1.choose");
        } else {
            name = text("item.myriad." + id);
            int owned = screen.supplyOwnedCount(id);
            subtitle = text("screen.myriad.g1.supply_owned", owned);
            g.fill(inner.x() - 1, inner.y() - 1, inner.x() + 33, inner.y() + 33, 0xCC061322);
            g.outline(inner.x() - 1, inner.y() - 1, 34, 34, 0xAAC6A268);
            CultivationIcons.supply(g, id, new Box(inner.x(), inner.y(), 32, 32));

            var statusComp = Component.literal(label("unit_cost") + " ").withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED))
                    .append(Component.literal(cost(id) + " " + label("gold")).withStyle(Style.EMPTY.withColor(GOLD).withBold(true)))
                    .append(Component.literal("  ·  ").withStyle(Style.EMPTY.withColor(0xFF5D7688)))
                    .append(Component.literal(subtitle).withStyle(Style.EMPTY.withColor(owned > 0 ? JADE : MUTED)));
            doc.banner(statusComp, GOLD, 0xAA0D222E);

            if(id.equals("blood_pill")||id.equals("mana_pill")){
                int held=screen.supplyOwnedCount("blood_pill")+screen.supplyOwnedCount("mana_pill");
                doc.formattedParagraph(text("myriad.order.capacity",held,TacticalSupplySystem.PILL_LIMIT),GOLD,false);
                if(held>=TacticalSupplySystem.PILL_LIMIT)reason="message.myriad.pill_limit";
            }
            doc.sectionTitle(label("supply_effect"), JADE);
            String desc = TacticalSupplySystem.supplyDescription(id).getString();
            var mainParts = new ArrayList<String>();
            var cautionParts = new ArrayList<String>();
            for (String sentence : desc.split("。")) {
                String s = sentence.trim();
                if (s.isEmpty()) continue;
                if (s.contains("交战") || s.contains("不可重复") || s.contains("阵亡")) cautionParts.add(s);
                else mainParts.add(s);
            }
            if (!mainParts.isEmpty()) {
                doc.formattedParagraph(String.join("；", mainParts), SkillTextFormatter.BASE_TEXT, true);
            }
            if (!cautionParts.isEmpty()) {
                doc.cautionBox(label("limits"), String.join("；", cautionParts));
            }
            String keyCap = TacticalBeltOverlay.keyCap(FirstGroupScreen.supplyKey(id));
            if (!keyCap.isEmpty()) {
                doc.banner(SkillTextFormatter.format(text("screen.myriad.g1.supply_belt_tip", keyCap), JADE),
                        JADE, 0xAA0D222E);
            }
            button = text("myriad.order.buy", cost(id));
        }
        line(g, name, inner.x() + 39, inner.y() + 5, inner.w() - 39, GOLD);
        if (!subtitle.isBlank()) {
            line(g, subtitle, inner.x() + 39, inner.y() + 18, inner.w() - 39, JADE);
        }
        LobbyTheme.divider(g, inner.x(), inner.y() + 36, inner.w());
        maxOffset = doc.render(g, inner.x(), inner.y() + 42, inner.w(), Math.max(1, bottom - (inner.y() + 44)), Math.round(smoothOffset));
        offset = Math.min(offset, maxOffset);
        smoothOffset = Math.min(smoothOffset, maxOffset);
        if ("message.myriad.g1.branch_locked".equals(reason)) {
            button = text("myriad.ui.preview_only");
        } else if (reason != null) {
            var rows = SkillTextFormatter.wrapFormatted(font, text(reason), inner.w(), SkillTextFormatter.CAUTION);
            for (int i = 0; i < Math.min(2, rows.size()); i++)
                g.text(font, rows.get(i), inner.x(), inner.bottom() - 47 + 10 * i, SkillTextFormatter.CAUTION);
        }
        int extra=id.startsWith(ATTR)?50:0;
        if(extra>0)action(g,"more",new Box(inner.right()-47,inner.bottom()-25,47,25),text("myriad.order.batch"),reason==null,false);
        if(reason==null&&com.myriad.client.state.ClientPreferences.Option.HUB_SUGGEST.on()
                && suggests(id.startsWith(ATTR)?id.substring(ATTR.length()):id))
            line(g,text("myriad.order.reason"),inner.x(),inner.bottom()-40,inner.w(),JADE);
        if (FirstGroupScreen.progressGate().pending()) button = text("screen.myriad.g1.wait_server");
        action(g, "confirm", new Box(inner.x(), inner.bottom() - 25, inner.w()-extra, 25), button, reason == null, true);
    }

    private static int attributeAccent(String key) {
        return switch (key) {
            case "strength" -> SkillTextFormatter.PHYSICAL;
            case "wisdom" -> SkillTextFormatter.MAGIC;
            case "speed" -> 0xFFF2C879;
            case "defense" -> 0xFFAEC7E0;
            case "cooldown" -> SkillTextFormatter.COOLDOWN;
            case "movement_speed" -> SkillTextFormatter.HEAL;
            default -> JADE;
        };
    }

    private static String trimNum(double value) {
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private double stat(net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute) {
        return data.attrs().getOrDefault(attribute.value().getDescriptionId(), 0d);
    }

    private static String number(double n) {
        return String.format(Locale.ROOT, "%.4f", n).replaceFirst("0+$", "").replaceFirst("\\.$", "");
    }

    /** Show the actual capped gain. Quoted prices and authorization still come from ProgressAction. */
    private String preview(String key, int rank) {
        int current = data.buffs().getOrDefault(ATTR + key, 0);
        int selected = data.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX + key, 0);
        boolean next = rank > current;
        return switch (key) {
            case "strength" -> number(stat(ModAttributes.PHYSICAL_ATTACK)
                    + (next ? FirstGroupGrowth.purchasedPhysicalAttack(1) : 0));
            case "wisdom" -> number(stat(ModAttributes.SPELL_POWER)
                    + (next ? FirstGroupGrowth.purchasedSpellPower(1) : 0));
            case "speed" -> number(stat(ModAttributes.ATTACK_SPEED)
                    + (next ? FirstGroupGrowth.nextAttackSpeedGain(CharacterType.byId(role), data.level(), current, selected) : 0));
            case "movement_speed" -> number(stat(Attributes.MOVEMENT_SPEED) + (next
                    ? FirstGroupGrowth.nextMovementSpeedGain(current, data.attrs().getOrDefault(
                        FirstGroupGrowth.MOVEMENT_SPEED_RATE_KEY, FirstGroupGrowth.OPENING_MOVEMENT_SPEED_GAIN)) : 0));
            case "defense" -> number(stat(ModAttributes.PHYSICAL_DEFENSE) + (next ? FirstGroupGrowth.DEFENSE_GAIN : 0))
                    + "/" + number(stat(ModAttributes.MAGIC_RESISTANCE) + (next ? FirstGroupGrowth.DEFENSE_GAIN : 0));
            case "cooldown" -> number(AttributeSpecializations.skillHaste(rank, selected));
            default -> "";
        };
    }
}
