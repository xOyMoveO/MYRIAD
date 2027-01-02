package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.realm.worlds.RealmScene.*;

/** Eight fixed seed beds, each with its own legal second point. Only the two
 * pre-surveyed structures can ever change block collision. */
final class GrovePlots {
    private enum Plant {
        VINE(-5,-3), WOOD(5,3), STAR(-8,3), LOTUS(8,-3),
        WIND(-2,8), DREAM(2,-8), THORN(2,8), ROOT(-2,-8);
        final int x,z;
        Plant(int x,int z) { this.x=x; this.z=z; }
    }

    private static final class Bed {
        UUID gardener;
        boolean guardian;
        long born, closing=-1, next;
        int speed;
        LivingSpan span;
        boolean ready;
        int age(long tick) { return gardener==null ? -1 : (int)(tick-born)+speed; }
    }
    private record Selection(Plant plant,long expiry) {}
    private final Site s;
    private final CarrierDeck deck;
    private final Map<Plant,Bed> beds=new java.util.EnumMap<>(Plant.class);
    private final Map<UUID,Selection> pending=new HashMap<>();
    private final Map<UUID,Integer> dew=new HashMap<>();

    GrovePlots(Site s,CarrierDeck deck) {
        this.s=s;
        this.deck=deck;
        for (var plant:Plant.values()) {
            var bed=new Bed();
            var cells=span(s,plant);
            if (!cells.isEmpty()) bed.span=new LivingSpan(cells);
            beds.put(plant,bed);
        }
    }

    private static List<Cell> span(Site s,Plant plant) {
        var cells=new ArrayList<Cell>();
        var c=BlockPos.containing(s.center());
        if (plant==Plant.VINE) for (int x=-4;x<=4;x++) {
            var p=c.offset(x,3,-6);
            cells.add(new Cell(p.getX(),p.getY(),p.getZ(),Tile.TEAL));
        }
        if (plant==Plant.WOOD) for (int y=0;y<3;y++) {
            var p=c.offset(5,y,5);
            cells.add(new Cell(p.getX(),p.getY(),p.getZ(),Tile.TEAL));
        }
        return cells;
    }

    static List<Cell> layout(Site s) {
        var cells=new ArrayList<>(span(s,Plant.VINE));
        cells.addAll(span(s,Plant.WOOD));
        return cells;
    }

    int dew(Member m) { return dew.getOrDefault(m.id(),2); }
    boolean pay(Member m) {
        if (dew(m)<=0) return false;
        dew.put(m.id(),dew(m)-1);
        return true;
    }
    int count(Member m) {
        int n=0;
        for (Bed bed:beds.values()) if (m.id().equals(bed.gardener)) n++;
        return n;
    }
    private Vec3 root(Plant plant) { return s.center().add(plant.x,0,plant.z); }
    private Vec3 destination(Plant plant) {
        return root(plant).add(0,0,Math.abs(plant.z)==8 ? -Math.signum(plant.z)*2 : Math.signum(plant.z)*2);
    }
    int stage(long tick) {
        int age=beds.get(Plant.VINE).age(tick);
        return age<0 ? 0 : age<20 ? 1 : age<80 ? 2 : age<160 ? 3 : 4;
    }
    boolean connected() { return beds.get(Plant.VINE).ready && beds.get(Plant.VINE).span.visible(); }
    private static boolean near(Member m,Vec3 q) { return m.feet().distanceToSqr(q)<=1.45; }

    Hint hint(Member m,long tick,boolean guide) {
        var intent=pending.get(m.id());
        if (intent!=null) {
            var end=destination(intent.plant);
            return new Hint("tree.direct",end,(int)Math.max(0,intent.expiry-tick),near(m,end));
        }
        for (Plant plant:Plant.values()) {
            var q=root(plant);
            if (!near(m,q)) continue;
            var bed=beds.get(plant);
            if (!bed.ready || bed.closing>=0)
                return new Hint("tree.wither",q,(int)Math.max(0,bed.closing-tick),false);
            int age=bed.age(tick);
            if (age<0) {
                if (count(m)>=2) return new Hint("tree.limit",q,0,false);
                if (dew(m)==0) return new Hint("tree.collect",q,0,true);
                return new Hint("tree.plant",q,0,true);
            }
            if (age<20) return new Hint("tree.sprout",q,20-age,false);
            if (m.guardian()!=bed.guardian) return new Hint("tree.cut",q,0,true);
            if (age<80) return new Hint("tree.harvest",q,80-age,true);
            return new Hint("tree."+plant.name().toLowerCase(java.util.Locale.ROOT),q,
                    Math.max(0,160-age),tick>=bed.next);
        }
        if (guide) return new Hint("tree.plant",root(Plant.VINE),0,false);
        return null;
    }

    private static void heal(Member m,float ratio) {
        var p=m.player();
        p.setHealth(Math.min(p.getMaxHealth(),p.getHealth()+p.getMaxHealth()*ratio));
    }

    void use(Member m,Hint hint,long tick) {
        var id=m.id();
        var intent=pending.remove(id);
        if (intent!=null) {
            var target=intent.plant();
            var bed=beds.get(target);
            if (near(m,destination(target)) && intent.expiry()>tick && bed.gardener==null
                    && bed.ready && count(m)<2 && pay(m)) {
                bed.born=tick;
                bed.speed=0;
                bed.next=tick;
                bed.guardian=m.guardian();
                bed.gardener=id;
            }
            return;
        }
        for (var plant:Plant.values()) if (near(m,root(plant))) {
            var bed=beds.get(plant);
            if (bed.gardener==null) {
                if (dew(m)==0) dew.put(id,1);
                else if (count(m)<2) pending.put(id,new Selection(plant,tick+120));
            } else if (hint.key().equals("tree.cut") || hint.key().equals("tree.harvest")) {
                if (m.guardian()==bed.guardian) dew.put(id,Math.min(4,dew(m)+2));
                bed.closing=tick+(bed.span!=null && bed.span.visible()?60:0);
            } else {
                bed.next=tick+100;
                switch (plant) {
                    case WIND -> {
                        m.player().setDeltaMovement(0,.86,-.34);
                        m.player().syncVelocity=true;
                    }
                    case ROOT -> deck.land(m,s.center().add(3,0,7));
                    case LOTUS -> heal(m,.08f);
                    case STAR -> deck.circle(root(Plant.ROOT),1,false);
                    case VINE, WOOD -> bed.speed+=80;
                    case DREAM, THORN -> bed.speed+=40;
                }
            }
            return;
        }
    }

    void reset() {
        for (Bed bed:beds.values()) if (bed.span!=null) bed.span.reset(s);
    }

    boolean visible(ServerPlayer viewer,net.minecraft.world.entity.Entity target) {
        var center=root(Plant.DREAM);
        return !mist || target.position().distanceToSqr(center)>4 || viewer.position().distanceToSqr(center)<=9;
    }

    private boolean mist;
    void tick(Frame frame,CanopyTravel travel) {
        long tick=frame.tick();
        pending.entrySet().removeIf(e -> e.getValue().expiry<=tick || beds.get(e.getValue().plant).gardener!=null
                || frame.members().stream().noneMatch(m -> m.id().equals(e.getKey()) && m.canAct() && !m.interrupted()));
        for (var plant:Plant.values()) {
            var bed=beds.get(plant);
            if (!bed.ready) bed.ready=bed.span==null || bed.span.toggle(frame,false);
            if (bed.gardener!=null && bed.closing>=0 && tick>=bed.closing) {
                if (bed.span==null || bed.span.toggle(frame,false)) {
                    bed.gardener=null;
                    bed.closing=-1;
                } else bed.closing=tick+60;
            }
            int age=bed.age(tick);
            if (age>=0 && age<160 && (tick%3000>=2700 || travel.tending(bed.gardener,root(plant)))) {
                bed.speed+=s.strong()?3:1;
                age=bed.age(tick);
            }
            if (age>=160 && bed.closing<0 && bed.span!=null && !bed.span.visible() && tick%10==0)
                bed.span.toggle(frame,true);
            if (plant==Plant.DREAM) mist=age>=80 && bed.closing<0;
            if (plant==Plant.THORN && age>=80 && bed.closing<0) {
                for (var m:frame.members()) if (near(m,root(plant)) && m.guardian()!=bed.guardian && !m.interrupted()) {
                    m.player().setDeltaMovement(m.player().getDeltaMovement().multiply(.6,1,.6));
                    m.player().syncVelocity=true;
                }
            }
            if (tick%10==0) {
                float size=age<0?.32f:age<20?.48f:age<80?.68f:age<160?.85f:1.1f;
                deck.mark("bed"+plant,root(plant).add(0,size*.5,0),bed.closing>=0?Items.REDSTONE_BLOCK:
                        age<0?Items.PRISMARINE:age<80?Items.IRON_BLOCK:Items.GOLD_BLOCK,size,size);
            }
        }
    }
}
