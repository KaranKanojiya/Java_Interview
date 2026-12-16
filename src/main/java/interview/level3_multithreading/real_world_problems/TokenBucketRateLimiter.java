package interview.level3_multithreading.real_world_problems;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ============================================================================
 * RATE LIMITER — Token bucket, thread-safe, lock-free
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * PROBLEM: "A 3rd-party API allows 10 requests/sec. 50 threads want to call it."
 *
 * ALGORITHMS
 * ──────────
 *   ┌────────────────────┬──────────────────────────────────────────────────┐
 *   │ Fixed window       │ counter reset every second; burst at boundaries  │
 *   │ Sliding window log │ store timestamps; exact but memory-heavy         │
 *   │ Token bucket       │ tokens refill at rate r, capacity b → allows     │
 *   │                    │ bursts up to b, average rate r  (implemented)    │
 *   │ Leaky bucket       │ queue drained at constant rate → smooth output   │
 *   └────────────────────┴──────────────────────────────────────────────────┘
 *
 * IMPLEMENTATION TRICK: no background refill thread. Refill lazily on each
 * call: tokens += elapsed × rate. State update via synchronized (simple) or
 * CAS on an AtomicLong (below: lock-free "next free slot" variant).
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Why is Semaphore alone not a rate limiter?"
 * A: "Semaphore limits CONCURRENCY (how many at the same time), not RATE
 *     (how many per second). 10 permits with 1 ms calls = 10,000 req/s."
 *
 * Q: "How do you rate-limit across 20 service instances?"
 * A: "Local limiters don't add up correctly. Use a shared store: Redis
 *     INCR + EXPIRE (fixed window) or a Lua script for token bucket, or an
 *     API gateway (Kong, AWS API Gateway, Envoy). Libraries: Bucket4j,
 *     Resilience4j RateLimiter, Guava RateLimiter (local)."
 *
 * Q: "tryAcquire vs acquire?"
 * A: "tryAcquire → reject immediately (HTTP 429) — for servers protecting
 *     themselves. acquire → wait for a token — for clients calling a
 *     limited downstream."
 */
public class TokenBucketRateLimiter {

    private final long capacity;
    private final double refillPerNano;
    private double tokens;
    private long lastRefill;

    public TokenBucketRateLimiter(long capacity, long tokensPerSecond) {
        this.capacity = capacity;
        this.refillPerNano = tokensPerSecond / 1e9;
        this.tokens = capacity;
        this.lastRefill = System.nanoTime();
    }

    public synchronized boolean tryAcquire() {
        refill();
        if (tokens >= 1) {
            tokens -= 1;
            return true;
        }
        return false;
    }

    public void acquire() throws InterruptedException {
        while (true) {
            long waitNanos;
            synchronized (this) {
                refill();
                if (tokens >= 1) {
                    tokens -= 1;
                    return;
                }
                waitNanos = (long) ((1 - tokens) / refillPerNano);
            }
            TimeUnit.NANOSECONDS.sleep(waitNanos); // sleep OUTSIDE the lock
        }
    }

    private void refill() {
        long now = System.nanoTime();
        tokens = Math.min(capacity, tokens + (now - lastRefill) * refillPerNano);
        lastRefill = now;
    }

    /** Lock-free alternative: each caller reserves the next time slot with CAS. */
    static final class SmoothRateLimiter {
        private final long intervalNanos;
        private final AtomicLong nextFreeSlot = new AtomicLong(System.nanoTime());

        SmoothRateLimiter(long permitsPerSecond) { this.intervalNanos = 1_000_000_000L / permitsPerSecond; }

        void acquire() throws InterruptedException {
            long now = System.nanoTime();
            long slot = nextFreeSlot.getAndAccumulate(now, (prev, n) -> Math.max(prev, n) + intervalNanos) ;
            long myTime = Math.max(slot, now);
            long wait = myTime - now;
            if (wait > 0) TimeUnit.NANOSECONDS.sleep(wait);
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Token Bucket Rate Limiter ===\n");

        TokenBucketRateLimiter server = new TokenBucketRateLimiter(5, 10);
        AtomicInteger accepted = new AtomicInteger(), rejected = new AtomicInteger();
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            for (int i = 0; i < 100; i++) {
                pool.submit(() -> {
                    if (server.tryAcquire()) accepted.incrementAndGet(); else rejected.incrementAndGet();
                });
            }
        }
        System.out.printf("  tryAcquire burst of 100: accepted=%d (≈ capacity 5), rejected(429)=%d%n",
                accepted.get(), rejected.get());

        TokenBucketRateLimiter client = new TokenBucketRateLimiter(1, 10);
        long start = System.nanoTime();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                pool.submit(() -> { client.acquire(); return null; });
            }
        }
        System.out.printf("  acquire 20 calls @10/s (token bucket): %d ms (expect ≈1900)%n",
                (System.nanoTime() - start) / 1_000_000);

        SmoothRateLimiter smooth = new SmoothRateLimiter(20);
        start = System.nanoTime();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                pool.submit(() -> { smooth.acquire(); return null; });
            }
        }
        System.out.printf("  acquire 20 calls @20/s (CAS smooth) : %d ms (expect ≈1000)%n",
                (System.nanoTime() - start) / 1_000_000);
    }
}
