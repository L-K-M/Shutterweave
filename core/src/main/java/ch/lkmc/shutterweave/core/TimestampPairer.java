package ch.lkmc.shutterweave.core;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Serial-owner exact sensor-timestamp join. Times for expiry are app monotonic times. */
public final class TimestampPairer<I, R> {
    public interface Listener<I, R> {
        void matched(long timestamp, I image, R result);
        void discardedImage(I image, String reason);
        void discardedResult(R result, String reason);
    }
    private static final class Entry<T> {
        final T value; final long received;
        Entry(T value, long received) { this.value = value; this.received = received; }
    }
    private final int maxEntries;
    private final long maxAge;
    private final Listener<I, R> listener;
    private final Map<Long, Entry<I>> images = new LinkedHashMap<>();
    private final Map<Long, Entry<R>> results = new LinkedHashMap<>();
    private final Map<Long, Long> completed = new LinkedHashMap<>();
    private long generation;
    public TimestampPairer(long generation, int maxEntries, long maxAge, Listener<I, R> listener) {
        if (maxEntries <= 0 || maxAge <= 0) throw new IllegalArgumentException();
        this.generation = generation; this.maxEntries = maxEntries; this.maxAge = maxAge; this.listener = Objects.requireNonNull(listener);
    }
    public void image(long gen, long timestamp, long now, I image) {
        Objects.requireNonNull(image);
        if (gen != generation) { listener.discardedImage(image, "stale generation"); return; }
        expire(now);
        if (completed.containsKey(timestamp) || images.containsKey(timestamp)) { listener.discardedImage(image, "duplicate"); return; }
        Entry<R> result = results.remove(timestamp);
        if (result != null) { finish(timestamp, now, image, result.value); return; }
        images.put(timestamp, new Entry<>(image, now)); trimImages();
    }
    public void result(long gen, long timestamp, long now, R result) {
        Objects.requireNonNull(result);
        if (gen != generation) { listener.discardedResult(result, "stale generation"); return; }
        expire(now);
        if (completed.containsKey(timestamp) || results.containsKey(timestamp)) { listener.discardedResult(result, "duplicate"); return; }
        Entry<I> image = images.remove(timestamp);
        if (image != null) { finish(timestamp, now, image.value, result); return; }
        results.put(timestamp, new Entry<>(result, now)); trimResults();
    }
    private void finish(long ts, long now, I image, R result) {
        completed.put(ts, now); while (completed.size() > maxEntries) completed.remove(completed.keySet().iterator().next());
        listener.matched(ts, image, result);
    }
    public void expire(long now) {
        Iterator<Entry<I>> ii = images.values().iterator(); while (ii.hasNext()) { Entry<I> e=ii.next(); if (elapsed(now,e.received)) { ii.remove(); listener.discardedImage(e.value,"expired"); } }
        Iterator<Entry<R>> ri = results.values().iterator(); while (ri.hasNext()) { Entry<R> e=ri.next(); if (elapsed(now,e.received)) { ri.remove(); listener.discardedResult(e.value,"expired"); } }
        completed.entrySet().removeIf(e -> elapsed(now,e.getValue()));
    }
    private boolean elapsed(long now, long then) { return now >= then && now - then >= maxAge; }
    private void trimImages() { while (images.size() > maxEntries) { Long k=images.keySet().iterator().next(); listener.discardedImage(images.remove(k).value,"capacity"); } }
    private void trimResults() { while (results.size() > maxEntries) { Long k=results.keySet().iterator().next(); listener.discardedResult(results.remove(k).value,"capacity"); } }
    /** Retire all pending entries before reusing the owner for another session. */
    public void reset(long nextGeneration) {
        for (Entry<I> e : images.values()) listener.discardedImage(e.value,"reset");
        for (Entry<R> e : results.values()) listener.discardedResult(e.value,"reset");
        images.clear(); results.clear(); completed.clear(); generation=nextGeneration;
    }
    public int pendingImages() { return images.size(); }
    public int pendingResults() { return results.size(); }
}
