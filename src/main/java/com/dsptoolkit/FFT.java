package com.dsptoolkit;

import java.util.Arrays;

/**
 * Fast Fourier Transform engine using the Cooley-Tukey radix-2 decimation-in-time algorithm.
 * <p>
 * This implementation operates in {@code O(N log N)} time by recursively splitting the
 * input into even- and odd-indexed subsequences, computing their DFTs independently,
 * and combining them with twiddle factors.
 * </p>
 *
 * <h3>Algorithm overview (Cooley-Tukey radix-2 DIT):</h3>
 * <ol>
 *   <li>If N = 1, the DFT is the input itself (base case).</li>
 *   <li>Split x[0..N-1] into even-indexed x[0,2,4,...] and odd-indexed x[1,3,5,...].</li>
 *   <li>Recursively compute DFT of each half.</li>
 *   <li>Combine: {@code X[k] = Even[k] + W_N^k · Odd[k]} and
 *       {@code X[k + N/2] = Even[k] - W_N^k · Odd[k]}, where
 *       {@code W_N^k = e^(-2πik/N)} is the twiddle factor.</li>
 * </ol>
 *
 * <p><strong>Input requirement:</strong> The input length must be a power of two.
 * Use {@link #padToPowerOfTwo(double[])} to zero-pad arbitrary-length signals.</p>
 *
 * <p>This is a stateless utility class and cannot be instantiated.</p>
 */
public final class FFT {

    // Prevent instantiation
    private FFT() {
        throw new UnsupportedOperationException("FFT is a utility class and cannot be instantiated.");
    }

    /**
     * Computes the forward Discrete Fourier Transform of the input using the
     * Cooley-Tukey radix-2 algorithm.
     * <p>
     * The output array has the same length as the input. Each element {@code X[k]}
     * represents the complex amplitude of the frequency bin at index {@code k}.
     * The frequency corresponding to bin {@code k} is {@code k * sampleRate / N} Hz.
     * </p>
     *
     * @param input the complex-valued input signal; length <strong>must</strong> be a power of two
     * @return a new {@code Complex[]} containing the DFT coefficients
     * @throws IllegalArgumentException if input is null, empty, or not a power-of-two length
     */
    public static Complex[] calculateFFT(Complex[] input) {
        if (input == null || input.length == 0) {
            throw new IllegalArgumentException("Input array must not be null or empty.");
        }
        Complex[] paddedInput = padToPowerOfTwo(input);
        return fftRecursive(paddedInput);
    }

    /**
     * Computes the inverse Discrete Fourier Transform, recovering the time-domain
     * signal from frequency-domain coefficients.
     * <p>
     * The IFFT is computed by conjugating the input, performing a forward FFT,
     * conjugating the result, and dividing by N. This avoids duplicating the
     * butterfly logic.
     * </p>
     * <p>
     * Mathematically: {@code x[n] = (1/N) · FFT(conj(X[k]))^*}
     * </p>
     *
     * @param input the frequency-domain coefficients; length must be a power of two
     * @return a new {@code Complex[]} containing the time-domain signal
     * @throws IllegalArgumentException if input is null, empty, or not a power-of-two length
     */
    public static Complex[] calculateIFFT(Complex[] input) {
        return calculateIFFT(input, input.length);
    }

    /**
     * Computes the inverse Discrete Fourier Transform, recovering the time-domain
     * signal from frequency-domain coefficients, and truncates it to original length.
     *
     * @param input the frequency-domain coefficients; length must be a power of two
     * @param originalLength the length to truncate the output to
     * @return a new {@code Complex[]} containing the time-domain signal
     * @throws IllegalArgumentException if input is null, empty, or not a power-of-two length
     */
    public static Complex[] calculateIFFT(Complex[] input, int originalLength) {
        validateInput(input);

        int n = input.length;

        // Conjugate the input
        Complex[] conjugated = new Complex[n];
        for (int i = 0; i < n; i++) {
            conjugated[i] = input[i].conjugate();
        }

        // Forward FFT on the conjugated input
        Complex[] transformed = fftRecursive(conjugated);

        // Conjugate again, scale by 1/N, and truncate
        int truncateLength = (originalLength > 0 && originalLength <= n) ? originalLength : n;
        Complex[] result = new Complex[truncateLength];
        for (int i = 0; i < truncateLength; i++) {
            result[i] = transformed[i].conjugate().scale(1.0 / n);
        }

        return result;
    }

    /**
     * Core recursive Cooley-Tukey radix-2 DIT implementation.
     * <p>
     * The twiddle factor for each butterfly is:
     * {@code W_N^k = cos(2πk/N) - i·sin(2πk/N)}
     * </p>
     *
     * @param x the complex input array (length must be a power of two)
     * @return the DFT of the input
     */
    private static Complex[] fftRecursive(Complex[] x) {
        int n = x.length;

        // Base case: DFT of a single element is itself
        if (n == 1) {
            return new Complex[]{x[0]};
        }

        int half = n / 2;

        // Split into even and odd indices
        Complex[] even = new Complex[half];
        Complex[] odd = new Complex[half];
        for (int i = 0; i < half; i++) {
            even[i] = x[2 * i];
            odd[i] = x[2 * i + 1];
        }

        // Recursive calls
        Complex[] evenFFT = fftRecursive(even);
        Complex[] oddFFT = fftRecursive(odd);

        // Combine with butterfly operations
        Complex[] result = new Complex[n];
        for (int k = 0; k < half; k++) {
            // Twiddle factor: W_N^k = e^(-2πik/N) = cos(2πk/N) - i·sin(2πk/N)
            double angle = -2.0 * Math.PI * k / n;
            Complex twiddle = new Complex(Math.cos(angle), Math.sin(angle));
            Complex oddTerm = twiddle.multiply(oddFFT[k]);

            result[k] = evenFFT[k].add(oddTerm);
            result[k + half] = evenFFT[k].subtract(oddTerm);
        }

        return result;
    }

    /**
     * Zero-pads a real-valued sample array to the next power of two.
     * <p>
     * Many FFT algorithms (including this one) require input lengths that are
     * powers of two. This method appends zeros to the end of the input array
     * until its length satisfies that constraint. If the input is already a
     * power-of-two length, a copy is returned without padding.
     * </p>
     * <p>
     * Zero-padding does <em>not</em> add new information; it interpolates the
     * frequency spectrum, effectively increasing the frequency resolution of
     * the DFT output.
     * </p>
     *
     * @param samples the real-valued input samples
     * @return a new array with length equal to the next power of two ≥ input length
     * @throws IllegalArgumentException if samples is null or empty
     */
    public static double[] padToPowerOfTwo(double[] samples) {
        if (samples == null || samples.length == 0) {
            throw new IllegalArgumentException("Samples array must not be null or empty.");
        }

        int originalLength = samples.length;
        if (isPowerOfTwo(originalLength)) {
            return Arrays.copyOf(samples, originalLength);
        }

        int paddedLength = nextPowerOfTwo(originalLength);
        // Arrays.copyOf fills new positions with 0.0 by default
        return Arrays.copyOf(samples, paddedLength);
    }

    /**
     * Zero-pads a complex-valued sample array to the next power of two.
     *
     * @param samples the complex-valued input samples
     * @return a new array with length equal to the next power of two ≥ input length
     * @throws IllegalArgumentException if samples is null or empty
     */
    public static Complex[] padToPowerOfTwo(Complex[] samples) {
        if (samples == null || samples.length == 0) {
            throw new IllegalArgumentException("Samples array must not be null or empty.");
        }

        int originalLength = samples.length;
        if (isPowerOfTwo(originalLength)) {
            return Arrays.copyOf(samples, originalLength);
        }

        int paddedLength = nextPowerOfTwo(originalLength);
        Complex[] padded = new Complex[paddedLength];
        for (int i = 0; i < originalLength; i++) {
            padded[i] = samples[i];
        }
        for (int i = originalLength; i < paddedLength; i++) {
            padded[i] = new Complex(0.0);
        }
        return padded;
    }

    /**
     * Converts a real-valued sample array into a {@code Complex[]} array suitable
     * for FFT input (imaginary parts set to zero).
     *
     * @param samples the real-valued samples (already padded to power-of-two length)
     * @return a {@code Complex[]} array with zero imaginary parts
     * @throws IllegalArgumentException if samples is null or empty
     */
    public static Complex[] toComplexArray(double[] samples) {
        if (samples == null || samples.length == 0) {
            throw new IllegalArgumentException("Samples array must not be null or empty.");
        }
        Complex[] result = new Complex[samples.length];
        for (int i = 0; i < samples.length; i++) {
            result[i] = new Complex(samples[i]);
        }
        return result;
    }

    /**
     * Computes the magnitude spectrum from FFT output.
     * <p>
     * Each element of the returned array is the magnitude ({@link Complex#abs()})
     * of the corresponding frequency bin. Only the first {@code N/2 + 1} bins are
     * unique for real-valued signals (the rest are conjugate-symmetric).
     * </p>
     *
     * @param fftResult the output of {@link #calculateFFT(Complex[])}
     * @return an array of magnitude values, one per frequency bin
     * @throws IllegalArgumentException if fftResult is null or empty
     */
    public static double[] magnitudeSpectrum(Complex[] fftResult) {
        if (fftResult == null || fftResult.length == 0) {
            throw new IllegalArgumentException("FFT result must not be null or empty.");
        }
        double[] magnitudes = new double[fftResult.length];
        for (int i = 0; i < fftResult.length; i++) {
            magnitudes[i] = fftResult[i].abs();
        }
        return magnitudes;
    }

    /**
     * Checks whether a given integer is a power of two.
     *
     * @param n the value to check
     * @return {@code true} if n is a power of two
     */
    private static boolean isPowerOfTwo(int n) {
        return n > 0 && (n & (n - 1)) == 0;
    }

    /**
     * Returns the smallest power of two greater than or equal to n.
     *
     * @param n the input value
     * @return the next power of two ≥ n
     */
    public static int nextPowerOfTwo(int n) {
        int power = 1;
        while (power < n) {
            power <<= 1;
        }
        return power;
    }

    /**
     * Validates FFT input constraints.
     */
    private static void validateInput(Complex[] input) {
        if (input == null || input.length == 0) {
            throw new IllegalArgumentException("Input array must not be null or empty.");
        }
        if (!isPowerOfTwo(input.length)) {
            throw new IllegalArgumentException(
                    "Input length must be a power of two. Got: " + input.length
                            + ". Use padToPowerOfTwo() to pad your signal first.");
        }
    }
}
