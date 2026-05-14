package com.dsptoolkit;

/**
 * Spectral Subtraction engine for noise reduction.
 * <p>
 * This class implements the core processing loop of the spectral subtraction
 * algorithm. It iterates over an entire audio signal using the standard STFT
 * frame parameters (1024-sample Hamming window, 512-sample hop) and performs
 * per-bin magnitude subtraction against a pre-computed noise profile.
 * </p>
 *
 * <h3>Algorithm (per STFT frame):</h3>
 * <ol>
 *   <li>Extract a 1024-sample segment and apply the Hamming window.</li>
 *   <li>Compute the FFT via {@link FFT#calculateFFT(Complex[])}.</li>
 *   <li>For each frequency bin, compute the <b>magnitude</b>
 *       ({@link Complex#abs()}) and the <b>phase</b>
 *       ({@link Complex#phase()}).</li>
 *   <li>Perform over-subtraction:
 *       {@code cleanMag[k] = max(currentMag[k] − α · noiseProfile[k], 0)}</li>
 *   <li>Recombine cleaned magnitude with the <em>original</em> phase to
 *       produce a cleaned {@code Complex[]} spectrum:
 *       {@code cleanBin = cleanMag · (cos(phase) + i·sin(phase))}</li>
 * </ol>
 *
 * <p>The result is a {@link SpectralSubtractionResult} that holds all cleaned
 * frames in a {@code Complex[][]} buffer, ready for downstream IFFT and
 * overlap-add reconstruction.</p>
 *
 * <h3>Design notes:</h3>
 * <ul>
 *   <li>The existing STFT math is <b>not altered</b>. This class replicates
 *       the same windowing and FFT calls to obtain the full Complex spectrum
 *       (magnitude + phase), which the existing {@link STFTStrategy} discards
 *       in favour of dB magnitudes only.</li>
 *   <li>Phase preservation is critical — the original noisy phase is kept
 *       intact and paired with the cleaned magnitude for reconstruction.</li>
 *   <li>The over-subtraction factor α ≥ 1.0 controls aggressiveness.
 *       Higher α removes more noise but introduces more musical noise
 *       (tonal artifacts).</li>
 * </ul>
 *
 * @see STFTStrategy
 * @see SpectralSubtractionResult
 */
public final class SpectralSubtractor {

    /** Default STFT window size (must match STFTStrategy defaults). */
    private static final int WINDOW_SIZE = 1024;

    /** Default STFT hop size (50% overlap). */
    private static final int HOP_SIZE = 512;

    /** Number of positive-frequency bins = windowSize / 2. */
    private static final int FREQ_BINS = WINDOW_SIZE / 2;

    /** Spectral floor factor to prevent musical noise. */
    private static final double SPECTRAL_FLOOR_FACTOR = 0.02;

    // Prevent instantiation
    private SpectralSubtractor() {
        throw new UnsupportedOperationException(
                "SpectralSubtractor is a utility class and cannot be instantiated.");
    }

    /**
     * Performs spectral subtraction on the entire input signal.
     * <p>
     * The method walks through the signal using STFT framing, computes
     * the FFT for each frame, subtracts the noise profile from each bin's
     * magnitude (with over-subtraction factor α), preserves the original
     * phase, and stores the cleaned Complex spectrum for each frame.
     * </p>
     *
     * @param samples      the full mono time-domain audio signal
     * @param noiseProfile the average linear magnitude per frequency bin
     *                     (as computed by Phase 1 noise estimation)
     * @param alpha        the over-subtraction factor (≥ 1.0 typical;
     *                     1.0 = standard subtraction, &gt;1.0 = aggressive)
     * @param sampleRate   the signal's sample rate in Hz
     * @return a {@link SpectralSubtractionResult} containing the cleaned
     *         frames buffer and processing metadata
     * @throws IllegalArgumentException if inputs are null/empty, alpha is
     *                                  negative, or noiseProfile length
     *                                  doesn't match the expected bin count
     */
    public static SpectralSubtractionResult process(double[] samples,
                                                     double[] noiseProfile,
                                                     double alpha,
                                                     double sampleRate) {
        // ── Input validation ──
        if (samples == null || samples.length == 0) {
            throw new IllegalArgumentException("Samples must not be null or empty.");
        }
        if (noiseProfile == null || noiseProfile.length == 0) {
            throw new IllegalArgumentException("Noise profile must not be null or empty.");
        }
        if (noiseProfile.length != FREQ_BINS) {
            throw new IllegalArgumentException(
                    "Noise profile length (" + noiseProfile.length
                            + ") must match the number of frequency bins (" + FREQ_BINS + ").");
        }
        if (alpha < 0) {
            throw new IllegalArgumentException("Alpha must be non-negative. Got: " + alpha);
        }
        if (sampleRate <= 0) {
            throw new IllegalArgumentException("Sample rate must be positive. Got: " + sampleRate);
        }

        // ── Pre-compute Hamming window ──
        double[] window = hammingWindow(WINDOW_SIZE);

        // ── Calculate frame count ──
        int numFrames = Math.max(1, (samples.length - WINDOW_SIZE) / HOP_SIZE + 1);

        // ── Allocate the cleaned frames buffer ──
        // Each frame stores the FULL windowSize Complex[] spectrum (needed for IFFT)
        Complex[][] cleanedFrames = new Complex[numFrames][WINDOW_SIZE];

        // ── Processing loop: one STFT frame at a time ──
        for (int frame = 0; frame < numFrames; frame++) {
            int offset = frame * HOP_SIZE;

            // ── Step 1: Extract and window the segment ──
            double[] segment = new double[WINDOW_SIZE];
            for (int i = 0; i < WINDOW_SIZE; i++) {
                int idx = offset + i;
                if (idx < samples.length) {
                    segment[i] = samples[idx] * window[i];
                }
                // Out-of-bounds samples are implicitly zero-padded
            }

            // ── Step 2: FFT ──
            Complex[] fftInput = FFT.toComplexArray(segment);
            Complex[] fftResult = FFT.calculateFFT(fftInput);

            // ── Step 3: Extract magnitude and phase for positive frequencies ──
            double[] magnitude = new double[FREQ_BINS];
            double[] phase = new double[FREQ_BINS];

            for (int bin = 0; bin < FREQ_BINS; bin++) {
                magnitude[bin] = fftResult[bin].abs();
                phase[bin] = fftResult[bin].phase();
            }

            // ── Step 4: Spectral subtraction with over-subtraction and spectral floor ──
            double[] cleanMag = new double[FREQ_BINS];
            for (int bin = 0; bin < FREQ_BINS; bin++) {
                double floor = SPECTRAL_FLOOR_FACTOR * noiseProfile[bin];
                cleanMag[bin] = Math.max(magnitude[bin] - (alpha * noiseProfile[bin]), floor);
            }

            // ── Step 5: Recombine cleaned magnitude + original phase → Complex ──
            // Positive frequencies (bins 0 to N/2 - 1)
            for (int bin = 0; bin < FREQ_BINS; bin++) {
                double re = cleanMag[bin] * Math.cos(phase[bin]);
                double im = cleanMag[bin] * Math.sin(phase[bin]);
                cleanedFrames[frame][bin] = new Complex(re, im);
            }

            // Mirror for negative frequencies (conjugate symmetry for real signals)
            // Bin 0 (DC) and bin N/2 are their own mirrors; bins 1..N/2-1 mirror
            // to bins N-1..N/2+1
            for (int bin = FREQ_BINS; bin < WINDOW_SIZE; bin++) {
                int mirrorBin = WINDOW_SIZE - bin;
                if (mirrorBin < FREQ_BINS) {
                    double re = cleanMag[mirrorBin] * Math.cos(-phase[mirrorBin]);
                    double im = cleanMag[mirrorBin] * Math.sin(-phase[mirrorBin]);
                    cleanedFrames[frame][bin] = new Complex(re, im);
                } else {
                    // Nyquist bin — set to zero (safe default)
                    cleanedFrames[frame][bin] = new Complex(0.0);
                }
            }
        }

        return new SpectralSubtractionResult(
                cleanedFrames, numFrames, FREQ_BINS, WINDOW_SIZE, HOP_SIZE,
                alpha, sampleRate, samples.length);
    }

    /**
     * Generates a Hamming window of the given length.
     * <p>
     * Identical to the window used in {@link STFTStrategy} to ensure
     * spectral consistency between analysis and synthesis.
     * </p>
     *
     * @param length the window length
     * @return the window coefficients
     */
    private static double[] hammingWindow(int length) {
        double[] w = new double[length];
        for (int i = 0; i < length; i++) {
            w[i] = 0.54 - 0.46 * Math.cos(2.0 * Math.PI * i / (length - 1));
        }
        return w;
    }
}
