package com.myriad.character.skills.xuanchen;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.*;

final class InkVisuals {
    static final int THEME = 3;
    static final int SEAL_ORDINARY = 1;
    static final int SEAL_EMPOWERED = 2;
    static final int MAIN_FIELD = 360;
    static final int MAIN_WARN = 359;
    static final int MIRROR_FIELD = 358;
    static final int MIRROR_WARN = 357;

    private InkVisuals() {}

    static void deliver(Cast cast, LivingEntity target, double size) {
        deliverFrom(cast, null, target, size);
    }

    static void deliverFrom(Cast cast, Vec3 portalOrigin, LivingEntity target, double size) {
        Vec3 end = target.position().add(0, .85, 0);
        Vec3 start = portalOrigin != null
                ? portalOrigin.add(0, .95, 0)
                : cast.player.position().add(0, .85, 0).add(cast.forward(.35));
        var packet = new AbilityVfxPayload(cast.player.getId(), -1, THEME, cast.skill.index(), BEAM,
                start, end, (float) size, 0, 7, cast.wallTime(), false);
        AbilityVisuals.targeted(cast.player, packet, target);
    }

    static void halfSeal(Cast cast, LivingEntity target, boolean empowered, int instance) {
        var packet = new AbilityVfxPayload(cast.player.getId(), target.getId(), THEME, cast.skill.index(), SEAL,
                target.position(), target.position().add(cast.forward(1)),
                .43f, empowered ? SEAL_EMPOWERED : SEAL_ORDINARY, 6, cast.wallTime(), false, instance);
        AbilityVisuals.targeted(cast.player, packet, target);
    }

    static void binding(Cast cast, LivingEntity target, int maxTicks) {
        int ticks = Math.max(1, maxTicks);
        int instance = cast.newVisualInstance();
        emitBindFrame(cast, target, instance);
        cast.whileActive(ticks, age -> {
            if (!target.isAlive() || target.level() != cast.player.level()) {
                AbilityVisuals.finishFlight(cast, instance);
                return false;
            }
            if (target instanceof ServerPlayer sp && PlayerDataProvider.get(sp).getBuff("g1_root") <= 0) {
                AbilityVisuals.finishFlight(cast, instance);
                return false;
            }
            if (age >= ticks) {
                AbilityVisuals.finishFlight(cast, instance);
                return false;
            }
            if (age > 0 && age % 5 == 0) {
                emitBindFrame(cast, target, instance);
            }
            return true;
        }, () -> AbilityVisuals.finishFlight(cast, instance));
    }

    private static void emitBindFrame(Cast cast, LivingEntity target, int instance) {
        var packet = new AbilityVfxPayload(cast.player.getId(), target.getId(), THEME, cast.skill.index(), PILLAR,
                target.position(), target.position().add(cast.forward(1)),
                .64f, 0, 6, cast.wallTime(), false, instance);
        AbilityVisuals.targeted(cast.player, packet, target);
    }

    static void shieldTorn(Cast cast, LivingEntity target, DamageSource hit) {
        if (!cast.player.isAlive() || cast.player.hasDisconnected() || cast.player.level() != target.level()
                || !cast.skill.role().equals(cast.data.getCharacterId())) return;
        Vec3 source = hit == null ? null : hit.getSourcePosition();
        Vec3 toward = source == null ? Vec3.ZERO : source.subtract(target.position()).multiply(1, 0, 1);
        if (toward.lengthSqr() < .04 && hit != null && hit.getEntity() != null)
            toward = hit.getEntity().position().subtract(target.position()).multiply(1, 0, 1);
        if (toward.lengthSqr() < .04) toward = cast.forward(1);
        AbilityVisuals.following(cast, BURST, target, toward.normalize(), .625, 270, 8);
    }

    static void portalAnchor(Cast cast, Vec3 at, Vec3 other, int life, int instance) {
        Vec3 heading = other.subtract(at).multiply(1, 0, 1).normalize();
        if (heading.lengthSqr() < 1E-8) heading = cast.forward(1);
        Vec3 floor = at.add(0, .055, 0);
        emitAtPosition(cast, SEAL, floor, floor.add(heading), .9, 0, life, instance);
    }

    static void portalTravel(Cast cast, Vec3 from, Vec3 to) {
        Vec3 heading = to.subtract(from).multiply(1, 0, 1).normalize();
        if (heading.lengthSqr() < 1E-8) heading = cast.forward(1);
        Vec3 entry = from.add(0, .055, 0), exit = to.add(0, .055, 0);
        emitAtPosition(cast, BURST, entry, entry.add(heading), .95, 90, 10, 0);
        emitAtPosition(cast, BURST, exit, exit.subtract(heading), .95, 180, 10, 0);
    }

    static void portalTether(Cast cast, Vec3 entry, Vec3 exit, int life) {
        if (entry.distanceToSqr(exit) < 0.04) return;
        ServerLevel level = cast.player.level();
        Vec3 a = entry.add(0, .5, 0), b = exit.add(0, .5, 0);
        if (!InkPortals.clearSight(level, a, b)) return;
        var packet = new AbilityVfxPayload(cast.player.getId(), -1, THEME, cast.skill.index(), TRAIL,
                entry.add(0, .18, 0), exit.add(0, .18, 0), .14f, 43, life, cast.wallTime(), false);
        if (!packet.valid()) return;
        double limit = 64.0 * 64.0;
        for (var viewer : level.players()) {
            if (viewer.distanceToSqr(entry) > limit && viewer.distanceToSqr(exit) > limit) continue;
            if (viewer == cast.player
                    || (VisionSystem.canSeePosition(viewer, entry)
                        && VisionSystem.canSeePosition(viewer, exit)
                        && InkPortals.clearSight(level, viewer.getEyePosition(), entry.add(0, .8, 0))
                        && InkPortals.clearSight(level, viewer.getEyePosition(), exit.add(0, .8, 0)))) {
                Packets.sendToPlayer(viewer, packet);
            }
        }
    }

    static void portalRefract(Cast cast, Vec3 inPortal, Vec3 outPortal, Vec3 inDir, Vec3 outDir) {
        Vec3 entryDir = inDir.lengthSqr() < 1E-8 ? cast.forward(1) : inDir.normalize();
        Vec3 exitDir = outDir.lengthSqr() < 1E-8 ? entryDir : outDir.normalize();
        Vec3 inCenter = inPortal.add(0, .95, 0);
        Vec3 outCenter = outPortal.add(0, .95, 0);
        emitAtPosition(cast, BURST, inCenter, inCenter.add(entryDir), .82, 90, 6, 0);
        emitAtPosition(cast, BURST, outCenter, outCenter.add(exitDir), 1.05, 180, 7, 0);
    }

    static void flight(Cast cast, Vec3 from, Vec3 to, int instance, boolean portaled) {
        if (!portaled) {
            AbilityVisuals.flight(cast, from, to, 0, false, instance);
            return;
        }
        AbilityVisuals.flightVisibleAtEndpoints(cast, from, to, .22, 3, instance);
    }

    static void arrayPulse(Cast cast, Vec3 center, int degrees) {
        emitAtPosition(cast, BURST, center, center.add(cast.forward(1)), 6, degrees, 12, 0);
    }

    static void portalResonancePulse(Cast cast, Vec3 center, double radius, int degrees) {
        emitAtPosition(cast, BURST, center, center.add(cast.forward(1)), radius, degrees, 10, 0);
    }

    static void warn(Cast cast, Vec3 center, double radius, int ticks) {
        warn(cast, center, radius, ticks, false);
    }

    static void warn(Cast cast, Vec3 center, double radius, int ticks, boolean mirror) {
        Vec3 floor = center.add(0, .055, 0);
        emitAtPosition(cast, SEAL, floor, floor.add(cast.forward(1)), radius,
                mirror ? MIRROR_WARN : MAIN_WARN, ticks, 0);
    }

    static void field(Cast cast, Vec3 center, double radius, int ticks, boolean mirror) {
        Vec3 floor = center.add(0, .06, 0);
        emitAtPosition(cast, SEAL, floor, floor.add(cast.forward(1)), radius,
                mirror ? MIRROR_FIELD : MAIN_FIELD, ticks, 0);
    }

    static void closeBoundary(Cast cast, Vec3 center, double radius) {
        Vec3 floor = center.add(0, .07, 0);
        emitAtPosition(cast, BURST, floor, floor.add(cast.forward(1)), radius, 0, 12, 0);
    }

    static void emitAtPosition(Cast cast, int kind, Vec3 from, Vec3 to, double radius, double angle, int life, int instance) {
        var packet = new AbilityVfxPayload(cast.player.getId(), -1, THEME, cast.skill.index(), kind,
                from, to, (float) radius, (float) angle, life, cast.wallTime(), false, instance);
        if (!packet.valid()) return;
        double limit = Math.pow(64 + radius, 2);
        for (var viewer : cast.player.level().players()) {
            if (viewer.distanceToSqr(from) > limit && viewer.distanceToSqr(to) > limit) continue;
            if (viewer == cast.player || VisionSystem.canSeePosition(viewer, from)) {
                Packets.sendToPlayer(viewer, packet);
            }
        }
    }

    static void soundAt(Cast cast, Vec3 pos, SoundEvent sound, float volume, float pitch) {
        soundAt(cast, pos, Holder.direct(sound), volume, pitch);
    }

    static void soundAt(Cast cast, Vec3 pos, Holder<SoundEvent> sound, float volume, float pitch) {
        if (volume <= 0.01f) return;
        double rangeSqr = 24.0 * 24.0;
        for (ServerPlayer viewer : cast.player.level().players()) {
            if (viewer.connection == null) continue;
            if (viewer != cast.player && (viewer.distanceToSqr(pos) > rangeSqr
                    || !VisionSystem.canSeePosition(viewer, pos))) continue;
            viewer.connection.send(new ClientboundSoundPacket(sound, SoundSource.PLAYERS,
                    pos.x, pos.y, pos.z, volume, pitch, viewer.getRandom().nextLong()));
        }
    }
}
