package com.myriad.client.gui.choice;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.character.*;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.*;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MatchScene;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.ProgressAction;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Full view only. The shop validates the exact rank and price again for every submitted item. */
public final class HubOrder extends PanelScreen {
    private record Purchase(long sequence, String id, int rank, long paid, long tick) {}
    private static final List<Purchase> ledger = new ArrayList<>();
    private static Object connection;
    private static Purchase pending;
    private static String scope = "";
    private static long hitUntil, expires, noticeUntil;
    private static Component notice;
    private static int noticeColor;
    private static boolean leftOrder, fullSubmission;

    private final FirstGroupScreen parent;
    private final String id, role;
    private final int initial;
    private final boolean batch, training, free;
    private final Object owner;
    private final List<Long> quotes = new ArrayList<>();
    private int x, y, w, h, quantity = 1, applied, scroll, rows;
    private long paid, awaitingSequence;
    private boolean running, advance, held;
    private Component failure;
    private PlayerDataPayload before;
    private PolishButton less, more, review, confirm;
    private float hp;

    private static Component t(String key, Object... args) {
        return Component.translatable("myriad.order." + key, args);
    }

    private static int rank(PlayerDataPayload d, String id) {
        return id.startsWith(ProgressAction.ATTRIBUTE) ? d.buffs().getOrDefault(id, 0) : d.skillLevels().getOrDefault(id, 0);
    }

    static Component name(String id) {
        var skill = FirstGroupSkills.byId(id);
        if (skill != null) return Component.literal(SkillTooltipDescriptions.abilityName(skill));
        var spec = AttributeSpecializations.fromAction(id);
        if (spec != null) return Component.translatable(spec.nameKey());
        return Component.translatable(id.startsWith(ProgressAction.ATTRIBUTE)
                ? "screen.myriad.g1.attribute." + id.substring(ProgressAction.ATTRIBUTE.length()) : "item.myriad." + id);
    }

    static boolean exclusive(PlayerDataPayload d, String id) {
        if (!Option.BRANCH_PROMPT.on()) return false;
        var skill = FirstGroupSkills.byId(id);
        return skill != null && FirstGroupSkills.opposite(skill.index()) >= 0 && rank(d, id) == 0
                || AttributeSpecializations.fromAction(id) != null;
    }

    HubOrder(FirstGroupScreen parent, PlayerDataPayload d, String id, boolean batch) {
        super(t(id.isEmpty() ? "ledger" : batch ? "batch" : "choice"), PanelAudio.Scene.ARCHIVE);
        this.parent = parent;
        this.id = id;
        this.batch = batch;
        role = d.characterId();
        training = d.training();
        free = training && d.noGoldCost();
        initial = rank(d, id);
        owner = minecraft.getConnection();
        hp = minecraft.player == null ? 0 : minecraft.player.getHealth();
        if (batch) {
            String key = id.substring(ProgressAction.ATTRIBUTE.length());
            int gold = d.gold();
            for (int i = 0; i < 20; i++) {
                int r = initial + i;
                if (r < 0 || FirstGroupGrowth.purchaseError(CharacterType.byId(role), d.level(), key, r, gold, free,
                        d.buffs().getOrDefault(AttributeSpecializations.COUNTER_PREFIX + key, 0),
                        FirstGroupScreen.movementSpeedPerPoint(d)) != null) break;
                long cost = free ? 0 : FirstGroupGrowth.price(key, r);
                quotes.add(cost);
                gold -= Math.toIntExact(cost);
            }
        }
    }

    public static void clear() {
        HubBinding.clear();
        BuildPanel.clear();
        ledger.clear();
        pending = null;
        connection = null;
        scope = "";
        notice = null;
        fullSubmission = leftOrder = false;
        hitUntil = expires = noticeUntil = 0;
    }

    static void observe(PlayerDataPayload d) {
        var current = Minecraft.getInstance().getConnection();
        String next = d.training() ? "training" : d.characterId();
        if (current != connection || !scope.equals(next)) {
            clear();
            connection = current;
            scope = next;
        }
        checkDeadline();
    }

    static long pendingSequence() { return pending == null ? 0 : pending.sequence(); }

    static void submitted(long sequence, PlayerDataPayload d, String id, int previous, long quote) {
        observe(d);
        pending = new Purchase(sequence, id, previous, Math.max(0, quote), 0);
        var screen = Minecraft.getInstance().gui.screen();
        boolean applying = HubBinding.applying() || screen instanceof FirstGroupScreen hub && hub.application.running();
        fullSubmission = screen instanceof HubOrder || applying || screen instanceof FirstGroupScreen hub && hub.isFullView();
        expires = screen instanceof HubOrder || applying ? Util.getMillis() + 5000 : 0;
        notice = null;
        leftOrder = false;
    }

    private static void inform(Component message, int color) {
        notice = message;
        noticeColor = color;
        noticeUntil = Util.getMillis() + 3000;
    }

    static Component status() {
        if (pending != null && fullSubmission) return t(leftOrder ? "pending_left" : "pending", name(pending.id()));
        return Util.getMillis() < noticeUntil ? notice : null;
    }

    static int statusColor() { return pending == null ? noticeColor : GOLD; }

    /** The same five-second deadline follows the submitted item if its dialog has already closed. */
    static void checkDeadline() {
        if (pending == null || expires == 0 || Util.getMillis() <= expires) return;
        long sequence = pending.sequence();
        if (connection == Minecraft.getInstance().getConnection()) FirstGroupScreen.progressGate().receive(sequence);
        pending = null;
        expires = 0;
        inform(t("unknown"), DANGER);
        HubBinding.receipt(sequence, false, 0, t("unknown"));
        if (Minecraft.getInstance().gui.screen() instanceof FirstGroupScreen hub)
            hub.application.receipt(sequence, false, 0, t("unknown"));
        if (Minecraft.getInstance().gui.screen() instanceof HubOrder order && order.awaitingSequence == sequence)
            order.stop(t("unknown"));
    }

    public static void receipt(long sequence, boolean ok) {
        var submitted = pending;
        if (submitted == null || submitted.sequence() != sequence) return;
        boolean full = fullSubmission;
        pending = null;
        expires = 0;
        var mc = Minecraft.getInstance();
        if (mc.getConnection() != connection || mc.level == null) return;
        var data = ClientDataHolder.currentPlayerSnapshot(mc);
        if (ok && data != null) {
            var row = new Purchase(sequence, submitted.id(), rank(data, submitted.id()), submitted.paid(), mc.level.getGameTime());
            ledger.addFirst(row);
            if (ledger.size() > 512) ledger.removeLast();
            if (full) {
                var outcome = row.id().startsWith(ProgressAction.ATTRIBUTE) || TacticalSupplySystem.isSupply(row.id())
                        ? t("bought", name(row.id()), row.paid()) : t("learned", name(row.id()));
                inform(leftOrder ? t("final_receipt", outcome) : outcome, JADE);
            }
        } else if (full) {
            String reason = FirstGroupScreen.feedback();
            inform(!ok && reason != null ? Component.translatable(reason) : t("unknown"), DANGER);
        }
        HubBinding.receipt(sequence, ok && data != null, submitted.paid(), notice);
        if (mc.gui.screen() instanceof FirstGroupScreen hub)
            hub.application.receipt(sequence, ok && data != null, submitted.paid(), notice);
        // A newly opened quote for the same product never inherits an older request.
        if (!(mc.gui.screen() instanceof HubOrder order) || order.awaitingSequence != sequence) return;
        order.awaitingSequence = 0;
        if (!ok || data == null) {
            order.stop(notice == null ? t("unknown") : notice);
            return;
        }
        order.applied++;
        order.paid += submitted.paid();
        if (!order.batch) { order.onClose(); return; }
        if (order.applied == order.quantity) {
            order.running = false;
            inform(t("complete", name(order.id), order.applied, order.paid), JADE);
            order.rebuildWidgets();
        } else order.advance = true;
    }

    public static void hit() {
        var mc = Minecraft.getInstance();
        if (mc.gui.screen() instanceof FirstGroupScreen view && view.isFullView() || mc.gui.screen() instanceof HubOrder || mc.gui.screen() instanceof BuildPanel) {
            hitUntil = Util.getMillis() + 2000;
            if (Option.HUB_AUTO_CLOSE.on()) mc.gui.setScreen(null);
        }
    }

    static boolean warning() { return Util.getMillis() < hitUntil; }

    private boolean done() { return applied > 0 && applied == quantity; }

    private void stop(Component reason) {
        running = advance = false;
        awaitingSequence = 0;
        failure = reason;
        rebuildWidgets();
    }

    private Component unavailable(PlayerDataPayload d) {
        if (owner != minecraft.getConnection() || d == null || !d.characterId().equals(role) || training != d.training()
                || free != (d.training() && d.noGoldCost())) return t("changed");
        var error = FirstGroupScreen.error(id);
        if (error != null) return Component.translatable(error);
        if (rank(d, id) != initial + applied || before == d || batch && (applied >= quotes.size()
                || !free && quotes.get(applied) != FirstGroupGrowth.price(
                        id.substring(ProgressAction.ATTRIBUTE.length()), initial + applied))) return t("changed");
        return null;
    }

    private void submit() {
        if (!running || awaitingSequence != 0 || minecraft.gui.screen() != this) return;
        var d = ClientDataHolder.currentPlayerSnapshot(minecraft);
        var reason = unavailable(d);
        if (reason != null) { stop(reason); return; }
        before = d;
        FirstGroupScreen.send(d, id);
        if (!FirstGroupScreen.progressGate().pending() || pending == null) { stop(t("not_sent")); return; }
        awaitingSequence = pending.sequence();
    }

    private boolean canReview(PlayerDataPayload d) {
        return d != null && owner == minecraft.getConnection() && role.equals(d.characterId()) && training == d.training()
                && FirstGroupScreen.error(id) == null && (batch || rank(d, id) == initial);
    }

    /** This only reconstructs a preview. Another explicit confirmation is always required. */
    private void review() {
        var d = ClientDataHolder.currentPlayerSnapshot(minecraft);
        if (minecraft.gui.screen() != this || !canReview(d)) return;
        var fresh = new HubOrder(parent, d, id, batch);
        fresh.held = held;
        if (batch) fresh.quantity = Math.max(1, Math.min(quantity - applied, fresh.quotes.size()));
        minecraft.gui.setScreen(fresh);
    }

    @Override public void tick() {
        var p = minecraft.player;
        if (owner != minecraft.getConnection() || p == null || MatchScene.cinematic() || !role.equals(ClientDataHolder.characterId())) {
            minecraft.gui.setScreen(null); return;
        }
        if (hp > 0 && p.getHealth() <= 0) { minecraft.gui.setScreen(null); return; }
        if (p.getHealth() < hp) hit();
        if (minecraft.gui.screen() != this) return;
        hp = p.getHealth();
        checkDeadline();
        if (advance && running) { advance = false; submit(); }
        if (id.isEmpty() || running || done()) return;
        var current = ClientDataHolder.currentPlayerSnapshot(minecraft);
        if (failure != null) {
            review.active = canReview(current);
            return;
        }
        var reason = unavailable(current);
        if (reason != null) stop(reason);
    }

    @Override public void removed() {
        if (running && awaitingSequence != 0) leftOrder = batch && applied + 1 < quantity;
        else if (running && applied > 0) inform(t("retained", applied, paid), JADE);
        running = advance = false;
        awaitingSequence = 0;
        super.removed();
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    private void scroll(int amount) {
        int next = Math.clamp(scroll + amount, 0, Math.max(0, ledger.size() - rows));
        if (next != scroll) { scroll = next; rebuildWidgets(); }
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        // Review occupies the same slot as Confirm. The second click must never authorize a new quote.
        if (twice && confirm != null && confirm.isMouseOver(event.x(), event.y())) return true;
        return super.mouseClicked(event, twice);
    }

    @Override public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (!id.isEmpty()) return super.mouseScrolled(mx, my, dx, dy);
        scroll(-(int)Math.signum(dy));
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (id.isEmpty() && (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN)) {
            scroll(event.key() == InputConstants.KEY_PAGEUP ? -rows : rows);
            return true;
        }
        if (event.isSelection()) {
            if (held) return true;
            held = true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean keyReleased(KeyEvent event) {
        if (event.isSelection()) held = false;
        return super.keyReleased(event);
    }

    private void quantity(int next) {
        quantity = Math.clamp(next, 1, quotes.size());
        if (less != null) less.active = !running && !done() && failure == null && quantity > 1;
        if (more != null) more.active = !running && !done() && failure == null && quantity < quotes.size();
    }

    private void adjust(int amount) { quantity(quantity + amount); rebuildWidgets(); }

    @Override protected void buildPanel() {
        w = Math.min(424, width - 16);
        h = Math.min(height - 16, id.isEmpty() ? 280 : 218);
        x = (width - w) / 2;
        y = (height - h) / 2;
        int half = (w - 24) / 2, foot = y + h - 29;
        review = confirm = null;
        var back = place("back", ui.button(x + 8, foot, half, 20, Component.translatable("gui.back"), Kind.SECONDARY, this::onClose));
        primary("back");
        if (id.isEmpty()) {
            place("suggest", ui.toggle(x + 8, y + 28, half, 19, t("suggest"), Option.HUB_SUGGEST.on(), v -> Option.HUB_SUGGEST.set(v ? 1 : 0)));
            place("auto", ui.toggle(x + 16 + half, y + 28, half, 19, t("auto"), Option.HUB_AUTO_CLOSE.on(), v -> Option.HUB_AUTO_CLOSE.set(v ? 1 : 0)));
            place("branch", ui.toggle(x + 16 + half, foot, half, 20, t("prompt"), Option.BRANCH_PROMPT.on(), v -> Option.BRANCH_PROMPT.set(v ? 1 : 0)));
            rows = Math.max(1, (h - 131) / 16);
            scroll = Math.clamp(scroll, 0, Math.max(0, ledger.size() - rows));
            place("prev", ui.button(x + w - 62, foot - 23, 24, 18, Component.literal("‹"), Kind.SECONDARY,
                    () -> scroll(-rows))).active = scroll > 0;
            place("next", ui.button(x + w - 34, foot - 23, 24, 18, Component.literal("›"), Kind.SECONDARY,
                    () -> scroll(rows))).active = scroll + rows < ledger.size();
            return;
        }
        boolean editable = !running && failure == null && !done();
        if (batch && quotes.size() > 1) {
            less = place("less", ui.button(x + 10, y + 49, 21, 20, Component.literal("−"), Kind.SECONDARY, () -> adjust(-1)));
            more = place("more", ui.button(x + w - 31, y + 49, 21, 20, Component.literal("+"), Kind.SECONDARY, () -> adjust(1)));
            place("count", ui.slider(x + 35, y + 49, w - 70, 20, t("batch"), 1, quotes.size(), 1,
                    quantity, v -> t("qty", v), this::quantity)).active = editable;
            quantity(quantity);
            if (editable) primary("count");
        }
        if (!batch) place("prompt", ui.toggle(x + 10, y + 94, w - 20, 20, t("prompt"), Option.BRANCH_PROMPT.on(),
                v -> Option.BRANCH_PROMPT.set(v ? 1 : 0))).active = editable;
        if (failure != null) {
            review = place("review", ui.button(x + 16 + half, foot, half, 20, t("review"), Kind.SECONDARY, this::review));
            review.active = canReview(ClientDataHolder.currentPlayerSnapshot(minecraft));
        } else if (done()) {
            place("ledger", ui.button(x + 16 + half, foot, half, 20, t("ledger"), Kind.SECONDARY,
                    () -> minecraft.gui.setScreen(new HubOrder(parent, before, "", false))));
        } else {
            confirm = place("confirm", ui.button(x + 16 + half, foot, half, 20, t("confirm"), Kind.PRIMARY, () -> {
                if (running || failure != null || done() || minecraft.gui.screen() != this) return;
                running = true;
                rebuildWidgets();
                submit();
            }));
            if (running) {
                back.setTooltip(Tooltip.create(t("leave")));
                confirm.state(PolishButton.State.WAITING, Component.translatable("screen.myriad.g1.wait_server"));
            } else confirm.active = !batch || !quotes.isEmpty();
        }
    }

    private Component lost() {
        var skill = FirstGroupSkills.byId(id);
        if (skill != null) return name(FirstGroupSkills.node(role, FirstGroupSkills.opposite(skill.index())).getId());
        var option = AttributeSpecializations.fromAction(id);
        return AttributeSpecializations.choices(option.attribute).stream().filter(o -> o != option)
                .findFirst().map(o -> Component.translatable(o.nameKey())).orElseThrow();
    }

    private void ledger(GuiGraphicsExtractor g) {
        int left = x + 10, item = left + 54, rank = x + w - 110, amount = x + w - 56;
        text(g, t("time"), left, y + 56, 52, MUTED);
        text(g, t("item"), item, y + 56, rank - item - 4, MUTED);
        text(g, t("rank"), rank, y + 56, 50, MUTED);
        text(g, t("paid"), amount, y + 56, 48, MUTED);
        g.fill(left, y + 69, x + w - 10, y + 70, RULE);
        if (ledger.isEmpty()) text(g, t("empty"), left, y + 85, w - 20, MUTED);
        for (int i = scroll; i < Math.min(scroll + rows, ledger.size()); i++) {
            var p = ledger.get(i);
            int line = y + 75 + (i - scroll) * 16;
            if ((i & 1) == 0) g.fill(left, line - 3, x + w - 10, line + 12, 0x5521445b);
            text(g, Component.literal(Long.toString(p.tick())), left + 2, line, 50, MUTED);
            text(g, name(p.id()), item, line, rank - item - 4, TEXT);
            boolean ranked = p.id().startsWith(ProgressAction.ATTRIBUTE) || FirstGroupSkills.byId(p.id()) != null;
            text(g, Component.literal(ranked ? Integer.toString(p.rank()) : "—"), rank, line, 50, JADE);
            text(g, Component.literal(Long.toString(p.paid())), amount, line, 48, GOLD);
        }
        var range = ledger.isEmpty() ? t("receipts") : t("range", scroll + 1, Math.min(scroll + rows, ledger.size()), ledger.size());
        text(g, range, left, y + h - 47, w - 77, MUTED);
    }

    private void details(GuiGraphicsExtractor g) {
        int left = x + 10, span = w - 20;
        text(g, name(id), left, y + 32, span, JADE);
        if (batch) {
            if (quotes.size() == 1) text(g, t("one"), left, y + 55, span, MUTED);
            if (!quotes.isEmpty()) {
                long total = quotes.stream().limit(quantity).mapToLong(Long::longValue).sum();
                text(g, t("total", quantity, total), left, y + 77, span, GOLD);
                wrapped(g, Component.literal(quotes.stream().limit(quantity).map(Object::toString)
                        .collect(Collectors.joining(" + "))), left, y + 91, span, 34, MUTED);
                var data = ClientDataHolder.currentPlayerSnapshot(minecraft);
                if (data != null) text(g, t("balance", initial, initial + quantity, data.gold()), left, y + 126, span, TEXT);
            }
        } else {
            wrapped(g, t("lose", lost()), left, y + 51, span, 38, DANGER);
            text(g, t("prompt_scope"), left, y + 121, span, MUTED);
        }
        int top = y + h - 76;
        int color = failure != null ? DANGER : done() ? JADE : GOLD;
        g.fill(left, top, x + w - 10, top + 1, RULE);
        if (running || done() || applied > 0) progress(g, left, top, span, 2, applied / (double) quantity, JADE);
        Component summary = failure != null ? t("unconfirmed", applied, paid, quantity - applied)
                : running ? t("progress", applied, paid, quantity - applied)
                : done() ? t("complete", name(id), applied, paid) : t(batch ? "quote" : "preview");
        text(g, summary, left, top + 6, span, color);
        Component help = failure != null ? failure : running ? t("leave") : done() ? t("recorded")
                : t(batch ? "sequence" : "compare");
        wrapped(g, help, left, top + 19, span, 23, failure == null ? MUTED : DANGER);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        g.fill(0, 0, width, height, 0xb6051122);
        panel(g, x, y, w, h);
        var state = warning() ? t("hit") : failure != null ? t("halted") : running ? t("working", applied + 1, quantity)
                : done() ? t("done") : id.isEmpty() ? t("receipts") : t("reviewing");
        int stateW = Math.min(w / 2, font.width(state) + 4);
        text(g, title, x + 10, y + 10, w - 24 - stateW, GOLD);
        text(g, state, x + w - 10 - stateW, y + 10, stateW, warning() || failure != null ? DANGER : running ? GOLD : JADE);
        g.fill(x + 10, y + 23, x + w - 10, y + 24, RULE);
        if (id.isEmpty()) ledger(g);
        else details(g);
        super.extractRenderState(g, mx, my, dt);
    }
}
