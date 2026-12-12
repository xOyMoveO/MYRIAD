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
        List<String> renderedDimensions = new ArrayList<>();
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            context.waitTicks(FRAMES_PER_DIMENSION);
            renderedDimensions.add(Level.OVERWORLD.identifier().toString());

            List<ResourceKey<Level>> customDimensions = singleplayer.getServer().computeOnServer(server ->
                server.levelKeys().stream()
                    .filter(key -> Myriad.REALM_MODID.equals(key.identifier().getNamespace())
                            || Myriad.MODID.equals(key.identifier().getNamespace())
                            || "minecraft:myriad".equals(key.identifier().toString()))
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
