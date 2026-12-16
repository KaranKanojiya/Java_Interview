# Real-World Stream Problems: Log & Event Processing

These are scenario coding rounds: *"here are some log lines / heartbeats / events, find X"*.
All 14 problems follow one pattern:

> **parse → group by key → sort by time → walk (adjacent pairs / streak / window) → collect**

Each file has a Streams solution, a loop or single-pass version, edge cases, and **follow-up questions implemented in code** (F1, F2, …).

Companion guide for concurrency scenarios: [Level 3 Real-World Multithreading Problems](../../../level3_multithreading/real_world_problems/README.md).

```bash
mvn compile
java --enable-preview -cp target/classes interview.level2_java8.streams.real_world_problems.ServiceFlappingDetector
```

---

## Problems

| # | Problem | Main technique | Example follow-ups | File |
|---|---------|---------------|-------------------|------|
| 1 | Service flapping (every status changes) | `groupingBy` + `IntStream.range` adjacent `allMatch` | multiple instances per service, unsorted input, ≥60% rule, Kafka memory | [`ServiceFlappingDetector`](ServiceFlappingDetector.java) |
| 2 | Latest status per service / who's DOWN now | `toMap` + `BinaryOperator.maxBy` | same-ts tie, instance quorum, stale heartbeat, DOWN since | [`LatestStatusPerService`](LatestStatusPerService.java) |
| 3 | Count UP→DOWN transitions | adjacent-pair `filter().count()` | transition matrix, most unstable, per-instance rollup | [`StatusTransitionCount`](StatusTransitionCount.java) |
| 4 | Alert on N consecutive DOWN | streak counter `Map.merge` | alert once + RECOVERED, time-based, ≥50% instances down | [`ConsecutiveDownAlert`](ConsecutiveDownAlert.java) |
| 5 | Total downtime / availability | intervals from adjacent events | MTTR, longest outage, service down only when ALL instances down (sweep line) | [`TotalDowntime`](TotalDowntime.java) |
| 6 | ≥3 failed logins in 60s | sliding window `Deque` per user | reset on success, credential stuffing per IP, bounded memory | [`BruteForceLoginDetector`](BruteForceLoginDetector.java) |
| 7 | API logs: top-K, avg/p95 latency, 5xx% | `counting`, `summarizingInt`, `partitioningBy` | path normalization, top-K heap O(n log K), p95 at scale | [`ApiLogAnalytics`](ApiLogAnalytics.java) |
| 8 | Duplicate transactions within 5 min | composite record key + adjacent compare | chained vs anchored window, BigDecimal equals trap, idempotency | [`DuplicateTransactionDetector`](DuplicateTransactionDetector.java) |
| 9 | Sessionize clicks (30-min gap) | split on gaps | max session length, avg duration, watermarks | [`ClickSessionizer`](ClickSessionizer.java) |
| 10 | Order lifecycle: final state, stuck orders | `EnumSet`/`EnumMap` collectors | invalid transitions (state machine), fulfilment time, SLA breach | [`OrderLifecycle`](OrderLifecycle.java) |
| 11 | Dedupe events, keep latest per id | `toMap(..., maxBy, LinkedHashMap::new)` | keep first, `distinctByKey`, conflicts, tombstones | [`DeduplicateLatestEvent`](DeduplicateLatestEvent.java) |
| 12 | Sensor out of range K times in a row | run-length episodes | per-type thresholds, moving average, gap breaks run | [`SensorOutOfRange`](SensorOutOfRange.java) |
| 13 | Longest rising price streak | single-pass streak | max profit (1 trade / unlimited), best-day % | [`StockRisingStreak`](StockRisingStreak.java) |
| 14 | Top-K error messages | regex parse + normalize + `counting` | top-K per service, 50 GB file via `Files.lines`, errors/minute | [`TopKErrorMessages`](TopKErrorMessages.java) |

**Suggested practice order:** #1 Flapping → #2 Latest status → #4 Consecutive alert → #6 Sliding window → #7 Top-K → #9 Sessions → the rest.

---

## How to Approach These Problems

### 1. Clarify the problem first (2 minutes, worth a lot)

Ask these before writing any code:
- Is the input **sorted by timestamp**? If they don't know, sort it yourself.
- Are records **interleaved** across keys? Usually yes, so you need per-key state.
- What happens with **edge cases**: a single record, empty input, a malformed line, or two records with the same timestamp?
- Should the **output order** be first-seen, alphabetical, or anything?
- **Scale**: does it fit in memory, or is it an endless stream like Kafka?

### 2. Recognize which pattern it is

| If the question says… | Pattern | Tool | Example |
|---|---|---|---|
| "latest / final / current" | reduce per key | `toMap(k, v, maxBy)` | #2, #11 |
| "every change / count changes" | adjacent pairs | `IntStream.range(1, n)` | #1, #3 |
| "N in a row / consecutive" | streak counter | loop + `Map.merge` | #4, #12, #13 |
| "within X seconds" | sliding window | `Deque` per key | #6, #8 |
| "gap > X starts a new one" | split on gaps | loop over the sorted list | #9 |
| "top K / most frequent" | count + sort | `groupingBy(counting())` + `limit(K)` | #7, #14 |
| "duration / downtime" | intervals | `ts[i+1] - ts[i]` | #5 |

### 3. Stream or loop?

| Use a **stream** when… | Use a **loop** when… |
|---|---|
| Each element is handled independently (parse, filter, map) | The result depends on **previous elements** (streaks, windows, sessions) |
| You're grouping, counting, summing, or taking a max/min per key | You need **early exit** or complex if/else state |
| The answer fits a single collector chain | The input is an **endless stream** and needs O(1) memory per key |
| You want short code to explain quickly | The stream would need `AtomicInteger` or side-effects to work |

**Best of both (the usual interview answer):** use a stream to **parse, sort and group**, then a **loop** over each group for the stateful logic.

```java
Map<String, List<Event>> byService = lines.stream()
        .map(Event::parse)
        .sorted(comparingInt(Event::ts))
        .collect(groupingBy(Event::service, LinkedHashMap::new, toList()));

byService.forEach((svc, events) -> { /* plain loop for streak/window logic */ });
```

> **Red flag:** if your lambda modifies an outer variable or needs an `int[] counter = {0}` workaround, switch to a loop.

### 4. Raw `String[]`, `record`, or a separate class like `PaymentService`?

| Situation | Choose | Why |
|---|---|---|
| Tiny problem, 3 fields, only 1–2 uses | **`split(":")` → `p[0]`, `p[1]`** | Fastest to write, but `p[2]` is unreadable; say *"I'd use a record in production"* |
| Parsed line / event / DTO / map key | **`record Event(service, ts, status)`** | Immutable, `equals`/`hashCode` for free, self-documenting (default choice on Java 16+) |
| Interviewer says Java 8 | **class with `final` fields + getters** | Same as a record, just written by hand |
| Per-key state that changes (lastStatus, streak, count) | **mutable class `ServiceState`** | Groups the parallel maps into one object with an `update()` method |
| Interviewer asks for "production design" / OOP / extensibility | **separate classes**: `Event`, `ServiceState`, `FlapDetector` (logic), `Parser` | Shows single responsibility and testability |
| A domain object with behaviour and identity (`Account`, `Order`) | **full class** | Identity matters and the state changes |

**Don't** create a `PaymentService` class for each service name. Service names are **data** (map keys), not types. Model one generic `Event`/`ServiceState` and key it by name.

#### Record vs. class quick rules
- Record fields are always `private final`, and records **cannot** declare extra instance fields or extend a class.
- You need mutable fields → use a **normal class**, and keep identity fields (`serviceName`) `final`.
- You only need changes occasionally → keep the record and add `withStatus(...)` methods that return a new instance.
- **Never** change a field used in `equals`/`hashCode` while the object is a `HashMap`/`HashSet` key, or the object becomes unfindable.

```java
// Mutable per-key state: a class, not a record
class ServiceState {
    String lastStatus;
    boolean sawRepeat;
    int count;

    void update(String status) {
        if (status.equals(lastStatus)) sawRepeat = true;
        lastStatus = status;
        count++;
    }
}
// state.computeIfAbsent(name, k -> new ServiceState()).update(status);
```

See also: [`RecordsVsPojosVsLombok.java`](../../../level4_java9to17/records/RecordsVsPojosVsLombok.java)

### 5. Narrate in this order during the interview

1. "Records are interleaved, so I'll **group by service** and **sort by timestamp**."
2. "Then for each service I compare **adjacent statuses**."
3. Write the stream or loop solution.
4. Run through your sample input by hand.
5. "It's O(n log n) because of the sort, or O(n) if the input is already sorted. Memory is O(n) with grouping, O(#services) with the single-pass loop."
6. Mention the follow-ups before they ask: multiple instances, unsorted input, endless stream, malformed lines.

### 6. Common mistakes

- ❌ Comparing with the previous **line** instead of the previous record **of the same key**
- ❌ `toMap` without a merge function throws `IllegalStateException` on a duplicate key
- ❌ `HashMap` loses order; use `LinkedHashMap` or `TreeMap` for deterministic output
- ❌ `allMatch` on an empty range returns `true`, so a single record looks like "Flapping"
- ❌ Using `double` for money; use `BigDecimal` and compare with `compareTo`
- ❌ Forgetting the still-open interval at the end, e.g. a service that is still DOWN when the data ends
