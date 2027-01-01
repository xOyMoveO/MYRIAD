package com.myriad.game.realm.worlds;

import com.myriad.game.realm.TideBasin;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.worlds.RealmScene.*;

/** Two bounded shore volumes. No vanilla fluid updates or persistent swimming attributes. */
final class WhaleTide {
    private final Site site;
    private final CarrierDeck deck;
    private final TideBasin trench, shoal;
    private final Map<UUID,TideBasin.Diver> exposure = new HashMap<>();
    private final Map<ServerPlayer,Vec3> motion = new HashMap<>();
    private final Set<UUID> riding = new HashSet<>();
    private final Set<UUID> swept = new HashSet<>();
    private final int side;
    private int direction;
    private long surge = -1;

    WhaleTide(Site s) {
        site = s;
        deck = new CarrierDeck(s);
        side = s.cherry() ? 1 : -1;
        var bounds = new AABB(s.center().add(-10,0,-10),s.center().add(10,14,10));
        trench = new TideBasin(bounds,1,s.strong() ? 14 : 12);
        shoal = new TideBasin(bounds,1,4);
    }

    Vec3 at(double x, double y, double z) { return site.center().add(x,y,z*side); }
    Vec3 vent() { return at(0,0,9); }
    int pressure(UUID id) { return exposure.getOrDefault(id,new TideBasin.Diver(0,-1)).pressureTicks(); }
    boolean riding(Member m) { return riding.contains(m.id()); }
    boolean seated(UUID id) { return riding.contains(id); }
    int passage(long tick) { return Math.floorMod(tick,site.strong() ? 1200 : 2400) - 1150 + (site.strong() ? 500 : 0); }
    Vec3 whale(long tick) { return at(-8 + .1 * Math.clamp(passage(tick),0,160),1,-6); }
    void summon(long tick, int towards) { surge = tick+80; direction = towards; }
    long surge() { return surge; }

    private TideBasin basin(Vec3 pos,long tick) {
        return tick>=5400 && (pos.z-site.center().z)*side >= (site.strong() ? 2 : 4) ? trench : shoal;
    }

    private int flood(Vec3 pos, long tick) {
        if (surge >= 0 && tick >= surge && tick < surge+300) return 4;
        if (tick >= 10200 && tick < 10360) return 3;
        return Math.abs(pos.z-site.center().z) < 1.5 ? -1 : 0;
    }

    TideBasin.View view(ServerPlayer p,long tick) {
        var eye=p.getEyePosition();
        int depth=0;
        if (trench.limits().contains(eye) && !riding.contains(p.getUUID())) {
            double wet=site.center().y+level(eye,tick)-eye.y;
            depth=(int)Math.ceil(Math.max(0,wet)*10);
        }
        return new TideBasin.View(site.cherry(),site.strong(),shoal.tide(tick).phase(),
                level(at(0,0,-6),tick),level(vent(),tick),level(site.center(),tick),depth,pressure(p.getUUID()));
    }

    int level(Vec3 pos, long tick) {
        if (!trench.limits().contains(pos)) return 0;
        int rise = flood(pos,tick);
        return rise < 0 ? 0 : Math.max(rise,basin(pos,tick).tide(tick).blocks());
    }

    private void push(ServerPlayer p,Vec3 velocity) {
        p.setDeltaMovement(velocity);
        p.syncVelocity = true;
        p.resetFallDistance();
        motion.put(p,velocity);
    }

    private void release(ServerPlayer p) {
        var last = motion.remove(p);
        if (last != null && p.getDeltaMovement().equals(last)) {
            p.setDeltaMovement(Vec3.ZERO);
            p.syncVelocity = true;
        }
    }

    private static Vec3 input(ServerPlayer p) {
        var keys = p.getLastClientInput();
        var f = Vec3.directionFromRotation(0,p.getYRot());
        return f.scale((keys.forward()?1:0)-(keys.backward()?1:0))
                .add(new Vec3(f.z,0,-f.x).scale((keys.left()?1:0)-(keys.right()?1:0)))
                .add(0,(keys.jump()?1:0)-(p.isShiftKeyDown()?1:0),0);
    }

    private boolean inDeck(Member m, long tick) {
        var d = m.feet().subtract(whale(tick));
        return Math.abs(d.x)<1.7 && Math.abs(d.z)<1.3 && Math.abs(d.y)<.55;
    }

    boolean boardable(Member m,long tick) {
        return passage(tick)>=0 && passage(tick)<160 && inDeck(m,tick);
    }

    void board(Member m) { riding.add(m.id()); }

    private boolean breaksWave(Member m) {
        var p = m.player();
        if (p.getY() >= site.center().y+2 || p.isShiftKeyDown()) return true;
        // A solid column in the upstream path shields this seat, irrespective of team.
        var eye = p.getEyePosition();
        for (int n=1; n<=20; n++) {
            Vec3 ray = eye.add(-direction*n,0,0);
            if (Math.abs(ray.x-site.center().x)>10) break;
            var b = net.minecraft.core.BlockPos.containing(ray);
            if (!site.level().getBlockState(b).getCollisionShape(site.level(),b).isEmpty()) return true;
        }
        return false;
    }

    private void advance(Member m, long tick, Boolean victor) {
        var p = m.player();
        Vec3 feet = m.feet();
        int rise = flood(feet,tick);
        boolean wet = rise>=0 && trench.limits().contains(feet);
        boolean passenger = riding.contains(m.id());
        boolean free = m.canAct() && !m.interrupted();
        var input = input(p);
        boolean vent = feet.distanceToSqr(vent()) < 2.25;
        var current = Vec3.ZERO;
        if (wet && !passenger) {
            if (vent && input.y>0) current = new Vec3(0,.1,0);
            else if (Math.abs((feet.z-site.center().z)*side-8)<1 && Math.abs(feet.x-site.center().x)<8)
                current = new Vec3(.085,0,0);
        }
        var before = exposure.getOrDefault(m.id(),new TideBasin.Diver(0,-1));
        var swim = basin(feet,tick).step(before,tick,wet && !passenger ? p.getEyePosition() : at(0,16,0),
                input,p.isSprinting(),vent,current,Math.max(0,rise)).orElseThrow();
        exposure.put(m.id(),swim.diver());
        if (swim.damagePulse()) p.setHealth(Math.max(1,p.getHealth()-p.getMaxHealth()*.03f));
        if (!wet || !free) {
            riding.remove(m.id());
            if (m.interrupted()) motion.remove(p);
            else release(p);
            return;
        }
        if (passenger) {
            var walk = input.scale(.06);
            var next = feet.add(.1+walk.x,0,walk.z);
            if (boardable(m,tick) && input.y==0 && deck.carry(m,feet,next)) {
                motion.remove(p);
            } else {
                riding.remove(m.id());
                push(p,new Vec3(.1,input.y>0 ? .36 : .08,0).add(input.scale(.07)));
            }
            return;
        }
        if (surge>=0 && tick>=surge && tick<surge+40 && victor!=null && m.guardian()!=victor
                && (feet.x-site.center().x)*direction <= (tick-surge)*.5-10
                && swept.add(m.id()) && !breaksWave(m)) {
            // A single, bounded impulse. Continuous steering resumes on the next tick.
            push(p,new Vec3(direction*.65,.15,0));
        } else if (passage(tick)==160 && feet.distanceToSqr(whale(tick))<12) {
            push(p,new Vec3(-.35,.16,0));
        } else if (swim.breathing()) {
            p.setAirSupply(p.getMaxAirSupply());
            push(p,swim.velocity());
        } else release(p);
    }

    void tick(Frame f, Boolean victor) {
        for (var p : Set.copyOf(motion.keySet())) {
            if (f.members().stream().noneMatch(m -> m.player()==p)) release(p);
        }
        riding.removeIf(id -> f.members().stream().noneMatch(m -> m.id().equals(id)));
        for (var m : f.members()) advance(m,f.tick(),victor);
        if (passage(f.tick())>=0 && passage(f.tick())<160) {
            var q=whale(f.tick());
            deck.mark("back",q.add(0,-.3,0),Items.LAPIS_BLOCK,3.2f,.7f);
            deck.mark("fin",q.add(-1,.1,0),Items.PRISMARINE,1f,.6f);
        } else {
            deck.remove("back");
            deck.remove("fin");
        }
        if (f.tick()%10!=0) return;
        for (int z : new int[]{-6,6}) {
            Vec3 q=at(0,0,z);
            site.level().sendParticles(ParticleTypes.SPLASH,q.x,q.y+level(q,f.tick()),q.z,24,5,.02,1.4,0);
        }
        if (passage(f.tick())>=-80 && passage(f.tick())<=160) {
            Vec3 q=whale(f.tick());
            site.level().sendParticles(ParticleTypes.END_ROD,q.x,q.y,q.z,10,1,.1,.6,0);
        }
    }

    void close() {
        Set.copyOf(motion.keySet()).forEach(this::release);
        deck.clear();
        exposure.clear();
        riding.clear();
        swept.clear();
    }
}
