package com.myriad.game.ai.engine;

import static com.myriad.character.ability.AbilityVfxGeometry.BEAM;
import static com.myriad.character.ability.AbilityVfxGeometry.CANCEL;
import static com.myriad.character.ability.AbilityVfxGeometry.SEAL;
import static com.myriad.character.ability.AbilityVfxGeometry.WALL;

import com.myriad.character.ability.AbilityVisualLifetime;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.qingluo.HerbVfxGeometry;
import com.myriad.character.skills.qingluo.LifeThreadSkill;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.character.skills.rivet.HoldProtocol;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.sulan.WindBarrierSkill;
import com.myriad.character.skills.sulan.WindDomainSkill;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.character.skills.xuanchen.InkProtectionArraySkill;
import com.myriad.character.skills.yunsheng.ConvergingChorusSkill;
import com.myriad.combat.SkillTargets;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Public world effects actually sent to this seat. Never consult another player's
 * skill memory, portal table, covenant, inventory or cooldowns. */
public final class AiAllyEffects {
    public enum Kind {
        GATE, BUD, RIPE_BUD, GROVE, PILL, THREAD, BEACON, CHORUS, ECHO, WIND, INK, GUARD, FORT,
        WIND_WALL, BARRICADE, ICE
    }

    /** Other end of a gate or the face normal of a wall, otherwise null.
     * until is a planning horizon inferred from the public effect, not a guarantee. */
    public record View(Kind kind, UUID source, int instance, Vec3 center, Vec3 other, double radius,
                       long start, long until, boolean linked, boolean protectedBud, int growthTicks) {}

    private record Cue(AbilityVfxPayload visual, Kind kind, UUID source, long first) {}
    private static final int LIMIT = 24;
    private static final int INK = 3, WIND = 4, ICE = 6, HERB = 7, CHIME = 9, RIVET = 13;
    private final List<Cue> cues = new ArrayList<>();
    private int linkSource = -1;
    private long claspUntil;

    public void clear() {
        cues.clear();
        linkSource = -1;
        claspUntil = 0;
    }

    public void accept(AiHeroPlayer viewer, AbilityVfxPayload p) {
        if (p.personal() || p.kind() != SEAL && p.kind() != WALL && p.kind() != CANCEL
                && !(p.kind() == BEAM && p.theme() == HERB)) return;
        if (!p.valid()) return;
        if (p.kind() == CANCEL) {
            if (!cues.isEmpty()) cues.removeIf(c -> AiSkillWarnings.canceled(c.visual, p));
            if (p.owner() == linkSource && p.angle() == 0) linkSource = -1;
            return;
        }
        // Only the clasp on this recipient confirms the extra beacon benefit.
        if (p.theme() == CHIME && p.variant() == 2 && p.kind() == SEAL && p.anchor() == viewer.getId()
                && p.owner() != viewer.getId() && (p.angle() == 11 || p.angle() == 12)) {
            linkSource = p.angle() == 11 ? p.owner() : -1;
            claspUntil = p.started() + p.life();
            return;
        }
        Kind kind = classify(p);
        if (kind == null || !viewer.isAlive() || viewer.isSpectator()
                || !(viewer.level().getEntity(p.owner()) instanceof ServerPlayer owner)
                || !SkillTargets.ally(viewer, owner)) return;
        // The caster already has its own portal combat policy. A caster may
        // receive a pulse of its own stationary field, like any teammate.
        if (viewer == owner && (kind == Kind.GATE || kind == Kind.WIND)) return;
        if (kind == Kind.THREAD && (viewer == owner || p.to().distanceToSqr(viewer.position().add(0, .85, 0)) > .04))
            return;
        for (int i = 0; i < cues.size(); i++) {
            Cue c = cues.get(i);
            var old = c.visual;
            if (old.owner() != p.owner() || old.theme() != p.theme() || old.variant() != p.variant()
                    || old.instance() != p.instance() || !sameLayer(c.kind, kind, old, p)) continue;
            if (old.started() > p.started()) return;
            long first = p.started() <= old.started() + old.life() ? c.first : p.started();
            cues.set(i, new Cue(p, kind, owner.getUUID(), first));
            return;
        }
        if (cues.size() >= LIMIT) cues.removeFirst();
        cues.add(new Cue(p, kind, owner.getUUID(), p.started()));
    }

    private static boolean sameLayer(Kind a, Kind b, AbilityVfxPayload old, AbilityVfxPayload p) {
        if (a == Kind.INK && b == Kind.INK) return (old.angle() >= 359) == (p.angle() >= 359);
        return a == b || a == Kind.BUD && b == Kind.RIPE_BUD;
    }

    private static Kind classify(AbilityVfxPayload p) {
        int v = p.variant(), stage = Math.round(p.angle());
        if (p.kind() == BEAM) return v == 5 && stage == HerbVfxGeometry.ANGLE_THREAD_TETHER
                && p.instance() > 0 ? Kind.THREAD : null;
        if (p.kind() == WALL) {
            if (p.theme() == WIND && v == 4) return Kind.WIND_WALL;
            if (p.theme() == RIVET && v == 3 && p.radius() == RivetBarricades.HALF_WIDTH) return Kind.BARRICADE;
            if (p.theme() == ICE && p.instance() > 0 && (v == 3 || v == 7)) return Kind.ICE;
            return null;
        }
        // Exclude targeting previews, instant shields, cast flourishes and hostile-only fields.
        if (p.theme() == INK) {
            if (v == 3 && p.instance() > 0 && stage == 0) return Kind.GATE;
            if (v == 5 && stage >= 357 && stage <= 360) return Kind.INK;
            if (v == 6 && stage == 360 && p.life() > 5) return Kind.GUARD;
        }
        if (p.theme() == HERB) {
            if (p.instance() > 0 && HerbVfxGeometry.isBudSeal(p)) {
                int growth = (stage - HerbVfxGeometry.BUD_ANGLE_BASE) % HerbVfxGeometry.BUD_PROTECTED_FLAG;
                return growth == 100 ? Kind.RIPE_BUD : Kind.BUD;
            }
            if (stage == 360 && v == 4 && p.instance() > 0) return Kind.PILL;
            if (stage == 360 && v == 6 && p.radius() >= 2) return Kind.GROVE;
        }
        if (p.theme() == CHIME && p.radius() >= 2) {
            if (v == 4 && stage == 360 && p.life() > 5) return Kind.BEACON;
            if (v == 6 && stage == 360) return Kind.CHORUS;
            if (v == 6 && stage == 31) return Kind.ECHO;
        }
        if (p.theme() == WIND && v == 7 && p.anchor() == p.owner() && p.radius() == WindDomainSkill.RADIUS)
            return Kind.WIND;
        if (p.theme() == RIVET && v == 6 && p.radius() == HoldProtocol.ZONE_RADIUS) return Kind.FORT;
        return null;
    }

    public List<View> observe(AiHeroPlayer viewer, long now) {
        if (cues.isEmpty()) return List.of();
        List<View> result = null;
        for (int i = cues.size() - 1; i >= 0; i--) {
            Cue c = cues.get(i);
            var p = c.visual;
            if (now < p.started() || AbilityVisualLifetime.expired(p, now)) {
                cues.remove(i);
                continue;
            }
            if (!visible(viewer, p.from())) continue;
            Vec3 center = p.from(), other = null;
            double radius = p.radius();
            long start = p.started(), until = start + p.life();
            switch (c.kind) {
                case GATE -> {
                    other = partner(viewer, c);
                    if (other == null) continue;
                    center = center.add(0, -.055, 0);
                    radius = InkPortals.PORTAL_TRAVEL_RADIUS;
                    until = c.first + InkPortals.PORTAL_DURATION_TICKS;
                }
                case BUD, RIPE_BUD -> {
                    radius = SpiritBuds.ALLY_PICKUP_RADIUS;
                    start = c.first + SpiritBuds.MIN_ALLY_PICKUP_AGE;
                    until = c.first + SpiritBuds.LIFETIME_TICKS;
                }
                case THREAD -> {
                    center = center.add(0, -.85, 0);
                    radius = LifeThreadSkill.BREAK_RANGE;
                    start = c.first;
                    until = start + LifeThreadSkill.DURATION_TICKS;
                }
                case WIND -> until = c.first + WindDomainSkill.FIELD_TICKS;
                case FORT -> until = start + HoldProtocol.ZONE_TICKS - Math.round(p.angle());
                case ECHO -> until = c.first + ConvergingChorusSkill.FIELD_TICKS;
                case INK -> {
                    if (p.angle() == 357 || p.angle() == 359) {
                        start = until; // Visible windup precedes the one-time shield.
                        until += InkProtectionArraySkill.FIELD_TICKS;
                    }
                }
                case ICE, WIND_WALL, BARRICADE -> {
                    other = p.to().subtract(p.from()).multiply(1, 0, 1).normalize();
                    until = c.first + switch (c.kind) {
                        case WIND_WALL -> WindBarrierSkill.wallTicks(1);
                        case BARRICADE -> RivetBarricades.LIFETIME_TICKS;
                        default -> p.variant() == 7 ? IceBarriers.BASTION_LIFETIME_TICKS : IceBarriers.WALL_LIFETIME_TICKS;
                    };
                }
                default -> { }
            }
            if (result == null) result = new ArrayList<>();
            int budCode = Math.round(p.angle()) - HerbVfxGeometry.BUD_ANGLE_BASE;
            result.add(new View(c.kind, c.source, p.instance(), center, other, radius, start, until,
                    c.kind == Kind.BEACON && p.owner() == linkSource && now < claspUntil,
                    c.kind == Kind.BUD && budCode >= HerbVfxGeometry.BUD_PROTECTED_FLAG,
                    c.kind == Kind.BUD ? SpiritBuds.NATURAL_GROW_TICKS
                            * (100 - budCode % HerbVfxGeometry.BUD_PROTECTED_FLAG) / 100 : 0));
        }
        return result == null ? List.of() : List.copyOf(result);
    }

    // Each anchor only carries a heading. Pair two actual visible seals of the
    // same refresh. One visible end must never reveal an unseen exit.
    private Vec3 partner(AiHeroPlayer viewer, Cue c) {
        for (var other : cues) {
            if (other == c || other.kind != Kind.GATE || other.visual.started() != c.visual.started()
                    || !other.source.equals(c.source)) continue;
            if (visible(viewer, other.visual.from())) return other.visual.from().add(0, -.055, 0);
        }
        return null;
    }

    private static boolean visible(AiHeroPlayer viewer, Vec3 point) {
        return point.distanceToSqr(viewer.position()) <= 24 * 24 && VisionSystem.canSeePosition(viewer, point)
                && AiPerceptionBuilder.clearRay(viewer.level(), viewer, point.add(0, .5, 0));
    }
}
