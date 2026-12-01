package meico.audio;

import meico.supplementary.ColorCoding;

import java.awt.image.BufferedImage;

/**
 * Magnitudes on a logarithmic frequency grid. Frames are centered at sample
 * zero and subsequent multiples of the hop size. A selected frame range
 * retains its original time positions, while local frame indices start at zero.
 */
public abstract class LogSpectrogram {
    // Bound the number of frequency rows; this is not a bound on total memory.
    static final int MAX_FREQUENCY_BINS = 65536;
    // Power-of-two intervals allow inexpensive interruption checks in hot loops.
    static final int INTERRUPT_CHECK_MASK = (1 << 16) - 1;
    static final int KERNEL_INTERRUPT_CHECK_MASK = (1 << 12) - 1;

    private final double sampleRate;
    private final int hopSize;
    private final int firstFrame;
    private final int frameCount;
    private final double[] frequencies;
    private final float[][] magnitudes;
    private final boolean decibels;

    LogSpectrogram(double sampleRate, int hopSize, int frameCount, double[] frequencies, float[][] magnitudes) {
        this(sampleRate, hopSize, frameCount, frequencies, magnitudes, false);
    }

    LogSpectrogram(double sampleRate, int hopSize, int frameCount, double[] frequencies, float[][] magnitudes, boolean decibels) {
        this(sampleRate, hopSize, 0, frameCount, frequencies, magnitudes, decibels);
    }

    LogSpectrogram(double sampleRate, int hopSize, int firstFrame, int frameCount,
                   double[] frequencies, float[][] magnitudes, boolean decibels) {
        this.sampleRate = sampleRate;
        this.hopSize = hopSize;
        this.firstFrame = firstFrame;
        this.frameCount = frameCount;
        this.frequencies = frequencies;
        this.magnitudes = magnitudes;
        this.decibels = decibels;
    }

    public int getFrameCount() {
        return frameCount;
    }

    public int getBinCount() {
        return frequencies.length;
    }

    public double getFrequency(int bin) {
        return frequencies[bin];
    }

    /** Returns the time in seconds relative to the beginning of the original signal. */
    public double getTime(int frame) {
        if (frame < 0 || frame >= frameCount)
            throw new IndexOutOfBoundsException("Invalid frame: " + frame);
        return (double) ((long) firstFrame + frame) * hopSize / sampleRate;
    }

    public float getMagnitude(int frame, int bin) {
        return magnitudes[bin][frame];
    }

    /** True when values are amplitude dBFS rather than linear magnitudes. */
    public boolean isDecibels() {
        return decibels;
    }

    static float lowestDecibel() {
        return -120.0f;
    }

    static float toDecibels(float magnitude) {
        return (float) Math.max(lowestDecibel(), 20.0 * Math.log10(magnitude));
    }

    /** Renders the spectrogram with normalization enabled. */
    public BufferedImage toImage(float gamma, ColorCoding colorCoding) {
        return toImage(true, gamma, colorCoding);
    }

    /**
     * Renders frequency bins from low to high, bottom to top, without changing
     * the underlying values. For dBFS, -120 dB maps to black and the maximum
     * maps to the top of the palette when normalized; otherwise 0 dBFS maps
     * to the top. For linear values, normalization maps the maximum to 1;
     * otherwise values are used directly. Values outside the display range are
     * clipped before gamma correction.
     *
     * @param normalize scale the image to the spectrogram's maximum
     * @param gamma positive gamma exponent applied after mapping to [0, 1]
     * @param colorCoding palette for nonzero mapped values
     * @return the spectrogram image
     */
    public BufferedImage toImage(boolean normalize, float gamma, ColorCoding colorCoding) {
        if (!Float.isFinite(gamma) || gamma <= 0.0f || colorCoding == null)
            throw new IllegalArgumentException("A positive gamma and color coding are required");
        if (frameCount == 0)
            return new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        float max = decibels ? lowestDecibel() : 0.0f;
        if (normalize)
            for (float[] bin : magnitudes)
                for (float magnitude : bin)
                    max = Math.max(max, magnitude);
        BufferedImage image = new BufferedImage(frameCount, frequencies.length, BufferedImage.TYPE_INT_RGB);
        if (normalize && (decibels ? max <= lowestDecibel() : max == 0.0f))
            return image;
        float upper = normalize ? max : (decibels ? 0.0f : 1.0f);
        for (int bin = 0; bin < frequencies.length; ++bin)
            for (int frame = 0; frame < frameCount; ++frame) {
                float value = decibels ? (magnitudes[bin][frame] - lowestDecibel()) / (upper - lowestDecibel())
                        : magnitudes[bin][frame] / upper;
                value = Math.max(0.0f, Math.min(1.0f, value));
                if (decibels && value == 0.0f) {
                    image.setRGB(frame, frequencies.length - 1 - bin, 0);
                    continue;
                }
                image.setRGB(frame, frequencies.length - 1 - bin,
                        colorCoding.getColor((float) Math.pow(value, gamma)).getRGB());
            }
        return image;
    }

    /** Renders the spectrogram with normalization, gamma 0.1 and the Inferno palette. */
    public BufferedImage toImage() {
        return toImage(true, 1.0f, new ColorCoding(ColorCoding.INFERNO));
    }

    /** Renders with the selected normalization, gamma 0.1 and the Inferno palette. */
    public BufferedImage toImage(boolean normalize) {
        return toImage(normalize, 1.0f, new ColorCoding(ColorCoding.INFERNO));
    }
}
