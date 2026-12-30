package com.myriad.game.ai;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.myriad.Myriad;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

/**
 * Lightweight, zero-interference full-match AI telemetry collector for 3v3 exhibition & playtest analysis.
 *
 * <p>Tracks per-seat combat actions, skill accept/reject ratios, stance/directive distribution,
 * oscillation counts, fountain recovery time, stuck/stall indicators, periodic 10-second timeline
 * snapshots, and full end-of-match statistics. File export is enabled explicitly (e.g. via
 * {@code /myriad ai spectate}) so headless tests remain clean.
 */
public final class AiMatchTelemetry {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Gson COMPACT_GSON = new Gson();
    private static final long TIMELINE_INTERVAL_TICKS = 200L; // 10 seconds

    private static boolean fileExportEnabled = false;
    private static UUID currentMatchId;
    private static String scenarioId;
    private static String sourceId;
    private static String budgetProfile;
    private static String matchTempo;
    private static Long experimentSeed;
    private static long matchStartTick = -1L;
    private static long lastTimelineTick = -1L;
    private static Path activeSummaryPath;
    private static Path activeTimelinePath;
    private static final Map<UUID, SeatTelemetry> SEATS = new LinkedHashMap<>();

    /** One paid monster, not a macro assignment. Times use the server's combat clock. */
    private static final class WingKill {
        final String point, type, size;
        final long tick;
        final int gold, xp;
        String outcome = "pending";
        long outcomeTick = -1;

        WingKill(String point, MonsterType type, long tick, int gold, int xp) {
            this.point = point == null ? "" : point;
            this.type = type.getId();
            this.size = type.isSmallMonster() ? "small" : "medium";
            this.tick = tick;
            this.gold = gold;
            this.xp = xp;
        }
    }

    private static final class CampActivity {
        int trips, hits, receipts;
        long firstHit = -1, lastHit = -1;
        double damage;
        final Map<String, Integer> exits = new LinkedHashMap<>();
    }

    private static final class Raid {
        final String point;
        final long start;
        long arrival = -1, sight = -1, permit = -1, firstHit = -1, receipt = -1, end = -1;
        int gold, xp;
        String next, decision;
        Raid(String point, long start) { this.point = point; this.start = start; }
    }

    private static final class SeatTelemetry {
        final int seatIndex;
        String displayName;
        final String faction;
        final String difficulty;
        final AiStatAssist assist;
        String hero = "";
        String buildName = "";

        int aliveTicks;
        int wingHits, wingGold, wingXp;
        final Map<String, CampActivity> campActivity = new LinkedHashMap<>();
        String previousCamp;
        int campAimTicks;
        final Map<String, Double> heroDamageCells = new LinkedHashMap<>();
        final Map<String, Integer> macroReasons = new LinkedHashMap<>();
        CampActivity site(String id) { return campActivity.computeIfAbsent(id, ignored -> new CampActivity()); }
        final Map<String, Integer> raidDecisions = new LinkedHashMap<>();
        int raidStarts, raidArrivals, raidConfirmations, raidHits, raidKills, raidGold, raidXp;
        boolean raiding, reached, confirmed;
        Raid raid;
        final List<Raid> raids = new ArrayList<>();
        int brushEntries, brushInsideTicks;
        String lastBrush;
        long firstWingHitTick = -1;
        double wingDamage;
        final Map<String, Integer> wingKills = new LinkedHashMap<>();
        final List<WingKill> wingEvents = new ArrayList<>();
        List<Vec3> wingLane;
        int deadTicks;
        int inFountainTicks;
        int fountainRecoveryTicks;
        int fountainLatchEntries;
        boolean wasRecovering;
        int stuckStage1Ticks;
        int stuckStage2Ticks;
        int stuckStage3Ticks;
        int lowMotionAliveTicks;
        int lowMotionCombatTicks;
        int lowMotionReturnTicks;
        int stationaryNoCombatTicks;
        int stationaryRunTicks;
        int longestStationaryNoCombatTicks;
        double windowTravel;
        boolean windowCombat;
        final Map<String, Integer> stationaryStances = new LinkedHashMap<>();
        double distanceTraveled;
        Vec3 lastPos;
        Vec3 motionWindowAnchor;
        long motionWindowTick = -1L;

        String lastStance = "";
        int stanceTransitions;
        long lastStanceChange;
        String precedingStance = "";
        int rapidReversals;
        UUID lastFocus;
        long lastFocusTick;
        int targetSwitches;
        int visibleCombatTicks;
        int observationCount;
        long totalObservationAge;
        boolean wasRecalling;
        int recallCompleted;
        final Map<String, Integer> stanceTicks = new LinkedHashMap<>();
        final Map<String, Integer> directiveTicks = new LinkedHashMap<>();
        int scoutInvadeTicks, invadeTicks, nearInvadedCampTicks, brushHoldTicks, concealedRetreatTicks, wardsPlaced, pressureShots;

        int basicAccepted;
        int basicRejected;
        final int[] skillAccepted = new int[4];
        final int[] skillRejected = new int[4];
        int placementConfirmed;
        int placementCancelled;
        int recallStarted;
        int suppliesBought;
        int suppliesUsed;
        int attributesBought;
        int skillsLearned;
        final Map<String, Integer> rejectReasons = new LinkedHashMap<>();

        SeatTelemetry(MatchSeat seat) {
            this.seatIndex = seat.seatIndex();
            this.displayName = seat.displayName();
            this.faction = seat.faction().getName();
            this.difficulty = seat.difficulty() == null ? "" : seat.difficulty().id();
            this.assist = seat.statAssist();
        }
    }

    // Isolated six-bot instrumentation for the field comparison only. Never
    // consult this trace in decisions, packets or the periodic live report.
    private static final List<String> fieldTrace = new ArrayList<>();
    private static final Map<String, Long> DECISIONS = new LinkedHashMap<>();

    public static void trialDecision(String label) {
        if (fieldEnabled()) DECISIONS.merge(label, 1L, Long::sum);
    }

    private static final boolean FIELD = Boolean.getBoolean("myriad.fieldTrace");

    public static boolean fieldEnabled() {
        return FIELD && fileExportEnabled && SEATS.size() == 6;
    }

    public static void fieldMinion(long now, String faction, int wave, Vec3 at, int paid) {
        if (fieldEnabled()) fieldTrace.add("minion," + GameManager.get().getMatchElapsedTicks(now) + ","
                + faction + "," + wave + "," + at.x + "," + at.z + "," + paid);
    }

    public static void fieldCamp(String kind, long now, String point, UUID actor, float amount) {
        if (!fieldEnabled() || point == null) return;
        var st = actor == null ? null : SEATS.get(actor);
        fieldTrace.add(kind + "," + GameManager.get().getMatchElapsedTicks(now) + "," + point
                + "," + (st == null ? -1 : st.seatIndex) + "," + amount);
    }

    public static void fieldDuel(long now, UUID attacker, UUID victim, Vec3 start, Vec3 end, float amount) {
        if (!fieldEnabled()) return;
        var a = SEATS.get(attacker);
        var v = SEATS.get(victim);
        if (a != null && v != null)
            fieldTrace.add("fight," + GameManager.get().getMatchElapsedTicks(now) + "," + a.seatIndex
                    + "," + v.seatIndex + "," + start.x + "," + start.z + "," + end.x + "," + end.z + "," + amount);
    }

    private AiMatchTelemetry() {}

    public static void setFileExportEnabled(boolean enabled) {
        fileExportEnabled = enabled;
    }

    public static boolean isFileExportEnabled() {
        return fileExportEnabled;
    }

    public static Path activeSummaryPath() {
        return activeSummaryPath;
    }

    public static Path activeTimelinePath() {
        return activeTimelinePath;
    }

    public static void beginMatch(UUID matchId, List<MatchSeat> seats) {
        SEATS.clear();
        fieldTrace.clear();
        DECISIONS.clear();
        AiSchedulerBudget.resetTelemetry();
        currentMatchId = matchId;
        scenarioId = "live";
        sourceId = null;
        budgetProfile = null;
        matchTempo = null;
        experimentSeed = null;
        matchStartTick = -1L;
        lastTimelineTick = -1L;
        activeSummaryPath = null;
        activeTimelinePath = null;
        if (seats == null) return;
        for (MatchSeat seat : seats) {
            if (seat.isAi()) {
                SEATS.put(seat.playerId(), new SeatTelemetry(seat));
            }
        }
    }

    /** Labels an already started controlled experiment. Never changes gameplay or the server RNG. */
    public static void labelExperiment(String scenario, long seed, String source) {
        scenarioId = scenario;
        experimentSeed = seed;
        sourceId = source;
    }

    /** Metadata only. A synthetic load trace must remain identifiable after copying a raw report. */
    public static void labelBudgetExperiment(String profile) {
        budgetProfile = profile;
    }

    /** Read-only accepted action counters for a seat, without enabling disk export. */
    public record Actions(int skillsLearned, int attributesBought, int basics, int skills) {}

    public static Actions actions(UUID id) {
        var st = SEATS.get(id);
        if (st == null) return new Actions(0, 0, 0, 0);
        int casts = 0;
        for (int accepted : st.skillAccepted) casts += accepted;
        return new Actions(st.skillsLearned, st.attributesBought, st.basicAccepted, casts);
    }

    private static SeatTelemetry wingSeat(AiHeroPlayer ai, MonsterType type) {
        if (type == null || !(type.isSmallMonster() || type.isMediumMonster())
                || !AiMatchRuntime.isRegisteredAiForCurrentMatch(ai)
                || GameManager.get().getPhase() != GameManager.Phase.PLAYING) return null;
        return SEATS.get(ai.getUUID());
    }

    /** One sample per team planning pass, attributed to the reporting seat, not all three bots. */
    public static void raidDecision(MatchSeat reporter, String reason) {
        var stats = SEATS.get(reporter.playerId());
        if (stats != null && fileExportEnabled) stats.raidDecisions.merge(reason, 1, Integer::sum);
    }

    /** Victim's four-block cell at damage resolution. Export only, no
     * live map, individual positions or combat information fed to decisions. */
    public static void recordHeroHit(UUID attacker, Vec3 victim, float damage) {
        if (!fileExportEnabled) return;
        var st = SEATS.get(attacker);
        if (st == null) return;
        String cell = (int) Math.floor(victim.x / 4) + "," + (int) Math.floor(victim.z / 4);
        st.heroDamageCells.merge(cell, (double) damage, Double::sum);
    }

    public static void recordCampHit(AiHeroPlayer ai, MonsterType type, String point, float actual) {
        if (actual > 0) fieldCamp("hit", ai.level().getGameTime(), point, ai.getUUID(), actual);
        var st = wingSeat(ai, type);
        if (st == null || actual <= 0) return;
        if (st.firstWingHitTick < 0) st.firstWingHitTick = GameManager.get().getMatchElapsedTicks(ai.level().getGameTime());
        st.wingHits++;
        if (point != null && fileExportEnabled) {
            var site = st.site(point);
            site.hits++;
            site.damage += actual;
            site.lastHit = GameManager.get().getMatchElapsedTicks(ai.level().getGameTime());
            if (site.firstHit == -1) site.firstHit = site.lastHit;
        }
        if (st.raiding && st.confirmed && point != null && point.equals(st.raid.point)) {
            st.raidHits++;
            if (st.raid.firstHit == -1)
                st.raid.firstHit = GameManager.get().getMatchElapsedTicks(ai.level().getGameTime());
        }
        st.wingDamage += actual;
    }

    public static void recordCampReward(AiHeroPlayer ai, String point, MonsterType type, int gold,
            PlayerData data, int levelBefore, int xpBefore) {
        var st = wingSeat(ai, type);
        if (st == null) return;
        // Read the actual receipt, including stat assist and any XP consumed by level-ups.
        int xp = data.getXp() - xpBefore;
        for (int level = levelBefore; level < data.getLevel(); level++) xp += LevelSystem.xpToNext(level);
        st.wingKills.merge(type.getId(), 1, Integer::sum);
        st.wingGold += gold;
        if (point != null && fileExportEnabled) st.site(point).receipts++;
        st.wingXp += xp;
        if (point != null && st.raid != null && point.equals(st.raid.point) && st.raid.receipt == -1
                && st.raid.firstHit >= 0 && (st.raiding || GameManager.get().getMatchElapsedTicks(ai.level().getGameTime()) - st.raid.end <= 20)) {
            st.raid.receipt = GameManager.get().getMatchElapsedTicks(ai.level().getGameTime());
            st.raid.gold = gold;
            st.raid.xp = xp;
            st.raidKills++;
            st.raidGold += gold;
            st.raidXp += xp;
        }
        if (!fileExportEnabled) return;
        var gm = GameManager.get();
        if (st.wingLane == null) {
            st.wingLane = LaneSystem.orderedPath(LaneSystem.Lane.MID, gm.factionOf(ai)).stream()
                    .map(Vec3::atBottomCenterOf).toList();
        }
        st.wingEvents.add(new WingKill(point, type, gm.getMatchElapsedTicks(ai.level().getGameTime()), gold, xp));
    }

    private static void observeWingReturn(SeatTelemetry st, AiHeroPlayer ai, boolean alive, boolean atBase, long now) {
        if (st.wingEvents.isEmpty() || st.wingEvents.getLast().outcomeTick >= 0) return;
        String outcome;
        if (!alive) outcome = "death";
        else if (atBase) outcome = "fountain";
        else if (st.wingLane.size() >= 2 && AiMacroPlanner.distanceToLane(st.wingLane, ai.position()) < 12) outcome = "lane";
        else return;
        // A double camp can have two receipts and a single return. Death or a recall ends the trip.
        long elapsed = GameManager.get().getMatchElapsedTicks(now);
        for (int i = st.wingEvents.size() - 1; i >= 0; i--) {
            var event = st.wingEvents.get(i);
            if (event.outcomeTick >= 0) break;
            event.outcome = outcome;
            event.outcomeTick = elapsed;
        }
    }

    public static void recordPressureShot(UUID playerId) {
        var st = SEATS.get(playerId);
        if (st != null) st.pressureShots++;
    }

    public static void recordAction(UUID playerId, String kind, int slot, boolean accepted, String reason) {
        SeatTelemetry st = SEATS.get(playerId);
        if (st == null) return;
        if (accepted && (kind.equals("basic") || kind.equals("skill") || kind.equals("placement_confirm"))) {
            st.windowCombat = true;
        }
        switch (kind) {
            case "basic" -> {
                if (accepted) st.basicAccepted++;
                else st.basicRejected++;
            }
            case "skill" -> {
                if (slot >= 0 && slot < 4) {
                    if (accepted) st.skillAccepted[slot]++;
                    else st.skillRejected[slot]++;
                }
            }
            case "placement_confirm" -> {
                if (accepted) st.placementConfirmed++;
            }
            case "placement_cancel" -> {
                if (accepted) st.placementCancelled++;
            }
            case "recall" -> {
                if (accepted) st.recallStarted++;
            }
            case "supply_buy" -> {
                if (accepted) st.suppliesBought++;
            }
            case "supply_use" -> {
                if (accepted) st.suppliesUsed++;
                if (accepted && slot == UseSupplyPayload.ITEM_SCOUT_TOTEM) st.wardsPlaced++;
            }
            case "attr_buy" -> {
                if (accepted) st.attributesBought++;
            }
            case "skill_learn" -> {
                if (accepted) st.skillsLearned++;
            }
            default -> { }
        }
        if (!accepted && reason != null && !reason.isBlank()) {
            st.rejectReasons.merge(kind + ":" + reason, 1, Integer::sum);
        }
    }

    public static void sampleTick(MinecraftServer server, GameManager gm, long now) {
        if (server == null || gm == null || gm.getPhase() != GameManager.Phase.PLAYING || SEATS.isEmpty()) {
            return;
        }
        if (matchStartTick < 0L) {
            matchStartTick = now;
            // finishMatch runs after ENDED, when combatTempo() has reverted to its default.
            matchTempo = GameManager.combatTempo().name();
            lastTimelineTick = now - TIMELINE_INTERVAL_TICKS;
            if (fileExportEnabled) initExportPaths(server);
        }

        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            SeatTelemetry st = SEATS.get(ai.getUUID());
            if (st == null) continue;
            PlayerData data = PlayerDataProvider.get(ai);
            if (data != null && data.getCharacterId() != null && !data.getCharacterId().isBlank()) {
                st.hero = data.getCharacterId();
            }
            MatchSeat latestSeat = AiMatchRuntime.seat(ai.getUUID());
            if (latestSeat != null && latestSeat.displayName() != null && !latestSeat.displayName().isBlank()) {
                st.displayName = latestSeat.displayName();
            }

            boolean alive = ai.isAlive() && !ai.isSpectator() && !HeroRespawnSystem.isWaiting(ai);
            boolean atBase = alive && com.myriad.game.BaseRules.canBuySupplies(ai);
            if (fileExportEnabled) observeWingReturn(st, ai, alive, atBase, now);
            if (!alive) {
                st.deadTicks++;
                st.lastBrush = null;
                st.wasRecalling = false;
                st.lastFocus = null;
                st.precedingStance = st.lastStance = "";
                st.lastPos = null;
                st.motionWindowAnchor = null;
                st.windowCombat = false;
                st.stationaryRunTicks = 0;
                st.windowTravel = 0;
                continue;
            }
            st.aliveTicks++;
            // Count physical entries separately from an ambush order or a
            // concealed retreat. No position or brush ID leaves telemetry.
            String brush = VisionSystem.brushAt(ai.position());
            if (brush != null) {
                if (!brush.equals(st.lastBrush)) st.brushEntries++;
                st.brushInsideTicks++;
            }
            st.lastBrush = brush;
            boolean recalling = RecallSystem.isChanneling(ai);
            if (atBase) {
                st.inFountainTicks++;
                if (st.wasRecalling && !recalling) st.recallCompleted++;
            }
            st.wasRecalling = recalling;

            Vec3 pos = ai.position();
            if (st.lastPos != null) {
                double step = pos.distanceTo(st.lastPos);
                if (step < 15.0) st.distanceTraveled += step;
                st.windowTravel += step;
            }
            st.lastPos = pos;

            if (st.motionWindowAnchor == null) {
                st.motionWindowAnchor = pos;
                st.motionWindowTick = now;
            } else if (now - st.motionWindowTick >= 20L) {
                if (pos.distanceToSqr(st.motionWindowAnchor) < 0.04
                        && !atBase && !recalling) {
                    st.lowMotionAliveTicks += 20;
                    // Net displacement alone counts a dodge back to the start as standing still.
                    // The three buckets are disjoint. A quiet window can still be a deliberate hold.
                    if (st.windowCombat) {
                        st.lowMotionCombatTicks += 20;
                        st.stationaryRunTicks = 0;
                    } else if (st.windowTravel >= 0.5) {
                        st.lowMotionReturnTicks += 20;
                        st.stationaryRunTicks = 0;
                    } else {
                        st.stationaryNoCombatTicks += 20;
                        st.stationaryRunTicks += 20;
                        st.longestStationaryNoCombatTicks =
                                Math.max(st.longestStationaryNoCombatTicks, st.stationaryRunTicks);
                        st.stationaryStances.merge(st.lastStance, 20, Integer::sum);
                    }
                } else {
                    st.stationaryRunTicks = 0;
                }
                st.windowCombat = false;
                st.windowTravel = 0;
                st.motionWindowAnchor = pos;
                st.motionWindowTick = now;
            }

            AiSeatController ctrl = AiMatchRuntime.controller(ai.getUUID());
            if (ctrl instanceof AiTacticalBrain brain) {
                var memory = brain.reactionBuffer();
                if (memory.latestAvailable() != null) {
                    st.observationCount++;
                    st.totalObservationAge += now - memory.latestAppliedObsTick();
                }
                AiMicroEngine.Decision dec = brain.lastMicroDecision();
                if (dec != null && dec.stance() != null) {
                    if (dec.protectConcealment()) st.concealedRetreatTicks++;
                    String stanceName = dec.stance().name();
                    st.stanceTicks.merge(stanceName, 1, Integer::sum);
                    if (!st.lastStance.isEmpty() && !st.lastStance.equals(stanceName)) {
                        st.stanceTransitions++;
                        if (now - st.lastStanceChange <= 10 && st.precedingStance.equals(stanceName)) {
                            st.rapidReversals++;
                        }
                        st.precedingStance = st.lastStance;
                        st.lastStanceChange = now;
                    }
                    st.lastStance = stanceName;
                    var focus = memory.trackedEnemy(dec.focusEnemyId());
                    if (focus != null && focus.isCurrentlyVisible() && focus.hasLineOfSight) {
                        st.visibleCombatTicks++;
                        if (st.lastFocus != null && now - st.lastFocusTick <= 20 && !st.lastFocus.equals(focus.id)) {
                            st.targetSwitches++;
                        }
                        st.lastFocus = focus.id;
                        st.lastFocusTick = now;
                    }
                }
                int stuck = brain.navigator().stuckStage();
                if (stuck == 1) st.stuckStage1Ticks++;
                else if (stuck == 2) st.stuckStage2Ticks++;
                else if (stuck >= 3) st.stuckStage3Ticks++;

                var macro = brain.macroAdvisor();
                if (macro instanceof AiMacroPlanner planner) {
                    if (fieldEnabled() && gm.getMatchElapsedTicks(now) % 10 == 0)
                        fieldTrace.add("pos," + gm.getMatchElapsedTicks(now) + "," + st.seatIndex + ","
                                + pos.x + "," + pos.z + "," + planner.lastPlan().directive().name() + ","
                                + planner.lastPlan().reason() + "," + (brush == null ? "-" : brush));
                    st.directiveTicks.merge(planner.lastPlan().directive().name(), 1, Integer::sum);
                    if (fileExportEnabled) st.macroReasons.merge(planner.lastPlan().reason(), 1, Integer::sum);
                    if (fileExportEnabled && !java.util.Objects.equals(st.previousCamp, planner.wingDestination())) {
                        if (st.previousCamp != null)
                            st.site(st.previousCamp).exits.merge(planner.lastPlan().reason(), 1, Integer::sum);
                        st.previousCamp = planner.wingDestination();
                        if (st.previousCamp != null) st.site(st.previousCamp).trips++;
                    }
                    boolean raiding = planner.scoutingCamp() || planner.invading();
                    String point = raiding ? planner.teamPlan().junglerCampId() : null;
                    long elapsed = gm.getMatchElapsedTicks(now);
                    if (st.raiding && !java.util.Objects.equals(st.raid.point, point)) {
                        st.raid.end = elapsed;
                        st.raid.next = planner.lastPlan().reason();
                        st.raid.decision = latestSeat == null ? "departed"
                                : com.myriad.game.ai.tactics.AiTeamCoordinator.raidReason(latestSeat.faction(), latestSeat.difficulty());
                        st.raiding = false;
                    }
                    if (raiding && !st.raiding) {
                        st.raid = new Raid(point, elapsed);
                        if (fileExportEnabled) st.raids.add(st.raid);
                        st.raidStarts++;
                        st.reached = st.confirmed = false;
                    }
                    st.raiding = raiding;
                    if (raiding && point != null && st.raid.sight < 0 && memory.latestAvailable() != null) {
                        for (var visible : memory.latestAvailable().camps()) {
                            if (visible.alive() && visible.entityId() != null && point.equals(visible.spawnPointId()))
                                st.raid.sight = elapsed;
                        }
                    }
                    if (raiding && !st.reached && pos.distanceToSqr(planner.lastPlan().goal()) < 2.5 * 2.5) {
                        st.raid.arrival = elapsed;
                        st.raidArrivals++;
                        st.reached = true;
                    }
                    if (planner.invading() && !planner.scoutingCamp() && !st.confirmed) {
                        st.raid.permit = elapsed;
                        st.raidConfirmations++;
                        st.confirmed = true;
                    }
                    if (planner.scoutingCamp()) st.scoutInvadeTicks++;
                    else if (planner.invading()) {
                        st.invadeTicks++;
                        if (pos.distanceToSqr(planner.lastPlan().goal()) <= 8 * 8) st.nearInvadedCampTicks++;
                    }
                    if (planner.holdingBrush() && brain.isLegitimatelyWaiting(ai, now)) st.brushHoldTicks++;
                    boolean rec = planner.isRecoveringToFountain();
                    if (rec) st.fountainRecoveryTicks++;
                    if (rec && !st.wasRecovering) st.fountainLatchEntries++;
                    st.wasRecovering = rec;
                }
                if (brain.heroPlugin() instanceof AiHeroCombatRouter router) {
                    if (fileExportEnabled && router.targetingCamp()) st.campAimTicks++;
                    st.buildName = router.buildName();
                }
            }
        }

        if (fileExportEnabled && now - lastTimelineTick >= TIMELINE_INTERVAL_TICKS) {
            lastTimelineTick = now;
            appendTimelineSnapshot(server, gm, now);
            writeSummaryFile(server, gm, null, "in_progress", now, false);
        }
    }

    public static void finishMatch(MinecraftServer server, GameManager gm, Faction winner, String endReason, long now) {
        if (server == null || gm == null || SEATS.isEmpty()) return;
        if (fileExportEnabled) {
            initExportPaths(server);
            appendTimelineSnapshot(server, gm, now);
            writeSummaryFile(server, gm, winner, endReason, now, true);
        }
    }

    public static Path writeLiveReport(MinecraftServer server, GameManager gm, long now) {
        if (server == null || gm == null || SEATS.isEmpty()) return null;
        if (gm.getPhase() != GameManager.Phase.PLAYING || !AiMatchRuntime.hasAiSeats()) return null;
        initExportPaths(server);
        writeSummaryFile(server, gm, null, "live_snapshot", now, false);
        return activeSummaryPath;
    }

    public static List<String> formatChatSummary(MinecraftServer server, GameManager gm, long now) {
        List<String> lines = new ArrayList<>();
        long elapsedSec = matchStartTick < 0L ? 0L : Math.max(0L, (now - matchStartTick) / 20L);
        var perf = AiSchedulerBudget.snapshotTelemetry();
        var load = AiSchedulerBudget.loadTelemetry();
        lines.add(String.format(java.util.Locale.ROOT,
                "[AI-Telemetry] %02d:%02d | phase=%s | %d AI P50=%.3fms P95=%.3fms P99=%.3fms | pressure=%d budget=%.2fms",
                elapsedSec / 60, elapsedSec % 60, gm.getPhase().name(), SEATS.size(),
                perf.p50Ms(), perf.p95Ms(), perf.p99Ms(), load.pressureLevel(),
                load.effectiveTickBudgetNanos() / 1_000_000.0));
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            UUID id = ai.getUUID();
            SeatTelemetry st = SEATS.get(id);
            PlayerData d = PlayerDataProvider.get(ai);
            if (st == null || d == null) continue;
            int totalSkillCasts = actions(id).skills();
            lines.add(String.format(java.util.Locale.ROOT,
                    "  [%s] %s (%s) Lv.%d K/D/A=%d/%d/%d Dmg=%d Taken=%d Heal=%d Gold=%d Casts=%d(%d/%d/%d/%d) Basic=%d/%d Stuck3=%dt",
                    st.faction, st.displayName, st.hero, d.getLevel(),
                    gm.killsOf(id), gm.deathsOf(id), gm.assistsOf(id),
                    gm.heroDamageOf(id), gm.damageTakenOf(id), gm.healingReceivedOf(id),
                    d.getMatchGoldEarned(), totalSkillCasts,
                    st.skillAccepted[0], st.skillAccepted[1], st.skillAccepted[2], st.skillAccepted[3],
                    st.basicAccepted, st.basicRejected, st.stuckStage3Ticks));
        }
        return lines;
    }

    private static void initExportPaths(MinecraftServer server) {
        if (activeSummaryPath != null && activeTimelinePath != null) return;
        try {
            Path dir = resolveTelemetryDir(server);
            Files.createDirectories(dir);
            String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            String shortId = currentMatchId == null ? "none" : currentMatchId.toString().substring(0, 8);
            activeSummaryPath = dir.resolve("match-" + stamp + "-" + shortId + "-summary.json");
            activeTimelinePath = dir.resolve("match-" + stamp + "-" + shortId + "-timeline.jsonl");
        } catch (Exception ex) {
            Myriad.LOGGER.warn("[ai-telemetry] failed to initialize output directory", ex);
        }
    }

    public static Path resolveTelemetryDir(MinecraftServer server) {
        Path base = server == null ? Path.of(".") : server.getServerDirectory();
        Path abs = base.toAbsolutePath().normalize();
        // If running inside repo/run-fabric-client or repo/run-fabric-server, write directly into repo/outputs/ai-telemetry!
        if (abs.getParent() != null && Files.exists(abs.getParent().resolve("gradle.properties"))) {
            return abs.getParent().resolve("outputs").resolve("ai-telemetry");
        }
        return abs.resolve("outputs").resolve("ai-telemetry");
    }

    private static void appendTimelineSnapshot(MinecraftServer server, GameManager gm, long now) {
        if (activeTimelinePath == null) return;
        try {
            Map<String, Object> snap = new LinkedHashMap<>();
            long elapsedTicks = matchStartTick < 0L ? 0L : Math.max(0L, now - matchStartTick);
            snap.put("tick", now);
            snap.put("elapsedSec", elapsedTicks / 20.0);
            snap.put("phase", gm.getPhase().name());
            writeBudget(snap);

            List<Map<String, Object>> structs = new ArrayList<>();
            for (var u : LaneSystem.activeUnitSnapshots()) {
                if ("TOWER".equals(u.kind()) || "CRYSTAL".equals(u.kind())) {
                    Map<String, Object> s = new LinkedHashMap<>();
                    s.put("kind", u.kind());
                    s.put("faction", u.faction().getName());
                    s.put("tier", u.tier());
                    s.put("hp", Math.round(u.health()));
                    s.put("maxHp", Math.round(u.maxHealth()));
                    structs.add(s);
                }
            }
            snap.put("structures", structs);

            List<Map<String, Object>> heroes = new ArrayList<>();
            for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
                UUID id = ai.getUUID();
                SeatTelemetry st = SEATS.get(id);
                PlayerData d = PlayerDataProvider.get(ai);
                if (st == null || d == null) continue;
                Map<String, Object> h = new LinkedHashMap<>();
                h.put("seat", st.seatIndex);
                h.put("faction", st.faction);
                h.put("hero", st.hero);
                h.put("alive", ai.isAlive() && !HeroRespawnSystem.isWaiting(ai));
                h.put("lv", d.getLevel());
                h.put("hpPct", Math.round(ai.getHealth() * 100.0 / Math.max(1.0, ai.getMaxHealth())));
                h.put("gold", d.getGold());
                h.put("totalGold", d.getMatchGoldEarned());
                h.put("k", gm.killsOf(id));
                h.put("d", gm.deathsOf(id));
                h.put("a", gm.assistsOf(id));
                h.put("dmg", gm.heroDamageOf(id));
                h.put("taken", gm.damageTakenOf(id));
                h.put("heal", gm.healingReceivedOf(id));
                h.put("x", Math.round(ai.getX() * 10.0) / 10.0);
                h.put("z", Math.round(ai.getZ() * 10.0) / 10.0);
                h.put("stance", st.lastStance);
                AiSeatController ctrl = AiMatchRuntime.controller(id);
                if (ctrl instanceof AiTacticalBrain brain && brain.macroAdvisor() instanceof AiMacroPlanner p) {
                    h.put("directive", p.lastPlan().directive().name());
                    h.put("recovering", p.isRecoveringToFountain());
                }
                heroes.add(h);
            }
            snap.put("heroes", heroes);
            Files.writeString(activeTimelinePath, COMPACT_GSON.toJson(snap) + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ex) {
            Myriad.LOGGER.warn("[ai-telemetry] failed to append timeline snapshot", ex);
        }
    }

    private static void writeBudget(Map<String, Object> record) {
        if (budgetProfile != null) record.put("budgetProfile", budgetProfile);
        record.put("aiBudget", AiSchedulerBudget.loadTelemetry());
    }

    private static void writeSummaryFile(
            MinecraftServer server, GameManager gm, Faction winner, String endReason, long now, boolean finalDump) {
        if (activeSummaryPath == null) return;
        try {
            Map<String, Object> root = new LinkedHashMap<>();
            long elapsedTicks = matchStartTick < 0L ? 0L : Math.max(0L, now - matchStartTick);
            root.put("matchId", currentMatchId == null ? "" : currentMatchId.toString());
            root.put("arenaId", MatchArena.active().id);
            root.put("scenarioId", scenarioId);
            if (experimentSeed != null) {
                root.put("seed", experimentSeed);
                String rulesHash = System.getProperty("myriad.rulesSha256");
                if (rulesHash != null) root.put("rulesSha256", rulesHash);
            }
            if (sourceId != null && !sourceId.isBlank()) root.put("sourceId", sourceId);
            root.put("final", finalDump);
            root.put("endReason", endReason);
            root.put("winner", winner == null ? "" : winner.getName());
            root.put("tempo", matchTempo);
            root.put("brushZones", VisionSystem.brushInfos().size());
            root.put("elapsedTicks", elapsedTicks);
            root.put("durationSeconds", elapsedTicks / 20.0);
            root.put("firstTowerTick", gm.firstTowerTick());
            root.put("crystalTick", gm.crystalTick());
            root.put("crabKills", gm.crabKillCount());
            root.put("timelinePath", activeTimelinePath == null ? "" : activeTimelinePath.toString());

            var perf = AiSchedulerBudget.snapshotTelemetry();
            Map<String, Object> perfMap = new LinkedHashMap<>();
            perfMap.put("samples", perf.samples());
            perfMap.put("p50Ms", perf.p50Ms());
            perfMap.put("p95Ms", perf.p95Ms());
            perfMap.put("p99Ms", perf.p99Ms());
            perfMap.put("maxMs", perf.maxMs());
            perfMap.put("degradedCalls", perf.degradedCalls());
            root.put("aiPerf", perfMap);
            root.put("matchAiPerf", AiSchedulerBudget.matchTelemetry());
            writeBudget(root);

            List<Map<String, Object>> structs = new ArrayList<>();
            for (var u : LaneSystem.activeUnitSnapshots()) {
                if ("TOWER".equals(u.kind()) || "CRYSTAL".equals(u.kind())) {
                    Map<String, Object> s = new LinkedHashMap<>();
                    s.put("kind", u.kind());
                    s.put("faction", u.faction().getName());
                    s.put("tier", u.tier());
                    s.put("hp", Math.round(u.health()));
                    s.put("maxHp", Math.round(u.maxHealth()));
                    structs.add(s);
                }
            }
            root.put("structures", structs);

            List<Map<String, Object>> seatsList = new ArrayList<>();
            for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
                UUID id = ai.getUUID();
                SeatTelemetry st = SEATS.get(id);
                PlayerData d = PlayerDataProvider.get(ai);
                if (st == null || d == null) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("seatIndex", st.seatIndex);
                m.put("displayName", st.displayName);
                m.put("faction", st.faction);
                m.put("difficulty", st.difficulty);
                m.put("assistPercent", Map.of("damage", st.assist.damagePercent(),
                        "tank", st.assist.tankinessPercent(), "income", st.assist.incomePercent()));
                m.put("hero", st.hero);
                m.put("buildName", st.buildName);
                m.put("level", d.getLevel());
                m.put("gold", d.getGold());
                m.put("totalGoldEarned", d.getMatchGoldEarned());
                m.put("kills", gm.killsOf(id));
                m.put("deaths", gm.deathsOf(id));
                m.put("assists", gm.assistsOf(id));
                m.put("heroDamage", gm.heroDamageOf(id));
                m.put("damageTaken", gm.damageTakenOf(id));
                m.put("healingReceived", gm.healingReceivedOf(id));
                m.put("skillsLearned", new LinkedHashMap<>(d.getSkillLevels()));
                Map<String, Integer> attrs = new LinkedHashMap<>();
                for (String key : com.myriad.character.FirstGroupGrowth.ATTRIBUTES) {
                    int r = d.firstGroupAttribute(key);
                    if (r > 0) attrs.put(key, r);
                }
                m.put("attributes", attrs);
                m.put("aliveTicks", st.aliveTicks);
                m.put("deadTicks", st.deadTicks);
                m.put("inFountainTicks", st.inFountainTicks);
                m.put("fountainRecoveryTicks", st.fountainRecoveryTicks);
                m.put("fountainLatchEntries", st.fountainLatchEntries);
                m.put("distanceTraveled", Math.round(st.distanceTraveled * 10.0) / 10.0);
                m.put("lowMotionAliveTicks", st.lowMotionAliveTicks);
                m.put("lowMotionCombatTicks", st.lowMotionCombatTicks);
                m.put("lowMotionReturnTicks", st.lowMotionReturnTicks);
                m.put("stationaryNoCombatTicks", st.stationaryNoCombatTicks);
                m.put("longestStationaryNoCombatTicks", st.longestStationaryNoCombatTicks);
                m.put("stationaryStances", st.stationaryStances);
                m.put("stuckStage1Ticks", st.stuckStage1Ticks);
                m.put("stuckStage2Ticks", st.stuckStage2Ticks);
                m.put("stuckStage3Ticks", st.stuckStage3Ticks);
                m.put("stanceTransitions", st.stanceTransitions);
                m.put("rapidStanceReversals", st.rapidReversals);
                m.put("visibleFocusTicks", st.visibleCombatTicks);
                m.put("targetSwitches", st.targetSwitches);
                m.put("observationAgeTicks", st.observationCount == 0 ? null
                        : (double) st.totalObservationAge / st.observationCount);
                m.put("stanceTicks", st.stanceTicks);
                m.put("directiveTicks", st.directiveTicks);
                if (fileExportEnabled) {
                    m.put("macroReasonTicks", st.macroReasons);
                    m.put("heroDamageCells", st.heroDamageCells);
                    m.put("campAimTicks", st.campAimTicks);
                    m.put("campActivity", st.campActivity);
                    m.put("raids", st.raids);
                }
                m.put("raidDecisions", st.raidDecisions);
                m.put("raidStarts", st.raidStarts);
                m.put("raidArrivals", st.raidArrivals);
                m.put("raidConfirmations", st.raidConfirmations);
                m.put("raidHits", st.raidHits);
                m.put("raidKills", st.raidKills);
                m.put("raidGold", st.raidGold);
                m.put("raidXp", st.raidXp);
                m.put("scoutInvadeTicks", st.scoutInvadeTicks);
                m.put("invadeTicks", st.invadeTicks);
                m.put("nearInvadedCampTicks", st.nearInvadedCampTicks);
                m.put("brushEntries", st.brushEntries);
                m.put("brushInsideTicks", st.brushInsideTicks);
                m.put("brushHoldTicks", st.brushHoldTicks);
                m.put("concealedRetreatTicks", st.concealedRetreatTicks);
                m.put("wardsPlaced", st.wardsPlaced);
                m.put("wingHits", st.wingHits);
                m.put("firstWingHitTick", st.firstWingHitTick);
                m.put("wingDamage", st.wingDamage);
                if (fileExportEnabled) m.put("wingEvents", st.wingEvents);
                m.put("wingKills", st.wingKills);
                m.put("wingGold", st.wingGold);
                m.put("wingXp", st.wingXp);
                m.put("pressureShots", st.pressureShots);
                if (AiMatchRuntime.controller(id) instanceof AiTacticalBrain brain) {
                    m.put("macroEvaluations", brain.macroEvaluations());
                    m.put("microEvaluations", brain.microEvaluations());
                    m.put("deferredMacros", brain.deferredMacros());
                    m.put("deferredMicros", brain.deferredMicros());
                }
                m.put("basicAccepted", st.basicAccepted);
                m.put("basicRejected", st.basicRejected);
                m.put("skillAccepted", st.skillAccepted);
                m.put("skillRejected", st.skillRejected);
                m.put("placementConfirmed", st.placementConfirmed);
                m.put("placementCancelled", st.placementCancelled);
                m.put("recallStarted", st.recallStarted);
                m.put("recallCompleted", st.recallCompleted);
                m.put("suppliesBought", st.suppliesBought);
                m.put("suppliesUsed", st.suppliesUsed);
                m.put("attributesBought", st.attributesBought);
                m.put("skillsLearnedCount", st.skillsLearned);
                // Top 8 rejection reasons for quick diagnosis.
                Map<String, Integer> topRejects = new LinkedHashMap<>();
                st.rejectReasons.entrySet().stream()
                        .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                        .limit(8)
                        .forEach(e -> topRejects.put(e.getKey(), e.getValue()));
                m.put("topRejectReasons", topRejects);
                seatsList.add(m);
            }
            root.put("seats", seatsList);
            if (finalDump && !fieldTrace.isEmpty()) {
                root.put("fieldTrace", fieldTrace);
                root.put("rotationChecks", DECISIONS);
                root.put("trialEconomy", com.myriad.game.arena.FieldTrial.ECONOMY);
                root.put("trialRotations", com.myriad.game.arena.FieldTrial.ROTATIONS);
            }

            String json = GSON.toJson(root);
            Files.writeString(activeSummaryPath, json);
            Path latest = activeSummaryPath.getParent().resolve("latest-summary.json");
            Files.writeString(latest, json);
        } catch (Exception ex) {
            Myriad.LOGGER.warn("[ai-telemetry] failed to write summary", ex);
        }
    }
}
