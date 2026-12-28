package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityRuntime.Cast;

public final class QinuoRework {
    private QinuoRework() {}

    public static AbilitySkill bind(AbilitySkill.Definition def) {
        return switch (def.index()) {
            case 0 -> new Resonance(def);
            case 1 -> new Matrix(def);
            case 2 -> new Authorization(def);
            case 3 -> new Formation(def);
            case 4 -> new PulseBoost(def);
            case 5 -> new NeuralLink(def);
            case 6 -> new SkyArmor(def);
            case 7 -> new Fortress(def);
            default -> throw new IllegalArgumentException(def.id());
        };
    }

    abstract static class Art extends AbilitySkill {
        Art(Definition def) { super(def); }

        @Override public boolean hasOwnCastSound() { return true; }

        @Override public boolean canRelease(Cast c) {
            return c.data.skillLevel(getId())>0 && QinuoState.of(c.player).free();
        }
    }
}
