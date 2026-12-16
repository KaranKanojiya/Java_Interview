package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #9 CLICKSTREAM SESSIONIZATION — new session after 30 min of inactivity
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   "user:ts:page" click events (ts in seconds). Split each user's clicks into
 *   SESSIONS: a new session starts when the gap from the previous click is
 *   > 1800s. Output per user: #sessions, each session's duration and #clicks.
 *
 * KEY IDEA — split on gaps
 *   group by user → sort by ts → walk adjacent pairs; if gap > timeout,
 *   close the current session and open a new one.
 *   Session duration = lastClick - firstClick (a single-click session = 0s).
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Also cap a session at 4 hours max, even if the user keeps clicking."
 *     → split when (gap > timeout) OR (ts - sessionStart > maxLen).
 *       See sessionize(..., maxLenSec).
 *
 * F2: "Average session duration per user and the user with most sessions."
 *     → averagingLong over sessions; max by size. See main().
 *
 * F3: "Landing (entry) and exit page per session?" → first and last click
 *       of each session — kept in the Session record.
 *
 * F4: "Real-time / Kafka?" → can't wait forever for 'the next click':
 *       session windows with a WATERMARK (Flink/Kafka Streams
 *       SessionWindows.with(30 min)). A session is emitted once
 *       watermark > lastClick + timeout. Late events may merge sessions.
 *
 * F5: "Bots with 10k clicks/minute?" → filter users whose clicks/sec
 *       exceed a threshold before computing metrics.
 * ============================================================================
 */
public class ClickSessionizer {

    record Click(String user, int ts, String page) {
        static Click parse(String l) {
            String[] p = l.split(":");
            return new Click(p[0], Integer.parseInt(p[1]), p[2]);
        }
    }

    record Session(int start, int end, int clicks, String entryPage, String exitPage) {
        int duration() { return end - start; }
        @Override public String toString() {
            return String.format("[%d-%d %ds %d clicks %s→%s]", start, end, duration(), clicks, entryPage, exitPage);
        }
    }

    static Map<String, List<Session>> sessionize(List<String> lines, int timeoutSec, int maxLenSec) {
        Map<String, List<Click>> byUser = lines.stream().map(Click::parse)
                .sorted(Comparator.comparingInt(Click::ts))
                .collect(Collectors.groupingBy(Click::user, TreeMap::new, Collectors.toList()));

        Map<String, List<Session>> out = new TreeMap<>();
        byUser.forEach((user, clicks) -> {
            List<Session> sessions = new ArrayList<>();
            int startIdx = 0;
            for (int i = 1; i <= clicks.size(); i++) {
                boolean endOfData = i == clicks.size();
                boolean split = endOfData
                        || clicks.get(i).ts() - clicks.get(i - 1).ts() > timeoutSec
                        || clicks.get(i).ts() - clicks.get(startIdx).ts() > maxLenSec;   // F1
                if (split) {
                    Click first = clicks.get(startIdx), last = clicks.get(i - 1);
                    sessions.add(new Session(first.ts(), last.ts(), i - startIdx, first.page(), last.page()));
                    startIdx = i;
                }
            }
            out.put(user, sessions);
        });
        return out;
    }

    public static void main(String[] args) {
        List<String> lines = List.of(
                "u1:0:home", "u1:600:search", "u1:1200:product", "u1:5000:home", "u1:5100:cart",
                "u2:100:home", "u2:2100:login",
                "u3:0:a", "u3:1500:b", "u3:3000:c", "u3:4500:d", "u3:6000:e", "u3:7500:f",
                "u3:9000:g", "u3:10500:h", "u3:12000:i", "u3:13500:j", "u3:15000:k");

        int thirtyMin = 1800, unlimited = Integer.MAX_VALUE, fourHours = 4 * 3600;

        Map<String, List<Session>> sessions = sessionize(lines, thirtyMin, unlimited);
        System.out.println("=== 30-min inactivity timeout ===");
        sessions.forEach((u, s) -> System.out.println("  " + u + " " + s.size() + " sessions " + s));

        System.out.println("\n=== F1: also cap sessions at 4h ===");
        sessionize(lines, thirtyMin, fourHours).forEach((u, s) -> System.out.println("  " + u + " " + s));

        System.out.println("\n=== F2 ===");
        Map<String, Double> avg = new TreeMap<>();
        sessions.forEach((u, s) -> avg.put(u, s.stream().collect(Collectors.averagingInt(Session::duration))));
        System.out.println("  avg session seconds: " + avg);
        System.out.println("  most sessions:       " + sessions.entrySet().stream()
                .max(Comparator.comparingInt(e -> e.getValue().size())).map(Map.Entry::getKey).orElse("-"));
    }
}
