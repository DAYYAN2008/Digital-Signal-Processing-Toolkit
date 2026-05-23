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
 * <h3>Performance design:</h3>
 * <ul>
 *   <li>All computation uses flat primitive {@code double[]} arrays in
 *       interleaved format — <b>zero {@link Complex} objects</b> are
 *       created during processing.</li>
 *   <li>A single scratch buffer is pre-allocated and reused for every
 *       STFT frame's windowing + FFT.</li>
 *   <li>Magnitude and phase extraction operate directly on the
 *       interleaved FFT output with no intermediate array copies.</li>
 * </ul>
 *
 * <h3>Algorithm (per STFT frame):</h3>
 * <ol>
 *   <li>Extract a 1024-sample segment and apply the Hamming window into
 *       an interleaved scratch buffer.</li>
 *   <li>Compute the in-place FFT via {@link FFT#calculateFFT(double[])}.</li>
 *   <li>For each frequency bin, compute the <b>magnitude</b>
 *       ({@code √(re² + im²)}) and the <b>phase</b>
 *       ({@code atan2(im, re)}).</li>
 *   <li>Perform over-subtraction:
 *       {@code cleanMag[k] = max(currentMag[k] − α · noiseProfile[k],
 *       β · noiseProfile[k])}</li>
 *   <li>Recombine cleaned magnitude with the <em>original</em> phase to
 *       produce a cleaned interleaved spectrum:
 *       {@code re = cleanMag · cos(phase), im = cleanMag · sin(phase)}</li>
 * </ol>
 *
 * <p>The result is a {@link SpectralSubtractionResult} that holds all cleaned
 * frames in a {@code double[][]} buffer (interleaved format), ready for
 * downstream IFFT and overlap-add reconstruction.</p>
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
     * <b>Allocation budget:</b> Outside the frame loop, this method allocates
     * the Hamming window, scratch buffer, magnitude/phase work arrays, and
     * the output frame matrix. Inside the frame loop, <b>zero objects or
     * arrays are allocated</b>.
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

        // ── Pre-compute Hamming window (allocated once) ──
        double[] window = hammingWindow(WINDOW_SIZE);

        // ── Calculate frame count ──
        int numFrames = Math.max(1, (samples.length - WINDOW_SIZE) / HOP_SIZE + 1);

        // ── Pre-allocate work buffers (allocated once, reused every frame) ──
        double[] scratch = new double[WINDOW_SIZE * 2]; // interleaved FFT buffer
        double[] magnitude = new double[FREQ_BINS];
        double[] phase = new double[FREQ_BINS];

        // ── Allocate the cleaned frames buffer ──
        // Each frame stores a FULL interleaved complex spectrum (needed for IFFT)
        double[][] cleanedFrames = new double[numFrames][WINDOW_SIZE * 2];

        // ── Processing loop: one STFT frame at a time ──
        for (int frame = 0; frame < numFrames; frame++) {
            int offset = frame * HOP_SIZE;

            // ── Step 1: Fused window + interleave (zero allocation) ──
            for (int i = 0; i < WINDOW_SIZE; i++) {
                int idx = offset + i;
                scratch[2 * i] = (idx < samples.length) ? samples[idx] * window[i] : 0.0;
                scratch[2 * i + 1] = 0.0;
            }

            // ── Step 2: In-place FFT (zero allocation) ──
            FFT.calculateFFT(scratch);

            // ── Step 3: Extract magnitude and phase for positive frequencies ──
            for (int bin = 0; bin < FREQ_BINS; bin++) {
                double re = scratch[2 * bin];
                double im = scratch[2 * bin + 1];
                magnitude[bin] = Math.sqrt(re * re + im * im);
                phase[bin] = Math.atan2(im, re);
            }

            // ── Step 4: Spectral subtraction with over-subtraction and spectral floor ──
            // ── Step 5: Recombine cleaned magnitude + original phase ──
            double[] outFrame = cleanedFrames[frame];

            for (int bin = 0; bin < FREQ_BINS; bin++) {
                double floor = SPECTRAL_FLOOR_FACTOR * noiseProfile[bin];
                double cleanMag = Math.max(magnitude[bin] - (alpha * noiseProfile[bin]), floor);

                outFrame[2 * bin] = cleanMag * Math.cos(phase[bin]);
                outFrame[2 * bin + 1] = cleanMag * Math.sin(phase[bin]);
            }

            // Mirror for negative frequencies (conjugate symmetry for real signals)
            // Bin 0 (DC) and bin N/2 are their own mirrors; bins 1..N/2-1 mirror
            // to bins N-1..N/2+1
            for (int bin = FREQ_BINS; bin < WINDOW_SIZE; bin++) {
                int mirrorBin = WINDOW_SIZE - bin;
                if (mirrorBin < FREQ_BINS) {
                    double floor = SPECTRAL_FLOOR_FACTOR * noiseProfile[mirrorBin];
                    double cleanMag = Math.max(magnitude[mirrorBin] - (alpha * noiseProfile[mirrorBin]), floor);

                    outFrame[2 * bin] = cleanMag * Math.cos(-phase[mirrorBin]);
                    outFrame[2 * bin + 1] = cleanMag * Math.sin(-phase[mirrorBin]);
                } else {
                    // Nyquist bin — set to zero (safe default)
                    outFrame[2 * bin] = 0.0;
                    outFrame[2 * bin + 1] = 0.0;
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
