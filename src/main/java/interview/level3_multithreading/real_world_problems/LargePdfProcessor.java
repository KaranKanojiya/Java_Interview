package interview.level3_multithreading.real_world_problems;

import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ============================================================================
 * READING A MULTI-GB PDF — Page batches + bounded pipeline + back-pressure
 * Level: 3 — Real-World Multithreading Problems
 * ============================================================================
 *
 * WHY IS PDF HARDER THAN A TEXT FILE?
 * ───────────────────────────────────
 *   - You can't split a PDF at arbitrary byte offsets: content is a graph of
 *     objects referenced through the cross-reference (xref) table at the END.
 *   - So parallelism is by PAGE, not by byte range.
 *   - A PDDocument (Apache PDFBox) is NOT thread-safe → never share one
 *     document instance between threads for extraction.
 *
 * MEMORY: load with a temp-file-backed cache instead of heap:
 *
 *     // PDFBox 3.x
 *     try (PDDocument doc = Loader.loadPDF(new RandomAccessReadBufferedFile(file),
 *                                         "", null, null,
 *                                         IOUtils.createTempFileOnlyStreamCache())) {
 *         int pages = doc.getNumberOfPages();
 *     }
 *
 * DESIGN (implemented below with a simulated document):
 *
 *   ┌──────────┐ page ranges ┌─────────────────────┐  text  ┌─────────────┐
 *   │ Planner  │────────────▶│ Extractor workers   │───────▶│ Bounded     │
 *   │ 1..N in  │             │ (each opens its OWN │        │ BlockingQ   │
 *   │ batches  │             │  PDDocument, reads  │        │ (back-      │
 *   └──────────┘             │  pages [s..e])      │        │  pressure)  │
 *                            └─────────────────────┘        └──────┬──────┘
 *                                                                  ▼
 *                                                  ┌──────────────────────┐
 *                                                  │ Consumers: index /   │
 *                                                  │ OCR / DB / Elastic   │
 *                                                  └──────────────────────┘
 *
 *   Per worker (real PDFBox code):
 *
 *     PDFTextStripper stripper = new PDFTextStripper();  // not thread-safe → one per task
 *     stripper.setStartPage(start);
 *     stripper.setEndPage(end);
 *     String text = stripper.getText(doc);
 *
 * ============================================================================
 * INTERVIEW Q&A
 * ============================================================================
 *
 * Q: "How do you read a 3 GB PDF without OOM?"
 * A: "Don't load it into a byte[]. Open with a file-backed RandomAccessRead +
 *     temp-file stream cache, process a batch of pages at a time, release
 *     each batch's results downstream immediately, and use a bounded queue
 *     so extraction can't outrun the consumer."
 *
 * Q: "How do you parallelise it if PDDocument is not thread-safe?"
 * A: "Each worker opens its own PDDocument for its page range (opening is
 *     cheap with a file-backed reader — it only parses the xref), or split
 *     the PDF first into smaller files (PDFBox Splitter / qpdf) and process
 *     those independently. Parallelism ≈ #cores because text extraction/OCR
 *     is CPU-bound."
 *
 * Q: "What about scanned PDFs?"
 * A: "Render each page to an image (PDFRenderer) and OCR (Tesseract). That's
 *     very CPU-heavy → fixed pool sized to cores, or offload to a queue +
 *     horizontally scaled workers (SQS/Kafka)."
 *
 * Q: "How do you make it resumable / fault tolerant?"
 * A: "Track processed page ranges (DB / checkpoint file). Failed batches are
 *     retried individually; a corrupt page goes to a dead-letter list instead
 *     of failing the whole document."
 */
public class LargePdfProcessor {

    private static final int TOTAL_PAGES = 200;
    private static final int PAGES_PER_BATCH = 20;
    private static final int EXTRACTORS = Runtime.getRuntime().availableProcessors();
    private static final int QUEUE_CAPACITY = 3; // small on purpose → shows back-pressure
    private static final PageText POISON = new PageText(-1, -1, "");

    record PageText(int startPage, int endPage, String text) {}

    public static void main(String[] args) throws Exception {
        System.out.println("=== Large PDF Processor (simulated PDFBox) ===\n");
        BlockingQueue<PageText> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
        Map<Integer, Integer> wordsPerBatch = new ConcurrentSkipListMap<>();
        AtomicInteger totalWords = new AtomicInteger();

        Thread consumer = Thread.ofPlatform().name("indexer").start(() -> {
            try {
                while (true) {
                    PageText pt = queue.take();
                    if (pt == POISON) break;
                    int words = pt.text().split("\\s+").length;
                    wordsPerBatch.put(pt.startPage(), words);
                    totalWords.addAndGet(words);
                    Thread.sleep(40); // slow consumer (e.g. Elasticsearch bulk index)
                    System.out.printf("  [indexer] pages %3d-%3d indexed (%d words), queue=%d%n",
                            pt.startPage(), pt.endPage(), words, queue.size());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        long start = System.nanoTime();
        try (ExecutorService extractors = Executors.newFixedThreadPool(EXTRACTORS)) {
            for (int s = 1; s <= TOTAL_PAGES; s += PAGES_PER_BATCH) {
                final int from = s, to = Math.min(TOTAL_PAGES, s + PAGES_PER_BATCH - 1);
                extractors.submit(() -> {
                    try (SimulatedPdfDocument doc = SimulatedPdfDocument.open("huge.pdf")) { // own instance per task
                        String text = doc.extractText(from, to);
                        queue.put(new PageText(from, to, text)); // blocks when queue is full
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return null;
                });
            }
        } // close() waits for all extraction tasks
        queue.put(POISON);
        consumer.join();

        System.out.printf("%n  batches=%d, total words=%,d, time=%d ms%n",
                wordsPerBatch.size(), totalWords.get(), (System.nanoTime() - start) / 1_000_000);
    }

    /** Stand-in for PDDocument + PDFTextStripper. Deliberately NOT thread-safe. */
    static class SimulatedPdfDocument implements AutoCloseable {
        private final StringBuilder scratch = new StringBuilder(); // shared mutable state → not thread-safe

        static SimulatedPdfDocument open(String path) {
            return new SimulatedPdfDocument();
        }

        String extractText(int startPage, int endPage) {
            scratch.setLength(0);
            for (int p = startPage; p <= endPage; p++) {
                scratch.append("page ").append(p).append(" lorem ipsum dolor sit amet ");
                LargeFileChunkedUpload.sleepQuietly(2); // CPU work of parsing a page
            }
            return scratch.toString();
        }

        @Override
        public void close() {}
    }
}
