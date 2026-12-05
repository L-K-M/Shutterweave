package ch.lkmc.shutterweave.diagnostics;

import android.os.Debug;
import android.os.SystemClock;

/** Periodic process samples; maxima are observed values, not an allocation profiler. */
public final class ResourceSampler implements AutoCloseable {
    private final long start=SystemClock.elapsedRealtimeNanos();
    private volatile boolean running=true;
    private volatile long maxJavaBytes, maxPssKb;
    private final Thread thread;
    public ResourceSampler() {
        sample();
        thread=new Thread(() -> { while(running) { try { Thread.sleep(100); } catch(InterruptedException e) { break; } sample(); } },"resource-sampler");
        thread.start();
    }
    private void sample() {
        Runtime r=Runtime.getRuntime(); maxJavaBytes=Math.max(maxJavaBytes,r.totalMemory()-r.freeMemory());
        maxPssKb=Math.max(maxPssKb,Debug.getPss());
    }
    @Override public void close() {
        running=false; thread.interrupt();
        try { thread.join(1000); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        sample();
    }
    public long elapsedNs() { return SystemClock.elapsedRealtimeNanos()-start; }
    public long maxJavaBytes() { return maxJavaBytes; }
    public long maxPssKb() { return maxPssKb; }
}
