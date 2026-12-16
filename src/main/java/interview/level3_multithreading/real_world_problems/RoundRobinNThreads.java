package interview.level3_multithreading.real_world_problems;

import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * ============================================================================
 * ROUND-ROBIN PRINTING — N threads print 1..MAX in turn
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * PROBLEM: "3 threads T0, T1, T2. Print 1..15 so that T0 prints 1, T1 prints 2,
 *           T2 prints 3, T0 prints 4 ..." — generalisation of odd/even.
 *
 * KEY IDEA: thread i owns numbers where (n - 1) % N == i.
 *
 *   ┌─────────────────────────┬──────────────────────────────────────────┐
 *   │ Lock + one Condition    │ simple; signalAll() wakes everyone       │
 *   │ per-thread Conditions   │ signal only the NEXT thread (no herd)    │
 *   │ Semaphore ring          │ sem[i] → print → sem[(i+1)%N].release()  │
 *   └─────────────────────────┴──────────────────────────────────────────┘
 *
 * INTERVIEW Q&A
 * ─────────────
 * Q: "Why is signalAll() with one condition wasteful at N=100?"
 * A: "Each step wakes 99 threads that re-check and sleep again (thundering
 *     herd). A Condition / Semaphore per thread wakes exactly the next one."
 *
 * Q: "Real-world equivalent?"
 * A: "Token-ring style turn-taking, ordered pipelines, round-robin schedulers.
 *     In production you'd rarely force order across threads — you'd partition
 *     work and order the RESULTS instead."
 */
public class RoundRobinNThreads {

    private static final int N = 3;
    private static final int MAX = 12;

    public static void main(String[] args) throws InterruptedException {
        System.out.println("=== Round-Robin with " + N + " threads ===\n");
        withConditionPerThread();
        withSemaphoreRing();
    }

    static void withConditionPerThread() throws InterruptedException {
        System.out.println("── Lock + Condition per thread ──");
        ReentrantLock lock = new ReentrantLock();
        Condition[] turn = new Condition[N];
        for (int i = 0; i < N; i++) turn[i] = lock.newCondition();
        int[] current = {1};

        Thread[] threads = new Thread[N];
        for (int i = 0; i < N; i++) {
            final int id = i;
            threads[i] = new Thread(() -> {
                lock.lock();
                try {
                    while (true) {
                        while (current[0] <= MAX && (current[0] - 1) % N != id) {
                            turn[id].await();
                        }
                        if (current[0] > MAX) {
                            turn[(id + 1) % N].signal(); // cascade the exit
                            return;
                        }
                        System.out.println("  T" + id + " -> " + current[0]++);
                        turn[(id + 1) % N].signal();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    lock.unlock();
                }
            });
            threads[i].start();
        }
        for (Thread t : threads) t.join();
    }

    static void withSemaphoreRing() throws InterruptedException {
        System.out.println("\n── Semaphore ring ──");
        Semaphore[] sem = new Semaphore[N];
        for (int i = 0; i < N; i++) sem[i] = new Semaphore(i == 0 ? 1 : 0);

        Thread[] threads = new Thread[N];
        for (int i = 0; i < N; i++) {
            final int id = i;
            threads[i] = new Thread(() -> {
                for (int n = id + 1; n <= MAX; n += N) {
                    sem[id].acquireUninterruptibly();
                    System.out.println("  T" + id + " -> " + n);
                    sem[(id + 1) % N].release();
                }
            });
            threads[i].start();
        }
        for (Thread t : threads) t.join();
    }
}
