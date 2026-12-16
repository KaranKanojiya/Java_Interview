# Real-World Multithreading Problems

Scenario concurrency rounds: *"print odd/even with 2 threads"*, *"upload a 5 GB file"*, *"rate-limit 50 threads to 10 req/s"*, *"make this cache thread-safe"*.
Almost all of them reduce to one of four shapes:

> **1. Coordination** (who runs next?) · **2. Partition → process → merge** (throughput) · **3. Producer → bounded queue → consumers** (pipeline) · **4. Protect shared state** (correctness)

Each file has a comment block explaining the design (often with an ASCII diagram), runnable code, and an **INTERVIEW Q&A** section with the usual follow-ups.

```bash
mvn compile
java --enable-preview -cp target/classes interview.level3_multithreading.real_world_problems.OddEvenPrinter
```

---

## Problems

### A. Coordination: strict ordering between threads

| # | Problem | Main technique | Example follow-ups | File |
|---|---------|---------------|-------------------|------|
| 1 | Odd/even with 2 threads (+ billions of numbers) | `wait/notify`, `Lock + 2 Conditions`, `Semaphore` ping-pong; partition for throughput | why `while` not `if`, is it faster than one thread?, 10B numbers, shared `AtomicLong` contention | [`OddEvenPrinter`](OddEvenPrinter.java) |
| 2 | Print `ABCABC…` with 3 threads | shared `state` + `notifyAll`, Semaphore chain | thread C starts first?, `notify` vs `notifyAll`, one-shot ordering with `CountDownLatch` / `CompletableFuture` | [`PrintABCSequence`](PrintABCSequence.java) |
| 3 | N threads print 1..MAX round-robin | `(n-1) % N == i`, per-thread `Condition`, Semaphore ring | why `signalAll()` is wasteful at N=100, real-world equivalent | [`RoundRobinNThreads`](RoundRobinNThreads.java) |

### B. Partition → process → merge: throughput on big data

| # | Problem | Main technique | Example follow-ups | File |
|---|---------|---------------|-------------------|------|
| 4 | Process a multi-GB log/CSV (1 Billion Row Challenge) | split by byte range aligned to `\n`, `FileChannel.map`, **local maps → merge** | why mmap?, line split across threads?, why not one `ConcurrentHashMap`?, CPU vs I/O bound | [`LargeFileParallelProcessing`](LargeFileParallelProcessing.java) |
| 5 | Sort a file bigger than RAM / merge K sorted logs | parallel chunk sort + `PriorityQueue` K-way merge | why not parallelize the final merge?, hierarchical merge, real tools | [`ParallelKWayMerge`](ParallelKWayMerge.java) |
| 6 | Upload a multi-GB file | chunked parts, positional `FileChannel.read`, bounded pool, retry + backoff, resume | how many threads?, part 37 fails?, integrity (checksum/ETag), from a Spring Boot server | [`LargeFileChunkedUpload`](LargeFileChunkedUpload.java) |
| 7 | Call/download 20 things in parallel, < 1s total | `CompletableFuture.supplyAsync(ioPool)`, `orTimeout`, `completeOnTimeout`, `allOf` | does `orTimeout` cancel the download?, 1000 downloads → how many threads?, results from `allOf` | [`ParallelFileDownloader`](ParallelFileDownloader.java) |

### C. Pipelines: producer → bounded queue → consumers

| # | Problem | Main technique | Example follow-ups | File |
|---|---------|---------------|-------------------|------|
| 8 | Read a multi-GB PDF | split by **page** (not bytes), one `PDDocument` per worker, bounded `BlockingQueue` | OOM?, `PDDocument` not thread-safe, scanned PDFs (OCR), resumable | [`LargePdfProcessor`](LargePdfProcessor.java) |
| 9 | Bulk insert 10M rows | **batching first**, then K writers each with their own `Connection`, bounded queue back-pressure | share one JDBC connection?, batch 4,213 fails?, Spring way | [`BulkDbInsert`](BulkDbInsert.java) |
| 10 | Concurrent web crawler | `ConcurrentHashMap.newKeySet().add()` visited, `Phaser` for dynamic task count | why not `CountDownLatch`?, why not `awaitTermination()`?, 1B pages | [`ConcurrentWebCrawler`](ConcurrentWebCrawler.java) |

### D. Protecting shared state: correctness

| # | Problem | Main technique | Example follow-ups | File |
|---|---------|---------------|-------------------|------|
| 11 | Bank transfer without deadlock | global lock ordering, `tryLock(timeout)` + backoff | detect deadlock in prod (`jstack`, `ThreadMXBean`), invariant proof, why `BigDecimal` | [`BankTransferDeadlockFree`](BankTransferDeadlockFree.java) |
| 12 | Rate limiter (10 req/s for 50 threads) | token bucket with lazy refill, CAS on `AtomicLong` | why `Semaphore` alone isn't a rate limiter, 20 instances (Redis), `tryAcquire` vs `acquire` | [`TokenBucketRateLimiter`](TokenBucketRateLimiter.java) |
| 13 | Thread-safe LRU cache | `LinkedHashMap(accessOrder)` + lock → lock striping → Caffeine; stampede protection | `synchronizedMap` enough?, `ConcurrentHashMap + ConcurrentLinkedDeque`? | [`ThreadSafeLruCache`](ThreadSafeLruCache.java) |
| 14 | Thread-safe singleton (5 ways) | holder idiom / enum; DCL needs `volatile` | why `volatile` in DCL, holder thread-safe without locks, breaking a singleton, Spring scope | [`ThreadSafeSingleton`](ThreadSafeSingleton.java) |
| 15 | ThreadLocal request context (user/tenant) | `set` → `try { } finally { remove(); }`, capture-and-propagate decorator | pool leaks the previous user (security bug), context lost in `supplyAsync`/`@Async`, stale `InheritableThreadLocal`, `SimpleDateFormat` per thread, leak internals, virtual threads → `ScopedValue` | [`ThreadLocalRequestContext`](ThreadLocalRequestContext.java) |

**Suggested practice order:** #1 Odd/even → #2 ABC → #12 Rate limiter → #11 Bank transfer → #13 LRU → #15 ThreadLocal → #7 Parallel downloads → #4 Big file → #9 Bulk insert → the rest.

---

## How to Approach These Problems

### 1. Clarify the problem first (most candidates skip this)

- **Order or throughput?** "Odd/even" can mean *strict alternation* (a coordination test that is **not** faster) or *process 1..1B fast* (partition and merge). Ask which one.
- **CPU-bound or I/O-bound?** That decides the pool size and whether threads help at all.
- **Size of the data:** does it fit in memory? If not, use streaming, chunks or mmap, never `readAllBytes()`.
- **Failure behaviour:** retry? partial results OK? timeout budget?
- **Single JVM or many instances?** A `synchronized` block or local rate limiter doesn't work across 20 pods; you need Redis or a DB.
- **Java version:** virtual threads (21+) change the answer for blocking I/O.

### 2. Recognize which pattern it is

| If the question says… | Shape | Tool | Example |
|---|---|---|---|
| "thread A then B then C", "alternate", "in turn" | coordination | `Semaphore` chain (cleanest), `Lock` + `Condition`, `wait/notifyAll` | #1, #2, #3 |
| "start all at once / wait for all to finish" | barrier / latch | `CountDownLatch`, `CyclicBarrier`, `allOf()` | #7 |
| "tasks spawn more tasks, unknown count" | dynamic completion | `Phaser`, in-flight `AtomicInteger`, `ForkJoin` | #10 |
| "huge file / billion rows / fast as possible" | partition → merge | split into ranges, **thread-local** results, merge at end | #4, #5 |
| "read → transform → write", "DB/network is slower" | pipeline | **bounded** `BlockingQueue` (back-pressure) + poison pill | #8, #9 |
| "call N services, some slow, budget 1s" | async fan-out | `CompletableFuture` + `orTimeout` / `completeOnTimeout` + `exceptionally` | #7 |
| "at most N concurrent" | concurrency limit | `Semaphore(N)` / bounded pool | #6, #10 |
| "at most N **per second**" | rate limit | token bucket (a Semaphore alone isn't enough, it doesn't refill over time) | #12 |
| "two locks", "transfer between accounts" | deadlock avoidance | global lock order / `tryLock(timeout)` | #11 |
| "shared cache / counter / map" | shared state | `ConcurrentHashMap.compute*`, `LongAdder`, striping, immutability | #13 |
| "only one instance" | safe publication | holder idiom / enum | #14 |
| "current user / tenant / trace-id without passing it everywhere" | thread confinement of context | `ThreadLocal` + `finally remove()`; propagate across async hops; `ScopedValue` on Java 21+ | #15 |

### 3. Pick the right primitive

| Need | Prefer | Avoid / why |
|---|---|---|
| Simple mutual exclusion, short critical section | `synchronized` | — (JVM optimizes it well; virtual-thread pinning fixed in Java 24) |
| `tryLock`, timeout, fairness, multiple wait-conditions | `ReentrantLock` + `Condition` | forgetting `unlock()` in `finally` |
| Many readers, rare writers | `ReadWriteLock` / `StampedLock` | using it for LRU, where every `get` is a write (#13) |
| Single counter / flag | `AtomicLong`, `AtomicBoolean`, CAS loop | `volatile count++`, which is **not** atomic |
| Hot counter hit by many threads | `LongAdder` | `AtomicLong`, because all threads contend on one cache line |
| Shared map with per-key updates | `ConcurrentHashMap.merge/compute/computeIfAbsent` | `get()` then `put()`, which is a check-then-act race |
| Visited / dedupe set | `ConcurrentHashMap.newKeySet().add()` (returns false if present) | `contains()` then `add()`, which is a race |
| Hand-off between threads | `BlockingQueue` (**bounded**) | unbounded `LinkedBlockingQueue`, which can cause OOM when consumers are slow |
| Visibility of a flag across threads | `volatile` | plain field: the other thread may never see the update |
| Per-thread copy of a non-thread-safe object / request context | `ThreadLocal.withInitial(...)` + `remove()` in `finally` | no `remove()` in a pool causes a leak and wrong-user bugs; prefer immutable objects (`DateTimeFormatter`) or `ScopedValue` |

### 4. Size the thread pool

| Workload | Pool size | Notes |
|---|---|---|
| CPU-bound (parse, sort, compress) | `cores` (or `cores + 1`) | more threads only adds context switching |
| I/O-bound (HTTP, DB, S3) | `cores × (1 + wait/compute)`, capped by the **downstream** limit | the DB pool size, API rate limit or bandwidth matters more than cores |
| Blocking I/O on Java 21+ | `Executors.newVirtualThreadPerTaskExecutor()` | still limit concurrency with a `Semaphore`, since the DB has only so many connections |
| Never for blocking I/O | `ForkJoinPool.commonPool()` / default `parallelStream()` | shared JVM-wide, sized to cores-1, so one slow call starves everyone |

Always use a **bounded** queue plus a rejection policy (`CallerRunsPolicy` gives free back-pressure), give your threads names via a `ThreadFactory`, and `shutdown()` + `awaitTermination()`.

### 5. Class design: lambda, a task class, or a shared-state class?

| Situation | Choose | Why |
|---|---|---|
| Small, one-off task | **lambda** `() -> work(i)` passed to `submit()` | shortest; captured variables must be effectively final |
| Task with inputs, retries and its own result | **class implementing `Callable<T>`** (e.g. `UploadPartTask(partNo, offset, len)`) | testable, readable, carries its own retry state |
| Shared state that several threads update | **one class owning both the state and its lock** (`Account`, `TokenBucket`, `Printer`) | keep the invariant in one place; expose methods, never the raw fields or the lock |
| Messages passed between threads | **`record`** (immutable) | immutable objects are thread-safe for free; no defensive copying |
| Coordination puzzle (odd/even, ABC) | **one shared monitor class** with `printOdd()` / `printEven()` and a `turn` field | interviewers want to see the guard `while (!myTurn) wait();` in one place |

Rules worth saying out loud:
- **Encapsulate the lock with the data it protects.** Use `private final Object lock = new Object();`, never `synchronized(this)` on a public object, and never lock on a `String` or a boxed `Integer`.
- **Prefer immutability:** `final` fields and records that you share without locking.
- **Prefer confinement:** each thread works on its **own** local map or list, and results are merged once at the end (#4). No sharing means no locking.

```java
// Shared-state class: state + lock + invariant in ONE place
class Printer {
    private final Object lock = new Object();
    private int next = 1;
    private final int max;

    Printer(int max) { this.max = max; }

    void print(boolean odd) throws InterruptedException {
        synchronized (lock) {
            while (next <= max) {
                while (next <= max && (next % 2 == 1) != odd) lock.wait();   // WHILE, not IF
                if (next > max) break;
                System.out.println(Thread.currentThread().getName() + " " + next++);
                lock.notifyAll();
            }
            lock.notifyAll();   // wake the other thread so it can exit
        }
    }
}
```

### 6. Narrate in this order during the interview

1. **Restate and classify:** "This is a *coordination* problem, so correctness matters, not speed" or "This is *throughput*, so I'll partition and merge."
2. **Name the shared state** and how it's protected (or eliminated by confinement).
3. **Pick the primitive** and say why not the alternatives ("Semaphore, because the hand-off is explicit; `notify` could wake the wrong thread").
4. **Write the code**, then trace two threads through it by hand.
5. **Termination:** how every thread exits, how the pool shuts down, poison pill or `Phaser`.
6. **Failure:** exceptions inside tasks (`Future.get()` throws `ExecutionException`), retries, timeouts, `InterruptedException` (restore the flag with `Thread.currentThread().interrupt()`).
7. **Scale-out:** "Across multiple instances I'd use Redis / DB locks / Kafka partitions."
8. **Verification:** "I'd stress-test with many threads and assert an **invariant**, e.g. the total balance stays constant (#11)."

### 7. Common mistakes

- ❌ `if (cond) wait();`: use **`while`**, because of spurious wake-ups and other threads changing the condition
- ❌ `wait()`/`notify()` outside `synchronized` on the **same** monitor causes `IllegalMonitorStateException`
- ❌ `lock()` without `try { … } finally { unlock(); }`
- ❌ `volatile int count; count++`: visibility isn't atomicity, so use `AtomicInteger` / `LongAdder`
- ❌ Check-then-act races: `if (!map.containsKey(k)) map.put(k, v)`, so use `putIfAbsent` / `computeIfAbsent`
- ❌ Acquiring two locks in inconsistent order causes deadlock; fix the order (#11)
- ❌ Unbounded queues or pools (`newCachedThreadPool` with a flood of tasks) cause OOM or thread explosion
- ❌ Blocking I/O on `commonPool()` / `parallelStream()`
- ❌ Swallowing `InterruptedException`: re-set the interrupt flag or propagate it
- ❌ Ignoring the `Future` returned from `submit()`, so exceptions disappear silently
- ❌ Thinking more threads = faster: strict alternation is **slower** than one thread, and CPU-bound work beyond `cores` threads gets no faster
- ❌ Forgetting `shutdown()`, so the JVM never exits because of non-daemon pool threads
- ❌ `ThreadLocal.set()` without `remove()` in `finally`: the pool reuses the thread, so the next request sees the previous user and memory leaks
- ❌ Expecting `ThreadLocal` / `@Transactional` / security context to follow into `supplyAsync`, `@Async`, `parallelStream()`: it doesn't, so propagate it explicitly
- ❌ Relying on `InheritableThreadLocal` with thread pools: the value is copied only when the thread is created, so it goes stale
