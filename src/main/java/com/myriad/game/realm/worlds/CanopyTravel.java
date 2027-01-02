package com.myriad.game.realm.worlds;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.realm.worlds.RealmScene.*;

/** Q210–214. Each seat owns only one bond and a single rope expiry, even after a handoff. */
final class CanopyTravel {
    private enum Beast { STAG, RAY, ARMOR, FOX, FLOWER, BURROW }
    private record Bond(Beast beast,long expires,ServerPlayer actor) {}
    private record Rope(int anchor,long expires,double length) {}
    private final Site s;
    private final CarrierDeck deck;
    private final Map<UUID,Bond> bonds=new HashMap<>();
    private final Map<UUID,Rope> ropes=new HashMap<>();
    private final Map<ServerPlayer,Vec3> impulses=new HashMap<>();

    CanopyTravel(Site s,CarrierDeck deck) { this.s=s; this.deck=deck; }
    private Vec3 pad(Beast b) { return s.center().add((b.ordinal()%3-1)*8,0,b.ordinal()<3 ? -9 : 9); }
    private Vec3 vine(int side) { return s.center().add(side*3,7,4); }
    private boolean has(UUID id,Beast b) { return bonds.containsKey(id) && bonds.get(id).beast==b; }
    boolean safe(Member m) { return has(m.id(),Beast.ARMOR); }
    boolean tending(UUID id,Vec3 point) {
        return has(id,Beast.FLOWER) && bonds.get(id).actor.position().distanceToSqr(point)<=25;
    }
    boolean seated(UUID id) {
        return ropes.containsKey(id) || has(id,Beast.STAG) || has(id,Beast.RAY) || has(id,Beast.BURROW);
    }
    boolean swinging(UUID id) { return ropes.containsKey(id); }
    boolean bonded(UUID id) { return bonds.containsKey(id); }

    private boolean inReach(Member m,int side) {
        var d=m.feet().subtract(vine(side));
        return d.y<0 && d.y>=-7.1 && d.horizontalDistanceSqr()<19 && Math.abs(d.z)<1.6;
    }

    Hint hint(Member m,long tick) {
        var rope=ropes.get(m.id());
        if (rope!=null) {
            boolean transfer=!m.player().isShiftKeyDown() && inReach(m,-rope.anchor);
            return new Hint(transfer?"tree.swap":"tree.release",vine(transfer?-rope.anchor:rope.anchor),
                    (int)(rope.expires-tick),true);
        }
        if (tick>=5400) {
            for (int sign:new int[]{-1,1}) for (int y:new int[]{0,4,10}) {
                var station=s.center().add(7*sign,y,-6);
                if (m.feet().distanceToSqr(station)<=1.44)
                    return new Hint(y==10?"tree.lower":"tree.lift",station,0,true);
            }
            int nearest=m.feet().x>=s.center().x ? 1 : -1;
            if (inReach(m,nearest) && Math.abs(m.feet().x-s.center().x)<4)
                return new Hint("tree.swing",vine(nearest),0,true);
        }
        if (tick>=3000) for (var b:Beast.values()) {
            if (m.feet().distanceToSqr(pad(b))<1.44 && !has(m.id(),b))
                return new Hint("tree."+b.name().toLowerCase(java.util.Locale.ROOT),pad(b),0,true);
        }
        return null;
    }

    Hint scout(Member m,long tick) {
        var bond=bonds.get(m.id());
        if (bond==null) return null;
        var q=s.center().add(bond.beast==Beast.FOX ? -2 : -5,0,bond.beast==Beast.FOX ? -8 : -3);
        return new Hint("tree.partner",q,(int)(bond.expires-tick),false);
    }

    void use(Member m,Hint h,long tick) {
        var id=m.id();
        switch (h.key()) {
            case "tree.swing", "tree.swap" -> {
                int side=h.point().x>s.center().x ? 1 : -1;
                if (!inReach(m,side)) return;
                var old=ropes.get(id);
                bonds.remove(id);
                ropes.put(id,new Rope(side,old==null ? tick+48 : old.expires,
                        Math.max(1,m.feet().distanceTo(h.point())-1)));
            }
            case "tree.release" -> ropes.remove(id);
            case "tree.lift", "tree.lower" -> {
                int y=(int)(h.point().y-s.center().y);
                int next=y==0 ? 4 : y==4 ? 10 : 0;
                if (deck.land(m,h.point().add(0,next-y,0))) {
                    ropes.remove(id);
                    impulses.remove(m.player());
                }
            }
            default -> {
                for (var b:Beast.values()) if (h.point().equals(pad(b)))
                    bonds.put(id,new Bond(b,tick+600,m.player()));
            }
        }
    }

    private void push(ServerPlayer p,Vec3 motion) {
        p.setDeltaMovement(motion);
        p.syncVelocity=true;
        p.resetFallDistance();
        impulses.put(p,motion);
    }

    private void swing(Member m,Rope r) {
        var p=m.player();
        var radial=m.feet().subtract(vine(r.anchor));
        var n=radial.normalize();
        var speed=p.getDeltaMovement();
        var f=Vec3.directionFromRotation(0,p.getYRot());
        var keys=p.getLastClientInput();
        var steering=f.scale((keys.forward()?1:0)-(keys.backward()?1:0))
                .add(new Vec3(f.z,0,-f.x).scale((keys.left()?1:0)-(keys.right()?1:0))).scale(.045);
        var tangent=speed.subtract(n.scale(n.dot(speed))).scale(.97).add(steering);
        var tension=Math.clamp((radial.length()-r.length)*.26,0,.34);
        var next=tangent.subtract(n.scale(tension)).add(0,.05,0);
        if (next.lengthSqr()>.81) next=next.normalize().scale(.9);
        if (s.level().noCollision(p,p.getBoundingBox().expandTowards(next).deflate(.01))) push(p,next);
        else ropes.remove(m.id());
    }

    void tick(Frame f) {
        var ids=new java.util.HashSet<UUID>();
        for (var m:f.members()) {
            var p=m.player();
            var d=m.feet().subtract(s.center());
            if (!m.canAct() || m.interrupted() || Math.abs(d.x)>10 || Math.abs(d.z)>10 || d.y<0 || d.y>14) {
                if (m.interrupted()) impulses.remove(p);
                continue;
            }
            ids.add(m.id());
            var rope=ropes.get(m.id());
            if (rope!=null) {
                if (rope.expires<=f.tick() || p.getLastClientInput().jump()) ropes.remove(m.id());
                else swing(m,rope);
            }
            var b=bonds.get(m.id());
            if (b==null) continue;
            if (b.actor!=p || b.expires<=f.tick() || p.isShiftKeyDown() || p.isSwinging()) {
                bonds.remove(m.id());
                continue;
            }
            var direction=Vec3.directionFromRotation(0,p.getYRot());
            var speed=p.getDeltaMovement();
            if (b.beast==Beast.RAY && speed.y<-.12)
                push(p,direction.scale(.34).add(0,-.12,0));
            else if (p.getLastClientInput().forward() && (b.beast==Beast.STAG
                    || b.beast==Beast.BURROW && Math.abs(d.z+6)<1.5 && d.y<1))
                push(p,direction.scale(b.beast==Beast.STAG?.38:.48).add(0,speed.y,0));
        }
        bonds.keySet().retainAll(ids);
        ropes.keySet().retainAll(ids);
        impulses.entrySet().removeIf(e -> !seated(e.getKey().getUUID()));
        if (f.tick()%20==0) {
            if (f.tick()>=3000) for (var b:Beast.values()) deck.circle(pad(b),.6,false);
            if (f.tick()>=5400) for (int side:new int[]{-1,1}) {
                var q=vine(side);
                s.level().sendParticles(ParticleTypes.HAPPY_VILLAGER,q.x,q.y,q.z,10,.1,1,.1,0);
            }
        }
    }

    void close() {
        impulses.forEach((p,v) -> {
            if (p.getDeltaMovement().equals(v)) {
                p.setDeltaMovement(Vec3.ZERO);
                p.syncVelocity=true;
            }
        });
        impulses.clear();
        bonds.clear();
        ropes.clear();
    }
}
