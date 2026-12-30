package com.myriad.combat;

import java.util.HashSet;
import java.util.Set;

/** A projectile or cast spends its contribution at most once on each device. */
public final class DeviceDurability {
    private final Set<String> sources = new HashSet<>();
    private double damage;

    public boolean seen(String source) { return sources.contains(source); }

    public boolean hit(String source, double weight) {
        if (!(weight > 0 && weight <= 1) || !sources.add(source)) return false;
        damage += weight;
        return true;
    }

    public int hits() { return (int) (damage + 1e-8); }
    public boolean damaged() { return damage > 0; }

    // Restoring durability does not turn a lingering spell into a new cast.
    public void repair() { damage = 0; }
}
