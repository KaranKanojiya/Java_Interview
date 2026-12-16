package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #12 SENSOR OUT-OF-RANGE EPISODES — K consecutive bad readings
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   "sensorId:ts:value" temperature readings, unordered. Normal range is
 *   [MIN, MAX]. Report every EPISODE where a sensor was out of range for
 *   ≥ K=3 consecutive readings: sensor, start ts, end ts, peak value.
 *
 * KEY IDEA — run-length grouping
 *   Walk each sensor's sorted readings; extend the current "bad run" while
 *   out of range; when the run ends (or data ends) emit it if length ≥ K.
 *   Same shape as "longest streak", "consecutive DOWN" — learn it once.
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Each sensor type has its own thresholds."
 *     → Map<String, Range> looked up per reading (sensor prefix = type).
 *       See RANGES.
 *
 * F2: "One noisy spike shouldn't trigger. Use a moving average over 3."
 *     → Smooth first: avg of window [i-2..i], then apply the same rule.
 *       See movingAverage().
 *
 * F3: "Missing readings — a gap > 2× interval breaks the run."
 *     → If ts - prevTs > maxGap, close the current run. Done in episodes().
 *
 * F4: "Summary stats per sensor (min, max, avg)?"
 *     → groupingBy(sensor, summarizingDouble(value)). See main().
 * ============================================================================
 */
public class SensorOutOfRange {

    record Reading(String sensor, int ts, double value) {
        static Reading parse(String l) {
            String[] p = l.split(":");
            return new Reading(p[0], Integer.parseInt(p[1]), Double.parseDouble(p[2]));
        }
        String type() { return sensor.split("-")[0]; }
    }

    record Range(double min, double max) {
        boolean contains(double v) { return v >= min && v <= max; }
    }

    record Episode(String sensor, int start, int end, int readings, double peak) {}

    static final Map<String, Range> RANGES = Map.of(          // F1
            "temp", new Range(0, 80),
            "pressure", new Range(1, 5));

    static Map<String, List<Reading>> bySensor(List<Reading> rs) {
        return rs.stream().sorted(Comparator.comparingInt(Reading::ts))
                .collect(Collectors.groupingBy(Reading::sensor, TreeMap::new, Collectors.toList()));
    }

    static List<Episode> episodes(List<Reading> rs, int k, int maxGap) {
        List<Episode> out = new ArrayList<>();
        bySensor(rs).forEach((sensor, list) -> {
            List<Reading> run = new ArrayList<>();
            Integer prevTs = null;
            for (Reading r : list) {
                boolean bad = !RANGES.get(r.type()).contains(r.value());
                boolean gap = prevTs != null && r.ts() - prevTs > maxGap;     // F3
                if (!bad || gap) { emit(run, k, out); run.clear(); }
                if (bad) run.add(r);
                prevTs = r.ts();
            }
            emit(run, k, out);
        });
        return out;
    }

    private static void emit(List<Reading> run, int k, List<Episode> out) {
        if (run.size() < k) return;
        double peak = run.stream().mapToDouble(Reading::value).max().orElse(0);
        out.add(new Episode(run.get(0).sensor(), run.get(0).ts(), run.get(run.size() - 1).ts(), run.size(), peak));
    }

    // F2
    static List<Reading> movingAverage(List<Reading> rs, int window) {
        List<Reading> out = new ArrayList<>();
        bySensor(rs).forEach((sensor, list) -> {
            for (int i = 0; i < list.size(); i++) {
                int from = Math.max(0, i - window + 1);
                double avg = list.subList(from, i + 1).stream().mapToDouble(Reading::value).average().orElse(0);
                out.add(new Reading(sensor, list.get(i).ts(), avg));
            }
        });
        return out;
    }

    public static void main(String[] args) {
        List<Reading> rs = List.of(
                "temp-1:0:70", "temp-1:10:85", "temp-1:20:90", "temp-1:30:95", "temp-1:40:60",
                "temp-2:0:50", "temp-2:10:120", "temp-2:20:50", "temp-2:30:50",      // single spike
                "temp-3:0:90", "temp-3:10:91", "temp-3:100:92", "temp-3:110:93",     // gap at 10→100
                "pressure-1:0:6", "pressure-1:10:7", "pressure-1:20:6.5", "pressure-1:30:3")
                .stream().map(Reading::parse).toList();

        System.out.println("Episodes (K=3, maxGap=20):");
        episodes(rs, 3, 20).forEach(e -> System.out.println("  " + e));

        System.out.println("\nF2 raw K=1 would flag temp-2 spike: "
                + episodes(rs, 1, 20).stream().anyMatch(e -> e.sensor().equals("temp-2")));
        System.out.println("F2 after 3-pt moving avg, temp-2 flagged with K=2? "
                + episodes(movingAverage(rs, 3), 2, 20).stream().anyMatch(e -> e.sensor().equals("temp-2")));

        System.out.println("\nF4 stats per sensor:");
        rs.stream().collect(Collectors.groupingBy(Reading::sensor, TreeMap::new,
                        Collectors.summarizingDouble(Reading::value)))
                .forEach((s, st) -> System.out.printf("  %-11s min=%.1f max=%.1f avg=%.1f%n",
                        s, st.getMin(), st.getMax(), st.getAverage()));
    }
}
