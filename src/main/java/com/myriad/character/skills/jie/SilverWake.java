package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.SkillTargets;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.MatchControl;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

final class SilverWake extends JieRework.Art {
    static final double RADIUS = 3.5;
    static final int DURATION_TICKS = 50;
    SilverWake(Definition def) { super(def); }
    @Override public void release(Cast c) {}

    private record Contact(Vec3 point, int teleport) {
        static Contact sample(LivingEntity t) {
            int serial = t instanceof ServerPlayer p && p.connection instanceof JieWallPhase.TeleportSequence s
                    ? s.myriad$teleportSequence() : 0;
            return new Contact(t.position(), serial);
        }
    }

    static void leave(ServerPlayer p) {
        if (PlayerDataProvider.get(p).skillLevel("jie_liubai") <= 0) return;
        Cast c = AbilityRuntime.context(p, com.myriad.character.FirstGroupSkills.byId("jie_liubai"));
        var origin = p.position();
        long started = c.now();
        com.myriad.character.ability.AbilityVisuals.emit(c,2,origin.add(0,.06,0),origin.add(0,0,1),RADIUS,360,DURATION_TICKS,false);
        var layer = SolitarySky.layer(p);
        var contacts = new HashMap<UUID,Contact>();
        var affected = new HashSet<UUID>();
        for (var t : c.enemies(origin,9)) contacts.put(t.getUUID(),Contact.sample(t));
        c.repeat(DURATION_TICKS,1,age -> {
            if (SolitarySky.layer(p) != layer || JieState.outside(p)) return;
            if (age%8 == 1) for (int i=0; i<20; i++) {
                double a = i*Math.PI/10;
                var at = origin.add(RADIUS*Math.cos(a),.14,RADIUS*Math.sin(a));
                SolitarySky.spark(p,at,ParticleTypes.REVERSE_PORTAL);
            }
            for (var t : p.level().getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().move(
                    origin.subtract(p.position())).inflate(9,1,9), e -> SkillTargets.enemy(p,e))) {
                UUID id = t.getUUID();
                Vec3 pos = t.position();
                var current = Contact.sample(t);
                var previous = contacts.put(id,current);
                if (affected.contains(id) || Math.abs(pos.y-origin.y)>1.25
                        || !JieCombat.sight(p,origin.add(0,.6,0),pos.add(0,.6,0))) continue;
                boolean inside = pos.subtract(origin).horizontalDistanceSqr() <= (RADIUS + .01) * (RADIUS + .01);
                boolean crossedEdge = previous != null && previous.teleport == current.teleport
                        && previous.point.distanceToSqr(pos) <= 6.25
                        && crossed(previous.point.subtract(origin), pos.subtract(origin));
                if (!inside && !crossedEdge) continue;
                affected.add(id);
                if (t instanceof ServerPlayer victim && (victim instanceof AiHeroPlayer || MatchControl.driving(victim))) {
                    MatchControl.warnings(victim).spentSilverWake(p.getId(), started);
                }
                JieAudio.play(p,pos,"string",.66f,1f);
                com.myriad.character.ability.AbilityVisuals.burst(c,pos.add(0,.65,0),1.05);
                if (!JieCombat.immune(t)) JieState.slow(c,t,.45f+.09f*(c.rank-1),30+2*(c.rank-1));
                float rate = .01f + .007f * (c.rank - 1);
                float amount = t.getMaxHealth() * rate;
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
