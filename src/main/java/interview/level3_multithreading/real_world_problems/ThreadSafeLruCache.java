package interview.level3_multithreading.real_world_problems;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * ============================================================================
 * THREAD-SAFE LRU CACHE — from "wrap it" to lock striping + cache stampede
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * WHY IS LRU HARD TO MAKE CONCURRENT?
 * ───────────────────────────────────
 *   In an LRU cache every GET is a WRITE: it moves the entry to the head of the
 *   recency list. So a ReadWriteLock doesn't help (reads need the write lock).
 *
 * OPTIONS
 * ───────
 *   1) LinkedHashMap(accessOrder=true) + removeEldestEntry + one lock
 *      → correct, simple, serialises all access. Good enough for most apps.
 *   2) SEGMENTED (lock striping): N independent LRU segments chosen by
 *      hash(key) % N → N× less contention; LRU is approximate (per segment).
 *      This is how Guava's cache works internally.
 *   3) Production: Caffeine (Window TinyLFU, lock-free reads via ring
 *      buffers, async eviction). Say "I'd use Caffeine" — then explain 1/2.
 *
 * CACHE STAMPEDE: 1000 threads miss the same key → 1000 DB calls.
 *   Fix: computeIfAbsent-style loading so ONE thread loads and others wait
 *   on the same in-flight Future (implemented in getOrLoad()).
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Collections.synchronizedMap(new LinkedHashMap(..., true))?"
 * A: "Works for single get/put, but compound actions (check-then-put) are
 *     still racy, and iteration needs manual synchronisation."
 *
 * Q: "Can I use ConcurrentHashMap + ConcurrentLinkedDeque?"
 * A: "The two structures update separately, so they drift out of sync under
 *     concurrency (and deque.remove(key) is O(n)). You need one lock around
 *     both, or a design like Caffeine's."
 */
public class ThreadSafeLruCache<K, V> {

    private final Segment<K, V>[] segments;

    @SuppressWarnings("unchecked")
    public ThreadSafeLruCache(int capacity, int concurrencyLevel) {
        segments = new Segment[concurrencyLevel];
        int perSegment = Math.max(1, capacity / concurrencyLevel);
        for (int i = 0; i < concurrencyLevel; i++) segments[i] = new Segment<>(perSegment);
    }

    private Segment<K, V> segmentFor(K key) {
        int h = key.hashCode();
        h ^= (h >>> 16);
        return segments[Math.floorMod(h, segments.length)];
    }

    public V get(K key) { return segmentFor(key).get(key); }

    public void put(K key, V value) { segmentFor(key).put(key, value); }

    public int size() {
        int s = 0;
        for (Segment<K, V> seg : segments) s += seg.size();
        return s;
    }

    /** Stampede-safe: concurrent misses for the same key share one load. */
    private final ConcurrentHashMap<K, CompletableFuture<V>> inFlight = new ConcurrentHashMap<>();

    public V getOrLoad(K key, Function<K, V> loader) {
        V v = get(key);
        if (v != null) return v;
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> existing = inFlight.putIfAbsent(key, mine);
        if (existing != null) return existing.join(); // someone else is loading
        try {
            V cached = get(key); // a loader may have finished between our miss and putIfAbsent
            if (cached != null) {
                mine.complete(cached);
                return cached;
            }
            V loaded = loader.apply(key);
            put(key, loaded);
            mine.complete(loaded);
            return loaded;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inFlight.remove(key);
        }
    }

    static final class Segment<K, V> {
        private final ReentrantLock lock = new ReentrantLock();
        private final LinkedHashMap<K, V> map;

        Segment(int capacity) {
            this.map = new LinkedHashMap<>(16, 0.75f, true) { // accessOrder=true → LRU
                @Override
                protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                    return size() > capacity;
                }
            };
        }

        V get(K k) {
            lock.lock();
            try { return map.get(k); } finally { lock.unlock(); } // get mutates order → needs exclusive lock
        }

        void put(K k, V v) {
            lock.lock();
            try { map.put(k, v); } finally { lock.unlock(); }
        }

        int size() {
            lock.lock();
            try { return map.size(); } finally { lock.unlock(); }
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Thread-Safe LRU Cache ===\n");

        ThreadSafeLruCache<Integer, String> single = new ThreadSafeLruCache<>(3, 1);
        single.put(1, "one"); single.put(2, "two"); single.put(3, "three");
        single.get(1);           // 1 becomes most-recent
        single.put(4, "four");   // evicts 2 (least recently used)
        System.out.println("  LRU eviction: get(2)=" + single.get(2) + ", get(1)=" + single.get(1));

        ThreadSafeLruCache<Integer, Integer> cache = new ThreadSafeLruCache<>(1_000, 16);
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int t = 0; t < 8; t++) {
                pool.submit(() -> {
                    for (int i = 0; i < 100_000; i++) {
                        int k = ThreadLocalRandom.current().nextInt(5_000);
                        if (cache.get(k) == null) cache.put(k, k * k);
                    }
                });
            }
        }
        System.out.println("  after 800k concurrent ops, size=" + cache.size() + " (≤ capacity 1000)");

        ThreadSafeLruCache<String, String> userCache = new ThreadSafeLruCache<>(100, 4);
        java.util.concurrent.atomic.AtomicInteger dbCalls = new java.util.concurrent.atomic.AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 200; i++) {
                pool.submit(() -> {
                    go.await();
                    return userCache.getOrLoad("user:42", k -> {
                        dbCalls.incrementAndGet();
                        LargeFileChunkedUpload.sleepQuietly(100);
                        return "Karan";
                    });
                });
            }
            go.countDown(); // release all 200 at once → stampede
        }
        System.out.println("  stampede: 200 concurrent misses → DB calls = " + dbCalls.get());
    }
}
