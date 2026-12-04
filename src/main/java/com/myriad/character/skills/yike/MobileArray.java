package com.myriad.character.skills.yike;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import java.util.HashMap;
import java.util.Map;

/** Four manually committed shots; deployment is stationary, the resulting stance is mobile. */
public final class MobileArray extends AbilitySkill {
    public MobileArray(Definition definition) { super(definition); }
    @Override public Map<String, Number> descriptionFields(int rank) {
        var fields = new HashMap<>(YikeStance.ShotForm.MOBILE.artilleryDescriptionFields(this, rank));
        fields.put("refraction_haste_seconds", YikeStance.REFRACTED_HASTE_TICKS / 20.0);
        fields.put("refraction_haste_percent", Math.round(YikeStance.REFRACTED_HASTE_BONUS * 100.0));
        return Map.copyOf(fields);
    }
    @Override public int commitWindupTicks() { return 7; }
    @Override public void preparing(Cast c){YikeVfx.event(c,"deploy",c.player.getEyePosition(),c.player.getEyePosition().add(c.player.getLookAngle()),.35f,commitWindupTicks());}
    @Override public boolean hasOwnCastSound() { return true; }
    @Override public boolean canRelease(Cast c) { return !YikeStance.active(c.player); }
    @Override public boolean recastAvailable(Cast c) { return YikeStance.recastAvailable(c); }
    @Override public boolean recastWhileRooted() { return true; }
    @Override public boolean recastDuringChannel() { return true; }
    @Override public void recast(Cast c) { YikeStance.recast(c); }
    @Override public void release(Cast c) { YikeStance.enter(c, true); }
}
