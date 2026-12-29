package com.myriad.client;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.qinuo.OrbitPose;
import com.myriad.client.input.MeleeAssistInput;
import com.myriad.client.render.FogOfWarClient.View;
import com.myriad.client.render.TacticalBrushRenderer;
import com.myriad.network.NetworkSetup.FogVisibilityPayload;
import com.myriad.network.NetworkSetup.FogVisibilityPayload.Brush;
import com.myriad.network.payload.AbilityVfxPayload;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;

/** Client-side contracts without a live match. World occlusion and input are verified separately. */
final class FogVisibilityChecks {
    private FogVisibilityChecks() {}

    static void verify(ClientAssertions a) {
        var patch = new Brush(new BlockPos(-5, 81, 2), new BlockPos(-1, 83, 4));
        var zones = List.of(patch, new Brush(new BlockPos(16, 81, -8), new BlockPos(20, 83, -6)));
        for (int state = 0; state <= 3; state++) {
            var frame = new FogVisibilityPayload(true, List.of(8, 10, 13), List.of(10, 11), state, zones);
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                FogVisibilityPayload.STREAM_CODEC.encode(buf, frame);
                var decoded = FogVisibilityPayload.STREAM_CODEC.decode(buf);
                a.assertTrue(frame.equals(decoded) && buf.readableBytes() == 0, "Fog snapshot round trip " + state);
                var view = View.from(decoded);
                a.assertTrue(view.brushState() == state && view.brushes().equals(zones), "Local status and geometry");
                a.assertTrue(view.shown(8, false) && !view.shown(8, true), "Ordinary vision never lifts skill stealth");
                a.assertTrue(view.shown(10, true) && view.detected(10), "Detected player can be drawn while invisible");
                a.assertTrue(view.heroHealth(10, true, true, false, false) && !view.legacyOutline(10, true),
                        "Tactical true sight restores authorized health without enabling a global outline");
                a.assertTrue(!view.detected(11) && !view.shown(11, true) && !view.shown(11, false),
                        "Detection never grants access outside the observer's visible set");
                a.assertTrue(!view.shown(12, false) && view.shown(13, false), "Body and actor permissions are independent");
            } finally {
                buf.release();
            }
        }
        var expired = View.from(new FogVisibilityPayload(true, List.of(8, 10), List.of(), 0, zones));
        a.assertTrue(!expired.shown(10, true) && expired.shown(10, false), "Last detection source removed");
        a.assertTrue(!expired.legacyOutline(10, true) && !expired.heroHealth(10, true, false, false, true),
                "Tactical maps never let vanilla glow replace an expired true-sight permission");
        var legacy = View.from(new FogVisibilityPayload(true, List.of(8, 10)));
        a.assertTrue(!legacy.tactical() && legacy.shown(10, true) && legacy.legacyOutline(10, true)
                && !legacy.detected(10), "Legacy 5v5 ward glow reaches vanilla outline rendering without true sight");
        a.assertTrue(!legacy.legacyOutline(10, false) && !legacy.shown(11, true) && !legacy.legacyOutline(11, true),
                "No legacy outline after glow expires or the observer loses the target");
        a.assertTrue(legacy.heroHealth(10, true, false, false, true)
                && !legacy.heroHealth(10, true, true, false, true)
                && !legacy.heroHealth(10, true, false, false, false)
                && !legacy.heroHealth(11, true, false, false, true),
                "Legacy health honors vanilla visibility, glowing and the observer list together");
        a.assertTrue(!View.from(new FogVisibilityPayload(true, List.of(10), List.of(10), 0, List.of())).detected(10),
                "Legacy maps cannot inherit tactical true sight");
        var disabled = View.from(new FogVisibilityPayload(false, List.of(8), List.of(8), 3, zones));
        a.assertTrue(disabled.shown(12, false) && !disabled.detected(8) && disabled.brushState() == 0
                && disabled.brushes().isEmpty(), "Exit removes visibility overrides and local foliage");
        var preview = View.from(new FogVisibilityPayload(false, List.of(), List.of(), 0, zones));
        a.assertTrue(!preview.enabled() && preview.shown(6, false) && !preview.detected(8)
                && preview.brushes().equals(zones), "Waiting shows the map without combat visibility or stealth state");
        a.assertTrue(patch.baseContains(patch.min()) && patch.baseContains(new BlockPos(-1, 81, 4))
                && !patch.baseContains(new BlockPos(0, 81, 4)) && !patch.baseContains(patch.min().above()),
                "Only the inclusive footprint at feet height can ignore plant outlines");
        float near = TacticalBrushRenderer.opacity(1.62, .04);
        float middle = TacticalBrushRenderer.opacity(1.62, 2.5);
        float far = TacticalBrushRenderer.opacity(1.62, 9);
        a.assertTrue(near < .1f && near < middle && middle < far && far > .9f,
                "Upper leaves fade closest to this camera");
        a.assertTrue(TacticalBrushRenderer.opacity(5, .04) == far, "Elevated cameras cannot erase nearby fronds");
        var clumps = new java.util.HashSet<Integer>();
        for (int z = 2; z <= 4; z++) {
            for (int x = -5; x <= -1; x++) {
                int variant = TacticalBrushRenderer.variant(x, z);
                clumps.add(variant);
                a.assertTrue(variant != TacticalBrushRenderer.variant(x + 1, z)
                        && variant != TacticalBrushRenderer.variant(x, z + 1),
                        "Adjacent tactical plants have distinct silhouettes");
            }
        }
        a.assertTrue(clumps.size() == 12, "Standard patch covers every deterministic leaf variant");
        a.assertTrue(OrbitPose.independent(orbit(3, AbilityVfxGeometry.PILLAR, -1, .72f))
                && OrbitPose.independent(orbit(7, AbilityVfxGeometry.PILLAR, -1, .85f))
                && OrbitPose.independent(orbit(3, AbilityVfxGeometry.FLIGHT, -1, .2f))
                && !OrbitPose.independent(orbit(3, AbilityVfxGeometry.PILLAR, 8, .52f)),
                "Published emplacements and shots remain distinct from a hidden shoulder cannon");
        a.assertTrue(MeleeAssistInput.whiffReady(0, Integer.MIN_VALUE) && MeleeAssistInput.whiffReady(1, 999)
                && !MeleeAssistInput.whiffReady(12, 9) && MeleeAssistInput.whiffReady(13, 9),
                "First air whiff, player reset and four-tick cadence");
    }

    private static AbilityVfxPayload orbit(int variant, int kind, int anchor, float radius) {
        return new AbilityVfxPayload(8, anchor, 17, variant, kind, Vec3.ZERO, new Vec3(1, 0, 0),
                radius, 0, 4, 20, false);
    }
}
