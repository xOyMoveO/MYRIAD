package com.myriad.game.realm;

import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/** CF-1 replaces slots on their next spawn. The same life can never pay twice across a stage change. */
public final class SkyCamps {
    public enum Form {
        SPRITE("sprite",false,1.65F,.76F,1.04F,1.42F,19,11),
        FALCON("falcon",true,2.1F,.79F,1.56F,1.48F,19,11),
        SENTINEL("sentinel",false,2.1F,1.18F,1.34F,2.25F,19,11),
        COLOSSUS("colossus",false,3.25F,1.58F,2.34F,3.20F,32,24),
        DRAKE("drake",true,3.5F,1.3F,2.38F,2.55F,36,26);
        public final String model;
        private final MonsterType.CherryModel body;
        private final com.myriad.game.arena.CherryRiftAttackTiming timing;
        public MonsterType.CherryModel body() { return body; }
        public com.myriad.game.arena.CherryRiftAttackTiming timing() { return timing; }
        final boolean flies;
        Form(String id,boolean flies,float scale,float lift,float width,float height,int duration,int hit) {
            model="cloudforge_sky_"+id;
            this.flies=flies;
            body=new MonsterType.CherryModel(scale,lift,width,height);
            timing=new com.myriad.game.arena.CherryRiftAttackTiming(duration,hit);
        }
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
    private final MatchTempo tempo;
    private final boolean northFirst;
    private final long advance;
    private boolean closed;
    private static final Identifier LIGHT_FALL = Identifier.fromNamespaceAndPath(Myriad.MODID, "sky_colossus");
    private static final int LIGHT_FALL_TICKS = 15 * 20;
    private static final class Perks {
        final EnumSet<Form> ready = EnumSet.noneOf(Form.class);
        long lightUntil;
    }

    // Bind one-shot rewards to this participant's live body. A disconnected replacement cannot
    // inherit the old object's effects or replay the receipt.
    private final Map<ServerPlayer, Perks> rewards = new IdentityHashMap<>();

    public SkyCamps(List<MonsterManager.SpawnPointInfo> points, boolean northFirst) {
        this(points, MatchTempo.CLOUDFORGE_V1, northFirst, 0);
    }

    /** Only the isolated capture fixture accelerates the stage clock. */
    public SkyCamps(List<MonsterManager.SpawnPointInfo> points, boolean northFirst, long advance) {
        this(points, MatchTempo.CLOUDFORGE_V1, northFirst, advance);
    }

    public SkyCamps(List<MonsterManager.SpawnPointInfo> points, MatchTempo tempo, boolean northFirst, long advance) {
        if (advance < 0 || advance > SkyEncounter.AWAKEN) throw new IllegalArgumentException("Invalid camp clock");
        if (tempo != MatchTempo.CLOUDFORGE_V1 && tempo != MatchTempo.CHERRY_V3)
            throw new IllegalArgumentException("Unsupported sky camp tempo " + tempo);
        this.tempo = tempo;
        this.advance = advance;
        this.northFirst = northFirst;
        for (var p : points) {
            if (MonsterType.byId(p.typeId()) == null || sources.putIfAbsent(p.id(), p) != null)
                throw new IllegalArgumentException("Invalid camp " + p.id());
        }
    }

    public boolean tracks(String id) {
        if (id == null) return false;
        if (tempo == MatchTempo.CHERRY_V3) return id.startsWith("west_") || id.startsWith("east_");
        return id.startsWith("w_") || id.startsWith("e_");
    }

    /** Public static site position for a camp id at the current public match clock (zero fog-of-war leakage). */
    public Vec3 publicSitePos(String id, long elapsed) {
        if (closed || id == null || !sources.containsKey(id) || elapsed < 0) return null;
        return resolve(id, 0, elapsed).feet();
    }

    private Spawn resolve(String id, long generation, long elapsed) {
        var p = sources.get(id);
        if (p == null || generation < 0 || elapsed < 0) throw new IllegalArgumentException("Invalid spawn");
        var type = MonsterType.byId(p.typeId());
        var value = new Value(tempo.supply().campGold(type.goldFor(tempo)), tempo.supply().campXp(type.xpFor(tempo)));
        var field = new Spawn(id, generation, null, Vec3.atBottomCenterOf(p.pos()), value);
        elapsed = Math.addExact(elapsed, advance);
        if (elapsed < RealmClock.Stage.ARRIVAL.tick || !tracks(id)) return field;
        boolean deep = elapsed >= RealmClock.Stage.DEEP.tick, full = elapsed >= RealmClock.Stage.FULL.tick;
        if (tempo == MatchTempo.CHERRY_V3) {
            int side = id.startsWith("west_") ? -1 : 1;
            Form form = switch (id) {
                case "west_garden_hare_1", "east_garden_hare" -> Form.SPRITE;
                case "west_gate_fox", "east_gate_fox" -> Form.FALCON;
                case "west_garden_hare_2", "east_garden_fox" -> deep && !full ? Form.SENTINEL : null;
                case "west_garden_jade_beast", "east_garden_jade_beast" -> full ? Form.COLOSSUS : null;
                default -> null;
            };
            if (form == null) return field;
            int slot = switch (form) {
                case SPRITE -> 0;
                case FALCON -> 1;
                default -> 2;
            };
            if (full && generation % 2 != 0) {
                if (form == Form.FALCON) form = Form.DRAKE;
                else if (form == Form.SPRITE) form = Form.SENTINEL;
            }
            return new Spawn(id, generation, form, SkyGarden.campPad(side, slot), value);
        }
        int side = id.startsWith("w_") ? -1 : 1;
        Form form = switch (id.substring(2)) {
            case "hare_front" -> Form.SPRITE;
            case "scout_in" -> Form.FALCON;
            case "hare_tower" -> deep && !full ? Form.SENTINEL : null;
            case "scout_home" -> deep && !full ? Form.FALCON : null;
            case "walker" -> full ? Form.COLOSSUS : null;
            default -> null;
        };
        if (form == null) return field;
        boolean north = id.endsWith("front") || id.endsWith("_in") ? northFirst : !northFirst;
        Vec3 feet = new Vec3(side * 30 + .5, north ? 95 : 94, north ? -27.5 : 29.5);
        if (form == Form.SPRITE || form == Form.SENTINEL) feet = feet.add(side * 2, 0, 2);
        else feet = feet.add(-side * 2, 0, -2);
        // One of the two patrol forms alternates on successive lives, mirrored on both sides.
        if (full && generation % 2 != 0) {
            if (form == Form.FALCON) form = Form.DRAKE;
            else if (form == Form.SPRITE) form = Form.SENTINEL;
        }
        return new Spawn(id, generation, form, feet, value);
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
        if (closed || occupied.containsKey(id) || generation<=last.getOrDefault(id,-1L)) return null;
        var slot=resolve(id,generation,elapsed);
        // A displaced incumbent (e.g. the scout during the late colossus handoff) owns its pad until death.
        if (slot.form!=null && occupied.values().stream().anyMatch(s -> s.feet.equals(slot.feet))) {
            var original=sources.get(id);
            var fallback=new Spawn(id,generation,null,Vec3.atBottomCenterOf(original.pos()),slot.value);
            occupied.put(id,fallback);
            return fallback;
        }
        occupied.put(id,slot);
        return slot;
    }

    /** Records can be equal across games. Only this actual allocation belongs to the trial. */
    public boolean owns(Spawn slot) {
        return !closed && slot != null && occupied.get(slot.source) == slot;
    }

    /** A failed entity insertion does not spend this generation. */
    public void abort(Spawn slot) {
        if (owns(slot)) occupied.remove(slot.source);
    }

    /** Consumes the same slot for either presentation. Global farm modifiers remain with the reward caller. */
    public Value finish(Spawn slot) {
        if (!owns(slot)) return null;
        occupied.remove(slot.source);
        last.put(slot.source, slot.generation);
        return slot.value;
    }

    private boolean eligible(ServerPlayer player) {
        return !closed && GameManager.skyCamps() == this && MatchArena.isArenaLevel(player.level())
                && CloudforgeEvents.live(player);
    }

    /** Called once from the ordinary farm payout, after the lethal and current-seat checks. */
    public void reward(Spawn slot, ServerPlayer player) {
        if (!owns(slot) || slot.form == null || !eligible(player)) return;
        var perks = rewards.computeIfAbsent(player, ignored -> new Perks());
        if (slot.form == Form.COLOSSUS) {
            var fall = player.getAttribute(Attributes.FALL_DAMAGE_MULTIPLIER);
            if (fall == null) return;
            if (!fall.hasModifier(LIGHT_FALL)) {
                fall.addTransientModifier(new AttributeModifier(LIGHT_FALL, -.5, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
            perks.lightUntil = player.level().getGameTime() + LIGHT_FALL_TICKS;
        }
        perks.ready.add(slot.form);
    }

    public boolean has(ServerPlayer player, Form form) {
        var perks = rewards.get(player);
        return perks != null && eligible(player) && perks.ready.contains(form)
                && (form != Form.COLOSSUS || player.level().getGameTime() < perks.lightUntil);
    }

    boolean spend(ServerPlayer player, Form form) {
        return form != Form.COLOSSUS && has(player, form) && rewards.get(player).ready.remove(form);
    }

    /** Applies to environmental displacements only. Never cancel the damage or a hero's control. */
    public static boolean resistKnockback(ServerPlayer player) {
        var camps = GameManager.skyCamps();
        return camps != null && camps.spend(player, Form.SENTINEL);
    }

    private static void clearFall(ServerPlayer player, Perks perks) {
        if (!perks.ready.remove(Form.COLOSSUS)) return;
        var fall = player.getAttribute(Attributes.FALL_DAMAGE_MULTIPLIER);
        if (fall != null) fall.removeModifier(LIGHT_FALL);
    }

    public void tick(long now) {
        rewards.entrySet().removeIf(entry -> {
            var player = entry.getKey();
            var perks = entry.getValue();
            boolean gone = !eligible(player);
            if (gone || now >= perks.lightUntil) clearFall(player, perks);
            return gone || perks.ready.isEmpty();
        });
    }

    public void close() {
        MonsterManager.retireSky(this);
        closed = true;
        rewards.forEach(SkyCamps::clearFall);
        rewards.clear();
        occupied.clear();
        last.clear();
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
