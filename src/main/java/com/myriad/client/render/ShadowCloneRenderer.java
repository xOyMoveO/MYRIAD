package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.ShadowClonesClientState;
import com.myriad.client.state.ShadowClonesClientState.LiveClone;
import com.myriad.network.payload.ShadowClonesPayload;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.phys.Vec3;

/**
 * Renders Yingxiao's shadow clones as translucent ghostly player entities using the owner's actual player skin.
 * Purely visual (no hitbox/entity side effects) and strictly driven by fog-of-war-filtered server snapshots.
 */
public final class ShadowCloneRenderer {
    private static final int CLONE_LIGHT = 0x00D000D0;
    private static final float PLAYER_SCALE = 0.9375f;
    private static final float DEG = Mth.DEG_TO_RAD;

    // 2 skin widths (normal/slim) x 3 clone stances (regular/ultimate/remnant) — avoids shared-ModelPart mutation.
    private static final ModelPart[][] BAKED_ROOTS = new ModelPart[2][3];

    private ShadowCloneRenderer() {}

    /** The player's own newly created double can be exactly at the lens after breaking stealth. */
    private static float silhouette(double dx,double dy,double dz) {
        double vertical=Math.clamp(-dy,0,1.93)+dy;
        double distance=Math.sqrt(dx*dx+dz*dz+vertical*vertical);
        double t=Math.clamp((distance-.42)/.58,0,1);
        return (float)(t*t*(3-2*t));
    }

    public static void collectSubmits(LevelRenderContext context) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || !ClientDataHolder.modEnabled()) return;
        Vec3 cameraPos = context.levelState().cameraRenderState.pos;
        if (cameraPos == null) return;

        float partial = context.levelState().worldPartialTicks;
        long now = level.getGameTime();
        List<LiveClone> clones = ShadowClonesClientState.activeClones(now, partial);
        if (clones.isEmpty()) return;

        PoseStack poseStack = context.poseStack();
        SubmitNodeCollector collector = context.submitNodeCollector();
        boolean reduced = LobbyClient.reducedMotion();
        double timeSec = (now + partial) / 20.0;

        for (LiveClone clone : clones) {
            double dx = clone.x() - cameraPos.x;
            double dy = clone.y() - cameraPos.y;
            double dz = clone.z() - cameraPos.z;
            if (dx * dx + dy * dy + dz * dz > 72.0 * 72.0) continue;

            PlayerSkin skin = resolveSkin(mc, level, clone);
            boolean slim = skin.model() == PlayerModelType.SLIM;
            int stance = Math.clamp(clone.kind(), 0, 2);
            ModelPart root = posedRoot(slim, stance);

            float fadeOut = Math.clamp(clone.remainingTicks() / 12.0f, 0.0f, 1.0f);
            float pulse = reduced ? 0.0f : 0.045f * Mth.sin((float) (timeSec * 4.5 + clone.id() * 1.7));
            float baseAlpha = switch (stance) {
                case ShadowClonesPayload.KIND_ULTIMATE -> 0.60f;
                case ShadowClonesPayload.KIND_REMNANT -> 0.40f;
                default -> 0.52f;
            };
            float alpha = Mth.clamp((baseAlpha + pulse) * fadeOut, 0.05f, 0.78f);
            int rgb = switch (stance) {
                case ShadowClonesPayload.KIND_ULTIMATE -> 0xBDC9E0;
                case ShadowClonesPayload.KIND_REMNANT -> 0x8590A0;
                default -> 0x99A8BE;
            };
            float view = clone.ownerId()==mc.player.getId() ? silhouette(dx,dy,dz) : 1f;
            int tint = (Math.round(alpha * view * 255.0f) << 24) | rgb;
            float hover = reduced ? 0.015f : 0.025f + 0.022f * Mth.sin((float) (timeSec * 3.4 + clone.id()));

            if (view > 0) {
                Identifier skinTex = skin.body().texturePath();
                poseStack.pushPose();
                try {
                    poseStack.translate(dx, dy + hover, dz);
                    poseStack.rotate(Axis.YP, (180.0f - clone.yawDeg()) * DEG);
                    poseStack.scale(-PLAYER_SCALE, -PLAYER_SCALE, PLAYER_SCALE);
                    poseStack.translate(0.0f, -1.501f, 0.0f);
                    collector.submitModelPart(root, poseStack, RenderTypes.entityTranslucent(skinTex),
                            CLONE_LIGHT, OverlayTexture.NO_OVERLAY, null, tint);
                } finally {
                    poseStack.popPose();
                }
            }

            // Subtle ethereal foot ring anchoring the clone's exact ground position.
            int ringAlpha = Math.round(alpha * 210.0f);
            int ringArgb = (ringAlpha << 24) | (stance == ShadowClonesPayload.KIND_ULTIMATE ? 0xDDE6F8 : 0xB8C4D4);
            double ringRadius = stance == ShadowClonesPayload.KIND_ULTIMATE ? 0.52 : 0.44;
            submitFootRing(poseStack, collector, dx, dy + 0.04, dz, ringRadius, ringArgb,
                    stance == ShadowClonesPayload.KIND_ULTIMATE ? 2.2f : 1.7f);
        }
    }

    private static PlayerSkin resolveSkin(Minecraft mc, ClientLevel level, LiveClone clone) {
        if (level.getEntity(clone.ownerId()) instanceof AbstractClientPlayer actor) {
            return actor.getSkin();
        }
        if (mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(clone.ownerUuid());
            if (info != null) {
                return info.getSkin();
            }
        }
        return DefaultPlayerSkin.get(clone.ownerUuid());
    }

    private static ModelPart posedRoot(boolean slim, int stance) {
        int slimIdx = slim ? 1 : 0;
        ModelPart cached = BAKED_ROOTS[slimIdx][stance];
        if (cached != null) return cached;

        ModelPart root = LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, slim), 64, 64).bakeRoot();
        applyAssassinStance(root, stance);
        BAKED_ROOTS[slimIdx][stance] = root;
        return root;
    }

    private static void applyAssassinStance(ModelPart root, int stance) {
        ModelPart head = root.getChild("head");
        ModelPart body = root.getChild("body");
        ModelPart rightArm = root.getChild("right_arm");
        ModelPart leftArm = root.getChild("left_arm");
        ModelPart rightLeg = root.getChild("right_leg");
        ModelPart leftLeg = root.getChild("left_leg");

        if (stance == ShadowClonesPayload.KIND_ULTIMATE) {
            // Predatory poised stance: forward lean, blades drawn back & guard arm forward.
            head.xRot = 0.08f;
            body.xRot = 0.14f;
            rightArm.xRot = -0.35f;
            rightArm.zRot = 0.18f;
            leftArm.xRot = -0.52f;
            leftArm.zRot = -0.22f;
            rightLeg.xRot = -0.18f;
            leftLeg.xRot = 0.22f;
        } else if (stance == ShadowClonesPayload.KIND_REMNANT) {
            // Fading afterimage stance: lighter step-back silhouette.
            head.xRot = 0.05f;
            body.xRot = 0.07f;
            rightArm.xRot = 0.22f;
            rightArm.zRot = 0.12f;
            leftArm.xRot = -0.24f;
            leftArm.zRot = -0.12f;
            rightLeg.xRot = 0.14f;
            leftLeg.xRot = -0.14f;
        } else {
            // Regular shadow clone: poised stealth-ready silhouette.
            head.xRot = 0.06f;
            body.xRot = 0.10f;
            rightArm.xRot = 0.26f;
            rightArm.zRot = 0.14f;
            leftArm.xRot = -0.36f;
            leftArm.zRot = -0.14f;
            rightLeg.xRot = -0.12f;
            leftLeg.xRot = 0.15f;
        }
    }

    private static void submitFootRing(
            PoseStack poseStack, SubmitNodeCollector collector,
            double cx, double cy, double cz, double radius, int argb, float lineWidth) {
        final int segments = 24;
        float[] px = new float[segments];
        float[] pz = new float[segments];
        for (int i = 0; i < segments; i++) {
            double angle = Math.TAU * i / segments;
            px[i] = (float) (cx + Math.cos(angle) * radius);
            pz[i] = (float) (cz + Math.sin(angle) * radius);
        }
        float py = (float) cy;
        collector.submitCustomGeometry(poseStack, RenderTypes.linesTranslucentNoDepthWrite(), (pose, buf) -> {
            for (int i = 0; i < segments; i++) {
                int j = (i + 1) % segments;
                line(buf, pose, px[i], py, pz[i], px[j], py, pz[j], argb, lineWidth);
            }
        });
    }

    private static void line(
            VertexConsumer buf, PoseStack.Pose pose,
            float x1, float y1, float z1, float x2, float y2, float z2, int argb, float width) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dz = z2 - z1;
        float len = Mth.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0E-5f) return;
        float nx = dx / len;
        float ny = dy / len;
        float nz = dz / len;
        buf.addVertex(pose, x1, y1, z1).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
        buf.addVertex(pose, x2, y2, z2).setColor(argb).setNormal(pose, nx, ny, nz).setLineWidth(width);
    }
}
