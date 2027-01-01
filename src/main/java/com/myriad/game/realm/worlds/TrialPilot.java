package com.myriad.game.realm.worlds;

import com.myriad.game.ai.AiHeroPlayer;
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

    boolean tick(AiHeroPlayer hero,RealmTrial trial,long now) {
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
            if (hint!=null && hint.actionable() && now>=nextPress && (!policy.withdraw() || aboard)) {
                RealmTrial.request(hero,site.session(),trial.tick());
                nextPress=now+(policy.easy()?12:policy.hard()?4:7);
                return true;
            }
            // A vehicle owns motion between prompts. Do not walk off its moving deck.
            if (aboard) return true;
            boolean retreat=policy.withdraw() || hint==null || hint.point()==null;
            if (deck && !retreat && "whale.shelter".equals(hint.key())) {
                hero.motion().submitMove(new MoveInput(0,0,false,false,true),now);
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

    private static boolean swim(AiHeroPlayer hero,Vec3 goal,long now) {
        var d=goal.subtract(hero.position());
        float yaw=(float)Math.toDegrees(Math.atan2(-d.x,d.z));
        var input=new MoveInput(d.horizontalDistanceSqr()>.25?1:0,0,d.y>.35,false,d.y<-.35);
        hero.motion().submitNavigation(input,yaw,now);
        return true;
    }

    private static boolean onDeck(Vec3 p,Vec3 center) {
        return Math.abs(p.x-center.x)<=10.4 && Math.abs(p.z-center.z)<=10.4
                && p.y>=center.y-.3 && p.y<center.y+16;
    }

    private boolean move(AiHeroPlayer hero,AiObservation view,Vec3 center,Vec3 goal,long now) {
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
        SkyRouteAI.steer(hero,step,now);
        return true;
    }
}
