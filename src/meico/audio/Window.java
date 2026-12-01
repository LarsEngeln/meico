package meico.audio;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Periodic analysis window with lazily cached values indexed from zero.
 * Instances are shared by type and size and are safe for concurrent use.
 * Cached instances and requested values are retained for the process lifetime.
 */
public final class Window {
    public enum Type {
        HANN(0.5) {
            @Override
            double value(double phase) {
                return 0.5 - 0.5 * Math.cos(phase);
            }
        },
        BLACKMAN_HARRIS(0.35875) {
            @Override
            double value(double phase) {
                // Four-term periodic Blackman-Harris: lower sidelobes, wider main lobe.
                return 0.35875 - 0.48829 * Math.cos(phase)
                        + 0.14128 * Math.cos(2.0 * phase) - 0.01168 * Math.cos(3.0 * phase);
            }
        };

        private final double coherentGain;

        Type(double coherentGain) {
            this.coherentGain = coherentGain;
        }

        abstract double value(double phase);
    }

    private static final ConcurrentMap<Type, ConcurrentMap<Integer, Window>> WINDOWS = new ConcurrentHashMap<>();

    private final Type type;
    private final int size;
    private final ConcurrentMap<Integer, Double> values = new ConcurrentHashMap<>();

    private Window(Type type, int size) {
        this.type = type;
        this.size = size;
    }

    /** Returns the shared window for this type and positive size without computing any values. */
    public static Window getInstance(Type type, int size) {
        if (type == null || size <= 0)
            throw new IllegalArgumentException("Window type must not be null and size must be positive");
        return WINDOWS.computeIfAbsent(type, key -> new ConcurrentHashMap<>())
                .computeIfAbsent(size, key -> new Window(type, key));
    }

    /** Computes a missing value once; valid indices are in [0, size). */
    public double getValue(int index) {
        if (index < 0 || index >= size)
            throw new IndexOutOfBoundsException("Window index out of range: " + index);
        return values.computeIfAbsent(index, key -> type.value(2.0 * Math.PI * key / size));
    }

    public Type getType() {
        return type;
    }

    public int getSize() {
        return size;
    }

    /** Returns the nominal coherent gain of the periodic window. */
    public double getCoherentGain() {
        return type.coherentGain;
    }
}
