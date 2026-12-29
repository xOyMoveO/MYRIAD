package com.myriad.game.training;

import com.myriad.combat.DamageContext;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.arena.JiarenManager;
import com.myriad.network.Packets;
import com.myriad.network.payload.PracticeReport;
import com.myriad.player.PlayerDataProvider;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Server thread. Samples begin with the first measured event, not the time the page was opened. */
public final class PracticeStats {
    private record Source(String id,int type){}
    private record Hit(long tick,double amount){}
    private static final Map<UUID,PracticeStats> ALL=new HashMap<>();
    private static long serial;
    private final long session=++serial;
    private long first=-1,last=-1,lastControl=-1;
    private int hits,critical,controlled,chapter=-1,progress;
    private String condition="";
    private boolean mixed,complete;
    private Vec3 origin;
    private float yaw;
    private double health,shield,overflow,largest,peak,rolling,incoming,healing,mana;
    private final Deque<Hit> window=new ArrayDeque<>();
    private final Map<Source,Double> totals=new LinkedHashMap<>();
    static void clear(ServerPlayer p){ALL.remove(p.getUUID());}
    private static PracticeStats get(ServerPlayer p){return ALL.computeIfAbsent(p.getUUID(),ignored->new PracticeStats());}
    static String condition(ServerPlayer p){
        var data=PlayerDataProvider.get(p);
        var attrs=new StringBuilder();
        for(String key:List.of("strength","wisdom","speed","defense","cooldown","movement_speed"))
            attrs.append(data.firstGroupAttribute(key)).append('/').append(data.specialization(key)).append(' ');
        return data.getCharacterId()+" Lv."+data.getLevel()+" · "+new TreeMap<>(data.getSkillLevels())+" · "+attrs+
                " · "+(TrainingMode.isNoCooldown(p)?"C":"-")+(TrainingMode.isNoMana(p)?"M":"-")+(TrainingMode.isNoGoldCost(p)?"G":"-")
                +" · "+PracticeLab.of(p).configuration();
    }
    private void mark(ServerPlayer p){
        long now=p.level().getGameTime();
        String current=condition(p);
        if(first<0){first=now;condition=current;}
        last=now;mixed|=!condition.equals(current);
    }
    public void add(long now,String id,int type,double loss,double blocked,double excess,boolean crit){
        hits++;
        if(crit)critical++;
        health+=loss;shield+=blocked;overflow+=excess;
        largest=Math.max(largest,loss);
        while(!window.isEmpty()&&now-window.getFirst().tick>=20)rolling-=window.removeFirst().amount;
        window.addLast(new Hit(now,loss));rolling+=loss;peak=Math.max(peak,rolling);
        var key=new Source(id,type);
        if(totals.size()<64||totals.containsKey(key))totals.merge(key,loss,Double::sum);
    }
    public static void settled(DamageContext.Settlement result,int kind,float postDefense){
        if(result.target() instanceof ServerPlayer victim&&TrainingGround.isTraining(victim)){
            var stat=get(victim);stat.mark(victim);stat.incoming+=result.healthLoss();
        }
        if(!(result.source().getEntity() instanceof ServerPlayer p)||!TrainingGround.isTraining(p)
                ||result.target()==p||!TrainingGround.mayInteract(p,result.target()))return;
        var stat=get(p);stat.mark(p);
        stat.add(stat.last,result.abilitySource(),kind,result.healthLoss(),result.absorbed(),
                Math.max(0,postDefense-result.absorbed()-result.healthLoss()),result.critical());
        if(stat.chapter==0&&result.abilitySource().isBlank()&&stat.progress==2)stat.complete=true;
        if(stat.chapter==6&&result.target() instanceof ServerPlayer other&&PracticeLab.pair(p,other))stat.complete=true;
    }
    public static void heal(ServerPlayer p,float amount){
        if(!TrainingGround.isTraining(p)||amount<=0)return;
        var s=get(p);s.mark(p);s.healing+=amount;
    }
    public static void cast(ServerPlayer p,float cost){
        if(!TrainingGround.isTraining(p))return;
        var s=get(p);s.mark(p);s.mana+=Math.max(0,cost);
        if(s.chapter==1)s.complete=true;
    }
    public static void applied(ServerPlayer p,String id){
        if(!TrainingGround.isTraining(p))return;
        var s=get(p);
        var skill=com.myriad.character.FirstGroupSkills.byId(id);
        if(s.chapter==2 && skill!=null&&com.myriad.character.FirstGroupSkills.opposite(skill.index())>=0)s.complete=true;
        if(s.chapter==3 && skill==null)s.complete=true;
    }
    static void tick(ServerPlayer p){
        var s=get(p);
        if(s.chapter==0&&s.origin!=null){
            if(p.position().distanceToSqr(s.origin)>2)s.progress=Math.max(s.progress,1);
            if(s.progress==1&&Math.abs(p.getYRot()-s.yaw)>15)s.progress=2;
        }
        var c=ControlStatusSystem.controls(p);
        long now=p.level().getGameTime();
        if((c.stun()>0||c.root()>0||c.silence()>0)&&now!=s.lastControl){
            s.mark(p);s.lastControl=now;s.controlled++;
        }
    }
    public static void handle(ServerPlayer p,String query,long request){
        if(!TrainingGround.isTraining(p)||request<=0)return;
        if("reset".equals(query)){
            var old=get(p);clear(p);var clean=get(p);
            clean.chapter=old.chapter;clean.origin=old.origin;clean.yaw=old.yaw;
            clean.complete=old.complete;clean.progress=old.progress;
        }
        var s=get(p);
        if(query.matches("start[0-6]")){
            s.chapter=query.charAt(5)-'0';s.progress=0;s.complete=false;
            s.origin=p.position();s.yaw=p.getYRot();
        }else if(query.equals("leave")){s.chapter=-1;s.progress=0;s.complete=false;}
        else if(query.matches("step[0-6][0-2]")&&query.charAt(4)-'0'==s.chapter&&(s.chapter==4||s.chapter==5)){
            int choice=query.charAt(5)-'0';
            int required=(s.chapter==4?new int[]{0,1,2}:new int[]{2,0,1})[Math.min(2,s.progress)];
            if(!s.complete)s.progress=choice==required?s.progress+1:0;
            s.complete=s.progress==3;
        }
        Packets.sendToPlayer(p,s.report(request));
    }
    public PracticeReport report(long request){
        var s=this;
        var rows=s.totals.entrySet().stream().map(e->new PracticeReport.Part(e.getKey().id,e.getKey().type,e.getValue())).toList();
        return new PracticeReport(request,s.session,(int)Math.clamp(s.last-s.first,0,Integer.MAX_VALUE),
                s.hits,s.critical,s.controlled,s.health,s.shield,s.overflow,s.largest,s.peak,s.incoming,s.healing,s.mana,
                s.condition,s.mixed,rows,s.chapter,s.progress,s.complete);
    }
}
