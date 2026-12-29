package com.myriad.character.skills.shuo;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;

/** Per-cast measured path only. No damage, movement, saved state or static owner cache. */
public final class ShuoSilentLineVisuals {
    private record Segment(Vec3 from,Vec3 to,int instance) {}
    private final AbilityRuntime.Cast cast;
    private final ArrayList<Segment> segments=new ArrayList<>();
    private Vec3 previous;
    private boolean holding,finished;
    private long lastRefresh=-1;
    private final boolean empowered;
    public ShuoSilentLineVisuals(AbilityRuntime.Cast cast,boolean empowered){
        this.cast=cast;this.empowered=empowered;previous=point();
    }
    private Vec3 point(){return cast.player.position().add(0,.9,0);}

    private void sample(){
        Vec3 next=point(),delta=next.subtract(previous);double distance=delta.length();
        if(distance<.01)return;
        // Never bridge a forced relocation or an unobserved long jump with an invented slash.
        if(distance>3){stop();return;}
        if(!segments.isEmpty()){
            var last=segments.getLast();var direction=last.to.subtract(last.from).normalize();
            if(last.to.distanceToSqr(previous)<1E-8&&direction.dot(delta.normalize())>.9999){
                segments.set(segments.size()-1,new Segment(last.from,next,last.instance));previous=next;return;
            }
        }
        if(segments.size()>=24){stop();return;}
        segments.add(new Segment(previous,next,cast.newVisualInstance()));previous=next;
    }
    public void start(){
        cast.whileActive(240,age->{
            if(finished)return false;
            if(lastRefresh==cast.now())return true;lastRefresh=cast.now();
            if(ShuoCombat.interrupted(cast.player)||!holding&&!AbilityRuntime.moving(cast.player)){
                stop();ShuoVisuals.cancel(cast.player,cast.skill.index());return false;
            }
            if(!holding)sample();
            if(finished)return false;
            for(var segment:segments)send(segment,ShuoSilentLineVfx.SEAM,3);
            if(empowered&&!segments.isEmpty())moon(ShuoSkillVfx.CROWN,3);
            if(age>=240){stop();ShuoVisuals.cancel(cast.player,cast.skill.index());return false;}
            return true;
        },this::stop);
    }
    public void hold(){
        if(finished)return;
        sample();
        if(finished||segments.isEmpty())return;
        holding=true;
        double length=0;
        for(var part:segments)length+=part.from.distanceTo(part.to);
        int count=empowered?5:3;
        for(int i=0;i<count;i++){
            double distance=length*(i+.5)/count;
            for(var part:segments){
                double span=part.from.distanceTo(part.to);
                if(distance>span){distance-=span;continue;}
                var at=part.from.lerp(part.to,distance/span);
                var dir=part.to.subtract(part.from).normalize();
                ShuoVisuals.send(cast.player,ShuoVisuals.recipe(cast.player.getId(),-1,6,ShuoSkillVfx.ECHO,
                        at,at.add(dir),i/(float)(count-1),9,cast.wallTime()));
                break;
            }
        }
    }
    public void stop(){finished=true;}
    /** Called at the existing delayed damage resolution, after its existing visual cancellation. */
    public void cut(){
        if(finished)return;
        finished=true;
        for(var segment:segments)send(segment,ShuoSilentLineVfx.CUT,10);
        if(empowered&&!segments.isEmpty())moon(ShuoSkillVfx.SPLIT,9);
    }
    private void moon(int signal,int life){
        var first=segments.getFirst();
        ShuoVisuals.send(cast.player,ShuoVisuals.recipe(cast.player.getId(),-1,6,signal,first.from,first.to,1,life,cast.wallTime()));
    }
    private void send(Segment segment,int signal,int life){
        ShuoVisuals.send(cast.player,new AbilityVfxPayload(cast.player.getId(),-1,10,6,
                com.myriad.character.ability.AbilityVfxGeometry.BEAM,segment.from,segment.to,.9f,signal,life,cast.wallTime(),false,segment.instance));
    }
}
