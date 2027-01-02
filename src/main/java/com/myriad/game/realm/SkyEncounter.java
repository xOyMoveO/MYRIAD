package com.myriad.game.realm;

import com.myriad.game.Faction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Server-side objective resolver. Combat supplies confirmed hits and one ordered roster per tick.
 * The fortress may target only surveyed sites. No arbitrary coordinates or structure damage path.
 */
public final class SkyEncounter {
    public enum Phase { SEALED, RINGS, WARDEN, CORE, HELD, WARNING, FORTRESS, SPENT, FINISHED }
    public enum Site {
        SPRING(new Vec3(.5,81,-29.5)), FORGE(new Vec3(.5,80,38.5)), MID(new Vec3(.5,81,.5));
        public final Vec3 center;
        Site(Vec3 center) { this.center = center; }
    }
    public enum Attack { SWEEP, PRESSURE, BEAM, SHOCK }
    public record Seat(UUID id, Faction team) {}
    public record Actor(Vec3 feet, boolean available, boolean interrupted, boolean interacting,boolean present) {
        public Actor(Vec3 feet,boolean available,boolean interrupted,boolean interacting) {
            this(feet,available,interrupted,interacting,available);
        }
    }
    public record Snapshot(UUID match, List<Seat> seats, long tick, Phase phase, List<Integer> rings,
                           int health, UUID channel, int progress, Faction team, UUID owner,
                           long until, Site site, int power, int stones, int lit, boolean opened, boolean restored,
                           long awakenedAt, Map<UUID,Long> sequences, boolean cherry) {
        public Snapshot {
            seats = List.copyOf(seats);
            rings = List.copyOf(rings);
            sequences = Map.copyOf(sequences);
        }
    }
    // Shared with the full-rate warning pass; visual detail must never change these bounds.
    public static final double SWEEP_RADIUS=5, PRESSURE_RADIUS=4.5;
    public static final double BEAM_HALF_WIDTH=1.25, BEAM_HALF_LENGTH=9;
    public static final double SHOCK_INNER=4, SHOCK_OUTER=6;
    public static final long AWAKEN = SkyAccess.WARDEN_TICK;
    public static final Vec3 CENTER = new Vec3(.5,103,.5);
    public static final List<Vec3> ANCHORS = List.of(CENTER.add(-4,0,3), CENTER.add(4,0,3), CENTER.add(0,0,-5));
    /** Combat, travel, hints and aiming must agree on floor as well as horizontal position. */
    public record Layout(Vec3 center, List<Vec3> anchors, List<Vec3> stones, List<Vec3> stations,
                         List<Vec3> sites) {
        public Vec3 site(Site site) { return sites.get(site.ordinal()); }
        public Vec3 deck(Site site) { return site(site).add(0,9,0); }
        public Vec3 court() { return center.add(0,34,0); }
        public Vec3 gate() { return center.add(0,0,4); }
    }
    private static final Layout CLOUD=new Layout(CENTER,ANCHORS,
            SkyWind.STATIONS.stream().map(p->p.add(0,0,p.z<0?-2:2)).toList(),
            SkyWind.STATIONS,List.of(Site.SPRING.center,Site.FORGE.center,Site.MID.center));
    private static final Layout GARDEN=garden();

    private static Layout garden() {
        var west=SkyGarden.route(-1);
        var east=SkyGarden.route(1);
        // Keep the West/East garden fortress sites clear of the stair-foot ascent wells so
        // deploying or countering a fortress never collides with the ascent well interaction.
        return new Layout(SkyGarden.ALTAR,
                ANCHORS.stream().map(a->SkyGarden.ALTAR.add(a.subtract(CENTER))).toList(),
                List.of(west.get(1).add(2,0,0),east.get(1).add(-2,0,0),west.get(3),east.get(3)),
                List.of(west.get(1),east.get(1)),
                List.of(new Vec3(-17.5,81,-18.5),new Vec3(18.5,81,19.5),Site.MID.center));
    }
    public static Layout layout(boolean cherry) { return cherry ? GARDEN : CLOUD; }
    private final Layout map;
    private final UUID match;
    private final List<Seat> seats;
    private final Map<UUID,Long> sequences = new HashMap<>();
    private final int[] rings = {3,3,3};
    private Map<UUID,Actor> actors = Map.of();
    private long tick=-1;
    private Phase phase=Phase.SEALED;
    private UUID channel,owner;
    private int progress,health,power,stones,lit;
    private boolean opened,restored;
    private Faction team;
    private Site site;
    private long until;
    private long awakenedAt = -1;
    public record Strike(Attack attack, long impact, boolean active, Vec3 origin) {
        public Strike(Attack attack,long impact,boolean active) { this(attack,impact,active,CENTER); }
        /** The same shape drives the preview and the authoritative hit test. */
        public boolean covers(Vec3 feet) {
            Vec3 d=feet.subtract(origin);
            if (Math.abs(d.y)>2) return false;
            double radius=d.horizontalDistanceSqr();
            return switch (attack) {
                case SWEEP -> radius<=SWEEP_RADIUS*SWEEP_RADIUS && d.z>0;
                case PRESSURE -> radius<=PRESSURE_RADIUS*PRESSURE_RADIUS;
                case BEAM -> Math.abs(d.x)<BEAM_HALF_WIDTH && Math.abs(d.z)<BEAM_HALF_LENGTH;
                case SHOCK -> radius>=SHOCK_INNER*SHOCK_INNER && radius<=SHOCK_OUTER*SHOCK_OUTER;
            };
        }
    }

    public Strike strike() {
        if (phase!=Phase.WARDEN) return null;
        long age=tick-awakenedAt;
        int t=(int)(age%120);
        if (t>60) return null;
        return new Strike(Attack.values()[(int)(age/120%4)],tick+60-t,t==60,map.center);
    }

    public SkyEncounter(UUID match, List<Seat> seats) { this(match,seats,false); }

    public SkyEncounter(UUID match, List<Seat> seats, boolean cherry) {
        map=layout(cherry);
        this.match=java.util.Objects.requireNonNull(match);
        this.seats=List.copyOf(seats);
        int scale=seats.size()/2;
        if (scale<1 || scale>3 || seats.stream().map(Seat::id).distinct().count()!=seats.size()
                || seats.stream().anyMatch(s -> s.id==null || s.team==null)
                || seats.size()!=2*scale || seats.stream().filter(s -> s.team==Faction.GUARDIAN).count()!=scale)
            throw new IllegalArgumentException("Invalid roster");
        java.util.Arrays.fill(rings,scale);
        health=scale*8;
        power=scale*4;
    }

    public Snapshot snapshot() {
        return new Snapshot(match,seats,tick,phase,List.of(rings[0],rings[1],rings[2]),health,
                channel,progress,team,owner,until,site,power,stones,lit,opened,restored,awakenedAt,sequences,map==GARDEN);
    }

    public static SkyEncounter resume(Snapshot s, UUID match, List<Seat> seats) {
        var e=new SkyEncounter(match,seats,s.cherry);
        if (!s.match.equals(match) || !seats.equals(s.seats) || s.rings.size()!=3 || s.tick < -1
                || s.progress<0 || s.progress>=60 || s.phase==null || s.health<0 || s.power<0
                || s.health>e.health || s.power>e.power || s.stones<0 || s.stones>15 || s.lit<0 || s.lit>15
                || (s.stones & ~s.lit)!=0 || s.opened && Integer.bitCount(s.lit)<3
                || s.restored && (!s.opened || s.lit!=15 || s.health!=0)
                || s.rings.stream().anyMatch(h -> h<0 || h>seats.size()/2)
                || s.sequences.entrySet().stream().anyMatch(x->e.faction(x.getKey())==null || x.getValue()<0)
                || s.phase==Phase.HELD && (s.team==null || s.site!=null || s.until<=s.tick)
                || s.phase==Phase.WARDEN && (s.awakenedAt<AWAKEN || s.awakenedAt>s.tick || s.health==0)
                || s.phase==Phase.FORTRESS && (s.power==0 || s.until<=s.tick)
                || s.phase==Phase.WARNING && s.until<=s.tick
                || s.owner!=null && (s.team==null || s.team!=e.faction(s.owner))
                || s.channel!=null && (s.phase!=Phase.CORE || e.faction(s.channel)==null)
                || (s.phase==Phase.FORTRESS || s.phase==Phase.WARNING) && (s.site==null || s.team==null))
            throw new IllegalArgumentException("Invalid encounter checkpoint");
        for (int i=0;i<3;i++) e.rings[i]=s.rings.get(i);
        e.tick=s.tick;
        e.phase=s.phase;
        e.channel=s.channel;
        e.progress=s.progress;
        e.health=s.health;
        e.awakenedAt=s.awakenedAt;
        e.team=s.team;
        e.owner=s.owner;
        e.until=s.until;
        e.site=s.site;
        e.power=s.power;
        e.stones=s.stones;
        e.lit=s.lit;
        e.opened=s.opened;
        e.restored=s.restored;
        e.sequences.putAll(s.sequences);
        return e;
    }

    private Faction faction(UUID seat) {
        for (var s : seats) if (s.id.equals(seat)) return s.team;
        return null;
    }

    private boolean available(UUID id) {
        if (id==null || faction(id)==null) return false;
        var actor=actors.get(id);
        return actor!=null && actor.available;
    }

    private boolean canHold(UUID id) {
        return id!=null && actors.containsKey(id) && actors.get(id).present;
    }

    private boolean near(UUID seat, Vec3 point) {
        return available(seat) && actors.get(seat).feet.distanceToSqr(point)<=9;
    }

    private boolean interacting(UUID id, Vec3 point) {
        return near(id,point) && actors.get(id).interacting && !actors.get(id).interrupted;
    }

    private boolean fresh(UUID id, long sequence) {
        return available(id) && consume(id,sequence);
    }

    // A projectile may arrive while its caster is channeling. Check the live roster for
    // combat receipts separately from the stricter rules for pressing an interaction key.
    private boolean consume(UUID id,long sequence) {
        if (!canHold(id) || faction(id)==null || sequence<=sequences.getOrDefault(id,-1L)) return false;
        sequences.put(id,sequence);
        return true;
    }

    public void step(long now, Map<UUID,Actor> samples) {
        if (now<=tick || phase==Phase.FINISHED) return;
        actors=Map.copyOf(samples);
        if (now!=tick+1) { channel=null; progress=0; }
        if (tick<AWAKEN || (tick-AWAKEN)/1800!=(now-AWAKEN)/1800) stones=0;
        tick=now;
        if (now<AWAKEN) return;
        if (phase==Phase.SEALED) phase=Phase.RINGS;
        if (phase==Phase.CORE) {
            UUID candidate=interacting(channel,map.center) ? channel : null;
            // A challenger arriving after the first tick can still contest. Never inherit another seat's time.
            for (var s : seats) if (interacting(s.id,map.center)) {
                if (candidate==null) candidate=s.id;
                else if (faction(candidate)!=s.team) { candidate=null; break; }
            }
            if (candidate==null || !candidate.equals(channel)) progress=0;
            channel=candidate;
            if (channel!=null && ++progress==60) {
                phase=Phase.HELD;
                team=faction(channel);
                owner=channel;
                channel=null;
                progress=0;
                until=now+1800;
            }
        }
        if (phase==Phase.HELD) {
            if (now>=until) { spend(); return; }
            if (!canHold(owner)) {
                owner=null;
                for (var s : seats) if (s.team==team && canHold(s.id)) { owner=s.id; break; }
            }
        }
        if (phase==Phase.WARNING && now>=until) { phase=Phase.FORTRESS; until+=500; }
        if (phase==Phase.FORTRESS && now>=until) spend();
    }

    /** The proximity interaction and real combat share durability and operation numbers. */
    public boolean hit(UUID seat, long operation, int node) {
        if (node<0 || node>3 || !near(seat,node==3 ? map.center : map.anchors.get(node))) return false;
        return impact(seat,operation,node);
    }

    /** Only a server-confirmed combat body may bypass the interaction radius. */
    boolean impact(UUID seat,long operation,int node) {
        if (node==4 || node==5) {
            if (phase!=Phase.FORTRESS || faction(seat)==team || !consume(seat,operation)) return false;
            if (--power==0) spend();
            return true;
        }
        if (node<0 || node>3) return false;
        if (node<3) {
            if (phase!=Phase.RINGS || rings[node]==0 || !consume(seat,operation))
                return false;
            rings[node]--;
            if (rings[0]+rings[1]+rings[2]==0) {
                phase=Phase.WARDEN;
                awakenedAt=tick;
            }
        } else {
            if (phase!=Phase.WARDEN || !consume(seat,operation)) return false;
            if (--health==0) phase=Phase.CORE;
        }
        return true;
    }

    public boolean transfer(UUID seat, long operation, UUID recipient) {
        if (phase!=Phase.HELD || !available(seat) || !seat.equals(owner) || !available(recipient)
                || recipient.equals(seat) || faction(recipient)!=team || !near(seat,actors.get(recipient).feet)
                || !fresh(seat,operation)) return false;
        owner=recipient;
        return true;
    }

    public boolean deploy(UUID seat, long operation, Site selected) {
        if (phase!=Phase.HELD || selected==null || !near(seat,map.site(selected))
                || !seat.equals(owner) || !fresh(seat,operation)) return false;
        site=selected;
        phase=Phase.WARNING;
        until=tick+80;
        return true;
    }

    public int beam() {
        if (phase!=Phase.FORTRESS) return 0;
        return switch ((int)(tick-(until-500))) {
            case 40 -> 1;
            case 110 -> 2;
            case 180 -> 3;
            default -> 0;
        };
    }

    public boolean counter(UUID seat, long operation) {
        return phase==Phase.FORTRESS && (near(seat,map.site(site)) || near(seat,map.deck(site)))
                && impact(seat,operation,4);
    }

    public boolean activate(UUID seat, long operation, int index) {
        if (phase==Phase.FINISHED || tick<AWAKEN || (tick-AWAKEN)%1800>=340 || index<0 || index>3
                || (stones & (1<<index))!=0) return false;
        if (!interacting(seat,map.stones.get(index)) || !fresh(seat,operation)) return false;
        stones |= 1<<index;
        lit |= stones;
        if (Integer.bitCount(stones)>=3) opened=true;
        return true;
    }

    public boolean restart(UUID seat, long operation) {
        if (!opened || lit!=15 || health!=0 || restored || phase==Phase.FINISHED
                || !interacting(seat,map.center) || !fresh(seat,operation)) return false;
        restored=true;
        return true;
    }

    void deploymentFailed() {
        if (phase==Phase.FORTRESS) spend();
    }

    private void spend() {
        phase=Phase.SPENT;
        owner=null;
    }

    public void freeze() {
        phase=Phase.FINISHED;
        channel=owner=null;
        progress=0;
        actors=Map.of();
    }
}
