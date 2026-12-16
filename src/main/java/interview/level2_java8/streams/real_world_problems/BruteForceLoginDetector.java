package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #6 BRUTE-FORCE LOGIN DETECTOR — "≥ 3 failed logins within 60 seconds"
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   "user:ts:RESULT" (SUCCESS/FAIL), unordered. Flag users who have at least
 *   K=3 FAIL events inside any window of W=60 seconds.
 *
 * KEY IDEA — sliding window with a Deque per user
 *   for each FAIL (time-ordered):
 *       deque.addLast(ts)
 *       while (ts - deque.peekFirst() >= W) deque.pollFirst()   // evict old
 *       if (deque.size() >= K) → flag
 *   O(n) after sorting: each timestamp enters and leaves the deque once.
 *
 *   Window boundary: is "exactly 60s apart" inside? Ask. Here window = [ts-59, ts].
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "A SUCCESS should reset the counter." → on SUCCESS, deque.clear().
 *       See detect(..., resetOnSuccess=true).
 *
 * F2: "Credential stuffing — one IP trying MANY different users."
 *     → Change the key: groupingBy(ip, mapping(user, toSet())) and flag
 *       IPs with ≥ M distinct users failed. See credentialStuffing().
 *
 * F3: "Report WHEN the user was flagged and lock them only once."
 *     → Record first flag ts; use Map.putIfAbsent. (done in detect()).
 *
 * F4: "Streaming input, millions of users — memory?"
 *     → Each deque holds at most K entries if you cap it (we only need to
 *       know whether K fit in the window). Evict idle users with a TTL cache
 *       (Caffeine expireAfterAccess) or Redis sorted sets: ZADD + ZREMRANGEBYSCORE + ZCARD.
 *
 * F5: "Events arrive slightly out of order?" → buffer a few seconds
 *       (watermark) and sort the buffer before processing.
 * ============================================================================
 */
public class BruteForceLoginDetector {

    record Login(String user, int ts, String result, String ip) {
        static Login parse(String l) {
            String[] p = l.split(":");
            return new Login(p[0], Integer.parseInt(p[1]), p[2], p.length > 3 ? p[3] : "-");
        }
    }

    static Map<String, Integer> detect(List<String> lines, int k, int windowSec, boolean resetOnSuccess) {
        List<Login> sorted = lines.stream().map(Login::parse)
                .sorted(Comparator.comparingInt(Login::ts)).toList();

        Map<String, Deque<Integer>> fails = new HashMap<>();
        Map<String, Integer> flaggedAt = new TreeMap<>();

        for (Login l : sorted) {
            Deque<Integer> dq = fails.computeIfAbsent(l.user(), u -> new ArrayDeque<>());
            if (l.result().equals("SUCCESS")) {
                if (resetOnSuccess) dq.clear();
                continue;
            }
            dq.addLast(l.ts());
            while (l.ts() - dq.peekFirst() >= windowSec) dq.pollFirst();
            if (dq.size() > k) dq.pollFirst();                 // F4: bounded memory
            if (dq.size() >= k) flaggedAt.putIfAbsent(l.user(), l.ts());
        }
        return flaggedAt;
    }

    // F2
    static Map<String, Set<String>> credentialStuffing(List<String> lines, int minDistinctUsers) {
        return lines.stream().map(Login::parse)
                .filter(l -> l.result().equals("FAIL"))
                .collect(Collectors.groupingBy(Login::ip, TreeMap::new,
                        Collectors.mapping(Login::user, Collectors.toCollection(TreeSet::new))))
                .entrySet().stream()
                .filter(e -> e.getValue().size() >= minDistinctUsers)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, TreeMap::new));
    }

    public static void main(String[] args) {
        List<String> lines = List.of(
                "alice:10:FAIL:1.1.1.1", "alice:30:FAIL:1.1.1.1", "alice:65:FAIL:1.1.1.1",  // 3 fails but over 55s → flagged
                "bob:10:FAIL:2.2.2.2", "bob:50:FAIL:2.2.2.2", "bob:120:FAIL:2.2.2.2",       // spread out → safe
                "carol:5:FAIL:3.3.3.3", "carol:6:FAIL:3.3.3.3", "carol:7:SUCCESS:3.3.3.3",
                "carol:8:FAIL:3.3.3.3",                                                     // flagged only if no reset
                "dave:1:FAIL:9.9.9.9", "erin:2:FAIL:9.9.9.9", "frank:3:FAIL:9.9.9.9", "gina:4:FAIL:9.9.9.9");

        System.out.println("K=3, W=60s (no reset):     " + detect(lines, 3, 60, false));
        System.out.println("F1 reset on SUCCESS:       " + detect(lines, 3, 60, true));
        System.out.println("F2 IPs failing >=3 users:  " + credentialStuffing(lines, 3));
    }
}
