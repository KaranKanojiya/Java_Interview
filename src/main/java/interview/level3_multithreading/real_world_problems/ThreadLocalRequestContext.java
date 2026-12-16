package interview.level3_multithreading.real_world_problems;

import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * ============================================================================
 * THREADLOCAL IN PRODUCTION — request context, leaks, async propagation
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * WHAT IT IS
 *   Each thread gets its OWN copy of the value. No sharing → no locking.
 *   Used for: user/tenant/request-id context, per-thread non-thread-safe
 *   objects (SimpleDateFormat, Cipher), transaction/connection binding.
 *
 * HOW IT WORKS (say this — it explains every bug below)
 *   Values are NOT stored in the ThreadLocal. Each Thread object has a field
 *   Thread.threadLocals → ThreadLocalMap { WeakReference<ThreadLocal> key → STRONG value }.
 *   tl.get() = Thread.currentThread().threadLocals.get(tl)
 *   → The value lives as long as the THREAD lives (forever in a pool).
 *
 * THE 4 SCENARIOS (all implemented below)
 * ───────────────────────────────────────
 *   1) LEAK BETWEEN REQUESTS in a thread pool: request A sets user=alice,
 *      forgets remove(); the pool reuses the thread for anonymous request C
 *      → C runs as alice.  SECURITY BUG + memory leak.
 *      FIX: set → try { work } finally { remove() }  (servlet Filter / interceptor)
 *
 *   2) CONTEXT LOST across async boundaries: CompletableFuture.supplyAsync,
 *      @Async, executor.submit, parallelStream run on OTHER threads → get() == null.
 *      FIX: capture in the caller, re-set in the worker, restore after
 *      (decorator — Spring's TaskDecorator, MDC.getCopyOfContextMap()).
 *
 *   3) InheritableThreadLocal + POOL = STALE value: child threads copy the
 *      parent's value only WHEN THE THREAD IS CREATED. Pool threads are
 *      created once → later tasks see the old value.
 *      FIX: explicit propagation (2) — don't rely on inheritance with pools.
 *
 *   4) PER-THREAD INSTANCE of a non-thread-safe object: shared
 *      SimpleDateFormat corrupts results under concurrency.
 *      FIX: ThreadLocal.withInitial(() -> new SimpleDateFormat(..))
 *      BETTER: immutable DateTimeFormatter — no ThreadLocal needed at all.
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Why does a ThreadLocal leak memory?"
 * A: "The value is strongly referenced from the Thread's ThreadLocalMap. In a
 *     pool the thread never dies, so the value is never collected unless you
 *     call remove(). The key is weak, so if the ThreadLocal itself is GC'd you
 *     get a 'stale entry' (null key, live value) — cleaned only lazily on later
 *     get/set. In app servers this also pins the whole webapp ClassLoader →
 *     Metaspace leak on redeploy."
 *
 * Q: "remove() vs set(null)?"
 * A: "remove() deletes the map entry; set(null) keeps the entry with a null
 *     value. Always remove()."
 *
 * Q: "Why declare it `private static final`?"
 * A: "One ThreadLocal KEY per JVM; each thread still has its own VALUE.
 *     A non-static ThreadLocal per object creates many keys → more stale entries."
 *
 * Q: "Where does Spring use ThreadLocal?"
 * A: "SecurityContextHolder, RequestContextHolder, TransactionSynchronizationManager
 *     (binds the JDBC connection to the thread for @Transactional), LocaleContextHolder,
 *     and SLF4J MDC for request-id logging. That's why @Transactional and the
 *     security context don't follow you into @Async / new threads."
 *
 * Q: "ThreadLocal with virtual threads?"
 * A: "Works, but 1M virtual threads × a heavy value = 1M copies. And per-thread
 *     CACHING (e.g. pooling a SimpleDateFormat) is pointless because virtual
 *     threads are not reused. For context passing prefer ScopedValue (Java 21
 *     preview, final in 25): immutable, bounded lifetime, auto-inherited by
 *     StructuredTaskScope children, nothing to remove()."
 *     → see level5_java17to21/scoped_values/ScopedValuesDemo.java
 *
 * Q: "Is ThreadLocalRandom a ThreadLocal?"
 * A: "Same idea — per-thread state to avoid contention on one shared Random seed —
 *     but the seed is stored directly in Thread fields, not in a ThreadLocal map."
 *
 * Q: "When NOT to use ThreadLocal?"
 * A: "When you can pass the value as a method parameter — explicit is better.
 *     Use it for cross-cutting context that would otherwise pollute every
 *     signature (user, tenant, trace id), and always pair set with remove."
 * ============================================================================
 */
public class ThreadLocalRequestContext {

    record User(String name) {}

    static final class RequestContext {
        private static final ThreadLocal<User> CURRENT = new ThreadLocal<>();

        static void set(User u) { CURRENT.set(u); }
        static User get() { return CURRENT.get(); }
        static void clear() { CURRENT.remove(); }

        // FIX for scenario 2: capture caller's context, apply it on the worker thread
        static <T> Supplier<T> propagate(Supplier<T> task) {
            User captured = get();
            return () -> {
                User previous = get();
                set(captured);
                try {
                    return task.get();
                } finally {
                    if (previous == null) clear(); else set(previous);   // restore — never leak
                }
            };
        }
    }

    static String businessLogic(String request) {
        User u = RequestContext.get();
        return request + " handled as " + (u == null ? "ANONYMOUS" : u.name())
                + " on " + Thread.currentThread().getName();
    }

    // ---------- Scenario 1: leak between pooled requests ----------
    static void handleBuggy(String request, User user) {
        if (user != null) RequestContext.set(user);
        System.out.println("  " + businessLogic(request));        // never removed!
    }

    static void handleFixed(String request, User user) {
        if (user != null) RequestContext.set(user);
        try {
            System.out.println("  " + businessLogic(request));
        } finally {
            RequestContext.clear();                                // like a servlet Filter's finally
        }
    }

    static void scenario1() throws Exception {
        System.out.println("=== 1) Pool reuse leaks the previous request's user ===");
        ExecutorService pool = Executors.newSingleThreadExecutor(named("http"));
        pool.submit(() -> handleBuggy("GET /orders", new User("alice"))).get();
        pool.submit(() -> handleBuggy("GET /public (no login)", null)).get();   // runs as alice!

        System.out.println("  -- with try/finally remove() --");
        pool.submit(() -> handleFixed("GET /orders", new User("alice"))).get();
        pool.submit(() -> handleFixed("GET /public (no login)", null)).get();
        pool.shutdown();
    }

    // ---------- Scenario 2: context lost on async hop ----------
    static void scenario2() throws Exception {
        System.out.println("\n=== 2) Async hop loses the context ===");
        ExecutorService io = Executors.newFixedThreadPool(2, named("io"));
        RequestContext.set(new User("bob"));
        try {
            System.out.println("  caller : " + businessLogic("checkout"));
            System.out.println("  lost   : " + CompletableFuture
                    .supplyAsync(() -> businessLogic("charge card"), io).get());
            System.out.println("  fixed  : " + CompletableFuture
                    .supplyAsync(RequestContext.propagate(() -> businessLogic("charge card")), io).get());
            System.out.println("  after  : worker clean? " + CompletableFuture
                    .supplyAsync(() -> RequestContext.get() == null, io).get());
        } finally {
            RequestContext.clear();
            io.shutdown();
        }
    }

    // ---------- Scenario 3: InheritableThreadLocal is stale with pools ----------
    static final InheritableThreadLocal<String> TENANT = new InheritableThreadLocal<>();

    static void scenario3() throws Exception {
        System.out.println("\n=== 3) InheritableThreadLocal + pool = stale value ===");
        ExecutorService pool = Executors.newSingleThreadExecutor(named("worker"));
        try {
            TENANT.set("tenant-A");
            System.out.println("  parent=tenant-A, worker sees: " + pool.submit(TENANT::get).get());
            TENANT.set("tenant-B");
            System.out.println("  parent=tenant-B, worker sees: " + pool.submit(TENANT::get).get()
                    + "   ← STALE (copied only when the thread was created)");
            Thread fresh = new Thread(() -> System.out.println("  brand-new thread sees: " + TENANT.get()));
            fresh.start();
            fresh.join();
        } finally {
            TENANT.remove();
            pool.shutdown();
        }
    }

    // ---------- Scenario 4: per-thread non-thread-safe object ----------
    static final SimpleDateFormat SHARED_SDF = new SimpleDateFormat("yyyy-MM-dd");
    static final ThreadLocal<SimpleDateFormat> SDF = ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd"));
    static final DateTimeFormatter DTF = DateTimeFormatter.ofPattern("yyyy-MM-dd");   // immutable, thread-safe

    interface Parser { String parse(String s) throws Exception; }

    static int countErrors(Parser parser) throws Exception {
        List<String> inputs = new ArrayList<>();
        for (int d = 1; d <= 28; d++) inputs.add(String.format("2026-%02d-%02d", (d % 12) + 1, d));

        ExecutorService pool = Executors.newFixedThreadPool(8);
        AtomicInteger errors = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            fs.add(pool.submit(() -> {
                for (int i = 0; i < 2_000; i++) {
                    String in = inputs.get(i % inputs.size());
                    try {
                        if (!in.equals(parser.parse(in))) errors.incrementAndGet();
                    } catch (Exception e) {
                        errors.incrementAndGet();
                    }
                }
            }));
        }
        for (Future<?> f : fs) f.get();
        pool.shutdown();
        return errors.get();
    }

    static void scenario4() throws Exception {
        System.out.println("\n=== 4) Non-thread-safe SimpleDateFormat ===");
        System.out.println("  shared SimpleDateFormat errors : " + countErrors(s -> SHARED_SDF.format(SHARED_SDF.parse(s))) + "  (non-deterministic; usually > 0)");
        System.out.println("  ThreadLocal<SimpleDateFormat>  : " + countErrors(s -> SDF.get().format(SDF.get().parse(s))));
        System.out.println("  DateTimeFormatter (immutable)  : " + countErrors(s -> LocalDate.parse(s, DTF).format(DTF)));
    }

    static ThreadFactory named(String prefix) {
        AtomicInteger n = new AtomicInteger();
        return r -> new Thread(r, prefix + "-" + n.incrementAndGet());
    }

    public static void main(String[] args) throws Exception {
        scenario1();
        scenario2();
        scenario3();
        scenario4();
    }
}
