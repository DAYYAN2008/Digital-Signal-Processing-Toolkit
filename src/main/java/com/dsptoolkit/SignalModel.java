package com.dsptoolkit;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;

/**
 * Observable model holding the current audio signals for the UI layer.
 * <p>
 * Implements the <strong>Observer pattern</strong> using JavaFX
 * {@link ObjectProperty} bindings. Any UI component that binds to or
 * adds a listener on {@link #filteredSignalProperty()} will be
 * automatically notified when the signal changes — no manual
 * subscription management required.
 * </p>
 *
 * <p>The model maintains two signal references:</p>
 * <ul>
 *   <li><b>Original signal</b> — the unmodified signal as loaded from disk
 *       or generated. Never altered by filter operations.</li>
 *   <li><b>Filtered signal</b> — the result of applying filters to the
 *       original. This is what the UI visualizes.</li>
 * </ul>
 */
public class SignalModel {

    private final ObjectProperty<AudioSignal> originalSignal = new SimpleObjectProperty<>(this, "originalSignal");
    private final ObjectProperty<AudioSignal> filteredSignal = new SimpleObjectProperty<>(this, "filteredSignal");
    private final ObjectProperty<double[]> noiseProfile = new SimpleObjectProperty<>(this, "noiseProfile");

    /**
     * Returns the original (unfiltered) signal property.
     *
     * @return the original signal property
     */
    public ObjectProperty<AudioSignal> originalSignalProperty() {
        return originalSignal;
    }

    public AudioSignal getOriginalSignal() {
        return originalSignal.get();
    }

    /**
     * Sets a new original signal and also resets the filtered signal
     * to match (i.e., no filter applied yet).
     *
     * @param signal the new original signal
     */
    public void setOriginalSignal(AudioSignal signal) {
        originalSignal.set(signal);
        filteredSignal.set(signal);
    }

    /**
     * Returns the filtered signal property. UI components should
     * listen on this property to refresh their displays.
     *
     * @return the filtered signal property
     */
    public ObjectProperty<AudioSignal> filteredSignalProperty() {
        return filteredSignal;
    }

    public AudioSignal getFilteredSignal() {
        return filteredSignal.get();
    }

    public void setFilteredSignal(AudioSignal signal) {
        filteredSignal.set(signal);
    }

    /**
     * Returns the noise profile property. This stores the average
     * linear magnitude per frequency bin computed from a user-selected
     * noise-only region of the signal.
     *
     * @return the noise profile property
     */
    public ObjectProperty<double[]> noiseProfileProperty() {
        return noiseProfile;
    }

    public double[] getNoiseProfile() {
        return noiseProfile.get();
    }

    /**
     * Sets the noise profile (average linear magnitude per frequency bin).
     *
     * @param profile the noise magnitude profile, or {@code null} to clear
     */
    public void setNoiseProfile(double[] profile) {
        noiseProfile.set(profile);
    }

    // ── Spectral Subtraction Result ──

    private final ObjectProperty<SpectralSubtractionResult> spectralSubtractionResult =
            new SimpleObjectProperty<>(this, "spectralSubtractionResult");

    /**
     * Returns the spectral subtraction result property.
     * <p>
     * Holds the buffer of cleaned frequency-domain frames produced by
     * {@link SpectralSubtractor#process}. Downstream code (e.g. overlap-add
     * reconstruction) should listen on this property.
     * </p>
     *
     * @return the spectral subtraction result property
     */
    public ObjectProperty<SpectralSubtractionResult> spectralSubtractionResultProperty() {
        return spectralSubtractionResult;
    }

    public SpectralSubtractionResult getSpectralSubtractionResult() {
        return spectralSubtractionResult.get();
    }

    public void setSpectralSubtractionResult(SpectralSubtractionResult result) {
        spectralSubtractionResult.set(result);
    }

    // ── Reconstructed Signal ──

    private final ObjectProperty<double[]> reconstructedSignal =
            new SimpleObjectProperty<>(this, "reconstructedSignal");

    /**
     * Returns the reconstructed signal property.
     * <p>
     * Holds the final time-domain audio signal produced by IFFT +
     * overlap-add reconstruction after spectral subtraction. The signal
     * is normalized to [-1.0, 1.0] PCM bounds.
     * </p>
     *
     * @return the reconstructed signal property
     */
    public ObjectProperty<double[]> reconstructedSignalProperty() {
        return reconstructedSignal;
    }

    public double[] getReconstructedSignal() {
        return reconstructedSignal.get();
    }

    /**
     * Sets the reconstructed signal (normalized time-domain output).
     *
     * @param signal the reconstructed signal, or {@code null} to clear
     */
    public void setReconstructedSignal(double[] signal) {
        reconstructedSignal.set(signal);
    }
}
