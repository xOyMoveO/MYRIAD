package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lobby.AiLobbyConfig;
import com.myriad.game.lobby.AiLobbyManager;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.PracticeLab;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.AiLobbyActionPayload;
import com.myriad.network.payload.AiLobbySnapshotPayload;
import java.util.List;
import java.util.Random;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Automated verification for #362:
 * - Solo 1-click start, unique custom pins, difficulty/assist scoping, "reset all auto"
 * - Multiplayer 15s voluntary AI-fill invite (1-5 humans, all legal splits, 6th player redirect)
 * - Free side switch 2s CD, RANDOM_BALANCED hiding/blocking switch & balanced split at lock
 * - 5s extension, 10s first-opposing-humans alert, 30s hard cap, last-5s switch lock with withdraw
 * - Stale invite token rejection, host 15s cancel cooldown vs non-host withdraw/disconnect
 * - Ready rosters compete by human count, readiness time and stable sequence (Q21).
 * - Only a confirmed roster may preempt a concurrent invite, and only overlap cancels it.
 * - Side-switch AI slot override preservation & team inheritance, human slot zero assist
 * - Training ground invite join/switch/withdraw and lock-failure rollback preserving queue & training
 */
public final class AiLobbyArbitrationChecks {
    private AiLobbyArbitrationChecks() {}

    public static void run(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            AiLobbyManager.setRngForTest(new Random(362L));

            testEligibilityAndSoloFlow(suite, server);
            testMultiplayerInviteSplitsTimersAndOverrides(suite, server);
            testExternalQueueFairnessAndShortHandedPriority(suite, server);
            testReadyRosterPriority(suite, server);
            testPendingConfirmation(suite, server);
            testPartyQueueIsolation(suite, server);
            testSixthPlayerPreemptionAndTrainingRollback(suite, server);
            testDeadlineInput(suite, server);

            helper.succeed();
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            AiLobbyManager.setSoloModeOverrideForTest(null);
            AiLobbyManager.setRouteReadyOverrideForTest(null);
            AiLobbyManager.setRngForTest(null);
            AiLobbyManager.clear();
            AiMatchRuntime.cleanup(server);
            if (GameManager.get() != null) {
                GameManager.get().resetToLobby(server, false);
            }
            QueueLobby.reset(server);
            suite.removePlayers();
        }
    }

    private static void testDeadlineInput(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        var host = suite.player(1);
        var guest = suite.player(2);
        suite.receive(host, new AiLobbyActionPayload("invite_create", 0, "manual", ""));
        long token = AiLobbyManager.activeInviteToken();
        suite.check(token > 0 && AiLobbyManager.snapshot(guest).canJoinInvite(), "live deadline fixture");
        suite.clock(server.overworld().getGameTime() + AiLobbyManager.INVITE_INITIAL_TICKS);
        suite.check(!AiLobbyManager.snapshot(guest).canJoinInvite(), "no zero-second join");
        suite.receive(guest, new AiLobbyActionPayload("invite_join", token, "", ""));
        suite.check(!AiLobbyManager.isInActiveInvite(guest.getUUID())
                && !GameManager.get().isParticipant(guest.getUUID()), "deadline packet cannot revive expired invite");
    }

    private static void tick(ArenaFixtureChecks.Suite suite, int n) {
        long now = suite.server.overworld().getGameTime();
        for (int i = 0; i < n; i++) {
            now++;
            suite.clock(now);
            QueueLobby.tick(suite.server);
            GameManager.get().tick(suite.server, now);
        }
    }

    private static void resetArena(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        AiLobbyManager.setSoloModeOverrideForTest(null);
        AiLobbyManager.setRouteReadyOverrideForTest(null);
        AiLobbyManager.clear();
        AiMatchRuntime.cleanup(server);
        if (GameManager.get() != null) {
            GameManager.get().resetToLobby(server, false);
        }
        QueueLobby.reset(server);
        suite.removePlayers();
        suite.command("myriad mod on");
        suite.command("myriad arena 3v3");
        tick(suite, 2);
    }

    private static void testEligibilityAndSoloFlow(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        resetArena(suite, server);
        ServerPlayer p1 = suite.player(1);
        AiLobbyManager.setSoloModeOverrideForTest(true);

        // 1. 5v5 disables AI entry only; pure 5v5 queue still works.
        suite.command("myriad arena 5v5");
        tick(suite, 1);
        AiLobbySnapshotPayload snap5v5 = AiLobbyManager.snapshot(p1);
        suite.check(!snap5v5.aiAvailable() && "mode_not_3v3".equals(snap5v5.aiUnavailableReason()),
                "5v5 disables AI entry with explicit mode_not_3v3 reason");
        suite.check(!AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_start", 0L, "", "")),
                "solo_start rejected in 5v5");
        var lobby5v5 = QueueLobby.snapshot(p1);
        QueueLobby.handle(p1, new LobbyNetworking.Action("join", "", lobby5v5.queueToken()));
        suite.check(QueueLobby.pureQueueCount(MatchArena.Mode.RIFT) == 1,
                "pure 5v5 queue remains unaffected when AI entry is disabled");
        QueueLobby.handle(p1, new LobbyNetworking.Action("leave", "", QueueLobby.snapshot(p1).queueToken()));

        // 2. AI-specific route failure disables AI entry only; pure 3v3 queue remains usable.
        suite.command("myriad arena 3v3");
        tick(suite, 1);
        AiLobbyManager.setRouteReadyOverrideForTest(false);
        AiLobbySnapshotPayload snapNoRoute = AiLobbyManager.snapshot(p1);
        suite.check(!snapNoRoute.aiAvailable() && "ai_route_missing".equals(snapNoRoute.aiUnavailableReason()),
                "missing AI route reports ai_route_missing");
        suite.check(!AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_start", 0L, "", "")),
                "solo_start rejected when AI route missing");
        QueueLobby.handle(p1, new LobbyNetworking.Action("join", "", QueueLobby.snapshot(p1).queueToken()));
        suite.check(QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) == 1,
                "pure 3v3 queue remains open when AI-specific route check fails");
        QueueLobby.handle(p1, new LobbyNetworking.Action("leave", "", QueueLobby.snapshot(p1).queueToken()));
        AiLobbyManager.setRouteReadyOverrideForTest(null);

        // 3. Solo custom config validation: duplicate pin, out-of-pool pin, illegal assist step/range rejected.
        AiLobbyConfig dupPin = AiLobbyConfig.defaults()
                .setSlotPinnedRole(1, CharacterType.QINGLUO.getId())
                .setSlotPinnedRole(2, CharacterType.QINGLUO.getId());
        suite.check(!AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_update", 0L, "", dupPin.toJsonString())),
                "duplicate solo pinned role rejected");

        for (var hero : com.myriad.game.ai.AiHeroPool.POOL) {
            var config = AiLobbyConfig.defaults().setSlotPinnedRole(3, hero.getId());
            suite.check(config.validate(true).valid() && !config.validate(false).valid(),
                    "only solo seats allow a pin for " + hero);
        }
        AiLobbyConfig outOfPool = AiLobbyConfig.defaults().setSlotPinnedRole(3, "unknown_hero");
        suite.check(!AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_update", 0L, "", outOfPool.toJsonString())),
                "out-of-pool hero pin rejected");

        String illegalStepJson = "{\"gDiff\":\"normal\",\"gAssist\":{\"d\":103,\"t\":100,\"e\":100}}";
        suite.check(!AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_update", 0L, "", illegalStepJson)),
                "non-5% assist step rejected");
        String illegalRangeJson = "{\"gDiff\":\"normal\",\"gAssist\":{\"d\":250,\"t\":100,\"e\":100}}";
        suite.check(!AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_update", 0L, "", illegalRangeJson)),
                "out-of-range assist rejected");

        // 4. Valid solo custom config + Reset All Auto + Custom Solo Start.
        AiLobbyConfig custom = AiLobbyConfig.defaults()
                .setGlobalDifficulty(AiDifficulty.NORMAL)
                .setTeamDifficulty(false, AiDifficulty.EASY)
                .setSlotDifficulty(3, AiDifficulty.HARD)
                .setSlotPinnedRole(1, CharacterType.QINGLUO.getId())
                .setSlotPinnedRole(3, CharacterType.LUOXIA.getId())
                .setSlotAssist(3, new AiStatAssist(120, 110, 105));
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_update", 0L, "", custom.toJsonString())),
                "valid custom solo config accepted");
        suite.check(AiLobbyManager.soloConfigOf(p1.getUUID()).slotPinnedRole(3).equals("luoxia"),
                "solo pin persisted");

        // Test reset all auto clears pins & per-team/per-slot difficulty.
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_reset_auto", 0L, "", "")),
                "solo_reset_auto succeeds");
        AiLobbyConfig afterReset = AiLobbyManager.soloConfigOf(p1.getUUID());
        suite.check(afterReset.slotPinnedRole(1).isEmpty() && afterReset.slotPinnedRole(3).isEmpty()
                        && afterReset.slotDifficulty(3) == null && afterReset.betaDifficulty() == null,
                "reset_all_auto clears pins and per-seat/per-team difficulty");

        // Start solo match with custom config directly.
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_start", 0L, "", custom.toJsonString())),
                "solo_start atomically locks 1 human + 5 AI match");
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PICKING,
                "solo_start enters PICKING phase");
        suite.check(AiMatchRuntime.humanSeats().size() == 1 && AiMatchRuntime.aiSeats().size() == 5,
                "solo_start registers 1 human and 5 AI seats");
        MatchSeat humanSeat = AiMatchRuntime.seat(p1.getUUID());
        suite.check(humanSeat != null && humanSeat.isHuman() && humanSeat.statAssist().isDefault(),
                "human seat has default 100% assist");
        long hardPinnedCount = AiMatchRuntime.aiSeats().stream()
                .filter(s -> "luoxia".equals(s.pinnedCharacterId())
                        && s.difficulty() == AiDifficulty.HARD
                        && s.statAssist().damagePercent() == 120)
                .count();
        suite.check(hardPinnedCount == 1, "per-slot pin, difficulty, and assist propagated to locked MatchSeat");

        // Occupied arena snapshot discloses "1 真人 + 5 AI" and phase.
        AiLobbySnapshotPayload occSnap = AiLobbyManager.snapshot(p1);
        suite.check(occSnap.activeMatchHumans() == 1 && occSnap.activeMatchAis() == 5
                        && "PICKING".equals(occSnap.activeMatchPhase()),
                "occupied snapshot discloses 1 human + 5 AI and PICKING phase");
    }

    private static void testMultiplayerInviteSplitsTimersAndOverrides(
            ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        ServerPlayer p1 = suite.player(1);
        ServerPlayer p2 = suite.player(2);
        ServerPlayer p3 = suite.player(3);
        ServerPlayer p4 = suite.player(4);
        ServerPlayer p5 = suite.player(5);
        ServerPlayer p6 = suite.player(6);

        // Multiplayer rejects hero pinning.
        AiLobbyConfig withPin = AiLobbyConfig.defaults().setSlotPinnedRole(1, CharacterType.CHIXIAO.getId());
        suite.check(!AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_create", 0L, "manual", withPin.toJsonString())),
                "multiplayer invite rejects pinned AI hero");

        // Create invite with team + per-slot difficulty/assist overrides.
        AiLobbyConfig mpCfg = AiLobbyConfig.defaults()
                .setGlobalDifficulty(AiDifficulty.NORMAL)
                .setTeamDifficulty(true, AiDifficulty.EASY)
                .setTeamDifficulty(false, AiDifficulty.HARD)
                .setTeamAssist(true, new AiStatAssist(90, 95, 100))
                .setTeamAssist(false, new AiStatAssist(125, 115, 110))
                .setSlotDifficulty(2, AiDifficulty.HARD)
                .setSlotAssist(2, new AiStatAssist(140, 100, 100))
                .setSlotDifficulty(5, AiDifficulty.EASY);
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_create", 0L, "manual", mpCfg.toJsonString())),
                "multiplayer invite created by host p1");
        long token = AiLobbyManager.activeInviteToken();
        suite.check(token > 0 && AiLobbyManager.isInviteActive(), "invite active with valid token");

        // Stale token rejected.
        suite.check(!AiLobbyManager.handle(p2, new AiLobbyActionPayload("invite_join", token - 1, "", "")),
                "stale inviteToken rejected on join");

        // p2 joins Alpha (should take slot 1, preserving slot 2's custom override!).
        suite.check(AiLobbyManager.handle(p2, new AiLobbyActionPayload("invite_join", token, "", "")),
                "p2 joins Alpha");
        AiLobbySnapshotPayload s2 = AiLobbyManager.snapshot(p2);
        suite.check(s2.slots().get(0).human() && s2.slots().get(1).human() && !s2.slots().get(2).human()
                        && s2.slots().get(2).hasSlotOverride() && "hard".equals(s2.slots().get(2).effectiveDifficulty()),
                "join prefers un-customized slot and preserves slot 2 custom AI override");
        suite.check(!s2.opposingHumansAlert(), "same-team 2+0 does not trigger opposing-humans alert");

        // p2 switches to Beta -> first opposing humans triggers alert & extends to >= 10s, plus 2s switch CD.
        tick(suite, 240); // 12s elapsed -> 3s left before switch
        suite.check(AiLobbyManager.handle(p2, new AiLobbyActionPayload("invite_switch", token, "", "")),
                "p2 switches to Beta (1v1)");
        AiLobbySnapshotPayload afterSwitch = AiLobbyManager.snapshot(p2);
        suite.check(afterSwitch.opposingHumansAlert(), "first opposing humans triggers alert");
        suite.check(afterSwitch.remainingSeconds() >= 10, "first opposing humans extends countdown to >= 10s");
        suite.check(afterSwitch.switchCooldownSeconds() >= 1, "2s switch cooldown active");
        // Newly vacated slot 1 inherits Alpha team config (EASY, 90/95/100); slot 5 override preserved.
        suite.check(!afterSwitch.slots().get(1).human()
                        && "easy".equals(afterSwitch.slots().get(1).effectiveDifficulty())
                        && afterSwitch.slots().get(1).damagePercent() == 90
                        && !afterSwitch.slots().get(5).human()
                        && afterSwitch.slots().get(5).hasSlotOverride(),
                "vacated AI slot inherits team config while other team slot override preserved");
        // Immediate switch again rejected by 2s CD.
        suite.check(!AiLobbyManager.handle(p2, new AiLobbyActionPayload("invite_switch", token, "", "")),
                "switch rejected during 2s cooldown");

        // Space joins near deadline to test 5s extensions up to the 30s (600t) hard cap!
        // At t=240 deadline became 440. Tick 180 -> t=420 (20t left): p3 joins -> extends to 520!
        tick(suite, 180);
        suite.check(AiLobbyManager.handle(p3, new AiLobbyActionPayload("invite_join", token, "", "")), "p3 joins");
        suite.check(AiLobbyManager.snapshot(p3).remainingSeconds() == 5, "join near expiry extends remaining to 5s");
        // Tick 80 -> t=500 (20t left): p4 joins -> extends to 600 (exact 30s hard cap)!
        tick(suite, 80);
        suite.check(AiLobbyManager.handle(p4, new AiLobbyActionPayload("invite_join", token, "", "")), "p4 joins");
        // Tick 40 -> t=540 (60t = 3s left to 600t hard cap): p5 joins -> capped at 600t (3s left, NOT 5s)!
        tick(suite, 40);
        suite.check(AiLobbyManager.handle(p5, new AiLobbyActionPayload("invite_join", token, "", "")), "p5 joins (5 total)");
        suite.check(!AiLobbyManager.handle(p6, new AiLobbyActionPayload("invite_join", token, "", "")),
                "6th human rejected from AI invite");
        var full = AiLobbyManager.snapshot(p6);
        suite.check(full.slots().isEmpty() && full.hostName().isEmpty() && full.configJson().isEmpty()
                && !full.canJoinInvite() && full.inviteToken() == 0, "full invitation exposes no private fields");
        suite.check(full.queueFullRedirect(),
                "6th human shown pure-queue redirect");

        // Now inside last 5s of 30s hard cap (60t remaining <= 100t) -> switch locked, withdraw still allowed!
        AiLobbySnapshotPayload capSnap = AiLobbyManager.snapshot(p2);
        suite.check(capSnap.hardCapRemainingSeconds() <= 5 && capSnap.remainingSeconds() <= 3 && capSnap.switchLocked(),
                "last 5s of 30s cap caps extensions and locks side switch");
        suite.check(!AiLobbyManager.handle(p2, new AiLobbyActionPayload("invite_switch", token, "", "")),
                "side switch rejected inside last 5s hard cap window");
        // Non-host p2 withdraws -> cancels whole invite with NO host cancel cooldown.
        suite.check(AiLobbyManager.handle(p2, new AiLobbyActionPayload("invite_leave", token, "", "")),
                "withdraw remains allowed in last 5s hard cap window");
        suite.check(!AiLobbyManager.isInviteActive(), "non-host withdraw cancels entire invite");
        suite.check(AiLobbyManager.snapshot(p1).cancelCooldownSeconds() == 0,
                "non-host withdraw imposes no cooldown on host");

        // Host creates and actively cancels -> 15s host cancel cooldown, but host can still join p2's invite!
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_create", 0L, "random", "")),
                "p1 creates RANDOM_BALANCED invite");
        long t2 = AiLobbyManager.activeInviteToken();
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_leave", t2, "", "")),
                "host p1 actively cancels own invite");
        suite.check(AiLobbyManager.snapshot(p1).cancelCooldownSeconds() > 0,
                "host enters 15s cancel cooldown");
        suite.check(!AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_create", 0L, "manual", "")),
                "host blocked from creating during 15s cancel cooldown");

        // p2 creates RANDOM_BALANCED invite -> p1 can join despite own host cancel cooldown!
        suite.check(AiLobbyManager.handle(p2, new AiLobbyActionPayload("invite_create", 0L, "random", mpCfg.toJsonString())),
                "p2 creates RANDOM_BALANCED invite");
        long t3 = AiLobbyManager.activeInviteToken();
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_join", t3, "", "")),
                "p1 can join p2's invite during p1's host cancel cooldown");
        suite.check(AiLobbyManager.handle(p3, new AiLobbyActionPayload("invite_join", t3, "", "")),
                "p3 joins RANDOM_BALANCED invite");
        suite.check(AiLobbyManager.handle(p4, new AiLobbyActionPayload("invite_join", t3, "", "")),
                "p4 joins RANDOM_BALANCED invite (4 humans)");
        suite.check(!AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_switch", t3, "", "")),
                "RANDOM_BALANCED forbids side switch");

        // Tick past deadline -> locks atomically with 2v2 balanced humans + 2 AI, human seats zero assist.
        tick(suite, 320);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PICKING,
                "RANDOM_BALANCED invite locks into PICKING");
        long gHumans = AiMatchRuntime.humanSeats().stream().filter(s -> s.faction() == Faction.GUARDIAN).count();
        long dHumans = AiMatchRuntime.humanSeats().stream().filter(s -> s.faction() == Faction.DESTRUCTION).count();
        suite.check(gHumans == 2 && dHumans == 2 && AiMatchRuntime.aiSeats().size() == 2,
                "4-human RANDOM_BALANCED splits evenly 2 vs 2 with 2 AI seats");
        for (MatchSeat h : AiMatchRuntime.humanSeats()) {
            suite.check(h.statAssist().isDefault(), "human seat never inherits AI stat assist");
        }
    }

    private static void testExternalQueueFairnessAndShortHandedPriority(
            ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        ServerPlayer p1 = suite.player(1);
        ServerPlayer p2 = suite.player(2);
        ServerPlayer p3 = suite.player(3);
        ServerPlayer p4 = suite.player(4);
        ServerPlayer p5 = suite.player(5);

        // 5 humans in pure 3v3 queue: a single queued player (p1) must be able to initiate an AI-fill
        // invite so the remaining 4 queued teammates can join and launch a 5-human + 1-AI match!
        for (ServerPlayer sp : List.of(p1, p2, p3, p4, p5)) {
            QueueLobby.handle(sp, new LobbyNetworking.Action("join", "", QueueLobby.snapshot(sp).queueToken()));
        }
        suite.check(QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) == 5, "5 humans in pure 3v3 queue");
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_create", 0L, "manual", "")),
                "queued player can initiate AI-fill invite when 5 humans are in pure queue");
        long fiveToken = AiLobbyManager.activeInviteToken();
        for (ServerPlayer sp : List.of(p2, p3, p4, p5)) {
            suite.check(AiLobbyManager.handle(sp, new AiLobbyActionPayload("invite_join", fiveToken, "", "")),
                    "queued teammate joins 5-human AI-fill invite");
        }
        tick(suite, 320);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PICKING
                        && AiMatchRuntime.humanSeats().size() == 5
                        && AiMatchRuntime.aiSeats().size() == 1,
                "5-human queued AI-fill invite locks cleanly into 5 humans + 1 AI");

        // Raw queue size gives no priority without a proposal or a confirmed offer.
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        p1 = suite.player(1);
        p3 = suite.player(3);
        p4 = suite.player(4);
        suite.lobby(p3, "join", "");
        suite.lobby(p4, "join", "");
        suite.check(QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) == 2, "2 external players queued");
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_create", 0L, "manual", "")),
                "solo host may open 15s invite window to gather participants");
        suite.check(QueueLobby.snapshot(p3).canPropose(), "AI invitation leaves the proposal available");
        tick(suite, AiLobbyManager.INVITE_INITIAL_TICKS);
        suite.check(!AiLobbyManager.isInviteActive() && GameManager.get().getPhase() == GameManager.Phase.PICKING
                        && GameManager.get().isParticipant(p1.getUUID()) && AiMatchRuntime.aiSeats().size() == 5,
                "an unproposed two-person queue cannot displace one ready human plus five AI");
        suite.check(AiLobbyManager.snapshot(p1).cancelCooldownSeconds() == 0,
                "successful admission never charges the host cancellation cooldown");
        suite.check(QueueLobby.snapshot(p3).position() == 1 && QueueLobby.snapshot(p4).position() == 2,
                "unrelated queue positions survive AI admission");

        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        p1 = suite.player(1);
        p2 = suite.player(2);
        p3 = suite.player(3);
        p4 = suite.player(4);
        suite.lobby(p3, "join", "");
        suite.lobby(p4, "join", "");
        suite.lobby(p3, "propose", "");
        suite.check(QueueLobby.isProposalActive(MatchArena.Mode.DUEL), "short-handed proposal active");
        // Cancel proposal by removing p4 -> now only 1 external (p3), so 1 vs 1 is ALLOWED!
        QueueLobby.handle(p4, new LobbyNetworking.Action("leave", "", QueueLobby.snapshot(p4).queueToken()));
        suite.check(QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) == 1, "1 external waiter remains");
        suite.check(AiLobbyManager.handle(p2, new AiLobbyActionPayload("invite_create", 0L, "manual", "")),
                "1 vs 1 external pure queue allowed");
        long t2v2 = AiLobbyManager.activeInviteToken();
        // External waiter count grows to 2 after invite started (total pure queue < 6) -> does NOT interrupt!
        QueueLobby.handle(p4, new LobbyNetworking.Action("join", "", QueueLobby.snapshot(p4).queueToken()));
        tick(suite, 5);
        suite.check(AiLobbyManager.isInviteActive(),
                "external queue growth (<6) after invite start does not interrupt invite");
        // p1 joins p2's invite via real client path -> 2 vs 2 external pure queue ALLOWED at lock!
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_join", t2v2, "", "")),
                "p1 joins p2's invite to form 2 vs 2");
        tick(suite, 310);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PICKING
                        && AiMatchRuntime.humanSeats().size() == 2
                        && AiMatchRuntime.aiSeats().size() == 4,
                "2 vs 2 external pure queue allowed at lock via real create+join flow");
    }

    /** Advance the authoritative clock without polling in between to compare two ready lists at once. */
    private static void testReadyRosterPriority(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        record Race(String name, int invited, boolean invitationFirst, int gap, boolean aiWins) {}
        for (var race : List.of(
                new Race("two humans outrank one earlier host", 1, true, 5, false),
                new Race("late withdrawal", 1, true, 8, false),
                new Race("three invitees outrank two earlier waiters", 3, false, 5, true),
                new Race("two humans, invitation ready first", 2, true, 5, true),
                new Race("two humans, proposal ready first", 2, false, 5, false),
                new Race("identical deadline, invitation issued first", 2, true, 0, true),
                new Race("identical deadline, proposal issued first", 2, false, 0, false))) {
            resetArena(suite, server);
            AiLobbyManager.setSoloModeOverrideForTest(false);
            var host = suite.player(1);
            var guests = List.of(suite.player(2), suite.player(3)).subList(0, race.invited() - 1);
            var first = suite.player(4);
            var second = suite.player(5);
            suite.lobby(first, "join", "");
            suite.lobby(second, "join", "");
            for (int event = 0; event < 2; ++event) {
                if (event == 1) tick(suite, race.gap());
                if ((event == 0) == race.invitationFirst()) {
                    suite.check(AiLobbyManager.createInviteWithCoMembers(server, host, guests,
                            AiLobbyConfig.TeamSplitMode.MANUAL_SIDES, AiLobbyConfig.defaults()), race.name());
                } else {
                    suite.lobby(first, "propose", "");
                }
            }
            long token = AiLobbyManager.activeInviteToken();
            suite.check(token > 0 && QueueLobby.isProposalActive(MatchArena.Mode.DUEL),
                    "both windows can coexist: " + race.name());
            suite.clock(server.overworld().getGameTime() + AiLobbyManager.INVITE_INITIAL_TICKS);
            QueueLobby.tick(server);
            var match = GameManager.get();
            suite.check(match.getPhase() == GameManager.Phase.PICKING && match.isParticipant(host.getUUID()) == race.aiWins()
                            && match.isParticipant(first.getUUID()) != race.aiWins()
                            && match.isParticipant(second.getUUID()) != race.aiWins()
                            && AiMatchRuntime.aiSeats().size() == (race.aiWins() ? 6 - race.invited() : 0),
                    "ready priority: " + race.name());
            tick(suite, 2);
            if (race.aiWins()) {
                suite.check(QueueLobby.isProposalActive(MatchArena.Mode.DUEL) && !AiLobbyManager.isInviteActive(),
                        "ready proposal retained while host plays");
            } else {
                suite.check(AiLobbyManager.activeInviteToken() == token && !QueueLobby.isProposalActive(MatchArena.Mode.DUEL),
                        "disjoint invitation retains the exact token while the proposal plays");
                if (race.name().equals("late withdrawal")) {
                    suite.check(AiLobbyManager.handle(host, new AiLobbyActionPayload("invite_leave",token,"",""))
                            && !AiLobbyManager.isInviteActive(), "ready players may withdraw while another match runs");
                    match.resetToLobby(server, false);
                    tick(suite, 1);
                    suite.check(match.getPhase() == GameManager.Phase.WAITING, "withdrawn roster cannot auto-start");
                    continue;
                }
            }
            match.resetToLobby(server, false);
            tick(suite, 1);
            suite.check(match.getPhase() == GameManager.Phase.PICKING
                            && match.isParticipant(first.getUUID()) == race.aiWins()
                            && match.isParticipant(host.getUUID()) != race.aiWins()
                            && !AiLobbyManager.isInviteActive(),
                    "waiting list starts without resubmission after release: " + race.name());
        }
    }

    private static void testPendingConfirmation(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        // A later proposal can coexist with an invitation, but has not yet survived its exit window.
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        var host = suite.player(1);
        var first = suite.player(2);
        var second = suite.player(3);
        suite.lobby(first, "join", "");
        suite.lobby(second, "join", "");
        suite.receive(host, new AiLobbyActionPayload("invite_create", 0, "manual", ""));
        tick(suite, 1);
        suite.lobby(first, "propose", "");
        suite.check(QueueLobby.isProposalActive(MatchArena.Mode.DUEL), "proposal accepted inside invitation window");
        tick(suite, AiLobbyManager.INVITE_INITIAL_TICKS - 1);
        suite.check(GameManager.get().isParticipant(host.getUUID()) && !GameManager.get().isParticipant(first.getUUID())
                        && QueueLobby.snapshot(first).position() == 1 && QueueLobby.snapshot(second).position() == 2,
                "a proposal with one tick remaining cannot displace a ready invitation");

        for (boolean complete : new boolean[]{false, true}) {
            resetArena(suite, server);
            AiLobbyManager.setSoloModeOverrideForTest(false);
            host = suite.player(1);
            var six = List.of(suite.player(2), suite.player(3), suite.player(4),
                    suite.player(5), suite.player(6), suite.player(7));
            suite.receive(host, new AiLobbyActionPayload("invite_create", 0, "manual", ""));
            long token = AiLobbyManager.activeInviteToken();
            tick(suite, 20);
            for (var player : six) suite.lobby(player, "join", "");
            for (var player : six.subList(0, 5)) suite.lobby(player, "accept_match", "");
            var last = six.getLast();
            var offer = QueueLobby.partyState(last);
            suite.check(offer.offer() != 0 && offer.accepted() == 5 && !offer.confirmed()
                            && token != 0 && AiLobbyManager.activeInviteToken() == token,
                    "five confirmations leave the invitation intact");
            // The sixth answer is processed exactly when the unrelated invitation becomes ready.
            suite.clock(server.overworld().getGameTime() + AiLobbyManager.INVITE_INITIAL_TICKS - 20);
            if (complete) suite.lobby(last, "accept_match", "");
            else QueueLobby.tick(server);
            var match = GameManager.get();
            suite.check(match.getPhase() == GameManager.Phase.PICKING
                            && match.isParticipant(host.getUUID()) != complete
                            && AiMatchRuntime.aiSeats().size() == (complete ? 0 : 5),
                    "only fully confirmed teams have priority, confirmed=" + complete);
            if (complete) {
                tick(suite, 2);
                suite.check(AiLobbyManager.activeInviteToken() == token && !match.isParticipant(host.getUUID()),
                        "six confirmed humans leave a disjoint invitation waiting");
                match.resetToLobby(server, false);
                tick(suite, 1);
                suite.check(match.isParticipant(host.getUUID()) && AiMatchRuntime.aiSeats().size() == 5,
                        "disjoint invitation launches without a fresh countdown");
            } else {
                suite.check(QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) == 6
                                && QueueLobby.partyState(last).offer() == offer.offer(),
                        "incomplete offer keeps all tickets and its original deadline");
                suite.lobby(last, "accept_match", "");
                tick(suite, 21);
                suite.check(match.isParticipant(host.getUUID()) && QueueLobby.partyState(last).accepted() == 6,
                        "late completion cannot steal a running match or expire after confirmation");
                match.resetToLobby(server, false);
                tick(suite, 1);
                suite.check(match.isParticipant(last.getUUID()) && AiMatchRuntime.humanSeats().size() == 6
                                && !AiMatchRuntime.hasAiSeats(),
                        "confirmed waiting team launches without another vote");
            }
        }
    }

    /** Exercise the registered C2S receivers, including the boundary between party and AI actions. */
    private static void testPartyQueueIsolation(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        resetArena(suite, server);
        var leader = suite.player(1);
        var partner = suite.player(2);
        var host = suite.player(3);
        var other = suite.player(4);
        var fillers = List.of(host, other, suite.player(5), suite.player(6));
        for (String exit : List.of("leave", "decline_match", "timeout")) {
            QueueLobby.reset(server);
            AiLobbyManager.setSoloModeOverrideForTest(false);
            suite.lobby(leader, "party_invite", partner.getUUID().toString());
            suite.lobby(partner, "party_accept", "");
            suite.lobby(partner, "party_ready", "on");
            suite.lobby(leader, "join", "");
            suite.check(QueueLobby.snapshot(partner).position() == 2, "both party tickets are enrolled");

            if (exit.equals("leave")) {
                var create = new AiLobbyActionPayload("invite_create", 0, "manual", "");
                suite.receive(leader, create);
                suite.check(!AiLobbyManager.isInviteActive(), "queued party leader cannot start an AI invite");
                suite.lobby(other, "party_invite", host.getUUID().toString());
                suite.check(QueueLobby.partyState(host).invitation() != 0, "ordinary party invitation issued");
                suite.receive(host, create);
                long token = AiLobbyManager.activeInviteToken();
                suite.check(token != 0 && AiLobbyManager.isInActiveInvite(host.getUUID()), "solo host may still invite");
                suite.lobby(host, "party_accept", "");
                suite.check(QueueLobby.partyState(host).members().isEmpty(), "AI host cannot accept an earlier party invite");
                var denied = AiLobbyManager.snapshot(partner);
                suite.check(!denied.canJoinInvite() && !denied.inviteActive() && denied.inviteToken() == 0
                        && denied.hostName().isBlank() && denied.hostId().isBlank() && denied.slots().isEmpty()
                        && denied.configJson().isBlank(), "grouped outsider receives no roster or invitation");
                suite.check(AiLobbyManager.snapshot(other).canJoinInvite(), "ungrouped lobby guest receives invitation");
                suite.receive(partner, new AiLobbyActionPayload("invite_join", token, "", ""));
                suite.check(!AiLobbyManager.isInActiveInvite(partner.getUUID())
                        && QueueLobby.snapshot(partner).position() == 2, "AI join cannot detach a queued party member");
                suite.receive(host, new AiLobbyActionPayload("invite_leave", token, "", ""));
            }
            for (var player : fillers) suite.lobby(player, "join", "");
            long offer = QueueLobby.partyState(leader).offer();
            suite.check(offer != 0, "full party queue has a live confirmation");
            if (exit.equals("timeout")) {
                suite.lobby(partner, "accept_match", "");
                for (var player : fillers) suite.lobby(player, "accept_match", "");
                tick(suite, 300);
            } else suite.lobby(leader, exit, "");
            suite.check(QueueLobby.snapshot(leader).position() == 0 && QueueLobby.snapshot(partner).position() == 1
                    && QueueLobby.partyState(partner).members().isEmpty() && QueueLobby.snapshot(host).position() == 2,
                    exit + " removes only the departing member without stranding their partner");
            suite.lobby(leader, "join", "");
            var next = QueueLobby.partyState(partner);
            suite.check(next.offer() != 0 && next.offer() != offer && QueueLobby.snapshot(leader).position() == 6,
                    exit + " allows a new legal FIFO roster with the former partner still first");
        }
    }

    private static void testSixthPlayerPreemptionAndTrainingRollback(
            ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        ServerPlayer p1 = suite.player(1);
        ServerPlayer p2 = suite.player(2);
        ServerPlayer p3 = suite.player(3);
        ServerPlayer p4 = suite.player(4);
        ServerPlayer p5 = suite.player(5);
        ServerPlayer p6 = suite.player(6);
        ServerPlayer p7 = suite.player(7);

        boolean hasTrainingDim = server.getLevel(TrainingGroundMap.KEY) != null;
        if (!hasTrainingDim) System.out.println("[lab] dimension unavailable here, use MYRIAD_LAB_MATRIX");
        // p1..p5 join pure 3v3 queue (5 players); p1 & p2 enter training ground when dimension is loaded.
        for (ServerPlayer sp : List.of(p1, p2, p3, p4, p5)) {
            QueueLobby.handle(sp, new LobbyNetworking.Action("join", "", QueueLobby.snapshot(sp).queueToken()));
        }
        if (hasTrainingDim) {
            TrainingGround.enter(p1);
            TrainingGround.enter(p2);
            suite.check(TrainingGround.isTraining(p1) && TrainingGround.isTraining(p2), "p1 & p2 in training");
            suite.check(!PracticeLab.action(p3,"preset,1") && !PracticeLab.action(p1,"dummy,500,5,5,0,11,1,0,0,0"),
                    "Training tools reject visitors outside the ground and excessive counts");
            suite.check(PracticeLab.action(p1,"dummy,1200,20,20,0,2,1,0,1,0")
                    && PracticeLab.action(p2,"dummy,2000,60,60,1,1,1,1,0,2"),"Two owner-scoped formations");
            JiarenManager.clearOwned(p1);
            suite.check(JiarenManager.remaining(p1)==10 && JiarenManager.remaining(p2)==9,
                    "Clearing the first formation preserves the second");
            JiarenManager.clearOwned(p2);
            suite.check(PracticeLab.action(p1,"preset,1") && !com.myriad.game.training.TrainingMode.isNoMana(p2)
                    && PracticeLab.action(p1,"preset,6"), "Personal presets are independent");
            tick(suite,12);
            for(int mode=0;mode<7;mode++){
                suite.check(PracticeLab.action(p1,"bot,"+mode+",0"),"Practice behavior "+mode);
                TrainingGround.tick(server);
            }
            suite.check(PracticeLab.action(p1,"stop") && p1.level().players().stream().noneMatch(PracticeLab::partner),
                    "Training bot removed without a queue seat");
        }

        // p1, p2, p3, p4 co-start invite while p5 is 1 external waiter (4 vs 1 allowed).
        // p7 (not in pure queue) also joins invite -> dual-registered p1..p4 counted ONCE in pure queue, p7 NOT auto-added!
        suite.check(AiLobbyManager.createInviteWithCoMembers(server, p1, List.of(p2, p3, p4),
                        AiLobbyConfig.TeamSplitMode.MANUAL_SIDES, AiLobbyConfig.defaults()),
                "4-human invite created from training + queue");
        long token = AiLobbyManager.activeInviteToken();
        suite.check(AiLobbyManager.handle(p7, new AiLobbyActionPayload("invite_join", token, "", "")),
                "un-queued p7 joins AI invite (5 humans)");
        suite.check(QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) == 5,
                "un-queued invitee p7 not auto-counted into pure queue; dual-registered counted once");
        suite.check(QueueLobby.snapshot(p1).position() == 1 && (!hasTrainingDim || TrainingGround.isTraining(p1)),
                "before lock, queue FIFO position and training state are preserved");

        // The join creates a confirmation window. Four of its players also hold AI tickets.
        tick(suite, 299);
        suite.check(AiLobbyManager.isInviteActive() && GameManager.get().getPhase() == GameManager.Phase.WAITING,
                "still waiting 1 tick before invite lock");
        QueueLobby.handle(p6, new LobbyNetworking.Action("join", "", QueueLobby.snapshot(p6).queueToken()));
        suite.check(AiLobbyManager.activeInviteToken() == token,
                "sixth arrival does not displace an invitation until the roster confirms");
        suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING
                        && QueueLobby.partyState(p6).seconds() == 15 && QueueLobby.partyState(p7).offer() == 0,
                "only the six humans in the pure queue get a confirmation offer");
        for (var member : List.of(p1, p2, p3, p4, p5)) suite.lobby(member, "accept_match", "");
        suite.check(AiLobbyManager.activeInviteToken() == token && QueueLobby.partyState(p6).accepted() == 5,
                "overlap alone does not cancel either pending list");
        suite.clock(server.overworld().getGameTime() + 1);
        suite.lobby(p6, "accept_match", "");
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PICKING && !AiLobbyManager.isInviteActive()
                        && AiLobbyManager.snapshot(p1).cancelCooldownSeconds() == 0,
                "six confirmations cancel the overlapping invitation without host penalty");
        suite.check(!AiMatchRuntime.hasAiSeats() && AiMatchRuntime.humanSeats().size() == 6,
                "pure 6-human match wins over AI invite on exact lock tick");
        suite.check(!GameManager.get().isParticipant(p7.getUUID()),
                "un-queued p7 is not pulled into pure 6-human match");

        // Now verify lock-failure rollback preserves queue order and training state!
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        p1 = suite.player(1);
        p2 = suite.player(2);
        QueueLobby.handle(p1, new LobbyNetworking.Action("join", "", QueueLobby.snapshot(p1).queueToken()));
        QueueLobby.handle(p2, new LobbyNetworking.Action("join", "", QueueLobby.snapshot(p2).queueToken()));
        if (hasTrainingDim) TrainingGround.enter(p1);
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_create", 0L, "manual", "")),
                "p1 creates invite while queued and training");
        // Invalidate AI route right before lock -> rollback preserves p1's queue position 1 and training state!
        AiLobbyManager.setRouteReadyOverrideForTest(false);
        tick(suite, 2);
        suite.check(!AiLobbyManager.isInviteActive() && GameManager.get().getPhase() == GameManager.Phase.WAITING,
                "invalidated route cancels invite cleanly");
        suite.check(QueueLobby.snapshot(p1).position() == 1 && QueueLobby.snapshot(p2).position() == 2,
                "rollback preserves original FIFO queue order");
        if (hasTrainingDim) {
            suite.check(TrainingGround.isTraining(p1), "rollback preserves training ground state");
        }
        AiLobbyManager.setRouteReadyOverrideForTest(null);

        // Verify 6th pure-queue arrival AFTER invite already locked does NOT disturb locked AI match!
        p3 = suite.player(3);
        p4 = suite.player(4);
        p5 = suite.player(5);
        p6 = suite.player(6);
        // Clear queue so p1 can start solo-in-MP invite (1 human + 5 AI) and lock it.
        QueueLobby.handle(p1, new LobbyNetworking.Action("leave", "", QueueLobby.snapshot(p1).queueToken()));
        QueueLobby.handle(p2, new LobbyNetworking.Action("leave", "", QueueLobby.snapshot(p2).queueToken()));
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_create", 0L, "manual", "")),
                "p1 starts 1-human MP AI invite");
        tick(suite, 305);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PICKING && AiMatchRuntime.aiSeats().size() == 5,
                "AI invite locked into 1 human + 5 AI match");
        if (hasTrainingDim) {
            suite.check(!TrainingGround.isTraining(p1), "matched human leaves training ground on lock");
        }
        // Now 6 other players join pure queue AFTER lock -> locked AI match continues undisturbed!
        ServerPlayer p8 = suite.player(8);
        for (ServerPlayer sp : List.of(p2, p3, p4, p5, p6, p8)) {
            QueueLobby.handle(sp, new LobbyNetworking.Action("join", "", QueueLobby.snapshot(sp).queueToken()));
        }
        tick(suite, 5);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PICKING
                        && GameManager.get().isParticipant(p1.getUUID())
                        && AiMatchRuntime.aiSeats().size() == 5,
                "6th pure-queue arrival after lock does not disturb locked AI match");
        suite.check(QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) == 6,
                "pure 6-human waiters remain queued in FIFO order awaiting arena release");
    }
}
