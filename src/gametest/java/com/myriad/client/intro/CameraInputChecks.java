package com.myriad.client.intro;

import com.myriad.client.state.MatchScene;
import com.myriad.network.payload.MatchScenePayload;
import com.myriad.network.payload.MatchScenePayload.Stage;
import net.minecraft.client.Minecraft;

/** Deliver native turn input between ticks. A correction on the next tick cannot pass. */
public final class CameraInputChecks {
    private CameraInputChecks() {}

    public static void verify(Minecraft mc) {
        com.myriad.client.state.CameraPathChecks.verify();
        var p = mc.player;
        float y = p.getYRot(), x = p.getXRot();
        if (mc.gui.screen() instanceof Flyover opening) opening.onClose();
        mc.gui.setScreen(new Flyover());
        double[] path = new double[32];
        var flight = (Flyover) mc.gui.screen();
        var camera = mc.getCameraEntity();
        int steps = 0;
        for (int i = 0; i < 32; i++) {
            double prior = camera.getY();
            flight.tick();
            if (Math.abs(camera.yo - prior) < 1e-6 && camera.getY() < prior) steps++;
            path[i] = camera.getY();
            mc.mouseHandler.onMove(mc.getWindow().handle(), 40, 50, 12, 6);
            p.turn(12, 6);
        }
        boolean frozen = p.getYRot() == y && p.getXRot() == x;
        flight.onClose();
        if (mc.getCameraEntity() != p) throw new AssertionError("Skipped opening retained camera");
        if (!frozen || steps != 32)
            throw new AssertionError("Flyover frozen=" + frozen + " interpolated steps=" + steps);
        for (var stage : new Stage[]{Stage.OPENING, Stage.VICTORY, Stage.DEFEAT, Stage.DRAW}) {
            MatchScene.receive(new MatchScenePayload(stage, 90, 80, "3v3", null, null, null, null));
            var anchor = p.position();
            p.setDeltaMovement(0, -.0784, 0);
            p.travel(net.minecraft.world.phys.Vec3.ZERO);
            if (!p.position().equals(anchor) || p.getDeltaMovement().lengthSqr() > 1e-9)
                throw new AssertionError("Predicted travel during " + stage);
            for (int i = 0; i < 10; i++) {
                p.turn(40, -8);
                MatchScene.tick(mc);
            }
            float before = MatchScene.elapsed(.5f);
            MatchScene.receive(new MatchScenePayload(stage, 96, 74, "3v3", null, null, null, null));
            if (p.getYRot() != y || p.getXRot() != x || MatchScene.elapsed(.5f) < before)
                throw new AssertionError("Camera moved backwards or accepted input " + stage);
            float end = MatchScene.elapsed(1);
            MatchScene.tick(mc);
            if (MatchScene.elapsed(0) != end) throw new AssertionError("Frame discontinuity " + stage);
            MatchScene.clear();
        }
        p.turn(4, -3);
        if (p.getYRot() == y || p.getXRot() == x) throw new AssertionError("Lesson did not regain aim");
        p.turn(-4, 3);
        mc.gui.setScreen(new Flyover());
        var second = (Flyover)mc.gui.screen();
        for (int i = 0; i < 160; i++) {
            second.tick();
            if (i < path.length && mc.getCameraEntity().getY() != path[i])
                throw new AssertionError("Mouse changed flyover trajectory");
        }
        if (mc.getCameraEntity() != p || mc.gui.screen() != null) throw new AssertionError("Opening did not finish");
        System.out.println("[camera-input] PASS flyover interpolation, skip, finish, four match stages and lesson turn");
    }
}
