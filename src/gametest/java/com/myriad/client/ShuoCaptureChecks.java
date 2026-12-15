package com.myriad.client;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.shuo.*;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.network.payload.ShuoViewPayload;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.phys.Vec3;

/** Optional, isolated render evidence. Six actors are a staged readability check, never matchmaking. */
final class ShuoCaptureChecks {
    private record Actor(ServerPlayer player,io.netty.channel.embedded.EmbeddedChannel channel) {}

    static void record(ClientGameTestContext context,TestSingleplayerContext world) {
        var server=world.getServer();
        var actors=new ArrayList<Actor>();
        var original=server.computeOnServer(s->s.getPlayerList().getPlayers().getFirst().position());
        var cues=new java.util.concurrent.CopyOnWriteArrayList<String>();
        var settings=new net.minecraft.server.level.ParticleStatus[1];
        var frame=new java.util.concurrent.atomic.AtomicInteger(-1);
        SoundEventListener listener=(sound,event,distance)->{
            if(sound.getIdentifier().toString().startsWith("myriad:shuo_") && frame.get()>=0)
                cues.add(frame.get()+","+sound.getSound().getLocation().getPath()+","+sound.getVolume()+","+sound.getPitch());
        };
        context.runOnClient(mc->mc.getSoundManager().addListener(listener));
        try {
            for(int scene=0;scene<5;scene++){
                final int shot=scene;
                frame.set(-1);
                server.runOnServer(s->{
                    var p=s.getPlayerList().getPlayers().getFirst();
                    AbilityRuntime.clear(p);
                    var d=PlayerDataProvider.get(p);
                    d.setMana(700);
                    d.setCooldown("shuo_wusheng",0);
                    d.setCooldown("shuo_qiaofan",0);
                    d.setSkillLevel("shuo_qiaofan",1);
                    d.setSkillLevel("shuo_wusheng",shot==4?0:1);
                    d.setSkillLevel("shuo_canyue",shot==4?1:0);
                    d.setCooldown("shuo_canyue",0);
                    p.connection.teleport(original.x,original.y,original.z,0,0);
                    s.getCommands().performPrefixedCommand(s.createCommandSourceStack(),shot%2==0?"time set noon":"time set midnight");
                    if(shot==1)p.connection.teleport(original.x,original.y,original.z+10,180,0);
                    if(shot==2)for(int i=0;i<6;i++)actors.add(spawn(p,i));
                    if(shot==4)p.connection.teleport(original.x,original.y,original.z,180,0);
                    if(shot==3)p.connection.teleport(original.x,original.y,original.z+12,180,0);
                    PlayerDataProvider.syncToClient(p);
                });
                context.runOnClient(mc->{
                    if(shot==0)settings[0]=mc.options.particles().get();
                    mc.options.particles().set(shot==3||shot==4?net.minecraft.server.level.ParticleStatus.MINIMAL:settings[0]);
                    mc.options.setCameraType(shot==1?CameraType.THIRD_PERSON_FRONT:CameraType.FIRST_PERSON);
                });
                context.waitTicks(16);
                for(int i=0;i<60;i++){
                    final int tick=i;
                    frame.set(60*scene+i);
                    if(shot==0){
                        if(i==4)context.runOnClient(mc->Packets.sendToServer(new NetworkSetup.CastSkillPayload(1,0,0)));
                        if(i==17||i==28||i==39)server.runOnServer(s->ShuoCombat.basic(s.getPlayerList().getPlayers().getFirst()));
                        if(i==49)server.runOnServer(s->ShuoCombat.requestSheathe(s.getPlayerList().getPlayers().getFirst()));
                    }else if(shot==1){
                        if(i==5)server.runOnServer(s->ShuoCombat.addGauge(s.getPlayerList().getPlayers().getFirst(),100));
                        if(i==14)context.runOnClient(mc->Packets.sendToServer(new NetworkSetup.CastSkillPayload(3,0,0)));
                        if(i==21)context.runOnClient(mc->mc.player.setYRot(207));
                    }else if(shot==4){
                        if(i==4||i==17||i==30)context.runOnClient(mc->{
                            var edge=com.myriad.network.payload.CrescentInputPayload.Edge.PRESS;
                            Packets.sendToServer(new com.myriad.network.payload.CrescentInputPayload(tick,edge));
                            Packets.sendToServer(new com.myriad.network.payload.CrescentInputPayload(tick,
                                    com.myriad.network.payload.CrescentInputPayload.Edge.TAP));
                        });
                    }else if(i==3||i==17||i==28||i==42){
                        server.runOnServer(s->{
                            var viewer=s.getPlayerList().getPlayers().getFirst();
                            for(int k=0;k<actors.size();k++)pose(viewer,actors.get(k).player(),k,tick,shot);
                        });
                    }
                    context.waitTicks(1);
                    context.takeScreenshot("eclipse-frame-"+String.format(java.util.Locale.ROOT,"%03d",frame.get()));
                }
            }
            Files.write(Path.of("../build/reports/shuo-cues.csv"),cues);
        }catch(IOException e){throw new IllegalStateException(e);}
        finally{
            context.runOnClient(mc->{mc.getSoundManager().removeListener(listener);if(settings[0]!=null)mc.options.particles().set(settings[0]);mc.options.setCameraType(CameraType.FIRST_PERSON);});
            server.runOnServer(s->{
                var p=s.getPlayerList().getPlayers().getFirst();
                for(var actor:actors){
                    AbilityRuntime.clear(actor.player());
                    actor.player().level().removePlayerImmediately(actor.player(),Entity.RemovalReason.DISCARDED);
                    actor.channel().finishAndReleaseAll();
                }
                p.connection.send(new ClientboundPlayerInfoRemovePacket(actors.stream().map(a->a.player().getUUID()).toList()));
                p.connection.teleport(original.x,original.y,original.z,0,0);
                var data=PlayerDataProvider.get(p);
                data.setSkillLevel("shuo_canyue",0);
                data.setSkillLevel("shuo_wusheng",1);
                PlayerDataProvider.syncToClient(p);
                s.getCommands().performPrefixedCommand(s.createCommandSourceStack(),"time set noon");
            });
        }
    }

    private static Actor spawn(ServerPlayer viewer,int i) {
        var level=viewer.level();
        var p=new ServerPlayer(level.getServer(),level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),
                (i<3?"Dawn_":"Dusk_")+(i%3+1)),net.minecraft.server.level.ClientInformation.createDefault());
        var connection=new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        var channel=new io.netty.channel.embedded.EmbeddedChannel(connection);
        p.connection=new net.minecraft.server.network.ServerGamePacketListenerImpl(level.getServer(),connection,p,
                net.minecraft.server.network.CommonListenerCookie.createInitial(p.getGameProfile(),false)){
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet){}
        };
        p.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        p.setPos(viewer.position().add((i%3-1)*2.5+(i<3?-.48:.48),0,i<3?4:8));
        p.setYRot(i<3?0:180);p.setYHeadRot(p.getYRot());p.setNoGravity(true);
        PlayerDataProvider.get(p).setCharacterId("shuo");
        p.setItemSlot(EquipmentSlot.MAINHAND,ModItems.SHUO_SWORD.get().getDefaultInstance());
        viewer.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(p)));
        level.addNewPlayer(p);
        return new Actor(p,channel);
    }

    private static void pose(ServerPlayer viewer,ServerPlayer p,int index,int tick,int shot){
        Vec3 dir=new Vec3(0,0,index<3?1:-1);
        var at=p.position();
        if(tick==3){
            ShuoCombat.cue(p,ShuoViewPayload.CHARGE,14);
            var warning=ShuoVisuals.recipe(p.getId(),p.getId(),6,ShuoSkillVfx.CHARGING,at,at.add(dir.scale(6)),.85f,14,p.level().getGameTime());
            boolean ally=(index<3)==(shot==2);
            Packets.sendToPlayer(viewer,ally?new com.myriad.network.payload.AbilityVfxPayload(p.getId(),p.getId(),10,6,
                    warning.kind(),warning.from(),warning.to(),warning.radius(),ShuoSkillVfx.ALLY_CHARGE,14,warning.started(),false):warning);
            if(index==1)ShuoAudio.play(p,"silent");
        }else if(tick==42){
            ShuoCombat.cue(p,ShuoViewPayload.SHEATHE,8);
            ShuoWeaponState.sync(p,false);
            if(index==1)ShuoAudio.play(p,"friction");
        }else{
            ShuoCombat.draw(p,tick==17?ShuoViewPayload.MOON_FIRST:ShuoViewPayload.MOON_THIRD,7);
            var origin=at.add(0,.95,0);
            ShuoVisuals.send(p,ShuoVisuals.recipe(p.getId(),-1,7,tick==17?ShuoSkillVfx.LEFT:ShuoSkillVfx.DOWN,
                    origin,origin.add(dir.scale(3)),4,7,p.level().getGameTime()));

        }
    }
}
