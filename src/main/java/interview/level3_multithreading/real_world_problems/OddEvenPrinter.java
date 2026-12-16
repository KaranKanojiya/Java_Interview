package interview.level3_multithreading.real_world_problems;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.LongStream;

/**
 * ============================================================================
 * ODD / EVEN PRINTING — From 2 threads to "large scale" (billions of numbers)
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * TWO DIFFERENT INTERVIEW QUESTIONS HIDE BEHIND "ODD-EVEN":
 * ─────────────────────────────────────────────────────────
 *  1) COORDINATION: "Print 1..N in order, thread-A prints odd, thread-B even."
 *     → Strict alternation. Only ONE thread runs at a time. This is NOT faster
 *       than a single thread — it tests your knowledge of wait/notify, Lock +
 *       Condition, Semaphore.
 *
 *  2) THROUGHPUT: "Count/sum/process odd & even numbers in 1..1_000_000_000."
 *     → Order doesn't matter. PARTITION the range, process chunks in parallel,
 *       MERGE partial results. Never share a counter in the hot loop.
 *
 *  Always clarify which one the interviewer wants!
 *
 * ============================================================================
 * APPROACHES FOR STRICT ALTERNATION
 * ============================================================================
 *
 *   ┌───────────────────┬────────────────────────────────────────────────┐
 *   │ wait/notify       │ Shared monitor + `while(cond) wait()` guard    │
 *   │ Lock + Condition  │ Two conditions (oddTurn/evenTurn) → signal the │
 *   │                   │ exact thread, no thundering herd               │
 *   │ Semaphore         │ Ping-pong permits: odd(1) even(0) → cleanest   │
 *   └───────────────────┴────────────────────────────────────────────────┘
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Why `while` and not `if` around wait()?"
 * A: "Spurious wake-ups and notifyAll() waking the wrong thread. After waking
 *     the thread must RE-CHECK the condition."
 *
 * Q: "Is 2-thread odd/even faster than a single thread?"
 * A: "No — it's slower (context switches on every number). It's a coordination
 *     exercise. For speed you partition the work (approach 4)."
 *
 * Q: "How would you handle 10 billion numbers?"
 * A: "Split the range into chunks (≈ cores × 4), each task computes local
 *     odd/even counts with primitives (no boxing, no shared state), then
 *     combine. Use ForkJoin / parallel LongStream / ExecutorService.
 *     If 'print' is required, write each chunk to its own buffer/file and
 *     concatenate in order — console I/O is the bottleneck, not the CPU."
 *
 * Q: "Why not AtomicLong counters shared by all threads?"
 * A: "Contention — every increment fights for the same cache line (false
 *     sharing / CAS retries). Local accumulation + final reduce scales
 *     linearly. If you must share, use LongAdder (striped counters)."
 */
public class OddEvenPrinter {

    private static final int MAX = 10;

    public static void main(String[] args) throws Exception {
        System.out.println("=== Odd / Even Printer ===\n");
        withWaitNotify();
        withLockCondition();
        withSemaphore();
        largeScalePartitioned(1_000_000_000L);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Approach 1: wait / notify
    // ─────────────────────────────────────────────────────────────────────────
    private static int counter = 1;
    private static final Object MONITOR = new Object();

    static void withWaitNotify() throws InterruptedException {
        System.out.println("── 1. wait/notify ──");
        counter = 1;
        Runnable worker = () -> {
            boolean isOddThread = Thread.currentThread().getName().equals("ODD");
            synchronized (MONITOR) {
                while (counter <= MAX) {
                    boolean myTurn = (counter % 2 == 1) == isOddThread;
                    if (!myTurn) {
                        try {
                            MONITOR.wait();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        continue; // re-check the condition after waking
                    }
                    System.out.println("  " + Thread.currentThread().getName() + " -> " + counter++);
                    MONITOR.notifyAll();
                }
            }
        };
        runPair(worker, worker);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Approach 2: ReentrantLock + two Conditions (targeted signalling)
    // ─────────────────────────────────────────────────────────────────────────
    static void withLockCondition() throws InterruptedException {
        System.out.println("\n── 2. Lock + Condition ──");
        ReentrantLock lock = new ReentrantLock();
        Condition oddTurn = lock.newCondition();
        Condition evenTurn = lock.newCondition();
        int[] n = {1};

        Runnable odd = () -> loop(lock, n, 1, oddTurn, evenTurn);
        Runnable even = () -> loop(lock, n, 0, evenTurn, oddTurn);
        runPair(odd, even);
    }

    private static void loop(ReentrantLock lock, int[] n, int parity, Condition mine, Condition other) {
        lock.lock();
        try {
            while (n[0] <= MAX) {
                while (n[0] <= MAX && n[0] % 2 != parity) {
                    mine.await();
                }
                if (n[0] > MAX) break;
                System.out.println("  " + Thread.currentThread().getName() + " -> " + n[0]++);
                other.signal();
            }
            other.signal(); // release the partner so it can exit
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            lock.unlock();
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Approach 3: Semaphore ping-pong (cleanest to write on a whiteboard)
    // ─────────────────────────────────────────────────────────────────────────
    static void withSemaphore() throws InterruptedException {
        System.out.println("\n── 3. Semaphore ping-pong ──");
        Semaphore oddSem = new Semaphore(1);  // odd goes first
        Semaphore evenSem = new Semaphore(0);

        Runnable odd = () -> {
            for (int i = 1; i <= MAX; i += 2) {
                oddSem.acquireUninterruptibly();
                System.out.println("  ODD  -> " + i);
                evenSem.release();
            }
        };
        Runnable even = () -> {
            for (int i = 2; i <= MAX; i += 2) {
                evenSem.acquireUninterruptibly();
                System.out.println("  EVEN -> " + i);
                oddSem.release();
            }
        };
        runPair(odd, even);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Approach 4: LARGE SCALE — partition + local accumulation + reduce
    // ─────────────────────────────────────────────────────────────────────────
    record Counts(long odd, long even, long oddSum, long evenSum) {
        Counts merge(Counts o) {
            return new Counts(odd + o.odd, even + o.even, oddSum + o.oddSum, evenSum + o.evenSum);
        }
    }

    static void largeScalePartitioned(long n) throws Exception {
        System.out.println("\n── 4. Large scale: classify 1.." + n + " ──");
        int cores = Runtime.getRuntime().availableProcessors();
        int chunks = cores * 4; // more chunks than cores → better load balancing
        long chunkSize = (n + chunks - 1) / chunks;

        long start = System.nanoTime();
        try (ExecutorService pool = Executors.newFixedThreadPool(cores)) {
            List<Future<Counts>> futures = new ArrayList<>();
            for (int c = 0; c < chunks; c++) {
                long from = c * chunkSize + 1;
                long to = Math.min(n, (c + 1) * chunkSize);
                if (from > to) break;
                futures.add(pool.submit(() -> classify(from, to)));
            }
            Counts total = new Counts(0, 0, 0, 0);
            for (Future<Counts> f : futures) total = total.merge(f.get());
            long ms = (System.nanoTime() - start) / 1_000_000;
            System.out.printf("  ExecutorService: odd=%,d even=%,d (%d ms, %d chunks, %d threads)%n",
                    total.odd(), total.even(), ms, futures.size(), cores);
        }

        start = System.nanoTime();
        long oddCount = LongStream.rangeClosed(1, n).parallel().filter(x -> (x & 1) == 1).count();
        System.out.printf("  parallel LongStream: odd=%,d even=%,d (%d ms)%n",
                oddCount, n - oddCount, (System.nanoTime() - start) / 1_000_000);
    }

    private static Counts classify(long from, long to) {
        long odd = 0, even = 0, oddSum = 0, evenSum = 0; // local primitives → no contention
        for (long i = from; i <= to; i++) {
            if ((i & 1) == 1) { odd++; oddSum += i; } else { even++; evenSum += i; }
        }
        return new Counts(odd, even, oddSum, evenSum);
    }

    private static void runPair(Runnable odd, Runnable even) throws InterruptedException {
        Thread t1 = new Thread(odd, "ODD");
        Thread t2 = new Thread(even, "EVEN");
        t1.start();
        t2.start();
        t1.join();
        t2.join();
    }
}
