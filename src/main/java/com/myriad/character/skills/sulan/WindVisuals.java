package com.myriad.character.skills.sulan;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.*;

final class WindVisuals {
    private static final DustParticleOptions EYE_CORE = new DustParticleOptions(0x7EF5D5, 1.15f);
    private static final DustParticleOptions EYE_MIST = new DustParticleOptions(0xE8FFF8, 0.85f);
    private static final DustParticleOptions EYE_CONVERGE = new DustParticleOptions(0xC6FFF0, 1.30f);

    private WindVisuals() {}

    static void cut(Cast cast, LivingEntity target, double size, double degrees) {
        Vec3 hit = target.position().add(0, target.getBbHeight() * .52, 0);
        AbilityVisuals.emit(cast, ARC, hit, hit.add(cast.forward(1)), size, degrees, 8, false);
    }

    static void mark(Cast cast, LivingEntity target) {
        AbilityVisuals.following(cast, SEAL, target, .54, 5);
    }

    static void consumeMark(Cast cast, LivingEntity target) {
        AbilityVisuals.following(cast, BURST, target, .65, 10);
    }

    static void turn(Cast cast, Vec3 end, Vec3 outbound) {
        AbilityVisuals.emit(cast, BURST, end, end.add(outbound), .84, 180, 11, false);
    }

    static void domainWind(Cast cast, LivingEntity target, boolean adverse) {
        Vec3 motion = target.getDeltaMovement().multiply(1, 0, 1);
        Vec3 heading = (motion.lengthSqr() >= .001 ? motion : target.getLookAngle().multiply(1, 0, 1)).normalize();
        if (heading.lengthSqr() < 1E-8) heading = cast.forward(1);
        AbilityVisuals.following(cast, TRAIL, target, heading, .55, adverse ? 180 : 90, 8);
    }

    static void windEyeSpawn(Cast cast, Vec3 pos) {
        Vec3 dir = cast.forward(1);
        AbilityVisuals.emit(cast, SEAL, pos.add(0, .06, 0), pos.add(dir).add(0, .06, 0), .92, 360, 8, true);
        emitVisibleEyeRing(cast, pos, dir, .92, 8);
        AbilityVisuals.emit(cast, BURST, pos.add(0, .1, 0), pos.add(dir).add(0, .1, 0), .68, 0, 7, true);
        ServerLevel level = (ServerLevel) cast.player.level();
        sendVisibleParticles(level, cast.player, EYE_CORE, pos.add(0, .45, 0), 8, .32, .25, .32, .02);
        SulanAudio.playWorld(level, cast.player, pos.add(0, .45, 0), "eye_form", .55f, 1.0f);
    }

    static void windEyeIdle(Cast cast, Vec3 pos, double remainingRatio) {
        double clamped = Math.clamp(remainingRatio, 0.0, 1.0);
        boolean expiringSoon = clamped <= 0.25;
        double radius = .62 + .32 * clamped;
        Vec3 dir = cast.forward(1);
        // Owner gets personal 3-feather notch ring; non-owners get occlusion-filtered hollow ring.
        AbilityVisuals.emit(cast, SEAL, pos.add(0, .06, 0), pos.add(dir).add(0, .06, 0), radius, 360, 5, true);
        emitVisibleEyeRing(cast, pos, dir, radius, 5);
        ServerLevel level = (ServerLevel) cast.player.level();
        long tick = level.getGameTime();
        double angle = (tick * (expiringSoon ? .48 : .24)) % (Math.PI * 2);
        double ringR = expiringSoon ? .32 + .35 * (clamped / .25) : .68;
        for (int i = 0; i < 2; i++) {
            double a = angle + i * Math.PI;
            double x = pos.x + Math.cos(a) * ringR;
            double z = pos.z + Math.sin(a) * ringR;
            double y = pos.y + .35 + .45 * ((tick % 16) / 16.0);
            sendVisibleParticles(level, cast.player, expiringSoon ? EYE_CONVERGE : EYE_CORE,
                    new Vec3(x, y, z), 1, .04, .05, .04, .01);
        }
        sendVisibleParticles(level, cast.player, EYE_MIST, pos.add(0, .75, 0), 1, .16, .22, .16, .01);
    }

    static void windEyeExpire(Cast cast, Vec3 pos) {
        windEyeExpire(cast, pos, WindEyes.RemovalReason.EXPIRED);
    }

    static void windEyeExpire(Cast cast, Vec3 pos, WindEyes.RemovalReason reason) {
        if (reason == WindEyes.RemovalReason.DETONATED || reason == WindEyes.RemovalReason.RESET) return;
        AbilityVisuals.dissipate(cast, pos.add(0, .35, 0));
        ServerLevel level = (ServerLevel) cast.player.level();
        sendVisibleParticles(level, cast.player, ParticleTypes.CLOUD, pos.add(0, .45, 0), 7, .2, .35, .2, .035);
        sendVisibleParticles(level, cast.player, EYE_MIST, pos.add(0, .65, 0), 4, .14, .3, .14, .04);
        float pitch = reason == WindEyes.RemovalReason.EVICTED ? 1.12f : 1.0f;
        SulanAudio.playWorld(level, cast.player, pos.add(0, .35, 0), "eye_fade", .45f, pitch);
    }

    /** W blocked by an enemy Wind Wall: feathers scatter sideways instead of exploding or planting an eye. */
    static void windBladeBlocked(Cast cast, Vec3 at, Vec3 direction) {
        Vec3 dir = direction == null || direction.lengthSqr() < 1.0E-8 ? cast.forward(1) : direction.normalize();
        Vec3 side = new Vec3(-dir.z, 0, dir.x);
        side = side.lengthSqr() < 1.0E-8 ? new Vec3(1, 0, 0) : side.normalize();
        AbilityVisuals.emit(cast, BURST, at, at.add(side), .62, 55, 7, false);
        AbilityVisuals.emit(cast, BURST, at, at.add(side.scale(-1)), .62, 55, 7, false);
        ServerLevel level = (ServerLevel) cast.player.level();
        sendVisibleParticles(level, cast.player, EYE_MIST, at, 12, .38, .22, .38, .06);
        SulanAudio.playWorld(level, cast.player, at, "reject", .42f, 1.08f);
    }

    /** Q recast windup: enemy-visible danger strip along the locked aim path. */
    static void galeDangerTelegraph(Cast cast, Vec3 from, Vec3 to, double halfWidth, int life) {
        AbilityVisuals.emit(cast, CHARGE, from.add(0, .1, 0), to.add(0, .1, 0),
                halfWidth, 359, life, false);
    }

    static void vortexDetonate(Cast cast, Vec3 pos, double radius) {
        Vec3 dir = cast.forward(1);
        AbilityVisuals.emit(cast, BURST, pos.add(0, .08, 0), pos.add(dir).add(0, .08, 0), radius, 360, 10, false);
        AbilityVisuals.emit(cast, SEAL, pos.add(0, .05, 0), pos.add(dir).add(0, .05, 0), radius, 360, 8, false);
        ServerLevel level = (ServerLevel) cast.player.level();
        sendVisibleParticles(level, cast.player, ParticleTypes.SWEEP_ATTACK, pos.add(0, .8, 0), 3, .6, .2, .6, 0);
        sendVisibleParticles(level, cast.player, EYE_CONVERGE, pos.add(0, .55, 0), 14, radius * .35, .25, radius * .35, .04);
        SulanAudio.playWorld(level, cast.player, pos.add(0, .6, 0), "eye_detonate", .85f, 1.05f);
    }

    static void windBoost(Cast cast, Vec3 eyePos, Vec3 direction) {
        Vec3 heading = direction.lengthSqr() < 1E-8 ? cast.forward(1) : direction.normalize();
        AbilityVisuals.emit(cast, BURST, eyePos.add(0, .5, 0), eyePos.add(heading).add(0, .5, 0), 1.1, 0, 8, false);
        AbilityVisuals.emit(cast, ARC, eyePos.add(0, .6, 0), eyePos.add(heading).add(0, .6, 0), 1.4, 140, 7, false);
        ServerLevel level = (ServerLevel) cast.player.level();
        sendVisibleParticles(level, cast.player, EYE_CONVERGE, eyePos.add(0, .6, 0), 10, .35, .25, .35, .05);
    }

    /** R-A commit warning: dashed telegraph beam plus eye warning ring (angle 359). */
    static void ultLegWarning(Cast cast, Vec3 from, Vec3 to, int life) {
        Vec3 dir = to.subtract(from).multiply(1, 0, 1);
        dir = dir.lengthSqr() < 1.0E-8 ? cast.forward(1) : dir.normalize();
        AbilityVisuals.emit(cast, BEAM, from.add(0, .25, 0), to.add(0, .25, 0),
                ThousandWindDashSkill.PATH_RADIUS, 359, life, false);
        AbilityVisuals.emit(cast, SEAL, to.add(0, .06, 0), to.add(dir).add(0, .06, 0),
                ThousandWindDashSkill.IMPACT_RADIUS, 359, life, false);
    }

    /** R-A active leg trail (solid edge replaces the warning while the leg is running). */
    static void ultLegActive(Cast cast, Vec3 from, Vec3 to) {
        AbilityVisuals.motionTrail(cast, from, to);
    }

    static void chainBurst(Cast cast, Vec3 pos, double radius, boolean finalEye) {
        Vec3 dir = cast.forward(1);
        AbilityVisuals.emit(cast, BURST, pos.add(0, .08, 0), pos.add(dir).add(0, .08, 0),
                radius, finalEye ? 361 : 360, 11, false);
        AbilityVisuals.emit(cast, SEAL, pos.add(0, .05, 0), pos.add(dir).add(0, .05, 0), radius, 360, 8, false);
        if (finalEye) {
            AbilityVisuals.pillar(cast, pos, 3.6);
        }
        ServerLevel level = (ServerLevel) cast.player.level();
        sendVisibleParticles(level, cast.player, EYE_CONVERGE, pos.add(0, .7, 0), finalEye ? 22 : 14,
                radius * .35, .35, radius * .35, .05);
        SulanAudio.playWorld(level, cast.player, pos.add(0, .6, 0), "eye_detonate",
                finalEye ? 1.0f : .8f, finalEye ? 1.0f : 1.25f);
    }

    /**
     * Recall trail from a detonated Wind Eye to the collapse center, tagged angle 272.
     * The owner always sees the full trail; observers only receive the visible portion
     * (fog-of-war position gate + solid line-of-sight gate + collider clip), so hidden eyes never leak.
     */
    static void convergeEye(Cast cast, Vec3 fromEye, Vec3 center) {
        Vec3 a = fromEye.add(0, .65, 0);
        Vec3 b = center.add(0, .65, 0);
        if (a.distanceToSqr(b) <= .04) return;
        ServerLevel level = (ServerLevel) cast.player.level();
        int ownerId = cast.player.getId();
        int variant = cast.skill.index();
        long started = cast.wallTime();
        if (cast.player.connection != null) {
            sendConvergeTrail(cast.player, ownerId, variant, a, b, started);
        }
        for (ServerPlayer viewer : level.players()) {
            if (viewer == null || viewer == cast.player || viewer.connection == null) continue;
            if (viewer.level() != cast.player.level()) continue;
            if (!VisionSystem.canSeePosition(viewer, a)
                    && !VisionSystem.canSeePosition(viewer, fromEye.add(0, .5, 0))) continue;
            if (!visibleFrom(viewer, a)) continue;
            if (viewer.position().distanceToSqr(a) > 70 * 70
                    && viewer.position().distanceToSqr(b) > 70 * 70) continue;
            Vec3 end = b;
            HitResult clip = level.clip(new ClipContext(a, b, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, viewer));
            if (clip.getType() == HitResult.Type.BLOCK) {
                end = a.lerp(clip.getLocation(), .98);
            }
            if (a.distanceToSqr(end) <= .04) continue;
            sendConvergeTrail(viewer, ownerId, variant, a, end, started);
        }
    }

    private static void sendConvergeTrail(ServerPlayer viewer, int ownerId, int variant,
                                          Vec3 from, Vec3 to, long started) {
        Packets.sendToPlayer(viewer, new AbilityVfxPayload(ownerId, -1, 4, variant, BEAM,
                from, to, .18f, 272f, 8, started, false));
        Packets.sendToPlayer(viewer, new AbilityVfxPayload(ownerId, -1, 4, variant, TRAIL,
                from, to, .26f, 272f, 7, started, false));
    }

    private static boolean visibleFrom(ServerPlayer viewer, Vec3 point) {
        return viewer.level().clip(new ClipContext(viewer.getEyePosition(), point,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer)).getType() == HitResult.Type.MISS;
    }

    static void convergeBurst(Cast cast, Vec3 center, double radius, int eyeCount) {
        Vec3 dir = cast.forward(1);
        int rings = Math.clamp(eyeCount, 0, 3);
        // Stacked feather rings encode detonated eye count (0..3) as angle 360..363 for the client mesh.
        AbilityVisuals.emit(cast, BURST, center.add(0, .08, 0), center.add(dir).add(0, .08, 0),
                radius, 360 + rings, 12, false);
        AbilityVisuals.emit(cast, SEAL, center.add(0, .05, 0), center.add(dir).add(0, .05, 0), radius, 360, 9, false);
        if (eyeCount > 0) {
            AbilityVisuals.pillar(cast, center, 3.2 + eyeCount * .5);
        }
        ServerLevel level = (ServerLevel) cast.player.level();
        sendVisibleParticles(level, cast.player, EYE_CONVERGE, center.add(0, .65, 0), 16 + eyeCount * 6,
                radius * .3, .3, radius * .3, .05);
        // Brief visual vacuum-hush pulse; emitted after resolution so it never delays pull/damage.
        sendVisibleParticles(level, cast.player, EYE_MIST, center.add(0, .35, 0), 6 + rings * 2,
                .22, .12, .22, .01);
        SulanAudio.playWorld(level, cast.player, center.add(0, .6, 0), "domain_collapse", .95f, 1.0f);
    }

    private static void emitVisibleEyeRing(Cast cast, Vec3 pos, Vec3 dir, double radius, int life) {
        ServerLevel level = (ServerLevel) cast.player.level();
        Vec3 check = pos.add(0, .5, 0);
        Vec3 from = pos.add(0, .06, 0);
        Vec3 to = from.add(dir);
        AbilityVfxPayload payload = new AbilityVfxPayload(cast.player.getId(), -1, 4, cast.skill.index(),
                SEAL, from, to, (float) radius, 360f, life, cast.wallTime(), false);
        if (!payload.valid()) return;
        for (ServerPlayer viewer : level.players()) {
            if (viewer == null || viewer == cast.player || viewer.connection == null) continue;
            if (viewer.position().distanceToSqr(check) > 68 * 68) continue;
            if (!VisionSystem.canSeePosition(viewer, check) || !visibleFrom(viewer, check)) continue;
            Packets.sendToPlayer(viewer, payload);
        }
    }

    private static void sendVisibleParticles(ServerLevel level, ServerPlayer owner, ParticleOptions particle,
                                             Vec3 at, int count, double dx, double dy, double dz, double speed) {
        for (ServerPlayer viewer : level.players()) {
            if (viewer == null || viewer.connection == null) continue;
            if (viewer != owner) {
                if (viewer.position().distanceToSqr(at) > 48 * 48) continue;
                if (!VisionSystem.canSeePosition(viewer, at) || !visibleFrom(viewer, at)) continue;
            }
            level.sendParticles(viewer, particle, false, false, at.x, at.y, at.z, count, dx, dy, dz, speed);
        }
    }
}
