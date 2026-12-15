package com.myriad.character.skills.cendu;

import com.myriad.game.lane.VisionSystem;
import com.myriad.registry.ModSounds;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;

/** A private close layer and a quieter spatial layer for visible actions. */
public final class CenduAudio {
    private CenduAudio() {}

    static void play(ServerPlayer owner, String cue, float volume, boolean personal) {
        var at = owner.getEyePosition();
        var sound = Holder.direct(ModSounds.cendu(cue));
        long seed = owner.getRandom().nextLong();
        if (owner.connection != null) owner.connection.send(new ClientboundSoundPacket(sound,
                SoundSource.PLAYERS,at.x,at.y,at.z,volume,1,seed));
        if (personal) return;
        for (var viewer : owner.level().players()) {
            if (viewer==owner || viewer.distanceToSqr(owner)>256 || owner.isInvisibleTo(viewer)
                    || !VisionSystem.canSee(viewer,owner)) continue;
            float gain = viewer.distanceToSqr(owner)>64 ? .38f : .65f;
            viewer.connection.send(new ClientboundSoundPacket(sound,SoundSource.PLAYERS,
                    at.x,at.y,at.z,volume*gain,.97f,seed));
        }
    }

    public static void swing(ServerPlayer p) {
        if (!CenduRework.holdsSpear(p)) return;
        var c = com.myriad.character.ability.AbilityRuntime.context(p,
                com.myriad.character.FirstGroupSkills.node("cendu",2));
        var combo = c.memory("audio");
        if (combo.until < c.now()) combo.count=0;
        combo.until=c.now()+30;
        play(p,"jab"+(1+combo.count++%4),.44f,false);
        play(p,"silk",.19f,true);
    }
}
