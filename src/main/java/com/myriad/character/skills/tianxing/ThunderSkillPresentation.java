package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.network.Packets;
import com.myriad.combat.ProjectileBasicAttack;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.skills.tianxing.ThunderSwordKinematics.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Role-owned first-person cue scheduling. Gameplay still belongs to each separate skill. */
public final class ThunderSkillPresentation {
    static final double MUZZLE_OFFSET = .4;

    static Vec3 swordTip(Cast c, Pose pose, double progress) {
        var player = c.player;
        var local = tip(pose, progress, player.getMainArm() == HumanoidArm.LEFT);
        Vec3 eye = player.getEyePosition();
        Vec3 forward = player.getLookAngle();
        Vec3 up = player.getUpVector(1);
        Vec3 right = forward.cross(up);
        Vec3 at = eye.add(right.scale(local.x)).add(up.scale(local.y)).subtract(forward.scale(local.z));
        // A close wall may be nearer than the cosmetic sword. Never start a cue beyond it.
        return ProjectileBasicAttack.clip(player, eye, at).end();
    }

    static void windup(Cast c, double range, boolean slash) {
        Vec3 eye = c.player.getEyePosition();
        var line = ProjectileBasicAttack.clip(c.player, eye, eye.add(c.player.getLookAngle().scale(MUZZLE_OFFSET + range)));
        double t = c.windupProgress();
        Vec3 tip = swordTip(c, slash ? LEFT_GUARD : LOW, t / (slash ? SLASH_SETTLE : ARC_SETTLE));
        double width = slash ? .32 - .22*t : .19 - .14*t;
        AbilityVisuals.emit(c, AbilityVfxGeometry.CHARGE, tip, line.end(), width, 0, 2, false);
    }

    private static final AtomicInteger SEQUENCE=new AtomicInteger();
    private ThunderSkillPresentation(){}
    public static int play(Cast c,int action,int ticks){
        int token=SEQUENCE.updateAndGet(n->n==Integer.MAX_VALUE?1:n+1);play(c,action,ticks,token);return token;
    }
    public static void play(Cast c,int action,int ticks,int token){
        Packets.sendToPlayer(c.player,new ThunderSkillViewPayload(action,ticks,c.wallTime(),token));
        broadcastObserverPose(c, action, ticks);
    }

    private static void broadcastObserverPose(Cast c, int action, int ticks) {
        var move = switch (action) {
            case ThunderSkillViewPayload.GROUND -> com.myriad.network.payload.WeaponPosePayload.Move.IAI_DASH;
            case ThunderSkillViewPayload.ARC_READY -> com.myriad.network.payload.WeaponPosePayload.Move.NEEDLE_READY;
            case ThunderSkillViewPayload.ARC_FIRE -> com.myriad.network.payload.WeaponPosePayload.Move.NEEDLE;
            case ThunderSkillViewPayload.GUARD -> com.myriad.network.payload.WeaponPosePayload.Move.DOME;
            case ThunderSkillViewPayload.SLASH_READY -> com.myriad.network.payload.WeaponPosePayload.Move.CLEAVE_READY;
            case ThunderSkillViewPayload.SLASH_FIRE -> com.myriad.network.payload.WeaponPosePayload.Move.CLEAVE;
            case ThunderSkillViewPayload.NINE_FIRE -> com.myriad.network.payload.WeaponPosePayload.Move.RECAST_LIFT;
            case ThunderSkillViewPayload.JUDGMENT_READY -> com.myriad.network.payload.WeaponPosePayload.Move.LINE_READY;
            case ThunderSkillViewPayload.JUDGMENT_FIRE -> com.myriad.network.payload.WeaponPosePayload.Move.LINE;
            case ThunderSkillViewPayload.CANCEL -> com.myriad.network.payload.WeaponPosePayload.Move.RELAX;
            default -> null;
        };
        if (move != null) {
            int dur = move == com.myriad.network.payload.WeaponPosePayload.Move.RELAX ? 1 : Math.max(8, ticks);
            com.myriad.network.payload.WeaponPosePayload.play(c.player, move, dur);
        }
    }
    /** Same interruptible charge/lock as existing skills; the completion cue is never predicted. */
    public static void charged(Cast c,int ticks,int ready,int fire,Runnable release){
        ThunderAudio.play(c,ThunderAudio.Cue.CHARGE);
        int token = play(c, ready, ticks);
        c.windup(ticks, 0, () -> {
            c.offensiveAction();
            play(c, fire, 10, token);
            release.run();
        });
        // Local action time can stretch the windup past its nominal world-tick duration.
        c.whileActive(Integer.MAX_VALUE, age -> {
            if (c.phase() == AbilityRuntime.Phase.CANCELLED) play(c, ThunderSkillViewPayload.CANCEL, 0, token);
            return c.phase() == AbilityRuntime.Phase.WINDUP;
        });
    }
}
