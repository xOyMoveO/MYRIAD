package com.myriad.game.realm;

import net.minecraft.server.level.ServerPlayer;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.network.payload.SkyBattlePayload;
import com.myriad.network.payload.SkyBattlePayload.Action;
import com.myriad.network.payload.SkyBattlePayload.SkyAction;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.SkyEncounter.*;

/** Isolated sky objective policy. Decisions use only the same public frame and private affordance as the HUD.
 * Never search the level for a carrier, challenger or hidden enemy.
 */
public final class SkyPilot {
    public record Choice(Vec3 goal,Action press) {}
    private final SkyPolicy policy=new SkyPolicy();
    private final SkyRouteAI route=new SkyRouteAI();
    private int contested;
    private long resumeAt;

    public Choice choose(Vec3 feet,SkyBattlePayload frame,long now) {
        if (frame==null || now<resumeAt) return null;
        var map=layout(frame.cherry());
        var center=map.center();
        var relative=feet.subtract(center);
        // Hand back to normal navigation on a different floor and outside the open court.
        if (relative.y<-.3 || relative.y>2 || relative.horizontalDistanceSqr()>42.25) {
            contested=0;
            return null;
        }
        var offered=frame.action();
        if (offered==Action.CANCEL && frame.progress()==0) {
            if (++contested>=20) {
                // Release a stalled channel so normal combat can drive the challenger away.
                contested=0;
                resumeAt=now+60;
                return new Choice(feet,Action.CANCEL);
            }
        } else contested=0;
        return switch (frame.phase()) {
            case RINGS -> {
                Vec3 best=null;
                int[] counts={frame.west(),frame.east(),frame.north()};
                for (int i=0;i<3;i++) {
                    if (counts[i]<=0) continue;
                    var anchor=map.anchors().get(i);
                    if (best==null || feet.distanceToSqr(anchor)<feet.distanceToSqr(best)) best=anchor;
                }
                boolean canHit=offered==Action.WEST || offered==Action.EAST || offered==Action.NORTH;
                yield best==null?null:new Choice(best,canHit?offered:Action.NONE);
            }
            case WARDEN -> {
                var threat=frame.attack()<0 ? null : Attack.values()[frame.attack()];
                double side=relative.x<0 ? -1 : 1;
                Vec3 retreat=switch(threat) {
                    case PRESSURE -> center.add(side*5.6,0,0);
                    case BEAM -> center.add(side*2,0,0);
                    case SWEEP -> center.add(0,0,-1.8);
                    case SHOCK -> center;
                    case null -> center;
                };
                yield new Choice(retreat,offered==Action.WARDEN ? offered : Action.NONE);
            }
            case CORE -> new Choice(center,offered==Action.CLAIM ? offered : Action.NONE);
            default -> null;
        };
    }

    public boolean tick(ServerPlayer hero,SkyBattlePayload frame,long now) {
        if (frame==null || frame.phase()==Phase.SEALED || frame.phase()==Phase.FINISHED) return false;
        if (frame.cherry() && route.clearStairFoot(hero,now)) return true;
        if (!route.onSpan() && hero.getY()<86 && (frame.phase()==Phase.SPENT
                || frame.friendly() && !frame.carrier() && frame.phase().ordinal()>=Phase.HELD.ordinal())) return false;
        long start=System.nanoTime();
        try {
            var view=policy.observe(hero,now);
            if (view==null || view.self().rooted() || view.self().dashing()) return false;
            return guide(hero,frame,view,now);
        } finally {
            AiSchedulerBudget.recordSpend(now,System.nanoTime()-start);
        }
    }

    private static void press(ServerPlayer hero,SkyBattlePayload frame,Action action) {
        if (action!=Action.NONE && action==frame.action())
            SkyBattle.request(hero,new SkyAction(frame.session(),frame.tick(),action));
    }

    private boolean guide(ServerPlayer hero,SkyBattlePayload frame,AiObservation view,long now) {
        var map=layout(frame.cherry());
        var feet=hero.position();
        if (frame.action()==Action.EXIT || frame.action()==Action.DESCEND) {
            press(hero,frame,frame.action());
            return true;
        }
        boolean contest=switch (frame.phase()) {
            case RINGS, WARDEN, CORE -> !policy.withdraw();
            default -> false;
        };
        if (frame.action()==Action.STONE && contest && !policy.easy()) press(hero,frame,Action.STONE);
        if (frame.action()==Action.RESTART && !policy.easy()) press(hero,frame,Action.RESTART);
        if (frame.action()==Action.TRANSFER && policy.hard() && hero.getHealth()<hero.getMaxHealth()*.3f
                && view.allies().stream().anyMatch(a->a.alive() && a.health()>a.maxHealth()*.6f
                        && a.pos().distanceToSqr(feet)<=9)) press(hero,frame,Action.TRANSFER);

        var relative=feet.subtract(map.center());
        boolean inside=relative.y>=-.3 && relative.y<=2 && relative.horizontalDistanceSqr()<=42.25;
        if (contest && inside) {
            var decision=choose(feet,frame,now);
            if (decision==null) return false;
            if (policy.hard() && policy.slot()==1 && frame.phase()==Phase.RINGS && frame.north()>0)
                decision=new Choice(map.anchors().get(2),frame.action()==Action.NORTH ? Action.NORTH : Action.NONE);
            if (frame.phase()==Phase.CORE && policy.slot()>0
                    && view.visibleEnemies().stream().anyMatch(e->e.pos().distanceToSqr(map.center())<64)) {
                // The second climber screens a visible challenger using normal combat.
                press(hero,frame,Action.CANCEL);
                return false;
            }
            press(hero,frame,decision.press());
            if (decision.press()==Action.CANCEL) {
                // Two identical controllers must not release and resume their channels in lockstep.
                resumeAt+=Math.floorMod(hero.getUUID().hashCode(),100);
            }
            SkyRouteAI.steer(hero,decision.goal(),now);
            return true;
        }
        if (frame.phase()!=Phase.CORE || !inside) contested=0;
        if (!contest && frame.action()==Action.CANCEL) press(hero,frame,Action.CANCEL);
        if (route.travel(hero,view,frame.cherry(),contest,policy.slot(),now)) return true;
        if (contest) return false;
        if (frame.carrier() && frame.phase()==Phase.HELD) {
            switch (frame.action()) {
                case SPRING,FORGE,MID -> press(hero,frame,frame.action());
                default -> {
                    Vec3 target=map.site(Site.MID);
                    if (!policy.withdraw() && !policy.easy()) {
                        for (var point:map.sites())
                            if (point.distanceToSqr(feet)<target.distanceToSqr(feet)) target=point;
                    }
                    route.ground(hero,view,target,now);
                }
            }
            return true;
        }
        if (!frame.friendly() && (frame.phase()==Phase.WARNING || frame.phase()==Phase.FORTRESS)
                && !policy.easy() && !policy.withdraw() && frame.site()>=0) {
            var point=map.site(Site.values()[frame.site()]);
            if (frame.action()==Action.COUNTER) press(hero,frame,Action.COUNTER);
            else route.ground(hero,view,point,now);
            return true;
        }
        return false;
    }
}
