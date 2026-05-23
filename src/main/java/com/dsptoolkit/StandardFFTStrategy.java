package com.dsptoolkit;

/**
 * Concrete {@link AnalysisStrategy} that computes a single-frame FFT of the
 * entire input signal.
 * <p>
 * This strategy produces a <b>1-D frequency spectrum</b> showing the magnitude
 * of every frequency bin across the full duration of the signal. It is best
 * suited for stationary (time-invariant) signals where a single spectral
 * snapshot is sufficient.
 * </p>
 *
 * <h3>Pipeline:</h3>
 * <ol>
 *   <li>Zero-pad the input to the next power of two via
 *       {@link FFT#padToPowerOfTwo(double[])}.</li>
 *   <li>Convert to interleaved complex representation with
 *       {@link FFT#toInterleaved(double[])}.</li>
 *   <li>Compute the in-place Cooley-Tukey FFT via
 *       {@link FFT#calculateFFT(double[])}.</li>
 *   <li>Extract positive-frequency magnitudes and convert to dB:
 *       {@code dB = 20 · log₁₀(|X[k]| + ε)}.</li>
 * </ol>
 *
 * @see STFTStrategy
 * @see AnalysisResult
 */
public class StandardFFTStrategy implements AnalysisStrategy {

    /** Small constant to avoid log(0). */
    private static final double EPSILON = 1e-10;

    @Override
    public String getName() {
        return "Standard FFT";
    }

    /**
     * Computes the magnitude spectrum of the entire input signal.
     * <p>
     * Only the first {@code N/2} positive-frequency bins are returned
     * (the upper half is the conjugate mirror for real-valued input).
     * </p>
     *
     * @param samples    mono time-domain samples
     * @param sampleRate the sampling rate in Hz
     * @return an {@link AnalysisResult} of type {@link AnalysisResult.Type#SPECTRUM}
     */
    @Override
    public AnalysisResult analyze(double[] samples, double sampleRate) {
        if (samples == null || samples.length == 0) {
            throw new IllegalArgumentException("Samples must not be null or empty.");
        }
        if (sampleRate <= 0) {
            throw new IllegalArgumentException("Sample rate must be positive.");
        }

        // Pad to power of two
        double[] padded = FFT.padToPowerOfTwo(samples);

        // Convert to interleaved complex format
        double[] interleaved = FFT.toInterleaved(padded);

        // Forward FFT (in-place)
        FFT.calculateFFT(interleaved);

        // Extract positive-frequency magnitudes in dB
        int freqBins = padded.length / 2;
        double[] magnitudeDb = new double[freqBins];
        double maxDb = -Double.MAX_VALUE;
        double minDb = Double.MAX_VALUE;

        for (int k = 0; k < freqBins; k++) {
            double re = interleaved[2 * k];
            double im = interleaved[2 * k + 1];
            double mag = Math.sqrt(re * re + im * im);
            double db = 20.0 * Math.log10(mag + EPSILON);
            magnitudeDb[k] = db;

            if (db > maxDb) maxDb = db;
            if (db < minDb) minDb = db;
        }

        return AnalysisResult.ofSpectrum(magnitudeDb, sampleRate, maxDb, minDb);
    }

    @Override
    public String toString() {
        return getName();
    }
}
