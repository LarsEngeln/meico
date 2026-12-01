package meico.audio;

import java.io.IOException;
import java.util.Arrays;

/**
 * Combines short- and long-window constant-Q analyses on a shared frequency grid.
 * The short window favors time localization; the long window favors frequency
 * selectivity. Where the long analysis is run, the combined value is their
 * pointwise minimum; below its adaptive low cut, short-window magnitudes are
 * retained. This is a conservative visualization, not an invertible transform
 * or a calibrated amplitude estimate.
 */
public final class MultiResolutionConstantQSpectrogram extends LogSpectrogram {
    private final ConstantQSpectrogram shortSpectrogram;
    private final ConstantQSpectrogram longSpectrogram;
    private MultiResolutionConstantQSpectrogram(double sampleRate, int hopSize, int firstFrame, double[] frequencies,
                                                float[][] magnitudes, ConstantQSpectrogram shortSpectrogram,
                                                ConstantQSpectrogram longSpectrogram) {
        super(sampleRate, hopSize, firstFrame, shortSpectrogram.getFrameCount(), frequencies, magnitudes, shortSpectrogram.isDecibels());
        this.shortSpectrogram = shortSpectrogram;
        this.longSpectrogram = longSpectrogram;
    }

    /**
     * Computes two FFT-based analyses sequentially, each parallelized over bins, and
     * combines their magnitudes with a pointwise minimum where both are computed.
     * Their window lengths are ceil(scale * Q * sampleRate / frequency), where Q is defined by the
     * common bins-per-octave grid. The same periodic window, normalization,
     * frame centers and zero padding are used in both analyses. Adaptive low cut
     * is enabled by default; bins below the cutoff retain their short-window values.
     *
     * @param samples normalized mono samples in [-1, 1]
     * @param sampleRate samples per second
     * @param hopSize distance between frame centers in samples
     * @param minFrequency lowest center frequency in Hz
     * @param maxFrequency highest permitted center frequency in Hz, at most Nyquist
     * @param binsPerSemitone number of logarithmic bins per semitone
     * @param threads maximum workers used by each analysis
     * @param window periodic analysis window
     * @param shortWindowScale positive multiplier for the short window length
     * @param longWindowScale multiplier for the long window length, greater than shortWindowScale
     * @return the combined spectrogram and its individual analyses
     * @throws IOException if a worker fails or the caller is interrupted
     */
    public static MultiResolutionConstantQSpectrogram compute(double[] samples, double sampleRate, int hopSize,
                                                              double minFrequency, double maxFrequency,
                                                              int binsPerSemitone, int threads,
                                                              Window.Type window,
                                                              double shortWindowScale, double longWindowScale) throws IOException {
        return computeInternal(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone,
                threads, window, shortWindowScale, longWindowScale, true, true, null);
    }

    /** Select dBFS (true) or linear magnitudes (false) for both analyses and their minimum. */
    public static MultiResolutionConstantQSpectrogram compute(double[] samples, double sampleRate, int hopSize,
                                                              double minFrequency, double maxFrequency,
                                                              int binsPerSemitone, int threads,
                                                              Window.Type window,
                                                              double shortWindowScale, double longWindowScale,
                                                              boolean decibels) throws IOException {
        return computeInternal(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone,
                threads, window, shortWindowScale, longWindowScale, decibels, true, null);
    }

    /**
     * Select dBFS or linear magnitudes and control adaptive low-frequency pruning.
     * @param decibels return dBFS values instead of linear magnitudes
     * @param adaptiveLowCut skip long-window bins below the lowest short-window row above average energy
     */
    public static MultiResolutionConstantQSpectrogram compute(double[] samples, double sampleRate, int hopSize,
                                                              double minFrequency, double maxFrequency,
                                                              int binsPerSemitone, int threads,
                                                              Window.Type window,
                                                              double shortWindowScale, double longWindowScale,
                                                              boolean decibels, boolean adaptiveLowCut) throws IOException {
        return computeInternal(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone,
                threads, window, shortWindowScale, longWindowScale, decibels, adaptiveLowCut, null);
    }

    /**
     * Reports short-window rows as SHORT and combined rows as FINAL.
     * Progress counts short rows plus the long rows actually computed.
     * The long-window pass queues bins by descending energy in their short-window
     * rows; equal-energy bins retain ascending frequency order. By default,
     * only bins from the lowest short-window row above the mean row energy
     * upward are included in the long-window analysis. Lower bins retain their
     * short-window magnitudes in the combined result.
     * Each computed final row is emitted as soon as its long-window row has been combined.
     */
    public static MultiResolutionConstantQSpectrogram compute(double[] samples, double sampleRate, int hopSize,
                                                              double minFrequency, double maxFrequency,
                                                              int binsPerSemitone, int threads,
                                                              Window.Type window,
                                                              double shortWindowScale, double longWindowScale,
                                                              SpectrogramProgress progress) throws IOException {
        return compute(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone, threads,
                window, shortWindowScale, longWindowScale, true, true, progress);
    }

    /** Select output units and report short and final rows in those units. */
    public static MultiResolutionConstantQSpectrogram compute(double[] samples, double sampleRate, int hopSize,
                                                              double minFrequency, double maxFrequency,
                                                              int binsPerSemitone, int threads,
                                                              Window.Type window,
                                                              double shortWindowScale, double longWindowScale,
                                                              boolean decibels,
                                                              SpectrogramProgress progress) throws IOException {
        if (progress == null)
            throw new IllegalArgumentException("Progress handle must not be null");
        return compute(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone, threads,
                window, shortWindowScale, longWindowScale, decibels, true, progress);
    }

    /**
     * Select output units and adaptive low-frequency pruning, and report computed rows.
     * @param decibels report dBFS values instead of linear magnitudes
     * @param adaptiveLowCut skip long-window bins below the lowest short-window row above average energy
     */
    public static MultiResolutionConstantQSpectrogram compute(double[] samples, double sampleRate, int hopSize,
                                                              double minFrequency, double maxFrequency,
                                                              int binsPerSemitone, int threads,
                                                              Window.Type window,
                                                              double shortWindowScale, double longWindowScale,
                                                              boolean decibels, boolean adaptiveLowCut,
                                                              SpectrogramProgress progress) throws IOException {
        if (progress == null)
            throw new IllegalArgumentException("Progress handle must not be null");
        return computeInternal(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone,
                threads, window, shortWindowScale, longWindowScale, decibels, adaptiveLowCut, progress);
    }

    /**
     * Computes a half-open range of frames on the original signal's hop grid.
     * Both component analyses use the entire signal as window context, and
     * their times and the combined times remain relative to its beginning.
     * The adaptive low cut and energy ordering use only the selected frames,
     * so the combined result can differ from a slice of a full analysis.
     *
     * @param firstFrame first frame to compute, inclusive
     * @param endFrame last frame to compute, exclusive
     * @throws IllegalArgumentException if the range or analysis parameters are invalid
     * @throws IOException if a worker fails or the caller is interrupted
     */
    public static MultiResolutionConstantQSpectrogram computeFrames(double[] samples, double sampleRate, int hopSize,
                                                                     double minFrequency, double maxFrequency,
                                                                     int binsPerSemitone, int threads, Window.Type window,
                                                                     double shortWindowScale, double longWindowScale,
                                                                     int firstFrame, int endFrame) throws IOException {
        return computeFrames(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone, threads,
                window, shortWindowScale, longWindowScale, true, true, firstFrame, endFrame);
    }

    /** Select output units and adaptive low cut for the selected frame range. */
    public static MultiResolutionConstantQSpectrogram computeFrames(double[] samples, double sampleRate, int hopSize,
                                                                     double minFrequency, double maxFrequency,
                                                                     int binsPerSemitone, int threads, Window.Type window,
                                                                     double shortWindowScale, double longWindowScale,
                                                                     boolean decibels, boolean adaptiveLowCut,
                                                                     int firstFrame, int endFrame) throws IOException {
        if (firstFrame < 0 || endFrame < firstFrame)
            throw new IllegalArgumentException("Invalid constant-Q frame range");
        return computeInternal(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone, threads,
                window, shortWindowScale, longWindowScale, decibels, adaptiveLowCut, null, firstFrame, endFrame);
    }

    /** Reports selected short and combined rows in local frame order. */
    public static MultiResolutionConstantQSpectrogram computeFrames(double[] samples, double sampleRate, int hopSize,
                                                                     double minFrequency, double maxFrequency,
                                                                     int binsPerSemitone, int threads, Window.Type window,
                                                                     double shortWindowScale, double longWindowScale,
                                                                     boolean decibels, boolean adaptiveLowCut,
                                                                     int firstFrame, int endFrame,
                                                                     SpectrogramProgress progress) throws IOException {
        if (progress == null)
            throw new IllegalArgumentException("Progress handle must not be null");
        if (firstFrame < 0 || endFrame < firstFrame)
            throw new IllegalArgumentException("Invalid constant-Q frame range");
        return computeInternal(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone, threads,
                window, shortWindowScale, longWindowScale, decibels, adaptiveLowCut, progress, firstFrame, endFrame);
    }

    private static MultiResolutionConstantQSpectrogram computeInternal(double[] samples, double sampleRate, int hopSize,
                                                              double minFrequency, double maxFrequency,
                                                              int binsPerSemitone, int threads,
                                                              Window.Type window,
                                                              double shortWindowScale, double longWindowScale,
                                                              boolean decibels, boolean adaptiveLowCut,
                                                              SpectrogramProgress progress) throws IOException {
        return computeInternal(samples, sampleRate, hopSize, minFrequency, maxFrequency, binsPerSemitone, threads,
                window, shortWindowScale, longWindowScale, decibels, adaptiveLowCut, progress, 0, -1);
    }

    private static MultiResolutionConstantQSpectrogram computeInternal(double[] samples, double sampleRate, int hopSize,
                                                              double minFrequency, double maxFrequency,
                                                              int binsPerSemitone, int threads, Window.Type window,
                                                              double shortWindowScale, double longWindowScale,
                                                              boolean decibels, boolean adaptiveLowCut,
                                                              SpectrogramProgress progress, int firstFrame, int endFrame) throws IOException {
        if (!Double.isFinite(shortWindowScale) || !Double.isFinite(longWindowScale)
                || shortWindowScale <= 0.0 || longWindowScale <= shortWindowScale)
            throw new IllegalArgumentException("Window scales must be finite, positive, and ordered short < long");
        if (samples == null)
            throw new IllegalArgumentException("Audio samples must not be null");
        // Snapshot once so both analyses see the same signal even if the caller changes it.
        double[] input = samples.clone();
        // Identical frequency bins and frame centers make the two magnitudes directly comparable.
        ConstantQSpectrogram shortResult = ConstantQSpectrogram.computeRange(input, sampleRate, hopSize, minFrequency,
                maxFrequency, binsPerSemitone, threads, window, shortWindowScale, null,
                progress == null ? null : new ConstantQSpectrogram.BinObserver() {
                    public void start(int bins, int frames) {
                        progress.start(frames == 0 ? 0 : bins);
                    }

                    public void complete(int bin, float[] row) throws IOException {
                        progress.complete(SpectrogramProgress.Stage.SHORT, bin, row);
                    }
                }, decibels, firstFrame, endFrame);
        int bins = shortResult.getBinCount();
        int frames = shortResult.getFrameCount();
        double[] frequencies = new double[bins];
        float[][] magnitudes = new float[bins][frames];
        int[] binOrder = orderByShortWindowEnergy(shortResult, adaptiveLowCut);
        int firstLongBin = bins;
        for (int bin : binOrder)
            firstLongBin = Math.min(firstLongBin, bin);
        if (progress != null)
            progress.addTotalBins(frames == 0 ? 0 : binOrder.length);
        ConstantQSpectrogram longResult = ConstantQSpectrogram.computeRange(input, sampleRate, hopSize, minFrequency,
                maxFrequency, binsPerSemitone, threads, window, longWindowScale,
                binOrder,
                progress == null ? null : new ConstantQSpectrogram.BinObserver() {
                    public void start(int ignoredBins, int ignoredFrames) {
                    }

                    public void complete(int bin, float[] row) throws IOException {
                        combineRow(shortResult, bin, row, magnitudes[bin]);
                        progress.complete(SpectrogramProgress.Stage.FINAL, bin, magnitudes[bin]);
                    }
                }, decibels, firstFrame, endFrame);
        for (int bin = 0; bin < bins; ++bin) {
            if (Thread.currentThread().isInterrupted())
                throw new IOException("Multiresolution constant-Q analysis interrupted");
            frequencies[bin] = shortResult.getFrequency(bin);
            if (progress == null) {
                for (int frame = 0; frame < frames; ++frame) {
                    if ((frame & INTERRUPT_CHECK_MASK) == 0 && Thread.currentThread().isInterrupted())
                        throw new IOException("Multiresolution constant-Q analysis interrupted");
                    // Keep the smaller magnitude; real events may also be suppressed.
                    magnitudes[bin][frame] = bin < firstLongBin ? shortResult.getMagnitude(frame, bin)
                            : Math.min(shortResult.getMagnitude(frame, bin),
                                    longResult.getMagnitude(frame, bin - firstLongBin));
                }
            } else if (bin < firstLongBin) {
                for (int frame = 0; frame < frames; ++frame) {
                    if ((frame & INTERRUPT_CHECK_MASK) == 0 && Thread.currentThread().isInterrupted())
                        throw new IOException("Multiresolution constant-Q analysis interrupted");
                    magnitudes[bin][frame] = shortResult.getMagnitude(frame, bin);
                }
            }
        }
        return new MultiResolutionConstantQSpectrogram(sampleRate, hopSize, firstFrame, frequencies, magnitudes, shortResult, longResult);
    }

    private static int[] orderByShortWindowEnergy(ConstantQSpectrogram spectrogram, boolean adaptiveLowCut)
            throws IOException {
        int bins = spectrogram.getBinCount();
        double[] energy = new double[bins];
        Integer[] order = new Integer[bins];
        double totalEnergy = 0.0;
        for (int bin = 0; bin < bins; ++bin) {
            order[bin] = bin;
            for (int frame = 0; frame < spectrogram.getFrameCount(); ++frame) {
                if ((frame & INTERRUPT_CHECK_MASK) == 0 && Thread.currentThread().isInterrupted())
                    throw new IOException("Multiresolution constant-Q analysis interrupted");
                double magnitude = spectrogram.getMagnitude(frame, bin);
                if (spectrogram.isDecibels())
                    magnitude = Math.pow(10.0, magnitude / 20.0);
                energy[bin] += magnitude * magnitude;
            }
            totalEnergy += energy[bin];
        }
        int firstBin = bins;
        if (adaptiveLowCut && bins > 0) {
            double averageEnergy = totalEnergy / bins;
            for (int bin = 0; bin < bins; ++bin)
                if (energy[bin] > averageEnergy) {
                    firstBin = bin;
                    break;
                }
        } else if (!adaptiveLowCut) {
            firstBin = 0;
        }
        final int lowestIncludedBin = firstBin;
        Arrays.sort(order, (left, right) -> {
            int byEnergy = Double.compare(energy[right], energy[left]);
            return byEnergy != 0 ? byEnergy : Integer.compare(left, right);
        });
        int includedBins = bins - firstBin;
        int[] binOrder = new int[includedBins];
        int position = 0;
        for (int bin : order)
            if (bin >= lowestIncludedBin)
                binOrder[position++] = bin;
        return binOrder;
    }

    private static void combineRow(ConstantQSpectrogram shortResult, int bin, float[] longRow, float[] output) throws IOException {
        for (int frame = 0; frame < output.length; ++frame) {
            if ((frame & INTERRUPT_CHECK_MASK) == 0 && Thread.currentThread().isInterrupted())
                throw new IOException("Multiresolution constant-Q analysis interrupted");
            output[frame] = Math.min(shortResult.getMagnitude(frame, bin), longRow[frame]);
        }
    }

    /** Returns the magnitude analysis with the shorter windows. */
    public ConstantQSpectrogram getShortSpectrogram() {
        return shortSpectrogram;
    }

    /**
     * Returns the longer-window analysis, which may contain only a high-frequency
     * suffix of the common grid when adaptive low cut is enabled.
     */
    public ConstantQSpectrogram getLongSpectrogram() {
        return longSpectrogram;
    }

}
