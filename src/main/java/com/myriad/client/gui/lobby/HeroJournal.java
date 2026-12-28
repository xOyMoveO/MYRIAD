package com.myriad.client.gui.lobby;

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
    static final List<String> ATTRIBUTES = List.of("strength", "wisdom", "speed", "defense", "cooldown", "movement_speed");
    static final int SLOTS = 4;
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

    record Plan(String name, int branches, int attribute) {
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
                    && attribute >= 0 && attribute < ATTRIBUTES.size();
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
    boolean toggle(String id) {
        if (!favorites.add(id)) favorites.remove(id);
        return save();
    }
    int active(String role) { return active.getOrDefault(role, 0); }
    Plan plan(String role, int slot) { return plans.get(role + "/" + slot); }
    void select(String role, int slot, Plan plan) {
        if (!plan.valid() || slot < 0 || slot >= SLOTS || CharacterType.byId(role) == null)
            throw new IllegalArgumentException("Invalid loadout");
        plans.put(role + "/" + slot, plan);
        active.put(role, slot);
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
