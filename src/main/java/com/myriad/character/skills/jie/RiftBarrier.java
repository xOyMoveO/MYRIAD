package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

final class RiftBarrier extends JieRework.Art {
    static final AbilityDamageFormula BASE = AbilityDamageFormula.bonusPhysical(70,20,.50f);
    static final AbilityDamageFormula CENTER = AbilityDamageFormula.bonusPhysical(32,10,.15f);
    RiftBarrier(Definition def) { super(def); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(BASE,CENTER); }
    @Override public boolean canRelease(Cast c) {
        return RiftWalk.canOpen(c) && (JieState.outside(c.player)
                || JieCombat.sight(c.player,c.player.position().add(0,.6,0),c.player.position().add(0,.6,0).add(c.forward(3))));
    }

    @Override public void release(Cast c) {
        var s = JieState.of(c.player);
        var dir = c.forward(1);
        if (RiftWalk.exitFor(c,()->new Field(c,c.player.position(),dir).begin())) return;
        var center = c.player.position().add(dir.scale(3));
        s.casting = true;
        c.actionLater(6,()->{
            s.casting = false;
            if (c.data.getBuff("g1_stun")==0) new Field(c,center,dir).begin();
        });
    }

    static final class Field {
        final Cast c;
        final Vec3 at, dir, side;
        final HashMap<UUID,Double> previous = new HashMap<>();
        final HashSet<UUID> pushed = new HashSet<>();
        long started;
        int next;
        Field(Cast c, Vec3 at, Vec3 dir) {
            this.c = c;
            this.at = at;
            this.dir = dir;
            this.side = JieCombat.side(dir);
        }

        void begin() {
            started = c.now();
            var s = JieState.of(c.player);
            s.barrier = this;
            tick(s);
        }

        void tick(JieState s) {
            long age = c.now()-started;
            if (age%4==0) {
                for(int i=-12;i<=12;i++) for(int edge:new int[]{-1,1}) {
                    Vec3 pos = at.add(side.scale(i*.25)).add(dir.scale(edge));
                    if (visible(pos)) SolitarySky.spark(c.player,pos.add(0,.15,0),ParticleTypes.REVERSE_PORTAL);
                }
            }
            for (var t : c.enemies(at,6)) {
                Vec3 offset=t.position().subtract(at);
                if (Math.abs(offset.dot(side))>3 || !visible(t.position())) continue;
                double y = offset.dot(dir);
                Double was = previous.put(t.getUUID(),y);
                if (was!=null && Math.abs(was)>.001 && was*y<=0 && Math.abs(was-y)<2.5
                        && !JieCombat.immune(t) && !com.myriad.combat.effect.KnockbackBuffer.recentlyForced(t)
                        && pushed.add(t.getUUID())) {
                    JieCombat.push(t, dir.scale(Math.signum(was)));
                }
            }
            resolve(s,age,false);
        }

        boolean visible(Vec3 pos) {
            return Math.abs(pos.y-at.y)<=1 && JieCombat.sight(c.player,at.add(0,.6,0),pos.add(0,.6,0));
        }

        void resolve(JieState s, long age, boolean early) {
            if (s.barrier!=this) return;
            while(next<4 && age>=switch(next){case 0->0;case 1->15;case 2->30;default->50;}) strike(next++);
            if (early && next<4) { next=4; strike(3); }
            if (next==4) s.barrier=null;
        }

        void strike(int stage) {
            float part = switch(stage) { case 0 -> .25f; case 1,2 -> .20f; default -> .35f; };
            for (var t : c.enemies(at,4)) {
                Vec3 delta = t.position().subtract(at);
                double x = Math.abs(delta.dot(side));
                if (x>3 || Math.abs(delta.dot(dir))>1 || !visible(t.position())) continue;
                float damage = BASE.value(c)*part + (stage==3 && x<=1 ? CENTER.value(c) : 0);
                if (JieCombat.hit(c,t,damage) && stage==0 && !JieCombat.immune(t))
                    JieState.slow(c,t,.30f,20);
            }
            AbilityVisuals.arc(c,at,3,180);
        }

        boolean overlaps(Vec3 origin,Vec3 forward) {
            for(int i=-12;i<=12;i++) for(int edge=-1;edge<=1;edge++){
                Vec3 test = at.add(side.scale(i*.25)).add(dir.scale(edge));
                if (visible(test) && FoldHeavens.within(c,origin,forward,test,1.5)) return true;
            }
            return false;
        }
    }
}
