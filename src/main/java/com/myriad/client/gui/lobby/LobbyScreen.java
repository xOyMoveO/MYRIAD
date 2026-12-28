package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PanelRequest;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.PartyStatePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import static com.myriad.client.gui.lobby.HeroArchiveScreen.label;

/** Panel and world entrances share QueueLobby snapshots and the same action tokens. */
public final class LobbyScreen extends PanelScreen {
    private static final Identifier LANE = Identifier.fromNamespaceAndPath("myriad", "textures/gui/astral/lane.png");
    private static final Identifier RIFT = Identifier.fromNamespaceAndPath("myriad", "textures/gui/lobby/map_5v5.png");
    private static final Identifier TRAINING = Identifier.fromNamespaceAndPath("myriad", "textures/gui/tutorial/page_training.png");
    private final long opened = MenuMotion.nowMs();
    private final int initialSky = rotatingSky();
    private final boolean afterRemake;
    private final HeroJournal journal = HeroJournal.get();
    private final HeroStage stage = new HeroStage();
    private final List<Button> context = new ArrayList<>();
    private int x, y, w, h, mapH, row, nav, seats;
    private boolean training, queued, watching, spectate, realm, model, offerKeys;
    private String offer;
    private PartyStatePayload party;
    private PolishButton main;
    private Button train, ai, propose, group;
    private final PanelRequest sync = new PanelRequest();
    private boolean retry;
    private Component keyConflict;

    public LobbyScreen() { this(false); }
    public LobbyScreen(boolean afterRemake) {
        super(lobby(afterRemake ? "remake.result" : "title"), PanelAudio.Scene.LOBBY);
        this.afterRemake = afterRemake;
        model = journal.showcase() != CharacterType.TIANXING;
    }
    private static Component lobby(String key, Object... args) {
        return Component.translatable("lobby.myriad." + key, args);
    }
    @Override public boolean isPauseScreen() { return false; }
    private PolishButton action(int x, int y, int w, int h, Component name, boolean main, Runnable click) {
        String id = name.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents key
                ? key.getKey() : name.getString();
        return place(id, ui.button(x, y, w, h, name,
                main ? PolishButton.Kind.PRIMARY : PolishButton.Kind.SECONDARY, click));
    }
    private void showHero(CharacterType hero) {
        journal.showcase(hero);
        model = true;
        LobbyClient.send("showcase", journal.showcase().getId());
        rebuildWidgets();
    }
    private void training() {
        if (training) minecraft.setScreenAndShow(new TrainScreen(this));
        else SkillKeyGuide.before(this, () -> LobbyClient.send("train", ""));
    }

    @Override protected void buildPanel() {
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

        seats = memberRows(s);
        int room = h - 60 - nav;
        row = Math.clamp((room - 24) / seats, 9, 34);
        mapH = Math.clamp(room - row * seats, 17, Math.max(30, w * 9 / 16));
        int bw = w - 14;
        action(x + 7, y + 7, bw, mapH, label("modes"), false, () -> minecraft.setScreenAndShow(new Modes(this)));
        group = action(x + 7, y + mapH + 10, bw, 18, label(party.invitation() == 0 ? "party" : "pendingInvite"),
                party.invitation() != 0, () -> minecraft.setScreenAndShow(new PartyScreen(this)));
        main = action(x + 7, y + h - nav - 10, bw, nav, lobby(queued ? "leave" : afterRemake ? "results.requeue" : "join"),
                !queued, () -> {
                    if (LobbyClient.snapshot() == null) {
                        if (retry) {
                            sync.clear();
                            retry = false;
                            LobbyClient.send("refresh", "");
                            update();
                        }
                        return;
                    }
                    if (queued) { LobbyClient.send("leave", ""); return; }
                    var members = party.members();
                    SkillKeyGuide.before(this, () -> {
                        var current = LobbyClient.snapshot();
                        // A leader or ready-state change needs a new explicit join, never an automatic solo fallback.
                        if (current != null && current.position() == 0 && !current.participant()
                                && members.equals(LobbyClient.party().members())) LobbyClient.send("join", "");
                    });
                });
        primary("lobby.myriad." + (queued ? "leave" : afterRemake ? "results.requeue" : "join"));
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
        var heroes = List.of(CharacterType.playableValues());
        place("hero", Dropdown.button(8, cy, control + 22, nav, Component.translatable(journal.showcase().nameKey()),
                heroes.size(), heroes.indexOf(journal.showcase()), i -> Component.translatable(heroes.get(i).nameKey()),
                i -> showHero(heroes.get(i))));
        action(32 + control, cy, 22, nav, Component.literal("3D"), false, () -> {
            model = !model;
            if (!model && journal.showcase() != CharacterType.TIANXING) model = true;
            stage.play(false);
            LobbyClient.send("showcase", journal.showcase().getId());
            rebuildWidgets();
        }).setTooltip(Tooltip.create(label("toggleModel")));
        place("sky", Dropdown.button(58 + control, cy, control, nav, label("sky" + journal.sky), 5,
                journal.sky, i -> label("sky" + i), i -> {
                    journal.sky = i;
                    journal.save();
                    rebuildWidgets();
                }));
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
    private static int memberRows(LobbyNetworking.Snapshot s) {
        // The host can switch mode while a larger party still exists.
        return Math.max(LobbyClient.party().members().size(), s == null ? 3 : Math.max(3, s.capacity() / 2));
    }

    private static boolean canSpectate(LobbyNetworking.Snapshot s) {
        var match = LobbyClient.aiSnapshot();
        return s != null && !s.participant() && !s.training() && !"disabled".equals(s.reason())
                && ("watching".equals(s.reason()) || match != null && "PLAYING".equals(match.activeMatchPhase()));
    }

    public void update() {
        if (main == null) return;
        var s = LobbyClient.snapshot();
        if (seats != memberRows(s) || offerKeys != SkillKeyGuide.offer() || ((s != null && s.position() > 0) != queued) || ((s != null && s.training()) != training)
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
        if (s == null) {
            long now = MenuMotion.nowMs();
            sync.begin(minecraft.getConnection(), "lobby", now, 5000);
            retry |= sync.needsRefresh(now);
            main.setMessage(lobby(retry ? "retry" : "sync"));
            main.state(retry ? PolishButton.State.FAILED : PolishButton.State.LOADING,
                    lobby(retry ? "retry" : "sync"));
        } else {
            if (sync.pending() || retry || main.state() != PolishButton.State.READY) {
                sync.clear();
                retry = false;
                main.setMessage(lobby(queued ? "leave" : afterRemake ? "results.requeue" : "join"));
                main.state(PolishButton.State.READY, null);
            }
            main.active = queued || enabled && allReady && party.members().size() <= s.capacity() / 2;
        }
        if (!main.active && !party.members().isEmpty()) main.setTooltip(Tooltip.create(label("notReady")));
        propose.visible = propose.active = queued && s.canPropose();
    }
    @Override public void tick() {
        update();
        if (!queued && minecraft.gui.screen() == this && !SkillKeyGuide.locked())
            com.myriad.client.input.TacticalMapKeys.offerOnce(this);
    }
    @Override public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (model && e.x() > x / 3.0 && e.x() < x && e.y() > nav + 14 && e.y() < height - nav - 14) {
            stage.yaw += dx * 2;
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        var hero = journal.showcase();
        boolean painted = art.drawHero(g, width, height, PageArt.Theme.LOBBY,
                model ? null : hero.getId());
        atmosphere(g);
        if (!painted) {
            if (PageArt.lightweight()) stage.drawStill(g, hero, x / 4, nav + 10, x * 3 / 4, height - nav * 2 - 23);
            else stage.draw(g, hero, x / 4, nav + 10, x * 3 / 4, height - nav * 2 - 23);
        }
        g.fillGradient(0, 0, width, nav + 22, 0xF8071327, 0x00071327);
        g.fillGradient(0, height - nav - 36, width, height, 0x00071327, 0xF8071327);
        Astral.icon(g, "gem", 4, 5, nav);
        if (width >= 540) Astral.label(g, Astral.heading(title), 54, nav / 2 + 5, 50, 1.24f, Astral.GOLD);
        PolishDraw.panel(g, x, y, w, h);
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
        if (state == null) lines.add(lobby(retry ? "sync_timeout" : "sync"));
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

    private static int rotatingSky() {
        return 1 + (int) (System.currentTimeMillis() / 180_000L % 4);
    }

    /** Panel-only lighting. Locked skies do not change the world clock or weather. */
    private void atmosphere(GuiGraphicsExtractor g) {
        boolean animate = Astral.enabled() && Astral.motion() && Option.UI_BACKGROUND.on();
        int sky = journal.sky != 0 ? journal.sky : animate ? rotatingSky() : initialSky;
        switch (sky) {
            case 1 -> {
                g.fillGradient(0, 0, width, height, 0x344E96C2, 0x51C8ECED);
                g.fillGradient(0, height / 3, width, height * 2 / 3, 0x00E0F1ED, 0x2EE0F1ED);
                g.fillGradient(0, height * 2 / 3, width, height, 0x2EE0F1ED, 0x00E0F1ED);
            }
            case 2 -> g.fillGradient(0, 0, width, height / 2, 0x1532A5CF, 0x00FFF6D0);
            case 3 -> g.fillGradient(0, 0, width, height, 0x5975327F, 0x42FF8D46);
            case 4 -> g.fillGradient(0, 0, width, height, 0xBB071139, 0x5C223B6C);
        }
        if (!animate || !Option.UI_PARTICLES.on()) return;
        long time = (MenuMotion.nowMs() - opened) * Option.UI_SPEED.value() / 100;
        int particles = Math.max(1, Option.UI_PARTICLES.value() * (8 + 4 * Option.UI_QUALITY.value()) / 100);
        int size = Math.clamp(height / 240, 1, 5);
        g.enableScissor(0, nav + 4, x - 2, height - nav);
        if (sky <= 2) {
            // Thin terraced banks drift along the horizon, leaving faces and controls clear.
            for (int i = 0; i < Math.min(6, particles); i++) {
                int span = x / (4 + i % 3);
                int px = (int) ((time / (62 + i * 7) + i * 199L) % (x + span)) - span;
                int py = height * (sky == 1 ? 60 + i * 4 : 32 + i * 5) / 100;
                int tint = sky == 1 ? 0x23E2FBFF : 0x18F5FAFF;
                g.fillGradient(px, py, px + span, py + size * 6, tint, 0x00DDF5FF);
                g.fillGradient(px + span / 5, py - size * 2, px + span * 3 / 4, py, 0x00DDF5FF, tint);
            }
        } else if (sky == 3) {
            for (int i = 0; i < particles; i++) {
                double phase = time * .0016 + i * 2.4;
                int px = (int) ((i * 131L + time / 32) % x + 12 * Math.sin(phase));
                int py = (int) ((i * 73L + time / (23 + i % 13)) % height);
                g.pose().pushMatrix().translate(px, py).rotate((float) phase);
                g.fill(-size, -size, size, size, 0xCDF3A2B2);
                g.fill(0, 0, size * 2, size, 0xE8FFDBD6);
                g.pose().popMatrix();
            }
        } else {
            // Tangents on concentric orbits, with a short trailing arc behind each head.
            for (int i = 0; i < particles; i++) {
                double angle = i * 2.4 + time * .00008;
                int r = height * (25 + i * 13 % 55) / 100;
                for (int k = 0; k < 4; k++) {
                    double a = angle - k * .023;
                    float px = x * .53f + (float) Math.cos(a) * r;
                    float py = height * .15f + (float) Math.sin(a) * r * .55f;
                    g.pose().pushMatrix().translate(px, py).scale(1f, .55f).rotate((float) a);
                    g.fill(0, -Math.max(1, r / 40), size, 1, ((170 - k * 41) << 24) | 0x9CCFFF);
                    g.pose().popMatrix();
                }
            }
        }
        if (!Option.FLASH_LIMIT.on()) skyEvent(g, time % 37_000, size);
        g.disableScissor();
    }

    /** One brief meteor and a separate distant rift per cycle. No callbacks or gameplay side effects. */
    private void skyEvent(GuiGraphicsExtractor g, long time, int size) {
        if (time >= 8_000 && time < 9_300) {
            float t = (time - 8_000) / 1300f;
            int alpha = Math.round(201 * (float) Math.sin(t * Math.PI));
            g.pose().pushMatrix().translate(x * (.93f - .32f * t), height * (.12f + .15f * t)).rotate(1.24f);
            g.fillGradient(-size, -height / 6, size, 0, 0x008CE3FF, (alpha << 24) | 0x8CE3FF);
            g.fill(-size, -size, size, size, (alpha << 24) | 0xFFFBDC);
            g.pose().popMatrix();
        } else if (time >= 22_000 && time < 24_400) {
            float light = (float) Math.sin((time - 22_000) * Math.PI / 2400);
            int length = Math.max(1, Math.round(height * .053f * light));
            int alpha = Math.round(155 * light);
            g.pose().pushMatrix().translate(x * .83f, height * .56f).rotate(.42f);
            for (int i = -3; i <= 3; i++) {
                int py = i * length / 3;
                int dx = i % 2 * size, spread = size * (4 - Math.abs(i));
                g.fill(dx - spread, py, dx + spread, py + length / 3 + 1, (alpha / 3 << 24) | 0x63BBFF);
                g.fill(dx - size, py, dx + size, py + length / 3 + 1, (alpha << 24) | 0xADF4F2);
            }
            g.pose().popMatrix();
        }
    }

    private static Component modeName(String mode) {
        return mode.equals("training") ? Component.translatable("training.myriad.map.ground")
                : Component.literal(mode + "  ·  ").append(label(mode));
    }

    private static void landscape(GuiGraphicsExtractor g, String mode, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        var image = switch (mode) { case "3v3" -> LANE; case "5v5" -> RIFT; default -> TRAINING; };
        float aspect = image == RIFT ? 3 : 16f / 9;
        float u = Math.min(1, w / (h * aspect)), v = Math.min(1, h * aspect / w);
        g.blit(image, x, y, x + w, y + h, (1 - u) / 2, (1 + u) / 2, (1 - v) / 2, (1 + v) / 2);
    }

    private static void map(GuiGraphicsExtractor g, String mode, int x, int y, int w, int h) {
        if (mode.isEmpty()) return;
        landscape(g, mode, x, y, w, h);
        g.fillGradient(x, y, x + w, y + h, 0x10061125, 0xFA061125);
        Astral.label(g, modeName(mode), x + w / 2, y + h - Math.min(10, h / 2), w - 6, 1.05f, Astral.WHITE);
    }

    /** All three previews are focusable. Only the separate action can enter training or return to the host queue. */
    private static final class Modes extends PanelScreen {
        private static final List<String> MODES = List.of("3v3", "5v5", "training");
        private final LobbyScreen parent;
        private final List<HallButton> cards = new ArrayList<>();
        private String selectedMode;
        private int gap, left, span, top, cardY, cardW, cardH, unit;
        private float scale;
        private PolishButton enter;

        Modes(LobbyScreen parent) {
            super(label("modes"), PanelAudio.Scene.LOBBY);
            this.parent = parent;
            var state = LobbyClient.snapshot();
            selectedMode = state == null || !MODES.contains(state.arena()) ? MODES.getFirst() : state.arena();
        }
        @Override public boolean isPauseScreen() { return false; }
        @Override public void onClose() { minecraft.setScreenAndShow(parent); }

        private static boolean allowed(LobbyNetworking.Snapshot s, String mode) {
            if (s == null || s.participant() || "disabled".equals(s.reason())) return false;
            if (mode.equals("training")) return !"watching".equals(s.reason());
            return mode.equals(s.arena()) && (s.position() == 0 || mode.equals(s.queuedArena()));
        }

        private Component status(LobbyNetworking.Snapshot s, String mode) {
            if (s == null) return lobby("sync");
            if (s.participant()) return lobby("reason.participant");
            if ("disabled".equals(s.reason())) return lobby("reason.disabled");
            if (mode.equals("training"))
                return "watching".equals(s.reason()) ? label("leaveSpectate") : label("separate");
            if (!mode.equals(s.arena())) return label("hostOnly", s.arena());
            if (!s.reason().isEmpty()) return lobby("reason." + s.reason());
            return label("host");
        }

        private void open() {
            var s = LobbyClient.snapshot();
            if (!allowed(s, selectedMode)) return;
            onClose();
            if (selectedMode.equals("training")) parent.training();
        }

        @Override protected void buildPanel() {
            scale = Math.clamp(Math.min(width / 640f, height / 360f), 1f, 2.4f);
            gap = Math.round(scale * 6);
            unit = Math.round(scale * 19);
            cardW = (Math.min(width, height * 2) - gap * 4) / 3;
            span = cardW * 3 + gap * 2;
            left = (width - span) / 2;
            top = gap * 2 + unit;
            cardH = Math.min(height * 28 / 100, cardW * 9 / 16 + unit);
            cardY = height - unit - 2 * gap - cardH;

            cards.clear();
            for (String mode : MODES) {
                int x = left + cards.size() * (cardW + gap);
                var card = new HallButton(x, cardY, cardW, cardH, label("previewMode", modeName(mode)),
                        false, () -> { selectedMode = mode; updateActions(); }) {
                    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
                        var state = LobbyClient.snapshot();
                        boolean canEnter = allowed(state, mode);
                        boolean current = mode.equals(selectedMode);
                        int pad = Math.max(2, gap / 2);
                        int rim = current ? Astral.JADE : canEnter ? Astral.GOLD : 0xFF60728B;
                        g.fill(x, cardY, x + cardW, cardY + cardH, current ? 0xF0114958 : Astral.INK);
                        g.outline(x, cardY, cardW, cardH, rim);
                        if (isHoveredOrFocused()) g.outline(x + 2, cardY + 2, cardW - 4, cardH - 4, Astral.GOLD);
                        landscape(g, mode, x + pad, cardY + pad, cardW - 2 * pad, cardH - unit - pad);
                        if (!canEnter) {
                            g.fill(x + pad, cardY + pad, x + cardW - pad, cardY + cardH - unit, 0x89041122);
                            Astral.icon(g, "lock", x + (cardW - unit) / 2, cardY + cardH / 2 - unit, unit);
                        }
                        Astral.label(g, Astral.body(modeName(mode)), x + cardW / 2, cardY + cardH - unit / 2,
                                cardW - 2 * pad, scale, current ? Astral.WHITE : rim);
                    }
                };
                card.setTooltip(null);
                cards.add(place(mode, card));
            }
            int buttonW = Math.min(span / 3, unit * 7);
            place("back", ui.button(left, height - gap - unit, buttonW, unit,
                    label("back"), PolishButton.Kind.SECONDARY, this::onClose));
            enter = place("enter", ui.button(left + span - buttonW, height - gap - unit, buttonW, unit,
                    lobby("title"), PolishButton.Kind.PRIMARY, this::open));
            primary(selectedMode);
            updateActions();
        }

        private void updateActions() {
            var s = LobbyClient.snapshot();
            enter.active = allowed(s, selectedMode);
            enter.setMessage(!enter.active ? label("inactive") : selectedMode.equals("training")
                    ? lobby(s.training() ? "training_controls" : "train") : label("queuePanel"));
        }
        @Override public void tick() { updateActions(); }

        @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
            // Passing over a card to reach the action must never change where that action takes the player.
            String shown = selectedMode;
            boolean keyboard = minecraft.getLastInputType().isKeyboard();
            for (int i = 0; i < cards.size(); i++) {
                var card = cards.get(i);
                if (keyboard ? card.isFocused() : card.isMouseOver(mx, my)) shown = MODES.get(i);
            }
            updateActions();
            var s = LobbyClient.snapshot();
            int end = cardY - gap;
            Astral.scene(g, "starfield", width, height);
            g.fill(0, 0, width, height, 0x91071325);
            Astral.label(g, Astral.heading(title), width / 2, gap + unit / 2, span, scale * 1.25f, Astral.GOLD);
            landscape(g, shown, left, top, span, end - top);
            g.fillGradient(left, top, left + span, end, 0x22081628, 0xF3091528);
            g.outline(left, top, span, end - top, Astral.GOLD);
            Astral.label(g, Astral.heading(modeName(shown)), width / 2, end - 5 * unit / 2,
                    span - 2 * gap, scale * 1.45f, Astral.WHITE);
            Astral.label(g, Astral.body(label("detail." + shown)), width / 2, end - 3 * unit / 2,
                    span - 2 * gap, scale, Astral.WHITE);
            Astral.label(g, Astral.body(status(s, shown)), width / 2, end - unit / 2, span - 2 * gap,
                    scale, allowed(s, shown) ? Astral.JADE : Astral.GOLD);
            // The snapshot's count belongs to the retained ticket's mode, even after a host switch.
            if (s != null && shown.equals(s.position() > 0 ? s.queuedArena() : s.arena()) && s.capacity() > 0) {
                int available = span - enter.getWidth() * 2 - 2 * gap;
                Astral.label(g, lobby("count", s.count(), s.capacity()), width / 2,
                        height - gap - unit / 2, available, scale, Astral.WHITE);
            }
            super.extractRenderState(g, mx, my, partial);
        }
    }
}
