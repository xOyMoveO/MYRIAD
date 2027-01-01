package com.myriad.game.realm;

import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

/** CF-1 replaces slots on their next spawn. The same life can never pay twice across a stage change. */
public final class SkyCamps {
    public enum Form {
        SPRITE("sprite",false), FALCON("falcon",true), SENTINEL("sentinel",false),
        COLOSSUS("colossus",false), DRAKE("drake",true);
        public final String model;
        final boolean flies;
        Form(String id, boolean flies) { this.model="cloudforge_sky_"+id; this.flies=flies; }
    }
    public record Motion(double lift, boolean telegraph, boolean grounded) {}
    public record Value(int gold,int xp) {
        Value plus(Value other) { return new Value(gold+other.gold,xp+other.xp); }
    }
    public record Spawn(String source, long generation, Form form, Vec3 feet, Value value) {}
    public record Budget(Value total, Value sky, int skySlots) {}

    private final Map<String,MonsterManager.SpawnPointInfo> sources = new HashMap<>();
    private final Map<String,Spawn> occupied = new HashMap<>();
    private final Map<String,Long> last = new HashMap<>();
    private final boolean northFirst;

    public SkyCamps(List<MonsterManager.SpawnPointInfo> points, boolean northFirst) {
        this.northFirst=northFirst;
        for (var p : points) {
            if (MonsterType.byId(p.typeId())==null || sources.putIfAbsent(p.id(),p)!=null)
                throw new IllegalArgumentException("Invalid CF-1 camp "+p.id());
        }
    }

    private Spawn resolve(String id, long generation, long elapsed) {
        var p=sources.get(id);
        if (p==null || generation<0 || elapsed<0) throw new IllegalArgumentException("Invalid spawn");
        var type=MonsterType.byId(p.typeId());
        var tempo=MatchTempo.CLOUDFORGE_V1;
        var value=new Value(tempo.supply().campGold(type.goldFor(tempo)),tempo.supply().campXp(type.xpFor(tempo)));
        var field=new Spawn(id,generation,null,Vec3.atBottomCenterOf(p.pos()),value);
        if (elapsed<4200 || !(id.startsWith("w_") || id.startsWith("e_"))) return field;
        int side=id.startsWith("w_") ? -1 : 1;
        boolean deep=elapsed>=9600, full=elapsed>=14400;
        Form form=switch (id.substring(2)) {
            case "hare_front" -> Form.SPRITE;
            case "scout_in" -> Form.FALCON;
            case "hare_tower" -> deep && !full ? Form.SENTINEL : null;
            case "scout_home" -> deep && !full ? Form.FALCON : null;
            case "walker" -> full ? Form.COLOSSUS : null;
            default -> null;
        };
        if (form==null) return field;
        boolean north = id.endsWith("front") || id.endsWith("_in") ? northFirst : !northFirst;
        Vec3 feet = new Vec3(side*30+.5,north ? 95 : 94,north ? -27.5 : 29.5);
        if (form==Form.SPRITE || form==Form.SENTINEL) feet=feet.add(side*2,0,2);
        else feet=feet.add(-side*2,0,-2);
        // One of the two patrol forms alternates on successive lives, mirrored on both sides.
        if (full && generation%2!=0) {
            if (form==Form.FALCON) form=Form.DRAKE;
            else if (form==Form.SPRITE) form=Form.SENTINEL;
        }
        return new Spawn(id,generation,form,feet,value);
    }

    public Budget budget(long elapsed) {
        var total=new Value(0,0);
        var sky=total;
        int slots=0;
        for (var id : sources.keySet()) {
            var plan=resolve(id,0,elapsed);
            total=total.plus(plan.value);
            if (plan.form!=null) { sky=sky.plus(plan.value); slots++; }
        }
        return new Budget(total,sky,slots);
    }

    public Spawn spawn(String id,long generation,long elapsed) {
        if (occupied.containsKey(id) || generation<=last.getOrDefault(id,-1L)) return null;
        var slot=resolve(id,generation,elapsed);
        // A displaced incumbent (e.g. the scout during the late colossus handoff) owns its pad until death.
        if (slot.form!=null && occupied.values().stream().anyMatch(s -> s.feet.equals(slot.feet))) {
            var original=sources.get(id);
            var fallback=new Spawn(id,generation,null,Vec3.atBottomCenterOf(original.pos()),slot.value);
            occupied.put(id,fallback);
            last.put(id,generation);
            return fallback;
        }
        occupied.put(id,slot);
        last.put(id,generation);
        return slot;
    }

    /** Consumes the same slot for either presentation. Global farm modifiers remain with the reward caller. */
    public Value finish(Spawn slot) {
        return slot!=null && occupied.remove(slot.source,slot) ? slot.value : null;
    }

    /** 2.5 s of continuous melee reach per 6 s circuit. No hovering forever. */
    public static Motion motion(Form form, long age) {
        if (!form.flies) return new Motion(0,false,true);
        int t=Math.floorMod(age,120);
        double height=form==Form.DRAKE ? 3 : 2;
        if (t<50) return new Motion(0,false,true);
        if (t<70) return new Motion((t-50)*height/20,false,false);
        if (t<100) return new Motion(height,t>=80,false);
        return new Motion((120-t)*height/20,true,false);
    }
}
