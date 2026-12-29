package com.myriad.client.gui.choice;

import com.myriad.character.AttributeSpecializations;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.UiFeedback;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.duel.DuelClient;
import com.myriad.client.gui.lobby.HeroJournal;
import com.myriad.client.gui.lobby.HeroJournal.BattlePlan;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.state.MatchScene;
import com.myriad.client.state.TacticalBeltClient;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.ProgressAction;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Match-scoped selection and one outstanding ordinary progress request at a time. */
final class BuildPanel extends PanelScreen {
    private static BattlePlan selected;
    private static final HashSet<String> bought = new HashSet<>();
    private final FirstGroupScreen parent;
    private final List<BattlePlan> choices;
    private final Object connection;
    private final String role;
    private int x, y, w, h, applied;
    private long paid, awaiting;
    private BuildSteps quote;
    private Component result;
    private boolean running;

    static Component t(String key, Object... args) {
        return Component.translatable("myriad.apply." + key, args);
    }

    static void clear() {
        selected = null;
        bought.clear();
    }

    static void purchased(String id) {
        if (TacticalSupplySystem.isSupply(id)) bought.add(id);
    }

    static boolean available(PlayerDataPayload d) {
        if (d == null || !d.modEnabled() || d.training() || DuelClient.active() || MatchScene.cinematic()
                || !FirstGroupSkills.active(d.characterId())) return false;
        var lobby = LobbyClient.snapshot();
        return (d.combatPreparing() || d.combatActive()) && (lobby != null && lobby.participant()
                && "3v3".equals(lobby.arena()) || MatchScene.preparing() && "3v3".equals(MatchScene.arena()));
    }

    static BattlePlan current(String role) {
        if (selected == null || !selected.role().equals(role)) {
            var journal = HeroJournal.get();
            var plans = journal.battlePlans(role);
            int slot = journal.preferredSlot(role);
            selected = plans.stream().filter(p -> p.slot() == slot).findFirst().orElseGet(plans::getFirst);
        }
        return selected;
    }

    static Component label(BattlePlan plan) {
        return plan.slot() < 0 ? t("official", plan.name()) : t("saved", plan.slot() + 1, plan.name());
    }

    BuildPanel(FirstGroupScreen parent, PlayerDataPayload d, boolean apply) {
        super(t("title"), PanelAudio.Scene.ARCHIVE);
        this.parent = parent;
        connection = minecraft.getConnection();
        role = d.characterId();
        choices = HeroJournal.get().battlePlans(role);
        int slot = current(role).slot();
        selected = choices.stream().filter(p -> p.slot() == slot).findFirst().orElseGet(choices::getFirst);
        quote = preview(d);
        running = apply;
    }

    private boolean owns(String id) {
        return bought.contains(id) || TacticalBeltClient.countItem(minecraft.player,
                TacticalSupplySystem.offer(id).item().get()) > 0;
    }

    private BuildSteps preview(PlayerDataPayload d) {
        var supplies = new HashSet<String>();
        for (String id : TacticalSupplySystem.supplyIds()) if (owns(id)) supplies.add(id);
        return BuildSteps.quote(selected, d.level(), d.skillPoints(), d.gold(), d.skillLevels(), d.buffs(),
                UiFeedback.shopAccess(), supplies, FirstGroupScreen.movementSpeedPerPoint(d));
    }

    private boolean valid(PlayerDataPayload d) {
        return minecraft.getConnection() == connection && selected != null && available(d)
                && role.equals(d.characterId()) && role.equals(selected.role());
    }

    private void select(int index) {
        var d = ClientDataHolder.currentPlayerSnapshot(minecraft);
        if (running || !valid(d)) return;
        selected = choices.get(index);
        applied = 0;
        paid = 0;
        result = null;
        quote = preview(d);
        rebuildWidgets();
    }

    private void start() {
        var d = ClientDataHolder.currentPlayerSnapshot(minecraft);
        if (running || !valid(d) || FirstGroupScreen.progressGate().pending()) return;
        var latest = preview(d);
        if (!latest.equals(quote)) {
            quote = latest;
            result = t("changed");
            rebuildWidgets();
            return;
        }
        applied = 0;
        paid = 0;
        result = null;
        running = true;
        rebuildWidgets();
    }

    @Override public void tick() {
        var d = ClientDataHolder.currentPlayerSnapshot(minecraft);
        if (!valid(d)) { minecraft.gui.setScreen(null); return; }
        HubOrder.observe(d);
        if (!running || awaiting != 0) return;
        if (applied == quote.actions().size()) {
            finish(t(applied == 0 ? "nothing" : quote.away() || quote.locked() || quote.shortGold() ? "partial" : "done"));
            return;
        }
        var step = quote.actions().get(applied);
        String id = step.id();
        String reason = FirstGroupScreen.error(id);
        if (reason != null) { finish(Component.translatable(reason)); return; }
        var spec = AttributeSpecializations.fromAction(id);
        int previous = spec != null ? d.buffs().getOrDefault(ProgressAction.ATTRIBUTE + spec.attribute, 0)
                : id.startsWith(ProgressAction.ATTRIBUTE) ? d.buffs().getOrDefault(id, 0)
                : d.skillLevels().getOrDefault(id, 0);
        if (previous != step.previous() || TacticalSupplySystem.isSupply(id) && (owns(id)
                || id.equals("scout_totem") && owns("true_sight_charm")
                || id.equals("true_sight_charm") && owns("scout_totem"))) {
            finish(t("changed"));
            return;
        }
        FirstGroupScreen.send(d, id);
        awaiting = HubOrder.pendingSequence();
        if (awaiting == 0) finish(t("stopped"));
    }

    void receipt(long sequence, boolean ok, long charge, Component reason) {
        if (sequence != awaiting || !running) return;
        awaiting = 0;
        if (!ok) { finish(reason == null ? t("stopped") : reason); return; }
        paid += charge;
        applied++;
    }

    private void finish(Component status) {
        running = false;
        result = status;
        rebuildWidgets();
    }

    @Override public void removed() {
        if (running && minecraft.player != null)
            minecraft.player.sendSystemMessage(t("interrupted", applied, paid));
        running = false;
        super.removed();
    }

    @Override public void onClose() {
        minecraft.gui.setScreen(parent.isQuick() && !MatchScene.preparing() ? new FirstGroupScreen(false) : parent);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        return twice || super.mouseClicked(event, false);
    }

    @Override protected void buildPanel() {
        w = Math.min(424, width - 12);
        h = Math.min(238, height - 8);
        x = (width - w) / 2;
        y = (height - h) / 2;
        int foot = y + h - 29, half = (w - 24) / 2;
        place("plans", ui.dropdown(x + 10, y + 27, w - 20, 20, choices.stream().map(BuildPanel::label).toList(),
                Math.max(0, choices.indexOf(selected)), this::select)).active = !running;
        place("back", ui.button(x + 8, foot, half, 20, Component.translatable("gui.back"), Kind.SECONDARY, this::onClose));
        boolean retry = result != null;
        place("apply", ui.button(x + 16 + half, foot, half, 20, t(retry ? "review" : "apply"), Kind.PRIMARY,
                () -> { if (retry) select(choices.indexOf(selected)); else start(); })).active = !running;
        primary("plans");
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        var d = ClientDataHolder.currentPlayerSnapshot(minecraft);
        if (!valid(d)) return;
        g.fill(0, 0, width, height, 0xb6051122);
        panel(g, x, y, w, h);
        int left = x + 10, span = w - 20;
        text(g, title, left, y + 10, span / 2, GOLD);
        text(g, t("balance", d.skillPoints(), d.gold()), x + w / 2, y + 10, span / 2, JADE);
        String order = selected.route().stream().skip(1).map(id -> String.valueOf(
                "QWER".charAt(FirstGroupSkills.byId(id).slot()))).collect(Collectors.joining());
        var branches = selected.route().stream().distinct().filter(id -> FirstGroupSkills.opposite(
                FirstGroupSkills.byId(id).index()) >= 0).map(id -> HubOrder.name(id).getString()).collect(Collectors.joining(" · "));
        text(g, Component.literal(branches), left, y + 55, span, TEXT);
        if (h >= 194) text(g, t("route", order), left, y + 70, span, MUTED);
        Component spec = selected.specialty().isEmpty() ? t("manual") : HubOrder.name(selected.specialty());
        text(g, t("shop", HubOrder.name(selected.supply()), HubOrder.name(ProgressAction.ATTRIBUTE + selected.primary()),
                spec, HubOrder.name(ProgressAction.ATTRIBUTE + selected.secondary())), left, y + (h < 194 ? 69 : 86), span, TEXT);
        text(g, t("quote", quote.actions().size(), quote.cost()), left, y + (h < 194 ? 84 : 103), span, GOLD);
        var notes = Component.empty();
        if (quote.locked()) notes.append(t("locked"));
        if (quote.away()) notes.append(t("away"));
        if (quote.shortGold()) notes.append(t("limit"));
        if (h >= 210) text(g, notes, left, y + 118, span, MUTED);
        int top = y + h - 76;
        g.fill(left, top, left + span, top + 1, RULE);
        if (result != null || running) {
            text(g, t("paid", applied, paid), left, top + 7, span, JADE);
            var status = result != null ? result : applied < quote.actions().size()
                    ? t("pending", HubOrder.name(quote.actions().get(applied).id())) : t("done");
            text(g, status, left, top + 23, span, GOLD);
        } else wrapped(g, t("help"), left, top + 6, span, 33, MUTED);
        super.extractRenderState(g, mx, my, dt);
    }
}
