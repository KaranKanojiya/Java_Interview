package interview.level2_java8.streams.real_world_problems;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #8 DUPLICATE TRANSACTION DETECTOR — same user + amount within 5 minutes
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   "txnId:user:amount:ts" (ts in seconds). A transaction is a SUSPECTED
 *   DUPLICATE if the same user paid the same amount within 300s of a previous
 *   transaction. Return the duplicate txnIds.
 *
 * KEY IDEA
 *   Composite key = user + amount. Group by it, sort each group by ts,
 *   compare adjacent pairs: ts[i] - ts[i-1] <= 300 → txn[i] is a duplicate.
 *
 *   Streaming / single pass version: Map<key, lastTs> — O(1) per event.
 *
 * MONEY RULE: never use double for amounts → BigDecimal.
 *   BigDecimal("10.0").equals(BigDecimal("10.00")) is FALSE (scale differs)!
 *   Normalize with stripTrailingZeros() or compare with compareTo().
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "A, B (+4 min), C (+8 min). Is C a duplicate?" — window CHAINING.
 *     → Compare to PREVIOUS txn (adjacent) → C is dup of B (chained).
 *       Compare to FIRST of the burst → C is 8 min after A → not dup.
 *       Ask which one; both implemented: duplicates(chained=true/false).
 *
 * F2: "Also must be the same merchant." → extend the key: user|merchant|amount.
 *       Composite keys: a record is cleaner than string concatenation.
 *
 * F3: "Prevent it instead of detecting it?" → idempotency key per payment
 *       request; DB unique constraint on (idempotency_key); return the
 *       original response on retry. That's what Stripe/UPI do.
 *
 * F4: "Group duplicates into clusters and report count per user."
 *     → groupingBy(user, counting()) over the duplicate list. See main().
 * ============================================================================
 */
public class DuplicateTransactionDetector {

    record Txn(String id, String user, BigDecimal amount, int ts) {
        static Txn parse(String l) {
            String[] p = l.split(":");
            return new Txn(p[0], p[1], new BigDecimal(p[2]).stripTrailingZeros(), Integer.parseInt(p[3]));
        }
    }

    record Key(String user, BigDecimal amount) {}

    static List<Txn> duplicates(List<String> lines, int windowSec, boolean chained) {
        Map<Key, List<Txn>> groups = lines.stream().map(Txn::parse)
                .sorted(Comparator.comparingInt(Txn::ts))
                .collect(Collectors.groupingBy(t -> new Key(t.user(), t.amount())));

        List<Txn> dups = new ArrayList<>();
        groups.values().forEach(g -> {
            int anchor = 0;
            for (int i = 1; i < g.size(); i++) {
                int ref = chained ? i - 1 : anchor;
                if (g.get(i).ts() - g.get(ref).ts() <= windowSec) dups.add(g.get(i));
                else anchor = i;
            }
        });
        dups.sort(Comparator.comparingInt(Txn::ts));
        return dups;
    }

    // Single-pass streaming version (chained semantics)
    static List<String> duplicatesStreaming(List<String> lines, int windowSec) {
        Map<Key, Integer> lastTs = new HashMap<>();
        List<String> out = new ArrayList<>();
        lines.stream().map(Txn::parse).sorted(Comparator.comparingInt(Txn::ts)).forEach(t -> {
            Integer prev = lastTs.put(new Key(t.user(), t.amount()), t.ts());
            if (prev != null && t.ts() - prev <= windowSec) out.add(t.id());
        });
        return out;
    }

    public static void main(String[] args) {
        List<String> lines = List.of(
                "T1:alice:10.00:0", "T2:alice:10.0:240", "T3:alice:10:480",   // chained burst
                "T4:alice:25.00:100",
                "T5:bob:99.99:50", "T6:bob:99.99:500",                         // 450s apart → OK
                "T7:carol:5:10", "T8:carol:5:20");

        List<Txn> chained = duplicates(lines, 300, true);
        System.out.println("F1 chained (vs previous):  " + chained.stream().map(Txn::id).toList());
        System.out.println("F1 anchored (vs first):    " + duplicates(lines, 300, false).stream().map(Txn::id).toList());
        System.out.println("Streaming single pass:     " + duplicatesStreaming(lines, 300));
        System.out.println("F4 dup count per user:     " + chained.stream()
                .collect(Collectors.groupingBy(Txn::user, TreeMap::new, Collectors.counting())));

        System.out.println("\nBigDecimal trap: new BigDecimal(\"10.0\").equals(new BigDecimal(\"10.00\")) = "
                + new BigDecimal("10.0").equals(new BigDecimal("10.00")));
        System.out.println("compareTo == 0 ? " + (new BigDecimal("10.0").compareTo(new BigDecimal("10.00")) == 0));
    }
}
