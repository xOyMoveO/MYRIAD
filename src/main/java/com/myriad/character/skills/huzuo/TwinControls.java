package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.network.payload.TwinInputPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Owner-side body, combo and partner indicators. No access to the partner's vision. */
public final class TwinControls {
    private final TwinState s;

    private TwinControls(TwinState state) { s = state; }

    public static TwinControls read(ServerPlayer p) {
        var state = TwinState.ACTIVE.get(p.getUUID());
        return state != null && state.p == p && state.level == p.level() ? new TwinControls(state) : null;
    }

    public boolean wei() { return s.wei; }
    public boolean free() { return s.free(); }
    public boolean solo() { return s.solo(); }
    public Vec3 mask() { return s.solo.mask; }
    public Vec3 partner() { return s.partnerAlive() ? s.actor.position() : null; }
    public double reserve() { return s.reserve / s.p.getMaxHealth(); }
    /** The actor entity displays a normalized health bar. Use the unrounded reserve for adjudication. */
    public double partnerHealth() { return s.partnerAlive() ? s.reserve : 0; }

    public void loseHealth(float amount) {
        if (s.partnerAlive() && amount > 0) {
            TwinState.hurtActor(s.actor, null, amount);
            s.stats();
        }
    }
    public boolean canSwap() {
        return s.partnerAlive() && s.now() >= s.ready && !s.controlled() && !s.actor.controlled()
                && s.transition == null && !s.solo() && s.pressed < 0;
    }
    public boolean following() { return s.partnerAlive() && s.partner.mode == 0; }
    public boolean blocked() { return s.partner.blocked; }
    public boolean walking() { return following() && s.partner.walking; }
    public boolean canFollow() {
        return s.partnerAlive() && s.partner.mode == 1 && !s.solo() && s.now() >= s.toggle;
    }
    public boolean canAttack() {
        return (s.wei ? s.attack.wei : s.attack.zuo).remaining <= 0;
    }
    public boolean third() { return (s.wei ? s.attack.wei : s.attack.zuo).count == 2; }
    public boolean arriving() { return s.arrival > s.now(); }
    public boolean veiled() { return s.veilUntil > s.now(); }
    public boolean canUlt() { return s.now() >= s.ban; }
    public boolean secondQ() { return (s.wei ? s.leap : s.ropeUntil) > s.now(); }
    public Vec3 bridgeEnd() {
        if (s.lineUntil <= s.now()) return null;
        if (s.p.position().distanceTo(s.lineA) <= 2) return s.lineB;
        if (s.p.position().distanceTo(s.lineB) <= 2) return s.lineA;
        return null;
    }
    public Vec3 runner() {
        var paper = s.company.target(false);
        return paper == null ? null : paper.actor().position();
    }

    /** Inherit the current look direction on a short F tap. Shift+F toggles the follow order. */
    public static boolean press(ServerPlayer p, int key) {
        var s = TwinState.ACTIVE.get(p.getUUID());
        if (s == null || s.p != p || key < 0 || key > 5) return false;
        var rhythm = s.wei ? s.attack.wei : s.attack.zuo;
        double recovery = rhythm.remaining;
        int token = AbilityRuntime.castToken(p), mode = s.partner.mode;
        int swaps = s.company.swaps, papers = s.company.papers.size();
        long rope = s.ropeUntil, leap = s.leap;
        var transition = s.transition;
        TwinState.input(p, new TwinInputPayload(s.sequence, s.lastInput + 1, key, true));
        if (key == 4 && !p.isShiftKeyDown() && s.pressed == s.now()) {
            TwinState.input(p, new TwinInputPayload(s.sequence, s.lastInput + 1, TwinRules.TAP, true));
        }
        return switch (key) {
            case 4 -> s.transition != transition || mode != s.partner.mode;
            case 5 -> rhythm.remaining > recovery;
            default -> AbilityRuntime.castToken(p) != token || s.ropeUntil < rope || s.leap < leap
                    || s.company.swaps < swaps || s.company.papers.size() < papers;
        };
    }
}
