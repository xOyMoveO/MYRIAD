package com.myriad.client;

import com.myriad.character.*;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.PlayerDataProvider;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.level.ServerPlayer;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.world.phys.Vec3;

/** Opt-in training-world footage, two rendered subframes per client tick. */
public final class LingyuanCapture {
    private LingyuanCapture(){}
    public record View(Vec3 eye,float yaw,float pitch){}
    public static View view;
    private static final Vec3 HOME=new Vec3(.5,65,10.5);
    private static final int[] LENGTH={63,32,51,35,53,78,55};
    private static final double[][] CAMERA={
        {4.5,2.45,-1.5, 0,1,1.8},{5,2.6,.5, 0,1,3.7},{3.4,2.3,3.6, 0,1,1.2},
        {5.6,2.9,-1.2, 0,1,4},{5.5,6.2,1.5, 0,0,7},{8.6,10,0, 0,1,7},{16,10,5, 0,8,4}
    };
    static void record(ClientGameTestContext client,TestSingleplayerContext world){
        var server=world.getServer();
        boolean ultimateOnly="1".equals(System.getenv("MYRIAD_LINGYUAN_ULTIMATE_ONLY"));
        var out=java.nio.file.Path.of("../build/lingyuan-film",ultimateOnly?"ultimate":"final");
        try{java.nio.file.Files.createDirectories(out);}catch(java.io.IOException e){throw new IllegalStateException(e);}
        var cues=new java.util.concurrent.CopyOnWriteArrayList<String>();
        var frame=new java.util.concurrent.atomic.AtomicInteger(-1);
        net.minecraft.client.sounds.SoundEventListener listener=(sound,event,distance)->{
            if(frame.get()>=0)cues.add(frame.get()+","+sound.getSound().getLocation()+","+sound.getVolume()+","+sound.getPitch()+","+sound.getIdentifier());
        };
        server.runOnServer(s->{
            ServerPlayer p=s.getPlayerList().getPlayers().getFirst();
            ModState.setEnabled(true,s);
            if(!TrainingGround.enter(p))throw new AssertionError("Training unavailable");
            CharacterActions.chooseCharacter(p,CharacterType.LINGYUAN);
            p.getInventory().setSelectedSlot(0);
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(),"time set 12400");
        });
        client.waitFor(mc->mc.player!=null&&"lingyuan".equals(ClientDataHolder.characterId()));
        double fovScale=client.computeOnClient(mc->mc.options.fovEffectScale().get());
        int[] saved=client.computeOnClient(mc->new int[]{mc.getWindow().getWidth(),mc.getWindow().getHeight(),
                Option.DAMAGE.value(),Option.EFFECTS.value()});
        client.runOnClient(mc->{
            mc.options.fovEffectScale().set(0.0);
            Option.DAMAGE.set(0);
            Option.EFFECTS.set(3);
            mc.setScreenAndShow(null);
            mc.getWindow().setWindowed(1280,720);
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            if(!mc.gui.hud.isHidden())mc.gui.hud.toggle();
        });
        client.waitTicks(25);
        client.runOnClient(mc->mc.getSoundManager().addListener(listener));
        var completed=new java.util.concurrent.atomic.AtomicInteger();
        int total=0;
        try{
            for(int scene=ultimateOnly?6:0;scene<LENGTH.length;scene++){
                int id=scene;
                frame.set(-1);
                var target=server.computeOnServer(s->{
                    var p=s.getPlayerList().getPlayers().getFirst();
                    AbilityRuntime.clear(p);
                    EmbeddedSwords.clear(p);
                    JiarenManager.clearOwned(p);
                    var data=PlayerDataProvider.get(p);
                    data.setLevel(10);
                    data.setMana(700);
                    for(int i=0;i<8;i++){
                        String key=FirstGroupSkills.node("lingyuan",i).getId();
                        boolean selected=i==(id==2?1:0)||i==2||i==3||i==(id==4?5:4)||i==(id==6?7:6);
                        data.setSkillLevel(key,selected?1:0);
                        data.setCooldown(key,0);
                    }
                    float pitch=id==4||id==5?(float)Math.toDegrees(Math.atan2(p.getEyeHeight(),7)):0;
                    p.connection.teleport(HOME.x,HOME.y,HOME.z,0,pitch);
                    if(id==2||id==6)for(int i=-1;i<=1;i++)
                        EmbeddedSwords.embed(p,HOME.add(i*2.5,0,5+Math.abs(i)),HOME);
                    PlayerDataProvider.syncToClient(p);
                    var dummy=JiarenManager.createPracticeTarget(p);
                    dummy.setPos(HOME.add(0,0,new double[]{2.2,4,2.2,8,7,7,9}[id]));
                    dummy.setCustomNameVisible(false);
                    return dummy;
                });
                client.waitTicks(10);
                client.runOnClient(mc->{
                    double[] v=CAMERA[id];
                    Vec3 eye=HOME.add(v[0],v[1],v[2]),look=HOME.add(v[3],v[4],v[5]).subtract(eye);
                    view=new View(eye,(float)Math.toDegrees(Math.atan2(-look.x,look.z)),
                            (float)-Math.toDegrees(Math.asin(look.y/look.length())));
                });
                client.waitTicks(10);
                for(int i=0;i<LENGTH[id];i++){
                    int tick=i;
                    frame.set(id*1000+i);
                    if(i==5||id==0&&(i==24||i==43)||id==2&&i==28||id==5&&i==59){
                        server.runOnServer(s->{
                            var p=s.getPlayerList().getPlayers().getFirst();
                            if(id==0||id==2&&tick==28){
                                // Match the server regression fixture's recovered melee swings.
                                try{
                                    var recovery=net.minecraft.world.entity.LivingEntity.class.getDeclaredField("attackStrengthTicker");
                                    recovery.setAccessible(true);
                                    recovery.setInt(p,200);
                                }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
                                target.damageCooldownTime=0;
                                p.attack(target);
                                p.swing(net.minecraft.world.InteractionHand.MAIN_HAND,p.getMainHandItem().getAttackAnimation(),true);
                            }else{
                                SkillSystem.cast(p,id==1?CharacterType.SLOT_Q:id==2?CharacterType.SLOT_W:
                                        id<=4?CharacterType.SLOT_E:CharacterType.SLOT_R);
                                if((id==4||id==5)&&tick==5)AbilityRuntime.confirm(p);
                            }
                            System.out.println("[LY-FILM] "+id+"/"+tick+" "+p.position()+" swords="+EmbeddedSwords.count(p)
                                    +" qi="+PlayerDataProvider.get(p).getSwordQi()+" channel="+AbilityRuntime.channeling(p));
                        });
                    }
                    client.waitTicks(1);
                    client.runOnClient(mc->{
                        for(int k=0;k<2;k++){
                            var stamp=new Sample(.25f+.5f*k);
                            var renderer=mc.gameRenderer;
                            renderer.update(stamp);
                            renderer.extract(stamp,true);
                            renderer.render();
                            com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder().submit();
                            var path=out.resolve("jade-%d-%03d.png".formatted(id,2*tick+k));
                            net.minecraft.client.Screenshot.takeScreenshot(renderer.mainRenderTarget(),image->{
                                try(image){
                                    image.writeToFile(path);
                                    completed.incrementAndGet();
                                }catch(java.io.IOException e){throw new IllegalStateException(e);}
                            });
                        }
                    });
                    total+=2;
                }
                client.runOnClient(mc->view=null);
            }
            int expected=total;
            client.waitFor(mc->completed.get()==expected);
            java.nio.file.Files.write(out.resolve("events.csv"),cues);
        }catch(java.io.IOException e){throw new IllegalStateException(e);}
        finally{
            client.runOnClient(mc->mc.getSoundManager().removeListener(listener));
            client.runOnClient(mc->{
                view=null;
                mc.options.fovEffectScale().set(fovScale);
                Option.DAMAGE.set(saved[2]);
                Option.EFFECTS.set(saved[3]);
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.getWindow().setWindowed(saved[0],saved[1]);
                if(mc.gui.hud.isHidden())mc.gui.hud.toggle();
            });
            server.runOnServer(s->{
                var p=s.getPlayerList().getPlayers().getFirst();
                AbilityRuntime.clear(p);
                EmbeddedSwords.clear(p);
                JiarenManager.clearOwned(p);
                TrainingGround.teleportToSpawn(p,(net.minecraft.server.level.ServerLevel)p.level());
            });
        }
    }

    private record Sample(float value) implements net.minecraft.client.DeltaTracker {
        public float getGameTimeDeltaTicks(){return .5f;}
        public float getGameTimeDeltaPartialTick(boolean frozen){return value;}
        public float getRealtimeDeltaTicks(){return .5f;}
    }
}
