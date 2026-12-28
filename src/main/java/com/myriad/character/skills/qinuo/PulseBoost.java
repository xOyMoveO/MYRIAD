package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.network.payload.WeaponPosePayload;
import net.minecraft.world.phys.Vec3;

final class PulseBoost extends QinuoRework.Art {
    PulseBoost(Definition def) { super(def); }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && c.data.getBuff("g1_root") == 0; }
    @Override public boolean recastAvailable(Cast c) { return QinuoState.of(c.player).boostUntil > c.now(); }
    @Override public void recast(Cast c) {
        var s = QinuoState.of(c.player);
        if (!canRelease(c) || !s.pay(20)) return;
        s.boostUntil = 0;
        dash(s,c,false,true);
    }
    @Override public void release(Cast c) {
        var s = QinuoState.of(c.player);
        s.lift = 0;
        dash(s,c,false,false);
    }
    static void dash(QinuoState s, Cast c, boolean armor, boolean again) {
        var input = c.player.getLastClientInput();
        Vec3 f = c.forward(1);
        Vec3 move = f.scale((input.forward()?1:0)-(input.backward()?1:0))
                .add(new Vec3(f.z,0,-f.x).scale((input.left()?1:0)-(input.right()?1:0)));
        if (move.lengthSqr() < .01) move = f;
        double rise = Math.clamp(c.player.getLookAngle().y * 5,0,armor ? 2 : Math.min(2,3-s.lift));
        if (!armor) s.lift += rise;
        double distance = armor ? 6 : 5;
        Vec3 delta = move.normalize().scale(Math.sqrt(distance*distance-rise*rise)).add(0,rise,0);
        if (!armor && s.guns[0].escort() && s.guns[1].escort() && s.marked())
            for (var gun : s.guns) gun.volley(s,s.mark,true);
        OrbitView.sound(s,"boost",armor?.64f:.58f,armor?.86f:again?1.12f:1f);
        AbilityVisuals.motionTrail(c,s.p.position(),s.p.position().add(delta));
        WeaponPosePayload.aimed(s.p, WeaponPosePayload.Move.STEP, armor ? 8 : 7, delta);
        c.actionDash(delta,armor?6:5,.25,(t,first)->{},()->{
            if (armor) c.slow(s.p,15,4);
            else {
                s.focusUntil = c.now()+20;
                if (!again) s.boostUntil = c.now()+30;
            }
        },false,false);
    }
}
