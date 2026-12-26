package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.game.training.TrainingMode;
import net.minecraft.world.phys.Vec3;

final class Formation extends QinuoRework.Art {
    Formation(Definition def) { super(def); }
    @Override public int cooldownTicks(Cast c) { return 0; }
    @Override public boolean canRelease(Cast c) {
        var s = QinuoState.of(c.player);
        if (!super.canRelease(c)) return false;
        if (c.player.isShiftKeyDown() || s.recallAll || s.aimed(28) != null) return true;
        var gun = s.guns[s.selected];
        return (gun.escort() || gun.placed()) && s.charges > 0 && c.point(12) != null;
    }
    @Override public void release(Cast c) {
        var s = QinuoState.of(c.player);
        if (s.recallAll) {
            for (var gun : s.guns) gun.recall(s);
        } else if (s.p.isShiftKeyDown()) {
            s.selected ^= 1;
        } else {
            var aimed = s.aimed(28);
            if (aimed != null) { aimed.recall(s); return; }
            Vec3 at = c.point(12);
            if (at == null || !AbilityTargeting.legalGround(s.p,at,12,true)) return;
            Drone gun = s.guns[s.selected];
            gun.move(s, at.add(0,1,0));
            if (!TrainingMode.isNoCooldown(c.player) && s.charges-- == 2) s.nextCharge = c.now() + s.recharge();
            if (s.guns[1-s.selected].escort()) s.selected ^= 1;
        }
    }
    @Override public boolean requiresStandingPoint() { return true; }
}
