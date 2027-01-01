package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.Myriad;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.SkyApproach;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyApproach.Entry.*;
import static com.myriad.game.realm.TerrainPatch.Result.*;

final class SkyApproachChecks {
    private SkyApproachChecks() {}

    static void run(ArenaFixtureChecks.Suite s) throws Exception {
        for (boolean north : new boolean[]{true, false}) {
            int west = walk(s, north, true);
            int east = walk(s, north, false);
            s.check(Math.abs(west - east) <= 2, "asymmetric travel " + west + "/" + east);
        }
    }

    private static int walk(ArenaFixtureChecks.Suite s, boolean north, boolean west) throws Exception {
        var level = s.server.overworld();
        var id = new UUID(north ? 1 : 2, west ? 1 : 2);
        var route = new SkyApproach(north, west);
        var patch = new RealmTerrain(s.world.resolve("sky-" + id + ".json"), level, id,
                SkyApproach.CF1, route.cells(), route::authorized);
        String label = (north ? "north" : "south") + (west ? "-west" : "-east");
        s.check(route.plan(INNER, false) == null, "unpublished");
        s.check(patch.install() == APPLIED, "stair install " + label);
        var hero = new AiHeroPlayer(s.server, level, new GameProfile(id, "ai_stair"), id, 0, "[AI] 登岛");
        try {
            route.refresh(level, INNER);
            route.refresh(level, OUTER);
            var ascent = route.plan(INNER, false);
            var retreat = route.plan(OUTER, true);
            s.check(ascent != null && retreat != null && retreat.entry() == OUTER, "two live entrances");
            if (north && west) roster(s,route,ascent);
            Vec3 start = route.ground(INNER);
            hero.setPos(start);
            hero.setYRot(west ? 90 : -90);
            hero.setOnGround(true);
            hero.setDeltaMovement(Vec3.ZERO);
            int up = travel(s, hero, route, ascent, 100, label);
            var gap = BlockPos.containing(start.add(west ? -6 : 6, 5, 0));
            var previous = level.getBlockState(gap);
            s.check(previous.is(Blocks.QUARTZ_STAIRS), "planned gap");
            level.setBlockAndUpdate(gap, Blocks.AIR.defaultBlockState());
            route.refresh(level, INNER);
            s.check(!route.steer(hero, ascent, 490) && route.plan(INNER, false) == null
                    && retreat.equals(route.plan(INNER, true)), "stale route or unnecessary invalidation");
            int down = travel(s, hero, route, retreat, 500, label);
            level.setBlockAndUpdate(gap, previous);
            route.refresh(level, INNER);
            s.check(route.plan(INNER, false) != null && !route.steer(hero, ascent, 900), "repair revision");
            Myriad.LOGGER.info("[realmfall] CF-1 {} ticks up={} exit={} start={} end={}",
                    label, up, down, start, hero.position());
            return up + down;
        } finally {
            hero.discardEphemeralResources();
            hero.discard();
            s.check(patch.restore() == CLEAN, "stair removal " + label);
        }
    }

    /** Vary live attributes and handedness only. This does not certify a hero's skills. */
    private static void roster(ArenaFixtureChecks.Suite suite, SkyApproach route, SkyApproach.Path ascent) {
        var level = suite.server.overworld();
        int count=0, min=1000, max=0;
        for (String name : com.myriad.character.CharacterType.ids()) {
            var type = com.myriad.character.CharacterType.byId(name);
            int first=-1;
            for (var arm : net.minecraft.world.entity.HumanoidArm.values()) {
                var id = new UUID(427,1000+count++);
                var actor = new AiHeroPlayer(suite.server,level,new GameProfile(id,"ai_sky"+count),id,0,"[AI] "+name);
                try {
                    actor.setMainArm(arm);
                    com.myriad.character.CharacterType.applyInitialAttributes(actor,type);
                    actor.setPos(route.ground(INNER));
                    actor.setYRot(90);
                    actor.setOnGround(true);
                    actor.setDeltaMovement(Vec3.ZERO);
                    int ticks = travel(suite,actor,route,ascent,100,name+" "+arm);
                    suite.check(actor.getMainArm()==arm && (first<0 || ticks==first),"hand mismatch "+name);
                    first=ticks;
                    min=Math.min(min,ticks);
                    max=Math.max(max,ticks);
                } finally {
                    actor.discardEphemeralResources();
                    actor.discard();
                }
            }
            Myriad.LOGGER.info("[realmfall-roster] {} both hands ascent={}",name,first);
        }
        suite.check(count==40,"roster size");
        Myriad.LOGGER.info("[realmfall] 40 handed attribute runs, min={} max={}",min,max);
    }

    private static int travel(ArenaFixtureChecks.Suite s, AiHeroPlayer hero, SkyApproach route,
                              SkyApproach.Path path, long start, String label) {
        for (int i = 0; i < 360; i++) {
            s.check(route.steer(hero, path, start+i), "navigation rejected " + label);
            hero.tickAuthoritative(start+i);
            s.check(Math.abs(hero.getZ() - path.destination().z) < 1, "lateral drift " + label);
            if (hero.onGround() && hero.position().distanceToSqr(path.destination()) < .25) return i+1;
        }
        throw new AssertionError(label + " stalled " + hero.position() + " toward " + path);
    }
}
