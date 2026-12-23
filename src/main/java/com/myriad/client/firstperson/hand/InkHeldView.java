package com.myriad.client.firstperson.hand;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.xuanchen.InkCastAnimation;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.hand.InkHeldPose.Cue;
import com.myriad.client.firstperson.hand.InkHeldPose.RigPose;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import java.util.HashMap;
import java.util.Map;

/**
 * Third-person casting gesture and talisman-face orientation for Xuanzhen Mo Chen (ZHENQI).
 * Driven purely by received AbilityVfxPayload events; respects FogOfWarClient and reducedMotion.
 */
public final class InkHeldView {
    private static final class Track {
        Cue cue = Cue.IDLE;
        double started = Double.NEGATIVE_INFINITY;
        double duration = 1;
        long lastStamp = Long.MIN_VALUE;
        int basicStep;
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private InkHeldView() {}

    public static void reset() { TRACKS.clear(); }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        long now = mc.level.getGameTime();
        TRACKS.entrySet().removeIf(e -> {
            var entity = mc.level.getEntity(e.getKey());
            return !(entity instanceof AbstractClientPlayer p) || !p.isAlive() || p.isSpectator()
                    || !p.getMainHandItem().is(ModItems.ZHENQI.get())
                    || now - e.getValue().started > e.getValue().duration + 20;
        });
    }

    public static void receive(AbilityVfxPayload p) {
        if (p == null || p.theme() != 3 || !p.valid()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()) return;
        if (p.owner() != mc.player.getId() && (p.personal() || !FogOfWarClient.shouldRenderPlayer(p.owner()))) return;
        var track = TRACKS.computeIfAbsent(p.owner(), ignored -> new Track());
        double now = mc.level.getGameTime();

        if (InkCastAnimation.cue(p) || InkCastAnimation.firstPersonCue(p)) {
            int signal = (int) p.angle();
            if (signal == InkCastAnimation.STOP) {
                track.cue = Cue.IDLE;
                return;
            }
            if (signal == InkCastAnimation.BASIC) {
                setCue(track, Cue.BASIC, now, 8, p.started());
                return;
            }
            if (signal == InkCastAnimation.AIM) {
                setCue(track, Cue.AIM, now, Math.max(8, p.life()), p.started());
                return;
            }
            if (signal == InkCastAnimation.WINDUP) {
                setCue(track, Cue.WINDUP, now, Math.max(10, p.life()), p.started());
                return;
            }
            if (signal == InkCastAnimation.RELEASE || signal == InkCastAnimation.SELF) {
                setCue(track, cueForVariant(p.variant()), now, 11, p.started());
                return;
            }
            return;
        }

        if (p.owner() == mc.player.getId()) return;
        if (p.kind() == AbilityVfxGeometry.FLIGHT) {
            if (p.variant() == 0 && p.started() > track.lastStamp) {
                setCue(track, Cue.BASIC, now, 8, p.started());
            } else if (p.variant() == 2 && p.started() > track.lastStamp) {
                setCue(track, Cue.BIND, now, 11, p.started());
            } else if (p.variant() == 4 && p.started() > track.lastStamp) {
                setCue(track, Cue.VOLLEY, now, 9, p.started());
            }
        } else if (p.kind() == AbilityVfxGeometry.SEAL) {
            if (p.variant() == 3 && p.angle() == 0 && p.started() > track.lastStamp + 8) {
                setCue(track, Cue.GATE, now, 11, p.started());
            } else if (p.variant() == 6 && p.angle() == 359) {
                setCue(track, Cue.WINDUP, now, 12, p.started());
            } else if (p.variant() == 6 && p.angle() == 360 && p.started() > track.lastStamp) {
                setCue(track, Cue.ARRAY, now, 12, p.started());
            } else if (p.variant() == 5 && p.angle() == 359 && p.started() > track.lastStamp) {
                setCue(track, Cue.ARRAY, now, 10, p.started());
            } else if (p.variant() == 7 && p.angle() == 359 && p.started() > track.lastStamp) {
                setCue(track, Cue.LOCK, now, 11, p.started());
            }
        }
    }

    private static Cue cueForVariant(int variant) {
        return switch (variant) {
            case 2 -> Cue.BIND;
            case 3 -> Cue.GATE;
            case 4 -> Cue.VOLLEY;
            case 5, 6 -> Cue.ARRAY;
            case 7 -> Cue.LOCK;
            default -> Cue.BASIC;
        };
    }

    private static void setCue(Track track, Cue cue, double now, double duration, long stamp) {
        if (cue == Cue.BASIC && track.lastStamp != stamp) {
            track.basicStep = (track.basicStep + 1) % 3;
        }
        track.cue = cue;
        track.started = now;
        track.duration = duration;
        track.lastStamp = stamp;
    }

    private static RigPose sample(int entityId, double now, boolean reduced) {
        var track = TRACKS.get(entityId);
        if (track == null) return InkHeldPose.IDLE;
        return InkHeldPose.evaluate(track.cue, now - track.started, track.duration, track.basicStep, reduced);
    }

    private static AbstractClientPlayer actor(ArmedEntityRenderState s) {
        var mc = Minecraft.getInstance();
        if (!(s instanceof AvatarRenderState a) || a.isSpectator || a.isInvisible || mc.level == null
                || !ClientDataHolder.modEnabled() || !s.getMainHandItemStack().is(ModItems.ZHENQI.get())
                || !(mc.level.getEntity(a.id) instanceof AbstractClientPlayer p) || !p.isAlive()
                || p.isSwimming() || p.isFallFlying() || p.isUsingItem()
                || (p != mc.player && (p.isInvisibleTo(mc.player) || !FogOfWarClient.shouldRenderPlayer(a.id)))) {
            return null;
        }
        return p;
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState s) {
        var p = actor(s);
        if (p == null) return;
        float partial = s.ageInTicks - (float) Math.floor(s.ageInTicks);
        double now = p.level().getGameTime() + partial;
        RigPose rig = sample(p.getId(), now, LobbyClient.reducedMotion());
        int side = s.mainArm == HumanoidArm.RIGHT ? 1 : -1;
        var main = side == 1 ? model.rightArm : model.leftArm;
        var off = side == 1 ? model.leftArm : model.rightArm;

        model.body.yRot += side * rig.bodyY();
        model.head.yRot -= side * rig.bodyY() * 0.45f;
        main.xRot = rig.mainX();
        main.yRot = side * rig.mainY();
        main.zRot = side * rig.mainZ();
        if (p.getOffhandItem().isEmpty()) {
            off.xRot = rig.offX();
            off.yRot = side * rig.offY();
            off.zRot = side * rig.offZ();
        }
    }

    public static boolean submit(
            Object parent, ArmedEntityRenderState s, ItemStack item, HumanoidArm arm,
            PoseStack stack, SubmitNodeCollector out, int light) {
        if (!(parent instanceof PlayerModel model) || arm != s.mainArm || !item.is(ModItems.ZHENQI.get())) {
            return false;
        }
        var p = actor(s);
        if (p == null) return false;
        var a = (AvatarRenderState) s;
        float partial = s.ageInTicks - (float) Math.floor(s.ageInTicks);
        double now = p.level().getGameTime() + partial;
        RigPose rig = sample(p.getId(), now, LobbyClient.reducedMotion());
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;

        stack.pushPose();
        try {
            model.translateToHand(a, arm, stack);
            stack.translate(-side * 0.0625f, 0.44f, -0.06f);
            Quaternionf rot = new Quaternionf()
                    .rotationZYX(side * rig.flagRoll(), side * rig.flagYaw(), -rig.flagPitch())
                    .rotateX((float) Math.toRadians(-90f));
            stack.mulPose(new Matrix4f().rotate(rot).scale(0.86f));
            ClientItemRenderer.submit(p, item, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, stack, out, light);
        } finally {
            stack.popPose();
        }
        return true;
    }
}
