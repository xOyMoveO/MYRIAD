package com.myriad.game.realm.worlds;

import com.myriad.game.realm.Worldbearer;
import com.myriad.game.realm.Worldbearer.Detail;
import com.myriad.game.realm.Worldbearer.Pose;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.realm.Worldbearer.CROSSING;

/** Q390. A one-to-one slice through the east forefoot, outer chain and fixed lake landing.
 * Only the isolated arena harness installs the two small strips of supporting terrain. */
public final class WorldbearerCrossing implements RealmScene {
    public enum Phase { APPROACH, CLIMB, TOE, CAGE, CITY }
    private static final double SPEED=.85;
    private final Map<UUID,Rider> riders=new HashMap<>();
    private final Site site;
    private final CarrierDeck deck;
    private long tick=-1;
    private boolean closed;

    private static final class Rider {
        final ServerPlayer player;
        final boolean gravity;
        final double lane;
        Phase phase;
        Detail detail=Detail.DISTANT;
        Vec3 last;
        int corner;
        long planted;
        Hint hint;

        Rider(ServerPlayer player,Phase phase) {
            this.player=player;
            this.phase=phase;
            gravity=player.isNoGravity();
            last=player.position();
            lane=last.z;
        }

        boolean carried() { return phase!=Phase.APPROACH && phase!=Phase.CITY; }
        String marker() { return "cage-"+player.getUUID(); }
    }

    public WorldbearerCrossing(Site site) {
        this.site=site;
        deck=new CarrierDeck(site);
    }

    private static Vec3 at(double x,double y,double z) { return CROSSING.anchor().add(x,y,z); }
    public static Vec3 start(boolean west) { return at(420.5,16,west?-239.5:-235.5); }
    private static double lateral(Rider r) { return r.lane-start(true).z; }
    private static Vec3 landing(Rider r) { return at(48.5,240,-32.5-lateral(r)); }
    private static Vec3 exit(Rider r) { return new Vec3(186.5,42,r.lane); }

    private static boolean road(Vec3 point) {
        var d=point.subtract(CROSSING.anchor());
        return d.x>=184 && d.x<425 && d.z>=-241 && d.z<=-234 && Math.abs(d.y-16)<.15;
    }

    private static boolean city(Vec3 point) {
        var d=point.subtract(CROSSING.stableCity());
        return d.x>=38 && d.x<53 && d.z>=-39 && d.z<=-30 && Math.abs(d.y)<.15;
    }

    private static boolean grounded(ServerPlayer p) {
        return !p.level().noBlockCollision(null,p.getBoundingBox().move(0,-.025,0),true);
    }

    private static boolean chain(Member m) {
        var p=m.player();
        return m.canAct() && !m.interrupted() && !p.isPassenger() && road(m.feet())
                && m.feet().x<=185.25 && grounded(p);
    }

    public Phase phase(UUID id) { var r=riders.get(id); return r==null ? null : r.phase; }
    @Override public Hint hint(Member m) { var r=riders.get(m.id()); return r==null?null:r.hint; }
    @Override public Pose beast(ServerPlayer viewer) {
        var r=riders.get(viewer.getUUID());
        return r==null || r.player!=viewer ? null : new Pose(site.cherry(),false,0,r.detail,true,true);
    }

    private void move(Rider r,Vec3 pos) {
        var p=r.player;
        if (p.connection==null) p.setPos(pos);
        else p.teleportTo(pos.x,pos.y,pos.z);
        p.setDeltaMovement(Vec3.ZERO);
        p.resetFallDistance();
        r.last=pos;
    }

    private void release(Rider r,boolean returnToRoad,boolean logout) {
        deck.remove(r.marker());
        if (!r.carried()) return;
        var p=r.player;
        p.setNoGravity(r.gravity);
        if (!returnToRoad || !p.isAlive() || p.isRemoved() || p.isPassenger() || p.level()!=site.level()) return;
        // A different mechanic may already have taken the player elsewhere.
        if (p.position().distanceToSqr(r.last)>4) return;
        var safe=exit(r);
        if (!p.level().isLoaded(BlockPos.containing(safe))) p.level().getChunkAt(BlockPos.containing(safe));
        for (int i=0;i<8;i++) {
            var dest=safe.add(i,0,0);
            var box=p.getBoundingBox().move(dest.subtract(p.position()));
            if (!p.level().noCollision(p,box) || p.level().noBlockCollision(null,box.move(0,-.025,0),true)) continue;
            if (logout) {
                p.setPos(dest);
                p.setDeltaMovement(Vec3.ZERO);
                p.resetFallDistance();
            } else move(r,dest);
            break;
        }
    }

    private void drop(UUID id,boolean logout) {
        var r=riders.remove(id);
        if (r!=null) release(r,true,logout);
    }

    @Override public void disconnect(ServerPlayer p) {
        var r=riders.get(p.getUUID());
        if (r!=null && r.player==p) drop(p.getUUID(),true);
    }

    private static Vec3 towards(Vec3 origin,Vec3 target) {
        var diff=target.subtract(origin);
        return diff.lengthSqr()<=SPEED*SPEED ? target : origin.add(diff.normalize().scale(SPEED));
    }

    // Relative sweep: the sole and the actor move in the same tick. An endpoint-only check
    // could permit a fast leg to pass through the rider. Exact top contact is permitted.
    public static boolean clears(AABB actor,Vec3 delta,long prev,long now) {
        var foot=CROSSING.forefoot(prev);
        double rise=Worldbearer.lift(now)-Worldbearer.lift(prev);
        var box=actor.deflate(.0001);
        var relative=delta.add(0,-rise,0);
        if (foot.intersects(box) || foot.intersects(box.move(relative))) return false;
        var expanded=foot.inflate(box.getXsize()/2,box.getYsize()/2,box.getZsize()/2);
        var start=box.getCenter();
        return expanded.clip(start,start.add(relative)).isEmpty();
    }

    private List<Vec3> path(Rider r) {
        var end=landing(r);
        // Clear the ankle before rising, pass outside the moving armour (max X 204),
        // then cross over the canopy (max Y 280 on this transect).
        // Offset both bends as well as the endpoints. The two cages must never
        // merge onto the same line or cross while turning onto the lake approach.
        double outside=214-lateral(r);
        return List.of(new Vec3(outside,70,r.lane),new Vec3(outside,311,r.lane),
                new Vec3(outside,311,end.z),new Vec3(end.x,311,end.z),end);
    }

    private boolean advance(Member m,Rider r,long before) {
        if (!m.canAct() || m.interrupted() || m.player().isPassenger() || tick!=before+1
                || m.feet().distanceToSqr(r.last)>.0625 || m.player().getLastClientInput().shift()) return false;
        var p=m.player();
        var foot=CROSSING.forefoot(tick);
        Vec3 next;
        var current=m.feet();
        if (r.phase==Phase.CAGE) {
            var target=path(r).get(r.corner);
            next=towards(current,target);
            if (next.equals(target)) r.corner++;
        } else {
            // Climb the outer face before stepping onto the four-block exposed rim.
            double x=current.x;
            if (current.y>=CROSSING.forefoot(before).maxY-.001) x=Math.max(182.5,x-.55);
            next=new Vec3(x,Math.min(foot.maxY,current.y+.55),r.lane);
        }
        var delta=next.subtract(current);
        if (delta.lengthSqr()>1 || !clears(p.getBoundingBox(),delta,before,tick)
                || !site.level().isLoaded(BlockPos.containing(next))
                || !site.level().noCollision(p,p.getBoundingBox().expandTowards(delta).deflate(.0001))) return false;
        move(r,next);
        if (r.phase==Phase.CLIMB && next.x<=182.5 && Math.abs(next.y-foot.maxY)<.001) {
            r.phase=Phase.TOE;
            r.planted=tick;
        }
        if (r.phase==Phase.CAGE && next.equals(landing(r))) {
            if (!CROSSING.enter(next).filter(next::equals).isPresent() || !grounded(p)) return false;
            release(r,false,false);
            r.phase=Phase.CITY;
            p.setOnGround(true);
        } else if (r.phase==Phase.TOE) deck.remove(r.marker());
        else deck.mark(r.marker(),next.add(0,-.11,0),Items.GOLD_BLOCK,1.6f,.2f);
        return true;
    }

    private void update(Frame frame,Member m,long before) {
        var p=m.player();
        var r=riders.get(m.id());
        if (r!=null && r.player!=p) { drop(m.id(),true); r=null; }
        if (r==null) {
            var phase=road(m.feet()) ? Phase.APPROACH : city(m.feet()) ? Phase.CITY : null;
            if (phase==null || !grounded(p)) return;
            riders.put(m.id(),r=new Rider(p,phase));
        }
        if (r.phase==Phase.APPROACH && !road(m.feet()) || r.phase==Phase.CITY && !city(m.feet())) {
            drop(m.id(),false);
            return;
        }
        if (r.phase==Phase.APPROACH && frame.matches(m,"colossus.chain") && chain(m)) {
            r.phase=Phase.CLIMB;
            r.last=m.feet();
            p.setNoGravity(true);
        } else if (r.phase==Phase.TOE && tick-r.planted>=20 && frame.matches(m,"colossus.ascend")) {
            r.phase=Phase.CAGE;
        }
        if (r.carried() && !advance(m,r,before)) {
            drop(m.id(),false);
            return;
        }
        r.detail=CROSSING.detail(m.feet(),r.detail);
        r.hint=switch (r.phase) {
            case APPROACH -> new Hint("colossus.chain",new Vec3(184.5,42,r.lane),0,chain(m));
            case CLIMB -> new Hint("colossus.climbing",new Vec3(182.5,CROSSING.forefoot(tick).maxY,r.lane),0,false);
            case TOE -> new Hint("colossus.ascend",m.feet(),(int)Math.max(0,20-(tick-r.planted)),tick-r.planted>=20);
            case CAGE -> new Hint("colossus.rising",landing(r),0,false);
            case CITY -> new Hint("colossus.arrived",m.feet(),0,false);
        };
    }

    @Override public void tick(Frame frame) {
        if (closed || !site.equals(frame.site()) || frame.tick()<=tick) return;
        long before=tick;
        tick=frame.tick();
        var departed=new HashSet<>(riders.keySet());
        for (var m:frame.members()) {
            if (!m.player().isAlive() || m.player().level()!=site.level()) continue;
            departed.remove(m.id());
            update(frame,m,before);
        }
        for (var id:departed) drop(id,true);
    }

    @Override public void close(Site owner) {
        if (closed || !site.equals(owner)) return;
        closed=true;
        for (var id:List.copyOf(riders.keySet())) drop(id,false);
        deck.clear();
    }
}
