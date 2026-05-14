package com.dsptoolkit;

/**
 * Signal reconstruction engine using Inverse FFT and Overlap-Add (OLA).
 * <p>
 * Takes the cleaned frequency-domain frames produced by
 * {@link SpectralSubtractor} and converts them back into a continuous
 * time-domain audio signal. Each frame is passed through the IFFT to
 * recover 1024 real time-domain samples, which are then summed into a
 * single output buffer using the overlap-add method.
 * </p>
 *
 * <h3>Overlap-Add algorithm:</h3>
 * <ol>
 *   <li>Allocate an output array of size
 *       {@code (numFrames − 1) × hopSize + windowSize}.</li>
 *   <li>For each frame {@code i}:
 *       <ol type="a">
 *           <li>Compute the IFFT of {@code cleanedFrames[i]} to obtain
 *               1024 real-valued time-domain samples.</li>
 *           <li>Calculate the write offset:
 *               {@code offset = i × hopSize}.</li>
 *           <li><b>Add</b> (not overwrite) the 1024 samples to the output
 *               buffer starting at {@code offset}.</li>
 *       </ol>
 *   </li>
 *   <li>After all frames are accumulated, find the absolute peak amplitude.
 *       If it exceeds 1.0, normalize the entire buffer to [-1.0, 1.0]
 *       to satisfy PCM bounds.</li>
 * </ol>
 *
 * <h3>Why overlap-add works:</h3>
 * <p>
 * The STFT analysis used 50% overlap (hop = window/2). When the windowed
 * segments are summed back together at the correct offsets, the overlapping
 * window values add up to produce a nearly constant gain across the signal.
 * The final normalization step compensates for any residual gain from the
 * Hamming window's non-unity overlap sum.
 * </p>
 *
 * @see SpectralSubtractor
 * @see SpectralSubtractionResult
 * @see FFT#calculateIFFT(Complex[])
 */
public final class SignalReconstructor {

    // Prevent instantiation
    private SignalReconstructor() {
        throw new UnsupportedOperationException(
                "SignalReconstructor is a utility class and cannot be instantiated.");
    }

    /**
     * Reconstructs a time-domain signal from cleaned frequency-domain frames
     * via IFFT + Overlap-Add.
     *
     * @param result the spectral subtraction result containing the cleaned
     *               {@code Complex[][]} frame buffer and processing metadata
     * @return a normalized {@code double[]} time-domain signal in [-1.0, 1.0]
     * @throws IllegalArgumentException if result is null or contains no frames
     */
    public static double[] reconstruct(SpectralSubtractionResult result) {
        if (result == null) {
            throw new IllegalArgumentException("SpectralSubtractionResult must not be null.");
        }

        Complex[][] cleanedFrames = result.getCleanedFrames();
        int numFrames = result.getNumFrames();
        int windowSize = result.getWindowSize();
        int hopSize = result.getHopSize();
        int originalLength = result.getOriginalLength();

        if (cleanedFrames == null || numFrames == 0) {
            throw new IllegalArgumentException("Cleaned frames buffer is empty.");
        }

        // ── Step 1: Calculate output buffer size ──
        int totalSamples = (numFrames - 1) * hopSize + windowSize;
        double[] reconstructedSignal = new double[totalSamples];

        // ── Pre-compute Hann synthesis window ──
        double[] synthesisWindow = hannWindow(windowSize);

        // ── Step 2: IFFT + Overlap-Add loop ──
        for (int frame = 0; frame < numFrames; frame++) {
            // IFFT: recover time-domain samples from cleaned spectrum
            Complex[] timeDomain = FFT.calculateIFFT(cleanedFrames[frame]);

            // Calculate write offset
            int offset = frame * hopSize;

            // ADD (not overwrite) to the output buffer using WOLA
            for (int i = 0; i < windowSize; i++) {
                int idx = offset + i;
                if (idx < totalSamples) {
                    // Extract Real part and apply synthesis window
                    reconstructedSignal[idx] += timeDomain[i].getReal() * synthesisWindow[i];
                }
            }
        }

        // ── Step 3: Trim to original signal length ──
        // The OLA output may be slightly longer than the original due to
        // the final frame extending past the original signal boundary.
        double[] trimmed;
        if (totalSamples > originalLength && originalLength > 0) {
            trimmed = new double[originalLength];
            System.arraycopy(reconstructedSignal, 0, trimmed, 0, originalLength);
        } else {
            trimmed = reconstructedSignal;
        }

        // ── Step 4: Amplitude normalization to [-1.0, 1.0] ──
        normalize(trimmed);

        return trimmed;
    }

    /**
     * Generates a Hann window of the given length.
     *
     * @param length the window length
     * @return the window coefficients
     */
    private static double[] hannWindow(int length) {
        double[] w = new double[length];
        for (int i = 0; i < length; i++) {
            w[i] = 0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / (length - 1)));
        }
        return w;
    }

    /**
     * Normalizes the signal amplitude to the [-1.0, 1.0] range in-place.
     * <p>
     * Finds the absolute maximum sample value. If it exceeds 1.0, divides
     * every sample by that peak to strictly enforce PCM bounds. If the
     * signal is already within bounds or completely silent, no modification
     * is made.
     * </p>
     *
     * @param signal the signal to normalize (modified in-place)
     */
    private static void normalize(double[] signal) {
        double maxAmplitude = 0.0;
        for (double sample : signal) {
            double abs = Math.abs(sample);
            if (abs > maxAmplitude) {
                maxAmplitude = abs;
            }
        }

        // Only normalize if peak exceeds PCM bounds
        if (maxAmplitude > 1.0) {
            for (int i = 0; i < signal.length; i++) {
                signal[i] /= maxAmplitude;
            }
        }
    }
}
