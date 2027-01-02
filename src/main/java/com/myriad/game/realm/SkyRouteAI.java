package com.myriad.game.realm;

import com.myriad.game.Faction;
import net.minecraft.server.level.ServerPlayer;
import com.myriad.game.ai.MatchControl;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiNavigator;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.engine.AiReactionBuffer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Ground movement stays on the arena navigator. The elevated spans have multiple floors at the
 * same X/Z, so each path retains the surveyed tread height up to the next turn. */
public final class SkyRouteAI {
    private record Path(int side, boolean north, List<Vec3> steps, List<Integer> turns) {
        private int closest(Vec3 feet) {
            int best=0;
            for (int i=1;i<steps.size();i++)
                if (feet.distanceToSqr(steps.get(i))<feet.distanceToSqr(steps.get(best))) best=i;
            return best;
        }

        private boolean clear(ServerLevel level,int from,int to) {
            for (int i=Math.min(from,to);i<=Math.max(from,to);i++) {
                BlockPos p=BlockPos.containing(steps.get(i));
                if (!level.isLoaded(p) || level.getBlockState(p.below()).getCollisionShape(level,p.below()).isEmpty()
                        || !level.getBlockState(p).getCollisionShape(level,p).isEmpty()
                        || !level.getBlockState(p.above()).getCollisionShape(level,p.above()).isEmpty()) return false;
            }
            return true;
        }

        private Vec3 target(Vec3 feet,int at,boolean up) {
            for (int i : up ? turns : turns.reversed()) {
                if (up ? i<at : i>at) continue;
                var turn=steps.get(i);
                if (turn.subtract(feet).horizontalDistanceSqr()>.25) return turn;
            }
            return up ? steps.getLast() : steps.getFirst();
        }
    }

    private static final List<Path> CITY=paths(false), GARDEN=paths(true);
    private static List<Path> paths(boolean cherry) {
        var all=new ArrayList<Path>();
        for (int side : new int[]{-1,1}) {
            if (cherry) {
                all.add(path(side,side<0,SkyGarden.route(side),true));
                continue;
            }
            for (boolean north:new boolean[]{true,false}) {
                var island=new SkyApproach(north,side<0);
                for (var entry:SkyApproach.Entry.values())
                    all.add(path(side,north,List.of(island.ground(entry),island.landing(),
                            SkyEncounter.CENTER.add(side*30,0,0),SkyEncounter.CENTER.add(side*5,0,0),
                            SkyEncounter.CENTER),false));
            }
        }
        return List.copyOf(all);
    }

    private static Path path(int side,boolean north,List<Vec3> points,boolean cherry) {
        var steps=new ArrayList<Vec3>();
        var turns=new ArrayList<Integer>();
        steps.add(points.getFirst());
        turns.add(0);
        for (int j=1;j<points.size();j++) {
            Vec3 a=points.get(j-1), b=points.get(j);
            int length=(int)b.subtract(a).horizontalDistance();
            for (int i=1;i<=length;i++) {
                var p=a.lerp(b,i/(double)length);
                double y=b.y;
                if (j==1) y=Math.min(b.y,a.y+i);
                if (j==2) {
                    int z=Math.abs((int)Math.floor(p.z));
                    // Garden steps rise directly. The city has a level ferry dock at Y99.
                    y=cherry ? Math.clamp(104-z,95,103) : z>=21 ? Math.max(a.y,120-z)
                            : Math.clamp(114-z,99,103);
                }
                steps.add(new Vec3(p.x,y,p.z));
            }
            turns.add(steps.size()-1);
        }
        return new Path(side,north,List.copyOf(steps),List.copyOf(turns));
    }

    private final AiNavigator ground=new AiNavigator();
    private Path path;
    private boolean onSpan;
    private long retryAt;
    private Boolean blockedDirection;
    private long stillSince;
    private Vec3 nearEntry;
    private Vec3 detour;
    private long detourUntil;

    /** Clear stair-foot hazards on the ground: on Cherry a raised stair shares an X/Z column with
     * walkable ground; on Cloudforge stepping off an outer stair clears the stair apron so ground
     * navigation toward Spring/Forge does not climb straight back onto the steps. */
    public boolean clearStairFoot(ServerPlayer hero, long now) { return clearStairFoot(hero, true, now); }

    public boolean clearStairFoot(ServerPlayer hero, boolean cherry, long now) {
        var feet=hero.position();
        if (detour!=null && detourUntil>=now && detour.distanceToSqr(feet)>.4 && feet.y<85) {
            steer(hero,detour,now);
            return true;
        }
        detour=null;
        if (!cherry) return false;
        double side=feet.x<.5?-1:1;
        double along=(feet.x-.5)*side;
        double lateral=(feet.z-.5)*side-12;
        if (feet.y<80.7 || feet.y>81.3 || along<13 || along>18 || Math.abs(lateral)>1.85) {
            nearEntry=null;
            return false;
        }
        if (nearEntry==null || nearEntry.distanceToSqr(feet)>.16) {
            nearEntry=feet;
            stillSince=now;
            return false;
        }
        if (now-stillSince<40) return false;
        stillSince=now;
        for (int sign:new int[]{-1,1}) {
            var target=new Vec3(feet.x,feet.y,.5+side*(12+sign*3));
            var below=BlockPos.containing(target).below();
            if (!hero.level().isLoaded(below)
                    || hero.level().getBlockState(below).getCollisionShape(hero.level(),below).isEmpty()
                    || !hero.level().noBlockCollision(hero,hero.getBoundingBox().expandTowards(target.subtract(feet)),true))
                continue;
            detour=target;
            detourUntil=now+35;
            nearEntry=null;
            path=null;
            onSpan=false;
            ground.reset();
            steer(hero,target,now);
            return true;
        }
        return false;
    }
    private final List<Path> trialPaths;

    public SkyRouteAI() { trialPaths=null; }

    /** Trial decks use the surveyed lower stairs and their own upper bridge turns. */
    public SkyRouteAI(boolean cherry,List<List<Vec3>> approaches) {
        trialPaths=approaches.stream().map(points->path(points.getFirst().x<0?-1:1,
                points.getFirst().z<0,points,cherry)).toList();
    }

    public boolean onSpan() { return onSpan; }

    private static int index(ServerPlayer hero) {
        if (hero instanceof com.myriad.game.ai.AiHeroPlayer ai) return ai.seatIndex();
        return MatchControl.decisionSeat(hero.getUUID()).seatIndex();
    }

    public void ground(ServerPlayer hero,AiObservation view,Vec3 goal,long now) {
        boolean plan=AiSchedulerBudget.tryConsumePlanningBudget(index(hero),now);
        var input=ground.step(hero.level(),hero,view,goal,true,plan,now);
        MatchControl.motion(hero).submitNavigation(input.move(),hero.getYRot(),now);
        turn(hero,input.desiredYaw(),now);
    }

    private static void turn(ServerPlayer hero,float yaw,long now) {
        var seat=MatchControl.decisionSeat(hero.getUUID());
        if (seat==null) return;
        var profile=AiReactionBuffer.DifficultyProfile.of(seat.difficulty());
        MatchControl.motion(hero).submitAim(yaw,0,profile.maxTurnDegPerTick(),now);
    }

    /** Return false on the ground if ordinary tactics should resume. Never take a direct line
     * from under a bridge to a point above it or steer over an uncommitted column. */
    public boolean travel(ServerPlayer hero,AiObservation view,boolean cherry,boolean up,int slot,long now) {
        return travel(hero,view,cherry,up,slot,now,false);
    }

    boolean climbToCamp(ServerPlayer hero, AiObservation view, boolean cherry, int pad, long now) {
        return travel(hero,view,cherry,true,pad,now,!cherry);
    }

    private boolean travel(ServerPlayer hero,AiObservation view,boolean cherry,boolean up,int slot,long now,
                           boolean requireWing) {
        var feet=hero.position();
        var paths=trialPaths!=null ? trialPaths : cherry ? GARDEN : CITY;
        int side=view.self().faction()==Faction.GUARDIAN ? -1 : 1;
        if (onSpan && path.steps.get(path.closest(feet)).distanceToSqr(feet)>16 && feet.y<86) {
            path=null;
            onSpan=false;
            blockedDirection=null;
        }
        if (!onSpan && feet.y<86) {
            if (!up || now<retryAt) {
                path=null;
                return false;
            }
            if (path==null || requireWing && path.north!=(slot==0) || now%16==index(hero)
                    && !path.clear(hero.level(),0,path.steps.size()-1)) {
                path=entrance(hero,view,paths,side,slot,requireWing);
                if (path==null) {
                    retryAt=now+20;
                    return false;
                }
            }
            Vec3 foot=path.steps.getFirst();
            if (feet.subtract(foot).horizontalDistanceSqr()>1 || Math.abs(feet.y-foot.y)>1.2) {
                ground(hero,view,foot,now);
                return true;
            }
            ground.reset();
            onSpan=true;
        }
        if (!onSpan || path==null) {
            // Rejoin after interruption, or enter a return path from inside the court.
            path=join(hero,paths,side,up,cherry);
            if (path==null) return false;
            onSpan=true;
        } else if (!cherry && !up && feet.y>=97.5 && Math.abs(path.steps.getFirst().x)>30) {
            // Prefer the inner descent from the upper span when intact so carriers exit inside the valley.
            Path preferred=join(hero,paths,side,false,false);
            if (preferred!=null) path=preferred;
        }
        int at=path.closest(feet);
        if (blockedDirection!=null) {
            if (blockedDirection!=up) blockedDirection=null;
            else {
                if (now%8==index(hero)) {
                    Path alternative=join(hero,paths,side,up,cherry);
                    if (alternative!=null) {
                        path=alternative;
                        at=path.closest(feet);
                        blockedDirection=null;
                    }
                }
                if (blockedDirection!=null) up=!up;
            }
        }
        if (!path.clear(hero.level(),at,Math.clamp(at+(up?5:-5),0,path.steps.size()-1))) {
            var replacement=join(hero,paths,side,up,cherry);
            if (replacement==null) {
                // Backtrack to the last junction. Do not try the failed edge again until
                // there is a supported route from this side of the break.
                replacement=join(hero,paths,side,!up,cherry);
                if (replacement==null) return MatchControl.motion(hero).submitMove(MoveInput.NONE,now);
                blockedDirection=up;
                up=!up;
            }
            path=replacement;
            at=path.closest(feet);
        }
        if (!up && at==0 && hero.onGround() && feet.distanceToSqr(path.steps.getFirst())<1) {
            if (!cherry && Math.abs(path.steps.getFirst().x)>30) {
                var target=new Vec3(feet.x,feet.y,path.north ? -31.5 : 32.5);
                var below=BlockPos.containing(target).below();
                if (hero.level().isLoaded(below)
                        && !hero.level().getBlockState(below).getCollisionShape(hero.level(),below).isEmpty()) {
                    detour=target;
                    detourUntil=now+35;
                }
            }
            path=null;
            onSpan=false;
            blockedDirection=null;
            retryAt=now+20;
            return false;
        }
        steer(hero,path.target(feet,at,up),now);
        return true;
    }

    private static Path entrance(ServerPlayer hero,AiObservation view,List<Path> paths,int side,int slot,boolean requireWing) {
        var grid=AiArenaNavGrid.active();
        Path best=null;
        double cost=Double.MAX_VALUE;
        for (var option:paths) {
            if (option.side!=side || requireWing && option.north!=(slot==0) || !option.clear(hero.level(),0,option.steps.size()-1)) continue;
            var foot=option.steps.getFirst();
            double d=grid==null ? hero.position().distanceTo(foot) : grid.estimateWalkDistance(hero.position(),foot,view);
            if (option.north!=(slot==0)) d+=15;
            if (d<cost) { best=option; cost=d; }
        }
        return best;
    }

    private Path join(ServerPlayer hero,List<Path> paths,int side,boolean up,boolean cherry) {
        var feet=hero.position();
        Path best=null;
        double cost=Double.MAX_VALUE;
        for (var option:paths) {
            int at=option.closest(feet);
            double d=option.steps.get(at).distanceToSqr(feet);
            boolean court=feet.distanceToSqr(option.steps.getLast())<=42.25;
            if (!court && d>3.5 || !option.clear(hero.level(),at,up?option.steps.size()-1:0)) continue;
            if (option.side!=side) d+=80;
            if (!cherry && !up && Math.abs(option.steps.getFirst().x)>30) d+=12;
            if (option!=path) d+=1;
            if (d<cost) { best=option; cost=d; }
        }
        // Fallback for elevated heroes pushed onto an altar edge or standing on a sky camp terrace
        // slightly outside the tight 3.5 sq-block centerline tolerance so they never become stranded.
        if (best==null && feet.y>=88.0) {
            for (var option:paths) {
                int at=option.closest(feet);
                var step=option.steps.get(at);
                double d=step.distanceToSqr(feet);
                if (Math.abs(step.y-feet.y)>3.5 || d>22*22
                        || !option.clear(hero.level(),at,up?option.steps.size()-1:0)) continue;
                if (option.side!=side) d+=80;
                if (!cherry && !up && Math.abs(option.steps.getFirst().x)>30) d+=12;
                if (d<cost) { best=option; cost=d; }
            }
        }
        return best;
    }

    /** If a ground-fighting AI accidentally climbs onto the lower steps of a sky staircase,
     * steer it directly back off the stair foot so it never spins in circles on the first flight. */
    public boolean recoverFromStair(ServerPlayer hero, boolean cherry, long now) {
        if (onSpan) return false;
        var feet = hero.position();
        if (feet.y < 81.4 || feet.y >= 93.5) return false;
        var below = BlockPos.containing(feet.add(0, -0.05, 0));
        var atFeet = BlockPos.containing(feet);
        if (!RealmTerrain.supports(hero.level(), below) && !RealmTerrain.supports(hero.level(), atFeet)) return false;
        var paths = trialPaths != null ? trialPaths : cherry ? GARDEN : CITY;
        Vec3 nearestFoot = null;
        double best = Double.MAX_VALUE;
        for (var option : paths) {
            var foot = option.steps.getFirst();
            double d = foot.distanceToSqr(feet);
            if (d < best) { best = d; nearestFoot = foot; }
        }
        if (nearestFoot == null || best > 22 * 22) return false;
        steer(hero, nearestFoot, now);
        return true;
    }

    public static void steer(ServerPlayer hero,Vec3 goal,long now) {
        var d=goal.subtract(hero.position());
        double horiz = d.horizontalDistance();
        float speed = horiz < 0.2 ? 0f : horiz < 1.2 ? (float) Math.max(0.45, horiz * 0.8) : 1.0f;
        boolean sprint = speed >= 0.85f && horiz > 2.2 && Math.abs(d.y) <= 1.5;
        float yaw=(float)Math.toDegrees(Math.atan2(-d.x,d.z));
        if (speed>=.16) turn(hero,yaw,now);
        MatchControl.motion(hero).submitNavigation(new MoveInput(speed<.16?0:speed,0,false,sprint,false),yaw,now);
    }
}
