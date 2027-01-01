package com.myriad.character.skills.keheng;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.player.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.*;
import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** Echoes reuse pre-mitigation cast attributes, never a previous damage receipt. */
public final class EngravedEchoSkill extends KehengSkill {
    public EngravedEchoSkill(Definition d){super(d);}
    @Override public void release(Cast c){}
    public static float ratio(int rank){return .25f+.05f*rank;}
    static void repeat(Cast c, Vec3 origin, java.util.function.Consumer<Float> action) {
        int rank=c.data.skillLevel("keheng_kehen");
        if (rank<=0) return;
        c.buff("g1_keheng_echo",12);
        c.later(12,false,()->{
            KehengVisuals.pulse(c,origin,.75);
            KehengAudio.playAt(c.player.level(),origin,"echo",.25f,1.26f);
            action.accept(ratio(rank));
        });
    }
    static void hit(Cast c, LivingEntity target, float raw, float multiplier) {
        float value=raw*multiplier*KehengTimeFields.bonus(c.player,target);
        if (multiplier<1) c.damage(target,value,MAGIC,false);
        else c.damageRapid(target,value,MAGIC);
    }
}
