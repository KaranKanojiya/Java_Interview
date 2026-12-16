package interview.level3_multithreading.real_world_problems;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ============================================================================
 * UPLOADING MULTI-GB FILES — Chunked, parallel, retryable, resumable
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * WHY NOT JUST `Files.readAllBytes()` + one HTTP POST?
 * ────────────────────────────────────────────────────
 *   - 5 GB into a byte[] → OutOfMemoryError (and byte[] max is ~2 GB anyway)
 *   - One TCP stream is bandwidth-limited; a network blip restarts from 0%
 *   - Server/proxy timeouts kill long single requests
 *
 * THE STANDARD DESIGN (S3 Multipart Upload / GCS resumable / Azure blocks)
 * ──────────────────────────────────────────────────────────────────────
 *
 *   ┌──────────────┐  1. initiate → uploadId
 *   │   5 GB file  │
 *   └──────┬───────┘
 *          │ 2. split logically into N parts of 8–100 MB (offset, length)
 *          ▼     (no copying — each worker reads ITS slice via FileChannel
 *   ┌────┬────┬────┬────┬────┐     positional read)
 *   │ P1 │ P2 │ P3 │ P4 │ .. │
 *   └─┬──┴─┬──┴─┬──┴─┬──┴────┘
 *     │    │    │    │  3. bounded pool (4–16 threads) uploads parts in
 *     ▼    ▼    ▼    ▼     parallel; each part has its own checksum + retry
 *   ┌────────────────────────┐   with exponential backoff
 *   │   Object storage (S3)  │
 *   └────────────────────────┘
 *          4. complete(uploadId, [partNo → ETag]) → server stitches the parts
 *
 *   RESUME: persist {uploadId, completed parts} → on restart only upload the
 *           missing parts.
 *
 * MEMORY BOUND: threads × chunkSize (e.g. 8 × 16 MB = 128 MB) regardless of
 *               file size. That's the key sentence for the interview.
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "How many threads?"
 * A: "Upload is I/O-bound, so more than #cores is fine, but bound it by
 *     network bandwidth and memory (threads × chunk). Typically 4–16.
 *     With Java 21 virtual threads + a Semaphore to cap concurrency."
 *
 * Q: "How do you avoid reading the whole file into memory?"
 * A: "Each task does FileChannel.read(buffer, position) for its own offset —
 *     positional reads are thread-safe and don't move a shared file pointer.
 *     Or stream the slice directly into the HTTP body."
 *
 * Q: "What if part 37 fails?"
 * A: "Retry only part 37 with exponential backoff + jitter. After max retries,
 *     fail the upload but keep state so the user can resume later. Abort
 *     the multipart upload if abandoned to avoid storage costs."
 *
 * Q: "How do you guarantee integrity?"
 * A: "Per-part checksum (MD5/CRC32C) sent with the part and verified by the
 *     server, plus a whole-file checksum at the end."
 *
 * Q: "From a browser/Spring Boot server?"
 * A: "Don't proxy GBs through your app server. Issue PRE-SIGNED URLs per part
 *     and let the client upload directly to S3. If you must receive it, stream
 *     the request body (no MultipartFile in memory, set
 *     spring.servlet.multipart.file-size-threshold so it spills to disk)."
 */
public class LargeFileChunkedUpload {

    private static final int CHUNK_SIZE = 1024 * 1024; // 1 MB for demo (use 8–100 MB in prod)
    private static final int PARALLELISM = 4;
    private static final int MAX_RETRIES = 5;

    record Part(int number, long offset, int length) {}
    record PartResult(int number, String checksum) {}

    public static void main(String[] args) throws Exception {
        System.out.println("=== Large File Chunked Upload ===\n");
        Path file = createDemoFile(10 * 1024 * 1024 + 123); // ~10 MB
        FakeObjectStorage storage = new FakeObjectStorage(0.15); // 15% of calls fail

        String uploadId = storage.initiate(file.getFileName().toString());
        List<Part> parts = planParts(Files.size(file));
        System.out.printf("  file=%,d bytes, parts=%d, threads=%d, uploadId=%s%n",
                Files.size(file), parts.size(), PARALLELISM, uploadId);

        Set<Integer> alreadyDone = Set.of(); // load from a checkpoint file to RESUME
        Map<Integer, String> etags = uploadAll(file, parts, uploadId, storage, alreadyDone);

        String remoteHash = storage.complete(uploadId, etags);
        String localHash = sha256(Files.readAllBytes(file)); // ok for the small demo file only
        System.out.println("\n  local  sha256 = " + localHash);
        System.out.println("  remote sha256 = " + remoteHash);
        System.out.println("  integrity OK  = " + localHash.equals(remoteHash));
        Files.deleteIfExists(file);
    }

    static List<Part> planParts(long size) {
        List<Part> parts = new ArrayList<>();
        int n = 1;
        for (long off = 0; off < size; off += CHUNK_SIZE) {
            parts.add(new Part(n++, off, (int) Math.min(CHUNK_SIZE, size - off)));
        }
        return parts;
    }

    static Map<Integer, String> uploadAll(Path file, List<Part> parts, String uploadId,
                                          FakeObjectStorage storage, Set<Integer> alreadyDone)
            throws IOException, InterruptedException, ExecutionException {
        Map<Integer, String> etags = new ConcurrentSkipListMap<>();
        AtomicLong bytesSent = new AtomicLong();
        long total = Files.size(file);

        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ);
             ExecutorService pool = Executors.newFixedThreadPool(PARALLELISM)) {

            List<CompletableFuture<PartResult>> futures = parts.stream()
                    .filter(p -> !alreadyDone.contains(p.number()))
                    .map(p -> CompletableFuture.supplyAsync(() -> uploadWithRetry(channel, p, uploadId, storage), pool)
                            .whenComplete((r, ex) -> {
                                if (r != null) {
                                    etags.put(r.number(), r.checksum());
                                    long sent = bytesSent.addAndGet(p.length());
                                    System.out.printf("  [%s] part %2d done  progress %3d%%%n",
                                            Thread.currentThread().getName(), p.number(), sent * 100 / total);
                                }
                            }))
                    .toList();

            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).get();
        }
        return etags;
    }

    static PartResult uploadWithRetry(FileChannel channel, Part part, String uploadId, FakeObjectStorage storage) {
        ByteBuffer buf = ByteBuffer.allocate(part.length());
        try {
            // Positional read: thread-safe, doesn't touch the channel's shared position
            while (buf.hasRemaining()) {
                channel.read(buf, part.offset() + buf.position());
            }
        } catch (IOException e) {
            throw new CompletionException(e);
        }
        byte[] data = buf.array();
        String checksum = sha256(data);

        for (int attempt = 1; ; attempt++) {
            try {
                storage.uploadPart(uploadId, part.number(), data, checksum);
                return new PartResult(part.number(), checksum);
            } catch (IOException e) {
                if (attempt == MAX_RETRIES) throw new CompletionException(e);
                long backoff = (long) (50 * Math.pow(2, attempt - 1) + ThreadLocalRandom.current().nextInt(20));
                System.out.printf("  [%s] part %2d failed (attempt %d) → retry in %d ms%n",
                        Thread.currentThread().getName(), part.number(), attempt, backoff);
                try { Thread.sleep(backoff); } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new CompletionException(ie);
                }
            }
        }
    }

    /** Simulates S3 multipart API: initiate / uploadPart / complete. */
    static class FakeObjectStorage {
        private final double failureRate;
        private final Map<String, Map<Integer, byte[]>> uploads = new ConcurrentHashMap<>();
        private final AtomicInteger ids = new AtomicInteger();

        FakeObjectStorage(double failureRate) { this.failureRate = failureRate; }

        String initiate(String key) {
            String id = key + "-" + ids.incrementAndGet();
            uploads.put(id, new ConcurrentHashMap<>());
            return id;
        }

        void uploadPart(String id, int partNo, byte[] data, String checksum) throws IOException {
            sleepQuietly(30 + ThreadLocalRandom.current().nextInt(40)); // network latency
            if (ThreadLocalRandom.current().nextDouble() < failureRate) throw new IOException("connection reset");
            if (!sha256(data).equals(checksum)) throw new IOException("checksum mismatch");
            uploads.get(id).put(partNo, data.clone());
        }

        String complete(String id, Map<Integer, String> etags) {
            Map<Integer, byte[]> parts = uploads.get(id);
            if (parts.size() != etags.size()) throw new IllegalStateException("missing parts");
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                new TreeMap<>(parts).values().forEach(md::update);
                return HexFormat.of().formatHex(md.digest());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    static Path createDemoFile(int size) throws IOException {
        Path p = Files.createTempFile("big-upload", ".bin");
        try (RandomAccessFile raf = new RandomAccessFile(p.toFile(), "rw")) {
            byte[] block = new byte[64 * 1024];
            Random r = new Random(42);
            int written = 0;
            while (written < size) {
                r.nextBytes(block);
                int len = Math.min(block.length, size - written);
                raf.write(block, 0, len);
                written += len;
            }
        }
        return p;
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static void sleepQuietly(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
