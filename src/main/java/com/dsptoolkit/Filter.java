package com.dsptoolkit;

/**
 * Abstract base class for all digital signal processing filters.
 * <p>
 * Defines the polymorphic contract for sample-by-sample filtering. Subclasses
 * implement the specific filter topology (FIR, IIR, adaptive, etc.) by
 * overriding {@link #processSample(double)}. Stateful filters maintain their
 * internal buffers between calls, enabling real-time streaming operation.
 * </p>
 *
 * <p>Usage with {@link AudioSignal}:</p>
 * <pre>{@code
 *   Filter lowPass = new FIRLowPassFilter(21, 0.1);
 *   AudioSignal filtered = signal.applyFilter(lowPass);
 * }</pre>
 *
 * @see FIRLowPassFilter
 * @see LMSAdaptiveFilter
 * @see NotchFilter
 */
public abstract class Filter {

    /**
     * Processes a single input sample and returns the filtered output.
     * <p>
     * This method is called sequentially for each sample in the signal.
     * Implementations may maintain internal state (e.g., delay lines,
     * coefficient buffers) that evolves with each call.
     * </p>
     *
     * @param sample the input sample value
     * @return the filtered output sample
     */
    public abstract double processSample(double sample);

    /**
     * Resets the filter's internal state to its initial conditions.
     * <p>
     * Call this before processing a new signal to clear any residual
     * state (delay buffers, accumulators, etc.) from a previous run.
     * Subclasses must override this to zero out their specific state.
     * </p>
     */
    public abstract void reset();
}
