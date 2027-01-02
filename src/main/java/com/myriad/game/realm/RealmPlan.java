package com.myriad.game.realm;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Optional;
import java.util.Set;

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

    /** Q310 custom trials only. Consecutive seeds exercise the eight approved orders. */
    public static RealmPlan trialFusion(long seed) {
        var order = FUSIONS.get(Math.floorMod(seed, FUSIONS.size()));
        var cards = order.subList(0, 2);
        return new RealmPlan(seed, Tier.FINAL, order, (seed & 8) == 0 ? cards : cards.reversed(),
                null, (seed & 16) == 0);
    }

    public RealmPlan {
        Objects.requireNonNull(tier);
        worlds = List.copyOf(worlds);
        candidates = List.copyOf(candidates);
        if (candidates.isEmpty() || candidates.size()>2 || Set.copyOf(candidates).size()!=candidates.size() ||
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
        public Previous {
            Objects.requireNonNull(tier);
            Objects.requireNonNull(opening);
            if ((tier==Tier.DISASTER)!=opening.disaster()) throw new IllegalArgumentException("Invalid history");
        }
        public Previous(RealmPlan plan) { this(plan.tier(),plan.worlds().getFirst()); }
    }

    /** Intersection of server switches and certified map content. Iteration always uses enum order. */
    public record Pool(Set<World> worlds, Set<Tier> tiers, Set<Anomaly> anomalies) {
        public static final Pool FULL = new Pool(EnumSet.allOf(World.class), EnumSet.allOf(Tier.class),
                EnumSet.allOf(Anomaly.class));
        public Pool {
            worlds = Set.copyOf(worlds);
            tiers = Set.copyOf(tiers);
            anomalies = Set.copyOf(anomalies);
        }

        public Pool intersect(Pool map) {
            return new Pool(common(World.class, worlds, map.worlds), common(Tier.class, tiers, map.tiers),
                    common(Anomaly.class, anomalies, map.anomalies));
        }

        private static <E extends Enum<E>> EnumSet<E> common(Class<E> type, Set<E> a, Set<E> b) {
            var result = EnumSet.allOf(type);
            result.retainAll(a);
            result.retainAll(b);
            return result;
        }

        private EnumSet<Anomaly> compatible(World world) {
            var allowed = EnumSet.allOf(Anomaly.class);
            allowed.retainAll(anomalies);
            allowed.remove(world.excluded);
            return allowed;
        }

        private boolean playable(World world) {
            boolean tier = world.disaster() ? tiers.contains(Tier.DISASTER)
                    : tiers.contains(Tier.NORMAL) || tiers.contains(Tier.STRONG);
            return worlds.contains(world) && tier && !compatible(world).isEmpty();
        }
    }

    /** Diagnostic denominators belong to the server only. Single-world tests have no decoy. */
    public record Draw(RealmPlan plan, int ordinaryWeight, int finaleDenominator) {}

    public static RealmPlan draw(long seed, List<Previous> recent) {
        return draw(seed, recent, Pool.FULL).orElseThrow().plan;
    }

    public static Optional<Draw> draw(long seed, List<Previous> recent, Pool pool) {
        var rng = new Random(seed);
        Previous last = recent.isEmpty() ? null : recent.getFirst();
        var playable = EnumSet.allOf(World.class);
        playable.removeIf(w -> !pool.playable(w));
        var regular = new ArrayList<World>();
        var disasters = new ArrayList<World>();
        for (World w : playable) {
            if (last != null && last.opening == w) continue;
            var weighted = w.disaster() ? disasters : regular;
            weighted.add(w);
            if (recent.stream().limit(3).noneMatch(p -> p.opening == w)) weighted.add(w);
        }
        int normal = !regular.isEmpty() && pool.tiers.contains(Tier.NORMAL) ? 70 : 0;
        int strong = !regular.isEmpty() && pool.tiers.contains(Tier.STRONG) ? 24 : 0;
        int total = normal + strong + (disasters.isEmpty() ? 0 : 5);
        // Both public cards must be plausible outside a finale, including the mixed-tier pair.
        var fusions = FUSIONS.stream().filter(f -> pool.tiers.contains(Tier.FINAL)
                && (last == null || last.tier != Tier.FINAL && last.opening != f.getFirst())
                && pool.worlds.containsAll(f) && playable.containsAll(f.subList(0, 2))).toList();
        if (total == 0) return Optional.empty();
        int denominator = fusions.isEmpty() ? 0 : last == null ? 100 : 99;
        boolean finale = denominator != 0 && rng.nextInt(denominator) == 0;
        int bucket = rng.nextInt(total);
        Tier tier = finale ? Tier.FINAL : bucket < normal ? Tier.NORMAL
                : bucket < normal + strong ? Tier.STRONG : Tier.DISASTER;
        List<World> worlds;
        World alternative;
        Anomaly anomaly = null;
        if (finale) {
            worlds = fusions.get(rng.nextInt(fusions.size()));
            alternative = worlds.get(1);
        } else {
            var weighted = tier == Tier.DISASTER ? disasters : regular;
            World selected = weighted.get(rng.nextInt(weighted.size()));
            worlds = List.of(selected);
            playable.remove(selected);
            alternative = playable.isEmpty() ? null : pick(rng, playable);
            anomaly = pick(rng, pool.compatible(selected));
        }
        World first = worlds.getFirst();
        var pair = alternative == null ? List.of(first)
                : rng.nextBoolean() ? List.of(first, alternative) : List.of(alternative, first);
        var plan = new RealmPlan(seed, tier, worlds, pair, anomaly, rng.nextBoolean());
        return Optional.of(new Draw(plan, total, denominator));
    }

    private static <T> T pick(Random rng, Set<T> choices) {
        return choices.stream().skip(rng.nextInt(choices.size())).findFirst().orElseThrow();
    }
}
