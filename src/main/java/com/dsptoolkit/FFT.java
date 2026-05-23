package com.dsptoolkit;

import java.util.Arrays;

/**
 * High-performance Fast Fourier Transform engine using an iterative
 * Cooley-Tukey radix-2 decimation-in-time algorithm on flat primitive arrays.
 * <p>
 * <b>Data layout:</b> All complex data uses an <em>interleaved</em> format
 * in a single {@code double[]} array, where index {@code 2k} holds the
 * <b>real</b> component and index {@code 2k+1} holds the <b>imaginary</b>
 * component of the {@code k}-th complex element. A transform of length
 * {@code N} therefore operates on a {@code double[2N]} array.
 * </p>
 *
 * <h3>Performance characteristics:</h3>
 * <ul>
 *   <li><b>Zero heap allocation</b> inside the transform — all butterfly
 *       operations mutate the input array in-place.</li>
 *   <li><b>Iterative</b> (non-recursive) structure avoids call-stack
 *       overhead and enables CPU branch-predictor-friendly loops.</li>
 *   <li><b>Cache-friendly</b> sequential memory access pattern via the
 *       interleaved real/imag layout.</li>
 * </ul>
 *
 * <h3>Algorithm overview (iterative Cooley-Tukey radix-2 DIT):</h3>
 * <ol>
 *   <li>Apply a <b>bit-reversal permutation</b> to reorder elements.</li>
 *   <li>For each stage {@code s} from 1 to {@code log₂(N)}:
 *       <ul>
 *           <li>Compute butterfly size {@code m = 2^s}.</li>
 *           <li>For each butterfly group, compute the twiddle factor
 *               {@code W = cos(2πk/m) − i·sin(2πk/m)} and perform
 *               in-place butterfly: {@code X[j] = E + W·O},
 *               {@code X[j+half] = E − W·O}.</li>
 *       </ul>
 *   </li>
 * </ol>
 *
 * <p><strong>Input requirement:</strong> The transform length must be a
 * power of two. Use {@link #padToPowerOfTwo(double[])} to zero-pad
 * arbitrary-length real signals.</p>
 *
 * <p>This is a stateless utility class and cannot be instantiated.</p>
 */
public final class FFT {

    // Prevent instantiation
    private FFT() {
        throw new UnsupportedOperationException("FFT is a utility class and cannot be instantiated.");
    }

    // ═══════════════════════════════════════════════════════════════════
    //  FORWARD FFT
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Computes the forward Discrete Fourier Transform <b>in-place</b> on
     * an interleaved complex array.
     * <p>
     * After this call, the input array contains the DFT coefficients in
     * the same interleaved format. Each element {@code X[k]} (real at
     * {@code data[2k]}, imaginary at {@code data[2k+1]}) represents the
     * complex amplitude of frequency bin {@code k}.
     * </p>
     *
     * @param data an interleaved {@code double[2N]} array where
     *             {@code data[2k]} = Re and {@code data[2k+1]} = Im.
     *             <b>Modified in-place.</b>
     * @throws IllegalArgumentException if data is null, empty, has odd
     *         length, or N is not a power of two
     */
    public static void calculateFFT(double[] data) {
        validateInterleaved(data);
        int n = data.length / 2;
        bitReversalPermutation(data, n);
        butterflyStages(data, n, false);
    }

    /**
     * Computes the forward FFT on a sub-region of a larger buffer.
     * <p>
     * This overload avoids allocating intermediate sub-arrays in STFT
     * loops. The transform is performed in-place on elements
     * {@code data[offset*2]} through {@code data[(offset+length)*2 - 1]}.
     * </p>
     *
     * @param data   the interleaved buffer
     * @param offset the starting complex-element index (not byte offset)
     * @param length the number of complex elements to transform (must be
     *               a power of two)
     * @throws IllegalArgumentException if the sub-region is invalid
     */
    public static void calculateFFT(double[] data, int offset, int length) {
        if (data == null) {
            throw new IllegalArgumentException("Data array must not be null.");
        }
        if (length <= 0 || !isPowerOfTwo(length)) {
            throw new IllegalArgumentException(
                    "Length must be a positive power of two. Got: " + length);
        }
        int byteOffset = offset * 2;
        int byteLen = length * 2;
        if (byteOffset < 0 || byteOffset + byteLen > data.length) {
            throw new IllegalArgumentException("Sub-region out of bounds.");
        }

        // Work on the sub-region in-place
        // For simplicity, copy to a temporary, transform, copy back.
        // The cost is one memcopy — still O(N) and far cheaper than
        // allocating Complex[] objects.
        if (offset == 0 && length == data.length / 2) {
            calculateFFT(data);
            return;
        }
        double[] sub = new double[byteLen];
        System.arraycopy(data, byteOffset, sub, 0, byteLen);
        bitReversalPermutation(sub, length);
        butterflyStages(sub, length, false);
        System.arraycopy(sub, 0, data, byteOffset, byteLen);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  INVERSE FFT
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Computes the inverse Discrete Fourier Transform <b>in-place</b>.
     * <p>
     * Uses the conjugate trick: conjugate the input, run a forward FFT,
     * conjugate the result, and scale by {@code 1/N}. All operations are
     * performed in-place with zero allocation.
     * </p>
     *
     * @param data the interleaved frequency-domain coefficients.
     *             <b>Modified in-place</b> to contain the time-domain signal.
     * @throws IllegalArgumentException if data is null, empty, has odd
     *         length, or N is not a power of two
     */
    public static void calculateIFFT(double[] data) {
        validateInterleaved(data);
        int n = data.length / 2;

        // Conjugate
        for (int i = 1; i < data.length; i += 2) {
            data[i] = -data[i];
        }

        // Forward FFT
        bitReversalPermutation(data, n);
        butterflyStages(data, n, false);

        // Conjugate and scale by 1/N
        double invN = 1.0 / n;
        for (int i = 0; i < data.length; i += 2) {
            data[i] *= invN;
            data[i + 1] = -data[i + 1] * invN;
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  CORE ITERATIVE ENGINE
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Performs the iterative butterfly stages of the Cooley-Tukey FFT.
     * <p>
     * For each stage {@code s} (1 to log₂N), the butterfly size doubles.
     * Within each butterfly group, the twiddle factor
     * {@code W_m^k = cos(2πk/m) − i·sin(2πk/m)} is applied.
     * </p>
     *
     * @param data    interleaved complex array (modified in-place)
     * @param n       number of complex elements
     * @param inverse {@code true} for IFFT (unused — we handle IFFT via
     *                conjugation externally, but the parameter is kept for
     *                potential future direct-IFFT support)
     */
    private static void butterflyStages(double[] data, int n, boolean inverse) {
        int logN = Integer.numberOfTrailingZeros(n);

        for (int s = 1; s <= logN; s++) {
            int m = 1 << s;          // butterfly size
            int halfM = m >> 1;      // half butterfly size
            double angleStep = -2.0 * Math.PI / m;

            // Twiddle factor seed: W_m = e^(-2πi/m)
            double wReal = Math.cos(angleStep);
            double wImag = Math.sin(angleStep);

            for (int k = 0; k < n; k += m) {
                // Current twiddle factor, starts at W^0 = 1+0i
                double twRe = 1.0;
                double twIm = 0.0;

                for (int j = 0; j < halfM; j++) {
                    int evenIdx = (k + j) * 2;
                    int oddIdx = (k + j + halfM) * 2;

                    // Butterfly: t = twiddle * data[oddIdx]
                    double oddRe = data[oddIdx];
                    double oddIm = data[oddIdx + 1];

                    double tRe = twRe * oddRe - twIm * oddIm;
                    double tIm = twRe * oddIm + twIm * oddRe;

                    // X[even] = E + t
                    // X[odd]  = E - t
                    double eRe = data[evenIdx];
                    double eIm = data[evenIdx + 1];

                    data[evenIdx]     = eRe + tRe;
                    data[evenIdx + 1] = eIm + tIm;
                    data[oddIdx]      = eRe - tRe;
                    data[oddIdx + 1]  = eIm - tIm;

                    // Advance twiddle: tw *= W_m
                    double tmpRe = twRe * wReal - twIm * wImag;
                    twIm = twRe * wImag + twIm * wReal;
                    twRe = tmpRe;
                }
            }
        }
    }

    /**
     * Applies the bit-reversal permutation to reorder elements for the
     * iterative DIT algorithm.
     *
     * @param data interleaved complex array
     * @param n    number of complex elements
     */
    private static void bitReversalPermutation(double[] data, int n) {
        int logN = Integer.numberOfTrailingZeros(n);
        for (int i = 0; i < n; i++) {
            int j = Integer.reverse(i) >>> (32 - logN);
            if (j > i) {
                // Swap complex elements i and j
                int ii = i * 2;
                int jj = j * 2;
                double tmpRe = data[ii];
                double tmpIm = data[ii + 1];
                data[ii]     = data[jj];
                data[ii + 1] = data[jj + 1];
                data[jj]     = tmpRe;
                data[jj + 1] = tmpIm;
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  CONVERSION HELPERS
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Copies real-valued samples into an interleaved complex array
     * (imaginary parts set to zero), reading from the specified offset
     * and length in the source array.
     * <p>
     * This avoids intermediate array allocations that
     * {@code Arrays.copyOfRange()} would create.
     * </p>
     *
     * @param realSamples the source real-valued samples
     * @param offset      starting index in {@code realSamples}
     * @param length      number of samples to copy
     * @param dest        destination interleaved array; must have length
     *                    ≥ {@code length * 2}
     * @throws IllegalArgumentException if parameters are invalid
     */
    public static void toInterleaved(double[] realSamples, int offset, int length, double[] dest) {
        if (realSamples == null || dest == null) {
            throw new IllegalArgumentException("Arrays must not be null.");
        }
        if (offset < 0 || length <= 0 || offset + length > realSamples.length) {
            throw new IllegalArgumentException("Invalid offset/length for source array.");
        }
        if (dest.length < length * 2) {
            throw new IllegalArgumentException("Destination array too small.");
        }
        for (int i = 0; i < length; i++) {
            dest[2 * i] = realSamples[offset + i];
            dest[2 * i + 1] = 0.0;
        }
    }

    /**
     * Convenience overload: converts an entire real array to interleaved
     * format, returning a new array.
     *
     * @param realSamples the real-valued samples
     * @return a new interleaved {@code double[2N]} array
     */
    public static double[] toInterleaved(double[] realSamples) {
        if (realSamples == null || realSamples.length == 0) {
            throw new IllegalArgumentException("Samples array must not be null or empty.");
        }
        double[] dest = new double[realSamples.length * 2];
        toInterleaved(realSamples, 0, realSamples.length, dest);
        return dest;
    }

    /**
     * Computes the magnitude (absolute value) of the first {@code bins}
     * complex elements from an interleaved array, writing results into
     * a pre-allocated destination array.
     * <p>
     * Each magnitude is {@code sqrt(re² + im²)}. Using
     * {@link Math#sqrt(double)} directly (not {@link Math#hypot}) for
     * maximum throughput — the values in a typical spectrogram are well
     * within normal double range and do not risk overflow.
     * </p>
     *
     * @param data interleaved complex data
     * @param bins number of frequency bins to compute
     * @param dest destination array; must have length ≥ {@code bins}
     */
    public static void magnitude(double[] data, int bins, double[] dest) {
        for (int k = 0; k < bins; k++) {
            double re = data[2 * k];
            double im = data[2 * k + 1];
            dest[k] = Math.sqrt(re * re + im * im);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  PADDING UTILITIES
    // ═══════════════════════════════════════════════════════════════════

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
     * Checks whether a given integer is a power of two.
     *
     * @param n the value to check
     * @return {@code true} if n is a power of two
     */
    public static boolean isPowerOfTwo(int n) {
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

    // ═══════════════════════════════════════════════════════════════════
    //  VALIDATION
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Validates that an interleaved array is well-formed for FFT.
     */
    private static void validateInterleaved(double[] data) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Data array must not be null or empty.");
        }
        if ((data.length & 1) != 0) {
            throw new IllegalArgumentException(
                    "Interleaved array must have even length. Got: " + data.length);
        }
        int n = data.length / 2;
        if (!isPowerOfTwo(n)) {
            throw new IllegalArgumentException(
                    "Number of complex elements must be a power of two. Got: " + n
                            + ". Use padToPowerOfTwo() to pad your signal first.");
        }
    }
}
