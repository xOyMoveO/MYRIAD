package com.myriad.character.skills.yingxiao;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.NightSkillViewPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.network.Packets;

/** Called by the individual skill only after actual authoritative release/recast/arrival. */
public final class NightSkillPresentation {
    private NightSkillPresentation(){}
    public static void play(Cast c,int action,int ticks){
        Packets.sendToPlayer(c.player,new NightSkillViewPayload(action,ticks,c.wallTime(),c.castId()));
        Move move = mapMove(action);
        if (move != null) {
            WeaponPosePayload.play(c.player, move, action == NightSkillViewPayload.CANCEL ? 3 : Math.max(4, ticks));
        }
    }
    /** Recast shadow-return cue: keeps NightSkillViewPayload compat and broadcasts RECAST_LIFT. */
    public static void playRecast(Cast c, int ticks) {
        Packets.sendToPlayer(c.player, new NightSkillViewPayload(NightSkillViewPayload.RETURN, ticks, c.wallTime(), c.castId()));
        WeaponPosePayload.play(c.player, Move.RECAST_LIFT, Math.max(4, ticks));
    }
    public static void cancel(Cast c){play(c,NightSkillViewPayload.CANCEL,0);}
    private static Move mapMove(int action) {
        return switch (action) {
            case NightSkillViewPayload.THROW -> Move.NEEDLE;
            case NightSkillViewPayload.MERGE -> Move.IAI_GUARD;
            case NightSkillViewPayload.DASH -> Move.IAI_DASH;
            case NightSkillViewPayload.RETURN -> Move.STEP;
            case NightSkillViewPayload.SHIELD -> Move.DOME;
            case NightSkillViewPayload.READY -> Move.IAI_READY;
            case NightSkillViewPayload.STRIKE -> Move.IAI_FINISH;
            case NightSkillViewPayload.CANCEL -> Move.RELAX;
            default -> null;
        };
    }
}
