package com.myriad.game.hero.ranged;

import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.GameTestTicks;
import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.skills.keheng.*;
import com.myriad.combat.*;
import com.myriad.player.*;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.function.BiConsumer;
import com.myriad.registry.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import java.util.*;

/** Production input, actual health/shields, local progress, real-time fields and lifecycle in a new world. */
public final class KehengChecks {
    private KehengChecks(){}
    static final class Fixture {ServerPlayer p,t;Vec3 origin;final List<ServerPlayer> players=new ArrayList<>();final Map<BlockPos,net.minecraft.world.level.block.state.BlockState> blocks=new HashMap<>();}
    public static void run(GameTestHelper h){
        boolean mod=ModState.isEnabled(),training=TrainingMode.isEnabled(),noMana=TrainingMode.isNoMana(),noCd=TrainingMode.isNoCooldown();
        ModState.setEnabled(true);TrainingMode.setEnabled(true);TrainingMode.setNoMana(false);TrainingMode.setNoCooldown(false);
        var fixtures=new ArrayList<Fixture>();boolean[] done={false};
        Runnable cleanup=()->{for(var f:fixtures){for(var p:f.players){AbilityRuntime.clear(p);ModShieldSystem.clearFor(p);h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());h.getLevel().removePlayerImmediately(p,Entity.RemovalReason.DISCARDED);}f.blocks.forEach((pos,state)->h.getLevel().setBlockAndUpdate(pos,state));}
            ModState.setEnabled(mod);TrainingMode.setEnabled(training);TrainingMode.setNoMana(noMana);TrainingMode.setNoCooldown(noCd);};
        try {
            identity(h);
            var phantoms = new ArrayList<AbilityVfxPayload>();
            var warnings = new ArrayList<AbilityVfxPayload>();
            for(int i=0;i<22;i++){
                int lane = i;
                var f=fixture(h,i,(viewer, effect) -> {
                    var own = fixtures.get(lane);
                    if (viewer != own.t || effect.owner() != own.p.getId()) return;
                    if (lane == 8 && KehengVfx.phantom(effect)) phantoms.add(effect);
                    if (lane == 20 && effect.variant() == 5 && effect.kind() == AbilityVfxGeometry.TRAIL && effect.angle() == 83)
                        warnings.add(effect);
                });
                fixtures.add(f);
                f.p.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(400);
                learn(f,0,5);learn(f,2,5);learn(f,3,5);
                learn(f,i<20&&i%2==0?4:5,7);learn(f,i<16?7:6,3);
                if(i<16){
                    f.t.setPos(f.origin.add(0,0,4));
                    f.t.setYRot(180);
                    act(f,0,i);
                }
                if (i >= 20) {
                    // Both extended ends, including the end where the clip starts inside the target.
                    f.t.setPos(f.origin.add(i == 20 ? 3.98 : -3.98, 0, 12.8));
                    point(f, 12.8);
                    SkillSystem.cast(f.p, 2);
                    AbilityRuntime.confirm(f.p);
                }
                if(i==16)SkillSystem.cast(f.p,0);
                if(i==17)BasicAttackSystem.tryAttack(f.p,-1);
                if(i==18){SkillSystem.cast(f.p,2);f.t.setPos(f.origin.add(0,0,10));}
                if(i==19){wall(f,h,0,1,1);wall(f,h,0,2,1);SkillSystem.cast(f.p,0);}
            }
            long start=h.getLevel().getGameTime();
            java.util.function.Consumer<net.minecraft.server.MinecraftServer> listener=new java.util.function.Consumer<>(){
                public void accept(net.minecraft.server.MinecraftServer e){if(done[0])return;int age=(int)(h.getLevel().getGameTime()-start);
                    try{

                        KehengTimeFields.tick(h.getLevel());
                        for(int i=0;i<fixtures.size();i++){
                            var f=fixtures.get(i);
                            PlayerDataProvider.get(f.p).tickCooldowns();
                            AbilityRuntime.tick(f.p);
                            KehengTimeFields.refreshActor(f.t);
                            if(i<16&&age>0)act(f,age,i);
                        }
                        if(age==2)hp(h,fixtures.get(16),10000,"Q requires three action ticks");
                        if(age==3){
                            hp(h,fixtures.get(16),9380,"No self amplification on first Q");
                            hp(h,fixtures.get(17),9740,"Single-target magic basic");
                            rate(h,fixtures.get(16).t,.2,"Rank five Q");
                        }
                        if (age == 9) {
                            h.assertTrue(warnings.size() == 3, "Three warnings at the extended cast distance");
                            for (var w : warnings) {
                                var center = fixtures.get(20).origin.add(0,.125,12.8);
                                h.assertTrue(w.from().lerp(w.to(), .5).distanceTo(center) < .01
                                        && Math.abs(w.from().distanceTo(w.to()) - 8) < .001, "Eight-block rifts keep the selected intersection");
                            }
                            for (int i = 20; i <= 21; i++) hp(h, fixtures.get(i), 9766, "Extended rift tip " + i);
                        }
                        if(age==15)hp(h,fixtures.get(16),9008,"Echo amplifies exactly once");
                        if(age==33)rate(h,fixtures.get(16).t,1,"Q echo cannot refresh slow");
                        if(age==47)for(int i=0;i<8;i++)hp(h,fixtures.get(i),10000,"No premature settlement "+i);
                        if(age==65){
                            for(int i=0;i<16;i++){
                                var f=fixtures.get(i);
                                float loss=10000-f.t.getHealth();
                                System.out.println("[KEHENG-COMBO] "+order(i)+" E"+(i%2==0?"A":"B")+" actual="+loss+
                                        " mana="+(700-PlayerDataProvider.get(f.p).getMana())+" W="+KehengState.charges(f.p));
                            }
                            var body = phantoms.stream().filter(p -> p.angle() < KehengVfx.ECHO_CUT).toList();
                            h.assertTrue(body.size() == 6, "One phantom per confirmed cut");
                            int[] impacts = {0,2,4,6,8,15};
                            for (int j = 0; j < 6; j++)
                                h.assertTrue(body.get(j).angle() == KehengVfx.CUT + j
                                        && body.get(j).started() == body.getFirst().started() + impacts[j], "Phantom beat " + j);
                            h.assertTrue(body.getFirst().from().distanceTo(fixtures.get(8).p.getEyePosition()) < .6
                                    && body.getLast().from().z < body.getLast().to().z, "Launch from caster and finish from enemy front");
                            hp(h,fixtures.get(0),7123,"R-Q-E-basic reaches the AP400 ceiling");
                            hp(h,fixtures.get(1),7308.4f,"R-Q-rifts-basic reaches the AP400 ceiling");
                            hp(h,fixtures.get(18),9892,"Distance breaks cuts and prevents copying");
                            hp(h,fixtures.get(19),10000,"Wall blocks cast and echo");
                            done[0]=true;GameTestTicks.removeListener(this);cleanup.run();h.runAfterDelay(1,h::succeed);}
                    }catch(Throwable failure){done[0]=true;GameTestTicks.removeListener(this);cleanup.run();throw new IllegalStateException(failure);}
                }
            };
            GameTestTicks.addListener(listener);
        }catch(Throwable failure){cleanup.run();throw new IllegalStateException(failure);}
    }

    private static String order(int index){
        return new String[]{"RQEA","RQAE","RAQE","RWQEA","QEA","QAE","AQE","WQEA"}[index/2];
    }
    private static void act(Fixture f,int age,int index){
        int at=0;
        for(char key:order(index).toCharArray()){
            if(age==at){
                var delta=f.t.position().subtract(f.p.position());
                f.p.setYRot((float)Math.toDegrees(Math.atan2(-delta.x,delta.z)));
                f.p.setXRot(0);
                if(key=='A')BasicAttackSystem.tryAttack(f.p,-1);
                else{
                    if(key=='E'&&index%2==1)f.p.setXRot((float)Math.toDegrees(Math.atan2(f.p.getEyeHeight(),delta.horizontalDistance())));
                    SkillSystem.cast(f.p,"QWER".indexOf(key));
                    if(key=='E'&&index%2==1)AbilityRuntime.confirm(f.p);
                }
            }
            at+=switch(key){case 'R'->9;case 'E'->index%2==0?16:1;default->4;};
        }
    }
    private static void rate(GameTestHelper h,ServerPlayer p,double rate,String why){h.assertTrue(Math.abs(ActionTime.multiplier(p.getUUID(),p.level().getGameTime())-rate)<.00001,why);}
    private static void hp(GameTestHelper h,Fixture f,float hp,String why){h.assertTrue(Math.abs(f.t.getHealth()-hp)<.12,why+"; actual="+f.t.getHealth()+" expected="+hp);}
    static void learn(Fixture f,int index,int rank){PlayerDataProvider.get(f.p).setSkillLevel(FirstGroupSkills.node("keheng",index).getId(),rank);}
    private static void point(Fixture f,double forward){f.p.setYRot(0);f.p.setXRot((float)Math.toDegrees(Math.atan2(f.p.getEyeHeight(),forward)));}
    static void wall(Fixture f,GameTestHelper h,int x,int y,int z){var pos=BlockPos.containing(f.origin).offset(x,y-1,z);f.blocks.putIfAbsent(pos,h.getLevel().getBlockState(pos));h.getLevel().setBlockAndUpdate(pos,Blocks.STONE.defaultBlockState());}
    static Fixture fixture(GameTestHelper h,int i){
        return fixture(h, i, (player, effect) -> {});
    }
    static Fixture fixture(GameTestHelper h,int i,BiConsumer<ServerPlayer,AbilityVfxPayload> effects){
        var f=new Fixture();var floor=h.absolutePos(new BlockPos(-36+i%5*18,80,-36+i/5*24));
        for(int x=-5;x<=5;x++)for(int z=-5;z<=14;z++)for(int y=0;y<=6;y++){
            var pos=floor.offset(x,y,z);f.blocks.put(pos,h.getLevel().getBlockState(pos));h.getLevel().setBlockAndUpdate(pos,(y==0?Blocks.STONE:Blocks.AIR).defaultBlockState());}
        f.origin=Vec3.atBottomCenterOf(floor.above());f.p=player(h,f.origin,"keheng",false,effects);f.t=player(h,f.origin.add(0,0,2),"shuo",true,effects);f.players.addAll(List.of(f.p,f.t));
        return f;
    }
    private static ServerPlayer player(GameTestHelper h,Vec3 pos,String role,boolean add,BiConsumer<ServerPlayer,AbilityVfxPayload> effects){
        var p=(ServerPlayer)h.makeMockServerPlayer(GameType.SURVIVAL);
        var connection=new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        p.connection=new net.minecraft.server.network.ServerGamePacketListenerImpl(h.getLevel().getServer(),connection,p,
                net.minecraft.server.network.CommonListenerCookie.createInitial(p.getGameProfile(),false)){
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {
                if (packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload effect) effects.accept(p, effect);
            }
        };
        p.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());p.setNoGravity(true);p.setPos(pos);p.setYRot(0);p.setXRot(0);
        var d=PlayerDataProvider.get(p);d.setCharacterId(role);d.setLevel(20);d.setMana(700);d.setModMaxHealth(10000);d.setModHealthInitialized(true);p.setHealth(10000);
        p.getAttribute(ModAttributes.MAX_MANA).setBaseValue(700);p.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(30);p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.setItemSlot(EquipmentSlot.MAINHAND,new net.minecraft.world.item.ItemStack(ModItems.initialWeaponItem(role)));
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(),p);
        p.getMainHandItem().set(net.minecraft.core.component.DataComponents.UNBREAKABLE,net.minecraft.util.Unit.INSTANCE);
        if(add)h.getLevel().addNewPlayer(p);return p;
    }
    private static void identity(GameTestHelper h){
        var skills=FirstGroupSkills.candidates("keheng");h.assertTrue(skills.size()==8&&skills.stream().map(Object::getClass).distinct().count()==8,"Eight concrete independent Keheng modules");
        h.assertTrue(FirstGroupGrowth.health("keheng",1)==550&&FirstGroupGrowth.health("keheng",20)==1975,"Exact HP growth");
        h.assertTrue(Arrays.stream(CharacterType.playableValues()).anyMatch(t->t==CharacterType.KEHENG),"Production draft includes the integrated Keheng role");
        for(var skill:skills){var ranks=new HashMap<String,Integer>();int other=FirstGroupSkills.opposite(skill.index());
            if(other>=0){ranks.put(skills.get(other).getId(),1);h.assertTrue(FirstGroupSkills.learnError("keheng",ranks,20,20,skill.getId())!=null,"Exclusive branch rejects contradictory spend");}}
        var saved=new PlayerData();saved.setCharacterId("keheng");saved.setSkillLevel("keheng_chizhen",3);saved.setFirstGroupAttribute("wisdom",10);
        var tag=PlayerData.CODEC.encodeStart(net.minecraft.nbt.NbtOps.INSTANCE,saved).getOrThrow();var copy=PlayerData.CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE,tag).getOrThrow();
        h.assertTrue(copy.getCharacterId().equals("keheng")&&copy.skillLevel("keheng_chizhen")==3&&copy.firstGroupAttribute("wisdom")==10,"Valid Keheng state roundtrips persistence codec");
    }
}
