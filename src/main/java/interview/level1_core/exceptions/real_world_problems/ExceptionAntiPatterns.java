package interview.level1_core.exceptions.real_world_problems;

import java.util.ArrayList;
import java.util.List;

/**
 * ============================================================================
 * #3 EXCEPTION ANTI-PATTERNS & JVM-LEVEL SURPRISES
 * Level: 1 — Core Java · Real-World Exception Handling
 * ============================================================================
 *
 * ANTI-PATTERNS (spot them in code review — common interview "what's wrong?")
 *   1) Swallowing:          catch (Exception e) {}           → silent data loss
 *   2) Log AND rethrow:     log.error(e); throw e;           → same error logged
 *                           N times across layers; log once at the boundary
 *   3) catch (Throwable)    → also catches OutOfMemoryError, StackOverflowError,
 *                           ThreadDeath… you can't recover from those
 *   4) Exceptions for control flow (e.g. parseInt in a loop to test "is number")
 *                           → creating a stack trace is EXPENSIVE (demo)
 *   5) Losing the cause:    new X(e.getMessage()) instead of new X(msg, e)
 *   6) Generic messages:    "Error occurred" — include ids/state (not PII)
 *   7) e.printStackTrace()  → goes to stderr, not your log pipeline
 *
 * JVM SURPRISES (demos below)
 *   • ExceptionInInitializerError: static init fails → class is marked
 *     UNUSABLE; every later access throws NoClassDefFoundError (confusing in prod!).
 *   • StackOverflowError IS catchable (it's an Error, not a crash) — but only
 *     catch it at a boundary, e.g. a recursive-descent parser on user input.
 *   • NPE helpful messages (Java 14+): "Cannot invoke String.length() because
 *     <local1> is null" — tells you exactly which reference was null.
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "Why are exceptions slow?"
 * A: "fillInStackTrace() walks the whole stack. Throwing is cheap-ish, building
 *     the trace is not. For hot-path 'expected' failures, either avoid exceptions
 *     (return Optional / result) or use the 4-arg constructor with
 *     writableStackTrace=false (demo)."
 *
 * Q: "Should I ever catch OutOfMemoryError?"
 * A: "Only to log/fail fast at the top level. Better: -XX:+HeapDumpOnOutOfMemoryError
 *     and -XX:+ExitOnOutOfMemoryError so the orchestrator restarts the pod."
 *
 * Q: "Where should exceptions be logged?"
 * A: "Once, at the boundary that handles them (controller advice, message
 *     listener, job runner). Inner layers translate/chain, they don't log."
 * ============================================================================
 */
public class ExceptionAntiPatterns {

    // ---------- ExceptionInInitializerError → NoClassDefFoundError ----------
    static class BadConfig {
        static final int PORT = Integer.parseInt(System.getProperty("app.port", "not-a-number"));
    }

    // ---------- cost of stack traces ----------
    static class FastException extends RuntimeException {
        FastException(String m) { super(m, null, false, false); }   // no suppression, no stack trace
    }

    static long time(Runnable r) {
        long t = System.nanoTime();
        r.run();
        return (System.nanoTime() - t) / 1_000_000;
    }

    static volatile Object sink;      // stops the JIT from optimizing the throw away
    static int depth = 0;
    static void recurse() { depth++; recurse(); }

    public static void main(String[] args) {
        System.out.println("=== 1) Swallowing ===");
        List<String> saved = new ArrayList<>();
        for (String row : List.of("ok-1", "bad", "ok-2")) {
            try {
                if (row.equals("bad")) throw new IllegalStateException("constraint violation");
                saved.add(row);
            } catch (Exception e) {
                // swallowed: no log, no metric, no rethrow
            }
        }
        System.out.println("  saved " + saved + " — 'bad' vanished with no trace");

        System.out.println("\n=== ExceptionInInitializerError, then NoClassDefFoundError ===");
        for (int i = 1; i <= 2; i++) {
            try {
                System.out.println(BadConfig.PORT);
            } catch (Throwable t) {
                System.out.println("  access #" + i + ": " + t.getClass().getSimpleName()
                        + (t.getCause() != null ? " caused by " + t.getCause().getClass().getSimpleName() : ""));
            }
        }

        System.out.println("\n=== StackOverflowError is catchable ===");
        try { recurse(); }
        catch (StackOverflowError e) { System.out.println("  caught after depth ≈ " + depth + " (default -Xss)"); }

        System.out.println("\n=== Helpful NPE message (Java 14+) ===");
        try {
            String name = args.length > 99 ? "x" : null;
            System.out.println(name.length());
        } catch (NullPointerException e) {
            System.out.println("  " + e.getMessage());
        }

        System.out.println("\n=== Cost of exceptions as control flow (200k throws) ===");
        int n = 200_000;
        for (int warm = 0; warm < 2; warm++) {          // second round = after JIT warm-up
            long full = time(() -> { for (int i = 0; i < n; i++) try { throw new IllegalStateException("x"); } catch (RuntimeException e) { sink = e; } });
            long fast = time(() -> { for (int i = 0; i < n; i++) try { throw new FastException("x"); } catch (RuntimeException e) { sink = e; } });
            long none = time(() -> { for (int i = 0; i < n; i++) sink = (i >= 0) ? "ok" : null; });
            if (warm == 1)
                System.out.printf("  with stack trace: %d ms | writableStackTrace=false: %d ms | plain if: %d ms%n", full, fast, none);
        }
    }
}
