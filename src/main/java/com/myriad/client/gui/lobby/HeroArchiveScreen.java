package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.game.ai.AiHeroPool;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import static com.myriad.client.gui.astral.Astral.*;
import static com.myriad.character.ability.AbilityFormulaText.amount;

/** Read-only hero archive. The same catalog is available before joining a world. */
public final class HeroArchiveScreen extends Screen {
    private static final String[] TABS = {"overview", "skills", "build", "story", "model"};
    private static final String[] CATEGORIES = {"passive_a", "passive_b", "regular_a", "regular_b",
            "main_a", "main_b", "ultimate_a", "ultimate_b"};
    private final HeroJournal journal = HeroJournal.get();
    private final HeroFilters filters = new HeroFilters();
    private final HeroStage stage = new HeroStage();
    private final Screen parent;
    private final boolean compact;
    private CharacterType hero;
    private int tab, page, pages, skill, rank, slot, branches, attribute, scroll, maximum;
    private int left, right, top, bottom, bodyY, grid, columns, rows, unit, lineHeight, inset;
    private float scale;
    private int u(int pixels) { return Math.round(scale * pixels); }
    private String planName, feedback = "";
    private boolean searchDirty, searchFocus;
    private List<CharacterType> roles;
    private final List<Row> content = new ArrayList<>();
    private record Row(FormattedCharSequence text, int color) {}

    public HeroArchiveScreen(Screen parent) { this(parent, null); }
    public HeroArchiveScreen(Screen parent, CharacterType selected) {
        super(Component.translatable("lobby.myriad.guide"));
        this.parent = parent;
        compact = ClientDataHolder.canFight();
        hero = selected != null ? selected : compact ? CharacterType.byId(ClientDataHolder.characterId()) : null;
        if (hero == null) hero = journal.showcase();
        tab = selected != null || compact ? 1 : 0;
        readPlan(journal.active(hero.getId()));
    }

    static Component label(String key, Object... args) {
        return Component.translatable("archive.myriad." + key, args);
    }
    public boolean inDraft() { return parent instanceof DraftScreen; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }

    private void readPlan(int index) {
        slot = index;
        var plan = journal.plan(hero.getId(), slot);
        planName = plan == null ? label("default", slot + 1).getString() : plan.name();
        branches = plan == null ? 0 : plan.branches();
        attribute = plan == null ? 0 : plan.attribute();
        feedback = "";
    }

    private void refresh() { scroll = 0; rebuildWidgets(); }
    private void select(CharacterType role) {
        hero = role;
        skill = rank = 0;
        readPlan(journal.active(role.getId()));
        refresh();
    }
    private void pageBy(int delta) {
        int next = Math.clamp(page + delta, 0, pages - 1);
        if (next != page) { page = next; rebuildWidgets(); }
    }
    private HallButton action(int x, int y, int w, Component text, boolean primary, Runnable press) {
        return addRenderableWidget(new HallButton(x, y, w, unit, text, primary, press));
    }
    @Override protected void init() {
        scale = Math.clamp(Math.min(width / 658f, height / 380f), 1f, 2.5f);
        unit = u(18);
        lineHeight = u(14);
        inset = u(12);
        top = u(32);
        bottom = height - 10;
        left = Math.max(112, Math.min(Math.round(height * .47f), width / 3)) + 12;
        right = width - 12;
        int rail = left - 24;
        var search = addRenderableWidget(new EditBox(font, 12, top + 6, rail, unit, label("search")));
        search.setMaxLength(32);
        search.setHint(label("search"));
        search.setValue(filters.search);
        search.setResponder(value -> { filters.search = value; searchDirty = true; });
        if (searchFocus) { setFocused(search); searchFocus = false; }
        action(12, top + unit + 9, rail - unit - 4, label(filters.key()), false, () -> {
            filters.next(); page = 0; rebuildWidgets();
        });
        action(left - 12 - unit, top + unit + 9, unit, Component.literal("×"), false, () -> {
            filters.clear(); page = 0; rebuildWidgets();
        }).setTooltip(Tooltip.create(label("reset")));
        roles = filters.matches();
        int available = bottom - top - unit * 3 - 23;
        columns = Math.clamp(rail / 40, 2, 4);
        grid = Math.max(20, rail / columns);
        rows = Math.max(1, available / grid);
        if (columns == 4 && available >= 160) {
            grid = Math.min(grid, available / 5);
            rows = 5;
        }
        pages = Math.max(1, Math.ceilDiv(roles.size(), columns * rows));
        page = Math.min(page, pages - 1);
        for (int n = 0; n < columns * rows && page * columns * rows + n < roles.size(); n++) {
            var role = roles.get(page * columns * rows + n);
            int x = 12 + (rail - grid * columns) / 2 + n % columns * grid;
            int y = top + unit * 2 + 14 + n / columns * grid;
            addRenderableWidget(new HallButton(x, y, grid - 2, grid - 2, Component.translatable(role.nameKey()),
                    role == hero, () -> select(role)) {
                @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
                    g.fill(x, y, x + grid - 2, y + grid - 2, selected ? GOLD : isHoveredOrFocused() ? JADE : 0xFF506176);
                    CharacterPortrait.draw(g, role, x + 2, y + 2, grid - 6, 1);
                    if (selected || isHoveredOrFocused()) g.outline(x, y, grid - 2, grid - 2, selected ? GOLD : JADE);
                    if (journal.favorite(role.getId())) g.text(font, "★", x + 2, y + 2, GOLD);
                }
            }).setTooltip(Tooltip.create(Component.translatable(role.nameKey())));
        }
        action(12, bottom - unit - 5, unit, Component.literal("‹"), false, () -> pageBy(-1)).active = page > 0;
        action(left - unit - 12, bottom - unit - 5, unit, Component.literal("›"), false, () -> pageBy(1)).active = page + 1 < pages;
        action(width - u(59), 7, u(49), Component.translatable("gui.back"), false, this::onClose);
        action(width - u(84), 7, u(22), Component.literal(journal.favorite(hero.getId()) ? "★" : "☆"),
                journal.favorite(hero.getId()), () -> {
                    if (!journal.toggle(hero.getId())) feedback = "error";
                    rebuildWidgets();
                }).setTooltip(Tooltip.create(label("favorite")));
        if (parent instanceof LobbyScreen && LobbyClient.snapshot() != null && !LobbyClient.snapshot().participant()) {
            action(width - u(160), 7, u(73), Component.translatable("lobby.myriad.train"), false, () -> {
                var current = LobbyClient.snapshot();
                if (current == null || current.training()) { onClose(); return; }
                SkillKeyGuide.before(this, () -> {
                    LobbyClient.send("train", "");
                    onClose();
                });
            });
        }
        int count = compact ? 2 : TABS.length;
        int w = (right - left - 6) / count;
        for (int i = 0; i < count; i++) {
            int t = i;
            action(left + 5 + i * w, top + 5, w - 2, label(TABS[i]), tab == i, () -> { tab = t; refresh(); });
        }
        bodyY = top + unit + inset;
        content.clear();
        switch (tab) {
            case 0 -> overview();
            case 1 -> skills();
            case 2 -> build();
            case 3 -> lines(label("story." + hero.getId()), WHITE);
            case 4 -> {
                action(left + 7, bottom - unit - 6, unit + 10, Component.literal("‹"), false, () -> stage.yaw -= 30);
                action(right - unit - 17, bottom - unit - 6, unit + 10, Component.literal("›"), false, () -> stage.yaw += 30);
                action(left + unit + 21, bottom - unit - 6, right - left - 42 - 2 * unit, label("pose"), false, () -> stage.play(false));
            }
        }
        maximum = Math.max(0, content.size() * lineHeight - (bottom - bodyY - 8));
        scroll = Math.min(scroll, maximum);
    }
    private void lines(Component text, int color) {
        var styled = color == GOLD ? Astral.heading(text) : Astral.body(text);
        for (var row : font.split(styled, Math.max(32, (int) ((right - left - inset * 3) / scale))))
            content.add(new Row(row, color));
    }
    private void overview() {
        lines(Component.translatable(hero.nameKey()), GOLD);
        lines(label("role", label(AiHeroPool.roleOf(hero).name()), label(HeroFilters.difficulty(hero))), JADE);
        lines(Component.translatable("hero.guide." + hero.getId()), WHITE);
        lines(Component.translatable("hero.guide.reworked_controls"), MUTED);
        for (int level : new int[]{1, 20}) {
            var stats = FirstGroupGrowth.innateStats(hero, level);
            lines(label("stats", level, amount(FirstGroupGrowth.health(hero.getId(), level)),
                    amount(FirstGroupGrowth.maxMana(hero, level))), GOLD);
            lines(Component.translatable("screen.myriad.g1.hero_stat_ad_ap", amount(stats.physicalAttack()),
                    amount(stats.spellPower())), WHITE);
            lines(Component.translatable("screen.myriad.g1.hero_stat_def_mr", amount(stats.physicalDefense()),
                    amount(stats.magicResistance())), WHITE);
            lines(Component.translatable("screen.myriad.g1.hero_stat_as", amount(stats.attackSpeed())), WHITE);
        }
    }

    private void skills() {
        var candidates = FirstGroupSkills.candidates(hero.getId());
        int w = Math.min(u(48), (right - left - 14) / 8);
        int start = (right + left - 8 * w) / 2;
        var data = ClientDataHolder.currentPlayerSnapshot(minecraft);
        boolean equipped = data != null && data.modEnabled() && data.characterId().equals(hero.getId());
        for (var ability : candidates) {
            int idx = ability.index(), x = start + idx * w, y = bodyY;
            String category = Component.translatable("screen.myriad.choose." + CATEGORIES[idx]).getString();
            int paid = equipped ? data.skillLevels().getOrDefault(ability.getId(), 0) : 0;
            boolean learned = equipped && (paid > 0 || ability.baseAvailable());
            var desc = Component.literal(category + " · " + SkillTooltipDescriptions.abilityName(ability));
            addRenderableWidget(new HallButton(x, y, w - 1, w - 1, desc, idx == skill,
                    () -> { skill = idx; rank = 0; refresh(); }) {
                @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
                    g.fill(x, y, x + w - 1, y + w - 1, selected ? GOLD : isHoveredOrFocused() ? JADE : 0xFF506176);
                    SkillIcon.drawArtwork(g, font, x + 2, y + 2, w - 5, ability);
                    if (learned) g.text(font, "✓", x + 1, y + 1, JADE);
                }
            }).setTooltip(Tooltip.create(desc));
        }
        bodyY += w + 4;
        var a = candidates.get(skill);
        int min = a.baseAvailable() ? 0 : 1;
        rank = Math.clamp(rank, min, a.maxRank());
        int current = equipped ? data.skillLevels().getOrDefault(a.getId(), 0) : 0;
        var category = Component.translatable("screen.myriad.choose." + CATEGORIES[skill]);
        var name = Component.literal(SkillTooltipDescriptions.abilityName(a));
        action((left + right) / 2 - u(74), bodyY, unit, Component.literal("−"), false, () -> { rank--; refresh(); }).active = rank > min;
        action((left + right) / 2 + u(56), bodyY, unit, Component.literal("+"), false, () -> { rank++; refresh(); }).active = rank < a.maxRank();
        bodyY += unit + inset;
        lines(label("skill", category, name, rank, a.maxRank()), GOLD);
        lines(label(skill / 2 == 1 ? "both" : "exclusive"), JADE);
        if (equipped) lines(label(current > 0 || a.baseAvailable() ? "equipped" : "candidate", current), JADE);
        lines(label("basis"), MUTED);
        if (!a.isPassive()) lines(label("resource", amount(a.manaCost(rank)), amount(a.getCooldownTicks(rank) / 20.0)), GOLD);
        String key = "skill.myriad." + a.getId() + ".hover.fields";
        if (Language.getInstance().has(key)) lines(Component.literal(AbilityFormulaText.evaluate(
                SkillTooltipDescriptions.fieldText(a, key, rank), rank, 1, FirstGroupGrowth.baselineSpellPower(), 0)), JADE);
        lines(Component.literal(SkillTooltipDescriptions.previewMechanicsText(a, rank)), WHITE);
        for (var metric : SkillTooltipDescriptions.previewMetricLines(a, rank))
            lines(Component.literal(metric.plainText()), JADE);
        String limit = SkillTooltipDescriptions.previewLimit(a, Math.max(rank, 1));
        if (!limit.isEmpty()) lines(Component.literal(limit), GOLD);
    }

    private void build() {
        int x = left + 7, w = right - left - 14, y = bodyY;
        var name = addRenderableWidget(new EditBox(font, x + u(48), y, w - u(48), unit, label("name")));
        name.setMaxLength(24);
        name.setValue(planName);
        name.setResponder(v -> planName = v);
        action(x, y, u(45), Component.literal((slot + 1) + "/" + HeroJournal.SLOTS + " ›"), false,
                () -> { readPlan((slot + 1) % HeroJournal.SLOTS); refresh(); }).setTooltip(Tooltip.create(label("switch")));
        int step = Math.clamp((bottom - y - u(41)) / 5, unit + 1, u(29));
        for (int i = 0; i < 3; i++) {
            int bit = i;
            int idx = new int[]{0, 4, 6}[i] + ((branches >> bit) & 1);
            var a = FirstGroupSkills.node(hero.getId(), idx);
            var category = Component.translatable("screen.myriad.choose." + CATEGORIES[idx]).getString();
            action(x, y + step * (i + 1), w, Component.literal(category + "  ·  " + SkillTooltipDescriptions.abilityName(a) + "  ›"),
                    false, () -> { branches ^= 1 << bit; feedback = ""; refresh(); });
        }
        action(x, y + step * 4, w, label("attr", Component.translatable("screen.myriad.g1.attribute."
                + HeroJournal.ATTRIBUTES.get(attribute))), false, () -> {
            attribute = (attribute + 1) % HeroJournal.ATTRIBUTES.size(); feedback = ""; refresh();
        });
        action(x, y + step * 5, w, label("save"), true, () -> {
            if (planName.isBlank()) { feedback = "blank"; return; }
            journal.select(hero.getId(), slot, new HeroJournal.Plan(planName.strip(), branches, attribute));
            feedback = journal.save() ? "saved" : "error";
        });
        bodyY = y + step * 5 + unit + 5;
        lines(label("plan"), MUTED);
    }
    @Override public void tick() {
        if (searchDirty) {
            searchDirty = false;
            searchFocus = true;
            page = 0;
            rebuildWidgets();
        }
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (tab == 4 && event.x() >= left && event.y() > bodyY && event.y() < bottom - unit - 6) {
            stage.yaw += dx * 2;
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0) return super.mouseScrolled(x, y, dx, dy);
        if (x < left) pageBy(dy > 0 ? -1 : 1);
        else scroll = Math.clamp(scroll - (int) Math.round(dy * lineHeight * 2), 0, maximum);
        return true;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        HeroStage.background(g, "starfield", width, height);
        g.fill(0, 0, width, height, 0x6010233A);
        icon(g, "gem", 8, 6, unit);
        var heading = Astral.heading(title.copy().append("   /   ").append(Component.translatable(hero.nameKey())));
        int room = width - u(parent instanceof LobbyScreen ? 198 : 124);
        int headingW = Math.min(room, Math.round(font.width(heading) * scale * 1.15f));
        Astral.label(g, heading, u(32) + headingW / 2, 6 + unit / 2, headingW, 1.15f * scale, GOLD);
        panel(g, 6, top, left - 12, bottom - top);
        panel(g, left, top, right - left, bottom - top);
        if (roles.isEmpty()) g.centeredText(font, label("empty"), (left + 1) / 2, top + unit * 2 + 22, MUTED);
        Astral.label(g, Component.literal((page + 1) + " / " + pages), left / 2, bottom - unit / 2 - 5, left - unit * 2 - 24, scale, MUTED);
        if (tab == 4) {
            int usable = bottom - bodyY - unit - 12;
            int side = (right - left - inset * 2) / 2;
            int art = Math.min(side - 6, usable - lineHeight * 2);
            int py = bodyY + (usable - art) / 2;
            int px = left + inset + (side - art) / 2;
            g.outline(px - 1, py - 1, art + 2, art + 2, GOLD);
            CharacterPortrait.draw(g, hero, px, py, art, 1);
            Astral.label(g, Astral.heading(Component.translatable(hero.nameKey())), px + art / 2,
                    py + art + lineHeight / 2, side, scale, GOLD);
            int rightX = left + inset + side;
            stage.draw(g, hero, rightX, bodyY, side, usable - lineHeight);
            Astral.label(g, label(minecraft.level == null ? "playerModel" : "playerWeapon"), rightX + side / 2, py + art + lineHeight / 2, side, scale, JADE);
        }
        if (tab == 1) Astral.label(g, label("rank", rank), (left + right) / 2, bodyY - inset - unit / 2, u(108), scale, JADE);
        g.enableScissor(left + 5, bodyY, right - 5, Math.max(bodyY + 1, bottom - 5));
        int y = bodyY - scroll;
        for (var row : content) {
            if (y > bottom) break;
            if (y > bodyY - lineHeight) {
                if (row.color() == GOLD) {
                    g.fill(left + inset / 2, y, left + inset / 2 + 2, y + lineHeight - 3, GOLD);
                    g.fill(left + inset / 2 + 2, y, right - inset, y + lineHeight - 3, 0x189BC4DF);
                }
                g.pose().pushMatrix().translate(left + inset, y + 1).scale(scale, scale);
                g.text(font, row.text(), 0, 0, row.color(), false);
                g.pose().popMatrix();
            }
            y += lineHeight;
        }
        g.disableScissor();
        LobbyTheme.scrollbar(g, right - 5, bodyY, bottom - bodyY - 6, scroll, maximum, bottom - bodyY - 6);
        super.extractRenderState(g, mx, my, partial);
        if (!feedback.isEmpty()) {
            var message = label(feedback);
            int cx = (left + right) / 2, half = font.width(message) / 2 + 4;
            g.fill(cx - half, top + 24, cx + half, top + 36, 0xFF112439);
            g.centeredText(font, message, cx, top + 26, GOLD);
        }
    }
}
