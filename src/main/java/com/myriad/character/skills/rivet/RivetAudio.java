package com.myriad.character.skills.rivet;

import com.myriad.registry.ModSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** 铆钉工业音效触发点：世界事件服务端播报，挥击与六类材质撞墙频谱清晰区分。 */
public final class RivetAudio {
    private RivetAudio() {}

    public static void play(ServerPlayer p, String cue) {
        playAt(p, p.position(), cue);
    }

    public static void playAt(ServerPlayer p, Vec3 at, String cue) {
        float vol = switch (cue) {
            case "charge", "barricade_deploy", "protocol", "plunge_land" -> 0.72f;
            case "wall_hit", "anchor_hit", "anchor_perfect", "barricade_shatter", "barricade_break",
                    "charge_release", "overload_precision" -> 0.80f;
            case "swing_heavy", "hammer_swing", "overload_hit", "armor_fortify" -> 0.68f;
            default -> 0.55f;
        };
        playAt(p, at, cue, vol, 1.0f);
    }

    public static void playAt(ServerPlayer p, Vec3 at, String cue, float volume, float pitch) {
        if (p == null || at == null || cue == null) return;
        p.level().playSound(null, BlockPos.containing(at), ModSounds.rivet(cue), SoundSource.PLAYERS, volume, pitch);
    }

    /** 六类材质撞墙 + 锚击 / 完美锚击叠加工业撞击音效。 */
    public static void wallHit(ServerPlayer p, Vec3 at, RivetPush.WallMaterial material, TacticalAnchor.StrikeResult strike) {
        if (p == null || at == null) return;
        BlockPos pos = BlockPos.containing(at);
        String matCue = switch (material) {
            case METAL -> "wall_metal";
            case BARRICADE -> "wall_barricade";
            case ICE -> "wall_ice";
            case WOOD -> "wall_wood";
            case DIRT -> "wall_dirt";
            case STONE -> "wall_hit";
        };
        p.level().playSound(null, pos, ModSounds.rivet(matCue), SoundSource.PLAYERS, 0.78f, 1.0f);
        if (strike == TacticalAnchor.StrikeResult.PERFECT) {
            p.level().playSound(null, pos, ModSounds.rivet("anchor_perfect"), SoundSource.PLAYERS, 0.85f, 1.0f);
        } else if (strike == TacticalAnchor.StrikeResult.ANCHOR) {
            p.level().playSound(null, pos, ModSounds.rivet("anchor_hit"), SoundSource.PLAYERS, 0.78f, 1.0f);
        }
        SoundEvent foley = switch (material) {
            case ICE -> ModSounds.foley("ice");
            case WOOD -> ModSounds.foley("wood");
            case STONE, DIRT -> ModSounds.foley("stone");
            case METAL, BARRICADE -> ModSounds.foley("blade");
        };
        p.level().playSound(null, pos, foley, SoundSource.PLAYERS, 0.28f, 1.0f);
    }
}
