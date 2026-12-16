package interview.level2_java8.streams.real_world_problems;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * ============================================================================
 * #13 STOCK TICKS — longest rising streak per ticker (+ max profit)
 * Level: 2 — Java 8 Streams · Real-World Log Processing
 * ============================================================================
 *
 * PROBLEM
 *   "TICKER:day:price" lines, unordered and interleaved. For each ticker find
 *   the LONGEST run of strictly increasing prices (number of days) and its
 *   start/end day.
 *
 * KEY IDEA
 *   group by ticker → sort by day → single pass:
 *     cur = price[i] > price[i-1] ? cur + 1 : 1;  best = max(best, cur)
 *   Track the start index when cur resets to know where the best run began.
 *
 * ============================================================================
 * FOLLOW-UP QUESTIONS (implemented below)
 * ============================================================================
 *
 * F1: "Max profit with ONE buy and ONE sell (buy before sell)?"
 *     → Track minSoFar; profit = max(profit, price - minSoFar). O(n).
 *       (LeetCode 121.) See maxProfit().
 *
 * F2: "Unlimited transactions?" → sum of all positive day-to-day deltas
 *       (LeetCode 122). IntStream over adjacent pairs. See maxProfitUnlimited().
 *
 * F3: "Biggest single-day % gain per ticker?"
 *     → IntStream.range(1,n).mapToDouble((p[i]-p[i-1])/p[i-1]).max().
 *
 * F4: "Which ticker had the longest streak overall?" → max over results
 *       with comparingInt(length).
 *
 * F5: "Missing days (weekends)?" → a streak is about consecutive RECORDS,
 *       not calendar days — clarify. If calendar matters, break when day gap > 1.
 * ============================================================================
 */
public class StockRisingStreak {

    record Tick(String ticker, int day, double price) {
        static Tick parse(String l) {
            String[] p = l.split(":");
            return new Tick(p[0], Integer.parseInt(p[1]), Double.parseDouble(p[2]));
        }
    }

    record Streak(String ticker, int length, int startDay, int endDay) {}

    static Map<String, List<Tick>> byTicker(List<String> lines) {
        return lines.stream().map(Tick::parse)
                .sorted(Comparator.comparingInt(Tick::day))
                .collect(Collectors.groupingBy(Tick::ticker, TreeMap::new, Collectors.toList()));
    }

    static Streak longestRising(String ticker, List<Tick> t) {
        int best = 1, bestStart = 0, cur = 1, curStart = 0;
        for (int i = 1; i < t.size(); i++) {
            if (t.get(i).price() > t.get(i - 1).price()) cur++;
            else { cur = 1; curStart = i; }
            if (cur > best) { best = cur; bestStart = curStart; }
        }
        return new Streak(ticker, best, t.get(bestStart).day(), t.get(bestStart + best - 1).day());
    }

    // F1
    static double maxProfit(List<Tick> t) {
        double min = Double.MAX_VALUE, profit = 0;
        for (Tick x : t) {
            min = Math.min(min, x.price());
            profit = Math.max(profit, x.price() - min);
        }
        return profit;
    }

    // F2
    static double maxProfitUnlimited(List<Tick> t) {
        return IntStream.range(1, t.size())
                .mapToDouble(i -> Math.max(0, t.get(i).price() - t.get(i - 1).price()))
                .sum();
    }

    // F3
    static double bestDayGainPct(List<Tick> t) {
        return IntStream.range(1, t.size())
                .mapToDouble(i -> 100 * (t.get(i).price() - t.get(i - 1).price()) / t.get(i - 1).price())
                .max().orElse(0);
    }

    public static void main(String[] args) {
        List<String> lines = List.of(
                "AAPL:1:100", "MSFT:1:300", "AAPL:2:101", "MSFT:2:290", "AAPL:3:99",
                "MSFT:3:295", "AAPL:4:102", "MSFT:4:310", "AAPL:5:105", "MSFT:5:305",
                "AAPL:6:110", "MSFT:6:320", "AAPL:7:108", "GOOG:1:150");

        List<Streak> streaks = new ArrayList<>();
        System.out.println("Ticker  streak  days   maxProfit(1)  maxProfit(∞)  bestDay%");
        byTicker(lines).forEach((tk, t) -> {
            Streak s = longestRising(tk, t);
            streaks.add(s);
            System.out.printf("%-6s %5d   %d→%d  %11.1f  %12.1f  %8.2f%n", tk, s.length(), s.startDay(), s.endDay(),
                    maxProfit(t), maxProfitUnlimited(t), bestDayGainPct(t));
        });
        System.out.println("\nF4 longest overall: " + streaks.stream()
                .max(Comparator.comparingInt(Streak::length)).orElseThrow());
    }
}
