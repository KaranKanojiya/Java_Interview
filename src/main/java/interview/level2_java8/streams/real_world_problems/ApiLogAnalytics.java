package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #7 API ACCESS-LOG ANALYTICS — top-K endpoints, avg & p95 latency, error rate
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   Lines like "GET /api/orders 200 120" (method, path, status, latencyMs).
 *   1) Top-K endpoints by hit count
 *   2) Average and p95 latency per endpoint
 *   3) Error rate (5xx %) per endpoint
 *
 * KEY APIS
 *   groupingBy(path, counting())                  → hits
 *   groupingBy(path, averagingInt(latency))       → avg
 *   groupingBy(path, mapping(latency, toList()))  → sort list → p95
 *   groupingBy(path, partitioningBy(is5xx, counting()))
 *   Top-K: entrySet().stream().sorted(comparingByValue().reversed()).limit(K)
 *
 * p95 (nearest-rank): sort ascending, index = ceil(0.95 * n) - 1
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "/api/orders/123 and /api/orders/456 are the same endpoint."
 *     → Normalize before grouping: replaceAll("/\\d+", "/{id}") (and UUIDs).
 *       See normalize().
 *
 * F2: "Top-K over 100M distinct keys — sorting all is O(n log n)."
 *     → Min-heap PriorityQueue of size K: O(n log K). See topKHeap().
 *
 * F3: "Ties in top-K?" → add a secondary comparator (alphabetical) so the
 *       output is deterministic. Done in topK().
 *
 * F4: "p95 over billions of requests?" → can't keep all latencies;
 *       use histograms / HdrHistogram / t-digest (Micrometer, Prometheus
 *       histogram_quantile). Averages hide tail latency — that's why p95/p99.
 *
 * F5: "Group by method + path?" → composite key: record Key(method, path)
 *       or groupingBy(method, groupingBy(path, ...)) for nested maps.
 *
 * F6: "Use one pass for everything?" → collect into IntSummaryStatistics
 *       via summarizingInt(latency) → count, min, max, avg in one go.
 * ============================================================================
 */
public class ApiLogAnalytics {

    record Req(String method, String path, int status, int latencyMs) {
        static final Pattern LINE = Pattern.compile("^(\\w+)\\s+(\\S+)\\s+(\\d{3})\\s+(\\d+)$");

        static Optional<Req> parse(String l) {
            Matcher m = LINE.matcher(l.trim());
            if (!m.matches()) return Optional.empty();
            return Optional.of(new Req(m.group(1), normalize(m.group(2)),
                    Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4))));
        }
    }

    // F1
    static String normalize(String path) {
        return path.replaceAll("/[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}", "/{uuid}")
                   .replaceAll("/\\d+", "/{id}");
    }

    static List<Req> parseAll(List<String> lines) {
        return lines.stream().map(Req::parse).flatMap(Optional::stream).toList();
    }

    static List<Map.Entry<String, Long>> topK(List<Req> reqs, int k) {
        return reqs.stream()
                .collect(Collectors.groupingBy(Req::path, Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(k)
                .toList();
    }

    // F2
    static List<String> topKHeap(Map<String, Long> counts, int k) {
        PriorityQueue<Map.Entry<String, Long>> heap = new PriorityQueue<>(Map.Entry.comparingByValue());
        for (Map.Entry<String, Long> e : counts.entrySet()) {
            heap.offer(e);
            if (heap.size() > k) heap.poll();          // drop the smallest
        }
        List<String> out = new ArrayList<>();
        while (!heap.isEmpty()) out.add(heap.poll().getKey());
        Collections.reverse(out);
        return out;
    }

    static int percentile(List<Integer> values, double p) {
        List<Integer> s = values.stream().sorted().toList();
        int idx = (int) Math.ceil(p * s.size()) - 1;
        return s.get(Math.max(0, idx));
    }

    public static void main(String[] args) {
        List<String> lines = List.of(
                "GET /api/orders/101 200 120", "GET /api/orders/102 200 80", "GET /api/orders/103 500 900",
                "POST /api/orders 201 200", "GET /api/users/7 200 40", "GET /api/users/8 200 60",
                "GET /api/orders/104 200 100", "GET /api/products 200 30", "GET /api/products 503 1500",
                "garbage line", "GET /api/users/9 200 50", "GET /api/orders/105 200 110");

        List<Req> reqs = parseAll(lines);
        System.out.println("Parsed " + reqs.size() + "/" + lines.size() + " lines (malformed skipped)");

        System.out.println("\nTop-3 endpoints: " + topK(reqs, 3));
        System.out.println("F2 heap top-3:   " + topKHeap(
                reqs.stream().collect(Collectors.groupingBy(Req::path, Collectors.counting())), 3));

        Map<String, List<Integer>> latencies = reqs.stream().collect(Collectors.groupingBy(
                Req::path, TreeMap::new, Collectors.mapping(Req::latencyMs, Collectors.toList())));
        Map<String, IntSummaryStatistics> stats = reqs.stream().collect(Collectors.groupingBy(
                Req::path, Collectors.summarizingInt(Req::latencyMs)));
        Map<String, Map<Boolean, Long>> errors = reqs.stream().collect(Collectors.groupingBy(
                Req::path, Collectors.partitioningBy(r -> r.status() >= 500, Collectors.counting())));

        System.out.println("\nEndpoint              hits   avg   p95   max  5xx%");
        latencies.forEach((path, lat) -> {
            IntSummaryStatistics st = stats.get(path);
            Map<Boolean, Long> e = errors.get(path);
            System.out.printf("%-20s %5d %5.0f %5d %5d %5.1f%n", path, st.getCount(), st.getAverage(),
                    percentile(lat, 0.95), st.getMax(), 100.0 * e.get(true) / st.getCount());
        });

        System.out.println("\nF5 nested method → path → hits: " + reqs.stream().collect(Collectors.groupingBy(
                Req::method, TreeMap::new, Collectors.groupingBy(Req::path, TreeMap::new, Collectors.counting()))));
    }
}
