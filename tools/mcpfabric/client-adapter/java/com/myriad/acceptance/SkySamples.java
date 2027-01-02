package com.myriad.acceptance;

import com.google.gson.JsonObject;
import com.myriad.client.render.SkyBattleView;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.payload.SkyBattlePayload;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;

/** Client-only observation of a live isolated sky. Never sample a player list or change a match. */
public final class SkySamples {
    private SkySamples() {}
    private static final ArrayList<long[]> frames=new ArrayList<>();
    private static long start,previous;
    private static int dropped;
    private static Settings saved;
    private record Settings(int quality,int flash,int animations,int roll,double volume) {}

    public static void frame(SkyBattlePayload sky,int quality,boolean reduced) {
        if (start==0) return;
        long now=System.nanoTime();
        if (now-start>45_000_000_000L || frames.size()>=8192) { dropped++; return; }
        var mc=Minecraft.getInstance();
        if (previous!=0) frames.add(new long[]{now-previous,sky.tick(),sky.attack(),sky.impact(),
                quality,reduced?1:0,mc.getFrameTimeNs()});
        previous=now;
    }

    static void describe(JsonObject result) {
        var sky=SkyBattleView.current();
        if (sky==null) return;
        var state=new JsonObject();
        state.addProperty("phase",sky.phase().name());
        state.addProperty("tick",sky.tick());
        state.addProperty("action",sky.action().name());
        state.addProperty("west",sky.west());
        state.addProperty("east",sky.east());
        state.addProperty("north",sky.north());
        state.addProperty("health",sky.health());
        state.addProperty("attack",sky.attack());
        state.addProperty("impact",sky.impact());
        result.add("skyBattle",state);
    }

    static JsonObject sample(int quality,int reduced,boolean restore) {
        var result=new JsonObject();
        var volume=Minecraft.getInstance().options.getSoundSourceOptionInstance(SoundSource.MASTER);
        start=0;
        result.add("frames",new com.google.gson.Gson().toJsonTree(frames));
        result.addProperty("dropped",dropped);
        result.addProperty("muted",volume.get()==0);
        frames.clear();
        previous=0;
        dropped=0;
        if (restore && saved!=null) {
            Option.EFFECTS.set(saved.quality);
            Option.FLASH_LIMIT.set(saved.flash);
            Option.ANIMATIONS.set(saved.animations);
            Option.REALM_ROLL.set(saved.roll);
            volume.set(saved.volume);
            saved=null;
        } else if (!restore && quality>=0 && quality<=3 && (reduced==0 || reduced==1)
                && (SkyBattleView.current()!=null || SkyBattleView.localUp()!=null)) {
            if (saved==null) saved=new Settings(Option.EFFECTS.value(),Option.FLASH_LIMIT.value(),
                    Option.ANIMATIONS.value(),Option.REALM_ROLL.value(),volume.get());
            volume.set(0d);
            Option.EFFECTS.set(quality);
            Option.FLASH_LIMIT.set(reduced);
            Option.ANIMATIONS.set(1-reduced);
            if (SkyBattleView.localUp()!=null) Option.REALM_ROLL.set(quality);
            start=System.nanoTime();
        }
        result.addProperty("active",start!=0);
        result.addProperty("restored",saved==null);
        return result;
    }
}
