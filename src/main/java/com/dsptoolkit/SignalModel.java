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
}
