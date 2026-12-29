package com.myriad.game.lobby;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The server owns both the immutable roster and its deadline. Joining the tail cannot reset either. */
final class MatchOffer {
    final long token;
    final long deadline;
    long confirmedAt = -1;
    final List<UUID> roster;
    // The order is private and independent of the FIFO prefix, party order and eventual factions.
    private final List<UUID> anonymous;
    private final Set<UUID> accepted = new HashSet<>();

    MatchOffer(long token, long now, List<UUID> roster) {
        this.token = token;
        this.deadline = now + 15 * 20;
        this.roster = List.copyOf(roster);
        anonymous = new java.util.ArrayList<>(roster);
        java.util.Collections.shuffle(anonymous);
    }

    boolean pending(UUID id, long token, long now) {
        return this.token == token && now < deadline && roster.contains(id) && !accepted.contains(id);
    }
    boolean accept(UUID id, long token, long now) {
        if (!pending(id, token, now) || !accepted.add(id)) return false;
        if (complete()) confirmedAt = now;
        return true;
    }
    boolean accepted(UUID id) { return accepted.contains(id); }
    boolean complete() { return count() == roster.size(); }
    int acceptedMask() {
        int mask = 0;
        for (int i = 0; i < anonymous.size(); i++)
            if (accepted.contains(anonymous.get(i))) mask |= 1 << i;
        return mask;
    }
    int count() { return accepted.size(); }
}
