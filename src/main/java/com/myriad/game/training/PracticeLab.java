package com.myriad.game.training;

import com.mojang.authlib.GameProfile;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.arena.JiarenManager;
import com.myriad.player.PlayerDataProvider;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** One lab per admitted visitor. No queue seat, real player registration or match controller. */
public final class PracticeLab {
    private static final Map<UUID,PracticeLab> LABS=new HashMap<>();
    private static final Map<UUID,UUID> PARTNERS=new HashMap<>();
    private final List<Target> targets=new ArrayList<>();
    private record Target(UUID id,Vec3 origin,int pattern,boolean regen){}
    private final Set<UUID> viewers=new HashSet<>();
    private AiHeroPlayer partner;
    private int behavior,slot,cursor;
    private long lastSpawn=Long.MIN_VALUE;
    private Vec3 home;
    private final UUID owner;
    private String configuration="";
    String configuration(){
        return configuration+" "+targets.size()+" · "+(partner==null?"—":behavior+"/"+slot);
    }
    private PracticeLab(UUID id){owner=id;}
    static PracticeLab of(ServerPlayer player){return LABS.computeIfAbsent(player.getUUID(),PracticeLab::new);}
    public static boolean partner(ServerPlayer p){return p instanceof AiHeroPlayer && PARTNERS.containsKey(p.getUUID());}
    static boolean pair(ServerPlayer a,ServerPlayer b){
        return a.getUUID().equals(PARTNERS.get(b.getUUID())) || b.getUUID().equals(PARTNERS.get(a.getUUID()));
    }
    static void close(ServerPlayer p){
        PracticeStats.clear(p);
        var lab=LABS.remove(p.getUUID());
        if(lab!=null)lab.stop(p);
    }
    static void tickVisitor(ServerPlayer p){
        PracticeStats.tick(p);
        var lab=LABS.get(p.getUUID());
        if(lab!=null)lab.tick(p);
    }
    private static int arg(String[] s,int index,int low,int high){
        int n=Integer.parseInt(s[index]);
        if(n<low||n>high)throw new IllegalArgumentException();
        return n;
    }
    public static boolean action(ServerPlayer p,String raw){
        if(!TrainingGround.isTraining(p)||raw.length()>60||!p.isAlive())return false;
        var lab=of(p);
        String[] s=raw.split(",",-1);
        try{
            switch(s[0]){
                case "preset" -> {
                    if(s.length!=2)return false;
                    int preset=arg(s,1,0,6);
                    if(preset==2&&!FirstGroupSkills.active(PlayerDataProvider.get(p).getCharacterId()))return false;
                    TrainingActions.apply(p,"nocooldown",preset==1||preset==3);
                    TrainingActions.apply(p,"nomana",preset==1||preset==3||preset==4);
                    TrainingActions.apply(p,"nogold",preset==1||preset==4||preset==5);
                    if(preset==2)TrainingActions.apply(p,"level:20",true);
                    if(preset==6){lab.stop(p);JiarenManager.clearOwned(p);TrainingGround.setSparring(p,false);}
                    TrainingActions.apply(p,"restore",true);TrainingActions.apply(p,"refresh",true);
                }
                case "plan" -> {
                    var data=PlayerDataProvider.get(p);
                    if(s.length!=3||!s[1].equals(data.getCharacterId())||!FirstGroupSkills.active(s[1])
                            ||!s[2].matches("[01][2-7]{20}")||!data.automaticPassives())return false;
                    var ranks=new HashMap<String,Integer>();
                    for(int i=0;i<=20;i++){
                        String key=FirstGroupSkills.node(s[1],s[2].charAt(i)-'0').getId();
                        if(FirstGroupSkills.learnError(s[1],ranks,1,Math.max(1,i),key)!=null)return false;
                        ranks.merge(key,1,Integer::sum);
                    }
                    TrainingActions.apply(p,"reset_skills",true);
                    for(int i=0;i<=Math.min(20,data.getLevel());i++)
                        CharacterActions.upgradeSkill(p,FirstGroupSkills.node(s[1],s[2].charAt(i)-'0').getId());
                }
                case "bot" -> {
                    if(s.length!=3)return false;
                    int mode=arg(s,1,0,6),slot=arg(s,2,0,3);
                    if(lab.partner==null&&!lab.spawnPartner(p))return false;
                    lab.behavior=mode;lab.slot=slot;
                }
                case "stop" -> lab.stop(p);
                case "dummy" -> {
                    if(s.length!=10)return false;
                    return lab.spawn(p,arg(s,1,100,100000),arg(s,2,0,1000),arg(s,3,0,1000),arg(s,4,0,1)==1,
                            arg(s,5,1,10),arg(s,6,1,4),arg(s,7,0,2),arg(s,8,0,2),arg(s,9,0,3));
                }
                default -> {return false;}
            }
        }catch(IllegalArgumentException|IndexOutOfBoundsException e){return false;}
        return true;
    }
    private static boolean safe(ServerLevel level,Vec3 pos){
        BlockPos b=BlockPos.containing(pos);
        return level.isLoaded(b)&&level.getWorldBorder().isWithinBounds(b)
                && level.getBlockState(b.below()).isSolid() && level.getBlockState(b).isAir()
                && level.getBlockState(b.above()).isAir() && level.noCollision(new net.minecraft.world.phys.AABB(
                pos.x-.31,pos.y,pos.z-.31,pos.x+.31,pos.y+1.96,pos.z+.31));
    }
    private static Vec3 forward(ServerPlayer p){
        return Vec3.directionFromRotation(0,p.getYRot()).normalize();
    }
    private boolean spawn(ServerPlayer p,int hp,int armor,int mr,boolean friend,int count,int gap,int formation,int movement,int flags){
        ServerLevel level=p.level();
        if(lastSpawn>level.getGameTime()-5||JiarenManager.remaining(p)<count)return false;
        var f=forward(p);
        var side=new Vec3(-f.z,0,f.x);
        var spots=new ArrayList<Vec3>();
        for(int i=0;i<count;i++){
            double dx=formation==1?0:(i-(count-1)*.5)*gap;
            double dz=formation==1?i*gap:formation==2?Math.abs(dx)*.6:0;
            var pos=p.position().add(f.scale(3+dz)).add(side.scale(dx));
            if(!safe(level,pos)||pos.distanceToSqr(p.position())>32*32)return false;
            spots.add(pos);
        }
        var created=new ArrayList<LivingEntity>();
        for(var pos:spots){
            var target=JiarenManager.practice(p,pos,hp,armor,mr,friend,(flags&1)!=0);
            if(target==null){
                created.forEach(d->JiarenManager.discardPracticeTarget(p,d));return false;
            }
            created.add(target);
        }
        configuration=hp+"/"+armor+"/"+mr+" "+(friend?"A":"E")+" "+gap+" "+formation+"/"+movement+"/"+flags;
        for(var t:created)targets.add(new Target(t.getUUID(),t.position(),movement,(flags&2)!=0));
        lastSpawn=level.getGameTime();
        return true;
    }
    private boolean spawnPartner(ServerPlayer p){
        ServerLevel level=p.level();
        home=p.position().add(forward(p).scale(4));
        if(!safe(level,home)||lastSpawn>level.getGameTime()-10)return false;
        var uuid=UUID.randomUUID();
        var bot=new AiHeroPlayer(level.getServer(),level,new GameProfile(uuid,"Practice"+uuid.toString().substring(0,6)),
                UUID.randomUUID(),0,Component.translatable("myriad.lab.partner").getString());
        partner=bot;
        PARTNERS.put(uuid,owner);
        try{
            bot.setPos(home.x,home.y,home.z);
            var data=PlayerDataProvider.get(bot);
            data.setPracticeWallet(true);
            data.setFaction(PlayerDataProvider.get(p).getFaction()==Faction.GUARDIAN?Faction.DESTRUCTION:Faction.GUARDIAN);
            data.setCharacterId("tianxing");data.setLevel(12);
            CharacterActions.applyChosenCharacter(bot,data);
            for(int i:new int[]{0,2,3,4,6})data.setSkillLevel(FirstGroupSkills.node("tianxing",i).getId(),i==0?4:1);
            for(var viewer:level.players())if(!(viewer instanceof AiHeroPlayer)&&TrainingGround.isTraining(viewer)){
                viewer.connection.send(AiMatchRuntime.createUnlistedPlayerInfoPacket(List.of(bot)));
                viewers.add(viewer.getUUID());
            }
            level.addNewPlayer(bot);
            bot.aiConnection().resetPosition();
            lastSpawn=level.getGameTime();
            return true;
        }catch(RuntimeException failure){
            stop(p);com.myriad.Myriad.LOGGER.warn("Practice partner could not join",failure);return false;
        }
    }
    private void stop(ServerPlayer p){
        if(partner==null)return;
        var bot=partner;partner=null;
        PARTNERS.remove(bot.getUUID());
        AbilityRuntime.clear(bot);
        if(!bot.isRemoved())bot.level().removePlayerImmediately(bot,Entity.RemovalReason.DISCARDED);
        bot.discardEphemeralResources();
        for(var viewer:p.level().getServer().getPlayerList().getPlayers())
            if(viewers.contains(viewer.getUUID()))viewer.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(bot.getUUID())));
        viewers.clear();
    }
    private void tick(ServerPlayer p){
        long now=p.level().getGameTime();
        targets.removeIf(t->{
            var raw=p.level().getEntity(t.id);
            if(!(raw instanceof LivingEntity dummy)||!JiarenManager.ownedBy(p,dummy)||!dummy.isAlive())return true;
            if(t.regen&&now%20==0)JiarenManager.regenerate(dummy);
            if(t.pattern!=0&&now%2==0){
                var pos=t.origin.add(2*Math.sin(now*.07),0,t.pattern==2?2*Math.cos(now*.07):0);
                if(safe(p.level(),pos))dummy.setPos(pos.x,pos.y,pos.z);
            }
            return false;
        });
        var bot=partner;
        if(bot==null)return;
        if(!bot.isAlive()||bot.isRemoved()||!p.isAlive()||p.level()!=bot.level()||
                p.position().distanceToSqr(home)>24*24||bot.position().distanceToSqr(home)>24*24){stop(p);return;}
        Vec3 delta=p.getEyePosition().subtract(bot.getEyePosition());
        float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
        float pitch=(float)-Math.toDegrees(Math.atan2(delta.y,delta.horizontalDistance()));
        bot.motion().submitAim(yaw,pitch,24,now);
        float strafe=now%48<24?1:-1;
        float forward=behavior>=3&&delta.length()>2.4?1:0;
        boolean dodge=behavior==2&&p.getLookAngle().dot(delta.normalize().scale(-1))>.8;
        bot.motion().submitMove(new AiMotionController.MoveInput(forward,behavior==1||dodge||behavior==5?strafe:0,false,false,false),now);
        bot.tickAuthoritative(now);
        if(!bot.hasLineOfSight(p))return;
        if(behavior==3||behavior==5)VanillaMeleeAttack.tryAuthoritativeMelee(bot);
        if(behavior>=4&&now%12==0){
            int index=behavior==6?slot:behavior==5&&delta.length()>4?0:Math.floorMod(cursor++,4);
            var skill=FirstGroupSkills.node("tianxing",new int[]{2,3,4,6}[index]);
            AbilityRuntime.request(bot,PlayerDataProvider.get(bot),skill);
        }
    }
}
