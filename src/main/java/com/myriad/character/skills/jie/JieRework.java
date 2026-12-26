package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityRuntime.Cast;

public final class JieRework {
    private JieRework() {}

    public static AbilitySkill bind(AbilitySkill.Definition def) {
        return switch (def.index()) {
            case 0 -> new BoneEcho(def);
            case 1 -> new SilverWake(def);
            case 2 -> new MoonHook(def);
            case 3 -> new RiftWalk(def);
            case 4 -> new MoonHunt(def);
            case 5 -> new RiftBarrier(def);
            case 6 -> new SolitarySky(def);
            case 7 -> new FoldHeavens(def);
            default -> throw new IllegalArgumentException("Invalid Jie slot " + def.index());
        };
    }

    abstract static class Art extends AbilitySkill {
        Art(Definition def) { super(def); }
        @Override public boolean hasOwnCastSound() { return true; }
        @Override public float manaCost(int rank) { return getManaCost(); }
        @Override public boolean canRelease(Cast c) {
            return !JieState.busy(c.player);
        }
    }
}
