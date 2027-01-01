package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

/** Q91–103, compact two-shore arena. Elapsed time starts at the first landing. */
public final class WhaleSea implements RealmScene {
    public enum Hunt { ORGANS, TRENCH, BEACHED, HEART, CLAIMED }
    private final Set<Integer> organs = new HashSet<>();
    private final Map<UUID,Long> recovery = new HashMap<>();
    private final Map<UUID,Long> channel = new HashMap<>();
    private WhaleTide sea;
    private LivingSpan rib, bridge;
    private boolean primed, collapsed, closed;
    private int hits, strikes;
    private long collapse = -1, tick = -1, expires, phaseStart;
    private UUID carrier;
    private Boolean victor;
    private Hunt hunt = Hunt.ORGANS;

    private static Cell cell(Site s,int x,int y,int z,Tile material) {
        var p = BlockPos.containing(s.center().add(x,y,s.cherry()?z:-z));
        return new Cell(p.getX(),p.getY(),p.getZ(),material);
    }

    private static List<Cell> spine(Site s) {
        var cells = new ArrayList<Cell>();
        for (int x=-7;x<=7;x++) cells.add(cell(s,x,2,6,Tile.RIB));
        return cells;
    }

    private static List<Cell> ribs(Site s) {
        var cells = new ArrayList<Cell>();
        for (int y=0;y<=5;y++) cells.add(cell(s,0,y,4,Tile.RIB));
        return cells;
    }

    @Override public Tile floor(Site s,int x,int z,Tile base) {
        int across=Math.abs(x);
        int shore=s.cherry()?z:-z;
        if (across==10 || Math.abs(z)==10) return Tile.TEAL;
        if (shore<0) return across==7 || shore==-3 ? Tile.TRIM : Tile.SAND;
        if (shore<(s.strong()?2:4)) return across==7 ? Tile.LIGHT : Tile.CYAN;
        int basin=across+Math.abs(9-shore);
        if (basin<2) return Tile.LIGHT;
        if (basin==2) return Tile.CYAN;
        if (shore==6 || across==3 && shore>=6) return Tile.RIB;
        if (shore==(s.strong()?2:4)) return across%4==0 ? Tile.LIGHT : Tile.TRIM;
        return Tile.INDIGO;
    }

    @Override public List<Cell> layout(Site s) {
        var cells = new ArrayList<>(spine(s));
        cells.addAll(ribs(s));
        for (int sign : new int[]{-1,1}) {
            // Walkable steps lead to either end of the fallen spine. Keep the underpass open.
            for (int h=0;h<3;h++) cells.add(cell(s,sign*(10-h),h,6,Tile.MARBLE));
            for (int y=0;y<4;y++) cells.add(cell(s,sign*4,y,9,y==3?Tile.LIGHT:Tile.TEAL));
            for (int x=4;x<=8;x++) cells.add(cell(s,sign*x,0,-9,x==4?Tile.LIGHT:Tile.SAND));
            cells.add(cell(s,sign*2,0,9,Tile.LIGHT));
        }
        // The wreck deck carries the whale route. The shore remains walkable in both directions.
        for (int x=-9;x<=9;x++) for (int z=-7;z<=-5;z++)
            cells.add(cell(s,x,0,z,Math.abs(x)==8?Tile.LIGHT:Tile.LAPIS));
        return List.copyOf(cells);
    }

    public Hunt hunt() { return hunt; }
    public UUID carrier() { return carrier; }
    public int pressure(UUID seat) { return sea==null ? 0 : sea.pressure(seat); }
    public boolean riding(Member m) { return sea!=null && sea.riding(m); }
    @Override public boolean seated(UUID actor) { return sea!=null && sea.seated(actor); }
    @Override public com.myriad.game.realm.TideBasin.View water(net.minecraft.server.level.ServerPlayer viewer) {
        return closed || sea==null ? null : sea.view(viewer,tick);
    }
    public int level(Vec3 feet) { return sea==null ? 0 : sea.level(feet,tick); }

    private Vec3 organ(int n) { return sea.at(5*(n-1),0,n==1?7:3); }
    private Vec3 root() { return sea.at(0,0,3); }
    private Vec3 target() {
        return switch (hunt) {
            case TRENCH -> sea.at(((tick-phaseStart)/120)%2==0 ? -4 : 4,0,7);
            case BEACHED -> sea.at(0,0,-3);
            default -> sea.at(0,0,0);
        };
    }
    private static boolean near(Member m,Vec3 goal) { return m.feet().distanceToSqr(goal)<=2.25; }
    private boolean ready(Member m) {
        return m.canAct() && !m.interrupted() && recovery.getOrDefault(m.id(),0L)<=tick;
    }
    private Hint point(Member m,String key,Vec3 goal,long remaining) {
        return new Hint("whale."+key,goal,(int)Math.max(0,remaining),near(m,goal) && ready(m));
    }

    @Override public Hint hint(Member m) {
        if (closed || sea==null) return null;
        if (carrier!=null && carrier.equals(m.id()))
            return point(m,"summon",sea.at(0,0,0),expires-tick);
        if (sea.surge()>tick) return new Hint("whale.shelter",sea.at(8,3,6), (int)(sea.surge()-tick), false);
        if (sea.riding(m)) return new Hint("whale.ride",sea.whale(tick),160-sea.passage(tick),false);
        if (sea.pressure(m.id())>400) {
            String key = sea.pressure(m.id())>900 ? "critical" : sea.pressure(m.id())>700 ? "fatigue" : "pressure";
            return new Hint("whale."+key,sea.vent(),0,false);
        }
        if (sea.boardable(m,tick)) return new Hint("whale.board",sea.whale(tick),160-sea.passage(tick),ready(m));
        if (!collapsed && primed && near(m,root()))
            return point(m,collapse<0 ? "break" : "brace",root(),collapse-tick);
        if (tick>=10200 && hunt!=Hunt.CLAIMED) {
            if (hunt==Hunt.ORGANS) {
                Vec3 best=null;
                for (int i=0;i<3;i++) if (!organs.contains(i)
                        && (best==null || m.feet().distanceToSqr(organ(i))<m.feet().distanceToSqr(best))) best=organ(i);
                return point(m,"organ",best,0);
            }
            if (hunt==Hunt.HEART) {
                var since=channel.get(m.id());
                return since==null ? point(m,"claim",target(),40)
                        : new Hint("whale.channel",target(),(int)Math.max(0,since+40-tick),false);
            }
            if (hunt==Hunt.TRENCH && (tick-phaseStart)%120<40)
                return new Hint("whale.bite",target(),(int)(40-(tick-phaseStart)%120),false);
            return point(m,hunt==Hunt.TRENCH?"strike":"beach",target(),0);
        }
        if (!collapsed && primed) return point(m,collapse<0?"break":"brace",root(),collapse-tick);
        if (sea.passage(tick)>=-80 && sea.passage(tick)<160)
            return new Hint("whale.board",sea.whale(tick),160-sea.passage(tick),false);
        return new Hint(level(sea.vent())>=6 ? "whale.dive":"whale.shoal",sea.vent(),0,false);
    }

    private void crack() {
        if (!collapsed && collapse<0 && ++hits>=6) collapse=tick+60;
    }

    private void geometry(Frame f) {
        if (!primed) primed=bridge.toggle(f,false);
        if (!primed || collapsed) return;
        if (sea.passage(tick)==160) crack();
        if (collapse<0) return;
        if (tick>=collapse) {
            if (bridge.toggle(f,true)) {
                if (rib.toggle(f,false)) collapsed=true;
                else if (!bridge.toggle(f,false)) throw new IllegalStateException("Blocked bone rollback");
            }
            collapse=collapsed ? -1 : tick+60;
        }
        if (!collapsed && tick%5==0) {
            var v=sea.at(0,3,6);
            f.site().level().sendParticles(ParticleTypes.END_ROD,v.x,v.y,v.z,20,4.5,.1,.1,0);
        }
    }

    private void enter(Hunt next) {
        hunt=next;
        phaseStart=tick;
        strikes=0;
    }

    private void actions(Frame f) {
        // Snapshot every interaction before advancing a phase. The same press cannot carry over.
        var taps = new java.util.LinkedHashMap<Member,Hint>();
        for (var m:f.members()) if (f.pressed(m)) {
            var h=hint(m);
            if (h!=null && h.actionable() && f.matches(m,h.key())) taps.put(m,h);
        }
        for (var entry:taps.entrySet()) {
            var m=entry.getKey();
            var h=entry.getValue();
            recovery.put(m.id(),tick+8);
            switch (h.key()) {
                case "whale.break" -> crack();
                case "whale.brace" -> { collapse=-1; hits=3; }
                case "whale.board" -> { if (sea.boardable(m,tick)) sea.board(m); }
                case "whale.organ" -> {
                    for (int i=0;i<3;i++) if (organ(i).equals(h.point())) organs.add(i);
                }
                case "whale.strike", "whale.beach" -> strikes++;
                case "whale.claim" -> channel.putIfAbsent(m.id(),tick);
                case "whale.summon" -> {
                    sea.summon(tick,m.player().getLookAngle().x>=0 ? 1 : -1);
                    carrier=null;
                }
            }
        }
        if (hunt==Hunt.ORGANS && organs.size()==3) enter(Hunt.TRENCH);
        else if (hunt==Hunt.TRENCH && strikes>=3) {
            enter(Hunt.BEACHED);
            if (!collapsed && collapse<0) collapse=tick+60;
        } else if (hunt==Hunt.BEACHED && strikes>=3) enter(Hunt.HEART);
    }

    private void resolve(Frame f) {
        if (hunt==Hunt.CLAIMED) {
            if (tick>=expires || sea.surge()>=0) carrier=null;
            else if (f.members().stream().noneMatch(m -> m.id().equals(carrier) && m.guardian()==victor))
                carrier=f.members().stream().filter(m -> m.guardian()==victor).map(Member::id).min(UUID::compareTo).orElse(null);
        } else if (hunt==Hunt.HEART) {
            channel.keySet().removeIf(id -> f.members().stream().noneMatch(m -> id.equals(m.id())
                    && m.canAct() && !m.interrupted() && near(m,target())));
            var finishers=f.members().stream().filter(m -> channel.containsKey(m.id())
                    && channel.get(m.id())+40<=tick).sorted(Comparator.comparing(Member::id)).toList();
            if (finishers.isEmpty()) return;
            if (finishers.stream().anyMatch(m -> m.guardian()!=finishers.getFirst().guardian())) {
                channel.clear();
                return;
            }
            var m=finishers.getFirst();
            carrier=m.id();
            victor=m.guardian();
            expires=tick+1800;
            channel.clear();
            enter(Hunt.CLAIMED);
        }
    }

    @Override public void tick(Frame f) {
        if (closed || f.tick()<=tick) return;
        tick=f.tick();
        if (sea==null) {
            sea=new WhaleTide(f.site());
            bridge=new LivingSpan(spine(f.site()));
            rib=new LivingSpan(ribs(f.site()));
        }
        geometry(f);
        sea.tick(f,victor);
        resolve(f);
        if (hunt==Hunt.TRENCH && (tick-phaseStart)%120==40)
            for (var m:f.members()) if (near(m,target())) {
                var p=m.player();
                p.setHealth(Math.max(1,p.getHealth()-p.getMaxHealth()*.05f));
            }
        actions(f);
        if (tick>=10200 && tick%10==0 && hunt!=Hunt.CLAIMED) {
            for (int i=0;i<3;i++) {
                if (hunt==Hunt.ORGANS && organs.contains(i)) continue;
                Vec3 q=hunt==Hunt.ORGANS?organ(i):target();
                f.site().level().sendParticles(ParticleTypes.END_ROD,q.x,q.y+.8,q.z,6,.3,.4,.3,0);
                if (hunt!=Hunt.ORGANS) break;
            }
        }
    }

    @Override public void close(Site s) {
        closed=true;
        if (sea!=null) {
            sea.close();
            rib.reset(s);
            bridge.reset(s);
        }
        sea=null;
        carrier=null;
        recovery.clear();
        channel.clear();
    }
}
