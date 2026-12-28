package com.myriad.game.match;

import com.google.gson.JsonObject;
import com.myriad.character.CharacterType;
import com.myriad.game.EarlyRemake;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiDraftSelector;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.lobby.AiLobbyConfig;
import com.myriad.game.lobby.AiLobbyManager;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.AiLobbyActionPayload;
import com.myriad.network.payload.AiLobbySnapshotPayload;
import com.myriad.network.payload.MatchTabPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Automated verification for #363:
 * - All-3v3 team-only highlight vs private preselect vs public lock visibility boundaries
 * - AI natural draft timing (1.5-3s), ally highlight avoidance, full-roster archetype recognition,
 *   last available hero selection, solo pin substitution keeping difficulty & assist, offline 20s timeout
 * - Minimal AI identity & non-duplicated Tab/Results transparency + zero vanilla PlayerList AI
 * - Relative-to-locked-humans EarlyRemake (asymmetric rosters, 20s/60s/90s boundaries, first blood/tower)
 * - Coop unanimous early end vs PvP non-conversion, 60s all-offline auto abort, restart abort vs legacy pure-human checkpoint
 * - Crystal settlement & solo rematch preserving manual items
 */
public final class AiDraftAndLifecycleChecks {
    private AiDraftAndLifecycleChecks() {}

    public static void run(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            AiLobbyManager.setRngForTest(new Random(363L));

            testDraftPriorities(suite);
            testVisibilityDraftAndSubstitution(suite, server);
            testFivePoolLockedZeroDeadlockAndOfflinePick(suite, server);
            testAsymmetricRemakeCoopEndAndAllOfflineAbort(suite, server);
            testRestartAbortLegacyCheckpointCrystalAndRematch(suite, server);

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

    private static MatchSeat draftSeat(UUID round, int slot, ParticipantType type, String pin) {
        return new MatchSeat(round, slot, type, UUID.randomUUID(), "seat" + slot, "seat" + slot,
                slot < 3 ? Faction.GUARDIAN : Faction.DESTRUCTION, "", AiDifficulty.NORMAL, AiStatAssist.NONE, pin);
    }

    private static void testDraftPriorities(ArenaFixtureChecks.Suite suite) {
        UUID round = UUID.randomUUID();
        Random rng = new Random(363L);
        var solo = draftSeat(round, 0, ParticipantType.HUMAN, "");
        var conflict = draftSeat(round, 1, ParticipantType.AI, "chixiao");
        var partner = draftSeat(round, 2, ParticipantType.AI, "fenjue");
        var mage = draftSeat(round, 3, ParticipantType.AI, "hanze");
        var archer = draftSeat(round, 4, ParticipantType.AI, "luoxia");
        var support = draftSeat(round, 5, ParticipantType.AI, "qingluo");
        var seats = List.of(solo, conflict, partner, mage, archer, support);
        Map<UUID, String> locks = new HashMap<>(Map.of(solo.playerId(), "chixiao",
                mage.playerId(), "hanze", archer.playerId(), "luoxia"));
        var replacement = AiDraftSelector.choose(conflict, seats, Set.copyOf(locks.values()), Map.of(), locks, rng);
        suite.check(replacement.substituted() && replacement.substitutedFrom() == CharacterType.CHIXIAO
                        && AiHeroPool.roleOf(replacement.chosen()) == AiHeroPool.Role.VANGUARD
                        && replacement.chosen() != CharacterType.CHIXIAO,
                "one human lock displaces only the requested hero, preserving pending ally and opponent pins");
        locks.put(conflict.playerId(), replacement.chosen().getId());
        var retained = AiDraftSelector.choose(partner, seats, Set.copyOf(locks.values()), Map.of(), locks, rng);
        suite.check(!retained.substituted() && retained.chosen() == CharacterType.FENJUE,
                "manual assignment survives the prior substitution and overrides automatic drafting");

        var teammate = draftSeat(round, 1, ParticipantType.HUMAN, "");
        var fill = draftSeat(round, 2, ParticipantType.AI, "");
        locks.remove(conflict.playerId());
        var nearest = AiDraftSelector.choose(conflict, List.of(solo, conflict, fill, mage, archer, support),
                Set.copyOf(locks.values()), Map.of(), locks, rng);
        suite.check(AiHeroPool.roleOf(nearest.chosen()) == AiHeroPool.Role.VANGUARD,
                "prefer a free vanguard over replacing one with a bruiser");

        var enemy1 = draftSeat(round, 3, ParticipantType.HUMAN, "");
        var enemy2 = draftSeat(round, 4, ParticipantType.HUMAN, "");
        var mixed = List.of(solo, teammate, fill, enemy1, enemy2, draftSeat(round, 5, ParticipantType.AI, ""));
        locks.clear();
        locks.put(enemy1.playerId(), "hanze");
        locks.put(enemy2.playerId(), "luoxia");
        locks.put(solo.playerId(), "fenjue");
        locks.put(teammate.playerId(), "qingluo");
        var carry = AiDraftSelector.choose(fill, mixed, Set.copyOf(locks.values()), Map.of(), locks, rng);
        suite.check(AiHeroPool.roleOf(carry.chosen()).isDamageCarry(),
                "frontline and support need a carry even when the original two ranged carries are taken");
        locks.put(solo.playerId(), "chixiao");
        locks.put(teammate.playerId(), "fenjue");
        var reach = AiDraftSelector.choose(fill, mixed, Set.copyOf(locks.values()), Map.of(), locks, rng);
        suite.check(AiHeroPool.roleOf(reach.chosen()).isRanged() && AiHeroPool.roleOf(reach.chosen()).isDamageCarry(),
                "two melee frontliners receive a ranged damage carry");

        locks.put(solo.playerId(), "yunsheng");
        locks.remove(teammate.playerId());
        locks.put(enemy1.playerId(), "yingxiao");
        locks.put(enemy2.playerId(), "shuo");
        var shown = Map.of(teammate.playerId(), "fenjue");
        Set<CharacterType> picks = new HashSet<>();
        for (int i = 0; i < 32; i++) {
            picks.add(AiDraftSelector.choose(fill, mixed, Set.copyOf(locks.values()), shown, locks, rng).chosen());
        }
        suite.check(picks.stream().allMatch(h -> AiHeroPool.roleOf(h).isDamageCarry())
                        && picks.stream().anyMatch(h -> AiHeroPool.roleOf(h) == AiHeroPool.Role.ASSASSIN)
                        && picks.stream().anyMatch(h -> AiHeroPool.roleOf(h).isRanged()),
                "human support plus a public frontline highlight keeps both melee and ranged carries in rotation");
        var frontline = AiDraftSelector.choose(fill, mixed, Set.copyOf(locks.values()),
                Map.of(teammate.playerId(), "yike"), locks, rng);
        suite.check(AiHeroPool.roleOf(frontline.chosen()).isFrontline(),
                "a human support and highlighted mage receive frontline cover");
    }

    private static void tick(ArenaFixtureChecks.Suite suite, int n) {
        long now = suite.server.overworld().getGameTime();
        for (int i = 0; i < n; i++) {
            now++;
            suite.clock(now);
            QueueLobby.tick(suite.server);
            GameManager.get().tick(suite.server, now);
            AiMatchRuntime.tickServer(suite.server, now);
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

    private static void testVisibilityDraftAndSubstitution(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        ServerPlayer h1 = suite.player(1);
        ServerPlayer h2 = suite.player(2);
        ServerPlayer h3 = suite.player(3);
        ServerPlayer bystander = suite.player(4);

        suite.check(AiHeroPool.roleOfId("jie") == AiHeroPool.Role.ASSASSIN && AiHeroPool.containsId("jie"),
                "Jie is available as an assassin");

        // Start a 2v1 human + 3 AI match (h1, h2 on Guardian; h3 on Destruction) to test ALL 4 viewer perspectives.
        List<MatchSeat.Spec> specs = List.of(
                MatchSeat.Spec.human(h1.getUUID(), h1.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.human(h2.getUUID(), h2.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.HARD, new AiStatAssist(120, 100, 100), "luoxia"),
                MatchSeat.Spec.human(h3.getUUID(), h3.getName().getString(), Faction.DESTRUCTION),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.EASY, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE));
        suite.check(GameManager.get().startSeatedMatch(server, List.of(h1, h2, h3), specs),
                "2v1 human + 3 AI seated match started");
        GameManager gm = GameManager.get();

        // Pre-lock AI names follow "[AI] N 号" and zero AI in vanilla PlayerList.
        for (MatchSeat ai : AiMatchRuntime.aiSeats()) {
            suite.check(ai.displayName().startsWith("[AI] ") && ai.displayName().endsWith("号"),
                    "pre-lock AI display name uses [AI] N 号: " + ai.displayName());
            suite.check(server.getPlayerList().getPlayer(ai.playerId()) == null,
                    "AI seat never enters vanilla PlayerList");
        }

        // h1 privately preselects "yike" AND highlights "luoxia" (which conflicts with ally AI pin!).
        long pickToken = QueueLobby.snapshot(h1).pickToken();
        QueueLobby.handle(h1, new LobbyNetworking.Action("preselect", "yike", pickToken));
        QueueLobby.handle(h1, new LobbyNetworking.Action("show_pick", "luoxia", pickToken));

        var snapH1 = QueueLobby.snapshot(h1);
        var snapH2 = QueueLobby.snapshot(h2);
        var snapH3 = QueueLobby.snapshot(h3);
        var snapBy = QueueLobby.snapshot(bystander);

        // Self sees own private preselect and own shownRole.
        suite.check("yike".equals(snapH1.preselected()), "self sees own private preselect");
        suite.check(seatOf(snapH1, h1.getUUID()).shownRole().equals("luoxia"), "self sees own team highlight");
        // Teammate h2 sees h1's shownRole ("luoxia"), NEVER h1's private preselect ("yike")!
        suite.check(snapH2.preselected().isEmpty(), "teammate does not see h1 private preselect");
        suite.check(seatOf(snapH2, h1.getUUID()).shownRole().equals("luoxia"), "teammate sees h1 active team highlight");
        // Enemy h3 sees NEITHER preselect NOR shownRole!
        suite.check(seatOf(snapH3, h1.getUUID()).shownRole().isEmpty(), "enemy cannot see opponent team highlight");
        // Bystander sees ZERO draft seats!
        suite.check(snapBy.seats().isEmpty() && snapBy.preselected().isEmpty(), "bystander sees no draft state");

        // Complete draft: when human turns come up, lock requested heroes (h1=luoxia, h2=yike, h3=yingxiao)
        // while letting AI seats pick naturally in 1.5-3s!
        Map<UUID, String> humanChoices = Map.of(h1.getUUID(), "luoxia", h2.getUUID(), "yike", h3.getUUID(), "yingxiao");
        int safety = 0;
        while (gm.getPhase() == GameManager.Phase.PICKING && gm.queueCurrentPicker() != null && safety++ < 600) {
            UUID picker = gm.queueCurrentPicker();
            MatchSeat seat = AiMatchRuntime.seat(picker);
            if (seat != null && seat.isHuman()) {
                ServerPlayer sp = server.getPlayerList().getPlayer(picker);
                long tok = QueueLobby.snapshot(sp).pickToken();
                QueueLobby.handle(sp, new LobbyNetworking.Action("lock", humanChoices.get(picker), tok));
                // If an earlier enemy AI (which cannot see our team-only highlight) already took our choice, lock a fallback!
                for (var hero : AiHeroPool.POOL) {
                    if (!picker.equals(gm.queueCurrentPicker())) break;
                    QueueLobby.handle(sp, new LobbyNetworking.Action("lock", hero.getId(), tok));
                }
            }
            tick(suite, 1);
        }
        suite.check(gm.queueCurrentPicker() == null, "all 6 seats locked cleanly without timeout or deadlock");
        // Verify all 6 locked roles are unique, AI picked strictly from the AI pool, and substituted AI kept HARD + 120% assist!
        Set<String> uniqueRoles = new HashSet<>();
        for (MatchSeat seat : AiMatchRuntime.seats()) {
            suite.check(!seat.lockedCharacterId().isEmpty() && uniqueRoles.add(seat.lockedCharacterId()),
                    "every seat has a globally unique locked hero");
            if (seat.isAi()) {
                suite.check(AiHeroPool.containsId(seat.lockedCharacterId()),
                        "AI picked strictly within the AI pool: " + seat.lockedCharacterId());
                suite.check(seat.displayName().startsWith("[AI] ") && !seat.displayName().contains("号"),
                        "post-lock AI display name switches to [AI] <ShortName>: " + seat.displayName());
                if ("luoxia".equals(seat.pinnedCharacterId())) {
                    suite.check(!"luoxia".equals(seat.lockedCharacterId())
                                    && seat.difficulty() == AiDifficulty.HARD
                                    && seat.statAssist().damagePercent() == 120,
                            "conflicted pinned AI substituted from the AI pool while preserving HARD difficulty & 120% assist");
                }
            }
        }
        // Verify mixed-difficulty banner reports custom difficulty + assist active.
        String banner = GameManager.formatMatchAiBanner();
        String expectedCustom = net.minecraft.network.chat.Component.translatable("lobby.myriad.ai.diff.custom").getString();
        String expectedAssist = net.minecraft.network.chat.Component.translatable("lobby.myriad.ai.match_banner_assist").getString();
        suite.check(banner.contains(expectedCustom) && banner.contains(expectedAssist),
                "mixed difficulty + assist banner accurately disclosed: " + banner);
    }

    private static void testFivePoolLockedZeroDeadlockAndOfflinePick(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(true);
        ServerPlayer solo = suite.player(1);

        // Single-human solo start -> sole human MUST be first pick of their team (index 0 or 1 in 1-2-2-1 order)!
        suite.check(AiLobbyManager.handle(solo, new AiLobbyActionPayload("solo_start", 0L, "", "")),
                "solo match started");
        GameManager gm = GameManager.get();
        List<UUID> order = gm.queuePickOrder();
        int humanOrderIdx = order.indexOf(solo.getUUID());
        suite.check(humanOrderIdx == 0 || humanOrderIdx == 1,
                "single human picks first on own team (at most 1 enemy pick before): idx=" + humanOrderIdx);

        // Verify offline human turn waits full 20s and locks valid private preselection!
        long tok = QueueLobby.snapshot(solo).pickToken();
        QueueLobby.handle(solo, new LobbyNetworking.Action("preselect", "yunsheng", tok));
        // Disconnect solo human before their pick resolves!
        disconnect(suite, solo);
        // Wait until solo's turn (if AI was index 0, AI picks in <= 60t).
        int guard = 0;
        while (!solo.getUUID().equals(gm.queueCurrentPicker()) && guard++ < 100) {
            tick(suite, 1);
        }
        suite.check(solo.getUUID().equals(gm.queueCurrentPicker()), "reached offline human's pick turn");
        // After 10s (200t), offline human must STILL be waiting (full 20s = 400t, NOT skipped!).
        tick(suite, 200);
        suite.check(solo.getUUID().equals(gm.queueCurrentPicker()), "offline human gets full 20s turn");
        // After remaining 205t, offline human auto-locks their valid private preselect "yunsheng"!
        tick(suite, 205);
        suite.check("yunsheng".equals(gm.queuePickedRole(solo.getUUID())),
                "offline human locks valid private preselection on 20s timeout");
        reconnect(suite, solo);

        // Keep the constrained legacy draft and also prove that every policy is selectable.
        var round = UUID.randomUUID();
        var open = draftSeat(round, 5, ParticipantType.AI, "");
        var rng = new Random(1L);
        var seen = new HashSet<CharacterType>();
        for (var hero : AiHeroPool.POOL) {
            var pin = draftSeat(round, 5, ParticipantType.AI, hero.getId());
            suite.check(AiDraftSelector.choose(pin, List.of(pin), Set.of(), Map.of(), Map.of(), rng).chosen() == hero,
                    "solo pins allow " + hero);
            Set<String> taken = new HashSet<>(CharacterType.ids());
            taken.remove(hero.getId());
            suite.check(AiDraftSelector.choose(open, List.of(open), taken, Map.of(), Map.of(), rng).chosen() == hero,
                    "last candidate cannot deadlock " + hero);
        }
        for (int i = 0; i < 512; i++) {
            seen.add(AiDraftSelector.choose(open, List.of(open), Set.of(), Map.of(), Map.of(), rng).chosen());
        }
        suite.check(seen.containsAll(AiHeroPool.POOL), "every hero can open an automatic draft");
    }

    private static void testAsymmetricRemakeCoopEndAndAllOfflineAbort(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        // 1. Direct EarlyRemake unit verification for asymmetric locked-human rosters & boundaries.
        UUID round = UUID.randomUUID();
        UUID g1 = UUID.randomUUID(), g2 = UUID.randomUUID(), d1 = UUID.randomUUID();

        // Coop 2 humans (Guardian) vs 0 humans (Destruction AI-only): zero disconnect -> NO remake!
        Map<UUID, Faction> coopSeats = Map.of(g1, Faction.GUARDIAN, g2, Faction.GUARDIAN);
        Set<UUID> online = new HashSet<>(List.of(g1, g2));
        EarlyRemake coopRule = new EarlyRemake();
        suite.check(!coopRule.evaluate(round, 200, 100, coopSeats, online::contains, false).active(),
                "2 humans + 1 AI vs 3 AI does not falsely trigger remake");
        // 1 coop human disconnects at t=200 (<90s) -> at 20s (600) not ready, at 20s+1t (601) opens 20s offer for Guardian!
        online.remove(g1);
        coopRule.evaluate(round, 200, 100, coopSeats, online::contains, false);
        suite.check(coopRule.evaluate(round, 600, 100, coopSeats, online::contains, false).offerId().isEmpty(),
                "no remake offer at exactly 20s");
        var offer = coopRule.evaluate(round, 601, 100, coopSeats, online::contains, false);
        suite.check(!offer.offerId().isEmpty() && offer.side() == Faction.GUARDIAN && !offer.automatic(),
                "1 coop disconnect opens 20s offer for remaining online coop human");
        // First blood / objective immediately invalidates remake!
        suite.check(!coopRule.evaluate(round, 610, 100, coopSeats, online::contains, true).active(),
                "first blood or tower kill immediately cancels remake");

        // Asymmetric PvP 2v1 humans (g1, g2 vs d1): d1 disconnects -> Destruction has 0 online humans -> auto remake at 20s+1t!
        Map<UUID, Faction> asymPvp = Map.of(g1, Faction.GUARDIAN, g2, Faction.GUARDIAN, d1, Faction.DESTRUCTION);
        Set<UUID> onlineAsym = new HashSet<>(List.of(g1, g2));
        EarlyRemake asymRule = new EarlyRemake();
        asymRule.evaluate(round, 200, 100, asymPvp, onlineAsym::contains, false);
        suite.check(asymRule.evaluate(round, 601, 100, asymPvp, onlineAsym::contains, false).automatic(),
                "missing side leaving only AI triggers automatic no-fault remake after 20s");

        // 2. Live Coop Unanimous Early End (2 coop humans) + external pure-queue preservation!
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(false);
        ServerPlayer p1 = suite.player(1);
        ServerPlayer p2 = suite.player(2);
        ServerPlayer waiter = suite.player(3);
        QueueLobby.handle(waiter, new LobbyNetworking.Action("join", "", QueueLobby.snapshot(waiter).queueToken()));

        List<MatchSeat.Spec> coopSpecs = List.of(
                MatchSeat.Spec.human(p1.getUUID(), p1.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.human(p2.getUUID(), p2.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE));
        suite.check(GameManager.get().startSeatedMatch(server, List.of(p1, p2), coopSpecs),
                "2-human coop AI match started");
        suite.check(GameManager.get().isCoopAiMatch(), "all humans on one side recognized as coop AI match");
        // First human votes -> waits for second online human.
        QueueLobby.handle(p1, new LobbyNetworking.Action("coop_end", "", QueueLobby.snapshot(p1).queueToken()));
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PICKING,
                "1 of 2 coop votes does not end match yet");
        // Second human votes -> unanimous no-fault end, arena freed, external waiter preserved!
        QueueLobby.handle(p2, new LobbyNetworking.Action("coop_end", "", QueueLobby.snapshot(p2).queueToken()));
        suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats(),
                "unanimous coop early end cleans up AI match cleanly");
        suite.check(QueueLobby.snapshot(waiter).position() == 1,
                "external pure-queue waiter keeps FIFO position after coop early end");

        // 3. PvP 1v1 human + 4 AI: temporary disconnect does NOT convert to coop; all humans offline > 60s auto aborts!
        List<MatchSeat.Spec> pvpSpecs = List.of(
                MatchSeat.Spec.human(p1.getUUID(), p1.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.human(p2.getUUID(), p2.getName().getString(), Faction.DESTRUCTION),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE));
        suite.check(GameManager.get().startSeatedMatch(server, List.of(p1, p2), pvpSpecs),
                "1v1 human + 4 AI PvP match started");
        disconnect(suite, p2);
        suite.check(!GameManager.get().isCoopAiMatch(),
                "temporary disconnect in 2-sided PvP match does not convert it to coop");
        suite.check(!GameManager.get().requestCoopEnd(p1), "coop_end rejected in 2-sided PvP match");

        // Disconnect p1 too (all humans offline): draft/prep clocks keep advancing normally;
        // at exactly 60s (1200t) match is still active (PICKING or PLAYING), at 60s+1t (>1200t) auto-aborts!
        disconnect(suite, p1);
        tick(suite, 1200);
        suite.check(GameManager.get().getPhase() != GameManager.Phase.WAITING,
                "at exactly 60s all-offline match has not aborted yet");
        tick(suite, 2);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats(),
                "over 60s all humans offline auto-aborts AI match cleanly");
    }

    private static void testRestartAbortLegacyCheckpointCrystalAndRematch(
            ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        resetArena(suite, server);
        AiLobbyManager.setSoloModeOverrideForTest(true);
        ServerPlayer solo = suite.player(1);

        // Start solo match with custom pin + HARD difficulty + 115% assist.
        AiLobbyConfig custom = AiLobbyConfig.defaults()
                .setGlobalDifficulty(AiDifficulty.NORMAL)
                .setSlotDifficulty(3, AiDifficulty.HARD)
                .setSlotPinnedRole(3, "luoxia")
                .setSlotAssist(3, new AiStatAssist(115, 100, 100));
        suite.check(AiLobbyManager.handle(solo, new AiLobbyActionPayload("solo_start", 0L, "", custom.toJsonString())),
                "solo custom match started for checkpoint & crystal test");

        // Save checkpoint mid-match (aiMatch = true) and simulate dedicated server restart restore!
        JsonObject aiCheckpoint = MatchProgress.checkpoint();
        suite.check(aiCheckpoint.has("aiMatch") && aiCheckpoint.get("aiMatch").getAsBoolean(),
                "checkpoint tags unfinished AI match");
        MatchProgress.restoreCheckpoint(server, aiCheckpoint);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats(),
                "restarting server with unfinished AI checkpoint marks no-fault abort and does not resume AI match");
        // When solo player rejoins after restart, they are cleanly reset & returned to lobby.
        GameManager.get().onPlayerJoin(solo);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING,
                "rejoining human after AI restart abort remains cleanly in lobby");

        // Verify legacy pure-human checkpoint WITHOUT aiMatch field restores cleanly under pure-human rules!
        JsonObject legacyCheckpoint = MatchProgress.checkpoint();
        legacyCheckpoint.remove("aiMatch");
        legacyCheckpoint.getAsJsonObject("match").remove("aiMatch");
        MatchProgress.restoreCheckpoint(server, legacyCheckpoint);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING,
                "legacy checkpoint without aiMatch field restores cleanly");

        // Solo rematch ("再来一局") preserves manual pin, difficulty, assist and re-verifies eligibility!
        suite.check(AiLobbyManager.handle(solo, new AiLobbyActionPayload("solo_rematch", 0L, "", "")),
                "solo_rematch starts new match with remembered manual items");
        long keptCustom = AiMatchRuntime.aiSeats().stream()
                .filter(s -> "luoxia".equals(s.pinnedCharacterId())
                        && s.difficulty() == AiDifficulty.HARD
                        && s.statAssist().damagePercent() == 115)
                .count();
        suite.check(keptCustom == 1, "solo rematch preserved manual pin, difficulty, and assist");

        // Finish draft & enter PLAYING, verify single 500 opening gold & crystal victory settlement!
        GameManager gm = GameManager.get();
        int guard = 0;
        while (gm.getPhase() == GameManager.Phase.PICKING && guard++ < 700) {
            UUID cur = gm.queueCurrentPicker();
            if (solo.getUUID().equals(cur)) {
                var token = QueueLobby.snapshot(solo).pickToken();
                for (var hero : AiHeroPool.POOL) {
                    if (!solo.getUUID().equals(gm.queueCurrentPicker())) break;
                    QueueLobby.handle(solo, new LobbyNetworking.Action("lock", hero.getId(), token));
                }
            }
            tick(suite, 1);
        }
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING, "entered PLAYING phase");
        int goldBeforeReconnect = PlayerDataProvider.get(solo).getGold();
        suite.check(goldBeforeReconnect >= 500 && goldBeforeReconnect < 700,
                "opening gold granted once: " + goldBeforeReconnect);
        // Disconnect and reconnect solo human -> NO duplicate 500 opening gold!
        disconnect(suite, solo);
        tick(suite, 5);
        reconnect(suite, solo);
        suite.check(PlayerDataProvider.get(solo).getGold() == goldBeforeReconnect,
                "reconnect does not grant duplicate 500 opening gold");

        // A death whose deadline falls within the five-second result scene must not turn into a respawn.
        HeroRespawnSystem.begin(solo, false);
        suite.clock(HeroRespawnSystem.deadline(solo.getUUID()) - 20);
        Faction winner = gm.factionOf(solo);
        var bot = AiMatchRuntime.aiPlayers().getFirst();
        var finalPosition = bot.position();
        bot.setDeltaMovement(0.2, 0, 0);
        gm.crystalDestroyed(winner, server.overworld().getGameTime());
        suite.check(gm.getPhase() == GameManager.Phase.ENDED, "crystal destruction enters ENDED phase");
        suite.check(bot.getDeltaMovement().lengthSqr() == 0 && !gm.canPrepare(bot)
                        && !AiMatchRuntime.isRegisteredAiForCurrentMatch(bot),
                "the result scene freezes AI without retaining action permissions");
        bot.setPos(finalPosition.add(1, 0, 0));
        tick(suite, 30);
        suite.check(bot.position().distanceToSqr(finalPosition) < 1e-6, "outro restores displaced AI");
        suite.check(HeroRespawnSystem.tick(solo) && solo.isSpectator() && HeroRespawnSystem.isWaiting(solo)
                        && AiMatchRuntime.hasSeats(), "the expired respawn remains frozen before restart");
        var report = gm.report().forPlayer(solo.getUUID());
        var before = new HashMap<UUID, Integer>();
        for (var ai : AiMatchRuntime.aiPlayers()) before.put(ai.getUUID(), PlayerDataProvider.get(ai).getMatchGoldEarned());
        var banner = GameManager.formatMatchAiBanner();
        var summary = AiLobbyManager.activeMatchAiSummary();
        JsonObject frozen = MatchProgress.checkpoint();
        // This in-process restart reuses the player instance. A reconnecting client has no cached rows.
        com.myriad.network.BattleSnapshots.of(solo).sendTab(new MatchTabPayload(-1, 0, List.of()));
        var sent = new java.util.ArrayList<Object>();
        suite.onSend = (viewer, packet) -> {
            if (viewer == solo && packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket delivery)
                sent.add(delivery.payload());
        };
        HeroRespawnSystem.clear();
        MatchProgress.restoreCheckpoint(server, frozen);
        var restored = GameManager.get();
        restored.onPlayerJoin(solo);
        suite.check(restored.getPhase() == GameManager.Phase.ENDED && restored.getWinner() == winner
                        && !AiMatchRuntime.hasSeats() && AiMatchRuntime.aiPlayers().isEmpty()
                        && report != null && report.equals(restored.report().forPlayer(solo.getUUID()))
                        && frozen.getAsJsonObject("match").get("pendingResults")
                            .equals(GameManager.snapshot().getAsJsonObject().get("pendingResults")),
                "a settled AI checkpoint retains the exact report and winner without restarting AI");
        tick(suite, 69);
        MatchTabPayload.sync(server);
        AiLobbyManager.sync(solo);
        suite.onSend = (viewer, packet) -> {};
        var tab = sent.stream().filter(MatchTabPayload.class::isInstance).map(MatchTabPayload.class::cast)
                .reduce((a, b) -> b).orElseThrow(() -> new AssertionError("Missing restored packet, received: " + sent.stream().map(o -> o.getClass().getSimpleName()).toList()));
        var lobby = sent.stream().filter(AiLobbySnapshotPayload.class::isInstance).map(AiLobbySnapshotPayload.class::cast)
                .reduce((a, b) -> b).orElseThrow(() -> new AssertionError("Missing restored packet, received: " + sent.stream().map(o -> o.getClass().getSimpleName()).toList()));
        suite.check(tab.players().size() == 6 && tab.aiBanner().equals(banner)
                        && tab.players().stream().allMatch(row -> row.id().equals(solo.getUUID())
                                ? !row.ai() : row.ai() && !row.aiTag().isEmpty() && before.get(row.id()) == row.gold())
                        && lobby.activeMatchHumans() == 1 && lobby.activeMatchAis() == 5
                        && lobby.activeMatchAiSummary().equals(summary),
                "Restored ending sends the frozen identities, earned gold, AI banner and lobby counts");
        suite.check(restored.getPhase() == GameManager.Phase.ENDED && HeroRespawnSystem.tick(solo)
                        && HeroRespawnSystem.isWaiting(solo) && solo.isSpectator()
                        && PlayerDataProvider.get(solo).getGold() == goldBeforeReconnect,
                "restoring the ending neither revives a defeated player nor repays the opening purse");
        tick(suite, 1);
        var reset = GameManager.snapshot().getAsJsonObject();
        suite.check(restored.getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats()
                        && AiMatchRuntime.aiPlayers().isEmpty() && !HeroRespawnSystem.isWaiting(solo) && !solo.isSpectator()
                        && reset.getAsJsonArray("pendingRoundReset").isEmpty() && !reset.has("pendingResults"),
                "the original 100th tick consumes the result and leaves no pending AI resets");

        frozen.getAsJsonObject("match").remove("pendingResults");
        MatchProgress.restoreCheckpoint(server, frozen);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING
                        && GameManager.snapshot().getAsJsonObject().getAsJsonArray("pendingAiRestartReturn").size() == 1,
                "an ENDED marker without a frozen result still follows no-fault AI restart handling");
    }

    private static LobbyNetworking.Seat seatOf(LobbyNetworking.Snapshot snap, UUID id) {
        return snap.seats().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    private static void disconnect(ArenaFixtureChecks.Suite suite, ServerPlayer player) {
        GameManager.get().onPlayerQuit(player);
        suite.server.getPlayerList().getPlayers().remove(player);
        suite.server.getPlayerList().getPlayersByUUID().remove(player.getUUID());
    }

    private static void reconnect(ArenaFixtureChecks.Suite suite, ServerPlayer player) {
        suite.server.getPlayerList().getPlayers().add(player);
        suite.server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        GameManager.get().onPlayerJoin(player);
    }
}
