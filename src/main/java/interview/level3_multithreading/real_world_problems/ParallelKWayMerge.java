package interview.level3_multithreading.real_world_problems;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/**
 * ============================================================================
 * EXTERNAL SORT — sort a file bigger than RAM (parallel sort + K-way merge)
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * PROBLEM: "Sort a 100 GB file of numbers with 4 GB RAM" / "Merge K sorted
 *           log files from K servers by timestamp."
 *
 * PHASE 1 — SPLIT & SORT (parallel, CPU-bound)
 *   Read chunks that fit in memory (e.g. 500 MB), sort each chunk on a worker
 *   thread, write it as a sorted "run" file.  threads ≈ cores, but memory
 *   bound = threads × chunk size.
 *
 * PHASE 2 — K-WAY MERGE (streaming, I/O-bound)
 *   Open one BufferedReader per run, put the head of each into a
 *   PriorityQueue (min-heap). Repeatedly poll the smallest, write it, push
 *   the next line from the same run.  O(N log K) time, O(K) memory.
 *
 *     run1: 1 4 9 ─┐
 *     run2: 2 3 8 ─┼─▶ min-heap {1,2,5} ─▶ 1 2 3 4 5 ...
 *     run3: 5 6 7 ─┘
 *
 *   If K is huge (10,000 runs), merge hierarchically: merge groups of 100 in
 *   PARALLEL, then merge the results (tree of merges).
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Why not parallelise the final merge?"
 * A: "The final merge is a single ordered output stream — inherently
 *     sequential. You parallelise sorting runs and intermediate merge levels.
 *     (Advanced: range-partition by sampled splitters so each thread merges a
 *     disjoint key range → concatenate outputs.)"
 *
 * Q: "Real-world tools?"
 * A: "Unix `sort` does this already; Spark/Hadoop shuffle is a distributed
 *     external sort; databases use it for ORDER BY beyond work_mem."
 */
public class ParallelKWayMerge {

    private static final int TOTAL = 1_000_000;
    private static final int CHUNK = 100_000; // "fits in memory"

    record Head(long value, int run) {}

    public static void main(String[] args) throws Exception {
        System.out.println("=== External Sort: parallel runs + K-way merge ===\n");
        Path dir = Files.createTempDirectory("extsort");
        Path input = dir.resolve("input.txt");
        Path output = dir.resolve("sorted.txt");
        generate(input);

        long t0 = System.nanoTime();
        List<Path> runs = sortRunsInParallel(input, dir);
        long t1 = System.nanoTime();
        kWayMerge(runs, output);
        long t2 = System.nanoTime();

        System.out.printf("  phase 1: %d sorted runs in %d ms (parallel)%n", runs.size(), (t1 - t0) / 1_000_000);
        System.out.printf("  phase 2: %d-way merge in %d ms (min-heap)%n", runs.size(), (t2 - t1) / 1_000_000);
        System.out.println("  output sorted & complete: " + verify(output));

        try (var files = Files.list(dir)) { files.forEach(p -> p.toFile().delete()); }
        Files.deleteIfExists(dir);
    }

    static List<Path> sortRunsInParallel(Path input, Path dir) throws Exception {
        int cores = Runtime.getRuntime().availableProcessors();
        // Bounded queue: the reader can't get more than `cores` chunks ahead → memory bound
        ExecutorService sorters = new ThreadPoolExecutor(cores, cores, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(cores), new ThreadPoolExecutor.CallerRunsPolicy());
        List<Future<Path>> futures = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(input)) {
            int runNo = 0;
            while (true) {
                long[] chunk = new long[CHUNK];
                int n = 0;
                String line;
                while (n < CHUNK && (line = reader.readLine()) != null) chunk[n++] = Long.parseLong(line);
                if (n == 0) break;
                final int size = n;
                final Path runFile = dir.resolve("run-" + runNo++ + ".txt");
                futures.add(sorters.submit(() -> {
                    Arrays.sort(chunk, 0, size);
                    try (BufferedWriter w = Files.newBufferedWriter(runFile)) {
                        for (int i = 0; i < size; i++) { w.write(Long.toString(chunk[i])); w.newLine(); }
                    }
                    return runFile;
                }));
                if (size < CHUNK) break;
            }
        } finally {
            sorters.shutdown();
        }
        List<Path> runs = new ArrayList<>();
        for (Future<Path> f : futures) runs.add(f.get());
        return runs;
    }

    static void kWayMerge(List<Path> runs, Path output) throws IOException {
        List<BufferedReader> readers = new ArrayList<>();
        try (BufferedWriter out = Files.newBufferedWriter(output)) {
            PriorityQueue<Head> heap = new PriorityQueue<>(Comparator.comparingLong(Head::value));
            for (int i = 0; i < runs.size(); i++) {
                BufferedReader r = Files.newBufferedReader(runs.get(i));
                readers.add(r);
                String first = r.readLine();
                if (first != null) heap.add(new Head(Long.parseLong(first), i));
            }
            while (!heap.isEmpty()) {
                Head h = heap.poll();
                out.write(Long.toString(h.value()));
                out.newLine();
                String next = readers.get(h.run()).readLine();
                if (next != null) heap.add(new Head(Long.parseLong(next), h.run()));
            }
        } finally {
            for (BufferedReader r : readers) r.close();
        }
    }

    static void generate(Path p) throws IOException {
        Random r = new Random(1);
        try (BufferedWriter w = Files.newBufferedWriter(p)) {
            for (int i = 0; i < TOTAL; i++) { w.write(Long.toString(r.nextLong(1_000_000_000L))); w.newLine(); }
        }
    }

    static boolean verify(Path p) throws IOException {
        try (BufferedReader r = Files.newBufferedReader(p)) {
            long prev = Long.MIN_VALUE, count = 0;
            String line;
            while ((line = r.readLine()) != null) {
                long v = Long.parseLong(line);
                if (v < prev) return false;
                prev = v;
                count++;
            }
            return count == TOTAL;
        }
    }
}
