package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.Myriad;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.SkyCity;
import java.util.UUID;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class SkyCityChecks {
    private SkyCityChecks() {}

    static void run(ArenaFixtureChecks.Suite s) throws Exception {
        var level=s.server.overworld();
        var id = new UUID(427,88);
        var city = new SkyCity(s.world,level,id);
        for (var c : city.cells())
            s.check(level.getBlockState(c.pos()).is(Blocks.AIR),"CF-1 nonair "+c);
        s.check(city.install() && !city.install(),"seven island reservation");
        try {
            RealmHeroChecks.run(s, "SKY_CITY", false, 427L);
            // Ensure the crown never masks the eye or core from either approach, including a jump.
            for (int side : new int[]{-1,1}) for (double height : new double[]{104.62,105.87}) {
                var eye = new Vec3(.5+side*23,height,.5);
                for (double y : new double[]{113.25,117.25,120}) {
                    var line = new ClipContext(eye,new Vec3(.5,y,.5),ClipContext.Block.COLLIDER,
                            ClipContext.Fluid.NONE,s.players.getFirst());
                    s.check(level.clip(line).getType()==HitResult.Type.MISS,"masked boss "+side+" "+y);
                }
            }
            SkySightChecks.survey(s,city.cells(),"CF-1");
            for (int t=1;t<=820;t++) {
                s.check(city.advance(t),"ferry step "+t);
                if (t==160 || t==410 || t==820) for (var ship : city.ferries()) {
                    var deck = ship.world(Vec3.ZERO);
                    var dock = new Vec3(deck.x<0 ? -29.5 : 30.5,99,deck.z);
                    for (int j=0;j<=5;j++) {
                        var p = net.minecraft.core.BlockPos.containing(deck.lerp(dock,j/5.0));
                        s.check(level.isEmptyBlock(p) && level.isEmptyBlock(p.above())
                                && !level.isEmptyBlock(p.below()),"dock gap "+p);
                    }
                }
            }
            for (int t=821;t<=980;t++) s.check(city.advance(t),"next departure");
            RealmHeroChecks.ferry(s,city);
            SkyCampChecks.run(s);
            SkyBattleChecks.run(s);
            SkyAwakeningChecks.run(s,false);
            SkyHuntChecks.run(s);
            int[] travel = new int[4];
            int i=0;
            for (SkyApproach approach : city.islands()) {
                var actor=new AiHeroPlayer(s.server,level,new GameProfile(new UUID(427,100+i),"ai_temple"+i),
                        id,0,"[AI] 天都");
                try {
                    var start=approach.ground(SkyApproach.Entry.INNER);
                    var landing=approach.landing();
                    actor.setPos(start);
                    actor.setOnGround(true);
                    actor.setYRot(start.x<0 ? 90 : -90);
                    int tick=walk(actor,landing,0);
                    tick=walk(actor,new Vec3(landing.x,103,.5),tick);
                    tick=walk(actor,new Vec3(.5,103,.5),tick);
                    travel[i++]=tick;
                    Myriad.LOGGER.info("[realmfall-city] {} -> {} ticks={}",start,actor.position(),tick);
                } finally {
                    actor.discardEphemeralResources();
                    actor.discard();
                }
            }
            s.check(Math.abs(travel[0]-travel[1])<=2 && Math.abs(travel[2]-travel[3])<=2,"mirror travel");
        } finally {
            var next = new SkyCity(s.world,level,new UUID(427,89));
            s.check(!next.install() && !next.cleanup(),"foreign sky owner");
            var recovered = new SkyCity(s.world,level,id);
            if (!recovered.cleanup()) {
                for (var entity : level.getAllEntities()) {
                    if (city.cells().stream().anyMatch(c -> new net.minecraft.world.phys.AABB(c.pos())
                            .expandTowards(0, .1, 0).intersects(entity.getBoundingBox()))) {
                        Myriad.LOGGER.error("[realmfall-city] blocked by {} at {}",entity,entity.position());
                    }
                }
                throw new AssertionError("recover all three volumes");
            }
            s.check(s.server.saveEverything(true,true,true),"save after skyline");
            recovered.releaseAfterSave();
        }
        s.check(city.cells().stream().allMatch(c->level.getBlockState(c.pos()).is(Blocks.AIR)),"CF-1 residue");
        Myriad.LOGGER.info("[realmfall-city] four island routes, temple, twin ferries, {} static blocks restored",
                city.cells().size());
    }

    static int walk(AiHeroPlayer actor, Vec3 target, int tick) {
        for (int i=0;i<320;i++) {
            var difference = target.subtract(actor.position());
            if (actor.onGround() && difference.lengthSqr()<.16) return tick;
            float yaw=(float)Math.toDegrees(Math.atan2(-difference.x,difference.z));
            actor.motion().submitNavigation(new MoveInput(1,0,false,false,false),yaw,++tick);
            actor.tickAuthoritative(tick);
        }
        throw new AssertionError("stalled "+actor.position()+" to "+target);
    }
}
