package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

final class SilverWake extends JieRework.Art {
    static final double RADIUS = 2.8;
    SilverWake(Definition def) { super(def); }
    @Override public void release(Cast c) {}

    static void leave(ServerPlayer p) {
        if (PlayerDataProvider.get(p).skillLevel("jie_liubai") <= 0) return;
        Cast c = AbilityRuntime.context(p, com.myriad.character.FirstGroupSkills.byId("jie_liubai"));
        var origin = p.position();
        var layer = SolitarySky.layer(p);
        var contacts = new HashMap<UUID,Vec3>();
        var affected = new HashSet<UUID>();
        for (var t : c.enemies(origin,9)) contacts.put(t.getUUID(),t.position());
        c.repeat(40,1,age -> {
            if (SolitarySky.layer(p) != layer || JieState.outside(p)) return;
            if (age%5 == 1) for (int i=0; i<36; i++) {
                double a = i*Math.PI/18;
                var at = origin.add(RADIUS*Math.cos(a),.1,RADIUS*Math.sin(a));
                SolitarySky.spark(p,at,ParticleTypes.END_ROD);
            }
            for (var t : p.level().getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().move(
                    origin.subtract(p.position())).inflate(9,1,9), e -> SkillTargets.enemy(p,e))) {
                UUID id = t.getUUID();
                Vec3 pos = t.position();
                Vec3 last = contacts.put(id,pos);
                if (last == null || affected.contains(id) || Math.abs(pos.y-origin.y)>1.25
                        || last.distanceToSqr(pos)>6.25 || !JieCombat.sight(p,origin.add(0,.6,0),pos.add(0,.6,0))) continue;
                if (!crossed(last.subtract(origin),pos.subtract(origin))) continue;
                affected.add(id);
                if (!JieCombat.immune(t)) JieState.slow(c,t,.45f+.09f*(c.rank-1),20+2*(c.rank-1));
                float amount = t.getMaxHealth()*.01f;
                c.repeat(60,20,beat -> {
                    if (t.isAlive() && p.level()==t.level())
                        JieState.attached(p,t,()->c.damageRapid(t,amount,DamageCalc.Kind.TRUE));
                });
            }
        });
    }

    static boolean crossed(Vec3 from, Vec3 to) {
        Vec3 a = from.multiply(1,0,1), b = to.multiply(1,0,1), delta = b.subtract(a);
        if (delta.lengthSqr() < .000001) return false;
        double radius = RADIUS * RADIUS;
        if ((a.lengthSqr() < radius) != (b.lengthSqr() < radius)) return true;
        double fraction = Math.clamp(-a.dot(delta)/delta.lengthSqr(),0,1);
        return a.lengthSqr() >= radius && a.add(delta.scale(fraction)).lengthSqr() < radius;
    }
}
