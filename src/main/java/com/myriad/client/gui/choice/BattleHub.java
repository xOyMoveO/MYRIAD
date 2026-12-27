package com.myriad.client.gui.choice;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.client.gui.CultivationIcons;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.UiSounds;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.lobby.HeroJournal;
import com.myriad.client.gui.lobby.TrainScreen;
import com.myriad.client.hud.SkillHoverDetails;
import com.myriad.client.hud.SkillIcon;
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
import net.minecraft.util.FormattedCharSequence;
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
    private final int mode;
    private int page, mx, my, offset, maxOffset;
    private String focused = "", hovered = "", lastClick = "", role = "", detailId = "";
    private AbilitySkill hoveredSkill;
    private NexusLayout layout;
    private PlayerDataPayload data;
    private Font font;

    private record Target(String id, Box box) {}

    BattleHub(FirstGroupScreen screen, int page, int mode) {
        this.screen = screen;
        this.page = page;
        this.mode = mode;
    }

    boolean preparing() { return mode == PREPARE; }

    void resetInput() {
        targets.clear();
        interaction.clearPair();
        lastClick = "";
    }

    boolean click(double x, double y, boolean twice) {
        if (layout == null) return false;
        for (var target : targets) {
            if (target.box.contains(layout.localX(x), layout.localY(y))) {
                focused = "";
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
        offset = Math.clamp(offset - (int)Math.round(direction * 2), 0, maxOffset);
        return true;
    }

    void activate() {
        if (targets.stream().anyMatch(t -> t.id.equals(focused))) perform(focused, false, true);
    }

    private void perform(String id, boolean twice, boolean keyboard) {
        var mc = Minecraft.getInstance();
        if (id.startsWith("tab.")) {
            UiSounds.confirm.run();
            page = Integer.parseInt(id.substring(4));
            interaction.reset();
            offset = 0;
            resetInput();
            return;
        }
        switch (id) {
            case "close" -> screen.onClose();
            case "full" -> mc.setScreenAndShow(new FirstGroupScreen(false));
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
                        UiSounds.confirm.run();
                        return;
                    }
                } else if (!available || twice) return;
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
        hoveredSkill = null;
        layout = NexusLayout.create(screen.width, screen.height, preparing(), mode >= 0);
        mx = layout.localX(x);
        my = layout.localY(y);
        g.fill(0, 0, screen.width, screen.height, mode == FULL ? 0x99051020 : 0x56051020);
        g.pose().pushMatrix();
        g.pose().translate(layout.x(), layout.y());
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
        if (width > 0) g.text(font, fit(value, width), x, y, color);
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
        targets.add(new Target(id, box));
        boolean hot = box.contains(mx, my);
        if (hot) hovered = id;
        boolean focus = focused.equals(id);
        boolean down = hot && Minecraft.getInstance().mouseHandler.isLeftPressed();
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
        center(g, title, box.x() + 3, box.y() + (box.h() - 8) / 2, box.w() - 6, active ? WHITE : MUTED);
    }

    private void quick(GuiGraphicsExtractor g) {
        panel(g, 0, 0, layout.w(), layout.h());
        heading(g, label("prepare"), 15, 12);
        int ticks = Math.clamp(MatchScene.remainingTicks(), 0, 100);
        line(g, label("unlock"), 263, 21, 75, MUTED);
        g.pose().pushMatrix();
        g.pose().translate(341, 14);
        g.pose().scale(2f);
        int tenths = Math.ceilDiv(ticks, 2);
        g.text(font, digits(Component.literal((tenths / 10) + "." + (tenths % 10))), 0, 0, ticks <= 60 ? RED : GOLD);
        g.pose().popMatrix();
        g.fill(20, 49, 376, 53, 0xFF020E18);
        g.fill(21, 50, 21 + 354 * ticks / 100, 52, JADE);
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
            frame(g, id, cell, active, active && HeroJournal.recommends(role, key));
            attributeIcon(g, key, new Box(cell.x() + (cell.w() - 18) / 2, cell.y() + 3, 18, 18));
            center(g, text("screen.myriad.g1.attribute." + key), cell.x() + 2, cell.y() + 23, cell.w() - 4, active ? WHITE : MUTED);
            center(g, cost(id), cell.x() + 2, cell.y() + 35, cell.w() - 4, active ? GOLD : MUTED);
        }
        String focus = !focused.isEmpty() ? focused : hovered;
        String hint = FirstGroupScreen.feedback();
        if (hint == null && (focus.startsWith(ATTR) || FirstGroupSkills.byId(focus) != null))
            hint = FirstGroupScreen.error(focus);
        g.fill(20, 231, 376, 232, 0x776E644D);
        line(g, hint == null ? label("tap") : text(hint), 19, 247, 148, hint == null ? MUTED : GOLD);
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
        var rows = font.split(Component.literal(help), layout.w() - 28);
        for (int i = 0; i < Math.min(2, rows.size()); i++) g.text(font, rows.get(i), 14, 94 + 11 * i, MUTED);
    }

    private void skill(GuiGraphicsExtractor g, Box box, int index, boolean direct) {
        var skill = FirstGroupSkills.node(role, index);
        String id = skill.getId();
        int rank = data.skillLevels().getOrDefault(id, 0);
        String reason = FirstGroupScreen.error(id);
        boolean active = reason == null;
        boolean suggested = active && HeroJournal.recommends(role, id);
        boolean selected = direct ? rank > 0 : interaction.selected().equals(id);
        frame(g, id, box, !direct || active, selected);
        boolean compact = box.w() < 86;
        int iconSize = Math.min(box.h() - 8, compact ? 22 : 32);
        int iconX = box.x() + 5;
        int iconY = compact ? box.y() + 4 : box.y() + (box.h() - iconSize) / 2;
        SkillIcon.drawArtwork(g, font, iconX, iconY, iconSize, skill);
        if (!direct && mx >= iconX && mx < iconX + iconSize && my >= iconY && my < iconY + iconSize)
            hoveredSkill = skill;
        int tx = iconX + iconSize + 4;
        int available = box.right() - tx - 3;
        String name = SkillTooltipDescriptions.abilityName(skill);
        int color = active || rank > 0 ? WHITE : MUTED;
        if (compact) {
            String slot = index == 2 ? "Q" : index == 3 ? "W" : index == 4 ? "E A" : "E B";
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
        heading(g, label("title"), 4, 1);
        action(g, "close", new Box(w - 53, 4, 53, 21), label("back"), true, false);
        action(g, "archive", new Box(w - 110, 4, 52, 21), label("archive"), true, false);
        if (data.training()) action(g, "train", new Box(w - 169, 4, 54, 21),
                text("screen.myriad.g1.open_training"), true, false);
        if (MatchScene.preparing()) action(g, "quick", new Box(w - 189, 4, 75, 21),
                label("quick", (MatchScene.remainingTicks() + 19) / 20), true, true);
        String response = FirstGroupScreen.feedback();
        String status = response != null ? text(response)
                : layout.hero().w() == 0 ? text("screen.myriad.g1.status_compact", data.level(),
                        data.skillPoints(), data.gold()) : label("instructions");
        line(g, status, 8, 30, w - 16, response == null ? MUTED : JADE);
        g.fill(4, 40, w - 4, 41, 0x8CC6A968);
        if (layout.hero().w() > 0) hero(g, layout.hero());
        Box list = layout.list();
        panel(g, list.x(), list.y(), list.w(), list.h());
        int tabWidth = (list.w() - 72) / 3;
        for (int i = 0; i < TABS.length; i++) {
            Box tab = new Box(list.x() + 6 + i * tabWidth, list.y() + 7, tabWidth - 2, 21);
            action(g, "tab." + i, tab, text(TABS[i]), true, page == i);
        }
        line(g, page == 0 ? label("points", data.skillPoints()) : text("hud.myriad.combat.gold", data.gold()),
                list.right() - 61, list.y() + 13, 57, page == 0 ? JADE : GOLD);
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
        if (hoveredSkill != null) {
            Box area = layout.hero().w() >= 124 ? layout.hero().inset(6) : layout.details().inset(7);
            if (layout.hero().w() < 124)
                area = new Box(area.x(), area.y(), area.w(), area.h() - 52);
            SkillHoverCard.inside(g, font, area, hoveredSkill, SkillHoverDetails.describe(hoveredSkill, data));
        }
    }

    private void hero(GuiGraphicsExtractor g, Box box) {
        panel(g, box.x(), box.y(), box.w(), box.h());
        int size = Math.min(box.w() - 12, box.h() - 106);
        int x = box.x() + (box.w() - size) / 2, y = box.y() + 6;
        var mc = Minecraft.getInstance();
        if (mc.player != null && new Box(x, y, size, size).contains(mx, my)) {
            net.minecraft.client.gui.screens.inventory.InventoryScreen.extractEntityInInventoryFollowsMouse(
                    g, x, y, x + size, y + size - 14, Math.max(18, (size - 18) * 4 / 9),
                    .0625f, mx, my, mc.player);
        } else CharacterPortrait.draw(g, CharacterType.byId(role), x, y, size, 1f);
        g.fillGradient(x, y + size / 2, x + size, y + size, 0x00091728, 0xF0051426);
        line(g, text("character.myriad." + role) + " · Lv." + data.level(), x + 3, y + size - 15, size - 6, GOLD);
        int stride = (box.h() - size - 17) / 6;
        String[] rows = {
                text("hud.myriad.combat.health", Math.max(0, (int)Math.ceil(data.health())),
                        Math.round(data.maxHealth())),
                text("hud.myriad.combat.mana", Math.round(data.mana()), Math.round(stat(ModAttributes.MAX_MANA))),
                text("screen.myriad.g1.hero_stat_ad_ap", Math.round(stat(ModAttributes.PHYSICAL_ATTACK)),
                        Math.round(stat(ModAttributes.SPELL_POWER))),
                text("screen.myriad.g1.hero_stat_def_mr", Math.round(stat(ModAttributes.PHYSICAL_DEFENSE)),
                        Math.round(stat(ModAttributes.MAGIC_RESISTANCE))),
                text("screen.myriad.g1.hero_stat_as", number(stat(ModAttributes.ATTACK_SPEED))),
                text("hud.myriad.combat.gold", data.gold())
        };
        for (int i = 0; i < rows.length; i++) {
            line(g, rows[i], box.x() + 10, y + size + 5 + i * stride, box.w() - 18, i == 5 ? GOLD : i == 0 ? JADE : WHITE);
        }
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
                    tx, y, box.right() - tx - 3, HeroJournal.recommends(role, key) ? JADE : WHITE);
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

    private void details(GuiGraphicsExtractor g, Box box) {
        panel(g, box.x(), box.y(), box.w(), box.h());
        Box inner = box.inset(10);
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
        // The right column always describes the confirmation target, never a different hovered tile.
        if (!detailId.equals(id)) {
            detailId = id;
            offset = 0;
        }
        var skill = FirstGroupSkills.byId(id);
        var option = AttributeSpecializations.fromAction(id);
        String reason = FirstGroupScreen.error(id);
        var lines = new ArrayList<String>();
        String name, button;
        int bottom = inner.bottom() - 48;
        if (skill != null) {
            SkillIcon.drawArtwork(g, font, inner.x(), inner.y(), 31, skill);
            var info = SkillHoverDetails.describe(skill, data);
            name = info.name();
            lines.add(info.group() + " · " + info.rank());
            if (!info.costs().isBlank()) lines.add(info.costs());
            lines.add(info.summary());
            lines.addAll(info.metrics());
            if (!info.condition().isBlank()) lines.add(info.condition());
            if (!info.usual().isBlank()) lines.add(info.usual());
            int rank = data.skillLevels().getOrDefault(id, 0);
            boolean passive = skill.isPassive() && !data.buffs().containsKey("g1_legacy_skill_budget");
            if (rank < skill.maxRank() && !info.locked() && !(passive && rank > 0)) {
                int next = passive ? FirstGroupSkills.passiveRank(data.level()) : rank + 1;
                lines.add(label("rank", rank, next));
                lines.addAll(SkillTooltipDescriptions.describeLines(skill, next));
            }
            button = text(passive ? "screen.myriad.hover.choose_passive"
                    : skill.baseAvailable() ? "screen.myriad.hover.reinforce"
                    : rank == 0 ? "screen.myriad.g1.learn" : "screen.myriad.g1.rank_up");
        } else if (page == 1) {
            String key = option != null ? option.attribute : id.substring(ATTR.length());
            name = option == null ? text("screen.myriad.g1.attribute." + key) : text(option.nameKey());
            attributeIcon(g, key, new Box(inner.x(), inner.y(), 31, 31));
            String counter = ATTR + key;
            int rank = data.buffs().getOrDefault(counter, 0);
            lines.add(label("gain", preview(key, rank), preview(key, rank + 1)));
            lines.addAll(screen.attributeLines(key));
            var options = AttributeSpecializations.choices(key);
            int selected = data.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX + key, 0);
            if (!options.isEmpty()) {
                bottom -= 24;
                for (int i = 0; i < options.size(); i++) {
                    var branch = options.get(i);
                    action(g, branch.actionId(), NexusLayout.cell(inner.x(), bottom + 2, inner.w(), 20, 3, 2, i),
                            text(branch.nameKey()), true, branch == option || selected == branch.choice);
                }
            }
            button = option == null ? text("screen.myriad.g1.buy", cost(id)) : text("screen.myriad.g1.choose");
        } else {
            name = text("item.myriad." + id);
            CultivationIcons.supply(g, id, new Box(inner.x(), inner.y(), 31, 31));
            lines.add(text("screen.myriad.g1.supply_owned", screen.supplyOwnedCount(id)));
            lines.add(TacticalSupplySystem.supplyDescription(id).getString());
            String key = TacticalBeltOverlay.keyCap(FirstGroupScreen.supplyKey(id));
            if (!key.isEmpty()) lines.add(text("screen.myriad.g1.supply_belt_tip", key));
            button = text("screen.myriad.g1.buy", cost(id));
        }
        String headline = fit(name, inner.w() - 37);
        g.text(font, Astral.heading(Component.literal(headline)), inner.x() + 37, inner.y() + 10, GOLD);
        g.fill(inner.x(), inner.y() + 36, inner.right(), inner.y() + 37, 0x776E644D);
        paragraphs(g, lines, inner.x(), inner.y() + 43, inner.w(), bottom);
        if (reason != null) {
            var rows = font.split(Component.translatable(reason), inner.w());
            for (int i = 0; i < Math.min(2, rows.size()); i++)
                g.text(font, rows.get(i), inner.x(), inner.bottom() - 47 + 10 * i, MUTED);
        }
        action(g, "confirm", new Box(inner.x(), inner.bottom() - 25, inner.w(), 25), button, reason == null, true);
    }

    private void paragraphs(GuiGraphicsExtractor g, List<String> lines, int x, int y, int w, int end) {
        var wrapped = new ArrayList<FormattedCharSequence>();
        for (String line : lines) wrapped.addAll(font.split(Component.literal(line), w - 5));
        int rows = Math.max(1, (end - y) / 11);
        maxOffset = Math.max(0, wrapped.size() - rows);
        offset = Math.min(maxOffset, offset);
        for (int i = 0; i < rows && i + offset < wrapped.size(); i++)
            g.text(font, wrapped.get(offset + i), x, y + i * 11, i + offset == 0 ? JADE : WHITE);
        if (maxOffset > 0) {
            int handle = Math.max(6, (end - y) * rows / wrapped.size());
            int top = y + (end - y - handle) * offset / maxOffset;
            g.fill(x + w - 2, y, x + w, end, 0xB01A3046);
            g.fill(x + w - 2, top, x + w, top + handle, JADE);
        }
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
