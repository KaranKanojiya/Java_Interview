package interview.level1_core.exceptions.real_world_problems;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * ============================================================================
 * #4 CHECKED EXCEPTIONS INSIDE LAMBDAS / STREAMS
 * Level: 1 → 2 — Exceptions meet Java 8 Streams
 * ============================================================================
 *
 * THE PROBLEM
 *   paths.stream().map(p -> Files.readString(p))     // ❌ does not compile
 *   Function.apply() declares no checked exceptions, so a lambda that throws
 *   IOException can't be a Function.
 *
 * OPTIONS (know all 4, recommend 1 or 3)
 *   1) WRAP in UncheckedIOException / a custom unchecked exception
 *      — explicit, keeps the cause; caller catches UncheckedIOException and
 *        can unwrap getCause(). JDK itself does this (Files.lines iteration).
 *   2) Generic helper: ThrowingFunction<T,R> + unchecked(f) adapter — less noise.
 *   3) Return a VALUE instead of throwing: Optional (lose the reason) or a
 *      Result/Either type (keep the reason) → stream continues. See #5.
 *   4) "Sneaky throw" — trick the compiler via generics to rethrow a checked
 *      exception without declaring it. Works (Lombok @SneakyThrows) but hides
 *      checked exceptions from callers — mention it, don't recommend it.
 *
 * ============================================================================
 * INTERVIEW Q&A / FOLLOW-UPS
 * ============================================================================
 *
 * Q: "Where is the exception thrown — at map() or later?"
 * A: "Streams are lazy: at the TERMINAL operation (toList/forEach), so the
 *     try/catch must surround the terminal op, not the map() call."
 *
 * Q: "Files.lines() — what can go wrong?"
 * A: "Opening throws IOException (checked). A read error DURING iteration is
 *     thrown as UncheckedIOException. And it must be closed:
 *     try (Stream<String> s = Files.lines(p)) {...}"
 *
 * Q: "Exception in a parallel stream?"
 * A: "It propagates to the caller of the terminal op; other tasks may keep
 *     running briefly. Only one exception is rethrown (others are lost/suppressed)."
 *
 * Q: "Why not just catch inside the lambda and return null?"
 * A: "null flows into the next stage → NPE far from the cause. Use Optional
 *     + flatMap(Optional::stream), or a Result type."
 * ============================================================================
 */
public class CheckedExceptionsInLambdas {

    @FunctionalInterface
    interface ThrowingFunction<T, R> {
        R apply(T t) throws Exception;
    }

    static <T, R> Function<T, R> unchecked(ThrowingFunction<T, R> f) {
        return t -> {
            try {
                return f.apply(t);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
    }

    static <T, R> Function<T, Optional<R>> optional(ThrowingFunction<T, R> f) {
        return t -> {
            try {
                return Optional.ofNullable(f.apply(t));
            } catch (Exception e) {
                return Optional.empty();
            }
        };
    }

    @SuppressWarnings("unchecked")
    static <E extends Throwable> RuntimeException sneakyThrow(Throwable e) throws E {
        throw (E) e;                                     // erasure: E becomes Throwable at runtime
    }

    static String readSneaky(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw CheckedExceptionsInLambdas.<RuntimeException>sneakyThrow(e);   // no 'throws IOException'!
        }
    }

    public static void main(String[] args) throws IOException {
        Path ok = Files.createTempFile("ok", ".txt");
        Files.writeString(ok, "hello");
        Path missing = ok.resolveSibling("does-not-exist-" + System.nanoTime() + ".txt");
        List<Path> paths = List.of(ok, missing);

        try {
            System.out.println("=== 1) Wrap in UncheckedIOException (inline) ===");
            try {
                paths.stream().map(p -> {
                    try { return Files.readString(p); }
                    catch (IOException e) { throw new UncheckedIOException("reading " + p.getFileName(), e); }
                }).toList();
            } catch (UncheckedIOException e) {
                System.out.println("  caught at terminal op: " + e.getMessage()
                        + " | cause=" + e.getCause().getClass().getSimpleName());
            }

            System.out.println("\n=== 2) Helper adapter unchecked(Files::readString) ===");
            try {
                paths.stream().map(unchecked(Files::readString)).toList();
            } catch (UncheckedIOException e) {
                System.out.println("  " + e.getCause().getClass().getSimpleName());
            }

            System.out.println("\n=== 3) Optional: skip failures, keep going ===");
            List<String> contents = paths.stream()
                    .map(optional(Files::readString))
                    .flatMap(Optional::stream)
                    .toList();
            System.out.println("  contents = " + contents + " (reason for failure is lost → see #5 Result type)");

            System.out.println("\n=== 4) Sneaky throw (Lombok @SneakyThrows style) ===");
            try {
                paths.stream().map(CheckedExceptionsInLambdas::readSneaky).toList();
            } catch (Exception e) {                       // must catch Exception: compiler doesn't know it's IOException
                System.out.println("  real checked exception escaped undeclared: " + e.getClass().getSimpleName());
            }

            System.out.println("\n=== Laziness: no exception until the terminal op ===");
            Stream<String> lazy = paths.stream().map(unchecked(Files::readString));
            System.out.println("  stream built, nothing thrown yet…");
            try { lazy.forEach(s -> {}); }
            catch (UncheckedIOException e) { System.out.println("  …thrown inside forEach()"); }
        } finally {
            Files.deleteIfExists(ok);
        }
    }
}
