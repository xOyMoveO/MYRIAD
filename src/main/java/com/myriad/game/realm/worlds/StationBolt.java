package com.myriad.game.realm.worlds;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.combat.DamageCalc;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.realm.RealmGate;
import com.myriad.game.realm.worlds.RealmScene.Member;
import java.util.List;
import java.util.UUID;
import java.util.function.IntPredicate;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;

/** Side gates use a travelling light instead of a hitscan. A portal is a discontinuity
 * in the flight's sweep, not a swept line between two points on different platforms. */
final class StationBolt {
    private final ServerPlayer owner;
    private final UUID id=UUID.randomUUID();
    private final long expires;
    private RealmGate.Flight ray;
    private boolean removed;

    StationBolt(ServerPlayer owner,RealmGate.Flight ray,long now) {
        this.owner=owner;
        this.ray=ray;
        expires=now+100;
        AbilityRuntime.registerProjectile(id,owner,owner.level(),ray.start(),this::close);
    }

    boolean advance(RealmScene.Site site,StationRoutes routes,List<Member> actors,long now,IntPredicate open) {
        if (removed || now>=expires || !owner.isAlive() || owner.isRemoved() || owner.isSpectator()) return false;
        Member origin=null;
        for (var actor:actors) if (actor.player()==owner) origin=actor;
        if (origin==null || owner.level()!=site.level() || FoldedHall.within(site,origin.feet())) return false;
        var level=owner.level();
        double travel=.8*ActionTime.multiplier(id,level.getGameTime());
        while (travel>1e-7) {
            var step=routes.segment(origin,actors,ray,Math.min(travel,ray.remaining()),open);
            if (step.hit()!=null) {
                var target=step.hit().player();
                close();
                DamageCalc.dealDamage(owner,target,target.getMaxHealth()*.08f,DamageCalc.Kind.MAGIC);
                return false;
            }
            if (step.next()==null) return false;
            travel-=step.distance();
            boolean crossed=step.next().crossings()!=ray.crossings();
            ray=step.next();
            if (crossed) {
                if (!AbilityRuntime.relocateProjectile(id,owner,ray.start(),ray.direction())) return false;
            } else AbilityRuntime.updateProjectilePosition(id,ray.start());
        }
        for (var actor:actors) {
            var p=actor.player();
            if (p instanceof AiHeroPlayer || p.connection==null || FoldedHall.within(site,actor.feet())
                    || !VisionSystem.personallySeesPoint(p,ray.start())) continue;
            var at=ray.start();
            level.sendParticles(p,ParticleTypes.END_ROD,false,false,at.x,at.y,at.z,3,.05,.05,.05,0);
        }
        return true;
    }

    void close() {
        if (removed) return;
        removed=true;
        AbilityRuntime.untrackProjectile(id);
        ActionTime.clearTarget(id);
    }
}
