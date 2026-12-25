package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityRuntime.Cast;

public final class JieRework {
    private JieRework() {}

    public static AbilitySkill bind(AbilitySkill.Definition def) {
        return switch (def.index()) {
            case 2 -> new MoonHook(def);
            case 3 -> new RiftWalk(def);
            default -> new PendingBranch(def);
        };
    }

    // Unavailable in the training prototype until the next group of skills is connected.
    private static final class PendingBranch extends Art {
        PendingBranch(Definition def) { super(def); }
        @Override public boolean canRelease(Cast c) { return false; }
        @Override public void release(Cast c) {}
    }

    abstract static class Art extends AbilitySkill {
        Art(Definition def) { super(def); }
        @Override public float manaCost(int rank) { return getManaCost(); }
        @Override public boolean canRelease(Cast c) {
            return !JieState.busy(c.player);
        }
    }
}
