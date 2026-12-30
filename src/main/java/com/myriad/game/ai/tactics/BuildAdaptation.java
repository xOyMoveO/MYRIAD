package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiDifficulty;

/** Per-seat decision history. The only combat inputs are own losses and released observations. */
public final class BuildAdaptation {
    public enum Focus { STANDARD, GUARD, RESOURCE, PRESSURE, PROTECT }
    private Focus current = Focus.STANDARD, candidate = current;
    private int streak;
    private long next, holdUntil;
    private double physical, magic;
    private int hits;
    private long lastHit = -1000;
    private int armor;

    public void damage(boolean spell, float amount, long tick) {
        if (amount <= 0) return;
        if (tick - lastHit >= 10) hits++;
        lastHit = tick;
        if (spell) magic += amount;
        else physical += amount;
    }

    public Focus current() { return current; }
    public int armor() { return armor; }
    public boolean due(long now) { return now >= next; }

    public void evaluate(AiDifficulty tier, long now, int gap, float hp, float mana,
                         boolean endangeredAlly, boolean protector, boolean contest) {
        if (now < next) return;
        int cadence = switch (tier) { case HARD -> 40; case NORMAL -> 70; case EASY -> 100; };
        next = now + cadence;
        boolean recent = now - lastHit <= cadence * 2L;
        if (!recent) { hits = 0; physical = magic = 0; }
        if (tier != AiDifficulty.EASY && hits >= 3 && physical + magic >= 150) {
            if (magic > physical * 1.55) armor = 2;
            if (physical > magic * 1.55) armor = 1;
        }
        // Decay at the same rate in game time, regardless of difficulty.
        double decay = Math.pow(.5, cadence / 140.0);
        physical *= decay;
        magic *= decay;
        Focus choice = Focus.STANDARD;
        if (gap >= 2 || hp < .45f && hits >= 3) choice = Focus.GUARD;
        else if (tier != AiDifficulty.EASY && protector && endangeredAlly) choice = Focus.PROTECT;
        else if (tier != AiDifficulty.EASY && mana < .24f) choice = Focus.RESOURCE;
        else if (hp > .68f && (gap <= -2 || contest && tier == AiDifficulty.HARD)) choice = Focus.PRESSURE;
        if (choice != candidate) { candidate = choice; streak = 0; }
        streak++;
        int required = tier == AiDifficulty.HARD ? 3 : 4;
        if (choice != current && streak >= required && now >= holdUntil) {
            current = choice;
            holdUntil = now + (tier == AiDifficulty.HARD ? 240 : 400);
            streak = 0;
        }
    }
}
