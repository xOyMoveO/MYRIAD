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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Root tunnels, leaf bridges and crown are at +0, +4 and +10 on the elevated trial court.
 * Neither team can grow into an approach, and the centre aisle is never a structure target. */
public final class MotherTree implements RealmScene {
    public enum Path { CONQUEST, RESONANCE }
    private static final class Progress {
        Path path;
        int roots, shell;
        final Set<Integer> flowers=new HashSet<>();
        long rage=-1;
    }
    private final Map<Boolean,Progress> sides=Map.of(true,new Progress(),false,new Progress());
    private final Map<UUID,Long> confirming=new HashMap<>();
    private final Map<UUID,Long> cooldown=new HashMap<>();
    private final List<LivingSpan> walls=new ArrayList<>();
    private final Set<Integer> broken=new HashSet<>();
    private Site site;
    private CarrierDeck deck;
    private GrovePlots plots;
    private CanopyTravel travel;
    private boolean primed, closed, launched, field, exhausted;
    private Boolean victor;
    private UUID carrier;
    private long tick=-1, expiry, bloom;

    private static List<Cell> wall(Site s,int i) {
        var cells=new ArrayList<Cell>();
        var c=BlockPos.containing(s.center());
        for (int y=0;y<=2;y++) for (int dx=-1;dx<=1;dx++) {
            var p=c.offset((i-1)*5+dx,y,i==1?-5:7);
            cells.add(new Cell(p.getX(),p.getY(),p.getZ(),Tile.TEAL));
        }
        return cells;
    }

    @Override public List<Cell> layout(Site s) {
        var cells=new ArrayList<>(GrovePlots.layout(s));
        var c=BlockPos.containing(s.center());
        for (int i=0;i<3;i++) cells.addAll(wall(s,i));
        for (int x=-8;x<=8;x++) for (int z=-7;z<=-5;z++) {
            var p=c.offset(x,9,z);
            cells.add(new Cell(p.getX(),p.getY(),p.getZ(),z==-6 && x%4==0?Tile.LIGHT:Tile.TEAL));
            if (Math.abs(x)>=5) cells.add(new Cell(p.getX(),c.getY()+3,p.getZ(),
                    z==-6 && Math.abs(x)==7?Tile.LIGHT:Tile.SAND));
        }
        for (int sign:new int[]{-1,1}) {
            for (int h=0;h<4;h++) {
                var p=c.offset(sign*9,h,-2-h);
                cells.add(new Cell(p.getX(),p.getY(),p.getZ(),Tile.SAND));
            }
            for (int y=0;y<9;y++) {
                if (y==3) continue;
                var p=c.offset(sign*8,y,-7);
                cells.add(new Cell(p.getX(),p.getY(),p.getZ(),Tile.CARVED));
            }
            var p=c.offset(sign*3,7,4);
            cells.add(new Cell(p.getX(),p.getY(),p.getZ(),Tile.LIGHT));
        }
        return List.copyOf(cells);
    }

    public int vineStage() { return plots==null ? 0 : plots.stage(tick); }
    public boolean bridge() { return plots!=null && plots.connected(); }
    public int dew(Member m) { return plots.dew(m); }
    public UUID carrier() { return carrier; }
    public Path result() { return victor==null ? null : sides.get(victor).path; }
    public boolean active() { return field; }
    @Override public boolean seated(UUID id) { return travel!=null && travel.seated(id); }
    @Override public boolean allows(ServerPlayer viewer,ServerPlayer target) {
        return allowsBody(viewer,target);
    }
    @Override public boolean allowsBody(ServerPlayer viewer,net.minecraft.world.entity.Entity target) {
        return plots==null || plots.visible(viewer,target);
    }

    private Vec3 at(double x,double y,double z) { return site.center().add(x,y,z); }
    private Vec3 core(int i) { return at((i-1)*5,0,i==1?-4:6); }
    private Vec3 crown(int i) { return at((i-1)*4,10,-6); }
    private static boolean near(Member m,Vec3 point) { return m.feet().distanceToSqr(point)<=1.69; }

    private Hint offer(Member m,String key,Vec3 point,long time) {
        return new Hint("tree."+key,point,(int)Math.max(0,time),near(m,point));
    }

    private Hint objective(Member m) {
        if (tick<10200) return null;
        if (victor!=null) {
            if (m.id().equals(carrier)) return offer(m,"summon",site.center(),expiry-tick);
            if (launched && tick<bloom) return new Hint("tree.warning",core(1),(int)(bloom-tick),false);
            if (!field || m.guardian()==victor) return null;
            Vec3 best=null;
            for (int i=0;i<3;i++) if (!broken.contains(i) && (best==null
                    || m.feet().distanceToSqr(core(i))<m.feet().distanceToSqr(best))) best=core(i);
            return best==null ? null : offer(m,"counter",best,bloom+500-tick);
        }
        var progress=sides.get(m.guardian());
        if (progress.path==null) {
            var altar=at(3,0,0);
            if (near(m,altar) && plots.dew(m)>0) return offer(m,"offer",altar,0);
            return offer(m,"knot",at(-3,0,0),0);
        }
        if (progress.rage<0) {
            if (m.feet().y<site.center().y+9)
                return new Hint("tree.climb",at(m.feet().x>site.center().x ? 7:-7,
                        m.feet().y>=site.center().y+3 ? 4:0,-6),0,false);
            if (progress.path==Path.CONQUEST) return offer(m,"pierce",crown(1),0);
            for (int i=0;i<3;i++) if (!progress.flowers.contains(i)) return offer(m,"flower_crown",crown(i),0);
        }
        if (tick<progress.rage+60)
            return new Hint("tree.rage",at(m.feet().x>site.center().x?7:-7,10,-6),
                    (int)(progress.rage+60-tick),false);
        var start=confirming.get(m.id());
        if (start!=null) return new Hint("tree.confirming",site.center(),(int)Math.max(0,start+60-tick),false);
        if (m.feet().y>=site.center().y+9)
            return new Hint("tree.lower",at(m.feet().x>site.center().x?7:-7,10,-6),0,false);
        return offer(m,"confirm",site.center(),60);
    }

    private Hint next(Member m) {
        var ride=travel.hint(m,tick);
        if (travel.swinging(m.id())) return ride;
        var goal=objective(m);
        // On the upper deck, keep the objective in sight after arriving in the lift.
        // Crouching prioritizes the return even if a flower is within reach.
        if (ride!=null && ride.key().equals("tree.lower")) {
            if (m.player().isShiftKeyDown()) return ride;
            if (goal!=null && (goal.key().equals("tree.pierce") || goal.key().equals("tree.flower_crown")))
                return goal;
        }
        if (goal!=null && (goal.actionable() || confirming.containsKey(m.id()))) return goal;
        var plot=plots.hint(m,tick,false);
        if (plot!=null) return plot;
        if (ride!=null) return ride;
        if (goal!=null) return goal;
        var partner=travel.scout(m,tick);
        if (partner!=null) return partner;
        return plots.hint(m,tick,true);
    }

    @Override public Hint hint(Member m) {
        if (site==null || closed) return null;
        var h=next(m);
        if (!m.canAct() || m.interrupted() || cooldown.getOrDefault(m.id(),0L)>tick)
            return new Hint(h.key(),h.point(),h.remaining(),false);
        return h;
    }

    private void act(Member m,Hint h) {
        var p=sides.get(m.guardian());
        cooldown.put(m.id(),tick+8);
        switch (h.key()) {
            case "tree.knot" -> {
                if (p.path==null && ++p.roots==3) p.path=Path.CONQUEST;
            }
            case "tree.offer" -> {
                if (p.path==null && plots.pay(m)) p.path=Path.RESONANCE;
            }
            case "tree.pierce" -> { if (++p.shell==5) p.rage=tick; }
            case "tree.flower_crown" -> {
                for (int i=0;i<3;i++) if (h.point().equals(crown(i))) p.flowers.add(i);
                if (p.flowers.size()==3) p.rage=tick;
            }
            case "tree.confirm" -> confirming.putIfAbsent(m.id(),tick);
            case "tree.summon" -> {
                launched=true;
                carrier=null;
                bloom=tick+80;
            }
            case "tree.counter" -> {
                for (int i=0;i<3;i++) if (h.point().equals(core(i))) broken.add(i);
            }
            default -> {
                var plot=plots.hint(m,tick,false);
                if (plot!=null && plot.key().equals(h.key())) plots.use(m,h,tick);
                else travel.use(m,h,tick);
            }
        }
    }

    private void actions(Frame f) {
        var presses=new java.util.LinkedHashMap<Member,Hint>();
        for (var m:f.members()) if (f.pressed(m)) {
            var h=hint(m);
            if (h.actionable() && f.matches(m,h.key())) presses.put(m,h);
        }
        for (var entry:presses.entrySet()) {
            var m=entry.getKey();
            var h=entry.getValue();
            // Contested beds never choose an owner by iteration order. Confirmation is concurrent.
            if (!h.key().equals("tree.confirm") && presses.values().stream()
                    .filter(o -> o.point().equals(h.point())).count()>1) continue;
            if (h.key().equals("tree.offer") || h.key().equals("tree.knot")) {
                if (presses.entrySet().stream().anyMatch(e -> e.getKey().guardian()==m.guardian()
                        && !e.getValue().key().equals(h.key()) && (e.getValue().key().equals("tree.offer")
                        || e.getValue().key().equals("tree.knot")))) continue;
            }
            act(m,h);
        }
    }

    private void resolve(Frame f) {
        if (victor!=null) {
            if (launched || tick>=expiry) carrier=null;
            else if (f.members().stream().noneMatch(m -> m.id().equals(carrier) && m.guardian()==victor))
                carrier=f.members().stream().filter(m -> m.guardian()==victor).map(Member::id).min(UUID::compareTo).orElse(null);
            return;
        }
        confirming.keySet().removeIf(id -> f.members().stream().noneMatch(m -> m.id().equals(id)
                && near(m,site.center()) && m.canAct() && !m.interrupted()));
        var done=f.members().stream().filter(m -> confirming.containsKey(m.id())
                && confirming.get(m.id())+60<=tick).toList();
        if (done.isEmpty()) return;
        confirming.clear();
        if (done.stream().anyMatch(m -> m.guardian()!=done.getFirst().guardian())) return;
        victor=done.getFirst().guardian();
        carrier=done.getFirst().id();
        expiry=tick+1800;
    }

    private void effects(Frame f) {
        boolean rage=false;
        for (var p:sides.values()) if (p.rage>=0 && tick-p.rage==60) rage=true;
        for (var m:f.members()) {
            var player=m.player();
            if (rage && m.feet().distanceToSqr(crown(1))<=25 && !travel.safe(m)) {
                player.setDeltaMovement(0,.36,0);
                player.syncVelocity=true;
                player.setHealth(Math.max(1,player.getHealth()-player.getMaxHealth()*.06f));
            }
            if (!field || (tick-bloom)%60!=0 || m.feet().distanceToSqr(site.center())>100) continue;
            if (result()==Path.RESONANCE && m.guardian()==victor)
                player.setHealth(Math.min(player.getMaxHealth(),player.getHealth()+player.getMaxHealth()*.03f));
            if (result()==Path.CONQUEST && m.guardian()!=victor && !travel.safe(m)) {
                player.setHealth(Math.max(1,player.getHealth()-player.getMaxHealth()*.04f));
                player.setDeltaMovement(player.getDeltaMovement().multiply(.25,1,.25));
                player.syncVelocity=true;
            }
        }
    }

    private void updateField(Frame f) {
        if (!primed) {
            primed=true;
            for (var wall:walls) primed &= wall.toggle(f,false);
        }
        if (!launched || !primed || tick<bloom) return;
        if (tick>=bloom+500 || broken.size()==3) exhausted=true;
        field=!exhausted;
        for (int i=0;i<3;i++) {
            boolean active=field && !broken.contains(i);
            walls.get(i).toggle(f,active);
            if (active) deck.mark("core"+i,core(i).add(0,.75,0),Items.REDSTONE_BLOCK,.9f,1.5f);
            else deck.remove("core"+i);
        }
    }

    @Override public void tick(Frame f) {
        if (closed || f.tick()<=tick) return;
        tick=f.tick();
        if (site==null) {
            site=f.site();
            deck=new CarrierDeck(site);
            plots=new GrovePlots(site,deck);
            travel=new CanopyTravel(site,deck);
            for (int i=0;i<3;i++) walls.add(new LivingSpan(wall(site,i)));
        }
        travel.tick(f);
        plots.tick(f,travel);
        resolve(f);
        updateField(f);
        actions(f);
        if (field) updateField(f);
        effects(f);
        if (tick>=10200 && tick%20==0 && victor==null) {
            for (int i=0;i<3;i++) deck.mark("flower"+i,crown(i).add(0,.65,0),Items.GOLD_BLOCK,.8f,1.3f);
            deck.circle(at(-3,0,0),1,true);
            deck.circle(at(3,0,0),1,false);
        }
    }

    @Override public void close(Site s) {
        closed=true;
        if (deck!=null) deck.clear();
        if (travel!=null) travel.close();
        if (plots!=null) plots.reset();
        for (var wall:walls) wall.reset(s);
        travel=null;
        plots=null;
        carrier=null;
        confirming.clear();
        cooldown.clear();
        field=false;
    }
}
