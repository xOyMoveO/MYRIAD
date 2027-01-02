package com.myriad.client.gui.choice;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.hud.SkillHoverDetails;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.client.hud.SkillTooltipDescriptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.data.AtlasIds;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * Structured, color-coded skill hover card with clear hierarchy:
 * Header -> Resource Bar -> Core Summary -> Typed Stats/Scaling -> Limits -> Base Form.
 */
final class SkillHoverCard {
    private static final int PAPER = 0xFA09161D, EDGE = 0xFF9C7F54;
    private static final int JADE = 0xFF95D5C5, AMBER = 0xFFF2C472, MUTED = 0xFF9BB4B2;
    private static final int STRIP_BG = 0xAA0D1E26, STRIP_EDGE = 0x5265958D;
    private static final int COST_BG = 0x990D222B, CAUTION_BG = 0x452A1D0E;
    private static final Identifier DEFAULT_SKIN = skin("default");
    private static final Identifier FRAME = skin("scene_frame");
    private static final Map<String, Identifier> ROLE_SCENES = FirstGroupSkills.ROLES.stream()
            .collect(Collectors.toUnmodifiableMap(Function.identity(),
                    role -> Identifier.fromNamespaceAndPath("myriad", "textures/gui/skill_choice/tooltip/scene/" + role + ".png")));

    private record Line(int x, int y, FormattedCharSequence text) {}
    private record Bar(int x, int y, int w, int h, int color) {}
    private record Face(int width, int height, int pad, int icon, int textRight,
            List<Bar> decorations, List<Line> lines) {}
    private record Placement(Box box, Face face, float scale, int side, int overlap) {}

    private SkillHoverCard() {}

    static void draw(GuiGraphicsExtractor g, Font font, SkillChoiceLayout layout, int width,
            AbilitySkill skill, SkillHoverDetails info) {
        Box anchor = layout.skillIcon(skill.index()).intersect(layout.viewport());
        var regions = SkillChoiceTooltipLayout.skillRegions(width, layout.footerDividerY(), anchor);
        Placement best = choose(font, layout, anchor, regions, info, false);
        if (best == null) best = choose(font, layout, anchor, regions, info, true);
        if (best != null) paint(g, font, skill, info, best);
    }

    /** A fixed preview never covers the active skill grid or changes the confirmation target. */
    static void inside(GuiGraphicsExtractor g, Font font, Box region, AbilitySkill skill, SkillHoverDetails info) {
        Face face = measure(font, info, Math.max(180, region.w()), true);
        float scale = Math.min(1F, Math.min(region.w() / (float)face.width, region.h() / (float)face.height));
        paint(g, font, skill, info, new Placement(region, face, scale, 0, 0));
    }

    private static void paint(GuiGraphicsExtractor g, Font font, AbilitySkill skill,
            SkillHoverDetails info, Placement best) {
        var box = best.box;
        var face = best.face;
        g.nextStratum();
        g.pose().pushMatrix();
        g.pose().translate(box.x(), box.y());
        g.pose().scale(best.scale);
        int w = face.width, h = face.height, pad = face.pad;
        g.fill(1, 2, w + 2, h + 2, 0x9203080C);
        var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.GUI);
        Identifier background = availableSkin(atlas, skill.role());
        if (background != null && background.equals(ROLE_SCENES.get(skill.role()))) {
            drawScene(g, atlas, background, face);
        } else if (background != null) {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, background, 0, 0, w, h);
            g.fill(2, 2, face.textRight + 3, h - 2, 0xA808141C);
        } else {
            g.fill(0, 0, w, h, EDGE);
            g.fill(1, 1, w - 1, h - 1, PAPER);
            for (int x : new int[]{2, w - 6}) {
                for (int y : new int[]{2, h - 3}) g.fill(x, y, x + 4, y + 1, JADE);
            }
        }
        for (var bar : face.decorations) {
            g.fill(bar.x, bar.y, bar.x + bar.w, bar.y + bar.h, bar.color);
        }
        SkillChoiceTheme.iconFrame(g, new Box(pad - 1, pad - 1, face.icon + 2, face.icon + 2), !info.locked(), info.locked());
        SkillIcon.drawArtwork(g, font, pad, pad, face.icon, skill);
        for (var line : face.lines) g.text(font, line.text, line.x, line.y, 0xFFFFFFFF);
        g.pose().popMatrix();
    }

    private static void drawScene(GuiGraphicsExtractor g, TextureAtlas atlas, Identifier scene, Face face) {
        int w = face.width, h = face.height;
        g.fill(0, 0, w, h, PAPER);
        int innerW = w - 4, innerH = h - 4;
        int imageW = Math.max(innerW, innerH * 2);
        int imageH = (imageW + 1) / 2;
        // Crop the left and, when necessary, the top and bottom equally. Never nine-slice the landscape.
        g.blit(RenderPipelines.GUI_TEXTURED, scene, 2, 2,
                imageW - innerW, (imageH - innerH) / 2, innerW, innerH, innerW, innerH, imageW, imageH);
        // High-contrast reading veil across the text zone with a smooth feather into the right-side art.
        int veilRight = Math.min(w - 2, face.textRight + 3);
        g.fill(2, 2, veilRight, h - 2, 0xDA08141C);
        int fade = Math.min(30, w - 2 - veilRight);
        for (int i = 0; i < fade; i++) {
            int alpha = 218 * (fade - i) / (fade + 1);
            g.fill(veilRight + i, 2, veilRight + i + 1, h - 2, alpha << 24 | 0x08141C);
        }
        if (atlas.getSprite(FRAME) != atlas.missingSprite())
            g.blitSprite(RenderPipelines.GUI_TEXTURED, FRAME, 0, 0, w, h);
        else g.outline(0, 0, w, h, EDGE);
    }

    private static Identifier skin(String role) {
        return Identifier.fromNamespaceAndPath("myriad", "skill_choice/tooltip/" + role);
    }

    private static Identifier availableSkin(TextureAtlas atlas, String role) {
        Identifier scene = ROLE_SCENES.get(role);
        if (scene != null && Minecraft.getInstance().getResourceManager().getResource(scene).isPresent()) return scene;
        return atlas.getSprite(DEFAULT_SKIN) != atlas.missingSprite() ? DEFAULT_SKIN : null;
    }

    private static Placement choose(Font font, SkillChoiceLayout layout, Box anchor, List<Box> regions,
            SkillHoverDetails info, boolean compact) {
        Placement best = null;
        for (int side = 0; side < regions.size(); side++) {
            Box region = regions.get(side);
            if (region.w() < (compact ? 32 : 168) || region.h() < 16) continue;
            int width = Math.clamp(region.w(), compact ? 156 : 176, compact ? 324 : 396);
            Face face = measure(font, info, width, compact);
            float scale = Math.min(1f, Math.min(region.w() / (float) width, region.h() / (float) face.height));
            if (!compact && scale < 1f) continue;
            int w = Math.min(region.w(), (int) Math.ceil(width * scale));
            int h = Math.min(region.h(), (int) Math.ceil(face.height * scale));
            int x = switch (side) {
                case 0 -> region.x();
                case 1 -> region.right() - w;
                default -> Math.clamp(anchor.x(), region.x(), region.right() - w);
            };
            int y = switch (side) {
                case 2 -> region.bottom() - h;
                case 3 -> region.y();
                default -> Math.clamp(anchor.y(), region.y(), region.bottom() - h);
            };
            Box box = new Box(x, y, w, h);
            int overlap = 0;
            for (int i = 0; i < 8; i++) {
                var covered = box.intersect(layout.skillIcon(i)).intersect(layout.viewport());
                overlap += covered.w() * covered.h();
            }
            var option = new Placement(box, face, scale, side, overlap);
            if (best == null || better(option, best)) best = option;
            if (best.side < 2 && best.face.width >= 380 && best.scale == 1f && best.overlap == 0) return best;
        }
        return best;
    }

    private static boolean better(Placement a, Placement b) {
        if (a.scale != b.scale) return a.scale > b.scale;
        if (a.side / 2 != b.side / 2) return a.side / 2 < b.side / 2;
        if ((a.face.width >= 310) != (b.face.width >= 310)) return a.face.width >= 310;
        return a.overlap < b.overlap;
    }

    private static Face measure(Font font, SkillHoverDetails info, int w, boolean compact) {
        int pad = compact ? 6 : 9;
        int sectionGap = compact ? 4 : 6;
        int itemGap = compact ? 2 : 3;
        int icon = compact ? 14 : 20;
        int textRight = Math.min(w - pad, Math.max(compact ? 186 : 228, Math.round(w * .68f)));
        int inner = textRight - pad;
        int titleX = pad + icon + 6;
        int titleW = Math.max(24, textRight - titleX);
        var lines = new ArrayList<Line>();
        var bars = new ArrayList<Bar>();

        // 1. Header: Skill name + group tag + rank status
        MutableComponent nameComp = Component.literal(info.name())
                .withStyle(Style.EMPTY.withColor(SkillChoiceTheme.GOLD_BRIGHT).withBold(true));
        int y = append(lines, font, nameComp, titleX, pad, titleW, 1);
        if (!compact) {
            MutableComponent meta = Component.literal(info.group()).withStyle(Style.EMPTY.withColor(MUTED));
            y = append(lines, font, meta, titleX, y, titleW, 1);
        }
        y = Math.max(pad + icon + 2, y + 1);
        int rankColor = info.locked() ? AMBER : (info.rank().contains("已满") || info.rank().contains("Max"))
                ? SkillChoiceTheme.GOLD : JADE;
        y = append(lines, font, Component.literal(info.rank()).withStyle(Style.EMPTY.withColor(rankColor)),
                pad, y, inner, 1);

        // Header hairline divider
        y += 2;
        bars.add(new Bar(pad, y, inner, 1, 0x6EC6A268));
        y += 4;

        // 2. Resource bar (Mana & Cooldown / Recast)
        if (!info.costs().isEmpty()) {
            int costTop = y - 1;
            int costTextY = append(lines, font, SkillTextFormatter.formatCostLine(info.costs()),
                    pad + 5, y + 1, Math.max(20, inner - 7), 1);
            if (!info.timer().isEmpty()) {
                lines.add(new Line(pad + 5, costTextY, SkillTextFormatter.formatCostLine(info.timer()).getVisualOrderText()));
                costTextY += font.lineHeight + 1;
            }
            int costH = costTextY - costTop + 1;
            bars.add(new Bar(pad, costTop, inner, costH, COST_BG));
            bars.add(new Bar(pad, costTop, 2, costH, SkillTextFormatter.MANA));
            y = costTop + costH + sectionGap;
        }

        // 3. Core summary (split multi-phase clauses cleanly with CJK Kinsoku wrapping)
        var summaryClauses = SkillTextFormatter.splitClauses(info.summary());
        if (summaryClauses.size() <= 1) {
            y = appendFormatted(lines, font, info.summary(), pad, y, inner, SkillTextFormatter.BASE_TEXT, 1);
        } else {
            for (int i = 0; i < summaryClauses.size(); i++) {
                if (i > 0) y += itemGap;
                y = appendBulleted(lines, font, "▸", SkillChoiceTheme.GOLD,
                        summaryClauses.get(i), pad, y, inner, 8, SkillTextFormatter.BASE_TEXT, 1);
            }
        }

        // 4. Key values, scaling & damage panel
        var entries = info.metricEntries();
        if (!entries.isEmpty()) {
            y += sectionGap;
            int panelTop = y;
            int py = panelTop + 3;
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) py += itemGap;
                var entry = entries.get(i);
                int accent = metricAccent(entry.kind());
                int rowStart = py;
                py = appendMetric(lines, font, entry.primary(), entry.secondary(),
                        pad + 6, py, Math.max(20, inner - 8), metricBaseColor(entry.kind()), 1);
                bars.add(new Bar(pad + 2, rowStart + 1, 2, Math.max(6, py - rowStart - 2), accent));
            }
            if (info.hasDamage()) {
                py += 2;
                Component note = Component.translatable("screen.myriad.hover.pre_mitigation_note")
                        .withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED));
                py = append(lines, font, note, pad + 6, py, Math.max(20, inner - 8), 1);
            }
            int panelBottom = py + 2;
            // Insert panel background before accent bars so accents render cleanly on top
            int insertAt = Math.max(0, bars.size() - entries.size());
            bars.add(insertAt, new Bar(pad, panelTop, inner, panelBottom - panelTop, STRIP_BG));
            bars.add(insertAt + 1, new Bar(pad, panelTop, inner, 1, STRIP_EDGE));
            bars.add(insertAt + 2, new Bar(pad, panelBottom - 1, inner, 1, STRIP_EDGE));
            y = panelBottom;
        }

        // 5. Limits & caveats
        if (!info.condition().isEmpty()) {
            y += sectionGap;
            int boxTop = y;
            int cy = boxTop + 2;
            String label = Component.translatable("screen.myriad.hover.limit_header").getString();
            var limitClauses = SkillTextFormatter.splitClauses(info.condition());
            if (limitClauses.size() <= 1) {
                cy = append(lines, font,
                        Component.literal(label).withStyle(Style.EMPTY.withColor(SkillTextFormatter.CAUTION).withBold(true)),
                        pad + 5, cy, Math.max(20, inner - 7), 1);
                cy = appendFormatted(lines, font, info.condition(), pad + 5, cy, Math.max(20, inner - 7),
                        SkillTextFormatter.CAUTION_TEXT, 1);
            } else {
                cy = append(lines, font,
                        Component.literal(label).withStyle(Style.EMPTY.withColor(SkillTextFormatter.CAUTION).withBold(true)),
                        pad + 5, cy, Math.max(20, inner - 7), 1);
                for (int i = 0; i < limitClauses.size(); i++) {
                    if (i > 0) cy += 1;
                    cy = appendBulleted(lines, font, "·", SkillTextFormatter.CAUTION,
                            limitClauses.get(i), pad + 5, cy, Math.max(20, inner - 7), 7,
                            SkillTextFormatter.CAUTION_TEXT, 1);
                }
            }
            int boxH = cy - boxTop + 2;
            bars.add(new Bar(pad, boxTop, inner, boxH, CAUTION_BG));
            bars.add(new Bar(pad, boxTop, 2, boxH, SkillTextFormatter.CAUTION));
            y = boxTop + boxH;
        }

        // 6. Base form note when displaying recast or alternate stance
        if (!info.usual().isEmpty()) {
            y += sectionGap;
            bars.add(new Bar(pad, y, inner, 1, 0x44809C9A));
            y += 3;
            String baseLabel = Component.translatable("screen.myriad.hover.base_form_header").getString();
            y = append(lines, font,
                    Component.literal(baseLabel).withStyle(Style.EMPTY.withColor(MUTED).withBold(true)),
                    pad, y, inner, 1);
            y = appendFormatted(lines, font, info.usual(), pad, y, inner, SkillTextFormatter.SUBTLE_TEXT, 1);
        }

        y = append(lines, font, Component.translatable("myriad.term.hint")
                .withStyle(Style.EMPTY.withColor(MUTED)), pad, y + sectionGap, inner, 1);
        int height = y + pad;
        if (!compact && w >= 280) height = Math.max(height, w / 2);
        return new Face(w, height, pad, icon, textRight, bars, lines);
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

    private static int metricBaseColor(SkillTooltipDescriptions.MetricKind kind) {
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

    private static int append(List<Line> target, Font font, Component value, int x, int y, int width, int extraLeading) {
        for (var line : font.split(value, Math.max(16, width))) {
            target.add(new Line(x, y, line));
            y += font.lineHeight + extraLeading;
        }
        return y;
    }

    private static int appendFormatted(List<Line> target, Font font, String text,
            int x, int y, int width, int baseColor, int extraLeading) {
        for (var line : SkillTextFormatter.wrapFormatted(font, text, Math.max(16, width), baseColor)) {
            target.add(new Line(x, y, line));
            y += font.lineHeight + extraLeading;
        }
        return y;
    }

    private static int appendBulleted(List<Line> target, Font font, String glyph, int glyphColor,
            String text, int x, int y, int width, int indent, int baseColor, int extraLeading) {
        var wrapped = SkillTextFormatter.wrapFormatted(font, text, Math.max(16, width - indent), baseColor);
        for (int i = 0; i < wrapped.size(); i++) {
            if (i == 0) {
                target.add(new Line(x, y, Component.literal(glyph).withStyle(Style.EMPTY.withColor(glyphColor)).getVisualOrderText()));
            }
            target.add(new Line(x + indent, y, wrapped.get(i)));
            y += font.lineHeight + extraLeading;
        }
        return y;
    }

    private static int appendMetric(List<Line> target, Font font, String primary, String secondary,
            int x, int y, int width, int baseColor, int extraLeading) {
        if (secondary == null || secondary.isEmpty()) {
            return appendFormatted(target, font, primary, x, y, width, baseColor, extraLeading);
        }
        String full = primary + secondary;
        if (font.width(full) <= width) {
            target.add(new Line(x, y, SkillTextFormatter.formatWithMutedTail(primary, secondary, baseColor).getVisualOrderText()));
            return y + font.lineHeight + extraLeading;
        }
        int nextY = appendFormatted(target, font, primary, x, y, width, baseColor, extraLeading);
        String cleanTail = secondary.replaceFirst("^\\s*·\\s*", "");
        for (String line : SkillTextFormatter.wrapPlain(font, cleanTail, Math.max(16, width - 4))) {
            target.add(new Line(x + 4, nextY, Component.literal(line).withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)).getVisualOrderText()));
            nextY += font.lineHeight + extraLeading;
        }
        return nextY;
    }
}
