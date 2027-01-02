package com.myriad.client.render;

import com.myriad.client.LobbyClient;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MatchScene;
import com.myriad.client.state.RemotePilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.util.Util;

/** The server remains the sole source of the supporting normal. Roll never changes the sight ray. */
public final class InversionView {
    private InversionView() {}
    private static long last;
    private static float roll;

    public static void clear() {
        last=0;
        roll=0;
    }

    private static Direction surface() {
        Direction up=SkyBattleView.localUp();
        if (up==null || MatchScene.cinematic() || RemotePilot.active() || LobbyClient.reducedMotion()
                || !Minecraft.getInstance().options.getCameraType().isFirstPerson()) return null;
        return up;
    }

    // Dot the support normal into the unrolled camera's left and up. Retain the
    // previous angle when looking along the normal, where the projection is singular.
    static double target(Direction up,float yaw,float pitch,double previous,int mode) {
        if (up==Direction.UP || mode==0) return 0;
        if (up==Direction.DOWN) return mode==1?0:Math.PI;
        double y=Math.toRadians(yaw),p=Math.toRadians(pitch);
        double left=up.getStepX()*Math.cos(y)+up.getStepZ()*Math.sin(y);
        double vertical=(up.getStepZ()*Math.cos(y)-up.getStepX()*Math.sin(y))*Math.sin(p);
        if (left*left+vertical*vertical<.0025) return previous;
        return mode==1 ? left*Math.toRadians(12) : Math.atan2(left,vertical);
    }

    public static float update(float yaw,float pitch) {
        var up=surface();
        if (up==null) {
            if (last!=0) clear();
            return 0;
        }
        int mode=Option.REALM_ROLL.value();
        if (mode==0) {
            clear();
            return 0;
        }
        long now=Util.getMillis();
        double elapsed=last==0 ? 0 : Math.clamp(now-last,0L,50L)*.001;
        last=now;
        double delta=Math.IEEEremainder(target(up,yaw,pitch,roll,mode)-roll,Math.PI*2);
        double limit=elapsed*Math.toRadians(mode==3?540:mode==2?300:90);
        roll=(float)Math.IEEEremainder(roll+Math.clamp(delta,-limit,limit),Math.PI*2);
        return roll;
    }

    public static float inputRoll() {
        return roll!=0 && surface()!=null && Option.REALM_ROLL.on()?roll:0;
    }
}
