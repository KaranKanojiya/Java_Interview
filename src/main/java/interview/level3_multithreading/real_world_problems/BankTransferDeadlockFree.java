package interview.level3_multithreading.real_world_problems;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;

/**
 * ============================================================================
 * BANK TRANSFER WITHOUT DEADLOCK — lock ordering & tryLock with timeout
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * THE BUG:
 *   transfer(A, B): lock(A) → lock(B)
 *   transfer(B, A): lock(B) → lock(A)      ← both wait forever = DEADLOCK
 *
 * Coffman conditions (ALL four needed for deadlock — break ONE):
 *   mutual exclusion · hold-and-wait · no preemption · CIRCULAR WAIT
 *
 * FIXES
 * ─────
 *   1) GLOBAL LOCK ORDER (break circular wait) — always lock the account with
 *      the smaller id first. Implemented: transferOrdered().
 *   2) tryLock(timeout) + back off + retry (break hold-and-wait).
 *      Implemented: transferTryLock().
 *   3) Single lock for all accounts — correct, but no parallelism.
 *   4) In a DB: SELECT ... FOR UPDATE ordered by id, or optimistic locking
 *      with a @Version column + retry.
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "How do you detect a deadlock in production?"
 * A: "jstack <pid> / jcmd <pid> Thread.print prints 'Found one Java-level
 *     deadlock'. Programmatically: ThreadMXBean.findDeadlockedThreads()."
 *
 * Q: "What invariant proves correctness?"
 * A: "Total money across all accounts is constant. Run thousands of random
 *     concurrent transfers and assert the sum is unchanged (done below)."
 *
 * Q: "Why BigDecimal?"
 * A: "double can't represent 0.1 exactly → rounding errors on money."
 */
public class BankTransferDeadlockFree {

    static final class Account {
        final int id;
        private BigDecimal balance;
        final ReentrantLock lock = new ReentrantLock();

        Account(int id, long balance) { this.id = id; this.balance = BigDecimal.valueOf(balance); }
        BigDecimal balance() { return balance; }
    }

    static boolean transferOrdered(Account from, Account to, BigDecimal amount) {
        if (from == to) return false;
        Account first = from.id < to.id ? from : to;   // global order by id
        Account second = from.id < to.id ? to : from;
        first.lock.lock();
        try {
            second.lock.lock();
            try {
                return move(from, to, amount);
            } finally {
                second.lock.unlock();
            }
        } finally {
            first.lock.unlock();
        }
    }

    static boolean transferTryLock(Account from, Account to, BigDecimal amount) throws InterruptedException {
        if (from == to) return false;
        while (true) {
            if (from.lock.tryLock(10, TimeUnit.MILLISECONDS)) {
                try {
                    if (to.lock.tryLock()) { // don't wait while holding `from` (breaks hold-and-wait)
                        try {
                            return move(from, to, amount);
                        } finally {
                            to.lock.unlock();
                        }
                    }
                } finally {
                    from.lock.unlock();
                }
            }
            // random back-off avoids livelock (threads retrying in lock-step)
            LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(10_000, 100_000));
        }
    }

    private static boolean move(Account from, Account to, BigDecimal amount) {
        if (from.balance.compareTo(amount) < 0) return false; // insufficient funds
        from.balance = from.balance.subtract(amount);
        to.balance = to.balance.add(amount);
        return true;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Bank Transfer Without Deadlock ===\n");
        run("lock ordering", (a, b, amt) -> transferOrdered(a, b, amt));
        run("tryLock+backoff", BankTransferDeadlockFree::transferTryLock);
    }

    @FunctionalInterface
    interface Transfer { boolean apply(Account a, Account b, BigDecimal amt) throws Exception; }

    private static void run(String name, Transfer transfer) throws Exception {
        List<Account> accounts = IntStream.range(0, 5).mapToObj(i -> new Account(i, 1_000)).toList();
        BigDecimal before = total(accounts);
        long start = System.nanoTime();

        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 50_000; i++) {
                pool.submit(() -> {
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    Account a = accounts.get(r.nextInt(accounts.size()));
                    Account b = accounts.get(r.nextInt(accounts.size()));
                    return transfer.apply(a, b, BigDecimal.valueOf(r.nextInt(1, 100)));
                });
            }
        }
        System.out.printf("  %-16s total before=%s after=%s  invariant=%s  (%d ms)%n",
                name, before, total(accounts), before.equals(total(accounts)),
                (System.nanoTime() - start) / 1_000_000);
    }

    private static BigDecimal total(List<Account> accounts) {
        return accounts.stream().map(Account::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
