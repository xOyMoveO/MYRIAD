package com.myriad.client.gui.lobby;

import com.myriad.character.BuildOrder;
import com.google.gson.Gson;
import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;

/** Installation-local recommendations. No network, purchase, selection or learn actions. */
public final class HeroJournal {
    static final List<String> ATTRIBUTES = BuildOrder.ATTRIBUTES;
    static final int SLOTS = 10;
    private static final Gson JSON = new Gson();
    private static HeroJournal current;
    private Set<String> favorites = new HashSet<>();
    private List<String> recent = new ArrayList<>();
    private Map<String, Plan> plans = new HashMap<>();
    private Map<String, Integer> active = new HashMap<>();
    private String showcase = "tianxing";
    boolean composition = true;
    int sky;
    private transient boolean damaged;

    record Plan(String name, int branches, int attribute, int secondary, int spec, int supply, int order,
                String memo, boolean starred, BuildOrder advanced) {
        Plan(String name, int branches, int attribute, int secondary, int spec, int supply, int order,
             String memo, boolean starred) {
            this(name, branches, attribute, secondary, spec, supply, order, memo, starred, null);
        }
        Plan {
            // Gson supplies null for the absent memo in the original four-slot format.
            if(memo==null){memo="";secondary=attribute==3?0:3;}
        }
        Plan(String name,int branches,int attribute){this(name,branches,attribute,attribute==3?0:3,0,0,0,"",false);}
        int index(int slot) {
            return switch (slot) {
                case -1 -> branches & 1;
                case 0, 1 -> slot + 2;
                case 2 -> 4 + ((branches >> 1) & 1);
                case 3 -> 6 + ((branches >> 2) & 1);
                default -> -1;
            };
        }
        boolean valid() {
            return name != null && !name.isBlank() && name.length() <= 24 && branches >= 0 && branches < 8
                    && attribute >= 0 && attribute < ATTRIBUTES.size() && secondary>=0 && secondary<ATTRIBUTES.size()
                    && secondary!=attribute && spec>=0 && spec<=(attribute==5?0:2) && supply>=0 && supply<5
                    && order>=0 && order<HeroPlans.ORDERS.size() && memo.length()<=96
                    && (advanced == null || advanced.valid() && advanced.choice(attribute) == spec)
                    && (name+memo).chars().noneMatch(c->c<32||c==127||c==167);
        }
    }

    private static Path file() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config/myriad-heroes.json");
    }

    public static HeroJournal get() {
        if (current == null) current = load(file());
        return current;
    }

    static HeroJournal load(Path file) {
        try {
            if (!Files.exists(file)) return new HeroJournal();
            var journal = JSON.fromJson(Files.readString(file), HeroJournal.class);
            if (journal == null || journal.favorites == null || journal.recent == null
                    || journal.plans == null || journal.active == null) throw new IOException("Missing archive data");
            journal.plans.values().removeIf(p -> p == null || !p.valid());
            journal.active.values().removeIf(i -> i == null || i < 0 || i >= SLOTS);
            journal.sky = Math.clamp(journal.sky, 0, 4);
            if (CharacterType.byId(journal.showcase) == null) journal.showcase = "tianxing";
            return journal;
        } catch (RuntimeException | IOException ex) {
            Myriad.LOGGER.warn("Cannot read hero journal, preserving original", ex);
            var journal = new HeroJournal();
            journal.damaged = true;
            return journal;
        }
    }

    boolean save() { return save(file()); }
    boolean save(Path path) {
        try {
            Files.createDirectories(path.getParent());
            if (damaged) {
                Files.move(path, path.resolveSibling("myriad-heroes.broken-" + System.currentTimeMillis() + ".json"));
                damaged = false;
            }
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(tmp, JSON.toJson(this));
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException | RuntimeException ex) {
            Myriad.LOGGER.warn("Cannot save hero journal", ex);
            return false;
        }
    }

    public CharacterType showcase() { return CharacterType.byId(showcase); }
    boolean showcase(CharacterType role) {
        String old = showcase;
        showcase = role.getId();
        if (save()) return true;
        showcase = old;
        return false;
    }
    public void remember(String role) {
        if (CharacterType.byId(role) == null || !recent.isEmpty() && role.equals(recent.getFirst())) return;
        recent.remove(role);
        recent.addFirst(role);
        while (recent.size() > 10) recent.removeLast();
        save();
    }
    int recency(String id) { return recent.indexOf(id); }
    boolean favorite(String id) { return favorites.contains(id); }
    boolean toggle(String id) { return toggle(id, file()); }
    boolean toggle(String id, Path target) {
        boolean added = favorites.add(id);
        if (!added) favorites.remove(id);
        if (save(target)) return true;
        if (added) favorites.remove(id);
        else favorites.add(id);
        return false;
    }
    int active(String role) { return active.getOrDefault(role, 0); }
    Plan plan(String role, int slot) { return plans.get(role + "/" + slot); }
    void select(String role, int slot, Plan plan) {
        if (!plan.valid() || slot < 0 || slot >= SLOTS || CharacterType.byId(role) == null)
            throw new IllegalArgumentException("Invalid loadout");
        plans.put(role + "/" + slot, plan);
        active.put(role, slot);
    }
    boolean store(String role,int slot,Plan plan,boolean makeDefault){
        if(slot<0||slot>=SLOTS||HeroPlans.route(role,plan).size()!=21)return false;
        String id=role+"/"+slot;
        var old=plans.put(id,plan);
        var previous=active.get(role);
        if(makeDefault)active.put(role,slot);
        if(save())return true;
        if(old==null)plans.remove(id);else plans.put(id,old);
        if(previous==null)active.remove(role);else active.put(role,previous);
        return false;
    }

    /** Read-only local choices. A match selection never writes back to the archive. */
    public record BattlePlan(int slot, String role, String name, List<String> route, String primary,
                             String secondary, String specialty, String supply, BuildOrder advanced) {
        public BattlePlan(int slot, String role, String name, List<String> route, String primary,
                          String secondary, String specialty, String supply) {
            this(slot, role, name, route, primary, secondary, specialty, supply, null);
        }
        public boolean suggests(String key) { return primary.equals(key) || route.contains(key); }
    }

    public List<BattlePlan> battlePlans(String role) {
        var result = new ArrayList<BattlePlan>();
        for (int slot = 0; slot < SLOTS; slot++) {
            var plan = plan(role, slot);
            if (plan != null) append(result, role, slot, plan);
        }
        for (int style = 0; style < 3; style++) append(result, role, -1 - style, HeroPlans.official(role, style));
        return List.copyOf(result);
    }

    public int preferredSlot(String role) {
        var slot = active(role);
        if (plan(role, slot) != null) return slot;
        for (int i = 0; i < SLOTS; i++) if (plan(role, i) != null) return i;
        return -1;
    }

    private static void append(List<BattlePlan> list, String role, int slot, Plan plan) {
        var route = HeroPlans.route(role, plan);
        if (route.size() != 21) return;
        String key = ATTRIBUTES.get(plan.attribute());
        var choices = com.myriad.character.AttributeSpecializations.choices(key);
        String spec = plan.spec() == 0 ? "" : choices.get(plan.spec() - 1).actionId();
        list.add(new BattlePlan(slot, role, plan.name(), route, key, ATTRIBUTES.get(plan.secondary()), spec,
                com.myriad.game.arena.TacticalSupplySystem.supplyIds().get(plan.supply()), plan.advanced()));
    }

    public static String recommended(String role, int slot) {
        var plan = get().plan(role, get().active(role));
        if (plan == null) return "";
        var skill = FirstGroupSkills.node(role, plan.index(slot));
        return skill == null ? "" : skill.getId();
    }
    public static String recommendedAttribute(String role) {
        var plan = get().plan(role, get().active(role));
        return plan == null ? "" : ATTRIBUTES.get(plan.attribute());
    }
    public static boolean recommends(String role, String key) {
        if (key == null || key.isBlank()) return false;
        if (recommendedAttribute(role).equals(key)) return true;
        var skill = FirstGroupSkills.byId(key);
        return skill != null && key.equals(recommended(role, skill.slot()));
    }
}
