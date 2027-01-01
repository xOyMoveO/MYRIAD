package com.myriad.character.skills.jie;

import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

final class FoldHeavens extends JieRework.Art {
    static final AbilityDamageFormula TOTAL = AbilityDamageFormula.bonusPhysical(220,90,.75f);
    FoldHeavens(Definition def) { super(def); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(TOTAL); }
    @Override public boolean canRelease(Cast c) { return RiftWalk.canOpen(c); }

    static boolean within(Cast c, Vec3 from, Vec3 dir, Vec3 pos, double width) {
        var delta=pos.subtract(from);
        double z=dir.dot(delta);
        return z>=1 && z<=9 && Math.abs(delta.y)<=2.0 && Math.abs(delta.dot(JieCombat.side(dir)))<=width
                && JieCombat.sight(c.player,from.add(0,.9,0),pos.add(0,.9,0));
    }

    @Override public void release(Cast c) {
        var fold = new Fold(c);
        JieAudio.pose(c.player,Move.LINE_READY,16);
        JieAudio.play(c.player,"enter",.52f,.84f);
        fold.lockMovement(32);
        if (RiftWalk.exitFor(c,fold::collapse)) {
            c.repeat(13,1,age->{ if (JieState.outside(c.player)) fold.warn(age); });
            fold.warn(0);
            return;
        }
        fold.state.casting = true;
        fold.warn(0);
        c.actionWhile(14,t->{
            if (fold.interrupted() || t<7 && SilenceSystem.isSilenced(c.player)) {
                fold.state.casting=false;
                fold.unlockMovement();
                return false;
            }
            fold.warn(t);
            if (t>=14) fold.collapse();
            return t<14;
        });
    }

    private static final class Fold {
        final Cast c;
        final JieState state;
        final Vec3 from;
        final long impulse;
        final HashSet<UUID> caught = new HashSet<>();
        Vec3 dir;
        double last = 4;
        Fold(Cast c) {
            this.c=c;
            state=JieState.of(c.player);
            from=c.player.position();
            impulse=KnockbackBuffer.impulseToken(c.player);
            dir=c.forward(1);
        }
        void lockMovement(int ticks) {
            c.data.setBuff("jie_fold_lock", ticks);
            c.player.setDeltaMovement(Vec3.ZERO);
            c.player.syncVelocity = true;
            com.myriad.player.PlayerDataProvider.syncToClient(c.player);
        }
        void unlockMovement() {
            if (c.data.getBuff("jie_fold_lock") > 0) {
                c.data.setBuff("jie_fold_lock", 0);
                com.myriad.player.PlayerDataProvider.syncToClient(c.player);
            }
        }
        boolean interrupted() {
            if (c.data.getBuff("g1_stun")>0 || KnockbackBuffer.impulseToken(c.player)!=impulse) return true;
            if (from.distanceToSqr(c.player.position())>.001) {
                c.player.teleportTo(from.x,from.y,from.z);
                c.player.setDeltaMovement(Vec3.ZERO);
                c.player.syncVelocity = true;
            }
            return false;
        }
        void warn(double age) {
            if (age<7) dir=c.forward(1);
            if (((int)age)%3==0) draw(4);
        }
        void draw(double width) {
            Vec3 base=from.add(dir);
            RiftWalk.emitLayerVfx(c,11,base,base.add(dir.scale(8)),Math.max(.15,width),0,4);
            for(int z=1;z<=9;z+=2) for(int sign:new int[]{-1,1}) {
                var at=from.add(dir.scale(z)).add(JieCombat.side(dir).scale(sign*width));
                if (JieCombat.sight(c.player,from.add(0,.9,0),at.add(0,.9,0)))
                    SolitarySky.spark(c.player,at.add(0,.5,0),ParticleTypes.REVERSE_PORTAL);
            }
        }
        void collapse() {
            c.offensiveAction();
            JieAudio.pose(c.player,Move.LINE,21);
            JieAudio.play(c.player,"fold",.72f,1f);
            state.casting=true;
            lockMovement(18);
            c.actionWhile(16,t->{
                if (interrupted()) { state.casting=false; unlockMovement(); return false; }
                Vec3 side=JieCombat.side(dir);
                double width=Math.max(0,4-t/3);
                if (last>0) {
                    draw(width);
                    for(var target:c.enemies(from,10)) {
                        var at=target.position();
                        double x=at.subtract(from).dot(side);
                        if (!within(c,from,dir,at,4.01)) continue;
                        if (Math.abs(x)>=width && Math.abs(x)<=last+.001 && caught.add(target.getUUID()))
                            JieCombat.hit(c,target,TOTAL.value(c)*.3f);
                        if (caught.contains(target.getUUID()) && target.isAlive() && Math.abs(x)>width)
                            JieCombat.push(c.player,target,side.scale(-Math.signum(x)*Math.min(last-width,Math.abs(x)-width)));
                    }
                    last=width;
                }
                if(t<16) return true;
                state.casting=false;
                unlockMovement();
                JieAudio.play(c.player,"fold_slam",.88f,1f);
                for(var target:c.enemies(from,10))
                    if(within(c,from,dir,target.position(),1.5) && JieCombat.hit(c,target,TOTAL.value(c)*.7f)) JieAudio.contact(c.player,120);
                AbilityVisuals.emit(c,5,from.add(dir).add(0,.7,0),from.add(dir.scale(9)).add(0,.7,0),1.5,0,14,false);
                AbilityVisuals.burst(c,from.add(dir.scale(4.5)).add(0,.85,0),2.3);
                var seam=state.seam;
                if(seam!=null && seam.overlaps(from,dir)) seam.detonate(state);
                return false;
            });
        }
    }
}
