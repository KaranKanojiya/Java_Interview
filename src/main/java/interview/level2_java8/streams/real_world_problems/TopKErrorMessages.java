package interview.level2_java8.streams.real_world_problems;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * ============================================================================
 * #14 TOP-K ERROR MESSAGES FROM APPLICATION LOGS
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   Log lines: "2026-12-16T10:00:01 ERROR [PaymentService] Timeout calling bank txn=8812"
 *   Find the top-K most frequent ERROR messages. Messages differing only by
 *   ids/numbers are the SAME error ("txn=8812" vs "txn=9001").
 *
 * KEY STEPS
 *   1) parse with a regex (timestamp, level, service, message)
 *   2) filter level == ERROR
 *   3) NORMALIZE message: numbers → <N>, UUIDs → <UUID>, quoted → <S>
 *   4) groupingBy(normalized, counting()) → sort desc → limit(K)
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Top-K PER SERVICE." → groupingBy(service, groupingBy(msg, counting()))
 *       then top-K inside each inner map. See topKPerService().
 *
 * F2: "The log file is 50 GB."
 *     → Files.lines(path) is LAZY — streams line by line, never loads the
 *       whole file. Use try-with-resources (it holds a file handle).
 *       Memory is O(#distinct normalized messages), not O(lines). See fromFile().
 *
 * F3: "Multi-line stack traces?" → lines not starting with a timestamp
 *       belong to the previous entry; fold them with a loop (stateful), or
 *       just count the header line only.
 *
 * F4: "Too many distinct messages to count exactly?" → Count-Min Sketch +
 *       min-heap (approximate heavy hitters), or Space-Saving algorithm.
 *
 * F5: "Errors per minute (spike detection)?" → key = ts.substring(0,16)
 *       (yyyy-MM-ddTHH:mm) → TreeMap counts. See errorsPerMinute().
 *
 * F6: "Parallel stream for speed?" → works (groupingByConcurrent), but I/O
 *       usually dominates; measure first.
 * ============================================================================
 */
public class TopKErrorMessages {

    record LogLine(String ts, String level, String service, String message) {
        static final Pattern P = Pattern.compile("^(\\S+)\\s+(\\w+)\\s+\\[(\\w+)]\\s+(.*)$");

        static Optional<LogLine> parse(String line) {
            Matcher m = P.matcher(line);
            return m.matches()
                    ? Optional.of(new LogLine(m.group(1), m.group(2), m.group(3), normalize(m.group(4))))
                    : Optional.empty();
        }
    }

    static String normalize(String msg) {
        return msg.replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}", "<UUID>")
                  .replaceAll("'[^']*'", "<S>")
                  .replaceAll("\\d+", "<N>");
    }

    static Stream<LogLine> errors(Stream<String> lines) {
        return lines.map(LogLine::parse).flatMap(Optional::stream).filter(l -> l.level().equals("ERROR"));
    }

    static List<Map.Entry<String, Long>> topK(Map<String, Long> counts, int k) {
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(k).toList();
    }

    // F1
    static Map<String, List<Map.Entry<String, Long>>> topKPerService(List<String> lines, int k) {
        Map<String, Map<String, Long>> nested = errors(lines.stream()).collect(Collectors.groupingBy(
                LogLine::service, TreeMap::new, Collectors.groupingBy(LogLine::message, Collectors.counting())));
        Map<String, List<Map.Entry<String, Long>>> out = new TreeMap<>();
        nested.forEach((svc, counts) -> out.put(svc, topK(counts, k)));
        return out;
    }

    // F2
    static List<Map.Entry<String, Long>> fromFile(Path file, int k) throws IOException {
        try (Stream<String> lines = Files.lines(file)) {
            return topK(errors(lines).collect(Collectors.groupingBy(LogLine::message, Collectors.counting())), k);
        }
    }

    // F5
    static Map<String, Long> errorsPerMinute(List<String> lines) {
        return errors(lines.stream()).collect(Collectors.groupingBy(
                l -> l.ts().substring(0, 16), TreeMap::new, Collectors.counting()));
    }

    public static void main(String[] args) throws IOException {
        List<String> lines = List.of(
                "2026-12-16T10:00:01 ERROR [PaymentService] Timeout calling bank txn=8812",
                "2026-12-16T10:00:05 INFO [PaymentService] Payment ok txn=8813",
                "2026-12-16T10:00:09 ERROR [PaymentService] Timeout calling bank txn=9001",
                "2026-12-16T10:00:40 ERROR [SearchService] Index 'products' not found",
                "2026-12-16T10:01:02 ERROR [PaymentService] Timeout calling bank txn=9100",
                "2026-12-16T10:01:03 ERROR [OrderService] Order 3f2a9c1e-1111-2222-3333-444455556666 failed: stock=0",
                "2026-12-16T10:01:04 ERROR [OrderService] Order 9b8a7c6d-aaaa-bbbb-cccc-ddddeeeeffff failed: stock=0",
                "2026-12-16T10:01:30 ERROR [SearchService] Index 'users' not found",
                "    at com.foo.Bar.baz(Bar.java:42)",                   // stack-trace line → skipped (F3)
                "2026-12-16T10:02:00 WARN [SearchService] Slow query 1200ms");

        Map<String, Long> counts = errors(lines.stream())
                .collect(Collectors.groupingBy(LogLine::message, Collectors.counting()));
        System.out.println("Top-3 errors:");
        topK(counts, 3).forEach(e -> System.out.printf("  %2d × %s%n", e.getValue(), e.getKey()));

        System.out.println("\nF1 top-1 per service: " + topKPerService(lines, 1));
        System.out.println("F5 errors per minute: " + errorsPerMinute(lines));

        Path tmp = Files.createTempFile("app", ".log");
        try {
            Files.write(tmp, lines);
            System.out.println("F2 from file (lazy Files.lines): " + fromFile(tmp, 2));
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
