# Real-World Exception Handling

Interviewers rarely ask "what is a checked exception?" on its own. They show you code and ask **"where did the error go?"**, **"what does the caller see?"** or **"how would you handle this in production?"**
These 10 scenarios cover the four areas that come up: **Core Java**, **Streams/lambdas**, **Concurrency**, and **Production/Spring**.

Each file shows the **bug first, then the fix**, with runnable output and an **INTERVIEW Q&A / FOLLOW-UPS** section.
The Spring scenarios are **simulated in plain Java** (this repo has no Spring dependency), with the real annotations shown in comments.

```bash
mvn compile
java --enable-preview -cp target/classes interview.level1_core.exceptions.real_world_problems.TryWithResourcesSuppressed
```

Basics (hierarchy, `throw` vs `throws`, catch order, `return` in `finally`) are in the parent folder [`../`](../) and in the main README, Level 1 Q6–Q10.

---

## Problems

### A. Core Java

| # | Scenario | What it shows | Example follow-ups | File |
|---|----------|---------------|-------------------|------|
| 1 | `close()` fails after `read()` fails: which error does the caller see? | old try/finally **loses the root cause**; try-with-resources keeps it and attaches `getSuppressed()`; close order; `return` in `finally` swallows everything | order of close / catch / finally, 2nd resource fails to open, when `finally` doesn't run | [`TryWithResourcesSuppressed`](TryWithResourcesSuppressed.java) |
| 2 | Layered app loses the SQL error | `new RuntimeException("DB error")` drops the cause; **translate + chain**; custom hierarchy `AppException → Business / Technical` with `ErrorCode` | checked vs. unchecked design, multi-catch rules, precise rethrow, overriding rules | [`ExceptionChainingAndTranslation`](ExceptionChainingAndTranslation.java) |
| 3 | Code review: "what's wrong here?" | swallowing, log-and-rethrow, `catch (Throwable)`, exceptions as control flow (**73 ms vs 6 ms** without a stack trace); `ExceptionInInitializerError` → **`NoClassDefFoundError`**; catching `StackOverflowError`; helpful NPE messages | why exceptions are slow, catching OOM, where to log | [`ExceptionAntiPatterns`](ExceptionAntiPatterns.java) |

### B. Streams / lambdas

| # | Scenario | What it shows | Example follow-ups | File |
|---|----------|---------------|-------------------|------|
| 4 | `map(p -> Files.readString(p))` doesn't compile | 4 options: wrap in `UncheckedIOException`, a `unchecked(...)` adapter, `Optional`, and sneaky throw (`@SneakyThrows`) | thrown at the **terminal op** (laziness), `Files.lines` pitfalls, parallel streams, why not `null` | [`CheckedExceptionsInLambdas`](CheckedExceptionsInLambdas.java) |
| 5 | Import 1M lines; some are bad | fail-fast with a line number, skip + count, **errors as values** (`sealed Result<T>` = `Ok \| Err` + pattern matching), error budget (reject if > 25% bad) | why not Optional, line numbers, Kafka poison-pill → DLQ | [`StreamBadRecordHandling`](StreamBadRecordHandling.java) |

### C. Concurrency

| # | Scenario | What it shows | Example follow-ups | File |
|---|----------|---------------|-------------------|------|
| 6 | "Where did my exception go?" in executors | `submit()` without `get()` = **silently swallowed**; unwrapping `ExecutionException`; `UncaughtExceptionHandler`; **`scheduleAtFixedRate` stops forever after one exception**; `invokeAll`; central `afterExecute` | `Future.get()` exceptions, default UEH, Spring `@Async void` | [`ExecutorExceptionHandling`](ExecutorExceptionHandling.java) |
| 7 | Async checkout pipeline with failures | `exceptionally` vs `handle` vs `whenComplete` vs `exceptionallyCompose`; `CompletionException` wrapping; `join()` vs `get()`; timeouts; `allOf` with partial failures | does `whenComplete` swallow?, partial results from 10 calls | [`CompletableFutureErrorHandling`](CompletableFutureErrorHandling.java) |
| 8 | `shutdownNow()` "doesn't work" | swallowed `InterruptedException` → the worker runs **916 ms** to the end vs **0 ms** when handled correctly; restore the flag; CPU loops poll `isInterrupted()`; `cancel(true)` | `interrupted()` vs `isInterrupted()`, non-interruptible blocking I/O | [`InterruptedExceptionHandling`](InterruptedExceptionHandling.java) |

### D. Production / Spring

| # | Scenario | What it shows | Example follow-ups | File |
|---|----------|---------------|-------------------|------|
| 9 | REST API error responses | `@RestControllerAdvice` simulation: **most specific handler wins**; 400/404/422/503/500 mapping; `ApiError` body with field errors; **traceId instead of a stack trace**; log level per type | `ProblemDetail` (RFC 9457), exceptions thrown in a Filter, Kafka `DefaultErrorHandler` | [`GlobalExceptionHandlerSimulation`](GlobalExceptionHandlerSimulation.java) |
| 10 | Retry + transactions | retry **only transient** errors, exponential backoff + jitter, no retries for 404; **`@Transactional` COMMITS on checked exceptions by default** (order + payment saved!); `rollbackFor`; swallowed exception → commit | retry inside or outside the TX?, how many retries, what after the last retry, self-invocation | [`RetryAndTransactionRollback`](RetryAndTransactionRollback.java) |

**Suggested practice order:** #1 → #2 → #6 → #7 → #10 → #4 → #5 → #8 → #9 → #3.

---

## How to Approach Exception Questions

### 1. Clarify the problem first

- **Who can fix it?** The caller (bad input), us (bug), or nobody right now (dependency down)? That decides checked vs. unchecked, the status code and whether to retry.
- **All-or-nothing or best effort?** A payment batch should fail fast inside a transaction; an analytics import can skip bad rows and report them.
- **Sync or async?** In async code the exception lives in a `Future`/`CompletableFuture` until someone reads it.
- **Is the operation idempotent?** If not, retries can double-charge. Use an idempotency key.
- **Who needs the information?** The user needs a safe, actionable message; on-call engineers need the full stack trace plus a traceId; dashboards need an error code and metrics.

### 2. Recognize which pattern it is

| If the question says… | Concept | Answer with | Example |
|---|---|---|---|
| "close also fails", "which exception wins?" | suppressed exceptions | try-with-resources, `getSuppressed()` | #1 |
| "log shows 'DB error' but no details" | lost cause | `new X(msg, cause)`, exception translation | #2 |
| "what's wrong with this catch block?" | anti-patterns | swallow / log-and-rethrow / `Throwable` / control flow | #3 |
| "lambda throws IOException" | checked exceptions in a functional interface | wrap in unchecked, adapter, `Result` | #4 |
| "some records are bad" | partial failure | fail-fast vs. skip vs. `Result` + error budget | #5 |
| "task failed but nothing was logged" | swallowed in a Future | `get()` + `getCause()`, UEH, `afterExecute` | #6 |
| "scheduled job stopped running" | suppressed periodic task | try/catch inside the scheduled body | #6 |
| "async call fails, need a fallback" | CF recovery | `exceptionally` / `handle` / `exceptionallyCompose` | #7 |
| "app hangs on shutdown" | swallowed interrupt | restore the flag, check `isInterrupted()` | #8 |
| "consistent error JSON for all endpoints" | global handler | `@RestControllerAdvice` + `@ExceptionHandler` | #9 |
| "flaky dependency" | transient failure | retry + backoff + jitter + circuit breaker | #10 |
| "data saved even though it threw" | TX rollback rules | checked exceptions commit by default → `rollbackFor` | #10 |

### 3. Checked or unchecked?

| Use **checked** (`extends Exception`) when… | Use **unchecked** (`extends RuntimeException`) when… |
|---|---|
| The **immediate caller** can reasonably recover (pick another file, ask the user again) | It's a programming bug (NPE, illegal argument, illegal state) |
| You're writing a library API and want to force callers to decide | The caller can't fix it (DB down, config missing), so let it bubble to a boundary |
| — | It must pass through lambdas or streams, or several layers that would all need `throws` |

Modern practice (Spring, JPA, most new code) is **mostly unchecked** domain exceptions, a clear hierarchy, and handling at the **boundaries**.

### 4. Designing a custom exception

```java
public class OrderNotFoundException extends BusinessException {      // pick the right parent
    private final long orderId;                                         // context as fields
    public OrderNotFoundException(long orderId) {
        super(ErrorCode.ORDER_NOT_FOUND, "Order " + orderId + " not found");   // ids, never PII/secrets
        this.orderId = orderId;
    }
    public long orderId() { return orderId; }
}
// always offer (message, cause) constructors for wrapping lower-level exceptions
```

- **A small hierarchy:** `AppException` → `BusinessException` (4xx, don't retry, log WARN) / `TechnicalException` (5xx, maybe retry, log ERROR).
- **Error codes** (an enum) let clients and metrics act on errors without parsing messages.
- **Don't** create one exception class per method; group them by how the error is *handled*.

### 5. Where to handle, where to log

- **Inner layers** (repository, service): **translate and chain**, never swallow, don't log.
- **Boundaries** (REST controller advice, message listener, scheduled-job wrapper, `main`): **log once** with context, map the error to a response, emit a metric.
- **Async boundaries**: someone must call `get()`/`join()`, or attach `exceptionally`/`handle`, or install a UEH. Otherwise the error disappears.

### 6. Narrate in this order during the interview

1. **Classify:** "This is a transient technical failure" or "this is the client's fault."
2. **Say what the caller sees** (status, message, exception type) and **what gets logged** (level, stack trace, traceId).
3. **Preserve the cause:** translate with chaining at layer boundaries.
4. **Resources and state:** try-with-resources, and what happens to the transaction (rollback rules).
5. **Recovery:** retry (only if transient and idempotent), fallback, DLQ, or fail fast.
6. **Async/concurrency:** where the exception goes, who reads the Future, interrupt handling.
7. **Observability:** a metric per error code and alerts on 5xx rate.

### 7. Common mistakes

- ❌ `catch (Exception e) {}`: a swallowed exception means silent data loss
- ❌ `throw new RuntimeException(e.getMessage())`: the **cause and stack trace are lost**, so pass `e`
- ❌ Logging at every layer, then rethrowing: one error shows up 5 times in the logs
- ❌ `return` or `throw` inside `finally`: it overrides or discards the real exception
- ❌ Manual `try/finally { close(); }`: a `close()` failure masks the real error, so use try-with-resources
- ❌ `catch (Throwable t)` / catching `OutOfMemoryError` to "continue": the JVM may be in an inconsistent state
- ❌ Exceptions for normal control flow in hot loops: stack traces are expensive
- ❌ `submit()` and never calling `get()`: the exception disappears
- ❌ A `scheduleAtFixedRate` body with no try/catch: one failure **stops the job forever**
- ❌ Swallowing `InterruptedException`: shutdown hangs; call `Thread.currentThread().interrupt()`
- ❌ Expecting a checked exception to roll back `@Transactional`: it **commits**; use `rollbackFor`
- ❌ Retrying 4xx/validation errors, or non-idempotent calls without an idempotency key
- ❌ Returning stack traces or SQL in API responses: return a generic message plus a traceId
- ❌ `e.printStackTrace()` in production code: it goes to stderr, not your log pipeline

---

Related guides: [Real-World Stream Problems](../../../level2_java8/streams/real_world_problems/README.md) · [Real-World Multithreading Problems](../../../level3_multithreading/real_world_problems/README.md)
