package interview.level1_core.exceptions.real_world_problems;

import java.sql.SQLException;
import java.util.Map;

/**
 * ============================================================================
 * #2 EXCEPTION CHAINING, TRANSLATION & A CUSTOM EXCEPTION HIERARCHY
 * Level: 1 — Core Java · Real-World Exception Handling
 * ============================================================================
 *
 * SCENARIO (layered app)
 *   Controller → OrderService → OrderRepository → JDBC (throws SQLException)
 *
 *   BUG: repository does  catch (SQLException e) { throw new RuntimeException("DB error"); }
 *        → the cause is dropped; production log shows "DB error" with no
 *          SQL state, no stack trace of the real failure. Hours of debugging.
 *
 *   FIX: TRANSLATE + CHAIN:  throw new DataAccessException("load order " + id, e);
 *        → each layer speaks its own vocabulary, root cause preserved
 *          ("Caused by: java.sql.SQLException ...").
 *
 * CUSTOM HIERARCHY (what senior candidates describe)
 *
 *   AppException (unchecked, has ErrorCode)
 *   ├── BusinessException      → client's fault, 4xx, don't retry, log WARN
 *   │   ├── OrderNotFoundException      (404)
 *   │   └── InsufficientFundsException  (422)
 *   └── TechnicalException     → our fault, 5xx, maybe retry, log ERROR
 *       └── DataAccessException (503, retryable)
 *
 * CHECKED vs UNCHECKED — the design answer
 *   • Checked: caller can REASONABLY recover and must be forced to think
 *     about it (e.g. file not found → ask for another path).
 *   • Unchecked: programming errors or failures the immediate caller can't fix
 *     (DB down). Modern frameworks (Spring, JPA) use unchecked almost everywhere,
 *     because checked exceptions leak through every layer and break lambdas.
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "Multi-catch: catch (IOException | SQLException e) — restrictions?"
 * A: "Types must not be subclasses of each other, and e is effectively final."
 *
 * Q: "Precise rethrow?"
 * A: "catch (Exception e) { log; throw e; } — since Java 7 the compiler knows
 *     only the checked types the try can throw, so the method can declare
 *     those exact types instead of `throws Exception`." (demo: preciseRethrow)
 *
 * Q: "Overriding rules?"
 * A: "An overriding method may throw FEWER or NARROWER checked exceptions,
 *     never broader/new ones (Liskov). Unchecked: anything."
 *
 * Q: "What should a custom exception contain?"
 * A: "Message with context (ids, not PII), the cause, an error code for
 *     clients/metrics, constructors (msg) and (msg, cause). Usually unchecked.
 *     Make it serializable-friendly (fields are simple values)."
 * ============================================================================
 */
public class ExceptionChainingAndTranslation {

    enum ErrorCode { ORDER_NOT_FOUND, INSUFFICIENT_FUNDS, DB_UNAVAILABLE }

    static class AppException extends RuntimeException {
        private final ErrorCode code;
        AppException(ErrorCode code, String msg, Throwable cause) { super(msg, cause); this.code = code; }
        ErrorCode code() { return code; }
    }
    static class BusinessException extends AppException {
        BusinessException(ErrorCode c, String m) { super(c, m, null); }
    }
    static class TechnicalException extends AppException {
        TechnicalException(ErrorCode c, String m, Throwable cause) { super(c, m, cause); }
    }
    static class OrderNotFoundException extends BusinessException {
        OrderNotFoundException(long id) { super(ErrorCode.ORDER_NOT_FOUND, "Order " + id + " not found"); }
    }
    static class DataAccessException extends TechnicalException {
        DataAccessException(String m, Throwable cause) { super(ErrorCode.DB_UNAVAILABLE, m, cause); }
    }

    // ---- fake JDBC ----
    static String jdbcSelect(long id) throws SQLException {
        if (id == 13) throw new SQLException("Connection refused: db-primary:5432", "08001");
        return Map.of(1L, "Order#1").get(id);
    }

    // BUG: cause dropped
    static String findBuggy(long id) {
        try {
            return jdbcSelect(id);
        } catch (SQLException e) {
            throw new RuntimeException("DB error");
        }
    }

    // FIX: translate + chain
    static String find(long id) {
        try {
            String row = jdbcSelect(id);
            if (row == null) throw new OrderNotFoundException(id);
            return row;
        } catch (SQLException e) {
            throw new DataAccessException("Failed to load order " + id, e);
        }
    }

    // Precise rethrow: compiler knows only SQLException can escape
    static String preciseRethrow(long id) throws SQLException {
        try {
            return jdbcSelect(id);
        } catch (Exception e) {
            System.out.println("    [log] attempt failed: " + e.getMessage());
            throw e;
        }
    }

    static Throwable rootCause(Throwable t) {
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        return t;
    }

    public static void main(String[] args) {
        System.out.println("=== BUG: cause dropped ===");
        try { findBuggy(13); }
        catch (RuntimeException e) { System.out.println("  " + e + " | cause = " + e.getCause()); }

        System.out.println("\n=== FIX: translated + chained ===");
        for (long id : new long[]{1, 2, 13}) {
            try {
                System.out.println("  found " + find(id));
            } catch (BusinessException e) {
                System.out.println("  4xx " + e.code() + ": " + e.getMessage() + "  (WARN, no retry)");
            } catch (TechnicalException e) {
                SQLException sql = (SQLException) rootCause(e);
                System.out.println("  5xx " + e.code() + ": " + e.getMessage()
                        + " | root cause: " + sql.getMessage() + " SQLState=" + sql.getSQLState() + "  (ERROR, retryable)");
            }
        }

        System.out.println("\n=== Precise rethrow ===");
        try { preciseRethrow(13); }
        catch (SQLException e) { System.out.println("  caller catches SQLException, not Exception: " + e.getSQLState()); }

        System.out.println("\n=== Multi-catch ===");
        try {
            if (args.length == 0) throw new IllegalArgumentException("bad arg");
            jdbcSelect(13);
        } catch (IllegalArgumentException | SQLException e) {
            System.out.println("  one handler for both: " + e.getClass().getSimpleName());
        }
    }
}
