package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #10 ORDER LIFECYCLE — final state, never-delivered, invalid transitions
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   Events "orderId:ts:STATE" with states
 *   CREATED → PAID → SHIPPED → DELIVERED   (or CANCELLED from CREATED/PAID)
 *   1) Final (latest) state per order
 *   2) Orders that were CREATED but never DELIVERED and not CANCELLED (stuck)
 *
 * KEY APIS
 *   final state: toMap(id, e, maxBy(ts))
 *   set of states: groupingBy(id, mapping(state, toCollection(EnumSet...)))
 *   then filter(set.contains(CREATED) && !set.contains(DELIVERED) && !CANCELLED)
 *
 *   Use an ENUM for states: type safety + EnumSet/EnumMap are fast and ordered.
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Detect INVALID transitions (e.g. CREATED → DELIVERED, SHIPPED → CANCELLED)."
 *     → State machine: EnumMap<State, Set<State>> allowed; check each
 *       adjacent pair after sorting. See invalidTransitions().
 *
 * F2: "Average time from CREATED to DELIVERED (fulfilment time)?"
 *     → per order: ts(DELIVERED) - ts(CREATED), then averagingInt.
 *       See avgFulfilment().
 *
 * F3: "Orders stuck in PAID for more than X seconds (SLA breach)?"
 *     → final state == PAID && now - ts > X. See slaBreaches().
 *
 * F4: "Duplicate events (PAID twice)?" → treat as idempotent: identical
 *       state repeated is not a transition (skip when prev == curr).
 *
 * F5: "Count orders per final state." → groupingBy(finalState,
 *       () -> new EnumMap<>(State.class), counting()).
 * ============================================================================
 */
public class OrderLifecycle {

    enum State { CREATED, PAID, SHIPPED, DELIVERED, CANCELLED }

    record Ev(String order, int ts, State state) {
        static Ev parse(String l) {
            String[] p = l.split(":");
            return new Ev(p[0], Integer.parseInt(p[1]), State.valueOf(p[2]));
        }
    }

    static final Map<State, Set<State>> ALLOWED = new EnumMap<>(Map.of(
            State.CREATED, EnumSet.of(State.PAID, State.CANCELLED),
            State.PAID, EnumSet.of(State.SHIPPED, State.CANCELLED),
            State.SHIPPED, EnumSet.of(State.DELIVERED),
            State.DELIVERED, EnumSet.noneOf(State.class),
            State.CANCELLED, EnumSet.noneOf(State.class)));

    static Map<String, Ev> finalState(List<Ev> evs) {
        return evs.stream().collect(Collectors.toMap(Ev::order, e -> e,
                (a, b) -> a.ts() >= b.ts() ? a : b, TreeMap::new));
    }

    static List<String> stuckOrders(List<Ev> evs) {
        return evs.stream()
                .collect(Collectors.groupingBy(Ev::order, TreeMap::new,
                        Collectors.mapping(Ev::state, Collectors.toCollection(() -> EnumSet.noneOf(State.class)))))
                .entrySet().stream()
                .filter(e -> e.getValue().contains(State.CREATED)
                        && !e.getValue().contains(State.DELIVERED)
                        && !e.getValue().contains(State.CANCELLED))
                .map(Map.Entry::getKey)
                .toList();
    }

    // F1
    static List<String> invalidTransitions(List<Ev> evs) {
        Map<String, List<Ev>> byOrder = evs.stream().sorted(Comparator.comparingInt(Ev::ts))
                .collect(Collectors.groupingBy(Ev::order, TreeMap::new, Collectors.toList()));
        List<String> out = new ArrayList<>();
        byOrder.forEach((id, list) -> {
            for (int i = 1; i < list.size(); i++) {
                State from = list.get(i - 1).state(), to = list.get(i).state();
                if (from == to) continue;                                   // F4
                if (!ALLOWED.get(from).contains(to)) out.add(id + ": " + from + " → " + to);
            }
        });
        return out;
    }

    // F2
    static double avgFulfilment(List<Ev> evs) {
        Map<String, Map<State, Integer>> tsByState = evs.stream().collect(Collectors.groupingBy(Ev::order,
                Collectors.toMap(Ev::state, Ev::ts, Math::min, () -> new EnumMap<>(State.class))));
        return tsByState.values().stream()
                .filter(m -> m.containsKey(State.CREATED) && m.containsKey(State.DELIVERED))
                .mapToInt(m -> m.get(State.DELIVERED) - m.get(State.CREATED))
                .average().orElse(0);
    }

    // F3
    static List<String> slaBreaches(List<Ev> evs, State state, int now, int maxSec) {
        return finalState(evs).values().stream()
                .filter(e -> e.state() == state && now - e.ts() > maxSec)
                .map(e -> e.order() + " in " + state + " for " + (now - e.ts()) + "s")
                .toList();
    }

    public static void main(String[] args) {
        List<Ev> evs = List.of(
                "O1:1:CREATED", "O1:5:PAID", "O1:9:SHIPPED", "O1:20:DELIVERED",
                "O2:2:CREATED", "O2:6:PAID",
                "O3:3:CREATED", "O3:4:CANCELLED",
                "O4:4:CREATED", "O4:7:DELIVERED",                     // skipped PAID/SHIPPED
                "O5:5:CREATED", "O5:8:PAID", "O5:8:PAID", "O5:12:SHIPPED", "O5:40:DELIVERED",
                "O6:6:CREATED").stream().map(Ev::parse).toList();

        System.out.println("Final state:        ");
        finalState(evs).forEach((id, e) -> System.out.println("  " + id + " → " + e.state()));
        System.out.println("Stuck (not delivered, not cancelled): " + stuckOrders(evs));
        System.out.println("F1 invalid transitions: " + invalidTransitions(evs));
        System.out.printf("F2 avg CREATED→DELIVERED: %.1fs%n", avgFulfilment(evs));
        System.out.println("F3 stuck in PAID > 30s (now=60): " + slaBreaches(evs, State.PAID, 60, 30));
        System.out.println("F5 orders per final state: " + finalState(evs).values().stream().collect(
                Collectors.groupingBy(Ev::state, () -> new EnumMap<>(State.class), Collectors.counting())));
    }
}
