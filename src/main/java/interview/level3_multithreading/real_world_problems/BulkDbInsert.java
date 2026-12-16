package interview.level3_multithreading.real_world_problems;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * ============================================================================
 * BULK INSERT OF 10M ROWS — Batching + parallel writers + bounded pipeline
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * PROBLEM: "Load a 10M-row CSV into PostgreSQL/MySQL as fast as possible."
 *
 * ORDER OF IMPACT (say this in the interview — threads are NOT the first fix!)
 * ────────────────────────────────────────────────────────────────────────────
 *   1. Batch:  PreparedStatement.addBatch() × 1000 → executeBatch()
 *              (MySQL: rewriteBatchedStatements=true; Postgres: reWriteBatchedInserts=true)
 *   2. One transaction per batch, autoCommit=false (not one per row)
 *   3. Native bulk loaders win by far: Postgres COPY, MySQL LOAD DATA INFILE
 *   4. THEN parallelise: K writer threads, each with ITS OWN connection
 *      (K ≤ pool size, typically 4–8; beyond that DB lock/IO contention)
 *   5. Drop/disable secondary indexes during load, rebuild after
 *
 * PIPELINE (implemented with a fake DB):
 *
 *   reader thread ──rows──▶ [batch of 1000] ──▶ BlockingQueue(cap=K*2) ──▶ K writers
 *                                                  ▲ back-pressure           │
 *                                                  └── reader blocks if DB   ▼
 *                                                      is slower       executeBatch()
 *
 *   JDBC sketch for each writer:
 *     try (Connection c = ds.getConnection()) {
 *         c.setAutoCommit(false);
 *         try (PreparedStatement ps = c.prepareStatement("INSERT INTO t(a,b) VALUES (?,?)")) {
 *             for (Row r : batch) { ps.setLong(1, r.id()); ps.setString(2, r.name()); ps.addBatch(); }
 *             ps.executeBatch();
 *             c.commit();
 *         } catch (SQLException e) { c.rollback(); retry or dead-letter the batch }
 *     }
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Can threads share one JDBC Connection?"
 * A: "No — Connection is not meant for concurrent use; transactions would
 *     interleave. One connection per thread from a pool (HikariCP)."
 *
 * Q: "What if batch 4,213 fails?"
 * A: "Rollback just that batch. Retry it; if it still fails, split it to find
 *     the bad row(s) and write them to an error table / dead-letter file.
 *     Make the load idempotent (UPSERT / ON CONFLICT DO NOTHING) so retries
 *     and restarts don't create duplicates."
 *
 * Q: "Spring way?"
 * A: "Spring Batch: chunk-oriented step (reader → processor → writer, commit
 *     interval = chunk size), partitioned / multi-threaded steps,
 *     restartability via JobRepository. JdbcTemplate.batchUpdate for simple
 *     cases. Avoid JPA saveAll() for millions of rows (persistence context
 *     bloat) unless you flush/clear every batch with hibernate.jdbc.batch_size."
 */
public class BulkDbInsert {

    private static final int TOTAL_ROWS = 200_000;
    private static final int BATCH_SIZE = 1_000;
    private static final int WRITERS = 4;
    private static final List<Row> POISON = List.of();

    record Row(long id, String name) {}

    public static void main(String[] args) throws Exception {
        System.out.println("=== Bulk DB Insert ===\n");
        FakeDatabase db = new FakeDatabase(WRITERS);

        long t0 = System.nanoTime();
        singleThreadRowByRow(db, 500);
        long rowByRowMs = (System.nanoTime() - t0) / 1_000_000;
        System.out.printf("  row-by-row, 1 thread : 500 rows in %d ms → extrapolated %,d ms for %,d rows%n",
                rowByRowMs, rowByRowMs * TOTAL_ROWS / 500, TOTAL_ROWS);

        db.reset();
        t0 = System.nanoTime();
        parallelBatched(db);
        System.out.printf("  batched x%d writers  : %,d rows in %d ms (batches=%d, failedBatchesRetried=%d)%n",
                WRITERS, db.rowCount(), (System.nanoTime() - t0) / 1_000_000, db.batches.get(), db.retries.get());
    }

    static void singleThreadRowByRow(FakeDatabase db, int rows) throws Exception {
        for (int i = 0; i < rows; i++) db.executeBatch(List.of(new Row(i, "name-" + i)));
    }

    static void parallelBatched(FakeDatabase db) throws Exception {
        BlockingQueue<List<Row>> queue = new ArrayBlockingQueue<>(WRITERS * 2);

        try (ExecutorService writers = Executors.newFixedThreadPool(WRITERS)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int w = 0; w < WRITERS; w++) {
                futures.add(writers.submit(() -> {
                    while (true) {
                        List<Row> batch = queue.take();
                        if (batch == POISON) return null;
                        writeWithRetry(db, batch);
                    }
                }));
            }

            // Reader (in real life: BufferedReader over the CSV — streaming, constant memory)
            List<Row> batch = new ArrayList<>(BATCH_SIZE);
            for (long id = 0; id < TOTAL_ROWS; id++) {
                batch.add(new Row(id, "name-" + id));
                if (batch.size() == BATCH_SIZE) {
                    queue.put(batch);
                    batch = new ArrayList<>(BATCH_SIZE);
                }
            }
            if (!batch.isEmpty()) queue.put(batch);
            for (int w = 0; w < WRITERS; w++) queue.put(POISON);

            for (Future<?> f : futures) f.get(); // surface writer exceptions
        }
    }

    static void writeWithRetry(FakeDatabase db, List<Row> batch) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                db.executeBatch(batch);
                return;
            } catch (TransientDbException e) {
                db.retries.incrementAndGet();
                if (attempt == 5) throw e;
                Thread.sleep(10L * attempt);
            }
        }
    }

    static class TransientDbException extends Exception {
        TransientDbException(String m) { super(m); }
    }

    /** Round-trip cost dominates; batching amortises it. Semaphore = connection pool. */
    static class FakeDatabase {
        private final Semaphore connections;
        private final ConcurrentHashMap<Long, Row> table = new ConcurrentHashMap<>();
        final AtomicInteger batches = new AtomicInteger();
        final AtomicInteger retries = new AtomicInteger();
        private final LongAdder calls = new LongAdder();

        FakeDatabase(int poolSize) { this.connections = new Semaphore(poolSize); }

        void executeBatch(List<Row> rows) throws Exception {
            connections.acquire();
            try {
                calls.increment();
                LargeFileChunkedUpload.sleepQuietly(1); // ~1 ms network round trip
                if (rows.size() > 1 && ThreadLocalRandom.current().nextInt(50) == 0) {
                    throw new TransientDbException("deadlock detected, rolled back");
                }
                for (Row r : rows) table.putIfAbsent(r.id(), r); // idempotent: retry-safe
                if (rows.size() > 1) batches.incrementAndGet();
            } finally {
                connections.release();
            }
        }

        int rowCount() { return table.size(); }

        void reset() { table.clear(); batches.set(0); retries.set(0); }
    }
}
