package com.myriad.game.realm.worlds;

import net.minecraft.server.level.ServerPlayer;
import com.myriad.game.ai.MatchControl;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiNavigator;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.realm.SkyPolicy;
import com.myriad.game.realm.SkyRouteAI;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Scene-independent navigation. Use only the viewer's published interaction, never scene
 * internals or other seats' hints. The scene owns revalidation and resolves simultaneous input. */
final class TrialPilot {
    private final SkyPolicy policy=new SkyPolicy();
    private SkyRouteAI route;
    private List<Vec3> local=List.of();
    private int cursor;
    private Vec3 target;
    private long refresh;
    private long nextPress;
    private long arrived = -1, settledAt, defendUntil;
    private Vec3 anchor;

    // Only use the seat's own movements and public prompt. A static affordance is not a
    // permanent order to abandon the lane. Give a full rotation to channel and contest,
    // then walk back along the approach and stay available for the next wave.
    private boolean returnToLane(Vec3 feet, boolean deck, boolean aboard, String key, long now) {
        if (feet.y < 86 && heroOnGroundRoute()) {
            if (arrived >= 0) defendUntil = Math.max(defendUntil, now + 1200);
            arrived = -1;
            anchor = null;
        }
        if (aboard) return false;
        if (deck && arrived < 0) arrived = now;
        if (deck && (anchor == null || anchor.distanceToSqr(feet) > 4)) {
            anchor = feet;
            settledAt = now;
        }
        if (now < defendUntil) return true;
        if (!deck || key.endsWith(".channel") || key.equals("whale.summon")) return false;
        if (now - arrived >= 1200 || now - settledAt >= 240
                || key.equals("whale.shoal") || key.equals("whale.dive")) {
            defendUntil = now + 1600;
            return true;
        }
        return false;
    }

    private boolean heroOnGroundRoute() { return route==null || !route.onSpan(); }

    boolean tick(ServerPlayer hero,RealmTrial trial,long now) {
        if (trial.site().cherry() && route!=null && route.clearStairFoot(hero,now)) return true;
        var hint=trial.hint(hero.getUUID());
        if (hint==null && hero.getY()<86 && (route==null || !route.onSpan())) return false;
        long started=System.nanoTime();
        try {
            var view=policy.observe(hero,now);
            if (view==null || view.self().rooted() || view.self().dashing()) return false;
            var site=trial.site();
            if (route==null) {
                var paths=new ArrayList<List<Vec3>>();
                for (boolean west:new boolean[]{true,false}) {
                    paths.add(TrialGround.route(site.cherry(),west,true));
                    if (!site.cherry()) paths.add(TrialGround.route(false,west,false));
                }
                route=new SkyRouteAI(site.cherry(),paths);
            }
            var feet=hero.position();
            var center=site.center();
            boolean deck=onDeck(feet,center);
            boolean aboard=trial.seated(hero.getUUID());
            var key=hint==null ? "" : hint.key();
            boolean lane=returnToLane(feet,deck,aboard,key,now) || policy.withdraw();
            // A first-world preview is public well before the movement becomes usable. Keep
            // two seats in lane and let one scout start at most one approach duration early.
            if (key.startsWith("arrival.") && !key.equals("arrival.return")
                    && (hint.remaining() > (site.cherry()?720:400) || policy.slot()>0)) lane=true;
            // Home is a direction to resume the lane, not a new objective at the court centre.
            if (key.equals("convergence.home")) lane=true;
            // The normal A* return assumes there is a floor beneath the actor. On a
            // reversed surface use the same crouch + interaction and swept transfer as a player.
            if (lane && deck && key.startsWith("inversion.") && hero.isNoGravity()) {
                MatchControl.motion(hero).submitMove(new MoveInput(0,0,false,false,true),now);
                if (key.equals("inversion.descend") && hint.actionable() && now>=nextPress) {
                    RealmTrial.request(hero,site.session(),trial.tick());
                    nextPress=now+8;
                }
                return true;
            }
            if (deck && key.startsWith("tree.") && feet.y>=center.y+3.6
                    && Math.abs(feet.z-center.z+6)<=1.8 && !aboard) {
                // Navigation projected on X/Z alone cannot tell the two decks from the floor.
                // Follow the public lift posts on our current level and descend before retreat.
                boolean crown=feet.y>=center.y+9.4;
                var station=center.add(feet.x<center.x ? -7 : 7,crown ? 10 : 4,-6);
                if (crown && !lane && (key.equals("tree.pierce") || key.equals("tree.flower_crown"))
                        && !hint.actionable()) {
                    SkyRouteAI.steer(hero,hint.point(),now);
                    return true;
                }
                if (lane || key.equals("tree.lower") || key.equals("tree.lift") || hint.point().y<feet.y-2) {
                    if (station.distanceToSqr(feet)>1) {
                        SkyRouteAI.steer(hero,station,now);
                    } else {
                        MatchControl.motion(hero).submitMove(new MoveInput(0,0,false,false,lane),now);
                        if (hint.actionable() && now>=nextPress
                                && (key.equals("tree.lower") || key.equals("tree.lift"))) {
                            RealmTrial.request(hero,site.session(),trial.tick());
                            nextPress=now+10;
                        }
                    }
                    return true;
                }
            }
            // Do not undo the outgoing team's own work or disembark a moving service on
            // its first frame. Remain available to contest the exit after the warning.
            if (lane && hint!=null && hint.actionable() && now>=nextPress
                    && (key.equals("arrival.return") || key.equals("convergence.return") || key.equals("gate.return") || key.equals("market.return"))) {
                RealmTrial.request(hero,site.session(),trial.tick());
                nextPress=now+8;
                return true;
            }
            boolean hold = key.equals("inversion.flip") || key.equals("whale.brace") || key.equals("gate.detrain") && !policy.withdraw();
            if (!hold && hint!=null && hint.actionable() && now>=nextPress && (!lane || aboard)) {
                RealmTrial.request(hero,site.session(),trial.tick());
                nextPress=now+(policy.easy()?12:policy.hard()?4:7);
                return true;
            }
            // A vehicle owns motion between prompts. Do not walk off its moving deck.
            if (aboard) return true;
            boolean retreat=lane || hint==null || hint.point()==null;
            if (!deck && !aboard && feet.y<86 && now<defendUntil && !route.onSpan()) return false;
            if (!retreat && key.equals("whale.brace") && deck)
                return move(hero,view,center,center,now);
            if (deck && !retreat && "whale.shelter".equals(hint.key())) {
                MatchControl.motion(hero).submitMove(new MoveInput(0,0,false,false,true),now);
                return true;
            }
            if (deck && !retreat && "whale.bite".equals(hint.key())) return move(hero,view,center,center,now);
            if (deck) {
                if (!retreat && onDeck(hint.point(),center)) {
                    if (policy.slot()>0 && view.visibleEnemies().stream()
                            .anyMatch(e->e.pos().distanceToSqr(feet)<36)) return false;
                    if (hint.key().startsWith("whale.") && (feet.y>center.y+.4 || hint.point().y>center.y+.4))
                        return swim(hero,hint.point(),now);
                    if (hint.key().startsWith("inversion.") && feet.y>center.y+2) {
                        SkyRouteAI.steer(hero,hint.point(),now);
                        return true;
                    }
                    return move(hero,view,center,hint.point(),now);
                }
                // Return to the aisle before reversing the approach. A straight diagonal
                // across the edge of the platform could bypass collision at the corner.
                if (Math.abs(feet.z-center.z)>.55) return move(hero,view,center,center,now);
            }
            local=List.of();
            target=null;
            boolean up=!retreat && onDeck(hint.point(),center);
            if (route.travel(hero,view,site.cherry(),up,policy.slot(),now)) return true;
            if (!retreat && !up && hint.point().y<86 && feet.y<86) {
                route.ground(hero,view,hint.point(),now);
                return true;
            }
            return false;
        } finally {
            AiSchedulerBudget.recordSpend(now,System.nanoTime()-started);
        }
    }

    private static boolean swim(ServerPlayer hero,Vec3 goal,long now) {
        var d=goal.subtract(hero.position());
        float yaw=(float)Math.toDegrees(Math.atan2(-d.x,d.z));
        var input=new MoveInput(d.horizontalDistanceSqr()>.25?1:0,0,d.y>.35,false,d.y<-.35);
        MatchControl.motion(hero).submitNavigation(input,yaw,now);
        return true;
    }

    private static boolean onDeck(Vec3 p,Vec3 center) {
        return Math.abs(p.x-center.x)<=10.4 && Math.abs(p.z-center.z)<=10.4
                && p.y>=center.y-.3 && p.y<center.y+16;
    }

    private boolean move(ServerPlayer hero,AiObservation view,Vec3 center,Vec3 goal,long now) {
        var feet=hero.position();
        if (target==null || target.distanceToSqr(goal)>1 || now>=refresh) {
            if (!AiSchedulerBudget.tryConsumeAStarSlot(now)) return true;
            target=goal;
            refresh=now+16;
            local=AiNavigator.planLocalAStar(hero.level(),feet,goal,view,true,96);
            cursor=0;
        }
        while (cursor<local.size() && local.get(cursor).subtract(feet).horizontalDistanceSqr()<.22) cursor++;
        var step=cursor<local.size() ? local.get(cursor) : goal;
        var pos=BlockPos.containing(step);
        if (!onDeck(step,center) || step.subtract(feet).horizontalDistanceSqr()>6.25
                || !hero.level().isLoaded(pos) || hero.level().isEmptyBlock(pos.below())) {
            refresh=now;
            return true;
        }
        var delta=step.subtract(feet);
        if (hero.onGround() && delta.y > .52 && delta.y <= 1.15 && delta.horizontalDistanceSqr() <= 2.25
                && hero.level().noBlockCollision(hero,hero.getBoundingBox().move(0,1.0,0),true)
                && hero.level().noBlockCollision(hero,hero.getBoundingBox().move(delta),true)) {
            var yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
            MatchControl.motion(hero).submitNavigation(new MoveInput(1,0,true,false,false),yaw,now);
        } else SkyRouteAI.steer(hero,step,now);
        return true;
    }
}
