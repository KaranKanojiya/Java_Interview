package interview.level1_core.exceptions.real_world_problems;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ============================================================================
 * #8 HANDLING InterruptedException CORRECTLY — cancellable workers
 * Level: 1 → 3 — The most mishandled checked exception
 * ============================================================================
 *
 * WHAT INTERRUPT MEANS
 *   thread.interrupt() is a POLITE REQUEST to stop: it sets a flag. Blocking
 *   methods (sleep, wait, join, BlockingQueue.take, Future.get) notice it,
 *   CLEAR the flag and throw InterruptedException.
 *   → shutdownNow(), future.cancel(true), and app shutdown all rely on it.
 *
 * THE BUG
 *   try { Thread.sleep(1000); } catch (InterruptedException e) { }   // swallowed
 *   → flag is cleared AND ignored → the thread keeps running → shutdownNow()
 *     "doesn't work", the app hangs on shutdown, pods get SIGKILLed.
 *
 * THE 3 CORRECT OPTIONS
 *   1) PROPAGATE: declare `throws InterruptedException` (best for libraries).
 *   2) RESTORE + EXIT: catch → Thread.currentThread().interrupt(); return/break.
 *   3) TRANSLATE: restore the flag, then throw an unchecked/cancel exception.
 *   And in CPU loops with no blocking call: check
 *   Thread.currentThread().isInterrupted() periodically.
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "interrupted() vs isInterrupted()?"
 * A: "Thread.interrupted() is static, checks the CURRENT thread and CLEARS the
 *     flag. t.isInterrupted() just reads it. Use isInterrupted() in loops."
 *
 * Q: "Why restore the flag instead of just logging?"
 * A: "Code higher up the stack (the executor, a loop) checks the flag to
 *     decide whether to stop. Swallowing hides the shutdown request."
 *
 * Q: "Can you interrupt a thread blocked on socket read / synchronized?"
 * A: "No — classic java.io and monitor entry are not interruptible. Close the
 *     socket, use NIO InterruptibleChannel, or Lock.lockInterruptibly()."
 *
 * Q: "future.cancel(true) vs cancel(false)?"
 * A: "true interrupts the running thread; false only prevents it from starting."
 * ============================================================================
 */
public class InterruptedExceptionHandling {

    static Runnable swallowingWorker(AtomicInteger ticks) {
        return () -> {
            for (int i = 0; i < 20; i++) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    // BUG: swallowed, flag cleared, keep looping
                }
                ticks.incrementAndGet();
            }
        };
    }

    static Runnable correctWorker(AtomicInteger ticks) {
        return () -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(50);
                    ticks.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();   // restore
                    System.out.println("  correct worker: cleaning up and exiting");
                    return;
                }
            }
        };
    }

    static Runnable cpuWorker(AtomicInteger ticks) {
        return () -> {
            long x = 0;
            while (!Thread.currentThread().isInterrupted()) {   // no blocking call → must poll the flag
                x += System.nanoTime() % 7;
                if (x % 1_000_000 == 0) ticks.incrementAndGet();
            }
            System.out.println("  cpu worker: saw interrupt flag, exiting");
        };
    }

    static long timeToStop(Runnable r) throws InterruptedException {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        pool.submit(r);
        Thread.sleep(120);
        long t = System.nanoTime();
        pool.shutdownNow();                                     // sends interrupt
        pool.awaitTermination(5, TimeUnit.SECONDS);
        return (System.nanoTime() - t) / 1_000_000;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== shutdownNow() vs a worker that swallows InterruptedException ===");
        AtomicInteger t1 = new AtomicInteger();
        System.out.println("  swallowing worker stopped after " + timeToStop(swallowingWorker(t1))
                + " ms, ticks=" + t1.get() + " (ignored the interrupt, ran to the end)");

        AtomicInteger t2 = new AtomicInteger();
        System.out.println("  correct worker stopped after " + timeToStop(correctWorker(t2)) + " ms, ticks=" + t2.get());

        AtomicInteger t3 = new AtomicInteger();
        System.out.println("  cpu worker stopped after " + timeToStop(cpuWorker(t3)) + " ms");

        System.out.println("\n=== future.cancel(true) interrupts the running task ===");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<?> f = pool.submit(correctWorker(new AtomicInteger()));
        Thread.sleep(80);
        System.out.println("  cancel(true) → " + f.cancel(true) + ", isCancelled=" + f.isCancelled());
        pool.shutdown();
        pool.awaitTermination(1, TimeUnit.SECONDS);

        System.out.println("\n=== interrupted() clears, isInterrupted() doesn't ===");
        Thread.currentThread().interrupt();
        System.out.println("  isInterrupted(): " + Thread.currentThread().isInterrupted()
                + " | interrupted(): " + Thread.interrupted()
                + " | after: " + Thread.currentThread().isInterrupted());
    }
}
