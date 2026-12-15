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
 * - Boomerang in-flight detachment: renders ONLY fengren_core (no feathers, even at mid/far LOD).
 * - W Spirit Wind Throw: peels the 3 feathers forward sequentially, exposing the hollow core, then recondenses cleanly.
 * - Passive charge/ready feedback: fills the hollow spine stream from root to tip and lightly flares feathers when ready.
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

    public static boolean feathersDetached(WindHandMotion motion, SulanMotion.Frame frame, double now, boolean firstPerson) {
        if (firstPerson && motion != null && motion.boomerangDetached(now)) return true;
        if (!firstPerson && frame != null && frame.feathersDetached()) return true;
        return false;
    }

    /** True when feather plate idx should be rendered on the held celadon core at this sample time. */
    public static boolean featherVisible(int idx, WindHandMotion motion, SulanMotion.Frame frame,
                                         double now, boolean firstPerson) {
        if (feathersDetached(motion, frame, now, firstPerson)) return false;
        // W Spirit Wind Throw: sequentially peel each feather off the core, then rapidly recondense.
        double throwAge = -1.0;
        if (firstPerson && motion != null && motion.hasSkill(now)
                && motion.ability(now) == 3 && motion.signal(now) == CAST) {
            throwAge = now - motion.skillStart();
        } else if (!firstPerson && frame != null && frame.cue() == SulanMotion.Cue.THROW) {
            throwAge = frame.age();
        }
        if (throwAge >= 0.0) {
            double detachAt = 2.45 + idx * 0.35;
            double recondenseAt = 4.35 + idx * 0.30;
            if (throwAge > detachAt && throwAge < recondenseAt) return false;
        }
        return true;
    }

    public static void submit(
            Player p, ItemStack source, PoseStack stack, SubmitNodeCollector out, int light,
            Matrix4f itemPose, WindHandMotion motion, SulanMotion.Frame frame,
            double now, boolean firstPerson, boolean left, boolean offhandOccupied, double distance) {
        boolean detached = feathersDetached(motion, frame, now, firstPerson);
        boolean near = firstPerson || distance <= 14.0 || detached;
        var baseStack = source.copy();
        baseStack.set(DataComponents.ITEM_MODEL, near ? CORE_ID : (distance > 28.0 ? FAR_ID : MID_ID));

        stack.pushPose();
        try {
            stack.mulPose(itemPose);
            ClientItemRenderer.submit(p, baseStack, ItemDisplayContext.NONE, stack, out, light);
        } finally {
            stack.popPose();
        }

        if (near && !detached) {
            float offScale = offhandOccupied ? 0.55f : 1.0f;
            for (int i = 0; i < 3; i++) {
                if (!featherVisible(i, motion, frame, now, firstPerson)) continue;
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

        int quality = LobbyClient.reducedMotion() ? 0 : ClientPreferences.Option.SULAN_QUALITY.value();
        boolean boosted = firstPerson
                ? (motion != null && motion.boomerangBoosted(now))
                : (frame != null && frame.boomerangBoosted());
        float paCharge = frame == null ? 0f : frame.passiveCharge();
        boolean passiveReady = frame != null && frame.passiveReady();

        var quads = new ArrayList<Quad>();
        double scale = Math.max(0.25, itemPose.getScale(new Vector3f()).x);
        if (distance <= 28.0) {
            addHollowSpineStream(quads, itemPose, now, scale, quality, paCharge, passiveReady, boosted, detached);
        }
        if (firstPerson && (passiveReady || boosted) && quality > 0) {
            addTipFilaments(quads, itemPose, now, scale, boosted);
        }
        if (distance <= 24.0) {
            addPommelRibbons(quads, itemPose, frame, now, scale, firstPerson, left, quality);
        }
        if (!quads.isEmpty()) {
            AttackTrailRenderer.submit(stack, out, quads);
        }
    }

    /**
     * Computes local blade-space detachment offset/rotation/scale for feather i (0=upper/long, 1=mid, 2=lower/short).
     * Identity at rest when no passive/domain/skill overlay is active; narrowed cleanly by offScale when offhand holds an item.
     */
    public static Matrix4f featherTransform(
            int idx, WindHandMotion motion, SulanMotion.Frame frame,
            double now, boolean firstPerson, float offScale) {
        float spreadX = 0f, liftY = 0f, fanZ = 0f, rotZ = 0f, rotY = 0f;
        float featherScale = 1f;
        float stagger = idx * 0.16f;

        if (firstPerson && motion != null && motion.hasSkill(now)) {
            int ab = motion.ability(now);
            int sig = motion.signal(now);
            int stage = motion.stage(now);
            double age = now - motion.skillStart();
            if (sig == BOOMERANG_CATCH) {
                // Crisp snap-in from outer front orbit back onto the spine!
                float converge = (float) Math.clamp(1.0 - age / 3.6, 0.0, 1.0);
                float ease = converge * converge;
                spreadX = (-0.30f - idx * 0.05f) * ease * offScale;
                liftY = (0.24f - idx * 0.04f) * ease;
                fanZ = (idx - 1) * 0.15f * ease * offScale;
                rotZ = 0.52f * ease;
                rotY = (idx - 1) * 0.35f * ease;
            } else if (sig == BOOMERANG_DISSIPATE) {
                // Recondense directly in-place on the spine (no fake incoming catch arc!).
                float grow = (float) Math.clamp((age - idx * 0.45) / 3.2, 0.08, 1.0);
                featherScale = grow;
                spreadX = -0.015f * (1f - grow) * offScale;
            } else if (sig == WINDUP) {
                float p = (float) motion.chargeProgress(now);
                spreadX = (ab == 6 ? 0.045f : 0.03f) * p;
                liftY = -0.05f * p;
                fanZ = ab == 6 ? -(idx - 1) * 0.03f * p : 0f;
                rotZ = -(ab == 6 ? 0.18f : 0.14f) * p * (idx + 1);
            } else if (inMotion(sig)) {
                if (ab == 2) {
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
                        spreadX = -0.055f * (1f + idx * 0.20f) * offScale;
                        liftY = -0.045f * (idx + 1);
                        fanZ = (idx - 1) * 0.035f * offScale;
                        rotZ = 0.16f * (1f + idx * 0.16f);
                    }
                } else {
                    spreadX = -0.15f * (1f + idx * 0.24f) * offScale;
                    liftY = -0.06f * (idx + 1);
                    fanZ = (idx - 1) * 0.105f * offScale;
                    rotZ = 0.38f * (1f + idx * 0.20f);
                    rotY = (idx - 1) * 0.24f;
                }
            } else if (sig == DASH_STOP) {
                float env = (float) Math.clamp(1.0 - age / 7.5, 0.0, 1.0);
                if (ab == 6) {
                    float mult = stage >= 1 ? 1.0f : 0.45f;
                    spreadX = -0.14f * mult * env * (1f + idx * 0.18f) * offScale;
                    liftY = 0.07f * mult * env * (1.2f - idx * 0.25f);
                    fanZ = (idx - 1) * 0.085f * mult * env * offScale;
                    rotZ = 0.28f * mult * env;
                } else if (ab == 2 && stage >= 2) {
                    float scale = stage == 3 ? 1.0f : 0.65f;
                    spreadX = -0.12f * scale * env * offScale;
                    fanZ = (idx - 1) * 0.08f * scale * env * offScale;
                    rotZ = 0.28f * scale * env;
                }
            } else if (sig == CAST) {
                if (ab == 3) {
                    // W: sequential forward peel off the tip, then rapid recondensation along the spine.
                    double detachStart = 1.15 + idx * 0.35;
                    double detachEnd = 2.45 + idx * 0.35;
                    double reconStart = 4.35 + idx * 0.30;
                    double reconEnd = 7.40 + idx * 0.30;
                    if (age >= detachStart && age <= detachEnd) {
                        float u = (float) Math.clamp((age - detachStart) / (detachEnd - detachStart), 0, 1);
                        float u2 = u * u;
                        spreadX = -0.10f * u2 * offScale;
                        liftY = 0.52f * u2 * (1.15f - idx * 0.15f);
                        fanZ = -0.06f * u2 * offScale;
                        rotZ = 0.35f * u;
                        featherScale = 1.0f - 0.55f * u2;
                    } else if (age >= reconStart && age <= reconEnd) {
                        float u = (float) Math.clamp((age - reconStart) / (reconEnd - reconStart), 0, 1);
                        float inv = 1f - u;
                        spreadX = -0.12f * inv * inv * offScale;
                        liftY = -0.14f * inv;
                        rotZ = 0.24f * inv;
                        featherScale = 0.25f + 0.75f * u;
                    }
                } else if (ab == 4) {
                    // E-A Wind Wall: brief horizontal fan synced with the sweeping screen pull.
                    float env = (float) Math.sin(Math.clamp((age - 1.1) / 4.2, 0, 1) * Math.PI);
                    spreadX = (-0.17f + idx * 0.14f) * env * offScale;
                    liftY = (0.05f - idx * 0.04f) * env;
                    fanZ = (idx - 1) * 0.13f * env * offScale;
                    rotY = (idx - 1) * 0.36f * env;
                } else if (ab == 5) {
                    // E-B release moment before full detachment at age >= 1.5
                    float u = (float) Math.clamp(age / 1.5, 0, 1);
                    spreadX = -0.22f * u * u * offScale;
                    liftY = 0.24f * u * u;
                    rotZ = 0.50f * u;
                } else if (ab == 7) {
                    if (stage >= 1) {
                        // R-B collapse: brief flare out -> crisp centripetal snap inward.
                        float flare = (float) Math.clamp(age / 1.6, 0, 1);
                        float converge = age < 1.6 ? flare : (float) Math.clamp(1.0 - (age - 1.6) / 3.8, 0.0, 1.0);
                        double a = -age * 0.72 + idx * (Math.PI * 2 / 3);
                        spreadX = (float) (Math.cos(a) * 0.21 * converge * offScale);
                        fanZ = (float) (Math.sin(a) * 0.15 * converge * offScale);
                        liftY = 0.09f * converge;
                        rotY = (float) a * converge;
                        rotZ = -0.26f * converge;
                    } else {
                        float env = (float) Math.sin(Math.clamp((age - 0.6) / 6.2, 0, 1) * Math.PI);
                        double a = age * 0.62 + idx * (Math.PI * 2 / 3);
                        spreadX = (float) (Math.cos(a) * 0.18 * env * offScale);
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
            float cutEnv = (float) Math.sin(Math.clamp((age - WindHandMotion.CUT_FROM)
                    / (WindHandMotion.CUT_TO - WindHandMotion.CUT_FROM + 1.4), 0, 1) * Math.PI);
            float empBoost = motion.empoweredKind() > 0 ? 2.15f : 1.0f;
            spreadX = -0.055f * empBoost * cutEnv * (1f + idx * 0.18f) * offScale;
            fanZ = motion.empoweredKind() > 0 ? (idx - 1) * 0.055f * cutEnv * offScale : 0f;
            rotZ = 0.15f * empBoost * cutEnv;
        } else if (!firstPerson && frame != null && frame.combat()) {
            float w = frame.weight();
            float age = frame.age();
            switch (frame.cue()) {
                case EMPOWER_PA, EMPOWER_PB -> {
                    spreadX = -0.11f * w * (1f + idx * 0.15f) * offScale;
                    fanZ = (idx - 1) * 0.06f * w * offScale;
                    rotZ = 0.28f * w;
                }
                case THROW -> {
                    double detachStart = 1.15 + idx * 0.35;
                    double detachEnd = 2.45 + idx * 0.35;
                    double reconStart = 4.35 + idx * 0.30;
                    double reconEnd = 7.40 + idx * 0.30;
                    if (age >= detachStart && age <= detachEnd) {
                        float u = (float) Math.clamp((age - detachStart) / (detachEnd - detachStart), 0, 1);
                        spreadX = -0.10f * u * u * offScale;
                        liftY = 0.48f * u * u;
                        featherScale = 1.0f - 0.50f * u * u;
                    } else if (age >= reconStart && age <= reconEnd) {
                        float u = (float) Math.clamp((age - reconStart) / (reconEnd - reconStart), 0, 1);
                        spreadX = -0.10f * (1 - u) * offScale;
                        featherScale = 0.25f + 0.75f * u;
                    }
                }
                case WALL -> {
                    spreadX = (-0.15f + idx * 0.13f) * w * offScale;
                    fanZ = (idx - 1) * 0.11f * w * offScale;
                    rotY = (idx - 1) * 0.32f * w;
                }
                case BOOMERANG_CATCH -> {
                    float converge = Math.clamp(1.0f - age / 4.0f, 0f, 1f);
                    spreadX = -0.26f * converge * converge * offScale;
                    liftY = 0.20f * converge * converge;
                    rotZ = 0.44f * converge;
                }
                case BOOMERANG_DISSIPATE -> {
                    float grow = Math.clamp((age - idx * 0.45f) / 3.2f, 0.08f, 1.0f);
                    featherScale = grow;
                }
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
                double orb = age * 0.24 + idx * (Math.PI * 2 / 3);
                spreadX = (float) (Math.cos(orb) * 0.16 * w * offScale);
                liftY = (float) ((0.14 + 0.07 * Math.sin(orb * 2)) * w * offScale);
                fanZ = (float) (Math.sin(orb) * 0.10 * w * offScale);
                rotZ = (float) (0.45 * Math.sin(orb) * w * offScale);
            } else if (frame.cue() == SulanMotion.Cue.IDLE_WIND) {
                float breathe = (float) Math.sin(age * 0.16 - stagger * 4) * w;
                spreadX = (-0.045f - 0.02f * breathe) * w * offScale;
                liftY = 0.03f * breathe;
                rotZ = 0.10f * w;
            } else if (frame.cue() == SulanMotion.Cue.SPAWN || frame.cue() == SulanMotion.Cue.VICTORY) {
                float converge = 1.0f - Math.clamp(age / 18.0f, 0f, 1f);
                double orb = age * 0.28 + idx * (Math.PI * 2 / 3);
                spreadX = (float) (Math.cos(orb) * 0.24 * converge * offScale);
                liftY = (float) (0.15 * converge);
                fanZ = (float) (Math.sin(orb) * 0.16 * converge * offScale);
                rotZ = 0.35f * converge;
            }
        } else if (firstPerson && frame != null) {
            // Subtle first-person idle/run readiness cues (no crosshair intrusion, respects offhand narrowing).
            if (frame.domainActive()) {
                float hover = (float) Math.sin(now * 0.22 - stagger * 3.5);
                spreadX = (-0.048f - 0.014f * hover) * offScale;
                liftY = 0.022f * hover;
                fanZ = (idx - 1) * 0.024f * offScale;
                rotZ = 0.11f;
            } else if (frame.passiveReady()) {
                float pulse = (float) Math.sin(now * 0.28 + idx * 1.1);
                spreadX = (-0.068f - idx * 0.016f - 0.010f * pulse) * offScale;
                liftY = (0.030f - idx * 0.008f + 0.012f * pulse) * offScale;
                fanZ = (idx - 1) * 0.024f * offScale;
                rotZ = 0.19f + 0.03f * pulse;
            }
        }

        // Pivot around each feather's anchor along the rear celadon spine.
        float px = -0.14f;
        float py = switch (idx) {
            case 0 -> 0.85f;
            case 1 -> 0.56f;
            default -> 0.34f;
        };
        Matrix4f m = new Matrix4f();
        if (spreadX != 0 || liftY != 0 || fanZ != 0 || rotZ != 0 || rotY != 0 || featherScale != 1f) {
            m.translate(px + spreadX, py + liftY, fanZ)
                    .rotateY(rotY)
                    .rotateZ(rotZ)
                    .scale(featherScale)
                    .translate(-px, -py, 0);
        }
        return m;
    }

    /** Flowing jade airflow inside the hollow spine cutout, scaling smoothly with PA charge, readiness, & bare-core recall. */
    private static void addHollowSpineStream(
            List<Quad> quads, Matrix4f item, double now, double scale, int quality,
            float paCharge, boolean passiveReady, boolean boosted, boolean detached) {
        int segs = quality == 0 ? 1 : (quality == 1 ? 2 : 4);
        float fill = boosted || detached || passiveReady ? 1.0f : Math.max(0.28f, paCharge);
        float span = (detached ? 0.72f : 0.56f) * fill;
        double width = (boosted ? 0.032 : (passiveReady || detached ? 0.026 : 0.013 + 0.010 * paCharge)) * scale;
        int color = boosted ? 0x55FFE0 : (detached ? 0x72FFE6 : (passiveReady ? 0x86FFF0 : 0xC8FFF0));
        float boostAlpha = boosted ? 1.45f : (passiveReady || detached ? 1.30f : (0.65f + 0.55f * paCharge));
        Vec3 prev = at(item, 0.01f, 0.30f, 0f);
        Vec3 across = at(item, 0.04f, 0.30f, 0f).subtract(prev).normalize().scale(width);
        for (int i = 1; i <= segs; i++) {
            float u = i / (float) segs;
            float sway = (float) Math.sin(now * (boosted ? 0.58 : 0.34) - u * 4.2) * (boosted ? 0.026f : 0.016f);
            Vec3 next = at(item, 0.01f + sway, 0.30f + u * span, 0f);
            float alpha = Math.clamp((0.52f + 0.24f * (float) Math.sin(now * 0.25 + u * 3.1))
                    * (1.0f - Math.abs(u - 0.5f) * 0.75f) * boostAlpha, 0f, 0.98f);
            strip(quads, prev, next, across, color, alpha);
            prev = next;
        }
        // Highlight empty rear feather sockets during boomerang flight so the bare-core recall state reads unmistakably.
        if (detached && quality > 0) {
            float phase = (float) (now * (boosted ? 0.65 : 0.38));
            Vec3 s0 = at(item, -0.14f, 0.28f, 0.02f * (float) Math.sin(phase));
            Vec3 s1 = at(item, -0.15f, 0.68f, -0.025f * (float) Math.cos(phase));
            Vec3 s2 = at(item, -0.12f, 1.08f, 0.02f * (float) Math.sin(phase + 1.4));
            strip(quads, s0, s1, across.scale(0.72), boosted ? 0xEEFFF9 : 0x8CFFE8, boosted ? 0.94f : 0.78f);
            strip(quads, s1, s2, across.scale(0.62), boosted ? 0x62FFE0 : 0xC8FFF5, boosted ? 0.90f : 0.72f);
        } else if (passiveReady && quality > 0) {
            Vec3 p0 = at(item, -0.14f, 0.34f, 0f);
            Vec3 p1 = at(item, -0.14f, 0.96f, 0f);
            strip(quads, p0, p1, across.scale(0.55), 0xE6FFF8, 0.76f);
        }
    }

    /** Delicate tip air-wisps signaling passive readiness or borrowed-wind resonance without crossing the reticle. */
    private static void addTipFilaments(List<Quad> quads, Matrix4f item, double now, double scale, boolean boosted) {
        Vec3 tip = at(item, 0.14f, 1.42f, 0f);
        Vec3 axis = at(item, 0.17f, 1.56f, 0f).subtract(tip).normalize();
        Vec3 side = at(item, 0.24f, 1.42f, 0f).subtract(tip).normalize();
        double len = (boosted ? 0.26 : 0.22) * scale;
        double wave = Math.sin(now * (boosted ? 0.62 : 0.36)) * 0.032 * scale;
        Vec3 end = tip.add(axis.scale(len)).add(side.scale(wave));
        Vec3 across = side.scale((boosted ? 0.018 : 0.014) * scale);
        strip(quads, tip, end, across, boosted ? 0x55FFE0 : 0x9EFFF2, boosted ? 0.94f : 0.82f);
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
