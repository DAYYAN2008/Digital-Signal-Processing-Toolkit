package com.dsptoolkit;

/**
 * Immutable container for spectral analysis output produced by an
 * {@link AnalysisStrategy}.
 * <p>
 * An {@code AnalysisResult} can represent one of two result types:
 * </p>
 * <ul>
 *   <li><b>{@link Type#SPECTRUM}</b> — A 1-D magnitude spectrum from a
 *       single FFT pass. Stored in {@link #getSpectrum()}.</li>
 *   <li><b>{@link Type#SPECTROGRAM}</b> — A 2-D time–frequency magnitude
 *       matrix from an STFT. Stored in {@link #getSpectrogram()}.</li>
 * </ul>
 * <p>
 * All magnitude data is pre-converted to <b>decibels (dB)</b>. The global
 * min/max dB values are included for normalization during rendering.
 * </p>
 *
 * <p>Instances are created via the factory methods {@link #ofSpectrum} and
 * {@link #ofSpectrogram} to enforce type safety.</p>
 *
 * @see AnalysisStrategy
 */
public final class AnalysisResult {

    /**
     * Discriminator for the type of analysis result.
     */
    public enum Type {
        /** Single-frame frequency spectrum (1-D). */
        SPECTRUM,
        /** Multi-frame time–frequency spectrogram (2-D). */
        SPECTROGRAM
    }

    private final Type type;
    private final double[] spectrum;
    private final double[][] spectrogram;
    private final double sampleRate;
    private final double maxDb;
    private final double minDb;
    private final int freqBins;

    private AnalysisResult(Type type, double[] spectrum, double[][] spectrogram,
                           double sampleRate, double maxDb, double minDb, int freqBins) {
        this.type = type;
        this.spectrum = spectrum;
        this.spectrogram = spectrogram;
        this.sampleRate = sampleRate;
        this.maxDb = maxDb;
        this.minDb = minDb;
        this.freqBins = freqBins;
    }

    /**
     * Creates a SPECTRUM result from a single-frame FFT.
     *
     * @param spectrumDb magnitude values in dB, indexed by frequency bin
     * @param sampleRate the original signal's sample rate in Hz
     * @param maxDb      the maximum dB value across all bins
     * @param minDb      the minimum dB value across all bins
     * @return a new SPECTRUM-type result
     */
    public static AnalysisResult ofSpectrum(double[] spectrumDb, double sampleRate,
                                            double maxDb, double minDb) {
        return new AnalysisResult(Type.SPECTRUM, spectrumDb, null,
                sampleRate, maxDb, minDb, spectrumDb.length);
    }

    /**
     * Creates a SPECTROGRAM result from an STFT.
     *
     * @param spectrogramDb 2-D array {@code [timeFrame][freqBin]} of dB magnitudes
     * @param sampleRate    the original signal's sample rate in Hz
     * @param maxDb         the global maximum dB value
     * @param minDb         the global minimum dB value
     * @param freqBins      the number of frequency bins per frame
     * @return a new SPECTROGRAM-type result
     */
    public static AnalysisResult ofSpectrogram(double[][] spectrogramDb, double sampleRate,
                                               double maxDb, double minDb, int freqBins) {
        return new AnalysisResult(Type.SPECTROGRAM, null, spectrogramDb,
                sampleRate, maxDb, minDb, freqBins);
    }

    /** Returns the result type discriminator. */
    public Type getType() { return type; }

    /**
     * Returns the 1-D magnitude spectrum (only valid for {@link Type#SPECTRUM}).
     *
     * @return dB magnitudes indexed by frequency bin, or {@code null} for SPECTROGRAM type
     */
    public double[] getSpectrum() { return spectrum; }

    /**
     * Returns the 2-D spectrogram matrix (only valid for {@link Type#SPECTROGRAM}).
     *
     * @return {@code [timeFrame][freqBin]} dB magnitudes, or {@code null} for SPECTRUM type
     */
    public double[][] getSpectrogram() { return spectrogram; }

    /** Returns the sample rate of the source signal. */
    public double getSampleRate() { return sampleRate; }

    /** Returns the global maximum dB value in the result. */
    public double getMaxDb() { return maxDb; }

    /** Returns the global minimum dB value in the result. */
    public double getMinDb() { return minDb; }

    /** Returns the number of frequency bins. */
    public int getFreqBins() { return freqBins; }
}
