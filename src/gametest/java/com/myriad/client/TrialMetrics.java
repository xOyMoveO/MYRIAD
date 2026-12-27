package com.myriad.client;

import com.myriad.Myriad;
import java.util.Arrays;

/** Fixed-memory, thread-confined samples. Only read after the integrated server stops. */
public final class TrialMetrics {
    public static final boolean ENABLED="1".equals(System.getenv("MYRIAD_TRIAL_METRICS"));
    public static final TrialMetrics LESSON=new TrialMetrics(), HUD=new TrialMetrics();
    private final long[] samples=new long[4096];
    private int count;
    private long start;

    public void start() { start=System.nanoTime(); }
    public void end() {
        if (count<samples.length) samples[count++]=System.nanoTime()-start;
    }
    void report(String label) {
        if (!ENABLED) return;
        if (count==0) throw new AssertionError("No trial samples for "+label);
        var sorted=Arrays.copyOf(samples,count);
        Arrays.sort(sorted);
        Myriad.LOGGER.info("[trial-cost] {} samples={} mean_us={} p95_us={}",label,count,
                Arrays.stream(sorted).average().orElseThrow()/1000.,sorted[(count-1)*95/100]/1000.);
        count=0;
    }
}
