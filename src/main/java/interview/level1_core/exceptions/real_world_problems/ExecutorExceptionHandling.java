package interview.level1_core.exceptions.real_world_problems;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ============================================================================
 * #6 EXCEPTIONS IN EXECUTORS — where did my exception go?
 * Level: 1 → 3 — Exceptions meet multithreading
 * ============================================================================
 *
 * THE 4 SILENT KILLERS (all demoed)
 *   1) submit() + never calling get()  → exception is stored in the Future
 *      and NEVER printed. The task "just didn't happen".
 *   2) execute()                       → exception goes to the thread's
 *      UncaughtExceptionHandler (default: prints to stderr) and the pool
 *      thread DIES (the pool replaces it).
 *   3) scheduleAtFixedRate()           → ONE exception and the task is
 *      silently CANCELLED FOREVER. Classic prod incident: "the cache
 *      refresher stopped 3 days ago".
 *   4) invokeAll()                     → never throws for task failures;
 *      you must call get() on EACH future.
 *
 * FIXES
 *   • Always get() (or join) your futures, and unwrap ExecutionException.getCause().
 *   • Wrap task bodies: try { work } catch (Exception e) { log; } — mandatory
 *     for scheduled tasks.
 *   • Install an UncaughtExceptionHandler via a ThreadFactory (for execute()).
 *   • Override ThreadPoolExecutor.afterExecute(r, t) to log centrally —
 *     note t is null for submit(); you must inspect the Future.
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "Future.get() throws what?"
 * A: "ExecutionException (task threw; real one is getCause()),
 *     InterruptedException (caller interrupted), CancellationException,
 *     TimeoutException (get with timeout)."
 *
 * Q: "Why does a scheduled task stop?"
 * A: "The JavaDoc: 'If any execution of the task encounters an exception,
 *     subsequent executions are suppressed.' The ScheduledFuture completes
 *     exceptionally and nobody looks at it."
 *
 * Q: "Thread.setDefaultUncaughtExceptionHandler — good idea?"
 * A: "Yes as a JVM-wide safety net that logs + emits a metric; but don't
 *     rely on it for business handling."
 *
 * Q: "Spring @Async void methods?"
 * A: "Same as execute(): exceptions go to AsyncUncaughtExceptionHandler.
 *     Return CompletableFuture if the caller needs the error."
 * ============================================================================
 */
public class ExecutorExceptionHandling {

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    static class LoggingPool extends ThreadPoolExecutor {
        LoggingPool(int n) {
            super(n, n, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(100), r -> {
                Thread t = new Thread(r, "logging-pool");
                t.setUncaughtExceptionHandler((th, ex) -> { /* already logged in afterExecute */ });
                return t;
            });
        }

        @Override
        protected void afterExecute(Runnable r, Throwable t) {
            super.afterExecute(r, t);
            if (t == null && r instanceof Future<?> f && f.isDone()) {
                try { f.get(); }
                catch (ExecutionException e) { t = e.getCause(); }
                catch (CancellationException e) { t = e; }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            if (t != null) System.out.println("  [afterExecute] central log: " + t);
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== 1) submit() without get(): swallowed ===");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        pool.submit(() -> { throw new IllegalStateException("invoice not generated"); });
        sleep(100);
        System.out.println("  (nothing printed — the error sits inside an unread Future)");

        System.out.println("\n=== 1b) get() + unwrap ExecutionException ===");
        Future<Integer> f = pool.submit(() -> { if (true) throw new IllegalStateException("invoice not generated"); return 1; });
        try {
            f.get(1, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            System.out.println("  " + e.getClass().getSimpleName() + " → real cause: " + e.getCause());
        }

        System.out.println("\n=== 2) execute() + UncaughtExceptionHandler via ThreadFactory ===");
        ThreadFactory tf = r -> {
            Thread t = new Thread(r, "worker");
            t.setUncaughtExceptionHandler((th, ex) ->
                    System.out.println("  [UEH] " + th.getName() + " died: " + ex.getMessage()));
            return t;
        };
        ExecutorService ex2 = Executors.newSingleThreadExecutor(tf);
        ex2.execute(() -> { throw new IllegalStateException("email send failed"); });
        sleep(100);
        ex2.shutdown();

        System.out.println("\n=== 3) scheduleAtFixedRate stops forever after one exception ===");
        ScheduledExecutorService ses = Executors.newScheduledThreadPool(1);
        AtomicInteger buggyRuns = new AtomicInteger(), safeRuns = new AtomicInteger();
        ScheduledFuture<?> buggy = ses.scheduleAtFixedRate(() -> {
            if (buggyRuns.incrementAndGet() == 2) throw new RuntimeException("refresh failed once");
        }, 0, 20, TimeUnit.MILLISECONDS);
        ses.scheduleAtFixedRate(() -> {
            try {
                if (safeRuns.incrementAndGet() == 2) throw new RuntimeException("refresh failed once");
            } catch (RuntimeException e) {
                // log + metric, keep the schedule alive
            }
        }, 0, 20, TimeUnit.MILLISECONDS);
        sleep(200);
        System.out.println("  buggy task runs: " + buggyRuns.get() + " (stopped!) isDone=" + buggy.isDone());
        System.out.println("  safe  task runs: " + safeRuns.get() + " (still running)");
        ses.shutdownNow();

        System.out.println("\n=== 4) invokeAll: check every future ===");
        List<Callable<String>> tasks = List.of(() -> "A ok", () -> { throw new IllegalStateException("B failed"); }, () -> "C ok");
        List<String> ok = new ArrayList<>(), failed = new ArrayList<>();
        for (Future<String> fut : pool.invokeAll(tasks)) {
            try { ok.add(fut.get()); }
            catch (ExecutionException e) { failed.add(e.getCause().getMessage()); }
        }
        System.out.println("  ok=" + ok + " failed=" + failed);
        pool.shutdown();

        System.out.println("\n=== 5) afterExecute: one central place to log ===");
        LoggingPool lp = new LoggingPool(1);
        lp.execute(() -> { throw new IllegalArgumentException("from execute()"); });
        lp.submit(() -> { throw new IllegalArgumentException("from submit()"); });
        sleep(150);
        lp.shutdown();
        lp.awaitTermination(1, TimeUnit.SECONDS);
    }
}
