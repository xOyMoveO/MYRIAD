package com.myriad.game.hero.vanguard;

import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.network.payload.LeapStepPayload;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.ModState;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.combat.CombatRegressionTests;
import com.google.gson.Gson;
import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.*;
import com.myriad.character.skills.rivet.*;
import com.myriad.combat.*;
import com.myriad.network.*;
import com.myriad.player.*;
import com.myriad.registry.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import java.util.*;

/** Actual selection, point spending, casts, damage, movement, shields and production packets. */
public final class RivetChecks {
    private static final int CASES=107;
    private static final Gson JSON = new Gson();
    private static final class Fixture {
        ServerLevel level;ServerPlayer p,ally,other;BlockPos anchorBlock;LivingEntity target,rear;Vec3 origin;
        float unprotectedPhysicalLoss;
        int index;double initialZ,maxZ;Vec3 stoppedCarrier,stoppedTarget;float before,shieldAbsorbed,npcAbsorbed,firstBasicLoss,plainBasicLoss;int maxRoot,previousRoot,continuousRoot,maxContinuousRoot,continuousControl,maxContinuousControl;boolean sawRoot,sawBonus;final List<Integer> roots=new ArrayList<>();
        final Map<BlockPos,BlockState> blocks=new LinkedHashMap<>();
        final List<CustomPacketPayload> packets=new ArrayList<>();
        final Map<UUID,List<CustomPacketPayload>> mailboxes=new HashMap<>();
    }
    private RivetChecks() {}
    public static void run(GameTestHelper h) {
        boolean enabled=ModState.isEnabled(),training=TrainingMode.isEnabled(),nc=TrainingMode.isNoCooldown(),nm=TrainingMode.isNoMana();
        var previous=GameManager.get();var fixtures=new ArrayList<Fixture>();boolean[] done={false};
        var fountains = CombatRegressionTests.laneFixtureLayout().fountains;
        var oldFountains=new EnumMap<Faction,BlockPos>(Faction.class);oldFountains.putAll(fountains);
        Runnable cleanup=()->{fixtures.forEach(RivetChecks::cleanup);fountains.clear();fountains.putAll(oldFountains);set(GameManager.class,null,"instance",previous);
            ModState.setEnabled(enabled);TrainingMode.setEnabled(training);TrainingMode.setNoCooldown(nc);TrainingMode.setNoMana(nm);};
        try {
            ModState.setEnabled(true);TrainingMode.setEnabled(false);TrainingMode.setNoCooldown(false);TrainingMode.setNoMana(false);
            RivetVfxChecks.verify(h);
            double[] expected = {2.5, 3.125, 3.75, 4.375};
            for (int tier=0; tier<=3; tier++) {
                near(h, ImpactHammer.pushDistance(0,tier,true),expected[tier],"Hold push tier "+tier);
                near(h, BreachCharge.windup(tier),new int[]{14,10,8,7}[tier],"Charge windup "+tier);
            }
            near(h, ImpactHammer.pushDistance(1,0,true),3.75,"Full hold push");
            h.assertTrue(RivetInertia.tier(1.999)==1 && RivetInertia.tier(2)==2
                    && RivetInertia.tier(4.999)==2 && RivetInertia.tier(5)==3,"Tier boundaries");
            for(int k=1;k<=100;k++)h.assertTrue(TowCable.path(k*.01)>TowCable.path((k-1)*.01),"Tow never reverses");
            near(h,TowCable.path(1),1,"Brake reaches destination");
            GameManager.create();var manager=GameManager.get();manager.setServer(h.getLevel().getServer());
            for(int col=0;col<8;col++)CombatChunks.prepare(h.getLevel(),h.absolutePos(new BlockPos(8+col*20,12,4)));
            CombatChunks.prepare(h.getLevel(),h.absolutePos(new BlockPos(1024,12,-30)));
            var prep=fixture(h,CASES+10);fixtures.add(prep);
            var noWall=fixture(h,CASES+11);fixtures.add(noWall);
            @SuppressWarnings("unchecked") var factions=(Map<UUID,Faction>)field(GameManager.class,manager,"factions");
            factions.put(prep.p.getUUID(),Faction.GUARDIAN);factions.put(noWall.p.getUUID(),Faction.DESTRUCTION);
            fountains.put(Faction.GUARDIAN,BlockPos.containing(prep.origin).below());
            fountains.put(Faction.DESTRUCTION,BlockPos.containing(noWall.origin).below());
            @SuppressWarnings("unchecked") var list=(List<ServerPlayer>)field(net.minecraft.server.players.PlayerList.class,h.getLevel().getServer().getPlayerList(),"players");list.add(prep.p);list.add(noWall.p);
            PlayerDataProvider.resetForHostSession(prep.p);PlayerDataProvider.resetForHostSession(noWall.p);
            PlayerDataProvider.get(prep.p).setFaction(Faction.GUARDIAN);PlayerDataProvider.get(noWall.p).setFaction(Faction.DESTRUCTION);
            set(GameManager.class,manager,"phase",GameManager.Phase.PICKING);set(GameManager.class,manager,"pickIndex",0);
            @SuppressWarnings("unchecked") var order=(List<UUID>)field(GameManager.class,manager,"pickOrder");order.add(noWall.p.getUUID());order.add(prep.p.getUUID());
            prep.p.setPos(prep.origin.add(-4,0,0));noWall.p.setPos(noWall.origin.add(-4,0,0));
            NetworkSetup.handleChooseCharacter(noWall.p,new NetworkSetup.ChooseCharacterPayload("shuo"));
            manager.onPlayerQuit(noWall.p);list.remove(noWall.p);h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(noWall.p.getUUID());h.getLevel().players().remove(noWall.p);
            NetworkSetup.handleChooseCharacter(prep.p,new NetworkSetup.ChooseCharacterPayload("rivet"));
            h.assertTrue(prep.p.position().distanceTo(prep.origin)<.01&&noWall.p.position().distanceTo(noWall.origin)>3,"The online final pick immediately arrives while an offline teammate is queued for its own fountain");
            h.assertTrue(prep.packets.stream().filter(NetworkSetup.PickStatePayload.class::isInstance).map(NetworkSetup.PickStatePayload.class::cast).anyMatch(p->p.state()==1),"Final pick immediately sends the actual close-screen packet");
            h.assertTrue(manager.getPhase()==GameManager.Phase.PICKING&&!manager.canPrepare(prep.p),"The unskippable camera keeps the shop closed even for Rivet");
            var pd=PlayerDataProvider.get(prep.p);h.assertTrue(pd.getSkillPoints()==1&&pd.skillLevel(node(3).getId())==0&&pd.getModMaxHealth()==700,"Free base W never consumes the opening point");
            PlayerDataProvider.upgradeSkill(prep.p,node(2).getId());
            h.assertTrue(pd.skillLevel(node(2).getId())==0&&pd.getSkillPoints()==1,"The opening camera blocks learning");
            wall(prep,4,3);SkillSystem.cast(prep.p,1);float prepMana=pd.getMana();
            h.assertTrue(TacticalAnchor.anchor(prep.p)==null&&prepMana==700,"Preparation blocks base W even with a real wall in range");
            SkillSystem.cast(prep.p,0);SkillSystem.cast(prep.p,2);SkillSystem.cast(prep.p,3);
            SkillSystem.cast(noWall.p,1);
            h.assertTrue(pd.getMana()==prepMana&&pd.getCooldown(node(2).getId())==0&&TacticalAnchor.anchor(noWall.p)==null,"All active skills stay locked without spending cooldowns or mana");
            trace("rivet.anchor_placement", "preparation_w0", "cast_result", 0,
                    "paidRank", pd.skillLevel(node(3).getId()), "manaSpent", 700 - prepMana,
                    "cooldownTicks", pd.getCooldown(node(3).getId()), "lifetimeTicks", TacticalAnchor.remaining(prep.p),
                    "skillPointsLeft", pd.getSkillPoints(), "anchorActive", TacticalAnchor.anchor(prep.p) != null,
                    "strikeReady", TacticalAnchor.anchorReady(prep.p));
            long deadline=(Long)field(GameManager.class,manager,"pickCountdownEndTick");
            h.assertTrue(deadline-h.getLevel().getGameTime()==200,"The existing preparation countdown is exactly ten seconds, once");
            for(int n=1;n<=205;n++){final int tick=n;h.runAfterDelay(n,()->{
                if(done[0])return;
                try {
                    if(tick%20==0){for(int col=0;col<8;col++)CombatChunks.hold(h.getLevel(),h.absolutePos(new BlockPos(8+col*20,12,4)));CombatChunks.hold(h.getLevel(),h.absolutePos(new BlockPos(1024,12,-30)));}
                    if (tick == 199) {
                        // Draft teleport uses these temporary fountains. Restore the loaded arena
                        // before lane routing can connect a remote test fountain to real arena towers.
                        fountains.clear();
                        fountains.putAll(oldFountains);
                    }
                    AbilityRuntime.tick(prep.p);manager.tick(h.getLevel().getServer(),h.getLevel().getGameTime());
                    if(tick==100){list.add(noWall.p);h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(noWall.p.getUUID(),noWall.p);h.getLevel().players().add(noWall.p);manager.onPlayerJoin(noWall.p);h.assertTrue(noWall.p.position().distanceTo(noWall.origin)<.01&&(Long)field(GameManager.class,manager,"pickCountdownEndTick")==deadline&&noWall.packets.stream().filter(NetworkSetup.PickStatePayload.class::isInstance).map(NetworkSetup.PickStatePayload.class::cast).anyMatch(packet->packet.state()==1),"A teammate reconnecting during preparation receives its missed fountain transfer and closed draft without restarting the timer");}
                    if (tick == 101) {
                        h.assertTrue(manager.canPrepare(prep.p) && manager.canPrepare(noWall.p),
                                "The same preparation window opens for both returning and connected heroes");
                        PlayerDataProvider.upgradeSkill(prep.p, node(2).getId());
                        SkillSystem.cast(prep.p, 1);
                        h.assertTrue(pd.skillLevel(node(2).getId()) == 1 && pd.getSkillPoints() == 0
                                        && TacticalAnchor.anchor(prep.p) == null && pd.getMana() == prepMana,
                                "Learning Q is allowed but W cannot be deployed before the starting signal");
                    }
                    if(tick==202){
                        h.assertTrue(manager.getPhase()==GameManager.Phase.PLAYING && TacticalAnchor.anchor(prep.p)==null,
                                "Rejected W is never queued across the opening transition");
                        pd.setCooldown(node(3).getId(),0);SkillSystem.cast(prep.p,1);
                        h.assertTrue(TacticalAnchor.anchor(prep.p)!=null&&pd.getMana()<=prepMana-30&&pd.getMana()>=prepMana-31,"Formal base W now pays its normal 30 mana");
                        list.remove(prep.p);list.remove(noWall.p);cleanup(prep);cleanup(noWall);fixtures.clear();
                        for(int i=0;i<CASES;i++){var f=fixture(h,i);fixtures.add(f);setup(h,f,manager);}

                    }
                }catch(Throwable failure){failure.printStackTrace();done[0]=true;cleanup.run();throw new IllegalStateException("Rivet test: "+failure,failure);}
            });}
            runScenes(h,fixtures,done,cleanup);
        }catch(Throwable failure){failure.printStackTrace();done[0]=true;cleanup.run();throw new IllegalStateException("Rivet test: "+failure,failure);}
    }
    private static void setup(GameTestHelper h,Fixture f,GameManager manager) {
        int i=f.index;var d=PlayerDataProvider.get(f.p);
        @SuppressWarnings("unchecked") var factions=(Map<UUID,Faction>)field(GameManager.class,manager,"factions");factions.put(f.p.getUUID(),Faction.GUARDIAN);d.setFaction(Faction.GUARDIAN);
        NetworkSetup.handleChooseCharacter(f.p,new NetworkSetup.ChooseCharacterPayload("rivet"));
        // Ordinary formal selection is exercised above; per-scene initialization uses the same authoritative provider.
        PlayerDataProvider.chooseCharacter(f.p,CharacterType.byId("rivet"));d.setLevel(20);d.refundAllSkillPointsForTraining();
        int passive=i<8?(i&1):i==18||i==38||i==39||i==47||i==52||i==53||i==65||i==68||i==70||i==91?1:0;
        int major=i<8?4+((i>>1)&1):Set.of(24,31,32,33,34,48,49,67,68,69,75,76,77,78,86,89,91,92,93,94,95,96,97,98,99,100,101,102).contains(i)?5:4;
        int ultimate=i<8?6+((i>>2)&1):Set.of(20,35,36,37,38,39,50,51,53,55,71,72,73,74,79,80,81,82,83,84,85,91,94,95,98,99,100,103,104,105,106).contains(i)?7:6;
        for(int nodeIndex:new int[]{passive,2,major,ultimate})PlayerDataProvider.upgradeSkill(f.p,node(nodeIndex).getId());
        h.assertTrue(d.skillLevel(node(passive).getId())==5&&d.skillLevel(node(major).getId())==1&&d.skillLevel(node(ultimate).getId())==1,"Normal point spending installs the selected branch combination "+i);
        int points=d.getSkillPoints();PlayerDataProvider.upgradeSkill(f.p,node(1-passive).getId());PlayerDataProvider.upgradeSkill(f.p,node(major==4?5:4).getId());PlayerDataProvider.upgradeSkill(f.p,node(ultimate==6?7:6).getId());
        h.assertTrue(points==d.getSkillPoints(),"All three opposite branches are rejected without spending points: "+i);
        CharacterType.applyInitialAttributes(f.p,CharacterType.byId("rivet"));FirstGroupGrowth.initialize(f.p,d);PlayerHealthSystem.fill(f.p);d.setMana(700);
        h.assertTrue(d.getModMaxHealth()==2790&&Math.abs(f.p.getAttributeValue(ModAttributes.MANA_REGEN)-10.65)<.00001,
                "Level twenty reaches 2790 health and 10.65 mana per second: "+i);
        // Fixed attack lets the wall, carry and critical-hit cases isolate their geometry and effects.
        f.p.getAttribute(ModAttributes.PHYSICAL_ATTACK).setBaseValue(65);
        f.p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);f.p.setOnGround(true);f.target.setPos(f.origin.add(0,0,2.35));
        if(!Set.of(8,9,10,14,26,27,31,32,33,34,35,37,48,49,50,51,55,87,88,91).contains(i))wall(f,4,3);
        if(i==11){clearWall(f,4);block(f,0,0,4,Blocks.STONE);block(f,0,1,4,Blocks.STONE);}
        if(i==12){clearWall(f,4);for(int y=0;y<3;y++){block(f,0,y,4,Blocks.STONE);block(f,1,y,3,Blocks.STONE);}}
        if(i==13){for(int z=0;z<7;z++)block(f,0,2,z,Blocks.STONE);}
        if(i==9||i==10)f.target.setPos(f.origin.add(0,0,2.1));
        if(i==9)block(f,0,0,3,Blocks.STONE_SLAB);
        if(i==10){block(f,0,0,3,Blocks.STONE_STAIRS);f.level.setBlockAndUpdate(BlockPos.containing(f.origin).offset(0,0,3),Blocks.STONE_STAIRS.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING,net.minecraft.core.Direction.SOUTH));}
        if(i==9||i==10)h.assertTrue(f.level.noCollision(f.target,f.target.getBoundingBox()),"Step fixture starts outside every collision shape: "+i);
        if(i==14){
            f.target.setPos(f.origin.add(1.25,0,1.8));
            f.rear=dummy(f,f.origin.add(-3.1,0,1.3));
        }
        if(i==15||i==36){f.rear=dummy(f,f.origin.add(i==36?1.1:0,0,i==36?4.8:2.9));if(i==36){clearWall(f,4);f.target.setPos(f.origin.add(0,0,2));}}
        if(i==17)ModShieldSystem.grant(f.target,"rivet_test_shield",1000,700);
        if(i==18)f.target.setPermanentlyInvulnerable(true);
        if (i == 19 || i == 20 || i == 70) {
            d.setFirstGroupAttribute("strength", 10);
            FirstGroupGrowth.apply(f.p, d);
            f.p.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(230);
        }
        if(i==19)rank(f,2,5);
        if(i==20)rank(f,7,3);
        if(i==21){rank(f,0,5);f.p.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(230);}
        if(i==22){rank(f,4,7);f.p.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(230);}
        if(i==23){rank(f,6,3);f.p.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(230);}
        if(i==24)rank(f,5,7);
        if(i==25)rank(f,3,5);
        if(i==70)rank(f,1,5);
        if(i>=56&&i<=61)rank(f,3,i-56);
        if(i==63){rank(f,0,5);f.p.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(230);}
        if(i==65){clearWall(f,4);wall(f,5,3);}
        if(Set.of(0,1,2,3,4,5,6,7,17,19,20,21,22,23,24,25,28,29,30,33,34,38,39,40,41,42,43,44,45,46,47,48,49,52,53,54,56,57,58,59,60,61,62,63,65,67,68,69,70).contains(i)){
            if(i==33||i==34||i==48||i==49||i==67||i==68){clearWall(f,4);wall(f,7,3);}
            SkillSystem.cast(f.p,1);h.assertTrue(TacticalAnchor.anchor(f.p)!=null,"Normal W attaches to the aimed side face: "+i);f.anchorBlock=TacticalAnchor.anchor(f.p).block();
        }
        if(i==64||i==66)clearWall(f,4);
        if(i>=64&&i<=66)ActionTime.apply(f.target.getUUID(),f.p.getUUID(),"rivet_push_slow",.25,f.level.getGameTime()+200);
        if(i==67)block(f,0,0,3,Blocks.STONE);
        if(i==68){clearWall(f,4);f.target.setPos(f.origin.add(1.8,0,5));for(int z=1;z<=6;z++)for(int y=0;y<3;y++)block(f,3,y,z,Blocks.STONE);}
        if(i==26){f.p.setXRot(-90);SkillSystem.cast(f.p,1);h.assertTrue(TacticalAnchor.anchor(f.p)==null&&d.getMana()==700,"W rejects top/bottom and missing side faces without payment");f.p.setXRot(0);}
        if(i==27){wall(f,11,3);SkillSystem.cast(f.p,1);h.assertTrue(TacticalAnchor.anchor(f.p)==null&&d.getMana()==700,"W rejects a side wall beyond ten blocks without payment");}
        if (i == 31 || i == 32) {
            if (i == 32) {
                wall(f, 7, 3);
                SkillSystem.cast(f.p, 1);
                wall(f, 3, 3);
            }
            rejectAnchorCast(h, f, 2, 5, i == 31 ? "no_anchor" : "blocked_path");
            if (i == 31) rejectAnchorCast(h, f, 3, 6, "no_anchor");
        }
        if(i>=40&&i<=46||i==62||i==63)f.target.setPos(f.origin.add(6,0,0));
        if(Set.of(22,23,44,45,46,54).contains(i)){f.ally=player(h,f,f.origin.add(1,0,0));var ad=PlayerDataProvider.get(f.ally);ad.setCharacterId("shuo");ad.setFaction(Faction.GUARDIAN);factions.put(f.ally.getUUID(),Faction.GUARDIAN);f.level.players().remove(f.ally);f.level.addNewPlayer(f.ally);}
        if (i == 54) {
            PlayerHealthSystem.fill(f.ally);
            f.other = player(h, f, f.origin.add(0, 0, -2));
            PlayerDataProvider.chooseCharacter(f.other, CharacterType.CHIXIAO);
            PlayerDataProvider.get(f.other).setFaction(Faction.DESTRUCTION);
            factions.put(f.other.getUUID(), Faction.DESTRUCTION);
            f.level.players().remove(f.other);
            f.level.addNewPlayer(f.other);
        }
        if(i==0){f.ally=player(h,f,f.origin.add(1,0,-1));f.other=player(h,f,f.origin.add(-1,0,-1));for(var observer:new ServerPlayer[]{f.ally,f.other}){PlayerDataProvider.get(observer).setCharacterId("shuo");var side=observer==f.ally?Faction.GUARDIAN:Faction.DESTRUCTION;PlayerDataProvider.get(observer).setFaction(side);factions.put(observer.getUUID(),side);}}
        if(i==44)f.ally.setPos(f.origin.add(3.8,0,0));
        if(i==45||i==39){
            f.other=player(h,f,i==45?f.origin.add(.5,0,0):f.origin);
            factions.put(f.other.getUUID(),Faction.GUARDIAN);
            PlayerDataProvider.chooseCharacter(f.other,CharacterType.byId("rivet"));
            var od=PlayerDataProvider.get(f.other);od.setFaction(Faction.GUARDIAN);od.setLevel(20);od.refundAllSkillPointsForTraining();
            var skill=node(i==45?4:2);
            int rank=i==45?2:1;
            for(int purchased=0;purchased<rank;purchased++)PlayerDataProvider.upgradeSkill(f.other,skill.getId());
            h.assertTrue(od.skillLevel(skill.getId())==rank,"Second formal Rivet learns the skill before two-owner scene "+i);
        }
        if(i==52||i==53){f.target.discard();var pos=BlockPos.containing(f.origin.add(0,0,2));MonsterManager.spawn(f.level,pos,MonsterType.OBSIDIAN_TORTOISE_WARDEN);f.target=f.level.getEntitiesOfClass(Mob.class,new AABB(pos).inflate(2),MonsterManager::isMonster).getFirst();((Mob)f.target).setNoAi(true);f.target.setNoGravity(true);f.target.setPos(f.origin.add(0,0,2));h.assertTrue(com.myriad.character.skills.keheng.KehengTimeFields.managedNpcRate(f.target,f.level.getGameTime())==1,"A real managed large boss remains immune to local slow");}
        if(i>=71){
            clearWall(f,4);
            if(i==71||Set.of(75,76,77,78,86).contains(i))f.target.setPos(f.origin.add(5,0,2));
            if(i==73)wall(f,14,3);
            if(Set.of(75,76,77,78,86).contains(i)){
                int wallZ=i==76?17:15;wall(f,wallZ,3);f.p.setPos(f.origin.add(0,0,wallZ-10));
                SkillSystem.cast(f.p,1);h.assertTrue(TacticalAnchor.anchor(f.p)!=null,"Long tow begins with a real W placed from 9.5 blocks: "+i);
                f.anchorBlock=TacticalAnchor.anchor(f.p).block();f.p.setPos(f.origin);
            }
            if(i==82){
                f.target.discard();f.other=player(h,f,f.origin.add(0,0,2.35));
                PlayerDataProvider.chooseCharacter(f.other,CharacterType.byId("rivet"));
                PlayerDataProvider.get(f.other).setFaction(Faction.DESTRUCTION);factions.put(f.other.getUUID(),Faction.DESTRUCTION);
                FirstGroupGrowth.initialize(f.other,PlayerDataProvider.get(f.other));PlayerHealthSystem.fill(f.other);
                f.level.players().remove(f.other);f.level.addNewPlayer(f.other);f.target=f.other;
            }
            if(i==84){f.p.setYRot(-45);f.target.setPos(f.origin.add(1.5,0,1.5));for(int x=-2;x<=12;x++)for(int y=0;y<3;y++)block(f,x,y,8,Blocks.STONE);}
            if(i==87||i==88){
                f.other=player(h,f,f.origin.add(0,0,4.5));
                PlayerDataProvider.chooseCharacter(f.other,CharacterType.CHIXIAO);
                PlayerDataProvider.get(f.other).setFaction(Faction.DESTRUCTION);factions.put(f.other.getUUID(),Faction.DESTRUCTION);
                f.target.setPos(f.origin.add(0,0,1.6));
            }
            if(i>=92 && i<=97){
                f.target.setPos(f.origin.add(5,0,2));
                wall(f,14,3);
                f.p.setPos(f.origin.add(0,0,7));
                SkillSystem.cast(f.p,1);
                f.p.setPos(f.origin);
            }
            if (i==101 || i==102) {
                f.target.setPos(f.origin.add(5,0,2));
                wall(f,10,5);
                f.p.setPos(f.origin.add(0,2,4));
                SkillSystem.cast(f.p,1);
                f.p.setPos(f.origin);
                h.assertTrue(TacticalAnchor.anchor(f.p)!=null,"Raised anchor exists");
            }
            if(i==101){
                f.other=player(h,f,f.origin.add(4,0,3));
                PlayerDataProvider.chooseCharacter(f.other,CharacterType.byId("hanze"));
                PlayerDataProvider.get(f.other).setFaction(Faction.DESTRUCTION);
                factions.put(f.other.getUUID(),Faction.DESTRUCTION);
            }
            if(i==103) f.target.setPos(f.origin.add(5,0,2));
            if(i==106) f.target.setPos(f.origin.add(1,0,10));
            if(i==89){
                wall(f,11,3);f.p.setPos(f.origin.add(0,0,4));SkillSystem.cast(f.p,1);f.p.setPos(f.origin);
                f.target.setPos(f.origin.add(0,0,8.2));
                f.rear=dummy(f,f.origin.add(2.1,0,10.8));
            }
            if(i==90){
                f.rear=dummy(f,f.origin.add(1,0,3.6));
                wall(f,7,3);SkillSystem.cast(f.p,1);
                f.p.setPos(f.origin.add(0,0,5.2));f.p.setYRot(180);
                f.target.setPos(f.origin.add(0,0,3.6));
            }
            if(i==91 || i>=98 && i<=100 || i==105){
                f.target.setPos(f.origin.add(0,0,0.8));
                f.p.setXRot(35);SkillSystem.cast(f.p,1);f.p.setXRot(0);
                h.assertTrue(RivetBarricades.active(f.p)!=null,"Scene 91 places Steel Nail Barricade");
                f.p.setPos(f.origin.add(0,0,-4));
                if(i==105) f.target.setPos(f.origin.add(5,0,2));
            }
        }
        f.initialZ=f.target.getZ();f.maxZ=f.initialZ;f.before=hp(f.target);
    }
    private static void runScenes(GameTestHelper h,List<Fixture> fixtures,boolean[] done,Runnable cleanup) {
        var combatFailures=new ArrayList<String>();
        for(int n=1;n<=500;n++){final int tick=n;h.runAfterDelay(n+209,()->{
            if(done[0])return;
            try {
                for(var f:fixtures){var p=f.p;var d=PlayerDataProvider.get(p);int i=f.index;p.setOnGround(true);if(tick%20==0&&i!=69)CombatChunks.hold(f.level,BlockPos.containing(f.origin));
                    // Keep mock player physics faithful to the actual server motion, without teleporting a dash.
                    if(AbilityRuntime.moving(p))p.move(MoverType.SELF,p.getDeltaMovement());
                    if(i==82 && RivetPush.autonomousMovementBlocked(f.target))
                        near(h,f.target.getZ()-p.getZ(),1.2,"Passenger stays at contact without client input");
                    if(tick==1){
                        if(i==69){p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(-120,13,-30))));f.level.getChunkSource().move(p);}
                        if(i==65)h.assertTrue(TacticalAnchor.anchor(p)!=null,"The late-impact test begins with a valid live anchor");
                        if(i>=8&&i<=19||i==29||i==38||i==39||i==47||i==52||i==70||i>=64&&i<=66)SkillSystem.cast(p,0);
                        if(Set.of(20,35,36,37,50,51,53,55).contains(i))SkillSystem.cast(p,3);
                        if(Set.of(22,24,33,34,44,45,46,48,49,54,68).contains(i))SkillSystem.cast(p,2);
                        if(i==23)SkillSystem.cast(p,3);
                        if(Set.of(71,72,73,74,79,80,81,82,83,84,85).contains(i))SkillSystem.cast(p,3);
                        if(i>=92 && i<=97 || Set.of(75,77,78,86,89).contains(i))SkillSystem.cast(p,2);
                        if(i==90){f.p.setPos(f.origin.add(0,0,5.2));f.p.setYRot(180);SkillSystem.cast(p,3);}
                        if(i==87||i==88){
                            p.setXRot(35);SkillSystem.cast(p,1);p.setXRot(0);
                            h.assertTrue(RivetBarricades.active(p)!=null&&TacticalAnchor.anchor(p)!=null&&TacticalAnchor.anchor(p).barricade(),
                                    "W on open ground raises Steel Nail Barricade with front anchor: "+i);
                        }
                        if(i==91 || i>=98 && i<=100){d.setCooldown(node(3).getId(),0);SkillSystem.cast(p,2);}
                        if(i==76){float mana=d.getMana();SkillSystem.cast(p,2);h.assertTrue(d.getMana()==mana&&d.getCooldown(node(5).getId())==0,"A real anchor beyond fifteen blocks fails without payment");}
                    }
                    if (tick==1 && i==105) SkillSystem.cast(p,3);
                    if (tick==42 && i==105) {
                        var wall=RivetBarricades.active(p);
                        h.assertTrue(wall!=null && wall.remainingHits()==3 && p.getZ()<wall.center.z
                                && p.getZ()>f.origin.z && !f.sawRoot && loss(f)==0,"Empty charge stops at own intact barricade");
                    }
                    if (tick==1 && (i==101 || i==102)) SkillSystem.cast(p,2);
                    if (tick==1 && (i==103 || i==104 || i==106)) SkillSystem.cast(p,3);
                    if (tick==3 && i==101) {
                        var ice = com.myriad.character.skills.hanze.IceBarriers.spawnWall(
                                AbilityRuntime.context(f.other,FirstGroupSkills.node("hanze",3)),f.origin.add(0,0,3),new Vec3(0,0,1));
                        h.assertTrue(ice!=null,"Enemy ice wall raised across the cable");
                    }
                    if (tick==15 && i==101) h.assertTrue(!RivetInertia.hasInertia(p) && p.getZ()-f.origin.z<3,"Ice wall cuts the pull");
                    if (tick==15 && i==102) h.assertTrue(p.getY()-f.origin.y>2 && RivetInertia.tier(p)==3,"High pull reaches a free chest-aligned endpoint");
                    if (tick==4 && i==100) {
                        h.assertTrue(TacticalAnchor.consumeStrike(p,TacticalAnchor.anchor(p).point()),"Prime recovery");
                        SkillSystem.cast(p,3);
                    }
                    if (tick==32 && i==100) {
                        var ledger=RivetPush.lastLedger(f.target.getUUID());
                        h.assertTrue(ledger!=null && ledger.strike()==TacticalAnchor.StrikeResult.NONE
                                && ledger.rootTicks()==24 && RivetBarricades.active(p)==null,"Overpressure ignores anchor recovery");
                        near(h,ledger.shockwaveDamage(),2*ImpactHammer.SHOCKWAVE.value(AbilityRuntime.context(p,node(2))),"Only the wave is doubled");
                    }
                    if (tick==21 && (i==103 || i==104 || i==106)) {
                        f.stoppedCarrier=p.position();
                        p.setYRot(-70);
                    }
                    if (tick==22 && (i==103 || i==104)) {
                        Vec3 step=p.position().subtract(f.stoppedCarrier);
                        near(h,step.horizontalDistance(),.75,"Charge advances 0.75 blocks per action tick");
                        near(h,Math.toDegrees(Math.atan2(step.x,step.z)),3,"First steering step is three degrees");
                    }
                    if (tick==32 && (i==103 || i==104 || i==106)) f.stoppedCarrier=p.position();
                    if (tick==33 && (i==103 || i==104 || i==106)) {
                        Vec3 step=p.position().subtract(f.stoppedCarrier);
                        double heading=Math.toDegrees(Math.atan2(step.x,step.z));
                        if(i==106) h.assertTrue(loss(f)>0 && heading>24 && heading<=36.1,
                                "Turning before contact leaves room to steer the passenger: "+heading);
                        else near(h,heading,i==103?30:18,"Charge respects its phase turn limit");
                    }
                    if (tick==44 && (i==103 || i==104)) {
                        double dx=p.getX()-f.origin.x;
                        h.assertTrue((i==103 ? dx>3.2 && dx<4.8 : dx>2.3 && dx<3.6),"Bounded steering after attachment "+i+" x="+dx);
                    }
                    if (tick==2 && i==92) {
                        p.setLastClientInput(new net.minecraft.world.entity.player.Input(false,false,true,false,false,false,false));
                        ActionTime.apply(p.getUUID(),p.getUUID(),"tow_half",.5,f.level.getGameTime()+50);
                    }
                    if (tick==3 && i==94) {
                        SkillSystem.cast(p,3);
                        h.assertTrue(RivetInertia.isTowing(p),"Recovery rejects premature R without cutting");
                    }
                    if (tick==4 && i==94) {
                        SkillSystem.cast(p,3);
                        h.assertTrue(!RivetInertia.hasInertia(p) && AbilityRuntime.preparingSkill(p).equals(node(7).getId()),
                                "R interrupts cable at first legal tick without leaving a second window");
                    }
                    if (tick==5 && i==95) d.setBuff("g1_root",8);
                    if (tick==9 && (i==93 || i==96)) {
                        f.stoppedCarrier=p.position();
                        SkillSystem.cast(p,2);
                        if (i==96) p.setLastClientInput(new net.minecraft.world.entity.player.Input(false,true,false,false,false,false,false));
                    }
                    if (tick==12 && i==92) h.assertTrue(RivetInertia.isTowing(p),"Slow preserves outstanding pull work");
                    if (tick==28 && i==92) {
                        near(h,p.getX()-f.origin.x,1.5,"Capped strafe");
                        h.assertTrue(RivetInertia.tier(p)==3 && !RivetInertia.isTowing(p),"Slowed arrival earns tier three");
                    }
                    if (tick==15 && i==93) {
                        double slide=p.position().distanceTo(f.stoppedCarrier);
                        h.assertTrue(slide>.1 && slide<=2.501,"Release glides on real speed, bounded at 2.5");
                    }
                    if (tick==15 && i==96) near(h,p.position().distanceTo(f.stoppedCarrier),0,"Reverse brakes glide");
                    if (tick==41 && (i==93 || i==96)) h.assertTrue(!RivetInertia.hasInertia(p),"No repeated release window");
                    if (tick==15 && Set.of(33,77,78,95,98).contains(i))
                        h.assertTrue(!RivetInertia.hasInertia(p),"Interrupted pull grants no window "+i);
                    if (tick==4 && i==98) RivetBarricades.remove(p,false);
                    if (tick==4 && i==99) SkillSystem.cast(p,3);
                    if (tick==10 && i==99) RivetBarricades.remove(p,false);
                    if (tick==45 && i==99) h.assertTrue(loss(f)>0 && !f.sawRoot && f.maxZ-f.initialZ>3
                            && RivetPush.lastLedger(f.target.getUUID())==null,"Dismantled barricade allows passage without invented collision");
                    if (tick==15 && i==97) {
                        p.setOnGround(false);
                        p.setXRot(60);
                        f.target.setPos(p.position().add(1.5,0,0));
                        SkillSystem.cast(p,0);
                    }
                    if (tick==17 && i==97) {
                        var speed=f.target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
                        h.assertTrue(loss(f)==0 && speed.getModifiers().stream().anyMatch(m->m.amount()==-.25),
                                "Landing slows a lateral bystander without extra damage");
                    }
                    if(tick==3&&i==77)wall(f,5,3);
                    if(tick==3&&i==78)f.level.setBlockAndUpdate(f.anchorBlock,Blocks.AIR.defaultBlockState());
                    if(tick==3&&i==86)SkillSystem.cast(p,2);
                    if(tick==3&&i==87){
                        var b=RivetBarricades.active(p);
                        h.assertTrue(b!=null&&RivetBarricades.blocksDash(f.other,b.center.add(0,0,1),b.center.add(0,0,-1)),
                                "Steel Nail Barricade blocks hostile ground dashes");
                        f.other.setPos(b.center.add(0,0,1.8));f.other.setYRot(180);
                        set(LivingEntity.class,f.other,"attackStrengthTicker",200);
                        h.assertTrue(RivetBarricades.tryMeleeHit(f.other),"First enemy melee hit registers on barricade");
                    }
                    if(tick==4&&i==87){
                        var b=RivetBarricades.active(p);
                        f.other.setPos(b.center.add(0,0,1.8));f.other.setYRot(180);
                        set(LivingEntity.class,f.other,"attackStrengthTicker",200);
                        h.assertTrue(RivetBarricades.tryMeleeHit(f.other),"Second enemy melee hit registers on barricade");
                        h.assertTrue(RivetBarricades.active(p)!=null&&RivetBarricades.active(p).remainingHits()==1,"Two enemy hits leave 1 durability");
                    }
                    if(tick==5&&i==87){
                        var b=RivetBarricades.active(p);
                        f.other.setPos(b.center.add(0,0,1.8));f.other.setYRot(180);
                        set(LivingEntity.class,f.other,"attackStrengthTicker",200);
                        RivetBarricades.tryMeleeHit(f.other);
                        h.assertTrue(RivetBarricades.active(p)==null&&TacticalAnchor.anchor(p)==null,"Third enemy hit shatters Steel Nail Barricade and its anchor");
                    }
                    if(tick==3&&i==88){
                        var b=RivetBarricades.active(p);
                        f.other.setPos(b.center.add(0,0,1.8));f.other.setYRot(180);
                        set(LivingEntity.class,f.other,"attackStrengthTicker",200);
                        RivetBarricades.tryMeleeHit(f.other);
                    }
                    if(tick==4&&i==88){
                        var b=RivetBarricades.active(p);
                        f.other.setPos(b.center.add(0,0,1.8));f.other.setYRot(180);
                        set(LivingEntity.class,f.other,"attackStrengthTicker",200);
                        RivetBarricades.tryMeleeHit(f.other);
                        h.assertTrue(RivetBarricades.active(p).remainingHits()==1,"Barricade drops to 1 durability before E-A");
                    }
                    if(tick==5&&i==88){
                        SkillSystem.cast(p,2);
                        h.assertTrue(RivetBarricades.active(p).remainingHits()==3&&d.getBuff(RivetInertia.BUFF_SHIELD_CRUSH)>0,
                                "E-A near barricade refreshes durability to 3/3 and grants Shield Crush");
                    }
                    if (tick == 8 && i == 88) ModShieldSystem.consume(p, 10000);
                    if(tick==9&&i==88){
                        SkillSystem.cast(p,0);
                    }
                    if(tick==10&&i==89){
                        h.assertTrue(RivetInertia.tier(p)==3,"Five actual blocks arm tier three");
                        p.setXRot(25);
                        h.assertTrue(AbilityRuntime.moving(p)&&RivetInertia.hasInertia(p),"Tow Cable grants Inertia Hammer during slide");
                        SkillSystem.cast(p,0);
                    }
                    if(tick==5&&i==90){
                        SkillSystem.cast(p,0);
                    }
                    if(tick==4&&i==91){
                        SkillSystem.cast(p,2);
                        h.assertTrue(RivetInertia.hasInertia(p),"Early Tow release enters 1.6s Inertia Hammer window");
                        SkillSystem.cast(p,3);
                    }
                    if(tick==25&&i==91){
                        h.assertTrue(RivetBarricades.active(p)==null&&f.maxRoot==24,
                                "Barricade shatters immediately on R-B impact with 24t root");
                    }
                    if(tick==30&&i==91){
                        p.setPos(f.target.position().add(0,0,-1.2));
                        d.setCooldown(node(5).getId(),100);d.setCooldown(node(3).getId(),100);
                        basic(p,f.target);
                    }
                    if(tick==22&&i==74)d.setBuff("g1_stun",8);
                    if(tick==22&&i==79)AbilityRuntime.clear(p);
                    if(tick==22&&i==80)RivetPush.cleanse(f.target);
                    if(tick==22&&i==81)KnockbackBuffer.beginIndependent(f.target);
                    if(tick==22&&i==83)ActionTime.apply(p.getUUID(),p.getUUID(),"rivet_carry_slow",.5,f.level.getGameTime()+100);
                    if(tick==22&&i==85){KnockbackBuffer.beginIndependent(p);p.setDeltaMovement(Vec3.ZERO);}
                    if(tick==26&&Set.of(74,79,80,81,85).contains(i)){f.stoppedCarrier=p.position();f.stoppedTarget=f.target.position();}
                    if(tick==5&&i==0){AbilityRuntime.tick(p);PlayerDataProvider.syncToClient(p);var hud=f.mailboxes.get(p.getUUID()).stream().filter(NetworkSetup.PlayerDataPayload.class::isInstance).map(NetworkSetup.PlayerDataPayload.class::cast).reduce((a,b)->b).orElseThrow();h.assertTrue(hud.characterId().equals("rivet")&&!hud.training()&&hud.skillLevels().getOrDefault(node(3).getId(),0)==0&&hud.cdW()==160&&hud.buffs().getOrDefault("g1_rivet_anchor_active",0)==1,"Actual owner HUD reports free unranked W cooldown and the live anchor");var wire=new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());try{NetworkSetup.PlayerDataPayload.STREAM_CODEC.encode(wire,hud);h.assertTrue(NetworkSetup.PlayerDataPayload.STREAM_CODEC.decode(wire).equals(hud),"Rivet owner state survives the production wire codec");}finally{wire.release();}for(var observer:new ServerPlayer[]{f.ally,f.other})h.assertTrue(f.mailboxes.get(observer.getUUID()).stream().filter(AbilityVfxPayload.class::isInstance).map(AbilityVfxPayload.class::cast).anyMatch(packet->packet.theme()==13&&packet.kind()==AbilityVfxGeometry.WALL),"A nearby ally and visible enemy both receive the actual anchor-state packet");}
                    if(tick==2&&i==67){float mana=d.getMana();SkillSystem.cast(p,2);h.assertTrue(d.getMana()==mana&&d.getCooldown(node(5).getId())==0,"Tow rejects a low body obstacle even when its eye ray is clear");}
                    if(tick==2&&i==28){for(int y=0;y<3;y++)block(f,0,y,4,Blocks.AIR);}
                    if(tick==2&&i==35)f.target.setPos(f.origin.add(3,0,2.35));
                    if(tick==2&&i==37)wall(f,1,3);
                    if(tick==3&&i==33)wall(f,2,3);
                    if(tick==3&&i==34)SkillSystem.cast(p,2);
                    if(tick==3&&i==48){p.setHealth(0);AbilityRuntime.tick(p);h.assertTrue(TacticalAnchor.anchor(p)==null&&p.getDeltaMovement().horizontalDistanceSqr()==0,"Death during a pull clears anchor, shield and owned velocity");}
                    if(tick==3&&i==49){p.setServerLevel(h.getLevel().getServer().getLevel(Level.NETHER));AbilityRuntime.cleanup();h.assertTrue(TacticalAnchor.anchor(p)==null,"Dimension switch during a pull clears the old anchor");}
                    if(tick==3&&i==50)d.setBuff("g1_stun",30);
                    if(tick==3&&i==51)SilenceSystem.apply(p,30);
                    if(tick==3&&i==55)ActionTime.apply(p.getUUID(),p.getUUID(),"rivet_charge_slow",.5,p.level().getGameTime()+100);
                    if (tick == 15 && i == 38) SkillSystem.cast(p, 2);
                    if (tick == 21 && i == 38) {
                        h.assertTrue(d.getBuff(RivetInertia.BUFF_SHIELD_CRUSH) > 0, "Near-anchor brace arms Breach");
                        SkillSystem.cast(p, 3);
                    }
                    if (tick == 65 && i == 38) {
                        near(h, RivetPush.lastLedger(f.target.getUUID()).shieldCrushDamage(), 38.5,
                                "Breach wall contact releases E snapshot");
                        near(h, RivetInertia.consumeShieldCrush(p), 0, "Breach consumes the shared charge");
                    }
                    if(tick==12&&i==39){f.other.setYRot(0);SkillSystem.cast(f.other,0);}
                    if(tick==15&&i==66)ActionTime.apply(f.target.getUUID(),p.getUUID(),"rivet_push_slow",1,f.level.getGameTime()+200);
                    if(tick==14&&i==29){int recovery=TacticalAnchor.recovery(p);h.assertTrue(recovery>0,"Q wall anchor impact starts owner recovery");d.setCooldown(node(3).getId(),0);SkillSystem.cast(p,1);h.assertTrue(TacticalAnchor.recovery(p)>=recovery-1,"Replacing an anchor cannot reset recovery");}
                    if(tick==18&&(i==47||i==52||i==70)){p.setPos(f.target.position().add(0,0,-1.2));p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(100);d.setCooldown(node(4).getId(),100);f.before=hp(f.target);p.getRandom().setSeed(28);basic(p,f.target);f.firstBasicLoss=f.before-hp(f.target);}
                    if(tick==19&&(i==47||i==52||i==70)){h.assertTrue(f.before-hp(f.target)>0&&d.getCooldown(node(4).getId())==60,"A real Q wall-followup basic hit consumes P2 and refunds exactly two seconds of E: "+i+" hpLoss="+(f.before-hp(f.target))+" cd="+d.getCooldown(node(4).getId())+" rhythm="+d.getBuff("g1_rivet_rhythm"));}
                    if(tick==100&&(i==47||i==70)){float health=hp(f.target);p.getRandom().setSeed(28);basic(p,f.target);f.plainBasicLoss=health-hp(f.target);near(h,f.firstBasicLoss-f.plainBasicLoss,i==47?68.4:105.9,"Matched real critical basics isolate the uncritical P2 baseline and rank-five bonus with ten purchases: "+i);}
                    if ((tick==110 || tick==120) && (i==47 || i==70)) {
                        float health=hp(f.target);
                        p.getRandom().setSeed(28);
                        basic(p,f.target);
                        near(h,health-hp(f.target),f.plainBasicLoss,"Second and third plain strokes have identical damage "+tick);
                        f.before=hp(f.target);
                    }
                    if (tick==125 && (i==47 || i==70))
                        near(h,hp(f.target),f.before,"Visual rebound cannot issue a second damage event");
                    if (tick == 20) {
                        if (i == 19) verifyRankedCast(h, f, tick, 2, 44, 140);
                        if (i == 20) verifyRankedCast(h, f, tick, 7, 135, 1000);
                        if (i == 22) {
                            verifyRankedCast(h, f, tick, 4, 52.5f, 260);
                            h.assertTrue(d.getCooldown(node(3).getId()) == 120, "E1 refunds forty W cooldown ticks near an anchor");
                        }
                        if (i == 23) verifyRankedCast(h, f, tick, 6, 126, 1100);
                        if (i == 24) verifyRankedCast(h, f, tick, 5, 35, 140);
                        if (i >= 56 && i <= 61) {
                            int paidRank = i - 56;
                            float manaCost = 30 - 1.5f * Math.max(0, paidRank - 1);
                            int cooldown = 160 - 8 * paidRank;
                            near(h, 700 - d.getMana(), manaCost, "Ranked W mana cost");
                            h.assertTrue(d.getCooldown(node(3).getId()) == cooldown, "Ranked W cooldown: " + paidRank);
                            trace("rivet.anchor_placement", "formal_w" + paidRank, "cast_result", tick,
                                    "paidRank", d.skillLevel(node(3).getId()), "manaSpent", 700 - d.getMana(),
                                    "cooldownTicks", d.getCooldown(node(3).getId()), "lifetimeTicks", TacticalAnchor.remaining(p),
                                    "anchorActive", TacticalAnchor.anchor(p) != null, "strikeReady", TacticalAnchor.anchorReady(p));
                        }
                        if (i == 25) h.assertTrue(d.getCooldown(node(3).getId()) == 120, "Five paid W points shorten base cooldown from eight to six seconds");
                    }
                    if(tick==20&&i==68){Vec3 aim=f.target.position().subtract(p.position());p.setYRot((float)Math.toDegrees(Math.atan2(-aim.x,aim.z)));SkillSystem.cast(p,0);}
                    if(tick==20&&i==39){AbilityRuntime.clear(p);int root=RivetPush.rootRemaining(f.target);h.assertTrue(root>0&&root<=7,"The second owner keeps its independently sourced, shared-DR half root after the first owner leaves; remaining="+root);}
                    if(tick==20&&i==55)h.assertTrue(loss(f)==0&&d.getMana()==700,"Local slow delays unfinished R2 windup without charging early");
                    if(tick==60&&i==55)near(h,loss(f),200,"Slowed windup eventually commits its ordinary physical charge");
                    if (tick == 42 && i == 31) {
                        h.assertTrue(ModShieldSystem.value(p) == 0, "Waiting on clear ground without an anchor cannot grant station armor");
                        trace("rivet.station_armor", "no_anchor", "case_result", tick, "shield", ModShieldSystem.value(p));
                    }
                    if(tick==42&&(i>=40&&i<=43||i==62)){near(h,ModShieldSystem.value(p),166.4,"P1 first grounded two seconds grant 166.4: "+i);f.shieldAbsorbed=ModShieldSystem.consume(p,45);}
                    if (tick == 42 && i == 40) trace("rivet.station_armor", "valid_anchor", "case_result", tick,
                            "shieldBeforeIncoming", f.shieldAbsorbed + ModShieldSystem.value(p),
                            "shieldAbsorbed", f.shieldAbsorbed, "shieldLeft", ModShieldSystem.value(p));
                    if(tick==44&&i==40)p.setPos(f.origin.add(6,0,0));
                    if(tick==63&&i==40)p.setPos(f.origin);
                    if(tick==84&&i==40)near(h,ModShieldSystem.value(p),121.4,"A short exit preserves remaining armor and never stacks a top-up");
                    if(tick==44&&(i==41||i==43||i==62||i==63))p.setPos(f.origin.add(6,0,0));
                    if(tick==85&&(i==41||i==43||i==62||i==63)){near(h,ModShieldSystem.value(p),0,"A full two-second exit clears only station armor");p.setPos(f.origin);}
                    if(tick==86&&i==62)ModShieldSystem.grant(p,StationArmor.source(p),75,600);
                    if(tick==126&&i==62)near(h,ModShieldSystem.value(p),75,"Returning preserves existing armor above the 40 percent floor");
                    if(tick==126&&i==63)near(h,ModShieldSystem.value(p),98.56,"Return fraction uses current rank-five S230 full armor dynamically");
                    if(tick==126&&i==41)near(h,ModShieldSystem.value(p),66.56,"Valid exit and grounded return refill to 40 percent, not additive");
                    if(tick==44&&(i==42||i==43))ModShieldSystem.consume(p,10000);
                    if(tick==126&&(i==42||i==43))near(h,ModShieldSystem.value(p),0,"Breaking armor enforces a ten-second lockout even after re-entry");
                    if (tick == 243 && i == 42) {
                        near(h, ModShieldSystem.value(p), 0, "Lock still active one tick before expiry");
                        StationArmor.onAnchorStrike(p);
                        near(h, ModShieldSystem.value(p), 83.2, "Strike bypasses lock without canceling recovery");
                    }
                    if (tick == 244 && i == 42) {
                        node(0).tickPassive(AbilityRuntime.context(p, node(0)));
                        near(h, ModShieldSystem.value(p), 166.4, "Full recovery on exact expiry tick");
                    }
                    if (tick == 100 && i == 41) h.assertTrue(!StationArmor.fortified(p), "Exit removes fortification");
                    if (tick == 180 && i == 41) {
                        h.assertTrue(StationArmor.fortified(p), "Same grounded site fortifies");
                        node(4).release(AbilityRuntime.context(p, node(4)));
                        near(h, EmergencyStrut.knockbackMultiplier(p), .35, "Self brace stacks multiplicatively");
                    }
                    if (i == 41 && tick == 181) {
                        ModShieldSystem.grant(p, "crush_cap", 2000, 20);
                        RivetInertia.grantShieldCrush(p);
                        float before = ModShieldSystem.value(p);
                        near(h, RivetInertia.consumeShieldCrush(p), 223.2, "Crush caps at eight percent of max health");
                        near(h, ModShieldSystem.value(p), before, "Crush never spends shields");
                        RivetInertia.grantShieldCrush(p);
                        SkillSystem.cast(p, 0);
                    }
                    if (i == 41 && tick == 300) h.assertTrue(d.getBuff(RivetInertia.BUFF_SHIELD_CRUSH) > 0,
                            "A miss preserves the snapshot until the last tick");
                    if (i == 41 && tick == 301) near(h, RivetInertia.consumeShieldCrush(p), 0, "Expires at 120 ticks");
                    if (i == 45 && tick == 13) near(h, EmergencyStrut.knockbackMultiplier(f.ally), .8,
                            "Two ally braces do not stack");
                    if (i == 54 && tick == 72) f.ally.setPos(f.origin.add(8,0,0));
                    if (i == 54 && tick == 74) f.ally.setPos(f.origin.add(1,0,0));
                    if (i == 54 && tick == 76) {
                        near(h, ModShieldSystem.value(f.ally), 0, "Re-entry cannot replenish exhausted Hold shield");
                        h.assertTrue(!StationArmor.fortified(p), "A fresh field must earn its own four seconds");
                    }
                    if (i == 54 && tick == 145) {
                        h.assertTrue(StationArmor.fortified(p), "Fixed core continues to support station defense");
                    }
                    if(tick==245&&i==42)near(h,ModShieldSystem.value(p),166.4,"Uninterrupted grounded defense restores a full shield after ten real seconds");
                    if(tick==285&&i==43)near(h,ModShieldSystem.value(p),166.4,"Break recovery survives an effective exit and takes priority over the return floor");
                    if(i<8){
                        if(tick==43&&((i&1)==0))near(h,ModShieldSystem.value(p),166.4,"Combination P1 actually shields its owner: "+i);
                        if(tick==45)SkillSystem.cast(p,2);
                        if(tick==64){p.setPos(f.origin);SkillSystem.cast(p,0);}
                        if(tick==82){h.assertTrue(loss(f)>=125,"Combination Q really hits and collides with the wall: "+i);if((i&1)==1){p.setPos(f.target.position().add(0,0,-1.2));d.setCooldown(node(4+((i>>1)&1)).getId(),100);basic(p,f.target);f.sawBonus=true;}}
                        if(tick==86){p.setPos(f.origin);f.target.setPos(f.origin.add(0,0,2.35));SkillSystem.cast(p,3);}
                        if(tick==130){h.assertTrue(f.sawRoot,"Every branch combination observes an actual wall root: "+i);if(((i>>2)&1)==0)h.assertTrue(ModShieldSystem.value(p)>=160,"Combination R1 actually grants its own shield: "+i);else h.assertTrue(loss(f)>=340,"Combination R2 deals direct and wall damage: "+i);}
                    }
                    if(tick==10&&i==22){near(h,ModShieldSystem.value(f.ally),375,"Rank-seven S230 emergency strut grants 375 actual ally shield");}
                    if (tick == 10 && i == 23) {
                        float shield = ModShieldSystem.sourceValue(p, "rivet_hold_protocol/" + p.getUUID());
                        near(h, shield, 405, "Rank-three S230 hold grants 405 own source shield");
                        trace("rivet.anchor_hold", "valid_anchor", "shield_granted", tick, "shield", shield,
                                "rank", d.skillLevel(node(6).getId()), "spellPower", p.getAttributeValue(ModAttributes.SPELL_POWER));
                    }
                    if(tick==10&&i==44){float value=ModShieldSystem.value(f.ally);near(h,value,110,"E1 grants its full shield to an ally 3.8 blocks away");ModShieldSystem.grant(f.ally,"unrelated_test_shield",20,600);AbilityRuntime.clear(p);near(h,ModShieldSystem.value(f.ally),20,"Owner cleanup removes only its own ally shield");}
                    if(tick==10&&i==45){ModShieldSystem.consume(f.ally,75);d.setCooldown(node(4).getId(),0);d.setMana(700);SkillSystem.cast(p,2);near(h,ModShieldSystem.value(f.ally),110,"Same support group uses the higher remaining shield rather than additive stacking");}
                    if(tick==12&&i==45)SkillSystem.cast(f.other,2);
                    if(tick==13&&i==45){near(h,ModShieldSystem.value(f.ally),137.5,"Two owners contribute only the stronger strut group");float beforeShield=ModShieldSystem.value(f.ally);f.ally.damageCooldownTime = 0;NpcCombat.hit(f.ally,f.target,100,DamageCalc.Kind.TRUE);f.npcAbsorbed=beforeShield-ModShieldSystem.value(f.ally);near(h,f.npcAbsorbed,100,"A shared strut family absorbs one actual NPC hit");}
                    if(tick==14&&i==45){AbilityRuntime.clear(f.other);near(h,ModShieldSystem.value(f.ally),10,"Leaving stronger owner removes only its source and cannot resurrect an unspent weaker reserve");}
                    if(tick==10&&i==46){float hp=f.ally.getHealth();float shield=ModShieldSystem.value(f.ally);f.ally.damageCooldownTime = 0;NpcCombat.hit(f.ally,f.target,50,DamageCalc.Kind.TRUE);f.shieldAbsorbed=shield-ModShieldSystem.value(f.ally);f.npcAbsorbed=f.shieldAbsorbed;near(h,f.shieldAbsorbed,50,"Support armor absorbs actual incoming damage budget");h.assertTrue(f.ally.getHealth()==hp,"Shield absorption preserves ally health");}
                    if(tick==50&&Set.of(28,48,49).contains(i))h.assertTrue(TacticalAnchor.anchor(p)==null,"Missing/unloaded or cleared anchor cannot remain active: "+i);
                    if(tick==50&&i==48){AbilityRuntime.clear(p);h.assertTrue(p.getDeltaMovement().lengthSqr()==0,"Lifecycle cleanup releases server motion");}

                    if (tick == 59 && i == 54) {
                        f.unprotectedPhysicalLoss = incoming(f, DamageCalc.Kind.PHYSICAL);
                        h.assertTrue(f.unprotectedPhysicalLoss > 0, "The matched unprotected hit removes actual health");
                        trace("rivet.anchor_hold", "locked_zone_after_anchor_loss", "incoming", tick,
                                "zoneActive", false, "damageKind", "physical", "healthLoss", f.unprotectedPhysicalLoss);
                    }
                    if (tick == 60 && i == 54) SkillSystem.cast(p, 3);
                    if (i == 46 && tick == 45) near(h, ModShieldSystem.value(f.ally), 60, "Strut remains active beyond two seconds");
                    if (i == 46 && tick == 53) near(h, ModShieldSystem.value(f.ally), 0, "Strut expires after 2.5 seconds");
                    if (i == 75 && tick == 39) h.assertTrue(RivetInertia.hasInertia(p), "Long tow allows a delayed follow-up");
                    if (i == 75 && tick == 48) h.assertTrue(!RivetInertia.hasInertia(p), "Long tow inertia expires after 1.6 seconds");
                    if (i == 46 && tick == 70) {
                        f.ally.setPos(f.origin.add(2.2,0.8,3.4));
                        d.setCooldown(node(4).getId(), 0);
                        d.setMana(700);
                        SkillSystem.cast(p, 2);
                        near(h, ModShieldSystem.value(f.ally), 66, "Only anchor resonance reaches this ally");
                    }
                    if (i == 45 && tick == 82) {
                        PlayerDataProvider.upgradeSkill(f.other, node(6).getId());
                        PlayerDataProvider.get(f.other).setMana(700);
                        f.other.setYRot(0);
                        SkillSystem.cast(f.other, 1);
                        h.assertTrue(TacticalAnchor.anchor(f.other) != null, "Second owner places an independent W");
                    }
                    if (i == 45 && tick == 90) {
                        SkillSystem.cast(f.other, 3);
                        SkillSystem.cast(p, 3);
                        h.assertTrue(HoldProtocol.contains(p, f.ally.position())
                                && HoldProtocol.contains(f.other, f.ally.position()), "Two independent Hold zones overlap");
                        near(h, HoldProtocol.incoming(f.ally), .80, "Overlapping fields reduce once");
                        near(h, ModShieldSystem.value(f.ally), 80, "Overlapping fields grant one effective half shield");
                        AbilityRuntime.clear(f.other);
                        near(h, ModShieldSystem.value(f.ally), 80, "Removing one owner preserves the second source");
                        AbilityRuntime.clear(p);
                        near(h, ModShieldSystem.value(f.ally), 0, "Cleanup removes the final Hold source");
                    }
                    if (tick == 67 && i == 54) {
                        for (int y = 0; y < 3; y++) block(f, 0, y, 4, Blocks.AIR);
                        float entryShield = ModShieldSystem.value(f.ally);
                        near(h, entryShield, 80, "Ally gets half the entry shield");
                        float protectedLoss = incoming(f, DamageCalc.Kind.PHYSICAL);
                        near(h, protectedLoss + entryShield, f.unprotectedPhysicalLoss * .80, "Original zone still reduces actual physical damage after replacement and wall destruction");
                        trace("rivet.anchor_hold", "locked_zone_after_anchor_loss", "incoming", tick,
                                "zoneActive", true, "damageKind", "physical", "healthLoss", protectedLoss,
                                "preventedHealthLoss", f.unprotectedPhysicalLoss - protectedLoss);
                    }
                    if (tick == 68 && i == 54) {
                        float protectedLoss = incoming(f, DamageCalc.Kind.TRUE);
                        near(h, protectedLoss, 100, "NPC true damage bypasses Hold Protocol");
                        trace("rivet.anchor_hold", "locked_zone_after_anchor_loss", "incoming", tick,
                                "zoneActive", true, "damageKind", "true", "damagePath", "npc", "healthLoss", protectedLoss);
                    }
                    if (tick == 69 && i == 54) {
                        float hp = f.ally.getHealth();
                        f.ally.damageCooldownTime = 0;
                        DamageCalc.dealUncriticalSkillDamage(f.other, f.ally, 100, DamageCalc.Kind.TRUE, 0);
                        float trueSkillLoss = hp - f.ally.getHealth();
                        near(h, trueSkillLoss, 100, "Engine-classified true skill damage skips the incoming modifier");
                        trace("rivet.anchor_hold", "locked_zone_after_anchor_loss", "incoming", tick,
                                "zoneActive", true, "damageKind", "true", "damagePath", "skill", "healthLoss", trueSkillLoss);
                    }
                    if(tick==66&&i==54){d.setCooldown(node(3).getId(),0);p.setYRot(180);wall(f,-4,3);SkillSystem.cast(p,1);p.setYRot(0);h.assertTrue(ModShieldSystem.value(p)>=160,"An already locked hold zone keeps its shield after anchor replacement");}
                    AbilityRuntime.tick(p);if(f.other!=null)AbilityRuntime.tick(f.other);
                    if(f.target.isAlive()){boolean controlled=RivetPush.autonomousMovementBlocked(f.target);f.continuousControl=controlled?f.continuousControl+1:0;f.maxContinuousControl=Math.max(f.maxContinuousControl,f.continuousControl);f.maxZ=Math.max(f.maxZ,f.target.getZ());int root=RivetPush.rootRemaining(f.target);if(root>0){if(root>f.previousRoot)f.roots.add(root);f.continuousRoot++;f.maxContinuousRoot=Math.max(f.maxContinuousRoot,f.continuousRoot);f.sawRoot=true;f.maxRoot=Math.max(f.maxRoot,root);h.assertTrue(f.target.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)==0,"An active sourced root actually blocks autonomous movement: "+i);}else f.continuousRoot=0;f.previousRoot=root;}
                    if(tick==165)try{verifyCombat(h,f);}catch(RuntimeException failure){combatFailures.add("case "+i+": "+failure.getMessage());System.out.println("[RIVET-CASE-FAIL] "+combatFailures.getLast());}
                    if(tick==330&&i==69){h.assertTrue(!f.level.hasChunkAt(f.anchorBlock)&&TacticalAnchor.remaining(p)>0&&TacticalAnchor.anchor(p)==null,"An actually unloaded support chunk deactivates an unexpired anchor without force-loading it");float mana=d.getMana();SkillSystem.cast(p,2);h.assertTrue(d.getMana()==mana&&d.getCooldown(node(5).getId())==0&&!f.level.hasChunkAt(f.anchorBlock),"An inactive unloaded anchor cannot charge a tow or reload its support chunk");}
                    if(tick==365&&i==30)h.assertTrue(TacticalAnchor.anchor(p)==null,"W expires after eighteen real seconds");
                }
                if(tick==500){
                    h.assertTrue(combatFailures.isEmpty(),String.join(" | ",combatFailures));
                    int collisions=(int)fixtures.stream().filter(f->f.index<8&&f.sawRoot).count();double absorbed=fixtures.stream().mapToDouble(f->f.npcAbsorbed).sum();int longest=fixtures.stream().mapToInt(f->f.maxContinuousRoot).max().orElse(0);int longestControl=fixtures.stream().mapToInt(f->f.maxContinuousControl).max().orElse(0);
                    System.out.println("[MYRIAD-RIVET32] PASS: "+CASES+" real-input scenes + 2 formal draft/preparation players; combinations=8, Q-wall="+collisions+"/8; actual NPC shield absorption="+absorbed+"; tow-then-Q hits=1/1; maximum observed consecutive rooted ticks="+longest+"; maximum consecutive forced-movement-or-root ticks="+longestControl+"; visual/audio/feel acceptance excluded");
                    done[0]=true;cleanup.run();h.succeed();
                }
            }catch(Throwable failure){failure.printStackTrace();done[0]=true;cleanup.run();throw new IllegalStateException("Rivet test: "+failure,failure);}
        });}
    }
    private static void verifyCombat(GameTestHelper h,Fixture f){int i=f.index;
        if(i==71)near(h,f.p.getZ()-f.origin.z,15,"Empty charge covers fifteen blocks");
        if(i==72||i==83){near(h,loss(f),200,"Sustained carry damages once, including a slowed carrier");near(h,f.p.getZ()-f.origin.z,15,"Carry retains the full fifteen-block budget");h.assertTrue(f.maxZ-f.initialZ>12&&!f.sawRoot,"The enemy is pushed through the remainder rather than released after two blocks");}
        if(i==73){near(h,loss(f),260,"A wall reached late in the longer carry adds exactly one unchanged wall bonus");h.assertTrue(f.maxRoot==16&&f.target.getZ()>f.origin.z+13&&f.target.getZ()<f.origin.z+14&&!AbilityRuntime.moving(f.p),"Late wall stops both bodies and grants ordinary R root");}
        if(Set.of(74,79,80,81,85).contains(i)){
            near(h,loss(f),200,"Interrupted carry has one contact hit and no invented wall reward: "+i);
            h.assertTrue(!AbilityRuntime.moving(f.p)&&!RivetPush.autonomousMovementBlocked(f.target)
                    &&f.p.position().distanceToSqr(f.stoppedCarrier)<.001&&f.target.position().distanceToSqr(f.stoppedTarget)<.001,
                    "Control, lifecycle, cleanse or replacement impulse releases both bodies without a stale task: "+i);
        }
        if(i==75){h.assertTrue(f.p.getZ()>f.origin.z+13.5&&f.p.getZ()<f.origin.z+15&&f.level.noCollision(f.p,f.p.getBoundingBox()),"Fifteen-block tow reaches the real wall-front endpoint, not a five-block truncation");near(h,PlayerDataProvider.get(f.p).getMana(),620,"Long tow still charges W30 and E50 once");}
        if(i==76)h.assertTrue(f.p.position().distanceToSqr(f.origin)<.001,"Out-of-range anchor never starts motion");
        if(i==77||i==78||i==86)h.assertTrue(f.p.getZ()<f.origin.z+5&&!AbilityRuntime.moving(f.p),"Long tow stops on dynamic obstruction, destroyed anchor or recast: "+i);
        if(i==82){h.assertTrue(loss(f)>0&&f.target.getZ()-f.initialZ>7&&!RivetPush.autonomousMovementBlocked(f.target),"Real player passenger receives sustained motion and is released at the end: damage="+loss(f)+", travel="+(f.target.getZ()-f.initialZ)+", active="+RivetPush.autonomousMovementBlocked(f.target));h.assertTrue(f.mailboxes.get(f.other.getUUID()).stream().anyMatch(LeapStepPayload.class::isInstance),"Actual passenger receives bounded motion packets");}
        if(i==84){near(h,loss(f),260,"Diagonal carry hits the real wall once");h.assertTrue(f.sawRoot&&f.level.noCollision(f.target,f.target.getBoundingBox())&&f.level.noCollision(f.p,f.p.getBoundingBox()),"Diagonal carried bodies remain outside wall collision shapes");}
        if(i==8) {near(h,loss(f),110,"Flat ground Q is 110 direct physical damage without wall bonus");h.assertTrue(f.maxZ-f.initialZ>1.8&&!f.sawRoot,"Flat push covers approximately two blocks with no root");}
        if(i==9||i==10){near(h,loss(f),110,"A passable slab/stair is not a wall: "+i);h.assertTrue(!f.sawRoot&&f.maxZ-f.initialZ>1.5,"A passable slab/stair allows forward movement: "+i);}
        if(i==11||i==12||i==13){near(h,loss(f),155,"A real pillar/corner/tunnel side collision grants one wall bonus: "+i);h.assertTrue(f.maxRoot==14,"Ordinary Q wall root remains exactly 0.7 seconds: "+i);}
        if (i == 16 || i == 29) {
            near(h, loss(f), 155, "Matched wall geometry gives the same damage with and without an anchor");
            h.assertTrue(f.maxRoot == (i == 16 ? 14 : 20), "A valid anchor increases the observed wall root from fourteen to twenty ticks");
            trace("rivet.anchor_strike", i == 16 ? "wall_without_anchor" : "wall_with_anchor", "case_result", 165,
                    "maximumRootTicks", f.maxRoot, "healthLoss", loss(f), "wallBlockDistance", 4,
                    "anchorActive", TacticalAnchor.anchor(f.p) != null);
        }
        if(i==14){
            near(h,loss(f),110,"Off-axis enemy takes one full hit");
            near(h,JiarenManager.MAX_HP-hp(f.rear),110,"Outer edge of the wider cone takes the same hit");
            h.assertTrue(f.maxZ-f.initialZ>1.8 && f.rear.getZ()-f.origin.z>3.1,"Both enemies are pushed forward without a crosshair target");
        }
        if(i==15){
            near(h,loss(f),155,"Front target takes direct and wall damage");
            near(h,JiarenManager.MAX_HP-hp(f.rear),155,"Rear target takes direct and wall damage");
            h.assertTrue(f.maxZ>f.initialZ && f.rear.getZ()>f.origin.z+2.9
                    && RivetPush.lastLedger(f.target.getUUID()).rootTicks()==14
                    && RivetPush.lastLedger(f.rear.getUUID()).rootTicks()==14,"Both targets collide and root independently");
        }
        if(i==17)h.assertTrue(ModShieldSystem.value(f.target)<1000&&f.sawRoot,"Shield absorption counts as an effective hit and still enables collision");
        if(i==18)h.assertTrue(loss(f)==0&&!f.sawRoot&&f.maxZ==f.initialZ,"Invulnerable targets cannot create effective Q hit rewards");
        if(i==19)near(h,loss(f),398,"Rank-five Q plus wall add 75 with ten strength purchases and ignore bonus spell power");
        if(i==20)near(h,loss(f),560,"Rank-three R2 plus wall add 120 with ten strength purchases and ignore bonus spell power");
        if(i==21)near(h,ModShieldSystem.value(f.p),246.4,"Rank-five S230 station armor grows to 246.4");

        if(i==23)h.assertTrue(ModShieldSystem.sourceValue(f.p,"rivet_hold_protocol/"+f.p.getUUID())==0,"Hold shield expires with its real six-second zone");
        if(i==28)h.assertTrue(TacticalAnchor.anchor(f.p)==null,"Breaking the attached block deactivates W");
        if(i==33)h.assertTrue(f.p.getZ()<f.origin.z+2,"A dynamic obstacle halts tow before the wall");
        if(i==34)h.assertTrue(f.p.getZ()<f.origin.z+4,"Early tow release stops short of the actual anchor endpoint");
        if(i==35)h.assertTrue(loss(f)==0&&f.target.getZ()==f.initialZ,"A target sidestepping during the visible R2 windup escapes damage and push");
        if(i==36)h.assertTrue(loss(f)>0&&f.maxZ-f.initialZ>7&&Math.abs(JiarenManager.MAX_HP-hp(f.rear)-loss(f))<.1 && f.rear.getX()-f.origin.x>1.55,"R2 carries the first enemy and deflects a second enemy 1.1 blocks off axis once");
        if(i==37)h.assertTrue(loss(f)==0&&f.p.getZ()<f.origin.z+1,"R2 caster wall collision prevents hitting a target beyond the obstruction");
        if(i==38)h.assertTrue(loss(f)>=340&&f.roots.contains(20)&&f.roots.contains(8),"Q into R2 retains actual damage and does not suppress the second push");
        if(i==39)h.assertTrue(loss(f)>=250,"Two Rivets share the target root record while both still deal their wall hits: loss="+loss(f)+", roots="+f.roots);
        if(i==50||i==51)h.assertTrue(loss(f)==0,"Stun/silence cancels a not-yet-committed R2 charge: "+i);
        if(i==68){near(h,loss(f),209,"A real self-pull followed from its actual endpoint by an aimed Q hits, wall-collides, and triggers Inertia Anchor Shockwave");h.assertTrue(f.p.position().subtract(f.origin).horizontalDistance()>6&&f.sawRoot,"Tow-to-Q success includes the full anchor distance and target control");
            trace("rivet.anchor_tow", "tow_followed_by_hammer", "case_result", 165,
                    "distanceTravelled", f.p.position().subtract(f.origin).horizontalDistance(),
                    "hammerHealthLoss", loss(f), "maximumRootTicks", f.maxRoot);
        }
        if (i == 88) {
            near(h, RivetPush.lastLedger(f.target.getUUID()).shieldCrushDamage(), 38.5,
                    "Q uses the original E shield even after it is destroyed");
            near(h, RivetInertia.consumeShieldCrush(f.p), 0, "No second charge");
        }
        if(i==88){h.assertTrue(loss(f)>=162&&f.sawRoot,"E-A Shield Crush adds 35% shield damage to Q barricade wall hit: loss="+loss(f));}
        if(i==89){h.assertTrue(loss(f)>=178&&f.sawRoot&&hp(f.rear)<JiarenManager.MAX_HP,"Committed Q cuts the cable and triggers radius-3 Anchor Shockwave onto rear enemy: loss="+loss(f)+" end="+f.p.position().subtract(f.origin)+" rearHp="+hp(f.rear));}
        if(i==90){
            near(h,JiarenManager.MAX_HP-hp(f.rear),209,"Overlapping guardrail waves damage the second enemy only once");
            near(h,loss(f),209,"Hold Protocol perimeter guardrail triggers Anchor Strike and resonance shockwave");h.assertTrue(f.maxRoot+RivetPush.lastLedger(f.rear.getUUID()).rootTicks()==34&&ModShieldSystem.sourceValue(f.p,StationArmor.source(f.p))>=40,"Guardrail grants one 20t anchor root and one 14t ordinary root and P-A restores 50% Station Armor");}
        if(i==91){h.assertTrue(loss(f)>=320&&f.maxRoot==24&&RivetBarricades.active(f.p)==null&&PlayerDataProvider.get(f.p).getCooldown(node(5).getId())<=60&&PlayerDataProvider.get(f.p).getCooldown(node(3).getId())<=70,
                "Inertia R-B shatters Steel Nail Barricade for double shockwave, 24t root, and P-B refunds E and W: loss="+loss(f)+", root="+f.maxRoot);}
        if(i==64||i==66){near(h,loss(f),110,"Slowed flat Q retains direct damage without invented wall bonus: "+i);h.assertTrue(f.maxZ-f.initialZ>1.85&&!f.sawRoot,"Slowed or rate-changing push preserves completed work and its two-block budget: "+i);}
        if(i==65){near(h,loss(f),110,"A late slowed wall contact awards no damage outside the eight-real-tick window");h.assertTrue(f.maxZ-f.initialZ>1.7&&!f.sawRoot&&TacticalAnchor.recovery(f.p)==0&&PlayerDataProvider.get(f.p).getBuff("g1_rivet_rhythm")==0,"Late slowed wall contact only stops motion, without anchor, root or P2 rewards");}
        if(i==52||i==53)h.assertTrue(f.maxZ>f.initialZ&&f.sawRoot&&hp(f.target)<f.before,"A real managed large boss accepts push, wall damage and root: "+i);
    }
    private static void rejectAnchorCast(GameTestHelper h, Fixture f, int slot, int index, String reason) {
        var data = PlayerDataProvider.get(f.p);
        String skill = node(index).getId();
        float mana = data.getMana();
        SkillSystem.cast(f.p, slot);
        h.assertTrue(data.getMana() == mana && data.getCooldown(skill) == 0 && !AbilityRuntime.moving(f.p),
                "An unusable anchor leaves mana, cooldown and movement unchanged: " + reason);
        trace(index == 5 ? "rivet.anchor_tow" : "rivet.anchor_hold", reason, "cast_result", 0,
                "skill", skill, "manaSpent", mana - data.getMana(), "cooldownTicks", data.getCooldown(skill),
                "anchorActive", TacticalAnchor.anchor(f.p) != null, "moving", AbilityRuntime.moving(f.p));
    }

    private static void verifyRankedCast(GameTestHelper h, Fixture f, int tick, int index, float expectedCost, int expectedCooldown) {
        var data = PlayerDataProvider.get(f.p);
        String skill = node(index).getId();
        float cost = 670 - data.getMana(); // Every fixture here has already placed a rank-zero W for 30 mana.
        near(h, cost, expectedCost, "Actual mana paid on the ranked skill " + skill);
        h.assertTrue(data.getCooldown(skill) == expectedCooldown, "Actual cooldown on the ranked skill " + skill);
        trace(index == 5 ? "rivet.anchor_tow" : index == 6 ? "rivet.anchor_hold" : "rivet.ranked_casts",
                "valid_anchor_" + skill, "cast_result", tick, "skill", skill, "paidRank", data.skillLevel(skill),
                "manaSpent", cost, "cooldownTicks", data.getCooldown(skill), "anchorActive", TacticalAnchor.anchor(f.p) != null);
    }

    private static float incoming(Fixture f, DamageCalc.Kind kind) {
        float before = f.ally.getHealth();
        f.ally.damageCooldownTime = 0;
        NpcCombat.hit(f.ally, f.target, 100, kind);
        return before - f.ally.getHealth();
    }

    private static void trace(String scenario, String caseId, String event, int tick, Object... fields) {
        var row = new LinkedHashMap<String, Object>();
        row.put("scenarioId", scenario);
        row.put("scenarioVersion", 1);
        row.put("caseId", caseId);
        row.put("event", event);
        row.put("tick", tick);
        row.put("timeUnit", "real_tick");
        for (int i = 0; i < fields.length; i += 2) row.put((String) fields[i], fields[i + 1]);
        System.out.println("BALANCE_CALIBRATION " + JSON.toJson(row));
    }

    private static void basic(ServerPlayer player,LivingEntity target){set(LivingEntity.class,player,"attackStrengthTicker",200);target.damageCooldownTime = 0;player.fallDistance=0;player.attack(target);}
    private static AbilitySkill node(int i){return FirstGroupSkills.node("rivet",i);}
    private static void rank(Fixture f,int index,int rank){var d=PlayerDataProvider.get(f.p);for(int r=d.skillLevel(node(index).getId());r<rank;r++)PlayerDataProvider.upgradeSkill(f.p,node(index).getId());}
    private static Fixture fixture(GameTestHelper h,int i){var f=new Fixture();f.index=i;f.level=h.getLevel();var at=h.absolutePos(i==69?new BlockPos(1024,12,-30):new BlockPos(8+(i%8)*20,12+(i/8)*7,4));
        f.origin=Vec3.atBottomCenterOf(at.above());for(int x=-7;x<=7;x++)for(int z=-4;z<=18;z++)for(int y=-1;y<4;y++)block(f,x,y,z,y==-1?Blocks.STONE:Blocks.AIR);
        // Native player registration maintains entity/chunk tracking for remote fixture columns.
        f.p=player(h,f,f.origin);f.level.players().remove(f.p);f.level.addNewPlayer(f.p);f.p.setYRot(0);f.p.setXRot(0);if(i<CASES)f.target=dummy(f,f.origin.add(0,0,2.35));return f;}
    private static ServerPlayer player(GameTestHelper h,Fixture f,Vec3 at){var p=(ServerPlayer)h.makeMockServerPlayer(GameType.SURVIVAL);var c=new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);new io.netty.channel.embedded.EmbeddedChannel(c);
        p.connection=new net.minecraft.server.network.ServerGamePacketListenerImpl(f.level.getServer(),c,p,net.minecraft.server.network.CommonListenerCookie.createInitial(p.getGameProfile(),false)){
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet){if(packet instanceof ClientboundCustomPayloadPacket custom){f.packets.add(custom.payload());f.mailboxes.computeIfAbsent(p.getUUID(),ignored->new ArrayList<>()).add(custom.payload());}}};
        p.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());p.setNoGravity(true);p.setPos(at);f.level.players().add(p);f.level.getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(),p);return p;}
    private static Villager dummy(Fixture f,Vec3 pos){Vec3 before=f.p.position();f.p.setPos(pos.add(0,0,-3));JiarenManager.create(f.p);f.p.setPos(before);var target=f.level.getEntitiesOfClass(Villager.class,new AABB(pos,pos.add(0,2,0)).inflate(2),v->JiarenManager.isJiaren(v.getUUID())).stream().max(Comparator.comparingInt(Entity::getId)).orElseThrow();target.setPos(pos);target.setNoGravity(true);target.setOnGround(true);return target;}
    private static void wall(Fixture f,int z,int height){for(int x=-2;x<=2;x++)for(int y=0;y<height;y++)block(f,x,y,z,Blocks.STONE);}
    private static void clearWall(Fixture f,int z){for(int x=-2;x<=2;x++)for(int y=0;y<3;y++)block(f,x,y,z,Blocks.AIR);}
    private static void block(Fixture f,int x,int y,int z,Block b){BlockPos pos=BlockPos.containing(f.origin).offset(x,y,z);f.blocks.putIfAbsent(pos,f.level.getBlockState(pos));f.level.setBlockAndUpdate(pos,b.defaultBlockState());}
    private static float hp(LivingEntity target){return JiarenManager.isJiaren(target.getUUID())?JiarenManager.hp(target.getUUID()):MonsterManager.modHealth(target);}
    private static float loss(Fixture f){return f.before-hp(f.target);}
    private static void near(GameTestHelper h,double actual,double expected,String label){h.assertTrue(Math.abs(actual-expected)<.15,label+" (actual="+actual+", expected="+expected+")");}
    private static void cleanup(Fixture f){for(var p:new ServerPlayer[]{f.p,f.ally,f.other})if(p!=null){AbilityRuntime.clear(p);ModShieldSystem.clearFor(p);SilenceSystem.clearFor(p.getUUID());p.level().players().remove(p);@SuppressWarnings("unchecked") var online=(List<ServerPlayer>)field(net.minecraft.server.players.PlayerList.class,f.level.getServer().getPlayerList(),"players");online.remove(p);f.level.getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());if(p.level() instanceof ServerLevel actual)actual.removePlayerImmediately(p,Entity.RemovalReason.DISCARDED);else p.discard();}if(f.target!=null)f.target.discard();if(f.rear!=null)f.rear.discard();f.blocks.forEach(f.level::setBlockAndUpdate);}
    private static Object field(Class<?> type,Object target,String name){try{var f=type.getDeclaredField(name);f.setAccessible(true);return f.get(target);}catch(ReflectiveOperationException error){throw new IllegalStateException(error);}}
    private static void set(Class<?> type,Object target,String name,Object value){try{var f=type.getDeclaredField(name);f.setAccessible(true);f.set(target,value);}catch(ReflectiveOperationException error){throw new IllegalStateException(error);}}
}
