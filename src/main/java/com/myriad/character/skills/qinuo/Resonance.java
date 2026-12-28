package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.world.entity.LivingEntity;

final class Resonance extends QinuoRework.Art {
    Resonance(Definition def) { super(def); }
    @Override public void release(Cast c) {}

    static void hit(QinuoState s, LivingEntity target, boolean rifle) {
        if (s.rank(0) == 0) return;
        if (s.resonating != target || s.now() > s.stackUntil) {
            s.stacks = 0;
            s.resonating = target;
        } else if (s.stacks == 4) {
            s.stacks = 0;
            s.resonating = null;
            s.mag.credit(s.gun());
            OrbitView.sound(s,"resonance",.56f,1f);
            for (var gun : s.guns) if (gun.escort()) gun.volley(s, target, false);
            return;
        } else if (s.lastRifle != rifle) s.stacks++;
        s.lastRifle = rifle;
        s.stackUntil = s.now() + 40;
    }
}
