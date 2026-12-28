package com.myriad.character.skills.qinuo;

import net.minecraft.world.phys.Vec3;

/** Pure rules shared by server, view, snapshot and regression tests. Durations in ticks. */
public final class OrbitRules {
    private OrbitRules() {}

    public enum Gun {
        RAPID(36,6,16,.15,32,22,5),
        PIERCE(12,2,20,.46,36,26,5),
        SUPPRESS(48,8,15,.11,40,28,6),
        RAIL(6,1,24,1,44,30,5);

        public final int capacity, shots, range, reload, perfect, window;
        public final double scale;

        Gun(int capacity, int shots, int range, double scale, int reload, int perfect, int window) {
            this.capacity = capacity;
            this.shots = shots;
            this.range = range;
            this.scale = scale;
            this.reload = reload;
            this.perfect = perfect;
            this.window = window;
        }
        public double weight() { return 1.0 / shots; }
        public int cost() { return 144 / capacity; }
    }

    /** One common denominator, including the unshootable remainder on a smaller magazine. */
    public static final class Magazine {
        private int units = 144;
        private Gun loading;
        private double progress;
        private boolean tried, perfect, bonus;
        public int units() { return units; }
        public int rounds(Gun gun) { return units / gun.cost(); }
        public boolean loading() { return loading != null; }
        public boolean perfect() { return perfect; }
        public boolean tried() { return tried; }
        public double progress() { return progress; }
        public Gun source() { return loading; }

        public boolean begin(Gun gun) {
            if (loading() || units == 144) return false;
            loading = gun;
            progress = 0;
            tried = perfect = false;
            return true;
        }
        public boolean attempt() {
            if (!loading() || tried) return false;
            tried = true;
            perfect = progress > loading.perfect - loading.window && progress <= loading.perfect;
            return perfect;
        }
        /** Keep the original latch timing through a gun switch. */
        public int advance(double step) {
            if (!loading()) return 0;
            progress += step;
            if (progress < (perfect ? loading.perfect : loading.reload)) return 0;
            int reward = perfect && units <= 72 ? 5 : 0;
            bonus = perfect;
            units = 144;
            loading = null;
            progress = 0;
            return reward;
        }
        public double nextMultiplier(Gun gun) {
            if (loading() || rounds(gun) == 0) return 0;
            return bonus ? 1.2 : 1;
        }
        public double fire(Gun gun) {
            double result = nextMultiplier(gun);
            if (result == 0) return 0;
            units -= gun.cost();
            bonus = false;
            if (rounds(gun) == 0) begin(gun);
            return result;
        }
        public void credit(Gun gun) { units = Math.min(144, units + gun.cost()); }
    }

    public static int tier(double energy) { return energy >= 80 ? 2 : energy >= 40 ? 1 : 0; }
    public static int armorTicks(int tier) { return 160 + 40 * tier; }
    public static final float EXECUTE_RATIO = .10F;
    public static double shield(int rank) { return 1.25 + .50 * (rank - 1); }
    public static double k(int rank) { return 1 + .1 * (rank - 1); }
    public static int coreHealth(int rank) { return 4 + 2 * rank; }
    public static int wallHealth(int rank) { return 3 + rank; }
    public static int fortTicks(int rank) { return 160 + 40 * rank; }
    public static double fortBonus(int rank) { return .10 + .05 * rank; }
    public static double resonanceSpeed(int rank) { return .01 * (1 + rank); }
    public static double matrixRate(int rank) { return .02 + .03 * rank; }
    public static int matrixRange(int rank) { return (rank + 1) / 2; }
    public static double side(Vec3 a, Vec3 b, Vec3 p) {
        return (b.x-a.x)*(p.z-a.z) - (b.z-a.z)*(p.x-a.x);
    }
    public static boolean triangle(Vec3 a, Vec3 b, Vec3 p) {
        double longest = Math.max(a.distanceTo(b), Math.max(a.distanceTo(p), b.distanceTo(p)));
        return longest > 0 && longest <= 20 && Math.abs(side(a,b,p)) >= 3 * longest;
    }
}
