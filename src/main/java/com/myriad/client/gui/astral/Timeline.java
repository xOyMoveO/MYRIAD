package com.myriad.client.gui.astral;

import java.util.ArrayDeque;
import java.util.function.LongSupplier;

/** A screen owns its decorative timeline. Match phases never depend on it. */
public final class Timeline implements AutoCloseable {
    private record Cue(long at,Runnable action) {}
    private final ArrayDeque<Cue> events=new ArrayDeque<>();
    private final LongSupplier clock;
    private final long start;
    private final int duration;
    private boolean closed;
    public Timeline(int ms) { this(ms,()->System.nanoTime()/1_000_000); }
    public Timeline(int ms,LongSupplier clock) {
        duration=Math.max(1,ms);
        this.clock=clock;
        start=clock.getAsLong();
    }
    public Timeline at(int ms,Runnable action) {
        if (closed || ms<0 || ms>duration || !events.isEmpty() && events.getLast().at()>ms)
            throw new IllegalArgumentException("Invalid or out-of-order timeline cue");
        events.addLast(new Cue(ms,action));
        return this;
    }
    public float advance(boolean animate,float speed) {
        if (closed || !animate) { close(); return 1; }
        float elapsed=Math.clamp((clock.getAsLong()-start)*speed,0,duration);
        while (!events.isEmpty() && events.getFirst().at()<=elapsed) events.removeFirst().action().run();
        if(elapsed>=duration) close();
        return closed?1:elapsed/duration;
    }
    public static float ease(float t) { return 1-(1-t)*(1-t)*(1-t); }
    @Override public void close() { closed=true; events.clear(); }
}
