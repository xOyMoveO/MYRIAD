package com.myriad.acceptance;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.myriad.client.UiFeedback;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.choice.FirstGroupScreen;
import com.myriad.client.gui.choice.NexusLayout;
import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.client.state.MatchScene;
import com.myriad.network.payload.MatchScenePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Observations only. All clicks still use Minecraft's native screen and input routing. */
public final class MatchObservation {
    private MatchObservation() {}
    private static long sceneTick = -1;
    private static int sceneRemaining, accepted, rejected;
    private static String transition = "";

    public static void transition(MatchScenePayload p) {
        sceneTick = p.serverTick();
        sceneRemaining = p.remainingTicks();
        transition = p.stage().name();
    }

    public static void receipt(boolean acceptedByServer) {
        if (acceptedByServer) accepted++;
        else rejected++;
    }

    static void append(Minecraft mc, JsonObject o) {
        o.addProperty("scene", MatchScene.stage().name());
        o.addProperty("sceneBackdrop", MatchScene.needsBackdrop());
        o.addProperty("sceneTicks", MatchScene.remainingTicks());
        o.addProperty("scenePacket", transition);
        o.addProperty("scenePacketTick", sceneTick);
        o.addProperty("scenePacketRemaining", sceneRemaining);
        o.addProperty("acceptedProgress", accepted);
        o.addProperty("rejectedProgress", rejected);
        o.addProperty("shopAttributes", UiFeedback.shopAccess().attributes());
        o.addProperty("shopSupplies", UiFeedback.shopAccess().supplies());
        if (mc.level != null && mc.player != null) {
            var view = mc.gameRenderer.mainCamera();
            o.addProperty("viewX", view.position().x);
            o.addProperty("viewY", view.position().y);
            o.addProperty("viewZ", view.position().z);
            o.addProperty("viewFov", view.getFov());
            o.addProperty("viewYaw", view.yRot());
            o.addProperty("viewPitch", view.xRot());
        }
        var results = MatchResultsStore.latest();
        if (results != null) {
            o.addProperty("resultCount", results.entries().size());
            o.addProperty("resultWinner", results.winner());
        }
        var screen = mc.gui.screen();
        if (screen == null || !screen.getClass().getPackageName().startsWith("com.myriad.client.gui")) return;
        var buttons = new JsonArray();
        for (var child : screen.children()) {
            if (!(child instanceof AbstractWidget button) || !button.visible) continue;
            var msg = button.getMessage();
            String key = msg.getContents() instanceof TranslatableContents tc ? tc.getKey() : "";
            if (key.isEmpty() && ("›‹▲▼".contains(msg.getString()))) key = msg.getString();
            if (key.isEmpty()) continue;
            var entry = new JsonObject();
            entry.addProperty("key", key);
            entry.addProperty("active", button.active);
            entry.addProperty("x", button.getX() + button.getWidth() / 2);
            entry.addProperty("y", button.getY() + button.getHeight() / 2);
            buttons.add(entry);
        }
        o.add("uiButtons", buttons);
        if (!(screen instanceof FirstGroupScreen hub)) return;
        o.addProperty("quick", hub.isQuick());
        if (!hub.isQuick() && !Astral.enabled()) return;
        NexusLayout layout = NexusLayout.create(screen.width, screen.height, hub.isQuick(), false);
        var targets = new JsonObject();
        if (hub.isQuick()) {
            point(targets, layout, "passive", layout.quickItem(0, 0));
            point(targets, layout, "q", layout.quickItem(1, 0));
            point(targets, layout, "strength", layout.quickItem(2, 0));
            point(targets, layout, "full", new Box(175, 239, 94, 25));
        } else {
            Box list = layout.list();
            Box grid = new Box(list.x() + 8, list.y() + 32, list.w() - 16, list.h() - 38);
            int stride = grid.h() / 4;
            point(targets, layout, "skills", new Box(list.x() + 6, list.y() + 7, (list.w() - 72) / 3 - 2, 21));
            for (int i = 0; i < 8; i++)
                point(targets, layout, "skill" + i, NexusLayout.cell(grid.x(), grid.y() + stride * (i / 2) + 12,
                        grid.w(), stride - 14, 5, 2, i % 2));
            Box inner = layout.details().inset(10);
            point(targets, layout, "confirm", new Box(inner.x(), inner.bottom() - 25, inner.w(), 25));
        }
        o.add("nexus", targets);
    }

    private static void point(JsonObject points, NexusLayout layout, String id, Box box) {
        var point = new JsonArray();
        point.add(layout.x() + layout.scale() * (box.x() + box.w() * .5));
        point.add(layout.y() + layout.scale() * (box.y() + box.h() * .5));
        points.add(id, point);
    }
}
