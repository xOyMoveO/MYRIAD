package com.myriad.client.firstperson.dagger;

import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.firstperson.WeaponMicroMotion;
import com.myriad.character.ability.AbilityVfxGeometry.Quad;
import com.myriad.character.skills.cendu.CenduVfx;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.RespawnSpectatorView;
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

/** Local, weapon-only first-person pose and hit-stop for Cendu's tide spear. */
public final class CenduSpearView {
    private static final CenduSpearPrototype PROTOTYPE = new CenduSpearPrototype();
    private static final CenduSpearContact CONTACT = new CenduSpearContact();

    private static Object owner, world;
    private static int slot = -1;
    private static HumanoidArm arm;
    private static boolean equipPending;

    private CenduSpearView() {}

    private static boolean enabled(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.player.isAlive() && !mc.player.isSpectator()
                && ClientDataHolder.modEnabled() && "cendu".equals(ClientDataHolder.characterId())
                && !RespawnSpectatorView.isActive() && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && mc.player.getMainHandItem().is(ModItems.LIANGCHAO_SPEAR.get())
                && mc.getCameraEntity() == mc.player && mc.options.getCameraType().isFirstPerson();
    }

    private static boolean usable(Minecraft mc) {
        return mc.gui.screen() == null && !mc.player.isUsingItem()
                && (mc.gameMode == null || !mc.gameMode.isDestroying());
    }

    public static void reset() {
        PROTOTYPE.reset();
        CONTACT.reset();
        owner = world = null;
        arm = null;
        slot = -1;
        equipPending = false;
    }

    private static void cancelAll() {
        PROTOTYPE.reset();
        CONTACT.cancel();
    }

    private static void checkOwner(Minecraft mc) {
        int selected = mc.player.getInventory().getSelectedSlot();
        var hand = mc.player.getMainArm();
        if (owner == mc.player && world == mc.level && slot == selected && arm == hand) return;
        if (owner == mc.player && world == mc.level) {
            cancelAll();
        } else {
            reset();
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

    public static void tick() {
        CenduMotion.tick(Minecraft.getInstance());
        var mc = Minecraft.getInstance();
        if (!enabled(mc)) {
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
        if (PROTOTYPE.holdAge(weaponTime) >= 2.0 && !ClientDataHolder.isChanneling()) {
            PROTOTYPE.releaseHold(weaponTime, weaponTime);
            CONTACT.cancel();
        }
    }

    public static void attack(Minecraft mc) {
        if (!enabled(mc) || !usable(mc) || ClientDataHolder.buffTicks("g1_stun") > 0
                || ClientDataHolder.isChanneling() || ClientDataHolder.placementType() != 0) return;
        checkOwner(mc);
        double time = now(mc);
        double oldTime = CONTACT.animationTime(time);
        PROTOTYPE.attack(time, mc.player.getCurrentItemAttackStrengthDelay(), oldTime, CenduMotion.attack(mc.player));
        CONTACT.start(-1, time, PROTOTYPE.contactOpen(), PROTOTYPE.contactClose());
        equipPending = false;
    }

    public static void receive(AbilityVfxPayload p) {
        var mc = Minecraft.getInstance();
        CenduMotion.receive(p);
        boolean cancelOwner = p.kind() == CANCEL && p.angle() == 0;
        if ((p.theme() != CenduVfx.THEME && !cancelOwner) || !enabled(mc) || p.owner() != mc.player.getId()) return;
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
                CONTACT.receiveBasic(p.started(), time,p.angle());
                return;
            }
            if (p.variant() == 4) {
                PROTOTYPE.startMove(Move.INTERCEPT, 4, time, oldTime);
                CONTACT.start(4, time, PROTOTYPE.contactOpen(), PROTOTYPE.contactClose());
                CONTACT.receiveSkill(4, true, p.started(), time);
                equipPending = false;
                return;
            }
            if (p.variant() == 2 || p.variant() == 5 || p.variant() == 6 || p.variant() == 7) {
                CONTACT.receiveSkill(p.variant(), p.angle() == CenduVfx.TIP || p.angle()==CenduVfx.PERFECT, p.started(), time);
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
            if (p.variant()==7) com.myriad.client.input.TideInput.rush(p.started());
            Move stepMove = switch (p.variant()) {
                case 3 -> Move.STEP_RETREAT;
                case 5 -> Move.STEP_SIDE;
                default -> Move.STEP_RUSH;
            };
            if (!PROTOTYPE.extendStep(stepMove, p.variant(), oldTime, 2.5)) {
                CONTACT.cancel();
                PROTOTYPE.startMove(stepMove, p.variant(), time, oldTime);
                equipPending = false;
            }
            return;
        }
        if (p.kind() == ARC && p.variant() == 6) {
            if (p.life() > 3) {
                PROTOTYPE.startMove(Move.SWEEP, 6, time, oldTime);
                CONTACT.start(6, time, PROTOTYPE.contactOpen(), PROTOTYPE.contactClose());
                equipPending = false;
            } else if (PROTOTYPE.move() != Move.SWEEP && PROTOTYPE.move() != Move.CHARGE_SWEEP) {
                CONTACT.cancel();
                PROTOTYPE.startMove(Move.CHARGE_SWEEP, 6, time, oldTime);
                equipPending = false;
            }
            return;
        }
        if (p.kind() == BEAM) {
            if (p.angle()==CenduVfx.PREVIEW || p.angle()==CenduVfx.CREST_WAVE || p.angle()==CenduVfx.SPIRAL) return;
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
            } else if (p.variant() == 7) {
                PROTOTYPE.startMove(Move.BREAK_THRUST, 7, time, oldTime);
                CONTACT.start(7, time, PROTOTYPE.contactOpen(), PROTOTYPE.contactClose());
                equipPending = false;
            }
        }
    }

    public static boolean render(HandRenderContext event) {
        var mc = Minecraft.getInstance();
        if (!enabled(mc)) {
            if (owner != null) reset();
            return false;
        }
        checkOwner(mc);
        if (event.isCanceled() || event.getHand() != InteractionHand.MAIN_HAND
                || !event.getItemStack().is(ModItems.LIANGCHAO_SPEAR.get())) return false;
        if (!usable(mc)) {
            cancelAll();
            return false;
        }
        double time = mc.level.getGameTime() + (double) event.getPartialTick();
        if (equipPending) {
            PROTOTYPE.equip(time, event.getEquipProgress());
            equipPending = false;
        }
        double weaponTime = CONTACT.animationTime(time);
        boolean active = PROTOTYPE.active(weaponTime);
        if (active) event.holdEquipped();

        boolean left = arm == HumanoidArm.LEFT;
        var stack = event.getPoseStack();
        stack.pushPose();
        try {
            WeaponMicroMotion.apply(event, 0.56, active);
            var frame = CenduMotion.frame(mc.player,event.getPartialTick());
            CenduMotion.stance(mc.player,frame,PROTOTYPE);
            Matrix4f item = PROTOTYPE.item(weaponTime, left, CONTACT.vibration(time));
            float weight = (float)PROTOTYPE.microWeight(weaponTime);
            int side = left ? -1 : 1;
            float clearance = mc.player.getOffhandItem().isEmpty() ? 0 : side*.065f;
            float run = mc.player.isSprinting() ? frame.speed() : 0;
            item.translateLocal(clearance + weight*.038f*frame.lateral(),
                    weight*(.04f*run-.06f*frame.land()),-weight*(.085f*frame.stop()+.06f*frame.retreat()));
            item.rotateLocalY(weight*(.09f*frame.turn()-.04f*frame.lateral()));
            CenduDetails.submit(mc.player,event.getItemStack(),stack,event.getSubmitNodeCollector(),
                    event.getPackedLight(),item,frame,true,0);
            double hitAge = CONTACT.impactAge(time);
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
