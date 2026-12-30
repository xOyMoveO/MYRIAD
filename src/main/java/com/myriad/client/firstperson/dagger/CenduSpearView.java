package com.myriad.client.firstperson.dagger;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.cendu.CenduVfx;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.client.platform.HandRenderContext;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.client.firstperson.dagger.CenduSpearPrototype.Move;

/**
 * Local first-person kinematics, camera feedback, and F5-synchronized actor lifecycle for
 * Cendu's Tide Spear ({@code liangchao_spear}).
 */
public final class CenduSpearView {
    private static final CenduSpearPrototype PROTOTYPE = new CenduSpearPrototype();
    private static final CenduSpearContact CONTACT = new CenduSpearContact();

    private static final float TRUE_SWITCH_DROP = 0.72f;

    private static Object owner, world;
    private static int slot = -1;
    private static HumanoidArm arm;
    private static boolean equipPending;
    private static int inspectSoundStage;

    private CenduSpearView() {}

    /** Active for both first-person and F5 third-person so local attacks, skills & inspect stay unified. */
    private static boolean isCenduActor(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.player.isAlive() && !mc.player.isSpectator()
                && ClientDataHolder.modEnabled() && "cendu".equals(ClientDataHolder.characterId())
                && !RespawnSpectatorView.isActive() && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && mc.player.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get());
    }

    private static boolean isFirstPersonRender(Minecraft mc) {
        return isCenduActor(mc)
                && mc.getCameraEntity() == mc.player
                && mc.options.getCameraType().isFirstPerson();
    }

    private static boolean usable(Minecraft mc) {
        return mc.gui.screen() == null && !mc.player.isUsingItem()
                && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    public static void applyImpact(PoseStack stack) {
        CenduSpearCamera.applyToWorld(stack);
    }

    public static void reset() {
        PROTOTYPE.reset();
        CONTACT.reset();
        CenduSpearCamera.reset();
        var mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            CenduMotion.clearLocal(mc.player);
        }
        owner = world = null;
        arm = null;
        slot = -1;
        equipPending = false;
        inspectSoundStage = 0;
    }

    private static void cancelAll() {
        PROTOTYPE.reset();
        CONTACT.cancel();
        inspectSoundStage = 0;
        var mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            CenduMotion.cancelInspect(mc.player);
        }
    }

    private static void checkOwner(Minecraft mc) {
        int selected = mc.player.getInventory().getSelectedSlot();
        var hand = mc.player.getMainArm();
        if (owner == mc.player && world == mc.level && slot == selected && arm == hand) return;
        if (owner == mc.player && world == mc.level) {
            cancelAll();
        } else {
            PROTOTYPE.reset();
            CONTACT.reset();
            CenduSpearCamera.reset();
            inspectSoundStage = 0;
        }
        owner = mc.player;
        world = mc.level;
        slot = selected;
        arm = hand;
        equipPending = true;
    }

    private static double now(Minecraft mc) {
        return mc.level.getGameTime() + (double) mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }

    private static void kickCamera(Minecraft mc, float pitch, float yaw, float roll) {
        if (!isFirstPersonRender(mc)) return;
        boolean left = mc.player.getMainArm() == HumanoidArm.LEFT;
        CenduSpearCamera.kick(pitch, yaw, roll, left, LobbyClient.reducedMotion());
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        CenduMotion.tick(mc);
        if (!isCenduActor(mc)) {
            if (owner != null) reset();
            return;
        }
        checkOwner(mc);
        if (!usable(mc) || ClientDataHolder.buffTicks("g1_stun") > 0) {
            cancelAll();
            return;
        }
        double time = now(mc);
        double weaponTime = CONTACT.animationTime(time);
        if (mc.player.isSprinting() && PROTOTYPE.inspecting(weaponTime)) {
            PROTOTYPE.cancelInspect(weaponTime);
            CenduMotion.cancelInspect(mc.player);
            inspectSoundStage = 0;
        }
        if (PROTOTYPE.holdAge(weaponTime) >= 2.0 && !ClientDataHolder.isChanneling()) {
            PROTOTYPE.releaseHold(weaponTime, weaponTime);
            CONTACT.cancel();
        }
    }

    public static void inspect() {
        var mc = Minecraft.getInstance();
        if (!isCenduActor(mc) || !usable(mc) || mc.player.isSprinting() || ClientDataHolder.isChanneling()
                || ClientDataHolder.placementType() != 0 || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        checkOwner(mc);
        double time = now(mc);
        double weaponTime = CONTACT.animationTime(time);
        boolean fpStarted = PROTOTYPE.inspect(weaponTime);
        boolean tpStarted = CenduMotion.startInspect(mc.player);
        if (fpStarted || tpStarted) {
            equipPending = false;
            inspectSoundStage = 0;
            mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                    com.myriad.registry.ModSounds.cendu("wood"),
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.34f, 1.05f, false);
        }
    }

    public static void attack(Minecraft mc) {
        if (!isCenduActor(mc) || !usable(mc) || ClientDataHolder.buffTicks("g1_stun") > 0
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0) return;
        checkOwner(mc);
        double time = now(mc);
        double oldTime = CONTACT.animationTime(time);
        boolean close = CenduMotion.attack(mc.player);
        PROTOTYPE.attack(time, mc.player.getCurrentItemAttackStrengthDelay(), oldTime, close);
        CONTACT.start(-1, time, PROTOTYPE.contactOpen(), PROTOTYPE.contactClose());
        equipPending = false;
        if (close) {
            kickCamera(mc, -0.14f, -0.06f, 0.10f);
        } else if (PROTOTYPE.move() == Move.BASIC_3) {
            kickCamera(mc, -0.22f, 0.10f, 0.18f);
        } else {
            kickCamera(mc, -0.12f, 0.06f, 0.10f);
        }
    }

    public static void receive(AbilityVfxPayload p) {
        var mc = Minecraft.getInstance();
        CenduMotion.receive(p);
        boolean cancelOwner = p.kind() == CANCEL && p.angle() == 0;
        if ((p.theme() != CenduVfx.THEME && !cancelOwner) || !isCenduActor(mc) || p.owner() != mc.player.getId()) return;
        if (com.myriad.character.ability.AbilityVisualLifetime.expired(p, mc.level.getGameTime())) return;
        checkOwner(mc);
        double time = now(mc);
        double oldTime = CONTACT.animationTime(time);
        if (p.kind() == CANCEL) {
            if (p.angle() == 0) {
                cancelAll();
            } else {
                PROTOTYPE.releaseHold(time, oldTime);
                CONTACT.cancel();
            }
            return;
        }
        if (!usable(mc) || ClientDataHolder.buffTicks("g1_stun") > 0) return;
        if (p.kind() == BURST) {
            if (CenduVfx.basic(p.angle())) {
                CONTACT.receiveBasic(p.started(), time, p.angle());
                if (p.angle() == CenduVfx.BASIC_PERFECT) {
                    kickCamera(mc, -0.34f, 0.16f, 0.28f);
                } else if (p.angle() == CenduVfx.BASIC_TIP) {
                    kickCamera(mc, -0.26f, 0.12f, 0.22f);
                } else {
                    kickCamera(mc, -0.16f, 0.08f, 0.14f);
                }
                return;
            }
            if (p.variant() == 4) {
                PROTOTYPE.startMove(Move.INTERCEPT, 4, time, oldTime);
                CONTACT.start(4, time, PROTOTYPE.contactOpen(), PROTOTYPE.contactClose());
                CONTACT.receiveSkill(4, true, p.started(), time);
                equipPending = false;
                kickCamera(mc, -0.42f, -0.18f, -0.34f);
                return;
            }
            if (p.variant() == 2 || p.variant() == 5 || p.variant() == 6 || p.variant() == 7) {
                boolean tip = p.angle() == CenduVfx.TIP || p.angle() == CenduVfx.PERFECT;
                CONTACT.receiveSkill(p.variant(), tip, p.started(), time);
                if (tip) {
                    kickCamera(mc, -0.30f, 0.14f, 0.24f);
                }
            }
            return;
        }
        if (p.kind() == CHARGE) {
            Move chargeMove = switch (p.variant()) {
                case 6 -> Move.CHARGE_SWEEP;
                case 7 -> Move.CHARGE_RUSH;
                default -> Move.CHARGE_Q;
            };
            CONTACT.cancel();
            PROTOTYPE.startMove(chargeMove, p.variant(), time, oldTime);
            equipPending = false;
            return;
        }
        if (p.kind() == TRAIL && (p.variant() == 2 || p.variant() == 3 || p.variant() == 5 || p.variant() == 7)) {
            if (p.variant() == 7) com.myriad.client.input.TideInput.rush(p.started());
            Move stepMove = switch (p.variant()) {
                case 3 -> Move.STEP_RETREAT;
                case 5 -> Move.STEP_SIDE;
                default -> Move.STEP_RUSH;
            };
            if (!PROTOTYPE.extendStep(stepMove, p.variant(), oldTime, 2.5)) {
                CONTACT.cancel();
                PROTOTYPE.startMove(stepMove, p.variant(), time, oldTime);
                equipPending = false;
                if (p.variant() == 3) {
                    kickCamera(mc, 0.16f, 0.0f, -0.10f);
                } else {
                    kickCamera(mc, -0.18f, 0.0f, 0.12f);
                }
            }
            return;
        }
        if (p.kind() == ARC && p.variant() == 6) {
            if (p.life() > 3) {
                PROTOTYPE.startMove(Move.SWEEP, 6, time, oldTime);
                CONTACT.start(6, time, PROTOTYPE.contactOpen(), PROTOTYPE.contactClose());
                equipPending = false;
                kickCamera(mc, 0.12f, -0.46f, -0.36f);
            } else if (PROTOTYPE.move() != Move.SWEEP && PROTOTYPE.move() != Move.CHARGE_SWEEP) {
                CONTACT.cancel();
                PROTOTYPE.startMove(Move.CHARGE_SWEEP, 6, time, oldTime);
                equipPending = false;
            }
            return;
        }
        if (p.kind() == BEAM) {
            if (p.angle() == CenduVfx.PREVIEW || p.angle() == CenduVfx.CREST_WAVE || p.angle() == CenduVfx.SPIRAL) return;
            if (p.variant() == 4) {
                if (PROTOTYPE.move() != Move.BRACE) {
                    CONTACT.cancel();
                    PROTOTYPE.startMove(Move.BRACE, 4, time, oldTime);
                    equipPending = false;
                }
            } else if (p.angle() == CenduVfx.LOCKED) {
                if (PROTOTYPE.move() != Move.CHARGE_RUSH) {
                    CONTACT.cancel();
                    PROTOTYPE.startMove(Move.CHARGE_RUSH, p.variant(), time, oldTime);
                    equipPending = false;
                }
            } else if (p.variant() == 2 || p.variant() == 5) {
                PROTOTYPE.startMove(Move.SKILL_THRUST, p.variant(), time, oldTime);
                CONTACT.start(p.variant(), time, PROTOTYPE.contactOpen(), PROTOTYPE.contactClose());
                equipPending = false;
                kickCamera(mc, -0.32f, 0.14f, 0.24f);
            } else if (p.variant() == 7) {
                PROTOTYPE.startMove(Move.BREAK_THRUST, 7, time, oldTime);
                CONTACT.start(7, time, PROTOTYPE.contactOpen(), PROTOTYPE.contactClose());
                equipPending = false;
                kickCamera(mc, -0.48f, 0.18f, 0.34f);
            }
        }
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (!isFirstPersonRender(mc)) {
            if (!isCenduActor(mc) && owner != null) reset();
            return false;
        }
        checkOwner(mc);
        if (event.isCanceled() || event.getHand() != InteractionHand.MAIN_HAND
                || !event.getItemStack().is(ModItems.LIANGCHAO_SPEAR.get())) return false;
        if (!usable(mc)) {
            cancelAll();
            return false;
        }
        // Permanently suppress vanilla post-attack / NBT-update equip dip; only true slot/arm/world
        // switches inherit a single monotonic raise via equipPending.
        event.holdEquipped();

        double time = mc.level.getGameTime() + (double) event.getPartialTick();
        if (equipPending) {
            float drop = Math.max(event.getEquipProgress(), TRUE_SWITCH_DROP * 0.45f);
            PROTOTYPE.equip(time, Math.min(drop, TRUE_SWITCH_DROP));
            equipPending = false;
        }
        double weaponTime = CONTACT.animationTime(time);
        boolean active = PROTOTYPE.active(weaponTime);

        boolean left = arm == HumanoidArm.LEFT;
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            WeaponMicroMotion.apply(event, 0.56, active);
            var frame = CenduMotion.frame(mc.player, event.getPartialTick());
            CenduMotion.stance(mc.player, frame, PROTOTYPE, LobbyClient.reducedMotion());
            Matrix4f item = PROTOTYPE.item(weaponTime, left, CONTACT.vibration(time));
            float weight = (float) PROTOTYPE.microWeight(weaponTime);
            int side = left ? -1 : 1;
            float clearance = mc.player.getOffhandItem().isEmpty() ? 0 : side * 0.065f;
            float sprintDamp = 1f - 0.65f * frame.sprintWeight();
            item.translateLocal(clearance + weight * 0.032f * frame.lateral() * sprintDamp,
                    weight * (-0.055f * frame.land()),
                    -weight * (0.075f * frame.stop() + 0.055f * frame.retreat()));
            item.rotateLocalY(weight * (0.085f * frame.turn() - 0.038f * frame.lateral()));
            CenduDetails.submit(mc.player, event.getItemStack(), stack, event.getSubmitNodeCollector(),
                    event.getPackedLight(), item, frame, true, 0);
            double hitAge = CONTACT.impactAge(time);
            double inspectProg = PROTOTYPE.inspectProgress(weaponTime);
            if (inspectProg > 0) {
                int stage = inspectProg >= 0.50 ? 2 : inspectProg >= 0.28 ? 1 : 0;
                if (stage > inspectSoundStage && mc.level != null) {
                    inspectSoundStage = stage;
                    mc.level.playLocalSound(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                            com.myriad.registry.ModSounds.cendu(stage == 2 ? "ring" : "silk"),
                            net.minecraft.sounds.SoundSource.PLAYERS, stage == 2 ? 0.30f : 0.28f,
                            stage == 2 ? 1.12f : 1.04f, false);
                }
                submitInspectTideSheen(event, item, inspectProg, time, LobbyClient.reducedMotion());
            } else {
                inspectSoundStage = 0;
            }
            if (hitAge >= 0) {
                submitContactGlint(event, CenduSpearPrototype.spearTip(item), left ? -1 : 1, hitAge);
            } else if (ClientDataHolder.syncedCounter("g1_cendu_crest") >= 3
                    || ClientDataHolder.buffTicks("g1_cendu_tip_window") > 0) {
                submitTipAura(event, CenduSpearPrototype.spearTip(item), left ? -1 : 1, time);
            }
        } finally {
            stack.popPose();
        }
        event.setCanceled(true);
        return true;
    }

    private static void submitContactGlint(HandRenderContext event, Vector3f tip, int side, double age) {
        var origin = new Vec3(tip.x, tip.y, tip.z);
        var quads = new ArrayList<Quad>();
        double fade = Math.clamp(1.0 - age / 1.5, 0.0, 1.0);
        for (int i = 0; i < 4; i++) {
            double a = 0.35 + i * Math.PI * 0.5;
            var ray = new Vec3(side * Math.cos(a), Math.sin(a), -0.22).scale(0.030);
            int color = (i & 1) == 0 ? 0x97F3ED : 0xF4D58D;
            glintLine(quads, origin.add(ray.scale(age * 0.8)), origin.add(ray.scale(age * 0.8 + 1.2)),
                    0.006, color, fade);
        }
        AttackTrailRenderer.submit(event, quads);
    }

    private static void submitTipAura(HandRenderContext event, Vector3f tip, int side, double time) {
        var origin = new Vec3(tip.x, tip.y, tip.z);
        var quads = new ArrayList<Quad>();
        boolean tipWin = ClientDataHolder.buffTicks("g1_cendu_tip_window") > 0;
        double pulse = 0.55 + 0.30 * Math.sin(time * 0.45);
        int color = tipWin ? 0xF4D58D : 0x81F0E8;
        for (int i = 0; i < 4; i++) {
            double a = time * 0.14 + i * Math.PI * 0.5;
            var ray = new Vec3(side * Math.cos(a), Math.sin(a), -0.18).scale(0.022);
            glintLine(quads, origin.add(ray.scale(0.35)), origin.add(ray.scale(1.15)), 0.0045, color, pulse);
        }
        AttackTrailRenderer.submit(event, quads);
    }

    /** Sea-glass tide sheen gliding from wave-crown to spear tip during Cendu's weapon inspect. */
    private static void submitInspectTideSheen(
            HandRenderContext event, Matrix4f item, double prog, double time, boolean reduced) {
        if (prog < 0.14 || prog > 0.84) return;
        double u = Math.clamp((prog - 0.14) / 0.70, 0.0, 1.0);
        double env = Math.sin(u * Math.PI);
        var crownF = CenduSpearPrototype.spearCrown(item);
        var tipF = CenduSpearPrototype.spearTip(item);
        var crown = new Vec3(crownF.x, crownF.y, crownF.z);
        var tip = new Vec3(tipF.x, tipF.y, tipF.z);
        int crests = ClientDataHolder.syncedCounter("g1_cendu_crest");
        boolean golden = crests >= 3 || ClientDataHolder.buffTicks("g1_cendu_tip_window") > 0;
        var quads = new ArrayList<Quad>(16);
        double head = Math.clamp(u * 1.25, 0.05, 1.0);
        double tail = Math.clamp(head - 0.36, 0.0, head - 0.04);
        Vec3 a = crown.lerp(tip, tail);
        Vec3 b = crown.lerp(tip, head);
        glintLine(quads, a, b, (0.0085 + 0.0012 * Math.min(3, crests)) * env,
                golden ? 0xF4D58D : 0x81F0E8, 0.85 * env);
        if (!reduced) {
            glintLine(quads, crown.lerp(tip, Math.max(0.0, head - 0.18)), b, 0.0045 * env, 0xE6FFFD, 0.92 * env);
            double ang = time * 0.22;
            Vec3 mid = crown.lerp(tip, head);
            Vec3 spoke = new Vec3(Math.cos(ang) * 0.024, Math.sin(ang) * 0.024, -0.004);
            glintLine(quads, mid.subtract(spoke), mid.add(spoke), 0.0040 * env,
                    golden ? 0xFFF2C6 : 0x97F3ED, 0.80 * env);
            if (golden) {
                Vec3 spoke2 = new Vec3(-spoke.y, spoke.x, -0.004);
                glintLine(quads, mid.subtract(spoke2), mid.add(spoke2), 0.0036 * env, 0xF4D58D, 0.72 * env);
            }
        }
        AttackTrailRenderer.submit(event, quads);
    }

    private static void glintLine(List<Quad> out, Vec3 a, Vec3 b, double width, int color, double alpha) {
        var dir = b.subtract(a);
        if (dir.lengthSqr() < 1e-9) return;
        var perp = dir.cross(new Vec3(0, 0, 1));
        if (perp.lengthSqr() < 1e-9) perp = new Vec3(1, 0, 0);
        var side = perp.normalize().scale(width);
        var q = new Quad(a.subtract(side), b.subtract(side), b.add(side), a.add(side),
                color, (float) alpha, 0, false, 0.45f, 0.55f, 0.45f, 0.55f);
        out.add(q);
        out.add(new Quad(q.d(), q.c(), q.b(), q.a(), color, (float) alpha, 0, true, 0.45f, 0.55f, 0.45f, 0.55f));
    }
}
