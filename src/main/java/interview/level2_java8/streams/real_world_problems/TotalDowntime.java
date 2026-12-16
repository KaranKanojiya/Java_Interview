package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #5 TOTAL DOWNTIME & AVAILABILITY PER SERVICE
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   "Service:ts:STATUS" status-change events. A status holds until the next
 *   event. Compute total DOWN seconds per service in the window [start, end].
 *
 *   Payment: DOWN@10, UP@40, DOWN@70, (end=100)  → (40-10) + (100-70) = 60s
 *
 * KEY IDEA — intervals from adjacent pairs
 *   duration of event i = ts[i+1] - ts[i]  (last event lasts until 'end')
 *   sum durations where status[i] == DOWN.
 *
 * EDGE CASES TO SAY OUT LOUD
 *   • Service still DOWN at the end → close the interval at 'end' (or 'now').
 *   • Before the first event the status is unknown → don't count it.
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Availability %?" → (observed - down) / observed * 100,
 *       observed = end - firstTs. Mention "four nines" = 52.6 min/year down.
 *
 * F2: "Longest single outage and MTTR (mean time to recovery)?"
 *     → Collect each DOWN interval's length into a list, then
 *       max() and average(). See outageStats().
 *
 * F3: "Multiple instances — the SERVICE is down only when ALL instances are down."
 *     → Sweep line: walk all instance events in time order, keep
 *       Map<instance,status>, and whenever the 'all down' flag flips, open
 *       or close an interval. See serviceDowntimeAllInstances().
 *       ("ANY instance down" = degraded; same sweep, different predicate.)
 *
 * F4: "Repeated DOWN, DOWN heartbeats instead of change events?" → the
 *       pairwise sum still works: consecutive DOWN intervals just add up.
 * ============================================================================
 */
public class TotalDowntime {

    record Event(String service, int ts, String status) {
        static Event parse(String l) {
            String[] p = l.split(":");
            return new Event(p[0], Integer.parseInt(p[1]), p[2]);
        }
    }

    static Map<String, List<Event>> bySvc(List<String> lines) {
        return lines.stream().map(Event::parse)
                .sorted(Comparator.comparingInt(Event::ts))
                .collect(Collectors.groupingBy(Event::service, TreeMap::new, Collectors.toList()));
    }

    static List<Integer> downIntervals(List<Event> ev, int end) {
        List<Integer> out = new ArrayList<>();
        Integer downStart = null;
        for (Event e : ev) {
            if (e.status().equals("DOWN") && downStart == null) downStart = e.ts();
            else if (!e.status().equals("DOWN") && downStart != null) {
                out.add(e.ts() - downStart);
                downStart = null;
            }
        }
        if (downStart != null) out.add(end - downStart);
        return out;
    }

    static void report(List<String> lines, int end) {
        bySvc(lines).forEach((svc, ev) -> {
            List<Integer> outages = downIntervals(ev, end);
            int down = outages.stream().mapToInt(Integer::intValue).sum();
            int observed = end - ev.get(0).ts();
            IntSummaryStatistics st = outages.stream().mapToInt(Integer::intValue).summaryStatistics();
            System.out.printf("  %-9s down=%3ds  availability=%6.2f%%  outages=%d  longest=%ds  MTTR=%.1fs%n",
                    svc, down, 100.0 * (observed - down) / observed,
                    st.getCount(), st.getCount() == 0 ? 0 : st.getMax(), st.getAverage());
        });
    }

    // F3 — instance field "Payment#i1"
    static Map<String, Integer> serviceDowntimeAllInstances(List<String> lines, int end) {
        Map<String, Integer> result = new TreeMap<>();
        Map<String, List<Event>> byService = lines.stream().map(Event::parse)
                .sorted(Comparator.comparingInt(Event::ts))
                .collect(Collectors.groupingBy(e -> e.service().split("#")[0], TreeMap::new, Collectors.toList()));

        byService.forEach((svc, events) -> {
            Map<String, String> inst = new HashMap<>();
            Integer allDownSince = null;
            int total = 0;
            for (Event e : events) {
                inst.put(e.service(), e.status());
                boolean allDown = inst.values().stream().allMatch("DOWN"::equals);
                if (allDown && allDownSince == null) allDownSince = e.ts();
                else if (!allDown && allDownSince != null) { total += e.ts() - allDownSince; allDownSince = null; }
            }
            if (allDownSince != null) total += end - allDownSince;
            result.put(svc, total);
        });
        return result;
    }

    public static void main(String[] args) {
        List<String> lines = List.of(
                "Payment:0:UP", "Payment:10:DOWN", "Payment:40:UP", "Payment:70:DOWN",
                "Search:0:UP", "Search:20:DOWN", "Search:25:DOWN", "Search:30:UP",
                "Auth:0:UP");

        System.out.println("=== Downtime / availability / F2 stats (end=100) ===");
        report(lines, 100);

        System.out.println("\n=== F3: service down only when ALL instances down (end=100) ===");
        System.out.println("  " + serviceDowntimeAllInstances(List.of(
                "Payment#i1:0:UP", "Payment#i2:0:UP",
                "Payment#i1:10:DOWN",               // only i1 down → service still up
                "Payment#i2:20:DOWN",               // both down → service DOWN from 20
                "Payment#i1:50:UP",                 // recovered at 50 → 30s
                "Payment#i1:80:DOWN"), 100));       // both down again 80..100 → +20s = 50s
    }
}
