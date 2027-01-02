package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

/** Q226–250 on a surveyed court. The unmodified central aisle is always a second way out. */
public final class Starfall extends TimeStarScene {
    public enum Size { DUST, SMALL, MEDIUM, LARGE, WORLD }
    public enum Beast { APPROACH, SHIELD, SWALLOW, EXPOSED, ORBIT, ENGINE, DEFEATED }
    private enum Device { PULL, REPULSE, RAIL, BREAK, REFRACT, STABLE }
    private static final int RING = 5400, LAND = 10200;
    private static final int NOTICE = 300;
    private static final List<String> CONTROLS = List.of("star.turn","star.pull","star.split","star.stop","star.delay");
    private static final List<String> DEVICES = List.of("star.well","star.push","star.track","star.crack","star.veil","star.anchor");
    private static final List<String> COLOURS = List.of("star.red","star.blue","star.violet","star.silver","star.black","star.gold");

    private static final class Orbit {
        int serial, version, sector;
        long lock, impact;
        Size size;
        boolean split, guided;
        Vec3 target;
        List<Vec3> points;
    }
    private static final class Mine {
        long cool;
        int colour;
        boolean claimed;
        boolean broken;
    }
    private static final class Kit {
        int colours, uses, jumps=2, controls;
        long ready, stable, rail, anchored;
        Device equipped;
        boolean calibrated, home;
    }
    private record Station(UUID actor, int version, int side, int control, long end) {}
    private final Mine[] mines = {new Mine(),new Mine(),new Mine(),new Mine()};
    private final Map<UUID,Kit> inventory = new HashMap<>();
    private final Map<UUID,Hint> offers = new HashMap<>();
    private final Map<UUID,Integer> revisions = new HashMap<>();
    private final Map<Integer,Station> operating = new HashMap<>();
    private final Set<UUID> hit = new HashSet<>();
    private Orbit orbit;
    private int serial, strikes, changes, health=8, victor, shape, pulses, lastZone=-1;
    private boolean fractured, rallied;
    private Beast beast=Beast.APPROACH;
    private long next, phaseEnd, heldUntil, fire, until, nextPulse;
    private UUID holder;
    private Vec3 anchor;
    public record Status(int serial, int version, Size size, Vec3 target, long lock, long impact,
                         int strikes, int changes, Beast beast, int health, int winner, UUID holder,
                         int shape, int harvests, boolean fractured) {}
    private int harvests;
    public Status status() {
        return new Status(serial,orbit==null?0:orbit.version,orbit==null?null:orbit.size,
                orbit==null?null:orbit.target,orbit==null?-1:orbit.lock,orbit==null?-1:orbit.impact,
                strikes,changes,beast,health,victor,holder,shape,harvests,fractured);
    }

    private static int east(int sector) { return (sector&1)==0 ? -1 : 1; }
    private static int south(int sector) { return sector<2 ? -1 : 1; }
    private static int x(Site s,int i) { return east(i)*(s.cherry()?4:3); }
    private static int z(Site s,int i) { return south(i)*(s.cherry()?6:7); }
    private Vec3 zone(int i) { return point(x(site,i),z(site,i)); }
    private Vec3 console(int side,int control) { return point(side*8,2*(control-2)); }
    private Vec3 center() { return site.center(); }
    private Vec3 socket(int choice) { return point(2*choice-5,2); }
    private Kit kit(Member m) { return inventory.computeIfAbsent(m.id(),id->new Kit()); }

    @Override public List<Cell> layout(Site s) {
        var out = new ArrayList<Cell>();
        // Four independent raised basins. No hole is ever made in the common floor.
        for (int i=0;i<4;i++) {
            int x=x(s,i), z=z(s,i);
            for (int dx=-2;dx<=2;dx++) for (int dz=-2;dz<=2;dz++) {
                boolean pit=Math.abs(dx)<=1 && Math.abs(dz)<=1;
                out.add(cell(s,x+dx,0,z+dz,pit ? Tile.CARVED : s.cherry()?Tile.TEAL:Tile.SAND));
            }
            for (int dx=-1;dx<=1;dx++) out.add(cell(s,x+dx,1,z+2*south(i),Tile.CARVED));
            out.add(cell(s,x-2*east(i),1,z+2*south(i),Tile.INLAY));
            out.add(cell(s,x+2*east(i),1,z+2*south(i),Tile.LIGHT));
            for (int y=0;y<5;y++) out.add(cell(s,10*east(i),y,5*south(i),y==4?Tile.INLAY:Tile.LAPIS));
            for (int y=0;y<3;y++) out.add(cell(s,9*east(i),y,9*south(i),y==2?Tile.LIGHT:Tile.TEAL));
            for (int dx=-1;dx<=1;dx++) out.add(cell(s,x+dx,3+i%2,z+south(i),Tile.GLASS));
        }
        for (int a=-6;a<=6;a++) for (int b=-6;b<=6;b++) {
            int r=a*a+b*b;
            if (r>=31 && r<=40) out.add(cell(s,a,10+b,0,Math.abs(a)==6?Tile.INLAY:Tile.LAPIS));
        }
        out.add(cell(s,0,10,0,Tile.LIGHT));
        return List.copyOf(out);
    }

    private List<BlockPos> basin(int i) {
        var out=new ArrayList<BlockPos>();
        var c=BlockPos.containing(zone(i));
        for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) out.add(c.offset(dx,0,dz));
        return out;
    }

    private List<BlockPos> cover(int i) {
        var c=BlockPos.containing(zone(i));
        return List.of(c.offset(-1,1,2*south(i)),c.offset(0,1,2*south(i)),c.offset(1,1,2*south(i)));
    }

    private void beginOrbit(boolean finalStar) {
        orbit=new Orbit();
        orbit.serial=++serial;
        orbit.sector=Math.floorMod(site.seed()+serial,4);
        orbit.size=finalStar || serial%3==0 || site.strong() && serial%2==0 ? Size.LARGE
                : serial%3==1 ? Size.MEDIUM : Size.SMALL;
        orbit.impact=now+(finalStar?500:700);
        route();
    }

    private void route() {
        orbit.version++;
        orbit.target=orbit.guided?center():zone(orbit.sector);
        orbit.points=orbit.split ? List.of(zone(orbit.sector),zone(orbit.sector^1)) : List.of(orbit.target);
        orbit.lock=orbit.impact-(orbit.size==Size.LARGE?200:100);
        operating.clear();
    }

    private boolean unlocked() {
        return orbit!=null && now<orbit.lock && orbit.version<=3 && !orbit.guided;
    }

    private void steer(Member m, int control) {
        if (!unlocked()) return;
        if (beast==Beast.ORBIT) orbit.guided=true;
        else switch (control) {
            case 0 -> orbit.sector^=1;
            case 1 -> orbit.sector^=2;
            case 2 -> {
                if (orbit.size!=Size.MEDIUM) return;
                orbit.size=Size.SMALL;
                orbit.split=true;
            }
            case 3 -> {
                orbit.size=orbit.size==Size.LARGE ? Size.MEDIUM : orbit.size==Size.MEDIUM ? Size.SMALL : Size.DUST;
                orbit.split=false;
            }
            case 4 -> orbit.impact+=100;
            default -> throw new IllegalArgumentException("Unknown station mode");
        }
        // Even a one-tick-before-lock deflection grants a complete public evacuation interval.
        orbit.impact=Math.max(orbit.impact,now+NOTICE);
        route();
        kit(m).controls|=1<<control;
        changes++;
    }

    private void stations() {
        for (int side : new int[]{-1,1}) {
            var op=operating.get(side);
            if (op==null) continue;
            var m=members.stream().filter(member->member.id().equals(op.actor)).findFirst().orElse(null);
            var p=console(op.side,op.control);
            if (!unlocked() || m==null || !ready(m) || orbit.version!=op.version
                    || m.feet().distanceToSqr(p)>1 || contested(m,p)) {
                operating.remove(side);
            } else if (now>=op.end) {
                operating.remove(side);
                steer(m,op.control);
            }
        }
    }

    private static double radius(Size size) {
        return switch (size) { case DUST,WORLD -> 0; case SMALL -> 2; case MEDIUM -> 3; case LARGE -> 5; };
    }

    private void warn(Vec3 p,double r,long left) {
        if (now%5!=0 || r<=0) return;
        for (int i=0;i<16;i++) {
            double a=i*Math.PI/8;
            Vec3 spot=p.add(Math.cos(a)*r,1.1,Math.sin(a)*r);
            if (onDeck(spot)) mote(ParticleTypes.FLAME,spot);
            if (i%2==0) mote(ParticleTypes.CRIT,p.add(Math.cos(a)*r*.5,1.15,Math.sin(a)*r*.5));
        }
        mote(ParticleTypes.END_ROD,p.add(0,1.3+Math.min(14,left*.065),0));
    }

    private void impulse(Member m,Vec3 delta) {
        if (!onDeck(m.feet()) || !m.player().isAlive() || kit(m).anchored>now) return;
        var v=m.player().getDeltaMovement().add(delta);
        if (v.lengthSqr()>1) v=v.normalize();
        // No outgoing impulse across the edge of the surveyed platform.
        var d=m.feet().add(v.scale(3)).subtract(center());
        if (Math.abs(d.x)>9.7 || Math.abs(d.z)>9.7) return;
        m.player().setDeltaMovement(v);
        m.player().syncVelocity=true;
    }

    private void blast(List<Vec3> points,double radius,int exempt) {
        if (radius<=0) return;
        for (var m : members) {
            if (!onDeck(m.feet()) || team(m)==exempt || kit(m).stable>now) continue;
            Vec3 nearest=null;
            double distance=radius+1;
            for (var p : points) {
                double r=p.subtract(m.feet()).horizontalDistance();
                if (r<distance) { nearest=p; distance=r; }
            }
            if (nearest==null || !hit.add(m.id())) continue;
            if (distance<radius) damage(m,distance<.65 ? 1.15f : distance<radius*.5 ? .38f : .15f);
            Vec3 d=m.feet().subtract(nearest);
            impulse(m,new Vec3(d.x,0,d.z).normalize().scale(distance<radius?.36:.12).add(0,.14,0));
        }
    }

    private void fall() {
        if (orbit==null) return;
        if (now>=orbit.lock) operating.clear();
        for (var p : orbit.points) warn(p,radius(orbit.size),orbit.impact-now);
        if (now<orbit.impact) return;
        var finished=orbit;
        orbit=null;
        next=now+100;
        if (now!=finished.impact) return; // Never replay missed hits during recovery.
        strikes++;
        if (beast==Beast.ORBIT) {
            if (finished.guided) { beast=Beast.ENGINE; health=0; }
            else next=now+40;
            return;
        }
        hit.clear();
        blast(finished.points,radius(finished.size),0);
        for (int n=0;n<finished.points.size();n++) {
            int i=finished.sector^n;
            lastZone=i;
            var mine=mines[i];
            mine.cool=now+60;
            mine.colour=finished.size==Size.LARGE && finished.serial%2==0 ? 5 : Math.floorMod(finished.serial-1+n,5);
            mine.claimed=false;
            mine.broken=false;
            if (finished.size.ordinal()>=Size.MEDIUM.ordinal()) aperture(basin(i),true);
            if (finished.size!=Size.DUST) aperture(cover(i),false);
        }
    }

    private void environment() {
        for (int i=0;i<4;i++) {
            var mine=mines[i];
            if (mine.cool==0 || mine.claimed) continue;
            Vec3 p=zone(i);
            if (now%8==0) mote(now>=mine.cool?ParticleTypes.END_ROD:ParticleTypes.FLAME,p.add(0,1.2,0));
            if (now<mine.cool && now%20==0) for (var m : members)
                if (m.feet().distanceToSqr(p)<2.25 && kit(m).stable<=now) damage(m,.025f);
        }
        if (now>=RING && now%5==0) for (var m : members) {
            Vec3 d=m.feet().subtract(center());
            if (Math.abs(d.x)<1.5 && Math.abs(d.z)>4 && Math.abs(d.z)<9 && kit(m).stable<=now)
                impulse(m,new Vec3(-d.x*.045,.09,-Math.signum(d.z)*.09));
        }
        for (var m : members) if (onDeck(m.feet()) && m.player().onGround()
                && Math.abs(m.feet().y-center().y)<.1) kit(m).jumps=2;
    }

    private void encounter() {
        if (now<LAND) {
            if (now%40==0) {
                // World-class and dust silhouettes are purely distant, distinct from solid rings.
                double a=(now%1600)*Math.PI/800;
                mote(ParticleTypes.END_ROD,center().add(22*Math.sin(a),23,22*Math.cos(a)));
                if (orbit!=null) for (int n=0;n<4;n++)
                    mote(ParticleTypes.CRIT,orbit.target.add((n-2)*3,12+n,4-n));
            }
            if (orbit==null && now>=next && now+700<LAND) beginOrbit(false);
            return;
        }
        if (beast==Beast.APPROACH) {
            orbit=null;
            operating.clear();
            beast=Beast.SHIELD;
            // A disconnected ledge can fall away only where the two ground approaches remain.
            fractured=aperture(basin(0),true);
            if (site.strong() && fractured) aperture(basin(3),true);
        }
        if (beast==Beast.SWALLOW) {
            if (now>=phaseEnd) {
                if (now==phaseEnd) blast(List.of(center()),3,0);
                beast=Beast.SHIELD;
                return;
            }
            warn(center(),3,phaseEnd-now);
            if (now%4==0) for (var m : members) {
                var d=center().subtract(m.feet());
                if (d.lengthSqr()<=49 && kit(m).stable<=now)
                    impulse(m,new Vec3(d.x,0,d.z).normalize().scale(.16));
            }
        } else if (beast==Beast.EXPOSED && now>=phaseEnd) beast=Beast.SHIELD;
        else if (beast==Beast.ORBIT && orbit==null && now>=next) beginOrbit(true);
    }

    private void judgment() {
        if (shape==0) {
            if (victor!=0) holder=now<heldUntil?successor(victor,holder):null;
            return;
        }
        if (now>=until) { shape=0; return; }
        if (now<fire) {
            warn(anchor,shape==2?4:shape==1?18:20,fire-now);
            return;
        }
        if (shape==1 && now==fire) {
            hit.clear();
            blast(List.of(anchor),18,victor);
            // No terrain commit on this short tactical warning.
        } else if (shape==2 && now>=nextPulse) {
            nextPulse=now+20;
            pulses++;
            hit.clear();
            blast(List.of(point(0,-8+(pulses-1)*16.0/9)),4,victor);
        } else if (shape==3 && now%4==0) for (var m : members) {
            if (team(m)==victor || kit(m).stable>now) continue;
            var d=anchor.subtract(m.feet());
            if (d.lengthSqr()<400) impulse(m,d.normalize().scale(now>=until-12?-.34:.11));
        }
    }

    private void launch(Member m,Vec3 velocity) {
        if (!ready(m)) return;
        kit(m).anchored=0;
        impulse(m,velocity.subtract(m.player().getDeltaMovement()));
        kit(m).rail=now+24;
    }

    private void use(Member m) {
        var k=kit(m);
        switch (k.equipped) {
            case PULL, REPULSE -> {
                for (var enemy : members) if (team(enemy)!=team(m)
                        && enemy.feet().distanceToSqr(m.feet())<=25 && kit(enemy).stable<=now)
                    impulse(enemy,m.feet().subtract(enemy.feet()).normalize().scale(k.equipped==Device.PULL?.4:-.4));
            }
            case RAIL -> launch(m,center().subtract(m.feet()).normalize().scale(.6).add(0,.46,0));
            case BREAK -> {
                if (lastZone<0 || !aperture(cover(lastZone),true)) return;
                mines[lastZone].broken=true;
            }
            case REFRACT -> {
                if (lastZone<0 || !aperture(cover(lastZone),false)) return;
                mines[lastZone].broken=false;
            }
            case STABLE -> k.stable=now+80;
        }
        k.uses--;
        k.ready=now+120;
    }

    private Hint goal(Member m) {
        int side=m.guardian()?-1:1;
        if (shape>0 && team(m)!=victor) return offer(m,"star.counter",anchor,1.6,until);
        if (m.id().equals(holder)) {
            for (int i=-1;i<=1;i++) {
                var h=offer(m,i<0?"star.fall":i==0?"star.barrage":"star.singularity",point(4*i,0),1.5,heldUntil);
                if (h.actionable()) return h;
            }
            return offer(m,"star.barrage",center(),1.5,heldUntil);
        }
        switch (beast) {
            case SHIELD -> {
                for (int a : new int[]{-1,1}) {
                    var h=offer(m,"star.shield",console(a,2),1.4,0);
                    if (h.actionable()) return h;
                }
                return offer(m,"star.shield",console(side,2),1.4,0);
            }
            case SWALLOW -> { return offer(m,"star.feed",point(0,-3),1.4,phaseEnd); }
            case EXPOSED -> { return offer(m,"star.core",center(),2,phaseEnd); }
            case ENGINE -> { return offer(m,"star.engine",center(),1.5,0); }
            case DEFEATED -> {
                var k=kit(m);
                if ((k.colours&31)==31 && k.calibrated && !rallied)
                    return k.home ? offer(m,"star.home",center(),1.4,0)
                            : offer(m,"star.visit",point(0,9),1.2,0);
            }
            default -> {}
        }
        if (unlocked()) return offer(m,beast==Beast.ORBIT?"star.guide":"star.turn",console(side,0),1,orbit.lock);
        if (orbit!=null && now>=orbit.lock) return offer(m,"star.lock",orbit.target,0,orbit.impact);
        if (lastZone>=0 && !mines[lastZone].claimed)
            return offer(m,"star.cool",zone(lastZone),0,mines[lastZone].cool);
        return null;
    }

    private Hint option(Member m) {
        var k=kit(m);
        for (var station : operating.values()) if (station.actor.equals(m.id()))
            return offer(m,"star.channel",console(station.side,station.control),0,station.end);
        if (orbit!=null && now>=orbit.lock && radius(orbit.size)>0 && !orbit.guided) {
            for (var p : orbit.points) if (p.subtract(m.feet()).horizontalDistance()<=radius(orbit.size)+1)
                return offer(m,"star.escape",point(0,0),0,orbit.impact);
        }
        var goal=goal(m);
        if (goal!=null && goal.actionable()) return goal;
        if (unlocked()) for (int side : new int[]{-1,1}) for (int c=0;c<5;c++) {
            var p=console(side,c);
            if (p.distanceToSqr(m.feet())>.99 || operating.containsKey(side)) continue;
            if (c==2 && orbit.size!=Size.MEDIUM && beast!=Beast.ORBIT) continue;
            return offer(m,beast==Beast.ORBIT?"star.guide":CONTROLS.get(c),p,1,orbit.lock);
        }
        if (now>=RING && onDeck(m.feet()) && !m.player().onGround() && m.feet().y>center().y+1.25
                && k.jumps>0 && now>=k.rail) return offer(m,"star.jump",center(),25,k.jumps);
        for (int i=0;i<4;i++) {
            var p=zone(i);
            var mine=mines[i];
            if (mine.cool>0 && m.feet().distanceToSqr(p)<=2.56) {
                if (now<mine.cool) return offer(m,"star.cool",p,0,mine.cool);
                if (!mine.claimed) return offer(m,COLOURS.get(mine.colour),p,1.6,0);
                if (!mine.broken) return offer(m,"star.rock",p,1.6,0);
            }
        }
        if (k.colours!=0) for (int i=0;i<6;i++) {
            if (m.feet().distanceToSqr(socket(i))<=.81) return offer(m,DEVICES.get(i),socket(i),.9,0);
        }
        if (now>=k.rail && now>=RING) for (int a : new int[]{-1,1}) {
            if (point(a*6,0).distanceToSqr(m.feet())<=1) return offer(m,"star.sling",point(a*6,0),1,0);
            if (point(0,a*5).distanceToSqr(m.feet())<=1) return offer(m,"star.lift",point(0,a*5),1,0);
            if (point(a*4,-2).distanceToSqr(m.feet())<=1) return offer(m,"star.bind",point(a*4,-2),1,0);
        }
        if (Integer.bitCount(k.controls)>=2 && !k.calibrated && point(0,9).distanceToSqr(m.feet())<1.44)
            return offer(m,"star.calibrate",point(0,9),1.2,0);
        if (k.uses>0 && k.ready<=now && onDeck(m.feet())) return offer(m,"star.use",center(),25,0);
        return goal;
    }

    private void press(Member m,Hint h) {
        var k=kit(m);
        int control=CONTROLS.indexOf(h.key());
        if (control>=0 || h.key().equals("star.guide")) {
            if (!unlocked() || contested(m,h.point()) || revisions.getOrDefault(m.id(),-1)!=orbit.version) return;
            int side=h.point().x<center().x?-1:1;
            int index=(int)((h.point().z-center().z)/2)+2;
            operating.putIfAbsent(side,new Station(m.id(),orbit.version,side,index,now+12));
            return;
        }
        int device=DEVICES.indexOf(h.key());
        if (device>=0) {
            k.equipped=Device.values()[device];
            return;
        }
        int colour=COLOURS.indexOf(h.key());
        if (colour>=0) {
            for (int i=0;i<4;i++) if (zone(i).equals(h.point())) {
                var mine=mines[i];
                if (mine.claimed || now<mine.cool || contested(m,h.point())) return;
                mine.claimed=true;
                harvests++;
                k.colours|=1<<colour;
                k.uses=Math.min(3,k.uses+1);
                k.equipped=Device.values()[colour];
            }
            return;
        }
        switch (h.key()) {
            case "star.rock" -> {
                for (int i=0;i<4;i++) if (zone(i).equals(h.point()) && aperture(cover(i),true)) {
                    mines[i].broken=true;
                    aperture(basin(i),false);
                    impulse(m,center().subtract(m.feet()).normalize().scale(.25).add(0,.23,0));
                }
            }
            case "star.use" -> use(m);
            case "star.jump" -> {
                Vec3 d=m.player().getLookAngle();
                launch(m,new Vec3(d.x,0,d.z).normalize().scale(.56).add(0,.27,0));
                k.jumps--;
                k.rail=now+6;
            }
            case "star.bind" -> { k.anchored=now+100; k.rail=now+100; }
            case "star.sling" -> launch(m,new Vec3(h.point().x<center().x?.64:-.64,.53,0));
            case "star.lift" -> launch(m,new Vec3(0,.73,h.point().z<center().z?.29:-.29));
            case "star.shield" -> {
                if (!contested(m,h.point())) { beast=Beast.SWALLOW; phaseEnd=now+160; hit.clear(); }
            }
            case "star.feed" -> { beast=Beast.EXPOSED; phaseEnd=now+200; }
            case "star.core" -> { if (--health<=1) { beast=Beast.ORBIT; next=now+1; } }
            case "star.engine" -> {
                if (!contested(m,center())) {
                    beast=Beast.DEFEATED;
                    victor=team(m);
                    holder=m.id();
                    heldUntil=now+1800;
                }
            }
            case "star.fall","star.barrage","star.singularity" -> {
                shape=h.key().equals("star.fall")?1:h.key().equals("star.barrage")?2:3;
                anchor=h.point();
                fire=now+(shape==1?140:80);
                nextPulse=fire;
                until=fire+(shape==1?1:shape==2?200:160);
                holder=null;
                heldUntil=now;
            }
            case "star.counter" -> shape=0;
            case "star.calibrate" -> k.calibrated=true;
            case "star.visit" -> k.home=true;
            case "star.home" -> { rallied=true; mote(ParticleTypes.END_ROD,center().add(0,5,0)); }
            default -> {}
        }
    }

    @Override public void tick(Frame f) {
        if (!begin(f)) return;
        if (skipped) operating.clear();
        for (var entry : inventory.entrySet()) if (!present(entry.getKey())) {
            var k=entry.getValue();
            k.anchored=0;
            k.stable=0;
        }
        encounter();
        fall();
        stations();
        environment();
        judgment();
        for (var m : members) if (f.pressed(m) && ready(m)) {
            var old=offers.get(m.id());
            var fresh=option(m);
            if (old!=null && old.actionable() && fresh!=null && fresh.actionable()
                    && f.matches(m,fresh.key()) && old.key().equals(fresh.key()) && old.point().equals(fresh.point())) press(m,fresh);
        }
        offers.clear();
        revisions.clear();
        if (!closed) for (var m : members) {
            offers.put(m.id(),option(m));
            if (orbit!=null) revisions.put(m.id(),orbit.version);
        }
    }

    @Override public Hint hint(Member m) { return closed ? null : offers.get(m.id()); }

    @Override public void close(Site s) {
        if (closed || site!=null && !site.equals(s)) return;
        offers.clear();
        operating.clear();
        inventory.clear();
        orbit=null;
        super.close(s);
    }
}
