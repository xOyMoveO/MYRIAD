package com.myriad.client.duel;

import static com.myriad.client.gui.polish.PolishDraw.*;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.lobby.DuelBuildScreen;
import com.myriad.client.gui.lobby.RoomClient;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelPage;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishControls.Page;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.game.duel.DuelBuild;
import com.myriad.game.duel.DuelOutbox;
import com.myriad.game.duel.DuelReport;
import com.myriad.game.duel.DuelReport.Seat;
import com.myriad.game.duel.DuelReport.Stats;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.ToIntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Live requests are only offered on the originating connection. Historical results never issue intents. */
public final class DuelResults extends PanelScreen {
    private final Object connection;
    private final UUID owner;
    private final Screen parent;
    private final boolean live;
    private final DuelReport match;
    private final PanelPage<List<DuelReport>> read = new PanelPage<>();
    private List<DuelReport> library;
    private boolean ai, failed, voted, confirmedVote;
    private String rematchNotice="";
    private long inviteToken;
    private int page, bout = -1, detail, x, top, w, foot;
    private Component summary = Component.empty();

    private DuelResults(Screen parent, DuelReport match, boolean live) {
        super(t("title"), PanelAudio.Scene.HISTORY);
        this.parent = parent;
        this.match = match;
        this.live = live;
        connection = minecraft.getConnection();
        owner = minecraft.player.getUUID();
    }

    public static void openHistory(Screen parent) {
        var mc = Minecraft.getInstance();
        if (mc.player != null) mc.setScreenAndShow(new DuelResults(parent, null, false));
    }

    public static void receive(String json) {
        var delivery = DuelOutbox.Delivery.decode(json);
        var mc = Minecraft.getInstance();
        if (delivery == null || mc.player == null || delivery.report().seat(mc.player.getUUID()) < 0) return;
        var report = delivery.report();
        var archive = MatchResultsStore.archive(mc);
        if (archive == null) return;
        var connection = mc.getConnection();
        var recipient = mc.player.getUUID();
        archive.saveDuel(report).whenCompleteAsync((fresh, error) -> {
            if (mc.getConnection() != connection || mc.player == null || !recipient.equals(mc.player.getUUID())) return;
            if (error == null) {
                DuelClient.send("report_ack " + report.id());
                if (!fresh) return;
            } else {
                com.myriad.Myriad.LOGGER.warn("Cannot archive duel {}", report.id(), error);
                mc.player.sendSystemMessage(t("error"));
            }
            if (delivery.live() && inLobby()) mc.setScreenAndShow(new DuelResults(null, report, true));
            else if (error == null) mc.player.sendSystemMessage(t("received", outcome(report.winner(), report.seat(recipient))));
        }, mc);
    }

    private static boolean inLobby() {
        var view = DuelClient.view();
        return view == null || view.phase().equals("LOBBY");
    }

    private static Component t(String key, Object... args) {
        return Component.translatable("myriad.duel.report." + key, args);
    }
    private static Component outcome(int winner, int me) {
        return t(winner == -1 ? "draw" : winner == me ? "win" : "loss");
    }
    private static String time(int ticks) {
        return String.format(Locale.ROOT, "%d:%02d", ticks / 1200, ticks / 20 % 60);
    }
    private static Component hero(Seat player) {
        var h = CharacterType.byId(player.hero());
        return h == null ? t("unknown") : Component.translatable(h.nameKey());
    }

    @Override public void tick() {
        if (connection != minecraft.getConnection() || minecraft.player == null || !inLobby()
                || LobbyClient.snapshot() != null && LobbyClient.snapshot().participant()) { minecraft.gui.setScreen(null); return; }
        if (live && !match.ai()) {
            var invitation=RoomClient.duelInvite(match.id());
            long next=invitation==null?0:invitation.token();
            if (next!=inviteToken) { inviteToken=next; rebuildWidgets(); }
        }
    }
    @Override public void onClose() {
        if (voted) { voted=false; RoomClient.voteDuel(match.id(),false); }
        if (live) LobbyClient.openLobby();
        else minecraft.gui.setScreen(parent);
    }
    @Override public void removed() { read.close(); super.removed(); }

    @Override protected void buildPanel() {
        w = Math.min(width - 16, 610);
        x = (width - w) / 2;
        top = Math.max(5, (height - 305) / 2);
        foot = Math.min(height - 24, top + 280);
        if (match == null) history();
        else result();
    }

    private void history() {
        place("back", ui.button(x + w - 88, foot, 88, 19, Component.translatable("gui.back"), Kind.SECONDARY, this::onClose));
        place("type", ui.button(x + w - 104, top, 104, 20, t(ai ? "ai" : "pvp"), Kind.TAB, () -> {
            ai = !ai;
            page = 0;
            rebuildWidgets();
        }));
        primary("type");
        if (library == null) {
            var archive = MatchResultsStore.archive(minecraft);
            if (archive == null) failed = true;
            if (!failed && !read.loading()) read.load(archive.duels(), minecraft, records -> {
                library = records;
                rebuildWidgets();
            }, error -> { failed = true; rebuildWidgets(); });
            summary = t(failed ? "error" : "loading");
            return;
        }
        var selected = library.stream().filter(g -> g.ai() == ai).toList();
        var stats = DuelReport.summarize(selected, owner, ai);
        summary = stats.games() == 0 ? t("empty") : t("summary", stats.games(), stats.wins(), stats.losses(),
                stats.draws(), stats.rate());
        var rows = Page.of(selected.size(), Math.max(1, (foot - top - 53) / 23), page);
        page = rows.index();
        for (int i = rows.first(); i < rows.end(); i++) {
            var g = selected.get(i);
            int self = g.seat(owner);
            var a = g.seats().get(self);
            var b = g.seats().get(1 - self);
            var date = Instant.ofEpochMilli(g.endedAt()).atZone(ZoneId.systemDefault()).toLocalDate();
            var text = Component.literal(date + "    ").append(outcome(g.winner(), self))
                    .append("  " + a.wins() + " – " + b.wins() + "    ").append(hero(a)).append("  /  ")
                    .append(hero(b)).append("    " + time(g.durationTicks()) + (b.ai() ? "" : "    " + b.name()));
            place(g.id().toString(), ui.button(x + 7, top + 48 + (i - rows.first()) * 23, w - 14, 21, text,
                    Kind.ROW, () -> minecraft.setScreenAndShow(new DuelResults(this, g, false))));
        }
        place("prev", ui.button(x, foot, 28, 19, Component.literal("‹"), Kind.SECONDARY,
                () -> { page--; rebuildWidgets(); })).active = rows.hasPrevious();
        place("next", ui.button(x + 34, foot, 28, 19, Component.literal("›"), Kind.SECONDARY,
                () -> { page++; rebuildWidgets(); })).active = rows.hasNext();
    }

    private void result() {
        int n = match.bouts().size() + 1;
        int col = (w - 4) / n;
        for (int i = -1; i < n - 1; i++) {
            int target = i;
            var label = i < 0 ? t("all") : t(i > 0 && match.bouts().get(i - 1).round() == match.bouts().get(i).round()
                    ? "repeat" : "round", match.bouts().get(i).round());
            place("bout" + i, ui.button(x + 2 + col * (i + 1), top + 23, col - 2, 18, label, Kind.TAB, () -> {
                bout = target;
                if (bout < 0) detail = 0;
                rebuildWidgets();
            }).selected(bout == i).fitLabel());
        }
        if (bout >= 0) {
            place("compare", ui.dropdown(x + w - 110, top + 43, 106, 18,
                    List.of(t("stats"), t("skills"), t("attributes"), t("supplies")), detail, i -> {
                        detail = i;
                        rebuildWidgets();
                    }));
        }
        int count = !live?1:inviteToken!=0?3:2;
        int width = (w + 4) / count - 4;
        place("back", ui.button(x, foot, width, 19, live ? t("lobby") : Component.translatable("gui.back"),
                Kind.SECONDARY, this::onClose));
        primary("back");
        if (live && inviteToken!=0) {
            long token=inviteToken;
            place("decline",ui.button(x+w/2-width/2,foot,width,19,RoomClient.t("decline"),Kind.SECONDARY,
                    () -> RoomClient.replyDuel(match.id(),token,false)));
        }
        if (live) {
            place("rematch", ui.button(x + w - width, foot, width, 19, t(voted?"rematchCancel":inviteToken!=0?"rematchAccept":"rematch"), Kind.PRIMARY,
                    this::request));
        }
    }

    private void request() {
        if (minecraft.getConnection()!=connection || !inLobby() || minecraft.gui.screen()!=this || !live) return;
        if (match.ai()) { RoomClient.replay(); return; }
        voted=!voted;
        confirmedVote=false;
        rematchNotice="";
        if (voted && inviteToken!=0) {
            voted=RoomClient.replyDuel(match.id(),inviteToken,true);
            if (!voted) rematchNotice="expired";
        } else RoomClient.voteDuel(match.id(),voted);
        rebuildWidgets();
    }

    /** Only an acknowledged seat for this very report may open the room. Unsolicited invites do not. */
    public boolean rematchState(UUID series, boolean member, String replyError) {
        if (!voted) return false;
        if (replyError!=null && !replyError.isEmpty()) rematchNotice=replyError;
        else if (match.id().equals(series) && (member || !RoomClient.snapshot().prompts().stream().anyMatch(p->p.duelInvitation()))) {
            confirmedVote=true;
            if (member) { voted=false; return true; }
            return false;
        } else if (confirmedVote) rematchNotice="expired"; // server retired or expired this vote
        else return false;
        voted=confirmedVote=false;
        rebuildWidgets();
        return false;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        art.draw(g, width, height, PageArt.Theme.REPORT);
        panel(g, x, top, w, foot - top - 3);
        if (match == null) {
            text(g, t("history"), x + 10, top + 7, w - 124, GOLD);
            text(g, summary, x + 10, top + 29, w - 20, JADE);
        } else drawResult(g);
        super.extractRenderState(g, mx, my, dt);
    }

    private void drawResult(GuiGraphicsExtractor g) {
        int me = match.seat(owner);
        var self = match.seats().get(me);
        var rival = match.seats().get(1 - me);
        var result = "surrender".equals(match.reason()) && match.winner() >= 0
                ? Component.translatable(match.winner() == me ? "myriad.ui.forfeit_win" : "myriad.ui.conceded")
                : outcome(match.winner(), me);
        var heading = result.copy().append("  ·  ").append(Component.translatable("myriad.ui.score", self.wins(), rival.wins()))
                .append("   " + time(match.durationTicks()));
        text(g, heading, x + 9, top + 8, w - 18, GOLD);
        var reason = t("reason." + match.reason());
        if (bout >= 0) {
            var b = match.bouts().get(bout);
            reason = outcome(b.winner(), me).copy().append(" · ").append(t("reason." + b.reason())).append("   " + time(b.ticks()));
        }
        text(g, reason, x + 9, top + 48, w - (bout < 0 ? 18 : 124), JADE);
        int first = top + 65;
        List<DuelReport.Bout> fights = bout < 0 ? match.bouts() : List.of(match.bouts().get(bout));
        var invite=live&&!match.ai()?RoomClient.duelInvite(match.id()):null;
        boolean notice=live && !match.ai() && (voted || invite!=null || !rematchNotice.isEmpty());
        int bottom = foot - (match.ai() || notice ? 21 : 8);
        if (notice) text(g,voted?t("rematchWaiting"):invite!=null?RoomClient.promptText(invite):RoomClient.t(rematchNotice),x+8,foot-17,w-16,JADE);
        int half = w / 2;
        g.fill(x + half, first, x + half + 1, bottom, RULE);
        for (int i = 0; i < 2; i++) {
            int index = i == 0 ? me : 1 - me;
            var seat = match.seats().get(index);
            int left = x + half * i + 7;
            int span = half - 14;
            int portrait = Math.clamp((bottom - first) / 6, 12, 26);
            int accent = i == 0 ? JADE : GOLD;
            CharacterPortrait.draw(g, CharacterType.byId(seat.hero()), left, first, portrait, 1);
            text(g, hero(seat).copy().append(seat.ai() ? " · AI" : "  " + seat.name()),
                    left + portrait + 4, first + (portrait - 8) / 2, span - portrait - 4, accent);
            int y = first + portrait + 4;
            if (detail == 0) drawStats(g, fights, index, accent, left, y, span, bottom);
            else drawBuild(g, DuelBuild.decode(fights.getFirst().stats().get(index).build()), left, y, span, bottom);
        }
        if (rival.ai()) {
            var difficulty = Component.translatable("lobby.myriad.ai.diff." + rival.difficulty());
            text(g, t("assist", difficulty, rival.damage(), rival.toughness()), x + 8, foot - 17, w - 16, VIOLET);
        }
    }

    private void drawStats(GuiGraphicsExtractor g, List<DuelReport.Bout> fights, int seat, int accent,
                           int left, int y, int span, int bottom) {
        List<ToIntFunction<Stats>> fields = List.of(Stats::dealt, Stats::taken, Stats::healed, Stats::absorbed, Stats::controlTicks);
        int stride = Math.min(24, (bottom - y) / fields.size());
        for (int i = 0; i < fields.size(); i++) {
            var field = fields.get(i);
            long amount = fights.stream().mapToLong(b -> field.applyAsInt(b.stats().get(seat))).sum();
            long other = fights.stream().mapToLong(b -> field.applyAsInt(b.stats().get(1 - seat))).sum();
            var value = i == 4 ? String.format(Locale.ROOT, "%.2fs", amount / 20d) : Long.toString(amount);
            int width = font.width(value);
            text(g, t("metric" + i), left, y, span - width - 4, MUTED);
            g.text(font, value, left + span - width, y, TEXT, false);
            if (stride >= 15) progress(g, left, y + 11, span, 2, amount / (double) Math.max(1, Math.max(amount, other)), accent);
            y += stride;
        }
    }

    private void drawBuild(GuiGraphicsExtractor g, DuelBuild b, int left, int y, int span, int bottom) {
        if (b == null) { text(g, t("unknown"), left, y, span, MUTED); return; }
        int count = detail == 1 ? 5 : 6;
        int stride = Math.min(22, (bottom - y) / count);
        for (int i = 0; i < count; i++) {
            Component line;
            if (detail == 1) line = Component.literal(b.rank(i - 1) + "  ")
                    .append(DuelBuildScreen.skill(b, i - 1));
            else if (detail == 2) {
                var name = DuelBuildScreen.attribute(i).copy().append(" " + b.attribute(i));
                if (b.specialization(i) > 0) name.append(" · ").append(DuelBuildScreen.spec(i, b.specialization(i)));
                line = name;
            } else if (i == 5) line = t("spent", b.spent(), b.remaining());
            else line = DuelBuildScreen.supply(i).copy().append(" ×" + b.supply(i));
            text(g, line, left, y + i * stride, span, i == 5 && detail == 3 ? GOLD : TEXT);
        }
    }
}
