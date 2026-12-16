package interview.level1_core.exceptions.real_world_problems;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * ============================================================================
 * #10 RETRY WITH BACKOFF + @Transactional ROLLBACK RULES
 * Level: 1 → Production — which failures to retry, and what gets rolled back
 * ============================================================================
 *
 * PART A — RETRY
 *   Only retry TRANSIENT failures: timeouts, 503, connection reset, deadlock
 *   victim, optimistic-lock conflict. NEVER retry 400/404/validation/business
 *   errors (they'll fail the same way) — and only retry IDEMPOTENT operations
 *   (or use an idempotency key), otherwise you double-charge.
 *
 *   delay = min(cap, base × 2^attempt) + random jitter
 *   Jitter avoids the "thundering herd" — 1000 clients retrying in lockstep.
 *   Bound the attempts AND the total time. Combine with a circuit breaker
 *   (Resilience4j) so you stop hammering a dead dependency.
 *
 *   Spring: @Retryable(retryFor = TransientException.class, maxAttempts = 4,
 *                      backoff = @Backoff(delay = 100, multiplier = 2, random = true))
 *           + @Recover fallback.  Resilience4j: Retry + CircuitBreaker.
 *
 * PART B — @Transactional ROLLBACK RULES (very common trick question!)
 *   By default Spring rolls back ONLY on RuntimeException and Error.
 *   A CHECKED exception → transaction COMMITS anyway (half-done work saved!).
 *   Fix: @Transactional(rollbackFor = Exception.class)  or throw unchecked.
 *   Other traps:
 *     • catching the exception inside the @Transactional method and not
 *       rethrowing → commit (or "UnexpectedRollbackException: marked
 *       rollback-only" if an inner REQUIRED method already failed)
 *     • self-invocation (this.method()) bypasses the proxy → no transaction
 *     • @Transactional on a private method → ignored
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "Retry inside or outside the transaction?"
 * A: "OUTSIDE — each attempt needs a fresh transaction; retrying inside a
 *     rolled-back/rollback-only TX can't succeed."
 *
 * Q: "How many retries?"
 * A: "Few (3–5) with a time budget smaller than the caller's timeout.
 *     Retries multiply load: 3 layers × 3 retries = 27 calls per user request."
 *
 * Q: "What do you do after the last retry?"
 * A: "Fallback (cached value / default), or fail with a clear 503, or park the
 *     work in a dead-letter queue for later replay. Always emit a metric."
 * ============================================================================
 */
public class RetryAndTransactionRollback {

    // ===================== PART A: retry =====================
    static class TransientException extends RuntimeException {
        TransientException(String m, Throwable c) { super(m, c); }
    }
    static class PermanentException extends RuntimeException {
        PermanentException(String m) { super(m); }
    }

    static final Predicate<Throwable> RETRYABLE = t ->
            t instanceof TransientException || t instanceof SocketTimeoutException
                    || (t.getCause() != null && t.getCause() instanceof IOException);

    static <T> T retry(String op, Supplier<T> call, int maxAttempts, long baseMs, long capMs) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                T result = call.get();
                System.out.println("    " + op + " attempt " + attempt + " ✔");
                return result;
            } catch (RuntimeException e) {
                last = e;
                if (!RETRYABLE.test(e)) {
                    System.out.println("    " + op + " attempt " + attempt + " ✘ " + e.getMessage() + " → NOT retryable, fail now");
                    throw e;
                }
                if (attempt == maxAttempts) break;
                long backoff = Math.min(capMs, baseMs * (1L << (attempt - 1)));
                long delay = backoff / 2 + ThreadLocalRandom.current().nextLong(backoff / 2 + 1);   // "equal jitter"
                System.out.println("    " + op + " attempt " + attempt + " ✘ " + e.getMessage() + " → retry in " + delay + "ms");
                sleep(delay);
            }
        }
        System.out.println("    " + op + " giving up after " + maxAttempts + " attempts → fallback / DLQ / 503");
        throw last;
    }

    static Supplier<String> flaky(int failuresBeforeSuccess) {
        AtomicInteger calls = new AtomicInteger();
        return () -> {
            if (calls.incrementAndGet() <= failuresBeforeSuccess)
                throw new TransientException("timeout", new SocketTimeoutException("read timed out"));
            return "OK";
        };
    }

    // ===================== PART B: rollback rules =====================
    static class InsufficientStockException extends Exception {          // CHECKED
        InsufficientStockException(String m) { super(m); }
    }

    interface TxBody { void run(List<String> db) throws Exception; }

    /** Mimics Spring's default rule: rollback on RuntimeException/Error; commit on checked unless rollbackFor matches. */
    static void transactional(String name, List<String> db, Set<Class<? extends Throwable>> rollbackFor, TxBody body) {
        List<String> snapshot = new ArrayList<>(db);
        try {
            body.run(db);
            System.out.println("    " + name + ": COMMIT  → db=" + db);
        } catch (RuntimeException | Error e) {
            db.clear(); db.addAll(snapshot);
            System.out.println("    " + name + ": ROLLBACK (unchecked " + e.getClass().getSimpleName() + ") → db=" + db);
        } catch (Exception e) {
            boolean rollback = rollbackFor.stream().anyMatch(c -> c.isInstance(e));
            if (rollback) { db.clear(); db.addAll(snapshot); }
            System.out.println("    " + name + ": " + (rollback ? "ROLLBACK" : "COMMIT ⚠") + " (checked "
                    + e.getClass().getSimpleName() + ") → db=" + db);
        }
    }

    static void placeOrder(List<String> db, boolean checked) throws InsufficientStockException {
        db.add("order#1 CREATED");
        db.add("payment#1 CHARGED");
        if (checked) throw new InsufficientStockException("SKU-9 out of stock");
        throw new IllegalStateException("SKU-9 out of stock");
    }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    public static void main(String[] args) {
        System.out.println("=== A) Retry with exponential backoff + jitter ===");
        System.out.println("  transient, recovers on 3rd try:");
        retry("getPrice", flaky(2), 4, 50, 400);

        System.out.println("  transient, never recovers:");
        try { retry("getPrice", flaky(99), 3, 50, 400); }
        catch (TransientException e) { System.out.println("    caller gets: " + e.getMessage()); }

        System.out.println("  permanent (404) → no retries:");
        try { retry("getOrder", () -> { throw new PermanentException("order 42 not found"); }, 4, 50, 400); }
        catch (PermanentException e) { /* handled by caller */ }

        System.out.println("\n=== B) @Transactional rollback rules (simulated) ===");
        transactional("unchecked exception          ", new ArrayList<>(List.of("seed")), Set.of(),
                db -> placeOrder(db, false));
        transactional("checked, default rules       ", new ArrayList<>(List.of("seed")), Set.of(),
                db -> placeOrder(db, true));
        transactional("checked, rollbackFor=Exception", new ArrayList<>(List.of("seed")), Set.of(Exception.class),
                db -> placeOrder(db, true));
        transactional("caught inside, not rethrown  ", new ArrayList<>(List.of("seed")), Set.of(),
                db -> { try { placeOrder(db, false); } catch (IllegalStateException e) { /* swallowed */ } });
    }
}
