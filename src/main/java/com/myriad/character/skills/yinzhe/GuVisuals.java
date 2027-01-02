package com.myriad.character.skills.yinzhe;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

final class GuVisuals {
    // Variant 1 uses trail signals 1–3 for the three venom thresholds.
    static final int ECHO = 4, RECOVERY = 5, ORBIT = 30;

    static void pose(ServerPlayer p, Move move, int duration) {
        WeaponPosePayload.play(p, move, duration);
    }
    static void contact(ServerPlayer p, int ms) {
        WeaponPosePayload.play(p, Move.MARK_TICK, ms);
    }
    static void sound(Cast c, String name, float pitch) {
        sound(c, name, .58f, pitch);
    }
    static void sound(Cast c, String name, float volume, float pitch) {
        c.player.level().playSound(null, c.player, com.myriad.registry.ModSounds.yinzhe(name),
                net.minecraft.sounds.SoundSource.PLAYERS, volume, pitch);
    }
    static void link(Cast c, LivingEntity from, LivingEntity to, int signal) {
        AbilityVisuals.emit(c, AbilityVfxGeometry.TRAIL, from.getBoundingBox().getCenter(),
                to.getBoundingBox().getCenter(), .18, signal, 8, false);
    }

    static void cast(Cast c) {
        switch (c.skill.index()) {
            case 2 -> sound(c, "sweep", .64f, 1f);
            case 3 -> {} // W plays drain / chain / transfer at resolution
            case 4 -> sound(c, "leap", .62f, 1f);
            case 5 -> sound(c, "shell", .62f, 1f);
            case 6 -> sound(c, "burst", .76f, 1f);
            default -> sound(c, "hive", .78f, 1f);
        }
        c.buff("yz_motion_" + c.skill.index(), 10);
        if (c.skill.index() == 2) pose(c.player, Move.CLEAVE, 11);
        else if (c.skill.index() == 4) pose(c.player, Move.STEP, 10);
        else if (c.skill.index() == 5) pose(c.player, Move.DOME, 10);
        else if (c.skill.index() == 6) pose(c.player, Move.LINE, 12);
        else if (c.skill.index() == 7) pose(c.player, Move.BOUNDARY, 15);
    }
    static void mark(Cast c, LivingEntity t, int n) {
        AbilityVisuals.following(c, AbilityVfxGeometry.CHARGE, t, .5, Math.max(0, n), 14);
        if (n <= 0) return;
        int color = n == 15 ? 0xFFC451 : n >= 10 ? 0xBE58F5 : 0x3AF7A1;
        var at = t.position().add(0, t.getBbHeight() * .72, 0);
        var dust = new DustParticleOptions(color, .82f);
        int count = Math.min(4, 1 + n / 5);
        if (!VisionSystem.tactical(c.player)) {
            c.player.level().sendParticles(dust, at.x, at.y, at.z, count, .28, .22, .28, .01);
            return;
        }
        for (var viewer : c.player.level().players()) {
            if (VisionSystem.canSee(viewer, t)) c.player.level().sendParticles(viewer, dust, false, false,
                    at.x, at.y, at.z, count, .28, .22, .28, .01);
        }
    }
}
