package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #2 LATEST STATUS PER SERVICE — "Which services are DOWN right now?"
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   Heartbeats "Service:ts:STATUS", unordered. For each service find the
 *   status with the highest timestamp, then list services currently DOWN.
 *
 * KEY API
 *   Collectors.toMap(key, value, MERGE) — the merge function resolves duplicate
 *   keys. BinaryOperator.maxBy(comparing(ts)) keeps the newer record.
 *   (toMap WITHOUT merge throws IllegalStateException on a duplicate key.)
 *
 *   Alternative: groupingBy(service, collectingAndThen(maxBy(ts), Optional::get))
 *   — works, but toMap+merge avoids the Optional and builds no lists.
 *
 * COMPLEXITY  O(n) time, O(#services) memory — no sort needed!
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Two heartbeats with the SAME timestamp, one UP one DOWN?"
 *     → Define a tie-breaker. Pessimistic: prefer DOWN (safer for alerting).
 *       comparing(ts).thenComparing(status == DOWN). See latestPessimistic().
 *
 * F2: "Multiple instances per service. Service is healthy if a QUORUM
 *      (> 50%) of its instances are UP."
 *     → latest per INSTANCE first, then groupingBy(service, partitioningBy(UP)).
 *       See quorumHealth().
 *
 * F3: "A service stopped sending heartbeats. Detect STALE."
 *     → latest.ts < now - timeout → UNKNOWN, regardless of last status.
 *       See withStaleness().
 *
 * F4: "Since when is it DOWN?" → need the first DOWN of the CURRENT streak:
 *       sort by ts per service, walk backwards from the end while DOWN.
 *       See downSince().
 *
 * F5: "Billions of events?" → toMap is O(#services) memory; for distributed
 *       data it's a reduceByKey(max) in Spark / a compacted Kafka topic.
 * ============================================================================
 */
public class LatestStatusPerService {

    record Beat(String service, int ts, String status) {
        static Beat parse(String line) {
            String[] p = line.split(":");
            return new Beat(p[0], Integer.parseInt(p[1]), p[2]);
        }
    }

    static Map<String, Beat> latest(List<String> lines) {
        return lines.stream()
                .map(Beat::parse)
                .collect(Collectors.toMap(
                        Beat::service,
                        b -> b,
                        BinaryOperator.maxBy(Comparator.comparingInt(Beat::ts)),
                        TreeMap::new));
    }

    static List<String> currentlyDown(List<String> lines) {
        return latest(lines).values().stream()
                .filter(b -> b.status().equals("DOWN"))
                .map(Beat::service)
                .toList();
    }

    // F1
    static Map<String, Beat> latestPessimistic(List<String> lines) {
        Comparator<Beat> newerThenDown = Comparator.comparingInt(Beat::ts)
                .thenComparing(b -> b.status().equals("DOWN"));   // false < true → DOWN wins
        return lines.stream().map(Beat::parse)
                .collect(Collectors.toMap(Beat::service, b -> b,
                        BinaryOperator.maxBy(newerThenDown), TreeMap::new));
    }

    // F2 — service field looks like "Payment#i1"
    static void quorumHealth(List<String> lines) {
        Map<String, Map<Boolean, Long>> upCounts = latest(lines).values().stream()
                .collect(Collectors.groupingBy(
                        b -> b.service().split("#")[0],
                        TreeMap::new,
                        Collectors.partitioningBy(b -> b.status().equals("UP"), Collectors.counting())));

        upCounts.forEach((svc, m) -> {
            long up = m.get(true), total = up + m.get(false);
            String health = up * 2 > total ? "HEALTHY" : "UNHEALTHY";
            System.out.printf("  %-10s %d/%d instances UP → %s%n", svc, up, total, health);
        });
    }

    // F3
    static Map<String, String> withStaleness(List<String> lines, int now, int timeout) {
        Map<String, String> out = new TreeMap<>();
        latest(lines).forEach((svc, b) ->
                out.put(svc, b.ts() < now - timeout ? "UNKNOWN (last seen " + b.ts() + ")" : b.status()));
        return out;
    }

    // F4
    static Map<String, Integer> downSince(List<String> lines) {
        Map<String, List<Beat>> byService = lines.stream().map(Beat::parse)
                .sorted(Comparator.comparingInt(Beat::ts))
                .collect(Collectors.groupingBy(Beat::service, TreeMap::new, Collectors.toList()));

        Map<String, Integer> out = new TreeMap<>();
        byService.forEach((svc, beats) -> {
            int i = beats.size() - 1;
            if (!beats.get(i).status().equals("DOWN")) return;
            while (i > 0 && beats.get(i - 1).status().equals("DOWN")) i--;
            out.put(svc, beats.get(i).ts());
        });
        return out;
    }

    public static void main(String[] args) {
        List<String> beats = List.of(
                "Payment:120:UP", "Search:101:UP", "Payment:90:DOWN",
                "Search:111:DOWN", "Inventory:92:UP", "Search:121:DOWN",
                "Inventory:122:DOWN", "Inventory:102:UP", "Auth:50:UP");

        System.out.println("=== Latest status per service ===");
        latest(beats).forEach((s, b) -> System.out.println("  " + s + " → " + b.status() + " @" + b.ts()));
        System.out.println("Currently DOWN: " + currentlyDown(beats));

        System.out.println("\n=== F1: same-timestamp tie → prefer DOWN ===");
        System.out.println("  " + latestPessimistic(List.of("Cart:10:UP", "Cart:10:DOWN", "Cart:5:UP")).get("Cart"));

        System.out.println("\n=== F2: quorum across instances ===");
        quorumHealth(List.of(
                "Payment#i1:10:UP", "Payment#i2:10:UP", "Payment#i3:10:UP", "Payment#i3:20:DOWN",
                "Search#i1:10:UP", "Search#i2:15:DOWN", "Search#i1:25:DOWN"));

        System.out.println("\n=== F3: staleness (now=130, timeout=30) ===");
        withStaleness(beats, 130, 30).forEach((s, st) -> System.out.println("  " + s + " → " + st));

        System.out.println("\n=== F4: DOWN since ===");
        downSince(beats).forEach((s, ts) -> System.out.println("  " + s + " DOWN since " + ts));
    }
}
