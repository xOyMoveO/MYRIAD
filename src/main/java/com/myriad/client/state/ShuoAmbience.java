package com.myriad.client.state;

import com.myriad.client.ClientDataHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;

/** Only the local Silent Line or Independent Time attenuates ambience. Gain is local and never mutates audio settings. */
public final class ShuoAmbience {
    private static volatile float mix=1;
    private ShuoAmbience(){}
    public static float gain(SoundSource source) {
        return source==SoundSource.AMBIENT || source==SoundSource.WEATHER ? mix : 1;
    }
    /** Only a nearby, visible enemy can identify an action sound. Never attenuate an
     * ambiguous source, the listener's own footsteps, UI, or a clock cue. */
    public static float actionGain(net.minecraft.client.resources.sounds.SoundInstance sound) {
        if (mix >= 1 || sound.isRelative() || sound.getSource() != SoundSource.PLAYERS) return 1;
        var mc = Minecraft.getInstance();
        if (!mc.isSameThread() || mc.level == null || mc.player == null || mc.player.isSpectator()
                || !ClientDataHolder.modEnabled() || !"keheng".equals(ClientDataHolder.characterId())
                || ClientDataHolder.buffTicks("g1_keheng_field") <= 0) return 1;
        var id = sound.getIdentifier();
        if ("myriad".equals(id.getNamespace()) && id.getPath().startsWith("keheng_")) return 1;
        var pos = new net.minecraft.world.phys.Vec3(sound.getX(), sound.getY(), sound.getZ());
        if (mc.player.getBoundingBox().distanceToSqr(pos) < 1) return 1;
        boolean enemy = false;
        for (var actor : mc.level.players()) {
            if (actor == mc.player || actor.getBoundingBox().distanceToSqr(pos) > .64) continue;
            var entry = com.myriad.client.render.EnemyHealthBars.visible(actor);
            if (entry == null) continue;
            if (entry.ally()) return 1;
            enemy = true;
        }
        return enemy ? Math.max(.55f, mix) : 1;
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
