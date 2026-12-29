package com.myriad.character.skills.jie;

import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.phys.Vec3;

final class SolitarySky extends JieRework.Art {
    private static final AbilityDamageFormula HOOK=AbilityDamageFormula.bonusPhysical(80,35,.2f);
    private static final Map<UUID,Duel> ROOMS = new HashMap<>();
    private static final Identifier SPEED=Identifier.fromNamespaceAndPath("myriad","jie_master");
    SolitarySky(Definition def) { super(def); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(HOOK); }

    static Duel layer(Entity p) { return p instanceof ServerPlayer ? ROOMS.get(p.getUUID()) : null; }
    static boolean inside(Entity p,Vec3 at) {
        var room=layer(p);
        return room==null || room.center.distanceToSqr(at)<=100;
    }

    static void spark(ServerPlayer p, Vec3 pos, SimpleParticleType type) {
        for(var who:p.level().players()) {
            if(JieState.together(p,who) && who.position().distanceToSqr(pos)<48*48
                    && (p == who || !com.myriad.game.lane.VisionSystem.tactical(p)
                        || com.myriad.game.lane.VisionSystem.canSeePosition(who,pos)))
                p.level().sendParticles(who,type,false,false,pos.x,pos.y,pos.z,1,0,0,0,0);
        }
    }

    @Override public boolean canRelease(Cast c) {
        return super.canRelease(c) && c.target(4,false) instanceof ServerPlayer t && legal(c,t);
    }
    private static boolean legal(Cast c,ServerPlayer target) {
        return target.isAlive() && c.enemy(target) && c.canAcquire(target) && !JieCombat.immune(target)
                && layer(c.player)==null && layer(target)==null && c.player.distanceToSqr(target)<=16;
    }

    @Override public void release(Cast c) {
        var p=c.player;
        var target=(ServerPlayer)c.target(4,false);
        var s=JieState.of(p);
        s.casting=true;
        JieAudio.pose(p,Move.DOME,14);
        JieAudio.play(p,"enter",.48f,.88f);
        c.actionWhile(9,t->{
            JieState.preview(c, p.position(), p.position().add(c.forward(1)), 4, 360);
            if (target==null || !c.canAcquire(target) || c.data.getBuff("g1_stun")>0 || t>=9 && !legal(c,target)) {
                s.casting=false;
                if (!TrainingMode.isNoMana(p)) c.data.setMana(Math.min((float)p.getAttributeValue(
                        com.myriad.registry.ModAttributes.MAX_MANA),c.data.getMana()+70));
                if (!TrainingMode.isNoCooldown(p)) c.data.setCooldown(getId(),200);
                PlayerDataProvider.syncToClient(p);
                return false;
            }
            if (t == 1) {
                for (var who : List.of(p, target))
                    com.myriad.character.ability.AbilityVisuals.emit(c, 2, who.position().add(0, .06, 0),
                            who.position().add(c.forward(1)), 1.35, 360, 9, false);
            }
            for(var who:List.of(p,target)) {
                double a=t*.7;
                spark(p,who.position().add(Math.sin(a),.25,Math.cos(a)),ParticleTypes.REVERSE_PORTAL);
            }
            if(t<9)return true;
            s.casting=false;
            c.offensiveAction();
            new Duel(c,target).open();
            return false;
        });
    }

    static final class Duel {
        final Cast c;
        final ServerPlayer owner, enemy;
        final long end;
        final Vec3 center;
        Vec3 a,b;
        boolean used,closed;
        long tick = -1;

        Duel(Cast c, ServerPlayer enemy) {
            this.c=c;
            owner=c.player;
            this.enemy=enemy;
            a=owner.position();
            b=enemy.position();
            center=a.lerp(b,.5);
            end=c.now()+60+c.rank*20L;
        }

        void open() {
            JieAudio.play(owner,"duel",.80f,1f);
            JieAudio.voice(owner,"alone");
            int ticks=(int)(end-c.now());
        JieAudio.pose(owner,Move.FIELD_SHIELD,ticks);
            for(var p:List.of(owner,enemy)) {
                JieState.changeLayer(p);
                com.myriad.game.lobby.RecallSystem.cancel(p);
                ROOMS.put(p.getUUID(),this);
                var d=PlayerDataProvider.get(p);
                d.setBuff("jie_duel",ticks);
                if(p==owner) d.setBuff("jie_master",ticks);
                PlayerDataProvider.syncToClient(p);
            }
            owner.getAttribute(Attributes.MOVEMENT_SPEED).addTransientModifier(new AttributeModifier(
                    SPEED,.05*(c.rank+1),AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            JieCombat.hit(c,enemy,HOOK.value(c));
            com.myriad.character.ability.AbilityVisuals.emit(c,7,center,center.add(c.forward(1)),10,360,ticks,false);
            if (!enemy.isAlive()) close();
        }

        void update(long now) {
            if (closed || now==tick) return;
            tick=now;
            if (now>=end || !AbilityRuntime.valid(owner) || !AbilityRuntime.valid(enemy)
                    || owner.level()!=enemy.level() || owner.hasDisconnected() || enemy.hasDisconnected()) {
                close();
                return;
            }
            a=keep(owner,a);
            b=keep(enemy,b);
            if (now%4==0) {
                for(int i=0;i<48;i++) {
                    double r=i*Math.PI/24;
                    var at=center.add(9.95*Math.cos(r),.15,9.95*Math.sin(r));
                    for (var viewer:List.of(owner,enemy)) owner.level().sendParticles(viewer,ParticleTypes.REVERSE_PORTAL,
                            false,false,at.x,at.y,at.z,2,0,.8,0,0);
                }
            }
            if (end-now==8) for(var p:List.of(owner,enemy))
                RiftWalk.emitLayerVfx(c, 2, p.position().add(0, .06, 0), p.position().add(c.forward(1)), 1.2, 360, 8);
            if (end-now<=8 && now%2==0) for(var p:List.of(owner,enemy))
                p.level().sendParticles(ParticleTypes.REVERSE_PORTAL,p.getX(),p.getY()+.18,p.getZ(),3,.45,.06,.45,0);
        }

        private Vec3 keep(ServerPlayer p,Vec3 last) {
            if (!inside(p,p.position())) {
                p.teleportTo(last.x,last.y,last.z);
                p.setDeltaMovement(Vec3.ZERO);
                p.syncVelocity=true;
                return last;
            }
            return RiftWalk.legal(p,p.position()) ? p.position() : last;
        }

        void close() {
            if (closed) return;
            closed=true;
            var state=JieState.find(owner);
            boolean inner=state!=null && state.trip!=null && state.trip.inner;
            if(inner) { state.trip.close(); state.trip=null; }
            owner.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(SPEED);
            for (var p:List.of(owner,enemy)) {
                ROOMS.remove(p.getUUID(),this);
                JieState.changeLayer(p);
                var data=PlayerDataProvider.get(p);
                data.setBuff("jie_duel",0);
                data.setBuff("jie_master",0);
                data.setBuff("jie_used",0);
                if (!p.isRemoved()) PlayerDataProvider.syncToClient(p);
            }
            if (inner && owner.isAlive() && !owner.hasDisconnected()) RiftWalk.reward(owner,state);
            else if (owner.isAlive() && !owner.hasDisconnected()) JieAudio.play(owner,"emerge",.46f,.86f);
        }
    }
}
