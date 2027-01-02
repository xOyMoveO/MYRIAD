package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Only the presentation signal occupies the angle slot. Never publish a hidden destination. */
final class OperaCues {
    static final int MARK_RED=11, MARK_JADE=12, DUET=13, FINALE=14, PULL=15;
    static final int PAPER=16, VEIL=17, SWAP_RED=18, SWAP_JADE=19, SHATTER=20, HUNT=21;
    static final int CUT=22, DART=23;
    static final int THREAD_LOCK=24, TRIP=25, SILENCE=26, STUN=27, BIND=28, CLOSE=29, PIERCE=30;
    static final int TRIP_LINE=31, LAND=32, HUSH=33, STAGE=34, ARRIVE=35;

    private OperaCues() {}

    static boolean wei(int cue) {
        return cue==MARK_JADE || cue==VEIL || cue==SWAP_JADE || cue==HUNT || cue==CUT;
    }

    static boolean costume(int cue) { return cue>=PAPER && cue<=HUNT; }

    static void costume(Cast c, Vec3 origin, int signal, boolean privateOnly) {
        var foot = origin.add(0,.06,0);
        AbilityVisuals.emit(c,BURST,foot,foot.add(c.forward(1)),.79,signal,10,privateOnly);
    }

    static void contact(TwinState s, LivingEntity target, int signal) {
        var c = s.context(0);
        var at = target.position().add(0,.06,0);
        var packet = new AbilityVfxPayload(s.p.getId(),-1,AbilityVfxPayload.HUZUO_THEME,0,BURST,
                at,at.add(c.forward(1)),.68f,signal,signal==FINALE ? 15 : 11,c.wallTime(),false);
        AbilityVisuals.broadcast(s.p,packet,v -> VisionSystem.canSee(v,target));
    }

    // Brief contact accents follow the visible victim. Lasting CC duration belongs to ControlStatusSystem.
    static void accent(TwinState s, LivingEntity target, int cue, int ticks) {
        AbilityVisuals.following(s.context(0),BURST,target,.7,cue,ticks);
    }

    static void pull(TwinState s, Cast c, LivingEntity target) {
        var source = s.body(false);
        if (source == null || target == null) return;
        var packet = new AbilityVfxPayload(s.p.getId(),-1,AbilityVfxPayload.HUZUO_THEME,2,BEAM,
                source.getBoundingBox().getCenter(),target.getBoundingBox().getCenter(),.12f,PULL,5,c.wallTime(),false);
        AbilityVisuals.broadcast(s.p,packet,v -> VisionSystem.canSee(v,source) && VisionSystem.canSee(v,target));
    }
}
