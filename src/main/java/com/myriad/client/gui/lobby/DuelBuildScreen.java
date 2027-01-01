package com.myriad.client.gui.lobby;

import static com.myriad.client.hud.CombatHudOverlay.skillCap;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.client.duel.DuelAudio;
import com.myriad.client.duel.DuelClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.duel.DuelBuild;
import com.myriad.game.duel.DuelView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import static com.myriad.client.gui.astral.Astral.*;

/** Planning is reversible and does not touch personal slots. Only an acknowledged draft can be locked. */
public final class DuelBuildScreen extends PanelScreen {
    private static final String[] TABS = {"skills", "attributes", "supplies", "plans"};
    private final ArrayDeque<DuelBuild> undo = new ArrayDeque<>();
    private DuelBuild draft, initial, beforeFill;
    private int tab, x, y, w, h, body, step, buttonSize;
    private long revision;
    private boolean ready, locking, pending;
    private int waiting, rejected;
    private PolishButton lock;
    private record Candidate(PolishButton button, AbilitySkill skill, int rank) {}
    private final List<Candidate> candidates = new ArrayList<>();
    private DraftSkillPreview preview;
    private DraftSkillPreviewLayout layout;
    private int scroll;

    public DuelBuildScreen() {
        super(t("title"), null);
    }

    private static Component t(String key, Object... args) {
        return Component.translatable("duel.myriad.build." + key, args);
    }

    public static Component attribute(int index) { return HeroPlans.attr(index); }
    public static Component supply(int index) { return HeroPlans.supply(index); }
    public static Component spec(int index, int choice) { return HeroPlans.spec(index, choice); }
    public static Component skill(DuelBuild build, int slot) {
        return Component.literal(SkillTooltipDescriptions.abilityName(build.node(slot)));
    }

    private static boolean active(DuelView view) {
        return view != null && view.phase().equals("PREPARE") && !view.spectating();
    }

    private boolean editable() {
        var view = DuelClient.view();
        return active(view) && revision == view.revision() && !view.self().ready() && !locking;
    }

    private PolishButton button(String id, int left, int top, int width, int height, Component caption,
                                Kind kind, boolean enabled, Runnable action) {
        var b = place(id, ui.button(left, top, width, height, caption, kind, action).fitLabel());
        b.active = enabled;
        return b;
    }

    @Override protected void buildPanel() {
        candidates.clear();
        preview = null;
        layout = null;
        var view = DuelClient.view();
        if (!active(view)) return;
        if (initial == null || revision != view.revision()) {
            initial = draft = DuelBuild.decode(view.build());
            revision = view.revision();
            undo.clear();
            beforeFill = null;
            locking = pending = false;
        }
        if (draft == null) return;
        ready = view.self().ready();
        w = Math.min(506, width - 24);
        h = Math.min(306, height - 12);
        x = (width - w) / 2;
        y = (height - h) / 2;
        body = y + 63;
        step = (h - 108) / 6;
        buttonSize = Math.min(23, step - 2);
        for (int i = 0; i < TABS.length; i++) {
            int next = i;
            int left = x + w * i / 4;
            int right = x + w * (i + 1) / 4;
            button(TABS[i], left, y + 39, right - left - 2, 18, t(TABS[i]), Kind.TAB,
                    true, () -> { tab = next; rebuildWidgets(); }).selected(tab == i);
        }
        switch (tab) {
            case 0 -> skills();
            case 1 -> attributes();
            case 2 -> supplies();
            case 3 -> plans();
            default -> throw new IllegalStateException();
        }
        int footer = y + h - 26;
        int col = w / 5;
        button("undo", x, footer, col - 3, 19, t("undo"), Kind.SECONDARY, editable() && !undo.isEmpty(),
                () -> { if (editable() && !undo.isEmpty()) change(undo.pop(), false); });
        button("initial", x + col, footer, col - 3, 19, t("restore"), Kind.SECONDARY,
                editable() && !draft.encode().equals(initial.encode()), () -> change(initial, true));
        button("clear", x + 2 * col, footer, col - 3, 19, t("clear"), Kind.SECONDARY, editable(),
                () -> change(draft.edit("clear"), true));
        lock = button("lock", x + 3 * col, footer, w - 3 * col, 19, lockText(), Kind.PRIMARY,
                editable() && !pending, this::confirm);
        primary(TABS[tab]);
    }

    private Component lockText() {
        if (ready) return t("locked");
        if (pending || locking) return t("pending");
        return t(draft.pointsLeft() == 0 ? "ready" : "complete");
    }

    private void confirm() {
        if (!editable() || pending || !draft.encode().equals(DuelClient.view().build())) return;
        if (draft.pointsLeft() != 0) {
            // Show all auto-assigned points before the user's final confirmation.
            tab = 0;
            var previous = draft;
            change(draft.completed(), true);
            beforeFill = previous;
            return;
        }
        locking = true;
        waiting = 0;
        DuelClient.send("ready");
        rebuildWidgets();
    }

    private void change(DuelBuild next, boolean save) {
        if (!editable() || next == null || draft.encode().equals(next.encode())) return;
        if (save) {
            if (undo.size() >= 64) undo.removeLast();
            undo.push(draft);
        }
        beforeFill = null;
        draft = next;
        waiting = rejected = 0;
        pending = true;
        DuelClient.send("build:plan:" + draft.encode());
        rebuildWidgets();
    }

    @Override public void tick() {
        var view = DuelClient.view();
        if (!active(view)) { onClose(); return; }
        if (draft == null || view.revision() != revision) { rebuildWidgets(); return; }
        if (rejected > 0) rejected--;
        boolean ack = view.build().equals(draft.encode());
        if (pending && ack) {
            pending = false;
            lock.active = editable();
            lock.setMessage(lockText());
        }
        // Draft packets may cross an older periodic snapshot. Do not roll back to that snapshot
        // while the edit is still on its way. A timeout refreshes only the authoritative view.
        if (pending || locking) {
            if (++waiting == 30) DuelClient.send("refresh");
            if (waiting >= 60) {
                rejected = 60;
                pending = locking = false;
                rebuildWidgets();
            }
        }
        if (ready != view.self().ready() || !pending && !ack) {
            DuelBuild server = DuelBuild.decode(view.build());
            if (server == null || server.hero() != draft.hero()) return;
            beforeFill = null;
            draft = server;
            locking = pending = false;
            rebuildWidgets();
        }
    }

    private int row(int index) { return body + step * index; }

    private void adjust(String group, int index, int top) {
        for (int n = 0; n < 2; n++) {
            String sign = n == 0 ? "-" : "+";
            String id = group + sign + index;
            var next = draft.edit(id);
            var b = button(id, x + w - 72 + 48 * n, top, 24, buttonSize,
                    Component.literal(sign), Kind.SECONDARY, editable() && next != draft, () -> change(next, true));
            if (next == draft && n == 1) b.setTooltip(Tooltip.create(t(group + "Limit")));
        }
    }

    private void skills() {
        int left = x + 40, area = w - 118;
        for (int i = 0; i < 5; i++) {
            int slot = i - 1, top = row(i);
            int branch = switch (slot) { case -1 -> 0; case 2 -> 1; case 3 -> 2; default -> -1; };
            int count = branch < 0 ? 1 : 2;
            for (int variant = 0; variant < count; variant++) {
                var current = draft.node(slot);
                int index = count == 2 ? (current.index() & ~1) + variant : current.index();
                var candidate = FirstGroupSkills.node(draft.hero().getId(), index);
                var name = Component.literal(SkillTooltipDescriptions.abilityName(candidate));
                boolean selected = current.index() == index;
                var b = button("node" + index, left + variant * area / count, top, area / count - 2,
                        buttonSize, name, Kind.ROW, editable(),
                        () -> { if (!selected) change(draft.edit("branch" + branch), true); }).selected(selected);
                b.setTooltip(null);
                candidates.add(new Candidate(b, candidate, draft.rank(slot)));
            }
            if (slot >= 0) adjust("skill", slot, top);
        }
    }

    private void attributes() {
        for (int i = 0; i < FirstGroupGrowth.ATTRIBUTES.size(); i++) {
            int index = i, top = row(i);
            var choices = AttributeSpecializations.choices(FirstGroupGrowth.ATTRIBUTES.get(i));
            if (!choices.isEmpty() && draft.attribute(i) >= AttributeSpecializations.UNLOCK_RANK) {
                int area = (w - 80) / 2, left = x + w - 78 - area;
                for (var option : choices) {
                    int c = option.choice;
                    var b = button("spec" + i + "-" + c, left + (c - 1) * area / 2, top,
                            area / 2 - 2, buttonSize, spec(index, c), Kind.ROW, editable(),
                            () -> change(draft.edit("spec" + index + ":" + c), true)).selected(c == draft.specialization(i));
                    b.setTooltip(Tooltip.create(Component.translatable(option.nameKey() + ".effect",
                            number(option.initial), number(option.improved))));
                }
            }
            adjust("attr", i, top);
        }
    }

    private static String number(double amount) {
        return amount == Math.rint(amount) ? Integer.toString((int) amount) : Double.toString(amount);
    }

    private void supplies() {
        for (int i = 0; i < 5; i++) {
            int top = row(i);
            var key = TacticalSupplySystem.supplyIds().get(i);
            int index = i;
            var b = button("info" + i, x + 21, top, w - 145, buttonSize, supply(i), Kind.ROW, editable(),
                    () -> change(draft.edit("supply+" + index), true));
            b.selected(draft.supply(i) > 0);
            b.setTooltip(Tooltip.create(TacticalSupplySystem.supplyDescription(key)));
            adjust("supply", i, top);
        }
    }

    /** Read the existing skill route only through level 15. The local journal is never modified. */
    static DuelBuild fromPlan(String role, HeroJournal.Plan plan) {
        if (plan == null || !plan.valid()) return null;
        var route = HeroPlans.route(role, plan);
        if (route.size() <= DuelBuild.LEVEL) return null;
        int[] ranks = new int[4];
        for (int i = 1; i <= DuelBuild.LEVEL; i++) ranks[FirstGroupSkills.byId(route.get(i)).slot()]++;
        if (plan.advanced() != null)
            return DuelBuild.planned(com.myriad.character.CharacterType.byId(role), plan.branches(), ranks,
                    plan.attribute(), plan.secondary(), plan.advanced(), plan.supply());
        return DuelBuild.preset(com.myriad.character.CharacterType.byId(role), plan.branches(), ranks,
                plan.attribute(), plan.secondary(), plan.spec(), plan.supply());
    }

    private void plans() {
        String role = draft.hero().getId();
        for (int i = 0; i < 3; i++) {
            var plan = HeroPlans.official(role, i, true);
            planButton(role, plan, "official" + i, x + w * i / 3, row(1), w / 3 - 2, plan.name());
        }
        var journal = HeroJournal.get();
        for (int i = 0; i < HeroJournal.SLOTS; i++) {
            var plan = journal.plan(role, i);
            String name = (i + 1) + (plan == null ? " —" : " " + plan.name());
            planButton(role, plan, "slot" + i, x + w * (i % 5) / 5, row(3 + i / 5), w / 5 - 2, name);
        }
    }

    private void planButton(String role, HeroJournal.Plan plan, String id, int left, int top, int width, String name) {
        var next = fromPlan(role, plan);
        var b = button(id, left, top, width, buttonSize, Component.literal(name), Kind.ROW,
                next != null && editable(), () -> { tab = 0; change(next, true); rebuildWidgets(); });
        if (next != null) b.setTooltip(Tooltip.create(Component.literal(name).append("\n")
                .append(t("preview", attribute(plan.attribute()), attribute(plan.secondary()), supply(plan.supply()),
                        next.spent(), next.remaining()))));
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        var view = DuelClient.view();
        if (!active(view) || draft == null) return;
        g.fill(0, 0, width, height, 0x8c050c14);
        Astral.panel(g, x - 8, y, w + 16, h);
        CharacterPortrait.draw(g, draft.hero(), x, y + 7, 26, 1);
        label(g, t("header", Component.translatable(draft.hero().nameKey()), view.round()),
                x + 30 + (w - 90) / 2, y + 12, w - 90, 1.1f, GOLD);
        label(g, t("budget", draft.spent(), draft.remaining(), draft.pointsLeft()),
                x + 30 + (w - 90) / 2, y + 27, w - 90, 1, WHITE);
        int seconds = Math.max(0, Math.ceilDiv(view.ticks(), 20));
        label(g, t("seconds", seconds), x + w - 30, y + 17, 55, 1.4f, seconds <= 5 ? RED : JADE);
        PolishDraw.progress(g, x + w - 54, y + 30, 51, 2,
                view.ticks() / (view.bout() == 1 ? 900.0 : 500.0), JADE);
        if (tab == 3) {
            label(g, t("official"), x + w / 2, row(0) + buttonSize / 2, w - 4, 1, GOLD);
            label(g, t("personal"), x + w / 2, row(2) + buttonSize / 2, w - 4, 1, GOLD);
        } else {
            for (int i = 0; i < (tab == 1 ? 6 : 5); i++) drawRow(g, i);
        }
        String hint = ready ? "lockedHint" : rejected > 0 ? "rejected" : TABS[tab] + "Hint";
        Component caption = DuelAudio.caption();
        var note = t(hint);
        if (!ready && rejected == 0 && tab == 0) {
            note = beforeFill == null ? Component.translatable("myriad.ui.lock")
                    : Component.translatable("myriad.ui.filled", beforeFill.pointsLeft(), draft.spent() - beforeFill.spent());
        }
        label(g, caption != null ? caption : note, x + w / 2, y + h - 36, w - 6, 1,
                caption != null ? GOLD : rejected > 0 ? RED : MUTED);
        super.extractRenderState(g, mx, my, partial);
        drawPreview(g);
    }

    private void drawPreview(GuiGraphicsExtractor g) {
        Candidate target = null;
        for (var candidate : candidates) {
            var button = candidate.button();
            if (button.isHovered()) { target = candidate; break; }
            if (button.isFocused() && minecraft.getLastInputType().isKeyboard()) target = candidate;
        }
        if (target == null) {
            preview = null;
            layout = null;
            return;
        }
        int panelWidth = DraftSkillPreviewLayout.panelWidth(width);
        if (preview == null || !preview.matches(target.skill(), panelWidth)) {
            preview = new DraftSkillPreview(font, target.skill(), panelWidth, target.rank());
            scroll = 0;
        }
        var button = target.button();
        // Keep the clock, point balance and confirmation row visible even for a long skill.
        layout = preview.duelLayout(new Box(0, y + 34, width, h - 60),
                new Box(button.getX(), button.getY(), button.getWidth(), button.getHeight()));
        preview.draw(g, layout, scroll);
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (layout == null || layout.maxScroll() == 0 || dy == 0) return super.mouseScrolled(x, y, dx, dy);
        scroll = Math.clamp(scroll - (int) Math.round(dy * 24), 0, layout.maxScroll());
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (layout != null && layout.maxScroll() > 0
                && (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN)) {
            int page = Math.max(12, layout.body().h() - font.lineHeight);
            scroll = Math.clamp(scroll + (event.key() == InputConstants.KEY_PAGEUP ? -page : page), 0, layout.maxScroll());
            return true;
        }
        return super.keyPressed(event);
    }

    private void drawRow(GuiGraphicsExtractor g, int i) {
        int top = row(i), cy = top + buttonSize / 2;
        g.fill(x, top, x + w, top + buttonSize, (i & 1) == 0 ? 0x40367480 : 0x35315767);
        int count;
        if (tab == 0) {
            var n = draft.node(i - 1);
            SkillIcon.drawArtwork(g, font, x + 2, cy - 8, 16, n);
            label(g, Component.literal(skillCap(i - 1)), x + 29, cy, 16, 1, JADE);
            count = draft.rank(i - 1);
            if (beforeFill != null && count > beforeFill.rank(i - 1)) {
                g.fill(x - 3, top, x, top + buttonSize, GOLD);
                g.outline(x + w - 47, cy - 8, 22, 16, GOLD);
            }
            if (i == 0) {
                label(g, t("passive", count), x + w - 36, cy, 70, 1, GOLD);
                return;
            }
        } else if (tab == 1) {
            String key = FirstGroupGrowth.ATTRIBUTES.get(i);
            String icon = switch (key) {
                case "speed" -> "attack_speed";
                case "movement_speed" -> "movement";
                case "cooldown" -> "haste";
                default -> key;
            };
            image(g, "stats/" + icon, x + 1, cy - 8, 16, 16);
            int area = (w - 80) / 2;
            label(g, attribute(i), x + 18 + (area - 58) / 2, cy, area - 60, 1, WHITE);
            count = draft.attribute(i);
            label(g, Component.literal(Long.toString(FirstGroupGrowth.price(key, count))),
                    x + area - 20, cy, 38, 1, GOLD);
            if (i < 5 && count < 4)
                label(g, Component.translatable("screen.myriad.specialization.locked"), x + area + area / 2,
                        cy, area - 6, 1, MUTED);
        } else {
            String key = TacticalSupplySystem.supplyIds().get(i);
            g.item(new ItemStack(TacticalSupplySystem.offer(key).item().get()), x + 2, cy - 8);
            label(g, Component.literal(Integer.toString(TacticalSupplySystem.supplyPrice(key))),
                    x + w - 100, cy, 38, 1, GOLD);
            count = draft.supply(i);
        }
        label(g, Component.literal(Integer.toString(count)), x + w - 36, cy, 21, 1, WHITE);
    }
}
