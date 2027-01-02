package com.myriad.game.realm.worlds;

import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.realm.CrewControl;
import com.myriad.game.realm.CrewControl.Lease;
import com.myriad.game.realm.CrewControl.Station;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Q131–147. A short double-track proving ground, with the original actors in all three stations. */
public final class MachineCity implements RealmScene {
    private enum Order {
        DRIVER, GUNNER, ENGINEER, EJECT, SWITCH, FIRE, REPAIR, BREAK, SALVAGE,
        SIEGE, SHIELD, SPEED, NORTH, SOUTH, LEG, ARMOR, FURNACE, CLAIM, CONTEST, SUMMON,
        BRACE, OVERHEAT, DISMANTLE, CEASE
    }
    private record Request(Order order, Vec3 point, long until) {}
    private record Shot(Vec3 origin, Vec3 end, long impact, int team, float power) {}
    private static final int FACTORY = 10200; // PLAYING 12:00 relative to arrival at 3:30.
    private final Map<UUID, Lease> seats = new HashMap<>();
    private final Map<UUID, Long> ready = new HashMap<>();
    private final Map<UUID, Member> live = new HashMap<>();
    private final Map<UUID, Hint> hints = new HashMap<>();
    private final int[] crystal = {0, 10, 10};
    private final int[] production = new int[3];
    private final ForgeRail.Parade parade = new ForgeRail.Parade();
    private CrewControl crew;
    private CarrierDeck deck;
    private Site site;
    private long now = -1, departure = 100, brake, wreck, boost, recharge, vent, shield;
    private long lastIncome, summoning, expires, claimedAt, nextAuto;
    private int team, track = -1, next, direction = 1, health = 3, energy = 3;
    private int armor = 2, winner, history;
    private boolean spent, deployed, leg, exposed, closed, special, peace;
    private Vec3 train;
    private Shot shot;
    private UUID claimant;
    private long since;

    @Override public List<Cell> layout(Site site) {
        var cells = new ArrayList<Cell>();
        var c = BlockPos.containing(site.center());
        for (int sign : new int[]{-1, 1}) {
            for (int x : new int[]{-8,-5,5,8}) {
                cells.add(new Cell(c.getX()+x,c.getY(),c.getZ()+sign*10,Tile.TEAL));
                cells.add(new Cell(c.getX()+x,c.getY()+1,c.getZ()+sign*10,Tile.INLAY));
            }
            // Overhead gantries clear the crew even on the inside of the garden curve.
            for (int x = -4; x <= 4; x++) {
                int z = sign * (site.cherry() && Math.abs(x) < 2 ? 6 : 5);
                cells.add(new Cell(c.getX()+x,c.getY()+3,c.getZ()+z,x%2==0 ? Tile.LIGHT : Tile.TEAL));
            }
            for (int z : new int[]{-8,-9}) for (int y=0; y<4; y++)
                cells.add(new Cell(c.getX()+2*sign,c.getY()+y,c.getZ()+z,y==2 ? Tile.LIGHT : Tile.TEAL));
        }
        for (int x=-2;x<=2;x++) for (int z=-10;z<=-7;z++)
            cells.add(new Cell(c.getX()+x,c.getY()+4,c.getZ()+z,x==0 ? Tile.INLAY : Tile.TEAL));
        return cells;
    }

    @Override public boolean seated(UUID actor) { return seats.containsKey(actor); }
    @Override public Hint hint(Member viewer) { return hints.get(viewer.id()); }
    public Vec3 engine() { return train; }
    public int stock(boolean guardian) { return crystal[guardian ? 1 : 2]; }
    public int protocol() { return winner; }

    private int faction(Member m) { return m.guardian() ? 1 : 2; }
    private Vec3 point(int x, int z) { return site.center().add(x,0,z); }
    private Vec3 seat(Station s) { return train.add((1-s.ordinal())*1.24,0,0); }
    private boolean active() { return summoning != 0 && now >= summoning && now < expires; }
    private boolean pilot(Member m) { return m.canAct() && !m.interrupted() && m.player().isAlive(); }
    private boolean near(Member m, Vec3 p) {
        return Math.abs(m.feet().y-p.y)<.65 && m.feet().distanceToSqr(p)<=2.56;
    }

    @Override public void tick(Frame frame) {
        if (closed || frame.tick() <= now || site != null && !site.equals(frame.site())) return;
        if (site == null) {
            site = frame.site();
            deck = new CarrierDeck(site);
            crew = new CrewControl(site.session(), EnumSet.allOf(Station.class));
            train = point(-6,0);
        }
        now = frame.tick();
        live.clear();
        for (var m : frame.members()) if (m.player().level()==site.level() && m.player().isAlive()) live.put(m.id(),m);
        for (var lease : List.copyOf(seats.values())) {
            var m=live.get(lease.actor());
            if (m==null || !pilot(m) || faction(m)!=team || !near(m,seat(lease.station()))) release(lease,false);
        }
        if (seats.isEmpty() && !active()) team = 0;
        if (!deployed && active()) {
            evacuate();
            deployed = true;
            team = winner;
            health = 5;
            energy = 3;
            brake = wreck = 0;
            departure = now + 40;
            nextAuto = now + 80;
        }
        if (expires != 0 && now >= expires) {
            evacuate();
            expires = summoning = 0;
            team = 0;
            health = 3;
        }
        if (now >= recharge) {
            energy = Math.min(3, energy+1);
            recharge = now+100;
        }
        if (now/400 > lastIncome) {
            lastIncome = now/400;
            for (int i=1;i<=2;i++) crystal[i]=Math.min(100,crystal[i]+2);
        }
        moveTrain();
        resolveShot();
        if (closed) return;
        // Resolve all admissions against one common state. A tie between teams stays neutral.
        Map<UUID, Request> intents = new HashMap<>();
        int boarding = 0;
        for (var m : live.values()) {
            var request = option(m);
            var prior = hints.get(m.id());
            if (!frame.pressed(m) || !allowed(m, request) || prior == null || !prior.actionable()
                    || !frame.matches(m,prior.key()) || !prior.key().equals(key(request))) continue;
            intents.put(m.id(), request);
            if (boarding(request.order)) boarding |= faction(m);
        }
        boolean clash = intents.values().stream().anyMatch(r -> r.order==Order.NORTH)
                && intents.values().stream().anyMatch(r -> r.order==Order.SOUTH);
        for (var id : intents.keySet().stream().sorted().toList()) {
            var m = live.get(id);
            var req = intents.get(id);
            if (boarding(req.order) && boarding==3) continue;
            if (clash && (req.order==Order.NORTH || req.order==Order.SOUTH)) continue;
            var current = option(m);
            if (current.order != req.order || !allowed(m,current)) continue;
            if (perform(m, current.order)) ready.put(id, now+12);
        }
        capture();
        if (active() && brake == 0 && now >= nextAuto && shot == null && !occupied(Station.GUNNER)) {
            nextAuto = now+100;
            fire(point(direction*7,0), .12f);
        }
        parade.update(site,deck,now,production[1],production[2]);
        present();
        hints.clear();
        for (var m : live.values()) {
            var r = option(m);
            hints.put(m.id(),new Hint(key(r),r.point,(int)Math.max(0,Math.max(r.until,ready.getOrDefault(m.id(),0L))-now),allowed(m,r)));
        }
    }

    private void release(Lease lease, boolean eject) {
        if (!crew.exit(lease)) return;
        seats.remove(lease.actor());
        Member m = live.get(lease.actor());
        if (!eject || m == null || !near(m,seat(lease.station()))) return;
        for (int sign : new int[]{-1,1}) {
            var dest = seat(lease.station()).add(0,0,sign*2.3);
            if (deck.land(m,dest)) return;
        }
    }

    private void evacuate() {
        for (var lease : List.copyOf(seats.values())) release(lease,true);
    }

    private void moveTrain() {
        if (brake != 0) {
            if (now < brake) return;
            evacuate();
            team=0;
            brake=0;
            wreck=now+240;
            if (active()) expires=now;
            return;
        }
        if (wreck != 0) {
            if (now < wreck) return;
            resetTrain();
        }
        if (now < departure || now%4 != 0) return;
        double speed = boost>now ? .56 : site.strong() ? .36 : .28;
        double x = Math.clamp(train.x-site.center().x + direction * speed, -6, 6);
        Vec3 old = train;
        train = ForgeRail.point(site, x, track);
        for (var lease : List.copyOf(seats.values())) {
            var m = live.get(lease.actor());
            var dst = seat(lease.station());
            if (!deck.carry(m,dst.add(old.subtract(train)),dst)) {
                release(lease,false);
                if (m.player().getDeltaMovement().y>.1) {
                    m.player().setDeltaMovement(m.player().getDeltaMovement().add(train.subtract(old).scale(.25)));
                    m.player().syncVelocity=true;
                }
            }
        }
        if (x*direction >= 6) {
            if (team!=0 && occupied(Station.DRIVER)) {
                crystal[team] = Math.min(100, crystal[team]+15);
                if (track==1) special=true;
            }
            direction = -direction;
            track = next != 0 ? next : now>=5400 ? -track : -1;
            next = 0;
            departure = now+100;
        }
    }

    private void resetTrain() {
        wreck = 0;
        health=3;
        team=0;
        train=point(-6*direction,0);
        departure=now+100;
    }

    private boolean occupied(Station s) {
        return seats.values().stream().anyMatch(l -> l.station()==s);
    }

    private static boolean boarding(Order o) {
        return o==Order.DRIVER || o==Order.GUNNER || o==Order.ENGINEER;
    }

    private String key(Request req) { return "machine."+req.order.name().toLowerCase(java.util.Locale.ROOT); }

    private boolean allowed(Member m, Request req) {
        if (boarding(req.order) && (com.myriad.game.lobby.RecallSystem.isChanneling(m.player())
                || com.myriad.player.PlayerDataProvider.get(m.player()).getPlacementType()!=0)) return false;
        if (!pilot(m) || !near(m,req.point) || now < ready.getOrDefault(m.id(),0L)) return false;
        return switch (req.order) {
            case CONTEST, OVERHEAT, BRACE -> false;
            case SPEED, SIEGE, SHIELD -> crystal[faction(m)] >= 5;
            case BREAK, DISMANTLE -> shield<=now;
            case FIRE -> energy>0 && shot==null && now>=vent;
            case REPAIR -> crystal[team]>=2;
            default -> true;
        };
    }

    private Request option(Member m) {
        var lease = seats.get(m.id());
        if (lease!=null) {
            Vec3 p = seat(lease.station());
            if (brake!=0 || m.player().isShiftKeyDown()) return new Request(Order.EJECT,p,brake);
            return switch (lease.station()) {
                case DRIVER -> new Request(Order.SWITCH,p,0);
                case GUNNER -> new Request(energy==0 || vent>now || shot!=null ? Order.OVERHEAT : Order.FIRE,p,
                        Math.max(vent,energy==0 ? recharge : 0));
                case ENGINEER -> new Request(Order.REPAIR,p,0);
            };
        }
        int f=faction(m);
        int side=f==1 ? -1 : 1;
        var local = new ArrayList<Request>();
        if (brake!=0) local.add(new Request(Order.BRACE,train,brake));
        else if (wreck!=0) local.add(new Request(Order.SALVAGE,train,wreck));
        else if (team==0 || team==f) {
            for (var station:Station.values()) if (!occupied(station))
                local.add(new Request(Order.valueOf(station.name()),seat(station),0));
        } else {
            local.add(new Request(Order.DISMANTLE,train,0));
            local.add(new Request(Order.BREAK,point(0,track*7),0));
        }
        local.add(new Request(Order.SIEGE,point(8*side,-7),0));
        local.add(new Request(Order.SHIELD,point(8*side,7),0));
        local.add(new Request(Order.SPEED,point(5*side,8),0));
        local.add(new Request(Order.NORTH,point(-4,3),0));
        if (now>=5400) local.add(new Request(Order.SOUTH,point(4,3),0));
        Request goal = local.getFirst();
        if (now>=FACTORY) {
            if (!leg) goal = new Request(Order.LEG,point(-3,-7),0);
            else if (!exposed) goal = new Request(Order.ARMOR,point(0,-9),0);
            else if (armor>0) goal = new Request(Order.FURNACE,point(3,-7),0);
            else if (winner==0) goal = new Request(contested() ? Order.CONTEST : Order.CLAIM,
                    point(0,-7),claimant==null ? 0 : since+40);
            else if (f==winner && summoning==0 && now<claimedAt+1800 && !spent)
                goal = new Request(Order.SUMMON,point(0,8),claimedAt+1800);
            else if (!peace && special && history==7) goal = new Request(Order.CEASE,point(0,-9),0);
            local.add(goal);
        }
        return local.stream().filter(r -> near(m,r.point))
                .min(Comparator.comparingDouble(r->m.feet().distanceToSqr(r.point))).orElse(goal);
    }


    private boolean perform(Member m, Order o) {
        int f=faction(m);
        if (boarding(o)) {
            var station = Station.valueOf(o.name());
            var lease = crew.board(m.id(), station);
            if (lease==null) return false;
            if (!deck.land(m,seat(station))) {
                crew.exit(lease);
                return false;
            }
            seats.put(m.id(),lease);
            team=f;
            return true;
        }
        var lease=seats.get(m.id());
        if (lease!=null && !crew.accept(m.id(),lease,now)) return false;
        switch (o) {
            case EJECT -> release(lease,true);
            case SWITCH -> {
                if (now>=5400) divert(next==0 ? -track : -next);
                boost=now+48;
            }
            case FIRE -> {
                var aim=m.player().getLookAngle().multiply(1,0,1).normalize();
                if (aim.lengthSqr()<.1) aim=new Vec3(direction,0,0);
                fire(train.add(aim.scale(12)),active() ? .28f : production[f]==1 ? .21f : .15f);
                energy--;
                vent=now+52;
            }
            case REPAIR -> {
                crystal[f]-=2;
                health=Math.min(active()?5:3,health+1);
                energy=Math.min(3,energy+1);
                shield=now+40;
            }
            case BREAK, DISMANTLE -> {
                if (shield>now) return false;
                health-=o==Order.BREAK ? 3 : 1;
                if (health<=0) brake=now+60;
            }
            case SALVAGE -> {
                crystal[f]=Math.min(100,crystal[f]+20);
                resetTrain();
            }
            case SIEGE, SHIELD, SPEED -> {
                crystal[f]-=5;
                production[f]=o==Order.SIEGE ? 1 : o==Order.SHIELD ? 2 : 3;
                history |= 1<<(production[f]-1);
                if (team==f && production[f]==2) shield=now+100;
                if (team==f && production[f]==3) boost=now+100;
            }
            case NORTH, SOUTH -> divert(o==Order.NORTH ? -1 : 1);
            case LEG -> leg=true;
            case ARMOR -> exposed=true;
            case FURNACE -> armor--;
            case CLAIM -> {
                if (claimant==null) { claimant=m.id(); since=now; }
            }
            case SUMMON -> { summoning=now+120; expires=summoning+700; spent=true; }
            case CEASE -> peace=true;
            default -> { return false; }
        }
        return true;
    }

    private void divert(int side) { next=side; parade.divert(side); }

    private boolean contested() {
        int teams=0;
        for (var m : live.values()) if (pilot(m) && near(m,point(0,-7)) && !seated(m.id())) teams|=faction(m);
        return teams==3;
    }

    private void capture() {
        if (claimant==null) return;
        var m=live.get(claimant);
        if (m==null || !pilot(m) || !near(m,point(0,-7)) || contested() || seated(m.id())) claimant=null;
        else if (now-since>=40) {
            winner=faction(m);
            claimant=null;
            claimedAt=now;
        }
    }

    private void fire(Vec3 end, float power) {
        var d = end.subtract(site.center());
        shot=new Shot(train,site.center().add(Math.clamp(d.x,-9,9),0,Math.clamp(d.z,-9,9)),now+32,team,power);
    }

    private void resolveShot() {
        if (shot==null || now<shot.impact) return;
        var s=shot;
        shot=null;
        if (now>s.impact+2) return;
        Vec3 line=s.end.subtract(s.origin);
        for (var m:List.copyOf(live.values())) {
            if (faction(m)==s.team || !m.player().isAlive()) continue;
            double t=Math.clamp(m.feet().subtract(s.origin).dot(line)/Math.max(.001,line.lengthSqr()),0,1);
            if (s.origin.add(line.scale(t)).distanceToSqr(m.feet())<=1.44)
                NpcCombat.environmentHit(m.player(),m.player().getMaxHealth()*s.power,DamageCalc.Kind.MAGIC);
            if (closed) return;
        }
    }

    private void present() {
        if (now%4!=0) return;
        for (var s:Station.values()) deck.mark(s.name(),seat(s).add(0,.07,0),
                wreck!=0 ? Items.BLACKSTONE : switch (s) {
                    case DRIVER -> Items.GOLD_BLOCK;
                    case GUNNER -> Items.REDSTONE_BLOCK;
                    case ENGINEER -> Items.IRON_BLOCK;
                },1.25f,.16f);
        if (brake!=0) deck.circle(train,2,true);
        if (shot!=null) for (int i=0;i<=8;i++) {
            var v=shot.origin.lerp(shot.end,i/8d);
            site.level().sendParticles(net.minecraft.core.particles.ParticleTypes.FLAME,v.x,v.y+.25,v.z,1,0,0,0,0);
        }
        if (now%12==0) {
            deck.circle(point(0,track*7),.7,false);
            if (summoning>now) deck.circle(point(0,8),2,true);
            if (now>=FACTORY && winner==0)
                deck.circle(!leg ? point(-3,-7) : !exposed ? point(0,-9)
                        : armor>0 ? point(3,-7) : point(0,-7),1,false);
        }
    }

    @Override public void close(Site ignored) {
        closed=true;
        if (crew!=null) crew.destroy();
        if (deck!=null) deck.clear();
        seats.clear();
        live.clear();
        hints.clear();
        ready.clear();
        claimant=null;
        shot=null;
    }
}
