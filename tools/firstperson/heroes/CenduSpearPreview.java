package com.myriad.tools;

import com.google.gson.GsonBuilder;
import com.myriad.client.firstperson.dagger.CenduSpearPrototype;
import com.myriad.client.firstperson.dagger.CenduSpearPrototype.Move;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Offline CPU projection of the actual {@code liangchao_spear} mesh using
 * {@link CenduSpearPrototype} matrices at 70-degree HUD FOV. Weapon-only (no skin arms).
 */
public final class CenduSpearPreview {
    private static final int W = NightDaggerPreview.W;
    private static final int H = NightDaggerPreview.H;

    private record Panel(String label, Matrix4f right, Matrix4f left, boolean showLeft) {}

    private CenduSpearPreview() {}

    private static Panel samplePanel(String label, Move setupMove, int variant, double holdOffset, boolean showLeft) {
        var proto = new CenduSpearPrototype();
        if (setupMove != null && setupMove.name().startsWith("BASIC_")) {
            for (int i = setupMove.ordinal(); i > 0; i--) {
                proto.attack(100-i*20, 20.0, 100-i*20);
            }
            proto.attack(100.0, 20.0, 100.0);
            double t = 100.0 + holdOffset;
            return new Panel(label, proto.item(t, false), proto.item(t, true), showLeft);
        }
        if (setupMove != null) {
            if (setupMove == Move.CHARGE_Q) {
                proto.startMove(Move.STEP_RETREAT, 3, 96.0, 96.0);
                proto.startMove(Move.CHARGE_Q, 2, 100.0, 100.0);
            } else if (setupMove == Move.INTERCEPT) {
                proto.startMove(Move.BRACE, 4, 96.0, 96.0);
                proto.startMove(Move.INTERCEPT, 4, 100.0, 100.0);
            } else {
                proto.startMove(setupMove, variant, 100.0, 100.0);
            }
            double t = 100.0 + holdOffset;
            return new Panel(label, proto.item(t, false), proto.item(t, true), showLeft);
        }
        return new Panel(label, proto.item(0, false), proto.item(0, true), showLeft);
    }

    private static BufferedImage renderPanel(Panel panel, List<NightDaggerPreview.Quad> mesh,
            Map<String, Object> metrics) {
        var image = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        int horizon = (int) (H * 0.44);
        g.setPaint(new GradientPaint(0, 0, new Color(41, 63, 86), 0, horizon, new Color(116, 146, 162)));
        g.fillRect(0, 0, W, horizon);
        g.setPaint(new GradientPaint(0, horizon, new Color(68, 86, 62), 0, H, new Color(46, 58, 44)));
        g.fillRect(0, horizon, W, H - horizon);
        g.dispose();

        Matrix4f active = panel.showLeft ? panel.left : panel.right;
        float[] depth = new float[W * H];
        Arrays.fill(depth, Float.NEGATIVE_INFINITY);
        NightDaggerPreview.submit(image, depth, mesh, active);

        int visible = 0;
        int crosshair = 0;
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                if (Float.isFinite(depth[y * W + x])) {
                    visible++;
                    if (x >= W * 0.45 && x < W * 0.55 && y >= H * 0.42 && y < H * 0.58) {
                        crosshair++;
                    }
                }
            }
        }
        float nearestZ = -Float.MAX_VALUE;
        for (var q : mesh) {
            for (var v : q.p()) {
                nearestZ = Math.max(nearestZ, active.transformPosition(new Vector3f(v)).z);
            }
        }

        // Compute sagittal mirror error across key spear landmarks.
        Vector3f[] localAnchors = {
                new Vector3f(0, CenduSpearPrototype.POMMEL_Y, 0),
                new Vector3f(0, 0, 0),
                new Vector3f((6.5f - 8f) / 16f, (14.5f - 8f) / 16f, 0),
                new Vector3f(0, CenduSpearPrototype.TIP_Y, 0)
        };
        float maxMirrorErr = 0;
        for (var a : localAnchors) {
            var r = panel.right.transformPosition(new Vector3f(a));
            var l = panel.left.transformPosition(new Vector3f(a.x, a.y, -a.z));
            maxMirrorErr = Math.max(maxMirrorErr, l.distance(-r.x, r.y, r.z));
        }

        var entry = new LinkedHashMap<String, Object>();
        entry.put("hand", panel.showLeft ? "left" : "right");
        entry.put("visiblePixels", visible);
        entry.put("crosshairPixels", crosshair);
        entry.put("nearestVertexZ", nearestZ);
        entry.put("leftMirrorMaxError", maxMirrorErr);
        entry.put("itemDeterminant", active.determinant3x3());
        metrics.put(panel.label, entry);

        g = image.createGraphics();
        g.setColor(new Color(240, 244, 232, 170));
        g.drawLine(W / 2 - 5, H / 2, W / 2 + 5, H / 2);
        g.drawLine(W / 2, H / 2 - 5, W / 2, H / 2 + 5);
        g.setColor(new Color(9, 17, 26, 224));
        g.fillRect(0, 0, W, 46);
        g.setFont(new Font("SansSerif", Font.BOLD, 16));
        g.setColor(new Color(235, 224, 184));
        g.drawString(panel.label, 12, 21);
        g.setFont(new Font("SansSerif", Font.PLAIN, 12));
        g.setColor(new Color(172, 205, 208));
        g.drawString(String.format("zNear=%.3f | crosshairPx=%d | mirrorErr=%.1e | OFFLINE",
                nearestZ, crosshair, maxMirrorErr), 12, 39);
        g.dispose();
        return image;
    }

    public static void main(String[] args) throws Exception {
        Path project = Path.of(args[0]);
        Path out = Path.of(args[1]);
        Files.createDirectories(out);
        Path assets = project.resolve("src/main/resources/assets/myriad");
        NightDaggerPreview.dagger = ImageIO.read(assets.resolve("textures/item/liangchao_spear.png").toFile());
        var mesh = NightDaggerPreview.loadBlade(assets, "liangchao_spear");

        List<Panel> panels = List.of(
                samplePanel("1. REST (Right)", null, 0, 0, false),
                samplePanel("2. REST (Left Mirror)", null, 0, 0, true),
                samplePanel("3. Basic 0 Thrust Apex", Move.BASIC_0, 0, 3.6, false),
                samplePanel("4. Basic 1 Rising Thrust", Move.BASIC_1, 0, 3.8, false),
                samplePanel("5. W Retreat -> Q Charge", Move.CHARGE_Q, 2, 3.2, false),
                samplePanel("6. Q Thrust Release", Move.SKILL_THRUST, 2, 2.75, false),
                samplePanel("7. E-A Brace Guard", Move.BRACE, 4, 3.5, false),
                samplePanel("8. E-A Intercept Check", Move.INTERCEPT, 4, 2.1, false),
                samplePanel("9. R-A Sweep Mid", Move.SWEEP, 6, 3.0, false),
                samplePanel("10. R-A Low Recovery", Move.SWEEP, 6, 11.0, false),
                samplePanel("11. Side thrust", Move.BASIC_2, 0, 3.6, false),
                samplePanel("12. Heavy thrust", Move.BASIC_3, 0, 4.3, false),
                samplePanel("13. Short guard", Move.SHORT, 0, 1.2, false),
                samplePanel("14. Short push", Move.SHORT, 0, 2.9, false),
                samplePanel("15. Short recovery", Move.SHORT, 0, 4.9, false)
        );

        var metrics = new LinkedHashMap<String, Object>();
        var sheet = new BufferedImage(W * 5, H * 3, BufferedImage.TYPE_INT_RGB);
        Graphics2D sg = sheet.createGraphics();
        for (int i = 0; i < panels.size(); i++) {
            var frame = renderPanel(panels.get(i), mesh, metrics);
            sg.drawImage(frame, (i % 5) * W, (i / 5) * H, null);
        }
        sg.dispose();
        ImageIO.write(sheet, "png", out.resolve("cendu_spear_motion.png").toFile());

        var summary = new LinkedHashMap<String, Object>();
        summary.put("provenance", "Actual liangchao_spear cuboid mesh + CenduSpearPrototype matrices at 70deg HUD FOV (offline CPU projection).");
        summary.put("panels", metrics);
        Files.writeString(out.resolve("metrics.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(summary) + "\n");
        System.out.println("[MYRIAD-CENDU-SPEAR-PREVIEW] PASS: 15 panels rendered to " + out.resolve("cendu_spear_motion.png"));
    }
}
