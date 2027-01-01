package com.myriad.game;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchTempo;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.Packets;
import com.myriad.game.ai.MatchControl;
import com.myriad.network.payload.MatchReportPayload.Contribution;
import com.myriad.network.payload.MatchReportPayload;
import com.myriad.network.payload.MatchReportPayload.Event;
import com.myriad.network.payload.MatchReportPayload.Kind;
import com.myriad.network.payload.MatchReportPayload.Praise;
import com.myriad.network.payload.MatchReportPayload.Sample;
import com.myriad.network.payload.MatchReportPayload.Seat;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Per-round observations. Written with the match checkpoint, frozen once before the outro.
 * The ledger has no authority to pay rewards or to start a game. */
public final class MatchReport {
    private static final class Stats {
        double healing, shielding, building, skills, basics;
        int controls, camps, casts;
        int botKills, botDeaths, botAssists, botGold;
        double botDamage, botTaken, botHealing;
        // One credit per opponent's current life. Preserve the launch controller until death.
        final Map<UUID,Boolean> contacts = new HashMap<>();

        Contribution contribution() {
            return new Contribution(botKills, botDeaths, botAssists, botGold, (int)Math.round(botDamage),
                    (int)Math.round(botTaken), (int)Math.round(botHealing));
        }
        List<Sample> samples = new ArrayList<>();

        Seat seat(UUID id, boolean known, List<String> honors) {
            if (!known) return new Seat(id, -1, -1, -1, -1, -1, -1, -1, -1, List.of(), List.of());
            return new Seat(id, (int)Math.round(healing), (int)Math.round(shielding), controls,
                    (int)Math.round(building), camps, casts, (int)Math.round(skills), (int)Math.round(basics),
                    samples, honors, MatchControl.tag(id,true).isEmpty()?null:contribution());
        }
    }
    private record Entry(int second, Kind kind, UUID actor, UUID victim, List<UUID> helpers,
                         int x, int z, String source, int gold) {}

    private UUID round;
    private long start;
    private int nextSample;
    private boolean truncated, firstBlood;
    private final Map<UUID, Stats> stats = new HashMap<>();
    private final List<Entry> timeline = new ArrayList<>();
    private final Map<UUID, Set<UUID>> likes = new HashMap<>();
    private final Set<UUID> humans = new HashSet<>();
    private List<Seat> seats = List.of();
    private List<Event> events = List.of();
    private List<String> grades = List.of();
    private String arena;
    private int sheetHash;

    public static void register() {
        ReportOutbox.register();
        PayloadTypeRegistry.clientboundPlay().register(MatchReportPayload.TYPE, MatchReportPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Praise.TYPE, Praise.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Praise.TYPE, Praise.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Praise.TYPE, (intent, context) -> {
            var gm = GameManager.get();
            ServerPlayer player = context.player();
            if (gm != null && gm.getPhase() == GameManager.Phase.WAITING && ModState.isActiveFor(player))
                gm.report().praise(player, intent);
        });
    }

    public void begin(long now) {
        start = now;
        round = UUID.randomUUID();
        timeline.add(new Entry(0, Kind.START, null, null, List.of(), 0, 0, "", -1));
    }

    private boolean recording() { return round != null && arena == null; }
    private Stats of(UUID id) { return stats.computeIfAbsent(id, ignored -> new Stats()); }
    private int second(long now) { return (int)Math.max(0, (now - start) / 20); }

    /** A sample every 30 seconds. When the cap is reached retain a coarser complete history. */
    public void sample(long now, List<ServerPlayer> players) {
        if (!recording() || second(now) < nextSample) return;
        int second = second(now);
        nextSample = second + 30;
        for (ServerPlayer player : players) {
            var data = PlayerDataProvider.get(player);
            if (data == null) continue;
            int xp = data.getXp();
            for (int level = 1; level < data.getLevel(); level++) xp += LevelSystem.xpToNext(level);
            var series = of(player.getUUID()).samples;
            if (series.size() >= MatchReportPayload.MAX_SAMPLES)
                for (int i = series.size() - 1; i > 0; i -= 2) series.remove(i);
            series.add(new Sample(second, data.getMatchGoldEarned(), xp));
        }
    }

    public void hit(ServerPlayer actor, ServerPlayer target, float amount, net.minecraft.world.entity.Entity direct) {
        if (!recording()) return;
        boolean bot=MatchControl.origin(actor,direct);
        of(target.getUUID()).contacts.put(actor.getUUID(),bot);
        if (bot) of(actor.getUUID()).botDamage+=amount;
    }

    public void taken(UUID id,float amount) {
        if (recording() && MatchControl.taken(id)) of(id).botTaken+=amount;
    }

    public void earned(UUID id,int gold) {
        if (recording() && MatchControl.taken(id)) of(id).botGold+=gold;
    }

    public void healed(UUID id, float actual) {
        if (recording() && MatchControl.taken(id) && Float.isFinite(actual) && actual>0) of(id).botHealing+=actual;
        if (recording() && Float.isFinite(actual) && actual > 0) of(id).healing += actual;
    }
    public void shielded(UUID id, float actual) {
        if (recording() && Float.isFinite(actual) && actual > 0) of(id).shielding += actual;
    }
    public void controlled(UUID id) {
        if (recording()) of(id).controls++;
    }
    private static boolean participating(GameManager gm, ServerPlayer p) {
        return gm != null && gm.getPhase() == GameManager.Phase.PLAYING && gm.isParticipant(p.getUUID())
                && gm.report().recording();
    }

    public static void cast(ServerPlayer player) {
        var gm = GameManager.get();
        if (participating(gm, player)) gm.report().of(player.getUUID()).casts++;
    }
    public static void damage(ServerPlayer player, LivingEntity target, float actual, boolean skill) {
        var gm = GameManager.get();
        if (!(target instanceof ServerPlayer enemy) || !participating(gm, player)
                || !gm.isParticipant(enemy.getUUID()) || gm.factionOf(enemy) == gm.factionOf(player)) return;
        Stats stats = gm.report().of(player.getUUID());
        if (skill) stats.skills += actual;
        else stats.basics += actual;
    }
    public static void building(ServerPlayer player, float actual) {
        var gm = GameManager.get();
        if (participating(gm, player)) gm.report().of(player.getUUID()).building += actual;
    }

    public static void objective(ServerPlayer player, LivingEntity unit, String camp, int gold) {
        var gm = GameManager.get();
        if (gm == null || gm.getPhase() != GameManager.Phase.PLAYING || !gm.report().recording()
                || !(unit.level() instanceof net.minecraft.server.level.ServerLevel level) || !MatchArena.isArenaLevel(level)) return;
        if (player != null && !participating(gm, player)) return;
        UUID actor = player == null ? null : player.getUUID();
        if (!camp.isEmpty() && actor != null) gm.report().of(actor).camps++;
        gm.report().add(unit, camp.isEmpty() ? Kind.TOWER : Kind.RESOURCE, actor, null, List.of(), camp, gold);
    }

    private void add(LivingEntity target, Kind kind, UUID actor, UUID victim, List<UUID> helpers, String source, int gold) {
        if (timeline.size() >= MatchReportPayload.MAX_EVENTS - 1) {
            truncated = true;
            return;
        }
        var pos = target.blockPosition();
        timeline.add(new Entry(second(target.level().getGameTime()), kind, actor, victim, List.copyOf(helpers),
                pos.getX(), pos.getZ(), source == null || source.length() > 80 ? "" : source, gold));
    }

    public void death(ServerPlayer victim, UUID killer, List<UUID> helpers) {
        if (!recording()) return;
        var target=of(victim.getUUID());
        if (MatchControl.taken(victim.getUUID())) target.botDeaths++;
        if (killer!=null && target.contacts.getOrDefault(killer,MatchControl.taken(killer))) of(killer).botKills++;
        for (UUID id:helpers) if (target.contacts.getOrDefault(id,MatchControl.taken(id))) of(id).botAssists++;
        target.contacts.clear();
        Kind kind = killer == null ? Kind.DEATH : firstBlood ? Kind.KILL : Kind.FIRST;
        firstBlood |= killer != null;
        add(victim, kind, killer, victim.getUUID(), helpers, AbilityRuntime.sourceSkill(), -1);
        var gm = GameManager.get();
        if (gm == null || !gm.isQueuedMatch()) return;
        var team = gm.queuePickOrder().stream().filter(id -> gm.queueFaction(id) == gm.factionOf(victim)).toList();
        long now = victim.level().getGameTime();
        if (team.size() > 1 && team.stream().allMatch(id -> id.equals(victim.getUUID()) || HeroRespawnSystem.deadline(id) > now))
            add(victim, Kind.WIPE, killer, victim.getUUID(), helpers, "", -1);
    }

    // By now the phase is ENDED, so combatTempo() no longer describes this match.
    public void freeze(MatchTempo lockedTempo, MatchArena.Mode mode, List<UUID> roster, MatchResultsPayload results) {
        if (arena != null || roster.isEmpty() || roster.size() > MatchReportPayload.MAX_SEATS
                || roster.size() != results.entries().size()) return;
        boolean known = round != null;
        if (!known) round = UUID.randomUUID();
        arena = lockedTempo == MatchTempo.CLOUDFORGE_V1 ? "cloudforge"
                : mode == MatchArena.Mode.DUEL && lockedTempo.isCherry() ? "cherry" : mode.id;
        sheetHash = results.hashCode();
        var rows = roster.stream().map(id -> of(id).seat(id, known, List.of())).toList();
        var awards = MatchHonors.evaluate(results, rows);
        boolean interrupted=results.aiSummary().equals("interrupted");
        grades = interrupted?java.util.Collections.nCopies(roster.size(),""):awards.stream().map(MatchHonors.Award::grade).toList();
        var frozen = new ArrayList<Seat>();
        for (int i = 0; i < roster.size(); i++) {
            UUID id = roster.get(i);
            if (!results.entries().get(i).ai()) humans.add(id);
            frozen.add(of(id).seat(id, known, interrupted?List.of():awards.get(i).titles()));
        }
        seats = List.copyOf(frozen);
        var log = new ArrayList<Event>();
        for (var e : timeline) {
            log.add(new Event(e.second, e.kind, e.actor == null ? -1 : roster.indexOf(e.actor),
                    e.victim == null ? -1 : roster.indexOf(e.victim), e.helpers.stream().map(roster::indexOf).toList(),
                    e.x, e.z, e.source, e.gold));
        }
        log.add(new Event(results.durationSeconds(), Kind.END, -1, -1, List.of(), 0, 0, "", -1));
        events = List.copyOf(log);
        stats.clear();
        timeline.clear();
    }

    public MatchReportPayload forPlayer(UUID player) {
        if (!humans.contains(player)) return null;
        for (int i = 0; i < seats.size(); i++) if (seats.get(i).id().equals(player))
            return new MatchReportPayload(round, sheetHash, arena, i, grades.get(i), seats, events, truncated);
        return null;
    }

    public void send(ServerPlayer player) {
        var payload = forPlayer(player.getUUID());
        if (payload != null) Packets.sendToPlayer(player, payload);
    }

    /** Repeated votes never produce a second notification. */
    public boolean accept(UUID voter, Praise vote) {
        return vote.validKind() && vote.round().equals(round) && !vote.target().equals(voter)
                && humans.contains(voter) && humans.contains(vote.target())
                && likes.computeIfAbsent(voter, ignored -> new HashSet<>()).add(vote.target());
    }

    private void praise(ServerPlayer voter, Praise vote) {
        if (!accept(voter.getUUID(), vote)) return;
        Packets.sendToPlayer(voter, vote);
        var target = voter.level().getServer().getPlayerList().getPlayer(vote.target());
        if (target != null && ModState.isActiveFor(target)) target.sendSystemMessage(
                Component.translatable("screen.myriad.report.commended", voter.getName(),
                        Component.translatable("screen.myriad.report.vote" + vote.kind())));
    }
}
