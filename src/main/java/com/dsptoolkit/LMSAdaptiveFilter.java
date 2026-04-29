package com.dsptoolkit;

import java.util.Arrays;

/**
 * Normalized Least Mean Square (NLMS) adaptive filter for dynamic noise mitigation.
 * <p>
 * An evolution of the standard LMS algorithm, NLMS normalizes the weight update
 * step by the instantaneous input signal power. This makes the convergence rate
 * independent of the input amplitude, solving the classic LMS instability problem
 * where a fixed step size either diverges for loud signals or converges too slowly
 * for quiet ones.
 * </p>
 *
 * <h3>Algorithm (per sample):</h3>
 * <ol>
 *   <li>Compute filter output: {@code y[n] = w^T · x[n]} (dot product of weights
 *       and input buffer).</li>
 *   <li>Compute error: {@code e[n] = d[n] - y[n]}, where {@code d[n]} is the
 *       desired (reference) signal.</li>
 *   <li>Update weights using the NLMS rule:
 *       <pre>w(n+1) = w(n) + (μ / (ε + ‖x(n)‖²)) · e(n) · x(n)</pre>
 *       where {@code μ} is the step size, {@code ε} is a small regularization
 *       constant to prevent division by zero, and {@code ‖x(n)‖²} is the
 *       squared Euclidean norm of the input vector (instantaneous power).</li>
 * </ol>
 *
 * <h3>Step size selection:</h3>
 * <p>
 * Because the update is normalized by input power, the step size {@code μ} has a
 * simpler stability bound compared to standard LMS:
 * </p>
 * <ul>
 *   <li><b>Stability bound</b>: {@code 0 < μ < 2}. Typical values: 0.1 – 1.0.</li>
 *   <li><b>ε (epsilon)</b>: A small positive constant (default 1e-8) that
 *       regularizes the denominator. It prevents numerical instability during
 *       silent or near-silent passages.</li>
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
    private final double epsilon;
    private int bufferIndex;
    private int sampleIndex;

    /** Default regularization constant for NLMS normalization. */
    private static final double DEFAULT_EPSILON = 1e-8;

    /**
     * Constructs an NLMS adaptive filter with a specified regularization constant.
     *
     * @param order          the filter order (number of taps / weight coefficients).
     *                       Higher order can model more complex noise but
     *                       increases computation and may slow convergence.
     * @param stepSize       the adaptation step size (μ). For NLMS, valid range
     *                       is {@code (0, 2)}. Typical values: 0.1 – 1.0.
     * @param desiredSignal  the reference (desired) signal array. When used for
     *                       noise cancellation, this is the primary signal
     *                       (containing signal + noise).
     * @param epsilon        regularization constant (ε) to prevent division by
     *                       zero. Must be positive. Typical value: 1e-8.
     * @throws IllegalArgumentException if order &lt; 1, stepSize ≤ 0, epsilon ≤ 0,
     *                                  or desiredSignal is null/empty
     */
    public LMSAdaptiveFilter(int order, double stepSize, double[] desiredSignal, double epsilon) {
        if (order < 1) {
            throw new IllegalArgumentException("Filter order must be at least 1. Got: " + order);
        }
        if (stepSize <= 0) {
            throw new IllegalArgumentException("Step size must be positive. Got: " + stepSize);
        }
        if (desiredSignal == null || desiredSignal.length == 0) {
            throw new IllegalArgumentException("Desired signal must not be null or empty.");
        }
        if (epsilon <= 0) {
            throw new IllegalArgumentException("Epsilon must be positive. Got: " + epsilon);
        }

        this.weights = new double[order];
        this.inputBuffer = new double[order];
        this.desiredSignal = Arrays.copyOf(desiredSignal, desiredSignal.length);
        this.stepSize = stepSize;
        this.epsilon = epsilon;
        this.bufferIndex = 0;
        this.sampleIndex = 0;
    }

    /**
     * Constructs an NLMS adaptive filter with the default regularization
     * constant ({@value #DEFAULT_EPSILON}).
     *
     * @param order          the filter order (number of taps)
     * @param stepSize       the adaptation step size (μ)
     * @param desiredSignal  the reference (desired) signal array
     * @throws IllegalArgumentException if order &lt; 1, stepSize ≤ 0, or desiredSignal is null/empty
     */
    public LMSAdaptiveFilter(int order, double stepSize, double[] desiredSignal) {
        this(order, stepSize, desiredSignal, DEFAULT_EPSILON);
    }

    /**
     * Processes a single input sample through the NLMS adaptive filter.
     * <p>
     * The method computes the filter output, calculates the error against the
     * desired signal, updates the weight vector using the <b>normalized</b>
     * LMS rule, and returns the <strong>error signal</strong>, which in a
     * noise-cancellation context represents the cleaned output.
     * </p>
     *
     * <h4>NLMS weight update equation:</h4>
     * <pre>
     *   w(n+1) = w(n) + ────────μ──────── · e(n) · x(n)
     *                    ε + ‖x(n)‖²
     * </pre>
     * <p>
     * The denominator {@code ε + ‖x(n)‖²} normalizes the step by the
     * instantaneous input power, ensuring amplitude-invariant convergence.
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

        // ── NLMS: Compute squared norm of input vector ‖x(n)‖² ──
        double inputPower = 0.0;
        index = bufferIndex;
        for (int i = 0; i < weights.length; i++) {
            inputPower += inputBuffer[index] * inputBuffer[index];
            index--;
            if (index < 0) {
                index = inputBuffer.length - 1;
            }
        }

        // ── NLMS weight update: w(n+1) = w(n) + μ/(ε + ‖x(n)‖²) · e(n) · x(n) ──
        double normalizedStep = stepSize / (epsilon + inputPower);
        double updateFactor = normalizedStep * error;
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
     * <p>
     * The epsilon and step size parameters are retained; only mutable state
     * is cleared.
     * </p>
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

    /**
     * Returns the regularization constant (ε) used in the NLMS denominator.
     *
     * @return the epsilon value
     */
    public double getEpsilon() {
        return epsilon;
    }
}
