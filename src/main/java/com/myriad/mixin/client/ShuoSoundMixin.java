package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.audio.SettingsAudio;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Only already-delivered MYRIAD entity cues have an authoritative owner. Positional sounds keep their mix. */
@Mixin(ClientPacketListener.class)
public abstract class ShuoSoundMixin {
    @ModifyExpressionValue(method="handleSoundEntityEvent", at=@At(value="INVOKE",
            target="Lnet/minecraft/network/protocol/game/ClientboundSoundEntityPacket;getVolume()F"))
    private float myriad$ownCue(float volume, ClientboundSoundEntityPacket packet) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return volume;
        var id = packet.getSound().value().location();
        if (!"myriad".equals(id.getNamespace())) return volume;
        String path = id.getPath();
        if (!(path.startsWith("shuo_") || path.startsWith("qinuo_") || path.startsWith("jie_"))) return volume;
        boolean own = mc.player.getId() == packet.getId();
        if (own && path.startsWith("shuo_")) volume *= Option.OWN_SKILLS.value() / 100f;
        if (own) return volume * Option.SELF_VOLUME.value() / 100f;
        var entity = mc.level.getEntity(packet.getId());
        var local = ClientDataHolder.currentPlayerSnapshot(mc);
        if (entity == null || local == null) return volume;
        for (var entry : MatchTabOverlay.players()) {
            if (!entity.getUUID().equals(entry.id())) continue;
            var channel = SettingsAudio.skillChannel(false, local.factionId(), entry.faction());
            return channel == null ? volume : volume * channel.value() / 100f;
        }
        return volume;
    }
}
