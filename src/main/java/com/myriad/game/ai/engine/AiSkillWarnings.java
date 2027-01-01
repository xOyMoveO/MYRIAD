package com.myriad.game.ai.engine;

import static com.myriad.character.ability.AbilityVfxGeometry.*;

import com.myriad.character.ability.AbilityVisualLifetime;
import com.myriad.character.skills.fenjue.FlameArmorSkill;
import com.myriad.character.skills.fenjue.LavaCageSkill;
import com.myriad.character.skills.fenjue.vfx.FlameRouteVfx;
import com.myriad.character.skills.qingluo.HerbVfxGeometry;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.character.skills.rivet.ImpactHammer;
import com.myriad.character.skills.shuo.ShuoSilentLineVfx;
import com.myriad.character.skills.shuo.ShuoSkillVfx;
import com.myriad.character.skills.tianxing.ThunderGuardSkill;
import com.myriad.character.skills.yike.YikeVfx;
import com.myriad.game.GameManager;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

/**
 * World effects delivered to one seat by the ordinary visibility-filtered packet path.
 * Retain only hostile warnings, never a private targeting preview or a live skill object.
 */
public final class AiSkillWarnings {
    // Existing AbilityVisuals theme IDs. The variant is the hero's 0..7 candidate index.
    private static final int TIANXING = 1, FENJUE = 2, XUANCHEN = 3, SULAN = 4, LINGYUAN = 5,
            HANZE = 6, QINGLUO = 7, CHIXIAO = 8, YUNSHENG = 9, SHUO = 10, KEHENG = 11,
            YIKE = 12, RIVET = 13, LUOXIA = 14, CENDU = 15, JIE = 16, QINUO = 17,
            YINZHE = AbilityVfxPayload.YINZHE_THEME, HUZUO = AbilityVfxPayload.HUZUO_THEME;
    private static final int LIMIT = 32;
    private record Cue(AbilityVfxPayload packet, AiDangerZone zone, int layer, UUID follows) {}
    private final List<Cue> cues = new ArrayList<>();

    public void clear() { cues.clear(); }

    public void accept(ServerPlayer viewer, AbilityVfxPayload p) {
        if (p.personal() || p.owner() == viewer.getId() || p.kind() == FLIGHT || !p.valid()) return;
        if (p.kind() == CANCEL) {
            if (!cues.isEmpty()) cues.removeIf(c -> canceled(c.packet, p));
            return;
        }
        if (p.radius() <= 0 || !viewer.isAlive() || viewer.isSpectator()) return;
        var zone = decode(p);
        if (zone == null || !(viewer.level().getEntity(p.owner()) instanceof ServerPlayer owner)) return;
        var gm = GameManager.get();
        if (gm == null) return;
        var team = gm.factionOf(viewer);
        var source = gm.factionOf(owner);
        if (team == null || source == null || team == source) return;

        // Repeated animation frames replace the last pose. Keep simultaneous mirror fields separate.
        int layer = layer(p);
        UUID follows = p.anchor() == p.owner() && (p.kind() == SHIELD || p.kind() == SEAL) ? owner.getUUID() : null;
        for (int i = 0; i < cues.size(); i++) {
            var cue = cues.get(i);
            var old = cue.packet;
            if (p.owner() != old.owner() || p.theme() != old.theme() || p.variant() != old.variant()
                    || p.instance() != old.instance() || layer != cue.layer) continue;
            if (p.started() < old.started() || p.started() == old.started() && p.radius() < old.radius()) return;
            cues.set(i, new Cue(p, zone, layer, follows));
            return;
        }
        if (cues.size() >= LIMIT) cues.removeFirst();
        cues.add(new Cue(p, zone, layer, follows));
    }

    /** A personal hit exhausts just this field for the recipient. Already released frames stay immutable. */
    public void spentSilverWake(int owner, long started) {
        cues.removeIf(c -> c.packet.owner() == owner && c.packet.theme() == JIE && c.packet.variant() == 1
                && c.packet.kind() == SEAL && c.packet.started() == started);
    }

    static boolean canceled(AbilityVfxPayload active, AbilityVfxPayload end) {
        return active.owner() == end.owner() && (end.angle() == 0
                || active.theme() == end.theme() && active.variant() == end.variant()
                && (end.angle() == 1 || active.instance() == end.instance()));
    }

    private static int layer(AbilityVfxPayload p) {
        if (p.theme() == XUANCHEN && (p.angle() == 357 || p.angle() == 358)) return -1; // Ink mirror
        if (p.theme() == YUNSHENG && p.angle() == 31) return -1; // Chorus subfield
        return p.kind();
    }

    /** Copy geometry only, into the same reaction buffer as the observed enemies and projectiles. */
    public List<AiDangerZone> observe(ServerPlayer viewer, List<AiObservation.EnemyHeroView> visible, long now) {
        if (cues.isEmpty()) return List.of();
        var pos = viewer.position();
        List<AiDangerZone> seen = null;
        for (int i = cues.size() - 1; i >= 0; i--) {
            var cue = cues.get(i);
            var p = cue.packet;
            if (now < p.started() || AbilityVisualLifetime.expired(p, now)) {
                cues.remove(i);
                continue;
            }
            var zone = cue.zone;
            if (cue.follows != null) {
                // Follow a visible aura exclusively through this seat's existing, filtered pose.
                zone = null;
                for (var enemy : visible) {
                    if (enemy.id().equals(cue.follows) && enemy.lineOfSight()) zone = cue.zone.follow(enemy.pos());
                }
                if (zone == null) continue;
            }
            var at = zone.closest(pos);
            if (at.distanceToSqr(pos) > 24 * 24 || !VisionSystem.canSeePosition(viewer, at)
                    || !AiPerceptionBuilder.clearRay(viewer.level(), viewer, at.add(0, .15, 0))) continue;
            if (seen == null) seen = new ArrayList<>();
            seen.add(zone);
        }
        return seen == null ? List.of() : List.copyOf(seen);
    }

    // Theme and variant are the public visual recipe keys in AbilityVisuals. A SEAL alone can
    // also mean healing, a passive stack, or a spent impact, so require the matching skill/stage.
    private static AiDangerZone decode(AbilityVfxPayload p) {
        int v = p.variant(), k = p.kind(), stage = (int) p.angle();
        double r = p.radius();
        var a = p.from();
        var b = p.to();
        if (k == SEAL) {
            if (p.theme() == JIE && v == 1 && stage == 360) return AiDangerZone.ring(a.add(0, -.06, 0), r);
            if (p.theme() == FENJUE && v == 4 && (stage == 359 || stage == 360 && p.life() > 5))
                return AiDangerZone.circle(a, LavaCageSkill.RIM_MAX_RADIUS);
            // Only a ripe bud detonates on enemy contact. An unripe one may be disarmed.
            if (p.theme() == QINGLUO && p.instance() > 0 && HerbVfxGeometry.isBudSeal(p)
                    && (stage == HerbVfxGeometry.encodeBudAngle(100, false)
                    || stage == HerbVfxGeometry.encodeBudAngle(100, true))) {
                return AiDangerZone.circle(a, SpiritBuds.ENEMY_STOMP_RADIUS);
            }
            boolean dangerous = switch (p.theme()) {
                case TIANXING -> v == 6 && (stage == 359 || stage == 360 && p.life() > 5); // Nine Thunder
                case FENJUE -> (v == 5 || v == 6) && stage >= 357 && (stage < 360 || p.life() > 5);
                case XUANCHEN -> v >= 5 && stage >= 357; // Ink main and mirror arrays
                case SULAN -> v == 6 && stage == 359 || v == 7 && p.anchor() == p.owner() && r >= 2;
                case LINGYUAN -> (v == 5 || v == 6) && p.instance() > 0 && stage == 360;
                case HANZE -> v == 4 && (stage == 358 || stage == 359) || v == 6 && stage == 360 && p.life() > 5;
                case CHIXIAO -> v == 6 && stage == 359; // Leap outline, exclude its growing fill
                case YUNSHENG -> v == 4 && stage == 360 && p.life() > 5
                        || v == 6 && (stage == 359 || stage == 360 || stage == 31) && r >= 2;
                case KEHENG -> v == 7 && p.instance() > 0;
                case YIKE -> v == 6 && stage == YikeVfx.HEAVY_WARNING;
                case QINUO -> stage == 359; // Crossfire and fortress salvo
                case YINZHE -> v == 4 && p.life() == 40 || v == 7 && r >= 6;
                case HUZUO -> v == 6 && stage == 360 && p.life() == 30; // Opening
                default -> false;
            };
            return dangerous ? AiDangerZone.circle(a, r) : null;
        }
        if (k == CHARGE) {
            return switch (p.theme()) {
                case TIANXING -> v == 7 ? AiDangerZone.sector(a, b, r, p.angle())
                        : v == 3 || v == 5 ? AiDangerZone.strip(a, b, Math.max(.55, r)) : null;
                case SULAN -> v == 2 && stage == 359 ? AiDangerZone.strip(a, b, r) : null;
                case LINGYUAN -> v == 7 ? AiDangerZone.strip(a, b, r) : null;
                case CHIXIAO -> (v == 2 || v == 4) && p.anchor() == p.owner() ? AiDangerZone.sector(a, b, r, p.angle()) : null;
                case SHUO -> v >= 4 && v <= 6 && stage == ShuoSkillVfx.CHARGING ? AiDangerZone.strip(a, b, r) : null;
                case KEHENG -> v == 2 ? AiDangerZone.sector(a, b, r, 100) : null;
                case RIVET -> v == 2 ? AiDangerZone.sector(a, b, r, ImpactHammer.ARC_DEGREES)
                        : v == 7 ? AiDangerZone.strip(a, b, r) : null;
                case QINUO -> v == 6 ? AiDangerZone.strip(a, b, r) : null;
                default -> null;
            };
        }
        if (k == BEAM) {
            return switch (p.theme()) {
                case SULAN -> v == 6 && stage == 359 ? AiDangerZone.strip(a, b, r) : null;
                case SHUO -> (v == 6 && stage == ShuoSilentLineVfx.SEAM || v == 5 && stage == ShuoSkillVfx.RIFT)
                        ? AiDangerZone.strip(a, b, r) : null;
                case YIKE -> v == 7 && (stage == YikeVfx.BEAM || stage == YikeVfx.SPLIT_BEAM)
                        ? AiDangerZone.strip(a, b, r) : null;
                case LUOXIA -> v == 7 && stage == 1 ? AiDangerZone.strip(a, b, .6) : null;
                case CENDU -> v == 4 || v == 7 && stage == 3 ? AiDangerZone.strip(a, b, Math.max(.6, r)) : null;
                case QINUO -> v == 2 && Math.abs(r - .045) < .001 ? AiDangerZone.strip(a, b, .5) : null;
                default -> null;
            };
        }
        if (k == SHIELD && p.anchor() == p.owner()) {
            if (p.theme() == TIANXING && v == 4) return AiDangerZone.circle(a, ThunderGuardSkill.PULSE_RADIUS);
            if (p.theme() == FENJUE && v == 7) return AiDangerZone.circle(a, FlameArmorSkill.RADIUS);
            if (p.theme() == YINZHE && v == 5) return AiDangerZone.circle(a, 3);
        }
        if (p.theme() == FENJUE && FlameRouteVfx.persistent(p)) {
            return v == 3 ? AiDangerZone.capsule(a, b, r) : AiDangerZone.strip(a, b, r);
        }
        if (p.theme() == CENDU && v == 6 && k == ARC && p.life() == 3) return AiDangerZone.sector(a, b, r, p.angle());
        if (p.theme() == KEHENG && v == 5 && k == TRAIL && stage == 83) return AiDangerZone.strip(a,b,r);
        if (p.theme() == JIE && v == 5 && k == TRAIL && (stage == 158 || stage == 202 || stage == 330))
            return AiDangerZone.strip(a, b, r);
        if (p.theme() == JIE && v == 7 && k == WALL) return AiDangerZone.strip(a, b, r);
        return null;
    }
}
