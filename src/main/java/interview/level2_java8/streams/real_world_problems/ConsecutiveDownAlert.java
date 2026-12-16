package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #4 CONSECUTIVE-DOWN ALERT — "Alert if a service is DOWN N checks in a row"
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   "Service:ts:STATUS" lines. Raise an ALERT for a service when it reports
 *   DOWN at least N=3 consecutive times. Output service + ts when the alert fires.
 *
 * KEY IDEA — running streak counter per key
 *   streak = (status == DOWN) ? streak + 1 : 0
 *   fire when streak == N  (== not >=, so it fires ONCE per outage)
 *   Map.merge(key, 1, Integer::sum) increments; put(key, 0) resets.
 *
 *   Why a loop and not a pure stream? Streaks are STATEFUL across elements;
 *   streams are best for stateless transforms. Group with a stream, then walk
 *   each list with a loop — interviewers like hearing this trade-off.
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Don't spam — alert once per outage and send RECOVERED when it comes back."
 *     → Track alerting state per service; on UP after an alert emit RECOVERED.
 *       See alertWithRecovery().
 *
 * F2: "Time-based instead of count-based: DOWN continuously ≥ 30 seconds."
 *     → Remember downStartTs; fire when ts - downStartTs ≥ 30 (once).
 *       See timeBasedAlert().
 *
 * F3: "Multiple instances — page only if ≥ 50% of instances are DOWN at the same time."
 *     → Process events in time order, keep Map<instance,status> per service,
 *       recompute DOWN ratio on each event. See clusterAlert().
 *
 * F4: "Missing heartbeat in between?" → treat a gap > interval as UNKNOWN
 *       and reset the streak (or count it as DOWN — business decision).
 * ============================================================================
 */
public class ConsecutiveDownAlert {

    record Check(String service, int ts, String status) {
        static Check parse(String l) {
            String[] p = l.split(":");
            return new Check(p[0], Integer.parseInt(p[1]), p[2]);
        }
    }

    static List<Check> sorted(List<String> lines) {
        return lines.stream().map(Check::parse).sorted(Comparator.comparingInt(Check::ts)).toList();
    }

    static List<String> alerts(List<String> lines, int n) {
        Map<String, Integer> streak = new HashMap<>();
        List<String> out = new ArrayList<>();
        for (Check c : sorted(lines)) {
            if (c.status().equals("DOWN")) {
                if (streak.merge(c.service(), 1, Integer::sum) == n)
                    out.add("ALERT " + c.service() + " @" + c.ts());
            } else {
                streak.put(c.service(), 0);
            }
        }
        return out;
    }

    // F1
    static List<String> alertWithRecovery(List<String> lines, int n) {
        Map<String, Integer> streak = new HashMap<>();
        Set<String> alerting = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (Check c : sorted(lines)) {
            if (c.status().equals("DOWN")) {
                if (streak.merge(c.service(), 1, Integer::sum) >= n && alerting.add(c.service()))
                    out.add("ALERT " + c.service() + " @" + c.ts());
            } else {
                streak.put(c.service(), 0);
                if (alerting.remove(c.service())) out.add("RECOVERED " + c.service() + " @" + c.ts());
            }
        }
        return out;
    }

    // F2
    static List<String> timeBasedAlert(List<String> lines, int minDownSeconds) {
        Map<String, Integer> downStart = new HashMap<>();
        Set<String> fired = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (Check c : sorted(lines)) {
            if (c.status().equals("DOWN")) {
                int start = downStart.computeIfAbsent(c.service(), k -> c.ts());
                if (c.ts() - start >= minDownSeconds && fired.add(c.service()))
                    out.add("ALERT " + c.service() + " down for " + (c.ts() - start) + "s @" + c.ts());
            } else {
                downStart.remove(c.service());
                fired.remove(c.service());
            }
        }
        return out;
    }

    // F3 — service field "Payment#i1"
    static List<String> clusterAlert(List<String> lines, double threshold) {
        Map<String, Map<String, String>> state = new TreeMap<>();
        Set<String> paging = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (Check c : sorted(lines)) {
            String svc = c.service().split("#")[0];
            Map<String, String> inst = state.computeIfAbsent(svc, k -> new HashMap<>());
            inst.put(c.service(), c.status());
            long down = inst.values().stream().filter("DOWN"::equals).count();
            double ratio = (double) down / inst.size();
            if (ratio >= threshold && paging.add(svc))
                out.add(String.format("PAGE %s %d/%d DOWN @%d", svc, down, inst.size(), c.ts()));
            else if (ratio < threshold && paging.remove(svc))
                out.add("CLEAR " + svc + " @" + c.ts());
        }
        return out;
    }

    public static void main(String[] args) {
        List<String> lines = List.of(
                "Payment:10:DOWN", "Search:10:UP", "Payment:20:DOWN", "Search:20:DOWN",
                "Payment:30:DOWN", "Search:30:UP", "Payment:40:DOWN", "Search:40:DOWN",
                "Payment:50:UP", "Search:50:DOWN", "Payment:60:DOWN", "Search:60:DOWN",
                "Payment:70:DOWN", "Payment:80:DOWN", "Search:80:UP");

        System.out.println("N=3 alerts:            " + alerts(lines, 3));
        System.out.println("F1 alert + recovery:   " + alertWithRecovery(lines, 3));
        System.out.println("F2 DOWN >= 25s:        " + timeBasedAlert(lines, 25));
        System.out.println("F3 cluster >= 50% DOWN: " + clusterAlert(List.of(
                "Payment#i1:1:UP", "Payment#i2:1:UP", "Payment#i3:1:UP",
                "Payment#i1:2:DOWN", "Payment#i2:3:DOWN", "Payment#i1:4:UP"), 0.5));
    }
}
