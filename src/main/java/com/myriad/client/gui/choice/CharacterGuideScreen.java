package com.myriad.client.gui.choice;

import static com.myriad.client.hud.CombatHudOverlay.skillCap;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.Skill;
import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.lobby.DraftScreen;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.lobby.PickScreen;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.overlay.CharacterPortrait;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/** Scrollable, structured role walkthrough with icons, color-coded metrics, and scannable mechanics. */
public final class CharacterGuideScreen extends Screen {
    private static final String[] SLOT_LABELS = {
            "passive_a", "passive_b", "regular_a", "regular_b",
            "main_a", "main_b", "ultimate_a", "ultimate_b"
    };
    private static final String[] GROUP_KEYS = { "passive", "regular", "main", "ultimate" };
    private static final int[] GROUP_ACCENTS = {
            SkillChoiceTheme.GOLD, 0xFF72C6DC, SkillChoiceTheme.JADE, SkillChoiceTheme.GOLD_BRIGHT
    };

    private final Screen parent;
    private final CharacterType type;
    private int scroll, maximum;
    private int panelX, panelY, panelW, panelH;
    private final long openedAtMs = MenuMotion.nowMs();

    public CharacterGuideScreen(Screen parent, CharacterType type) {
        super(Component.translatable(type.nameKey()));
        this.parent = parent;
        this.type = type;
    }

    @Override
    protected void init() {
        panelW = Math.max(200, Math.min(488, width - 20));
        panelH = Math.max(168, Math.min(344, height - 20));
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;
        addRenderableWidget(LobbyTheme.button(panelX + (panelW - 104) / 2, panelY + panelH - 27, 104, 19,
                Component.translatable("gui.back"), b -> onClose()));
    }

    @Override
    public boolean isPauseScreen() { return false; }

    public boolean isQueueDraft() { return parent instanceof DraftScreen; }

    public boolean isChoosePreview() { return parent instanceof CharacterSelectScreen; }

    @Override
    public void tick() {
        if (!isChoosePreview() && (!ClientDataHolder.modEnabled()
                || parent instanceof PickScreen && !ClientDataHolder.pickActive())) {
            onClose();
        }
    }

    @Override
    public void onClose() { Minecraft.getInstance().setScreenAndShow(parent); }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        scroll = Math.clamp(scroll - (int) (dy * 26), 0, maximum);
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui, int mx, int my, float partial) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, panelX, panelY, panelW, panelH);

        // Header bar with portrait & role name
        LobbyTheme.subpanel(gui, panelX + 10, panelY + 8, 36, 36, false);
        CharacterPortrait.draw(gui, type, panelX + 12, panelY + 10, 32, 1);
        gui.fill(panelX + 52, panelY + 14, panelX + 54, panelY + 26, LobbyTheme.GOLD);
        gui.fill(panelX + 52, panelY + 24, panelX + 54, panelY + 26, LobbyTheme.JADE);
        gui.text(font, title.copy().withStyle(Style.EMPTY.withColor(SkillChoiceTheme.GOLD_BRIGHT).withBold(true)),
                panelX + 59, panelY + 15, SkillChoiceTheme.GOLD_BRIGHT);
        gui.text(font, Component.translatable("hero.guide.subtitle")
                        .withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)),
                panelX + 59, panelY + 28, SkillTextFormatter.MUTED);
        LobbyTheme.divider(gui, panelX + 10, panelY + 48, panelW - 20);

        int boxX = panelX + 10;
        int boxY = panelY + 54;
        int boxW = Math.max(40, panelW - 20);
        int boxBottom = Math.max(boxY + 20, panelY + panelH - 35);
        int viewportH = Math.max(1, boxBottom - boxY - 10);
        LobbyTheme.subpanel(gui, boxX, boxY, boxW, boxBottom - boxY, false);

        gui.enableScissor(boxX + 3, boxY + 3, boxX + boxW - 7, boxBottom - 3);
        int contentX = boxX + 8;
        int contentW = Math.max(40, boxW - 22);
        int y = boxY + 8 - scroll;

        boolean reworked = FirstGroupSkills.active(type.getId());
        y = drawOverviewCard(gui, contentX, y, contentW, reworked);
        y += 8;

        if (reworked) {
            var candidates = FirstGroupSkills.candidates(type.getId());
            for (int group = 0; group < 4; group++) {
                y = drawGroupHeader(gui, contentX, y, contentW, group);
                y += 4;
                for (int offset = 0; offset < 2; offset++) {
                    int idx = group * 2 + offset;
                    if (idx < candidates.size()) {
                        y = drawReworkedSkillCard(gui, contentX, y, contentW, candidates.get(idx), group);
                        y += 7;
                    }
                }
                y += 3;
            }
        } else {
            for (var passive : type.passives()) {
                y = drawLegacySkillCard(gui, contentX, y, contentW, passive, -1);
                y += 6;
            }
            for (int slot = 0; slot < CharacterType.SKILL_SLOTS; slot++) {
                var skill = type.skill(slot);
                if (skill != null) {
                    y = drawLegacySkillCard(gui, contentX, y, contentW, skill, slot);
                    y += 6;
                }
            }
        }

        int totalHeight = (y + scroll) - (boxY + 8);
        maximum = Math.max(0, totalHeight - viewportH);
        scroll = Math.clamp(scroll, 0, maximum);
        gui.disableScissor();

        LobbyTheme.scrollbar(gui, boxX + boxW - 5, boxY + 4, boxBottom - boxY - 8, scroll, maximum, viewportH);
        LobbyTheme.divider(gui, panelX + 10, panelY + panelH - 31, panelW - 20);
        super.extractRenderState(gui, mx, my, partial);
        LobbyTheme.endFloating(gui);
    }

    private List<net.minecraft.util.FormattedCharSequence> overviewLines(String text, int width, int color) {
        var rows = new java.util.ArrayList<net.minecraft.util.FormattedCharSequence>();
        for (String sentence : SkillTextFormatter.splitGuideClauses(text)) {
            rows.addAll(SkillTextFormatter.wrapFormatted(font, sentence, width, color));
        }
        return rows;
    }

    private int drawOverviewCard(GuiGraphicsExtractor gui, int x, int y, int w, boolean reworked) {
        int innerX = x + 9;
        int innerW = Math.max(24, w - 16);
        String guideText = Component.translatable("hero.guide." + type.getId()).getString();
        String controlText = Component.translatable(reworked ? "hero.guide.reworked_controls" : "hero.guide.controls").getString();

        var guideLines = overviewLines(guideText, innerW, SkillTextFormatter.BASE_TEXT);
        var controlLines = overviewLines(controlText, innerW, SkillTextFormatter.SUBTLE_TEXT);

        int h = 6 + 12 + guideLines.size() * 11 + 6 + 1 + 5 + controlLines.size() * 10 + 6;
        gui.fill(x, y, x + w, y + h, 0x9C0A1921);
        gui.fill(x, y, x + w, y + 1, 0x60C6A268);
        gui.fill(x, y + h - 1, x + w, y + h, 0x44426064);
        gui.fill(x, y, x + 2, y + h, SkillChoiceTheme.GOLD);

        int cy = y + 6;
        gui.text(font, Component.translatable("hero.guide.section_role")
                        .withStyle(Style.EMPTY.withColor(SkillChoiceTheme.GOLD_BRIGHT).withBold(true)),
                innerX, cy, SkillChoiceTheme.GOLD_BRIGHT);
        cy += 12;
        for (var line : guideLines) {
            gui.text(font, line, innerX, cy, 0xFFFFFFFF);
            cy += 11;
        }
        cy += 4;
        gui.fill(innerX, cy, x + w - 8, cy + 1, 0x3A6B8E8A);
        cy += 5;
        for (var line : controlLines) {
            gui.text(font, line, innerX, cy, 0xFFFFFFFF);
            cy += 10;
        }
        return y + h;
    }

    private int drawGroupHeader(GuiGraphicsExtractor gui, int x, int y, int w, int group) {
        int accent = GROUP_ACCENTS[group];
        String groupName = Component.translatable("screen.myriad.g1." + GROUP_KEYS[group]).getString();
        String rule = Component.translatable(group == 1 ? "screen.myriad.g1.both_short" : "screen.myriad.g1.one_short").getString();
        SkillChoiceTheme.diamond(gui, x + 4, y + 5, accent);
        MutableComponent heading = Component.literal(groupName)
                .withStyle(Style.EMPTY.withColor(accent).withBold(true))
                .append(Component.literal("  ·  " + rule).withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)));
        gui.text(font, heading, x + 11, y + 1, accent);
        int lineStart = Math.min(x + w - 8, x + 16 + font.width(heading));
        if (lineStart < x + w - 8) {
            gui.fill(lineStart, y + 5, x + w, y + 6, (0x55 << 24) | (accent & 0x00FFFFFF));
        }
        return y + 14;
    }

    private int drawReworkedSkillCard(GuiGraphicsExtractor gui, int x, int y, int w, AbilitySkill ability, int group) {
        int accent = GROUP_ACCENTS[group];
        int rank = ability.baseAvailable() ? 0 : 1;
        int pad = 8;
        int innerX = x + pad;
        int innerW = Math.max(28, w - pad * 2);

        String branch = Component.translatable("screen.myriad.choose." + SLOT_LABELS[ability.index()]).getString();
        String name = SkillTooltipDescriptions.abilityName(ability);
        String rankCap = Component.translatable("hero.guide.max_rank_tag", ability.maxRank()).getString();
        String costString = ability.isPassive()
                ? Component.translatable("screen.myriad.info.skill_passive_resource").getString()
                : formatResourceTag(ability.manaCost(rank), ability.getCooldownTicks(rank) / 20.0);

        String summary = SkillTooltipDescriptions.previewSummary(ability);
        var summaryClauses = SkillTextFormatter.splitClauses(summary);

        var metrics = new java.util.ArrayList<SkillTooltipDescriptions.MetricLine>();
        String fieldsKey = "skill.myriad." + ability.getId() + ".hover.fields";
        if (Language.getInstance().has(fieldsKey)) {
            String resolved = AbilityFormulaText.evaluate(
                    SkillTooltipDescriptions.fieldText(ability, fieldsKey, Math.max(1, rank)),
                    Math.max(1, rank), 1, com.myriad.character.FirstGroupGrowth.baselineSpellPower(), 0);
            for (String row : SkillTextFormatter.splitFieldRows(resolved)) {
                metrics.add(new SkillTooltipDescriptions.MetricLine(SkillTooltipDescriptions.MetricKind.STAT, row, ""));
            }
        }
        metrics.addAll(SkillTooltipDescriptions.previewMetricLines(ability, rank));
        boolean hasDamage = !ability.damageFormulas().isEmpty();

        String mechanicsText = SkillTooltipDescriptions.previewMechanicsText(ability, rank);
        var mechanicClauses = mechanicsText.equals(summary)
                ? List.<String>of() : SkillTextFormatter.splitGuideClauses(mechanicsText);
        String limitText = SkillTooltipDescriptions.previewLimit(ability, Math.max(1, rank));

        // Pre-measure height so we can paint card background cleanly first
        int headerH = 22;
        int summaryH = measureClauses(summaryClauses, innerW, 11, 2);
        int metricsH = 0;
        if (!metrics.isEmpty()) {
            metricsH = 6;
            for (int i = 0; i < metrics.size(); i++) {
                if (i > 0) metricsH += 2;
                var m = metrics.get(i);
                var wrapped = font.split(SkillTextFormatter.formatWithMutedTail(
                        m.primary(), m.secondary(), metricTextColor(m.kind())), Math.max(20, innerW - 10));
                metricsH += wrapped.size() * 10;
            }
            if (hasDamage) metricsH += 11;
            metricsH += 4;
        }
        int mechanicsH = 0;
        if (!mechanicClauses.isEmpty()) {
            mechanicsH = 14;
            for (int i = 0; i < mechanicClauses.size(); i++) {
                String clause = mechanicClauses.get(i);
                boolean tagged = clause.startsWith("【");
                if (i > 0) mechanicsH += tagged ? 5 : 2;
                int cw = Math.max(20, innerW - (tagged ? 7 : 10));
                mechanicsH += SkillTextFormatter.wrapPlain(font, clause, cw).size() * 10;
            }
        }
        int limitH = 0;
        if (!limitText.isEmpty()) {
            var limitLines = SkillTextFormatter.wrapPlain(font, limitText, Math.max(20, innerW - 10));
            limitH = 6 + 11 + limitLines.size() * 10 + 3;
        }

        int totalH = pad + headerH + 4 + summaryH
                + (metricsH > 0 ? 5 + metricsH : 0)
                + (mechanicsH > 0 ? 6 + mechanicsH : 0)
                + (limitH > 0 ? 5 + limitH : 0)
                + pad;

        // Card container
        gui.fill(x, y, x + w, y + totalH, 0xAC0A1820);
        gui.fill(x, y, x + w, y + 1, 0x585E8280);
        gui.fill(x, y + totalH - 1, x + w, y + totalH, 0x58334E52);
        gui.fill(x, y, x + 2, y + totalH, accent);
        gui.fill(x + w - 1, y, x + w, y + totalH, 0x44426064);

        // 1. Header: icon + branch + skill name + max rank + resource cost
        int cy = y + pad;
        Box iconBox = new Box(innerX, cy, 20, 20);
        SkillChoiceTheme.iconFrame(gui, iconBox, true, false);
        SkillIcon.drawArtwork(gui, font, iconBox.x() + 2, iconBox.y() + 2, 16, ability);

        int titleX = iconBox.right() + 6;
        MutableComponent titleLine = Component.literal("[" + branch + "] ")
                .withStyle(Style.EMPTY.withColor(accent))
                .append(Component.literal(name)
                        .withStyle(Style.EMPTY.withColor(SkillChoiceTheme.GOLD_BRIGHT).withBold(true)))
                .append(Component.literal("  " + rankCap).withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)));
        gui.text(font, titleLine, titleX, cy + 1, 0xFFFFFFFF);
        gui.text(font, SkillTextFormatter.formatCostLine(costString), titleX, cy + 12, 0xFFFFFFFF);
        cy += headerH;
        gui.fill(innerX, cy, x + w - pad, cy + 1, 0x406A8E88);
        cy += 4;

        // 2. Core summary
        cy = drawClauses(gui, summaryClauses, innerX, cy, innerW, 11, 2);

        // 3. Key values & damage strip
        if (!metrics.isEmpty()) {
            cy += 5;
            int boxTop = cy;
            gui.fill(innerX, boxTop, innerX + innerW, boxTop + metricsH, 0x8C0D2028);
            gui.fill(innerX, boxTop, innerX + innerW, boxTop + 1, 0x44588A82);
            gui.fill(innerX, boxTop + metricsH - 1, innerX + innerW, boxTop + metricsH, 0x44588A82);
            int my = boxTop + 4;
            for (int i = 0; i < metrics.size(); i++) {
                if (i > 0) my += 2;
                var m = metrics.get(i);
                int rowStart = my;
                var wrapped = font.split(SkillTextFormatter.formatWithMutedTail(
                        m.primary(), m.secondary(), metricTextColor(m.kind())), Math.max(20, innerW - 10));
                for (var line : wrapped) {
                    gui.text(font, line, innerX + 7, my, 0xFFFFFFFF);
                    my += 10;
                }
                gui.fill(innerX + 2, rowStart + 1, innerX + 4, Math.max(rowStart + 7, my - 2), metricAccent(m.kind()));
            }
            if (hasDamage) {
                my += 1;
                gui.text(font, Component.translatable("screen.myriad.hover.pre_mitigation_note")
                                .withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)),
                        innerX + 7, my, SkillTextFormatter.MUTED);
            }
            cy = boxTop + metricsH;
        }

        // 4. Detailed mechanics
        if (!mechanicClauses.isEmpty()) {
            cy += 6;
            gui.text(font, Component.translatable("hero.guide.section_mechanics")
                            .withStyle(Style.EMPTY.withColor(SkillChoiceTheme.GOLD).withBold(true)),
                    innerX, cy, SkillChoiceTheme.GOLD);
            cy += 12;
            for (int i = 0; i < mechanicClauses.size(); i++) {
                String clause = mechanicClauses.get(i);
                boolean tagged = clause.startsWith("【");
                if (i > 0) cy += tagged ? 5 : 2;
                if (tagged) {
                    int blockTop = cy;
                    var wrapped = SkillTextFormatter.wrapFormatted(font, clause,
                            Math.max(20, innerW - 7), SkillTextFormatter.SUBTLE_TEXT);
                    for (var line : wrapped) {
                        gui.text(font, line, innerX + 6, cy, 0xFFFFFFFF);
                        cy += 10;
                    }
                    gui.fill(innerX + 1, blockTop, innerX + 3, Math.max(blockTop + 8, cy - 2), SkillChoiceTheme.GOLD);
                } else {
                    gui.text(font, Component.literal("·").withStyle(Style.EMPTY.withColor(accent)),
                            innerX + 2, cy, accent);
                    var wrapped = SkillTextFormatter.wrapFormatted(font, clause,
                            Math.max(20, innerW - 10), SkillTextFormatter.SUBTLE_TEXT);
                    for (var line : wrapped) {
                        gui.text(font, line, innerX + 9, cy, 0xFFFFFFFF);
                        cy += 10;
                    }
                }
            }
        }

        // 5. Limits / Caution box
        if (!limitText.isEmpty()) {
            cy += 5;
            int boxTop = cy;
            gui.fill(innerX, boxTop, innerX + innerW, boxTop + limitH, 0x462B1D0E);
            gui.fill(innerX, boxTop, innerX + 2, boxTop + limitH, SkillTextFormatter.CAUTION);
            int ly = boxTop + 4;
            gui.text(font, Component.translatable("screen.myriad.hover.limit_header")
                            .withStyle(Style.EMPTY.withColor(SkillTextFormatter.CAUTION).withBold(true)),
                    innerX + 6, ly, SkillTextFormatter.CAUTION);
            ly += 11;
            for (var line : SkillTextFormatter.wrapFormatted(font, limitText,
                    Math.max(20, innerW - 10), SkillTextFormatter.CAUTION_TEXT)) {
                gui.text(font, line, innerX + 6, ly, 0xFFFFFFFF);
                ly += 10;
            }
        }

        return y + totalH;
    }

    private int drawLegacySkillCard(GuiGraphicsExtractor gui, int x, int y, int w, Skill skill, int slot) {
        int pad = 8;
        int innerX = x + pad;
        int innerW = Math.max(28, w - pad * 2);
        String prefix = slot == 4 ? com.myriad.client.overlay.KeyHintOverlay.keyName(com.myriad.MyriadClient.KEY_SKILL_F).getString()
                : skillCap(slot);
        String name = Component.translatable(skill.nameKey()).getString();
        String desc = SkillTooltipDescriptions.describe(skill, 1);
        var clauses = SkillTextFormatter.splitGuideClauses(desc);
        String resource = slot < 0
                ? Component.translatable("screen.myriad.info.skill_passive_resource").getString()
                : formatResourceTag(skill.getManaCost(), skill.getCooldownTicks(1) / 20.0);

        int bodyH = measureClauses(clauses, innerW, 11, 2);
        int totalH = pad + 22 + 4 + bodyH + pad;
        int accent = slot < 0 ? SkillChoiceTheme.GOLD : (skill.isUltimate() ? SkillChoiceTheme.GOLD_BRIGHT : SkillChoiceTheme.JADE);

        gui.fill(x, y, x + w, y + totalH, 0xAC0A1820);
        gui.fill(x, y, x + 2, y + totalH, accent);

        int cy = y + pad;
        MutableComponent heading = Component.literal("[" + prefix + "] ")
                .withStyle(Style.EMPTY.withColor(accent))
                .append(Component.literal(name).withStyle(Style.EMPTY.withColor(SkillChoiceTheme.GOLD_BRIGHT).withBold(true)));
        gui.text(font, heading, innerX, cy, 0xFFFFFFFF);
        gui.text(font, SkillTextFormatter.formatCostLine(resource), innerX, cy + 11, 0xFFFFFFFF);
        cy += 24;
        drawClauses(gui, clauses, innerX, cy, innerW, 11, 2);
        return y + totalH;
    }

    private int measureClauses(List<String> clauses, int width, int lineStep, int gap) {
        if (clauses.isEmpty()) return 0;
        if (clauses.size() == 1) {
            return SkillTextFormatter.wrapPlain(font, clauses.getFirst(), width).size() * lineStep;
        }
        int total = 0;
        for (int i = 0; i < clauses.size(); i++) {
            if (i > 0) total += gap;
            total += SkillTextFormatter.wrapPlain(font, clauses.get(i), Math.max(20, width - 9)).size() * lineStep;
        }
        return total;
    }

    private int drawClauses(GuiGraphicsExtractor gui, List<String> clauses, int x, int y, int width, int lineStep, int gap) {
        if (clauses.isEmpty()) return y;
        if (clauses.size() == 1) {
            for (var line : SkillTextFormatter.wrapFormatted(font, clauses.getFirst(), width, SkillTextFormatter.BASE_TEXT)) {
                gui.text(font, line, x, y, 0xFFFFFFFF);
                y += lineStep;
            }
            return y;
        }
        for (int i = 0; i < clauses.size(); i++) {
            if (i > 0) y += gap;
            gui.text(font, Component.literal("▸").withStyle(Style.EMPTY.withColor(SkillChoiceTheme.GOLD)),
                    x, y, SkillChoiceTheme.GOLD);
            for (var line : SkillTextFormatter.wrapFormatted(font, clauses.get(i),
                    Math.max(20, width - 9), SkillTextFormatter.BASE_TEXT)) {
                gui.text(font, line, x + 8, y, 0xFFFFFFFF);
                y += lineStep;
            }
        }
        return y;
    }

    private static String formatResourceTag(float mana, double cooldownSeconds) {
        String manaPart = mana <= 0.001f
                ? Component.translatable("screen.myriad.hover.free").getString()
                : Component.translatable("screen.myriad.hover.mana", AbilityFormulaText.amount(mana)).getString();
        String cdPart = Component.translatable("screen.myriad.hover.cd", AbilityFormulaText.amount(cooldownSeconds)).getString();
        return manaPart + " · " + cdPart;
    }

    private static int metricAccent(SkillTooltipDescriptions.MetricKind kind) {
        return switch (kind) {
            case PHYSICAL -> SkillTextFormatter.PHYSICAL;
            case MAGIC -> SkillTextFormatter.MAGIC;
            case TRUE -> SkillTextFormatter.TRUE_DMG;
            case HEAL -> SkillTextFormatter.HEAL;
            case SHIELD -> SkillTextFormatter.SHIELD;
            case TOTAL -> SkillChoiceTheme.GOLD_BRIGHT;
            case STAT -> SkillTextFormatter.STAT_ACCENT;
        };
    }

    private static int metricTextColor(SkillTooltipDescriptions.MetricKind kind) {
        return switch (kind) {
            case PHYSICAL -> 0xFFFFD8C0;
            case MAGIC -> 0xFFCDE7FF;
            case TRUE -> SkillTextFormatter.TRUE_DMG;
            case HEAL -> 0xFFC5F5D6;
            case SHIELD -> 0xFFC6F3F8;
            case TOTAL -> SkillChoiceTheme.GOLD_BRIGHT;
            case STAT -> SkillTextFormatter.BASE_TEXT;
        };
    }
}
