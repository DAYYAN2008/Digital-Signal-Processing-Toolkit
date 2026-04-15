package com.dsptoolkit;

import java.util.Arrays;

/**
 * Least Mean Square (LMS) adaptive filter for dynamic noise mitigation.
 * <p>
 * The LMS algorithm continuously adjusts its filter coefficients to minimise
 * the mean squared error between a desired signal and the filter output.
 * It is widely used in noise cancellation, echo cancellation, and system
 * identification.
 * </p>
 *
 * <h3>Algorithm (per sample):</h3>
 * <ol>
 *   <li>Compute filter output: {@code y[n] = w^T · x[n]} (dot product of weights
 *       and input buffer).</li>
 *   <li>Compute error: {@code e[n] = d[n] - y[n]}, where {@code d[n]} is the
 *       desired (reference) signal.</li>
 *   <li>Update weights: {@code w[n+1] = w[n] + 2·μ·e[n]·x[n]}, where {@code μ}
 *       (mu) is the step size controlling convergence speed vs. stability.</li>
 * </ol>
 *
 * <h3>Step size selection:</h3>
 * <p>
 * The step size {@code μ} must be chosen carefully:
 * </p>
 * <ul>
 *   <li><b>Too large</b>: The algorithm diverges (weights grow without bound).</li>
 *   <li><b>Too small</b>: Convergence is very slow.</li>
 *   <li><b>Stability bound</b>: {@code 0 < μ < 1 / (M · P_x)}, where {@code M}
 *       is the filter order and {@code P_x} is the input signal power.</li>
 * </ul>
 *
 * <h3>Noise cancellation usage:</h3>
 * <p>
 * In a typical noise-cancellation setup, the desired signal {@code d[n]} is the
 * primary input (signal + noise), and the filter input {@code x[n]} is a correlated
 * noise reference. The error signal {@code e[n]} is the cleaned output.
 * When used via {@link AudioSignal#applyFilter(Filter)}, provide the noisy signal
 * as the input and set the desired/reference signal in the constructor.
 * </p>
 *
 * @see Filter
 */
public class LMSAdaptiveFilter extends Filter {

    private final double[] weights;
    private final double[] inputBuffer;
    private final double[] desiredSignal;
    private final double stepSize;
    private int bufferIndex;
    private int sampleIndex;

    /**
     * Constructs an LMS adaptive filter.
     *
     * @param order          the filter order (number of taps / weight coefficients).
     *                       Higher order can model more complex noise but
     *                       increases computation and may slow convergence.
     * @param stepSize       the adaptation step size (μ). Controls the trade-off
     *                       between convergence speed and steady-state error.
     *                       Typical values range from 0.0001 to 0.1.
     * @param desiredSignal  the reference (desired) signal array. When used for
     *                       noise cancellation, this is the primary signal
     *                       (containing signal + noise).
     * @throws IllegalArgumentException if order &lt; 1, stepSize ≤ 0, or desiredSignal is null/empty
     */
    public LMSAdaptiveFilter(int order, double stepSize, double[] desiredSignal) {
        if (order < 1) {
            throw new IllegalArgumentException("Filter order must be at least 1. Got: " + order);
        }
        if (stepSize <= 0) {
            throw new IllegalArgumentException("Step size must be positive. Got: " + stepSize);
        }
        if (desiredSignal == null || desiredSignal.length == 0) {
            throw new IllegalArgumentException("Desired signal must not be null or empty.");
        }

        this.weights = new double[order];
        this.inputBuffer = new double[order];
        this.desiredSignal = Arrays.copyOf(desiredSignal, desiredSignal.length);
        this.stepSize = stepSize;
        this.bufferIndex = 0;
        this.sampleIndex = 0;
    }

    /**
     * Processes a single input sample through the LMS adaptive filter.
     * <p>
     * The method computes the filter output, calculates the error against the
     * desired signal, updates the weight vector, and returns the <strong>error
     * signal</strong>, which in a noise-cancellation context represents the
     * cleaned output.
     * </p>
     * <p>
     * If the desired signal has been exhausted (i.e., more samples are processed
     * than the desired signal length), the last desired sample value is held constant.
     * </p>
     *
     * @param sample the input sample (e.g., noise reference)
     * @return the error signal {@code e[n] = d[n] - y[n]}, representing the
     *         filtered/cleaned output
     */
    @Override
    public double processSample(double sample) {
        // Insert new sample into circular input buffer
        inputBuffer[bufferIndex] = sample;

        // Compute filter output: y[n] = w^T · x[n]
        double output = 0.0;
        int index = bufferIndex;
        for (int i = 0; i < weights.length; i++) {
            output += weights[i] * inputBuffer[index];
            index--;
            if (index < 0) {
                index = inputBuffer.length - 1;
            }
        }

        // Get the desired signal value (hold last value if exhausted)
        double desired;
        if (sampleIndex < desiredSignal.length) {
            desired = desiredSignal[sampleIndex];
        } else {
            desired = desiredSignal[desiredSignal.length - 1];
        }

        // Compute error: e[n] = d[n] - y[n]
        double error = desired - output;

        // Update weights: w[n+1] = w[n] + 2·μ·e[n]·x[n]
        double updateFactor = 2.0 * stepSize * error;
        index = bufferIndex;
        for (int i = 0; i < weights.length; i++) {
            weights[i] += updateFactor * inputBuffer[index];
            index--;
            if (index < 0) {
                index = inputBuffer.length - 1;
            }
        }

        // Advance indices
        bufferIndex = (bufferIndex + 1) % inputBuffer.length;
        sampleIndex++;

        return error;
    }

    /**
     * Resets all internal state: zeros the weights, clears the input buffer,
     * and rewinds the sample index to the beginning of the desired signal.
     */
    @Override
    public void reset() {
        Arrays.fill(weights, 0.0);
        Arrays.fill(inputBuffer, 0.0);
        bufferIndex = 0;
        sampleIndex = 0;
    }

    /**
     * Returns a defensive copy of the current weight vector.
     * <p>
     * Useful for inspecting how the filter has adapted after processing.
     * </p>
     *
     * @return the current weight coefficients
     */
    public double[] getWeights() {
        return Arrays.copyOf(weights, weights.length);
    }

    /**
     * Returns the filter order (number of taps).
     *
     * @return the number of weight coefficients
     */
    public int getOrder() {
        return weights.length;
    }

    /**
     * Returns the step size (μ) used for weight adaptation.
     *
     * @return the step size
     */
    public double getStepSize() {
        return stepSize;
    }
}
