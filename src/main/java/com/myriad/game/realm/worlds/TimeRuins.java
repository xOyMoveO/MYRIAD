package com.myriad.game.realm.worlds;

import com.myriad.character.ability.ActionTime;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.realm.EraBridge;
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

/** Q176–200. Activation is the 03:30 opening of the two wings. All work is local to this scene. */
public final class TimeRuins extends TimeStarScene {
    private static final int BELLS = 5400, TIDE = 10200;
    private final EraBridge north = new EraBridge(), south = new EraBridge();
    private EraBridge.View dawn, dusk;
    private final Set<UUID> slowed = new HashSet<>();
    private final Set<Integer> repairs = new HashSet<>();
    private final Map<UUID, Mark> marks = new HashMap<>();
    private final Map<UUID, Channel> channels = new HashMap<>();
    private final Map<UUID, Echo> echoes = new HashMap<>();
    private final Map<UUID, Long> ward = new HashMap<>();
    private final Map<UUID, Long> failed = new HashMap<>();
    private final Map<UUID, Long> riding = new HashMap<>();
    private final Map<UUID, Hint> offers = new HashMap<>();
    private final List<Bolt> bolts = new ArrayList<>();
    private final List<Camp> camps = List.of(new Camp(-8,-8,"sand"), new Camp(8,-8,"deer"),
            new Camp(-8,8,"guard"), new Camp(8,8,"giant"), new Camp(0,9,"hunter"));
    private int part, startTeam, endTeam, hp = 12, shield, victor, choice;
    private long heldUntil, castAt, effectUntil, freezeUntil, nextAttack = TIDE, impact;
    private long treeCycle = -1, gateCycle = -1, fixedCycle = -1;
    private int attack;
    private UUID holder;
    private Vec3 target, anchor;
    private boolean tide;
    private record Mark(Vec3 point, long expires, int side) {}
    private record Channel(String key, long end, Vec3 point) {}
    private record Pose(Vec3 feet, float yaw, boolean attacking) {}
    private static final class Echo {
        final List<Pose> recording = new ArrayList<>(100);
        int frame;
        boolean pressing;
    }
    private static final class Camp {
        final int x, z;
        final String name;
        long respawn;
        int hits;
        Camp(int x, int z, String name) { this.x = x; this.z = z; this.name = name; }
    }
    public record Status(boolean dawnPast, boolean duskPast, int gears, int start, int end, int health,
                         int shield, int winner, UUID holder, long heldUntil, int choice, int flights) {}
    public Status status() {
        return new Status(past(dawn), past(dusk), repairs.size(), startTeam, endTeam, hp, shield, victor,
                holder, heldUntil, choice, bolts.size());
    }

    @Override public List<Cell> layout(Site s) {
        var out = new ArrayList<Cell>();
        for (int side : new int[]{-1,1}) {
            int z = side * 5;
            for (int x = -7; x <= 7; x++) {
                out.add(cell(s,x,2,z,Math.abs(x) <= 2 ? Tile.CARVED : side < 0 ? Tile.MARBLE : Tile.TEAL));
            }
            for (int a : new int[]{-1,1}) {
                out.add(cell(s,8*a,1,z,Tile.TRIM));
                out.add(cell(s,9*a,0,z,Tile.SAND));
                for (int y=0; y<=4; y++) out.add(cell(s,6*a,y,9*side,
                        y == 4 ? Tile.LIGHT : s.cherry() ? Tile.TEAL : Tile.RIB));
                for (int y=0; y<3; y++) out.add(cell(s,2*a,y,8*side,Tile.RIB));
                out.add(cell(s,a*6,3,side*8,Tile.CARVED));
                out.add(cell(s,a*6,3,side*7,Tile.CARVED));
                for (int y=0; y<2; y++) out.add(cell(s,6*a,y,3*side,Tile.CARVED));
            }
            for (int x=-2;x<=2;x++) out.add(cell(s,x,3,8*side,x==0 ? Tile.INLAY : Tile.TRIM));
            out.add(cell(s,0,2,8*side,side<0 ? Tile.INLAY : Tile.LAPIS));
        }
        // Clock face above the two unobstructed palace exits, with a broken minute hand.
        for (int x=-4;x<=4;x++) for (int y=5;y<=13;y++) {
            int r = x*x+(y-9)*(y-9);
            if (r>=13 && r<=18) out.add(cell(s,x,y,0,x==0 || y==9 ? Tile.LIGHT : Tile.INLAY));
            else if (x==0 && y>=9 || y==9 && x<0 && x>=-2) out.add(cell(s,x,y,0,Tile.TEAL));
        }
        return List.copyOf(out);
    }

    private boolean active() { return choice > 0 && now >= castAt && now < effectUntil; }
    private boolean past(EraBridge.View v) { return active() && choice <= 2 ? choice == 1 : v != null && v.past(); }
    private Vec3 clock(int side) { return point(0,side*7); }
    private Vec3 plate() { return point(-3,7); }
    private Vec3 gear(int i) { return point(4*(i-1),-3); }
    private Vec3 pivot() { return point(0,0); }
    private BlockPos block(int x, int y, int z) { return BlockPos.containing(site.center()).offset(x,y,z); }

    private void rebuild() {
        for (int side : new int[]{-1,1}) {
            var v = side<0 ? dawn : dusk;
            boolean ancient = past(v);
            boolean intact = active() && choice<=2 ? ancient : v.walkable();
            var span = new ArrayList<BlockPos>();
            for (int x=-2;x<=2;x++) span.add(block(x,2,5*side));
            aperture(span,!intact);
            for (int a : new int[]{-1,1}) {
                boolean old = site.strong() && a>0 ? past(side<0 ? dusk : dawn) : ancient;
                aperture(List.of(block(6*a,3,side*8),block(6*a,3,side*7)),!old && treeCycle != v.cycle());
                aperture(List.of(block(6*a,0,side*3),block(6*a,1,side*3)),!old && gateCycle != v.cycle());
            }
        }
    }

    private void calendar() {
        // The one tide aligns both clock districts once. No action progress is used to compute this.
        tide = now >= TIDE;
        var previous = dawn;
        dawn = north.advance(now + (tide ? 600 : 0));
        var oldSouth = dusk;
        dusk = south.advance(now + (tide ? 2400 : 1800));
        if (choice != 0 && now >= effectUntil) choice = 0;
        if (now % 20 == 0 || !dawn.equals(previous) || !dusk.equals(oldSouth)
                || now == castAt || now == effectUntil || skipped) rebuild();
        if (now % 10 == 0) {
            long t = (now + (tide ? 600 : 0)) % 1800;
            if (t >= 1340 || now >= TIDE-300 && !tide)
                for (int z : new int[]{-5,5}) for (int x=-2;x<=2;x++)
                    mote(ParticleTypes.SOUL_FIRE_FLAME,point(x,z).add(0,3.2,0));
        }
    }

    private void record(Member m) {
        Echo echo = echoes.get(m.id());
        if (echo == null) return;
        if (!onDeck(m.feet()) || past(dusk)) { echoes.remove(m.id()); return; }
        if (echo.recording.size()<100) {
            echo.recording.add(new Pose(m.feet(),m.player().getYRot(),m.player().isSwinging()));
        } else {
            Pose pose = echo.recording.get(echo.frame++);
            echo.pressing = pose.feet.distanceToSqr(plate()) <= 1.44;
            if (now%3==0) {
                double yaw = Math.toRadians(pose.yaw);
                mote(ParticleTypes.END_ROD,pose.feet.add(0,.3,0));
                mote(ParticleTypes.END_ROD,pose.feet.add(-Math.sin(yaw)*.4,1.4,Math.cos(yaw)*.4));
                if (pose.attacking) mote(ParticleTypes.CRIT,pose.feet.add(0,1,0));
            }
            if (echo.frame==100) echoes.remove(m.id());
        }
    }

    private void channel(Member m) {
        Channel c = channels.get(m.id());
        if (c==null) return;
        boolean recall = c.key.equals("time.return");
        if (!ready(m) || c.point.distanceToSqr(m.feet())>1.44 || recall && !marks.containsKey(m.id())
                || !recall && (!past(dawn) || contested(m,c.point) || victor!=0)) {
            channels.remove(m.id());
        } else if (now >= c.end) {
            channels.remove(m.id());
            if (recall) {
                var mark = marks.remove(m.id());
                if (mark != null && !transfer(m,mark.point)) failed.put(m.id(),now+30);
            } else startTeam = team(m);
        }
    }

    private final class Bolt {
        final UUID id = UUID.randomUUID();
        final EraBridge.Flight flight = new EraBridge.Flight(id, now);
        final Vec3 start = pivot().add(0,1,0);
        final Vec3 direction;
        Vec3 pos = start;
        Bolt(Vec3 aim) { direction = aim.add(0,1,0).subtract(start).normalize(); }
        boolean done() {
            if (now < freezeUntil || active() && choice==3) flight.pause(now);
            double work = flight.step(now,56,site.level().getGameTime(),pos.x < start.x ? .65 : 1.25,
                    now < freezeUntil || active() && choice==3);
            Vec3 next = start.add(direction.scale(work*.22));
            BlockPos b = BlockPos.containing(next);
            if (!onDeck(next) || !site.level().getBlockState(b).getCollisionShape(site.level(),b).isEmpty())
                return true;
            pos = next;
            if (now%2==0) mote(ParticleTypes.END_ROD,pos);
            for (var m : members) if (onDeck(m.feet()) && m.player().getBoundingBox().inflate(.1).contains(pos)) {
                damage(m,.09f);
                return true;
            }
            return work>=56;
        }
    }

    private void stopField() {
        for (var id : slowed) ActionTime.remove(id,site.session(),"still");
        slowed.clear();
    }

    private void field() {
        stopField();
        if (!active() || choice!=3) return;
        long end=site.level().getGameTime()+2;
        for (var flight : AbilityRuntime.trackedProjectiles(site.level())) {
            if (flight.owner()==null || !onDeck(flight.position())) continue;
            for (var m : members) if (m.player()==flight.owner() && team(m)!=victor) {
                ActionTime.apply(flight.flightId(),site.session(),"still",.65,end);
                slowed.add(flight.flightId());
                break;
            }
        }
    }

    private void keeper() {
        if (!tide || hp<=0) return;
        if (impact>0 && now>=impact) {
            if (now==impact) {
                if (attack==0 && target.distanceToSqr(pivot())>1 && bolts.size()<8) bolts.add(new Bolt(target));
                if (attack==3 && (startTeam==0 || startTeam!=endTeam)) shield = 2;
                if (attack!=3) for (var m : members) if (target.distanceToSqr(m.feet()) <= (attack==1 ? 16 : 4)) {
                    damage(m,.11f);
                    if (attack==1 && onDeck(m.feet())) ActionTime.apply(m.id(),site.session(),"ruins",.65,
                            site.level().getGameTime()+30);
                }
            }
            impact=0;
            nextAttack=now+60;
        }
        if (impact==0 && now>=nextAttack) {
            attack = hp>9 ? 0 : hp>6 ? 1 : hp>3 ? 2 : 3;
            if (attack!=2 || target==null) target = attack==0
                    ? members.stream().filter(m -> onDeck(m.feet())).map(Member::feet).findFirst().orElse(pivot())
                    : pivot();
            impact=now+80;
        }
        if (startTeam!=0 && startTeam==endTeam) shield=0;
        if (impact>0 && now%5==0) for (int i=0;i<12;i++) {
            double r = attack==1 ? 4 : 2, a=i*Math.PI/6;
            mote(ParticleTypes.SOUL_FIRE_FLAME,target.add(r*Math.sin(a),.2,r*Math.cos(a)));
        }
    }

    @Override public void tick(Frame f) {
        if (!begin(f)) return;
        if (skipped) { channels.clear(); echoes.clear(); bolts.clear(); }
        marks.entrySet().removeIf(e -> e.getValue().expires<=now || !present(e.getKey()));
        channels.keySet().removeIf(id -> !present(id));
        echoes.keySet().removeIf(id -> !present(id));
        ward.keySet().removeIf(id -> !present(id));
        failed.keySet().removeIf(id -> !present(id));
        calendar();
        if (victor!=0 && now<heldUntil && choice==0) holder=successor(victor,holder);
        else holder=null;
        for (var m : members) {
            record(m);
            channel(m);
            Mark mark=marks.get(m.id());
            if (mark!=null && now%6==0) mote(ParticleTypes.END_ROD,mark.point.add(0,.25,0));
        }
        field();
        keeper();
        bolts.removeIf(Bolt::done);
        for (var m : members) if (f.pressed(m) && ready(m)) {
            Hint old=offers.get(m.id()), h=option(m);
            if (old!=null && old.actionable() && h!=null && h.actionable()
                    && f.matches(m,h.key()) && old.key().equals(h.key()) && old.point().equals(h.point())) press(m,h);
        }
        offers.clear();
        if (!closed) for (var m : members) offers.put(m.id(),option(m));
    }

    @Override public Hint hint(Member m) { return closed ? null : offers.get(m.id()); }

    private Hint objective(Member m) {
        if (victor!=0) {
            if (choice!=0 && team(m)!=victor) return offer(m,"time.break",anchor,1.6,effectUntil);
            if (holder!=null && holder.equals(m.id())) {
                for (int i=-1;i<=1;i++) {
                    var h=offer(m,i<0?"time.past":i>0?"time.ashes":"time.still",point(4*i,0),1.6,heldUntil);
                    if (h.actionable()) return h;
                }
                return offer(m,"time.still",pivot(),1.6,heldUntil);
            }
            return null;
        }
        if (now>=BELLS) {
            if (past(dawn) && startTeam!=team(m)) {
                for (int i=0;i<3;i++) if (!repairs.contains(i)) return offer(m,"time.gear",gear(i),1.3,0);
                return offer(m,"time.start",clock(-1),1.2,0);
            }
            if (!past(dusk) && endTeam!=team(m)) {
                if (part==0) return offer(m,"time.part",point(3,7),1.2,0);
                var echo=echoes.get(m.id());
                if (echo==null) return offer(m,"time.record",plate(),1.2,0);
                if (echo.recording.size()<100) return offer(m,"time.wait",plate(),0,now+100-echo.recording.size());
                return offer(m,"time.end",clock(1),echo.pressing ? 1.2 : 0,now+100-echo.frame);
            }
            if (tide && startTeam==team(m) && endTeam==team(m)) {
                if (hp==0) return offer(m,"time.claim",pivot(),1.5,0);
                return offer(m,hp>9?"time.young":hp>6?"time.old":hp>3?"time.yesterday":"time.eternal",
                        pivot(),2.3,impact);
            }
        }
        if (canFix()) return offer(m,"time.fix",point(0,-5),1.3,now+1400-(now+(tide?600:0))%1800);
        if (past(dawn) && treeCycle<dawn.cycle()+1 && dawn.phase()==EraBridge.Phase.STABLE)
            return offer(m,"time.tree",point(-4,-7),1.3,0);
        if (past(dawn) && gateCycle<dawn.cycle()+1 && dawn.phase()==EraBridge.Phase.STABLE)
            return offer(m,"time.gate",point(4,-7),1.3,0);
        return offer(m,"time.watch",point(0,-2),0,now<BELLS ? BELLS : !tide ? TIDE : now+1800-(now+600)%1800);
    }

    private boolean canFix() {
        return dawn.past() && past(dawn) && dawn.phase()==EraBridge.Phase.STABLE && fixedCycle!=dawn.cycle()+1;
    }

    private Hint option(Member m) {
        var id=m.id();
        var c=channels.get(id);
        if (c!=null) return offer(m,"time.channel",c.point,0,c.end);
        if (failed.getOrDefault(id,0L)>now) return offer(m,"time.failed",m.feet(),0,failed.get(id));
        var goal=objective(m);
        if (goal!=null && goal.actionable()) return goal;
        for (var mark : marks.values()) if (mark.side!=team(m) && mark.point.distanceToSqr(m.feet())<2.25)
            return offer(m,"time.erase",mark.point,1.5,mark.expires);
        var mark=marks.get(id);
        if (mark!=null && mark.point.distanceToSqr(m.feet())>4 && onDeck(m.feet()))
            return offer(m,"time.return",mark.point,25,mark.expires);
        for (int side : new int[]{-1,1}) {
            var p=point(8*side,0);
            if (m.feet().distanceToSqr(p)<=1 && mark==null) return offer(m,"time.mark",p,1,0);
            if (now>=riding.getOrDefault(id,0L)) {
                if (m.feet().distanceToSqr(point(side*4,3))<=1.21)
                    return offer(m,"time.door",point(side*4,3),1.1,0);
                if (m.feet().distanceToSqr(point(side*5,-5))<=1)
                    return offer(m,"time.rise",point(side*5,-5),1,0);
                var ledge=point(5*side,-5).add(0,3,0);
                if (m.feet().distanceToSqr(ledge)<=1) return offer(m,"time.pendulum",ledge,1,0);
            }
        }
        if (m.feet().distanceToSqr(point(0,3))<=1.44)
            return offer(m,now<freezeUntil?"time.release":"time.freeze",point(0,3),1.2,freezeUntil);
        for (var camp : camps) {
            var p=point(camp.x,camp.z);
            if (camp.respawn<=now && p.distanceToSqr(m.feet())<=1.44)
                return offer(m,camp.name.equals("deer") && m.feet().x>p.x+.25
                        ? "time.free" : "time."+camp.name,p,1.2,0);
        }
        if (choice!=0 && now<castAt) return offer(m,"time.warning",anchor,0,castAt);
        if (impact>now && m.feet().distanceToSqr(target)<25) return offer(m,"time.dodge",point(0,-6),0,impact);
        return goal;
    }

    private void press(Member m, Hint h) {
        var id=m.id();
        switch (h.key()) {
            case "time.fix" -> { if (north.reinforce()) fixedCycle=dawn.cycle()+1; }
            case "time.tree" -> treeCycle=dawn.cycle()+1;
            case "time.gate" -> gateCycle=dawn.cycle()+1;
            case "time.gear" -> { for (int i=0;i<3;i++) if (gear(i).equals(h.point())) repairs.add(i); }
            case "time.start" -> {
                if (!contested(m,h.point())) channels.put(id,new Channel(h.key(),now+30,h.point()));
            }
            case "time.part" -> part=1;
            case "time.record" -> echoes.put(id,new Echo());
            case "time.end" -> {
                if (!contested(m,h.point())) { endTeam=team(m); echoes.remove(id); }
            }
            case "time.mark" -> marks.put(id,new Mark(h.point(),now+240,team(m)));
            case "time.erase" -> marks.entrySet().removeIf(entry -> {
                Mark mark=entry.getValue();
                if (mark.side==team(m) || !mark.point.equals(h.point())) return false;
                // Cancel only recalls. A bell channel does not depend on its owner's mark.
                var c=channels.get(entry.getKey());
                if (c!=null && c.key.equals("time.return")) channels.remove(entry.getKey());
                return true;
            });
            case "time.return" -> channels.put(id,new Channel(h.key(),now+30,m.feet()));
            case "time.freeze" -> freezeUntil=now+40;
            case "time.release" -> freezeUntil=now;
            case "time.door","time.rise","time.pendulum" -> {
                var dest=h.key().equals("time.rise") ? h.point().add(0,3,0)
                        : h.point().add(2*(site.center().x-h.point().x),0,0);
                if (transfer(m,dest)) riding.put(id,now+40);
                else failed.put(id,now+30);
            }
            case "time.sand","time.guard","time.giant","time.hunter","time.deer","time.free" -> {
                for (var camp : camps) if (point(camp.x,camp.z).equals(h.point())) {
                    boolean release=h.key().equals("time.free");
                    if (!release && ++camp.hits < (camp.name.equals("giant")?3:2)) break;
                    camp.hits=0;
                    camp.respawn=now+1800;
                    if (release) treeCycle=dawn.cycle()+1;
                    else ward.put(id,now+300);
                    break;
                }
            }
            case "time.young","time.old","time.yesterday","time.eternal" -> {
                if (shield>0) shield--;
                else if (--hp==0) { impact=0; bolts.clear(); }
            }
            case "time.claim" -> {
                if (!contested(m,pivot())) { victor=team(m); holder=id; heldUntil=now+1800; }
            }
            case "time.past","time.ashes","time.still" -> {
                choice=h.key().equals("time.past")?1:h.key().equals("time.ashes")?2:3;
                anchor=h.point();
                holder=null;
                heldUntil=now;
                castAt=now+80;
                effectUntil=castAt+(choice==3?160:500);
            }
            case "time.break" -> { choice=0; stopField(); rebuild(); }
            default -> {}
        }
    }

    @Override void damage(Member m, float percent) {
        if (ward.getOrDefault(m.id(),0L)>now) { ward.remove(m.id()); return; }
        super.damage(m,percent);
    }

    @Override public void close(Site s) {
        if (closed || site!=null && !site.equals(s)) return;
        if (site!=null) ActionTime.clearOwner(s.session());
        offers.clear();
        marks.clear();
        echoes.clear();
        channels.clear();
        bolts.clear();
        super.close(s);
    }
}
