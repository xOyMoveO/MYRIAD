package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.game.lane.VisionSystem;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

/** Device contacts use clipped weapon paths, never player-supplied entity IDs. */
public final class OrbitDevices {
    private OrbitDevices() {}

    /** A flight targets deck coordinates. Published contacts and the remote eye share
     * the actual gun position. Shots already in flight stay in world coordinates. */
    public static void carry(net.minecraft.server.level.ServerLevel level,com.myriad.game.realm.SkyShuttle deck,
                             Vec3 delta) {
        for (var state:QinuoState.ACTIVE.values()) {
            if (state.level!=level) continue;
            if (state.anchor!=null && deck.riding(state.p)) state.anchor=state.anchor.add(delta);
            for (var gun:state.guns) {
                if (gun.deck!=deck) continue;
                var next=deck.world(gun.deckPoint);
                if (!deck.carries(next.add(0,-1,0))) {
                    gun.recall(state);
                    continue;
                }
                gun.destination=next;
                if (gun.placed()) gun.pos=next;
            }
        }
    }

    /** Recall any deployed Qinuo emplacement resting on or inside a retracting terrain footprint. */
    public static void recallOver(net.minecraft.server.level.ServerLevel level,
                                  java.util.function.Predicate<net.minecraft.core.BlockPos> region) {
        for (var state : QinuoState.ACTIVE.values()) {
            if (state.level != level) continue;
            for (var gun : state.guns) {
                if (!gun.placed()) continue;
                var below = net.minecraft.core.BlockPos.containing(gun.pos.add(0, -1.0, 0));
                var at = net.minecraft.core.BlockPos.containing(gun.pos);
                if (region.test(below) || region.test(at)) gun.recall(state);
            }
        }
    }
    private record Part(QinuoState s,int id,Vec3 center) {
        void hit(Object source,double amount) {
            if (!s.seen.get(id).add(source)) return;
            if (id<2) s.guns[id].hit(s,amount);
            else if (s.base!=null && id==2 && (s.base.hp-=amount)<1e-6) Fortress.collapse(s);
            else if (s.base!=null && id==3) {
                s.base.wall=Math.max(0,s.base.wall-amount);
                OrbitView.sound(s,center,s.base.wall<=0?"break":"barrier",s.base.wall<=0?.56f:.42f,s.base.wall<=0?1.08f:1.24f);
            }
        }
    }
    private static boolean enemy(ServerPlayer p,QinuoState s) {
        return p!=s.p && s.level==p.level() && SkillTargets.enemy(p,s.p);
    }
    /** Only the published stationary model distinguishes a deployed gun. Outbound and
     * returning models look alike. Their contacts stay with the ordinary weapon path. */
    public static List<Vec3> visibleEmplacements(ServerPlayer viewer, ServerPlayer owner) {
        var s = QinuoState.ACTIVE.get(owner.getUUID());
        if (s == null || s.p != owner || s.suit != null || !s.guns[0].placed() && !s.guns[1].placed()
                || !enemy(viewer, s) || !VisionSystem.tactical(viewer) && !VisionSystem.canSee(viewer, owner)) return List.of();
        var points = new ArrayList<Vec3>();
        for (var gun : s.guns) {
            if (gun.placed() && gun.publishedPhase == Drone.Phase.PLACED
                    && viewer.distanceToSqr(gun.pos) <= VisionSystem.PLAYER_VISION_RADIUS * VisionSystem.PLAYER_VISION_RADIUS
                    && gun.visibleAt(s,viewer)
                    && s.level.clip(new ClipContext(viewer.getEyePosition(), gun.pos, ClipContext.Block.COLLIDER,
                            ClipContext.Fluid.NONE, viewer)).getType() == HitResult.Type.MISS) {
                points.add(gun.pos);
            }
        }
        return List.copyOf(points);
    }

    private static List<Part> parts(ServerPlayer p) {
        if (QinuoState.ACTIVE.isEmpty()) return List.of();
        List<Part> parts=new ArrayList<>();
        for (var s:QinuoState.ACTIVE.values()) if (enemy(p,s)) {
            for (var gun:s.guns) if (gun.exposed()) parts.add(new Part(s,gun.id,gun.pos));
            if (s.base!=null) parts.add(new Part(s,2,s.base.core));
        }
        return parts;
    }
    public static Vec3 segment(ServerPlayer p,Vec3 from,Vec3 to,double padding,double amount,Object id,boolean damage) {
        Part best=null;
        Vec3 end=null;
        for (var part:parts(p)) {
            var box=new AABB(part.center,part.center).inflate(.58+padding,.72+padding,.58+padding);
            Vec3 at=box.contains(from)?from:box.clip(from,to).orElse(null);
            if (at!=null && (end==null || at.distanceToSqr(from)<end.distanceToSqr(from))) {
                best=part; end=at;
            }
        }
        if (best!=null && damage) best.hit(id,amount);
        return end;
    }
    public static boolean melee(ServerPlayer p) {
        if (QinuoState.ACTIVE.isEmpty() || !VanillaMeleeAttack.canStrike(p)) return false;
        Vec3 from=p.getEyePosition();
        Vec3 to=ProjectileBasicAttack.clip(p,from,from.add(p.getLookAngle().scale(p.entityInteractionRange()))).end();
        if (segment(p,from,to,.22,1,UUID.randomUUID(),true)==null) return false;
        com.myriad.combat.BasicAttackSystem.released(p);
        p.resetAttackStrengthTicker();
        p.swing(net.minecraft.world.InteractionHand.MAIN_HAND,p.getMainHandItem().getAttackAnimation(),false);
        return true;
    }
    public static void area(Cast c,Vec3 at,Vec3 origin,double radius) {
        if (!c.committed()) return;
        for (var part:parts(c.player)) if (at.distanceTo(part.center)<=radius+.4
                && !ProjectileBasicAttack.clip(c.player,origin,part.center).blocked()) part.hit(c,1);
    }
    public static Vec3 barrier(ServerPlayer p,Vec3 from,Vec3 to,double amount,Object id) {
        Part best=null;
        Vec3 end=null;
        for (var s:QinuoState.ACTIVE.values()) if (s.base!=null && enemy(p,s)) {
            Vec3 at=s.base.intercept(from,to);
            if (at!=null && (end==null || at.distanceToSqr(from)<end.distanceToSqr(from))) {
                best=new Part(s,3,at); end=at;
            }
        }
        if (best!=null && id!=null) best.hit(id,amount);
        return end;
    }
}
