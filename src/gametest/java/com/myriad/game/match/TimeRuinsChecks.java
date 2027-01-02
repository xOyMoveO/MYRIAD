package com.myriad.game.match;

import com.myriad.character.ability.ActionTime;
import com.myriad.combat.DamageContext;
import com.myriad.game.GameManager;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.realm.EraBridge;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import com.myriad.game.realm.worlds.TimeRuins;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

final class TimeRuinsChecks {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("TimeRuins " + message);
    }

    private static void press(TimeRuins scene, Site site, List<Member> members, int tick, int x, int z, String key) {
        var actor = members.getFirst();
        actor.player().setPos(site.center().add(x,0,z));
        scene.tick(new Frame(site,tick-1,members,Set.of()));
        var hint=scene.hint(actor);
        check(hint!=null && hint.key().equals("time."+key) && hint.actionable(),key+" at "+tick+" got "+hint);
        scene.tick(new Frame(site,tick,members,Set.of(actor.id())));
    }

    private static void recall(TimeRuins scene, Site site, List<Member> members) {
        var actor=members.getFirst();
        var foe=members.getLast();
        var player=actor.player();
        var origin=site.center();
        var mark=origin.add(8,0,0);
        var struck=new Member(player,actor.guardian(),true,true);
        press(scene,site,members,100,8,0,"mark");
        press(scene,site,members,110,0,0,"return");
        scene.tick(new Frame(site,111,List.of(struck,foe),Set.of()));
        for (int t=112;t<=140;t++) scene.tick(new Frame(site,t,members,Set.of()));
        check(actor.feet().equals(origin) && scene.hint(actor).key().equals("time.return"),"hit cancels channel");
        press(scene,site,members,145,0,0,"return");
        press(scene,site,List.of(foe,actor),147,8,0,"erase");
        check(!scene.hint(actor).key().equals("time.channel"),"erased mark still channeling");
        for (int t=148;t<=175;t++) scene.tick(new Frame(site,t,members,Set.of()));
        check(actor.feet().equals(origin),"erased destination");
        foe.player().setPos(origin.add(-10,0,0));
        press(scene,site,members,190,8,0,"mark");
        press(scene,site,members,420,0,0,"return");
        for (int t=421;t<=430;t++) scene.tick(new Frame(site,t,members,Set.of()));
        check(!scene.hint(actor).key().equals("time.channel"),"expired mark still channeling");
        for (int t=431;t<=450;t++) scene.tick(new Frame(site,t,members,Set.of()));
        check(actor.feet().equals(origin),"expired destination");

        press(scene,site,members,500,8,0,"mark");
        press(scene,site,members,510,0,0,"return");
        scene.tick(new Frame(site,511,List.of(foe),Set.of()));
        for (int t=512;t<=540;t++) scene.tick(new Frame(site,t,members,Set.of()));
        check(actor.feet().equals(origin) && !scene.hint(actor).key().equals("time.return"),"absent seat kept mark");

        var gm=GameManager.get();
        var data=PlayerDataProvider.get(player);
        String skill="g1_tianxing_n1";
        var hp=player.getHealth();
        var gold=data.getGold();
        var mana=data.getMana();
        var xp=data.getXp();
        var cooldown=data.getCooldown(skill);
        var deaths=gm.deathsOf(foe.id());
        var level=site.level();
        var towers=level.getEntitiesOfClass(DefenseTowerEntity.class,new AABB(BlockPos.containing(origin)).inflate(200),
                LaneSystem::isTower);
        check(!towers.isEmpty(),"no managed towers");
        try {
            data.setGold(300);
            data.setMana(90);
            press(scene,site,members,1700,8,0,"mark");
            player.setHealth(hp-1);
            data.spendGold(100);
            data.spendMana(20);
            data.setXp(xp+7);
            data.setCooldown(skill,103);
            gm.recordHeroDeath(foe.player(),null);
            check(gm.deathsOf(foe.id())==deaths+1,"death ledger must actually advance");
            var before=towers.stream().map(LaneSystem::health).toList();
            var source=player.damageSources().playerAttack(player);
            for (var tower:towers) {
                var prior=LaneSystem.health(tower);
                player.setPos(tower.position().add(1,0,0));
                LaneSystem.absorbIncomingDamage(tower,source,new DamageContext(tower,source,100),false);
                if (LaneSystem.health(tower)<prior) break;
            }
            var health=towers.stream().map(LaneSystem::health).toList();
            check(!health.equals(before),"tower hit must reduce managed HP");
            press(scene,site,members,1770,0,0,"return");
            for (int t=1771;t<1800;t++) {
                scene.tick(new Frame(site,t,members,Set.of()));
                check(actor.feet().equals(origin),"early transfer");
            }
            scene.tick(new Frame(site,1800,members,Set.of()));
            check(actor.feet().equals(mark),"channel must move only the player across the era boundary");
            check(player.getHealth()==hp-1 && data.getGold()==200 && data.getMana()==70 && data.getXp()==xp+7
                    && data.getCooldown(skill)==103 && gm.deathsOf(foe.id())==deaths+1
                    && health.equals(towers.stream().map(LaneSystem::health).toList()),"arena state rewound");
        } finally {
            player.setHealth(hp);
            data.setGold(gold);
            data.setMana(mana);
            data.setXp(xp);
            data.setCooldown(skill,cooldown);
        }
    }

    static void run(Site site, List<Member> members) {
        var scene = new TimeRuins();
        var actor = members.getFirst();
        var foe = members.stream().filter(m -> m.guardian()!=actor.guardian()).findFirst().orElseThrow();
        var original = actor.feet();
        var other = foe.feet();
        var center=BlockPos.containing(site.center());
        var span=center.offset(0,2,-5);
        var world=site.level();
        var id=UUID.randomUUID();
        try {
            foe.player().setPos(site.center().add(-10,0,0));
            check(world.getBlockState(span).is(Blocks.CHISELED_QUARTZ_BLOCK),"initial surface");
            press(scene,site,members,1,0,-5,"fix");
            press(scene,site,members,60,-8,-8,"sand");
            press(scene,site,members,70,-8,-8,"sand");
            recall(scene,site,members);
            check(!scene.status().dawnPast() && !world.getBlockState(span).isAir(),"reinforced future");
            check(!scene.hint(actor).key().equals("time.sand"),"camp cannot pay twice across eras");
            actor.player().setPos(site.center().add(0,3,-5));
            scene.tick(new Frame(site,5240,members,Set.of()));
            check(!world.getBlockState(span).isAir(),"occupied collapse rejected");
            actor.player().setPos(site.center());
            scene.tick(new Frame(site,5400,members,Set.of()));
            check(world.getBlockState(span).isAir() && world.getBlockState(center.offset(0,-1,-5))
                    .isCollisionShapeFullBlock(world,center.offset(0,-1,-5)),"unreinforced arch with lower exit");
            var shot=new EraBridge.Flight(id,0);
            ActionTime.apply(id,actor.id(),"dominant",.45,100);
            check(shot.pause(1) && shot.step(40,20,90,1.25,true)==0
                    && shot.step(41,20,91,1.25,true)==.45
                    && shot.step(42,20,100,1.25,true)==1.7,"independent flight and world clocks");
            for (int i=0;i<3;i++) press(scene,site,members,7201+i*10,4*(i-1),-3,"gear");
            press(scene,site,members,7231,0,-7,"start");
            for (int t=7232;t<=7261;t++) scene.tick(new Frame(site,t,members,Set.of()));
            check(scene.status().start()!=0,"first bell");
            press(scene,site,members,7270,3,7,"part");
            press(scene,site,members,7280,-3,7,"record");
            for (int t=7281;t<=7381;t++) scene.tick(new Frame(site,t,members,Set.of()));
            press(scene,site,members,7383,0,7,"end");
            check(scene.status().end()==scene.status().start(),"solo echo and both bells");
            int at=10201;
            for (int i=0;i<12;i++) {
                press(scene,site,members,at,0,0,List.of("young","old","yesterday","eternal").get(i/3));
                at+=5;
            }
            press(scene,site,members,at,0,0,"claim");
            check(actor.id().equals(scene.status().holder()),"unique award");
            press(scene,site,members,at+5,4,0,"ashes");
            scene.tick(new Frame(site,at+85,members,Set.of()));
            check(!scene.status().dawnPast() && scene.status().choice()==2,"forced era after warning");
            var rivals=List.of(foe,actor);
            press(scene,site,rivals,at+90,4,0,"break");
            check(scene.status().choice()==0 && scene.status().holder()==null && scene.status().dawnPast(),
                    "counter restores current era without refund");
        } finally {
            ActionTime.remove(id,actor.id(),"dominant");
            actor.player().setPos(original);
            foe.player().setPos(other);
            scene.close(site);
        }
    }
}
