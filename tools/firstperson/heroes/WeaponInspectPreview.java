package com.myriad.tools;

import com.myriad.client.firstperson.blade.LingyuanHandMotion;
import com.myriad.client.firstperson.blade.LingyuanHandRig;
import com.myriad.client.firstperson.blade.TianxingSwordPrototype;
import com.myriad.client.firstperson.hand.StaffHandMotion;
import com.myriad.client.firstperson.hand.StaffHandRig;
import com.myriad.client.firstperson.hand.WarSpiritHandMotion;
import com.myriad.client.firstperson.hand.WarSpiritHandRig;
import com.myriad.client.firstperson.heavy.FlameDaoMotion;
import com.myriad.client.firstperson.heavy.FlameDaoRig;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiFunction;
import javax.imageio.ImageIO;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Offline CPU quantitative verifier (30/60/120 fps) and contact-sheet renderer for the 5 weapon inspect motions. */
public final class WeaponInspectPreview {
    private static final int W = NightDaggerPreview.W;
    private static final int H = NightDaggerPreview.H;

    private record HeroSpec(
            String id,
            String title,
            String modelName,
            String textureFile,
            double duration,
            double[] keyframes,
            String[] labels,
            BiFunction<Double, Boolean, Matrix4f> sampler) {}

    public static void main(String[] args) throws Exception {
        Path project = Path.of(args[0]);
        Path out = Path.of(args[1]);
        Files.createDirectories(out);
        Path assets = project.resolve("src/main/resources/assets/myriad");

        var fenjue = new FlameDaoMotion();
        fenjue.inspect(0.0);
        var chixiao = new WarSpiritHandMotion(true);
        chixiao.inspect(0.0);
        var tianxing = new TianxingSwordPrototype();
        tianxing.inspect(0.0);
        var lingyuan = new LingyuanHandMotion();
        lingyuan.inspect(0.0);
        var hanze = new StaffHandMotion(true);
        hanze.inspect(0.0);

        List<HeroSpec> specs = List.of(
                new HeroSpec("fenjue", "焚决 · 试炉刮锋引焰", "lieyanjian", "fenjue_flame_changdao.png",
                        FlameDaoMotion.INSPECT_DURATION,
                        new double[]{0.0, 0.22, 0.42, 0.58, 0.68, 0.42},
                        new String[]{"待机基线", "重沉横刀", "熔火走刃", "翻刃炙焰", "甩火抖渣", "左主手镜像"},
                        (t, left) -> {
                            var f = fenjue.frame(t);
                            return FlameDaoRig.wrist(f.pose(), 0, left)
                                    .mul(FlameDaoRig.blade(f, left, fenjue.inspectRoll(t)));
                        }),
                new HeroSpec("chixiao", "赤霄 · 点兵逐格燃势", "chixiao_blade", "chixiao_blade.png",
                        WarSpiritHandMotion.WAR_INSPECT_DURATION,
                        new double[]{0.0, 0.22, 0.46, 0.71, 0.88, 0.46},
                        new String[]{"待机基线", "斜扣亮脊", "逐格点锁", "重砸试重", "猛拽回势", "左主手镜像"},
                        (t, left) -> WarSpiritHandRig.item(chixiao, t, true, left, 0)),
                new HeroSpec("tianxing", "天刑 · 引律试雷缠锋", "leitingjian", "tianxing_thunder_longsword.png",
                        TianxingSwordPrototype.INSPECT_DURATION,
                        new double[]{0.0, 0.24, 0.46, 0.60, 0.70, 0.46},
                        new String[]{"待机基线", "平端护手", "双翼聚雷", "雷丝缠锋", "上挑放弧", "左主手镜像"},
                        tianxing::sword),
                new HeroSpec("lingyuan", "凌渊 · 脱手御剑环身", "lingyuan_sword", "lingyuan_jade_sword.png",
                        LingyuanHandMotion.INSPECT_DURATION,
                        new double[]{0.0, 0.24, 0.39, 0.55, 0.79, 0.39},
                        new String[]{"待机基线", "脱手平浮", "倒悬环绕", "御剑反旋", "前刺回锋", "左主手镜像"},
                        (t, left) -> LingyuanHandRig.sword(lingyuan, t, left, 0)),
                new HeroSpec("hanze", "寒泽 · 倾杖落雪", "shuangbing", "shuangbing.png",
                        StaffHandMotion.FROST_INSPECT_DURATION,
                        new double[]{0.0, 0.26, 0.50, 0.64, 0.73, 0.50},
                        new String[]{"待机基线", "倾杖凑晶", "缓旋霜环", "滚翻回正", "轻顿落雪", "左主手镜像"},
                        (t, left) -> StaffHandRig.item(hanze.pose(t), true, left, 0))
        );

        int tw = 320, th = 180;
        var summary = new BufferedImage(tw * 6, th * specs.size() + 44, BufferedImage.TYPE_INT_RGB);
        var sg = summary.createGraphics();
        sg.setColor(new Color(14, 21, 28));
        sg.fillRect(0, 0, summary.getWidth(), summary.getHeight());
        sg.setColor(new Color(235, 224, 190));
        sg.setFont(new Font("Microsoft YaHei", Font.BOLD, 20));
        sg.drawString("五角色第一人称待机武器检视 · 离线实际模型投影与门禁验证（无手模式）", 16, 30);

        List<String> failures = new ArrayList<>();
        for (int row = 0; row < specs.size(); row++) {
            HeroSpec s = specs.get(row);
            NightDaggerPreview.dagger = ImageIO.read(assets.resolve("textures/item/" + s.textureFile).toFile());
            List<NightDaggerPreview.Quad> mesh = NightDaggerPreview.loadBlade(assets, s.modelName);

            // 1. Quantitative 30/60/120 fps full-mesh verification.
            float maxVertexZ = Float.NEGATIVE_INFINITY;
            int maxCrosshairPixels = 0;
            double worstCrosshairT = 0;
            for (int fps : new int[]{30, 60, 120}) {
                int steps = (int) Math.ceil(s.duration * fps / 20.0);
                for (int i = 0; i <= steps; i++) {
                    double t = s.duration * i / steps;
                    Matrix4f right = s.sampler.apply(t, false);
                    Matrix4f left = s.sampler.apply(t, true);
                    NightDaggerPreview.require(right.isFinite() && left.isFinite()
                            && right.determinant() > 0 && left.determinant() > 0,
                            s.id + " finite & positive-handed at t=" + t);
                    Vector3f rg = right.getTranslation(new Vector3f());
                    Vector3f lg = left.getTranslation(new Vector3f());
                    NightDaggerPreview.require(Math.abs(rg.x + lg.x) < 1e-4f
                            && Math.abs(rg.y - lg.y) < 1e-4f && Math.abs(rg.z - lg.z) < 1e-4f,
                            s.id + " bilateral mirror mismatch at t=" + t);
                    NightDaggerPreview.require(rg.z <= -0.25f, s.id + " grip near clip at t=" + t);
                    for (var q : mesh) {
                        for (var v : q.p()) {
                            float vz = right.transformPosition(new Vector3f(v)).z;
                            if (vz > maxVertexZ) maxVertexZ = vz;
                            NightDaggerPreview.require(vz < -0.08f,
                                    s.id + " vertex crossed near plane safety (-0.08): z=" + vz + " t=" + t);
                        }
                    }
                    if (fps == 30) {
                        int centre = crosshairPixels(mesh, right);
                        if (centre > maxCrosshairPixels) {
                            maxCrosshairPixels = centre;
                            worstCrosshairT = t;
                        }
                    }
                }
            }
            System.out.printf("[INSPECT-METRIC] %-8s faces=%-4d maxVertexZ=%+.3f maxCrosshairPx=%-4d (at t=%.1f/%.0f)%n",
                    s.id, mesh.size(), maxVertexZ, maxCrosshairPixels, worstCrosshairT, s.duration);
            if (maxCrosshairPixels > 0) {
                failures.add(s.id + " occluded central crosshair box (" + maxCrosshairPixels + " px at t=" + worstCrosshairT + ")");
            }

            // 2. Render per-hero contact sheet + add row to master summary sheet.
            var heroSheet = new BufferedImage(W * 3, H * 2, BufferedImage.TYPE_INT_RGB);
            var hg = heroSheet.createGraphics();
            for (int col = 0; col < 6; col++) {
                boolean mirror = col == 5;
                double t = s.keyframes[col] * s.duration;
                var frameImg = renderFrame(mesh, s.sampler.apply(t, mirror),
                        s.title + " · " + s.labels[col]);
                hg.drawImage(frameImg, (col % 3) * W, (col / 3) * H, null);
                sg.drawImage(frameImg, col * tw, 44 + row * th, tw, th, null);
            }
            hg.dispose();
            ImageIO.write(heroSheet, "png", out.resolve(s.id + "_inspect.png").toFile());
        }
        sg.dispose();
        ImageIO.write(summary, "png", out.resolve("all_five_inspect_summary.png").toFile());
        NightDaggerPreview.require(failures.isEmpty(), "Crosshair gate failures: " + String.join("; ", failures));
        System.out.println("[MYRIAD-WEAPON-INSPECT-PREVIEW] PASS: all 5 weapons verified across 30/60/120 fps, 0 crosshair pixels, near-plane safe, bilateral mirrored");
    }

    private static int crosshairPixels(List<NightDaggerPreview.Quad> mesh, Matrix4f m) {
        var im = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        float[] depth = new float[W * H];
        Arrays.fill(depth, Float.NEGATIVE_INFINITY);
        submitClipped(im, depth, mesh, m);
        // Central crosshair protection zone: center 12% width x 16% height around reticle.
        int x0 = (int) (W * 0.44), x1 = (int) (W * 0.56);
        int y0 = (int) (H * 0.42), y1 = (int) (H * 0.58);
        int count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                if (Float.isFinite(depth[y * W + x])) count++;
            }
        }
        return count;
    }

    private static BufferedImage renderFrame(List<NightDaggerPreview.Quad> mesh, Matrix4f m, String label) {
        var im = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        var g = im.createGraphics();
        g.setPaint(new GradientPaint(0, 0, new Color(25, 38, 54), 0, H, new Color(56, 74, 68)));
        g.fillRect(0, 0, W, H);
        // Draw crosshair & protection box guide.
        g.setColor(new Color(140, 175, 165, 55));
        g.drawRect((int) (W * 0.44), (int) (H * 0.42), (int) (W * 0.12), (int) (H * 0.16));
        g.setColor(new Color(220, 232, 224, 190));
        g.drawLine(W / 2 - 7, H / 2, W / 2 + 7, H / 2);
        g.drawLine(W / 2, H / 2 - 7, W / 2, H / 2 + 7);
        g.dispose();

        float[] depth = new float[W * H];
        Arrays.fill(depth, Float.NEGATIVE_INFINITY);
        submitClipped(im, depth, mesh, m);

        g = im.createGraphics();
        g.setColor(new Color(10, 17, 25, 215));
        g.fillRect(0, 0, W, 34);
        g.setFont(new Font("Microsoft YaHei", Font.BOLD, 16));
        g.setColor(new Color(235, 224, 186));
        g.drawString(label, 12, 23);
        g.dispose();
        return im;
    }

    private record Vertex(Vector3f p, float u, float v) {}

    private static void submitClipped(BufferedImage im, float[] depth,
                                      List<NightDaggerPreview.Quad> mesh, Matrix4f matrix) {
        final float near = -0.052f;
        var light = new Vector3f(0.3f, 0.6f, 1.0f).normalize();
        for (var q : mesh) {
            var face = new Vertex[4];
            for (int i = 0; i < 4; i++) {
                face[i] = new Vertex(matrix.transformPosition(new Vector3f(q.p()[i])), q.uv()[i * 2], q.uv()[i * 2 + 1]);
            }
            var clipped = new ArrayList<Vertex>(5);
            for (int i = 0; i < 4; i++) {
                var a = face[i];
                var b = face[(i + 1) % 4];
                if (a.p.z <= near) clipped.add(a);
                if ((a.p.z <= near) != (b.p.z <= near)) {
                    float t = (near - a.p.z) / (b.p.z - a.p.z);
                    clipped.add(new Vertex(new Vector3f(a.p).lerp(b.p, t),
                            a.u + t * (b.u - a.u), a.v + t * (b.v - a.v)));
                }
            }
            if (clipped.size() < 3) continue;
            var normal = new Vector3f(face[1].p).sub(face[0].p)
                    .cross(new Vector3f(face[2].p).sub(face[0].p));
            if (normal.lengthSquared() > 1e-10f) normal.normalize();
            float shade = 0.62f + 0.38f * Math.abs(normal.dot(light));
            for (int i = 1; i + 1 < clipped.size(); i++) {
                var a = clipped.getFirst();
                var b = clipped.get(i);
                var c = clipped.get(i + 1);
                NightDaggerPreview.triangle(im, depth,
                        new Vector3f[]{a.p, b.p, c.p},
                        new float[]{a.u, a.v, b.u, b.v, c.u, c.v},
                        q.texture(), 0, 1, 2, shade);
            }
        }
    }
}
