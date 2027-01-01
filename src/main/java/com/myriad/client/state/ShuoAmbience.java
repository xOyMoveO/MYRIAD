package com.myriad.client.state;

import com.myriad.client.ClientDataHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;

/** Only the local Silent Line or Independent Time attenuates ambience. Never change the options or other players' warnings. */
public final class ShuoAmbience {
    private static volatile float mix=1;
    private ShuoAmbience(){}
    public static float gain(SoundSource source) {
        return source==SoundSource.AMBIENT || source==SoundSource.WEATHER ? mix : 1;
    }
    public static void tick(Minecraft mc) {
        boolean active=mc.level!=null && mc.player!=null && mc.player.isAlive() && !mc.player.isSpectator()
                && ClientDataHolder.modEnabled() && (("shuo".equals(ClientDataHolder.characterId())
                && ClientDataHolder.buffTicks("g1_shuo_eclipse")>0)
                || ("keheng".equals(ClientDataHolder.characterId())
                && ClientDataHolder.buffTicks("g1_keheng_field")>0));
        float next=active ? Math.max(.32f,mix-.23f) : Math.min(1,mix+.17f);
        if(next==mix)return;
        mix=next;
        mc.getSoundManager().refreshCategoryVolume(SoundSource.AMBIENT);
        mc.getSoundManager().refreshCategoryVolume(SoundSource.WEATHER);
    }
}
