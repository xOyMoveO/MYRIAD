package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.game.lane.VisionSystem;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModSounds;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Short recorded electrical cues, server-authoritative and positional. No tick loops/client echo. */
public final class ThunderAudio {
    private ThunderAudio(){}
    static void returnEcho(Cast cast, Vec3 wedge) {
        var level = cast.player.level();
        cast.later(2, false, () -> {
            if (cast.player.level() == level && com.myriad.character.ability.AbilityRuntime.valid(cast.player))
                level.playSound(null, wedge.x, wedge.y, wedge.z, ModSounds.TIANXING_HIT.get(), SoundSource.PLAYERS, .19f, 1.55f);
        });
    }
    public enum Cue {
        CHARGE(ModSounds.TIANXING_CHARGE,.25f,0), CAST(ModSounds.TIANXING_CAST,.55f,0),
        HIT(ModSounds.TIANXING_HIT,.35f,3), GUARD(ModSounds.TIANXING_GUARD,.45f,0),
        FINALE(ModSounds.TIANXING_JUDGMENT,.8f,0),
        PULSE(ModSounds.TIANXING_PULSE,.28f,8), JUDGMENT(ModSounds.TIANXING_JUDGMENT,.75f,0);
        final java.util.function.Supplier<SoundEvent> event;
        final float volume;final int spacing;
        Cue(java.util.function.Supplier<SoundEvent> event,float volume,int spacing){this.event=event;this.volume=volume;this.spacing=spacing;}
    }
    static void personal(Cast c, Cue cue, float pitch) {
        var player = c.player;
        if (player.connection == null || !AbilityRuntime.valid(player)) return;
        player.connection.send(new ClientboundSoundPacket(
                Holder.direct(cue.event.get()), SoundSource.PLAYERS,
                player.getX(), player.getEyeY(), player.getZ(), .30f, pitch, c.wallTime()));
    }

    static void observeSwing(Cast c) {
        if (c == null) return;
        var actor = c.player;
        var state = c.memory("tianxing_sword_swing");
        if (!actor.isSwinging()) {
            state.count = 0;
            return;
        }
        if (state.count != 0 || !actor.getMainHandItem().is(ModItems.LEITINGJIAN.get())) return;
        state.count = 1;
        swordSound(actor, ModSounds.COMBAT_SWING.get(), .38f, 1.12f);
    }

    public static void basicHit(ServerPlayer actor) {
        if (!ThunderCircuit.isTianxing(actor)) return;
        swordSound(actor, Cue.HIT.event.get(), Cue.HIT.volume, 1f);
    }

    private static void swordSound(ServerPlayer actor, SoundEvent sound, float volume, float pitch) {
        var packet = new ClientboundSoundPacket(Holder.direct(sound), SoundSource.PLAYERS,
                actor.getX(), actor.getEyeY(), actor.getZ(), volume, pitch, actor.level().getGameTime());
        if (actor.connection != null) actor.connection.send(packet);
        for (var viewer : actor.level().players()) {
            if (viewer == actor || viewer.distanceToSqr(actor) > 256 || actor.isInvisibleTo(viewer)
                    || !VisionSystem.canSee(viewer, actor)) continue;
            viewer.connection.send(packet);
        }
    }

    public static void play(Cast c,Cue cue){play(c,cue,c.player.position());}
    public static void play(Cast c,Cue cue,Vec3 at){
        if(!AbilityRuntime.valid(c.player))return;
        if(cue.spacing>0){
            // Entity-owned cooldown: bounded contact feedback for piercing/AOE, not one sound per victim.
            String key="myriad_thunder_audio_"+cue.name();
            long last=com.myriad.player.EntityState.data(c.player).getLongOr(key,Long.MIN_VALUE);
            if(last!=Long.MIN_VALUE&&c.now()>=last&&c.now()-last<cue.spacing)return;
            com.myriad.player.EntityState.data(c.player).putLong(key,c.now());
        }
        c.player.level().playSound(null,at.x,at.y,at.z,cue.event.get(),SoundSource.PLAYERS,cue.volume,cue == Cue.FINALE ? .76f : 1f);
    }
}
