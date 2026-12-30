package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.network.payload.QinuoInputPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Per-tick view of the operator's equipment. Never exposes the drones' autonomous targets. */
public final class QinuoControls {
    private final QinuoState s;

    private QinuoControls(QinuoState state) { s = state; }

    public static QinuoControls read(ServerPlayer p) {
        var state = QinuoState.ACTIVE.get(p.getUUID());
        return state != null && state.p == p && state.level == p.level() ? new QinuoControls(state) : null;
    }

    public int mode() { return s.mode; }
    public boolean busy() { return s.remaining() > 0 || s.switching != 0; }
    public int usable() { return s.usable(); }
    public int energy() { return (int) s.energy; }
    public boolean boosting() { return s.boostUntil > s.now(); }
    public boolean droneReady() { return s.guns[0].available(s) || s.guns[1].available(s); }

    public boolean canDeploy() { return s.charges > 0 && s.guns[s.selected].escort() && s.base == null; }
    public int selected() { return s.selected; }
    public Vec3 placed(int index) { return s.guns[index].placed() ? s.guns[index].pos : null; }
    public boolean linkReady(int index) {
        var gun = s.guns[index];
        return s.now() >= s.linkBlocked && gun.linked(s) && gun.available(s)
                && gun.qReady <= s.now() && OrbitShot.clear(s, s.p.getEyePosition(), gun.pos);
    }
    public Vec3 core() { return s.base == null ? null : s.base.core; }
    public boolean canFortify() { return Fortress.legal(s); }

    public OrbitRules.Gun rifle() { return s.gun(); }
    public int rounds() { return s.mag.rounds(rifle()); }
    public boolean loading() { return s.mag.loading(); }
    public double reloadLead() {
        return loading() && !s.mag.tried() ? s.mag.source().perfect - s.mag.progress() : Double.POSITIVE_INFINITY;
    }

    public boolean canFire() {
        if (busy() || s.regroup > 0 || s.recovery > 0 || AbilityRuntime.channeling(s.p)) return false;
        if (s.piloting()) {
            var gun = s.guns[s.mode - 1];
            return gun.available(s) && gun.wait <= 0 && gun.warning <= 0;
        }
        return s.mode != 0 || !loading() && rounds() > 0;
    }

    public double range() {
        if (s.piloting()) return s.guns[s.mode - 1].range(s);
        return s.mode == 4 ? 20 : s.mode == 3 ? 12 : rifle().range;
    }

    public Vec3 eye() { return s.piloting() ? s.guns[s.mode - 1].pos : s.mode == 4 ? core() : s.p.getEyePosition(); }
    public long duration() { return (s.base != null ? s.base.end : s.expires) - s.now(); }
    public boolean armorDash() { return s.suit != null && s.suit.charges > 0; }
    public boolean derivedReady(int key) { return derivedCooldown(s, key) <= s.now(); }

    private static long derivedCooldown(QinuoState state, int key) {
        if (state.piloting()) {
            var gun = state.guns[state.mode - 1];
            return key == 0 ? gun.qReady : gun.wReady;
        }
        if (state.suit != null) return key == 0 ? state.suit.q : state.suit.w;
        if (state.mode == 4 && state.base != null) return key == 0 ? state.base.q : state.base.w;
        return Long.MAX_VALUE;
    }

    private static QinuoInputPayload input(ServerPlayer p, long sequence, int key) {
        return new QinuoInputPayload(sequence, key, net.minecraft.util.Mth.wrapDegrees(p.getYRot()), p.getXRot());
    }

    /** W is a short press + release. Use the same generation and server checks as the client. */
    public static boolean press(ServerPlayer p, int key) {
        var s = QinuoState.ACTIVE.get(p.getUUID());
        if (s == null || s.p != p || key < 0 || key > 5) return false;
        if (key == 5) {
            var drone = s.piloting() ? s.guns[s.mode - 1] : null;
            double wait = drone == null ? 0 : drone.wait;
            long shot = s.lastShot;
            QinuoState.input(p, input(p, s.sequence, key));
            return drone != null ? drone.wait > wait : s.lastShot != shot;
        }
        int token = AbilityRuntime.castToken(p);
        long sequence = s.sequence, cooldown = derivedCooldown(s, key);
        int switching = s.switching, charges = s.suit == null ? 0 : s.suit.charges;
        boolean loading = s.mag.loading(), tried = s.mag.tried();
        double energy = s.energy, remaining = s.remaining();
        QinuoState.input(p, input(p, sequence, key));
        if (key == 1 && s.hold == s.now()) QinuoState.input(p, input(p, sequence, 6));
        return AbilityRuntime.castToken(p) != token || s.sequence != sequence || s.switching != switching
                || s.remaining() > remaining || s.energy < energy || derivedCooldown(s, key) > cooldown
                || s.suit != null && s.suit.charges < charges
                || s.mag.loading() != loading || s.mag.tried() != tried;
    }
}
