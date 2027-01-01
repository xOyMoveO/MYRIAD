package com.myriad.game.realm.worlds;

import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.Worldbearer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Q282–300, isolated local contact. The creature has no health pool. */
public final class Colossus implements RealmScene {
    private static final long CLIMB=3000, CITY=5400, AWAKEN=10200;
    private enum Action {
        WARN, FLEE, ANCHOR, WEST, EAST, CHAIN, ASCEND, WIND, DESCEND, CAGE, FALLS, GLIDE,
        FORE, FOREST, SHRINE, STABILIZE, SHELL, ALTAR, CONTEST, SAIL, READ, FIRE,
        FOOT, BREATH, BOW, AEGIS, BRIDGE, CAMP
    }
    private record Offer(Action action, Vec3 pos, long until) {}
    private record Step(Vec3 center, long impact, boolean command) {}
    private record Command(Action action, long starts, long ends) {}
    private final Map<UUID,Member> live=new HashMap<>();
    private final Map<UUID,Long> ready=new HashMap<>();
    private final Map<UUID,Hint> hints=new HashMap<>();
    private final Map<UUID,Offer> offers=new HashMap<>();
    private final List<Vec3> lakes=new ArrayList<>();
    private final WorldbearerView view=new WorldbearerView();
    private Site site;
    private Worldbearer model;
    private CarrierDeck deck;
    private ColossusPass pass;
    private long now=-1, nextStep, horn, wind, warning, since, expires, rekindled=-1, nextAttack;
    private int route, cores, shell=3, owner;
    private boolean closed, read, spent;
    private UUID channel;
    private Step step;
    private Command command;

    @Override public List<Cell> layout(Site site) { return ColossusPass.layout(site); }
    @Override public Hint hint(Member m) { return hints.get(m.id()); }
    public int cores() { return Integer.bitCount(cores); }
    public int owner() { return owner; }
    public boolean rekindled() { return rekindled>=0; }
    public int charges(UUID id) { return pass.charges(id); }
    public int footprints() { return lakes.size(); }
    @Override public Worldbearer.Pose beast(net.minecraft.server.level.ServerPlayer viewer) {
        if (closed || !live.containsKey(viewer.getUUID())) return null;
        int lit=rekindled<0 ? 0 : (int)Math.clamp(1+(now-rekindled)/8,0,6);
        return new Worldbearer.Pose(site.cherry(),now>=AWAKEN || active(Action.BOW),lit,view.detail(viewer.getUUID()));
    }
    public Vec3 impact() { return step==null ? null : step.center; }

    private Vec3 p(double x,double y,double z) { return pass.p(x,y,z); }
    private int side(Member m) { return m.feet().x < site.center().x ? -1 : 1; }
    private int team(Member m) { return m.guardian() ? 1 : 2; }
    private boolean able(Member m) { return m.canAct() && !m.interrupted() && m.player().isAlive(); }
    private boolean near(Member m, Vec3 pos) {
        return Math.abs(m.feet().y-pos.y)<.65 && m.feet().distanceToSqr(pos)<2.56;
    }
    private boolean above(Member m) { return m.feet().y>=model.stableCity().y-.2; }
    private boolean active(Action action) {
        return command!=null && command.action==action && now>=command.starts && now<command.ends;
    }
    private boolean windOpen() { return now>=CLIMB && (now<wind || now%600<160 || active(Action.BREATH)); }

    @Override public void tick(Frame frame) {
        if (closed || frame.tick()<=now || site!=null && !site.equals(frame.site())) return;
        if (site==null) {
            site=frame.site();
            model=new Worldbearer(site.center(),site.center().add(0,6,0));
            deck=new CarrierDeck(site);
            pass=new ColossusPass(model,site,deck);
            route=(site.seed()&1)==0 ? 1 : -1;
        }
        now=frame.tick();
        live.clear();
        for (var m:frame.members()) if (m.player().level()==site.level() && m.player().isAlive()) live.put(m.id(),m);
        pass.tick(now,live);
        hazards();
        if (closed) return;
        Map<UUID,Offer> presses=new HashMap<>();
        int hornVotes=0;
        for (var m:live.values()) {
            if (!frame.pressed(m)) continue;
            var old=offers.get(m.id());
            var fresh=choice(m);
            if (old==null || old.action!=fresh.action || !hints.get(m.id()).actionable()
                    || !frame.matches(m,hints.get(m.id()).key())
                    || old.pos.distanceToSqr(fresh.pos)>1 || !allowed(m,fresh)) continue;
            presses.put(m.id(),fresh);
            if (fresh.action==Action.WEST) hornVotes|=1;
            if (fresh.action==Action.EAST) hornVotes|=2;
        }
        for (var id:presses.keySet().stream().sorted().toList()) {
            var m=live.get(id);
            var r=presses.get(id);
            if (hornVotes==3 && (r.action==Action.WEST || r.action==Action.EAST)) continue;
            if (choice(m).action!=r.action || !allowed(m,r)) continue;
            if (execute(m,r.action)) ready.put(id,now+16);
        }
        resonate();
        hints.clear();
        offers.clear();
        for (var m:live.values()) {
            var r=choice(m);
            var key="colossus."+r.action.name().toLowerCase(java.util.Locale.ROOT);
            long until=Math.max(r.until,ready.getOrDefault(m.id(),0L));
            hints.put(m.id(),new Hint(key,r.pos,(int)Math.max(0,until-now),allowed(m,r)));
            offers.put(m.id(),r);
        }
        view.update(model,live);
        if (now%8==0) present();
    }

    private boolean allowed(Member m, Offer r) {
        if (!able(m) || ready.getOrDefault(m.id(),0L)>now || !near(m,r.pos)) return false;
        return switch(r.action) {
            case WARN,FLEE,CONTEST,CAMP -> false;
            case ANCHOR,STABILIZE -> pass.charges(m.id())>0 && !pass.anchored(m.id()) && deck.supported(m,m.feet());
            case WEST,EAST -> now>=horn && step==null;
            case FOOT -> step==null && warning==0;
            default -> true;
        };
    }

    private Offer choice(Member m) {
        int side=side(m);
        Vec3 relative=m.feet().subtract(site.center());
        boolean floor=Math.abs(relative.y)<.7;
        boolean inCourt=Math.abs(relative.x)<=10 && Math.abs(relative.z)<=10 && relative.y>=-.1 && relative.y<=6.6;
        if (m.player().isShiftKeyDown() && inCourt && !pass.anchored(m.id()))
            return new Offer(Action.ANCHOR,m.feet(),0);
        if (floor && step!=null && step.center.distanceToSqr(m.feet())<20 && !pass.anchored(m.id()))
            return new Offer(Action.FLEE,p(side*8,0,2),step.impact);
        if (relative.y>=2.8 && relative.y<=3.2 && Math.abs(relative.x)>=6.5 && inCourt)
            return new Offer(Action.ASCEND,pass.scale(side),0);
        if (above(m) && warning>now && !pass.anchored(m.id()) && inCourt)
            return new Offer(Action.STABILIZE,m.feet(),warning);
        List<Offer> options=new ArrayList<>();
        Offer goal;
        if (above(m)) {
            goal=new Offer(Action.DESCEND,p(side*5,6,5),0);
            options.add(goal);
            options.add(new Offer(Action.CAGE,p(side*6,6,-3),0));
            options.add(new Offer(Action.FALLS,p(5,6,0),0));
            options.add(new Offer(Action.GLIDE,p(0,6,6),0));
            if (now>=CITY) {
                if (!read) options.add(new Offer(Action.READ,p(0,6,-5),0));
                if (now>=wind) options.add(new Offer(Action.SAIL,p(-5,6,0),0));
            }
            if (now>=AWAKEN) {
                if ((cores&2)==0) options.add(goal=new Offer(Action.FOREST,p(-4,6,-3),0));
                if ((cores&4)==0) options.add(goal=new Offer(Action.SHRINE,p(4,6,-3),0));
                if (cores==7 && shell>0) options.add(goal=new Offer(Action.SHELL,p(0,6,0),0));
                if (shell==0 && owner==0) options.add(goal=new Offer(contested() ? Action.CONTEST : Action.ALTAR,
                        p(0,6,0),channel==null ? 0 : since+40));
                if (owner!=0 && !spent && now<expires && team(m)==owner) {
                    options.add(goal=new Offer(Action.FOOT,p(-2,6,2),expires));
                    options.add(new Offer(Action.BREATH,p(2,6,2),expires));
                    options.add(new Offer(Action.BOW,p(-2,6,-1),expires));
                    options.add(new Offer(Action.AEGIS,p(2,6,-1),expires));
                }
                if (owner!=0 && read && rekindled<0 && step==null)
                    options.add(goal=new Offer(Action.FIRE,p(0,6,-7),0));
                if (rekindled>=0 && now<rekindled+160) options.add(new Offer(Action.CAMP,p(0,6,-7),rekindled+160));
            }
        } else {
            goal=new Offer(side<0 ? Action.WEST : Action.EAST,p(side*8,0,2),Math.max(horn,step==null ? 0 : step.impact));
            options.add(goal);
            if (now>=CLIMB) {
                options.add(goal=new Offer(Action.CHAIN,p(side*8,0,5),0));
                if (windOpen()) options.add(new Offer(Action.WIND,p(0,0,9),Math.max(wind,now+Math.max(0,160-now%600))));
                if (active(Action.BOW)) options.add(new Offer(Action.BRIDGE,p(0,0,-8),command.ends));
            }
            if (now>=AWAKEN && (cores&1)==0) options.add(goal=new Offer(Action.FORE,p(0,0,-5),0));
            if (step!=null && now<CLIMB) goal=new Offer(Action.WARN,p(side*8,0,2),step.impact);
        }
        return options.stream().filter(o->near(m,o.pos))
                .min(Comparator.comparingDouble(o->o.pos.distanceToSqr(m.feet()))).orElse(goal);
    }

    private boolean execute(Member m,Action action) {
        int side=side(m);
        switch(action) {
            case ANCHOR, STABILIZE -> { return pass.anchor(m); }
            case CHAIN -> { return pass.board(m,side); }
            case ASCEND -> { return pass.go(m,p(side*5,6,4)); }
            case WIND -> { return pass.go(m,p(0,6,4)); }
            case DESCEND -> { return pass.go(m,p(side*8,0,5)); }
            case CAGE -> { return pass.go(m,p(side*7,0,-1)); }
            case GLIDE -> { return pass.go(m,p(m.player().getLookAngle().x<0 ? -4 : 4,0,8)); }
            case FALLS -> { return pass.go(m,p(5,0,0)); }
            case BRIDGE -> { return pass.go(m,p(0,6,-6)); }
            case WEST, EAST -> {
                route=action==Action.WEST ? -1 : 1;
                horn=now+400;
                wind=now+200;
            }
            case SAIL -> wind=now+400;
            case READ -> read=true;
            case FORE, FOREST, SHRINE -> {
                cores|=action==Action.FORE ? 1 : action==Action.FOREST ? 2 : 4;
                warning=now+60;
                if (cores==7) nextAttack=now+140;
            }
            case SHELL -> {
                if (--shell==0) { warning=0; nextAttack=0; }
            }
            case ALTAR -> {
                if (channel==null) { channel=m.id(); since=now; }
            }
            case FIRE -> rekindled=now;
            case FOOT, BREATH, BOW, AEGIS -> {
                long duration=switch(action) {
                    case FOOT -> 200;
                    case BREATH -> 120;
                    case BOW -> 500;
                    default -> 300;
                };
                command=new Command(action,now+60,now+60+duration);
                spent=true;
                if (action==Action.FOOT) step=new Step(landing(side),command.ends,true);
            }
            default -> { return false; }
        }
        return true;
    }

    private boolean contested() {
        int teams=0;
        for (var m:live.values()) if (able(m) && near(m,p(0,6,0))) teams|=team(m);
        return teams==3;
    }

    private void resonate() {
        if (channel==null) return;
        var m=live.get(channel);
        if (m==null || !able(m) || contested() || !near(m,p(0,6,0))) channel=null;
        else if (now-since>=40) {
            owner=team(m);
            expires=now+1800;
            channel=null;
        }
    }

    private Vec3 landing(int side) {
        var center=model.landing(side<0,!site.cherry()).getCenter();
        return new Vec3(center.x,model.anchor().y,center.z);
    }

    private void hazards() {
        if (step!=null && now>=step.impact) {
            var event=step;
            step=null;
            nextStep=now+1560;
            if (now<=event.impact+2) stomp(event);
            if (closed) return;
        }
        if (warning!=0 && now>=warning) {
            if (now<=warning+2) for (var m:live.values()) {
                if (!above(m) || pass.anchored(m.id()) || m.feet().distanceToSqr(model.stableCity())>64) continue;
                push(m,new Vec3(side(m)*.42,.18,0));
            }
            warning=0;
        }
        if (nextAttack>0 && now>=nextAttack && shell>0 && warning==0) {
            warning=now+60;
            nextAttack=now+160;
        }
        if (now>=nextStep && step==null && warning==0 && (rekindled<0 || now>=rekindled+160)
                && (command==null || now>=command.ends || active(Action.AEGIS)) && (now<AWAKEN || cores==0 || shell==0)) {
            step=new Step(landing(route),now+240,false);
            route=-route;
        }
        if (now%10==0 && active(Action.BREATH)) for (var m:live.values()) {
            var d=m.feet().subtract(site.center());
            if (team(m)!=owner && Math.abs(d.y)<.7 && Math.abs(d.z)<2 && Math.abs(d.x)<8
                    && !pass.anchored(m.id())) push(m,new Vec3(owner==1 ? .45 : -.45,.05,0));
        }
    }

    private void stomp(Step event) {
        var foot=model.landing(event.center.x<model.anchor().x,!site.cherry());
        if (!lakes.contains(event.center)) lakes.add(event.center);
        for (var m:List.copyOf(live.values())) {
            if (Math.abs(m.feet().y-site.center().y)>.7 || pass.anchored(m.id())
                    || (event.command && team(m)==owner) || (active(Action.AEGIS) && team(m)==owner)) continue;
            var d=m.feet().subtract(event.center);
            double distance=d.horizontalDistance();
            if (distance>4.5) continue;
            if (distance>.7) push(m,d.multiply(1,0,1).normalize().scale(distance>3 ? .20 : .46).add(0,.25,0));
            // Only a contact with the local pad can inflict crush damage.
            // The existing radial shock wave remains outside the footprint.
            boolean contact=foot.intersects(m.player().getBoundingBox());
            if (distance<=3) NpcCombat.environmentHit(m.player(),m.player().getMaxHealth()*
                    (contact && distance<=.7 ? 1.25f : contact && distance<=1.9 ? .38f : .15f),DamageCalc.Kind.MAGIC);
            if (closed) return;
        }
    }

    private static void push(Member m, Vec3 delta) {
        m.player().setDeltaMovement(m.player().getDeltaMovement().add(delta));
        m.player().syncVelocity=true;
    }

    private void present() {
        if (step!=null) {
            deck.circle(step.center,1.9,true);
            deck.circle(step.center,4.5,false);
        }
        for (int i=0;i<lakes.size();i++) {
            deck.mark("lake"+i,lakes.get(i).add(0,.025,0),Items.LAPIS_BLOCK,3.5f,.05f,4);
        }
        if (windOpen()) deck.circle(p(0,0,9),.85,false);
        if (warning>now) deck.circle(model.stableCity(),3,true);
        if (now>=AWAKEN) {
            if ((cores&1)==0) deck.circle(p(0,0,-5),.9,false);
            if ((cores&2)==0) deck.circle(p(-4,6,-3),.9,false);
            if ((cores&4)==0) deck.circle(p(4,6,-3),.9,false);
            if (cores==7 && owner==0) deck.circle(model.stableCity(),1,shell>0);
        }
        if (rekindled>=0) deck.mark("camp",p(0,6.3,-7),Items.SHROOMLIGHT,.7f,.55f);
    }

    @Override public void close(Site ignored) {
        closed=true;
        if (pass!=null) pass.clear();
        if (deck!=null) deck.clear();
        view.clear();
        hints.clear();
        live.clear();
        ready.clear();
        offers.clear();
        lakes.clear();
        step=null;
        channel=null;
        command=null;
    }
}
