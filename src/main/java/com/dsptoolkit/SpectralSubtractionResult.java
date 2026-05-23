package com.dsptoolkit;

/**
 * Immutable container for the output of {@link SpectralSubtractor#process}.
 * <p>
 * Stores the buffer of cleaned frequency-domain frames produced by spectral
 * subtraction, along with all the metadata needed to reconstruct a
 * time-domain signal via IFFT + overlap-add in a subsequent phase.
 * </p>
 *
 * <h3>Frame buffer layout:</h3>
 * <p>
 * {@code cleanedFrames[f]} is an <b>interleaved</b> {@code double[]} array
 * of length {@code windowSize * 2}, where index {@code 2k} holds the
 * <b>real</b> part and index {@code 2k+1} holds the <b>imaginary</b> part
 * of the cleaned complex spectrum at frequency bin {@code k}. Each frame
 * contains both positive and mirrored negative frequencies so it can be
 * passed directly to {@link FFT#calculateIFFT(double[])}.
 * </p>
 *
 * <h3>Performance note:</h3>
 * <p>
 * This uses flat {@code double[][]} instead of {@code Complex[][]} to
 * eliminate object churn. Each frame's array is a contiguous block of
 * doubles with excellent cache locality for the IFFT pass.
 * </p>
 *
 * @see SpectralSubtractor
 */
public final class SpectralSubtractionResult {

    private final double[][] cleanedFrames;
    private final int numFrames;
    private final int freqBins;
    private final int windowSize;
    private final int hopSize;
    private final double alpha;
    private final double sampleRate;
    private final int originalLength;

    /**
     * Constructs a spectral subtraction result.
     *
     * @param cleanedFrames  the buffer of cleaned interleaved spectra,
     *                       {@code [numFrames][windowSize * 2]}
     * @param numFrames      number of STFT frames processed
     * @param freqBins       number of positive-frequency bins (windowSize/2)
     * @param windowSize     the FFT window size used (e.g. 1024)
     * @param hopSize        the hop size used (e.g. 512)
     * @param alpha          the over-subtraction factor that was applied
     * @param sampleRate     the signal's sample rate in Hz
     * @param originalLength the original time-domain signal length in samples
     */
    SpectralSubtractionResult(double[][] cleanedFrames, int numFrames,
                              int freqBins, int windowSize, int hopSize,
                              double alpha, double sampleRate, int originalLength) {
        this.cleanedFrames = cleanedFrames;
        this.numFrames = numFrames;
        this.freqBins = freqBins;
        this.windowSize = windowSize;
        this.hopSize = hopSize;
        this.alpha = alpha;
        this.sampleRate = sampleRate;
        this.originalLength = originalLength;
    }

    /**
     * Returns the buffer of cleaned frequency-domain frames.
     * <p>
     * Each {@code double[]} array has length {@code windowSize * 2} in
     * interleaved format (Re at even indices, Im at odd indices) and is
     * ready for IFFT via {@link FFT#calculateIFFT(double[])}. The
     * positive-frequency bins contain cleaned magnitudes with preserved
     * original phase; the negative-frequency bins are conjugate-mirrored
     * for real-signal reconstruction.
     * </p>
     *
     * @return the cleaned frames buffer {@code [numFrames][windowSize * 2]}
     */
    public double[][] getCleanedFrames() {
        return cleanedFrames;
    }

    /** Returns the number of STFT frames that were processed. */
    public int getNumFrames() {
        return numFrames;
    }

    /** Returns the number of positive-frequency bins (windowSize / 2). */
    public int getFreqBins() {
        return freqBins;
    }

    /** Returns the FFT window size used during processing. */
    public int getWindowSize() {
        return windowSize;
    }

    /** Returns the hop size used during processing. */
    public int getHopSize() {
        return hopSize;
    }

    /** Returns the over-subtraction factor (α) that was applied. */
    public double getAlpha() {
        return alpha;
    }

    /** Returns the sample rate of the source signal. */
    public double getSampleRate() {
        return sampleRate;
    }

    /**
     * Returns the original time-domain signal length in samples.
     * <p>
     * This is needed during overlap-add reconstruction to trim the
     * output to the correct length (the STFT may produce extra samples
     * due to zero-padding in the final frame).
     * </p>
     */
    public int getOriginalLength() {
        return originalLength;
    }

    @Override
    public String toString() {
        return String.format(
                "SpectralSubtractionResult[frames=%d, bins=%d, window=%d, hop=%d, α=%.2f, sr=%.0f Hz]",
                numFrames, freqBins, windowSize, hopSize, alpha, sampleRate);
    }
}
