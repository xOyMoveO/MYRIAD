package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;

public final class HuzuoRework {
    private HuzuoRework() {}
    public static AbilitySkill bind(AbilitySkill.Definition def) {
        return switch(def.index()) {
            case 0 -> new Duet(def);
            case 1 -> new Trick(def);
            case 2 -> new Invitation(def);
            case 3 -> new StandIn(def);
            case 4 -> new Tightrope(def);
            case 5 -> new Masks(def);
            case 6 -> new Opening(def);
            case 7 -> new Curtain(def);
            default -> throw new IllegalArgumentException(def.id());
        };
    }
    abstract static class Art extends AbilitySkill {
        Art(Definition def) { super(def); }
        @Override public boolean hasOwnCastSound() { return true; }
        @Override public float manaCost(int rank) { return getManaCost(); }
        @Override public float manaCost(Cast c) { return TwinRules.cost(index(),TwinState.of(c.player).wei); }
        @Override public int cooldownTicks(Cast c) {
            return index()>=2 && index()<6 && TwinState.of(c.player).wei
                    ? TwinRules.weiCooldown(index(),c.rank):super.cooldownTicks(c);
        }
        @Override public final boolean canRelease(Cast c) {
            var s=TwinState.of(c.player);
            return s.rank(index())>0 && s.free() && (!isUltimate() || s.now()>=s.ban)
                    && (isUltimate() && s.solo()?s.solo.canCast():ready(s,c));
        }
        boolean ready(TwinState s,Cast c) { return true; }
        @Override public final void release(Cast c) {
            var s=TwinState.of(c.player);
            s.enter();
            if (isUltimate() && s.solo()) s.solo.cast(c);
            else cast(s,c);
        }
        abstract void cast(TwinState s,Cast c);
    }
}
