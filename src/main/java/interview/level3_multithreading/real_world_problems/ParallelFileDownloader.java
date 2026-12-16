package interview.level3_multithreading.real_world_problems;

import java.util.List;
import java.util.concurrent.*;
import java.util.stream.IntStream;

/**
 * ============================================================================
 * PARALLEL DOWNLOADS — CompletableFuture + timeout + fallback + bounded pool
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * PROBLEM: "Download 20 files / call 20 services in parallel. Some are slow,
 *           some fail. Total response must be < 1 s. Return what you have."
 *
 * TOOLKIT
 * ───────
 *   supplyAsync(task, ioPool)   → never use commonPool for blocking I/O
 *                                 (it's sized to cores-1 and shared JVM-wide)
 *   .orTimeout(d, unit)         → completes exceptionally with TimeoutException
 *   .completeOnTimeout(v, d, u) → completes with a default value instead
 *   .exceptionally(ex -> ...)   → fallback / partial result
 *   allOf(...)                  → wait for all;  anyOf(...) → first wins
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Does orTimeout() cancel the underlying download?"
 * A: "No. It only completes the future. The thread keeps running. To really
 *     stop it you need an interruptible client (HttpClient with timeout,
 *     socket timeouts) or Future.cancel(true) on an ExecutorService future."
 *
 * Q: "How many threads for 1000 downloads?"
 * A: "I/O-bound → threads = cores × (1 + wait/compute). Or in Java 21 use
 *     virtual threads (one per download) and cap concurrency with a
 *     Semaphore so you don't overwhelm the remote server."
 *
 * Q: "allOf() returns CompletableFuture<Void> — how do you get results?"
 * A: "allOf(...).thenApply(v -> futures.stream().map(CompletableFuture::join).toList())
 *     — join() won't block because everything is already complete."
 */
public class ParallelFileDownloader {

    record Download(String url, int bytes, String status) {}

    public static void main(String[] args) {
        System.out.println("=== Parallel File Downloader ===\n");
        List<String> urls = IntStream.rangeClosed(1, 12).mapToObj(i -> "https://cdn.example.com/file-" + i).toList();

        Semaphore maxConcurrent = new Semaphore(5); // be polite to the remote host
        long start = System.nanoTime();

        try (ExecutorService io = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<Download>> futures = urls.stream()
                    .map(url -> CompletableFuture.supplyAsync(() -> limited(maxConcurrent, () -> download(url)), io)
                            .orTimeout(600, TimeUnit.MILLISECONDS)
                            .exceptionally(ex -> new Download(url, 0, "FAILED: " + rootCause(ex))))
                    .toList();

            List<Download> results = CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .thenApply(v -> futures.stream().map(CompletableFuture::join).toList())
                    .join();

            results.forEach(d -> System.out.printf("  %-34s %7d bytes  %s%n", d.url(), d.bytes(), d.status()));
            long ok = results.stream().filter(d -> d.status().equals("OK")).count();
            System.out.printf("%n  %d/%d succeeded in %d ms%n", ok, results.size(), (System.nanoTime() - start) / 1_000_000);
        }
    }

    static Download download(String url) {
        int id = Integer.parseInt(url.substring(url.lastIndexOf('-') + 1));
        long latency = (id % 5 == 0) ? 2_000 : 100 + ThreadLocalRandom.current().nextInt(200); // every 5th is slow
        LargeFileChunkedUpload.sleepQuietly(latency);
        if (id % 7 == 0) throw new IllegalStateException("HTTP 503");
        return new Download(url, 10_000 * id, "OK");
    }

    static <T> T limited(Semaphore sem, Callable<T> task) {
        sem.acquireUninterruptibly();
        try {
            return task.call();
        } catch (Exception e) {
            throw new CompletionException(e);
        } finally {
            sem.release();
        }
    }

    private static String rootCause(Throwable ex) {
        while (ex.getCause() != null) ex = ex.getCause();
        return ex instanceof TimeoutException ? "timeout" : ex.getMessage();
    }
}
