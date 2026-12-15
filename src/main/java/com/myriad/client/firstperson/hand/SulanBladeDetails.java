package com.myriad.client.firstperson.hand;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.state.ClientPreferences;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static com.myriad.character.skills.sulan.WindCastAnimation.*;

/**
 * Renders Sulan's Celadon Feather Blade in both first-person and third-person views:
 * - Near (<= 14m): fengren_core + 3 individually articulated feather plates + spine wind stream + silk ribbons.
 * - Mid (14..28m): fengren_mid merged LOD (preserves hollow spine cutout).
 * - Far (> 28m): fengren_far simplified LOD (preserves hollow spine cutout).
 */
public final class SulanBladeDetails {
    private static final Identifier CORE_ID = Identifier.fromNamespaceAndPath("myriad", "fengren_core");
    private static final Identifier MID_ID = Identifier.fromNamespaceAndPath("myriad", "fengren_mid");
    private static final Identifier FAR_ID = Identifier.fromNamespaceAndPath("myriad", "fengren_far");
    private static final Identifier[] FEATHER_IDS = {
            Identifier.fromNamespaceAndPath("myriad", "fengren_feather_0"),
            Identifier.fromNamespaceAndPath("myriad", "fengren_feather_1"),
            Identifier.fromNamespaceAndPath("myriad", "fengren_feather_2")
    };

    private SulanBladeDetails() {}

    public static void submit(
            Player p, ItemStack source, PoseStack stack, SubmitNodeCollector out, int light,
            Matrix4f itemPose, WindHandMotion motion, SulanMotion.Frame frame,
            double now, boolean firstPerson, boolean left, boolean offhandOccupied, double distance) {
        boolean near = firstPerson || distance <= 14.0;
        var baseStack = source.copy();
        baseStack.set(DataComponents.ITEM_MODEL, near ? CORE_ID : (distance > 28.0 ? FAR_ID : MID_ID));

        stack.pushPose();
        try {
            stack.mulPose(itemPose);
            ClientItemRenderer.submit(p, baseStack, ItemDisplayContext.NONE, stack, out, light);
        } finally {
            stack.popPose();
        }

        if (near) {
            float offScale = offhandOccupied ? 0.55f : 1.0f;
            for (int i = 0; i < 3; i++) {
                Matrix4f featherLocal = featherTransform(i, motion, frame, now, firstPerson, offScale);
                Matrix4f worldPose = new Matrix4f(itemPose).mul(featherLocal);
                var fStack = source.copy();
                fStack.set(DataComponents.ITEM_MODEL, FEATHER_IDS[i]);
                stack.pushPose();
                try {
                    stack.mulPose(worldPose);
                    ClientItemRenderer.submit(p, fStack, ItemDisplayContext.NONE, stack, out, light);
                } finally {
                    stack.popPose();
                }
            }
        }

        // Flowing spine wind filament + twin celadon pommel ribbons
        int quality = LobbyClient.reducedMotion() ? 0 : ClientPreferences.Option.SULAN_QUALITY.value();
        var quads = new ArrayList<Quad>();
        double scale = Math.max(0.25, itemPose.getScale(new Vector3f()).x);
        if (distance <= 28.0) {
            addHollowSpineStream(quads, itemPose, now, scale, quality);
        }
        if (distance <= 24.0) {
            addPommelRibbons(quads, itemPose, frame, now, scale, firstPerson, left, quality);
        }
        if (!quads.isEmpty()) {
            AttackTrailRenderer.submit(stack, out, quads);
        }
    }

    /**
     * Computes local blade-space detachment offset/rotation for feather i (0=upper/long, 1=mid, 2=lower/short).
     * Identity at rest so feathers nest flush along the celadon spine; peels outward sequentially on cast/emotes.
     */
    public static Matrix4f featherTransform(
            int idx, WindHandMotion motion, SulanMotion.Frame frame,
            double now, boolean firstPerson, float offScale) {
        float peel = 0f;
        float spreadX = 0f, liftY = 0f, fanZ = 0f, rotZ = 0f, rotY = 0f;
        float stagger = idx * 0.16f;

        if (firstPerson && motion != null && motion.hasSkill(now)) {
            int ab = motion.ability(now);
            int sig = motion.signal(now);
            int stage = motion.stage(now);
            double age = now - motion.skillStart();
            if (sig == WINDUP) {
                // R-A / Q recast windup: tuck wings tightly inward to build spring tension
                float p = (float) motion.chargeProgress(now);
                spreadX = (ab == 6 ? 0.045f : 0.03f) * p;
                liftY = -0.05f * p;
                fanZ = ab == 6 ? -(idx - 1) * 0.03f * p : 0f;
                rotZ = -(ab == 6 ? 0.18f : 0.14f) * p * (idx + 1);
            } else if (inMotion(sig)) {
                if (ab == 2) {
                    // Q 3-stage articulation: 1=压刃 (streamlined), 2=翻腕 (brisk lateral fan), 3=交翼 (full twin-wing split)
                    if (stage == 3) {
                        spreadX = (-0.21f - idx * 0.04f) * offScale;
                        liftY = (0.14f - idx * 0.06f);
                        fanZ = (idx - 1) * 0.14f * offScale;
                        rotZ = 0.50f * (1f + idx * 0.14f);
                        rotY = (idx - 1) * 0.40f;
                    } else if (stage == 2) {
                        spreadX = -0.13f * (1f + idx * 0.20f) * offScale;
                        liftY = -0.04f * idx;
                        fanZ = (idx - 1) * 0.095f * offScale;
                        rotZ = 0.34f * (1f + idx * 0.16f);
                        rotY = (idx - 1) * 0.32f;
                    } else {
                        peel = 0.65f;
                        spreadX = -0.075f * peel * (1f + idx * 0.22f) * offScale;
                        liftY = -0.06f * peel * (idx + 1);
                        fanZ = (idx - 1) * 0.045f * peel * offScale;
                        rotZ = 0.22f * peel * (1f + idx * 0.18f);
                    }
                } else {
                    // R-A turn dash: wide spread-wings fan
                    peel = 1.0f;
                    spreadX = -0.15f * peel * (1f + idx * 0.25f) * offScale;
                    liftY = -0.06f * peel * (idx + 1);
                    fanZ = (idx - 1) * 0.105f * peel * offScale;
                    rotZ = 0.38f * peel * (1f + idx * 0.20f);
                    rotY = (idx - 1) * 0.24f;
                }
            } else if (sig == DASH_STOP) {
                float env = (float) Math.clamp(1.0 - age / 7.5, 0.0, 1.0);
                if (ab == 6) {
                    // R-A final-eye finish: brief twin-wing settle back into spine
                    spreadX = -0.14f * env * (1f + idx * 0.20f) * offScale;
                    liftY = 0.08f * env * (1.2f - idx * 0.25f);
                    fanZ = (idx - 1) * 0.09f * env * offScale;
                    rotZ = 0.30f * env;
                } else if (ab == 2 && stage >= 2) {
                    float scale = stage == 3 ? 1.0f : 0.65f;
                    spreadX = -0.12f * scale * env * offScale;
                    fanZ = (idx - 1) * 0.08f * scale * env * offScale;
                    rotZ = 0.28f * scale * env;
                }
            } else if (sig == CAST) {
                float env = (float) Math.sin(Math.clamp(age / 7.0, 0, 1) * Math.PI);
                if (ab == 3) {
                    // W: sequential feather peel forward along throw line
                    float seq = (float) Math.clamp((age - idx * 0.55) / 2.2, 0, 1) * env;
                    spreadX = -0.08f * seq * offScale;
                    liftY = 0.22f * seq * (1.2f - idx * 0.2f);
                    fanZ = -0.08f * seq;
                    rotZ = 0.30f * seq;
                } else if (ab == 4) {
                    // E-A Wind Wall: fan horizontally into vertical porcelain screen
                    spreadX = (-0.16f + idx * 0.14f) * env * offScale;
                    liftY = (0.06f - idx * 0.05f) * env;
                    fanZ = (idx - 1) * 0.12f * env * offScale;
                    rotY = (idx - 1) * 0.35f * env;
                } else if (ab == 5) {
                    // E-B Returning Blade: fling out then reel back into spine
                    spreadX = -0.14f * env * offScale;
                    liftY = 0.16f * env;
                    rotZ = 0.42f * env;
                } else if (ab == 7) {
                    if (stage >= 1) {
                        // R-B collapse: pull flared feathers cleanly inward to reassemble into the blade
                        float converge = (float) Math.clamp(1.0 - age / 5.5, 0.0, 1.0);
                        double a = -age * 0.72 + idx * (Math.PI * 2 / 3);
                        spreadX = (float) (Math.cos(a) * 0.20 * converge * offScale);
                        fanZ = (float) (Math.sin(a) * 0.15 * converge * offScale);
                        liftY = 0.10f * converge;
                        rotY = (float) a * converge;
                        rotZ = -0.24f * converge;
                    } else {
                        // R-B open: spin & flare feathers outward
                        double a = age * 0.62 + idx * (Math.PI * 2 / 3);
                        spreadX = (float) (Math.cos(a) * 0.17 * env * offScale);
                        fanZ = (float) (Math.sin(a) * 0.13 * env * offScale);
                        liftY = 0.09f * env;
                        rotY = (float) a * env;
                        rotZ = 0.28f * env;
                    }
                }
            }
        } else if (firstPerson && motion != null && motion.combo() >= 0
                && now >= motion.attackStart() && now < motion.attackStart() + motion.recovery()) {
            double age = now - motion.attackStart();
            float cutEnv = (float) Math.sin(Math.clamp((age - WindHandMotion.CUT_FROM) / (WindHandMotion.CUT_TO - WindHandMotion.CUT_FROM + 1.5), 0, 1) * Math.PI);
            spreadX = -0.055f * cutEnv * (1f + idx * 0.18f);
            rotZ = 0.14f * cutEnv;
        } else if (!firstPerson && frame != null && frame.combat()) {
            float w = frame.weight();
            float age = frame.age();
            switch (frame.cue()) {
                case WINDUP -> {
                    spreadX = 0.04f * w;
                    liftY = -0.05f * w;
                    rotZ = -0.16f * w * (idx + 1);
                }
                case DASH2 -> {
                    spreadX = -0.12f * w * offScale;
                    fanZ = (idx - 1) * 0.09f * w * offScale;
                    rotZ = 0.32f * w;
                    rotY = (idx - 1) * 0.28f * w;
                }
                case DASH3, ULT_DASH -> {
                    spreadX = -0.18f * w * offScale;
                    liftY = (0.10f - idx * 0.05f) * w;
                    fanZ = (idx - 1) * 0.13f * w * offScale;
                    rotZ = 0.44f * w;
                    rotY = (idx - 1) * 0.34f * w;
                }
                case DOMAIN -> {
                    double a = age * 0.55 + idx * (Math.PI * 2 / 3);
                    spreadX = (float) (Math.cos(a) * 0.16 * w * offScale);
                    fanZ = (float) (Math.sin(a) * 0.12 * w * offScale);
                    rotY = (float) a * w;
                }
                case DOMAIN_COLLAPSE -> {
                    float converge = Math.clamp(1.0f - age / 7.0f, 0f, 1f);
                    double a = -age * 0.65 + idx * (Math.PI * 2 / 3);
                    spreadX = (float) (Math.cos(a) * 0.18 * converge * offScale);
                    fanZ = (float) (Math.sin(a) * 0.13 * converge * offScale);
                    rotY = (float) a * converge;
                }
                default -> {}
            }
        } else if (frame != null && frame.showcase()) {
            float w = frame.weight();
            float age = frame.age();
            if (frame.cue() == SulanMotion.Cue.INSPECT) {
                // Inspect: spin & toss-catch 3 feathers in a smooth arc (narrowed if offhand holds an item)
                double orb = age * 0.24 + idx * (Math.PI * 2 / 3);
                spreadX = (float) (Math.cos(orb) * 0.16 * w * offScale);
                liftY = (float) ((0.14 + 0.07 * Math.sin(orb * 2)) * w * offScale);
                fanZ = (float) (Math.sin(orb) * 0.10 * w * offScale);
                rotZ = (float) (0.45 * Math.sin(orb) * w * offScale);
            } else if (frame.cue() == SulanMotion.Cue.IDLE_WIND) {
                // Idle breeze test: gentle breathing feather hover
                float breathe = (float) Math.sin(age * 0.16 - stagger * 4) * w;
                spreadX = (-0.045f - 0.02f * breathe) * w * offScale;
                liftY = 0.03f * breathe;
                rotZ = 0.10f * w;
            } else if (frame.cue() == SulanMotion.Cue.SPAWN || frame.cue() == SulanMotion.Cue.VICTORY) {
                // Spawn / Victory: three feathers converge from wide orbit smoothly back into the blade!
                float converge = 1.0f - Math.clamp(age / 18.0f, 0f, 1f);
                double orb = age * 0.28 + idx * (Math.PI * 2 / 3);
                spreadX = (float) (Math.cos(orb) * 0.24 * converge * offScale);
                liftY = (float) (0.15 * converge);
                fanZ = (float) (Math.sin(orb) * 0.16 * converge * offScale);
                rotZ = 0.35f * converge;
            }
        }

        // Pivot around each feather's anchor along the rear celadon spine (model coords: (x-8)/16, (y-8)/16, 0)
        float px = -0.14f;
        float py = switch (idx) {
            case 0 -> 0.85f;
            case 1 -> 0.56f;
            default -> 0.34f;
        };
        Matrix4f m = new Matrix4f();
        if (spreadX != 0 || liftY != 0 || fanZ != 0 || rotZ != 0 || rotY != 0) {
            m.translate(px + spreadX, py + liftY, fanZ)
                    .rotateY(rotY)
                    .rotateZ(rotZ)
                    .translate(-px, -py, 0);
        }
        return m;
    }

    /** Delicate pale-jade airflow line gliding inside the hollow spine cutout. */
    private static void addHollowSpineStream(List<Quad> quads, Matrix4f item, double now, double scale, int quality) {
        int segs = quality == 0 ? 1 : (quality == 1 ? 2 : 4);
        Vec3 prev = at(item, 0.01f, 0.34f, 0f);
        Vec3 across = at(item, 0.04f, 0.34f, 0f).subtract(prev).normalize().scale(0.013 * scale);
        for (int i = 1; i <= segs; i++) {
            float u = i / (float) segs;
            float sway = (float) Math.sin(now * 0.34 - u * 4.2) * 0.014f;
            Vec3 next = at(item, 0.01f + sway, 0.34f + u * 0.52f, 0f);
            float alpha = (0.48f + 0.25f * (float) Math.sin(now * 0.25 + u * 3.1)) * (1.0f - Math.abs(u - 0.5f));
            strip(quads, prev, next, across, 0xC8FFF0, alpha);
            prev = next;
        }
    }

    /** Twin celadon silk ribbons hanging from the jade pommel bead, 4-tier segment scaling. */
    private static void addPommelRibbons(
            List<Quad> quads, Matrix4f item, SulanMotion.Frame frame,
            double now, double scale, boolean firstPerson, boolean left, int quality) {
        int segs = Math.min(7, 1 + 2 * quality);
        Vec3 down = new Vec3(0, firstPerson ? -1 : 1, 0);
        Vec3 axis = at(item, 0, 1, 0).subtract(at(item, 0, 0, 0)).normalize();
        float speed = frame == null ? 0f : frame.speed();
        float lag = frame == null ? 0f : frame.ribbonLag();
        int sign = left ? -1 : 1;

        for (int s : new int[]{-1, 1}) {
            Vec3 node = at(item, s * 0.018f, -0.43f, 0f);
            Vec3 out = at(item, s * 0.08f, -0.43f, 0f).subtract(at(item, 0, -0.43f, 0f)).normalize();
            double totalLen = scale * (s < 0 ? 0.38 : 0.30);
            for (int i = 1; i <= segs; i++) {
                double u = (double) i / segs;
                double phase = now * 0.24 - i * 0.58 + s * 1.1;
                double wave = (0.14 + speed * 0.32) * Math.sin(phase) + lag * 0.35 * sign;
                Vec3 dir = down.add(axis.scale(-0.35 - speed * 0.65))
                        .add(out.scale(0.28 + wave * s))
                        .add(axis.cross(out).scale(0.18 * Math.cos(phase)));
                Vec3 end = node.add(dir.normalize().scale(totalLen / segs));
                Vec3 across = out.cross(dir);
                if (across.lengthSqr() < 1e-5) across = dir.cross(new Vec3(0, 0, 1));
                across = across.normalize().scale(scale * (0.019 - 0.008 * u));
                int color = i == 1 ? 0x287C77 : (u < 0.65 ? 0x8BDAC5 : 0xF1F5EA);
                strip(quads, node, end, across, color, (float) (0.94 - 0.16 * u));
                node = end;
            }
        }
    }

    private static Vec3 at(Matrix4f m, float x, float y, float z) {
        var v = m.transformPosition(new Vector3f(x, y, z));
        return new Vec3(v.x, v.y, v.z);
    }

    private static void strip(List<Quad> q, Vec3 a, Vec3 b, Vec3 v, int color, float alpha) {
        q.add(new Quad(a.subtract(v), b.subtract(v), b.add(v), a.add(v), color, alpha, 0, false, 0.46f, 0.54f, 0.46f, 0.54f));
        q.add(new Quad(a.add(v), b.add(v), b.subtract(v), a.subtract(v), color, alpha, 0, true, 0.46f, 0.54f, 0.46f, 0.54f));
    }
}
