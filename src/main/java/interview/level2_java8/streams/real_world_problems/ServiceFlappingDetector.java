package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * ============================================================================
 * #1 SERVICE FLAPPING DETECTOR  (asked in a real interview)
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   Input lines "ServiceName:timestamp:STATUS" (UP/DOWN), possibly interleaved.
 *   A service is FLAPPING if every status differs from its previous one
 *   (UP→DOWN→UP→DOWN). If any two consecutive statuses are equal → STABLE.
 *
 *   PaymentService   UP → UP → DOWN → UP      → Stable   (90 & 100 both UP)
 *   SearchService    DOWN → UP → DOWN → UP    → Flapping
 *   InventoryService UP → DOWN → UP → DOWN    → Flapping
 *
 * PATTERN (same for all 14 problems in this package)
 *   parse → group by key → sort by time → walk adjacent pairs → collect
 *
 * THE COMMON BUG
 *   Comparing with the previous LINE instead of the previous status OF THE
 *   SAME SERVICE. Lines are interleaved, so you need per-key state
 *   (Map<service, lastStatus>) or groupingBy first.
 *
 * COMPLEXITY  Stream: O(n log n) (sort) · Loop on sorted input: O(n), O(#services)
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Each service now runs multiple INSTANCES (PaymentService#i1). Report how
 *      many instances are flapping per service."
 *     → Group by (service, instance) to decide per instance, then roll up
 *       with groupingBy(service, partitioningBy(flapping)). See instanceReport().
 *
 * F2: "Input isn't sorted by timestamp."
 *     → Stream version sorts first. Loop version needs a sort (or per-service
 *       TreeMap<ts,status>) — otherwise answers are wrong.
 *
 * F3: "'Every change' is too strict. Use Nagios-style: flapping if ≥ 60% of
 *      adjacent pairs are transitions."
 *     → flapRatio = transitions / (n-1). See relaxedFlapping().
 *
 * F4: "Input is an infinite stream (Kafka). Memory?"
 *     → Loop version: O(1) state per service (lastStatus + flag). Never
 *       buffer all events. Stream groupingBy needs everything in memory.
 *
 * F5: "Malformed lines?"  → check parts.length == 3, wrap parseInt in
 *       try/catch, log and skip. See parseSafely().
 *
 * F6: "Service with only ONE record?"
 *     → IntStream.range(1,1) is empty → allMatch == true → "Flapping".
 *       Clarify with interviewer; usually report "Insufficient data" (done here).
 *
 * F7: "New statuses like DEGRADED?" → model status as an enum; the
 *       "differs from previous" rule still works unchanged.
 * ============================================================================
 */
public class ServiceFlappingDetector {

    record Event(String service, int ts, String status) {}

    static List<Event> parseSafely(List<String> lines) {
        List<Event> out = new ArrayList<>();
        for (String line : lines) {
            String[] p = line.split(":");
            if (p.length != 3) { System.out.println("  [skip malformed] " + line); continue; }
            try {
                out.add(new Event(p[0].trim(), Integer.parseInt(p[1].trim()), p[2].trim()));
            } catch (NumberFormatException e) {
                System.out.println("  [skip bad ts] " + line);
            }
        }
        return out;
    }

    // ---------- Solution A: Streams (recommended) ----------
    static Map<String, String> solveWithStreams(List<String> input) {
        Map<String, List<String>> statusesByService = input.stream()
                .map(line -> line.split(":"))
                .sorted(Comparator.comparingInt(p -> Integer.parseInt(p[1])))
                .collect(Collectors.groupingBy(
                        p -> p[0],
                        LinkedHashMap::new,
                        Collectors.mapping(p -> p[2], Collectors.toList())));

        Map<String, String> result = new LinkedHashMap<>();
        statusesByService.forEach((service, statuses) -> result.put(service, classify(statuses)));
        return result;
    }

    static String classify(List<String> statuses) {
        if (statuses.size() < 2) return "Insufficient data";   // F6
        boolean flapping = IntStream.range(1, statuses.size())
                .allMatch(i -> !statuses.get(i).equals(statuses.get(i - 1)));
        return flapping ? "Flapping" : "Stable";
    }

    // ---------- Solution B: single pass loop, O(1) state per service (F4) ----------
    static Map<String, String> solveWithLoop(List<Event> events) {
        List<Event> sorted = new ArrayList<>(events);
        sorted.sort(Comparator.comparingInt(Event::ts));                // F2

        Map<String, String> lastStatus = new LinkedHashMap<>();
        Map<String, Boolean> sawRepeat = new LinkedHashMap<>();
        Map<String, Integer> count = new HashMap<>();

        for (Event e : sorted) {
            String prev = lastStatus.get(e.service());
            sawRepeat.putIfAbsent(e.service(), false);
            if (e.status().equals(prev)) sawRepeat.put(e.service(), true);
            lastStatus.put(e.service(), e.status());
            count.merge(e.service(), 1, Integer::sum);
        }

        Map<String, String> result = new LinkedHashMap<>();
        sawRepeat.forEach((s, repeat) -> result.put(s,
                count.get(s) < 2 ? "Insufficient data" : repeat ? "Stable" : "Flapping"));
        return result;
    }

    // ---------- F1: multiple instances per service ----------
    // Line format: "Service#instance:ts:STATUS"
    static void instanceReport(List<String> input) {
        Map<String, List<String>> byInstance = input.stream()
                .map(l -> l.split(":"))
                .sorted(Comparator.comparingInt(p -> Integer.parseInt(p[1])))
                .collect(Collectors.groupingBy(p -> p[0], TreeMap::new,
                        Collectors.mapping(p -> p[2], Collectors.toList())));

        // service -> {true: flapping instances, false: other instances}
        Map<String, Map<Boolean, List<String>>> rollup = byInstance.entrySet().stream()
                .collect(Collectors.groupingBy(
                        e -> e.getKey().split("#")[0],
                        TreeMap::new,
                        Collectors.partitioningBy(
                                e -> classify(e.getValue()).equals("Flapping"),
                                Collectors.mapping(Map.Entry::getKey, Collectors.toList()))));

        rollup.forEach((service, parts) -> {
            int total = parts.get(true).size() + parts.get(false).size();
            System.out.printf("  %-16s %d/%d instances flapping %s%n",
                    service, parts.get(true).size(), total, parts.get(true));
        });
    }

    // ---------- F3: relaxed definition ----------
    static boolean relaxedFlapping(List<String> statuses, double threshold) {
        if (statuses.size() < 2) return false;
        long transitions = IntStream.range(1, statuses.size())
                .filter(i -> !statuses.get(i).equals(statuses.get(i - 1)))
                .count();
        return (double) transitions / (statuses.size() - 1) >= threshold;
    }

    public static void main(String[] args) {
        List<String> input = List.of(
                "PaymentService:90:UP", "SearchService:91:DOWN", "InventoryService:92:UP",
                "PaymentService:100:UP", "SearchService:101:UP", "InventoryService:102:DOWN",
                "PaymentService:110:DOWN", "SearchService:111:DOWN", "InventoryService:112:UP",
                "PaymentService:120:UP", "SearchService:121:UP", "InventoryService:122:DOWN");

        System.out.println("=== Streams ===");
        solveWithStreams(input).forEach((s, r) -> System.out.println(s + " - " + r));

        System.out.println("\n=== Loop (shuffled input + malformed line + single-record service) ===");
        List<String> messy = new ArrayList<>(input);
        Collections.shuffle(messy, new Random(7));
        messy.add("BadLine");
        messy.add("AuthService:130:UP");
        solveWithLoop(parseSafely(messy)).forEach((s, r) -> System.out.println(s + " - " + r));

        System.out.println("\n=== F1: multiple instances ===");
        instanceReport(List.of(
                "PaymentService#i1:90:UP", "PaymentService#i2:90:UP",
                "PaymentService#i1:100:DOWN", "PaymentService#i2:100:UP",
                "PaymentService#i1:110:UP", "PaymentService#i2:110:UP",
                "SearchService#i1:91:UP", "SearchService#i1:101:DOWN", "SearchService#i1:111:UP"));

        System.out.println("\n=== F3: relaxed (>= 60% transitions) ===");
        List<String> payment = List.of("UP", "UP", "DOWN", "UP");   // 2 of 3 pairs change = 66%
        System.out.println("  PaymentService strict=" + classify(payment)
                + ", relaxed flapping=" + relaxedFlapping(payment, 0.6));
    }
}
