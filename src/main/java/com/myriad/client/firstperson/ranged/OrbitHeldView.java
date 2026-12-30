package com.myriad.client.firstperson.ranged;

import com.myriad.client.gui.lobby.HeroStage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.QinuoClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * Third-person full-body rig and held-weapon animation for Qinuo (both tactical rifle stance
 * and Sky Armor mech combat moves). Shared by local and remote observers via {@link OrbitPoseTracker}.
 */
public final class OrbitHeldView {
    private OrbitHeldView() {}

    private static boolean controlling(LivingEntity actor) {
        if (actor == Minecraft.getInstance().player) return com.myriad.client.state.RemotePilot.locked();
        var track = OrbitPoseTracker.peek(actor);
        return track != null && actor.tickCount < track.controlUntil;
    }

    private static void terminal(HumanoidModel<?> model, double now, boolean reduced) {
        // The terminal is always mounted on the left forearm, independent of dominant hand.
        float tap = reduced ? 0 : (float) Math.pow(Math.max(0, Math.sin(now * .48)), 4);
        model.body.xRot = .14f;
        model.body.yRot = -.10f;
        model.head.xRot = .49f + .035f * tap;
        model.head.yRot = -.1f;
        model.leftArm.setRotation(-1.24f, .43f, -.11f);
        model.rightArm.setRotation(-1.48f + .13f * tap, -.67f, .12f);
    }

    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        if (actor == null || actor.isSwimming() || actor.isFallFlying() || actor.isUsingItem()) return;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        double now = actor.tickCount + partial;
        boolean reduced = LobbyClient.reducedMotion();
        if (controlling(actor)) {
            terminal(model, now, reduced);
            return;
        }
        float motion = reduced ? 0.35f : 1.0f;

        if (actor == Minecraft.getInstance().player) {
            if (ClientDataHolder.buffTicks("g1_stun") > 0) {
                var pk = OrbitPoseTracker.peek(actor);
                if (pk != null) pk.cancelInspect();
            } else if (actor instanceof AbstractClientPlayer lp) {
                OrbitPoseTracker.syncLocal(lp, now);
            }
        }

        var track = OrbitPoseTracker.get(actor);
        float liveLock = actor instanceof AbstractClientPlayer player
                && ClientPreferences.Option.QINUO_COSMETICS.on()
                ? QinuoClient.armor(player, partial)
                : 0f;
        float armorLock = (float) track.armorDisengageLock(now, liveLock);

        boolean left = state.mainArm == HumanoidArm.LEFT;
        int sign = left ? -1 : 1; // +1 right-handed, -1 left-handed
        var main = left ? model.leftArm : model.rightArm;
        var other = left ? model.rightArm : model.leftArm;
        var leadLeg = left ? model.rightLeg : model.leftLeg;
        var trailLeg = left ? model.leftLeg : model.rightLeg;

        float walkSpeed = Math.clamp(state.walkAnimationSpeed, 0f, 1f);
        float walkPos = state.walkAnimationPos;
        float calm = Math.clamp(1.0f - walkSpeed * 2.2f, 0f, 1f);
        float sprint = (float) OrbitRifleKinematics.smoother(track.sampleSprint(now, actor.isSprinting()));
        float breath = reduced ? 0f : (float) Math.sin(now * 0.12) * 0.028f;

        // =====================================================================
        // 1. BASE TACTICAL RIFLE STANCE (active when armorLock < 1)
        // =====================================================================
        float bodyY = sign * (0.24f * (1f - 0.35f * sprint));
        float bodyX = 0.045f + breath * 0.6f + 0.085f * sprint;
        float bodyZ = 0f;
        float headYawOffset = -bodyY * 0.55f;

        // Tactical rifle ready grip (natural elbow angle, crisp level muzzle without zombie stiffness)
        float mainX = -1.20f + model.head.xRot * 0.78f + breath;
        float mainY = model.head.yRot * 0.82f - sign * 0.14f;
        float mainZ = sign * 0.07f;

        float otherX = -1.26f + model.head.xRot * 0.72f - breath * 0.5f;
        float otherY = model.head.yRot * 0.82f + sign * 0.54f;
        float otherZ = -sign * 0.10f;

        // Tactical low-ready sprint carry with stride sway
        if (sprint > 0.001f) {
            float sway = (float) Math.sin(walkPos) * walkSpeed * motion;
            mainX = Mth.lerp(sprint, mainX, -0.78f + sway * 0.10f);
            mainY = Mth.lerp(sprint, mainY, sign * 0.24f - sway * 0.08f);
            mainZ = Mth.lerp(sprint, mainZ, sign * 0.14f);
            otherX = Mth.lerp(sprint, otherX, -0.84f - sway * 0.09f);
            otherY = Mth.lerp(sprint, otherY, sign * 0.68f);
            otherZ = Mth.lerp(sprint, otherZ, -sign * 0.16f);
        }

        // Rifle recoil (differentiated for standard vs heavy Rail shot)
        double shotAge = track.age(track.shotStartTime, now);
        if (armorLock < 0.25f && Double.isFinite(shotAge) && shotAge < 8.0) {
            float w = track.shotGun == 3 ? 1.55f : 0.85f;
            float kick = (float) OrbitRifleKinematics.pulse(shotAge, 0.38, track.shotGun == 3 ? 2.1 : 1.35) * w * motion;
            mainX -= 0.25f * kick;
            otherX -= 0.16f * kick;
            bodyX -= 0.075f * kick;
            bodyY -= sign * 0.055f * kick;
        }

        // Reload animation (distinct side-cant rifle + offhand mag drop/draw/slap),
        // sharing unified tracker progress so empty-mag auto-reload and smooth early-reload finish stay synced.
        var localView = actor == Minecraft.getInstance().player ? QinuoClient.view() : null;
        double reloadProg = track.sampleReloadProgress(now,
                localView != null ? localView.reload() : 0,
                localView != null ? localView.source() : 0, partial);
        if (armorLock < 0.25f && reloadProg > 0.0) {
            float env = (float) (OrbitRifleKinematics.smooth(reloadProg / 0.15)
                    * (1.0 - OrbitRifleKinematics.smooth((reloadProg - 0.84) / 0.16)));
            float slap = (reloadProg >= 0.72 && reloadProg <= 0.90)
                    ? (float) Math.sin(Math.clamp((reloadProg - 0.72) / 0.15, 0.0, 1.0) * Math.PI) * motion
                    : 0f;

            mainX = Mth.lerp(env, mainX, -1.24f + model.head.xRot * 0.45f) - 0.16f * slap;
            mainY = Mth.lerp(env, mainY, sign * 0.30f);
            mainZ = Mth.lerp(env, mainZ, -sign * 0.32f) + sign * 0.12f * slap;

            // Offhand reaches down to belt for new mag (0.16..0.54) then drives straight up into magwell (0.54..0.80)
            float reachDown = (float) (OrbitRifleKinematics.smooth((reloadProg - 0.12) / 0.18)
                    * (1.0 - OrbitRifleKinematics.smooth((reloadProg - 0.50) / 0.22)));
            float seatMag = (float) (OrbitRifleKinematics.smooth((reloadProg - 0.54) / 0.16)
                    * (1.0 - OrbitRifleKinematics.smooth((reloadProg - 0.80) / 0.16)));
            otherX = Mth.lerp(env, otherX, -0.45f - 0.78f * seatMag + 0.35f * reachDown);
            otherY = Mth.lerp(env, otherY, sign * (0.22f + 0.42f * seatMag - 0.18f * reachDown));
            otherZ = Mth.lerp(env, otherZ, -sign * (0.24f * reachDown - 0.08f * seatMag));
            bodyX += 0.06f * env - 0.05f * slap;
        }

        // Q Authorization / W Formation: offhand (left-arm wrist terminal) lifts briskly to command!
        double cmdAge = track.age(track.commandStartTime, now);
        if (armorLock < 0.25f && Double.isFinite(cmdAge) && cmdAge < 9.0) {
            float c = (float) OrbitRifleKinematics.pulse(cmdAge, 1.1, 2.6) * motion;
            mainX += 0.24f * c;
            mainY -= sign * 0.14f * c;
            if (track.commandFormation) {
                // W Formation: brisk upward/outward tactical wave directing drones
                otherX = Mth.lerp(c, otherX, -1.96f + model.head.xRot * 0.5f);
                otherY = Mth.lerp(c, otherY, model.head.yRot * 0.6f - sign * 0.18f);
                otherZ = Mth.lerp(c, otherZ, -sign * 0.32f);
            } else {
                // Q Authorization: raise wrist terminal / forward target-lock gesture
                otherX = Mth.lerp(c, otherX, -1.56f + model.head.xRot * 0.7f);
                otherY = Mth.lerp(c, otherY, model.head.yRot * 0.7f + sign * 0.16f);
                otherZ = Mth.lerp(c, otherZ, sign * 0.18f);
            }
            bodyY += sign * 0.12f * c;
        }

        // R2 Fortress deployment cast (when not assembling Sky Armor)
        double fortProg = armorLock < 0.1f ? track.progress(track.fortCastStart, track.fortCastDuration, now) : 0.0;
        if (fortProg > 0.0) {
            float f = (float) (OrbitRifleKinematics.smooth(fortProg / 0.22)
                    * (1.0 - OrbitRifleKinematics.smooth((fortProg - 0.78) / 0.22)));
            mainX = Mth.lerp(f, mainX, -1.32f);
            mainY = Mth.lerp(f, mainY, -sign * 0.34f);
            mainZ = Mth.lerp(f, mainZ, sign * 0.24f);
            otherX = Mth.lerp(f, otherX, -1.48f);
            otherY = Mth.lerp(f, otherY, sign * 0.34f);
            otherZ = Mth.lerp(f, otherZ, -sign * 0.28f);
            bodyX += 0.10f * f;
        }

        // Third-person inspect preview (local player)
        double inspProg = armorLock < 0.1f ? track.inspectProgress(now) : 0.0;
        if (inspProg > 0.0) {
            float hold = (float) (OrbitRifleKinematics.smoother(inspProg / 0.16)
                    * (1.0 - OrbitRifleKinematics.smoother((inspProg - 0.82) / 0.18)));
            float tilt = (float) Math.sin(inspProg * Math.PI * 2.0) * 0.18f;
            mainX = Mth.lerp(hold, mainX, -1.25f + tilt * 0.5f);
            mainY = Mth.lerp(hold, mainY, sign * 0.42f);
            mainZ = Mth.lerp(hold, mainZ, -sign * 0.22f + tilt);
            otherX = Mth.lerp(hold, otherX, -1.12f - tilt * 0.4f);
            otherY = Mth.lerp(hold, otherY, sign * 0.62f);
            bodyY = Mth.lerp(hold, bodyY, sign * 0.14f);
        }

        // E1 Pulse Boost dash lean (rifle mode)
        double dashAge = track.age(track.dashStartTime, now);
        float dashEnv = (Double.isFinite(dashAge) && dashAge < 9.0)
                ? (float) OrbitRifleKinematics.pulse(dashAge, 0.85, 2.8) * motion
                : 0f;
        if (armorLock < 0.3f && dashEnv > 0.01f) {
            float fwd = (float) track.dashForwardRelative(actor);
            float side = (float) track.dashSideRelative(actor);
            bodyX += 0.34f * dashEnv * Math.max(0.35f, fwd);
            bodyZ -= 0.26f * dashEnv * side;
            mainX = Mth.lerp(dashEnv, mainX, -0.58f);
            otherX = Mth.lerp(dashEnv, otherX, 0.38f);
            otherZ -= sign * 0.32f * dashEnv;
        }

        // =====================================================================
        // 2. SKY ARMOR MECH RIG (blended cleanly via armorLock 0..1)
        // =====================================================================
        float brace = QinuoClient.phase(armorLock, 0.08f, 0.56f);
        float leftArmX = left ? mainX : otherX;
        float leftArmY = left ? mainY : otherY;
        float leftArmZ = left ? mainZ : otherZ;
        float rightArmX = left ? otherX : mainX;
        float rightArmY = left ? otherY : mainY;
        float rightArmZ = left ? otherZ : mainZ;

        float leftLegZ = 0f, rightLegZ = 0f;
        float leftLegXAdd = 0f, rightLegXAdd = 0f;

        // Grounded rifle stance subtle foot split (only when standing still)
        if (brace < 0.8f && calm > 0.05f) {
            float stance = calm * (1f - brace);
            leadLeg.xRot -= 0.11f * stance;
            trailLeg.xRot += 0.12f * stance;
            leadLeg.zRot += sign * 0.055f * stance;
            trailLeg.zRot -= sign * 0.055f * stance;
        }
        if (armorLock < 0.3f && dashEnv > 0.01f) {
            leadLeg.xRot -= 0.42f * dashEnv;
            trailLeg.xRot += 0.56f * dashEnv;
        }

        if (brace > 0.001f) {
            float assembleMid = (float) Math.sin(Math.clamp(armorLock, 0f, 1f) * Math.PI);
            float hoverAir = (!actor.onGround() && armorLock > 0.5f) ? 1.0f : 0.0f;

            // Heavy mech combat stance: authoritative forward-ready arms, squared wide shoulders, power breathing.
            float mBodyX = 0.06f + breath * 1.1f + 0.09f * sprint + 0.14f * hoverAir - 0.10f * assembleMid;
            float mBodyY = 0f;
            float mBodyZ = 0f;

            float spread = 0.25f + 0.32f * (1f - QinuoClient.phase(armorLock, 0.56f, 0.92f)) + 0.14f * assembleMid;
            float mLeftX = -0.48f + model.head.xRot * 0.36f + breath * 1.4f;
            float mRightX = -0.48f + model.head.xRot * 0.36f + breath * 1.4f;
            float mLeftY = -0.09f + model.head.yRot * 0.25f;
            float mRightY = 0.09f + model.head.yRot * 0.25f;
            float mLeftZ = -spread;
            float mRightZ = spread;

            // Mech sprint heavy stride arm swing
            if (sprint > 0.01f) {
                float swing = (float) Math.sin(walkPos) * walkSpeed * 0.45f * sprint * motion;
                mLeftX += swing + 0.12f * sprint;
                mRightX -= swing - 0.12f * sprint;
            }
            // Mech hover legs tucked slightly back, arms swept slightly back
            if (hoverAir > 0.01f) {
                leftLegXAdd += 0.28f * hoverAir;
                rightLegXAdd += 0.16f * hoverAir;
                mLeftX += 0.24f * hoverAir;
                mRightX += 0.24f * hoverAir;
                mLeftZ -= 0.14f * hoverAir;
                mRightZ += 0.14f * hoverAir;
            }

            // Mech alternating dual-cannon shooting (arms raise to aim at target and recoil alternately!)
            double lShot = track.age(track.leftArmorShotTime, now);
            double rShot = track.age(track.rightArmorShotTime, now);
            float lAim = (Double.isFinite(lShot) && lShot < 9.0)
                    ? (float) OrbitRifleKinematics.pulse(lShot, 0.35, 3.2) : 0f;
            float rAim = (Double.isFinite(rShot) && rShot < 9.0)
                    ? (float) OrbitRifleKinematics.pulse(rShot, 0.35, 3.2) : 0f;
            float lKick = (Double.isFinite(lShot) && lShot < 6.0)
                    ? (float) OrbitRifleKinematics.pulse(lShot, 0.30, 1.3) * motion : 0f;
            float rKick = (Double.isFinite(rShot) && rShot < 6.0)
                    ? (float) OrbitRifleKinematics.pulse(rShot, 0.30, 1.3) * motion : 0f;
            float combatAim = Math.max(lAim, rAim);
            if (combatAim > 0.01f) {
                float aimPitch = -1.48f + model.head.xRot * 0.85f;
                float lWeight = Math.max(lAim, combatAim * 0.65f);
                float rWeight = Math.max(rAim, combatAim * 0.65f);
                mLeftX = Mth.lerp(lWeight, mLeftX, aimPitch) - 0.28f * lKick;
                mRightX = Mth.lerp(rWeight, mRightX, aimPitch) - 0.28f * rKick;
                mLeftY = Mth.lerp(lWeight, mLeftY, model.head.yRot * 0.65f - 0.05f);
                mRightY = Mth.lerp(rWeight, mRightY, model.head.yRot * 0.65f + 0.05f);
                mLeftZ = Mth.lerp(lWeight, mLeftZ, -0.14f - 0.10f * lKick);
                mRightZ = Mth.lerp(rWeight, mRightZ, 0.14f + 0.10f * rKick);
                mBodyY += (rKick - lKick) * 0.12f;
                mBodyX -= (lKick + rKick) * 0.045f;
            }

            // Mech Q (Starlight Beam): dual arms converge forward for charge -> heavy blast recoil
            double qChg = track.progress(track.qChargeStart, track.qChargeDuration, now);
            double qFire = track.age(track.qFireStart, now);
            if (qChg > 0.0) {
                float q = (float) OrbitRifleKinematics.smoother(qChg);
                float vib = reduced ? 0f : (float) Math.sin(now * 2.5) * 0.03f * q;
                mLeftX = Mth.lerp(q, mLeftX, -1.56f + model.head.xRot * 0.8f) + vib;
                mRightX = Mth.lerp(q, mRightX, -1.56f + model.head.xRot * 0.8f) - vib;
                mLeftY = Mth.lerp(q, mLeftY, -0.28f + model.head.yRot * 0.7f);
                mRightY = Mth.lerp(q, mRightY, 0.28f + model.head.yRot * 0.7f);
                mLeftZ = Mth.lerp(q, mLeftZ, -0.12f);
                mRightZ = Mth.lerp(q, mRightZ, 0.12f);
                mBodyX += 0.12f * q;
            }
            if (Double.isFinite(qFire) && qFire < 10.0) {
                float qf = (float) OrbitRifleKinematics.pulse(qFire, 0.45, 2.6) * motion;
                mLeftX = Mth.lerp(qf, mLeftX, -1.86f + model.head.xRot * 0.7f);
                mRightX = Mth.lerp(qf, mRightX, -1.86f + model.head.xRot * 0.7f);
                mLeftZ -= 0.24f * qf;
                mRightZ += 0.24f * qf;
                mBodyX -= 0.18f * qf;
            }

            // Mech W (Dual Plasma Blades - Two-stage torso-coupled heavy cleave!)
            double w1 = track.progress(track.wFirstStart, track.wFirstDuration, now);
            double w2 = track.progress(track.wSecondStart, track.wSecondDuration, now);
            if (w2 > 0.0) {
                float wind = (float) (OrbitRifleKinematics.smooth(w2 / 0.22)
                        * (1.0 - OrbitRifleKinematics.smooth((w2 - 0.22) / 0.20)));
                float slash = (float) (OrbitRifleKinematics.smooth((w2 - 0.18) / 0.26)
                        * (1.0 - OrbitRifleKinematics.smooth((w2 - 0.64) / 0.36)));
                float act = Math.max(wind, slash);
                // Flare both arms wide then snap into a twin X-cross cleave across the chest!
                mLeftX = Mth.lerp(act, mLeftX, -1.35f * wind - 1.62f * slash);
                mRightX = Mth.lerp(act, mRightX, -1.35f * wind - 1.62f * slash);
                mLeftY = Mth.lerp(act, mLeftY, 0.45f * wind - 0.66f * slash);
                mRightY = Mth.lerp(act, mRightY, -0.45f * wind + 0.66f * slash);
                mLeftZ = Mth.lerp(act, mLeftZ, -0.95f * wind + 0.18f * slash);
                mRightZ = Mth.lerp(act, mRightZ, 0.95f * wind - 0.18f * slash);
                mBodyX += -0.14f * wind + 0.24f * slash;
            } else if (w1 > 0.0) {
                float wind = (float) (OrbitRifleKinematics.smooth(w1 / 0.22)
                        * (1.0 - OrbitRifleKinematics.smooth((w1 - 0.22) / 0.18)));
                float slash = (float) (OrbitRifleKinematics.smooth((w1 - 0.18) / 0.30)
                        * (1.0 - OrbitRifleKinematics.smooth((w1 - 0.68) / 0.32)));
                float act = Math.max(wind, slash);
                // Stage 1: strong torso twist + right-arm wide inward diagonal cleave while left arm coils!
                mBodyY += -0.46f * wind + 0.54f * slash;
                mBodyX += -0.08f * wind + 0.18f * slash;
                mRightX = Mth.lerp(act, mRightX, -1.85f * wind - 1.48f * slash);
                mRightY = Mth.lerp(act, mRightY, -0.52f * wind + 0.82f * slash);
                mRightZ = Mth.lerp(act, mRightZ, 0.88f * wind - 0.22f * slash);
                mLeftX = Mth.lerp(act, mLeftX, -0.82f * act);
                mLeftY = Mth.lerp(act, mLeftY, 0.35f * act);
                mLeftZ = Mth.lerp(act, mLeftZ, -0.68f * act);
            }

            // Mech E Dash: rocket-boost forward lean with swept-back arms
            if (dashEnv > 0.01f) {
                float fwd = (float) track.dashForwardRelative(actor);
                float side = (float) track.dashSideRelative(actor);
                mBodyX += 0.38f * dashEnv * Math.max(0.4f, fwd);
                mBodyZ -= 0.24f * dashEnv * side;
                mLeftX = Mth.lerp(dashEnv, mLeftX, 0.56f);
                mRightX = Mth.lerp(dashEnv, mRightX, 0.56f);
                mLeftZ = Mth.lerp(dashEnv, mLeftZ, -0.44f);
                mRightZ = Mth.lerp(dashEnv, mRightZ, 0.44f);
                leftLegXAdd += 0.48f * dashEnv;
                rightLegXAdd += 0.28f * dashEnv;
            }

            // Mech R (Final Salvo): grand power stance charge -> full dual-arm cannon burst
            double rChg = track.progress(track.rChargeStart, track.rChargeDuration, now);
            double rFire = track.age(track.rFireStart, now);
            if (rChg > 0.0) {
                float r = (float) OrbitRifleKinematics.smoother(rChg);
                float vib = reduced ? 0f : (float) Math.sin(now * 2.8) * 0.035f * r;
                mLeftX = Mth.lerp(r, mLeftX, -1.24f + model.head.xRot * 0.5f) + vib;
                mRightX = Mth.lerp(r, mRightX, -1.24f + model.head.xRot * 0.5f) - vib;
                mLeftY = Mth.lerp(r, mLeftY, 0.22f);
                mRightY = Mth.lerp(r, mRightY, -0.22f);
                mLeftZ = Mth.lerp(r, mLeftZ, -0.64f);
                mRightZ = Mth.lerp(r, mRightZ, 0.64f);
                mBodyX -= 0.14f * r;
                leftLegZ -= 0.10f * r;
                rightLegZ += 0.10f * r;
            }
            if (Double.isFinite(rFire) && rFire < 11.0) {
                float rf = (float) OrbitRifleKinematics.pulse(rFire, 0.40, 3.0) * motion;
                mLeftX = Mth.lerp(rf, mLeftX, -1.78f + model.head.xRot * 0.6f);
                mRightX = Mth.lerp(rf, mRightX, -1.78f + model.head.xRot * 0.6f);
                mLeftZ = Mth.lerp(rf, mLeftZ, -0.34f);
                mRightZ = Mth.lerp(rf, mRightZ, 0.34f);
                mBodyX -= 0.22f * rf;
            }

            leftArmX = Mth.lerp(brace, leftArmX, mLeftX);
            leftArmY = Mth.lerp(brace, leftArmY, mLeftY);
            leftArmZ = Mth.lerp(brace, leftArmZ, mLeftZ);
            rightArmX = Mth.lerp(brace, rightArmX, mRightX);
            rightArmY = Mth.lerp(brace, rightArmY, mRightY);
            rightArmZ = Mth.lerp(brace, rightArmZ, mRightZ);
            bodyX = Mth.lerp(brace, bodyX, mBodyX);
            bodyY = Mth.lerp(brace, bodyY, mBodyY);
            bodyZ = Mth.lerp(brace, bodyZ, mBodyZ);
            headYawOffset = Mth.lerp(brace, headYawOffset, -mBodyY * 0.5f);

            leftLegZ -= (0.125f + 0.04f * calm) * brace;
            rightLegZ += (0.125f + 0.04f * calm) * brace;
            if (calm > 0.05f) {
                leftLegXAdd -= 0.08f * calm * brace;
                rightLegXAdd += 0.09f * calm * brace;
            }
        }

        // Apply final computed angles cleanly
        model.body.xRot += bodyX;
        model.body.yRot += bodyY;
        model.body.zRot += bodyZ;
        model.head.yRot += headYawOffset;

        model.leftArm.xRot = leftArmX;
        model.leftArm.yRot = leftArmY;
        model.leftArm.zRot = leftArmZ;
        model.rightArm.xRot = rightArmX;
        model.rightArm.yRot = rightArmY;
        model.rightArm.zRot = rightArmZ;

        model.leftLeg.xRot += leftLegXAdd;
        model.rightLeg.xRot += rightLegXAdd;
        model.leftLeg.zRot += leftLegZ;
        model.rightLeg.zRot += rightLegZ;
    }

    /**
     * Custom third-person rifle rendering during reload or inspection so observers see
     * the canted rifle and moving magazine cleanly. Returns true when replacing vanilla submission.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean submit(ArmedModel model, ArmedEntityRenderState state, ItemStack item,
                                 HumanoidArm arm, PoseStack stack, SubmitNodeCollector out, int light) {
        if (!item.is(ModItems.ORBIT.get()) || arm != state.mainArm
                || !(state instanceof AvatarRenderState avatar) || !ClientDataHolder.modEnabled()) {
            return false;
        }
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(HeroStage.actor(avatar) instanceof AbstractClientPlayer actor)
                || !actor.isAlive()) {
            return false;
        }
        if (controlling(actor)) return true;
        var track = OrbitPoseTracker.peek(actor);
        if (track == null) return false;
        float partial = state.ageInTicks - (float) Math.floor(state.ageInTicks);
        double now = actor.tickCount + partial;
        var localView = actor == mc.player ? QinuoClient.view() : null;
        double reloadProg = track.sampleReloadProgress(now,
                localView != null ? localView.reload() : 0,
                localView != null ? localView.source() : 0, partial);
        double inspProg = track.inspectProgress(now);
        if (reloadProg <= 0.0 && inspProg <= 0.0) return false;

        boolean left = arm == HumanoidArm.LEFT;
        int sign = left ? -1 : 1;
        stack.pushPose();
        try {
            model.translateToHand(state, arm, stack);
            stack.rotate(Axis.XP.rotationDegrees(-90.0F));
            stack.rotate(Axis.YP.rotationDegrees(180.0F));
            stack.translate((left ? -1 : 1) / 16.0F, 0.125F, -0.625F);

            float cant = 0f;
            float magDrop = 0f;
            if (reloadProg > 0.0) {
                float env = (float) (OrbitRifleKinematics.smooth(reloadProg / 0.16)
                        * (1.0 - OrbitRifleKinematics.smooth((reloadProg - 0.84) / 0.16)));
                cant = 28f * env;
                if (reloadProg < 0.48) {
                    magDrop = (float) OrbitRifleKinematics.smoother((reloadProg - 0.14) / 0.32);
                } else if (reloadProg < 0.56) {
                    magDrop = 1.0f;
                } else {
                    magDrop = 1.0f - (float) OrbitRifleKinematics.smoother((reloadProg - 0.56) / 0.20);
                }
            } else if (inspProg > 0.0) {
                float hold = (float) (OrbitRifleKinematics.smoother(inspProg / 0.16)
                        * (1.0 - OrbitRifleKinematics.smoother((inspProg - 0.82) / 0.18)));
                cant = 42f * hold * (float) Math.sin(inspProg * Math.PI);
                if (inspProg >= 0.16 && inspProg <= 0.38) {
                    magDrop = 0.35f * (float) Math.sin(Math.clamp((inspProg - 0.16) / 0.22, 0.0, 1.0) * Math.PI);
                }
            }

            stack.rotate(Axis.ZP.rotationDegrees(sign * cant));
            var ctx = left ? ItemDisplayContext.THIRD_PERSON_LEFT_HAND : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
            ClientItemRenderer.submit(actor, item, ctx, stack, out, light);

            if (magDrop > 0.03f && magDrop < 0.96f) {
                var mag = item.copy();
                mag.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:orbit_mag"));
                stack.pushPose();
                stack.translate(sign * 0.04f * magDrop, -0.24f * magDrop, 0.02f);
                ClientItemRenderer.submit(actor, mag, ctx, stack, out, light);
                stack.popPose();
            }
        } finally {
            stack.popPose();
        }
        return true;
    }
}
