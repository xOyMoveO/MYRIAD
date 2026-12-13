package com.myriad.character.skills.rivet;

import com.myriad.registry.ModSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Material-based world cues reuse the project's licensed Foley recordings. */
public final class RivetAudio {
    private RivetAudio() {}

    public static void play(ServerPlayer p, String cue) {
        playAt(p, p.position(), cue);
    }

    public static void playAt(ServerPlayer p, Vec3 at, String cue) {
        playAt(p, at, cue, cue.equals("charge") ? .6f : cue.equals("wall_hit") || cue.equals("anchor_hit") ? .65f : .38f, 1.0f);
    }

    public static void playAt(ServerPlayer p, Vec3 at, String cue, float volume, float pitch) {
        if (p == null || at == null) return;
        p.level().playSound(null, BlockPos.containing(at), ModSounds.rivet(cue), SoundSource.PLAYERS, volume, pitch);
    }

    /** Material- and strike-aware wall collision audio using licensed Foley layers. */
    public static void wallHit(ServerPlayer p, Vec3 at, RivetPush.WallMaterial material, TacticalAnchor.StrikeResult strike) {
        if (p == null || at == null) return;
        BlockPos pos = BlockPos.containing(at);
        boolean anchored = strike != TacticalAnchor.StrikeResult.NONE;
        boolean perfect = strike == TacticalAnchor.StrikeResult.PERFECT;
        float mainPitch = switch (material) {
            case METAL -> 1.28f;
            case BARRICADE -> 1.18f;
            case ICE -> 1.35f;
            case WOOD -> 0.92f;
            case DIRT -> 0.72f;
            case STONE -> 1.0f;
        };
        if (perfect) mainPitch = Math.min(1.6f, mainPitch + 0.16f);
        p.level().playSound(null, pos, ModSounds.rivet(anchored ? "anchor_hit" : "wall_hit"),
                SoundSource.PLAYERS, perfect ? 0.75f : 0.65f, mainPitch);
        SoundEvent foley = switch (material) {
            case ICE -> ModSounds.foley("ice");
            case WOOD -> ModSounds.foley("wood");
            case STONE, DIRT -> ModSounds.foley("stone");
            case METAL, BARRICADE -> ModSounds.foley("blade");
        };
        p.level().playSound(null, pos, foley, SoundSource.PLAYERS, 0.42f, mainPitch);
    }
}
