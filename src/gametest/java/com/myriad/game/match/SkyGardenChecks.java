package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.Faction;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.LaneSystem;
import net.minecraft.world.phys.Vec3;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.SkyFortress;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import static com.myriad.game.realm.TerrainPatch.Result.*;

final class SkyGardenChecks {
    private SkyGardenChecks() {}

    static void run(ArenaFixtureChecks.Suite s) throws Exception {
        var level=s.server.overworld();
        var garden=new SkyGarden();
        var cells=garden.cells();
        var id=new UUID(427,83);
        var file=s.world.resolve("sky-garden.json");
        var patch=new RealmTerrain(file,level,id,SkyGarden.FRONTLINE,cells,SkyGarden::authorized);
        var ferryHost=SkyGarden.createFerry(s.world,level,id);
        boolean ferryStarted=false;
        try {
            CherryMinionRouteChecks.openMatch(s,false);
            for (int x=-9;x<=8;x++) for (int z=-6;z<=6;z++) level.getChunk(x,z);
            var bushes=VisionSystem.brushInfos();
            s.check(bushes.size()==8,"Cherry brushes");
            var foliage=new java.util.HashMap<BlockPos,net.minecraft.world.level.block.state.BlockState>();
            for (var brush:bushes) for (var pos:BlockPos.betweenClosed(brush.min(),brush.max()))
                foliage.put(pos.immutable(),level.getBlockState(pos));
            for (var c:cells) {
                level.getChunkAt(c.pos());
                s.check(SkyGarden.authorized(c.pos()) && level.getBlockState(c.pos()).is(Blocks.AIR),"Garden volume "+c);
            }
            s.check(patch.install()==APPLIED,"garden installation");
            ferryStarted=ferryHost.begin();
            s.check(ferryStarted,"Cherry cross-span ferry installation");
            try {
                for (var e:foliage.entrySet())
                    s.check(level.getBlockState(e.getKey()).equals(e.getValue()),"brush changed "+e.getKey());
                for (var brush:bushes) for (var c:cells) {
                    var p=c.pos();
                    if (p.getX()>=brush.min().getX() && p.getX()<=brush.max().getX()
                            && p.getZ()>=brush.min().getZ() && p.getZ()<=brush.max().getZ())
                        s.check(p.getY()-brush.max().getY()>=18,"brush clearance "+p);
                }
                var crab=new BlockPos(29,81,46);
                s.check(level.isEmptyBlock(crab) && level.isEmptyBlock(crab.above())
                        && !level.isEmptyBlock(crab.below()),"crab landing");
                checkGround(s);
                SkyCityChecks.assertEndRodsSupported(s, level, cells, "Cherry");
                SkySightChecks.survey(s,cells,"Cherry");
                RealmHeroChecks.run(s, "SKY_CITY", true, 427L);
                SkyCampChecks.run(s);
                gardenFerryCheck(s, ferryHost);
                SkyBattleChecks.run(s);
                SkyAwakeningChecks.run(s,true);
                SkyHuntChecks.run(s);
                int count=0;
                for (var name:com.myriad.character.CharacterType.ids()) {
                    int[] arrival=new int[2],returning=new int[2];
                    for (int i=0;i<2;i++) {
                        var actor=new AiHeroPlayer(s.server,level,new GameProfile(new UUID(427,500+count++),"ai_garden"+i),
                                id,0,"[AI] 遗庭");
                        try {
                            com.myriad.character.CharacterType.applyInitialAttributes(actor,
                                    com.myriad.character.CharacterType.byId(name));
                            int side=i==0 ? -1 : 1;
                            var route=SkyGarden.route(side);
                            actor.setPos(route.getFirst());
                            actor.setOnGround(true);
                            actor.setYRot(-90*side);
                            int t=0;
                            for (int j=1;j<route.size();j++) t=SkyCityChecks.walk(actor,route.get(j),t);
                            arrival[i]=t;
                            for (int j=route.size()-2;j>=0;j--) t=SkyCityChecks.walk(actor,route.get(j),t);
                            returning[i]=t-arrival[i];
                            Myriad.LOGGER.info("[realmfall-garden] {} {} -> altar={} back={} feet={}",
                                    name,route.getFirst(),arrival[i],returning[i],actor.position());
                        } finally {
                            actor.discardEphemeralResources();
                            actor.discard();
                        }
                    }
                    s.check(Math.abs(arrival[0]-arrival[1])<=10 && Math.abs(returning[0]-returning[1])<=10,
                            "dual bridge timing "+name);
                }
                s.check(count==40,"roster pairs");
                s.check(VisionSystem.brushInfos().equals(bushes),"changed brushes");
            } finally {
                if (ferryStarted) s.check(ferryHost.cleanup(),"garden ferry rollback");
                var recovery=new RealmTerrain(file,level,id,SkyGarden.FRONTLINE,cells,SkyGarden::authorized);
                s.check(SkyFortress.recover(s.world,level,id,true,false),"garden fortress rollback");
                s.check(recovery.restore()==CLEAN,"garden rollback");
                s.check(s.server.saveEverything(true,true,true),"garden save");
                if (ferryStarted) ferryHost.releaseAfterSave();
                SkyFortress.recover(s.world,level,id,true,true);
                recovery.releaseAfterSave();
            }
            s.check(cells.stream().allMatch(c->level.getBlockState(c.pos()).is(Blocks.AIR)),"garden residue");
            Myriad.LOGGER.info("[realmfall-garden] {} cells restored",cells.size());
        } finally {
            AiArenaNavGrid.clear();
            if (!s.players.isEmpty()) {
                GameManager.get().resetToLobby(s.server,false);
                s.removePlayers();
            }
        }
    }

    private static void checkGround(ArenaFixtureChecks.Suite s) {
        AiArenaNavGrid.clear();
        var level=s.server.overworld();
        long t=level.getGameTime();
        for (int i=0;i<500 && AiArenaNavGrid.active()==null;i++) AiArenaNavGrid.prewarm(level,t+i);
        var grid=AiArenaNavGrid.active();
        s.check(grid!=null,"Cherry ground graph");
        for (var faction:Faction.values()) {
            var spring=Vec3.atBottomCenterOf(LaneSystem.fountainPoint(faction));
            for (var p:LaneSystem.orderedPath(LaneSystem.Lane.MID,faction))
                s.check(grid.isPointFineConnected(spring,Vec3.atBottomCenterOf(p)),"Cherry mid "+p);
            for (var site:MonsterManager.spawnPointInfos())
                s.check(grid.isPointFineConnected(spring,Vec3.atBottomCenterOf(site.pos())),"Cherry camp "+site.id());
            for (int sign:new int[]{-1,1}) {
                var foot=SkyGarden.route(sign).getFirst();
                s.check(grid.isPointFineConnected(spring,foot),"Cherry foot "+foot);
            }
        }
        Myriad.LOGGER.info("[realmfall-garden] both fountains to mid, camps and both stairs");
    }

    /** Q83/Q64/Q65: Verify Cherry cross-span shuttle dock clearances, console reroute to MID,
     * real SkyCombat core strikes, 5s fall warning, deck retraction, and core-reformation relaunch. */
    private static void gardenFerryCheck(ArenaFixtureChecks.Suite s, SkyGarden.FerryHost host) {
        var gm = GameManager.get();
        var level = s.server.overworld();
        var ferry = host.ferry();
        var actor = s.players.getFirst();
        var battle = gm.startSkyTrial();
        long time = gm.getMatchElapsedTicks(level.getGameTime());
        try {
            // West dock connects flush to west bridge (X=-7), east dock opens at east bridge (X=36), both at Z=34, Y=102.
            var westDock = new BlockPos(-7, 102, 34);
            var westDeckEdge = new BlockPos(-6, 102, 34);
            var eastDock = new BlockPos(36, 102, 34);
            var eastDeckSlot = new BlockPos(35, 102, 34);
            s.check(!level.isEmptyBlock(westDock) && !level.isEmptyBlock(westDeckEdge)
                    && level.isEmptyBlock(westDeckEdge.above()) && level.isEmptyBlock(westDeckEdge.above(2))
                    && !level.isEmptyBlock(eastDock) && level.isEmptyBlock(eastDeckSlot)
                    && level.isEmptyBlock(eastDeckSlot.above()) && level.isEmptyBlock(eastDeckSlot.above(2)),
                    "Cherry west/east dock flush clearances");
            actor.setPos(ferry.world(new Vec3(-1, 0, 0)));
            actor.setOnGround(true);
            actor.setDeltaMovement(Vec3.ZERO);
            battle.tick(level, ++time);
            var frame = battle.frame(actor.getUUID());
            s.check(frame != null && frame.action() == com.myriad.network.payload.SkyBattlePayload.Action.REROUTE,
                    "Cherry shuttle REROUTE offered, got " + frame);
            com.myriad.game.realm.SkyBattle.request(actor,
                    new com.myriad.network.payload.SkyBattlePayload.SkyAction(
                            frame.session(), frame.tick(), com.myriad.network.payload.SkyBattlePayload.Action.REROUTE));
            battle.tick(level, ++time);
            s.check(ferry.publishedNextStop() == com.myriad.game.realm.SkyShuttle.Stop.MID,
                    "Cherry shuttle rerouted to MID");
            // Wait past the 16-tick post-interaction window, then strike core 3 times via real damage.
            for (int k = 0; k < 16; k++) battle.tick(level, ++time);
            for (int hit = 0; hit < com.myriad.game.realm.SkyShuttle.MAX_CORE; hit++) {
                var corePos = ferry.world(new Vec3(0, 1.4, 0));
                var bodies = level.getEntitiesOfClass(com.myriad.game.realm.SkyCombat.class,
                        new net.minecraft.world.phys.AABB(corePos, corePos).inflate(1.5));
                s.check(bodies.size() == 1, "Cherry shuttle core body missing at " + corePos);
                actor.setPos(ferry.world(new Vec3(-1, 0, 0)));
                com.myriad.combat.DamageCalc.dealBasicDamage(actor, bodies.getFirst(), 50,
                        com.myriad.combat.DamageCalc.Kind.PHYSICAL);
                for (int k = 0; k < 17; k++) battle.tick(level, ++time);
                s.check(ferry.coreHealth() == com.myriad.game.realm.SkyShuttle.MAX_CORE - 1 - hit,
                        "Cherry shuttle core health after hit " + hit);
            }
            s.check(ferry.state() == com.myriad.game.realm.SkyShuttle.State.FALLING, "Cherry shuttle FALLING");
            actor.setPos(0, 180, 0);
            for (int k = 0; k < com.myriad.game.realm.SkyShuttle.FALL_WARNING_TICKS + 2; k++) battle.tick(level, ++time);
            s.check(ferry.state() == com.myriad.game.realm.SkyShuttle.State.CRASHED
                    && !ferry.wreckActive() && level.isEmptyBlock(westDeckEdge),
                    "Cherry shuttle crashed without writing water wreck");
            for (int k = 0; k < com.myriad.game.realm.SkyShuttle.WRECK_TICKS + 2; k++) battle.tick(level, ++time);
            s.check(ferry.state() == com.myriad.game.realm.SkyShuttle.State.DOCKED
                    && ferry.coreHealth() == com.myriad.game.realm.SkyShuttle.MAX_CORE
                    && !level.isEmptyBlock(westDeckEdge),
                    "Cherry shuttle relaunched at dock");
            Myriad.LOGGER.info("[realmfall-garden] Q83/Q64/Q65 Cherry cross-span shuttle dock, reroute, core crash and relaunch verified");
        } finally {
            gm.stopSkyTrial();
            actor.setPos(0, 180, 0);
            actor.setDeltaMovement(Vec3.ZERO);
        }
    }
}
