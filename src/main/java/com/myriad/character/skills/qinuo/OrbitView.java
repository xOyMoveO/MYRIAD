package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.*;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.payload.QinuoViewPayload;
import com.myriad.registry.ModSounds;
import net.minecraft.sounds.SoundSource;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.*;

final class OrbitView {
    private OrbitView() {}
    private static final net.minecraft.resources.Identifier[] RIFLES=java.util.stream.Stream
            .of("orbit_rifle","orbit_pierce","orbit_suppress","orbit_rail")
            .map(name->net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad",name))
            .toArray(net.minecraft.resources.Identifier[]::new);

    // Vanilla equipment synchronization exposes only the selected model, not the HUD or targets.
    static void rifle(ServerPlayer owner,OrbitRules.Gun gun) {
        var item=owner.getInventory().getItem(0);
        if (!item.is(com.myriad.registry.ModItems.ORBIT.get())) return;
        var key=net.minecraft.core.component.DataComponents.ITEM_MODEL;
        var id=RIFLES[gun.ordinal()];
        if (!id.equals(item.get(key))) item.set(key,id);
    }
    static int status(QinuoState s,Drone gun) {
        int state=gun.phase.ordinal();
        if (!gun.broken()) {
            if (s.now()<gun.over) state=6;
            else if (s.now()<gun.cool) state=7;
            else if (gun.calibrated(s)) state=5;
        }
        return state*10+(int)Math.ceil(gun.hp);
    }
    static QinuoViewPayload snapshot(QinuoState s) {
        var b=s.base;
        var a=s.suit;
        var g=s.piloting()?s.guns[s.mode-1]:null;
        long now=s.now();
        long q=g!=null?g.qReady:a!=null?a.q:s.mode==4&&b!=null?b.q:0;
        long w=g!=null?g.wReady:a!=null?a.w:s.mode==4&&b!=null?b.w:0;
        Vec3 eye=g!=null?g.pos:s.mode==4&&b!=null?b.core:Vec3.ZERO;
        return new QinuoViewPayload(s.sequence,s.mode,eye,s.gun().ordinal(),s.mag.rounds(s.gun()),
                (int)s.energy,(int)s.capacity(),status(s,s.guns[0]),status(s,s.guns[1]),s.selected,s.charges,
                s.mag.loading()?1+(int)s.mag.progress():0,s.mag.loading()?s.mag.source().ordinal():0,
                (int)Math.max(0,(g!=null||a!=null?s.expires:b!=null?b.end:0)-now),a!=null?a.charges:0,
                b==null?0:(int)Math.ceil(b.hp),b==null?0:(int)Math.ceil(b.wall),TrainingGround.isTraining(s.p)?s.lesson+1:0,
                (int)Math.max(0,4+s.lastShot-now),(int)(100*s.spread),s.aggressor!=null && s.lastHit+25>now?(int)s.incoming+181:0,
                s.assembling?(int)Math.ceil(s.remaining()):0,(int)Math.max(0,q-now),(int)Math.max(0,w-now),s.alarm,s.switching==4);
    }
    static void sound(QinuoState s,String cue,float volume,float pitch) {
        s.level.playSound(null,s.p,ModSounds.qinuo(cue),SoundSource.PLAYERS,volume,pitch);
    }
    static void sound(QinuoState s,Vec3 at,String cue,float volume,float pitch) {
        s.level.playSound(null,at.x,at.y,at.z,ModSounds.qinuo(cue),SoundSource.PLAYERS,volume,pitch);
    }
    static void sound(QinuoState s,String cue) {
        float volume = switch(cue) {
            case "shot" -> .24f;
            case "chirp" -> .42f;
            case "reload" -> .46f;
            case "assemble","fort" -> .76f;
            case "salvo","finale" -> .82f;
            default -> .56f;
        };
        sound(s,cue,volume,1f);
        switch(cue) {
            case "perfect" -> voice(s,"zero");
            case "deploy" -> {
                if (s.guns[0].phase==Drone.Phase.FLIGHT) sound(s,"chirp");
                voice(s,"angle");
            }
            case "break" -> voice(s,"expensive");
            case "fort" -> voice(s,"air");
            case "assemble" -> { if (s.energy>=80) voice(s,"full"); }
        }
    }
    static void voice(QinuoState s,String cue) {
        if (s.voice>s.now() || s.p.connection==null) return;
        s.voice=s.now()+70;
        s.p.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.qinuo(cue)),
                SoundSource.VOICE,s.p.getX(),s.p.getEyeY(),s.p.getZ(),.64f,1,s.p.getRandom().nextLong()));
    }
    static void devices(QinuoState s) {
        rifle(s.p,s.gun());
        boolean refresh=s.now()%3==0;
        for (var gun:s.guns) {
            if (s.suit!=null) { gun.publishedPhase=null; continue; }
            boolean moving=gun.phase==Drone.Phase.FLIGHT || gun.phase==Drone.Phase.RETURN;
            if (!moving && !refresh && gun.publishedPhase==gun.phase) continue;
            gun.publishedPhase=gun.phase;
            var cast=s.context(3);
            if (gun.escort() || gun.broken()) {
                Vec3 heading=gun.broken()?new Vec3(0,-1,0):gun.aim==null?Vec3.ZERO:gun.aim.subtract(gun.pos).normalize();
                AbilityVisuals.following(cast,PILLAR,s.p,heading,gun.broken()?.28:.52,gun.id,7);
            } else {
                boolean controlled = s.mode == gun.id + 1;
                Vec3 dir = controlled ? s.aim() : gun.aim == null ? s.p.getLookAngle() : gun.aim.subtract(gun.pos).normalize();
                if (VisionSystem.tactical(s.p)) {
                    // A dormant emplacement must not disclose the hidden owner's current aim.
                    Vec3 heading = !controlled && gun.aim == null ? new Vec3(0, 0, 1) : dir;
                    AbilityVisuals.device(cast, gun.pos, gun.pos.add(heading), gun.placed() ? .72 : .52,
                            gun.id, moving ? 4 : 7, viewer -> gun.visibleAt(s, viewer));
                } else AbilityVisuals.emit(cast,PILLAR,gun.pos,gun.pos.add(dir),gun.placed()?.72:.52,gun.id,moving?4:7,false);
            }
        }
        if (!refresh) return;
        if (s.marked() && s.mark instanceof net.minecraft.server.level.ServerPlayer
                && com.myriad.game.lane.VisionSystem.canSee(s.p,s.mark)) {
            AbilityVisuals.emit(s.context(2),SEAL,s.mark.position().add(0,.03,0),s.mark.getEyePosition(),.65,360,4,true);
        }
        var c=s.context(3);
        if (s.assembling || s.suit!=null) {
            double lock=s.assembling?Math.clamp(1-s.remaining()/18,0,1):1;
            AbilityVisuals.emit(s.context(6),SHIELD,s.p.position(),s.p.getEyePosition(),.85,100*lock,4,false);
        }
        if (s.hold>=0) {
            var at=AbilityTargeting.ground(s.p,12,true);
            if (at!=null) {
                AbilityVisuals.reticle(c,at,1);
                var partner=s.guns[1-s.selected];
                if (partner.placed()) {
                    AbilityVisuals.emit(c,BEAM,partner.pos,at.add(0,1,0),.05,0,4,true);
                    AbilityVisuals.emit(c,BEAM,partner.pos,s.p.getEyePosition(),.05,0,4,true);
                }
                AbilityVisuals.emit(c,BEAM,s.p.getEyePosition(),at,.04,0,4,true);
            }
        }
        if (s.base!=null) {
            var b=s.base;
            var fort=s.context(7);
            if (VisionSystem.tactical(s.p)) {
                AbilityVisuals.device(fort, b.core, b.core.add(0,1,0), .85, 2, 4,
                        viewer -> com.myriad.character.skills.jie.JieState.together(viewer, s.p)
                                && (viewer == s.p || com.myriad.combat.SkillTargets.sameTeam(viewer,s.p)
                                || (s.now() < b.revealedUntil ? VisionSystem.canSeeRevealedPosition(viewer,b.core)
                                                            : VisionSystem.canSeePosition(viewer,b.core))));
            } else AbilityVisuals.emit(fort,PILLAR,b.core,b.core.add(0,1,0),.85,2,4,false);
            if (b.wall>0) AbilityVisuals.emit(fort,WALL,b.left,b.right,1,0,4,false);
            Vec3 a=b.a.add(0,-.98,0),d=b.b.add(0,-.98,0),origin=b.origin.add(0,-.98,0);
            AbilityVisuals.emit(fort,TRAIL,a,d,.05,0,4,false);
            AbilityVisuals.emit(fort,TRAIL,origin,a,.05,0,4,false);
            AbilityVisuals.emit(fort,TRAIL,origin,d,.05,0,4,false);
            for (Vec3 at:new Vec3[]{b.a,b.b,b.origin}) AbilityVisuals.emit(fort,BEAM,b.core,at,.04,0,4,false);
        }
    }
}
