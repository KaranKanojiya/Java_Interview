package interview.level1_core.exceptions.real_world_problems;

import java.util.List;
import java.util.concurrent.*;

/**
 * ============================================================================
 * #7 COMPLETABLEFUTURE ERROR HANDLING — exceptionally vs handle vs whenComplete
 * Level: 1 → 3 — Exceptions in async pipelines
 * ============================================================================
 *
 * SCENARIO: checkout = fetchPrice() → applyDiscount() → charge(); some calls fail.
 *
 *   ┌───────────────────────┬──────────────┬────────────────┬───────────────────────────┐
 *   │ Method                │ Runs when    │ Can change     │ Use for                   │
 *   │                       │              │ result?        │                           │
 *   ├───────────────────────┼──────────────┼────────────────┼───────────────────────────┤
 *   │ exceptionally(ex→v)   │ failure only │ YES (recover)  │ fallback value            │
 *   │ handle((v,ex)→v2)     │ always       │ YES            │ map success AND failure   │
 *   │ whenComplete((v,ex))  │ always       │ NO (side-eff.) │ logging/metrics, cleanup  │
 *   │ exceptionallyCompose  │ failure only │ YES (async)    │ fallback = another call   │
 *   │  (Java 12+)           │              │                │ (e.g. secondary region)   │
 *   └───────────────────────┴──────────────┴────────────────┴───────────────────────────┘
 *
 * GOTCHAS (demoed)
 *   • Inside the chain, ex is usually a CompletionException WRAPPING the real
 *     one → unwrap: (ex instanceof CompletionException ce) ? ce.getCause() : ex
 *   • join() throws CompletionException (unchecked); get() throws
 *     ExecutionException (checked). Both wrap the cause.
 *   • A failure SKIPS all following thenApply/thenAccept stages until an
 *     exceptionally/handle stage.
 *   • allOf() fails if ANY fails, but doesn't tell you which — inspect each.
 *   • Exception in a stage with no handler and no join() → silently lost.
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "Does whenComplete swallow the exception?"
 * A: "No — the returned future still completes exceptionally with the same
 *     exception. Only exceptionally/handle can recover."
 *
 * Q: "Timeout fallback?"
 * A: "orTimeout(d) → fails with TimeoutException;
 *     completeOnTimeout(default, d) → succeeds with the default."
 *
 * Q: "Collect partial results from 10 calls where 3 fail?"
 * A: "Attach handle() to EACH future to turn failures into values (Result),
 *     then allOf(...).join() never throws and you map each join()."
 * ============================================================================
 */
public class CompletableFutureErrorHandling {

    static final ExecutorService IO = Executors.newFixedThreadPool(4);

    static Throwable unwrap(Throwable ex) {
        return (ex instanceof CompletionException || ex instanceof ExecutionException) && ex.getCause() != null
                ? ex.getCause() : ex;
    }

    static CompletableFuture<Double> fetchPrice(String sku) {
        return CompletableFuture.supplyAsync(() -> {
            if (sku.startsWith("BAD")) throw new IllegalArgumentException("unknown sku " + sku);
            return 100.0;
        }, IO);
    }

    public static void main(String[] args) throws Exception {
        try {
            System.out.println("=== Failure skips thenApply stages ===");
            String r = fetchPrice("BAD-1")
                    .thenApply(p -> { System.out.println("  never printed"); return p * 0.9; })
                    .thenApply(p -> "charged " + p)
                    .exceptionally(ex -> "fallback: " + unwrap(ex).getMessage())
                    .join();
            System.out.println("  " + r);

            System.out.println("\n=== CompletionException wrapping ===");
            fetchPrice("BAD-2").thenApply(p -> p).exceptionally(ex -> {
                System.out.println("  raw ex   : " + ex.getClass().getSimpleName());
                System.out.println("  unwrapped: " + unwrap(ex).getClass().getSimpleName());
                return 0.0;
            }).join();

            System.out.println("\n=== handle(): map success AND failure ===");
            for (String sku : List.of("SKU-1", "BAD-3")) {
                String out = fetchPrice(sku).handle((p, ex) -> ex == null ? "price=" + p : "error=" + unwrap(ex).getMessage()).join();
                System.out.println("  " + sku + " → " + out);
            }

            System.out.println("\n=== whenComplete(): logs but does NOT recover ===");
            try {
                fetchPrice("BAD-4")
                        .whenComplete((p, ex) -> System.out.println("  [metric] failed=" + (ex != null)))
                        .join();
            } catch (CompletionException e) {
                System.out.println("  still failed at join(): " + unwrap(e).getMessage());
            }

            System.out.println("\n=== join() vs get() ===");
            try { fetchPrice("BAD-5").join(); }
            catch (CompletionException e) { System.out.println("  join → CompletionException (unchecked)"); }
            try { fetchPrice("BAD-6").get(); }
            catch (ExecutionException e) { System.out.println("  get  → ExecutionException (checked)"); }

            System.out.println("\n=== exceptionallyCompose(): fallback to another async call ===");
            System.out.println("  " + fetchPrice("BAD-7")
                    .exceptionallyCompose(ex -> fetchPrice("SKU-from-secondary-region"))
                    .join());

            System.out.println("\n=== Timeouts ===");
            CompletableFuture<Double> slow = CompletableFuture.supplyAsync(() -> { sleep(500); return 1.0; }, IO);
            System.out.println("  completeOnTimeout → " + slow.copy().completeOnTimeout(-1.0, 50, TimeUnit.MILLISECONDS).join());
            try { slow.copy().orTimeout(50, TimeUnit.MILLISECONDS).join(); }
            catch (CompletionException e) { System.out.println("  orTimeout → " + unwrap(e).getClass().getSimpleName()); }

            System.out.println("\n=== allOf with partial failures: turn errors into values first ===");
            List<CompletableFuture<String>> calls = List.of("SKU-1", "BAD-8", "SKU-2", "BAD-9").stream()
                    .map(s -> fetchPrice(s).handle((p, ex) -> ex == null ? s + "=" + p : s + " FAILED(" + unwrap(ex).getMessage() + ")"))
                    .toList();
            CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).join();   // never throws now
            calls.forEach(c -> System.out.println("  " + c.join()));
        } finally {
            IO.shutdownNow();
        }
    }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
