package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.InputFailure;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.lobby.MatchSpectators;
import com.myriad.integration.RealmParticipation;
import com.myriad.integration.RealmSession;
import com.myriad.network.NetworkSetup;
import com.myriad.network.payload.MatchTabPayload;
import com.myriad.network.payload.TeamStatusPayload;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import io.netty.channel.ChannelFutureListener;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Automated verification for Issue #361: clientless AI match foundation, authoritative movement and
 * action boundary parity, server-bounded AI stat assists, clientless Hanze ice barrier ownership,
 * stall recovery / no-penalty abort, and idempotent cleanup.
 */
public final class AiFoundationChecks {
    private AiFoundationChecks() {}

    public static void run(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        try {
            AiMatchRuntime.setDefaultControllerFactory(seat -> AiSeatController.IDLE);
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");

            DuelBotChecks.run(suite);
            testValidationAndBounds(suite, server);
            testFullLifecycleMovementActionsAndParity(suite, server);
            testHumanVsAiIdenticalInitialStateParity(suite, server);
            testStatAssistSingleApplicationAndIsolation(suite, server);
            testClientlessHanzeIceBarriers(suite, server);
            testStallRecoveryAbortAndIdempotentCleanup(suite, server);

            helper.succeed();
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            AiMatchRuntime.setFaultRecoveryTicks(AiMatchRuntime.DEFAULT_FAULT_RECOVERY_TICKS);
            AiMatchRuntime.setDefaultControllerFactory(null);
            AiMatchRuntime.cleanup(server);
            if (GameManager.get() != null) {
                GameManager.get().resetToLobby(server, false);
            }
            suite.removePlayers();
        }
    }

    private static void testValidationAndBounds(ArenaFixtureChecks.Suite suite, MinecraftServer server) throws Exception {
        // Legal bounds and 5% step checks.
        suite.check(AiStatAssist.validate(50, 100, 200).valid(), "50/100/200 stat assist is valid");
        suite.check(AiStatAssist.validate(55, 195, 105).valid(), "5% step stat assist is valid");
        suite.check(!AiStatAssist.validate(45, 100, 100).valid(), "below 50% rejected");
        suite.check(!AiStatAssist.validate(205, 100, 100).valid(), "above 200% rejected");
        suite.check(!AiStatAssist.validate(100, 51, 100).valid(), "non-5% step 51 rejected");
        suite.check(!AiStatAssist.validate(100, 100, 103).valid(), "non-5% step 103 rejected");
        suite.check(!AiStatAssist.validateForSeat(ParticipantType.HUMAN, 120, 100, 100).valid(),
                "human seat with non-100% assist must be rejected");
        suite.check(AiStatAssist.validateForSeat(ParticipantType.HUMAN, 100, 100, 100).valid(),
                "human seat with 100% default assist is allowed");

        boolean invalidWindowRejected = false;
        try {
            AiMatchRuntime.setFaultRecoveryTicks(199);
        } catch (IllegalArgumentException expected) {
            invalidWindowRejected = true;
        }
        suite.check(invalidWindowRejected, "fault recovery below 10s rejected");

        // Reject human seat assist or UUID collision at startSeatedMatch entry.
        ServerPlayer human = suite.player(1);
        List<MatchSeat.Spec> badHumanAssist = List.of(
                new MatchSeat.Spec(ParticipantType.HUMAN, human.getUUID(), human.getName().getString(),
                        Faction.GUARDIAN, null, AiStatAssist.uniform(150)),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE));
        suite.check(!GameManager.get().startSeatedMatch(server, List.of(human), badHumanAssist),
                "startSeatedMatch rejects non-default assist on human seat");
        suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats(),
                "rejected start leaves match WAITING and seat table empty");

        List<MatchSeat.Spec> collidingUuid = List.of(
                MatchSeat.Spec.human(human.getUUID(), human.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.ai(human.getUUID(), "", Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE));
        suite.check(!GameManager.get().startSeatedMatch(server, List.of(human), collidingUuid),
                "startSeatedMatch rejects AI UUID colliding with human");

        // Reject AI match when arena mode is 5v5.
        suite.command("myriad arena 5v5");
        List<MatchSeat.Spec> valid3v3 = defaultSpecs(human);
        suite.check(!GameManager.get().startSeatedMatch(server, List.of(human), valid3v3),
                "startSeatedMatch rejects 5v5 mode");
        suite.command("myriad arena 3v3");
        suite.removePlayers();
    }

    private static void checkLanePreparation(ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        // Between the fixture's two outer towers, away from either spawn. A previous
        // round may have left a short-lived ticket here in the same GameTest world.
        var bridge = ChunkPos.containing(new BlockPos(336, 64, 64));
        var storage = MatchArena.arenaLevel(server).getChunkSource().getDataStorage().get(TicketStorage.TYPE);
        var combat = BuiltInRegistries.TICKET_TYPE.getOptional(Identifier.fromNamespaceAndPath("myriad", "combat"))
                .orElseThrow();
        storage.removeTicketWithRadius(combat, bridge, 1);
        AiMatchRuntime.tickServer(server, server.overworld().getGameTime());
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PICKING && combat.timeout() == 60
                        && storage.getTickets(bridge.pack()).stream().anyMatch(ticket -> ticket.getType() == combat
                        && ticket.getTicketLevel() == ChunkLevel.byStatus(FullChunkStatus.FULL) - 1),
                "the AI countdown requests the missing mid-lane crossing with a short-lived radius-one ticket");
    }

    private static void checkAdvancementIsolation(ArenaFixtureChecks.Suite suite, MinecraftServer server,
            ServerPlayer human) {
        var definitions = server.getAdvancements();
        var advancement = definitions.getAllAdvancements().stream()
                .filter(holder -> !holder.value().criteria().isEmpty()).findFirst().orElseThrow();
        var criterion = advancement.value().criteria().keySet().iterator().next();
        var listeners = human.getAdvancements().getTriggerMapForType(CriteriaTriggers.INVENTORY_CHANGED);
        suite.check(listeners != null && !listeners.isEmpty(), "human retains vanilla advancement listeners");
        var progress = new java.util.HashSet<>(List.of(human.getAdvancements().getOrStartProgress(advancement)));
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            var tracker = ai.getAdvancements();
            tracker.reload(definitions);
            CriteriaTriggers.TICK.trigger(ai);
            var state = tracker.getOrStartProgress(advancement);
            suite.check(progress.add(state) && state.getCriterion(criterion) != null
                            && !tracker.award(advancement, criterion) && !state.hasProgress()
                            && tracker.getTriggerMapForType(CriteriaTriggers.INVENTORY_CHANGED) == null,
                    "each AI supports isolated vanilla progress queries without rewards or listeners");
        }
        suite.check(human.getAdvancements().getTriggerMapForType(CriteriaTriggers.INVENTORY_CHANGED) == listeners
                        && !listeners.isEmpty(), "AI reload leaves human advancement listeners intact");
    }

    private static void testFullLifecycleMovementActionsAndParity(ArenaFixtureChecks.Suite suite,
            MinecraftServer server) throws Exception {
        List<Packet<?>> observedPackets = new ArrayList<>();
        ServerPlayer human = createObservingHuman(suite, server, 10, observedPackets);
        GameManager gm = GameManager.get();

        List<MatchSeat.Spec> specs = defaultSpecs(human);
        suite.check(gm.startSeatedMatch(server, List.of(human), specs), "startSeatedMatch succeeds for 3v3");
        suite.check(gm.getPhase() == GameManager.Phase.PICKING, "entered PICKING phase");
        suite.check(gm.seats().size() == 6 && AiMatchRuntime.aiSeats().size() == 5, "6 seats with 5 AI registered");

        // Retain the original six for movement and action parity independently of the available pool.
        var aiPool = List.of(
                CharacterType.HANZE, CharacterType.QINGLUO, CharacterType.FENJUE,
                CharacterType.LUOXIA, CharacterType.TIANXING).iterator();
        long tick = server.overworld().getGameTime() + 1;
        lockDraft(suite, server, id -> id.equals(human.getUUID()) ? CharacterType.CHIXIAO : aiPool.next());
        suite.check(gm.queuePreparationDeadline() >= 0, "entered 15s opening sequence");
        suite.check(AiMatchRuntime.aiPlayers().size() == 5, "all 5 clientless AI entities spawned on preparation");
        checkLanePreparation(suite, server);

        checkAdvancementIsolation(suite, server, human);

        // Verify vanilla PlayerList isolation and unlisted PlayerInfo (listed = false).
        suite.check(server.getPlayerList().getPlayers().size() == 1
                && server.getPlayerList().getPlayers().getFirst() == human,
                "vanilla PlayerList contains strictly human players, zero AI");
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            suite.check(server.getPlayerList().getPlayer(ai.getUUID()) == null,
                    "PlayerList UUID index does not contain AI");
            suite.check(ai.level().players().contains(ai), "AI exists in arena ServerLevel.players()");
            suite.check(ai.connection.hasClientLoaded(), "AI client load immediately acknowledged (no 60t invuln)");
            suite.check(!ai.isInvulnerableTo(ai.level(), ai.damageSources().generic()),
                    "AI has no residual load or dimension-change invulnerability");
            suite.check(!RealmSession.isMember(ai.getUUID()) && !new RealmParticipation().test(ai),
                    "AI is never forged into Zero Realm human membership");
        }

        List<ClientboundPlayerInfoUpdatePacket> addPackets = observedPackets.stream()
                .filter(ClientboundPlayerInfoUpdatePacket.class::isInstance)
                .map(ClientboundPlayerInfoUpdatePacket.class::cast)
                .filter(p -> p.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER))
                .toList();
        suite.check(!addPackets.isEmpty(), "human observer received PlayerInfo ADD_PLAYER for spawned AIs");
        for (var pkt : addPackets) {
            suite.check(!pkt.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED),
                    "AI PlayerInfo omits UPDATE_LISTED so vanilla online list hides AI");
        }

        // Late-joiner / reconnect receives unlisted PlayerInfo profiles too.
        List<Packet<?>> latePackets = new ArrayList<>();
        ServerPlayer lateViewer = createObservingHuman(suite, server, 11, latePackets);
        AiMatchRuntime.syncProfilesToViewer(lateViewer);
        suite.check(latePackets.stream().anyMatch(p -> p instanceof ClientboundPlayerInfoUpdatePacket info
                && info.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)
                && !info.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED)
                && info.entries().size() == 5),
                "late-joining human receives all 5 unlisted AI profiles");

        // Advance past 15s preparation into PLAYING.
        tick = gm.queuePreparationDeadline();
        suite.clock(tick);
        suite.tick();
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING, "transitioned to PLAYING");
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            PlayerData d = PlayerDataProvider.get(ai);
            suite.check(d.getGold() == PlayerData.OPENING_PURSE_GOLD && d.getMatchGoldEarned() == 500,
                    "AI receives opening 500 gold exactly once");
            d.grantOpeningPurse();
            suite.check(d.getGold() == PlayerData.OPENING_PURSE_GOLD, "repeat grantOpeningPurse does not duplicate gold");
            suite.check(ai.gameMode.getGameModeForPlayer() == GameType.ADVENTURE, "AI is in ADVENTURE mode");
        }

        // Verify MatchTabPayload and TeamStatusPayload resolve live AI data (not offline 0/0).
        suite.check(QueueLobby.snapshot(lateViewer).seats().isEmpty(), "ordinary nonparticipant receives no AI appearances");
        suite.check(MatchSpectators.enter(lateViewer), "admit free-camera viewer after the draft");
        var watching = QueueLobby.snapshot(lateViewer);
        suite.check(!watching.participant() && watching.picker().isEmpty() && watching.seats().size() == 5
                && watching.seats().stream().allMatch(row -> row.ai() && !row.id().equals(human.getUUID())
                && row.name().isEmpty() && row.faction().isEmpty() && row.shownRole().isEmpty() && row.aiTag().isEmpty()
                && !row.role().isBlank() && row.role().equals(AiMatchRuntime.seat(row.id()).lockedCharacterId())),
                "admitted viewer receives only AI appearance keys, no human seats, team, draft or difficulty");
        MatchTabPayload.sync(server);
        suite.check(latePackets.stream().noneMatch(packet -> packet instanceof
                net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof MatchTabPayload), "free camera receives no scoreboard");
        MatchSpectators.restoreMode(lateViewer);
        suite.check(QueueLobby.snapshot(lateViewer).seats().isEmpty(), "leaving free camera revokes appearance keys");
        MatchTabPayload tabPayload = observedPackets.stream()
                .filter(net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket.class::isInstance)
                .map(p -> ((net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket) p).payload())
                .filter(MatchTabPayload.class::isInstance)
                .map(MatchTabPayload.class::cast)
                .reduce((a, b) -> b)
                .orElse(null);
        suite.check(tabPayload != null && tabPayload.players().size() == 6
                && tabPayload.players().stream().allMatch(e -> e.level() >= 1 && e.gold() >= 500),
                "MatchTabPayload resolves all 6 seats (including 5 clientless AIs) with live level and gold");
        TeamStatusPayload teamStatus = TeamStatusPayload.snapshotFor(server, gm, human, tick);
        suite.check(teamStatus.members().size() == 2 && teamStatus.members().stream().allMatch(TeamStatusPayload.Member::online),
                "TeamStatusPayload shows both AI teammates as online with live state");

        // Server-authoritative movement, gravity, wall collision, bounded turn rate, and single input per tick.
        AiHeroPlayer enemyAi = AiMatchRuntime.aiPlayers().stream()
                .filter(p -> gm.factionOf(p) == Faction.DESTRUCTION)
                .findFirst().orElseThrow();
        AiHeroPlayer allyAi = AiMatchRuntime.aiPlayers().stream()
                .filter(p -> gm.factionOf(p) == Faction.GUARDIAN)
                .findFirst().orElseThrow();
        ServerLevel arena = MatchArena.arenaLevel(server);
        enemyAi.setNoGravity(false);
        enemyAi.teleportTo(40.5, 64.0, 40.5);
        enemyAi.setYRot(0.0F);
        enemyAi.setXRot(0.0F);
        enemyAi.setDeltaMovement(Vec3.ZERO);

        long moveTick = tick + 1;
        suite.check(enemyAi.motion().submitMove(new AiMotionController.MoveInput(1.0F, 0.0F, false, false, false), moveTick),
                "first move input in a tick accepted");
        suite.check(!enemyAi.motion().submitMove(new AiMotionController.MoveInput(-1.0F, 0.0F, false, false, false), moveTick),
                "second move input in same tick rejected");
        suite.check(enemyAi.motion().submitAim(90.0F, 15.0F, 15.0F, moveTick), "bounded aim accepted");
        suite.clock(moveTick);
        suite.tick();
        suite.check(Math.abs(enemyAi.getYRot() - 15.0F) < 0.01F,
                "turn rate strictly clamped to maxDegPerTick (15 deg)");
        suite.check(enemyAi.getLastClientMoveIntent().lengthSqr() > 0.01,
                "getLastClientMoveIntent mirrors actual movement input");

        double startZ = enemyAi.getZ();
        enemyAi.setYRot(0.0F);
        for (int i = 1; i <= 6; i++) {
            long t = moveTick + i;
            enemyAi.motion().submitMove(new AiMotionController.MoveInput(1.0F, 0.0F, false, false, false), t);
            suite.clock(t);
            suite.tick();
        }
        suite.check(enemyAi.getZ() > startZ + 0.5, "AI advances forward under server-authoritative physics");

        // Wall collision check: build a 3-wide, 3-tall solid stone wall 2 blocks ahead along +Z.
        int wallBlockX = Mth.floor(enemyAi.getX());
        int wallBlockZ = Mth.floor(enemyAi.getZ()) + 2;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = 0; dy <= 2; dy++) {
                arena.setBlockAndUpdate(new BlockPos(wallBlockX + dx, 64 + dy, wallBlockZ), Blocks.STONE.defaultBlockState());
            }
        }
        double wallZ = wallBlockZ;
        for (int i = 1; i <= 16; i++) {
            long t = moveTick + 6 + i;
            enemyAi.motion().submitMove(new AiMotionController.MoveInput(1.0F, 0.0F, false, false, false), t);
            suite.clock(t);
            suite.tick();
        }
        suite.check(enemyAi.getZ() <= wallZ - 0.25,
                "AI cannot walk through solid wall (pos=" + enemyAi.position() + ", wallZ=" + wallZ + ")");
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = 0; dy <= 2; dy++) {
                arena.setBlockAndUpdate(new BlockPos(wallBlockX + dx, 64 + dy, wallBlockZ), Blocks.AIR.defaultBlockState());
            }
        }

        // Jump + gravity check.
        long jumpTick = moveTick + 23;
        enemyAi.motion().submitMove(new AiMotionController.MoveInput(0.0F, 0.0F, true, false, false), jumpTick);
        suite.clock(jumpTick);
        suite.tick();
        suite.check(enemyAi.getY() > 64.05 || enemyAi.getDeltaMovement().y > 0.1, "AI jump lifts off ground");
        for (int i = 1; i <= 15; i++) {
            suite.clock(jumpTick + i);
            suite.tick();
        }
        suite.check(Math.abs(enemyAi.getY() - 64.0) < 0.05 && enemyAi.onGround(), "gravity returns AI to ground");

        // Stun blocks movement and rejects attacks/skills with identical InputFailure.
        PlayerData enemyData = PlayerDataProvider.get(enemyAi);
        enemyData.setBuff("g1_stun", 10);
        double stunX = enemyAi.getX();
        double stunZ = enemyAi.getZ();
        long stunTick = jumpTick + 16;
        enemyAi.motion().submitMove(new AiMotionController.MoveInput(1.0F, 0.0F, true, true, false), stunTick);
        var stunCast = AiActionGateway.INSTANCE.castSkill(enemyAi, CharacterType.SLOT_Q);
        suite.check(!stunCast.accepted() && "stun".equals(stunCast.reason()),
                "stunned AI skill cast rejected with STUN");
        suite.clock(stunTick);
        suite.tick();
        suite.check(Math.hypot(enemyAi.getX() - stunX, enemyAi.getZ() - stunZ) < 0.05,
                "stunned AI cannot voluntarily walk");
        enemyData.setBuff("g1_stun", 0);

        // Action boundary parity: unlearned skill rejected, learning & casting succeeds, cooldown blocks recast.
        AiHeroPlayer aiFenjue = findAiByRole("fenjue");
        var unlearned = AiActionGateway.INSTANCE.castSkill(aiFenjue, CharacterType.SLOT_Q);
        suite.check(!unlearned.accepted() && "unlearned".equals(unlearned.reason()),
                "unlearned AI skill cast rejected with UNLEARNED");
        String qSkillId = FirstGroupSkills.node("fenjue", 2).getId();
        suite.check(AiActionGateway.INSTANCE.learnOrUpgradeSkill(aiFenjue, qSkillId).accepted(),
                "AI learns Q skill through ProgressAction");
        suite.check(AiActionGateway.INSTANCE.castSkill(aiFenjue, CharacterType.SLOT_Q).accepted(),
                "AI casts learned Q skill through SkillSystem");
        var onCd = AiActionGateway.INSTANCE.castSkill(aiFenjue, CharacterType.SLOT_Q);
        suite.check(!onCd.accepted() && ("cooldown".equals(onCd.reason()) || "channel".equals(onCd.reason()) || "link".equals(onCd.reason())),
                "AI second immediate Q cast rejected by cooldown/channel/link");

        // Progression & shop parity: stale quote rejected, valid quote buys 4 points + specialization, off-fountain supply rejected, in-fountain supply succeeds.
        PlayerData aiProgData = PlayerDataProvider.get(allyAi);
        aiProgData.addWalletGold(5000);
        suite.check(!AiActionGateway.INSTANCE.buyAttributeWithQuote(allyAi, "strength", 0, 1L).accepted(),
                "stale attribute quote rejected for AI");
        for (int r = 0; r < 4; r++) {
            suite.check(AiActionGateway.INSTANCE.buyAttribute(allyAi, "strength").accepted(),
                    "AI buys strength rank " + (r + 1));
        }
        suite.check(aiProgData.firstGroupAttribute("strength") == 4, "AI reached rank 4 strength");
        suite.check(AiActionGateway.INSTANCE.chooseSpecialization(
                allyAi, com.myriad.character.AttributeSpecializations.Option.ARMOR_PIERCE.actionId(), 4).accepted(),
                "AI selects rank-4 specialization via ProgressAction");
        suite.check(aiProgData.specialization("strength") == 1, "specialization persisted");

        allyAi.teleportTo(70.5, 64.0, 70.5);
        suite.check(!AiActionGateway.INSTANCE.buySupply(allyAi, "blood_pill").accepted(),
                "off-fountain supply purchase rejected for AI");
        BlockPos guardianFountain = LaneSystem.fountainPoint(Faction.GUARDIAN);
        allyAi.teleportTo(guardianFountain.getX() + 0.5, guardianFountain.getY() + 1.0, guardianFountain.getZ() + 0.5);
        suite.check(AiActionGateway.INSTANCE.buySupply(allyAi, "blood_pill").accepted(),
                "in-fountain supply purchase succeeds for AI");
        allyAi.setHealth(Math.max(1.0F, allyAi.getMaxHealth() * 0.5F));
        testBloodPill(suite, allyAi);

        // Recall start + movement cancel.
        allyAi.teleportTo(45.5, 64.0, 45.5);
        suite.check(AiActionGateway.INSTANCE.requestRecall(allyAi).accepted(), "AI starts recall");
        suite.check(com.myriad.game.lobby.RecallSystem.channelDuration(allyAi) == 100,
                "3v3 recall takes five seconds");
        allyAi.teleportTo(47.5, 64.0, 45.5);
        suite.clock(stunTick + 2);
        suite.tick();
        suite.check(!com.myriad.game.lobby.RecallSystem.isChanneling(allyAi), "moving cancels AI recall");

        // Minion sharing parity: advance to first wave so an enemy minion is guaranteed, and verify
        // human and AI teammate within 12 blocks share lane XP/gold identically.
        long waveTick = Math.max(stunTick + 10, gm.getMatchStartTime() + GameManager.combatTempo().firstWaveTicks());
        suite.clock(waveTick);
        suite.tick();
        human.teleportTo(50.5, 64.0, 50.5);
        allyAi.teleportTo(54.5, 64.0, 50.5);
        int humanXpBefore = PlayerDataProvider.get(human).getXp();
        int humanGoldBefore = PlayerDataProvider.get(human).getGold();
        int aiXpBefore = PlayerDataProvider.get(allyAi).getXp();
        int aiGoldBefore = PlayerDataProvider.get(allyAi).getGold();
        List<net.minecraft.world.entity.Mob> enemyMinions = suite.units("MELEE", Faction.DESTRUCTION);
        LivingEntity enemyMinion = enemyMinions.isEmpty() ? null : enemyMinions.getFirst();
        suite.check(enemyMinion != null, "first minion wave spawned an enemy minion for sharing test");
        enemyMinion.teleportTo(52.5, 64.0, 50.5);
        DamageCalc.dealBasicDamage(allyAi, enemyMinion, 5000.0F, DamageCalc.Kind.PHYSICAL);
        suite.check(PlayerDataProvider.get(allyAi).getGold() > aiGoldBefore
                && PlayerDataProvider.get(allyAi).getXp() > aiXpBefore,
                "AI last-hitting enemy minion earns gold and XP");
        suite.check(PlayerDataProvider.get(human).getXp() > humanXpBefore
                && PlayerDataProvider.get(human).getGold() >= humanGoldBefore,
                "nearby human teammate shares XP from AI last-hit");

        // Death clears AI pending inputs/targets and triggers formal HeroRespawnSystem countdown -> fountain respawn.
        AtomicInteger deathCallbacks = new AtomicInteger();
        AiMatchRuntime.setController(enemyAi.getUUID(), new AiSeatController() {
            @Override
            public void tick(net.minecraft.server.level.ServerPlayer player, MatchSeat seat, AiMotionController motion,
                    AiActionGateway actions, long gameTime) {}

            @Override
            public void onDeath(net.minecraft.server.level.ServerPlayer player, MatchSeat seat) {
                deathCallbacks.incrementAndGet();
            }

            @Override
            public boolean isLegitimatelyWaiting(net.minecraft.server.level.ServerPlayer player, long gameTime) {
                return true;
            }
        });
        long deathTick = waveTick + 10;
        suite.clock(deathTick);
        enemyAi.motion().submitMove(new AiMotionController.MoveInput(1.0F, 0.0F, true, true, false), deathTick);
        enemyAi.teleportTo(52.0, 64.0, 52.0);
        human.teleportTo(50.0, 64.0, 52.0);
        DamageCalc.dealDamage(human, enemyAi, 99999.0F, DamageCalc.Kind.TRUE);
        suite.check(HeroRespawnSystem.isWaiting(enemyAi) && enemyAi.isSpectator(),
                "killed AI enters formal HeroRespawnSystem waiting state");
        suite.check(deathCallbacks.get() == 1, "AI controller onDeath fired immediately");
        suite.check(gm.killsOf(human) == 1 && gm.deathsOf(enemyAi) == 1,
                "hero kill/death credited across human and AI");
        long expectedDeadline = HeroRespawnSystem.deadline(enemyAi.getUUID());
        suite.check(expectedDeadline > server.overworld().getGameTime(), "AI respawn deadline matches formal rule");
        enemyAi.setHealth(0);
        enemyAi.die(enemyAi.damageSources().generic());
        suite.check(enemyAi.isAlive() && enemyAi.isSpectator(), "late death keeps waiting AI entity alive");
        enemyAi.setHealth(0);
        suite.tick();
        suite.check(enemyAi.isAlive() && enemyAi.isSpectator()
                && HeroRespawnSystem.deadline(enemyAi.getUUID()) == expectedDeadline
                && deathCallbacks.get() == 1 && gm.deathsOf(enemyAi) == 1 && gm.killsOf(human) == 1,
                "late health write preserves entity, deadline and single kill credit");
        suite.clock(expectedDeadline);
        suite.tick();
        suite.check(!HeroRespawnSystem.isWaiting(enemyAi) && !enemyAi.isSpectator()
                && enemyAi.getHealth() >= enemyAi.getMaxHealth() - 0.1F,
                "AI respawns at fountain with full health and ADVENTURE mode");

        // Tower order and crystal destruction by AI wins the match cleanly.
        List<net.minecraft.world.entity.Mob> towers = suite.units("TOWER", Faction.DESTRUCTION);
        List<net.minecraft.world.entity.Mob> crystals = suite.units("CRYSTAL", Faction.DESTRUCTION);
        LivingEntity crystal = crystals.isEmpty() ? null : crystals.getFirst();
        suite.check(crystal != null && !towers.isEmpty(), "3v3 arena has destruction towers and crystal");
        float crystalBefore = LaneSystem.health(crystal);
        DamageCalc.dealBasicDamage(allyAi, crystal, 200.0F, DamageCalc.Kind.PHYSICAL);
        suite.check(LaneSystem.health(crystal) == crystalBefore,
                "AI cannot damage enemy crystal before towers fall");
        // Destroy towers in exact lane tier order (tier 1 -> tier 2) matching ArenaFixtureChecks.winAndRestart().
        for (int tier : LaneSystem.enabledTowerTiers()) {
            BlockPos pos = LaneSystem.towerPoint(Faction.DESTRUCTION, LaneSystem.Lane.MID, tier);
            LivingEntity current = towers.stream().filter(t -> t.blockPosition().equals(pos)).findFirst().orElseThrow();
            current.damageCooldownTime = 0;
            allyAi.teleportTo(current.getX() - 2.0, current.getY(), current.getZ());
            DamageCalc.dealBasicDamage(allyAi, current, 10_000_000.0F, DamageCalc.Kind.TRUE);
            suite.check(!current.isAlive(), "AI destroys destruction mid tower tier " + tier);
        }
        crystal.damageCooldownTime = 0;
        allyAi.teleportTo(crystal.getX() - 2.0, crystal.getY(), crystal.getZ());
        DamageCalc.dealBasicDamage(allyAi, crystal, 10_000_000.0F, DamageCalc.Kind.TRUE);
        suite.check(gm.getPhase() == GameManager.Phase.ENDED && gm.getWinner() == Faction.GUARDIAN,
                "AI destroying enemy crystal ends match with GUARDIAN victory");

        // Verify zero AI stats or advancement files written to disk.
        Path statsDir = server.getWorldPath(LevelResource.PLAYER_STATS_DIR);
        Path advDir = server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR);
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            suite.check(!Files.exists(statsDir.resolve(ai.getUUID() + ".json")),
                    "no vanilla stats file created for AI");
            suite.check(!Files.exists(advDir.resolve(ai.getUUID() + ".json")),
                    "no vanilla advancements file created for AI");
        }

        // The frozen ending lasts 100 server ticks, including clientless seats.
        suite.clock(expectedDeadline + 100);
        suite.tick();
        suite.check(gm.getPhase() == GameManager.Phase.WAITING && AiMatchRuntime.aiPlayers().isEmpty(),
                "post-match reset clears all AI entities and seats");
        suite.check(observedPackets.stream().anyMatch(ClientboundPlayerInfoRemovePacket.class::isInstance),
                "human observer received PlayerInfoRemovePacket on cleanup");
        suite.removePlayers();
    }

    /**
     * Strict paired parity check: human and 100%-assist AI under identical initial state verify
     * matching skill cost/cooldown, melee/mage/bow actions, control duration, respawn duration,
     * team signal admission, and disconnect non-shrinking roster/remake behavior.
     */
    private static void testHumanVsAiIdenticalInitialStateParity(ArenaFixtureChecks.Suite suite,
            MinecraftServer server) {
        ServerPlayer human1 = suite.player(50);
        ServerPlayer human2 = suite.player(51);
        GameManager gm = GameManager.get();

        // 2 humans (1 Guardian, 1 Destruction) + 4 AIs (2 Guardian, 2 Destruction), all 100% default assist.
        List<MatchSeat.Spec> specs = List.of(
                MatchSeat.Spec.human(human1.getUUID(), human1.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.human(human2.getUUID(), human2.getName().getString(), Faction.DESTRUCTION),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE));
        suite.check(gm.startSeatedMatch(server, List.of(human1, human2), specs), "start 2-human + 4-AI parity match");

        // Assign roles explicitly by faction so aiFenjue/aiLuoxia are DESTRUCTION (hostile to human1 GUARDIAN).
        List<CharacterType> guardianAiRoles = new ArrayList<>(List.of(CharacterType.HANZE, CharacterType.QINGLUO));
        List<CharacterType> destructionAiRoles = new ArrayList<>(List.of(CharacterType.FENJUE, CharacterType.LUOXIA));
        lockDraft(suite, server, id -> {
            if (id.equals(human1.getUUID())) return CharacterType.CHIXIAO;
            if (id.equals(human2.getUUID())) return CharacterType.TIANXING;
            return (gm.queueFaction(id) == Faction.GUARDIAN ? guardianAiRoles : destructionAiRoles).removeFirst();
        });
        long tick = gm.queuePreparationDeadline();
        suite.clock(tick);
        suite.tick();

        AiHeroPlayer aiHanze = findAiByRole("hanze");
        AiHeroPlayer aiLuoxia = findAiByRole("luoxia");
        AiHeroPlayer aiFenjue = findAiByRole("fenjue");

        AiMovementChecks.leaveOpeningCamp(suite, findAiByRole("qingluo"), human1, tick);
        tick += 48;

        // 1. Melee attack parity: no target rejected with ATTACK_TARGET; valid enemy in sight hits and resets recovery.
        aiFenjue.teleportTo(55.5, 64.0, 55.5);
        aiFenjue.setYRot(0.0F);
        aiFenjue.setXRot(0.0F);
        // Ensure full attack recovery.
        for (int i = 1; i <= 35; i++) {
            suite.clock(tick + i);
            suite.tick();
        }
        long meleeTick = tick + 36;
        suite.clock(meleeTick);
        var airWhiff = AiActionGateway.INSTANCE.meleeAttack(aiFenjue);
        suite.check(!airWhiff.accepted() && "attack_target".equals(airWhiff.reason()),
                "AI melee with no target rejected with ATTACK_TARGET");

        human1.teleportTo(55.5, 64.0, 57.5);
        human1.setHealth(human1.getMaxHealth());
        float hpBeforeMelee = human1.getHealth();
        var meleeHit = AiActionGateway.INSTANCE.meleeAttack(aiFenjue);
        suite.check(meleeHit.accepted() && human1.getHealth() < hpBeforeMelee,
                "AI authoritative melee hits enemy in sight and deals damage (accepted=" + meleeHit.accepted()
                        + ", reason=" + meleeHit.reason() + ", hp=" + human1.getHealth() + "/" + hpBeforeMelee + ")");

        // 2. Mage MagicBullet parity: clientless AI mage fires valid projectile via MagicBullet.tryFire.
        aiHanze.teleportTo(60.5, 64.0, 60.5);
        aiHanze.setYRot(0.0F);
        aiHanze.setXRot(0.0F);
        suite.check(AiActionGateway.INSTANCE.basicAttack(aiHanze).accepted(),
                "AI mage basicAttack fires MagicBullet and starts recovery cooldown");
        var mageCd = AiActionGateway.INSTANCE.basicAttack(aiHanze);
        suite.check(!mageCd.accepted() && "recovering".equals(mageCd.reason()),
                "AI mage immediate second shot rejected with RECOVERING");

        // 3. Luoxia bow gesture parity: PRESS -> draw -> RELEASE via LuoxiaBow.input.
        aiLuoxia.teleportTo(65.5, 64.0, 65.5);
        aiLuoxia.setYRot(0.0F);
        aiLuoxia.setXRot(0.0F);
        suite.check(AiActionGateway.INSTANCE.luoxiaBowInput(aiLuoxia,
                com.myriad.character.skills.luoxia.LuoxiaBow.PRESS, 1).accepted(),
                "AI Luoxia bow PRESS starts drawing");
        suite.check(com.myriad.character.skills.luoxia.LuoxiaBow.drawing(aiLuoxia),
                "AI Luoxia bow state is drawing");
        for (int i = 1; i <= 12; i++) {
            suite.clock(meleeTick + i);
            suite.tick();
        }
        suite.check(AiActionGateway.INSTANCE.luoxiaBowInput(aiLuoxia,
                com.myriad.character.skills.luoxia.LuoxiaBow.RELEASE, 1).accepted(),
                "AI Luoxia bow RELEASE fires arrow and exits draw");

        // 4. Team signal admission parity: legal in-range signal accepted, out-of-range signal rejected.
        long sigTick = meleeTick + 14;
        suite.clock(sigTick);
        Vec3 nearPoint = aiHanze.position().add(0.0, 0.2, 4.0);
        Vec3 farPoint = aiHanze.position().add(0.0, 0.2, 40.0);
        suite.check(AiActionGateway.INSTANCE.sendTeamSignal(aiHanze,
                new com.myriad.network.payload.TeamSignalRequest(
                        com.myriad.game.signal.TeamSignalKind.ATTACK.ordinal(), nearPoint)).accepted(),
                "AI legal in-range team signal accepted");
        suite.check(!AiActionGateway.INSTANCE.sendTeamSignal(aiHanze,
                new com.myriad.network.payload.TeamSignalRequest(
                        com.myriad.game.signal.TeamSignalKind.ATTACK.ordinal(), farPoint)).accepted(),
                "AI out-of-range team signal rejected");

        // 5. Same-level respawn wait parity between human and AI.
        suite.check(PlayerDataProvider.get(human1).getLevel() == PlayerDataProvider.get(aiFenjue).getLevel(),
                "same level for respawn parity");
        long elapsed = gm.getMatchElapsedTicks(sigTick);
        int expectedWait = HeroRespawnSystem.waitTicks(PlayerDataProvider.get(human1).getLevel(), elapsed, false);
        HeroRespawnSystem.begin(human1, false);
        HeroRespawnSystem.begin(aiFenjue, false);
        suite.check(HeroRespawnSystem.deadline(human1.getUUID()) == sigTick + expectedWait
                && HeroRespawnSystem.deadline(aiFenjue.getUUID()) == sigTick + expectedWait,
                "human and AI share identical respawn deadline");
        HeroRespawnSystem.reset(server, List.of(human1.getUUID(), aiFenjue.getUUID()));

        // 6. EarlyRemake counts only human seats: online humans (1v1) never misclassify AIs as offline.
        suite.clock(sigTick + 450);
        suite.tick();
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING && !gm.remakeView().active(),
                "clientless AIs are never miscounted as disconnected humans by EarlyRemake");

        testLuoxiaDisengage(suite, aiLuoxia, human1, sigTick + 451);
        AiMovementChecks.retreat(suite, aiLuoxia, aiFenjue, human1, sigTick + 480);
        AiWarningChecks.run(suite, aiLuoxia, aiHanze, human2, sigTick + 1100);

        // Disconnecting human2 keeps all 6 seats intact (roster does not shrink).
        server.getPlayerList().getPlayers().remove(human2);
        server.getPlayerList().getPlayersByUUID().remove(human2.getUUID());
        gm.onPlayerQuit(human2);
        suite.check(gm.queuePickOrder().size() == 6 && gm.seats().size() == 6 && gm.isParticipant(human2.getUUID()),
                "human disconnect does not shrink 6-seat match roster or economy denominator");
        // Restore human2 to PlayerList before cleanup.
        server.getPlayerList().getPlayers().add(human2);
        server.getPlayerList().getPlayersByUUID().put(human2.getUUID(), human2);

        gm.resetToLobby(server, false);
        suite.removePlayers();
    }

    private static void testBloodPill(ArenaFixtureChecks.Suite suite, AiHeroPlayer bot) {
        var seat = AiMatchRuntime.seat(bot.getUUID());
        var manager = new AiProgressionManager(CharacterType.byId(seat.lockedCharacterId()), false);
        var data = PlayerDataProvider.get(bot);
        var actions = AiActionGateway.INSTANCE;
        long now = bot.level().getGameTime();
        long lastCombat = data.getLastCombatGameTime();
        data.setLastCombatGameTime(now - 101);
        var home = AiPerceptionBuilder.observe(bot.level(), bot, seat, now);
        suite.check(home.self().hasHealingPill() && home.self().inOwnFountain(), "pill ready at home");
        manager.tickSupplies(bot, home, actions, now);
        suite.check(data.getBuff("blood_pill") == 0, "save the blood pill while resting in fountain");
        bot.teleportTo(45.5, 64, 45.5);
        float before = bot.getHealth();
        bot.setHealth(bot.getMaxHealth() * (home.self().role().isFrontline() ? .255f : .295f));
        var self = AiPerceptionBuilder.observe(bot.level(), bot, seat, now).self();
        var quiet = new AiObservation(now, self, List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), home.arena());
        data.setLastCombatGameTime(now - 100);
        manager.tickSupplies(bot, quiet, actions, now);
        suite.check(data.getBuff("blood_pill") == 0, "combat includes tick 100 even without a visible attacker");
        data.setLastCombatGameTime(now - 101);
        var threat = new AiObservation.EnemyHeroView(UUID.randomUUID(), "chixiao", AiHeroPool.Role.BRUISER,
                self.pos().add(7, 0, 0), Vec3.ZERO, 90, 100, 100, 0, false, false, null, now);
        var contact = new AiObservation(now, self, List.of(), List.of(threat), List.of(), List.of(),
                List.of(), List.of(), List.of(), home.arena());
        manager.tickSupplies(bot, contact, actions, now);
        var shot = new AiObservation.HazardView(threat.pos(), new Vec3(-1, 0, 0), .6, now, 1);
        var incoming = new AiObservation(now, self, List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(shot), List.of(), home.arena());
        manager.tickSupplies(bot, incoming, actions, now);
        suite.check(data.getBuff("blood_pill") == 0, "wait out nearby enemies and incoming damage after combat");
        manager.tickSupplies(bot, quiet, actions, now);
        suite.check(data.getBuff("blood_pill") > 0, "use purchased blood pill through the belt in safety at tick 101");

        // The consumed item vanishes on the next self refresh, before the first regeneration pulse.
        var macro = new AiMacroPlanner(null);
        var active = AiPerceptionBuilder.observe(bot.level(), bot, seat, now + 1).self();
        var safe = quiet.withSelf(active);
        suite.check(!active.hasHealingPill() && active.health() == self.health()
                && active.outOfCombatBloodTicks() > 0 && !macro.interrupt(safe, now + 1)
                && !AiMacroPlanner.shouldRecallNow(safe, macro.lastPlan()),
                "a freshly consumed pill can clear the threshold before a new recall");
        suite.check(macro.interrupt(contact.withSelf(active), now + 1)
                && macro.interrupt(incoming.withSelf(active), now + 1),
                "nearby opponents or a projectile still force retreat");
        data.setLastCombatGameTime(now);
        var hit = quiet.withSelf(AiPerceptionBuilder.observe(bot.level(), bot, seat, now + 1).self());
        suite.check(macro.interrupt(hit, now + 1) && hit.self().outOfCombatBloodTicks() == 0,
                "damage cancels the recovery window even without a visible attacker");
        data.setLastCombatGameTime(now - 101);
        data.setBuff("blood_pill", TacticalSupplySystem.PILL_PULSE_TICKS - 1);
        var ending = quiet.withSelf(AiPerceptionBuilder.observe(bot.level(), bot, seat, now + 1).self());
        suite.check(macro.interrupt(ending, now + 1) && AiMacroPlanner.shouldRecallNow(ending, macro.lastPlan()),
                "an expiring effect cannot replace a fresh pill or block recall");
        data.setBuff("blood_pill", active.outOfCombatBloodTicks());
        bot.setHealth(bot.getMaxHealth() * .1f);
        var critical = quiet.withSelf(AiPerceptionBuilder.observe(bot.level(), bot, seat, now + 1).self());
        suite.check(macro.interrupt(critical, now + 1), "two pulses cannot save a critically injured hero");
        bot.setHealth(before);
        data.setLastCombatGameTime(lastCombat);
    }

    private static void testLuoxiaDisengage(ArenaFixtureChecks.Suite suite, AiHeroPlayer player,
                                             ServerPlayer opponent, long now) {
        var actions = AiActionGateway.INSTANCE;
        var seat = AiMatchRuntime.seat(player.getUUID());
        String step = FirstGroupSkills.node("luoxia", 3).getId();
        suite.clock(now);
        suite.check(actions.learnOrUpgradeSkill(player, step).accepted(), "Luoxia learns Slant Step");
        player.teleportTo(65.5, 64.0, 65.5);
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(0);
        player.setXRot(0);
        player.setHealth(player.getMaxHealth() * 0.52f);
        player.setLastClientInput(new Input(true, false, false, false, false, false, true));
        suite.check(actions.luoxiaBowInput(player, LuoxiaBow.PRESS, 0).accepted(), "Luoxia starts drawing before pursuit");

        // Keep the delayed report and the live target check on the same opposing seat.
        // The first movement input still points straight at the pursuer.
        Vec3 start = player.position();
        opponent.teleportTo(start.x, start.y, start.z + 5);
        opponent.setDeltaMovement(Vec3.ZERO);
        opponent.setYRot(180);
        var contact = AiPerceptionBuilder.observe(player.level(), player, seat, now - 8);
        var pursuer = contact.visibleEnemies().stream().filter(e -> e.id().equals(opponent.getUUID())).findFirst().orElse(null);
        suite.check(pursuer != null && pursuer.lineOfSight() && AiPerceptionBuilder.mayCommitTarget(player, pursuer.id()),
                "Luoxia can see and lock the real pursuer before testing escape inputs");
        var arena = new AiObservation.ArenaContext(now, MatchTempo.CHERRY_V4,
                start.add(0, 0, -35), start.add(0, 0, 45), start.add(0, 0, -30), start.add(0, 0, 40),
                List.of(start), false, false, false, 1, 0);
        var obs = new AiObservation(now - 8, contact.self(), List.of(), List.of(pursuer), List.of(),
                List.of(), List.of(), List.of(), List.of(), arena);
        var combat = new AiHeroCombatRouter(CharacterType.LUOXIA,
                new AiProgressionManager(CharacterType.LUOXIA, false), null, null);
        var brain = new AiTacticalBrain(seat, 123L).withHeroPlugin(combat);
        brain.reactionBuffer().ingest(obs, now);
        brain.tick(player, seat, player.motion(), actions, now);
        var data = PlayerDataProvider.get(player);
        suite.check(brain.lastMicroDecision().stance() == AiMicroEngine.Stance.RETREAT
                        && !LuoxiaBow.drawing(player) && data.getCooldown(step) == 0,
                "losing Luoxia cancels draw without dashing on stale forward input");
        player.tickAuthoritative(now);
        suite.check(player.getLastClientMoveIntent().z < -0.5 && Math.abs(player.getYRot()) > 10,
                "Luoxia turns toward safety and moves away from the pursuer");
        suite.clock(++now);
        brain.tick(player, seat, player.motion(), actions, now);
        suite.check(data.getCooldown(step) > 0 && !LuoxiaBow.drawing(player),
                "Luoxia spends W only after the escape input is authoritative");
        for (int i = 0; i < 10; i++) {
            suite.clock(now + i);
            player.tickAuthoritative(now + i);
        }
        suite.check(player.getZ() < start.z - 2.0, "Slant Step actually opens distance from the diver");

        // At 12 blocks the pursuer is still in bow range. Do not resume firing after W.
        suite.clock(now + 10);
        player.setYRot(0);
        player.setXRot(0);
        opponent.teleportTo(player.getX(), player.getY(), player.getZ() + 12);
        var later = AiPerceptionBuilder.observe(player.level(), player, seat, now + 2);
        var ready = later.self();
        var chase = later.visibleEnemies().stream().filter(e -> e.id().equals(pursuer.id())).findFirst().orElse(null);
        suite.check(chase != null && chase.lineOfSight() && AiPerceptionBuilder.mayCommitTarget(player, pursuer.id()),
                "the same pursuer remains a legal bow target after W");
        var exposed = new AiObservation(now + 2, ready, List.of(), List.of(chase), List.of(),
                List.of(), List.of(), List.of(), List.of(), arena);
        var memory = brain.reactionBuffer();
        memory.ingest(exposed, now + 10);
        var flee = brain.microEngine().evaluate(exposed, memory, chase.pos(), now + 10);
        var aim = combat.prepareAimAndMove(player, seat, exposed, memory, flee, now + 10);
        combat.onTickCombat(player, seat, exposed, memory, flee, player.motion(), actions, now + 10);
        suite.check(flee.stance() == AiMicroEngine.Stance.RETREAT && aim.aimPoint() == null
                        && aim.moveOverride() == null && !LuoxiaBow.drawing(player),
                "Luoxia leaves aim and sprint to navigation even with a pursuer in bow range");

        // The diver drops out of sight as we retreat past a tower and a last-hit.
        suite.clock(now + 11);
        opponent.teleportTo(player.getX(), player.getY(), player.getZ() + 52);
        var tower = new AiObservation.ObjectiveView(UUID.randomUUID(), "TOWER", seat.faction(), 1,
                player.position().add(4, 0, 0), 1000, 1000, null, 10);
        var minion = new AiObservation.ObjectiveView(UUID.randomUUID(), "MINION", Faction.GUARDIAN, 0,
                player.position().add(0, 0, 5), 1, 100, null, 0);
        var wave = new AiObservation(now + 3, ready, List.of(), List.of(), List.of(tower, minion),
                List.of(), List.of(), List.of(), List.of(), arena);
        memory.ingest(wave, now + 11);
        var retreat = new AiMicroEngine.Decision(AiMicroEngine.Stance.RETREAT, null, null,
                arena.ownFountain(), null, Vec3.ZERO, false, false);
        combat.prepareAimAndMove(player, seat, wave, memory, retreat, now + 11);
        combat.onTickCombat(player, seat, wave, memory, retreat, player.motion(), actions, now + 11);
        suite.check(!LuoxiaBow.drawing(player), "retreating Luoxia does not re-nock to last-hit a minion");
        suite.clock(now + 12);
        combat.prepareAimAndMove(player, seat, wave, memory, null, now + 12);
        combat.onTickCombat(player, seat, wave, memory, null, player.motion(), actions, now + 12);
        suite.check(LuoxiaBow.drawing(player), "the same last-hit is attackable after disengagement ends");
        actions.luoxiaBowInput(player, LuoxiaBow.CANCEL, 0);
    }

    private static AiHeroPlayer findAiByRole(String roleId) {
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            if (roleId.equals(PlayerDataProvider.get(ai).getCharacterId())) {
                return ai;
            }
        }
        throw new AssertionError("Missing AI with role " + roleId);
    }

    private static void testStatAssistSingleApplicationAndIsolation(ArenaFixtureChecks.Suite suite,
            MinecraftServer server) {
        ServerPlayer human = suite.player(20);
        GameManager gm = GameManager.get();

        List<MatchSeat.Spec> specs = List.of(
                MatchSeat.Spec.human(human.getUUID(), human.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, new AiStatAssist(200, 100, 200)),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, new AiStatAssist(50, 100, 50)),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, new AiStatAssist(100, 200, 100)),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, new AiStatAssist(100, 50, 100)));
        suite.check(gm.startSeatedMatch(server, List.of(human), specs), "start assist test match");

        var roles = List.of(
                CharacterType.CHIXIAO, CharacterType.FENJUE, CharacterType.HANZE,
                CharacterType.QINGLUO, CharacterType.LUOXIA, CharacterType.TIANXING).iterator();
        lockDraft(suite, server, id -> roles.next());
        long startTick = gm.queuePreparationDeadline();
        suite.clock(startTick);
        suite.tick();

        AiHeroPlayer aiOut200 = findAiByAssist(200, 100, 200);
        AiHeroPlayer aiOut50 = findAiByAssist(50, 100, 50);
        AiHeroPlayer aiBase100 = findAiByAssist(100, 100, 100);
        AiHeroPlayer aiTank200 = findAiByAssist(100, 200, 100);
        AiHeroPlayer aiTank50 = findAiByAssist(100, 50, 100);

        // 1. Opening 500 gold is unaffected by income assist (50% / 100% / 200% all start at 500).
        suite.check(PlayerDataProvider.get(aiOut200).getGold() == 500
                && PlayerDataProvider.get(aiOut50).getGold() == 500
                && PlayerDataProvider.get(aiBase100).getGold() == 500
                && PlayerDataProvider.get(human).getGold() == 500,
                "opening 500 gold stays fixed regardless of 50%/100%/200% income assist");

        // Place all participants in arena range.
        human.teleportTo(40.5, 64.0, 40.5);
        aiOut200.teleportTo(41.5, 64.0, 40.5);
        aiOut50.teleportTo(42.5, 64.0, 40.5);
        aiBase100.teleportTo(44.5, 64.0, 40.5);
        aiTank200.teleportTo(45.5, 64.0, 40.5);
        aiTank50.teleportTo(46.5, 64.0, 40.5);

        // 2. Outgoing damage scaling (50%, 100%, 200%) applied once without altering human.
        float humanDmg = dealTrueAndMeasureLoss(human, aiBase100, 100.0F, startTick + 10, suite);
        float out200Dmg = dealTrueAndMeasureLoss(aiOut200, aiBase100, 100.0F, startTick + 20, suite);
        float out50Dmg = dealTrueAndMeasureLoss(aiOut50, aiBase100, 100.0F, startTick + 30, suite);
        suite.check(Math.abs(humanDmg - 100.0F) < 0.05F, "human outgoing damage remains baseline 100");
        suite.check(Math.abs(out200Dmg - 200.0F) < 0.05F, "200% damage AI deals exactly 2x damage");
        suite.check(Math.abs(out50Dmg - 50.0F) < 0.05F, "50% damage AI deals exactly 0.5x damage");

        // 3. Tankiness scaling (incoming damage / (tankiness / 100)) applied once.
        float tank200Taken = dealTrueAndMeasureLoss(human, aiTank200, 100.0F, startTick + 40, suite);
        float tank50Taken = dealTrueAndMeasureLoss(human, aiTank50, 100.0F, startTick + 50, suite);
        suite.check(Math.abs(tank200Taken - 50.0F) < 0.05F, "200% tankiness AI takes 0.5x damage");
        suite.check(Math.abs(tank50Taken - 200.0F) < 0.05F, "50% tankiness AI takes 2.0x damage");

        // 4. Combined attacker(200%) vs victim(200% tankiness) applies each seat once -> 1.0x.
        float combined = dealTrueAndMeasureLoss(aiOut200, aiTank200, 100.0F, startTick + 60, suite);
        suite.check(Math.abs(combined - 100.0F) < 0.05F,
                "200% damage AI vs 200% tankiness AI applies each multiplier once (net 1.0x)");

        // 5. Income scaling (gold + XP): single-application per seat, no cross-seat leak, human unchanged.
        int hGold0 = PlayerDataProvider.get(human).getGold();
        int g200Gold0 = PlayerDataProvider.get(aiOut200).getGold();
        int g50Gold0 = PlayerDataProvider.get(aiOut50).getGold();
        int b100Gold0 = PlayerDataProvider.get(aiBase100).getGold();

        PlayerDataProvider.grantMatchGold(human, PlayerDataProvider.get(human), 100);
        PlayerDataProvider.grantMatchGold(aiOut200, PlayerDataProvider.get(aiOut200), 100);
        PlayerDataProvider.grantMatchGold(aiOut50, PlayerDataProvider.get(aiOut50), 100);
        PlayerDataProvider.grantMatchGold(aiBase100, PlayerDataProvider.get(aiBase100), 100);

        suite.check(PlayerDataProvider.get(human).getGold() - hGold0 == 100, "human gold income strictly 100%");
        suite.check(PlayerDataProvider.get(aiOut200).getGold() - g200Gold0 == 200, "200% income AI earns 2x gold");
        suite.check(PlayerDataProvider.get(aiOut50).getGold() - g50Gold0 == 50, "50% income AI earns 0.5x gold");
        suite.check(PlayerDataProvider.get(aiBase100).getGold() - b100Gold0 == 100, "100% baseline AI earns 1x gold");

        int hXp0 = PlayerDataProvider.get(human).getXp();
        int g200Xp0 = PlayerDataProvider.get(aiOut200).getXp();
        int g50Xp0 = PlayerDataProvider.get(aiOut50).getXp();
        int b100Xp0 = PlayerDataProvider.get(aiBase100).getXp();
        LevelSystem.addXp(human, PlayerDataProvider.get(human), 20);
        LevelSystem.addXp(aiOut200, PlayerDataProvider.get(aiOut200), 20);
        LevelSystem.addXp(aiOut50, PlayerDataProvider.get(aiOut50), 20);
        LevelSystem.addXp(aiBase100, PlayerDataProvider.get(aiBase100), 20);
        suite.check(PlayerDataProvider.get(human).getXp() - hXp0 == 20, "human XP income strictly 100%");
        suite.check(PlayerDataProvider.get(aiOut200).getXp() - g200Xp0 == 40, "200% income AI earns 2x XP");
        suite.check(PlayerDataProvider.get(aiOut50).getXp() - g50Xp0 == 10, "50% income AI earns 0.5x XP");
        suite.check(PlayerDataProvider.get(aiBase100).getXp() - b100Xp0 == 20, "100% baseline AI earns 1x XP");

        gm.resetToLobby(server, false);
        suite.removePlayers();
    }

    private static void testClientlessHanzeIceBarriers(ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        ServerPlayer humanAlly = suite.player(30);
        GameManager gm = GameManager.get();

        List<MatchSeat.Spec> specs = defaultSpecs(humanAlly);
        suite.check(gm.startSeatedMatch(server, List.of(humanAlly), specs), "start Hanze ice barrier match");

        UUID hanzeSeatId = AiMatchRuntime.aiSeats().stream()
                .filter(s -> s.faction() == Faction.GUARDIAN)
                .findFirst().orElseThrow().playerId();
        List<CharacterType> others = new ArrayList<>(List.of(
                CharacterType.CHIXIAO, CharacterType.QINGLUO, CharacterType.FENJUE,
                CharacterType.LUOXIA, CharacterType.TIANXING));
        lockDraft(suite, server, id -> id.equals(hanzeSeatId) ? CharacterType.HANZE : others.removeFirst());
        long startTick = gm.queuePreparationDeadline();
        suite.clock(startTick);
        suite.tick();

        AiHeroPlayer aiHanze = AiMatchRuntime.aiPlayer(hanzeSeatId);
        AiHeroPlayer aiAlly = AiMatchRuntime.aiPlayers().stream()
                .filter(p -> gm.factionOf(p) == Faction.GUARDIAN && p != aiHanze)
                .findFirst().orElseThrow();
        AiHeroPlayer aiEnemy = AiMatchRuntime.aiPlayers().stream()
                .filter(p -> gm.factionOf(p) == Faction.DESTRUCTION)
                .findFirst().orElseThrow();

        suite.check(server.getPlayerList().getPlayer(aiHanze.getUUID()) == null,
                "Hanze AI is truly clientless (absent from vanilla PlayerList)");

        // Place Hanze on flat floor, learn W (Frost Wall), cast and confirm placement straight ahead.
        aiHanze.teleportTo(60.5, 64.0, 60.5);
        aiHanze.setYRot(0.0F);
        aiHanze.setXRot(20.0F);
        String wallSkillId = FirstGroupSkills.node("hanze", 3).getId();
        suite.check(AiActionGateway.INSTANCE.learnOrUpgradeSkill(aiHanze, wallSkillId).accepted(),
                "clientless Hanze learns Frost Wall W");
        suite.check(AiActionGateway.INSTANCE.castSkill(aiHanze, CharacterType.SLOT_W).accepted(),
                "clientless Hanze opens W placement");
        suite.check(AiActionGateway.INSTANCE.confirmPlacement(aiHanze).accepted(),
                "clientless Hanze confirms W placement");
        suite.clock(startTick + 1);
        suite.tick();

        List<IceBarriers.Barrier> barriers = IceBarriers.activeBarriers(aiHanze);
        suite.check(!barriers.isEmpty(), "clientless Hanze spawned active IceBarrier");
        IceBarriers.Barrier wall = barriers.getFirst();
        Vec3 front = wall.center.add(wall.forward.scale(-1.5)).with(net.minecraft.core.Direction.Axis.Y, wall.baseY);
        Vec3 back = wall.center.add(wall.forward.scale(1.5)).with(net.minecraft.core.Direction.Axis.Y, wall.baseY);

        humanAlly.teleportTo(front.x, front.y, front.z);
        aiAlly.teleportTo(front.x, front.y, front.z);
        aiEnemy.teleportTo(front.x, front.y, front.z);

        suite.check(!IceBarriers.blocksDash(humanAlly, front, back)
                && IceBarriers.firstEnemyContact(humanAlly, front, back, 0.35) == null,
                "friendly human ground dash passes smoothly through clientless Hanze ice barrier");
        suite.check(!IceBarriers.blocksDash(aiAlly, front, back)
                && IceBarriers.firstEnemyContact(aiAlly, front, back, 0.35) == null,
                "friendly AI ground dash passes smoothly through clientless Hanze ice barrier");
        suite.check(IceBarriers.blocksDash(aiEnemy, front, back)
                && IceBarriers.firstEnemyContact(aiEnemy, front, back, 0.35) != null,
                "hostile ground dash is intercepted by clientless Hanze ice barrier");

        gm.resetToLobby(server, false);
        suite.check(IceBarriers.activeBarriers(aiHanze).isEmpty(), "cleanup clears clientless Hanze ice barriers");
        suite.removePlayers();
    }

    private static void testStallRecoveryAbortAndIdempotentCleanup(ArenaFixtureChecks.Suite suite,
            MinecraftServer server) {
        List<Packet<?>> humanPackets = new ArrayList<>();
        ServerPlayer human = createObservingHuman(suite, server, 40, humanPackets);
        ServerPlayer externalQueued = suite.player(41);
        GameManager gm = GameManager.get();

        // External player waits in pure-human queue; AI abort must preserve their queue position.
        MatchRoomChecks.action(suite,externalQueued,com.myriad.network.RoomProtocol.Op.CREATE,-1,0,"3v3");
        suite.check(com.myriad.game.lobby.MatchRooms.view(externalQueued).host(), "external player queued at position 1");

        suite.check(gm.startSeatedMatch(server, List.of(human), defaultSpecs(human)), "start fault-recovery match");
        var roles = List.of(CharacterType.YIKE, CharacterType.YINGXIAO, CharacterType.HANZE,
                CharacterType.QINGLUO, CharacterType.LUOXIA).iterator();
        lockDraft(suite, server, id -> id.equals(human.getUUID()) ? CharacterType.CHIXIAO : roles.next());
        long now = gm.queuePreparationDeadline();
        suite.clock(now);
        suite.tick();

        AiHeroPlayer watchedAi = findAiByRole("yike");
        AtomicBoolean faulted = new AtomicBoolean(false);
        AtomicBoolean autoRecover = new AtomicBoolean(false);
        AtomicInteger recovers = new AtomicInteger(0);
        AiMatchRuntime.setController(watchedAi.getUUID(), new AiSeatController() {
            @Override
            public void tick(net.minecraft.server.level.ServerPlayer player, MatchSeat seat, AiMotionController motion,
                    AiActionGateway actions, long gameTime) {}

            @Override
            public void onRecover(net.minecraft.server.level.ServerPlayer player, MatchSeat seat) {
                recovers.incrementAndGet();
                if (autoRecover.get()) {
                    faulted.set(false);
                }
            }

            @Override
            public boolean isLegitimatelyWaiting(net.minecraft.server.level.ServerPlayer player, long gameTime) {
                return !faulted.get();
            }

            @Override
            public boolean isFaulted() {
                return faulted.get();
            }
        });

        // 1. Legitimate waiting beyond 15 seconds never triggers fault or abort.
        suite.clock(now + 320);
        suite.tick();
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING && !AiMatchRuntime.isFaulting(watchedAi.getUUID()),
                "legitimate waiting never misclassified as stall");

        // 2. Hard control (stun) overrides stall detection.
        faulted.set(true);
        PlayerDataProvider.get(watchedAi).setBuff("g1_stun", 30);
        suite.clock(now + 321);
        suite.tick();
        suite.check(!AiMatchRuntime.isFaulting(watchedAi.getUUID()),
                "stunned AI not misclassified as abnormal stall");
        PlayerDataProvider.get(watchedAi).setBuff("g1_stun", 0);

        // 3. Transient abnormal stall recovers silently within the 10-15s window.
        autoRecover.set(true);
        faulted.set(true);
        suite.clock(now + 322);
        suite.tick();
        suite.clock(now + 323);
        suite.tick();
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING
                && !AiMatchRuntime.isFaulting(watchedAi.getUUID())
                && recovers.get() >= 1,
                "abnormal stall recovers silently inside recovery window without aborting match");

        // 4. Unrecoverable stall exceeding 12s (240t) triggers automatic no-penalty abort and thorough cleanup.
        autoRecover.set(false);
        faulted.set(true);
        long faultStart = now + 330;
        suite.clock(faultStart);
        suite.tick();
        suite.check(AiMatchRuntime.isFaulting(watchedAi.getUUID()) && gm.getPhase() == GameManager.Phase.PLAYING,
                "unrecoverable stall enters silent recovery window first");

        suite.clock(faultStart + AiMatchRuntime.faultRecoveryTicks() - 1);
        suite.tick();
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING, "match continues until recovery timeout expires");

        suite.clock(faultStart + AiMatchRuntime.faultRecoveryTicks());
        suite.tick();
        suite.check(gm.getPhase() == GameManager.Phase.WAITING && gm.getWinner() == null,
                "unrecoverable AI stall triggers automatic no-penalty abort to WAITING");
        suite.check(AiMatchRuntime.aiPlayers().isEmpty() && !AiMatchRuntime.hasSeats(),
                "abort clears all AI entities and seats");
        suite.check(com.myriad.game.lobby.MatchRooms.view(externalQueued).host(),
                "external queued player keeps queue position after AI fault abort");
        suite.check(humanPackets.stream().anyMatch(ClientboundPlayerInfoRemovePacket.class::isInstance),
                "abort removes AI PlayerInfo from human observer");
        ServerLevel arena = MatchArena.arenaLevel(server);
        suite.check(arena.players().stream().noneMatch(AiHeroPlayer.class::isInstance),
                "arena level contains zero AI player entities after cleanup");

        // 5. Idempotent repeated cleanup + clean next-match rebuild with zero residue.
        AiMatchRuntime.cleanup(server);
        gm.resetToLobby(server, false);
        suite.check(gm.startSeatedMatch(server, List.of(human), defaultSpecs(human)),
                "next AI match rebuilds cleanly after repeated cleanup");
        suite.check(gm.getPhase() == GameManager.Phase.PICKING && AiMatchRuntime.aiSeats().size() == 5,
                "rebuilt match has fresh 5 AI seats with no stale residue");

        gm.resetToLobby(server, false);
        suite.lobby(externalQueued, "leave", "");
        suite.removePlayers();
    }

    /** Use a bounded pass over the actual draft. A failed pin must fail here rather than retrying a stale seat. */
    private static void lockDraft(ArenaFixtureChecks.Suite suite, MinecraftServer server,
            Function<UUID, CharacterType> next) {
        var gm = GameManager.get();
        for (var id : gm.queuePickOrder()) {
            suite.check(id.equals(gm.queueCurrentPicker()), "fixture draft follows server pick order");
            var role = next.apply(id);
            boolean accepted = gm.seat(id).isHuman()
                    ? gm.queueLock(server.getPlayerList().getPlayer(id), role.getId())
                    : AiHeroPool.contains(role) && gm.lockAiPick(id, role);
            suite.check(accepted && role.getId().equals(gm.queuePickedRole(id)), "fixture locks " + role.getId());
        }
        suite.check(gm.queueCurrentPicker() == null && gm.queuePreparationDeadline() >= 0, "fixture draft complete");
    }

    private static List<MatchSeat.Spec> defaultSpecs(ServerPlayer human) {
        return List.of(
                MatchSeat.Spec.human(human.getUUID(), human.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE));
    }

    private static ServerPlayer createObservingHuman(ArenaFixtureChecks.Suite suite, MinecraftServer server,
            int index, List<Packet<?>> captured) {
        ServerPlayer player = suite.player(index);
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        player.connection = new ServerGamePacketListenerImpl(server, conn, player,
                CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override
            public void send(Packet<?> packet) {
                captured.add(packet);
            }

            @Override
            public void send(Packet<?> packet, @Nullable ChannelFutureListener listener) {
                captured.add(packet);
            }
        };
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        return player;
    }

    private static AiHeroPlayer findAiByAssist(int dmg, int tank, int income) {
        AiStatAssist expected = new AiStatAssist(dmg, tank, income);
        for (MatchSeat seat : AiMatchRuntime.aiSeats()) {
            if (seat.statAssist().equals(expected)) {
                AiHeroPlayer ai = AiMatchRuntime.aiPlayer(seat.playerId());
                if (ai != null) return ai;
            }
        }
        throw new AssertionError("Missing AI with assist " + expected);
    }

    private static float dealTrueAndMeasureLoss(ServerPlayer attacker, ServerPlayer victim, float raw,
            long tick, ArenaFixtureChecks.Suite suite) {
        victim.damageCooldownTime = 0;
        victim.setHealth(victim.getMaxHealth());
        com.myriad.player.ModShieldSystem.clearFor(victim.getUUID());
        float before = victim.getHealth();
        suite.clock(tick);
        DamageCalc.dealDamage(attacker, victim, raw, DamageCalc.Kind.TRUE);
        float loss = before - victim.getHealth();
        victim.setHealth(victim.getMaxHealth());
        victim.damageCooldownTime = 0;
        return loss;
    }
}
