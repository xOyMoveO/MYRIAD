package com.myriad.character.skills.keheng;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.player.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.*;

/** 未来预演. Called after current shields and before any lethal health loss. */
public final class ConstantStepSkill extends KehengSkill {
    public ConstantStepSkill(Definition d){super(d);}
    @Override public void release(Cast c){}
    public static boolean evade(ServerPlayer p,net.minecraft.world.damagesource.DamageSource src,float amount){
        var d=PlayerDataProvider.get(p);
        int rank=d.skillLevel("keheng_hengbu");
        if(rank<=0||!"keheng".equals(d.getCharacterId())||!p.isAlive()||amount<p.getHealth()
                ||src.is(net.minecraft.world.damagesource.DamageTypes.GENERIC_KILL)
                ||src.is(net.minecraft.world.damagesource.DamageTypes.FELL_OUT_OF_WORLD)
                ||NpcCombat.fountain(src))return false;
        if(d.getBuff("g1_keheng_preview")>0)return true;
        if(d.getCooldown("keheng_hengbu")>0)return false;
        var c=AbilityRuntime.context(p,FirstGroupSkills.node("keheng",1));
        d.setCooldown(c.skill.getId(),AbilityRuntime.effectiveCooldownTicks(p,d,c.skill.getCooldownTicks(rank)));
        var ranks = d.getSkillLevels();
        for (int slot = 0; slot < 3; slot++) {
            var skill = FirstGroupSkills.resolve(CharacterType.KEHENG, slot, ranks);
            if (d.skillLevel(skill.getId()) <= 0) continue;
            d.setCooldown(skill.getId(), 0);
            if (skill instanceof OffbeatStepSkill) OffbeatStepSkill.refill(c);
        }
        c.buff("g1_keheng_preview",7);
        WeaponPosePayload.play(p,WeaponPosePayload.Move.FIELD_SHIELD,7);
        var forward=Vec3.directionFromRotation(0,p.getYRot());
        KehengVisuals.send(c,KehengVisuals.recipe(c,AbilityVfxGeometry.TRAIL,p.position(),p.position().add(forward),2.2,90,7,-1,0));
        KehengState.vanish(c,7);
        KehengVisuals.impact(c,p.getEyePosition());
        KehengAudio.play(p,"break",.74f,1f);
        KehengAudio.play(p,"foresight",.85f,1);
        c.later(7,false,()->c.haste(.35f,30));
        PlayerDataProvider.syncToClient(p);
        return true;
    }
}
