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
    private Site chosenDeploy;
    private long deployChoiceUntil;
    private final long[] padCooldown = new long[3];
    private int activePad = -1;
    private long padArrivedAt = Long.MIN_VALUE;
    private long campPatrolStartedAt = Long.MIN_VALUE;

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
        if (frame==null || frame.phase()==Phase.FINISHED) return false;
        if (route.clearStairFoot(hero,frame.cherry(),now)) return true;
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
        // Awakened Sky City: step out of Giant Statue Judgement Sweep circles and attune conduits when adjacent.
        if (SkyAwakening.unpackEnabled(frame.awakening())) {
            if (frame.action()==Action.STATUE && !policy.easy()) {
                press(hero,frame,Action.STATUE);
                return true;
            }
            if (SkyAwakening.unpackStatueState(frame.awakening())==SkyAwakening.StatueState.JUDGEMENT_WARN) {
                var zones=SkyAwakening.strikeZones(frame.cherry(),
                        SkyAwakening.unpackNorth(frame.awakening()),
                        SkyAwakening.unpackStatuePattern(frame.awakening()));
                double r2=(SkyAwakening.STATUE_STRIKE_RADIUS+0.5)*(SkyAwakening.STATUE_STRIKE_RADIUS+0.5);
                for (var z : zones) {
                    var d=feet.subtract(z);
                    if (Math.abs(d.y)<=2.2 && d.horizontalDistanceSqr()<=r2) {
                        var away=d.horizontalDistanceSqr()>0.04 ? d.multiply(1,0,1).normalize() : new Vec3(1,0,0);
                        SkyRouteAI.steer(hero,z.add(away.scale(SkyAwakening.STATUE_STRIKE_RADIUS+1.5)),now);
                        return true;
                    }
                }
            }
        }
        boolean contest=switch (frame.phase()) {
            case RINGS, WARDEN, CORE -> !policy.withdraw();
            default -> false;
        };
        // During SEALED / SPENT (outside Warden/Core contests), allow one healthy non-support seat
        // per team to climb up and clear friendly-wing elevated sky camps, then return to ground.
        if (frame.phase()==Phase.SEALED || frame.phase()==Phase.SPENT) {
            if (!route.onSpan() && hero.getY()<86) {
                if (route.recoverFromStair(hero,frame.cherry(),now)) return true;
            }
            return guideSkyCamp(hero,frame,view,now);
        }
        activePad=-1;
        padArrivedAt=Long.MIN_VALUE;
        campPatrolStartedAt=Long.MIN_VALUE;
        if (!route.onSpan() && hero.getY()<86 && frame.friendly() && !frame.carrier()
                && frame.phase().ordinal()>=Phase.HELD.ordinal()) {
            return route.recoverFromStair(hero,frame.cherry(),now);
        }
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
        if (frame.cherry() && exitCherryTerrace(hero,now)) return true;
        if (route.travel(hero,view,frame.cherry(),contest,policy.slot(),now)) return true;
        if (contest) return false;
        if (frame.carrier() && frame.phase()==Phase.HELD) {
            switch (frame.action()) {
                case SPRING,FORGE,MID -> {
                    press(hero,frame,frame.action());
                    return true;
                }
                default -> {
                    // Fight back or kite briefly if an enemy closes in while plenty of hold time remains.
                    if (frame.remaining()>240 && view.visibleEnemies().stream()
                            .anyMatch(e->e.pos().distanceToSqr(feet)<=49.0)) {
                        return false;
                    }
                    Vec3 target=chooseDeploySite(map,view,feet,now);
                    route.ground(hero,view,target,now);
                    return true;
                }
            }
        }
        chosenDeploy=null;
        if (!frame.friendly() && (frame.phase()==Phase.WARNING || frame.phase()==Phase.FORTRESS)
                && !policy.easy() && !policy.withdraw() && frame.site()>=0) {
            var point=map.site(Site.values()[frame.site()]);
            if (frame.action()==Action.COUNTER) press(hero,frame,Action.COUNTER);
            else route.ground(hero,view,point,now);
            return true;
        }
        return route.recoverFromStair(hero,frame.cherry(),now);
    }

    /** Pick a dynamic deployment site based on enemy pressure, allied push and distance rather than one fixed path. */
    private Vec3 chooseDeploySite(Layout map, AiObservation view, Vec3 feet, long now) {
        if (policy.easy()) return map.site(Site.MID);
        if (chosenDeploy != null && now < deployChoiceUntil) {
            Vec3 current = map.site(chosenDeploy);
            long threats = view.visibleEnemies().stream().filter(e -> e.pos().distanceToSqr(current) <= 14 * 14).count();
            if (threats == 0) return current;
        }
        Site best = Site.MID;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (var site : Site.values()) {
            Vec3 point = map.site(site);
            double dist = feet.distanceTo(point);
            long enemiesNear = view.visibleEnemies().stream().filter(e -> e.pos().distanceToSqr(point) <= 16 * 16).count();
            long alliesNear = view.allies().stream().filter(a -> a.alive() && a.pos().distanceToSqr(point) <= 18 * 18).count();
            long friendlyMinions = view.objectives().stream()
                    .filter(o -> o.isMinion() && o.faction() == view.self().faction()
                            && o.pos().distanceToSqr(point) <= 22 * 22).count();
            double score = -dist * 0.45 - enemiesNear * 28.0 + alliesNear * 8.0 + Math.min(4, friendlyMinions) * 4.0;
            if (site == Site.MID) score += 5.0;
            if (score > bestScore) {
                bestScore = score;
                best = site;
            }
        }
        chosenDeploy = best;
        deployChoiceUntil = now + 60;
        return map.site(best);
    }

    private static Vec3 skyCampPad(boolean cherry, int side, int slot) {
        if (cherry) return SkyGarden.campPad(side, Math.clamp(slot, 0, 2));
        return new Vec3(side * 30 + .5, slot == 0 ? 95 : 94, slot == 0 ? -27.5 : 29.5);
    }

    /** Opportunistically climb to and farm public friendly-wing sky camp pads during SEALED/SPENT
     * without peeking through fog of war, then walk cleanly back to the ground arena. */
    private boolean guideSkyCamp(ServerPlayer hero, SkyBattlePayload frame, AiObservation view, long now) {
        var feet = hero.position();
        int side = view.self().faction() == com.myriad.game.Faction.GUARDIAN ? -1 : 1;
        int padCount = frame.cherry() ? 3 : 2;
        boolean baseDanger = view.objectives().stream().anyMatch(o -> !o.isMinion()
                && o.faction() == view.self().faction() && o.hpRatio() < 0.35f)
                || view.visibleEnemies().stream().anyMatch(e -> e.pos().distanceToSqr(feet) <= 13 * 13);
        boolean healthy = !policy.withdraw() && hero.getHealth() >= hero.getMaxHealth() * (activePad >= 0 ? 0.38f : 0.60f);
        boolean eligible = policy.campLeader() && !policy.easy()
                && frame.tick() >= RealmClock.Stage.ARRIVAL.tick + 200
                && healthy && !baseDanger;

        // Abort patrol if injured, threatened, or timed out (30s cap per sky patrol).
        if (!eligible || (activePad >= 0 && campPatrolStartedAt != Long.MIN_VALUE && now - campPatrolStartedAt > 600)) {
            if (activePad >= 0 && activePad < padCooldown.length) padCooldown[activePad] = now + 900;
            activePad = -1;
            padArrivedAt = Long.MIN_VALUE;
            campPatrolStartedAt = Long.MIN_VALUE;
            return descendFromSky(hero, frame, view, now);
        }

        // Select an unvisited public sky camp pad on our own wing (preferring any already team-visible alive sky camp).
        if (activePad < 0 || activePad >= padCount || now < padCooldown[activePad]) {
            int picked = -1;
            double bestDist = Double.MAX_VALUE;
            for (int i = 0; i < padCount; i++) {
                if (now < padCooldown[i]) continue;
                Vec3 pad = skyCampPad(frame.cherry(), side, i);
                double d = feet.distanceToSqr(pad);
                for (var c : view.camps()) {
                    if (c.alive() && c.pos().y >= 90.0 && c.pos().distanceToSqr(pad) <= 10 * 10) {
                        d *= 0.25;
                        break;
                    }
                }
                if (d < bestDist) { bestDist = d; picked = i; }
            }
            if (picked < 0) {
                campPatrolStartedAt = Long.MIN_VALUE;
                return descendFromSky(hero, frame, view, now);
            }
            activePad = picked;
            padArrivedAt = Long.MIN_VALUE;
            if (campPatrolStartedAt == Long.MIN_VALUE) campPatrolStartedAt = now;
        }

        Vec3 pad = skyCampPad(frame.cherry(), side, activePad);
        // The two Cloudforge camps are separated by open air. Re-enter from the correct stairs.
        if (!frame.cherry() && feet.y >= 86 && Math.abs(feet.z - pad.z) > 8) {
            return descendFromSky(hero, frame, view, now);
        }
        // Climb up from ground using surveyed SkyRouteAI stairs/bridges.
        if (feet.y < (frame.cherry() ? 101.0 : 92.5)) {
            return route.climbToCamp(hero, view, frame.cherry(), activePad, now);
        }

        // Elevated on the sky floor: check if a real team-visible alive sky camp is right here.
        AiObservation.CampView visibleMob = null;
        double mobDist = Double.MAX_VALUE;
        for (var c : view.camps()) {
            if (!c.alive() || c.pos().y < 90.0 || Math.abs(c.pos().y - feet.y) > 4.0) continue;
            double d = c.pos().distanceToSqr(pad);
            if (d <= 10 * 10 && d < mobDist) { mobDist = d; visibleMob = c; }
        }
        if (visibleMob != null) {
            padArrivedAt = Long.MIN_VALUE;
            // Close inside real attack reach (melee 2.6, ranged 5.0) before handing off to normal combat.
            double engage = view.self().role().isRanged() ? 5.0 : 2.6;
            if (feet.distanceToSqr(visibleMob.pos()) <= engage * engage) return false;
            return steerAcrossSky(hero, view, frame.cherry(), visibleMob.pos(), now);
        }

        // Walk cleanly onto the public sky camp pad to scout it with real line-of-sight vision.
        if (feet.distanceToSqr(pad) > 2.8 * 2.8) {
            return steerAcrossSky(hero, view, frame.cherry(), pad, now);
        }
        if (padArrivedAt == Long.MIN_VALUE) padArrivedAt = now;
        // Wait 18 ticks for delayed perception buffer to confirm the pad is empty, then mark checked and rotate.
        if (now - padArrivedAt < 18) {
            SkyRouteAI.steer(hero, pad, now);
            return true;
        }
        padCooldown[activePad] = now + 1500;
        activePad = -1;
        padArrivedAt = Long.MIN_VALUE;
        return true;
    }

    /** If standing on one of Cherry's offset sky camp terraces (z outside the Z=0.5 bridge),
     * first align laterally to that terrace's 3-wide doorway center x=pad.x, then walk through to Z=0.5. */
    private static boolean exitCherryTerrace(ServerPlayer hero, long now) {
        var feet = hero.position();
        if (feet.y < 101.0 || Math.abs(feet.z - 0.5) <= 1.35 || Math.abs(feet.z - 0.5) > 9.5
                || Math.abs(feet.x) < 10.0 || Math.abs(feet.x) > 31.0) return false;
        int wing = feet.x < 0 ? -1 : 1;
        boolean southTerrace = feet.z < 0.5;
        Vec3 bestPad = null;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            Vec3 p = SkyGarden.campPad(wing, i);
            if ((p.z < 0.5) != southTerrace) continue;
            double d = Math.abs(feet.x - p.x);
            if (d < best) { best = d; bestPad = p; }
        }
        // The upper stair runs alongside the terraces. Only steer off an actual 5x5 pad or its neck.
        if (bestPad == null || best > 2.5 || Math.abs(feet.z - .5) > 7.5) return false;
        // Step 1: move laterally inside the terrace to line up with the open doorway center (x=bestPad.x).
        if (Math.abs(feet.x - bestPad.x) > 0.55) {
            double safeZ = southTerrace ? Math.min(feet.z, -2.6) : Math.max(feet.z, 3.6);
            SkyRouteAI.steer(hero, new Vec3(bestPad.x, 103.0, safeZ), now);
            return true;
        }
        // Step 2: walk straight through the open doorway onto the Z=0.5 sky bridge.
        SkyRouteAI.steer(hero, new Vec3(bestPad.x, 103.0, 0.5), now);
        return true;
    }

    private boolean steerAcrossSky(ServerPlayer hero, AiObservation view, boolean cherry, Vec3 goal, long now) {
        var feet = hero.position();
        if (cherry) {
            // If currently on the altar or north-south spans (far from Z=0.5), follow the bridge back to Z=0.5 first.
            if (Math.abs(feet.z - 0.5) > 8.5) {
                return route.travel(hero, view, true, false, 0, now);
            }
            // If currently on a different terrace from goal, exit cleanly through that terrace's doorway first.
            boolean onGoalNeckX = Math.abs(feet.x - goal.x) <= 0.55;
            if (!onGoalNeckX && exitCherryTerrace(hero, now)) return true;
            // Walk along the Z=0.5 bridge until dead-center with goal's doorway, then walk into the terrace.
            if (!onGoalNeckX) {
                SkyRouteAI.steer(hero, new Vec3(goal.x, 103.0, 0.5), now);
                return true;
            }
        }
        SkyRouteAI.steer(hero, goal, now);
        return true;
    }

    private boolean descendFromSky(ServerPlayer hero, SkyBattlePayload frame, AiObservation view, long now) {
        var feet = hero.position();
        if (feet.y < 86.0 && !route.onSpan()) return false;
        if (frame.cherry() && exitCherryTerrace(hero, now)) return true;
        return route.travel(hero, view, frame.cherry(), false, policy.slot(), now);
    }
}
