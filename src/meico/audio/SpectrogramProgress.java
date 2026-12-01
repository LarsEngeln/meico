package meico.audio;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Single-use, thread-safe progress handle for a CQT computation.
 * The total is zero until analysis parameters have been validated.
 */
public final class SpectrogramProgress {
    public enum Stage { CQT, SHORT, FINAL }

    /**
     * Called with a zero-based frequency bin and a private copy of its time row.
     * Calls are serialized but may run on worker threads and in any bin order.
     * Marshal UI updates to the UI thread; do not block waiting for the calculation.
     * Throwing a runtime exception aborts the calculation with an IOException.
     */
    @FunctionalInterface
    public interface RowListener {
        void onRow(Stage stage, int bin, float[] magnitudes);
    }

    private final RowListener listener;
    private volatile int totalBins;
    private final AtomicInteger processedBins = new AtomicInteger();
    private boolean started;
    private IOException listenerFailure;

    public SpectrogramProgress() {
        this(null);
    }

    public SpectrogramProgress(RowListener listener) {
        this.listener = listener;
    }

    /** Returns the number of frequency rows to calculate; adaptive analyses may extend this after the short pass. */
    public int getTotalBins() {
        return totalBins;
    }

    /** Returns the number of rows calculated and successfully delivered so far. */
    public int getProcessedBins() {
        return processedBins.get();
    }

    synchronized void start(int bins) {
        if (started)
            throw new IllegalStateException("A progress handle may only be used for one computation");
        started = true;
        totalBins = bins;
    }

    synchronized void addTotalBins(int bins) {
        if (!started || bins < 0)
            throw new IllegalStateException("Progress total can only be extended after computation starts");
        totalBins += bins;
    }

    synchronized void complete(Stage stage, int bin, float[] row) throws IOException {
        if (listenerFailure != null)
            throw listenerFailure;
        if (Thread.currentThread().isInterrupted())
            throw new IOException("Spectrogram progress interrupted");
        if (listener != null && stage != null) {
            try {
                listener.onRow(stage, bin, row.clone());
            } catch (RuntimeException e) {
                listenerFailure = new IOException("Spectrogram row listener failed", e);
                throw listenerFailure;
            }
        }
        processedBins.incrementAndGet();
    }
}
