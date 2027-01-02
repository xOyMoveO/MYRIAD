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

        var crown = HealthBarViewport.towerAnchor(104, 48, 110, 160, 320, 180);
        h.assertTrue(crown != null && crown.x() == 104 && crown.y() == 48, "Use a visible crown");
        var close = HealthBarViewport.towerAnchor(120, -80, 80, 80, 320, 180);
        h.assertTrue(close != null && close.x() == 100 && close.y() == 0, "Keep a visible shaft when the top is cropped");
        h.assertTrue(HealthBarViewport.towerAnchor(120, -80, 90, -2, 320, 180) == null, "No offscreen crown indicator");
        h.assertTrue(HealthBarViewport.towerAnchor(-50, -80, -5, 90, 320, 180) == null, "No offscreen side indicator");
        h.assertTrue(HealthBarViewport.towerAnchor(-80, 30, 20, -80, 320, 180) == null, "Reject diagonal corner misses");
        h.assertTrue(HealthBarViewport.towerAnchor(Double.NaN, 8, 8, 8, 320, 180) == null, "Invalid tower projection");
        var viewport = HealthBarViewport.of(320, 180, 1, 1, 0, 0);
        for (int scale=1;scale<=4;scale++) {
            int w=1708/scale,hudHeight=960/scale;
            for (float zoom:new float[]{.65f,1f,1.45f}) {
                var safe=HealthBarViewport.of(w,hudHeight,zoom,zoom,11,-7).reticle(w,hudHeight);
                h.assertTrue(Math.abs(safe.left()*zoom+11-(w*.5f-8))<.001
                        && Math.abs(safe.bottom()*zoom-7-(hudHeight*.5f+8))<.001,"reticle respects GUI transform");
            }
        }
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
