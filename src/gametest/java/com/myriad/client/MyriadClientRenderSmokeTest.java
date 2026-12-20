package com.myriad.client;

import com.google.gson.GsonBuilder;
import com.myriad.Myriad;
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
        // The dedicated Fenjue fixture owns its world and screenshots.
        if (Boolean.getBoolean("myriad.fenjueClientTest")) return;
        List<String> renderedDimensions = new ArrayList<>();
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            context.waitTicks(FRAMES_PER_DIMENSION);
            context.runOnClient(mc -> {
                if (org.lwjgl.sdl.SDLMouse.SDL_GetWindowRelativeMouseMode(mc.getWindow().handle()))
                    throw new AssertionError("Render smoke must leave the desktop cursor free");
            });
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
                renderedDimensions.add(dimension.identifier().toString());
                if (dimension.equals(com.myriad.game.training.TrainingGroundMap.KEY)) {
                    captureShuo(context,singleplayer);
                    if ("1".equals(System.getenv("MYRIAD_CHIXIAO_CAPTURE"))) {
                        ChixiaoCaptureChecks.record(context, singleplayer);
                    }
                }
            }
        }

        writeReport(renderedDimensions);
        System.out.println("[MYRIAD-CLIENT-RENDER-SMOKE] PASS: dimensions=" + renderedDimensions);
    }

    /** Disposable integrated world, server-authored poses. No simulated input or damage acceptance. */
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
}
