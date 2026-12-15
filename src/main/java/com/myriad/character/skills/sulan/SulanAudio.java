package com.myriad.character.skills.sulan;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Layered Sulan audio: crisp personal confirmation + visibility-filtered spatial cues with same-tick dedupe. */
public final class SulanAudio {
    private static final Map<UUID, Map<String, Long>> RECENT = new HashMap<>();

    private SulanAudio() {}

    public static boolean holdsBlade(ServerPlayer p) {
        return p != null && p.isAlive() && "sulan".equals(PlayerDataProvider.get(p).getCharacterId())
                && p.getMainHandItem().is(ModItems.FENGREN.get());
    }

    public static void clear(ServerPlayer p) {
        if (p != null) RECENT.remove(p.getUUID());
    }

    public static void clearAll() {
        RECENT.clear();
    }

    private static boolean allowSameTick(ServerPlayer owner, String cue) {
        long now = owner.level().getGameTime();
        var map = RECENT.computeIfAbsent(owner.getUUID(), ignored -> new HashMap<>());
        Long last = map.get(cue);
        if (last != null && last == now) return false;
        map.put(cue, now);
        return true;
    }

    public static void play(ServerPlayer owner, String cue, float volume, float pitch, boolean personal) {
        playAt(owner, owner.getEyePosition(), cue, volume, pitch, personal);
    }

    public static void playAt(ServerPlayer owner, Vec3 at, String cue, float volume, float pitch, boolean personal) {
        if (owner == null || !allowSameTick(owner, cue)) return;
        var sound = Holder.direct(ModSounds.sulan(cue));
        long seed = owner.getRandom().nextLong();
        if (owner.connection != null) {
            owner.connection.send(new ClientboundSoundPacket(sound, SoundSource.PLAYERS,
                    at.x, at.y, at.z, volume, pitch, seed));
        }
        if (personal) return;
        for (var viewer : owner.level().players()) {
            if (viewer == owner || viewer.distanceToSqr(at) > 400 || owner.isInvisibleTo(viewer)
                    || !VisionSystem.canSee(viewer, owner)) continue;
            float gain = viewer.distanceToSqr(at) > 100 ? 0.36f : 0.64f;
            viewer.connection.send(new ClientboundSoundPacket(sound, SoundSource.PLAYERS,
                    at.x, at.y, at.z, volume * gain, pitch * 0.98f, seed));
        }
    }

    public static void playWorld(ServerLevel level, ServerPlayer owner, Vec3 at, String cue, float volume, float pitch) {
        if (owner != null && !allowSameTick(owner, cue)) return;
        boolean stealthEyeCue = "eye_form".equals(cue) || "eye_fade".equals(cue);
        var sound = Holder.direct(ModSounds.sulan(cue));
        long seed = level.getRandom().nextLong();
        for (var viewer : level.players()) {
            if (viewer.distanceToSqr(at) > 484) continue;
            if (owner != null && viewer != owner) {
                if (stealthEyeCue) {
                    if (!VisionSystem.canSeePosition(viewer, at)
                            || level.clip(new net.minecraft.world.level.ClipContext(viewer.getEyePosition(), at,
                                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                                    net.minecraft.world.level.ClipContext.Fluid.NONE, viewer))
                                    .getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                        continue;
                    }
                } else if (owner.isInvisibleTo(viewer) || !VisionSystem.canSee(viewer, owner)) {
                    // Distant or occluded enemies still hear committed danger cues if within earshot of the world point.
                    if (viewer.distanceToSqr(at) > 196) continue;
                }
            }
            float gain = viewer == owner ? 1.0f : (viewer.distanceToSqr(at) > 100 ? 0.42f : 0.68f);
            viewer.connection.send(new ClientboundSoundPacket(sound, SoundSource.PLAYERS,
                    at.x, at.y, at.z, volume * gain, pitch, seed));
        }
    }

    /** Basic-attack swing: three-hit differentiated wind-cut + silk cloth rustle + observer swing sync. */
    public static void swing(ServerPlayer p) {
        if (!holdsBlade(p)) return;
        var c = AbilityRuntime.context(p, FirstGroupSkills.node("sulan", 2));
        var combo = c.memory("sulan_swing_audio");
        if (combo.until < c.now()) combo.count = 0;
        combo.until = c.now() + Math.max(28, (int) Math.ceil(p.getCurrentItemAttackStrengthDelay()) + 16);
        int comboIndex = combo.count++ % 3;
        int idx = 1 + comboIndex;
        var data = PlayerDataProvider.get(p);
        int empoweredKind = 0;
        if (data.getBuff(WindComboBladeSkill.READY_BUFF) > 0 || data.getBuff(WindComboBladeSkill.LEGACY_BUFF) > 0) {
            empoweredKind = 2;
        } else if (data.getBuff(WindWalkingBladeSkill.READY_BUFF) > 0) {
            empoweredKind = 1;
        }
        WindCastCues.basicSwing(p, comboIndex, empoweredKind);
        play(p, "swing" + idx, empoweredKind > 0 ? 0.56f : 0.46f,
                empoweredKind > 0 ? 1.06f : (0.98f + idx * 0.03f), false);
        play(p, "cloth", 0.22f, 1.0f, true);
    }

    /** Confirmed melee hit: crisp impact cue + owner-only BASIC_CONTACT receipt for ADR 0009 hit-stop. */
    public static void onBasicHit(ServerPlayer p, LivingEntity target) {
        if (p == null || target == null || !"sulan".equals(PlayerDataProvider.get(p).getCharacterId())) return;
        var data = PlayerDataProvider.get(p);
        boolean pbReady = data.getBuff(WindComboBladeSkill.READY_BUFF) > 0 || data.getBuff(WindComboBladeSkill.LEGACY_BUFF) > 0;
        boolean empowered = pbReady || data.getBuff(WindWalkingBladeSkill.READY_BUFF) > 0;
        float contactRadius = pbReady ? 1.55f : (empowered ? 1.35f : 1.0f);
        playAt(p, target.getEyePosition(), "hit", empowered ? 0.66f : 0.52f, empowered ? 1.12f : 1.0f, false);
        play(p, "porcelain_snap", 0.30f, empowered ? 1.08f : 1.0f, true);
        if (p.connection != null) {
            Vec3 at = target.getEyePosition();
            var payload = new AbilityVfxPayload(
                    p.getId(), -1, 4, 0, AbilityVfxGeometry.BURST, at, at,
                    contactRadius, WindCastAnimation.BASIC_CONTACT, 3,
                    p.level().getGameTime(), true);
            com.myriad.network.Packets.sendToPlayer(p, payload);
        }
    }
}
