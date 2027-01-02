package com.myriad.client;

import com.google.gson.GsonBuilder;
import com.myriad.Myriad;
import com.myriad.client.hud.CombatHudState;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.payload.ControlStatusPayload;
import com.myriad.network.payload.SpectatorTargetPayload;
import com.myriad.registry.ModAttributes;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Objective render-frame smoke test for real Fabric 26.3 client GPU passes.
 * Loads an isolated singleplayer world and renders live frames in the overworld plus
 * every registered MYRIAD custom dimension to catch RenderPass, SkyRenderer,
 * or HUD mixin crashes early. Does not certify subjective visual quality.
 */
@SuppressWarnings("UnstableApiUsage")
public final class MyriadClientRenderSmokeTest implements FabricClientGameTest {
    private static final int FRAMES_PER_DIMENSION = 5;

    @Override
    public void runTest(ClientGameTestContext context) {
        if ("1".equals(System.getenv("MYRIAD_AI_ENCOUNTERS")) || "1".equals(System.getenv("MYRIAD_CLOUDFORGE"))) {
            com.myriad.client.gui.astral.AiEncounterCapture.record(context);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_DUEL_CAPTURE")) || "1".equals(System.getenv("MYRIAD_DUEL_PHASES"))
                || "tips".equals(System.getenv("MYRIAD_DUEL_CAPTURE"))) {
            DuelCapture.record(context);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_LOBBY_MODELS"))) {
            com.myriad.client.gui.lobby.LobbyModelChecks.run(context);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_BUILD_CAPTURE"))) {
            FullHubCapture.buildMatch(context);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_AI_SKIN_CAPTURE"))) {
            AiSkinCapture.record(context);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_VOICE_CHECKS"))) {
            context.runOnClient(CharacterVoiceChecks::run);
            return;
        }
        if (System.getenv("MYRIAD_TRIAL_SMOKE") != null) {
            TrialSmoke.run(context);
            return;
        }
        // The dedicated Fenjue fixture owns its world and screenshots.
        if (Boolean.getBoolean("myriad.fenjueClientTest")) return;
        if ("1".equals(System.getenv("MYRIAD_PANEL_GALLERY"))) {
            PanelGallery.record(context);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_WORLD_UI_CAPTURE"))) {
            WorldInterfaceCapture.record(context);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_UI_POLISH_CAPTURE"))) {
            UiPolishCapture.record(context);
            return;
        }
        if ("1".equals(System.getenv("MYRIAD_SKILL_READABILITY_CAPTURE"))) {
            SkillReadabilityCapture.record(context);
            return;
        }
        // The minimap entrypoint has already run its own isolated client world.
        if (MapMotionCapture.FRONTLINE) return;
        if ("1".equals(System.getenv("MYRIAD_TOWER_CAPTURE"))
                || "frontline".equals(System.getenv("MYRIAD_TOWER_CAPTURE"))) {
            TowerHudCapture.record(context);
            return;
        }
        List<String> renderedDimensions = new ArrayList<>();
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            context.waitTicks(FRAMES_PER_DIMENSION);
            context.runOnClient(mc -> {
                if (org.lwjgl.sdl.SDLMouse.SDL_GetWindowRelativeMouseMode(mc.getWindow().handle()))
                    throw new AssertionError("Render smoke must leave the desktop cursor free");
            });
            context.runOnClient(MyriadClientRenderSmokeTest::checkDeathCamera);
            renderedDimensions.add(Level.OVERWORLD.identifier().toString());

            List<ResourceKey<Level>> customDimensions = singleplayer.getServer().computeOnServer(server ->
                server.levelKeys().stream()
                    .filter(key -> Myriad.REALM_MODID.equals(key.identifier().getNamespace())
                            || Myriad.MODID.equals(key.identifier().getNamespace())
                            || com.myriad.game.lobby.LobbyMap.KEY.equals(key)
                            || com.myriad.game.arena.MatchArena.ARENA_3V3_KEY.equals(key)
                            || com.myriad.game.training.TrainingGroundMap.KEY.equals(key))
                    .sorted(Comparator.comparing(key -> key.identifier().toString()))
                    .toList()
            );
            if (customDimensions.isEmpty()) {
                throw new AssertionError("Expected at least one registered MYRIAD custom dimension");
            }
            List<String> customIds = customDimensions.stream().map(k -> k.identifier().toString()).toList();
            if (!customIds.equals(List.of("myriad:arena_3v3", "myriad:lobby", "myriad:training_ground"))) {
                throw new AssertionError("Unexpected MYRIAD dimensions: " + customIds);
            }
            singleplayer.getServer().runOnServer(MyriadClientRenderSmokeTest::verifyDimensionMigration);

            for (ResourceKey<Level> dimension : customDimensions) {
                singleplayer.getServer().runOnServer(server -> {
                    ServerLevel target = server.getLevel(dimension);
                    if (target == null) {
                        throw new AssertionError("Missing ServerLevel for dimension " + dimension.identifier());
                    }
                    List<ServerPlayer> players = server.getPlayerList().getPlayers();
                    if (players.isEmpty()) {
                        throw new AssertionError("No local player connected in singleplayer render smoke test");
                    }
                    ServerPlayer player = players.getFirst();
                    player.setGameMode(GameType.CREATIVE);
                    player.setDeltaMovement(Vec3.ZERO);
                    player.resetFallDistance();
                    player.teleportTo(target, 0.5, 65.0, 0.5, Set.of(), 180.0F, 0.0F, true);
                });
                context.waitFor(mc -> mc.level != null && mc.level.dimension().equals(dimension));
                context.waitTicks(FRAMES_PER_DIMENSION);
                if (dimension.equals(com.myriad.game.lobby.LobbyMap.KEY)) {
                    context.runOnClient(mc -> {
                        MatchBgm.Track active = MatchBgm.activeLobbyTrack();
                        if (active == null || !active.isLobby()) {
                            throw new AssertionError("Expected a lobby BGM track to be playing inside myriad:lobby");
                        }
                        if (com.myriad.client.state.LobbyHudPolicy.resolveLobbyBgmBanner(active) == null) {
                            throw new AssertionError("Expected lobby BGM HUD banner for active track: " + active);
                        }
                    });
                } else {
                    context.runOnClient(mc -> {
                        if (MatchBgm.activeLobbyTrack() != null) {
                            throw new AssertionError("Lobby BGM should stop outside myriad:lobby (in "
                                    + dimension.identifier() + ")");
                        }
                    });
                }
                renderedDimensions.add(dimension.identifier().toString());
                if (dimension.equals(com.myriad.game.training.TrainingGroundMap.KEY)) {
                    if ("1".equals(System.getenv("MYRIAD_LINGYUAN_CAPTURE")))
                        LingyuanCapture.record(context,singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_HANZE_CAPTURE")))
                        HanzeCapture.record(context, singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_QINGLUO_CAPTURE")))
                        QingluoVfxCapture.record(context, singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_NIGHT_CAPTURE")))
                        NightVfxCapture.record(context, singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_KEHENG_CAPTURE")))
                        KehengVfxCapture.record(context, singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_LUOXIA_CAPTURE")))
                        LuoxiaVfxCapture.record(context, singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_XUANCHEN_CAPTURE")))
                        XuanchenVfxCapture.record(context, singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_CLASSIC_CAPTURE")))
                        captureClassic(context, singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_WEAPON_CAPTURE")))
                        captureWeapons(context, singleplayer);
                    captureShuo(context,singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_CHIXIAO_CAPTURE"))) {
                        ChixiaoCaptureChecks.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_CHIXIAO_VFX"))) {
                        ChixiaoVfxCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_YINZHE_CAPTURE"))) {
                        YinzhePoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_YIKE_CAPTURE"))) {
                        YikeVfxCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_JIE_CAPTURE"))) {
                        JiePoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_HUZUO_CAPTURE"))) {
                        HuzuoPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_QINUO_CAPTURE"))) {
                        QinuoPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_QINGLUO_POSE_CAPTURE"))) {
                        QingluoPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_HANZE_POSE_CAPTURE"))) {
                        HanzePoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_YUNSHENG_POSE_CAPTURE"))) {
                        YunshengPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_LINGYUAN_POSE_CAPTURE"))) {
                        LingyuanPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_YINGXIAO_POSE_CAPTURE"))) {
                        YingxiaoPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_TIANXING_POSE_CAPTURE"))) {
                        TianxingPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_LUOXIA_POSE_CAPTURE"))) {
                        LuoxiaPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_YIKE_POSE_CAPTURE"))) {
                        YikePoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_CHIXIAO_POSE_CAPTURE"))) {
                        ChixiaoPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_FENJUE_POSE_CAPTURE"))) {
                        FenjuePoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_XUANCHEN_POSE_CAPTURE"))) {
                        XuanchenPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_KEHENG_POSE_CAPTURE"))) {
                        KehengPoseCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_SHUO_POSE_CAPTURE"))) {
                        ShuoPoseCapture.record(context, singleplayer);
                    }
                    if (RosterMotionCapture.ENABLED) {
                        RosterMotionCapture.record(context, singleplayer);
                    }
                    if ("1".equals(System.getenv("MYRIAD_CENDU_POSE_CAPTURE"))) {
                        CenduPoseCapture.record(context, singleplayer);
                    }
                }
            }
        }

        writeReport(renderedDimensions);
        System.out.println("[MYRIAD-CLIENT-RENDER-SMOKE] PASS: dimensions=" + renderedDimensions);
    }

    private static void verifyDimensionMigration(net.minecraft.server.MinecraftServer server) {
        try {
            var lobby = server.getLevel(com.myriad.game.lobby.LobbyMap.KEY);
            var arena = server.getLevel(com.myriad.game.arena.MatchArena.ARENA_3V3_KEY);
            var training = server.getLevel(com.myriad.game.training.TrainingGroundMap.KEY);
            if (lobby == null || arena == null || training == null) {
                throw new AssertionError("Missing myriad:* ServerLevel");
            }
            if (!lobby.dimensionTypeRegistration().is(com.myriad.game.lobby.LobbyMap.DIMENSION_TYPE)) {
                throw new AssertionError("myriad:lobby must keep dimension type myriad:lobby");
            }
            var overworldType = net.minecraft.resources.Identifier.withDefaultNamespace("overworld");
            if (!arena.dimensionTypeRegistration().is(overworldType)
                    || !training.dimensionTypeRegistration().is(overworldType)) {
                throw new AssertionError("arena_3v3 and training_ground must keep dimension type minecraft:overworld");
            }
            for (String dim : List.of("myriad:lobby", "myriad:arena_3v3", "myriad:training_ground")) {
                int queried = server.getCommands().getDispatcher().execute(
                        "execute in " + dim + " run time query gametime", server.createCommandSourceStack());
                if (queried < 0) throw new AssertionError("gametime query failed for " + dim);
            }
            Path world = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
            Path lobbyDimDir = world.resolve("dimensions/myriad/lobby");
            Path siblingLobbyDat = lobbyDimDir.resolve("data/myriad/lobby.dat");
            Files.createDirectories(siblingLobbyDat.getParent());
            byte[] sentinel = new byte[]{7, 14, 21, 28};
            Files.write(siblingLobbyDat, sentinel);
            if (!com.myriad.game.lobby.LobbyMap.prepare(lobby)) {
                throw new AssertionError("LobbyMap.prepare failed on myriad:lobby");
            }
            lobby.getDataStorage().saveAndJoin();
            Path myriadSavedDat = lobbyDimDir.resolve("data/minecraft/myriad.dat");
            if (!Files.isRegularFile(myriadSavedDat)) {
                throw new AssertionError("Expected LobbyWorldData at " + myriadSavedDat);
            }
            if (!java.util.Arrays.equals(Files.readAllBytes(siblingLobbyDat), sentinel)) {
                throw new AssertionError("Existing data/myriad/lobby.dat was modified");
            }
            Files.deleteIfExists(siblingLobbyDat);
            int[] rebuilds = {0};
            com.myriad.game.lobby.LobbyMap.onRebuild(level -> { if (level == lobby) rebuilds[0]++; });
            if (!com.myriad.game.lobby.LobbyMap.prepare(lobby) || rebuilds[0] != 0) {
                throw new AssertionError("LobbyMap.prepare re-initialized lobby despite existing minecraft:myriad SavedData");
            }
            Path selectionFile = world.resolve("myriad_arena_selection.json");
            byte[] selectionBackup = Files.isRegularFile(selectionFile) ? Files.readAllBytes(selectionFile) : null;
            try {
                for (String legacyDim : List.of("six_myriad:arena_3v3", "minecraft:arena_3v3")) {
                    Files.writeString(selectionFile, "{\"mode\":\"3v3\",\"dimension\":\"" + legacyDim + "\"}\n");
                    com.myriad.game.arena.MatchArena.initialize(server);
                    if (com.myriad.game.arena.MatchArena.arenaLevel(server) != arena) {
                        throw new AssertionError("MatchArena.initialize did not resolve " + legacyDim + " to myriad:arena_3v3");
                    }
                    String rewritten = Files.readString(selectionFile);
                    if (!rewritten.contains("\"myriad:arena_3v3\"") || rewritten.contains(legacyDim)) {
                        throw new AssertionError("MatchArena.initialize did not rewrite " + legacyDim + " to myriad:arena_3v3");
                    }
                }
            } finally {
                if (selectionBackup != null) Files.write(selectionFile, selectionBackup);
                else Files.deleteIfExists(selectionFile);
                com.myriad.game.arena.MatchArena.initialize(server);
            }
            for (String retiredDir : List.of(
                    "dimensions/minecraft/myriad",
                    "dimensions/minecraft/arena_3v3",
                    "dimensions/minecraft/training_ground",
                    "dimensions/six_myriad/arena_3v3",
                    "dimensions/six_myriad/training_ground")) {
                if (Files.exists(world.resolve(retiredDir))) {
                    throw new AssertionError("Retired dimension directory was created: " + retiredDir);
                }
            }
        } catch (Exception e) {
            throw new AssertionError("Dimension migration verification failed", e);
        }
    }

    /** Disposable integrated world, server-authored poses. No simulated input or damage acceptance. */
    private static void captureClassic(ClientGameTestContext context, TestSingleplayerContext world) {
        Path folder = Path.of("../build/classic-frames");
        try {
            Files.createDirectories(folder);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        var completed = new java.util.concurrent.atomic.AtomicInteger();
        int count = 0;
        for (var type : com.myriad.game.arena.MonsterType.values()) {
            if (type.cherryModel() != null) continue;
            int id = world.getServer().computeOnServer(server -> {
                var level = server.getLevel(com.myriad.game.training.TrainingGroundMap.KEY);
                var entity = type.getEntityType().create(level, net.minecraft.world.entity.EntitySpawnReason.MOB_SUMMONED);
                if (!(entity instanceof net.minecraft.world.entity.Mob mob)) throw new AssertionError(type);
                mob.setNoAi(true);
                mob.setNoGravity(true);
                mob.setPos(.5, 76, .5);
                mob.setCustomName(net.minecraft.network.chat.Component.translatable(type.getNameKey()));
                if (!level.addFreshEntity(mob)) throw new AssertionError(type);
                return mob.getId();
            });
            context.waitFor(mc -> mc.level.getEntity(id) != null);
            context.waitTicks(3);
            context.runOnClient(mc -> {
                var mob = mc.level.getEntity(id);
                double span = Math.max(mob.getBbHeight(), mob.getBbWidth());
                TrainingCamera.view = new TrainingCamera.View(new Vec3(.5 + span, 76 + span, .5 + span*1.8), 151, 12);
                TrainingCamera.capture(mc, .5f, folder.resolve(type.getId()+".png"), completed);
                TrainingCamera.view = null;
            });
            world.getServer().runOnServer(server -> {
                var mob = server.getLevel(com.myriad.game.training.TrainingGroundMap.KEY).getEntity(id);
                if (mob != null) mob.discard();
            });
            count++;
        }
        int expected = count;
        context.waitFor(mc -> completed.get() == expected);
    }

    private static void captureWeapons(ClientGameTestContext context, TestSingleplayerContext world) {
        world.getServer().runOnServer(server -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            com.myriad.game.ModState.setEnabled(true, server);
            if (!com.myriad.game.training.TrainingGround.enter(player)) throw new AssertionError("Training unavailable");
        });
        for (var hero : com.myriad.character.CharacterType.values()) {
            world.getServer().runOnServer(server -> {
                var player = server.getPlayerList().getPlayers().getFirst();
                com.myriad.character.CharacterActions.chooseCharacter(player, hero);
                player.getInventory().setSelectedSlot(0);
            });
            context.waitFor(mc -> hero.getId().equals(ClientDataHolder.characterId()) && !mc.player.getMainHandItem().isEmpty());
            context.runOnClient(mc -> mc.setScreenAndShow(null));
            context.waitTicks(12);
            context.takeScreenshot("weapon-" + hero.getId());
        }
    }

    private static void captureShuo(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        var server=singleplayer.getServer();
        server.runOnServer(s->{
            var player=s.getPlayerList().getPlayers().getFirst();
            com.myriad.game.ModState.setEnabled(true,s);
            if(!com.myriad.game.training.TrainingGround.enter(player))throw new AssertionError("Training unavailable");
            com.myriad.character.CharacterActions.chooseCharacter(player,com.myriad.character.CharacterType.SHUO);
            player.getInventory().setSelectedSlot(0);
        });
        context.waitFor(mc->mc.player!=null && "shuo".equals(ClientDataHolder.characterId())
                && mc.player.getMainHandItem().is(com.myriad.registry.ModItems.SHUO_SWORD.get()));
        context.runOnClient(mc->mc.setScreenAndShow(null));
        context.waitTicks(20);
        context.takeScreenshot("shuo-sheathed");
        context.runOnClient(mc->mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
        context.waitTicks(5);
        context.takeScreenshot("shuo-hip");
        context.runOnClient(mc->{
            mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            mc.options.mainHand().set(net.minecraft.world.entity.HumanoidArm.LEFT);
        });
        server.runOnServer(s->s.getPlayerList().getPlayers().getFirst().setMainArm(net.minecraft.world.entity.HumanoidArm.LEFT));
        context.waitFor(mc->mc.player.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT);
        context.waitTicks(8);
        context.takeScreenshot("shuo-left");
        server.runOnServer(s->s.getPlayerList().getPlayers().getFirst().setItemInHand(
                net.minecraft.world.InteractionHand.OFF_HAND,net.minecraft.world.item.Items.TORCH.getDefaultInstance()));
        context.waitTicks(10);
        context.takeScreenshot("shuo-offhand");
        server.runOnServer(s->s.getPlayerList().getPlayers().getFirst().setItemInHand(
                net.minecraft.world.InteractionHand.OFF_HAND,net.minecraft.world.item.ItemStack.EMPTY));
        context.runOnClient(mc->mc.options.mainHand().set(net.minecraft.world.entity.HumanoidArm.RIGHT));
        server.runOnServer(s->s.getPlayerList().getPlayers().getFirst().setMainArm(net.minecraft.world.entity.HumanoidArm.RIGHT));
        context.waitTicks(8);
        server.runOnServer(s->com.myriad.character.skills.shuo.ShuoCombat.basic(s.getPlayerList().getPlayers().getFirst()));
        context.waitTicks(4);
        context.takeScreenshot("shuo-draw");
        context.waitTicks(12);
        context.takeScreenshot("shuo-drawn");
        context.runOnClient(mc->mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
        context.waitTicks(5);
        context.takeScreenshot("shuo-third");
        context.runOnClient(mc->mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
        server.runOnServer(s->com.myriad.character.skills.shuo.ShuoCombat.sheathe(s.getPlayerList().getPlayers().getFirst()));
        context.waitTicks(5);
        context.takeScreenshot("shuo-return");
        context.waitTicks(5);
        context.takeScreenshot("shuo-lock");
        server.runOnServer(s->{
            var p=s.getPlayerList().getPlayers().getFirst();
            var d=com.myriad.player.PlayerDataProvider.get(p);
            d.setSkillLevel("shuo_cangfeng",1);
            d.setSkillLevel("shuo_wusheng",1);
            com.myriad.character.skills.shuo.ShuoCombat.addGauge(p,100);
            com.myriad.character.SkillSystem.cast(p,3);
        });
        context.waitTicks(3);
        context.takeScreenshot("shuo-eclipse");
        context.runOnClient(mc->{
            if(com.myriad.client.state.ShuoAmbience.gain(net.minecraft.sounds.SoundSource.AMBIENT)>=1)
                throw new AssertionError("Silent Line did not attenuate local ambience");
            mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
        });
        context.waitTicks(11);
        context.runOnClient(mc->mc.player.setYRot(mc.player.getYRot()+27));
        context.waitTicks(2);
        context.takeScreenshot("shuo-echoes");
        context.waitTicks(7);
        context.takeScreenshot("shuo-crown");
        context.waitTicks(24);
        context.runOnClient(mc->{
            mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            if(com.myriad.client.state.ShuoAmbience.gain(net.minecraft.sounds.SoundSource.AMBIENT)!=1)
                throw new AssertionError("Silent Line did not restore ambience");
            if(com.myriad.client.state.ShuoAmbience.gain(net.minecraft.sounds.SoundSource.PLAYERS)!=1)
                throw new AssertionError("Combat warnings were attenuated");
        });
        if("1".equals(System.getenv("MYRIAD_SHUO_CAPTURE")))
            ShuoCaptureChecks.record(context,singleplayer);
        // A cap is only a request. Record actual engine measurements separately for each run.
        var samples=new ArrayList<String>();
        samples.add("requested_fps,client_tick,reported_fps,frame_ns");
        var caps=new int[1];
        var particles=new net.minecraft.server.level.ParticleStatus[1];
        context.runOnClient(mc->{
            caps[0]=mc.options.framerateLimit().get();
            particles[0]=mc.options.particles().get();
            mc.options.particles().set(net.minecraft.server.level.ParticleStatus.MINIMAL);
        });
        try {
            for(int fps:new int[]{30,60,120}){
                context.runOnClient(mc->mc.options.framerateLimit().set(fps));
                context.waitTicks(24);
                server.runOnServer(s->{
                    var p=s.getPlayerList().getPlayers().getFirst();
                    com.myriad.character.skills.shuo.ShuoCombat.basic(p);
                });
                for(int tick=0;tick<20;tick++){
                    if(tick==10)server.runOnServer(s->com.myriad.character.skills.shuo.ShuoCombat.sheathe(s.getPlayerList().getPlayers().getFirst()));
                    context.waitTicks(1);
                    context.runOnClient(mc->samples.add(fps+","+mc.player.tickCount+","+mc.getFps()+","+mc.getFrameTimeNs()));
                    if(tick==3||tick==14)context.takeScreenshot("shuo-low-"+fps+"-"+tick);
                }
            }
            Files.write(Path.of("../build/reports/shuo-frame-samples.csv"),samples);
        } catch(IOException failure){throw new IllegalStateException(failure);}
        finally {
            context.runOnClient(mc->{
                mc.options.framerateLimit().set(caps[0]);
                mc.options.particles().set(particles[0]);
            });
        }
    }

    private static void writeReport(List<String> renderedDimensions) {
        var report = new LinkedHashMap<String, Object>();
        report.put("passed", true);
        report.put("framesPerDimension", FRAMES_PER_DIMENSION);
        report.put("renderedDimensions", renderedDimensions);
        Path path = Path.of(System.getProperty(
            "myriad.clientRenderSmokeReport",
            "../build/reports/fabric-client-render-smoke.json"
        )).toAbsolutePath();
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, new GsonBuilder().setPrettyPrinting().create().toJson(report));
        } catch (IOException error) {
            throw new IllegalStateException("Failed to write client render smoke report: " + path, error);
        }
    }

    private static void checkDeathCamera(Minecraft mc) {
        var owner = ClientDataHolder.get();
        var original = mc.options.getCameraType();
        var allies = new ArrayList<RemotePlayer>();
        try {
            mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            for (int cooldown : List.of(65, 17)) {
                String name = "Ally" + cooldown;
                var ally = new RemotePlayer(mc.level, new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), name));
                ally.setId(2_000_000 + cooldown);
                allies.add(ally);
                ally.setPos(mc.player.position());
                var hud = new PlayerDataPayload(6, 17, 61, 840, 196, 0, 1, 3, 2, 0, "rivet",
                        cooldown, 9, 20, 0, 0, false, false, false, false, Map.of(), Map.of(),
                        0, 0, Map.of("rivet_tactical_anchor", 2), false, 0, true, 180,
                        Map.of(ModAttributes.MAX_MANA.value().getDescriptionId(), 300.0), 0, 0, 3, 8,
                        842, 1200, 116, 20, ally.getId(), mc.level.dimension().identifier(), true, false);
                RespawnSpectatorView.update(new SpectatorTargetPayload(true, name, hud, ControlStatusPayload.empty(), null, null));
                if (RespawnSpectatorView.combatPanel(() -> hud) != null) throw new AssertionError("Stale camera HUD");
                mc.level.addEntity(ally);
                RespawnSpectatorView.enforceFirstPerson();
                int received = mc.player.tickCount;
                try {
                    for (int yaw : List.of(0, 90)) {
                        ally.setYRot(yaw);
                        mc.player.tickCount = received + 12;
                        var valid = RespawnSpectatorView.combatPanel(() ->
                                RespawnSpectatorView.subject() == ally && RespawnSpectatorView.panelYaw() == yaw
                                && RespawnSpectatorView.hoverChoice(() -> { throw new AssertionError("Private input read"); }) == -1);
                        if (!Boolean.TRUE.equals(valid)) throw new AssertionError("Ally bearing at tick 12");
                    }
                    mc.player.tickCount++;
                    if (RespawnSpectatorView.combatPanel(() -> hud) != null) throw new AssertionError("Expired at tick 13");
                } finally {
                    mc.player.tickCount = received;
                }
                var panel = RespawnSpectatorView.combatPanel(CombatHudState::current);
                if (mc.getCameraEntity() != ally || !mc.options.getCameraType().isFirstPerson()
                        || panel == null || panel.activeSlots().getFirst().cooldownTicks() != cooldown
                        || panel.health() != 842 || panel.mana() != 196 || ClientDataHolder.get() != owner)
                    throw new AssertionError("Camera, HUD or owner isolation failed for " + name + ": " + panel);
            }
            long now = net.minecraft.util.Util.getMillis();
            if (!RespawnSpectatorView.summaryVisible(now) || RespawnSpectatorView.summaryVisible(now + 5000))
                throw new AssertionError("Death summary timeout");
            RespawnSpectatorView.update(new SpectatorTargetPayload(true, ""));
            if (RespawnSpectatorView.combatPanel(() -> owner) != null || mc.getCameraEntity() != mc.player)
                throw new AssertionError("Missing target did not release camera");
            RespawnSpectatorView.update(new SpectatorTargetPayload(false, ""));
            if (mc.options.getCameraType() != net.minecraft.client.CameraType.THIRD_PERSON_BACK || RespawnSpectatorView.isActive())
                throw new AssertionError("Respawn did not restore camera");
            System.out.println("[MYRIAD-DEATH-CAMERA] PASS");
        } finally {
            RespawnSpectatorView.reset();
            mc.options.setCameraType(original);
            for (var ally : allies) mc.level.removeEntity(ally.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
        }
    }
}
