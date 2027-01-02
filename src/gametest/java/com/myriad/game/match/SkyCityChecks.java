package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.Myriad;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.SkyCity;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndRodBlock;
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
            assertEndRodsSupported(s, level, city.cells(), "CF-1");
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
            shuttleCrashWreck(s, city);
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

    /** Q64/Q65 in imported CF-1: console reroute via SkyBattle action, real SkyCombat core strikes,
     * 5s fall warning, authorized ground wreck at (0,81,-18) with open flanking lanes, and relaunch. */
    private static void shuttleCrashWreck(ArenaFixtureChecks.Suite s, SkyCity city) {
        var gm = com.myriad.game.GameManager.get();
        var level = s.server.overworld();
        var actor = s.players.getFirst();
        var north = city.ferries().getFirst();
        var battle = gm.startSkyTrial();
        long time = gm.getMatchElapsedTicks(level.getGameTime());
        var wreckBlock = new net.minecraft.core.BlockPos(0, 81, -18);
        try {
            s.check(level.getBlockState(wreckBlock).is(Blocks.AIR), "CF-1 wreck zone must begin clear");
            actor.setPos(north.world(new Vec3(-1, 0, 0)));
            actor.setOnGround(true);
            actor.setDeltaMovement(Vec3.ZERO);
            battle.tick(level, ++time);
            var frame = battle.frame(actor.getUUID());
            s.check(frame != null && frame.action() == com.myriad.network.payload.SkyBattlePayload.Action.REROUTE,
                    "expected REROUTE on ferry, got " + frame);
            var beforeStop = north.publishedNextStop();
            com.myriad.game.realm.SkyBattle.request(actor,
                    new com.myriad.network.payload.SkyBattlePayload.SkyAction(
                            frame.session(), frame.tick(), com.myriad.network.payload.SkyBattlePayload.Action.REROUTE));
            battle.tick(level, ++time);
            s.check(north.publishedNextStop() != beforeStop, "console reroute did not update published stop");
            // Wait past the 16-tick post-interaction window before starting combat core strikes.
            for (int k = 0; k < 16; k++) battle.tick(level, ++time);
            // Strike the moving north shuttle SkyCombat core 3 times via real combat damage.
            for (int hit = 0; hit < com.myriad.game.realm.SkyShuttle.MAX_CORE; hit++) {
                var corePos = north.world(new Vec3(0, 1.4, 0));
                var bodies = level.getEntitiesOfClass(com.myriad.game.realm.SkyCombat.class,
                        new net.minecraft.world.phys.AABB(corePos, corePos).inflate(1.5));
                s.check(bodies.size() == 1, "missing shuttle core body at " + corePos + " found=" + bodies.size());
                actor.setPos(north.world(new Vec3(-1, 0, 0)));
                com.myriad.combat.DamageCalc.dealBasicDamage(actor, bodies.getFirst(), 50,
                        com.myriad.combat.DamageCalc.Kind.PHYSICAL);
                for (int k = 0; k < 17; k++) battle.tick(level, ++time);
                s.check(north.coreHealth() == com.myriad.game.realm.SkyShuttle.MAX_CORE - 1 - hit,
                        "core strike " + hit + " health=" + north.coreHealth());
            }
            s.check(north.state() == com.myriad.game.realm.SkyShuttle.State.FALLING,
                    "shuttle did not enter FALLING after 3 core strikes: " + north.state());
            // Vacate deck during 5s warning so the deck retracts cleanly and drops the ground wreck.
            actor.setPos(0, 180, 0);
            for (int k = 0; k < com.myriad.game.realm.SkyShuttle.FALL_WARNING_TICKS + 2; k++) battle.tick(level, ++time);
            s.check(north.state() == com.myriad.game.realm.SkyShuttle.State.CRASHED
                    && north.wreckActive()
                    && !level.getBlockState(wreckBlock).is(Blocks.AIR)
                    && level.getBlockState(wreckBlock.offset(-3, 0, 0)).is(Blocks.AIR)
                    && level.getBlockState(wreckBlock.offset(3, 0, 0)).is(Blocks.AIR),
                    "ground wreck cover missing or obstructed escape lanes");
            // Core reforms after 300 ticks, retracting wreck back to air and restoring aerial deck.
            for (int k = 0; k < com.myriad.game.realm.SkyShuttle.WRECK_TICKS + 2; k++) battle.tick(level, ++time);
            s.check(north.state() == com.myriad.game.realm.SkyShuttle.State.DOCKED
                    && !north.wreckActive()
                    && level.getBlockState(wreckBlock).is(Blocks.AIR)
                    && north.coreHealth() == com.myriad.game.realm.SkyShuttle.MAX_CORE,
                    "shuttle did not retract wreck and relaunch");
            Myriad.LOGGER.info("[realmfall-city] Q64/Q65 ferry console reroute, core strikes, 5s warning, CF-1 wreck cover and relaunch verified");
        } finally {
            gm.stopSkyTrial();
            actor.setPos(0, 180, 0);
            actor.setDeltaMovement(Vec3.ZERO);
        }
    }

    static void assertEndRodsSupported(ArenaFixtureChecks.Suite s, ServerLevel level,
                                       List<RealmTerrain.Cell> cells, String label) {
        int checked = 0;
        for (var cell : cells) {
            var pos = cell.pos();
            var state = level.getBlockState(pos);
            if (!state.is(Blocks.END_ROD)) continue;
            checked++;
            Direction facing = state.getValue(EndRodBlock.FACING);
            var support = pos.relative(facing.getOpposite());
            var supState = level.getBlockState(support);
            s.check(!supState.isAir() && !supState.is(Blocks.END_ROD)
                    && !supState.getCollisionShape(level, support).isEmpty(),
                    label + " floating end_rod at " + pos + " facing=" + facing + " support=" + support + " state=" + supState);
        }
        s.check(checked > 0, label + " expected end_rod spires/pendants");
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
