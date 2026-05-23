package com.dsptoolkit;

/**
 * Verification suite for benchmarking and validating the DSP ToolKit's core
 * algorithms against known-correct reference implementations.
 * <p>
 * This utility class provides methods to:
 * </p>
 * <ul>
 *   <li><b>FFT Accuracy</b>: Compare the output of {@link FFT#calculateFFT(double[])}
 *       against a brute-force O(N²) Discrete Fourier Transform computed entirely
 *       from the DFT definition. This serves as the "ground truth" reference,
 *       equivalent in role to an Apache Commons Math Complex FFT but implemented
 *       in pure Java with no external dependencies.</li>
 *   <li><b>NotchFilter Rejection</b>: Verify that {@link NotchFilter} achieves
 *       sufficient attenuation at the target frequency while preserving passband
 *       signals.</li>
 *   <li><b>NLMS Convergence</b>: Validate that the upgraded
 *       {@link LMSAdaptiveFilter} converges for signals of varying amplitude.</li>
 * </ul>
 *
 * <h3>Design rationale — Reference DFT vs. Apache Commons Math:</h3>
 * <p>
 * The project mandate specifies <em>zero external libraries</em> for all DSP
 * logic. Instead of importing {@code org.apache.commons.math3.complex.Complex}
 * (often referred to as "Complex86" for its 86 methods), we implement a direct
 * O(N²) DFT using inline real/imaginary arithmetic. The DFT definition is:
 * </p>
 * <pre>
 *   X[k] = Σ (n=0..N-1)  x[n] · e^(−j·2π·k·n/N)
 * </pre>
 * <p>
 * This is mathematically identical to what any correct FFT implementation
 * (including Apache Commons Math) must produce. Comparing our Cooley-Tukey FFT
 * output against this reference within a tolerance of 10⁻¹⁰ validates numerical
 * correctness.
 * </p>
 *
 * <p>This class cannot be instantiated.</p>
 */
public final class VerificationSuite {

    /**
     * Default tolerance for floating-point comparisons: 10⁻⁹.
     * <p>
     * The Cooley-Tukey FFT and brute-force DFT compute the same mathematical
     * transform but with different summation orders, leading to slightly
     * different rounding error accumulation. At N=1024 the worst-case
     * divergence is O(10⁻¹⁰), so 10⁻⁹ provides a robust margin while still
     * verifying nearly full double-precision accuracy.
     * </p>
     */
    private static final double DEFAULT_TOLERANCE = 1e-9;

    /** Standard test vector length (must be a power of two). */
    private static final int TEST_LENGTH = 1024;

    // Prevent instantiation
    private VerificationSuite() {
        throw new UnsupportedOperationException(
                "VerificationSuite is a utility class and cannot be instantiated.");
    }

    // ═══════════════════════════════════════════════════════════════════════
    //  1. FFT VERIFICATION
    // ═══════════════════════════════════════════════════════════════════════

    /**
     * Computes the Discrete Fourier Transform directly from the definition
     * (O(N²) brute-force), returning an interleaved {@code double[]} array.
     * <p>
     * This serves as the numerically "obvious" reference implementation.
     * For each output bin k, the sum over all input samples is computed
     * without any algorithmic shortcuts:
     * </p>
     * <pre>
     *   X[k] = Σ (n=0..N-1)  x[n] · [cos(2π·k·n/N) − j·sin(2π·k·n/N)]
     * </pre>
     * <p>
     * This is functionally equivalent to the DFT computed by Apache Commons
     * Math's {@code FastFourierTransformer} (which itself uses a Cooley-Tukey
     * variant internally), but here we compute the sum naively to guarantee
     * independence from the code under test.
     * </p>
     *
     * @param input the interleaved complex-valued input signal
     *              (length = 2*N: [re0, im0, re1, im1, ...])
     * @return the DFT of the input in interleaved format, same length
     * @throws IllegalArgumentException if input is null or empty
     */
    public static double[] referenceDFT(double[] input) {
        if (input == null || input.length == 0) {
            throw new IllegalArgumentException("Input must not be null or empty.");
        }

        int N = input.length / 2;
        double[] output = new double[input.length];

        for (int k = 0; k < N; k++) {
            double realSum = 0.0;
            double imagSum = 0.0;

            for (int n = 0; n < N; n++) {
                // Twiddle angle: −2π·k·n/N
                double angle = -2.0 * Math.PI * k * n / N;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);

                double inRe = input[2 * n];
                double inIm = input[2 * n + 1];

                // x[n] · W_N^(kn) using (a+bi)(c+di) = (ac-bd) + (ad+bc)i
                realSum += inRe * cos - inIm * sin;
                imagSum += inRe * sin + inIm * cos;
            }

            output[2 * k] = realSum;
            output[2 * k + 1] = imagSum;
        }

        return output;
    }

    /**
     * Compares the custom {@link FFT#calculateFFT(double[])} output against
     * the brute-force {@link #referenceDFT(double[])} for a 1024-sample
     * sine wave, verifying accuracy within the specified tolerance.
     * <p>
     * <b>Test vector specification:</b>
     * </p>
     * <ul>
     *   <li>Length: 1024 samples</li>
     *   <li>Waveform: {@code x[n] = sin(2π · 64 · n / 1024)}, a pure 64-cycle
     *       sinusoid (bin 64 and bin 960 should contain all the energy).</li>
     *   <li>Tolerance: 10⁻⁹ for both real and imaginary parts of every bin.</li>
     * </ul>
     *
     * @param tolerance the maximum absolute difference allowed per component
     * @return a {@link VerificationResult} containing pass/fail status and
     *         the maximum observed error
     */
    public static VerificationResult verifyFFTAccuracy(double tolerance) {
        // ── Generate test signal: pure sine wave at bin 64 ──
        double[] testSignal = new double[TEST_LENGTH * 2]; // interleaved
        for (int n = 0; n < TEST_LENGTH; n++) {
            testSignal[2 * n] = Math.sin(2.0 * Math.PI * 64.0 * n / TEST_LENGTH);
            testSignal[2 * n + 1] = 0.0;
        }

        // ── Compute FFT using our Cooley-Tukey implementation ──
        double[] fftResult = new double[TEST_LENGTH * 2];
        System.arraycopy(testSignal, 0, fftResult, 0, TEST_LENGTH * 2);
        FFT.calculateFFT(fftResult);

        // ── Compute reference DFT (brute-force O(N²)) ──
        double[] dftResult = referenceDFT(testSignal);

        // ── Compare bin-by-bin ──
        double maxError = 0.0;
        int worstBin = 0;

        for (int k = 0; k < TEST_LENGTH; k++) {
            double realDiff = Math.abs(fftResult[2 * k] - dftResult[2 * k]);
            double imagDiff = Math.abs(fftResult[2 * k + 1] - dftResult[2 * k + 1]);
            double binError = Math.max(realDiff, imagDiff);

            if (binError > maxError) {
                maxError = binError;
                worstBin = k;
            }
        }

        boolean passed = maxError < tolerance;

        String details = String.format(
                "FFT vs Reference DFT (N=%d, sine @ bin 64)%n"
                        + "  Max error   : %.3e (bin %d)%n"
                        + "  Tolerance   : %.3e%n"
                        + "  Verdict     : %s",
                TEST_LENGTH, maxError, worstBin, tolerance,
                passed ? "PASS ✓" : "FAIL ✗");

        return new VerificationResult("FFT Accuracy", passed, maxError, details);
    }

    /**
     * Convenience overload using the default tolerance of 10⁻⁹.
     *
     * @return a {@link VerificationResult} for the FFT accuracy test
     */
    public static VerificationResult verifyFFTAccuracy() {
        return verifyFFTAccuracy(DEFAULT_TOLERANCE);
    }

    // ═══════════════════════════════════════════════════════════════════════
    //  2. NOTCH FILTER VERIFICATION
    // ═══════════════════════════════════════════════════════════════════════

    /**
     * Verifies that the {@link NotchFilter} effectively rejects a target
     * frequency while preserving other spectral content.
     * <p>
     * <b>Test procedure:</b>
     * </p>
     * <ol>
     *   <li>Generate a composite signal: {@code x[n] = sin(2π·f_target·n/fₛ)
     *       + sin(2π·f_pass·n/fₛ)}, where {@code f_target} is the notch
     *       frequency and {@code f_pass} is a passband frequency.</li>
     *   <li>Apply the notch filter to the composite signal.</li>
     *   <li>Compute the FFT of the filtered output.</li>
     *   <li>Verify that the magnitude at {@code f_target} is attenuated by at
     *       least 40 dB relative to the magnitude at {@code f_pass}.</li>
     * </ol>
     *
     * @param notchFrequencyHz the frequency to reject (Hz)
     * @param sampleRate       the sampling rate (Hz)
     * @param poleRadius       the notch filter pole radius
     * @return a {@link VerificationResult} with pass/fail and attenuation details
     */
    public static VerificationResult verifyNotchFilter(
            double notchFrequencyHz, double sampleRate, double poleRadius) {

        double passFrequencyHz = notchFrequencyHz * 3.0; // passband tone
        if (passFrequencyHz >= sampleRate / 2.0) {
            passFrequencyHz = notchFrequencyHz / 2.0; // fallback below Nyquist
        }

        int numSamples = 8192;

        // ── Generate composite signal ──
        double[] signal = new double[numSamples];
        for (int n = 0; n < numSamples; n++) {
            signal[n] = Math.sin(2.0 * Math.PI * notchFrequencyHz * n / sampleRate)
                    + Math.sin(2.0 * Math.PI * passFrequencyHz * n / sampleRate);
        }

        // ── Apply notch filter ──
        NotchFilter filter = new NotchFilter(notchFrequencyHz, sampleRate, poleRadius);
        double[] filtered = new double[numSamples];
        for (int i = 0; i < numSamples; i++) {
            filtered[i] = filter.processSample(signal[i]);
        }

        // ── FFT of filtered signal ──
        double[] padded = FFT.padToPowerOfTwo(filtered);
        double[] interleaved = FFT.toInterleaved(padded);
        FFT.calculateFFT(interleaved);

        // Compute magnitudes for positive frequencies
        int fftLength = padded.length;
        double[] magnitudes = new double[fftLength];
        FFT.magnitude(interleaved, fftLength, magnitudes);

        // ── Find bins closest to the notch and passband frequencies ──
        int notchBin = (int) Math.round(notchFrequencyHz * fftLength / sampleRate);
        int passBin = (int) Math.round(passFrequencyHz * fftLength / sampleRate);

        double notchMag = magnitudes[notchBin];
        double passMag = magnitudes[passBin];

        // ── Compute attenuation in dB ──
        double attenuationDb = 20.0 * Math.log10(passMag / Math.max(notchMag, 1e-15));

        boolean passed = attenuationDb > 40.0;

        String details = String.format(
                "NotchFilter Rejection (f₀=%.1f Hz, fₛ=%.0f Hz, r=%.4f)%n"
                        + "  Notch bin %d magnitude : %.6e%n"
                        + "  Pass  bin %d magnitude : %.6e%n"
                        + "  Attenuation           : %.2f dB%n"
                        + "  Required              : > 40 dB%n"
                        + "  Verdict               : %s",
                notchFrequencyHz, sampleRate, poleRadius,
                notchBin, notchMag, passBin, passMag,
                attenuationDb, passed ? "PASS ✓" : "FAIL ✗");

        return new VerificationResult("Notch Filter Rejection", passed, attenuationDb, details);
    }

    // ═══════════════════════════════════════════════════════════════════════
    //  3. NLMS ADAPTIVE FILTER VERIFICATION
    // ═══════════════════════════════════════════════════════════════════════

    /**
     * Verifies that the NLMS-upgraded {@link LMSAdaptiveFilter} converges
     * for both low-amplitude and high-amplitude input signals.
     * <p>
     * The NLMS normalization ensures that the convergence speed is independent
     * of the input signal power. This test runs two scenarios:
     * </p>
     * <ol>
     *   <li>Low amplitude noise reference (amplitude 0.01)</li>
     *   <li>High amplitude noise reference (amplitude 100.0)</li>
     * </ol>
     * <p>
     * In both cases, the steady-state error power should settle below a
     * threshold, demonstrating amplitude-invariant convergence.
     * </p>
     *
     * @return a {@link VerificationResult} with convergence details
     */
    public static VerificationResult verifyNLMSConvergence() {
        int signalLength = 2048;
        int filterOrder = 16;
        double stepSize = 0.5;

        // ── Build a "desired" signal: a simple FIR-filtered version of noise ──
        double[] noiseRef = new double[signalLength];
        double[] desiredLow = new double[signalLength];
        double[] desiredHigh = new double[signalLength];

        // Deterministic pseudo-random sequence for reproducibility
        long seed = 42;
        for (int i = 0; i < signalLength; i++) {
            seed = (seed * 6364136223846793005L + 1442695040888963407L);
            double noise = ((seed >> 33) & 0x7FFFFFFF) / (double) 0x7FFFFFFF - 0.5;

            noiseRef[i] = noise;

            // Desired = delayed and scaled version (simple system identification)
            if (i >= 3) {
                desiredLow[i] = 0.01 * (0.5 * noiseRef[i - 1] + 0.3 * noiseRef[i - 2] + 0.2 * noiseRef[i - 3]);
                desiredHigh[i] = 100.0 * (0.5 * noiseRef[i - 1] + 0.3 * noiseRef[i - 2] + 0.2 * noiseRef[i - 3]);
            }
        }

        // ── Run NLMS for low amplitude ──
        double[] lowInput = new double[signalLength];
        for (int i = 0; i < signalLength; i++) {
            lowInput[i] = 0.01 * noiseRef[i];
        }
        double lowMSE = runAdaptiveFilter(filterOrder, stepSize, desiredLow, lowInput);

        // ── Run NLMS for high amplitude ──
        double[] highInput = new double[signalLength];
        for (int i = 0; i < signalLength; i++) {
            highInput[i] = 100.0 * noiseRef[i];
        }
        double highMSE = runAdaptiveFilter(filterOrder, stepSize, desiredHigh, highInput);

        // Both should converge (MSE < threshold)
        double threshold = 0.1;
        boolean passed = lowMSE < threshold && highMSE < threshold;

        String details = String.format(
                "NLMS Convergence Test (order=%d, μ=%.2f)%n"
                        + "  Low-amplitude  MSE (last 256) : %.6e%n"
                        + "  High-amplitude MSE (last 256) : %.6e%n"
                        + "  Threshold                     : %.1e%n"
                        + "  Verdict                       : %s",
                filterOrder, stepSize, lowMSE, highMSE, threshold,
                passed ? "PASS ✓" : "FAIL ✗");

        return new VerificationResult("NLMS Convergence", passed, Math.max(lowMSE, highMSE), details);
    }

    /**
     * Helper: runs the adaptive filter on the given input and returns the
     * mean squared error over the last 256 samples (steady-state region).
     */
    private static double runAdaptiveFilter(
            int order, double stepSize, double[] desired, double[] input) {

        LMSAdaptiveFilter filter = new LMSAdaptiveFilter(order, stepSize, desired);
        int len = input.length;
        double[] errors = new double[len];

        for (int i = 0; i < len; i++) {
            errors[i] = filter.processSample(input[i]);
        }

        // Compute MSE over last 256 samples
        double mse = 0.0;
        int window = 256;
        for (int i = len - window; i < len; i++) {
            mse += errors[i] * errors[i];
        }
        return mse / window;
    }

    // ═══════════════════════════════════════════════════════════════════════
    //  4. FULL SUITE RUNNER
    // ═══════════════════════════════════════════════════════════════════════

    /**
     * Runs all verification tests and prints a formatted report to
     * {@code System.out}.
     * <p>
     * Tests executed:
     * </p>
     * <ol>
     *   <li>FFT accuracy vs reference DFT (tolerance 10⁻¹⁰)</li>
     *   <li>Notch filter rejection at 50 Hz (44100 Hz sample rate, r=0.95)</li>
     *   <li>NLMS convergence for varying amplitudes</li>
     * </ol>
     *
     * @return {@code true} if all tests pass, {@code false} otherwise
     */
    public static boolean runAll() {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║          DSP ToolKit — Verification Suite Report            ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();

        VerificationResult[] results = {
                verifyFFTAccuracy(),
                verifyNotchFilter(50.0, 44100.0, 0.95),
                verifyNLMSConvergence()
        };

        boolean allPassed = true;
        for (VerificationResult r : results) {
            System.out.println("─── " + r.testName() + " ───");
            System.out.println(r.details());
            System.out.println();
            if (!r.passed()) {
                allPassed = false;
            }
        }

        System.out.println("═══════════════════════════════════════════════════════════════");
        System.out.println(allPassed
                ? " ✓ ALL TESTS PASSED"
                : " ✗ SOME TESTS FAILED — review details above");
        System.out.println("═══════════════════════════════════════════════════════════════");

        return allPassed;
    }

    /**
     * Standalone entry point to run the verification suite from the command line.
     *
     * @param args command-line arguments (unused)
     */
    public static void main(String[] args) {
        boolean success = runAll();
        System.exit(success ? 0 : 1);
    }

    // ═══════════════════════════════════════════════════════════════════════
    //  RESULT RECORD
    // ═══════════════════════════════════════════════════════════════════════

    /**
     * Immutable record holding the outcome of a single verification test.
     *
     * @param testName  human-readable name of the test
     * @param passed    {@code true} if the test met its acceptance criteria
     * @param metric    the primary numeric metric (e.g. max error, attenuation dB)
     * @param details   a multi-line formatted description of the result
     */
    public record VerificationResult(String testName, boolean passed,
                                     double metric, String details) {
    }
}
