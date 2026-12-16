package interview.level1_core.exceptions.real_world_problems;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * ============================================================================
 * #5 ONE BAD RECORD SHOULDN'T KILL THE BATCH — fail-fast vs skip vs collect
 * Level: 1 → 2 — Exceptions in data pipelines (streams)
 * ============================================================================
 *
 * SCENARIO
 *   Import 1M "orderId,amount,currency" lines. Some are malformed. What do you do?
 *
 *   ┌──────────────────┬──────────────────────────────────────┬───────────────────────────┐
 *   │ Strategy         │ How                                  │ When                       │
 *   ├──────────────────┼──────────────────────────────────────┼───────────────────────────┤
 *   │ Fail-fast        │ let the exception propagate          │ financial batch, all-or-   │
 *   │                  │                                      │ nothing, inside a TX       │
 *   │ Skip + log       │ catch → Optional.empty → count       │ analytics, best effort     │
 *   │ Collect errors   │ Result<T> (Ok | Err) + partitioning  │ user uploads: show "row 7: │
 *   │                  │                                      │ bad amount" for every row  │
 *   │ Error budget     │ collect, then fail if > X% bad       │ ETL: tolerate noise, stop  │
 *   │                  │                                      │ when the file is garbage   │
 *   │ Dead-letter      │ send bad record + reason to DLQ      │ Kafka / SQS consumers      │
 *   └──────────────────┴──────────────────────────────────────┴───────────────────────────┘
 *
 * KEY IDEA — errors as VALUES
 *   sealed interface Result<T> permits Ok, Err  (Java 17 sealed + records)
 *   map(line -> parse(line)) never throws → stream keeps going →
 *   partition into successes and failures at the end.
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "Why not Optional?"
 * A: "Optional tells you THAT it failed, not WHY or WHICH ROW. Users and
 *     on-call engineers need the line number and the reason."
 *
 * Q: "How do you report the line number?"
 * A: "Zip with an index before parsing: IntStream.range(0, lines.size())
 *     .mapToObj(i -> parse(i + 1, lines.get(i)))."
 *
 * Q: "Fail-fast but give a good message?"
 * A: "Throw a custom exception with line number and cause:
 *     new ImportException("line 7: amount 'abc' is not a number", e)."
 *
 * Q: "Kafka consumer — poison pill message?"
 * A: "Don't retry forever (blocks the partition). Retry N times with backoff,
 *     then publish to a dead-letter topic with the error, commit the offset."
 * ============================================================================
 */
public class StreamBadRecordHandling {

    record Order(String id, double amount, Currency currency) {}

    sealed interface Result<T> permits Ok, Err {}
    record Ok<T>(T value) implements Result<T> {}
    record Err<T>(int line, String input, String reason) implements Result<T> {}

    static class ImportException extends RuntimeException {
        ImportException(String msg, Throwable cause) { super(msg, cause); }
    }

    static Order parseOrThrow(String line) {
        String[] p = line.split(",");
        if (p.length != 3) throw new IllegalArgumentException("expected 3 fields but got " + p.length);
        double amount = Double.parseDouble(p[1].trim());
        if (amount <= 0) throw new IllegalArgumentException("amount must be > 0");
        Currency currency;
        try {
            currency = Currency.getInstance(p[2].trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown currency '" + p[2].trim() + "'", e);
        }
        return new Order(p[0].trim(), amount, currency);
    }

    static Result<Order> parse(int lineNo, String line) {
        try {
            return new Ok<>(parseOrThrow(line));
        } catch (RuntimeException e) {
            return new Err<>(lineNo, line, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    static List<Result<Order>> parseAll(List<String> lines) {
        List<Result<Order>> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) out.add(parse(i + 1, lines.get(i)));
        return out;
    }

    public static void main(String[] args) {
        List<String> lines = List.of(
                "O1,100.50,USD", "O2,abc,USD", "O3,20,EUR", "O4,15,XXX1",
                "O5,-3,INR", "O6,99,INR", "O7,10", "O8,5,GBP");

        System.out.println("=== Fail-fast (with a useful message) ===");
        try {
            for (int i = 0; i < lines.size(); i++) {
                try { parseOrThrow(lines.get(i)); }
                catch (RuntimeException e) { throw new ImportException("line " + (i + 1) + ": " + e.getMessage(), e); }
            }
        } catch (ImportException e) {
            System.out.println("  aborted → " + e.getMessage());
        }

        System.out.println("\n=== Skip + count (Optional) ===");
        List<Order> best = lines.stream()
                .map(l -> { try { return Optional.of(parseOrThrow(l)); } catch (RuntimeException e) { return Optional.<Order>empty(); } })
                .flatMap(Optional::stream).toList();
        System.out.println("  imported " + best.size() + "/" + lines.size() + " (but WHY did 4 fail?)");

        System.out.println("\n=== Collect errors as values (Result + pattern matching) ===");
        List<Result<Order>> results = parseAll(lines);
        Map<Boolean, List<Result<Order>>> parts = results.stream()
                .collect(Collectors.partitioningBy(r -> r instanceof Ok));
        List<Order> good = parts.get(true).stream().map(r -> ((Ok<Order>) r).value()).toList();
        System.out.println("  OK: " + good.stream().map(Order::id).toList());
        for (Result<Order> r : parts.get(false)) {
            String msg = switch (r) {
                case Err<Order> e -> "  line " + e.line() + " '" + e.input() + "' → " + e.reason();
                case Ok<Order> o -> "";
            };
            System.out.println(msg);
        }

        System.out.println("\n=== Error budget: fail if > 25% bad ===");
        double badRatio = (double) parts.get(false).size() / results.size();
        System.out.printf("  bad ratio = %.0f%% → %s%n", badRatio * 100,
                badRatio > 0.25 ? "REJECT FILE (probably wrong format)" : "accept, report errors");

        System.out.println("\n=== Errors grouped by reason (for the ops dashboard) ===");
        System.out.println("  " + parts.get(false).stream()
                .map(r -> ((Err<Order>) r).reason().split(":")[0])
                .collect(Collectors.groupingBy(Function.identity(), TreeMap::new, Collectors.counting())));
    }
}
