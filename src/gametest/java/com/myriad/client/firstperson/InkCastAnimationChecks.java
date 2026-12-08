package com.myriad.client.firstperson;

import com.myriad.game.ModState;
import com.myriad.game.TrainingMode;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.character.skills.xuanchen.rework.InkCastAnimation;
import com.myriad.combat.MagicBullet;
import com.myriad.network.AbilityVfxPayload;
import com.myriad.player.PlayerDataProvider;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.skills.xuanchen.rework.InkCastAnimation.*;

public final class InkCastAnimationChecks {
    private record Actor(ServerPlayer player,List<AbilityVfxPayload> visuals) {
        List<AbilityVfxPayload> cues(int index,int signal){
            return visuals.stream().filter(p->InkCastAnimation.cue(p)&&p.variant()==index&&p.angle()==signal).toList();
        }
    }
    private InkCastAnimationChecks(){}

    public static void run(GameTestHelper h) {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        start(h);
        h.runAfterDelay(19, () -> start(h));
        h.runAfterDelay(38, h::succeed);
    }

    public static void start(GameTestHelper h){
        com.myriad.client.firstperson.InkHandChecks.verify(h);

        var regular=actor(h,112);
        var volley=actor(h,120);
        var interrupted=actor(h,127);
        AbilityRuntime.Cast winding;
        long started;
        try {
            var p=regular.player;
            var d=PlayerDataProvider.get(p);
            var flag=new net.minecraft.world.item.ItemStack(com.myriad.registry.ModItems.ZHENQI.get());
            flag.set(net.minecraft.core.component.DataComponents.UNBREAKABLE,net.minecraft.util.Unit.INSTANCE);
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,flag);
            MagicBullet.tryFire(p,flag);
            MagicBullet.tryFire(p,flag);
            h.assertTrue(regular.visuals.stream().filter(InkCastAnimation::firstPersonCue)
                            .filter(event->event.angle()==BASIC&&event.variant()==0&&event.personal()).count()==1,
                    "A real launch emits exactly one private hand cue, even when right-click repeats during cooldown");
            var gate=FirstGroupSkills.node("xuanchen",3);
            d.setSkillLevel(gate.getId(),1);
            d.setMana(700);
            AbilityRuntime.request(p,d,gate);
            h.assertTrue(regular.cues(3,AIM).size()==1&&d.getPlacementType()==103,"Real selection enters the portal aim pose");
            AbilityRuntime.cancel(p);
            h.assertTrue(regular.cues(3,STOP).size()==1&&d.getPlacementType()==0&&d.getMana()==700,
                    "Cancelling aim removes its pose without spending mana");
            for(int index:new int[]{2,3,5,6,7}){
                var skill=FirstGroupSkills.node("xuanchen",index);
                var c=AbilityRuntime.context(p,skill);
                c.point=p.position().add(0,0,6);
                skill.release(c);
            }
            var volleySkill=FirstGroupSkills.node("xuanchen",4);
            volleySkill.release(AbilityRuntime.context(volley.player,volleySkill));
            var heaven=FirstGroupSkills.node("xuanchen",6);
            heaven.release(AbilityRuntime.context(interrupted.player,heaven));
            winding = java.util.Objects.requireNonNull(AbilityRuntime.winding(p));
            started = winding.now();
        }catch(Throwable e){cleanup(regular,volley,interrupted);throw e;}

        var progress = new ArrayList<String>();
        boolean[] done={false};
        for(int tick=1;tick<=18;tick++){
            int elapsed=tick;
            h.runAfterDelay(tick,()->{
                if(done[0])return;
                try{
                    float before = winding.windupProgress();
                    AbilityRuntime.tick(regular.player);AbilityRuntime.tick(volley.player);AbilityRuntime.tick(interrupted.player);
                    progress.add(elapsed + "/" + winding.now() + "=" + before + "/" + winding.windupProgress()
                            + "@" + winding.phase());
                    if(elapsed==5)AbilityRuntime.cancel(interrupted.player);
                    if(elapsed==18){
                        for(int index:new int[]{2,3,5,6,7})
                            h.assertTrue(regular.cues(index,RELEASE).size()==1,"One cast release cue for variant "+index);
                        h.assertTrue(volley.cues(4,RELEASE).size()==3,"Three volley bolt release cues for variant 4");
                        var channel=regular.cues(6,WINDUP);
                        var release=regular.cues(6,RELEASE).getFirst();
                        var timings = " start=" + started + " release=" + release.started() + " stage=" + progress
                                + " cues=" + channel.stream().map(cue -> cue.started() + "/" + cue.radius()).toList();
                        System.out.println("[MYRIAD-INK-CHANNEL]" + timings);
                        h.assertTrue(winding.windupProgress() == 1 && release.started() - started == 16,
                                "Authoritative channel completes after 16 unchanged-rate ticks" + timings);
                        h.assertTrue(!channel.isEmpty() && channel.getFirst().started() == started
                                        && channel.getLast().radius() > channel.getFirst().radius(),
                                "The cast pose starts with the channel and publishes advancing progress" + timings);
                        h.assertTrue(regular.visuals.stream().anyMatch(p->p.variant()==6&&p.kind()==AbilityVfxGeometry.SEAL
                                        &&p.angle()==360&&p.started()==release.started()),
                                "The cast pose opens on the same tick as the authoritative field");
                        h.assertTrue(interrupted.cues(6,STOP).size()==1&&interrupted.cues(6,RELEASE).isEmpty(),"Interrupted channel never opens");
                        for(int index:new int[]{5,7}){
                            long placed=regular.cues(index,RELEASE).getFirst().started();
                            final int variant=index;
                            var activation=regular.visuals.stream().filter(InkCastAnimation::firstPersonCue)
                                    .filter(p->p.variant()==variant&&p.angle()==ACTIVATE).toList();
                            h.assertTrue(activation.size()==1&&activation.getFirst().started()-placed==(index==5?10:13),
                                    "Personal flash lands when the delayed world skill activates");
                        }
                        h.assertTrue(regular.visuals.stream().filter(InkCastAnimation::cue)
                                        .allMatch(p->p.personal()&&p.valid()&&AbilityVfxGeometry.build(p,.5f,false).isEmpty()),
                                "Hand pose events are personal and don't produce world particles");
                        h.assertTrue(regular.visuals.stream().filter(InkCastAnimation::firstPersonCue)
                                        .allMatch(p->p.valid()&&AbilityVfxGeometry.build(p,.5f,false).isEmpty()),
                                "Personal hand events don't produce a second world particle");
                        done[0]=true;cleanup(regular,volley,interrupted);
                        System.out.println("[MYRIAD-INK-CAST] PASS: six gestures, self/ally variants, real selection/reset and channel release/interrupt cues");
                    }
                }catch(Throwable e){done[0]=true;cleanup(regular,volley,interrupted);throw e;}
            });
        }
    }

    private static Actor actor(GameTestHelper h,int y){
        var p=(ServerPlayer)h.makeMockServerPlayer(GameType.SURVIVAL);
        var packets=new ArrayList<AbilityVfxPayload>();
        var connection=new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection=new ServerGamePacketListenerImpl(h.getLevel().getServer(),connection,p,
                CommonListenerCookie.createInitial(p.getGameProfile(),false)){
            @Override public void send(Packet<?> packet){
                if(packet instanceof ClientboundCustomPayloadPacket custom&&custom.payload() instanceof AbilityVfxPayload v
                        &&v.owner()==p.getId())packets.add(v);
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setNoGravity(true);
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(7,y,11))));
        p.setYRot(0);p.setXRot(0);
        PlayerDataProvider.get(p).setCharacterId("xuanchen");
        p.level().players().add(p);
        return new Actor(p,packets);
    }
    private static void cleanup(Actor... actors){
        for(var actor:actors){
            AbilityRuntime.clear(actor.player);
            MagicBullet.clearFor(actor.player.getUUID());
            actor.player.level().players().remove(actor.player);actor.player.discard();
        }
    }
}
