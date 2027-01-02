package com.myriad.client.hud;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Collection;
import java.util.HashSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** One extraction frame, with a physical cursor independent of the anchored tooltip. */
public final class TermHints {
    private TermHints() {}

    private static final Map<String, String> TERMS = new HashMap<>();
    private static final Pattern NAMES;
    private static final String PHRASE;
    static {
        var words = new ArrayList<String>();
        for (var line : new String[]{
                "stun/眩晕/stun/stuns/stunned",
                "root/禁锢/定身/root/rooted/roots",
                "silence/沉默/silence/silences/silenced",
                "slow/减速/slow/slowed/slows",
                "control/硬控/hard control/hard CC",
                "cleanse/净化/解控/cleanse/cleanses",
                "immune/免控/控制免疫/control immunity/CC immunity",
                "tenacity/韧性/tenacity",
                "push/击退/knockback/knock back",
                "pull/牵引/pull/pulls",
                "stealth/隐身/stealth/invisible/invisibility",
                "untargetable/不可选中/untargetable",
                "phys/物理伤害/物伤/physical damage",
                "magic/魔法伤害/法术伤害/魔伤/magic damage/magical damage",
                "true/真实伤害/真伤/true damage",
                "shield/护盾/霜盾/shield/shields",
                "pierce/物理穿透/魔法穿透/physical penetration/magic penetration",
                "shred/破甲/armor shred",
                "amp/易伤/vulnerability",
                "haste/技能急速/skill haste/ability haste",
                "cooldown/冷却/cooldown/cooldowns",
                "thirst/法术吸血/spell vamp",
                "ap/法强/法术强度/spell power/ability power",
                "lost/已损生命/missing health",
                "channel/引导/channel/channeling/channelling",
                "windup/前摇/windup/wind-up",
                "tide/潮峰/满峰/Tide Crest/Tide Crests",
                "perfect/完美距离/perfect range",
                "shadow/影分身/shadow clone/shadow clones",
                "backstab/背刺/backstab/backstabs",
                "charge/感电/Charged stacks",
                "paralysis/雷劫麻痹/Paralysis",
                "wedge/雷楔/Thunder Wedge/Thunder Wedges",
                "blade/红刃/Red Blade",
                "heat/过热/Overheat/Overheated",
                "portal/墨门/Ink Gate/Ink Portal",
                "eye/风眼/Wind Eye/Wind Eyes",
                "wall/风墙/Wind Wall",
                "relay/合印/relay/relays",
                "solo/独演/solo act",
                "rift/入隙/Slip Between",
                "time/缓时/time slow/time dilation",
                "advantage/时差优势/time advantage",
                "bow/甜区/sweet spot/sweet-spot",
                "arrow/流霞箭/Flowing Dusk Arrow/Flowing Dusk Arrows",
                "gun/驻地炮/deployed turret/deployed cannon",
                "anchor/锚击/anchor strike",
                "lock/剑锁/sword lock",
                "frost/寒霜/Frost stacks",
                "brittle/脆化/brittle",
                "bud/灵苞/spirit bud/spirit buds/buds",
                "debt/借命透支/透支期/overdraft",
                "valor/豪烈势/Valor",
                "bond/灵契/契约队友/covenant ally/covenant partner",
                "bells/双铃共振/Dual Resonance",
                "edge/刀势/blade edge",
                "prism/棱镜/prism/prisms",
                "deep/入髓/deep venom",
                "mother/母蛊/mother parasite/mother parasites",
                "specialty/专精/specialization/specializations",
                "vision/真视/true sight",
                "regen/减疗/治疗削减/healing reduction",
                "execute/斩杀/execute/executes",
                "tidecounter/回潮反刺/Tide Counter",
                "deathmark/死影印记/death mark",
                "isolated/孤立/isolated",
                "ember/余烬灼烧/ember burn",
                "vent/泄压/vent heat",
                "trail/焦径/scorched trail/scorched trails",
                "ink/墨印/ink mark",
                "borrow/借风/Borrow Wind",
                "moon/隙中隙/Inner Rift",
                "deferred/已记录的伤害/待结算伤害/recorded hits",
                "instant/瞬弦流霞/instant draw",
                "dusk/霞痕/dusk mark",
                "brace/完全驻防/Fully Fortified",
                "momentum/惯性/momentum",
                "pressure/护盾重压/Shield Pressure",
                "shatter/碎冰/shatter/shattering",
                "dew/药露/dew",
                "borrowed/悬壶借命/借命保护/Borrowed Life",
                "draw/追拔/Quick Draw",
                "scar/刀痕/blade mark/blade marks",
                "rainbow/虹标/Rainbow Mark",
                "molt/待蜕/Ready to molt",
        }) {
            String[] fields = line.split("/");
            for (int i = 1; i < fields.length; i++) {
                String word = fields[i].toLowerCase(Locale.ROOT);
                TERMS.put(word, fields[0]);
                words.add(word);
            }
        }
        words.sort(Comparator.comparingInt(String::length).reversed());
        PHRASE = words.stream().map(w -> w.charAt(0) < 128
                ? "(?<![a-z])" + Pattern.quote(w) + "(?![a-z])"
                : w.equals("灵契") ? "灵契(?!陷阱)" : Pattern.quote(w))
                .collect(Collectors.joining("|"));
        NAMES = Pattern.compile(PHRASE, Pattern.CASE_INSENSITIVE);
    }

    static Pattern phrasePattern() { return localizedMatches(); }
    public static Set<String> keys() { return Set.copyOf(TERMS.values()); }
    // Full localized names take precedence over any incidental substring (e.g. 灵契·云笙).
    // Names identical to a mechanic remain explainable when used as that mechanic.
    private static Pattern matchingPattern(Collection<String> names) {
        String proper = names.stream().filter(name -> !name.isBlank())
                .filter(name -> NAMES.matcher(name).find() && !NAMES.matcher(name).matches())
                .distinct().sorted(Comparator.comparingInt(String::length).reversed())
                .map(name -> name.charAt(0) < 128
                        ? "(?<![a-z])" + Pattern.quote(name) + "(?![a-z])"
                        : Pattern.quote(name))
                .collect(Collectors.joining("|"));
        return Pattern.compile((proper.isEmpty() ? "" : "(?:" + proper + ")|")
                + "(?<term>" + PHRASE + ")", Pattern.CASE_INSENSITIVE);
    }

    private static Language nameLanguage;
    private static Pattern localizedMatches;
    private static Pattern localizedMatches() {
        Language language = Language.getInstance();
        if (language != nameLanguage) {
            // Localized title keys, not arbitrary text: rebuild after language/resource reload.
            var keys = new HashSet<String>();
            for (CharacterType role : CharacterType.playableValues()) {
                keys.add(role.nameKey());
                for (var skill : FirstGroupSkills.candidates(role.getId())) {
                    keys.add(skill.nameKey());
                    keys.add(skill.nameKey() + ".name");
                }
                for (var skill : role.passives()) {
                    keys.add(skill.nameKey());
                    keys.add(skill.nameKey() + ".name");
                }
                for (int slot = 0; slot < 5; slot++) {
                    var skill = role.skill(slot);
                    if (skill != null) {
                        keys.add(skill.nameKey());
                        keys.add(skill.nameKey() + ".name");
                    }
                }
            }
            for (var item : BuiltInRegistries.ITEM.keySet()) {
                if (item.getNamespace().equals("myriad")) keys.add("item.myriad." + item.getPath());
            }
            // Old names still present in guides/localized legacy descriptions.
            for (var id : List.of("yunsheng_passive", "keheng_kehen", "yike_rainbow_mark",
                    "yike_refraction_denial", "luoxia_dusk_mark", "rivet_tow_cable", "lingdun", "shuangdun")) {
                keys.add("skill.myriad." + id);
                keys.add("skill.myriad." + id + ".name");
            }
            localizedMatches = matchingPattern(keys.stream().filter(language::has)
                    .map(language::getOrDefault).toList());
            nameLanguage = language;
            RECENT.clear();
        }
        return localizedMatches;
    }

    /** Same matcher as the visible UI, supplied with names from a specific language for regression tests. */
    public static List<String> matchedTerms(String text, Collection<String> names) {
        var matcher = matchingPattern(names).matcher(text);
        var result = new ArrayList<String>();
        while (matcher.find()) if (matcher.group("term") != null) result.add(matcher.group("term"));
        return result;
    }

    public static List<String> matchedTerms(String text) {
        return lookup(text).stream().map(span -> text.substring(span.start(), span.end())).toList();
    }

    private static String key(String word) { return TERMS.get(word.toLowerCase(Locale.ROOT)); }
    private static GuiGraphicsExtractor active;
    private static WeakReference<Screen> pinned = new WeakReference<>(null);
    private static int anchorX, anchorY, mouseX, mouseY;
    private static String hit, label;
    private static int panelTop, panelBottom, panelLeft, panelRight;
    private static final Set<String> UNDERLINED = new HashSet<>();
    private static int suppressed;
    public static String hoveredKey() { return hit; }

    /** Suppress term underlines while rendering ordinary action buttons. */
    public static void suppressBegin() { suppressed++; }
    public static void suppressEnd() { if (suppressed > 0) suppressed--; }

    /** An opaque popover hides terms from the panel behind it. */
    public static void occlude(int x, int y, int width, int height) {
        if (mouseX < x || mouseX >= x + width || mouseY < y || mouseY >= y + height) return;
        hit = null;
        panelLeft = x;
        panelRight = x + width;
        panelTop = y;
        panelBottom = y + height;
    }

    public static int anchorX() { return anchorX; }
    public static int anchorY() { return anchorY; }

    public static boolean begin(Screen screen, GuiGraphicsExtractor g, int x, int y) {
        if (active != null || !screen.getClass().getPackageName().startsWith("com.myriad.client.")) return false;
        boolean changed = pinned.get() != screen;
        if (changed) {
            pinned = new WeakReference<>(screen);
            RECENT.clear();
        }
        if (changed || !Minecraft.getInstance().hasAltDown()) {
            anchorX = x;
            anchorY = y;
        }
        active = g;
        panelBottom = 0;
        mouseX = x;
        mouseY = y;
        hit = null;
        UNDERLINED.clear();
        suppressed = 0;
        return true;
    }

    // Most visible rows are identical across frames. Keep only recent matches, never player components.
    private record Span(int start, int end) {}
    private static final LinkedHashMap<String, List<Span>> RECENT = new LinkedHashMap<>();

    private static List<Span> lookup(String text) {
        var pattern = localizedMatches();
        var cached = RECENT.get(text);
        if (cached != null) return cached;
        var spans = new ArrayList<Span>();
        var matches = pattern.matcher(text);
        while (matches.find()) if (matches.group("term") != null) spans.add(new Span(matches.start(), matches.end()));
        if (RECENT.size() >= 512) RECENT.pollFirstEntry();
        RECENT.put(text, spans);
        return spans;
    }

    static int safeCut(String text, int boundary) {
        var matcher = localizedMatches().matcher(text);
        while (matcher.find() && matcher.start() < boundary) {
            if (matcher.start() > 0 && matcher.end() > boundary) return matcher.start();
        }
        return boundary;
    }

    public static FormattedCharSequence mark(GuiGraphicsExtractor g, Font font, FormattedCharSequence line,
                                              int x, int y, int color) {
        if (g != active || suppressed > 0 || line == null || (color >>> 24) < 64) return line;
        var pose = g.pose();
        if (pose.m00() <= 0 || pose.m11() <= 0 || pose.m01() != 0 || pose.m10() != 0) return line;
        var plain = new StringBuilder();
        line.accept((i, style, cp) -> { plain.appendCodePoint(cp); return true; });
        if (plain.length() < 2 || plain.length() > 512) return line;
        var spans = lookup(plain.toString());
        float my = (mouseY - pose.m21()) / pose.m11() - y;
        boolean over = my >= 0 && my < font.lineHeight + 1 && g.containsPointInScissor(mouseX, mouseY);
        int cursor = -1;
        if (over) {
            float px = (mouseX - pose.m20()) / pose.m00() - x;
            if (px >= 0 && px < font.width(line)) {
                hit = null;
                if (spans.isEmpty()) return line;
                int[] count = {0};
                float[] width = {0};
                line.accept((i, style, cp) -> {
                    width[0] += font.getSplitter().stringWidth(FormattedCharSequence.codepoint(cp, style));
                    if (width[0] > px) return false;
                    count[0] += Character.charCount(cp);
                    return true;
                });
                cursor = count[0];
            }
        }
        if (spans.isEmpty()) return line;
        int[] accents = new int[plain.length()];
        for (var matches : spans) {
            boolean hover = cursor >= matches.start() && cursor < matches.end();
            String matched = plain.substring(matches.start(), matches.end());
            String termKey = key(matched);
            if (hover) {
                label = matched;
                hit = termKey;
            }
            if (hover) {
                Arrays.fill(accents, matches.start(), matches.end(), 2);
            } else if (termKey != null && UNDERLINED.add(termKey)) {
                Arrays.fill(accents, matches.start(), matches.end(), 1);
            }
        }
        return sink -> {
            int[] offset = {0};
            return line.accept((i, style, cp) -> {
                int at = offset[0];
                offset[0] += Character.charCount(cp);
                if (at < accents.length && accents[at] != 0) {
                    if (accents[at] == 2) style = style.withColor(0xFFF3BD);
                    else if (style.getColor() == null) style = style.withColor(0x89E8E0);
                    style = style.withUnderlined(true);
                }
                return sink.accept(i, style, cp);
            });
        };
    }

    public static void end(GuiGraphicsExtractor g) {
        active = null;
        if (hit == null) return;
        var font = Minecraft.getInstance().font;
        int w = Math.max(40, Math.min(209, g.guiWidth() - 16));
        var lines = font.split(Component.translatable("myriad.term." + hit), w - 16);
        int h = 25 + (font.lineHeight + 2) * lines.size();
        int x = Math.clamp(mouseX + 10, 4, Math.max(4, g.guiWidth() - w - 4));
        int y = mouseY >= h + 10 ? mouseY - h - 6 : mouseY + 14;
        if (panelBottom > 0) {
            if (panelTop >= h + 8) y = panelTop - h - 4;
            else if (panelBottom + h + 8 <= g.guiHeight()) y = panelBottom + 4;
            else if (panelLeft >= w + 8) x = panelLeft - w - 4;
            else if (panelRight + w + 8 <= g.guiWidth()) x = panelRight + 4;
        }
        y = Math.clamp(y, 4, Math.max(4, g.guiHeight() - h - 4));
        var respawn = com.myriad.client.RespawnSpectatorView.occupied(g.guiWidth(), g.guiHeight());
        var control = com.myriad.client.overlay.ControlStatusOverlay.footprint();
        if (respawn == null && control != null && com.myriad.client.overlay.ControlStatusOverlay.current().active())
            respawn = new CombatHudLayout.Bounds(control.x(), control.y(), control.w(), control.h());
        if (respawn != null && x < respawn.right() && x + w > respawn.x() && y < respawn.bottom() && y + h > respawn.y()) {
            if (respawn.bottom() + h + 8 <= g.guiHeight()) y = respawn.bottom() + 4;
            else if (respawn.y() >= h + 8) y = respawn.y() - h - 4;
            else if (respawn.x() >= w + 8) x = respawn.x() - w - 4;
            else if (respawn.right() + w + 8 <= g.guiWidth()) x = respawn.right() + 4;
        }
        g.nextStratum();
        g.fill(x, y, x + w, y + h, 0xFC081725);
        g.outline(x, y, w, h, 0xFF508F98);
        g.text(font, label, x + 8, y + 6, 0xFFFFDE91, false);
        for (int i = 0; i < lines.size(); i++)
            g.text(font, lines.get(i), x + 8, y + 19 + i * (font.lineHeight + 2), 0xFFE2F0F3, false);
    }
}
