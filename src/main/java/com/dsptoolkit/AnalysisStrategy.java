package com.dsptoolkit;

/**
 * Strategy interface for interchangeable spectral analysis algorithms.
 * <p>
 * Implements the <strong>Strategy Pattern</strong>: the analysis algorithm
 * can be swapped at runtime without modifying the calling code. Each
 * concrete strategy encapsulates a complete analysis pipeline — from raw
 * time-domain samples to a frequency-domain result ready for visualization.
 * </p>
 *
 * <h3>Usage with the MVC architecture:</h3>
 * <p>
 * The {@code MainController} holds a reference to the current strategy
 * (the <em>context</em>) and passes it to the spectrogram view. When the
 * user selects a different mode from the UI, the controller swaps the
 * strategy object, triggering a re-analysis and re-render.
 * </p>
 *
 * <pre>{@code
 *   AnalysisStrategy strategy = new STFTStrategy(1024, 512);
 *   AnalysisResult result = strategy.analyze(monoSamples, 44100.0);
 * }</pre>
 *
 * @see StandardFFTStrategy
 * @see STFTStrategy
 * @see AnalysisResult
 */
public interface AnalysisStrategy {

    /**
     * Returns a human-readable name for this analysis mode.
     * <p>
     * Used for display in UI elements such as combo boxes and labels.
     * </p>
     *
     * @return the strategy name (e.g. "Standard FFT", "STFT Spectrogram")
     */
    String getName();

    /**
     * Performs spectral analysis on a single channel of audio data.
     * <p>
     * Implementations must compute all frequency-domain data and package
     * the results (including dB magnitudes and normalization bounds) into
     * an {@link AnalysisResult}. The caller is responsible for extracting
     * individual channels from multi-channel signals before invoking this
     * method.
     * </p>
     *
     * @param samples    mono (single-channel) time-domain samples
     * @param sampleRate the sampling rate in Hz
     * @return an {@link AnalysisResult} containing the analysis output
     * @throws IllegalArgumentException if samples is null/empty or sampleRate ≤ 0
     */
    AnalysisResult analyze(double[] samples, double sampleRate);
}
