package com.myriad.client.firstperson.ranged;

import com.myriad.client.firstperson.ranged.YikeWeaponView;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.YikeClientState;
import com.myriad.client.firstperson.WeaponBodyPose;
import com.myriad.client.firstperson.WeaponCastLight;
import com.myriad.client.firstperson.WeaponHands;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.client.*;
import com.myriad.character.skills.yike.YikeWeaponAnimation;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.*;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.*;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.Vec3;
import com.myriad.client.platform.HandRenderContext;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Weapon-local hinges. The hand stays on the exposed grip in both views, never on a barrel. */
public final class YikeWeaponView {
    private static Object owner, world;
    private static double inspectStart = Double.NEGATIVE_INFINITY;
    private static int inspectSoundStage;

    private YikeWeaponView(){}

    private static boolean eligible(Minecraft mc) {
        return mc.player != null && mc.level != null && ClientDataHolder.modEnabled()
                && "yike".equals(ClientDataHolder.characterId())
                && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.player.getMainHandItem().is(ModItems.HONG_LIE.get())
                && mc.getCameraEntity() == mc.player
                && mc.gui.screen() == null && !RespawnSpectatorView.isActive()
                && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && !mc.player.isUsingItem() && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    public static void reset() {
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectSoundStage = 0;
        owner = null;
        world = null;
        YikeCannonPoseTracker.reset();
        YikeCannonCamera.reset();
    }

    public static void clearOwner(int entityId) {
        YikeCannonPoseTracker.clear(entityId);
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getId() == entityId) reset();
    }

    public static void receivePose(WeaponPosePayload payload, LivingEntity actor) {
        YikeCannonPoseTracker.receive(payload, actor);
    }

    public static void applyImpact(PoseStack stack) {
        YikeCannonCamera.apply(stack);
    }

    private static boolean inspecting(double now) {
        return Double.isFinite(now) && Double.isFinite(inspectStart)
                && now >= inspectStart && now < inspectStart + YikeWeaponAnimation.INSPECT_DURATION;
    }

    public static double inspectProgress(double now) {
        if (!inspecting(now)) return 0.0;
        return (now - inspectStart) / YikeWeaponAnimation.INSPECT_DURATION;
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!eligible(mc)) {
            if (owner != null || Double.isFinite(inspectStart)) reset();
            return;
        }
        if (owner != mc.player || world != mc.level) {
            reset();
            owner = mc.player;
            world = mc.level;
        }
        if (mc.player.isSprinting() || ClientDataHolder.buffTicks("g1_stun") > 0
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0) {
            inspectStart = Double.NEGATIVE_INFINITY;
            inspectSoundStage = 0;
        }
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!eligible(mc) || mc.player.isSprinting()
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        if (owner != mc.player || world != mc.level) {
            reset();
            owner = mc.player;
            world = mc.level;
        }
        var state = YikeClientState.get(mc.player.getId());
        if (state != null && (state.mode() > 0 || state.windup() >= 0)) return;
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (inspecting(now)) return;
        inspectStart = now;
        inspectSoundStage = 0;
        mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                com.myriad.registry.ModSounds.yike("deploy"),
                net.minecraft.sounds.SoundSource.PLAYERS, .26f, 1.12f, false);
    }

    public static boolean render(HandRenderContext e){
        var mc=Minecraft.getInstance();
        if(mc.player==null||mc.level==null||!ClientDataHolder.modEnabled()||!"yike".equals(ClientDataHolder.characterId())
            ||!mc.player.isAlive()||mc.player.isSpectator()||!mc.player.getMainHandItem().is(ModItems.HONG_LIE.get())
            ||!mc.options.getCameraType().isFirstPerson()||mc.getCameraEntity()!=mc.player||mc.gui.screen()!=null
            ||RespawnSpectatorView.isActive()||e.isCanceled())return false;
        if(e.getHand()==InteractionHand.OFF_HAND){if(mc.player.getOffhandItem().isEmpty()){e.setCanceled(true);return true;}return false;}
        if (!e.getItemStack().is(ModItems.HONG_LIE.get())) return false;
        if (owner != mc.player || world != mc.level) { reset(); owner = mc.player; world = mc.level; }
        var state=YikeClientState.get(mc.player.getId());var pose=YikeClientState.weaponPose(mc.player.getId(),e.getPartialTick());
        var snap=YikeCannonPoseTracker.sample(mc.player,e.getPartialTick());
        boolean left=mc.player.getMainArm()==HumanoidArm.LEFT;float mirror=left?-1:1;
        double basicAge=WeaponBodyPose.cannonBasicAge(mc.player,e.getPartialTick());
        var basic=YikeWeaponAnimation.basicMotion(basicAge);
        double shotAge = WeaponBodyPose.cannonShotAge(mc.player,e.getPartialTick());
        double beamAge = YikeClientState.beamAge(mc.player.getId(),e.getPartialTick());
        double kick = WeaponBodyPose.cannonKick(mc.player,shotAge);
        boolean combatActive = state!=null && (state.mode()>0 || state.windup()>=0) || kick>0
                || Double.isFinite(basicAge) || beamAge < 3 || snap.recoilWeight() > 0.05f || snap.denialWeight() > 0.05f;
        double now = mc.player.tickCount + e.getPartialTick();
        if (combatActive || mc.player.isSprinting() || ClientDataHolder.buffTicks("g1_stun") > 0) {
            inspectStart = Double.NEGATIVE_INFINITY;
            inspectSoundStage = 0;
        }
        boolean inspecting = !combatActive && inspecting(now);
        double inspectProg = inspecting ? inspectProgress(now) : 0.0;
        YikeWeaponAnimation.InspectFrame inspectFrame = inspecting ? YikeWeaponAnimation.inspectSample(inspectProg, left) : null;

        Vector3f palm;
        Vector3f axis;
        Matrix4f base;
        float supportWeight = 0f;
        if (inspectFrame != null) {
            pose = inspectFrame.weaponPose();
            palm = new Vector3f((float) inspectFrame.palmX(), (float) inspectFrame.palmY(), (float) inspectFrame.palmZ());
            axis = new Vector3f((float) inspectFrame.axisX(), (float) inspectFrame.axisY(), (float) inspectFrame.axisZ()).normalize();
            WeaponMicroMotion.apply(e, .26, true);
            e.holdEquipped();
            palm.y -= .44f * e.getEquipProgress();
            base = basis(palm, axis)
                    .rotateY((float) Math.toRadians(inspectFrame.rollDeg()))
                    .translate(0f, (float) (pose.recoil() / 16.0), 0f);
            if (inspectProg >= 0.72 && inspectSoundStage < 3) {
                inspectSoundStage = 3;
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        com.myriad.registry.ModSounds.yike("close"),
                        net.minecraft.sounds.SoundSource.PLAYERS, .28f, 1.05f, false);
            } else if (inspectProg >= 0.46 && inspectSoundStage < 2) {
                inspectSoundStage = 2;
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        com.myriad.registry.ModSounds.yike("mark"),
                        net.minecraft.sounds.SoundSource.PLAYERS, .24f, 1.28f, false);
            } else if (inspectProg >= 0.25 && inspectSoundStage < 1) {
                inspectSoundStage = 1;
                mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        com.myriad.registry.ModSounds.yike("mark"),
                        net.minecraft.sounds.SoundSource.PLAYERS, .18f, 1.04f, false);
            }
        } else {
            inspectSoundStage = 0;
            boolean reduced = LobbyClient.reducedMotion();
            var layout=YikeWeaponAnimation.firstPersonLayout(state==null?0:state.mode(),pose.aimBlend(),left,basicAge);
            palm=new Vector3f((float)layout.palmX(),(float)layout.palmY(),(float)layout.palmZ());
            axis=new Vector3f(-.16f*mirror,.26f,-.95f).normalize();
            var aim=state==null?mc.player.getLookAngle():YikeClientState.weaponAim(mc.player.getId(),e.getPartialTick());
            Vec3 camera=mc.player.getLookAngle();var rightParts=YikeWeaponAnimation.screenRight(camera.x,camera.z,mc.player.getYRot());
            Vec3 right=new Vec3(rightParts[0],rightParts[1],rightParts[2]),up=right.cross(camera).normalize();
            var targetAxis=new Vector3f((float)aim.dot(right),(float)aim.dot(up),(float)-aim.dot(camera)).normalize();
            // Rotate the weapon and hand together; the camera remains fully responsive.
            var turn=new Quaternionf().rotationTo(axis,targetAxis);
            float tracking=tracking(mc.player,state,pose,e.getPartialTick());
            new Quaternionf().slerp(turn,tracking).transform(axis);

            // Smooth sprint low-carry + smooth sprint-to-action blend-in (never clips near plane or crosshair).
            float sprintW = YikeCannonHeldView.smooth(snap.sprintWeight()) * (1f - Math.clamp(tracking, 0f, 1f));
            float rollDeg = 0f;
            if (sprintW > 0.001f) {
                float bob = reduced ? 0f : (float) Math.sin(snap.walkPos() * 0.6662f);
                palm.x += (0.068f + 0.022f * bob) * mirror * sprintW;
                palm.y += (-0.172f - 0.018f * Math.abs(bob)) * sprintW;
                palm.z += 0.075f * sprintW;
                axis.x += (-0.36f + 0.05f * bob) * mirror * sprintW;
                axis.y += -0.24f * sprintW;
                axis.normalize();
                rollDeg += -32f * mirror * sprintW;
            }

            // Skill-specific first-person weight, charge elevation, recoil & vibration shaping.
            float qCharge = YikeCannonHeldView.smooth(snap.qChargeWeight());
            float heavyCharge = YikeCannonHeldView.smooth(snap.heavyChargeWeight());
            float beamCharge = YikeCannonHeldView.smooth(snap.beamChargeWeight());
            float beamHold = YikeCannonHeldView.smooth(snap.beamWeight());
            float fixedHold = YikeCannonHeldView.smooth(snap.fixedWeight());
            float mobileHold = YikeCannonHeldView.smooth(snap.mobileWeight());
            float denial = snap.denialWeight();
            float skillRecoil = snap.recoilWeight() * snap.recoilPower();

            if (qCharge > 0.001f) {
                float vib = reduced ? 0f : (float) Math.sin(now * 2.2) * 0.005f * qCharge;
                palm.x += (-0.032f * mirror + vib) * qCharge;
                palm.y += 0.022f * qCharge;
                palm.z += 0.038f * qCharge;
                axis.y += 0.025f * qCharge;
                axis.normalize();
            }
            if (heavyCharge > 0.001f) {
                // R-A Distant Bombardment: unmistakable heavy artillery elevation + primed draw-back.
                float vib = reduced ? 0f : (float) Math.sin(now * 2.6) * 0.007f * heavyCharge;
                palm.x += (-0.022f * mirror + vib) * heavyCharge;
                palm.y += (-0.042f + vib * 0.5f) * heavyCharge;
                palm.z += 0.065f * heavyCharge;
                axis.y += 0.24f * heavyCharge;
                axis.normalize();
                rollDeg += 6.5f * mirror * heavyCharge;
            }
            if (beamCharge > 0.001f || beamHold > 0.001f) {
                float b = Math.max(beamCharge, beamHold);
                float vibAmp = beamHold > 0.2f ? 0.006f : 0.004f * beamCharge;
                float vibX = reduced ? 0f : (float) Math.sin(now * 3.1) * vibAmp;
                float vibY = reduced ? 0f : (float) Math.cos(now * 2.7) * vibAmp * 0.7f;
                palm.x += (-0.036f * mirror) * b + vibX;
                palm.y += (-0.015f * beamCharge + 0.012f * beamHold) + vibY;
                palm.z += (0.045f * beamCharge + 0.055f * beamHold);
                rollDeg += 3.5f * mirror * beamCharge;
            }
            if (fixedHold > 0.001f) {
                palm.y += -0.024f * fixedHold;
                palm.z += 0.022f * fixedHold;
            }
            if (mobileHold > 0.001f) {
                float mobileSway = reduced ? 0f : (float) Math.sin(snap.walkPos() * 0.6662f) * snap.walkSpeed() * 0.016f;
                palm.x += mobileSway * mirror * mobileHold;
                rollDeg += -8.5f * mirror * mobileHold;
            }
            if (denial > 0.001f) {
                float sweep = (float) Math.sin(Math.PI * snap.denialProgress());
                palm.x += (0.055f * denial - 0.028f * sweep) * mirror;
                palm.y += -0.038f * denial;
                axis.x += 0.14f * mirror * denial;
                axis.y += -0.08f * denial;
                axis.normalize();
                rollDeg += 16f * mirror * denial;
            }

            if (basic.recoil() > 0) {
                axis.y += (float) (.052 * basic.recoil());
                axis.normalize();
            }
            if (skillRecoil > 0.01f && !Double.isFinite(basicAge)) {
                axis.y += 0.075f * skillRecoil;
                axis.normalize();
                rollDeg += 4.2f * mirror * skillRecoil;
            }
            var body=WeaponBodyPose.firstPersonCannon(mc.player,e.getPartialTick());
            var local=body.wrist(left);
            local.transformDirection(axis).normalize();
            local.transformPosition(palm);
            double beamPush = beamAge < 0 || beamAge >= 3 ? 0 : .038 * Math.sin(Math.PI * beamAge / 3);
            double swayWeight = state!=null && state.mode()==1 ? .14 : state!=null && state.mode()==2 ? .28
                    : state!=null && state.mode()==3 ? .12 : (sprintW > 0.1f ? .24 : .40);
            WeaponMicroMotion.apply(e,swayWeight,combatActive);
            if (combatActive) e.holdEquipped();
            palm.y -= .44f * e.getEquipProgress();
            double extraRecoil = Double.isFinite(basicAge) ? 0 : Math.max(kick, 0.085 * skillRecoil);
            base=basis(palm,axis)
                    .rotateY((float) Math.toRadians(rollDeg))
                    .translate(0,(float)(beamPush-extraRecoil),0);
            supportWeight = body.support();
        }
        WeaponHands.draw(e,left,base.transformPosition(new Vector3f()));
        WeaponHands.support(e,left,base.transformPosition(new Vector3f(-mirror*.08f,.42f,.02f)),supportWeight);
        var stack=e.getPoseStack();
        stack.pushPose();try{stack.mulPose(base);parts(mc.player,stack,e.getSubmitNodeCollector(),e.getPackedLight(),pose,mc.level.getGameTime()+e.getPartialTick());}finally{stack.popPose();}
        if (inspectFrame != null) {
            int prisms = ClientDataHolder.syncedCounter(com.myriad.character.skills.yike.RefractionPrisms.COUNTER_KEY);
            int marks = ClientDataHolder.syncedCounter(com.myriad.character.skills.yike.RainbowCalibration.MARKS_COUNTER);
            var pd = ClientDataHolder.get();
            boolean shielded = pd != null && pd.shield() > 0.5f;
            com.myriad.client.firstperson.AttackTrailRenderer.submit(e,
                    inspectSpectrumQuads(base, inspectFrame, now, prisms, marks, shielded,
                            LobbyClient.reducedMotion()));
        } else {
            double lightAge=Double.isFinite(basicAge)?basicAge:Math.min(shotAge,beamAge);
            WeaponCastLight.submit(e,base,new Vector3f(0,(14.68f+(float)pose.ringSlide())/16,0),new Vector3f(0,1,0),
                    lightAge,Double.isFinite(basicAge)?1.4:2.8,Double.isFinite(basicAge)?.12:.18,.055,0xFFD0A7);
        }
        e.setCanceled(true);return true;
    }

    /** Pure-math basis + inspect transform helper shared with 30/60/120 fps GameTest verification. */
    public static Matrix4f inspectMatrix(double progress, boolean left) {
        var f = YikeWeaponAnimation.inspectSample(progress, left);
        var palm = new Vector3f((float) f.palmX(), (float) f.palmY(), (float) f.palmZ());
        var axis = new Vector3f((float) f.axisX(), (float) f.axisY(), (float) f.axisZ()).normalize();
        return basis(palm, axis)
                .rotateY((float) Math.toRadians(f.rollDeg()))
                .translate(0f, (float) (f.weaponPose().recoil() / 16.0), 0f);
    }

    /**
     * Pure-math prismatic optical reticle, rainbow calibration arcs, and live Refraction Prism /
     * Rainbow Mark diamond nodes projected ahead of Hong Lie's spinning collimator during inspect.
     */
    public static java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> inspectSpectrumQuads(
            Matrix4f base, YikeWeaponAnimation.InspectFrame f, double now,
            int prisms, int marks, boolean shielded, boolean reduced) {
        double pulse = f.spectrumPulse();
        if (pulse <= 0.01) return java.util.List.of();
        float muzzleY = (14.4f + (float) f.weaponPose().ringSlide()) / 16f;
        var muzzleF = base.transformPosition(new Vector3f(0f, muzzleY, 0f));
        var coreF = base.transformPosition(new Vector3f(0f, 9.4f / 16f, 0f));
        if (!Float.isFinite(muzzleF.x) || !Float.isFinite(muzzleF.z) || muzzleF.z > -0.15f) {
            return java.util.List.of();
        }
        var muzzle = new Vec3(muzzleF.x, muzzleF.y, muzzleF.z);
        var core = new Vec3(coreF.x, coreF.y, coreF.z);
        var out = new java.util.ArrayList<com.myriad.character.ability.AbilityVfxGeometry.Quad>(40);
        float env = (float) pulse;

        // 1. Concentric collimator optical ring (YIKE_HD_RING, cyan -> core white).
        double ringR = 0.105 + 0.032 * env;
        addSquareQuad(out, muzzle, ringR, ringR, now * 0.14,
                com.myriad.character.ability.AbilityVfxMaterials.YIKE_HD_RING,
                0x5DDEFF, 0.86f * env);

        // 2. Tri-chromatic dispersion calibration arcs cycling cyan / violet / magenta.
        int[] spectrum = {0x5DDEFF, 0xA88AFF, 0xFF6AAE};
        int arcCount = reduced ? 1 : 3;
        for (int i = 0; i < arcCount; i++) {
            double arcR = ringR * (0.84 + 0.22 * i);
            double rot = now * (0.18 - 0.06 * i) + i * (Math.PI * 2.0 / 3.0);
            addSquareQuad(out, muzzle.add(0, 0, -0.008 * i), arcR, arcR, rot,
                    com.myriad.character.ability.AbilityVfxMaterials.YIKE_HD_ARC,
                    spectrum[i], (0.76f - 0.12f * i) * env);
        }

        // 3. Live Refraction Prisms & Rainbow Calibration marks orbiting OUTSIDE the splayed ceramic petals.
        int nodes = Math.max(1, Math.min(3, Math.max(prisms, marks)));
        if (reduced) nodes = Math.min(nodes, 2);
        double nodeOrbit = ringR * ((prisms > 0 || marks > 0) ? 1.56 : 1.24);
        for (int i = 0; i < nodes; i++) {
            double a = now * 0.24 + i * (Math.PI * 2.0 / nodes);
            var pt = muzzle.add(Math.cos(a) * nodeOrbit, Math.sin(a) * nodeOrbit * 0.84, 0.035 + Math.sin(a) * 0.025);
            if (pt.z > -0.15) continue;
            int tint = (marks > 0 && i < marks) ? 0xFF6AAE : (prisms > 0 && i < prisms ? 0xA88AFF : 0x5DDEFF);
            double sz = (marks > 0 || prisms > 0) ? 0.068 : 0.038;
            addSquareQuad(out, pt, sz, sz, -a,
                    com.myriad.character.ability.AbilityVfxMaterials.YIKE_HD_SPARK, tint, 0.96f * env);
        }
        if (prisms > 0 || marks > 0) {
            addSquareQuad(out, muzzle.add(0, 0, 0.018), ringR * 1.48, ringR * 1.48, -now * 0.16,
                    com.myriad.character.ability.AbilityVfxMaterials.YIKE_HD_ARC,
                    marks >= 2 ? 0xFF6AAE : 0xA88AFF, 0.88f * env);
        }

        // 4. Photon emitter spine link beam when prisms/marks or shield are active (or peak focus).
        if (!reduced && (prisms > 0 || marks > 0 || shielded || env > 0.65f)) {
            var dir = muzzle.subtract(core);
            if (dir.lengthSqr() > 1e-6) {
                var side = new Vec3(-dir.y, dir.x, 0);
                if (side.lengthSqr() < 1e-6) side = new Vec3(1, 0, 0);
                side = side.normalize().scale(0.022 * env);
                int beamColor = marks >= 2 ? 0xFF6AAE : (prisms > 0 ? 0xA88AFF : 0xF1FCFF);
                float alpha = 0.72f * env;
                out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(
                        core.subtract(side), muzzle.subtract(side), muzzle.add(side), core.add(side),
                        beamColor, alpha, com.myriad.character.ability.AbilityVfxMaterials.YIKE_HD_STREAM, false, 0f, 1f, 0f, 1f));
                out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(
                        core.add(side), muzzle.add(side), muzzle.subtract(side), core.subtract(side),
                        beamColor, alpha, com.myriad.character.ability.AbilityVfxMaterials.YIKE_HD_STREAM, true, 0f, 1f, 0f, 1f));
            }
            if (shielded) {
                addSquareQuad(out, core, 0.088, 0.088, -now * 0.16,
                        com.myriad.character.ability.AbilityVfxMaterials.YIKE_HD_RING, 0xF1FCFF, 0.56f * env);
            }
            addSquareQuad(out, muzzle.add(0, 0.02, -0.01), 0.11, 0.11, now * 0.12,
                    com.myriad.character.ability.AbilityVfxMaterials.YIKE_HD_MOTES, 0xF1FCFF, 0.62f * env);
        }
        return out;
    }

    private static void addSquareQuad(
            java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> out,
            Vec3 at, double hw, double hh, double rot, int material, int tint, float alpha) {
        if (alpha < 0.01f || at.z > -0.15) return;
        double c = Math.cos(rot), s = Math.sin(rot);
        Vec3 rx = new Vec3(c * hw, s * hw, 0);
        Vec3 ry = new Vec3(-s * hh, c * hh, 0);
        Vec3 a = at.subtract(rx).subtract(ry);
        Vec3 b = at.add(rx).subtract(ry);
        Vec3 p = at.add(rx).add(ry);
        Vec3 d = at.subtract(rx).add(ry);
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(a, b, p, d, tint, alpha, material, false, 0f, 1f, 0f, 1f));
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(d, p, b, a, tint, alpha, material, true, 0f, 1f, 0f, 1f));
    }
    private static float tracking(LivingEntity actor,com.myriad.network.payload.YikeStatePayload state,YikeWeaponAnimation.Pose pose,float partial) {
        float basicBlend=actor==null?0:WeaponBodyPose.cannonBasicAimBlend(actor,partial);
        float stanceOrWindup=Math.max((float)pose.aimBlend(), state!=null && (state.windup()==2 || state.windup()==6)?state.progress():0);
        return Math.max(stanceOrWindup,basicBlend);
    }
    /** Pure-math first-person sprint low-carry basis shared with 30/60/120 fps GameTests. */
    public static Matrix4f sprintMatrix(float sprintWeight, float walkPos, boolean left, boolean reduced) {
        float mirror = left ? -1f : 1f;
        float sw = YikeCannonHeldView.smooth(sprintWeight);
        var layout = YikeWeaponAnimation.firstPersonLayout(0, 0.0, left, Double.POSITIVE_INFINITY);
        var palm = new Vector3f((float) layout.palmX(), (float) layout.palmY(), (float) layout.palmZ());
        var axis = new Vector3f(-0.16f * mirror, 0.26f, -0.95f).normalize();
        float bob = reduced ? 0f : (float) Math.sin(walkPos * 0.6662f);
        palm.x += (0.068f + 0.022f * bob) * mirror * sw;
        palm.y += (-0.172f - 0.018f * Math.abs(bob)) * sw;
        palm.z += 0.075f * sw;
        axis.x += (-0.36f + 0.05f * bob) * mirror * sw;
        axis.y += -0.24f * sw;
        axis.normalize();
        return basis(palm, axis).rotateY((float) Math.toRadians(-32f * mirror * sw));
    }

    /** Applied before the avatar is submitted; delegates to Yike's 12 px waist-pivoted skeletal rig. */
    public static void pose(HumanoidModel<?> model, HumanoidRenderState state) {
        YikeCannonHeldView.pose(model, state);
    }

    public static boolean held(ArmedModel<ArmedEntityRenderState> model, ArmedEntityRenderState state,
                               ItemStack item, HumanoidArm arm, PoseStack stack,
                               SubmitNodeCollector collector, int light) {
        return YikeCannonHeldView.submit(model, state, item, arm, stack, collector, light, YikeWeaponView::parts);
    }
    private static Matrix4f basis(Vector3f origin,Vector3f axis){
        var y=new Vector3f(axis).normalize();var right=YikeWeaponAnimation.gripRight(y.x,y.y,y.z);
        var x=new Vector3f((float)right[0],(float)right[1],(float)right[2]);var z=new Vector3f(x).cross(y).normalize();
        return new Matrix4f().setColumn(0,new Vector4f(x,0)).setColumn(1,new Vector4f(y,0)).setColumn(2,new Vector4f(z,0)).setColumn(3,new Vector4f(origin,1));
    }
    private static void item(LivingEntity owner,PoseStack stack,SubmitNodeCollector collector,int light,Item item){com.myriad.client.platform.ClientItemRenderer.submit(owner,item.getDefaultInstance(),ItemDisplayContext.NONE,stack,collector,light);}
    private static float partial(float age){return age-(float)Math.floor(age);}
    private static void parts(LivingEntity owner, YikeWeaponAnimation.Pose pose, double time,
                              PoseStack stack, SubmitNodeCollector collector, int light) {
        parts(owner, stack, collector, light, pose, time);
    }

    private static void parts(LivingEntity owner,PoseStack stack,SubmitNodeCollector collector,int light,YikeWeaponAnimation.Pose pose,double time){
        stack.pushPose();try{
        item(owner,stack,collector,light,ModItems.HONG_LIE_FRAME.get());
        for(int i=0;i<3;i++){
            stack.pushPose();try{
                stack.translate(0,5.5f/16,0);stack.rotate(Axis.YP.rotationDegrees(i*120));
                stack.rotate(Axis.XP.rotationDegrees((float)pose.petal(i)));
                stack.translate(0,pose.petalSway(i,time)/16,pose.latch()/16);
                item(owner,stack,collector,light,ModItems.HONG_LIE_PETAL.get());
            }finally{stack.popPose();}
        }
        stack.pushPose();try{stack.translate(0,(13.2+pose.ringSlide())/16,0);stack.rotate(Axis.YP.rotationDegrees((float)pose.ringTwist()));
            item(owner,stack,collector,light,ModItems.HONG_LIE_RING.get());}finally{stack.popPose();}
        }finally{stack.popPose();}
    }
}
