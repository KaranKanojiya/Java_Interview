package interview.level3_multithreading.real_world_problems;

import java.util.*;
import java.util.concurrent.*;

/**
 * ============================================================================
 * CONCURRENT WEB CRAWLER — visited set + dynamic task count + depth limit
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * Classic: LeetCode 1242 "Web Crawler Multithreaded".
 *
 * THE TRICKY PARTS
 * ────────────────
 *   1. Visited set must be atomic "check-and-add":
 *        ConcurrentHashMap.newKeySet().add(url) → returns false if present.
 *        (contains() then add() is a race → duplicate crawls.)
 *   2. WHEN ARE WE DONE? Tasks spawn tasks; you don't know the total up front.
 *        → Phaser: register() before submitting a child, arriveAndDeregister()
 *          when a task finishes. Main thread waits for the phase to advance.
 *        (Alternatives: AtomicInteger in-flight counter + CountDownLatch(1),
 *         or ForkJoin RecursiveTask that forks per link.)
 *   3. Politeness: per-host Semaphore / rate limiter, robots.txt, depth limit.
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Why not CountDownLatch?"
 * A: "Its count is fixed at construction. Here the number of pages is
 *     discovered at runtime. Phaser supports dynamic registration."
 *
 * Q: "Why not just awaitTermination() on the pool?"
 * A: "You can't shutdown() while tasks are still submitting new tasks —
 *     you'd get RejectedExecutionException. You need to know 'zero tasks in
 *     flight' first."
 *
 * Q: "Scale to 1B pages?"
 * A: "Distributed: URL frontier in Kafka/SQS partitioned by host, visited set
 *     in a Bloom filter / Redis, workers horizontally scaled, content in S3."
 */
public class ConcurrentWebCrawler {

    private static final Map<String, List<String>> WEB = Map.of(
            "http://site.com/",        List.of("http://site.com/a", "http://site.com/b", "http://other.com/x"),
            "http://site.com/a",       List.of("http://site.com/a/1", "http://site.com/a/2", "http://site.com/"),
            "http://site.com/b",       List.of("http://site.com/b/1", "http://site.com/a"),
            "http://site.com/a/1",     List.of("http://site.com/a/1/deep"),
            "http://site.com/a/2",     List.of("http://site.com/b"),
            "http://site.com/b/1",     List.of(),
            "http://site.com/a/1/deep", List.of("http://site.com/a/1/deep/deeper"));

    private final Set<String> visited = ConcurrentHashMap.newKeySet();
    private final ExecutorService pool;
    private final Phaser phaser = new Phaser(1); // 1 = main thread
    private final String host;
    private final int maxDepth;

    ConcurrentWebCrawler(ExecutorService pool, String host, int maxDepth) {
        this.pool = pool;
        this.host = host;
        this.maxDepth = maxDepth;
    }

    Set<String> crawl(String start) {
        submit(start, 0);
        phaser.arriveAndAwaitAdvance(); // wait until every registered task has arrived
        return visited;
    }

    private void submit(String url, int depth) {
        if (depth > maxDepth || !url.startsWith(host) || !visited.add(url)) return; // atomic check-and-add
        phaser.register();
        pool.execute(() -> {
            try {
                System.out.printf("  [%s] depth=%d %s%n", Thread.currentThread().getName(), depth, url);
                for (String link : fetchLinks(url)) submit(link, depth + 1);
            } finally {
                phaser.arriveAndDeregister();
            }
        });
    }

    private static List<String> fetchLinks(String url) {
        LargeFileChunkedUpload.sleepQuietly(50); // network latency
        return WEB.getOrDefault(url, List.of());
    }

    public static void main(String[] args) {
        System.out.println("=== Concurrent Web Crawler ===\n");
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            Set<String> result = new ConcurrentWebCrawler(pool, "http://site.com", 3).crawl("http://site.com/");
            System.out.println("\n  crawled " + result.size() + " pages (other.com skipped, depth>3 skipped):");
            new TreeSet<>(result).forEach(u -> System.out.println("    " + u));
        }
    }
}
