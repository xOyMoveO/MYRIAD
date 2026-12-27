package com.myriad.game.lobby;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The server owns both the immutable roster and its deadline. Joining the tail cannot reset either. */
final class MatchOffer {
    final long token;
    final long deadline;
    final List<UUID> roster;
    private final Set<UUID> accepted = new HashSet<>();

    MatchOffer(long token, long now, List<UUID> roster) {
        this.token = token;
        this.deadline = now + 15 * 20;
        this.roster = List.copyOf(roster);
    }

    boolean pending(UUID id, long token, long now) {
        return this.token == token && now < deadline && roster.contains(id) && !accepted.contains(id);
    }
    boolean accept(UUID id, long token, long now) { return pending(id, token, now) && accepted.add(id); }
    boolean accepted(UUID id) { return accepted.contains(id); }
    boolean complete() { return count() == roster.size(); }
    int count() { return accepted.size(); }
}
