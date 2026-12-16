package interview.level3_multithreading.real_world_problems;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;

/**
 * ============================================================================
 * PRINT "ABC" IN SEQUENCE — 3 threads, repeat K times → ABCABCABC...
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * Variant of LeetCode 1114/1115 ("Print in Order", "Print FooBar Alternately").
 *
 * SOLUTIONS:
 *   1) Shared monitor + `state` variable (0→A, 1→B, 2→C) with wait/notifyAll.
 *   2) Semaphore chain: semA(1), semB(0), semC(0).
 *   3) ONE-SHOT ordering (print A then B then C once) → CompletableFuture chain
 *      or CountDownLatch(1) between stages — no loops needed.
 *
 * INTERVIEW Q&A
 * ─────────────
 * Q: "What if thread C starts first?"
 * A: "It blocks on its guard (semC has 0 permits / state != 2). The order is
 *     enforced by the protocol, not by start() order — never rely on start()
 *     order or Thread.sleep() for correctness."
 *
 * Q: "notify() vs notifyAll() here?"
 * A: "notify() might wake the wrong thread (e.g. C when it's B's turn) → that
 *     thread sleeps again and B is never woken → the program hangs. With >2
 *     waiters on one monitor use notifyAll(), or use separate Conditions."
 */
public class PrintABCSequence {

    private static final int REPEAT = 4;

    public static void main(String[] args) {
        System.out.println("=== Print ABC in sequence ===\n");
        try {
            withMonitor();
            withSemaphores();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        oneShotWithCompletableFuture();
    }

    private static int state = 0;
    private static final Object LOCK = new Object();

    static void withMonitor() throws InterruptedException {
        System.out.print("  monitor     : ");
        state = 0;
        Thread[] ts = new Thread[3];
        for (int i = 0; i < 3; i++) {
            final int id = i;
            final char ch = (char) ('A' + i);
            ts[i] = new Thread(() -> {
                for (int r = 0; r < REPEAT; r++) {
                    synchronized (LOCK) {
                        while (state != id) {
                            try { LOCK.wait(); } catch (InterruptedException e) { return; }
                        }
                        System.out.print(ch);
                        state = (state + 1) % 3;
                        LOCK.notifyAll();
                    }
                }
            });
        }
        // Start in reverse on purpose: order must still be ABC
        for (int i = 2; i >= 0; i--) ts[i].start();
        for (Thread t : ts) t.join();
        System.out.println();
    }

    static void withSemaphores() throws InterruptedException {
        System.out.print("  semaphores  : ");
        Semaphore a = new Semaphore(1), b = new Semaphore(0), c = new Semaphore(0);
        Thread ta = new Thread(() -> step(a, b, 'A'));
        Thread tb = new Thread(() -> step(b, c, 'B'));
        Thread tc = new Thread(() -> step(c, a, 'C'));
        tc.start(); tb.start(); ta.start();
        ta.join(); tb.join(); tc.join();
        System.out.println();
    }

    private static void step(Semaphore mine, Semaphore next, char ch) {
        for (int r = 0; r < REPEAT; r++) {
            mine.acquireUninterruptibly();
            System.out.print(ch);
            next.release();
        }
    }

    static void oneShotWithCompletableFuture() {
        System.out.print("  one-shot CF : ");
        CompletableFuture
                .runAsync(() -> System.out.print("A"))
                .thenRunAsync(() -> System.out.print("B"))
                .thenRunAsync(() -> System.out.print("C"))
                .join();
        System.out.println();
    }
}
