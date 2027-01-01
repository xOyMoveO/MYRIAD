package com.myriad.client.gui.lobby;

import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.choice.StructuredDetailView;
import com.myriad.client.hud.SkillHoverDetails;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.hud.TermHints;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/** Shared card frame for the formal draft and the shorter, rank-aware duel preview. */
final class DraftSkillPreview {
    private static final String[] CATEGORIES = {"passive_a", "passive_b", "regular_a", "regular_b",
            "main_a", "main_b", "ultimate_a", "ultimate_b"};
    private static final int ICON = 16;
    private final Font font;
    private final AbilitySkill skill;
    private final int width;
    private final Language language;
    private final List<FormattedCharSequence> heading, footer;
    private final StructuredDetailView body;
    private final int headerHeight, footerHeight;

    DraftSkillPreview(Font font, AbilitySkill skill, int width) {
        this(font, skill, width, -1);
    }

    DraftSkillPreview(Font font, AbilitySkill skill, int width, int allocatedRank) {
        this.font = font;
        this.skill = skill;
        this.width = width;
        this.language = Language.getInstance();
        int inner = width - 12;
        boolean duel = allocatedRank >= 0;
        int rank = Math.max(allocatedRank, skill.baseAvailable() ? 0 : 1);
        String name = SkillTooltipDescriptions.abilityName(skill);
        var title = Component.literal(name).withStyle(Style.EMPTY.withColor(Astral.GOLD).withBold(true));
        if (duel) title.append("   ").append(HeroArchiveScreen.label("rank", rank).copy()
                .withStyle(style -> style.withColor(Astral.JADE).withBold(false)));
        heading = font.split(title, Math.max(16, inner - ICON - 5));
        headerHeight = Math.max(ICON, heading.size() * (font.lineHeight + 1)) + 6;
        footer = font.split(Component.translatable(duel ? "duel.myriad.build.scroll" : "lobby.myriad.draft.skill_scroll")
                .withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)), Math.max(16, inner));
        footerHeight = footer.size() * (font.lineHeight + 1) + 4;

        body = new StructuredDetailView(font, Math.max(48, inner - 4));
        if (duel) {
            body.formattedParagraph(SkillTooltipDescriptions.previewSummary(skill), SkillTextFormatter.BASE_TEXT, true);
            for (var cost : HeroArchiveScreen.costs(skill, rank)) {
                body.banner(SkillTextFormatter.formatCostLine(cost.text().getString()), SkillTextFormatter.MANA, 0xAD0D222E);
            }
            body.cautionBox(Component.translatable("screen.myriad.hover.limit_header").getString(),
                    SkillTooltipDescriptions.previewLimit(skill, rank));
            return;
        }

        // Only the formal draft shows level-one damage estimates and full mechanics.
        String group = Component.translatable("screen.myriad.choose." + CATEGORIES[skill.index()]).getString();
        String summary = SkillTooltipDescriptions.previewSummary(skill);
        String costs = skill.isPassive()
                ? Component.translatable("screen.myriad.info.skill_passive_resource").getString()
                : HeroArchiveScreen.costs(skill, rank).stream().map(c -> c.text().getString()).collect(Collectors.joining(" · "));
        String fieldsKey = "skill.myriad." + skill.getId() + ".hover.fields";
        var entries = new ArrayList<SkillTooltipDescriptions.MetricLine>();
        if (language.has(fieldsKey)) {
            String fields = AbilityFormulaText.evaluate(SkillTooltipDescriptions.fieldText(skill, fieldsKey, rank),
                    rank, 1, FirstGroupGrowth.baselineSpellPower(), 0);
            for (String row : SkillTextFormatter.splitFieldRows(fields)) {
                entries.add(new SkillTooltipDescriptions.MetricLine(SkillTooltipDescriptions.MetricKind.STAT, row, ""));
            }
        }
        entries.addAll(SkillTooltipDescriptions.previewMetricLines(skill, rank));
        String limit = SkillTooltipDescriptions.previewLimit(skill, rank);
        var detail = new SkillHoverDetails(name, group, rank + "/" + skill.maxRank(), false, summary, costs, "",
                entries.stream().map(SkillTooltipDescriptions.MetricLine::plainText).toList(), List.copyOf(entries),
                !skill.damageFormulas().isEmpty(), limit, "");
        body.formattedParagraph(HeroArchiveScreen.label("basis").getString(), SkillTextFormatter.MUTED, false);
        body.formattedParagraph(HeroArchiveScreen.label(FirstGroupSkills.opposite(skill.index()) < 0
                ? "both" : "exclusive").getString(), Astral.JADE, false);
        if (skill.isPassive()) body.formattedParagraph(Component.translatable("myriad.skill.passive", 1).getString(),
                Astral.JADE, false);
        body.addSkillDetails(detail, null, null);
        String mechanics = SkillTooltipDescriptions.previewMechanicsText(skill, rank);
        if (!mechanics.isBlank() && !mechanics.equals(summary)) {
            body.sectionTitle(Component.translatable("myriad.archive.mechanics").getString(), Astral.GOLD);
            for (String clause : SkillTextFormatter.splitGuideClauses(mechanics)) {
                body.formattedParagraph(clause, SkillTextFormatter.BASE_TEXT, false);
            }
        }
    }

    boolean matches(AbilitySkill next, int nextWidth) {
        return skill == next && width == nextWidth && language == Language.getInstance();
    }

    DraftSkillPreviewLayout layout(int screenWidth, int bar, Box anchor) {
        return DraftSkillPreviewLayout.create(screenWidth, bar, anchor, headerHeight, body.totalHeight(), footerHeight);
    }

    DraftSkillPreviewLayout duelLayout(Box area, Box anchor) {
        return DraftSkillPreviewLayout.duel(area, anchor, headerHeight, body.totalHeight(), footerHeight);
    }

    void draw(GuiGraphicsExtractor g, DraftSkillPreviewLayout layout, int scroll) {
        var panel = layout.panel();
        var header = layout.header();
        var view = layout.body();
        var foot = layout.footer();
        g.nextStratum();
        TermHints.occlude(panel.x(), panel.y(), panel.w(), panel.h());
        g.fill(panel.x(), panel.y(), panel.right(), panel.bottom(), 0xFA091725);
        g.outline(panel.x(), panel.y(), panel.w(), panel.h(), 0xFF508F98);
        g.fill(panel.x() + 1, panel.y() + 1, panel.right() - 1, panel.y() + 2, Astral.GOLD);

        g.enableScissor(header.x(), header.y(), header.right(), header.bottom());
        SkillIcon.drawArtwork(g, font, header.x(), header.y() + 2, ICON, skill);
        int y = header.y() + 2;
        for (var line : heading) {
            g.text(font, line, header.x() + ICON + 5, y, 0xFFFFFFFF);
            y += font.lineHeight + 1;
        }
        g.disableScissor();
        g.fill(header.x(), header.bottom() - 2, header.right(), header.bottom() - 1, 0x667EB7B5);
        body.render(g, view.x(), view.y(), view.w(), view.h(), scroll);

        if (foot.h() == 0) return;
        g.fill(foot.x(), foot.y(), foot.right(), foot.y() + 1, 0x667EB7B5);
        g.enableScissor(foot.x(), foot.y(), foot.right(), foot.bottom());
        y = foot.y() + 2;
        for (var line : footer) {
            g.text(font, line, foot.x(), y, 0xFFFFFFFF);
            y += font.lineHeight + 1;
        }
        g.disableScissor();
    }
}
