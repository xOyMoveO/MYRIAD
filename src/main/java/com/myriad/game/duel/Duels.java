package com.myriad.game.duel;

import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.game.*;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.*;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.BattleSnapshots;
import com.myriad.network.Packets;
import com.myriad.network.payload.DuelActionPayload;
import com.myriad.network.payload.DuelReportPayload;
import com.myriad.player.*;
import com.myriad.registry.ModAttributes;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.duel.DuelSeries.*;

/** Owns one match slot. Seat identity survives reconnect, role mirrors, draws and gate changes. */
public final class Duels {
    private static Duels current;
    private final UUID id = UUID.randomUUID();
    private final MinecraftServer server;
    private final DuelLobby.Ticket ticket;
    private final boolean open;
    private final DuelSeries clock = new DuelSeries();
    private final Seat[] seats = new Seat[2];
    private final Map<UUID, String> viewers = new HashMap<>();
    private final List<DuelReport.Bout> bouts = new ArrayList<>();
    private boolean transferring;
    private boolean published;

    private static final class Seat {
        ServerPlayer player;
        CharacterType hero;
        DuelBuild build;
        boolean locked, ready, dead;
        long armedUntil = -1;
        Seat(ServerPlayer p) { player = p; }
        UUID id() { return player.getUUID(); }
        String role() { return hero == null ? "" : hero.getId(); }
        String name() { return player.getGameProfile().name(); }
    }

    private Duels(MinecraftServer server, DuelLobby.Ticket ticket, boolean open) {
        this.server = server;
        this.ticket = ticket;
        this.open = open;
    }

    public static boolean active() { return current != null; }
    public static boolean open() { return active() && current.open && !current.clock.ended(); }
    public static List<String> publicRoles() {
        if (!open() || current.clock.phase == Phase.PICK) return List.of();
        var roles = new ArrayList<String>(2);
        for (Seat seat : current.seats) {
            if (seat != null && !seat.role().isBlank()) roles.add(seat.role());
        }
        return List.copyOf(roles);
    }
    public static long elapsedTicks() { return active() ? Math.max(0L, current.clock.duration) : -1L; }
    public static boolean fighting() { return active() && current.clock.fighting(); }
    public static boolean paused() { return active() && current.clock.paused(); }
    public static int elapsed() { return active() ? current.clock.elapsed : 0; }
    public static double radius() { return DuelSeries.radius(elapsed()); }
    public static UUID matchId() { return active() ? current.id : null; }
    public static boolean participant(UUID id) { return active() && current.index(id) >= 0; }
    public static boolean spectator(UUID id) { return active() && current.viewers.containsKey(id); }
    public static boolean frozen(UUID id) { return participant(id) && !fighting(); }
    public static boolean transferring() { return active() && current.transferring; }
    public static List<ServerPlayer> players() {
        if (!active()) return List.of();
        Seat a = current.seats[0], b = current.seats[1];
        return a == null ? List.of() : b == null ? List.of(a.player) : List.of(a.player, b.player);
    }
    private int index(UUID who) {
        for (int i = 0; i < 2; i++) if (seats[i] != null && seats[i].id().equals(who)) return i;
        return -1;
    }
    private boolean bot(int i) { return ticket.bot(i)!=null; }
    private boolean online(int i) {
        Seat s = seats[i];
        return s != null && (bot(i) || server.getPlayerList().getPlayer(s.id()) == s.player);
    }

    static boolean start(MinecraftServer server, DuelLobby.Ticket ticket, boolean open) {
        var manager = GameManager.get();
        if (active() || manager == null || manager.getPhase() != GameManager.Phase.WAITING) return false;
        var duel = new Duels(server, ticket, open);
        current = duel;
        try {
            manager.beginDuel(server);
            var players=DuelBots.create(server,ticket);
            for (int i=0;i<2;i++) {
                duel.seats[i]=new Seat(Objects.requireNonNull(players[i]));
                duel.seats[i].locked=duel.bot(i);
            }
            for (int i=0;i<2;i++) {
                var p = duel.seats[i].player;
                TrainingGround.leaveForMatch(p);
                p.closeContainer();
                p.setCamera(p);
                duel.reset(i);
            }
            MatchProgress.save(server);
            QueueLobby.notifyLobbyChanged();
            duel.publish();
            return true;
        } catch (RuntimeException ex) {
            Myriad.LOGGER.error("Could not admit duel roster", ex);
            duel.close(true);
            return false;
        }
    }

    private void reset(int i) {
        Seat seat = seats[i];
        var p = seat.player;
        DuelCombat.clear(p);
        BaseRules.logout(p);
        PlayerLifecycleSystem.resetForHostSession(p);
        p.setGameMode(GameType.ADVENTURE);
        // Seed the authoritative budget before the first draft edit. Edits are previews until countdown.
        var wallet = PlayerDataProvider.get(p);
        wallet.setLevel(DuelBuild.LEVEL);
        wallet.setXp(0);
        wallet.setSkillPoints(DuelBuild.LEVEL);
        wallet.setGold(DuelBuild.BUDGET);
        wallet.resetMatchGoldEarned(DuelBuild.BUDGET);
        boolean blue = clock.blue(i);
        GameManager.get().duelFaction(p, blue ? Faction.GUARDIAN : Faction.DESTRUCTION);
        teleport(p, DuelArena.spawn(blue), blue ? -90 : 90, 0);
        seat.ready = bot(i);
        seat.dead = false;
        seat.armedUntil = -1;
        BattleSnapshots.syncPlayerHud(p,true);
    }

    private void teleport(ServerPlayer p, Vec3 point, float yaw, float pitch) {
        transferring = true;
        try {
            if (!p.teleportTo(DuelArena.level(server), point.x, point.y, point.z, Set.of(), yaw, pitch, true))
                throw new IllegalStateException("Duel destination unavailable");
        } finally {
            transferring = false;
        }
    }

    private static CharacterType randomHero() {
        var pool = CharacterType.playableValues();
        return pool[java.util.concurrent.ThreadLocalRandom.current().nextInt(pool.length)];
    }

    private void prepare() {
        if (clock.phase == Phase.PICK) {
            for (int i=0;i<2;i++) {
                if (bot(i)) {
                    String pin=ticket.bot(i).opponent();
                    if (pin.equals("mirror")) continue;
                    seats[i].hero=CharacterType.byId(pin);
                }
                if (seats[i].hero==null) seats[i].hero=randomHero();
            }
            if (seats[0].hero==null) seats[0].hero=seats[1].hero==null?randomHero():seats[1].hero;
            if (seats[1].hero==null) seats[1].hero=seats[0].hero;
            seats[0].locked = seats[1].locked = true;
        }
        clock.prepare();
        for (int i = 0; i < 2; i++) {
            reset(i);
            Seat seat = seats[i];
            if (bot(i)) seat.build = DuelBots.prepare(seat.player, seat.hero, seats[1-i].hero);
            if (seat.build == null) seat.build = DuelBuild.recommended(seat.hero);
        }
        MatchTeams.sync(server);
    }

    private void countdown() {
        clock.enter(Phase.COUNTDOWN, 60);
        for (Seat s : seats) {
            s.build = s.build.completed();
            s.ready = true;
            PlayerDataProvider.get(s.player).setCharacterId(s.role());
            s.build.apply(s.player);
        }
    }

    public static void died(ServerPlayer player) {
        if (!fighting()) return;
        int i = current.index(player.getUUID());
        if (i >= 0 && current.seats[i].player == player) current.seats[i].dead = true;
    }

    public static void tick(MinecraftServer server) {
        if (!active() || current.server != server) return;
        if (!ModState.isEnabled()) { abort(server); return; }
        try {
            current.advance();
            // Offline timeouts finish outside the ordinary disconnect callback. Release an empty host once.
            if (!active() && com.myriad.integration.RealmSession.isManaged()
                    && com.myriad.integration.RealmSession.onlineMembers(server).isEmpty()) {
                com.myriad.integration.RealmSession.closeSessionAndReleaseCore(server);
            }
        } catch (RuntimeException ex) {
            Myriad.LOGGER.error("Aborting invalid 1v1 match", ex);
            abort(server);
        }
    }

    private void advance() {
        if (bot(0) && bot(1) && viewers.isEmpty() && !clock.ended()) { close(true); return; }
        long revision = clock.revision;
        if (!clock.fighting()) {
            for (int i = 0; i < 2; i++) if (online(i)) DuelCombat.freeze(seats[i].player);
        }
        if (clock.paused()) {
            int outcome = clock.pauseTick();
            if (outcome == ABORT) { close(true); return; }
            if (outcome >= 0) { forfeit(outcome, "disconnect"); return; }
        } else {
            clock.duration++;
            clock.remaining--;
            switch (clock.phase) {
                case PICK -> { if (clock.remaining <= 0 || seats[0].locked && seats[1].locked) prepare(); }
                case PREPARE -> { if (clock.remaining <= 0 || seats[0].ready && seats[1].ready) countdown(); }
                case COUNTDOWN -> {
                    if (clock.remaining <= 0) {
                        DuelReport.beginStats(seats[0].id(),seats[1].id());
                        clock.enter(Phase.FIGHT, FIGHT_TICKS);
                        DuelCombat.begin();
                    }
                }
                case FIGHT -> fight();
                case BREAK -> {
                    if (clock.remaining <= 0) {
                        if (clock.ended()) { close(true); return; }
                        prepare();
                    }
                }
            }
        }
        for (var id : List.copyOf(viewers.keySet())) {
            var p = server.getPlayerList().getPlayer(id);
            if (p == null || !MatchSpectators.watching(p) || !ModState.isActiveFor(p)) viewers.remove(id);
            else camera(p);
        }
        if (clock.revision != revision || server.getTickCount() % 2 == 0) publish();
    }

    private void fight() {
        clock.elapsed++;
        for (int i=0;i<2;i++) if (bot(i) && !seats[i].dead) DuelBots.tick(seats[i].player);
        for (int i = 0; i < 2; i++) {
            var p = seats[i].player;
            if (!seats[i].dead) {
                DuelArena.constrain(p);
                DuelCombat.tick(p);
            }
            DuelReport.tick(p,seats[1-i].player);
        }
        DuelCombat.resolve();
        var a = seats[0]; var b = seats[1];
        int winner = clock.judge(a.dead,b.dead,DuelCombat.healthRatio(a.player),DuelCombat.healthRatio(b.player));
        if (winner == PENDING) return;
        record(winner, a.dead && b.dead ? "double_ko" : a.dead || b.dead ? "death" : winner == DRAW ? "tie" : "timeout");
        clock.score(winner);
        if (clock.ended()) freezeResult();
    }

    private void record(int winner, String reason) {
        var stats = Arrays.stream(seats).map(s -> DuelReport.Stats.capture(s.player, s.build.encode())).toList();
        bouts.add(new DuelReport.Bout(clock.round,clock.elapsed,winner,reason,stats));
        DuelReport.clearStats();
    }

    private void forfeit(int winner, String reason) {
        if (clock.ended()) return;
        if (clock.phase == Phase.FIGHT) record(winner,reason);
        clock.finish(winner,reason);
        freezeResult();
        close(true);
    }

    private void freezeResult() {
        if (published) return;
        if (bot(0) && bot(1)) { published=true; return; }
        var rows = new ArrayList<DuelReport.Seat>();
        for (int i = 0; i < 2; i++) {
            Seat s = seats[i];
            var ai = ticket.bot(i);
            String diff = ai == null ? "" : List.of("easy","normal","hard").get(ai.difficulty());
            rows.add(new DuelReport.Seat(s.id(), s.name(), clock.phase == Phase.PICK ? "" : s.role(), clock.wins(i),
                    diff, ai == null ? 100 : ai.damage(), ai == null ? 100 : ai.durability()));
        }
        new DuelReport(id, System.currentTimeMillis(), clock.duration, rows,clock.result,clock.reason,bouts).freeze(server);
        com.myriad.game.lobby.MatchRooms.duelFinished(id);
        published = true;
    }

    private boolean canSurrender() {
        return !clock.ended() && !clock.paused() && (!bouts.isEmpty() || (bot(0) || bot(1)) && clock.phase == Phase.FIGHT);
    }

    public static void handle(ServerPlayer p, DuelActionPayload input) {
        var server = p.level().getServer();
        if (!ModState.isActiveFor(p) || server.getPlayerList().getPlayer(p.getUUID()) != p
                || GameManager.get() == null || com.myriad.game.intro.Trial.owns(p)) return;
        String action = input.action();
        if (action.startsWith("report_ack ")) { DuelReport.ack(p,action.substring(11)); return; }
        if (!participant(p.getUUID()) && !spectator(p.getUUID())) {
            DuelLobby.handle(p, input.revision(), action);
            if (!spectator(p.getUUID())) DuelLobby.send(p,true);
            return;
        }
        var duel = current;
        if (input.revision() == duel.clock.revision) duel.act(p,action);
        if (duel == current && (participant(p.getUUID()) || spectator(p.getUUID()))) duel.send(p);
    }

    private void act(ServerPlayer p, String action) {
        UUID who = p.getUUID();
        int index = index(who);
        if (index < 0) {
            if (action.equals("leave")) unwatch(p);
            else if (Set.of("camera:free","camera:stands","camera:left","camera:right").contains(action)) {
                viewers.put(who,action.substring(7));
                camera(p);
            }
            return;
        }
        Seat s = seats[index];
        if (s.player != p || clock.paused() || clock.ended()) return;
        if (action.equals("arm") && canSurrender()) s.armedUntil = clock.duration + 200;
        else if (action.equals("surrender") && canSurrender() && clock.duration <= s.armedUntil)
            forfeit(1-index,"surrender");
        else if (clock.phase == Phase.PICK && !s.locked) {
            if (action.startsWith("pick:")) {
                var type = CharacterType.byId(action.substring(5));
                if (type != null) s.hero = type;
            } else if (action.equals("lock") && s.hero != null) s.locked = true;
        } else if (clock.phase == Phase.PREPARE && !s.ready) {
            if (action.startsWith("build:")) s.build = s.build.edit(action.substring(6));
            else if (action.equals("ready")) s.ready = true;
        }
    }

    public static boolean disconnect(ServerPlayer p) {
        var duel = current;
        if (duel == null) return false;
        duel.viewers.remove(p.getUUID());
        int i = duel.index(p.getUUID());
        if (i < 0 || duel.seats[i].player != p) return false;
        duel.clock.leave(i);
        return true;
    }

    public static boolean reconnect(ServerPlayer p) {
        var duel = current;
        if (duel == null) return false;
        int i = duel.index(p.getUUID());
        if (i < 0) return false;
        var seat = duel.seats[i];
        var old = seat.player;
        if (old == p) return true;
        // A frozen result cannot be reopened. Do not hand this connection another life.
        // A late return during the other seat's window is bound only for cleanup and delivery.
        // Its expired clock stays at zero: it cannot act or restart the fight.
        if (!duel.clock.ended() && !duel.clock.reconnect(i) && !duel.clock.away(i)) return false;
        seat.player = p;
        var data = PlayerDataProvider.get(old);
        PlayerDataProvider.set(p, data);
        p.setGameMode(GameType.ADVENTURE);
        duel.teleport(p, old.position(), old.getYRot(), old.getXRot());
        p.getAttributes().assignAllValues(old.getAttributes());
        p.setHealth(old.getHealth());
        DuelCombat.reconnect(old,p);
        AiMatchRuntime.syncProfilesToViewer(p);
        BattleSnapshots.syncPlayerHud(p,true);
        duel.publish();
        return true;
    }

    public static void deliver(ServerPlayer p, boolean live) {
        DuelReport.deliver(p,live, json -> Packets.sendToPlayer(p,new DuelReportPayload(json)));
    }

    /** The ordinary admin/realm close path can cancel the series, but must not sweep the shared dimension. */
    public static void abort(MinecraftServer server) {
        if (active() && current.server == server) current.close(ModState.isEnabled());
    }

    private void close(boolean returnHome) {
        try {
            for (var who : List.copyOf(viewers.keySet())) {
                var p = server.getPlayerList().getPlayer(who);
                if (p != null) unwatch(p);
            }
            for (Seat s : seats) if (s != null) {
                DuelCombat.clear(s.player);
                BaseRules.logout(s.player);
            }
            if (bot(0) || bot(1)) AiMatchRuntime.cleanup(server);
        } finally {
            current = null;
            DuelReport.clearStats();
            var gm = GameManager.get();
            gm.finishDuel();

            for (int i = 0; i < 2; i++) {
                if (bot(i) || seats[i] == null) continue;
                if (!online(i)) { gm.deferDuelReset(seats[i].id()); continue; }
                var p = seats[i].player;
                p.setCamera(p);
                PlayerLifecycleSystem.resetForHostSession(p);
                p.setGameMode(GameType.ADVENTURE);
                if (!returnHome || !ModState.isActiveFor(p)) continue;
                LobbySystem.teleportToLobby(p);
                BattleSnapshots.syncPlayerHud(p,true);
                QueueLobby.sync(p);
                DuelLobby.send(p,true);
                if (published) deliver(p,true);
            }
            QueueLobby.notifyLobbyChanged();
            MatchTeams.sync(server);
            MatchProgress.save(server);
        }
    }

    public static boolean watch(ServerPlayer p) {
        if (!active() || !MatchSpectators.enterDuel(p)) return false;
        current.viewers.put(p.getUUID(), "stands");
        current.send(p);
        QueueLobby.sync(p);
        return true;
    }
    public static boolean leaveSpectator(ServerPlayer p) {
        if (!spectator(p.getUUID())) return false;
        current.unwatch(p);
        return true;
    }
    private void unwatch(ServerPlayer p) {
        viewers.remove(p.getUUID());
        VisionSystem.clearPlayer(p);
        MatchSpectators.leave(p);
        DuelLobby.send(p,true);
        QueueLobby.sync(p);
    }

    private boolean visible(int target) {
        var eye = seats[1-target].player;
        var opponent = seats[target].player;
        return online(target) && online(1-target) && !VisionSystem.invisibleTo(eye,opponent)
                && VisionSystem.personallySeesHero(eye,opponent) && eye.hasLineOfSight(opponent);
    }

    /** The vanilla spectator interface must not authorize an independent hidden or cross-level camera. */
    public static boolean mayFollow(ServerPlayer viewer, net.minecraft.world.entity.Entity target) {
        if (!spectator(viewer.getUUID()) || !open() && !com.myriad.game.lobby.MatchRooms.admin(viewer) || paused() || !(target instanceof ServerPlayer hero)) return false;
        int seat = current.index(hero.getUUID());
        return seat >= 0 && current.seats[seat].player == hero
                && (seat == 0 ? "left" : "right").equals(current.viewers.get(viewer.getUUID()))
                && current.visible(seat) && VisionSystem.canSee(viewer, hero);
    }

    private void camera(ServerPlayer viewer) {
        String mode = viewers.get(viewer.getUUID());
        int i = mode.equals("left") ? 0 : mode.equals("right") ? 1 : -1;
        var position = viewer.position().subtract(DuelArena.center());
        boolean valid = viewer.level() == DuelArena.level(server) && position.horizontalDistanceSqr() <= 42*42
                && position.y >= 0 && position.y <= 45;
        if (valid && i >= 0 && mayFollow(viewer, seats[i].player)) {
            if (viewer.getCamera() != seats[i].player) viewer.setCamera(seats[i].player);
        } else {
            if (viewer.getCamera() != viewer) viewer.setCamera(viewer);
            if (!valid || !mode.equals("free") && viewer.position().distanceToSqr(DuelArena.stands()) > .25)
                teleport(viewer, DuelArena.stands(), 180, 20);
        }
    }

    private DuelView.Side side(int i, boolean own) {
        Seat seat = seats[i];
        var p = seat.player;
        boolean reveal = clock.phase != Phase.PICK;
        boolean visible = reveal && (own || visible(i));
        var data = PlayerDataProvider.get(p);
        boolean heat = seat.hero == CharacterType.FENJUE;
        float resource = !visible ? 0 : heat ? FurnaceHeat.heat(p) : data.getMana();
        float max = !visible ? 0 : heat ? 100 : (float)p.getAttributeValue(ModAttributes.MAX_MANA);
        return new DuelView.Side(seat.name(), own || reveal ? seat.role() : "", clock.wins(i), clock.blue(i),
                reveal ? seat.ready : seat.locked, visible, visible && !seat.dead ? p.getHealth() : 0,
                visible ? data.getModMaxHealth() : 0, visible ? ModShieldSystem.displayValue(p) : 0,
                resource,max,seat.id());
    }

    private void publish() {
        for (int i = 0; i < 2; i++) if (!bot(i) && online(i)) send(seats[i].player);
        for (var id : viewers.keySet()) {
            var p = server.getPlayerList().getPlayer(id);
            if (p != null) send(p);
        }
    }
    private void send(ServerPlayer p) {
        int seat = index(p.getUUID());
        boolean observer = seat < 0;
        int left = observer ? 0 : seat;
        var ai = bot(0)?ticket.bot(0):ticket.ai();
        String build = observer || seats[left].build == null ? "" : seats[left].build.encode();
        String status = "";
        if (clock.phase == Phase.BREAK) {
            int result = clock.ended() ? clock.result : clock.last;
            status = (clock.ended() ? "final_" : "") + (result == DRAW ? "draw" : result == left ? "win" : "lose");
        }
        Packets.sendToPlayer(p, new DuelView(clock.display(),clock.revision,clock.ticks(),clock.round,clock.bout,
                clock.elapsed,radius(),clock.replay,ai != null,ai == null ? 1 : ai.difficulty(),
                ai == null ? 100 : ai.damage(),ai == null ? 100 : ai.durability(),observer,open,
                !observer && canSurrender(),build,side(left,!observer),side(1-left,false),status,"",open,
                viewers.getOrDefault(p.getUUID(),"")));
    }
}
