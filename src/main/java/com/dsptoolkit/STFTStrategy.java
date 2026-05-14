package com.dsptoolkit;

/**
 * Concrete {@link AnalysisStrategy} that computes a Short-Time Fourier Transform
 * (STFT) to produce a 2-D time–frequency spectrogram.
 * <p>
 * The STFT breaks the signal into overlapping, windowed segments and computes
 * an FFT on each one. The result is a matrix where each column represents a
 * time frame and each row a frequency bin, enabling analysis of how the spectral
 * content evolves over time.
 * </p>
 *
 * <h3>Pipeline (per time frame):</h3>
 * <ol>
 *   <li>Extract a segment of {@code windowSize} samples starting at
 *       {@code frame × hopSize}.</li>
 *   <li>Apply a <b>Hamming window</b> to reduce spectral leakage:
 *       {@code w[n] = 0.54 − 0.46 · cos(2πn / (N−1))}.</li>
 *   <li>Compute the FFT via {@link FFT#calculateFFT(Complex[])}.</li>
 *   <li>Take the magnitude of positive-frequency bins and convert to dB:
 *       {@code dB = 20 · log₁₀(|X[k]| + ε)}.</li>
 * </ol>
 *
 * <h3>Parameters:</h3>
 * <ul>
 *   <li><b>windowSize</b>: Number of samples per FFT frame. Must be a power
 *       of two. Larger windows give better frequency resolution but poorer
 *       time resolution (the Heisenberg–Gabor uncertainty trade-off).</li>
 *   <li><b>hopSize</b>: Number of samples between consecutive windows.
 *       Smaller hops give more time frames (smoother horizontal axis) at
 *       the cost of increased computation.</li>
 * </ul>
 *
 * @see StandardFFTStrategy
 * @see AnalysisResult
 */
public class STFTStrategy implements AnalysisStrategy {

    /** Small constant to avoid log(0). */
    private static final double EPSILON = 1e-10;

    private final int windowSize;
    private final int hopSize;

    /**
     * Constructs an STFT strategy with the specified window and hop sizes.
     *
     * @param windowSize the FFT window size (must be a power of two, ≥ 64)
     * @param hopSize    the hop size in samples (typically windowSize/2)
     * @throws IllegalArgumentException if windowSize is not a power of two or hopSize ≤ 0
     */
    public STFTStrategy(int windowSize, int hopSize) {
        if (windowSize < 64) {
            throw new IllegalArgumentException(
                    "Window size must be ≥ 64. Got: " + windowSize);
        }
        if (hopSize <= 0) {
            throw new IllegalArgumentException(
                    "Hop size must be positive. Got: " + hopSize);
        }
        this.windowSize = windowSize;
        this.hopSize = hopSize;
    }

    /**
     * Constructs an STFT strategy with default parameters:
     * 1024-sample window, 512-sample hop (50% overlap).
     */
    public STFTStrategy() {
        this(1024, 512);
    }

    @Override
    public String getName() {
        return "STFT Spectrogram";
    }

    /**
     * Computes the STFT spectrogram of the input signal.
     *
     * @param samples    mono time-domain samples
     * @param sampleRate the sampling rate in Hz
     * @return an {@link AnalysisResult} of type {@link AnalysisResult.Type#SPECTROGRAM}
     */
    @Override
    public AnalysisResult analyze(double[] samples, double sampleRate) {
        if (samples == null || samples.length == 0) {
            throw new IllegalArgumentException("Samples must not be null or empty.");
        }
        if (sampleRate <= 0) {
            throw new IllegalArgumentException("Sample rate must be positive.");
        }

        // Pre-compute Hamming window
        double[] window = hammingWindow(windowSize);

        // Number of time frames and frequency bins
        int numFrames = Math.max(1, (samples.length - windowSize) / hopSize + 1);
        int paddedSize = FFT.nextPowerOfTwo(windowSize);
        int freqBins = paddedSize / 2;

        double[][] spectrogramDb = new double[numFrames][freqBins];
        double globalMax = -Double.MAX_VALUE;
        double globalMin = Double.MAX_VALUE;

        for (int frame = 0; frame < numFrames; frame++) {
            int offset = frame * hopSize;

            // Extract and window the segment
            double[] segment = new double[windowSize];
            for (int i = 0; i < windowSize; i++) {
                int idx = offset + i;
                if (idx < samples.length) {
                    segment[i] = samples[idx] * window[i];
                }
            }

            // FFT
            Complex[] fftInput = FFT.toComplexArray(segment);
            Complex[] fftResult = FFT.calculateFFT(fftInput);

            // Magnitude → dB for positive frequencies
            for (int bin = 0; bin < freqBins; bin++) {
                double mag = fftResult[bin].abs();
                double db = 20.0 * Math.log10(mag + EPSILON);
                spectrogramDb[frame][bin] = db;

                if (db > globalMax) globalMax = db;
                if (db < globalMin) globalMin = db;
            }
        }

        return AnalysisResult.ofSpectrogram(spectrogramDb, sampleRate,
                globalMax, globalMin, freqBins);
    }

    /**
     * Generates a Hamming window of the given length.
     * <p>
     * The Hamming window is defined as:
     * {@code w[n] = 0.54 − 0.46 · cos(2πn / (N−1))}
     * </p>
     *
     * @param length the window length
     * @return the window coefficients
     */
    private double[] hammingWindow(int length) {
        double[] w = new double[length];
        for (int i = 0; i < length; i++) {
            w[i] = 0.54 - 0.46 * Math.cos(2.0 * Math.PI * i / (length - 1));
        }
        return w;
    }

    /** Returns the FFT window size. */
    public int getWindowSize() { return windowSize; }

    /** Returns the hop size. */
    public int getHopSize() { return hopSize; }

    @Override
    public String toString() {
        return getName();
    }
}
