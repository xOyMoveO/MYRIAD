package com.myriad.game.realm.exploration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Local field guide. A study answer can earn a paper miniature, never a match witness or a server entitlement. */
public final class RealmJournal {
    public enum World { SKY, WHALE, GATES, MACHINE, GHOST, TIME, TREE, STAR, INVERSION, BEARER, END }
    public static final List<World> WORLDS = List.of(World.values());
    public enum Topic {
        REGION(10), LAW(10), ROUTE(10), LIFE(15), EVENT(10), BOSS(15), HISTORY(10), SECRET(10), WONDER(10);
        public final int weight;
        Topic(int weight) { this.weight = weight; }
    }
    public enum Background { DEFAULT, LAST, RANDOM, FIXED, WONDER }
    public enum Visibility { PRIVATE, FRIENDS, SERVER }
    public enum Observation { ARRIVAL, OFFER, WARDEN, FORTRESS, RESTORED }
    public static final int LIMIT = 128;
    public record Entry(UUID session, long tick, World world, Observation event) {
        public Entry {
            Objects.requireNonNull(session);
            Objects.requireNonNull(world);
            Objects.requireNonNull(event);
            if (tick < 0 || world != World.SKY && event != Observation.ARRIVAL && event != Observation.OFFER)
                throw new IllegalArgumentException("Invalid observation");
        }
    }
    public record Stamp(World world, Topic topic) {}
    public record Exhibit(World world, int slot) {}
    public record Save(int version, UUID owner, List<Stamp> studies, List<Entry> entries, boolean recording,
                       Background background, World fixed, World room, List<Exhibit> exhibits,
                       List<World> pins, List<Visibility> visibility, World companion, List<Integer> treats,
                       boolean visited) {}

    private final UUID owner;
    private final List<Stamp> studies = new ArrayList<>();
    private final List<Entry> entries = new ArrayList<>();
    private final List<Exhibit> exhibits = new ArrayList<>();
    private final List<World> pins = new ArrayList<>();
    private final List<Visibility> visibility = new ArrayList<>(Collections.nCopies(3, Visibility.PRIVATE));
    private final List<Integer> treats = new ArrayList<>(Collections.nCopies(WORLDS.size(), 0));
    private boolean recording = true, visited;
    private Background background = Background.DEFAULT;
    private World fixed = World.SKY, room, companion;

    public RealmJournal(UUID owner) { this.owner = Objects.requireNonNull(owner); }

    public Save snapshot() {
        return new Save(1, owner, List.copyOf(studies), List.copyOf(entries), recording, background, fixed, room,
                List.copyOf(exhibits), List.copyOf(pins), List.copyOf(visibility), companion, List.copyOf(treats), visited);
    }

    /** Replay the same prerequisites on load. Nothing in this format identifies a natural match. */
    public static RealmJournal restore(UUID owner, Save data) {
        if (data.version != 1 || !owner.equals(data.owner) || data.studies.size() > WORLDS.size() * Topic.values().length
                || data.entries.size() > LIMIT || data.exhibits.size() > 9 || data.pins.size() > 3
                || data.visibility.size() != 3 || data.treats.size() != WORLDS.size())
            throw new IllegalArgumentException("Invalid journal header");
        var journal = new RealmJournal(owner);
        for (Stamp stamp : data.studies)
            if (!journal.study(stamp.world, stamp.topic)) throw new IllegalArgumentException("Invalid study order");
        for (Entry entry : data.entries)
            if (!journal.observe(entry)) throw new IllegalArgumentException("Invalid observation sequence");
        journal.recording = data.recording;
        journal.backdrop(data.background, data.fixed);
        if (data.room != null) journal.theme(data.room);
        if (data.companion != null) journal.follow(data.companion);
        for (Exhibit item : data.exhibits) journal.place(item.world, item.slot);
        for (World pin : data.pins) journal.pin(pin);
        for (int i = 0; i < 3; i++) journal.visibility(i, data.visibility.get(i));
        for (World world : WORLDS) {
            int n = data.treats.get(world.ordinal());
            if (n < 0 || n > 3 || n != 0 && !journal.completed(world))
                throw new IllegalArgumentException("Invalid companion");
            journal.treats.set(world.ordinal(), n);
        }
        if (data.visited) journal.visit();
        if (!journal.snapshot().equals(data)) throw new IllegalArgumentException("Inconsistent collection");
        return journal;
    }

    public boolean studied(World world, Topic topic) { return studies.contains(new Stamp(world, topic)); }
    public boolean completed(World world) { return studied(world, Topic.WONDER); }
    public int progress(World world) {
        int total = 0;
        for (Topic topic : Topic.values()) if (studied(world, topic)) total += topic.weight;
        return total;
    }
    public int fragments() {
        return (int) WORLDS.stream().filter(w -> w != World.END && completed(w)).count();
    }
    public int level() { return 1 + studies.size() * 59 / (WORLDS.size() * Topic.values().length); }
    public int rank() {
        int n = level();
        return n <= 5 ? 0 : n <= 10 ? 1 : n <= 20 ? 2 : n <= 30 ? 3 : n <= 40 ? 4 : n <= 50 ? 5 : 6;
    }
    public boolean available(World world) {
        if (world.ordinal() < 8) return true;
        long basics = WORLDS.stream().limit(8).filter(w -> studied(w, Topic.BOSS)).count();
        return basics >= (world == World.END ? 8 : 4);
    }
    public Topic next(World world) {
        for (Topic topic : Topic.values()) if (!studied(world, topic)) return topic;
        return null;
    }
    public boolean study(World world, Topic topic) {
        if (topic == null || !available(world) || next(world) != topic
                || world == World.END && topic == Topic.WONDER && fragments() != 10) return false;
        studies.add(new Stamp(world, topic));
        return true;
    }
    /** Out-of-order facts are retained. Chapters are derived, so revisiting cannot duplicate a reward. */
    public boolean chapter(int index) {
        return switch (index) {
            case 0 -> !studies.isEmpty() || !entries.isEmpty();
            case 1, 2, 3, 4 -> studied(WORLDS.get(2 * index - 2), Topic.HISTORY)
                    && studied(WORLDS.get(2 * index - 1), Topic.HISTORY);
            case 5 -> studied(World.INVERSION, Topic.HISTORY);
            case 6 -> studied(World.BEARER, Topic.HISTORY);
            case 7 -> fragments() == 10;
            case 8 -> studied(World.END, Topic.HISTORY);
            case 9 -> visited;
            default -> throw new IllegalArgumentException("Unknown chapter");
        };
    }
    public void visit() { require(World.END); visited = true; }

    /** A reconnect may repeat the current public hint. Never infer skipped events from a later phase. */
    public boolean observe(Entry entry) {
        if (!recording) return false;
        for (Entry previous : entries) {
            if (previous.session.equals(entry.session) && (entry.tick < previous.tick ||
                    previous.world == entry.world && previous.event == entry.event)) return false;
        }
        if (entries.size() == LIMIT) entries.removeFirst();
        entries.add(entry);
        return true;
    }
    public void remove(Entry entry) { entries.remove(entry); }
    public void record(boolean enabled) { recording = enabled; }
    public boolean recording() { return recording; }

    private void require(World world) {
        if (!completed(Objects.requireNonNull(world))) throw new IllegalArgumentException("Locked exhibit");
    }
    public void backdrop(Background mode, World world) {
        if (mode == Background.WONDER) require(world);
        background = Objects.requireNonNull(mode);
        fixed = Objects.requireNonNull(world);
    }
    public World background(int salt) {
        return switch (background) {
            case DEFAULT -> null;
            case FIXED, WONDER -> fixed;
            case LAST -> !entries.isEmpty() ? entries.getLast().world : studies.isEmpty() ? null : studies.getLast().world;
            case RANDOM -> {
                var found = EnumSet.noneOf(World.class);
                studies.forEach(s -> found.add(s.world));
                entries.forEach(e -> found.add(e.world));
                yield found.isEmpty() ? null : List.copyOf(found).get(Math.floorMod(salt, found.size()));
            }
        };
    }
    public void theme(World world) { require(world); room = world; }
    public void place(World world, int slot) {
        require(world);
        Objects.checkIndex(slot, 9);
        exhibits.removeIf(e -> e.slot == slot || e.world == world);
        exhibits.add(new Exhibit(world, slot));
    }
    public void takeDown(int slot) { exhibits.removeIf(e -> e.slot == slot); }
    public void follow(World world) { if (world != null) require(world); companion = world; }
    public void feed() {
        require(companion);
        int i = companion.ordinal();
        treats.set(i, Math.min(3, treats.get(i) + 1));
    }
    public void pin(World world) {
        require(world);
        int index = pins.indexOf(world);
        if (index >= 0) {
            pins.remove(index);
            visibility.remove(index);
            visibility.add(Visibility.PRIVATE);
            return;
        }
        if (pins.size() == 3) throw new IllegalStateException("Card full");
        visibility.set(pins.size(), Visibility.PRIVATE);
        pins.add(world);
    }
    public void visibility(int index, Visibility mode) { visibility.set(index, Objects.requireNonNull(mode)); }
    /** Preview only. There is no transmission path, and no remote source of friendship claims. */
    public List<World> preview(Visibility audience) {
        var visible = new ArrayList<World>();
        for (int i = 0; i < pins.size(); i++)
            if (visibility.get(i).ordinal() >= audience.ordinal()) visible.add(pins.get(i));
        return List.copyOf(visible);
    }
}
