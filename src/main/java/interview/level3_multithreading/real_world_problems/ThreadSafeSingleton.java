package interview.level3_multithreading.real_world_problems;

import java.util.Set;
import java.util.concurrent.*;

/**
 * ============================================================================
 * THREAD-SAFE SINGLETON — 5 ways, and which one to say in an interview
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 *   ┌───────────────────────────┬──────┬──────────┬──────────────────────────┐
 *   │ Approach                  │ Lazy │ Safe     │ Notes                    │
 *   ├───────────────────────────┼──────┼──────────┼──────────────────────────┤
 *   │ Eager static final        │ No   │ Yes      │ simplest; JVM class init │
 *   │ synchronized getInstance  │ Yes  │ Yes      │ lock on EVERY call       │
 *   │ Double-checked locking    │ Yes  │ volatile!│ broken without volatile  │
 *   │ Holder class (Bill Pugh)  │ Yes  │ Yes      │ ✔ recommended            │
 *   │ enum                      │ No*  │ Yes      │ ✔ also safe vs reflection│
 *   │                           │      │          │   & serialization        │
 *   └───────────────────────────┴──────┴──────────┴──────────────────────────┘
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Why does DCL need volatile?"
 * A: "`instance = new X()` is 3 steps: allocate, construct, assign. The JIT/CPU
 *     may reorder assign before construct. Another thread sees a non-null
 *     but HALF-CONSTRUCTED object. volatile forbids that reordering
 *     (happens-before between the write and later reads)."
 *
 * Q: "Why is the holder idiom thread-safe without any locks?"
 * A: "JLS guarantees class initialisation happens once, under the JVM's
 *     class-init lock. Holder is only loaded on first getInstance()."
 *
 * Q: "How can a singleton be broken?"
 * A: "Reflection (setAccessible on the constructor), serialization (add
 *     readResolve()), cloning, multiple classloaders. enum is immune to the
 *     first two."
 *
 * Q: "In Spring?"
 * A: "Beans are singleton-scoped per ApplicationContext by default — but that
 *     only means one INSTANCE; its mutable fields are still shared by all
 *     request threads, so keep beans stateless."
 */
public class ThreadSafeSingleton {

    // 1. Double-checked locking
    static final class DclSingleton {
        private static volatile DclSingleton instance;
        private DclSingleton() { LargeFileChunkedUpload.sleepQuietly(50); }

        static DclSingleton getInstance() {
            DclSingleton local = instance; // one volatile read on the fast path
            if (local == null) {
                synchronized (DclSingleton.class) {
                    local = instance;
                    if (local == null) instance = local = new DclSingleton();
                }
            }
            return local;
        }
    }

    // 2. Initialisation-on-demand holder
    static final class HolderSingleton {
        private HolderSingleton() { LargeFileChunkedUpload.sleepQuietly(50); }
        private static final class Holder { static final HolderSingleton INSTANCE = new HolderSingleton(); }
        static HolderSingleton getInstance() { return Holder.INSTANCE; }
    }

    // 3. Enum
    enum EnumSingleton {
        INSTANCE;
        void doWork() {}
    }

    // 4. BROKEN on purpose: no synchronisation
    static final class BrokenSingleton {
        private static BrokenSingleton instance;
        private BrokenSingleton() { LargeFileChunkedUpload.sleepQuietly(50); }
        static BrokenSingleton getInstance() {
            if (instance == null) instance = new BrokenSingleton();
            return instance;
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Thread-Safe Singleton ===\n");
        System.out.println("  Broken   distinct instances: " + race(BrokenSingleton::getInstance));
        System.out.println("  DCL      distinct instances: " + race(DclSingleton::getInstance));
        System.out.println("  Holder   distinct instances: " + race(HolderSingleton::getInstance));
        System.out.println("  Enum     distinct instances: " + race(() -> EnumSingleton.INSTANCE));
    }

    private static int race(Callable<Object> getter) throws Exception {
        Set<Integer> ids = ConcurrentHashMap.newKeySet();
        CyclicBarrier start = new CyclicBarrier(32);
        try (ExecutorService pool = Executors.newFixedThreadPool(32)) {
            for (int i = 0; i < 32; i++) {
                pool.submit(() -> {
                    start.await(); // all 32 threads call getInstance() at the same moment
                    ids.add(System.identityHashCode(getter.call()));
                    return null;
                });
            }
        }
        return ids.size();
    }
}
