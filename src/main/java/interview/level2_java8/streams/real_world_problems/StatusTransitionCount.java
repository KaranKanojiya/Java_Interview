package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * ============================================================================
 * #3 COUNT STATUS TRANSITIONS PER SERVICE — "How many times did it go DOWN?"
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   "Service:ts:STATUS" lines. For each service, count UP→DOWN transitions
 *   (= number of outages). The first record is not a transition.
 *
 * KEY IDEA
 *   After grouping+sorting, transitions = count of i in [1,n) where
 *   s[i-1]=UP && s[i]=DOWN. IntStream.range(1, n).filter(...).count().
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Count EVERY transition type." → map adjacent pairs to "UP->DOWN"
 *       strings and groupingBy(identity, counting()). See transitionMatrix().
 *
 * F2: "Which service is MOST unstable?" → max over the counts with
 *       Map.Entry.comparingByValue(); tie → alphabetical. See mostUnstable().
 *
 * F3: "Per instance, and total per service?" → count per "svc#inst", then
 *       groupingBy(service, summingLong). See perInstanceRollup().
 *       NOTE: summing instance transitions ≠ transitions of the service's
 *       aggregate status — clarify which one the interviewer wants.
 *
 * F4: "Only count transitions inside a time window [from, to]?" → filter
 *       by ts BEFORE grouping; careful: the first event inside the window is
 *       compared to nothing (a transition crossing 'from' is lost). If that
 *       matters, also keep the last event before 'from'.
 *
 * F5: "Duplicate consecutive heartbeats (UP, UP, UP)?" → they're not
 *       transitions; the pairwise rule already ignores them.
 * ============================================================================
 */
public class StatusTransitionCount {

    static Map<String, List<String>> statusesByService(List<String> lines) {
        return lines.stream()
                .map(l -> l.split(":"))
                .sorted(Comparator.comparingInt(p -> Integer.parseInt(p[1])))
                .collect(Collectors.groupingBy(p -> p[0], TreeMap::new,
                        Collectors.mapping(p -> p[2], Collectors.toList())));
    }

    static long countTransitions(List<String> s, String from, String to) {
        return IntStream.range(1, s.size())
                .filter(i -> s.get(i - 1).equals(from) && s.get(i).equals(to))
                .count();
    }

    static Map<String, Long> outagesPerService(List<String> lines) {
        Map<String, Long> out = new TreeMap<>();
        statusesByService(lines).forEach((svc, s) -> out.put(svc, countTransitions(s, "UP", "DOWN")));
        return out;
    }

    // F1
    static Map<String, Map<String, Long>> transitionMatrix(List<String> lines) {
        Map<String, Map<String, Long>> out = new TreeMap<>();
        statusesByService(lines).forEach((svc, s) -> out.put(svc,
                IntStream.range(1, s.size())
                        .filter(i -> !s.get(i).equals(s.get(i - 1)))
                        .mapToObj(i -> s.get(i - 1) + "->" + s.get(i))
                        .collect(Collectors.groupingBy(t -> t, TreeMap::new, Collectors.counting()))));
        return out;
    }

    // F2
    static Optional<Map.Entry<String, Long>> mostUnstable(Map<String, Long> counts) {
        return counts.entrySet().stream()
                .max(Map.Entry.<String, Long>comparingByValue()
                        .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())));
    }

    // F3
    static Map<String, Long> perInstanceRollup(List<String> lines) {
        return outagesPerService(lines).entrySet().stream()
                .collect(Collectors.groupingBy(e -> e.getKey().split("#")[0], TreeMap::new,
                        Collectors.summingLong(Map.Entry::getValue)));
    }

    public static void main(String[] args) {
        List<String> lines = List.of(
                "Payment:1:UP", "Search:1:UP", "Payment:2:DOWN", "Search:2:UP",
                "Payment:3:UP", "Search:3:DOWN", "Payment:4:DOWN", "Search:4:DEGRADED",
                "Payment:5:DOWN", "Search:5:UP", "Payment:6:UP");

        Map<String, Long> outages = outagesPerService(lines);
        System.out.println("UP->DOWN per service: " + outages);
        System.out.println("F1 transition matrix: " + transitionMatrix(lines));
        System.out.println("F2 most unstable:     " + mostUnstable(outages).orElseThrow());

        System.out.println("F3 per-instance rollup: " + perInstanceRollup(List.of(
                "Payment#i1:1:UP", "Payment#i1:2:DOWN", "Payment#i1:3:UP", "Payment#i1:4:DOWN",
                "Payment#i2:1:UP", "Payment#i2:2:DOWN",
                "Search#i1:1:UP", "Search#i1:2:UP")));
    }
}
