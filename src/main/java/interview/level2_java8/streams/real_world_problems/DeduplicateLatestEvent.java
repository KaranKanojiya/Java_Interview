package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #11 DEDUPLICATE EVENTS — keep the LATEST version per id
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   CDC / update events "id:version:payload" may contain several versions of
 *   the same id, out of order. Keep only the highest version per id and
 *   preserve the order in which ids first appeared.
 *
 * KEY APIS
 *   toMap(id, e, maxBy(version), LinkedHashMap::new)  → latest per id, first-seen order
 *   .values()  → the deduplicated list
 *
 *   stream.distinct() does NOT help — it uses equals() of the whole object,
 *   not "same id".
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Keep the FIRST occurrence instead." → merge (a, b) -> a.
 *
 * F2: "Generic distinctByKey for any stream?"
 *     → Predicate with a concurrent set: seen.add(key) returns false for
 *       repeats. Stateful predicate → keeps FIRST; in a parallel stream
 *       "first" is not deterministic. See distinctByKey().
 *
 * F3: "Same version twice with different payloads?" → tie-breaker
 *       (e.g. later ingestion offset wins) or flag as a conflict.
 *       See conflicts().
 *
 * F4: "Tombstones — payload DELETE means remove the id."
 *     → dedupe first, then filter out latest == DELETE.
 *
 * F5: "100 GB of events, doesn't fit in memory?" → external sort by
 *       (id, version) then a single pass; or push to the DB as an UPSERT
 *       "... ON CONFLICT (id) DO UPDATE ... WHERE excluded.version > t.version";
 *       or Kafka log compaction.
 * ============================================================================
 */
public class DeduplicateLatestEvent {

    record Ev(String id, int version, String payload) {
        static Ev parse(String l) {
            String[] p = l.split(":");
            return new Ev(p[0], Integer.parseInt(p[1]), p[2]);
        }
    }

    static Collection<Ev> latestPerId(List<Ev> evs) {
        return evs.stream().collect(Collectors.toMap(Ev::id, Function.identity(),
                BinaryOperator.maxBy(Comparator.comparingInt(Ev::version)),
                LinkedHashMap::new)).values();
    }

    static Collection<Ev> firstPerId(List<Ev> evs) {
        return evs.stream().collect(Collectors.toMap(Ev::id, e -> e, (a, b) -> a, LinkedHashMap::new)).values();
    }

    // F2
    static <T, K> Predicate<T> distinctByKey(Function<? super T, K> key) {
        Set<K> seen = ConcurrentHashMap.newKeySet();
        return t -> seen.add(key.apply(t));
    }

    // F3
    static Map<String, Set<String>> conflicts(List<Ev> evs) {
        return evs.stream()
                .collect(Collectors.groupingBy(e -> e.id() + "@v" + e.version(), TreeMap::new,
                        Collectors.mapping(Ev::payload, Collectors.toCollection(TreeSet::new))))
                .entrySet().stream()
                .filter(e -> e.getValue().size() > 1)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, TreeMap::new));
    }

    public static void main(String[] args) {
        List<Ev> evs = List.of(
                "u1:1:alice", "u2:1:bob", "u1:3:alice.v3", "u3:1:carol", "u1:2:alice.v2",
                "u2:2:DELETE", "u3:2:carol.v2", "u3:2:carol.CONFLICT").stream().map(Ev::parse).toList();

        System.out.println("Latest per id:     " + latestPerId(evs));
        System.out.println("F1 first per id:   " + firstPerId(evs));
        System.out.println("F2 distinctByKey:  " + evs.stream().filter(distinctByKey(Ev::id)).toList());
        System.out.println("F3 conflicts:      " + conflicts(evs));
        System.out.println("F4 drop tombstones:" + latestPerId(evs).stream()
                .filter(e -> !e.payload().equals("DELETE")).toList());
        System.out.println("distinct() trap:   " + evs.stream().distinct().count() + " (nothing removed)");
    }
}
