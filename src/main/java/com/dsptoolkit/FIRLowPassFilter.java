package com.dsptoolkit;

import java.util.Arrays;

/**
 * Finite Impulse Response (FIR) low-pass filter using a windowed-sinc design.
 * <p>
 * An FIR filter computes each output sample as a weighted sum (convolution) of
 * the current and past input samples:
 * </p>
 * <pre>
 *   y[n] = Σ (k=0 to M-1) h[k] · x[n - k]
 * </pre>
 * <p>
 * where {@code h[k]} are the filter coefficients (impulse response) and {@code M}
 * is the filter order (number of taps).
 * </p>
 *
 * <h3>Coefficient design:</h3>
 * <p>
 * Coefficients are computed using the <strong>windowed-sinc</strong> method:
 * </p>
 * <ol>
 *   <li>The ideal low-pass impulse response is {@code h_ideal[n] = sin(2π·fc·n) / (π·n)},
 *       which is the sinc function scaled by the normalized cutoff frequency {@code fc}.</li>
 *   <li>A <strong>Hamming window</strong> is applied to truncate the infinite sinc to a
 *       finite length while minimising spectral leakage:
 *       {@code w[n] = 0.54 - 0.46·cos(2πn / (M-1))}.</li>
 *   <li>The windowed coefficients are normalised so their sum equals 1.0, ensuring
 *       unity DC gain (no amplification at 0 Hz).</li>
 * </ol>
 *
 * <p>A <strong>simple moving average</strong> mode is also available via
 * {@link #createMovingAverage(int)}, where all coefficients are equal ({@code 1/M}).
 * This provides a quick smoothing filter without frequency-domain tuning.</p>
 *
 * @see Filter
 */
public class FIRLowPassFilter extends Filter {

    private final double[] coefficients;
    private final double[] delayLine;
    private int delayIndex;

    /**
     * Constructs an FIR low-pass filter with windowed-sinc coefficients.
     *
     * @param order              the filter order (number of taps). Must be a positive odd number
     *                           for linear-phase symmetry; if even, it will be incremented by 1.
     * @param normalizedCutoff   the cutoff frequency as a fraction of the Nyquist frequency,
     *                           i.e. {@code cutoffHz / (sampleRate / 2)}. Must be in (0, 1).
     * @throws IllegalArgumentException if order is less than 1 or normalizedCutoff is out of range
     */
    public FIRLowPassFilter(int order, double normalizedCutoff) {
        if (order < 1) {
            throw new IllegalArgumentException("Filter order must be at least 1. Got: " + order);
        }
        if (normalizedCutoff <= 0.0 || normalizedCutoff >= 1.0) {
            throw new IllegalArgumentException(
                    "Normalized cutoff must be in (0, 1). Got: " + normalizedCutoff);
        }

        // Ensure odd order for symmetric linear-phase response
        if (order % 2 == 0) {
            order++;
        }

        this.coefficients = designWindowedSinc(order, normalizedCutoff);
        this.delayLine = new double[order];
        this.delayIndex = 0;
    }

    /**
     * Private constructor for pre-computed coefficients (used by factory methods).
     */
    private FIRLowPassFilter(double[] coefficients) {
        this.coefficients = Arrays.copyOf(coefficients, coefficients.length);
        this.delayLine = new double[coefficients.length];
        this.delayIndex = 0;
    }

    /**
     * Creates a simple moving average filter.
     * <p>
     * All coefficients are set to {@code 1/windowSize}, providing uniform
     * weighting over the last {@code windowSize} samples. This is the simplest
     * FIR low-pass filter and is useful for quick signal smoothing.
     * </p>
     *
     * @param windowSize the number of samples to average over (must be ≥ 1)
     * @return a new {@code FIRLowPassFilter} configured as a moving average
     * @throws IllegalArgumentException if windowSize is less than 1
     */
    public static FIRLowPassFilter createMovingAverage(int windowSize) {
        if (windowSize < 1) {
            throw new IllegalArgumentException("Window size must be at least 1. Got: " + windowSize);
        }
        double[] coeffs = new double[windowSize];
        double weight = 1.0 / windowSize;
        Arrays.fill(coeffs, weight);
        return new FIRLowPassFilter(coeffs);
    }

    /**
     * Designs windowed-sinc FIR low-pass coefficients with a Hamming window.
     * <p>
     * The sinc function defines the ideal (infinite-length) low-pass impulse response.
     * The Hamming window tapers the edges to reduce sidelobes in the frequency response,
     * achieving ~-43 dB sidelobe attenuation.
     * </p>
     *
     * @param order            the number of taps (coefficients)
     * @param normalizedCutoff the cutoff as a fraction of Nyquist
     * @return the normalized coefficient array
     */
    private static double[] designWindowedSinc(int order, double normalizedCutoff) {
        double[] h = new double[order];
        int center = order / 2;
        double sum = 0.0;

        for (int i = 0; i < order; i++) {
            // Sinc function: ideal low-pass impulse response
            if (i == center) {
                h[i] = 2.0 * normalizedCutoff;
            } else {
                double n = i - center;
                h[i] = Math.sin(2.0 * Math.PI * normalizedCutoff * n) / (Math.PI * n);
            }

            // Hamming window: w[n] = 0.54 - 0.46 * cos(2πn / (M-1))
            double window = 0.54 - 0.46 * Math.cos(2.0 * Math.PI * i / (order - 1));
            h[i] *= window;

            sum += h[i];
        }

        // Normalize for unity DC gain
        if (sum != 0.0) {
            for (int i = 0; i < order; i++) {
                h[i] /= sum;
            }
        }

        return h;
    }

    /**
     * Processes a single input sample through the FIR filter.
     * <p>
     * Inserts the new sample into a circular delay line and computes the
     * convolution sum with the filter coefficients. The circular buffer
     * avoids array shifting, giving O(M) per-sample cost where M is the
     * filter order.
     * </p>
     *
     * @param sample the input sample
     * @return the filtered output sample
     */
    @Override
    public double processSample(double sample) {
        // Insert new sample into the circular delay line
        delayLine[delayIndex] = sample;

        double output = 0.0;
        int index = delayIndex;

        // Convolve: walk backwards through the delay line
        for (int i = 0; i < coefficients.length; i++) {
            output += coefficients[i] * delayLine[index];
            index--;
            if (index < 0) {
                index = delayLine.length - 1;
            }
        }

        // Advance the circular buffer pointer
        delayIndex = (delayIndex + 1) % delayLine.length;

        return output;
    }

    /**
     * Resets the delay line to all zeros, clearing any prior signal state.
     */
    @Override
    public void reset() {
        Arrays.fill(delayLine, 0.0);
        delayIndex = 0;
    }

    /**
     * Returns a defensive copy of the filter coefficients.
     *
     * @return the coefficient array
     */
    public double[] getCoefficients() {
        return Arrays.copyOf(coefficients, coefficients.length);
    }

    /**
     * Returns the filter order (number of taps).
     *
     * @return the number of coefficients
     */
    public int getOrder() {
        return coefficients.length;
    }
}
