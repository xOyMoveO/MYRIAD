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
                           long awakenedAt, Map<UUID,Long> sequences) {
        public Snapshot {
            seats = List.copyOf(seats);
            rings = List.copyOf(rings);
            sequences = Map.copyOf(sequences);
        }
    }
    public static final double PRESSURE_RADIUS=4.5;
    public static final long AWAKEN = 14400;
    public static final Vec3 CENTER = new Vec3(.5,103,.5);
    public static final List<Vec3> ANCHORS = List.of(CENTER.add(-4,0,3), CENTER.add(4,0,3), CENTER.add(0,0,-5));
    private static final List<Vec3> STONES = List.of(new Vec3(-29.5,95,-27.5),new Vec3(30.5,95,-27.5),
            new Vec3(-29.5,94,29.5),new Vec3(30.5,94,29.5));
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
    public record Strike(Attack attack, long impact, boolean active) {
        /** The same shape drives the preview and the authoritative hit test. */
        public boolean covers(Vec3 feet) {
            Vec3 d=feet.subtract(CENTER);
            if (Math.abs(d.y)>2) return false;
            double radius=d.horizontalDistanceSqr();
            return switch (attack) {
                case SWEEP -> radius<=25 && d.z>0;
                case PRESSURE -> radius<=PRESSURE_RADIUS*PRESSURE_RADIUS;
                case BEAM -> Math.abs(d.x)<1.25 && Math.abs(d.z)<9;
                case SHOCK -> radius>=16 && radius<=36;
            };
        }
    }

    public Strike strike() {
        if (phase!=Phase.WARDEN) return null;
        long age=tick-awakenedAt;
        int t=(int)(age%120);
        if (t>60) return null;
        return new Strike(Attack.values()[(int)(age/120%4)],tick+60-t,t==60);
    }

    public SkyEncounter(UUID match, List<Seat> seats) {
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
                channel,progress,team,owner,until,site,power,stones,lit,opened,restored,awakenedAt,sequences);
    }

    public static SkyEncounter resume(Snapshot s, UUID match, List<Seat> seats) {
        var e=new SkyEncounter(match,seats);
        if (!s.match.equals(match) || !seats.equals(s.seats) || s.rings.size()!=3 || s.tick < -1
                || s.progress<0 || s.progress>=60 || s.phase==null || s.health<0 || s.power<0
                || s.health>e.health || s.power>e.power || s.stones<0 || s.stones>15 || s.lit<0 || s.lit>15
                || s.rings.stream().anyMatch(h -> h<0 || h>seats.size()/2)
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
        if (!available(id) || sequence<=sequences.getOrDefault(id,-1L)) return false;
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
            UUID candidate=interacting(channel,CENTER) ? channel : null;
            // A challenger arriving after the first tick can still contest. Never inherit another seat's time.
            for (var s : seats) if (interacting(s.id,CENTER)) {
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

    /** One confirmed attack impact. Nodes 0..2 are anchor shields, node 3 is the boss. */
    public boolean hit(UUID seat, long operation, int node) {
        if (node<0 || node>3) return false;
        if (node<3) {
            if (phase!=Phase.RINGS || rings[node]==0 || !near(seat,ANCHORS.get(node)) || !fresh(seat,operation))
                return false;
            rings[node]--;
            if (rings[0]+rings[1]+rings[2]==0) {
                phase=Phase.WARDEN;
                awakenedAt=tick;
            }
        } else {
            if (phase!=Phase.WARDEN || !near(seat,CENTER) || !fresh(seat,operation)) return false;
            if (--health==0) phase=Phase.CORE;
        }
        return true;
    }

    public boolean transfer(UUID seat, long operation, UUID recipient) {
        if (phase!=Phase.HELD || !seat.equals(owner) || !available(recipient)
                || recipient.equals(seat) || faction(recipient)!=team || !fresh(seat,operation)) return false;
        owner=recipient;
        return true;
    }

    public boolean deploy(UUID seat, long operation, Site selected) {
        if (phase!=Phase.HELD || !seat.equals(owner) || selected==null || !fresh(seat,operation)) return false;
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
        if (phase!=Phase.FORTRESS || faction(seat)==team || !near(seat,site.center) || !fresh(seat,operation))
            return false;
        if (--power==0) spend();
        return true;
    }

    public boolean activate(UUID seat, long operation, int index) {
        if (phase==Phase.FINISHED || tick<AWAKEN || (tick-AWAKEN)%1800>=340 || index<0 || index>3
                || (stones & (1<<index))!=0) return false;
        if (!interacting(seat,STONES.get(index)) || !fresh(seat,operation)) return false;
        stones |= 1<<index;
        lit |= stones;
        if (Integer.bitCount(stones)>=3) opened=true;
        return true;
    }

    public boolean restart(UUID seat, long operation) {
        if (!opened || lit!=15 || health!=0 || restored || phase==Phase.FINISHED
                || !interacting(seat,CENTER) || !fresh(seat,operation)) return false;
        restored=true;
        return true;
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
