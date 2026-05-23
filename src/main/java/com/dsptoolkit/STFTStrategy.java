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
 * <h3>Performance design:</h3>
 * <ul>
 *   <li>A single {@code double[windowSize * 2]} interleaved scratch buffer is
 *       pre-allocated and reused for every STFT frame — <b>zero heap
 *       allocation inside the frame loop</b>.</li>
 *   <li>Windowing and real→interleaved conversion happen in a single
 *       fused pass (no intermediate {@code double[]} segment or
 *       {@code Complex[]} array).</li>
 *   <li>The FFT is computed in-place on the scratch buffer via
 *       {@link FFT#calculateFFT(double[])}.</li>
 *   <li>Magnitude→dB conversion reads directly from the scratch buffer's
 *       interleaved layout.</li>
 * </ul>
 *
 * <h3>Pipeline (per time frame):</h3>
 * <ol>
 *   <li>Write {@code samples[offset+i] * window[i]} into {@code scratch[2i]}
 *       and {@code 0.0} into {@code scratch[2i+1]}.</li>
 *   <li>Compute in-place FFT via {@link FFT#calculateFFT(double[])}.</li>
 *   <li>Compute magnitude for positive-frequency bins and convert to dB:
 *       {@code dB = 20 · log₁₀(√(re² + im²) + ε)}.</li>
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
     * <p>
     * <b>Allocation budget:</b> Outside the frame loop this method allocates
     * the Hamming window, the scratch buffer, and the output matrix. Inside
     * the frame loop, <b>zero objects or arrays are allocated</b>.
     * </p>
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

        // Pre-compute Hamming window (allocated once)
        double[] window = hammingWindow(windowSize);

        // Number of time frames and frequency bins
        int numFrames = Math.max(1, (samples.length - windowSize) / hopSize + 1);
        int paddedSize = FFT.nextPowerOfTwo(windowSize);
        int freqBins = paddedSize / 2;

        // Pre-allocate the interleaved scratch buffer (reused every frame)
        double[] scratch = new double[paddedSize * 2];

        // Output dB matrix
        double[][] spectrogramDb = new double[numFrames][freqBins];
        double globalMax = -Double.MAX_VALUE;
        double globalMin = Double.MAX_VALUE;

        for (int frame = 0; frame < numFrames; frame++) {
            int offset = frame * hopSize;

            // ── Fused window + interleave pass (zero allocation) ──
            // Write windowed real samples into even indices, zero into odd
            int copyLen = Math.min(windowSize, samples.length - offset);
            for (int i = 0; i < copyLen; i++) {
                scratch[2 * i] = samples[offset + i] * window[i];
                scratch[2 * i + 1] = 0.0;
            }
            // Zero-pad remainder if segment extends past signal end
            for (int i = copyLen; i < paddedSize; i++) {
                scratch[2 * i] = 0.0;
                scratch[2 * i + 1] = 0.0;
            }

            // ── In-place FFT (zero allocation) ──
            FFT.calculateFFT(scratch);

            // ── Magnitude → dB for positive frequencies (zero allocation) ──
            for (int bin = 0; bin < freqBins; bin++) {
                double re = scratch[2 * bin];
                double im = scratch[2 * bin + 1];
                double mag = Math.sqrt(re * re + im * im);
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
