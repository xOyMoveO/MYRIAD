package com.myriad.client.firstperson.ranged;

import com.myriad.client.firstperson.MeleeBladeLight;
import com.myriad.client.firstperson.WeaponBodyPose;
import com.myriad.client.firstperson.WeaponHands;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.firstperson.blade.ShuoRig;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.registry.ModItems;
import com.myriad.client.RespawnSpectatorView;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Weapon-only first-person rapier view for 恒刻 driven by KehengRapierPose. */
public final class KehengView {
    private static final Vector3f ESCAPEMENT_LOCAL = new Vector3f(1.58f / 16f, 1.62f / 16f, -0.42f / 16f);
    public static final double INSPECT_DURATION = 72.0;

    private static Object ownerIdentity, world;
    private static final KehengRapierPose.Controller CONTROLLER = new KehengRapierPose.Controller();
    private static double inspectStart = Double.NEGATIVE_INFINITY;
    private static int inspectSoundStage;

    public static void clearStroke() {
        CONTROLLER.clear();
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectSoundStage = 0;
    }

    public static void reset() {
        CONTROLLER.resetAll();
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectSoundStage = 0;
        ownerIdentity = null;
        world = null;
    }

    public static void clearOwner(int entityId) {
        var mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getId() == entityId) reset();
    }

    public static void interruptStroke(double now) {
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectSoundStage = 0;
        CONTROLLER.interrupt(now);
    }

    public static void contact(long serverTick) {
        var mc = Minecraft.getInstance();
        if (!eligible(mc) || ownerIdentity != mc.player || world != mc.level) return;
        CONTROLLER.contact(serverTick, mc.player.tickCount);
    }

    public static void attack(Minecraft mc) {
        if (!eligible(mc) || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        if (ownerIdentity != mc.player || world != mc.level) clearStroke();
        ownerIdentity = mc.player;
        world = mc.level;
        inspectStart = Double.NEGATIVE_INFINITY;
        inspectSoundStage = 0;
        CONTROLLER.attack(mc.player.tickCount, mc.player.getCurrentItemAttackStrengthDelay());
    }

    public static boolean inspecting(double now) {
        return Double.isFinite(now) && Double.isFinite(inspectStart)
                && now >= inspectStart && now < inspectStart + INSPECT_DURATION;
    }

    public static double inspectProgress(double now) {
        if (!inspecting(now)) return 0.0;
        return (now - inspectStart) / INSPECT_DURATION;
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!eligible(mc) || mc.player.isSprinting()
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0
                || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        if (ownerIdentity != mc.player || world != mc.level) {
            clearStroke();
            ownerIdentity = mc.player;
            world = mc.level;
        }
        double now = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (CONTROLLER.isActive(now) || inspecting(now)) return;
        if (WeaponBodyPose.firstPersonRapier(mc.player, 0f) != WeaponBodyPose.IDLE) return;
        inspectStart = now;
        inspectSoundStage = 0;
        mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                com.myriad.registry.ModSounds.foley("blade"),
                net.minecraft.sounds.SoundSource.PLAYERS, .22f, 1.28f, false);
    }

    private KehengView() {}

    private static boolean eligible(Minecraft mc) {
        var owner = mc.player;
        return owner != null && mc.level != null && ClientDataHolder.modEnabled()
                && "keheng".equals(ClientDataHolder.characterId()) && owner.isAlive() && !owner.isSpectator()
                && mc.options.getCameraType().isFirstPerson() && mc.getCameraEntity() == owner
                && !RespawnSpectatorView.isActive() && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && owner.getMainHandItem().is(ModItems.HENGKE.get()) && mc.gui.screen() == null
                && !owner.isUsingItem() && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (!eligible(mc)) {
            if (ownerIdentity != null) reset();
        } else if (ownerIdentity == mc.player && world == mc.level) {
            if (mc.player.isSprinting() || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0) {
                inspectStart = Double.NEGATIVE_INFINITY;
                inspectSoundStage = 0;
            }
            if (ClientDataHolder.buffTicks("g1_stun") > 0) {
                interruptStroke(mc.player.tickCount);
            }
        }
    }

    /** Pure-math discrete 4-beat watchmaker escapement ratchet (0 -> 4) with crisp spring overshoot. */
    public static double escapementStep(double u) {
        double[] beats = {0.18, 0.28, 0.38, 0.48};
        double value = 0.0;
        for (double b : beats) {
            if (u <= b) continue;
            double f = Math.clamp((u - b) / 0.055, 0.0, 1.0);
            double snap = f * f * (3.0 - 2.0 * f);
            double overshoot = 0.14 * Math.sin(Math.PI * f) * Math.exp(-2.4 * f);
            value += snap + overshoot;
        }
        return value;
    }

    /** Pure-math camera-space inspect matrix for Keheng's 「时律 · 擒纵校针」 (shared with 30/60/120 fps checks). */
    public static Matrix4f inspectItemMatrix(double progress, boolean left) {
        double u = Math.clamp(progress, 0.0, 1.0);
        int side = left ? -1 : 1;
        float show = smooth(u / 0.15) * (1f - smooth((u - 0.78) / 0.22));
        float salute = smooth((u - 0.54) / 0.12) * (1f - smooth((u - 0.76) / 0.20));
        double step = escapementStep(u);

        float gx = mix(0.56f, 0.45f, show);
        gx = mix(gx, 0.48f, salute);
        float gy = mix(-0.42f, -0.17f, show);
        gy = mix(gy, -0.24f, salute);
        float gz = mix(-1.22f, -0.96f, show);
        gz = mix(gz, -1.08f, salute);

        float ax = mix(0.13f, 0.30f, show);
        ax = mix(ax, 0.09f, salute);
        float ay = mix(0.25f, 0.28f, show);
        ay = mix(ay, 0.54f, salute);
        float az = mix(-0.96f, -0.91f, show);
        az = mix(az, -0.835f, salute);

        // Turn guard toward viewer (-42 deg), click +8 deg per escapement tick (+32 deg), then crisp 360 salute back to 142 deg.
        double rollDeg = 142.0
                - 42.0 * smooth(u / 0.15)
                + 8.0 * step
                + 370.0 * smooth((u - 0.55) / 0.23);
        // Settle seamlessly to 142 + 360 = 502 deg (congruent to 142 deg mod 360).
        rollDeg = rollDeg + (502.0 - rollDeg) * smooth((u - 0.78) / 0.22);

        var wrist = new Matrix4f().translation(side * gx, gy, gz);
        var axis = new Vector3f(-side * ax, ay, az).normalize();
        var blade = ShuoRig.basis(new Vector3f(), axis, new Vector3f(1, 0, 0), false)
                .rotateY(side * (float) Math.toRadians(rollDeg))
                .scale(KehengRapierPose.SWORD_SCALE)
                .translate(0, -KehengRapierPose.GRIP_Y, 0);
        return wrist.mul(blade);
    }

    private static float smooth(double v) {
        float t = (float) Math.clamp(v, 0.0, 1.0);
        return t * t * (3f - 2f * t);
    }

    private static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }

    public static boolean render(HandRenderContext e) {
        var mc = Minecraft.getInstance();
        var owner = mc.player;
        if (!eligible(mc) || !e.getItemStack().is(ModItems.HENGKE.get()) || e.isCanceled()
                || e.getHand() != InteractionHand.MAIN_HAND) return false;

        if (ownerIdentity != owner || world != mc.level) {
            clearStroke();
            ownerIdentity = owner;
            world = mc.level;
        }
        boolean left = owner.getMainArm() == HumanoidArm.LEFT;
        int side = left ? -1 : 1;
        var motion = WeaponBodyPose.firstPersonRapier(owner, e.getPartialTick());
        double now = owner.tickCount + e.getPartialTick();
        boolean combatActive = CONTROLLER.isActive(now) || motion != WeaponBodyPose.IDLE;
        if (combatActive || owner.isSprinting() || ClientDataHolder.buffTicks("g1_stun") > 0) {
            inspectStart = Double.NEGATIVE_INFINITY;
            inspectSoundStage = 0;
        }
        boolean inspecting = !combatActive && inspecting(now);
        double inspectProg = inspecting ? inspectProgress(now) : 0.0;
        boolean active = combatActive || inspecting;
        WeaponMicroMotion.apply(e, inspecting ? .28 : .72, active);
        if (active) e.holdEquipped();

        Matrix4f item;
        Vector3f palm;
        float supportWeight;
        if (inspecting) {
            item = inspectItemMatrix(inspectProg, left);
            palm = item.transformPosition(new Vector3f(0f, KehengRapierPose.GRIP_Y, 0f));
            supportWeight = 0f;
            int tickStage = inspectProg >= 0.68 ? 5
                    : inspectProg >= 0.48 ? 4
                    : inspectProg >= 0.38 ? 3
                    : inspectProg >= 0.28 ? 2
                    : inspectProg >= 0.18 ? 1 : 0;
            if (tickStage > inspectSoundStage) {
                inspectSoundStage = tickStage;
                if (tickStage <= 4) {
                    mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                            com.myriad.registry.ModSounds.keheng("pulse"),
                            net.minecraft.sounds.SoundSource.PLAYERS, .17f, 1.06f + tickStage * 0.09f, false);
                } else {
                    mc.level.playLocalSound(owner.getX(), owner.getEyeY(), owner.getZ(),
                            com.myriad.registry.ModSounds.keheng("echo"),
                            net.minecraft.sounds.SoundSource.PLAYERS, .24f, 1.24f, false);
                }
            }
        } else {
            inspectSoundStage = 0;
            var stab = CONTROLLER.sample(now);
            float thrust = motion.thrust();
            var wrist = KehengRapierPose.wristMatrix(left, stab, motion.wrist(left), thrust, WeaponBodyPose.aimingTurn(owner));
            palm = KehengRapierPose.gripPosition(wrist);
            item = KehengRapierPose.itemMatrix(left, stab, wrist, thrust);
            supportWeight = motion.support();
        }
        WeaponHands.draw(e, left, palm, new Vector3f(side * .90f, -.90f, -.20f), side * KehengRapierPose.ARM_ROLL);
        WeaponHands.support(e, left, new Vector3f(-side * .24f, -.40f, -1.14f), supportWeight);

        var pose = e.getPoseStack();
        pose.pushPose();
        try {
            pose.mulPose(item);
            ClientItemRenderer.submit(owner, e.getItemStack(), ItemDisplayContext.NONE, pose,
                    e.getSubmitNodeCollector(), e.getPackedLight());
        } finally {
            pose.popPose();
        }
        if (inspecting) {
            int marks = ClientDataHolder.syncedCounter("g1_keheng_marks");
            boolean follow = ClientDataHolder.buffTicks("g1_keheng_follow") > 0;
            boolean graze = ClientDataHolder.buffTicks("g1_keheng_graze_mark") > 0;
            boolean theft = ClientDataHolder.buffTicks("g1_keheng_theft_fx") > 0;
            int captured = ClientDataHolder.syncedCounter("g1_keheng_captured");
            com.myriad.client.firstperson.AttackTrailRenderer.submit(e,
                    inspectChronoQuads(item, inspectProg, now, marks, follow, graze, theft, captured,
                            com.myriad.client.LobbyClient.reducedMotion()));
        } else {
            double age = CONTROLLER.effectiveAge(now);
            if (age > .35 && age < 2.4) {
                var tip = KehengRapierPose.tipPosition(item);
                MeleeBladeLight.needle(e, tip, side, age);
            }
        }
        e.setCanceled(true);
        return true;
    }

    /**
     * Pure-math chronometric escapement dial, stepped clock needle, blade filament flow, and live
     * Mark / Time-Theft / Follow-up linkage during Keheng's 「时律 · 擒纵校针」 weapon inspect.
     */
    public static java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> inspectChronoQuads(
            Matrix4f item, double u, double now,
            int marks, boolean follow, boolean graze, boolean theft, int captured, boolean reduced) {
        if (u < 0.12 || u > 0.88) return java.util.List.of();
        var guardF = item.transformPosition(new Vector3f(ESCAPEMENT_LOCAL));
        var tipF = KehengRapierPose.tipPosition(item);
        if (!Float.isFinite(guardF.x) || !Float.isFinite(guardF.z) || guardF.z > -0.15f) {
            return java.util.List.of();
        }
        var guard = new net.minecraft.world.phys.Vec3(guardF.x, guardF.y, guardF.z);
        var tip = new net.minecraft.world.phys.Vec3(tipF.x, tipF.y, tipF.z);
        var out = new java.util.ArrayList<com.myriad.character.ability.AbilityVfxGeometry.Quad>(44);
        double step = escapementStep(u);

        // 1. Holographic escapement clock dial & stepped ticking needle clearly IN FRONT (+Z) of the brass gear guard (0.14..0.62).
        if (u >= 0.14 && u <= 0.62) {
            float env = (float) Math.sin(Math.PI * Math.clamp((u - 0.14) / 0.48, 0.0, 1.0));
            double dialR = 0.138 + 0.028 * env;
            addChronoQuad(out, guard.add(0, 0, 0.036), dialR, dialR, -step * (Math.PI / 8.0),
                    com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_RING, 0x42D9BD, 0.92f * env);
            if (!reduced) {
                addChronoQuad(out, guard.add(0, 0, 0.030), dialR * 1.18, dialR * 1.18, step * (Math.PI / 6.0),
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_ARC, 0xF1C76B, 0.78f * env);
            }

            // Crisp stepped ticking watch hand aligned to the 4 discrete escapement beats.
            double handAngle = Math.PI * 0.5 - step * (Math.PI * 0.5);
            var handEnd = guard.add(Math.cos(handAngle) * (dialR * 0.94),
                    Math.sin(handAngle) * (dialR * 0.94), 0.044);
            addChronoLine(out, guard.add(0, 0, 0.044), handEnd, 0.017 * env, 0xF1C76B, 0.96f * env);

            // Live Mark pips (0..3 luminous burnished-gold hour marks around the dial; subtle teal ticks at 0).
            int litMarks = Math.clamp(marks, 0, 3);
            int pipCount = litMarks > 0 ? litMarks : (reduced ? 2 : 4);
            for (int i = 0; i < pipCount; i++) {
                double a = Math.PI * 0.5 - i * (Math.PI * 2.0 / Math.max(3, pipCount));
                var pip = guard.add(Math.cos(a) * (dialR * 0.86), Math.sin(a) * (dialR * 0.86), 0.048);
                int tint = litMarks > 0 ? 0xF1C76B : 0x42D9BD;
                double sz = litMarks > 0 ? 0.052 : 0.028;
                addChronoQuad(out, pip, sz, sz, a,
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_SPARK, tint, 0.96f * env);
            }

            // Live Time-Theft / Captured Echo counter-rotating violet vernier arc.
            if (theft || captured > 0) {
                addChronoQuad(out, guard.add(0, 0, 0.024), dialR * 1.44, dialR * 1.44, -now * 0.24,
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_ARC, 0xA88AFF, 0.92f * env);
                addChronoQuad(out, guard.add(0, 0, 0.020), dialR * 1.52, dialR * 1.52, now * 0.16,
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_RING, 0x8C7CA6, 0.68f * env);
            }
        }

        // 2. Chronometric filament pulse gliding from escapement guard up to the needle tip during salute (0.54..0.84).
        if (u >= 0.54 && u <= 0.84 && tip.z < -0.15) {
            double su = Math.clamp((u - 0.54) / 0.30, 0.0, 1.0);
            float env = (float) Math.sin(Math.PI * su);
            var head = guard.lerp(tip, Math.min(1.0, su * 1.35));
            var tail = guard.lerp(tip, Math.max(0.0, su * 1.35 - 0.45));
            addChronoLine(out, tail, head, 0.026 * env, (follow || graze) ? 0xF1C76B : 0x42D9BD, 0.90f * env);
            if (u >= 0.65 && u <= 0.83) {
                float tipEnv = (float) Math.sin(Math.PI * Math.clamp((u - 0.65) / 0.18, 0.0, 1.0));
                double starSz = (follow || graze) ? 0.095 : 0.072;
                addChronoQuad(out, tip, starSz, starSz, now * 0.35,
                        com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_SPARK,
                        (follow || graze) ? 0xF1C76B : 0xF2F6EA, 0.95f * tipEnv);
                if (!reduced) {
                    addChronoQuad(out, tip, starSz * 1.25, starSz * 1.25, -now * 0.22,
                            com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_RING,
                            theft ? 0x8C7CA6 : 0x42D9BD, 0.72f * tipEnv);
                    addChronoQuad(out, head, 0.085, 0.085, now * 0.15,
                            com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_MOTES, 0xF2F6EA, 0.64f * tipEnv);
                }
            }
        }
        return out;
    }

    private static void addChronoQuad(
            java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> out,
            net.minecraft.world.phys.Vec3 at, double hw, double hh, double rot, int material, int tint, float alpha) {
        if (alpha < 0.01f || at.z > -0.15) return;
        double c = Math.cos(rot), s = Math.sin(rot);
        var rx = new net.minecraft.world.phys.Vec3(c * hw, s * hw, 0);
        var ry = new net.minecraft.world.phys.Vec3(-s * hh, c * hh, 0);
        var a = at.subtract(rx).subtract(ry);
        var b = at.add(rx).subtract(ry);
        var p = at.add(rx).add(ry);
        var d = at.subtract(rx).add(ry);
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(a, b, p, d, tint, alpha, material, false, 0f, 1f, 0f, 1f));
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(d, p, b, a, tint, alpha, material, true, 0f, 1f, 0f, 1f));
    }

    private static void addChronoLine(
            java.util.List<com.myriad.character.ability.AbilityVfxGeometry.Quad> out,
            net.minecraft.world.phys.Vec3 from, net.minecraft.world.phys.Vec3 to, double halfWidth, int tint, float alpha) {
        if (alpha < 0.01f || from.z > -0.15 || to.z > -0.15) return;
        var dir = to.subtract(from);
        if (dir.lengthSqr() < 1e-8) return;
        var side = new net.minecraft.world.phys.Vec3(-dir.y, dir.x, 0);
        if (side.lengthSqr() < 1e-8) side = new net.minecraft.world.phys.Vec3(1, 0, 0);
        side = side.normalize().scale(halfWidth);
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(
                from.subtract(side), to.subtract(side), to.add(side), from.add(side),
                tint, alpha, com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_STREAM, false, 0f, 1f, 0f, 1f));
        out.add(new com.myriad.character.ability.AbilityVfxGeometry.Quad(
                from.add(side), to.add(side), to.subtract(side), from.subtract(side),
                tint, alpha, com.myriad.character.ability.AbilityVfxMaterials.KEHENG_HD_STREAM, true, 0f, 1f, 0f, 1f));
    }
}
