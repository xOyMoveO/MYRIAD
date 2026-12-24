package com.myriad.client.firstperson.ranged;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.luoxia.LuoxiaGeometry;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.LuoxiaPoseClient;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.LuoxiaBowPosePayload.Phase;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** The grip is the model origin. Both views attach the arrow nock to the deformed string serving. */
public final class LuoxiaBowView {
    private static final ItemStack[] BOWS = new ItemStack[4];
    private static Object equipOwner, equipWorld;
    private static int equipSlot = -1;
    private static HumanoidArm equipArm;
    private static double equipAt;
    private static float initialDrop;
    private static int inspectSoundStage;
    private static final Map<String,List<Quad>> ARROWS = new HashMap<>();
    private static final List<Quad> FEATHER_LIGHT = List.of(
            new Quad(new Vec3(-.024, .22, .09), new Vec3(.048, .31, .09),
                    new Vec3(.048, .33, .09), new Vec3(-.032, .24, .09), 0xFFCA7C, .80f, 0, false, .03f, .16f, .10f, .24f),
            new Quad(new Vec3(.048, .31, .09), new Vec3(.09, .39, .09),
                    new Vec3(.048, .33, .09), new Vec3(.04, .31, .09), 0xFFECCA, .85f, 0, false, .03f, .16f, .10f, .24f));
    private static final Identifier ATLAS = Identifier.parse("myriad:textures/particle/vfx/luoxia_arrow_atlas.png");
    private static final float DEG = (float)Math.PI / 180f;
    private static final List<Quad> READY_FERRULE = List.of(
            facet(.99, 1.50, 0, 0x643F70),
            facet(.75, 1.18, .025, 0xE4AD62),
            facet(.35, .72, .050, 0x865B88),
            facet(.13, .37, .075, 0xFFF1B7));
    private static final List<Quad> SWEET_FERRULE = List.of(
            facet(1.26, 1.85, 0, 0xFF765B),
            facet(.96, 1.48, .025, 0xFFC65D),
            facet(.55, .96, .050, 0xFFF2CB),
            facet(.24, .48, .075, 0xFFFFFF));

    // A small gilded purple fitting. The UV is an opaque pearly texel in the existing arrow atlas.
    private static Quad facet(double width, double height, double z, int tint) {
        return new Quad(new Vec3(0,-height,z), new Vec3(width,0,z), new Vec3(0,height,z),
                new Vec3(-width,0,z),tint,1,0,false,.42578125f,.42578125f,.5390625f,.5390625f);
    }

    private static void readyFerrule(LuoxiaBowPrototype.Frame frame, PoseStack stack, SubmitNodeCollector collector) {
        if (frame.readyPulse() < 0 && !frame.sweetSpot()) return;
        var anchor = frame.readyAnchor();
        var nock = frame.bow().transformPosition(new Vector3f(frame.serving(),0,0));
        boolean reduced = LobbyClient.reducedMotion();
        float pulse = frame.sweetSpot() ? (reduced ? 0.45f : frame.sweetPulse()) : Math.max(0f, frame.readyPulse());
        float baseScale = frame.sweetSpot() ? .0128f : .0105f;
        float scale = baseScale * (1 + (reduced ? .18f : .42f) * pulse);
        stack.pushPose();
        try {
            stack.translate(anchor.x,anchor.y,anchor.z+.004f);
            stack.rotate(Axis.ZP.rotation((float)Math.atan2(nock.x-anchor.x,anchor.y-nock.y)));
            stack.scale(scale,scale,scale);
            submitMesh(frame.sweetSpot() ? SWEET_FERRULE : READY_FERRULE,stack,collector,0xF000F0);
        } finally { stack.popPose(); }
    }

    private LuoxiaBowView() {}

    public static void reset() {
        LuoxiaPoseClient.FIRST_PERSON.cancelInspect();
        inspectSoundStage = 0;
        equipOwner = null;
        equipWorld = null;
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || !ClientDataHolder.modEnabled()
                || !"luoxia".equals(ClientDataHolder.characterId())
                || !p.isAlive() || p.isSpectator() || !p.getMainHandItem().is(ModItems.GUIXIA_BOW.get())
                || mc.gui.screen() != null || !mc.options.getCameraType().isFirstPerson()) {
            LuoxiaPoseClient.FIRST_PERSON.cancelInspect();
            inspectSoundStage = 0;
            return;
        }
        if (p.isSprinting() || p.isUsingItem() || LuoxiaPoseClient.stepping(p)
                || ClientDataHolder.buffTicks("g1_stun") > 0
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0) {
            LuoxiaPoseClient.FIRST_PERSON.cancelInspect();
            inspectSoundStage = 0;
        }
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || !ClientDataHolder.modEnabled()
                || !"luoxia".equals(ClientDataHolder.characterId())
                || !p.isAlive() || p.isSpectator() || !p.getMainHandItem().is(ModItems.GUIXIA_BOW.get())
                || mc.getCameraEntity() != p || mc.gui.screen() != null
                || !mc.options.getCameraType().isFirstPerson()
                || p.isSprinting() || p.isUsingItem()
                || LuoxiaPoseClient.stepping(p) || LuoxiaPoseClient.exclusive(p)
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        double now = mc.level.getGameTime() + (double) mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (LuoxiaPoseClient.FIRST_PERSON.inspect(now)) {
            inspectSoundStage = 0;
            mc.level.playLocalSound(p.getX(), p.getEyeY(), p.getZ(),
                    com.myriad.registry.ModSounds.foley("wood"),
                    net.minecraft.sounds.SoundSource.PLAYERS, .24f, 1.12f, false);
        }
    }

    private static boolean usesLockedAim(LuoxiaBowPosePayload cue) {
        return cue != null && (cue.phase() == Phase.LOCK || cue.skill() == 7 && cue.phase() == Phase.RELEASE);
    }

    private static ItemStack model(int stage) {
        if (BOWS[stage] == null) {
            var item = ModItems.GUIXIA_BOW.get().getDefaultInstance();
            String name = stage == 0 ? "guixia_bow" : "guixia_bow_pulling_" + (stage - 1);
            item.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", name + "_held"));
            BOWS[stage] = item;
        }
        return BOWS[stage];
    }

    public static boolean first(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || !ClientDataHolder.modEnabled() || !"luoxia".equals(ClientDataHolder.characterId())
                || !p.isAlive() || p.isSpectator() || !p.getMainHandItem().is(ModItems.GUIXIA_BOW.get())) {
            equipOwner = null;
            return false;
        }
        if (mc.getCameraEntity() != p || mc.gui.screen() != null || !mc.options.getCameraType().isFirstPerson()
                || event.isCanceled()) return false;
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (!p.getOffhandItem().isEmpty()) return false;
            event.setCanceled(true);
            return true;
        }
        if (!event.getItemStack().is(ModItems.GUIXIA_BOW.get())) return false;
        float partial = event.getPartialTick();
        double now = mc.level.getGameTime() + (double)partial;
        var hand = p.getMainArm();
        int slot = p.getInventory().getSelectedSlot();
        if (equipOwner != p || equipWorld != mc.level || equipSlot != slot || equipArm != hand) {
            equipOwner = p; equipWorld = mc.level; equipSlot = slot; equipArm = hand;
            equipAt = now; initialDrop = event.getEquipProgress();
        }
        double step = p.walkAnimation.position(partial)*.78;
        double walk = mc.options.bobView().get() ? Math.min(1,p.walkAnimation.speed(partial)) : 0;
        float yaw = p.getViewYRot(partial), pitch = p.getViewXRot(partial);
        double yawLag = Math.clamp(net.minecraft.util.Mth.wrapDegrees(yaw-net.minecraft.util.Mth.rotLerp(partial,p.yBobO,p.yBob)),-15,15);
        double pitchLag = Math.clamp(pitch-net.minecraft.util.Mth.lerp(partial,p.xBobO,p.xBob),-12,12);
        var frame = LuoxiaPoseClient.FIRST_PERSON.sample(now,hand==HumanoidArm.LEFT,yaw,pitch,
                LuoxiaPoseClient.stepping(p),step,walk,yawLag,pitchLag);
        double inspectProg = LuoxiaPoseClient.FIRST_PERSON.inspectProgress(now);
        if (frame.loaded() || frame.releaseAge() >= 0 || inspectProg > 0) initialDrop = 0;
        boolean instantSweet = LuoxiaPoseClient.hasInstantSweetSpot(p);
        boolean chained = LuoxiaPoseClient.chained(p);
        int chaseStacks = ClientDataHolder.syncedCounter("g1_luoxia_chase_stacks");
        boolean duskMark = ClientDataHolder.buffTicks("g1_luoxia_dusk_mark") > 0;
        if (inspectProg > 0) {
            if (inspectProg >= 0.56 && inspectSoundStage < 2) {
                inspectSoundStage = 2;
                mc.level.playLocalSound(p.getX(), p.getEyeY(), p.getZ(),
                        net.minecraft.sounds.SoundEvents.ARROW_SHOOT,
                        net.minecraft.sounds.SoundSource.PLAYERS, .14f, 1.78f, false);
                mc.level.playLocalSound(p.getX(), p.getEyeY(), p.getZ(),
                        net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                        net.minecraft.sounds.SoundSource.PLAYERS, .20f, 1.48f, false);
            } else if (inspectProg >= 0.34 && inspectSoundStage < 1) {
                inspectSoundStage = 1;
                mc.level.playLocalSound(p.getX(), p.getEyeY(), p.getZ(),
                        net.minecraft.sounds.SoundEvents.ARROW_SHOOT,
                        net.minecraft.sounds.SoundSource.PLAYERS, .16f, 1.58f, false);
                mc.level.playLocalSound(p.getX(), p.getEyeY(), p.getZ(),
                        net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                        net.minecraft.sounds.SoundSource.PLAYERS, .22f, 1.22f, false);
            }
        } else {
            inspectSoundStage = 0;
        }
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            stack.setIdentity();
            stack.mulPose(new Matrix4f(mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState.viewRotationMatrix).invert());
            stack.translate(0,-.38f*(float)Math.max(0,initialDrop-.4*(now-equipAt)),0);
            stack.pushPose();
            try {
                stack.mulPose(frame.bow());
                LuoxiaBowDeformation.submit(p,frame.draw(),frame.stringOffset(),stack,event.getSubmitNodeCollector(),event.getPackedLight());
                var cue = LuoxiaPoseClient.pose(p);
                if ((chained && (cue == null || cue.skill() != 1))
                        || (inspectProg >= 0.24 && inspectProg <= 0.78 && (instantSweet || chaseStacks > 0)))
                    submitMesh(FEATHER_LIGHT,stack,event.getSubmitNodeCollector(),0xF000F0);
            } finally { stack.popPose(); }
            for (int i = 0; i < frame.arrows(); i++) {
                stack.pushPose();
                try {
                    stack.mulPose(frame.arrow(i));
                    submitMesh(ARROWS.computeIfAbsent(frame.mesh(),LuoxiaGeometry::nockedArrow),stack,
                            event.getSubmitNodeCollector(),event.getPackedLight());
                } finally { stack.popPose(); }
            }
            if (inspectProg > 0 && frame.readyPulse() >= 0 && (instantSweet || chained)) {
                var boosted = new LuoxiaBowPrototype.Frame(frame.bow(), frame.target(), frame.draw(),
                        frame.stringOffset(), frame.serving(), 0, frame.mesh(), frame.roll(),
                        -1, frame.left(), frame.readyPulse(), true, frame.readyPulse());
                readyFerrule(boosted, stack, event.getSubmitNodeCollector());
            } else {
                readyFerrule(frame,stack,event.getSubmitNodeCollector());
            }
            if (inspectProg > 0) {
                com.myriad.client.firstperson.AttackTrailRenderer.submit(stack, event.getSubmitNodeCollector(),
                        inspectSunsetQuads(frame, inspectProg, now, chaseStacks, instantSweet, duskMark, chained,
                                LobbyClient.reducedMotion()));
            }
        } finally { stack.popPose(); }
        event.setCanceled(true);
        return true;
    }

    private static LivingEntity avatar(ArmedEntityRenderState state) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !ClientDataHolder.modEnabled() || !(state instanceof AvatarRenderState a)
                || state.isInvisible || a.isSpectator || !state.getMainHandItemStack().is(ModItems.GUIXIA_BOW.get())
                || !(mc.level.getEntity(a.id) instanceof LivingEntity p) || !p.isAlive()) return null;
        if (p == mc.player && (mc.gui.screen() != null || !"luoxia".equals(ClientDataHolder.characterId()))) return null;
        return p;
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState state) {
        LivingEntity p = avatar(state);
        if (p == null) return;
        var cue = LuoxiaPoseClient.pose(p);
        boolean step = LuoxiaPoseClient.stepping(p);
        if (cue == null && !step) return;
        float partial = state.ageInTicks - (float)Math.floor(state.ageInTicks);
        var m = LuoxiaBowMotion.sample(cue, LuoxiaPoseClient.recoil(p, partial), step);
        boolean left = state.mainArm == HumanoidArm.LEFT;
        float side = left ? -1 : 1;
        var front = left ? model.leftArm : model.rightArm;
        var rear = left ? model.rightArm : model.leftArm;
        boolean aimed = cue != null;
        boolean locked = usesLockedAim(cue);
        float aimYaw = locked ? (cue.yaw() - state.bodyRot) * DEG : model.head.yRot;
        float pitch = locked ? cue.pitch() * DEG : model.head.xRot;
        model.body.yRot += side * (aimed ? .16f + .20f * m.pull() : .08f);
        model.body.xRot += m.crouch() * .13f;
        if (aimed) {
            front.xRot = -1.48f + pitch + m.recoil() * .13f;
            front.yRot = aimYaw - side * .13f;
            front.zRot = side * m.roll() * .004f;
            if (p.getOffhandItem().isEmpty()) {
                rear.xRot = -1.5f + pitch + .35f * m.pull();
                rear.yRot = aimYaw + side * (.66f + .38f * m.pull() + .20f * m.recoil());
                rear.zRot = -side * (.12f + m.pull() * .22f);
            }
        }
        if (step) {
            float direction = LuoxiaPoseClient.stepDirection(p) * DEG;
            model.body.zRot -= .16f * (float)Math.sin(direction);
            model.body.xRot += .12f * (float)Math.cos(direction);
        }
        if (step || m.crouch() > 0) {
            model.rightLeg.xRot -= m.crouch() * .24f;
            model.leftLeg.xRot += m.crouch() * .22f;
        }
    }

    public static boolean held(ArmedModel<ArmedEntityRenderState> model, ArmedEntityRenderState state,
            ItemStack item, HumanoidArm arm, PoseStack stack, SubmitNodeCollector collector, int light) {
        LivingEntity p = avatar(state);
        if (p == null || arm != state.mainArm || !item.is(ModItems.GUIXIA_BOW.get())) return false;
        var mc = Minecraft.getInstance();
        if (p != mc.player && !FogOfWarClient.shouldRenderPlayer(p.getId())) return true;
        var cue = LuoxiaPoseClient.pose(p);
        var avatar = (AvatarRenderState)state;
        float partial = state.ageInTicks - (float)Math.floor(state.ageInTicks);
        var m = LuoxiaBowMotion.sample(cue, LuoxiaPoseClient.recoil(p, partial), LuoxiaPoseClient.stepping(p));
        // Extract only the palm position. Aiming is expressed in the avatar's body frame.
        var palm = new PoseStack();
        model.translateToHand(state, arm, palm);
        var grip = palm.last().pose().transformPosition(new Vector3f(arm == HumanoidArm.RIGHT ? -.06f : .06f, .57f, 0));
        boolean lock = usesLockedAim(cue);
        float yaw = lock ? cue.yaw() : p.getYRot(), pitch = lock ? cue.pitch() : p.getXRot();
        stack.pushPose();
        try {
            stack.translate(grip.x, grip.y, grip.z);
            stack.rotate(Axis.YP.rotationDegrees(net.minecraft.util.Mth.wrapDegrees(yaw - avatar.bodyRot)));
            stack.rotate(Axis.XP.rotationDegrees(pitch));
            stack.rotate(Axis.ZP.rotationDegrees((arm == HumanoidArm.LEFT ? -1 : 1) * m.roll()));
            // In the avatar frame forward is -Z and up is -Y. Bow +X is the string
            // side, so send it to +Z (back) for either hand, even at idle.
            stack.rotate(Axis.YP.rotationDegrees(-90));
            stack.rotate(Axis.XP.rotationDegrees(180));
            stack.scale(.80f, .80f, .80f);
            weapon(p, m, stack, collector, light, false);
        } finally { stack.popPose(); }
        return true;
    }

    private static void weapon(LivingEntity p, LuoxiaBowMotion motion, PoseStack stack, SubmitNodeCollector collector, int light, boolean firstPerson) {
        stack.pushPose();
        try {
            stack.scale(motion.bowWidth(), 1, 1);
            ClientItemRenderer.submit(p, model(motion.stage()), ItemDisplayContext.NONE, stack, collector, light);
        } finally { stack.popPose(); }
        if (LuoxiaPoseClient.chained(p) && motion.skill() != 1) {
            submitMesh(FEATHER_LIGHT, stack, collector, 0xF000F0);
        }
        if (motion.loaded() && LuoxiaPoseClient.inSweetSpot(p)) {
            stack.pushPose();
            try {
                stack.translate(motion.nock(), .05f, 0);
                stack.scale(.016f, .016f, .016f);
                submitMesh(SWEET_FERRULE, stack, collector, 0xF000F0);
            } finally { stack.popPose(); }
        }
        if (!motion.loaded()) return;
        for (int i = 0; i < motion.arrows(); i++) {
            stack.pushPose();
            try {
                stack.translate(motion.nock(), 0, 0);
                // The nock stays on the serving and the shaft passes above the offset shelf.
                float shelf = p.getMainArm() == HumanoidArm.LEFT ? -.058f : .058f;
                stack.rotate(Axis.YP.rotationDegrees((float)Math.toDegrees(Math.atan2(shelf, motion.nock()))
                        + (motion.arrows() == 3 ? (i - 1) * 8 : 0)));
                // More of the shaft remains forward of the first-person grip at full draw.
                stack.scale(firstPerson ? 1.69f : 1.18f, firstPerson ? .61f : .68f, firstPerson ? .61f : .68f);
                submitMesh(ARROWS.computeIfAbsent(motion.mesh(), LuoxiaGeometry::nockedArrow), stack, collector, light);
            } finally { stack.popPose(); }
        }
    }

    private static void submitMesh(List<Quad> mesh, PoseStack stack, SubmitNodeCollector collector, int light) {
        collector.submitCustomGeometry(stack, RenderTypes.entityTranslucent(ATLAS), (pose, buffer) -> {
            for (var q : mesh) {
                var n = q.b().subtract(q.a()).cross(q.c().subtract(q.a())).normalize();
                vertex(buffer, pose, q.a(), q.startU(), q.endV(), q.color(), n, light);
                vertex(buffer, pose, q.b(), q.endU(), q.endV(), q.color(), n, light);
                vertex(buffer, pose, q.c(), q.endU(), q.startV(), q.color(), n, light);
                vertex(buffer, pose, q.d(), q.startU(), q.startV(), q.color(), n, light);
            }
        });
    }

    private static void vertex(VertexConsumer buffer, PoseStack.Pose pose, Vec3 p, float u, float v, int tint, Vec3 normal, int light) {
        buffer.addVertex(pose.pose(), (float)p.x, (float)p.y, (float)p.z).setColor(0xFF000000 | tint).setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, (float)normal.x, (float)normal.y, (float)normal.z);
    }

    /**
     * Pure-math acoustic bowstring shimmer & rising sunset feathers anchored to Guixia Bow's
     * vibrating serving during 「落霞 · 拨弦听羽」, linked to Instant Sweet-Spot, Chase stacks & Dusk Mark.
     */
    public static List<Quad> inspectSunsetQuads(
            LuoxiaBowPrototype.Frame frame, double prog, double now,
            int chaseStacks, boolean instantSweet, boolean duskMark, boolean chained, boolean reduced) {
        if (prog < 0.26 || prog > 0.84) return List.of();
        var nockF = frame.bow().transformPosition(new Vector3f(frame.serving(), 0f, 0f));
        var upperF = frame.bow().transformPosition(new Vector3f(6.78f / 16f, 13.66f / 16f, 0f));
        var lowerF = frame.bow().transformPosition(new Vector3f(6.78f / 16f, -13.66f / 16f, 0f));
        if (!Float.isFinite(nockF.x) || !Float.isFinite(nockF.z) || nockF.z > -0.15f) return List.of();
        var nock = new Vec3(nockF.x, nockF.y, nockF.z);
        var upper = new Vec3(upperF.x, upperF.y, upperF.z);
        var lower = new Vec3(lowerF.x, lowerF.y, lowerF.z);
        var out = new java.util.ArrayList<Quad>(40);

        double t1 = (prog - 0.34) * LuoxiaBowPrototype.INSPECT_DURATION;
        double t2 = (prog - 0.56) * LuoxiaBowPrototype.INSPECT_DURATION;
        float p1 = (t1 >= 0 && t1 < 11.0) ? (float) Math.sin(Math.PI * t1 / 11.0) : 0f;
        float p2 = (t2 >= 0 && t2 < 11.0) ? (float) Math.sin(Math.PI * t2 / 11.0) : 0f;
        float pluckEnv = Math.max(p1, p2);
        boolean goldenBoost = instantSweet || chained;
        int coreTint = goldenBoost ? 0xFFF2CB : 0xFFC65D;
        int coralTint = goldenBoost ? 0xFF8C66 : 0xFF765B;
        int stripFrame = (int) Math.floor(now * 0.65);

        // 1. Acoustic sunset ripple & razor-sharp glowing harmonic string chords on each pluck.
        if (pluckEnv > 0.02f) {
            double ageNorm = p1 >= p2 ? Math.clamp(t1 / 11.0, 0.0, 1.0) : Math.clamp(t2 / 11.0, 0.0, 1.0);
            double waveR = 0.115 + 0.115 * ageNorm;
            addStripQuad(out, nock.add(0, 0, 0.03), waveR, waveR,
                    com.myriad.character.ability.AbilityVfxMaterials.LUOXIA_IMPACT, stripFrame, coreTint, 0.94f * pluckEnv);
            // Crisp vibrating luminous bowstring harmonic waves along upper -> nock -> lower (no blurry smudges).
            double bowAmp = (goldenBoost ? 0.028 : 0.020) * Math.sin(now * 2.2) * pluckEnv;
            Vec3 strDir = upper.subtract(lower);
            Vec3 perp = new Vec3(-strDir.y, strDir.x, 0);
            if (perp.lengthSqr() > 1e-6) perp = perp.normalize();
            Vec3 midUp = nock.lerp(upper, 0.50).add(perp.scale(bowAmp)).add(0, 0, 0.02);
            Vec3 midLo = nock.lerp(lower, 0.50).add(perp.scale(-bowAmp)).add(0, 0, 0.02);
            addGlowRibbon(out, upper.add(0, 0, 0.02), midUp, 0.011 * pluckEnv, coralTint, 0.85f * pluckEnv);
            addGlowRibbon(out, midUp, nock.add(0, 0, 0.025), 0.014 * pluckEnv, coreTint, 0.94f * pluckEnv);
            addGlowRibbon(out, nock.add(0, 0, 0.025), midLo, 0.014 * pluckEnv, coreTint, 0.94f * pluckEnv);
            addGlowRibbon(out, midLo, lower.add(0, 0, 0.02), 0.011 * pluckEnv, coralTint, 0.85f * pluckEnv);
        }

        // 2. Live Instant Sweet-Spot / Chained / Dusk Mark sunset resonance half-arc around serving.
        double featherEnv = Math.sin(Math.PI * Math.clamp((prog - 0.28) / 0.54, 0.0, 1.0));
        if (featherEnv > 0.02 && (goldenBoost || duskMark || chaseStacks >= 3)) {
            int segs = reduced ? 6 : 10;
            double arcR = 0.145 + 0.032 * featherEnv;
            for (int i = 0; i < segs; i++) {
                double a0 = -Math.PI * 0.65 + (Math.PI * 1.30) * i / segs;
                double a1 = -Math.PI * 0.65 + (Math.PI * 1.30) * (i + 1) / segs;
                Vec3 pa = nock.add(Math.cos(a0) * arcR, Math.sin(a0) * arcR, 0.025);
                Vec3 pb = nock.add(Math.cos(a1) * arcR, Math.sin(a1) * arcR, 0.025);
                int segCol = (duskMark && (i == 0 || i == segs - 1)) ? 0xC792EA : (i % 2 == 0 ? coreTint : coralTint);
                addGlowRibbon(out, pa, pb, 0.013 * featherEnv, segCol, (float) (0.88 * featherEnv));
            }
        }

        // 3. Drifting sunset feather-plumes scaling with Chase stacks & Dusk Mark (0.28..0.82).
        if (featherEnv > 0.02) {
            int bonus = Math.min(3, Math.max(0, chaseStacks + 1) / 2);
            int feathers = reduced ? 2 : 3 + bonus;
            double spin = now * 0.20;
            for (int i = 0; i < feathers; i++) {
                double a = spin + i * (Math.PI * 2.0 / feathers);
                double r = 0.165 + 0.045 * featherEnv;
                var pt = nock.add(Math.cos(a) * r * 0.90,
                        Math.sin(a) * r * 0.95 + 0.03 * featherEnv,
                        0.03 + Math.sin(a) * 0.02);
                if (pt.z > -0.15) continue;
                int tint = (duskMark && i == feathers - 1) ? 0xC792EA : (i % 2 == 0 ? coreTint : coralTint);
                double sz = (goldenBoost ? 0.056 : 0.044) * (0.78 + 0.22 * featherEnv);
                addDiamondPlume(out, pt, sz * 1.35, sz * 0.52, a + Math.PI * 0.5, tint, (float) (0.92 * featherEnv));
            }
        }
        return out;
    }

    private static void addGlowRibbon(List<Quad> out, Vec3 from, Vec3 to, double hw, int tint, float alpha) {
        if (alpha < 0.01f || from.z > -0.15 || to.z > -0.15) return;
        Vec3 d = to.subtract(from);
        if (d.lengthSqr() < 1e-8) return;
        Vec3 s = new Vec3(-d.y, d.x, 0);
        if (s.lengthSqr() < 1e-8) s = new Vec3(1, 0, 0);
        s = s.normalize().scale(hw);
        out.add(new Quad(from.subtract(s), to.subtract(s), to.add(s), from.add(s), tint, alpha, 0, false, 0.45f, 0.55f, 0.45f, 0.55f));
        out.add(new Quad(from.add(s), to.add(s), to.subtract(s), from.subtract(s), tint, alpha, 0, true, 0.45f, 0.55f, 0.45f, 0.55f));
    }

    private static void addDiamondPlume(List<Quad> out, Vec3 at, double len, double wid, double rot, int tint, float alpha) {
        if (alpha < 0.01f || at.z > -0.15) return;
        double c = Math.cos(rot), s = Math.sin(rot);
        Vec3 along = new Vec3(c * len, s * len, 0);
        Vec3 across = new Vec3(-s * wid, c * wid, 0);
        Vec3 n = at.add(along), e = at.add(across), so = at.subtract(along), w = at.subtract(across);
        out.add(new Quad(n, e, so, w, tint, alpha, 0, false, 0.45f, 0.55f, 0.45f, 0.55f));
        out.add(new Quad(w, so, e, n, tint, alpha, 0, true, 0.45f, 0.55f, 0.45f, 0.55f));
    }

    private static void addStripQuad(List<Quad> out, Vec3 at, double hw, double hh,
                                     int material, int frame, int tint, float alpha) {
        if (alpha < 0.01f || at.z > -0.15) return;
        float u0 = (Math.floorMod(frame, 4) * 128 + 0.5f) / 512f;
        float u1 = u0 + 127f / 512f;
        float v0 = 0.5f / 128f;
        float v1 = 1f - v0;
        var a = at.add(-hw, -hh, 0);
        var b = at.add(hw, -hh, 0);
        var c = at.add(hw, hh, 0);
        var d = at.add(-hw, hh, 0);
        out.add(new Quad(a, b, c, d, tint, alpha, material, false, u0, u1, v0, v1));
        out.add(new Quad(d, c, b, a, tint, alpha, material, true, u0, u1, v0, v1));
    }
}
