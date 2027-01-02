package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import com.myriad.game.realm.Worldbearer;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** A physical scale stair, a moving chain rest and a timed updraft around a stable upper court. */
final class ColossusPass {
    private record Rider(int side, Vec3 at) {}
    private static final class Hook {
        int remaining=2;
        long recharge, until;
        Vec3 hold;
    }
    private final Map<UUID,Rider> riders=new HashMap<>();
    private final Map<UUID,Hook> hooks=new HashMap<>();
    private final Worldbearer model;
    private final Site site;
    private final CarrierDeck deck;
    private long now;

    ColossusPass(Worldbearer model, Site site, CarrierDeck deck) {
        this.model=model;
        this.site=site;
        this.deck=deck;
    }

    static List<Cell> layout(Site site) {
        var c=BlockPos.containing(site.center());
        int sign=site.cherry() ? -1 : 1;
        var cells=new ArrayList<Cell>();
        for (int x=-6;x<=6;x++) for (int z=-8;z<=8;z++) {
            Tile tile=x==0 || z==0 ? Tile.CARVED : Math.abs(x)==6 || Math.abs(z)==8 ? Tile.INLAY :
                    z<0 && x<0 ? Tile.TEAL : z<0 ? Tile.LAPIS : Tile.SAND;
            cells.add(new Cell(c.getX()+x,c.getY()+5,c.getZ()+sign*z,tile));
        }
        for (int side:new int[]{-1,1}) {
            // Wide, mirrored approaches with full-block landings at both ends.
            for (int x=7;x<=9;x++) for (int i=0;i<=6;i++) {
                int z=sign*(i-9);
                var tile=i==6 ? Tile.LIGHT : sign>0 ? Tile.SOUTH : Tile.NORTH;
                cells.add(new Cell(c.getX()+x*side,c.getY()+Math.min(i,5),c.getZ()+z,tile));
            }
            for (int x=7;x<=9;x++) for (int z=3;z<=7;z++)
                cells.add(new Cell(c.getX()+x*side,c.getY()+2,c.getZ()+sign*z,
                        x==8 ? Tile.INLAY : Tile.TEAL));
            for (int h=0;h<3;h++) {
                cells.add(new Cell(c.getX()+side*2,c.getY()+6+h,c.getZ()-sign*7,
                        h==2 ? Tile.LIGHT : Tile.RIB));
                cells.add(new Cell(c.getX()+side*10,c.getY()+h,c.getZ()+sign*5,
                        h==1 ? Tile.LIGHT : Tile.TEAL));
            }
        }
        return List.copyOf(cells);
    }

    Vec3 p(double x, double y, double z) {
        return site.center().add(x,y,site.cherry() ? -z : z);
    }

    Vec3 scale(int side) { return p(side*8,3,5+Math.sin(now*Math.PI/100)*1.4); }

    void tick(long tick, Map<UUID,Member> live) {
        now=tick;
        for (var hook : hooks.values()) {
            while (hook.remaining<2 && now>=hook.recharge) {
                hook.remaining++;
                hook.recharge+=240;
            }
        }
        hooks.forEach((id,h)-> {
            var m=live.get(id);
            if (h.hold!=null && (now>=h.until || m==null || m.interrupted() || !m.canAct()
                    || h.hold.distanceToSqr(m.feet())>2.25)) h.hold=null;
        });
        for (var id:List.copyOf(riders.keySet())) {
            var m=live.get(id);
            var ride=riders.get(id);
            Vec3 next=scale(ride.side);
            if (m==null || m.interrupted() || !m.canAct()) {
                riders.remove(id);
                continue;
            }
            if (now%4!=0) continue;
            if (!deck.carry(m,ride.at,next)) {
                if (m.player().getDeltaMovement().y>.1 && m.feet().distanceToSqr(ride.at)<2) {
                    var v=scale(ride.side).subtract(ride.at).scale(.25);
                    m.player().setDeltaMovement(m.player().getDeltaMovement().add(v));
                    m.player().syncVelocity=true;
                }
                riders.remove(id);
            } else riders.put(id,new Rider(ride.side,next));
        }
        if (now>=3000 && now%4==0)
            for (int side:new int[]{-1,1}) deck.mark("scale"+side,scale(side).add(0,.05,0),Items.GOLD_BLOCK,1.7f,.12f);
    }

    boolean anchor(Member m) {
        if (!deck.supported(m,m.feet()) || m.feet().distanceToSqr(model.anchor())>24*24) return false;
        var hook=hooks.computeIfAbsent(m.id(),id -> new Hook());
        if (hook.remaining<=0 || hook.hold!=null) return false;
        if (hook.remaining--==2) hook.recharge=now+240;
        hook.hold=m.feet();
        hook.until=now+100;
        return true;
    }

    int charges(UUID id) {
        var hook=hooks.get(id);
        return hook==null ? 2 : hook.remaining;
    }

    boolean anchored(UUID id) {
        var hook=hooks.get(id);
        return hook!=null && hook.hold!=null;
    }

    boolean board(Member m, int side) {
        var point=scale(side);
        if (!go(m,point)) return false;
        riders.put(m.id(),new Rider(side,point));
        return true;
    }

    boolean go(Member m, Vec3 target) {
        if (target.y==model.stableCity().y) {
            // Transform the same 1:10 entrance coordinate as the stable-city map.
            Vec3 city=model.stableCity();
            Vec3 projected=model.projected(city.add(target.subtract(city).scale(10)));
            var entrance=model.enter(projected);
            if (entrance.isEmpty()) return false;
            target=city.add(entrance.get().subtract(city).scale(.1));
        }
        if (!deck.land(m,target)) return false;
        riders.remove(m.id());
        var hook=hooks.get(m.id());
        if (hook!=null) hook.hold=null;
        return true;
    }

    void clear() { riders.clear(); hooks.clear(); }
}
