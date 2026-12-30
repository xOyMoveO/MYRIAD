package com.myriad.client.gui.choice;

import com.myriad.character.AttributeSpecializations;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.lobby.HeroJournal.BattlePlan;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.ProgressAction;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import static com.myriad.client.gui.choice.BuildPanel.t;

/** Used by the visible hub and the in-game shortcut. One confirmed step advances the quote by exactly one row. */
final class BuildApplication {
    private BattlePlan plan;
    private BuildSteps quote;
    private int applied;
    private boolean training, free;
    private long awaiting, paid, visibleUntil;
    private Component result;

    boolean running() { return quote != null; }
    boolean visible() { return running() || result != null && Util.getMillis() < visibleUntil; }

    void start(PlayerDataPayload shown) {
        if (running() || FirstGroupScreen.progressGate().pending() || !BuildPanel.available(shown)) return;
        plan = BuildPanel.current(shown.characterId());
        training = shown.training();
        free = training && shown.noGoldCost();
        quote = BuildPanel.preview(shown);
        applied = 0;
        awaiting = paid = 0;
        result = null;
        tick();
    }

    void tick() {
        if (!running()) return;
        var d = ClientDataHolder.currentPlayerSnapshot(Minecraft.getInstance());
        if (!BuildPanel.available(d) || d.training() != training || free != (training && d.noGoldCost())
                || !plan.role().equals(d.characterId()) || BuildPanel.current(plan.role()) != plan) {
            finish(t("changed"));
            return;
        }
        HubOrder.observe(d);
        if (!running() || awaiting != 0) return;
        if (applied == quote.actions().size()) { complete(); return; }
        var step = quote.actions().get(applied);
        var id = step.id();
        var error = FirstGroupScreen.error(id);
        if (error != null) { finish(Component.translatable(error)); return; }
        var spec = AttributeSpecializations.fromAction(id);
        int rank = spec != null ? d.buffs().getOrDefault(ProgressAction.ATTRIBUTE + spec.attribute, 0)
                : id.startsWith(ProgressAction.ATTRIBUTE) ? d.buffs().getOrDefault(id, 0)
                : d.skillLevels().getOrDefault(id, 0);
        if (rank != step.previous()) { finish(t("changed")); return; }
        FirstGroupScreen.send(d, id);
        awaiting = HubOrder.pendingSequence();
        if (awaiting == 0) finish(t("stopped"));
    }

    void receipt(long sequence, boolean ok, long charge, Component reason) {
        if (!running() || awaiting == 0 || awaiting != sequence) return;
        awaiting = 0;
        if (!ok) { finish(reason == null ? t("stopped") : reason); return; }
        paid += charge;
        if (++applied == quote.actions().size()) complete();
    }

    private void complete() {
        if (quote.obstacle() != null) { finish(quote.obstacle()); return; }
        finish(t(free ? "skills_only" : quote.locked() ? "locked" : quote.away() ? "away" : applied == 0
                ? quote.shortGold() ? "limit" : "nothing" : "done"));
    }

    private void finish(Component message) {
        quote = null;
        result = message;
        visibleUntil = Util.getMillis() + 4500;
    }

    Component amount() { return t("paid", applied, paid); }

    Component status() {
        return running() ? t("pending", HubOrder.name(quote.actions().get(applied).id())) : result;
    }

    void dismiss() { if (!running()) result = null; }

    void leave() {
        var player = Minecraft.getInstance().player;
        if (running() && player != null) player.sendSystemMessage(t("interrupted", applied, paid));
        quote = null;
        awaiting = 0;
        result = null;
    }
}
