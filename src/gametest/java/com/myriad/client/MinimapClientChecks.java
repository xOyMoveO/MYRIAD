package com.myriad.client;

import com.myriad.client.state.MinimapClientState;
import com.myriad.client.state.MinimapConfig;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.client.gui.MinimapPositionScreen;
import com.myriad.network.NetworkSetup.MinimapBackdropPayload;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.network.NetworkSetup.MinimapPathPoint;
import com.myriad.network.NetworkSetup.MinimapSnapshotPayload;
import com.myriad.network.Packets;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.resources.Identifier;

public final class MinimapClientChecks implements FabricClientGameTest {
    private static final Identifier TERRAIN = Identifier.parse("myriad:minimap/maps/cherry_rift_frontline_3v3_v2");
    private static final Identifier MISSING = Identifier.parse("myriad:minimap/maps/test_missing");

    // The position editor intentionally shows dummy data. Check the live resolver separately.
    private static void checkBackdrop(boolean present) {
        var map = MinimapClientState.snapshot();
        var area = MinimapOverlay.area(map, MinimapClientState.backdrop(), 0, 0, 144, 144);
        var expected = present ? TERRAIN.withPath("textures/gui/" + TERRAIN.getPath() + ".png") : null;
        if (area == null || !java.util.Objects.equals(area.texture(), expected)
                || (area.view().height() < 144) != present)
            throw new AssertionError("Unexpected terrain or schematic after resource switch: " + area);
    }

    @Override public void runTest(ClientGameTestContext client) {
        if (MapMotionCapture.ENABLED) { MapMotionCapture.run(client); return; }
        if (!Boolean.getBoolean("myriad.minimapClientTest")) return;
        try (var world = client.worldBuilder().setUseConsistentSettings(true).create()) {
            var server = world.getServer();
            server.runOnServer(mc -> {
                var player = mc.getPlayerList().getPlayers().getFirst();
                Packets.sendToPlayer(player, new MinimapBackdropPayload(TERRAIN));
                Packets.sendToPlayer(player, new MinimapSnapshotPayload(true,
                        -145.5F, -112.5F, 146.5F, -112.5F, 146.5F, 110.5F, -145.5F, 110.5F,
                        List.of(new MinimapPathPoint(1, 0, -122.5F, 35.5F), new MinimapPathPoint(1, 1, .5F, .5F),
                                new MinimapPathPoint(1, 2, 123.5F, -34.5F)),
                        List.of(new MinimapMarker(1, 1, .5F, .5F, player.getUUID()),
                                new MinimapMarker(0, 1, -36.5F, 32.5F, new UUID(3, 4), 224),
                                new MinimapMarker(5, 1, -122.5F, 35.5F, MinimapMarker.NO_PLAYER),
                                new MinimapMarker(5, 2, 123.5F, -34.5F, MinimapMarker.NO_PLAYER),
                                new MinimapMarker(MinimapMarker.BOSS, 0, .5F, 79.5F, MinimapMarker.NO_PLAYER)),
                        List.of()));
            });
            client.waitFor(mc -> TERRAIN.equals(MinimapClientState.backdrop()) && mc.gui.overlay() == null);
            client.runOnClient(mc -> {
                checkBackdrop(true);
                mc.player.setYRot(-90);
                var window = mc.getWindow();
                MinimapConfig.placeAt(window.getGuiScaledWidth() / 2, window.getGuiScaledHeight() / 2,
                        window.getGuiScaledWidth(), window.getGuiScaledHeight(), MinimapOverlay.SIZE);
                mc.setScreenAndShow(new MinimapPositionScreen(null));
            });
            client.waitTicks(3);
            client.takeScreenshot("minimap-terrain-fixture");
            server.runOnServer(mc -> Packets.sendToPlayer(mc.getPlayerList().getPlayers().getFirst(),
                    new MinimapBackdropPayload(MISSING)));
            client.waitFor(mc -> MISSING.equals(MinimapClientState.backdrop()));
            client.runOnClient(mc -> checkBackdrop(false));
            client.takeScreenshot("minimap-missing-fixture");
            var reload = client.computeOnClient(mc -> mc.reloadResourcePacks());
            client.waitFor(mc -> reload.isDone());
            reload.join();
            server.runOnServer(mc -> Packets.sendToPlayer(mc.getPlayerList().getPlayers().getFirst(),
                    new MinimapBackdropPayload(TERRAIN)));
            client.waitFor(mc -> TERRAIN.equals(MinimapClientState.backdrop()) && mc.gui.overlay() == null
                    && mc.gui.screen() instanceof MinimapPositionScreen);
            client.runOnClient(mc -> checkBackdrop(true));
            client.getInput().resizeWindow(480, 320);
            client.waitTicks(3);
            client.takeScreenshot("minimap-reloaded-narrow-fixture");
            client.getInput().resizeWindow(854, 480);
            client.runOnClient(mc -> {
                MinimapConfig.reset();
                mc.setScreenAndShow(null);
            });
        }
        client.waitFor(mc -> MinimapClientState.backdrop() == null && MinimapClientState.snapshot() == null);
        System.out.println("[MYRIAD-MINIMAP-CLIENT] PASS: terrain, missing-resource fallback, resource reload and disconnect reset");
    }
}
