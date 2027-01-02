package com.myriad.game.realm.worlds;

import com.myriad.game.lane.VisionSystem;
import com.myriad.game.realm.RealmFrame;
import com.myriad.game.realm.RealmGate;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import java.util.function.IntPredicate;
import com.myriad.combat.ProjectileBasicAttack;
import net.minecraft.world.phys.Vec3;

/** Eight bank doors and four lateral event doors. A published revision is never mutated. */
final class StationRoutes {
    private final List<RealmGate.Mouth> mouths = new ArrayList<>();
    private final RealmGate[] paired = new RealmGate[12];
    private final Site site;

    StationRoutes(Site site) {
        this.site = site;
        for (int i=0;i<12;i++) mouths.add(RealmGate.station(site.center(),i));
    }

    void build(List<Cell> cells) {
        for (int n = 0; n < mouths.size(); n++) {
            var mouth = mouths.get(n);
            for (int i = -2; i <= 2; i++) for (int y = 0; y <= 3; y++) {
                if (y < 3 && Math.abs(i) < 2) continue;
                Vec3 d = mouth.center().add(mouth.frame().right().scale(i)).add(0, y - 1.5, 0);
                Tile tile = i == 0 ? Tile.LIGHT : y == 3 || y == 0 ? Tile.INLAY : n >= 8 ? Tile.LAPIS : Tile.TEAL;
                var p = BlockPos.containing(d);
                cells.add(new Cell(p.getX(), p.getY(), p.getZ(), tile));
            }
        }
    }

    void link(long revision, int pattern) {
        for (int i = 0; i < 4; i++) {
            int dest = switch (pattern) {
                case 1 -> 3 - i;
                case 2 -> i ^ 1;
                default -> i;
            };
            pair(i, dest + 4, revision);
        }
        pair(8, 11, revision);
        pair(9, 10, revision);
    }

    private void pair(int a, int b, long revision) {
        paired[a] = new RealmGate(revision, mouths.get(a), mouths.get(b));
        paired[b] = new RealmGate(revision, mouths.get(b), mouths.get(a));
    }

    RealmGate at(int n) { return paired[n]; }
    Vec3 platform(int n) { return platform(mouths.get(n)); }

    static Vec3 platform(RealmGate.Mouth mouth) {
        return mouth.center().add(mouth.frame().world(new Vec3(0, -1.5, 1)));
    }

    static boolean fits(RealmGate door,Member m) {
        var p=m.player();
        if (!p.isPassenger()) return door.enter(m.feet(),p.getBbWidth(),p.getBbHeight(),p.getYRot(),
                p.getDeltaMovement(),ignored->true).isPresent();
        var cart=p.getVehicle();
        if (!(cart instanceof net.minecraft.world.entity.vehicle.minecart.Minecart)) return false;
        var box=carriageBounds(p,cart);
        return door.enter(cart.position(),Math.max(box.getXsize(),box.getZsize()),box.getYsize(),
                cart.getYRot(),cart.getDeltaMovement(),ignored->true).isPresent();
    }

    private static net.minecraft.world.phys.AABB carriageBounds(net.minecraft.server.level.ServerPlayer p,
                                                                net.minecraft.world.entity.Entity cart) {
        // Vanilla lowers seated feet below the cart's physical base. Use the cart floor,
        // widest body and full seated headroom for both entrance and destination checks.
        var box=cart.getBoundingBox().minmax(p.getBoundingBox());
        return new net.minecraft.world.phys.AABB(box.minX,cart.getBoundingBox().minY,box.minZ,
                box.maxX,box.maxY,box.maxZ);
    }

    int nearby(Member m) {
        for (int i=0;i<paired.length;i++)
            if (m.feet().distanceToSqr(platform(i))<=4 && fits(paired[i],m)) return i;
        return -1;
    }

    static boolean travel(Site site, List<Member> members, Member m, RealmGate locked) {
        var p = m.player();
        if (p.isPassenger()) return carriage(site,m,locked);
        var result = locked.enter(m.feet(), p.getBbWidth(), p.getBbHeight(), p.getYRot(), p.getDeltaMovement(),
                to -> FoldedHall.safe(site, members, p, to));
        return result.isPresent() && FoldedHall.move(p, result.get().feet(), result.get().yaw(), result.get().velocity());
    }

    /** Only a single-seat cart issued to this station. Check both complete bodies before
     * the root moves. Never detach a player to make an obstructed exit fit. */
    private static boolean carriage(Site site,Member m,RealmGate gate) {
        var p=m.player();
        if (!(p.getVehicle() instanceof net.minecraft.world.entity.vehicle.minecart.Minecart cart)
                || !cart.entityTags().contains(com.myriad.game.ModEntityTracker.GENERATED_TAG)
                || !cart.entityTags().contains("realm_station_"+site.session()) || cart.level()!=site.level()
                || cart.isPassenger() || !cart.isAlive() || cart.getPassengers().size()!=1
                || p.isVehicle() || p.level()!=site.level() || p.isSpectator()) return false;
        var envelope=carriageBounds(p,cart);
        var level=site.level();
        var portal=gate.enter(cart.position(),Math.max(envelope.getXsize(),envelope.getZsize()),
                envelope.getYsize(),cart.getYRot(),cart.getDeltaMovement(),to->{
                    var floor=BlockPos.containing(to).below();
                    var next=envelope.move(to.subtract(cart.position()));
                    return level.isLoaded(floor) && level.getBlockState(floor).isCollisionShapeFullBlock(level,floor)
                            && level.noBlockCollision(cart,next,true)
                            && level.getEntitiesOfClass(net.minecraft.world.entity.Entity.class,next,
                                    e->e!=cart && e!=p && e.isAlive() && !e.isSpectator()).isEmpty();
                });
        if (portal.isEmpty()) return false;
        var result=portal.get();
        var at=result.feet();
        cart.teleportTo(at.x,at.y,at.z);
        cart.setYRot(result.yaw());
        cart.setDeltaMovement(result.velocity());
        cart.syncVelocity=true;
        return p.getVehicle()==cart;
    }

    private double clear(Member m, RealmGate.Flight ray) {
        var end = ray.start().add(ray.direction().scale(ray.remaining()));
        var segment=ProjectileBasicAttack.clip(m.player(),ray.start(),end);
        return segment.blocked()?ray.start().distanceTo(segment.end()):ray.remaining();
    }

    int exit(int door) { return mouths.indexOf(at(door).exit()); }

    record Trace(RealmGate.Window image,Member target) {}

    private boolean clearExit(Vec3 point) {
        var pos=BlockPos.containing(point);
        return site.level().isLoaded(pos) && site.level().getBlockState(pos).isAir();
    }

    RealmGate.Flight launch(Member viewer,int door,long tick,IntPredicate open) {
        var p=viewer.player();
        if (p.getCamera()!=p || !open.test(door) || !VisionSystem.personallySeesPoint(p,at(door).entry().center()))
            return null;
        var first=new RealmGate.Flight(p.getEyePosition(),p.getLookAngle().normalize(),20,0);
        var permit=new RealmGate.Permission(viewer.id(),at(door).revision(),tick+1,true);
        return at(door).preview(viewer.id(),permit,tick,first,clear(viewer,first),this::clearExit).orElse(null);
    }

    record Segment(double distance,RealmGate.Flight next,Member hit) {}

    /** Find the first plane even at the hop limit. A closed door must not become a shortcut
     * to a target behind it. Vision and wind screens are checked again on every segment. */
    Segment segment(Member viewer,List<Member> actors,RealmGate.Flight ray,double step,IntPredicate open) {
        double distance=step;
        int first=-1;
        for (int n=0;n<paired.length;n++) {
            var test=new RealmGate.Flight(ray.start(),ray.direction(),distance,0);
            var through=at(n).through(test,0,distance,ignored->true);
            if (through.isEmpty()) continue;
            distance-=through.get().remaining();
            first=n;
        }
        var p=viewer.player();
        var clip=ProjectileBasicAttack.clip(p,ray.start(),ray.start().add(ray.direction().scale(distance)));
        if (clip.blocked()) distance=ray.start().distanceTo(clip.end());
        Member closest=null;
        for (var other:actors) {
            var target=other.player();
            if (other.guardian()==viewer.guardian() || !target.isAlive() || target.isSpectator()
                    || target.level()!=site.level() || target.isInvisibleTo(p) || FoldedHall.within(site,other.feet())
                    || !VisionSystem.personallySeesHero(p,target)) continue;
            var box=target.getBoundingBox();
            var hit=box.contains(ray.start()) ? java.util.Optional.of(ray.start())
                    : box.clip(ray.start(),ray.start().add(ray.direction().scale(distance)));
            if (hit.isPresent()) {
                distance=ray.start().distanceTo(hit.get());
                closest=other;
            }
        }
        if (closest!=null || clip.blocked()) return new Segment(distance,null,closest);
        if (first>=0) {
            var next=ray.crossings()<2 && open.test(first)
                    ? at(first).through(ray,0,distance+1e-7,this::clearExit).orElse(null)
                    : null;
            return new Segment(distance,next,null);
        }
        var next=ray.remaining()-distance>1e-7 ? new RealmGate.Flight(clip.end(),ray.direction(),
                ray.remaining()-distance,ray.crossings()) : null;
        return new Segment(distance,next,null);
    }

    Trace trace(Member viewer,List<Member> actors,int door,long tick,IntPredicate open) {
        var ray=launch(viewer,door,tick,open);
        if (ray==null) return null;
        var first=new RealmGate.Flight(viewer.player().getEyePosition(),viewer.player().getLookAngle().normalize(),20,0);
        var mouth=at(door).entry();
        var eye=mouth.frame().local(first.start().subtract(mouth.center()));
        int destination=exit(door);
        while (true) {
            var span=segment(viewer,actors,ray,ray.remaining(),open);
            var next=span.next();
            var closest=span.hit();
            if (closest!=null) {
                // All station pairs have opposite normals. Unfold the traversed distance
                // onto the original ray, then project the target's centre onto the first plane.
                var body=closest.player().getBoundingBox();
                var image=body.getCenter().subtract(ray.start()).add(first.start())
                        .add(first.direction().scale(first.remaining()-ray.remaining()));
                var local=mouth.frame().local(image.subtract(mouth.center()));
                double scale=eye.z/Math.max(.01,eye.z-local.z);
                var at=eye.lerp(local,scale);
                return new Trace(new RealmGate.Window(site.cherry(),door,destination,ray.crossings(),
                        Math.clamp(Math.round(at.x*80),-120,120),Math.clamp(Math.round(at.y*80),-120,120),
                        Math.clamp(Math.round(body.getYsize()*scale*80),1,240)),closest);
            }
            if (next==null) return new Trace(new RealmGate.Window(site.cherry(),door,destination,ray.crossings(),0,0,0),null);
            ray=next;
        }
    }
}
