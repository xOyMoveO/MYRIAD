package com.myriad.client;

import com.myriad.client.render.HealthBarViewport;
import com.myriad.network.payload.EnemyHealthPayload.Kind;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/** Local layout and resource checks. Observer authorization and actual sight lines require a live world. */
final class ObjectivePlateChecks {
    static void verify(ClientAssertions h) {
        for (Kind kind : Kind.values()) {
            h.assertTrue(HealthBarViewport.previewBoss(kind, true, 20, true) == (kind == Kind.BOSS),
                    "Only the server's boss kind qualifies for a focused preview: " + kind);
        }
        h.assertTrue(!HealthBarViewport.previewBoss(Kind.BOSS, false, 4, true), "Looking away must drop the preview");
        h.assertTrue(!HealthBarViewport.previewBoss(Kind.BOSS, true, 4, false), "Busy target slot must win");
        h.assertTrue(!HealthBarViewport.previewBoss(Kind.BOSS, true, 20.01f, true)
                && !HealthBarViewport.previewBoss(Kind.BOSS, true, Float.NaN, true), "Invalid or far boss preview");

        var viewport = HealthBarViewport.of(320, 180, 1, 1, 0, 0);
        var resources = Minecraft.getInstance().getResourceManager();
        for (Kind kind : new Kind[]{Kind.TOWER, Kind.CRYSTAL}) {
            String glyph = kind == Kind.TOWER ? "tower" : "crystal";
            h.assertTrue(resources.getResource(Identifier.parse("myriad:textures/gui/sprites/minimap/" + glyph + ".png")).isPresent(),
                    "Missing building badge: " + glyph);
            var far = HealthBarViewport.style(kind, false, false, false, false, 35, 100, 320, 180,
                    0, 0, 0, false, false);
            h.assertTrue(far.compact() && HealthBarViewport.endCap(kind, far.compact()) == 2,
                    "Far buildings must release the badge margin");
            int edge = HealthBarViewport.endCap(kind, false);
            int extent = (kind == Kind.TOWER ? 38 : 48) + edge;
            var x = viewport.center(316, extent, extent, 1.5f, true);
            h.assertTrue(edge >= 16 && x != null && x + extent * 1.5f <= viewport.right(),
                    "Building badges must fit at max scale near the right edge");
        }
    }
}
