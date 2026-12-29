package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill.DashPose;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.network.Packets;
import com.myriad.registry.ModItems;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import static com.myriad.character.ability.AbilityVfxGeometry.FLIGHT;

import static com.myriad.character.ability.AbilityVfxGeometry.CHARGE;

/** Private hand signals plus the accepted basic attack’s world-space blade and read-only pose broadcasts. */
public final class LingyuanHandCues {
    public static final int THEME = 5;
    public static final int BASIC = 281, AIM = 282, CAST = 283, STOP = 284,
            DASH = 285, FINISH = 286, GATHER = 287, CHOP = 288, IMPACT = 289;

    private record BasicCombo(int step, long tick) {}
    private static final WeakHashMap<UUID, BasicCombo> BASIC_COMBO = new WeakHashMap<>();

    private LingyuanHandCues() {}

    public static boolean owns(AbilityVfxPayload p) {
        if (p.theme() != THEME || p.kind() != CHARGE || !p.personal() || p.anchor() != -1
                || p.angle() != (int) p.angle()) return false;
        int phase = (int) p.angle();
        return switch (p.variant()) {
            case 0 -> phase == BASIC;
            case 2 -> phase == DASH || phase == FINISH || phase == STOP;
            case 3, 4 -> phase == CAST;
            case 5, 6 -> phase == AIM || phase == CAST || phase == STOP;
            case 7 -> phase == GATHER || phase == CHOP || phase == IMPACT || phase == STOP;
            default -> false;
        };
    }

    static void aim(Cast c, boolean active) {
        emit(c, active ? AIM : STOP, 0, 7);
        int idx = c.skill.index();
        Move move = !active ? Move.RELAX : (idx == 5 ? Move.LINE_READY : Move.FOLLOW_READY);
        WeaponPosePayload.play(c.player, move, active ? 12 : 3);
    }

    static void release(Cast c) {
        emit(c, CAST, 0, 12);
        Move move = switch (c.skill.index()) {
            case 3 -> Move.FIELD_SHIELD;
            case 5 -> Move.LINE;
            case 6 -> Move.FOLLOW;
            default -> null;
        };
        if (move != null) {
            WeaponPosePayload.play(c.player, move, 11);
        }
    }

    static void converge(Cast c) {
        WeaponPosePayload.play(c.player, Move.RECAST_LIFT, 11);
    }

    static void volley(Cast c, int shot) {
        emit(c, CAST, shot, 7);
        Move move = shot == 0 ? Move.CANNON_SHOT : shot == 1 ? Move.FIXED_SHOT : Move.MOBILE_SHOT;
        WeaponPosePayload.play(c.player, move, shot == 2 ? 8 : 7);
    }

    static void dash(Cast c, DashPose phase) {
        if (phase == DashPose.MOVING && c.now() % 2 != 0) return;
        emit(c, switch (phase) {
            case START, MOVING -> DASH;
            case FINISH -> FINISH;
            case CANCEL -> STOP;
        }, 0, 7);
        switch (phase) {
            case START -> WeaponPosePayload.aimed(c.player, Move.IAI_DASH, CloudBreakSkill.DASH_TICKS + 3, c.forward(1));
            case MOVING -> WeaponPosePayload.aimed(c.player, Move.IAI_DASH, 6, c.forward(1));
            case FINISH -> WeaponPosePayload.play(c.player, Move.IAI_FINISH, 8);
            case CANCEL -> WeaponPosePayload.play(c.player, Move.RELAX, 3);
        }
    }

    static void heaven(Cast c, boolean active) {
        if (!active) {
            emit(c, STOP, 0, 7);
            WeaponPosePayload.play(c.player, Move.RELAX, 3);
            return;
        }
        boolean chopping = c.memory("hand_phase").count == 1;
        if (chopping || c.windupProgress() == 0 || c.now() % 2 == 0) {
            emit(c, chopping ? CHOP : GATHER, c.windupProgress(), 6);
        }
        WeaponPosePayload.windup(c, chopping ? Move.CLEAVE : Move.CLEAVE_READY,
                chopping ? HeavenSwordSkill.CHOP_TICKS + 2 : HeavenSwordSkill.CHARGE_TICKS + 2, true);
    }

    static void impact(Cast c) {
        emit(c, IMPACT, 0, 10);
        WeaponPosePayload.play(c.player, Move.FINAL, 11);
    }

    public static void basic(ServerPlayer p, String role, LivingEntity target) {
        if (target==null || target.level()!=p.level() || !"lingyuan".equals(role) || !p.getMainHandItem().is(ModItems.LINGYUAN_SWORD.get())) return;
        var pos = p.position();
        float cadence = (float) Math.clamp(p.getCurrentItemAttackStrengthDelay(), 1, 24);
        var flight = new AbilityVfxPayload(p.getId(), -1, THEME, 0, FLIGHT, pos.add(0, 1.2, 0),
                target.getBoundingBox().getCenter(), .12f, 0, 3, p.level().getGameTime(), false);
        if (!flight.valid()) return;
        long now = p.level().getGameTime();
        Packets.sendToPlayer(p, new AbilityVfxPayload(p.getId(), -1, THEME, 0, CHARGE, pos, pos,
                cadence, BASIC, 9, now, true));
        AbilityVisuals.targeted(p,flight,target);

        BasicCombo prev = BASIC_COMBO.get(p.getUUID());
        int step = (prev == null || now - prev.tick > Math.max(24L, (long) Math.ceil(cadence * 1.7)))
                ? 0 : (prev.step + 1) % 3;
        BASIC_COMBO.put(p.getUUID(), new BasicCombo(step, now));
        Move move = step == 0 ? Move.FIRST : step == 1 ? Move.SECOND : Move.THIRD;
        WeaponPosePayload.play(p, move, Math.clamp((int) Math.ceil(cadence), 8, 12));
    }

    private static void emit(Cast c, int phase, double value, int life) {
        var p = c.player.position();
        AbilityVisuals.emit(c, CHARGE, p, p, value, phase, life, true);
    }
}
