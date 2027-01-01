package com.myriad.game.realm;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/** Server-only P0 plan. Not a packet, and not registered in the live queue. */
public record RealmPlan(long seed, Tier tier, List<World> worlds, List<World> candidates,
                        Anomaly anomaly, boolean northFirst) {
    public enum Tier { NORMAL, STRONG, DISASTER, FINAL }
    public enum Anomaly { NIGHT, STORM, GRAVITY, SPACE, TIME, SPRING, MOON, METEOR, ECHO, VOID }
    public enum World {
        SKY(Anomaly.GRAVITY), WHALE(Anomaly.VOID), GATES(Anomaly.SPACE), MACHINE(Anomaly.MOON),
        GHOST(Anomaly.NIGHT), TIME(Anomaly.TIME), TREE(Anomaly.VOID), STAR(Anomaly.METEOR),
        INVERSION(Anomaly.GRAVITY), BEARER(null);

        private final Anomaly excluded;
        World(Anomaly excluded) { this.excluded = excluded; }
        boolean disaster() { return this == INVERSION || this == BEARER; }
    }

    // Q310. First two form the public unordered pair. One exceptional pair mixes tiers.
    private static final List<List<World>> FUSIONS = List.of(
        List.of(World.SKY, World.WHALE, World.STAR),
        List.of(World.GHOST, World.GATES, World.MACHINE),
        List.of(World.TIME, World.TREE, World.MACHINE),
        List.of(World.SKY, World.STAR, World.INVERSION),
        List.of(World.TREE, World.WHALE, World.BEARER),
        List.of(World.TIME, World.GHOST, World.GATES),
        List.of(World.STAR, World.INVERSION, World.BEARER),
        List.of(World.MACHINE, World.TIME, World.STAR)
    );

    public RealmPlan {
        Objects.requireNonNull(tier);
        worlds = List.copyOf(worlds);
        candidates = List.copyOf(candidates);
        if (candidates.size()!=2 || candidates.getFirst()==candidates.getLast() ||
                worlds.isEmpty() || !candidates.contains(worlds.getFirst())) {
            throw new IllegalArgumentException("Invalid draft pair");
        }
        if (tier == Tier.FINAL) {
            if (!FUSIONS.contains(worlds) || anomaly!=null || !candidates.contains(worlds.get(1)))
                throw new IllegalArgumentException("Invalid fusion");
        } else {
            World primary=worlds.getFirst();
            if (worlds.size()!=1 || primary.disaster()!=(tier==Tier.DISASTER)
                    || anomaly==null || primary.excluded==anomaly)
                throw new IllegalArgumentException("Incompatible plan");
        }
    }

    public record Previous(Tier tier, World opening) {
        public Previous(RealmPlan plan) { this(plan.tier(),plan.worlds().getFirst()); }
    }

    /** Full-pool simulation only. Newest completed match first. */
    public static RealmPlan draw(long seed, List<Previous> recent) {
        Random rng = new Random(seed);
        Previous last = recent.isEmpty() ? null : recent.getFirst();
        boolean finale = (last==null || last.tier()!=Tier.FINAL) && rng.nextInt(last==null?100:99)==0;
        int bucket = rng.nextInt(99);
        Tier tier = finale ? Tier.FINAL : bucket<70 ? Tier.NORMAL : bucket<94 ? Tier.STRONG : Tier.DISASTER;
        var pool = EnumSet.allOf(World.class);
        if (last!=null) pool.remove(last.opening());
        List<World> worlds;
        World alternative;
        Anomaly anomaly = null;
        if (finale) {
            var eligible = FUSIONS.stream().filter(f -> pool.contains(f.getFirst())).toList();
            worlds = eligible.get(rng.nextInt(eligible.size()));
            alternative = worlds.get(1);
        } else {
            var weighted = new ArrayList<World>();
            for (World w : pool) {
                if (w.disaster()!=(tier==Tier.DISASTER)) continue;
                weighted.add(w);
                if (recent.stream().limit(3).noneMatch(p -> p.opening()==w)) weighted.add(w);
            }
            World selected = weighted.get(rng.nextInt(weighted.size()));
            worlds = List.of(selected);
            var others = EnumSet.complementOf(EnumSet.of(selected));
            alternative = others.stream().skip(rng.nextInt(others.size())).findFirst().orElseThrow();
            var anomalies = EnumSet.allOf(Anomaly.class);
            if (selected.excluded!=null) anomalies.remove(selected.excluded);
            anomaly = anomalies.stream().skip(rng.nextInt(anomalies.size())).findFirst().orElseThrow();
        }
        var first = worlds.getFirst();
        var pair = rng.nextBoolean() ? List.of(first,alternative) : List.of(alternative,first);
        return new RealmPlan(seed,tier,worlds,pair,anomaly,rng.nextBoolean());
    }
}
