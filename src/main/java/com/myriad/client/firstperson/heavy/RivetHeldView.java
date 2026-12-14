package com.myriad.client.firstperson.heavy;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.firstperson.heavy.RivetThirdPersonPose.KeyPose;
import com.myriad.client.firstperson.heavy.RivetThirdPersonPose.Track;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;

import java.util.WeakHashMap;

/** Client third-person renderer adapter for Rivet's two-handed hammer and modular backpack. */
public final class RivetHeldView {
    private static final WeakHashMap<LivingEntity, Track> tracks = new WeakHashMap<>();

    private enum StanceKind { FIXED, CHARGE_Q, SWING_Q }
    private record Stance(StanceKind kind, KeyPose pose, long started, long until, float progress) {
        static Stance fixed(KeyPose pose, long started, long until) {
            return new Stance(StanceKind.FIXED, pose, started, until, 1f);
        }
    }
    private static final WeakHashMap<LivingEntity, Stance> stances = new WeakHashMap<>();

    static void clearAll() {
        tracks.clear();
        stances.clear();
        ports.clear();
    }

    static void clearActor(LivingEntity actor) {
        if (actor == null) return;
        stances.remove(actor);
        tracks.remove(actor);
        ports.remove(actor);
    }

    static void receive(com.myriad.network.payload.AbilityVfxPayload p) {
        var level = Minecraft.getInstance().level;
        if (level == null || p == null || p.theme() != 13) return;
        if (!(level.getEntity(p.owner()) instanceof LivingEntity actor)) return;
        int kind = p.kind();
        int variant = p.variant();
        long until = p.started() + Math.max(4, p.life());
        if (kind == com.myriad.character.ability.AbilityVfxGeometry.CANCEL) {
            stances.remove(actor);
            return;
        }
        if (kind == com.myriad.character.ability.AbilityVfxGeometry.CHARGE && variant == 2) {
            stances.put(actor, new Stance(StanceKind.CHARGE_Q, RivetThirdPersonPose.CHARGE_HAMMER,
                    p.started(), until, Math.clamp(p.angle(), 0f, 1f)));
        } else if (kind == com.myriad.character.ability.AbilityVfxGeometry.ARC && variant == 2) {
            stances.put(actor, new Stance(StanceKind.SWING_Q, RivetThirdPersonPose.HAMMER_SWING,
                    p.started(), p.started() + 11, 0f));
        } else if (kind == com.myriad.character.ability.AbilityVfxGeometry.BURST && variant == 1
                && p.angle() == com.myriad.character.skills.rivet.RivetVfx.RHYTHM_HIT) {
            stances.put(actor, Stance.fixed(RivetThirdPersonPose.RHYTHM_STRIKE, p.started(), p.started() + 8));
        } else if (kind == com.myriad.character.ability.AbilityVfxGeometry.BURST && variant == 3
                && p.angle() == com.myriad.character.skills.rivet.RivetVfx.ANCHOR_SET) {
            // Only the one-shot placement burst triggers the anchor pose; periodic WALL refreshes never hijack attacks.
            stances.put(actor, Stance.fixed(RivetThirdPersonPose.ANCHOR_SET, p.started(), p.started() + 9));
        } else if (kind == com.myriad.character.ability.AbilityVfxGeometry.SHIELD && p.anchor() == p.owner() && variant == 4) {
            stances.put(actor, Stance.fixed(RivetThirdPersonPose.BRACE_STRUT, p.started(), p.started() + 12));
        } else if ((kind == com.myriad.character.ability.AbilityVfxGeometry.SHIELD && p.anchor() == p.owner() && variant == 6)
                || (kind == com.myriad.character.ability.AbilityVfxGeometry.SEAL && variant == 6 && p.angle() == 0f)) {
            // Only initial Hold Protocol deployment triggers the slam; periodic field refreshes (age > 0) do not override swings.
            stances.put(actor, Stance.fixed(RivetThirdPersonPose.PROTOCOL_SLAM, p.started(), p.started() + 12));
        } else if (kind == com.myriad.character.ability.AbilityVfxGeometry.CHARGE && variant == 7) {
            stances.put(actor, Stance.fixed(RivetThirdPersonPose.SHOULDER, p.started(), until));
        } else if (kind == com.myriad.character.ability.AbilityVfxGeometry.TRAIL && variant == 7) {
            stances.put(actor, Stance.fixed(RivetThirdPersonPose.SHOULDER, p.started(), p.started() + 8));
        } else if (kind == com.myriad.character.ability.AbilityVfxGeometry.BEAM && variant == 5) {
            if (p.angle() == 1 || p.angle() == 2) stances.remove(actor);
            else stances.put(actor, Stance.fixed(RivetThirdPersonPose.DRAG, p.started(), until));
        }
    }

    private static final WeakHashMap<LivingEntity, Vector3f> ports = new WeakHashMap<>();

    /** Only the launcher follows the rendered wielder. The opposite end stays on the device. */
    public static net.minecraft.world.phys.Vec3 launcher(LivingEntity actor, float partial) {
        var mc = Minecraft.getInstance();
        boolean local = mc.getCameraEntity()==actor && mc.options.getCameraType().isFirstPerson();
        var port = local ? RivetWeaponView.localPort() : ports.get(actor);
        if (port == null) return actor.getEyePosition(partial).add(0,-.3,0);
        if (local) {
            var forward = actor.getViewVector(partial);
            var right = forward.cross(new net.minecraft.world.phys.Vec3(0,1,0)).normalize();
            var up = right.cross(forward);
            return actor.getEyePosition(partial).add(right.scale(port.x)).add(up.scale(port.y)).subtract(forward.scale(port.z));
        }
        var offset = new net.minecraft.world.phys.Vec3(-port.x,1.501-port.y,-port.z);
        return actor.getPosition(partial).add(offset.yRot((float)-Math.toRadians(actor.yBodyRot)));
    }

    private RivetHeldView() {}

    public static void salute(java.util.UUID killer) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        var actor = level.getPlayerByUUID(killer);
        if (actor != null && actor.getMainHandItem().is(ModItems.RIVET_HAMMER.get())) {
            tracks.computeIfAbsent(actor, e -> new Track(e.tickCount)).salutingUntil = actor.tickCount + 24;
        }
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (!actor.isAlive() || actor.isSpectator() || !actor.getMainHandItem().is(ModItems.RIVET_HAMMER.get())) {
            clearActor(actor);
            return;
        }
        if (actor == Minecraft.getInstance().player && ClientDataHolder.buffTicks("g1_stun") > 0) {
            stances.remove(actor);
        }
        if (state.isFallFlying || state.swimAmount > 0.1f) return;
        var track = tracks.computeIfAbsent(actor, e -> new Track(state.ageInTicks));
        double now = state.ageInTicks;
        if (Double.isFinite(track.lastAge) && now < track.lastAge - 5.0) {
            track = new Track(now);
            tracks.put(actor, track);
        }
        float swing = state.swingAnimation;
        boolean sameSample = Double.isFinite(track.lastAge) && Math.abs(now - track.lastAge) < 1e-4;
        if (!sameSample) {
            if (swing > 0f && (track.prevSwing <= 0f || swing < track.prevSwing - 0.35f)) {
                double cadence = actor instanceof Player p ? p.getCurrentItemAttackStrengthDelay() : 20.0;
                int rateVal = actor == Minecraft.getInstance().player ? ClientDataHolder.syncedCounter("g1_keheng_rate") : 0;
                double rate = rateVal > 0 ? rateVal / 100.0 : 1.0;
                track.triggerAttack(now, cadence, rate);
                // Fresh basic attack immediately yields non-exclusive one-shot stances (anchor/strut/protocol).
                var cur = stances.get(actor);
                if (cur != null && cur.kind() == StanceKind.FIXED
                        && cur.pose() != RivetThirdPersonPose.DRAG
                        && cur.pose() != RivetThirdPersonPose.SHOULDER) {
                    stances.remove(actor);
                }
            }
            track.prevSwing = swing;
            var result = com.myriad.client.state.MatchResultsStore.latest();
            if (result == null) track.victory = false;
            else if (!track.victory && !result.winner().isEmpty() && result.entries().stream().anyMatch(e ->
                    e.name().equals(actor.getName().getString()) && e.faction().equals(result.winner()) && e.character().equals("rivet"))) {
                track.victory = true;
                track.salutingUntil = now + 60.0;
            }
        }
        boolean left = state.mainArm == HumanoidArm.LEFT;
        KeyPose raw = sameSample ? track.lastEvaluated
                : track.sampleAt(now, actor.isSprinting(), state.walkAnimationPos, state.walkAnimationSpeed,
                        ClientDataHolder.pickActive());
        var stance = stances.get(actor);
        if (stance != null) {
            double gameNow = actor.level().getGameTime() + (now - Math.floor(now));
            if (gameNow <= stance.until()) {
                raw = switch (stance.kind()) {
                    case CHARGE_Q -> raw.lerp(RivetThirdPersonPose.CHARGE_HAMMER,
                            RivetThirdPersonPose.smooth(0.35 + 0.65 * stance.progress()));
                    case SWING_Q -> {
                        double age = Math.max(0.0, gameNow - stance.started());
                        if (age < 4.5) {
                            float u = RivetThirdPersonPose.smooth(age / 4.5);
                            yield KeyPose.arc(RivetThirdPersonPose.CHARGE_HAMMER,
                                    RivetThirdPersonPose.SWEEP_MID, RivetThirdPersonPose.HAMMER_SWING, u);
                        }
                        float back = RivetThirdPersonPose.smooth((age - 4.5) / 6.5);
                        yield RivetThirdPersonPose.HAMMER_SWING.lerp(raw, back);
                    }
                    case FIXED -> stance.pose();
                };
                track.lastEvaluated = raw;
            } else {
                stances.remove(actor);
            }
        }
        track.lastAge = now;
        KeyPose pose = left ? raw.mirror() : raw;

        float crouchXRot = state.isCrouching ? 0.5f : 0f;
        float leanScale = state.isCrouching ? 0.45f : (state.isPassenger ? 0.35f : 1.0f);
        float bodyYaw = pose.bodyYaw();
        float bodyPitch = pose.bodyPitch() * leanScale;
        float bodyRoll = pose.bodyRoll() * leanScale;
        model.body.yRot = bodyYaw;
        model.body.xRot = crouchXRot + bodyPitch;
        model.body.zRot = bodyRoll;

        float waistDz = -10.0f * Mth.sin(bodyPitch);
        float waistDy = 10.0f * (1.0f - Mth.cos(bodyPitch));
        float waistDx = 10.0f * Mth.sin(bodyRoll);
        float ageScale = state.ageScale;
        model.body.x = waistDx;
        model.body.y = (state.isCrouching ? 3.2f : 0f) + waistDy;
        model.body.z = waistDz;
        model.head.x = waistDx;
        model.head.y = (state.isCrouching ? 4.2f : 0f) + waistDy;
        model.head.z = waistDz;

        float baseArmY = 2.0f + (state.isCrouching ? 3.2f : 0f);
        model.rightArm.x = waistDx - Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.rightArm.z = waistDz + Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.rightArm.y = baseArmY + waistDy + Mth.sin(bodyRoll) * 5.0f * ageScale;
        model.leftArm.x = waistDx + Mth.cos(bodyYaw) * 5.0f * ageScale;
        model.leftArm.z = waistDz - Mth.sin(bodyYaw) * 5.0f * ageScale;
        model.leftArm.y = baseArmY + waistDy - Mth.sin(bodyRoll) * 5.0f * ageScale;

        if (!state.isPassenger) {
            float stand = Math.clamp(1f - state.walkAnimationSpeed * 1.6f, 0f, 1f);
            if (stand > 0.01f) {
                model.rightLeg.xRot += stand * (pose.stride() * 0.24f - bodyPitch * 0.22f);
                model.leftLeg.xRot += stand * (-pose.stride() * 0.24f + bodyPitch * 0.18f);
                model.rightLeg.yRot += stand * bodyYaw * 0.25f;
                model.leftLeg.yRot += stand * bodyYaw * 0.25f;
            }
        }

        boolean slim = state instanceof AvatarRenderState avatar && avatar.skin.model() == PlayerModelType.SLIM;
        ModelPart mainPart = left ? model.leftArm : model.rightArm;
        ModelPart suppPart = left ? model.rightArm : model.leftArm;
        Vector3f mainShoulder = RivetThirdPersonPose.shoulderWorld(mainPart.x, mainPart.y, mainPart.z, !left, slim);
        Vector3f mainTarget = new Vector3f(pose.grip())
                .add(waistDx / 16f, (state.isCrouching ? 3.2f : 0f) / 16f + waistDy / 16f, waistDz / 16f);
        applyAim(mainPart, mainShoulder, mainTarget, !left, bodyYaw);

        if (actor.getOffhandItem().isEmpty()) {
            Vector3f mainDir = RivetThirdPersonPose.dir(new Vector3f(mainTarget).sub(mainShoulder));
            Vector3f mainPalm = new Vector3f(mainShoulder).fma(RivetThirdPersonPose.ARM_LEN, mainDir);
            float supportOffset = (RivetThirdPersonPose.SUPPORT_GRIP_PX - RivetThirdPersonPose.MAIN_GRIP_PX)
                    / 16f * RivetThirdPersonPose.SCALE;
            Vector3f supportTarget = new Vector3f(mainPalm).fma(supportOffset, pose.shaft());
            Vector3f suppShoulder = RivetThirdPersonPose.shoulderWorld(suppPart.x, suppPart.y, suppPart.z, left, slim);
            applyAim(suppPart, suppShoulder, supportTarget, left, bodyYaw);
        }
    }

    private static void applyAim(ModelPart arm, Vector3f shoulder, Vector3f target, boolean isRight, float bodyYaw) {
        Vector3f angles = RivetThirdPersonPose.aimArmAngles(shoulder, target, isRight, bodyYaw);
        arm.xRot = angles.x;
        arm.yRot = angles.y;
        arm.zRot = angles.z;
    }

    private static Vector3f palm(ArmedModel<ArmedEntityRenderState> model, ArmedEntityRenderState state, HumanoidArm arm) {
        var local = new PoseStack();
        model.translateToHand(state, arm, local);
        return local.last().pose().transformPosition(new Vector3f(arm == HumanoidArm.RIGHT ? -.0625f : .0625f, .625f, 0));
    }

    private static ItemStack part(ItemStack item, String name) {
        var copy = new ItemStack(item.getItem());
        copy.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:rivet_" + name));
        return copy;
    }

    public static boolean held(ArmedModel<ArmedEntityRenderState> model, ArmedEntityRenderState state,
            ItemStack item, HumanoidArm arm, PoseStack stack, SubmitNodeCollector collector, int light) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !ClientDataHolder.modEnabled() || arm != state.mainArm
                || !item.is(ModItems.RIVET_HAMMER.get()) || !(state instanceof AvatarRenderState avatar)
                || !(mc.level.getEntity(avatar.id) instanceof LivingEntity actor)) return false;
        if (state.isInvisible || avatar.isSpectator || actor != mc.player && !FogOfWarClient.shouldRenderPlayer(avatar.id)) return true;
        double distance = mc.player.distanceToSqr(actor);
        if (model instanceof HumanoidModel<?> human) {
            stack.pushPose();
            try {
                human.body.translateAndRotate(stack);
                stack.translate(0, .08f, .15f);
                stack.scale(-1, -1, 1);
                stack.translate(.5f, .5f, .5f);
                ClientItemRenderer.submit(actor, part(item, "pack"), ItemDisplayContext.NONE, stack, collector, light);
            } finally { stack.popPose(); }
        }
        if (!actor.getOffhandItem().isEmpty()) return false;
        var track = tracks.get(actor);
        KeyPose raw = track != null ? track.lastEvaluated : RivetThirdPersonPose.REST;
        KeyPose pose = arm == HumanoidArm.LEFT ? raw.mirror() : raw;
        var mainPalm = palm(model, state, arm);
        var basis = RivetThirdPersonPose.hammerMatrix(mainPalm, pose);
        ports.put(actor, RivetWeaponView.cablePort(basis));
        stack.pushPose();
        try {
            stack.mulPose(basis);
            boolean useLod = distance > com.myriad.character.skills.rivet.RivetVfx.LOD_NEAR_DIST * com.myriad.character.skills.rivet.RivetVfx.LOD_NEAR_DIST
                    || com.myriad.client.state.ClientPreferences.Option.EFFECTS.value() == 0;
            ClientItemRenderer.submit(actor, useLod ? part(item, "hammer_lod") : item,
                    ItemDisplayContext.NONE, stack, collector, light);
        } finally { stack.popPose(); }
        return true;
    }
}
