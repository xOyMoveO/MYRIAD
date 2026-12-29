package com.myriad.client.hud;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myriad.client.ClientAssertions;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.joml.Matrix3x2f;

/** Compare the emitted vertices, including overdraw, to the original ordered GUI fills. */
public final class XpArcChecks {
    private XpArcChecks() {}

    public static void verify(ClientAssertions h) {
        for (float fraction : new float[]{0, .07f, .43f, 1}) {
            var state = new GuiRenderState();
            var gui = new GuiGraphicsExtractor(Minecraft.getInstance(), state, 0, 0);
            gui.pose().translate(4, 6).scale(1.5f);
            var pose = new Matrix3x2f(gui.pose());
            CombatHudTrim.drawXpArc(gui, 32, 30, 21, fraction, fraction == 1);
            gui.pose().identity();
            var elements = new ArrayList<GuiElementRenderState>();
            state.forEachElement(elements::add, GuiRenderState.TraverseRange.ALL);
            h.assertTrue(elements.size() == (fraction == 0 ? 0 : 1), "One batch per visible XP arc");
            if (fraction == 0) continue;
            var expected = new ArrayList<GuiElementRenderState>();
            double sweep = -114.0 * fraction;
            int steps = Math.max(8, (int) Math.ceil(Math.abs(sweep) * .75));
            for (int i = 0; i <= steps; i++) {
                double angle = Math.toRadians(50 + sweep * (i / (double) steps));
                int x = Math.round(32 + (float) Math.cos(angle) * 21);
                int y = Math.round(30 + (float) Math.sin(angle) * 21);
                int glow = fraction == 1 ? 0x90E6B44C : 0x90803CC8;
                int core = fraction == 1 ? 0xFFFFE494 : 0xFFCE88FF;
                expected.add(new ColoredRectangleRenderState(RenderPipelines.GUI, TextureSetup.noTexture(), pose,
                        x + 2, y + 2, x - 1, y - 1, glow, glow, null));
                expected.add(new ColoredRectangleRenderState(RenderPipelines.GUI, TextureSetup.noTexture(), pose,
                        x + 1, y + 1, x, y, core, core, null));
            }
            h.assertTrue(vertices(elements).equals(vertices(expected)), "XP arc pose, colors and order " + fraction);
        }
    }

    private static List<Object> vertices(List<GuiElementRenderState> elements) {
        var calls = new ArrayList<>();
        var sink = (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
                new Class<?>[]{VertexConsumer.class}, (proxy, method, args) -> {
                    calls.add(method.getName());
                    calls.addAll(List.of(args));
                    return proxy;
                });
        for (var e : elements) e.buildVertices(sink);
        return calls;
    }
}
