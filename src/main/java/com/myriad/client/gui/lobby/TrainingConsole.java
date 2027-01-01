package com.myriad.client.gui.lobby;

import static com.myriad.client.gui.polish.PolishDraw.*;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.choice.CharacterSelectScreen;
import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Mark;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishButton.State;
import com.myriad.game.Faction;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public final class TrainingConsole extends PanelScreen {
    private final Screen parent;
    private final boolean quick;
    private final Object connection;
    private final LevelTarget level = new LevelTarget();
    private int tab, x, y, w, h, row, top, body, span, preset, behavior, ability, formation, motion, flags;
    private int hp = 1200, armor = 20, mr = 20, count = 1, gap = 2;
    private boolean friendly;
    private QueueStrip strip;
    private PolishButton applyLevel;
    private final PolishButton[] types = new PolishButton[3];
    private static final int[] HEALTH = {1200, 2500, 5000}, DEFENSE = {20, 60, 120};
    private Summary summary;
    private record Summary(String hero, int level, boolean hasXp, boolean pending, Faction faction, boolean mana,
                           boolean cooldown, boolean gold, boolean sparring) {}

    public TrainingConsole(Screen parent, boolean quick) {
        super(t("title"), PanelAudio.Scene.TRAINING);
        this.parent = parent;
        this.quick = quick;
        connection = minecraft.getConnection();
    }

    static Component t(String k, Object... args) { return Component.translatable("myriad.lab." + k, args); }
    static Component old(String k) { return Component.translatable("screen.myriad.train." + k); }

    public static boolean available() {
        var s = LobbyClient.snapshot();
        var mc = Minecraft.getInstance();
        return s != null && s.training() && !s.participant() && mc.level != null && mc.level.dimension().equals(TrainingGroundMap.KEY);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    private boolean valid() {
        return available() && minecraft.getConnection() == connection && minecraft.gui.screen() == this;
    }

    private void send(String action, boolean flag) {
        if (!valid()) return;
        Packets.sendToServer(new NetworkSetup.TrainActionPayload(action, flag));
        if (quick) onClose();
    }

    private void practice(String value) {
        if (valid()) LobbyClient.send("practice", value);
    }

    /** A draft belongs to the displayed hero and level. Only a snapshot can change the actual level. */
    static final class LevelTarget {
        private String hero = "";
        private int actual;
        private boolean hasXp;
        int target = 1;
        private long deadline;
        boolean timedOut;

        boolean sync() {
            var data = ClientDataHolder.get();
            int current = data == null ? 0 : data.level();
            boolean xp = data != null && data.xp() > 0;
            if (current != actual || !hero.equals(ClientDataHolder.characterId())) {
                hero = ClientDataHolder.characterId();
                actual = current;
                hasXp = xp;
                target = Math.clamp(actual, 1, 20);
                deadline = 0;
                timedOut = false;
                return true;
            }
            if (hasXp != xp) {
                hasXp = xp;
                if (target == actual) {
                    deadline = 0;
                    timedOut = false;
                    return true;
                }
            }
            if (pending() && MenuMotion.nowMs() >= deadline) {
                deadline = 0;
                timedOut = true;
                return true;
            }
            return false;
        }

        boolean pending() { return deadline != 0; }
        boolean lowering() { return target < actual; }
        boolean resetXp() { return target == actual && hasXp; }
        boolean enabled() { return !pending() && (target != actual || hasXp) && FirstGroupSkills.active(hero); }

        void select(int value) {
            if (pending()) return;
            target = Math.clamp(value, 1, 20);
            timedOut = false;
        }

        void apply(Screen owner) {
            if (Minecraft.getInstance().gui.screen() != owner || sync() || !enabled()) return;
            int requested = target;
            Runnable submit = () -> {
                if (sync() || !enabled() || requested != target) return;
                deadline = MenuMotion.nowMs() + 5000;
                timedOut = false;
                Packets.sendToServer(new NetworkSetup.TrainActionPayload("level:" + requested, true));
            };
            if (lowering()) review(owner, t("lowerTitle", actual, requested), t("lowerHint", requested), t("lower", requested), submit);
            else if (resetXp()) review(owner, t("resetXp"), t("xpHint"), t("resetXp"), submit);
            else submit.run();
        }
    }

    static void resetSkills(Screen parent, Runnable submit) {
        review(parent, old("reset_skills"), t("resetHint"), t("reset_skills"), submit);
    }

    static void clearDummies(Screen parent, Runnable submit) {
        var dialog = new Review(parent, old("clear_owned_dummies"), Component.translatable("screen.myriad.g1.wait_server"), t("clear"), submit);
        dialog.countRequest = ++sequence;
        Minecraft.getInstance().gui.setScreen(dialog);
        Packets.sendToServer(new com.myriad.network.LobbyNetworking.Action("dummy_count", "", sequence));
    }

    private static long sequence;
    public static void reply(long request, int count) {
        if (Minecraft.getInstance().gui.screen() instanceof Review dialog && dialog.countRequest == request && dialog.session()) {
            dialog.count = count;
            dialog.detail = Component.translatable("myriad.ui.count", count).append("\n").append(old("clear_owned_dummies_hint"));
            dialog.refresh();
        }
    }

    static void review(Screen parent, Component title, Component detail, Component action, Runnable submit) {
        var mc = Minecraft.getInstance();
        if (mc.gui.screen() == parent) mc.gui.setScreen(new Review(parent, title, detail, action, submit));
    }

    /** Separate input surface. Escape and the initial focus both leave the original draft intact. */
    private static final class Review extends PanelScreen {
        private final Screen parent;
        private Component detail, action;
        private long countRequest;
        private int count = -1;
        private void refresh() { rebuildWidgets(); }
        private final Runnable submit;
        private final Object connection = minecraft.getConnection(), world = minecraft.level;
        private final boolean personal = available();
        private final String hero = ClientDataHolder.characterId();
        private final int level = ClientDataHolder.get() == null ? 0 : ClientDataHolder.get().level();
        private final long opened = MenuMotion.nowMs();
        private int x, y, w, h;
        private PolishButton cancel;

        Review(Screen parent, Component title, Component detail, Component action, Runnable submit) {
            super(title, PanelAudio.Scene.TRAINING);
            this.parent = parent;
            this.detail = detail;
            this.action = action;
            this.submit = submit;
        }

        private boolean session() {
            var lobby = LobbyClient.snapshot();
            return minecraft.getConnection() == connection && minecraft.level == world && world != null
                    && lobby != null && !lobby.participant() && ClientDataHolder.modEnabled()
                    && (personal ? available() : parent instanceof TrainScreen && !lobby.training() && TrainScreen.canUseSandbox());
        }

        private boolean unchanged() {
            var data = ClientDataHolder.get();
            return hero.equals(ClientDataHolder.characterId()) && level == (data == null ? 0 : data.level());
        }

        @Override public void tick() {
            if (!session() || !unchanged()) onClose();
            else if (countRequest != 0 && count == -1 && MenuMotion.nowMs() - opened > 5000) {
                count = -2;
                detail = Component.translatable("myriad.ui.count_failed");
                rebuildWidgets();
            }
        }

        @Override public void onClose() {
            if (minecraft.gui.screen() == this) minecraft.gui.setScreen(session() ? parent : null);
        }

        private void accept() {
            if (minecraft.gui.screen() != this) return;
            boolean valid = session() && unchanged();
            onClose();
            if (valid && minecraft.gui.screen() == parent) submit.run();
        }

        @Override protected void setInitialFocus() { setInitialFocus(cancel); }

        @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            // A second click on the original action is not consent to the newly shown action.
            return doubleClick || super.mouseClicked(event, false);
        }

        @Override protected void buildPanel() {
            w = Math.min(348, width - 16);
            h = Math.min(height - 12, Math.max(104, 68 + font.split(detail, w - 24).size() * (font.lineHeight + 2)));
            x = (width - w) / 2;
            y = (height - h) / 2;
            int half = (w - 24) / 2;
            cancel = place("cancel", ui.button(x + 8, y + h - 30, half, 22, Component.translatable("gui.cancel"),
                    Kind.SECONDARY, this::onClose));
            var confirm = place("confirm", ui.button(x + w - 8 - half, y + h - 30, half, 22, action, Kind.DANGER, this::accept));
            confirm.active = countRequest == 0 || count > 0;
        }

        @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
            dialog(g, width, height, x, y, w, h, title, opened);
            wrapped(g, detail, x + 12, y + 29, w - 24, h - 63, TEXT);
            super.extractRenderState(g, mx, my, dt);
        }
    }

    private Summary status() {
        return new Summary(ClientDataHolder.characterId(), level.actual, level.hasXp, level.pending(), ClientDataHolder.faction(),
                ClientDataHolder.noMana(), ClientDataHolder.noCooldown(), ClientDataHolder.noGoldCost(),
                LobbyClient.snapshot() != null && LobbyClient.snapshot().sparring());
    }

    @Override public void tick() {
        if (!valid()) { minecraft.gui.setScreen(null); return; }
        if (strip != null) strip.refresh();
        if (level.sync() || !status().equals(summary)) rebuildWidgets();
    }

    private int cy(int n) { return y + top + n * row; }
    private int controlHeight() { return row - (row >= 23 ? 3 : 2); }

    private PolishButton button(String id, int n, Component name, Kind kind, Runnable press) {
        return place(id, ui.button(body, cy(n), span, controlHeight(), name, kind, press));
    }

    private void drop(String id, int n, int size, int selected, IntConsumer update) {
        place(id, ui.dropdown(body, cy(n), span, controlHeight(),
                IntStream.range(0, size).mapToObj(i -> t(id + i)).toList(), selected, update));
    }

    private void slider(String id, int n, int min, int max, int step, int current, IntConsumer update) {
        place(id, ui.slider(body, cy(n), span, controlHeight(), t(id), min, max, step, current,
                v -> t(id).copy().append(" " + v), v -> { update.accept(v); markType(); }).valueColumn(Math.min(96, span / 2)).inlineValue());
    }

    private void toggle(String id, int n, boolean value) {
        // Options are server-owned. A rejected request must not leave an optimistic toggle on.
        button(id, n, old(id), Kind.TOGGLE, () -> send(id, !value)).selected(value);
    }

    private void pair(int n, String a, String b, Runnable first, Runnable second) {
        int half = (span - 6) / 2;
        place(a, ui.button(body, cy(n), half, controlHeight(), t(a), Kind.PRIMARY, first));
        place(b, ui.button(body + span - half, cy(n), half, controlHeight(), t(b), Kind.DANGER, second));
    }

    @Override protected void buildPanel() {
        level.sync();
        summary = status();
        w = Math.min(quick ? 220 : 558, width - 16);
        h = Math.min(quick ? 159 : 346, height - 12);
        x = (width - w) / 2;
        y = (height - h) / 2;
        if (quick) {
            var actions = List.of("health", "mana", "refresh", "dummy");
            for (int i = 0; i < actions.size(); i++) {
                String k = actions.get(i);
                place(k, ui.button(x + 8, y + 25 + 25 * i, w - 16, 22, old(k), Kind.SECONDARY, () -> send(k, true)));
            }
            place("clear_owned_dummies", ui.button(x + 8, y + 128, w - 16, 22, old("clear_owned_dummies"), Kind.DANGER,
                    () -> clearDummies(this, () -> send("clear_owned_dummies", true))));
            primary("health");
            return;
        }

        int rail = Math.clamp(w / 4, 73, 126);
        body = x + rail + 11;
        span = w - rail - 20;
        top = h >= 300 ? 34 : 26;
        row = (h - top - 29) / 9;
        strip = place("queue", new QueueStrip(x + w - 9, y + 5, Math.min(160, w / 2), 18));
        for (int i = 0; i < 7; i++) {
            int index = i;
            place("tab" + i, ui.button(x + 8, cy(i), rail - 4, controlHeight(), t("tab" + i), Kind.TAB, () -> {
                tab = index;
                rebuildWidgets();
            }).selected(i == tab));
        }
        primary("tab" + tab);
        place("legacy", ui.button(x + 8, cy(7), rail - 4, controlHeight(), t("more"), Kind.SECONDARY,
                () -> minecraft.gui.setScreen(new TrainScreen(this))));
        place("close", ui.button(x + 8, cy(8), rail - 4, controlHeight(), Component.translatable("gui.back"),
                Kind.SECONDARY, this::onClose));

        switch (tab) {
            case 0 -> hero();
            case 1 -> {
                button("gold", 1, old("gold"), Kind.PRIMARY, () -> send("gold", true));
                toggle("nogold", 2, ClientDataHolder.noGoldCost());
                toggle("nomana", 3, ClientDataHolder.noMana());
                button("mana", 4, old("mana"), Kind.SECONDARY, () -> send("mana", true));
                button("health", 5, old("health"), Kind.SECONDARY, () -> send("health", true));
            }
            case 2 -> {
                button("hub", 1, t("hub"), Kind.PRIMARY,
                        () -> minecraft.gui.setScreen(new com.myriad.client.gui.choice.FirstGroupScreen(true)))
                        .active = FirstGroupSkills.active(ClientDataHolder.characterId());
                toggle("nocooldown", 2, ClientDataHolder.noCooldown());
            }
            case 3 -> dummies();
            case 4 -> {
                drop("behavior", 0, 7, behavior, i -> { behavior = i; rebuildWidgets(); });
                if (behavior == 6) {
                    place("ability", ui.dropdown(body, cy(1), span, controlHeight(), IntStream.of(2, 3, 4, 6)
                            .mapToObj(i -> Component.literal(HeroPlans.skill("tianxing", i))).toList(), ability, i -> ability = i));
                }
                pair(2, "start", "stop", () -> practice("bot," + behavior + "," + ability), () -> practice("stop"));
                toggle("sparring", 3, LobbyClient.snapshot() != null && LobbyClient.snapshot().sparring());
            }
            case 5 -> {
                button("trainingStats", 0, t("samples"), Kind.PRIMARY, () -> minecraft.gui.setScreen(new StudyScreen(this, true)));
                button("lessons", 1, StudyScreen.t("course"), Kind.SECONDARY,
                        () -> minecraft.gui.setScreen(new StudyScreen(this, false))).emblem(Mark.LESSON);
            }
            case 6 -> {
                drop("preset", 0, 7, preset, i -> { preset = i; rebuildWidgets(); });
                var apply = button("applyPreset", 4, t("apply"), preset == 6 ? Kind.DANGER : Kind.PRIMARY, () -> {
                    if (preset == 6) review(this, t("preset6"), t("hint6"), t("preset6"), () -> practice("preset,6"));
                    else practice("preset," + preset);
                });
                if (preset == 2 && !FirstGroupSkills.active(ClientDataHolder.characterId()))
                    apply.state(State.DISABLED, old("choose"));
            }
        }
        footer();
    }

    private void hero() {
        button("choose", 0, old("choose"), Kind.SECONDARY, () -> minecraft.gui.setScreen(new CharacterSelectScreen(this, false)))
                .emblem(Mark.ROSTER).setTooltip(Tooltip.create(Component.translatable("myriad.ui.swap")));
        button("archive", 1, Component.translatable("lobby.myriad.guide"), Kind.SECONDARY,
                () -> minecraft.gui.setScreen(new HeroArchiveScreen(this))).emblem(Mark.ARCHIVE);
        var slider = place("level", ui.slider(body, cy(2), span, controlHeight(), t("level"), 1, 20, 1, level.target,
                v -> t("target", v), v -> { level.select(v); updateLevel(); }));
        slider.active = FirstGroupSkills.active(ClientDataHolder.characterId()) && !level.pending();
        applyLevel = button("apply", 3, old("apply_level"), Kind.PRIMARY, () -> {
            if (!valid()) return;
            level.apply(this);
            if (valid()) { slider.active = !level.pending(); updateLevel(); }
        });
        updateLevel();

        int half = (span - 4) / 2;
        place("guardian", ui.button(body, cy(5), half, controlHeight(), t("guardian"), Kind.TAB,
                () -> send("faction_guardian", true)).selected(ClientDataHolder.faction() == Faction.GUARDIAN));
        place("destruction", ui.button(body + span - half, cy(5), half, controlHeight(), t("destruction"), Kind.TAB,
                () -> send("faction_destruction", true)).selected(ClientDataHolder.faction() == Faction.DESTRUCTION));
        String role = ClientDataHolder.characterId();
        var journal = HeroJournal.get();
        var plan = journal.plan(role, journal.active(role));
        if (plan != null && FirstGroupSkills.active(role)) {
            button("plan", 6, t("applyPlan", plan.name()), Kind.SECONDARY, () ->
                    review(this, t("reset_skills"), t("confirmPlan", plan.name()), t("apply"), () -> {
                        var indices = new StringBuilder();
                        for (String id : HeroPlans.route(role, plan)) indices.append(FirstGroupSkills.byId(id).index());
                        practice("plan," + role + "," + indices);
                    }));
        }
        button("presets", plan == null ? 6 : 7, t("presets"), Kind.SECONDARY, () -> { tab = 6; rebuildWidgets(); })
                .emblem(Mark.PRACTICE);
    }

    private void updateLevel() {
        boolean role = FirstGroupSkills.active(ClientDataHolder.characterId());
        var label = !role ? Component.translatable("myriad.ui.level") : level.pending() ? t("waiting", level.target)
                : !level.enabled() ? t("current", level.actual) : level.resetXp() ? t("resetXp")
                : t(level.lowering() ? "lower" : "raise", level.target);
        applyLevel.setMessage(label);
        applyLevel.material(level.lowering() || level.resetXp() ? ButtonSkin.Face.DANGER : ButtonSkin.Face.PRIMARY);
        applyLevel.state(level.pending() ? State.WAITING : level.enabled() ? State.READY : State.DISABLED, null);
    }

    private void markType() {
        for (int i = 0; i < types.length; i++)
            types[i].selected(hp == HEALTH[i] && armor == DEFENSE[i] && mr == DEFENSE[i]);
    }

    private List<Component> options(String label, String... choices) {
        return java.util.Arrays.stream(choices).<Component>map(k ->
                Component.translatable("myriad.ui." + label).append(" · ").append(t(k))).toList();
    }

    private void dummies() {
        int third = span / 3;
        for (int i = 0; i < types.length; i++) {
            int k = i;
            types[i] = place("type" + i, ui.button(body + third * i, cy(0), third - 2, controlHeight(), t("type" + i),
                    Kind.TAB, () -> {
                        hp = HEALTH[k];
                        armor = mr = DEFENSE[k];
                        rebuildWidgets();
                    }));
        }
        markType();
        slider("hp", 1, 100, 10000, 100, hp, v -> hp = v);
        slider("armor", 2, 0, 1000, 10, armor, v -> armor = v);
        slider("mr", 3, 0, 1000, 10, mr, v -> mr = v);
        slider("count", 4, 1, 10, 1, count, v -> count = v);
        slider("gap", 5, 1, 4, 1, gap, v -> gap = v);
        int half = span / 2;
        place("formation", ui.dropdown(body, cy(6), half - 2, controlHeight(),
                options("pattern", "line", "file", "wedge"), formation, i -> formation = i));
        place("motion", ui.dropdown(body + half, cy(6), half - 2, controlHeight(),
                options("motion", "still", "patrol", "orbit"), motion, i -> motion = i));
        place("flags", ui.dropdown(body, cy(7), half - 2, controlHeight(),
                options("reset", "cycle", "lock", "regen"), flags, i -> flags = i));
        place("friendly", ui.toggle(body + half, cy(7), half - 2, controlHeight(), t("friendly"), friendly, v -> friendly = v));
        place("clear", ui.button(body, cy(8), half - 3, controlHeight(), t("clear"), Kind.DANGER,
                () -> clearDummies(this, () -> send("clear_owned_dummies", true))));
        place("spawn", ui.button(body + half + 3, cy(8), span - half - 3, controlHeight(), t("spawn"), Kind.PRIMARY, () -> practice("dummy," + hp + "," + armor + "," + mr + "," + (friendly ? 1 : 0)
                + "," + count + "," + gap + "," + formation + "," + motion + "," + flags)));
    }

    private void footer() {
        int cell = (w - 16) / 4;
        for (int i = 0; i < 4; i++) {
            String k = List.of("restore", "refresh", "reset_skills", "exit").get(i);
            var button = place("fixed" + k, ui.button(x + 8 + cell * i, y + h - 27, cell - 2, 20, t(k),
                    i >= 2 ? Kind.DANGER : i == 0 ? Kind.PRIMARY : Kind.SECONDARY, () -> {
                        if (k.equals("exit")) { if (valid()) LobbyClient.send("return", ""); }
                        else if (k.equals("reset_skills")) resetSkills(this, () -> send(k, true));
                        else send(k, true);
                    }));
            if (k.equals("reset_skills")) {
                button.active = FirstGroupSkills.active(ClientDataHolder.characterId());
                button.setTooltip(Tooltip.create(button.active ? t("resetHint") : old("choose")));
            }
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        if (!quick) art.draw(g, width, height, PageArt.Theme.TRAINING);
        panel(g, x, y, w, h);
        var data = ClientDataHolder.get();
        var heading = title.copy();
        var hero = CharacterType.byId(ClientDataHolder.characterId());
        int room = quick || !strip.visible ? w - 20 : w - strip.getWidth() - 24;
        if (hero != null && font.width(heading) + font.width(Component.translatable(hero.nameKey())) + 56 < room)
            heading.append("   ").append(Component.translatable(hero.nameKey()));
        if (data != null) heading.append("   Lv." + data.level());
        text(g, heading, x + 10, y + 10, room, GOLD);
        if (!quick) {
            g.fill(x + 8, y + h - 30, x + w - 8, y + h - 29, RULE);
            switch (tab) {
                case 0 -> {
                    var hint = level.timedOut ? t("timeout") : level.lowering() ? t("warn") : t("levelHelp");
                    text(g, hint, body + 4, cy(4) + (row - 10) / 2, span - 8, level.lowering() || level.timedOut ? DANGER : MUTED);
                }
                case 1 -> {
                    if (data != null) text(g, t("wallet", data.gold(), (int) data.mana()), body + 4, cy(0) + (row - 10) / 2, span - 8, GOLD);
                    wrapped(g, t("scope"), body, cy(6) + 4, span, 2 * row, MUTED);
                }
                case 2 -> {
                    var skills = data == null || hero == null ? old("choose") : t("points", data.level(), data.skillPoints());
                    text(g, skills, body + 4, cy(0) + (row - 10) / 2, span - 8, GOLD);
                    wrapped(g, t("skillTools"), body, cy(4), span, 3 * row, JADE);
                    wrapped(g, t("scope"), body, cy(7), span, 2 * row, MUTED);
                }
                case 4 -> {
                    if (behavior != 6) text(g, t("abilityHelp"), body + 4, cy(1) + (row - 10) / 2, span - 8, MUTED);
                    wrapped(g, t("partnerHint"), body, cy(5), span, 4 * row, JADE);
                }
                case 5 -> wrapped(g, t("scope"), body, cy(3), span, 3 * row, MUTED);
                case 6 -> {
                    wrapped(g, t("hint" + preset), body, cy(1) + 4, span, 3 * row - 5, preset == 6 ? DANGER : JADE);
                    int ypos = cy(5) + (row - 10) / 2;
                    text(g, t("liveOptions"), body + 4, ypos, span - 8, GOLD);
                    option(g, 6, "nocooldown", ClientDataHolder.noCooldown());
                    option(g, 7, "nomana", ClientDataHolder.noMana());
                    option(g, 8, "nogold", ClientDataHolder.noGoldCost());
                }
            }
        }
        super.extractRenderState(g, mx, my, dt);
    }

    private void option(GuiGraphicsExtractor g, int n, String name, boolean enabled) {
        int line = cy(n) + (row - 10) / 2;
        var state = Component.translatable(enabled ? "options.on" : "options.off");
        text(g, old(name), body + 4, line, span - font.width(state) - 16, MUTED);
        text(g, state, body + span - font.width(state) - 4, line, span - 8, enabled ? JADE : TEXT);
    }
}
