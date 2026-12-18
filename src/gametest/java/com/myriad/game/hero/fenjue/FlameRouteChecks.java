package com.myriad.game.hero.fenjue;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisualLifetime;
import com.myriad.character.skills.fenjue.vfx.FlameRouteVfx;
import com.myriad.client.firstperson.FlameSlashViewChecks;
import com.myriad.client.firstperson.FlameStepViewChecks;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.skills.fenjue.vfx.FlameRouteVfx.*;

public final class FlameRouteChecks {
    private static AbilityVfxPayload cue(int id, int stage) {
        return new AbilityVfxPayload(42, -1, 2, stage == WAVE_AIM || stage == WAVE_HIT ? 2 : 3,
                AbilityVfxGeometry.BURST, Vec3.ZERO, new Vec3(0, 0, 8), 1.5f, stage, 60, 100, false, id);
    }

    public static void run(GameTestHelper h) {
        com.myriad.game.ModState.setEnabled(true);
        com.myriad.game.training.TrainingMode.setEnabled(true);
        var ended = new AbilityVisualLifetime();
        ended.end(cue(7, FLOW), 104);
        h.assertTrue(ended.finished(cue(7, MAGMA), 105) && !ended.finished(cue(8, FLOW), 105)
                && !ended.finished(cue(7, IGNITE), 105), "Consume just one live outline and retain the ignition");
        for (int stage : new int[]{FLOW, MAGMA, COOL, IGNITE, WAVE_AIM, WAVE_HIT, LAND}) {
            var p = cue(8, stage);
            for (boolean low : new boolean[]{true, false}) {
                var mesh = AbilityVfxGeometry.build(p, 2, low);
                h.assertTrue(!mesh.isEmpty() && mesh.size() <= 192, "Bounded ground detail " + stage);
                for (var q : mesh) {
                    for (var point : java.util.List.of(q.a(), q.b(), q.c(), q.d())) {
                        h.assertTrue(Double.isFinite(point.lengthSqr()), "Finite path");
                        if (stage == WAVE_AIM || stage == WAVE_HIT)
                            h.assertTrue(point.z >= -.001 && point.z <= 8.001, "Wave stays inside clipped length");
                    }
                }
                h.assertTrue(FlameRouteVfx.build(p, 60, low).isEmpty(), "Dead routes leave no border");
            }
        }
        var arc = com.myriad.character.skills.fenjue.FlameSlashAim.recipe(42, Vec3.ZERO, new Vec3(0, 0, 1), 0, 100);
        var slowArc = new AbilityVfxPayload(42, -1, 2, 2, arc.kind(), arc.from(), arc.to(), arc.radius(), arc.angle(), 28, 100, false);
        var gesture = new com.myriad.client.firstperson.heavy.FlameSlashMotion();
        var idle = new com.myriad.client.firstperson.heavy.FlameDaoMotion().frame(0);
        h.assertTrue(gesture.accept(slowArc, 0, 0, idle) && gesture.active(15) && !gesture.active(16),
                "Half speed extends the two-knife gesture exactly once");
        for (int tick = 0; tick < 28; tick++) {
            var geometry = com.myriad.character.skills.fenjue.vfx.FlameCrossSlashVfx.forView(
                    slowArc, tick, false, Vec3.ZERO);
            h.assertTrue(geometry.size() <= 192, "Edge-on contours retain the existing frame budget");
        }
        FlameSlashAimChecks.verify(h);
        FlameSlashViewChecks.verify(h);
        FlameStepViewChecks.verify(h);
        FlameGroundChecks.verify(h);
        FlameFissureChecks.verify(h);
        CrispFlameSlashChecks.verify(h);
        FenjueSlashAudioChecks.verify(h);
        FlameStepAudioChecks.verify(h);
        FlameSlashReleaseChecks.standalone(h);
    }
}
