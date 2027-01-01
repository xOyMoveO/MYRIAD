package com.myriad.network;

import com.myriad.game.realm.worlds.RealmScene.Hint;
import com.myriad.network.payload.RealmFramePayload;
import com.myriad.network.payload.RealmFramePayload.*;
import com.myriad.network.payload.SkyBattlePayload;
import java.util.UUID;

/** UI-independent receiver. The watermark survives expiry and teardown, including a missed full frame. */
public final class RealmReceiver {
    public enum Result { APPLIED, STALE, NEED_FULL, HIDDEN }
    private Scope scope;
    private long sequence,tick,received;
    private boolean closed;
    private SkyBattlePayload sky;
    private Hint hint;
    private Transit transit;
    private com.myriad.game.realm.RealmGate.Window window;
    public com.myriad.game.realm.RealmGate.Window window() { return window; }
    private com.myriad.game.realm.Worldbearer.Pose beast;
    public com.myriad.game.realm.Worldbearer.Pose beast() { return beast; }
    private net.minecraft.core.Direction up;
    public net.minecraft.core.Direction up() { return up; }
    private com.myriad.game.realm.TideBasin.View water;
    public com.myriad.game.realm.TideBasin.View water() { return water; }

    public Scope scope() { return scope; }
    public long sequence() { return sequence; }
    public long tick() { return tick; }
    public long received() { return received; }
    public SkyBattlePayload sky() { return sky; }
    public Hint hint() { return hint; }
    public Transit transit() { return transit; }

    public void hide() { sky=null; hint=null; transit=null; water=null; window=null; up=null; beast=null; }

    public boolean fresh(long now) {
        if (now<received || now-received>12) hide();
        else if (now-received>4) window=null;
        return sky!=null || hint!=null;
    }

    public Result accept(RealmFramePayload p,UUID viewer,String dimension,long version,long now) {
        var next=p.scope();
        if (!next.viewer().equals(viewer) || !next.dimension().equals(dimension) || next.version()!=version)
            return Result.STALE;
        if (scope!=null && next.view()<scope.view()) return Result.STALE;
        if (scope==null || next.view()>scope.view()) {
            hide();
            scope=next;
            sequence=0;
            tick=-1;
            closed=false;
        }
        if (closed || !next.equals(scope) || p.sequence()<=sequence || p.tick()<tick) return Result.STALE;
        boolean contiguous=p.sequence()==sequence+1 && fresh(now);
        sequence=p.sequence();
        tick=p.tick();
        if (p.kind()==Kind.CLEAR || p.kind()==Kind.HIDE) {
            hide();
            closed=p.kind()==Kind.CLEAR;
            return Result.HIDDEN;
        }
        if (p.kind()==Kind.CLOCK) {
            if (!contiguous || p.transit()!=null && (sky==null || sky.cherry())
                    || p.beast()!=null && (hint==null || !hint.key().startsWith("colossus."))
                    || p.up()!=null && (hint==null || !hint.key().startsWith("inversion."))
                    || p.window()!=null && (hint==null || !hint.key().equals("gate.beam"))
                    || p.water()!=null && (hint==null || !hint.key().startsWith("whale."))) {
                hide();
                return Result.NEED_FULL;
            }
            if (sky!=null) sky=sky.at(tick,p.progress(),p.impact(),p.remaining());
            else hint=new Hint(hint.key(),hint.point(),p.remaining(),hint.actionable());
        } else {
            sky=p.sky();
            hint=p.hint();
        }
        transit=p.transit();
        water=p.water();
        window=p.window();
        up=p.up();
        beast=p.beast();
        received=now;
        return Result.APPLIED;
    }
}
