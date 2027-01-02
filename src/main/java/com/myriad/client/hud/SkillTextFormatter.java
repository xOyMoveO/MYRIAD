package com.myriad.client.hud;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * Shared semantic text highlighter and clause splitter for all skill descriptions,
 * hover cards, hero guides, and selection tooltips.
 */
public final class SkillTextFormatter {
    public static final int BASE_TEXT = 0xFFE6EEEC;
    public static final int SUBTLE_TEXT = 0xFFC5D7D5;
    public static final int MUTED = 0xFF8FA9A8;
    public static final int NUMBER = 0xFFF7DF96;
    public static final int PHYSICAL = 0xFFFFA06A;
    public static final int MAGIC = 0xFF7EC8FF;
    public static final int TRUE_DMG = 0xFFFFF4C6;
    public static final int HEAL = 0xFF7CE8A4;
    public static final int SHIELD = 0xFF7CE3EE;
    public static final int MANA = 0xFF74BAFF;
    public static final int COOLDOWN = 0xFFA2E2DC;
    public static final int CONTROL = 0xFFE6C8FF;
    public static final int TAG_GOLD = 0xFFF7D586;
    public static final int CAUTION = 0xFFF2C472;
    public static final int CAUTION_TEXT = 0xFFEAD6AE;
    public static final int STAT_ACCENT = 0xFF91D9CA;

    private static final Pattern TOKEN = Pattern.compile(
            "(?<tag>【[^】]{1,20}】|「[^」]{1,16}」)"
            + "|(?<phys>额外物攻|物理伤害|物理灼伤|物理斩杀|物理增伤|物理防御|物理穿透|物伤|物攻|物理|Physical(?:\\s+damage)?|physical\\s+damage)"
            + "|(?<magic>魔法伤害|法术伤害|魔法余震|魔法引爆|魔法穿透|法术吸血|魔伤|法强|魔法|Magic(?:\\s+damage)?|magic\\s+damage)"
            + "|(?<trueDmg>真实伤害|真实斩杀|真伤|真实|True(?:\\s+damage)?|true\\s+damage)"
            + "|(?<heal>治疗量?|回血|已损生命|最大生命|Heal(?:ing)?|heal(?:ing)?)"
            + "|(?<shield>护盾值?|霜盾|驻地盾|共振盾|护盾|Shield|shield)"
            + "|(?<mana>蓝耗|法力|回蓝|耗蓝|免蓝|无消耗|Mana|mana)"
            + "|(?<cd>冷却|技能急速|CD|Cooldown|cooldown)"
            + "|(?<cc>不可选中|强制位移|控制免疫|眩晕|禁锢|沉默|减速|击退|牵引|拉近|打断|解控|净化|隐身|霸体|致盲|冰冻|缓时|免控|Stun|Root|Silence|Slow|Knockback|Cleanse|Invisible)"
            + "|(?<num>[+\\-−±≥≤<>]?\\d+(?:\\.\\d+)?(?:[～~\\-–/]\\d+(?:\\.\\d+)?)*\\s*(?:%|°/秒|°|格/秒|格|秒|层|发|柄|枚|把|面|道|段|跳|轮|次|名|人|株|点|阶|级|s\\b)?)"
    );

    private SkillTextFormatter() {}

    /** Keep author-supplied colors, hover events and nested components intact. */
    public static Component paragraph(Component text, int color) {
        if (!text.getStyle().isEmpty() || !text.getSiblings().isEmpty()) return text;
        String value = text.getString();
        if (value.length() < 16 || value.indexOf('§') >= 0) return text;
        if (text.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tr) {
            for (Object arg : tr.getArgs()) if (arg instanceof Component) return text;
        }
        return format(value, color);
    }

    /** Highlight damage types, resources, controls, named states, and numeric values inline. */
    public static MutableComponent format(String text, int baseColor) {
        MutableComponent root = Component.empty();
        if (text == null || text.isEmpty()) return root;
        Style baseStyle = Style.EMPTY.withColor(baseColor);
        Matcher matcher = TOKEN.matcher(text);
        int cursor = 0;
        while (matcher.find()) {
            if (matcher.start() > cursor) {
                root.append(Component.literal(text.substring(cursor, matcher.start())).withStyle(baseStyle));
            }
            int color = tokenColor(matcher, baseColor);
            root.append(Component.literal(matcher.group()).withStyle(Style.EMPTY.withColor(color)));
            cursor = matcher.end();
        }
        if (cursor < text.length()) {
            root.append(Component.literal(text.substring(cursor)).withStyle(baseStyle));
        }
        return root;
    }

    /** Highlight primary content while rendering secondary growth/scaling text in muted tone. */
    public static MutableComponent formatWithMutedTail(String main, String tail, int baseColor) {
        MutableComponent result = format(main, baseColor);
        if (tail != null && !tail.isEmpty()) {
            result.append(Component.literal(tail).withStyle(Style.EMPTY.withColor(MUTED)));
        }
        return result;
    }

    /** Format a resource strip ("蓝耗 60 · 冷却 12 秒") with distinct mana and cooldown colors. */
    public static MutableComponent formatCostLine(String costs) {
        MutableComponent root = Component.empty();
        if (costs == null || costs.isEmpty()) return root;
        String[] parts = costs.split("\\s*·\\s*");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) continue;
            if (i > 0) {
                root.append(Component.literal("  ·  ").withStyle(Style.EMPTY.withColor(MUTED)));
            }
            int color = costColor(part);
            int arrow = part.indexOf('→');
            if (arrow > 0) {
                String current = part.substring(0, arrow).trim();
                String growth = " " + part.substring(arrow).trim();
                root.append(Component.literal(current).withStyle(Style.EMPTY.withColor(color)));
                root.append(Component.literal(growth).withStyle(Style.EMPTY.withColor(MUTED)));
            } else {
                root.append(Component.literal(part).withStyle(Style.EMPTY.withColor(color)));
            }
        }
        return root;
    }

    private static int costColor(String segment) {
        if (segment.contains("无消耗") || segment.contains("No cost") || segment.contains("免耗") || segment.contains("Free")) {
            return HEAL;
        }
        if (segment.contains("二段") || segment.contains("Recast") || segment.contains("下次炮击") || segment.contains("Next shot")) {
            return TAG_GOLD;
        }
        if (segment.contains("蓝耗") || segment.contains("法力") || segment.contains("Mana") || segment.contains("mana")) {
            return MANA;
        }
        if (segment.contains("冷却") || segment.contains("CD") || segment.contains("Cooldown") || segment.contains("cooldown") || segment.contains("剩余") || segment.contains("left")) {
            return COOLDOWN;
        }
        return STAT_ACCENT;
    }

    private static int tokenColor(Matcher matcher, int fallback) {
        if (matcher.group("tag") != null) return TAG_GOLD;
        if (matcher.group("phys") != null) return PHYSICAL;
        if (matcher.group("magic") != null) return MAGIC;
        if (matcher.group("trueDmg") != null) return TRUE_DMG;
        if (matcher.group("heal") != null) return HEAL;
        if (matcher.group("shield") != null) return SHIELD;
        if (matcher.group("mana") != null) return MANA;
        if (matcher.group("cd") != null) return COOLDOWN;
        if (matcher.group("cc") != null) return CONTROL;
        if (matcher.group("num") != null) return NUMBER;
        return fallback;
    }

    private static final String NO_LINE_START = "。，、；：！？）》」】）,.!?;:)]}%°";
    private static final String NO_LINE_END = "（《「【([";
    private static Pattern atomicTerms, atomicCluster;
    private static Pattern atomicCluster() {
        var terms = TermHints.phrasePattern();
        if (terms != atomicTerms) {
            atomicTerms = terms;
            atomicCluster = Pattern.compile("(?i:" + terms.pattern() + ")|" +
            "按(?:住)?[ ]+[A-Za-z0-9_+.-]+[ ]*(?:打开|关闭|施放|选择|查看|使用|取消|切换|进入|返回|发出|释放|学习|购买|回城)|" +
            "[+\\-−±≥≤<>]?\\d+(?:\\.\\d+)?(?:[～~\\-–/]\\d+(?:\\.\\d+)?)*\\s*(?:%|°/秒|°|格/秒|格|秒|层|发|柄|枚|把|面|道|段|跳|轮|次|名|人|株|点|阶|级|个|倍|s\\b)?"
            + "|[A-Za-z][A-Za-z0-9_+\\-./]*"
            + "|.");
        }
        return atomicCluster;
    }

    /**
     * CJK Kinsoku-aware line wrapper that keeps number+unit spans (e.g. "2.5 秒", "9 格")
     * intact and prevents orphaned punctuation ("。", "，") from starting a new line.
     */
    public static List<String> wrapPlain(net.minecraft.client.gui.Font font, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return List.of();
        int limit = Math.max(24, maxWidth);
        if (font.width(text) <= limit) return List.of(text);

        // 1. Tokenize into atomic clusters (keeping number + unit unbroken)
        List<String> raw = new ArrayList<>();
        Matcher m = atomicCluster().matcher(text);
        while (m.find()) raw.add(m.group());

        // 2. Apply Kinsoku glue: bind closing punctuation to previous token, opening punctuation to next
        List<String> atoms = new ArrayList<>();
        for (String tok : raw) {
            if (!atoms.isEmpty() && tok.length() == 1 && NO_LINE_START.indexOf(tok.charAt(0)) >= 0) {
                atoms.set(atoms.size() - 1, atoms.get(atoms.size() - 1) + tok);
            } else {
                atoms.add(tok);
            }
        }
        List<String> merged = new ArrayList<>();
        for (int i = 0; i < atoms.size(); i++) {
            String tok = atoms.get(i);
            if (tok.length() == 1 && NO_LINE_END.indexOf(tok.charAt(0)) >= 0 && i + 1 < atoms.size()) {
                atoms.set(i + 1, tok + atoms.get(i + 1));
            } else {
                merged.add(tok);
            }
        }

        // 3. Greedily pack tokens into lines
        List<String> lines = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String atom : merged) {
            if (current.length() == 0) {
                String trimmed = atom.stripLeading();
                if (!trimmed.isEmpty()) current.append(trimmed);
                continue;
            }
            String candidate = current + atom;
            if (font.width(candidate) <= limit) {
                current.append(atom);
            } else {
                String finished = current.toString().stripTrailing();
                if (!finished.isEmpty()) lines.add(finished);
                current.setLength(0);
                String nextStart = atom.stripLeading();
                if (!nextStart.isEmpty()) current.append(nextStart);
            }
        }
        String last = current.toString().stripTrailing();
        if (!last.isEmpty()) lines.add(last);
        return lines.isEmpty() ? List.of(text) : lines;
    }

    /** Wrap plain text with CJK Kinsoku rules and return semantically colored visual lines. */
    public static List<net.minecraft.util.FormattedCharSequence> wrapFormatted(
            net.minecraft.client.gui.Font font, String text, int maxWidth, int baseColor) {
        List<net.minecraft.util.FormattedCharSequence> out = new ArrayList<>();
        for (String line : wrapPlain(font, text, maxWidth)) {
            out.add(format(line, baseColor).getVisualOrderText());
        }
        return out;
    }

    /**
     * Wrap a Component using CJK Kinsoku rules when it carries no custom inline styling.
     * Prevents punctuation like "、" or "。" from starting a new line in narrow detail panes.
     */
    public static List<net.minecraft.util.FormattedCharSequence> wrapComponent(
            net.minecraft.client.gui.Font font, Component text, int maxWidth, int baseColor) {
        int limit = Math.max(1, maxWidth);
        if (!text.getStyle().isEmpty() || !text.getSiblings().isEmpty()) return font.split(text, limit);
        String value = text.getString();
        if (value.isEmpty() || value.indexOf('§') >= 0) return font.split(text, limit);
        if (text.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tr) {
            for (Object arg : tr.getArgs()) if (arg instanceof Component) return font.split(text, limit);
        }
        boolean highlight = value.length() >= 16;
        Style plain = Style.EMPTY.withColor(baseColor);
        List<net.minecraft.util.FormattedCharSequence> out = new ArrayList<>();
        for (String para : value.split("\n", -1)) {
            if (para.isEmpty()) {
                out.add(net.minecraft.util.FormattedCharSequence.EMPTY);
                continue;
            }
            for (String line : wrapPlain(font, para, limit)) {
                out.add((highlight ? format(line, baseColor) : Component.literal(line).withStyle(plain))
                        .getVisualOrderText());
            }
        }
        return out;
    }

    private static boolean sentenceEnd(String text, int i) {
        char c = text.charAt(i);
        if ("。！？!?".indexOf(c) >= 0) return true;
        if (c != '.' || i == 0 || i + 1 < text.length() && !Character.isWhitespace(text.charAt(i + 1))) return false;
        return !text.startsWith("Lv.", i - 2) && !text.startsWith("e.g.", i - 3) && !text.startsWith("i.e.", i - 3);
    }

    /** Preserve punctuation within parentheses, English decimals and numbered stat formulas. */
    public static List<String> splitClauses(String text) {
        if (text == null || text.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '（' || c == '(' || c == '「' || c == '【') depth++;
            else if ((c == '）' || c == ')' || c == '」' || c == '】') && depth > 0) depth--;
            if (depth == 0 && (c == '；' || c == ';' || sentenceEnd(text, i))) {
                if (c != '；' && c != ';') current.append(c);
                String piece = current.toString().trim();
                if (!piece.isEmpty()) out.add(piece);
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        String tail = current.toString().trim();
        if (!tail.isEmpty()) out.add(tail);
        return out.isEmpty() ? List.of(text.trim()) : out;
    }

    /**
     * Split long dot- or semicolon-packed field lines into balanced, scannable rows.
     * Short adjacent items stay paired on one line; long strings split cleanly.
     */
    public static List<String> splitFieldRows(String fields) {
        if (fields == null || fields.isBlank()) return List.of();
        String trimmed = fields.trim();
        if (displayUnits(trimmed) <= 28) return List.of(trimmed);

        List<String> atoms = splitFieldAtoms(trimmed);
        if (atoms.size() <= 1) return List.of(trimmed);

        List<String> rows = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int currentUnits = 0;
        int itemsInRow = 0;
        for (String atom : atoms) {
            int units = displayUnits(atom);
            if (current.length() > 0 && (currentUnits + units + 3 > 30 || itemsInRow >= 2)) {
                rows.add(current.toString());
                current.setLength(0);
                currentUnits = 0;
                itemsInRow = 0;
            }
            if (current.length() > 0) {
                current.append(" · ");
                currentUnits += 3;
            }
            current.append(atom);
            currentUnits += units;
            itemsInRow++;
        }
        if (current.length() > 0) rows.add(current.toString());
        return rows;
    }

    private static List<String> splitFieldAtoms(String text) {
        List<String> atoms = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '（' || c == '(' || c == '「' || c == '【') depth++;
            else if ((c == '）' || c == ')' || c == '」' || c == '】') && depth > 0) depth--;
            if (depth == 0 && (c == '·' || c == '；' || c == '。')) {
                String piece = current.toString().trim();
                if (!piece.isEmpty()) atoms.add(piece);
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        String tail = current.toString().trim();
        if (!tail.isEmpty()) atoms.add(tail);
        return atoms;
    }

    /**
     * Break long guide mechanics into titled blocks (on 【...】) and crisp sentence bullets (on 。).
     */
    public static List<String> splitGuideClauses(String text) {
        if (text == null || text.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        String normalized = text.trim().replaceAll("(?<!^)(?=【[^】]{1,20}】)", "\n");
        for (String block : normalized.split("\n")) {
            String trimmed = block.trim();
            if (trimmed.isEmpty()) continue;
            StringBuilder sentence = new StringBuilder();
            int depth = 0;
            for (int i = 0; i < trimmed.length(); i++) {
                char c = trimmed.charAt(i);
                if (c == '（' || c == '(' || c == '「' || c == '【') depth++;
                else if ((c == '）' || c == ')' || c == '」' || c == '】') && depth > 0) depth--;
                sentence.append(c);
                if (depth == 0 && (sentenceEnd(trimmed, i) || c == '；' || c == ';')) {
                    String piece = sentence.toString().trim();
                    if (!piece.isEmpty()) out.add(piece);
                    sentence.setLength(0);
                }
            }
            String rem = sentence.toString().trim();
            if (!rem.isEmpty()) out.add(rem);
        }
        return out.isEmpty() ? List.of(text.trim()) : out;
    }

    private static int displayUnits(String text) {
        int units = 0;
        for (int i = 0; i < text.length(); i++) {
            units += text.charAt(i) > 127 ? 2 : 1;
        }
        return units / 2;
    }
}
