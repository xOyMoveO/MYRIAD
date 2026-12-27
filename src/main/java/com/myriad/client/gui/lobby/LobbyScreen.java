package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.PartyStatePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import static com.myriad.client.gui.lobby.HeroArchiveScreen.label;

/** Panel and world entrances share QueueLobby snapshots and the same action tokens. */
public final class LobbyScreen extends Screen {
    private final boolean afterRemake;
    private final HeroJournal journal = HeroJournal.get();
    private final HeroStage stage = new HeroStage();
    private final List<Button> context = new ArrayList<>();
    private int x, y, w, h, mapH, row, nav;
    private boolean training, queued, watching, spectate, realm, model, offerKeys;
    private String offer;
    private PartyStatePayload party;
    private Button main, train, ai, propose, group;
    private Component keyConflict;

    public LobbyScreen() { this(false); }
    public LobbyScreen(boolean afterRemake) {
        super(lobby(afterRemake ? "remake.result" : "title"));
        this.afterRemake = afterRemake;
        model = journal.showcase() != CharacterType.TIANXING;
    }
    private static Component lobby(String key, Object... args) {
        return Component.translatable("lobby.myriad." + key, args);
    }
    @Override public boolean isPauseScreen() { return false; }
    private Button action(int x, int y, int w, int h, Component name, boolean main, Runnable click) {
        return addRenderableWidget(new AstralButton(x, y, w, h, name, main, click));
    }
    private void switchHero(int direction) {
        var list = List.of(CharacterType.playableValues());
        journal.showcase(list.get(Math.floorMod(list.indexOf(journal.showcase()) + direction, list.size())));
        model = true;
        LobbyClient.send("showcase", journal.showcase().getId());
        rebuildWidgets();
    }
    private void training() {
        if (training) minecraft.setScreenAndShow(new TrainScreen(this));
        else SkillKeyGuide.before(this, () -> LobbyClient.send("train", ""));
    }

    @Override protected void init() {
        var s = LobbyClient.snapshot();
        keyConflict = LobbyClient.conflict();
        queued = s != null && s.position() > 0;
        training = s != null && s.training();
        realm = s != null && s.realmManaged();
        watching = s != null && "watching".equals(s.reason());
        spectate = canSpectate(s);
        offer = s == null ? "" : s.remakeOfferId();
        party = LobbyClient.party();

        int gap = Math.clamp(width / 60, 5, 18);
        nav = Math.clamp(height / 16, 18, 26);
        w = Math.clamp(width * 23 / 100, 106, 280);
        x = width - w - gap;
        h = Math.min(height - nav - 22, Math.max(182, height * 71 / 100));
        y = Math.max(nav + 11, (height - h) / 2 + 7);
        int top = 5;
        int start = width >= 540 ? 83 : 28;
        int each = Math.min(88, (width - start - 7) / 5);
        action(start, top, each - 2, nav, lobby("guide"), false, () -> minecraft.setScreenAndShow(new HeroArchiveScreen(this)));
        train = action(start + each, top, each - 2, nav, lobby(training ? "training_controls" : "train"), false, this::training);
        action(start + each * 2, top, each - 2, nav, label("history"), false, MatchResultsStore::history);
        action(width - 2 * each - 5, top, each - 2, nav, label("settings"), false,
                () -> minecraft.setScreenAndShow(new ClientOptionsScreen(this)));
        action(width - each - 5, top, each - 2, nav, label("close"), false, this::onClose);

        int n = Math.max(3, s == null ? 3 : s.capacity() / 2);
        int room = h - 60 - nav;
        row = Math.clamp((room - 27) / n, 13, 34);
        mapH = Math.clamp(room - row * n, 24, Math.max(30, w * 9 / 16));
        int bw = w - 14;
        action(x + 7, y + 7, bw, mapH, label("modes"), false, () -> minecraft.setScreenAndShow(new Modes(this)));
        group = action(x + 7, y + mapH + 10, bw, 18, label(party.invitation() == 0 ? "party" : "pendingInvite"),
                party.invitation() != 0, () -> minecraft.setScreenAndShow(new PartyScreen(this)));
        main = action(x + 7, y + h - nav - 10, bw, nav, lobby(queued ? "leave" : afterRemake ? "results.requeue" : "join"),
                !queued, () -> {
                    if (queued) { LobbyClient.send("leave", ""); return; }
                    var members = party.members();
                    SkillKeyGuide.before(this, () -> {
                        var current = LobbyClient.snapshot();
                        // A leader or ready-state change needs a new explicit join, never an automatic solo fallback.
                        if (current != null && current.position() == 0 && !current.participant()
                                && members.equals(LobbyClient.party().members())) LobbyClient.send("join", "");
                    });
                });
        propose = action(x + 7, y + h - nav - 31, bw, 18, lobby("propose"), false, () -> LobbyClient.send("propose", ""));

        context.clear();
        addContext("tutorial", () -> minecraft.setScreenAndShow(new TutorialScreen(this, false)));
        ai = addContext("ai_fill", () -> minecraft.setScreenAndShow(new AiLobbyScreen(this)));
        if (spectate) addContext(watching ? "stop_spectating" : "spectate", () -> {
            LobbyClient.send(watching ? "stop_spectating" : "spectate", "");
            onClose();
        });
        if (realm) addContext("exit_realm", () -> LobbyClient.send("exit_realm", ""));
        if (!offer.isEmpty()) addContext("remake.action", () -> LobbyClient.send("remake", offer));
        offerKeys = SkillKeyGuide.offer();
        if (offerKeys) {
            context.add(action(8, nav + 15 + context.size() * 21, Math.min(126, x / 2), 18,
                    SkillKeyGuide.entry(), true, () -> SkillKeyGuide.open(this, null)));
        }

        int control = Math.min(90, (x - 74) / 3);
        int cy = height - nav - 8;
        action(8, cy, 22, nav, Component.literal("‹"), false, () -> switchHero(-1));
        action(32, cy, control, nav, Component.translatable(journal.showcase().nameKey()), false, () -> {
            model = !model;
            if (!model && journal.showcase() != CharacterType.TIANXING) model = true;
            stage.play(false);
            LobbyClient.send("showcase", journal.showcase().getId());
            rebuildWidgets();
        }).setTooltip(Tooltip.create(label("toggleModel")));
        action(34 + control, cy, 22, nav, Component.literal("›"), false, () -> switchHero(1));
        action(58 + control, cy, control, nav, label("sky" + journal.sky), false, () -> {
            journal.sky = (journal.sky + 1) % 5;
            journal.save();
            rebuildWidgets();
        });
        action(60 + control * 2, cy, control, nav, lobby("motion", Component.translatable(
                LobbyClient.reducedMotion() ? "options.off" : "options.on")), false, () -> {
            com.myriad.client.hud.HudLayoutConfig.toggleMenuAnimations();
            rebuildWidgets();
        });
        if (x > 120 + control * 3) action(62 + control * 3, cy, 52, nav, label("poseShort"), false,
                () -> { model = true; stage.play(true); });
        update();
    }
    private Button addContext(String key, Runnable action) {
        var b = action(8, nav + 15 + context.size() * 21, Math.min(98, x * 37 / 100), 18, lobby(key), false, action);
        context.add(b);
        return b;
    }
    private static boolean canSpectate(LobbyNetworking.Snapshot s) {
        var match = LobbyClient.aiSnapshot();
        return s != null && !s.participant() && !s.training() && !"disabled".equals(s.reason())
                && ("watching".equals(s.reason()) || match != null && "PLAYING".equals(match.activeMatchPhase()));
    }

    public void update() {
        if (main == null) return;
        var s = LobbyClient.snapshot();
        if (offerKeys != SkillKeyGuide.offer() || ((s != null && s.position() > 0) != queued) || ((s != null && s.training()) != training)
                || ((s != null && s.realmManaged()) != realm)
                || spectate != canSpectate(s) || watching != (s != null && "watching".equals(s.reason()))
                || !offer.equals(s == null ? "" : s.remakeOfferId())
                || !party.members().equals(LobbyClient.party().members()) || party.invitation() != LobbyClient.party().invitation()) {
            if (s != null && s.training() && !training) minecraft.setScreenAndShow(new TrainScreen(this));
            else rebuildWidgets();
            return;
        }
        var aiSnap = LobbyClient.aiSnapshot();
        boolean enabled = s != null && !s.participant() && !"disabled".equals(s.reason());
        ai.setMessage(lobby(aiSnap != null && aiSnap.inviteActive() ? "ai_invite_open"
                : aiSnap != null && aiSnap.soloMode() ? "ai_solo" : "ai_fill"));
        ai.active = enabled && party.members().isEmpty();
        if (!party.members().isEmpty()) ai.setTooltip(Tooltip.create(label("aiSolo")));
        train.active = enabled && !watching;
        group.active = enabled;
        boolean allReady = party.members().stream().allMatch(m -> m.leader() ? minecraft.player != null
                && minecraft.player.getUUID().equals(m.id()) : m.ready());
        main.active = queued || enabled && allReady && party.members().size() <= s.capacity() / 2;
        if (!main.active && !party.members().isEmpty()) main.setTooltip(Tooltip.create(label("notReady")));
        propose.visible = propose.active = queued && s.canPropose();
    }
    @Override public void tick() { update(); }
    @Override public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (model && e.x() > x / 3.0 && e.x() < x && e.y() > nav + 14 && e.y() < height - nav - 14) {
            stage.yaw += dx * 2;
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        int artWidth = Math.min(width, x * 4 / 3);
        if (model) Astral.scene(g, "starfield", width, height);
        else {
            g.fill(0, 0, width, height, Astral.INK);
            Astral.scene(g, "lobby", artWidth, height);
        }
        int sky = journal.sky == 0 ? (int) ((System.currentTimeMillis() / 180000L) % 4) + 1 : journal.sky;
        int tint = switch (sky) { case 1 -> 0x4683B1CE; case 3 -> 0x44B85638; case 4 -> 0x88141E57; default -> 0; };
        g.fill(0, 0, width, height, tint);
        if (Astral.motion() && sky != 2) {
            long now = MenuMotion.nowMs();
            for (int i = 0; i < 28; i++) {
                int px = (int) ((i * 137L + now / (sky == 4 ? 42 : 94)) % width);
                int py = (int) ((i * 73L + now / (sky == 3 ? 38 : 135)) % height);
                g.fill(px, py, px + (sky == 4 ? 4 : 2), py + 1, sky == 3 ? 0xBBFFD9E3 : 0xBBE7F6FE);
            }
        }
        if (model) stage.draw(g, journal.showcase(), x / 4, nav + 10, x * 3 / 4, height - nav * 2 - 23);
        g.fillGradient(0, 0, width, nav + 22, 0xF8071327, 0x00071327);
        g.fillGradient(0, height - nav - 36, width, height, 0x00071327, 0xF8071327);
        Astral.icon(g, "gem", 4, 5, nav);
        if (width >= 540) Astral.label(g, Astral.heading(title), 54, nav / 2 + 5, 50, 1.24f, Astral.GOLD);
        Astral.panel(g, x, y, w, h);
        var state = LobbyClient.snapshot();
        int ty = y + mapH + 31;
        var members = LobbyClient.party().members();
        if (members.isEmpty() && minecraft.player != null) members = List.of(new PartyStatePayload.Member(
                minecraft.player.getUUID(), minecraft.player.getGameProfile().name(), journal.showcase().getId(), false, false));
        for (var player : members) {
            int size = row - 3;
            CharacterPortrait.draw(g, CharacterType.byId(player.showcase()), x + 8, ty, size, 1);
            var status = label(player.leader() ? "leader" : members.size() == 1 ? "solo" : player.ready() ? "prepared" : "pending");
            int textX = x + size + (w - size) / 2;
            if (size >= 20) {
                Astral.label(g, Component.literal(player.name()), textX, ty + size / 4, w - size - 17, 1f, Astral.WHITE);
                Astral.label(g, Astral.body(status), textX, ty + size * 3 / 4, w - size - 17, 1f,
                        player.leader() ? Astral.GOLD : player.ready() ? Astral.JADE : Astral.MUTED);
            } else Astral.label(g, label("member", player.name(), status), textX,
                    ty + size / 2, w - size - 20, 1f, Astral.WHITE);
            ty += row;
        }
        var lines = new ArrayList<Component>();
        if (state == null) lines.add(lobby("sync"));
        else {
            if (queued) lines.add(lobby("position", state.position(), state.waitedSeconds() / 60,
                    String.format(java.util.Locale.ROOT, "%02d", state.waitedSeconds() % 60)));
            if (!state.reason().isBlank()) lines.add(lobby("reason." + state.reason()));
            if (LobbyClient.party().waitingForFit()) lines.add(label("fit"));
            if (!queued && !party.members().isEmpty() && !main.active) lines.add(label("notReady"));
            if (LobbyClient.party().confirmed()) lines.add(label("accepted", LobbyClient.party().accepted(), state.capacity()));
            var notice = LobbyClient.remakeNotice(state);
            if (notice != null) lines.add(notice);
        }
        if (keyConflict != null) lines.add(keyConflict);
        int py = height - nav - 15 - lines.size() * 13;
        for (var line : lines) {
            g.fill(8, py, x - 5, py + 13, 0xDC081528);
            Astral.label(g, line, x / 2, py + 6, x - 22, 1f, Astral.WHITE);
            py += 13;
        }
        super.extractRenderState(g, mx, my, partial);
        String mode = state == null ? "" : queued ? state.queuedArena() : state.arena();
        map(g, mode, x + 8, y + 8, w - 16, mapH - 2);
        if (state != null && !propose.visible)
            Astral.label(g, lobby("count", state.count(), state.capacity()), x + w / 2, y + h - nav - 21, w - 20, 1f, Astral.MUTED);
    }

    private static void map(GuiGraphicsExtractor g, String mode, int x, int y, int w, int h) {
        if (mode.isEmpty()) return;
        if ("3v3".equals(mode)) Astral.image(g, "lane", x, y, w, h);
        else if ("5v5".equals(mode)) g.blit(Identifier.fromNamespaceAndPath("myriad", "textures/gui/lobby/map_5v5.png"),
                x, y, x + w, y + h, 0, 1, 0, 1);
        else Astral.image(g, "starfield", x, y, w, h);
        g.fillGradient(x, y, x + w, y + h, 0x10061125, 0xFA061125);
        var text = mode.equals("training") ? lobby("train")
                : Component.literal(mode + "  ·  ").append(label(mode));
        Astral.label(g, text, x + w / 2, y + h - 10, w - 6, 1.05f, Astral.WHITE);
    }

    private static final class Modes extends Screen {
        private final LobbyScreen parent;
        Modes(LobbyScreen parent) { super(label("modes")); this.parent = parent; }
        @Override public boolean isPauseScreen() { return false; }
        @Override public void onClose() { minecraft.setScreenAndShow(parent); }
        @Override protected void init() {
            var s = LobbyClient.snapshot();
            int w = (width - 32) / 3, h = Math.min(w * 9 / 16 + 28, height - 66);
            int i = 0;
            for (String mode : List.of("3v3", "5v5", "training")) {
                boolean train = mode.equals("training");
                boolean active = s != null && !s.participant() && !"disabled".equals(s.reason())
                        && (train ? !"watching".equals(s.reason()) : mode.equals(s.arena()));
                var message = train ? lobby("train") : Component.translatable("arena.myriad." + mode);
                int x = 8 + i++ * (w + 8), y = (height - h) / 2;
                var button = addRenderableWidget(new HallButton(x, y, w, h, message, active, () -> {
                    onClose();
                    if (train) parent.training();
                }) {
                    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
                        Astral.panel(g, x, y, w, h);
                        int pad = isHoveredOrFocused() ? 3 : 6;
                        map(g, mode, x + pad, y + pad, w - pad * 2, h - 23);
                        Astral.label(g, label(active ? train ? "separate" : "host" : "inactive"),
                                x + w / 2, y + h - 10, w - 8, 1, active ? Astral.JADE : Astral.MUTED);
                    }
                });
                button.active = active;
                button.setTooltip(Tooltip.create(active ? message : label("inactive")));
            }
            addRenderableWidget(new AstralButton(width / 2 - 42, height - 26, 84, 19, label("back"), false, this::onClose));
        }
        @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
            Astral.scene(g, "starfield", width, height);
            g.centeredText(font, title, width / 2, 11, Astral.GOLD);
            super.extractRenderState(g, mx, my, partial);
        }
    }
}
