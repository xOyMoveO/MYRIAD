package com.myriad.game.arena;

import com.myriad.game.GameRules;
import com.myriad.game.lane.LaneSystem;
import com.google.gson.JsonObject;

/** A versioned map choice, frozen at the start of combat and carried by the match checkpoint. */
public enum MatchTempo {
    STANDARD(70, 30, 60, 360),
    CHERRY_V1(35, 20, 40, 240),
    CHERRY_V2(35, 20, 40, 240),
    CHERRY_V3(35, 20, 40, 240, Supply.STANDARD.withExperience(360, 320)),
    CLOUDFORGE_V1(35, 20, 40, 260, Supply.STANDARD.withExperience(360, 320)),
    CHERRY_V4(25, 30, 20, 35, 180, Supply.STANDARD.withExperience(260, 105)),
    RIFT_V1(70, 30, 60, 360, new Supply(
            65, 200,      // Lane gold and experience percentages.
            90, 150, 1800,// Camp gold, camp experience and Gold Pig team gold cap after global scaling.
            75, 80,       // Tower gold and wage percentages.
            1, 1));       // Attribute vein base gold and experience per pulse.

    private final int wave, waveInterval, small, medium, boss;
    private final Supply supply;

    /** Frozen map income settings. Changing a published profile requires a new MatchTempo ID. */
    public record Supply(int laneGoldPercent, int laneXpPercent, int campGoldPercent, int campXpPercent,
            int goldPigTeamGoldCap, int towerGoldPercent, int wagePercent, int attributeVeinGold, int attributeVeinXp) {
        static final Supply STANDARD = new Supply(100, 100, 100, 100, Integer.MAX_VALUE, 100, 100, 10, 5);

        Supply withExperience(int lanePercent, int campPercent) {
            return new Supply(laneGoldPercent, lanePercent, campGoldPercent, campPercent, goldPigTeamGoldCap,
                    towerGoldPercent, wagePercent, attributeVeinGold, attributeVeinXp);
        }

        public int lanePercent(boolean experience) { return experience ? laneXpPercent : laneGoldPercent; }
        public int laneXp(int base) { return scaled(base, laneXpPercent); }
        public int campGold(int base) { return scaled(base, campGoldPercent); }
        public int campXp(int base) { return scaled(base, campXpPercent); }
        public int towerGold(int base) { return scaled(base, towerGoldPercent); }
        public int wage(int base) { return scaled(base, wagePercent); }

        private static int scaled(int base, int percent) {
            return (int) Math.min(Integer.MAX_VALUE, (base * (long) percent + 50) / 100);
        }
    }

    MatchTempo(int wave, int small, int medium, int boss) {
        this(wave, 40, small, medium, boss, Supply.STANDARD);
    }

    MatchTempo(int wave, int small, int medium, int boss, Supply supply) {
        this(wave, 40, small, medium, boss, supply);
    }

    MatchTempo(int wave, int waveInterval, int small, int medium, int boss, Supply supply) {
        this.wave = wave;
        this.waveInterval = waveInterval;
        this.small = small;
        this.medium = medium;
        this.boss = boss;
        this.supply = supply;
    }

    public static MatchTempo decode(JsonObject config) {
        if (!config.has("profile")) return CHERRY_V4;
        return switch (config.get("profile").getAsString()) {
            case "standard" -> STANDARD;
            case "cherry_v1" -> CHERRY_V1;
            case "cherry_v2" -> CHERRY_V2;
            case "cherry_v3" -> CHERRY_V3;
            case "cloudforge_v1" -> CLOUDFORGE_V1;
            case "cherry_v4" -> CHERRY_V4;
            default -> throw new IllegalArgumentException("Unknown match tempo profile");
        };
    }

    public boolean isCherry() { return this == CHERRY_V1 || usesCherryV2CombatStats(); }

    public boolean usesCherryV2CombatStats() { return this == CHERRY_V2 || this == CHERRY_V3 || this == CLOUDFORGE_V1 || this == CHERRY_V4; }

    public MatchTempo laneRewardBaseline() { return this == RIFT_V1 || this == CHERRY_V3 || this == CLOUDFORGE_V1 || this == CHERRY_V4 ? CHERRY_V2 : this; }

    public Supply supply() { return supply; }

    public long firstWaveTicks() { return wave * 20L; }

    public long waveIntervalTicks() { return waveInterval * 20L; }

    public long minionPressureStartTicks() { return this == CHERRY_V4 ? 10L * 60 * 20 : LaneSystem.MINION_PRESSURE_START_TICKS; }

    public long minionRewardCapTicks() { return this == CHERRY_V4 ? 15L * 60 * 20 : LaneSystem.LATE_MINION_GROWTH_TICKS; }

    public int nearbyLaneXpSharePercent() { return this == CHERRY_V4 ? 75 : 80; }

    public boolean sharesNearbyTeammateGold() { return true; }

    public boolean usesTimeFloorRespawn() { return this == CHERRY_V4; }

    public long veinOpensAfterTicks() { return 60L * 20L; }

    public int veinPulseIntervalTicks() { return GameRules.VEIN_INCOME_PULSE_TICKS; }

    public double attributeVeinBonus() { return .05; }

    public long firstSpawnTicks(MonsterType type) {
        if (this == CLOUDFORGE_V1 && type.guardian()) return 2000;
        if (this == CLOUDFORGE_V1 && type == MonsterType.CLOUDFORGE_YOUNG_CRAB) return 3300;
        int seconds = type.isSmallMonster() ? small : type.isMediumMonster() ? medium : boss;
        return seconds * 20L;
    }

    public int respawnSeconds(MonsterType type) {
        int original = type.getRespawnSeconds();
        if (this == CLOUDFORGE_V1) {
            if (type == MonsterType.CHERRY_RIFT_CRAB) return 150;
            if (type.guardian()) return 110;
        }
        if (original == 0) return 0;
        if (this == CHERRY_V4) {
            if (type.isSmallMonster()) return 60;
            if (type.isMediumMonster()) return 85;
            return type == MonsterType.CHERRY_RIFT_CRAB ? 180 : original;
        }
        if (!isCherry()) return original;
        if (type.isSmallMonster()) return 75;
        if (type.isMediumMonster()) return 100;
        return type == MonsterType.CHERRY_RIFT_CRAB ? 240 : original;
    }
}
