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
    // A conservative first-contact estimate from the caster's own spells and released observations.
    // Do not turn an uncertain future hit into a settled receipt or stop basic attacks on its account.
    record Forecast(long until, float raw, java.util.function.BiPredicate<UUID,Vec3> covers) {}
    public static double forecast(net.minecraft.server.level.ServerPlayer player, UUID target, Vec3 observed) {
        double estimate=0;
        long now=com.myriad.game.duel.DuelClock.now(player);
        for(var echo:KehengState.of(player).echoes)
            if(echo.until>now && echo.covers.test(target,observed))estimate+=echo.raw*.4;
        return estimate;
    }
    static void repeat(Cast c, Vec3 origin, float raw, java.util.function.BiPredicate<UUID,Vec3> covers,
                       java.util.function.Consumer<Float> action) {
        int rank=c.data.skillLevel("keheng_kehen");
        if (rank<=0) return;
        Vec3 feet=c.player.position(), facing=c.forward(1);
        var forecast=new Forecast(c.now()+12,raw*ratio(rank),covers);
        var echoes=KehengState.of(c.player).echoes;
        echoes.add(forecast);
        c.buff("g1_keheng_echo",12);
        c.later(12,false,()->{
            echoes.remove(forecast);
            KehengVisuals.pulse(c,feet,.75);
            // Each confirmed cut carries its own moving echo.
            if (c.skill.index() != 4)
                AbilityVisuals.emit(c,AbilityVfxGeometry.TRAIL,feet,feet.add(facing),2.2,85,c.skill.index()==2?9:19,false);
            KehengAudio.playAt(c.player.level(),origin,"echo",.44f,1.04f);
            action.accept(ratio(rank));
        });
    }
    /** Independent time records a contact without an immediate HP/shield receipt. */
    static boolean hit(Cast c, LivingEntity target, float raw, float multiplier) {
        float value=raw*multiplier*KehengTimeFields.bonus(c.player,target);
        int before=KehengTimeFields.queuedHits(c.player,target);
        boolean applied=multiplier<1 ? c.damage(target,value,MAGIC,false) : c.damageRapid(target,value,MAGIC);
        return applied || KehengTimeFields.queuedHits(c.player,target)>before;
    }
}
