package com.dsptoolkit;

/**
 * Second-order IIR notch (band-reject) filter for removing a single frequency
 * component from a signal.
 * <p>
 * This filter is commonly used to eliminate powerline hum (50 Hz / 60 Hz) or
 * other narrowband interference. It places a pair of conjugate zeros on the
 * unit circle at the target frequency, creating a null in the magnitude
 * response, and a pair of conjugate poles just inside the unit circle to
 * control the notch bandwidth.
 * </p>
 *
 * <h3>Transfer function:</h3>
 * <pre>
 *         1 − 2·cos(ω₀)·z⁻¹ + z⁻²
 * H(z) = ─────────────────────────────
 *         1 − 2·r·cos(ω₀)·z⁻¹ + r²·z⁻²
 * </pre>
 * <p>
 * where:
 * </p>
 * <ul>
 *   <li><b>ω₀</b> = 2π·f₀ / fₛ  is the normalized angular frequency of the
 *       notch centre (radians/sample).</li>
 *   <li><b>r</b> (pole radius) controls the rejection bandwidth. Values close
 *       to 1.0 produce a very narrow notch (high Q); smaller values widen the
 *       rejected band. Typical range: 0.9 – 0.99.</li>
 * </ul>
 *
 * <h3>Coefficient mapping (Direct Form II Transposed):</h3>
 * <p>
 * The transfer function coefficients are mapped to the difference equation:
 * </p>
 * <pre>
 *   y[n] = b₀·x[n] + b₁·x[n−1] + b₂·x[n−2]
 *                    − a₁·y[n−1] − a₂·y[n−2]
 * </pre>
 * <p>
 * with:
 * </p>
 * <ul>
 *   <li>{@code b₀ = 1}</li>
 *   <li>{@code b₁ = −2·cos(ω₀)}</li>
 *   <li>{@code b₂ = 1}</li>
 *   <li>{@code a₁ = −2·r·cos(ω₀)}</li>
 *   <li>{@code a₂ = r²}</li>
 * </ul>
 *
 * <h3>Stability:</h3>
 * <p>
 * The filter is guaranteed stable when {@code 0 < r < 1}, since both poles
 * lie strictly inside the unit circle.
 * </p>
 *
 * <h3>Usage example — removing 50 Hz hum from a 44100 Hz signal:</h3>
 * <pre>{@code
 *   double sampleRate = 44100.0;
 *   Filter notch = new NotchFilter(50.0, sampleRate, 0.95);
 *   AudioSignal cleaned = noisySignal.applyFilter(notch);
 * }</pre>
 *
 * @see Filter
 * @see FIRLowPassFilter
 */
public class NotchFilter extends Filter {

    // ── Feedforward (numerator) coefficients ──
    private final double b0;
    private final double b1;
    private final double b2;

    // ── Feedback (denominator) coefficients ──
    private final double a1;
    private final double a2;

    // ── Filter state (Direct Form II Transposed) ──
    // Using two state variables for the transposed structure, which offers
    // better numerical behaviour than Direct Form I for narrow-band IIR filters.
    private double s1; // first delay element
    private double s2; // second delay element

    // ── Design parameters (stored for introspection) ──
    private final double centreFrequencyHz;
    private final double sampleRate;
    private final double poleRadius;
    private final double omega0;

    /**
     * Constructs a second-order IIR notch filter.
     *
     * @param centreFrequencyHz the frequency to reject, in Hz (e.g. 50.0 or 60.0)
     * @param sampleRate        the sampling rate of the input signal, in Hz
     *                          (e.g. 44100.0)
     * @param poleRadius        the pole radius <b>r</b>, controlling notch width.
     *                          Must be in the open interval (0, 1). Values close
     *                          to 1 give a narrower notch.
     * @throws IllegalArgumentException if any parameter is out of its valid range
     */
    public NotchFilter(double centreFrequencyHz, double sampleRate, double poleRadius) {
        // ── Parameter validation ──
        if (sampleRate <= 0) {
            throw new IllegalArgumentException(
                    "Sample rate must be positive. Got: " + sampleRate);
        }
        if (centreFrequencyHz <= 0 || centreFrequencyHz >= sampleRate / 2.0) {
            throw new IllegalArgumentException(
                    "Centre frequency must be in (0, sampleRate/2). Got: "
                            + centreFrequencyHz + " Hz with Nyquist = " + (sampleRate / 2.0) + " Hz.");
        }
        if (poleRadius <= 0.0 || poleRadius >= 1.0) {
            throw new IllegalArgumentException(
                    "Pole radius must be in (0, 1). Got: " + poleRadius);
        }

        this.centreFrequencyHz = centreFrequencyHz;
        this.sampleRate = sampleRate;
        this.poleRadius = poleRadius;

        // ── Compute normalized angular frequency ──
        // ω₀ = 2π · f₀ / fₛ
        this.omega0 = 2.0 * Math.PI * centreFrequencyHz / sampleRate;

        double cosOmega0 = Math.cos(omega0);

        // ── Numerator (zeros on the unit circle at ±ω₀) ──
        this.b0 = 1.0;
        this.b1 = -2.0 * cosOmega0;
        this.b2 = 1.0;

        // ── Denominator (poles at radius r, angles ±ω₀) ──
        this.a1 = -2.0 * poleRadius * cosOmega0;
        this.a2 = poleRadius * poleRadius;

        // ── Initialize state ──
        this.s1 = 0.0;
        this.s2 = 0.0;
    }

    /**
     * Convenience constructor with a default pole radius of 0.95.
     * <p>
     * This provides a good compromise between notch sharpness and transient
     * settling time for most audio applications.
     * </p>
     *
     * @param centreFrequencyHz the frequency to reject, in Hz
     * @param sampleRate        the sampling rate in Hz
     */
    public NotchFilter(double centreFrequencyHz, double sampleRate) {
        this(centreFrequencyHz, sampleRate, 0.95);
    }

    /**
     * Processes a single input sample through the second-order IIR notch filter.
     * <p>
     * Uses the <b>Direct Form II Transposed</b> structure, which computes
     * the output and updates the two state variables in a numerically stable
     * manner:
     * </p>
     * <pre>
     *   y[n]  = b₀·x[n]              + s₁[n−1]
     *   s₁[n] = b₁·x[n] − a₁·y[n]   + s₂[n−1]
     *   s₂[n] = b₂·x[n] − a₂·y[n]
     * </pre>
     * <p>
     * This avoids the subtraction of nearly-equal large numbers that can
     * plague Direct Form I implementations at high sample rates with narrow
     * notch widths.
     * </p>
     *
     * @param sample the input sample value
     * @return the filtered output sample
     */
    @Override
    public double processSample(double sample) {
        // Direct Form II Transposed
        double output = b0 * sample + s1;
        s1 = b1 * sample - a1 * output + s2;
        s2 = b2 * sample - a2 * output;
        return output;
    }

    /**
     * Resets the filter state variables to zero.
     * <p>
     * Call this before processing a new signal to ensure no residual energy
     * from a previous run leaks into the output.
     * </p>
     */
    @Override
    public void reset() {
        s1 = 0.0;
        s2 = 0.0;
    }

    // ── Accessors for introspection and testing ──

    /**
     * Returns the notch centre frequency in Hz.
     *
     * @return the target rejection frequency
     */
    public double getCentreFrequencyHz() {
        return centreFrequencyHz;
    }

    /**
     * Returns the sample rate for which this filter was designed.
     *
     * @return the sample rate in Hz
     */
    public double getSampleRate() {
        return sampleRate;
    }

    /**
     * Returns the pole radius <b>r</b> that controls the notch bandwidth.
     *
     * @return the pole radius (0 &lt; r &lt; 1)
     */
    public double getPoleRadius() {
        return poleRadius;
    }

    /**
     * Returns the normalized angular centre frequency ω₀ in radians/sample.
     *
     * @return ω₀ = 2π·f₀/fₛ
     */
    public double getOmega0() {
        return omega0;
    }

    /**
     * Returns the feedforward (numerator) coefficients [b₀, b₁, b₂].
     *
     * @return a new array containing the three numerator coefficients
     */
    public double[] getNumeratorCoefficients() {
        return new double[]{b0, b1, b2};
    }

    /**
     * Returns the feedback (denominator) coefficients [1, a₁, a₂].
     * <p>
     * Note: the leading 1 (a₀) is included for completeness, matching the
     * standard convention where the denominator polynomial is
     * {@code 1 + a₁·z⁻¹ + a₂·z⁻²}.
     * </p>
     *
     * @return a new array containing the three denominator coefficients
     */
    public double[] getDenominatorCoefficients() {
        return new double[]{1.0, a1, a2};
    }

    @Override
    public String toString() {
        return String.format(
                "NotchFilter[f₀=%.2f Hz, fₛ=%.0f Hz, r=%.4f, ω₀=%.6f rad/sample]",
                centreFrequencyHz, sampleRate, poleRadius, omega0);
    }
}
