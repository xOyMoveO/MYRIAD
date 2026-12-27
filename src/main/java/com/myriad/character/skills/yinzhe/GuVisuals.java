package com.myriad.character.skills.yinzhe;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

final class GuVisuals {
    static void pose(ServerPlayer p, Move move, int duration) {
        WeaponPosePayload.play(p, move, duration);
    }
    static void contact(ServerPlayer p, int ms) {
        WeaponPosePayload.play(p, Move.MARK_TICK, ms);
    }
    static void sound(Cast c, String name, float pitch) {
        c.player.level().playSound(null, c.player, com.myriad.registry.ModSounds.yinzhe(name),
                net.minecraft.sounds.SoundSource.PLAYERS, .55f, pitch);
    }
    static void cast(Cast c) {
        String cue = switch (c.skill.index()) {
            case 2 -> "slash";
            case 3 -> "chain";
            case 4 -> "leap";
            case 5 -> "shell";
            case 6 -> "burst";
            default -> "hive";
        };
        sound(c, cue, 1);
        c.buff("yz_motion_" + c.skill.index(), 10);
        if (c.skill.index() == 2) pose(c.player, Move.CLEAVE, 11);
        else if (c.skill.index() == 4) pose(c.player, Move.STEP, 10);
        else if (c.skill.index() == 5) pose(c.player, Move.DOME, 10);
        else if (c.skill.index() == 6) pose(c.player, Move.LINE, 12);
        else if (c.skill.index() == 7) pose(c.player, Move.FINAL, 14);
    }
    static void mark(Cast c, LivingEntity t, int n) {
        AbilityVisuals.following(c, AbilityVfxGeometry.CHARGE, t, .5, Math.max(0, n), 14);
        if (n <= 0) return;
        int color = n == 15 ? 0xFFC451 : n >= 10 ? 0xBE58F5 : 0x3AF7A1;
        var at = t.position().add(0, t.getBbHeight() * .72, 0);
        c.player.level().sendParticles(new DustParticleOptions(color, .82f), at.x, at.y, at.z,
                Math.min(4, 1 + n / 5), .28, .22, .28, .01);
    }
}
