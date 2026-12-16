package interview.level1_core.exceptions.real_world_problems;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/**
 * ============================================================================
 * #9 GLOBAL EXCEPTION HANDLER — Spring @RestControllerAdvice, simulated
 * Level: 1 → Production — mapping exceptions to HTTP responses
 * ============================================================================
 *
 * SCENARIO
 *   REST API. Controllers should NOT have try/catch everywhere. Exceptions
 *   bubble up to ONE place that maps them to status code + error body, logs
 *   once at the right level, and never leaks internals (stack traces, SQL).
 *
 * REAL SPRING CODE (this file simulates it in plain Java)
 *
 *   @RestControllerAdvice
 *   class GlobalExceptionHandler {
 *     @ExceptionHandler(OrderNotFoundException.class)
 *     ResponseEntity<ApiError> notFound(OrderNotFoundException e, HttpServletRequest req) {
 *       return ResponseEntity.status(404).body(ApiError.of("ORDER_NOT_FOUND", e.getMessage(), req));
 *     }
 *     @ExceptionHandler(MethodArgumentNotValidException.class)   // @Valid failures → 400 + field errors
 *     ...
 *     @ExceptionHandler(Exception.class)                         // last resort → 500, generic message
 *     ResponseEntity<ApiError> fallback(Exception e) { log.error("unhandled", e); ... }
 *   }
 *   Spring 6 / Boot 3: return ProblemDetail (RFC 7807 / 9457) instead of a custom body.
 *
 * MAPPING TABLE
 *   ┌──────────────────────────────┬────────┬───────┬──────────────────────────────┐
 *   │ Exception                    │ Status │ Log   │ Client message               │
 *   ├──────────────────────────────┼────────┼───────┼──────────────────────────────┤
 *   │ Validation (bad input)       │ 400    │ DEBUG │ field-level details          │
 *   │ Not authenticated / allowed  │ 401/403│ WARN  │ generic                      │
 *   │ Not found                    │ 404    │ INFO  │ "Order 42 not found"         │
 *   │ Business rule (conflict)     │ 409/422│ WARN  │ specific, actionable         │
 *   │ Downstream unavailable       │ 503    │ ERROR │ "try again later" + Retry-After │
 *   │ Anything else (bug)          │ 500    │ ERROR │ generic + traceId ONLY       │
 *   └──────────────────────────────┴────────┴───────┴──────────────────────────────┘
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "How does Spring pick the handler when several match?"
 * A: "Most specific exception type wins (closest in the class hierarchy) —
 *     same idea as catch-block ordering. Simulated by walking superclasses."
 *
 * Q: "Why include a traceId?"
 * A: "The client gets a safe generic message; support searches logs by
 *     traceId (MDC / Micrometer Tracing) to find the full stack trace."
 *
 * Q: "Exceptions thrown in a Filter (before the DispatcherServlet)?"
 * A: "@ControllerAdvice doesn't see them — handle in the filter or via
 *     an ErrorController / HandlerExceptionResolver."
 *
 * Q: "Same for messaging (Kafka listener)?"
 * A: "DefaultErrorHandler with backoff + DeadLetterPublishingRecoverer;
 *     mark non-retryable exceptions with addNotRetryableExceptions(...)."
 * ============================================================================
 */
public class GlobalExceptionHandlerSimulation {

    // ---- domain exceptions ----
    static class ValidationException extends RuntimeException {
        final Map<String, String> fieldErrors;
        ValidationException(Map<String, String> f) { super("Validation failed"); fieldErrors = f; }
    }
    static class NotFoundException extends RuntimeException { NotFoundException(String m) { super(m); } }
    static class OrderNotFoundException extends NotFoundException { OrderNotFoundException(long id) { super("Order " + id + " not found"); } }
    static class BusinessRuleException extends RuntimeException { BusinessRuleException(String m) { super(m); } }
    static class DownstreamUnavailableException extends RuntimeException {
        DownstreamUnavailableException(String m, Throwable c) { super(m, c); }
    }

    record ApiError(Instant timestamp, int status, String code, String message, String path,
                    String traceId, Map<String, String> details) {}

    interface Handler { ApiError handle(RuntimeException e, String path, String traceId); }

    // ---- the "advice": most-specific type wins ----
    static final Map<Class<? extends RuntimeException>, Handler> HANDLERS = new LinkedHashMap<>();
    static {
        HANDLERS.put(ValidationException.class, (e, p, t) -> {
            log("DEBUG", t, e, false);
            return new ApiError(Instant.now(), 400, "VALIDATION_FAILED", e.getMessage(), p, t, ((ValidationException) e).fieldErrors);
        });
        HANDLERS.put(NotFoundException.class, (e, p, t) -> {
            log("INFO", t, e, false);
            return new ApiError(Instant.now(), 404, "NOT_FOUND", e.getMessage(), p, t, Map.of());
        });
        HANDLERS.put(OrderNotFoundException.class, (e, p, t) -> {
            log("INFO", t, e, false);
            return new ApiError(Instant.now(), 404, "ORDER_NOT_FOUND", e.getMessage(), p, t, Map.of());
        });
        HANDLERS.put(BusinessRuleException.class, (e, p, t) -> {
            log("WARN", t, e, false);
            return new ApiError(Instant.now(), 422, "BUSINESS_RULE", e.getMessage(), p, t, Map.of());
        });
        HANDLERS.put(DownstreamUnavailableException.class, (e, p, t) -> {
            log("ERROR", t, e, true);
            return new ApiError(Instant.now(), 503, "UPSTREAM_UNAVAILABLE", "Service temporarily unavailable, retry later", p, t,
                    Map.of("Retry-After", "5"));
        });
        HANDLERS.put(RuntimeException.class, (e, p, t) -> {
            log("ERROR", t, e, true);
            return new ApiError(Instant.now(), 500, "INTERNAL_ERROR", "Unexpected error. Reference: " + t, p, t, Map.of());
        });
    }

    static Handler resolve(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            Handler h = HANDLERS.get(c);
            if (h != null) return h;
        }
        throw new IllegalStateException("no handler");
    }

    static void log(String level, String traceId, Throwable e, boolean withStack) {
        System.out.println("    [" + level + "] traceId=" + traceId + " " + e.getClass().getSimpleName() + ": " + e.getMessage()
                + (withStack ? (e.getCause() != null ? " | cause: " + e.getCause() : " | +stacktrace") : ""));
    }

    // ---- the "DispatcherServlet": one try/catch for ALL controllers ----
    static Object dispatch(String path, Supplier<Object> controller) {
        String traceId = UUID.randomUUID().toString().substring(0, 8);
        try {
            return controller.get();
        } catch (RuntimeException e) {
            return resolve(e.getClass()).handle(e, path, traceId);
        }
    }

    // ---- controllers: no try/catch ----
    static Object getOrder(long id) {
        if (id == 42) throw new OrderNotFoundException(id);
        if (id == 500) throw new NullPointerException("bug: customer was null");
        if (id == 503) throw new DownstreamUnavailableException("inventory-service timed out",
                new java.net.SocketTimeoutException("Read timed out after 2000ms"));
        return "Order#" + id;
    }

    static Object createOrder(String email, int qty) {
        Map<String, String> errors = new TreeMap<>();
        if (!email.contains("@")) errors.put("email", "must be a valid email");
        if (qty <= 0) errors.put("quantity", "must be > 0");
        if (!errors.isEmpty()) throw new ValidationException(errors);
        if (qty > 100) throw new BusinessRuleException("Max 100 units per order");
        return "created";
    }

    public static void main(String[] args) {
        List<Map.Entry<String, Supplier<Object>>> calls = List.of(
                Map.entry("GET /orders/1", () -> getOrder(1)),
                Map.entry("GET /orders/42", () -> getOrder(42)),
                Map.entry("POST /orders", () -> createOrder("bad-email", 0)),
                Map.entry("POST /orders", () -> createOrder("a@b.com", 500)),
                Map.entry("GET /orders/503", () -> getOrder(503)),
                Map.entry("GET /orders/500", () -> getOrder(500)));

        for (var call : calls) {
            System.out.println(call.getKey());
            Object resp = dispatch(call.getKey(), call.getValue());
            if (resp instanceof ApiError e)
                System.out.println("  → " + e.status() + " " + e.code() + " \"" + e.message() + "\""
                        + (e.details().isEmpty() ? "" : " " + e.details()));
            else
                System.out.println("  → 200 " + resp);
        }
    }
}
