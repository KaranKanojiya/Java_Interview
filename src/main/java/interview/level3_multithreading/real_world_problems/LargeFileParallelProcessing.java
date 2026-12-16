package interview.level3_multithreading.real_world_problems;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * PROCESSING A MULTI-GB LOG / CSV FILE IN PARALLEL ("1 Billion Row Challenge")
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * TASK (demo): file of "city;temperature" lines → min / mean / max per city.
 *
 * OPTIONS FROM SIMPLE → FASTEST
 * ─────────────────────────────
 *   1) BufferedReader / Files.lines() — single thread, streams line by line,
 *      constant memory. Fine up to a few GB if CPU per line is low.
 *   2) Files.lines().parallel() — works, but splitting a stream of unknown
 *      size is poor; usually disappointing speed-up.
 *   3) SPLIT BY BYTE RANGE (implemented):
 *        - size / N → N segments
 *        - move each boundary FORWARD to the next '\n' so no line is cut
 *        - each thread mmaps (FileChannel.map) or reads ITS segment
 *        - each thread aggregates into a LOCAL HashMap
 *        - merge the N maps at the end
 *   4) Producer-consumer: 1 reader thread reads big blocks → queue → N parsers.
 *      Use when the source is a stream (S3, socket) that can't be seeked.
 *
 *   ┌───────────────────────── 8 GB file ─────────────────────────┐
 *   │ seg0 ...\n│ seg1 ......\n│ seg2 ...\n│ seg3 .........\n     │
 *   └─────┬───────────┬────────────┬────────────┬──────────────────┘
 *         ▼           ▼            ▼            ▼   (aligned to '\n')
 *      local map   local map    local map    local map
 *         └───────────┴─────┬──────┴────────────┘
 *                           ▼  merge
 *                       final result
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "Why memory-mapped files?"
 * A: "The OS pages data in lazily from the page cache; no copy into a Java
 *     heap buffer; reads look like array access. Heap usage stays tiny even
 *     for a 50 GB file. Limit: one MappedByteBuffer ≤ 2 GB → map per segment
 *     (or use the Java 22 FFM API MemorySegment for > 2 GB mappings)."
 *
 * Q: "How do you make sure a line isn't split between two threads?"
 * A: "Compute naive boundaries, then for each boundary scan forward to the
 *     next newline. Segment i = [alignedStart(i), alignedStart(i+1))."
 *
 * Q: "Why local maps instead of one ConcurrentHashMap?"
 * A: "No contention in the hot loop. CHM.merge() on every line works but is
 *     several times slower. Merge N small maps once at the end."
 *
 * Q: "Is it CPU-bound or I/O-bound?"
 * A: "On SSD + warm page cache it's CPU-bound (parsing) → threads ≈ cores.
 *     On HDD/network storage it's I/O-bound → parallel reads may not help;
 *     use one sequential reader + parallel parsers (option 4)."
 */
public class LargeFileParallelProcessing {

    record Stats(double min, double max, double sum, long count) {
        Stats add(double v) { return new Stats(Math.min(min, v), Math.max(max, v), sum + v, count + 1); }
        Stats merge(Stats o) { return new Stats(Math.min(min, o.min), Math.max(max, o.max), sum + o.sum, count + o.count); }
        static Stats of(double v) { return new Stats(v, v, v, 1); }
        @Override public String toString() { return String.format("%.1f/%.1f/%.1f", min, sum / count, max); }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Large File Parallel Processing ===\n");
        Path file = generate(2_000_000);
        System.out.printf("  generated %,d bytes%n", Files.size(file));

        long t0 = System.nanoTime();
        Map<String, Stats> sequential = sequential(file);
        long t1 = System.nanoTime();
        Map<String, Stats> parallel = parallelMmap(file, Runtime.getRuntime().availableProcessors());
        long t2 = System.nanoTime();

        System.out.printf("  sequential BufferedReader : %d ms%n", (t1 - t0) / 1_000_000);
        System.out.printf("  parallel mmap segments    : %d ms%n", (t2 - t1) / 1_000_000);
        System.out.println("  results equal: " + sameCounts(sequential, parallel));
        System.out.println("  sample (min/mean/max): " + new TreeMap<>(parallel).entrySet().stream()
                .limit(3).map(Object::toString).collect(Collectors.joining(", ")));
        Files.deleteIfExists(file);
    }

    static Map<String, Stats> sequential(Path file) throws IOException {
        Map<String, Stats> map = new HashMap<>();
        try (var reader = Files.newBufferedReader(file)) {
            String line;
            while ((line = reader.readLine()) != null) {
                int sep = line.indexOf(';');
                double v = Double.parseDouble(line.substring(sep + 1));
                map.merge(line.substring(0, sep), Stats.of(v), Stats::merge);
            }
        }
        return map;
    }

    static Map<String, Stats> parallelMmap(Path file, int threads) throws Exception {
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ);
             ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            long size = ch.size();
            long[] bounds = alignedBoundaries(ch, size, threads);

            List<Future<Map<String, Stats>>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                long start = bounds[i], end = bounds[i + 1];
                if (start >= end) continue;
                futures.add(pool.submit(() -> processSegment(ch.map(FileChannel.MapMode.READ_ONLY, start, end - start))));
            }

            Map<String, Stats> result = new HashMap<>();
            for (Future<Map<String, Stats>> f : futures) {
                f.get().forEach((k, v) -> result.merge(k, v, Stats::merge));
            }
            return result;
        }
    }

    /** Boundary i is moved forward to just after the next '\n'. */
    static long[] alignedBoundaries(FileChannel ch, long size, int n) throws IOException {
        long[] b = new long[n + 1];
        b[n] = size;
        java.nio.ByteBuffer one = java.nio.ByteBuffer.allocate(1);
        for (int i = 1; i < n; i++) {
            long pos = Math.max(size * i / n, b[i - 1]);
            while (pos < size) {
                one.clear();
                ch.read(one, pos++);
                if (one.get(0) == '\n') break;
            }
            b[i] = pos;
        }
        return b;
    }

    static Map<String, Stats> processSegment(MappedByteBuffer buf) {
        Map<String, Stats> local = new HashMap<>(); // thread-confined → no locking
        byte[] line = new byte[256];
        int len = 0;
        while (buf.hasRemaining()) {
            byte c = buf.get();
            if (c == '\n') {
                parseInto(local, line, len);
                len = 0;
            } else {
                line[len++] = c;
            }
        }
        if (len > 0) parseInto(local, line, len);
        return local;
    }

    private static void parseInto(Map<String, Stats> map, byte[] line, int len) {
        int sep = 0;
        while (line[sep] != ';') sep++;
        String city = new String(line, 0, sep);
        double v = Double.parseDouble(new String(line, sep + 1, len - sep - 1));
        Stats s = map.get(city);
        map.put(city, s == null ? Stats.of(v) : s.add(v));
    }

    static Path generate(int rows) throws IOException {
        String[] cities = {"Pune", "Mumbai", "Delhi", "Bengaluru", "Chennai", "Hyderabad", "Kolkata", "Jaipur"};
        Path p = Files.createTempFile("measurements", ".txt");
        Random r = new Random(7);
        try (BufferedWriter w = Files.newBufferedWriter(p)) {
            for (int i = 0; i < rows; i++) {
                w.write(cities[r.nextInt(cities.length)]);
                w.write(';');
                w.write(String.format("%.1f", r.nextDouble() * 50 - 5).replace(',', '.'));
                w.write('\n');
            }
        }
        return p;
    }

    private static boolean sameCounts(Map<String, Stats> a, Map<String, Stats> b) {
        if (!a.keySet().equals(b.keySet())) return false;
        return a.keySet().stream().allMatch(k -> a.get(k).count() == b.get(k).count()
                && a.get(k).min() == b.get(k).min() && a.get(k).max() == b.get(k).max());
    }
}
