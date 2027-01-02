package com.myriad.client.gui.choice;

import static com.myriad.client.hud.CombatHudOverlay.skillCap;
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
import net.minecraft.client.Minecraft;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.ProgressAction;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Read-only match preview. Selecting a plan never submits a purchase. */
final class BuildPanel extends PanelScreen {
    private static BattlePlan selected;
    private final FirstGroupScreen parent;
    private final List<BattlePlan> choices;
    private final Object connection;
    private final String role;
    private int x, y, w, h;
    private BuildSteps quote;
    private PlayerDataPayload previous;

    static Component t(String key, Object... args) {
        return Component.translatable("myriad.apply." + key, args);
    }

    static void clear() {
        selected = null;
    }

    static boolean available(PlayerDataPayload d) {
        if (d == null || !d.modEnabled() || DuelClient.active() || MatchScene.cinematic()
                || !FirstGroupSkills.active(d.characterId())) return false;
        if (d.training()) return TacticalBeltClient.isInTrainingGround(Minecraft.getInstance());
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

    BuildPanel(FirstGroupScreen parent, PlayerDataPayload d) {
        super(t("title"), PanelAudio.Scene.ARCHIVE);
        this.parent = parent;
        connection = minecraft.getConnection();
        role = d.characterId();
        choices = HeroJournal.get().battlePlans(role);
        int slot = current(role).slot();
        selected = choices.stream().filter(p -> p.slot() == slot).findFirst().orElseGet(choices::getFirst);
        quote = preview(d);
    }

    static BuildSteps preview(PlayerDataPayload d) {
        return BuildSteps.quote(current(d.characterId()), d.level(), d.skillPoints(), d.gold(), d.skillLevels(), d.buffs(),
                UiFeedback.shopAccess(), d.training() && d.noGoldCost(), FirstGroupScreen.movementSpeedPerPoint(d));
    }

    private boolean valid(PlayerDataPayload d) {
        return minecraft.getConnection() == connection && selected != null && available(d)
                && role.equals(d.characterId()) && role.equals(selected.role());
    }

    private void select(int index) {
        var d = ClientDataHolder.currentPlayerSnapshot(minecraft);
        if (!valid(d)) return;
        selected = choices.get(index);
        quote = preview(d);
        rebuildWidgets();
    }

    @Override public void tick() {
        var data = ClientDataHolder.currentPlayerSnapshot(minecraft);
        if (!valid(data)) minecraft.gui.setScreen(null);
        else if (previous != data) { quote = preview(data); previous = data; }
    }

    @Override public void onClose() {
        minecraft.gui.setScreen(parent.isQuick() && !MatchScene.preparing() ? FirstGroupScreen.full() : parent);
    }

    @Override protected void buildPanel() {
        w = Math.min(424, width - 12);
        h = Math.min(238, height - 8);
        x = (width - w) / 2;
        y = (height - h) / 2;
        int foot = y + h - 29;
        place("plans", ui.dropdown(x + 10, y + 27, w - 20, 20, choices.stream().map(BuildPanel::label).toList(),
                Math.max(0, choices.indexOf(selected)), this::select));
        place("back", ui.button(x + 8, foot, w - 16, 20, Component.translatable("gui.back"), Kind.PRIMARY, this::onClose));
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
        String order = selected.route().stream().skip(1).map(id -> skillCap(FirstGroupSkills.byId(id).slot()))
                .collect(Collectors.joining(" "));
        var branches = selected.route().stream().distinct().filter(id -> FirstGroupSkills.opposite(
                FirstGroupSkills.byId(id).index()) >= 0).map(id -> HubOrder.name(id).getString()).collect(Collectors.joining(" · "));
        text(g, Component.literal(branches), left, y + 55, span, TEXT);
        if (h >= 194) text(g, t("route", order), left, y + 70, span, MUTED);
        Component spec = selected.specialty().isEmpty() ? t("manual") : HubOrder.name(selected.specialty());
        var shop = t("shop", HubOrder.name(ProgressAction.ATTRIBUTE + selected.primary()),
                spec, HubOrder.name(ProgressAction.ATTRIBUTE + selected.secondary()));
        if (selected.advanced() != null) {
            String next = quote.actions().stream().filter(step -> step.id().startsWith(ProgressAction.ATTRIBUTE))
                    .limit(5).map(step -> HubOrder.name(step.id()).getString()).collect(Collectors.joining(" → "));
            if (!next.isBlank()) shop = Component.literal(next);
        }
        text(g, shop, left, y + (h < 194 ? 69 : 86), span, TEXT);
        text(g, Component.translatable("myriad.ui.quote", quote.actions().size(), quote.cost(),
                quote.pointsLeft(d.skillPoints(), d.buffs().containsKey("g1_legacy_skill_budget"))), left, y + (h < 194 ? 84 : 103), span, GOLD);
        var notes = Component.empty();
        if (d.training() && d.noGoldCost()) notes.append(t("skills_only"));
        if (quote.locked()) notes.append(t("locked"));
        if (quote.away()) notes.append(t("away"));
        if (quote.shortGold()) notes.append(t("limit"));
        if (quote.obstacle() != null) notes = quote.obstacle().copy();
        if (h >= 210) text(g, notes, left, y + 118, span, MUTED);
        int top = y + h - 76;
        g.fill(left, top, left + span, top + 1, RULE);
        String help = d.training() && d.noGoldCost() ? "help_skills" : "help";
        wrapped(g, h < 210 && !notes.getString().isBlank() ? notes : t(help, HubOrder.name(selected.supply())), left, top + 6, span, 33, MUTED);
        super.extractRenderState(g, mx, my, dt);
    }
}
