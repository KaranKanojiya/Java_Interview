package interview.level1_core.exceptions.real_world_problems;

/**
 * ============================================================================
 * #1 TRY-WITH-RESOURCES, SUPPRESSED EXCEPTIONS & "FINALLY ATE MY EXCEPTION"
 * Level: 1 — Core Java · Real-World Exception Handling
 * ============================================================================
 *
 * SCENARIO
 *   A method reads from a DB connection, the read fails, and then close()
 *   also fails. Which exception does the caller see?
 *
 *   OLD STYLE (try/finally):   close() exception REPLACES the real one.
 *                              The root cause (read failed) is LOST.
 *   TRY-WITH-RESOURCES:        the real exception is thrown; the close()
 *                              failure is attached via addSuppressed().
 *
 * RULES TO SAY OUT LOUD
 *   • Resource must implement AutoCloseable (close() throws Exception) or
 *     Closeable (close() throws IOException, must be idempotent).
 *   • Resources close in REVERSE order of declaration, BEFORE catch/finally run.
 *   • Java 9+: you can use an effectively-final variable: try (conn) { ... }
 *   • e.getSuppressed() gives the close() failures.
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "What if both the body and close() throw?"
 * A: "Body's exception wins; close()'s is in getSuppressed(). With manual
 *     try/finally the close() exception would mask the original."
 *
 * Q: "What does `return` in finally do?"
 * A: "It discards ANY exception in flight and overrides the try's return.
 *     Never return (or throw) from finally." (demo: returnInFinallySwallows)
 *
 * Q: "Is the resource closed if the constructor of the 2nd resource throws?"
 * A: "Yes — every resource successfully opened so far is closed." (demo)
 *
 * Q: "When does finally NOT run?" → System.exit(), JVM crash/kill -9,
 *     infinite loop/deadlock in try, daemon thread when JVM exits.
 *
 * Q: "Which order: close() or catch?"
 * A: "close() runs first, then catch, then finally." (demo prints order)
 * ============================================================================
 */
public class TryWithResourcesSuppressed {

    static class Resource implements AutoCloseable {
        private final String name;
        private final boolean failOnClose;

        Resource(String name, boolean failOnClose, boolean failOnOpen) {
            if (failOnOpen) throw new IllegalStateException("open failed: " + name);
            this.name = name;
            this.failOnClose = failOnClose;
            System.out.println("    open  " + name);
        }

        void read() { throw new RuntimeException("read failed on " + name); }

        @Override
        public void close() {
            System.out.println("    close " + name);
            if (failOnClose) throw new IllegalStateException("close failed on " + name);
        }
    }

    static void oldStyle() {
        Resource r = new Resource("conn", true, false);
        try {
            r.read();
        } finally {
            r.close();                 // its exception REPLACES "read failed"
        }
    }

    static void tryWithResources() {
        try (Resource r = new Resource("conn", true, false)) {
            r.read();
        }
    }

    static void closeOrder() {
        try (Resource a = new Resource("A", false, false);
             Resource b = new Resource("B", false, false)) {
            System.out.println("    body");
            throw new RuntimeException("boom");
        } catch (RuntimeException e) {
            System.out.println("    catch " + e.getMessage());
        } finally {
            System.out.println("    finally");
        }
    }

    static void secondResourceFailsToOpen() {
        try (Resource a = new Resource("A", false, false);
             Resource b = new Resource("B", false, true)) {
            System.out.println("    never reached");
        } catch (IllegalStateException e) {
            System.out.println("    caught: " + e.getMessage() + " (A was still closed)");
        }
    }

    @SuppressWarnings("finally")
    static int returnInFinallySwallows() {
        try {
            throw new IllegalStateException("payment failed");
        } finally {
            return -1;                 // exception silently discarded!
        }
    }

    public static void main(String[] args) {
        System.out.println("=== Old try/finally: close() masks the real error ===");
        try { oldStyle(); }
        catch (RuntimeException e) { System.out.println("  caller sees: " + e.getMessage() + "   ← root cause LOST"); }

        System.out.println("\n=== try-with-resources: real error + suppressed ===");
        try { tryWithResources(); }
        catch (RuntimeException e) {
            System.out.println("  caller sees: " + e.getMessage());
            for (Throwable s : e.getSuppressed()) System.out.println("  suppressed : " + s.getMessage());
        }

        System.out.println("\n=== Order: reverse close → catch → finally ===");
        closeOrder();

        System.out.println("\n=== 2nd resource fails to open ===");
        secondResourceFailsToOpen();

        System.out.println("\n=== return in finally swallows exceptions ===");
        System.out.println("  returned " + returnInFinallySwallows() + " — no exception reached the caller!");
    }
}
