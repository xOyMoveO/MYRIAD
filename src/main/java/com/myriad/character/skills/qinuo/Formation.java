package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.realm.SkyCity;
import com.myriad.network.payload.WeaponPosePayload;
import net.minecraft.world.phys.Vec3;

final class Formation extends QinuoRework.Art {
    Formation(Definition def) { super(def); }
    static void confirm(QinuoState s,boolean recallAll) {
        if (!s.free() || s.rank(3)==0 || s.stunned() || !s.p.getMainHandItem().is(com.myriad.registry.ModItems.ORBIT.get())) return;
        s.recallAll=recallAll;
        try {
            var skill=com.myriad.character.FirstGroupSkills.node("qinuo",3);
            com.myriad.game.lobby.RecallSystem.cancel(s.p);
            AbilityRuntime.request(s.p,s.data,skill);
        } finally { s.recallAll=false; }
    }
    @Override public int cooldownTicks(Cast c) { return 0; }
    @Override public boolean canRelease(Cast c) {
        var s = QinuoState.of(c.player);
        if (!super.canRelease(c)) return false;
        if (c.player.isShiftKeyDown() || s.recallAll || s.aimed(28) != null) return true;
        var gun = s.guns[s.selected];
        if (!(gun.escort() || gun.placed()) || s.charges<1) return false;
        c.point=c.point(12);
        return c.point!=null && SkyCity.canMount(s.level,c.point);
    }
    @Override public void release(Cast c) {
        var s = QinuoState.of(c.player);
        if (s.recallAll) {
            boolean any=false;
            for (var gun : s.guns) if (gun.placed() || gun.phase==Drone.Phase.FLIGHT) { gun.recall(s); any=true; }
            if (any) OrbitView.sound(s,"recall",.52f,.94f);
            WeaponPosePayload.play(s.p, WeaponPosePayload.Move.ECHO, 7);
        } else if (s.p.isShiftKeyDown()) {
            s.selected ^= 1;
            OrbitView.sound(s,"link",.24f,1.40f);
            WeaponPosePayload.play(s.p, WeaponPosePayload.Move.ECHO, 5);
        } else {
            var aimed = s.aimed(28);
            if (aimed != null) {
                OrbitView.sound(s,aimed.pos,"recall",.50f,1.04f);
                aimed.recall(s);
                WeaponPosePayload.play(s.p, WeaponPosePayload.Move.ECHO, 7);
                return;
            }
            Vec3 at = c.point;
            if (at == null || !AbilityTargeting.legalGround(s.p,at,12,true) || !SkyCity.canMount(s.level,at)) return;
            Drone gun = s.guns[s.selected];
            gun.move(s, at.add(0,1,0));
            WeaponPosePayload.play(s.p, WeaponPosePayload.Move.ECHO, 7);
            if (!TrainingMode.isNoCooldown(c.player) && s.charges-- == 2) s.nextCharge = c.now() + s.recharge();
            if (s.guns[1-s.selected].escort()) s.selected ^= 1;
        }
    }
    @Override public boolean requiresStandingPoint() { return true; }
}
