package com.myriad.game.realm;

import net.minecraft.server.level.ServerPlayer;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.MatchControl;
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
    private static final int STONE_WINDOW_TICKS = 340;
    private static final int STONE_PERIOD_TICKS = 1800;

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
    private Vec3 glideGoal;
    private long glideDesiredUntil = Long.MIN_VALUE;
    private long riseAt = Long.MIN_VALUE;
    private long windPadRetryAt = Long.MIN_VALUE;
    private int activeStone = -1;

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
        // Active Wind-Wing gliding guidance & airborne fall protection.
        if (guideGlide(hero,frame,view,map,now)) return true;

        // Awakened Sky City: step safely out of Giant Statue Judgement Sweep circles and attune conduits.
        var awaken=SkyAwakeningState.unpack(frame.awakening());
        if (awaken.enabled()) {
            if (frame.action()==Action.STATUE && !policy.easy()) {
                press(hero,frame,Action.STATUE);
                return true;
            }
            if (awaken.statueState()==SkyAwakening.StatueState.JUDGEMENT_WARN) {
                var zones=SkyAwakening.strikeZones(frame.cherry(),awaken.northOpen(),awaken.statuePattern());
                double r2=(SkyAwakening.STATUE_STRIKE_RADIUS+0.5)*(SkyAwakening.STATUE_STRIKE_RADIUS+0.5);
                for (var z : zones) {
                    var d=feet.subtract(z);
                    if (Math.abs(d.y)<=2.2 && d.horizontalDistanceSqr()<=r2) {
                        Vec3 safe=findSafeDodge(hero,z,feet,map.center());
                        SkyRouteAI.steer(hero,safe,now);
                        return true;
                    }
                }
            }
        }

        // Always trigger adjacent Star Stones and Temple Revival in any phase (including SPENT).
        if (frame.action()==Action.STONE && !policy.easy()) {
            press(hero,frame,Action.STONE);
            activeStone=-1;
            return true;
        }
        if (frame.action()==Action.RESTART && !policy.easy()) {
            press(hero,frame,Action.RESTART);
            return true;
        }
        if (frame.action()==Action.TRANSFER && policy.hard() && hero.getHealth()<hero.getMaxHealth()*.3f
                && view.allies().stream().anyMatch(a->a.alive() && a.health()>a.maxHealth()*.6f
                        && a.pos().distanceToSqr(feet)<=9)) press(hero,frame,Action.TRANSFER);

        boolean contest=switch (frame.phase()) {
            case RINGS, WARDEN, CORE -> !policy.withdraw();
            default -> false;
        };
        if (frame.action()==Action.DOCK_LIFT && contest) {
            press(hero,frame,Action.DOCK_LIFT);
            route.resetSpan();
            return true;
        }

        // During a Gravity Tide window, actively light reachable Star Stones to reach 3/4 Seventh Court
        // (and 4/4 for full Revival), dividing targets by seat slot so bots coordinate instead of clumping.
        if (guideStarStone(hero,frame,view,map,awaken,contest,now)) return true;

        // Outside Warden/Core contests (SEALED, SPENT, or non-carrier/non-counter seats during HELD/FORTRESS),
        // allow up to two healthy non-support seats to farm elevated sky camps and glide/return cleanly.
        boolean counterFortress=!frame.friendly() && (frame.phase()==Phase.WARNING || frame.phase()==Phase.FORTRESS)
                && !policy.easy() && !policy.withdraw() && frame.site()>=0;
        boolean skyCampPhase=frame.phase()==Phase.SEALED || frame.phase()==Phase.SPENT
                || (!frame.carrier() && !counterFortress && frame.phase().ordinal()>=Phase.HELD.ordinal());
        if (skyCampPhase) {
            if (!route.onSpan() && feet.y<86) {
                if (route.recoverFromStair(hero,frame.cherry(),now)) return true;
            }
            return guideSkyCamp(hero,frame,view,awaken,now);
        }
        activePad=-1;
        padArrivedAt=Long.MIN_VALUE;
        campPatrolStartedAt=Long.MIN_VALUE;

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
        if (contest && frame.action()==Action.WELL && feet.y<86) {
            press(hero,frame,Action.WELL);
            route.resetSpan();
            return true;
        }
        if (awaken.enabled() && route.steerFromAwakening(hero,frame.cherry(),awaken.northOpen(),now)) return true;
        if (frame.cherry() && exitCherryTerrace(hero,now)) return true;

        // Core carrier or fortress counter-attacker can step onto a nearby wind pad to launch and glide down swiftly.
        if (!contest && feet.y>=92.5 && now>=windPadRetryAt) {
            Vec3 dropGoal = frame.carrier() && frame.phase()==Phase.HELD
                    ? chooseDeploySite(map,view,feet,now)
                    : counterFortress ? map.site(Site.values()[frame.site()]) : null;
            if (dropGoal!=null) {
                if (frame.action()==Action.RISE && launchGlide(hero,frame,dropGoal,now)) return true;
                Vec3 pad = nearestWindPad(map, feet);
                if (pad!=null) {
                    SkyRouteAI.steerGrounded(hero, pad, now);
                    return true;
                }
            }
        }

        if (route.travel(hero,view,frame.cherry(),contest,policy.slot(),now,frame.access())) return true;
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
                            .anyMatch(e->Math.abs(e.pos().y-feet.y)<=5.0 && e.pos().distanceToSqr(feet)<=49.0)) {
                        return false;
                    }
                    Vec3 target=chooseDeploySite(map,view,feet,now);
                    route.ground(hero,view,target,now);
                    return true;
                }
            }
        }
        chosenDeploy=null;
        if (counterFortress) {
            var point=map.site(Site.values()[frame.site()]);
            if (frame.action()==Action.COUNTER) press(hero,frame,Action.COUNTER);
            else route.ground(hero,view,point,now);
            return true;
        }
        return route.recoverFromStair(hero,frame.cherry(),now);
    }

    /** Steer active Wind-Wing glides toward a chosen landing target, avoid anti-air locks, and deploy
     * fall-saving glides whenever airborne with a wind charge. */
    private boolean guideGlide(ServerPlayer hero, SkyBattlePayload frame, AiObservation view, Layout map, long now) {
        var feet = hero.position();
        if (frame.action() == Action.FOLD) {
            Vec3 goal = glideGoal != null ? glideGoal : defaultGlideLanding(map, view, frame, feet);
            Vec3 delta = goal.subtract(feet);
            double horiz = delta.horizontalDistance();
            // Evade anti-air turret lock by banking toward friendly territory or folding early over solid ground.
            if (frame.antiAir() >= 6) {
                Vec3 safe = view.arena().ownFountain() != null ? view.arena().ownFountain() : map.site(Site.MID);
                float safeYaw = (float) Math.toDegrees(Math.atan2(-(safe.x - feet.x), safe.z - feet.z));
                SkyRouteAI.turnOnly(hero, safeYaw, now);
                if (feet.y <= 92.0 && SkyRouteAI.hasSolidSupport(hero.level(), new Vec3(feet.x, Math.min(feet.y, 82.0), feet.z))) {
                    press(hero, frame, Action.FOLD);
                    glideGoal = null;
                }
                return true;
            }
            if (horiz <= 3.2 || feet.y <= goal.y + 1.8) {
                press(hero, frame, Action.FOLD);
                glideGoal = null;
                route.resetSpan();
                return true;
            }
            float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
            SkyRouteAI.turnOnly(hero, yaw, now);
            MatchControl.motion(hero).submitNavigation(new MoveInput(0.6f, 0, false, false, false), yaw, now);
            return true;
        }
        if (frame.action() == Action.GLIDE) {
            boolean waitingPeak = now <= glideDesiredUntil && now < riseAt + 3;
            boolean intentional = now <= glideDesiredUntil && now >= riseAt + 3;
            boolean falling = !hero.onGround() && hero.getDeltaMovement().y < -0.18 && feet.y > 85.0;
            if (waitingPeak) {
                Vec3 goal = glideGoal != null ? glideGoal : defaultGlideLanding(map, view, frame, feet);
                Vec3 delta = goal.subtract(feet);
                float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
                SkyRouteAI.turnOnly(hero, yaw, now);
                return true;
            }
            if (intentional || falling) {
                Vec3 goal = glideGoal != null ? glideGoal : defaultGlideLanding(map, view, frame, feet);
                glideGoal = goal;
                Vec3 delta = goal.subtract(feet);
                float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
                SkyRouteAI.turnOnly(hero, yaw, now);
                press(hero, frame, Action.GLIDE);
                glideDesiredUntil = Long.MIN_VALUE;
                return true;
            }
        }
        if (hero.onGround() && now > glideDesiredUntil) {
            glideGoal = null;
        }
        return false;
    }

    private boolean launchGlide(ServerPlayer hero, SkyBattlePayload frame, Vec3 target, long now) {
        if (frame.action() != Action.RISE) return false;
        glideGoal = target;
        riseAt = now;
        glideDesiredUntil = now + 45;
        windPadRetryAt = now + SkyWind.RECHARGE + 15;
        Vec3 delta = target.subtract(hero.position());
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        SkyRouteAI.turnOnly(hero, yaw, now);
        press(hero, frame, Action.RISE);
        route.resetSpan();
        return true;
    }

    private static Vec3 nearestWindPad(Layout map, Vec3 feet) {
        for (var pad : map.stations()) {
            if (Math.abs(feet.y - pad.y) <= 1.2 && feet.distanceToSqr(pad) <= 30.0 && feet.distanceToSqr(pad) > 0.64) {
                return pad;
            }
        }
        return null;
    }

    private Vec3 defaultGlideLanding(Layout map, AiObservation view, SkyBattlePayload frame, Vec3 feet) {
        if (frame.carrier() && frame.phase() == Phase.HELD) return chooseDeploySite(map, view, feet, frame.tick());
        if (!frame.friendly() && (frame.phase() == Phase.WARNING || frame.phase() == Phase.FORTRESS) && frame.site() >= 0) {
            return map.site(Site.values()[frame.site()]);
        }
        Vec3 mid = map.site(Site.MID);
        Vec3 home = view.arena().ownFountain();
        if (home != null) {
            Vec3 towardHome = home.subtract(mid).multiply(1, 0, 1);
            if (towardHome.lengthSqr() > 1.0) {
                return mid.add(towardHome.normalize().scale(8.0));
            }
        }
        return mid;
    }

    private static Vec3 findSafeDodge(ServerPlayer hero, Vec3 hazard, Vec3 feet, Vec3 fallback) {
        var d = feet.subtract(hazard);
        Vec3 baseAway = d.horizontalDistanceSqr() > 0.04 ? d.multiply(1, 0, 1).normalize() : new Vec3(1, 0, 0);
        double dist = SkyAwakening.STATUE_STRIKE_RADIUS + 1.5;
        double[] angles = {0, 0.7, -0.7, 1.4, -1.4, Math.PI};
        for (double a : angles) {
            double cos = Math.cos(a), sin = Math.sin(a);
            Vec3 dir = new Vec3(baseAway.x * cos - baseAway.z * sin, 0, baseAway.x * sin + baseAway.z * cos);
            Vec3 cand = hazard.add(dir.scale(dist));
            cand = new Vec3(cand.x, feet.y, cand.z);
            if (SkyRouteAI.hasSolidSupport(hero.level(), cand)) return cand;
        }
        return fallback;
    }

    private static boolean inStoneWindow(long tick) {
        return tick >= AWAKEN && (tick - AWAKEN) % STONE_PERIOD_TICKS < STONE_WINDOW_TICKS;
    }

    /** Actively seek and light unlit Star Stones during Gravity Tide windows so teams reach 3/4 Seventh Court. */
    private boolean guideStarStone(ServerPlayer hero, SkyBattlePayload frame, AiObservation view, Layout map,
                                   SkyAwakeningState awaken, boolean contest, long now) {
        if (!inStoneWindow(frame.tick()) || policy.easy() || policy.withdraw() || frame.carrier()
                || frame.action() == Action.CANCEL) {
            activeStone = -1;
            return false;
        }
        boolean needCourt = !frame.opened();
        boolean needRevival = frame.opened() && frame.lit() != 15;
        if (!needCourt && !needRevival) {
            activeStone = -1;
            return false;
        }
        var feet = hero.position();
        // Don't peel off an active Core channel or a close-quarters Warden finish inside the center court
        // unless only one more stone is needed to open the Seventh Court and we're still outside the court.
        boolean inCenter = feet.subtract(map.center()).horizontalDistanceSqr() <= 42.25
                && Math.abs(feet.y - map.center().y) <= 2.2;
        if (inCenter && (frame.phase() == Phase.CORE || frame.phase() == Phase.WARDEN)) {
            activeStone = -1;
            return false;
        }
        int windowLeft = STONE_WINDOW_TICKS - (int) ((frame.tick() - AWAKEN) % STONE_PERIOD_TICKS);
        if (windowLeft < 20) {
            activeStone = -1;
            return false;
        }
        int side = view.self().faction() == Faction.GUARDIAN ? -1 : 1;
        var stones = map.stones();
        int mask = needCourt ? frame.stones() : frame.lit();
        int picked = -1;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < stones.size(); i++) {
            if ((frame.stones() & (1 << i)) != 0) continue;
            if (!needCourt && (mask & (1 << i)) != 0) continue;
            Vec3 st = stones.get(i);
            // Only pursue accessible banks.
            if (!frame.cherry() && !frame.access().bank(st.z < 0)) continue;
            double eta = estimateStoneEta(feet, st, frame.cherry(), frame.access(), side);
            if (eta > windowLeft - 10) continue;
            double score = eta;
            // Spread two bots onto distinct stones on their own side during the same tide window
            // (0/2 on West, 1/3 on East) so teams quickly reach 3/4 Seventh Court without clumping.
            boolean ownSide = (st.x < 0) == (side < 0);
            if (ownSide) score -= 24.0;
            int preferred = frame.cherry()
                    ? (side < 0 ? (policy.slot() == 0 ? 0 : 2) : (policy.slot() == 0 ? 1 : 3))
                    : (side < 0 ? (policy.slot() == 0 ? 0 : 2) : (policy.slot() == 0 ? 1 : 3));
            if (i == preferred) score -= 35.0;
            if (i == activeStone) score -= 20.0;
            if (score < bestScore) {
                bestScore = score;
                picked = i;
            }
        }
        if (picked < 0) {
            activeStone = -1;
            return false;
        }
        activeStone = picked;
        Vec3 target = stones.get(picked);

        // From ground: ride the nearest matching ascent well right up to the sub-island!
        if (feet.y < 86.0) {
            if (frame.action() == Action.WELL) {
                press(hero, frame, Action.WELL);
                route.resetSpan();
                return true;
            }
            if (frame.cherry()) {
                return route.travel(hero, view, true, true, policy.slot(), now, frame.access());
            }
            int bankSlot = target.z < 0 ? 0 : 1;
            return route.climbToCamp(hero, view, false, bankSlot, now, frame.access());
        }

        if (awaken.enabled() && route.steerFromAwakening(hero, frame.cherry(), awaken.northOpen(), now)) return true;
        if (frame.cherry() && exitCherryTerrace(hero, now)) return true;

        // Same sky tier check (use deck threshold Y>=102.2 vs sub-island Y<=96 so sprint-jumps to Y=104.5
        // or gravity-tide hops never flip goUp backwards mid-stride!).
        boolean heroUpper = feet.y >= 102.2;
        boolean targetUpper = target.y >= 101.0;
        if (heroUpper == targetUpper) {
            if (SkyRouteAI.skyLineClear(hero.level(), feet, target) || feet.distanceToSqr(target) <= 25.0) {
                if (feet.distanceToSqr(target) <= 16.0) SkyRouteAI.steerGrounded(hero, target, now);
                else SkyRouteAI.steer(hero, target, now);
                return true;
            }
            // Cloudforge north/south sub-islands are separated by open air; cross via upper span or re-enter.
            if (!frame.cherry() && Math.abs(feet.z - target.z) > 10.0) {
                return route.travel(hero, view, false, !heroUpper, target.z < 0 ? 0 : 1, now, frame.access());
            }
            // On the same upper deck (e.g. around a bridge corner): steer along the main span toward the target.
            if (frame.cherry() && heroUpper) {
                SkyRouteAI.steer(hero, target, now);
                return true;
            }
        }

        // Different sky tier (e.g. Cherry Y=95 garden <-> Y=103 bridge stone, or Cloudforge Y=103 <-> Y=95):
        return route.travel(hero, view, frame.cherry(), targetUpper, target.z < 0 ? 0 : 1, now, frame.access());
    }

    private static double estimateStoneEta(Vec3 feet, Vec3 stone, boolean cherry, SkyAccess access, int side) {
        if (feet.y >= 88.0) {
            double horiz = stone.subtract(feet).horizontalDistance();
            double floorPenalty = Math.abs(stone.y - feet.y) > 2.5 ? 28.0 : 0.0;
            double crossBankPenalty = !cherry && Math.abs(feet.z - stone.z) > 15.0 ? 150.0 : 0.0;
            return horiz / 0.30 + floorPenalty + crossBankPenalty + 10.0;
        }
        // On ground: find nearest matching ascent well on our side (or any well for enemy-side stones).
        double bestWellDist = Double.MAX_VALUE;
        for (var w : access.wells(cherry)) {
            if (cherry) {
                if ((w.foot().x < 0) != (stone.x < 0) && stone.y < 98.0) continue;
            } else {
                if ((w.foot().z < 0) != (stone.z < 0)) continue;
                if ((w.foot().x < 0) != (stone.x < 0)) continue;
            }
            bestWellDist = Math.min(bestWellDist, feet.distanceTo(w.foot()));
        }
        if (bestWellDist == Double.MAX_VALUE) return Double.MAX_VALUE;
        double postWarp = cherry && stone.y > 99.0 ? 95.0 : 16.0;
        return bestWellDist / 0.30 + postWarp;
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

    /** Opportunistically climb to (via ascent well) and farm public friendly-wing sky camp pads
     * without peeking through fog of war, then glide or walk cleanly back to the ground arena. */
    private boolean guideSkyCamp(ServerPlayer hero, SkyBattlePayload frame, AiObservation view,
                                 SkyAwakeningState awaken, long now) {
        var feet = hero.position();
        int side = view.self().faction() == Faction.GUARDIAN ? -1 : 1;
        // Cherry slot 2 (Sentinel/Colossus) only activates from TEMPLE_TICK onward.
        int padCount = frame.cherry() ? (frame.tick() >= SkyAccess.TEMPLE_TICK ? 3 : 2) : 2;
        int campSlot = policy.campSlot();
        boolean twoBanks = frame.cherry() || (frame.access().bank(true) && frame.access().bank(false));
        boolean allowedFarmer = campSlot == 0 || (campSlot == 1 && twoBanks);
        boolean structureDanger = view.objectives().stream().anyMatch(o -> !o.isMinion()
                && o.faction() == view.self().faction() && o.hpRatio() < 0.35f);
        // Only treat same-floor enemies as immediate skirmish interruptions; ground traffic below Y=86
        // must never abort an elevated sky camp clear or put the pad on a long cooldown.
        boolean sameFloorThreat = view.visibleEnemies().stream().anyMatch(e ->
                Math.abs(e.pos().y - feet.y) <= 5.0 && e.pos().distanceToSqr(feet) <= 11 * 11);
        boolean healthy = !policy.withdraw() && hero.getHealth() >= hero.getMaxHealth() * (activePad >= 0 ? 0.32f : 0.52f);
        boolean eligible = allowedFarmer && !policy.easy()
                && frame.tick() >= SkyAccess.FIRST_TICK + 100
                && healthy && !structureDanger;

        // If a same-floor enemy challenges us on the sky bridge/terrace, yield to normal hero combat without penalizing the pad.
        if (sameFloorThreat && feet.y >= 88.0) {
            return false;
        }
        if (sameFloorThreat && feet.y < 88.0) {
            activePad = -1;
            padArrivedAt = Long.MIN_VALUE;
            campPatrolStartedAt = Long.MIN_VALUE;
            return false;
        }

        // Check if we're already looking at a visible alive sky camp right next to us (pause timeout while actively fighting!).
        AiObservation.CampView visibleMob = null;
        if (activePad >= 0 && activePad < padCount && feet.y >= (frame.cherry() ? 100.0 : 92.0)) {
            Vec3 currentPad = skyCampPad(frame.cherry(), side, activePad);
            double mobDist = Double.MAX_VALUE;
            for (var c : view.camps()) {
                if (!c.alive() || c.pos().y < 90.0 || Math.abs(c.pos().y - feet.y) > 4.5) continue;
                double d = c.pos().distanceToSqr(currentPad);
                if (d <= 10 * 10 && d < mobDist) { mobDist = d; visibleMob = c; }
            }
        }
        if (visibleMob != null) {
            campPatrolStartedAt = now;
        }

        // Abort patrol if ineligible or timed out without finding a camp (45s cap).
        if (!eligible || (activePad >= 0 && campPatrolStartedAt != Long.MIN_VALUE && now - campPatrolStartedAt > 900)) {
            if (activePad >= 0 && activePad < padCooldown.length) padCooldown[activePad] = now + 240;
            activePad = -1;
            padArrivedAt = Long.MIN_VALUE;
            campPatrolStartedAt = Long.MIN_VALUE;
            return descendFromSky(hero, frame, view, awaken, now);
        }

        // Select an unvisited public sky camp pad on our own wing (preferring any already team-visible alive sky camp).
        if (activePad < 0 || activePad >= padCount || now < padCooldown[activePad]) {
            int picked = -1;
            double bestScore = Double.MAX_VALUE;
            for (int i = 0; i < padCount; i++) {
                if (now < padCooldown[i] || !frame.cherry() && !frame.access().bank(i == 0)) continue;
                Vec3 pad = skyCampPad(frame.cherry(), side, i);
                double score = feet.distanceTo(pad);
                // Split two farmers onto distinct pads first so they don't chase the exact same camp.
                if (campSlot == 1 && i == 0 && padCount > 1) score += 28.0;
                if (campSlot == 0 && i == 1 && padCount > 1 && feet.y < 86.0) score += 10.0;
                for (var c : view.camps()) {
                    if (c.alive() && c.pos().y >= 90.0 && c.pos().distanceToSqr(pad) <= 10 * 10) {
                        score *= 0.35;
                        break;
                    }
                }
                if (score < bestScore) { bestScore = score; picked = i; }
            }
            if (picked < 0) {
                campPatrolStartedAt = Long.MIN_VALUE;
                return descendFromSky(hero, frame, view, awaken, now);
            }
            activePad = picked;
            padArrivedAt = Long.MIN_VALUE;
            if (campPatrolStartedAt == Long.MIN_VALUE) campPatrolStartedAt = now;
        }

        Vec3 pad = skyCampPad(frame.cherry(), side, activePad);
        // The two Cloudforge camps are separated by open air. Re-enter from the correct stairs/well.
        if (!frame.cherry() && feet.y >= 86 && Math.abs(feet.z - pad.z) > 8) {
            return descendFromSky(hero, frame, view, awaken, now);
        }
        // Climb up from ground: take the fast ascent well whenever available!
        if (feet.y < (frame.cherry() ? 101.0 : 92.5)) {
            if (feet.y < 86.0 && frame.action() == Action.WELL) {
                press(hero, frame, Action.WELL);
                route.resetSpan();
                return true;
            }
            return route.climbToCamp(hero, view, frame.cherry(), activePad, now, frame.access());
        }

        if (awaken.enabled() && route.steerFromAwakening(hero, frame.cherry(), awaken.northOpen(), now)) return true;

        // Elevated on the sky floor: check if a real team-visible alive sky camp is right here.
        if (visibleMob == null) {
            double mobDist = Double.MAX_VALUE;
            for (var c : view.camps()) {
                if (!c.alive() || c.pos().y < 90.0 || Math.abs(c.pos().y - feet.y) > 4.5) continue;
                double d = c.pos().distanceToSqr(pad);
                if (d <= 10 * 10 && d < mobDist) { mobDist = d; visibleMob = c; }
            }
        }
        if (visibleMob != null) {
            padArrivedAt = Long.MIN_VALUE;
            campPatrolStartedAt = now;
            // Close inside real attack reach (melee 2.6, ranged 5.0) before handing off to normal combat.
            double engage = view.self().role().isRanged() ? 5.0 : 2.6;
            if (feet.distanceToSqr(visibleMob.pos()) <= engage * engage) return false;
            return steerAcrossSky(hero, view, frame.cherry(), visibleMob.pos(), now, frame.access());
        }

        // Walk cleanly onto the public sky camp pad to scout it with real line-of-sight vision.
        if (feet.distanceToSqr(pad) > 2.8 * 2.8) {
            return steerAcrossSky(hero, view, frame.cherry(), pad, now, frame.access());
        }
        if (padArrivedAt == Long.MIN_VALUE) padArrivedAt = now;
        // Wait 18 ticks for delayed perception buffer to confirm the pad is empty, then rotate to next pad.
        if (now - padArrivedAt < 18) {
            SkyRouteAI.steer(hero, pad, now);
            return true;
        }
        padCooldown[activePad] = now + 600;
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

    private boolean steerAcrossSky(ServerPlayer hero, AiObservation view, boolean cherry, Vec3 goal, long now,
                                   SkyAccess access) {
        var feet = hero.position();
        if (cherry) {
            // If currently on the altar or north-south spans (far from Z=0.5), follow the bridge back to Z=0.5 first.
            if (Math.abs(feet.z - 0.5) > 8.5) {
                return route.travel(hero, view, true, false, 0, now, access);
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

    private boolean descendFromSky(ServerPlayer hero, SkyBattlePayload frame, AiObservation view,
                                   SkyAwakeningState awaken, long now) {
        var feet = hero.position();
        if (feet.y < 86.0 && !route.onSpan()) return false;
        if (awaken.enabled() && route.steerFromAwakening(hero, frame.cherry(), awaken.northOpen(), now)) return true;
        if (frame.cherry() && exitCherryTerrace(hero, now)) return true;
        // Use a nearby wind pad to launch and glide back to the ground lane swiftly after clearing sky camps!
        if (feet.y >= 92.5 && now >= windPadRetryAt && !route.blockedOnSpan()) {
            var map = layout(frame.cherry());
            if (frame.action() == Action.RISE) {
                Vec3 landing = defaultGlideLanding(map, view, frame, feet);
                if (launchGlide(hero, frame, landing, now)) return true;
            }
            Vec3 pad = nearestWindPad(map, feet);
            if (pad != null) {
                SkyRouteAI.steerGrounded(hero, pad, now);
                return true;
            }
        }
        return route.travel(hero, view, frame.cherry(), false, policy.slot(), now, frame.access());
    }
}
