package com.myriad.acceptance;

import com.google.gson.JsonObject;
import com.myriad.game.realm.Worldbearer.Pose;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;

/** Local acceptance only. Retains counts, never game objects or packet contents. */
public final class BeastSamples {
    private BeastSamples() {}
    private static final ArrayList<Long> frames=new ArrayList<>();
    private static int drawn,total,peakChunks,peakDisplays,dropped;
    private static long previous,load,peakHeap;
    private static String detail="";

    public static void frame(Pose pose,int available,int visible,long loadNanos) {
        long now=System.nanoTime();
        if (previous!=0) {
            if (frames.size()<8192) frames.add(now-previous);
            else dropped++;
        }
        previous=now;
        detail=pose.fullScale() && !pose.passage()?"FULL":pose.detail().name();
        drawn=visible;
        total=available;
        load=loadNanos;
        var runtime=Runtime.getRuntime();
        peakHeap=Math.max(peakHeap,runtime.totalMemory()-runtime.freeMemory());
        var level=Minecraft.getInstance().level;
        peakChunks=Math.max(peakChunks,level.getChunkSource().getLoadedChunksCount());
        if (frames.size()%16==0) {
            int count=0;
            for (var e:level.entitiesForRendering()) if (e instanceof net.minecraft.world.entity.Display.ItemDisplay) count++;
            peakDisplays=Math.max(peakDisplays,count);
        }
    }

    static JsonObject read(boolean reset) {
        var state=new JsonObject();
        state.addProperty("detail",detail);
        state.addProperty("visible",drawn);
        state.addProperty("total",total);
        state.addProperty("loadNs",load);
        state.addProperty("peakHeap",peakHeap);
        state.addProperty("peakChunks",peakChunks);
        state.addProperty("peakDisplays",peakDisplays);
        state.addProperty("dropped",dropped);
        if (reset) {
            state.add("frames",new com.google.gson.Gson().toJsonTree(frames));
            previous=peakChunks=peakDisplays=dropped=0;
            peakHeap=0;
            frames.clear();
        }
        return state;
    }
}
