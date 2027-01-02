package com.myriad.game.lobby;

import java.util.UUID;

/** Consent for one completed PvP series, never a queue or a reservation for the next public room. */
final class DuelRematch {
    final UUID result, left, right;
    private UUID waiting;
    private long expires, room, inviteToken, seatInvite;
    private boolean finished;

    DuelRematch(UUID result, UUID left, UUID right) {
        this.result = result;
        this.left = left;
        this.right = right;
    }
    void finish(UUID id) { if (result.equals(id)) finished = true; }
    UUID opponent(UUID actor) { return left.equals(actor) ? right : right.equals(actor) ? left : null; }
    boolean allows(UUID actor, String id) { return finished && result.toString().equals(id) && opponent(actor) != null; }
    boolean bound() { return room != 0; }
    boolean owns(long id) { return id != 0 && room == id; }
    void bind(long id) { room = id; waiting = null; }
    boolean waiting(UUID actor, long now) { return actor.equals(waiting) && now < expires; }
    boolean waitForHost(UUID actor, long now, int lifetime, long token) {
        if (waiting(actor, now)) return false; // duplicated clicks cannot keep consent alive
        inviteToken = token;
        waiting = actor;
        expires = now + lifetime;
        return true;
    }
    long inviteFor(UUID recipient, long now) {
        return waiting != null && recipient.equals(opponent(waiting)) && now < expires ? inviteToken : 0;
    }
    int seconds(long now) { return (int)Math.max(0,(expires-now+19)/20); }
    void seatInvite(long token) { seatInvite=token; }
    boolean seatInvite(long roomId, UUID guest, long token) {
        return owns(roomId) && opponent(guest)!=null && token!=0 && token==seatInvite;
    }
    void withdraw(UUID actor) { if (actor.equals(waiting)) waiting = null; }
    void roomTaken() { waiting = null; }
}
