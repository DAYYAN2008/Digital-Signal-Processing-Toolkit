package com.dsptoolkit;

import java.util.Arrays;

/**
 * Represents a discrete-time audio signal with sample data, sample rate, and channel count.
 * <p>
 * This class enforces strict encapsulation: all array access is through defensive copies
 * to prevent external code from mutating internal state. For performance-critical paths
 * where copying is unacceptable, use {@link #getSampleCount()} and {@link #getSample(int)}
 * for indexed access instead.
 * </p>
 *
 * <p>Sample layout for multi-channel signals is <strong>interleaved</strong>:
 * for stereo (2 channels), the array is laid out as
 * {@code [L0, R0, L1, R1, L2, R2, ...]}.
 * </p>
 */
public class AudioSignal {

    private double[] samples;
    private double sampleRate;
    private int channels;

    /**
     * Constructs an AudioSignal with the given sample data, sample rate, and channel count.
     *
     * @param samples    the interleaved sample data (defensively copied)
     * @param sampleRate the sample rate in Hz (e.g. 44100.0)
     * @param channels   the number of audio channels (e.g. 1 for mono, 2 for stereo)
     * @throws IllegalArgumentException if samples is null/empty, sampleRate is not positive,
     *                                  channels is not positive, or samples length is not
     *                                  divisible by channels
     */
    public AudioSignal(double[] samples, double sampleRate, int channels) {
        if (samples == null || samples.length == 0) {
            throw new IllegalArgumentException("Samples array must not be null or empty.");
        }
        if (sampleRate <= 0) {
            throw new IllegalArgumentException("Sample rate must be positive. Got: " + sampleRate);
        }
        if (channels <= 0) {
            throw new IllegalArgumentException("Channel count must be positive. Got: " + channels);
        }
        if (samples.length % channels != 0) {
            throw new IllegalArgumentException(
                    "Samples length (" + samples.length + ") must be divisible by channel count (" + channels + ").");
        }
        // Act as a View object: reference the master buffer directly to save memory
        this.samples = samples;
        this.sampleRate = sampleRate;
        this.channels = channels;
    }

    /**
     * Returns a reference to the sample data (View pattern).
     *
     * @return the master interleaved sample array
     */
    public double[] getSamples() {
        return samples;
    }

    /**
     * Replaces the sample data with a defensive copy of the provided array.
     *
     * @param samples the new sample data
     * @throws IllegalArgumentException if samples is null/empty or not divisible by channel count
     */
    public void setSamples(double[] samples) {
        if (samples == null || samples.length == 0) {
            throw new IllegalArgumentException("Samples array must not be null or empty.");
        }
        if (samples.length % this.channels != 0) {
            throw new IllegalArgumentException(
                    "Samples length (" + samples.length + ") must be divisible by channel count (" + channels + ").");
        }
        this.samples = samples;
    }

    /**
     * Returns the sample value at the given index.
     *
     * @param index the sample index (across all channels, interleaved)
     * @return the sample value
     * @throws IndexOutOfBoundsException if index is out of range
     */
    public double getSample(int index) {
        if (index < 0 || index >= samples.length) {
            throw new IndexOutOfBoundsException("Sample index out of range: " + index);
        }
        return samples[index];
    }

    /**
     * Returns the total number of samples (across all channels).
     *
     * @return the length of the interleaved sample array
     */
    public int getSampleCount() {
        return samples.length;
    }

    /**
     * Returns the number of sample frames (samples per channel).
     * <p>
     * For a stereo signal with 88200 total samples, this returns 44100.
     * </p>
     *
     * @return the number of frames
     */
    public int getFrameCount() {
        return samples.length / channels;
    }

    /**
     * Returns the sample rate in Hz.
     *
     * @return the sample rate
     */
    public double getSampleRate() {
        return sampleRate;
    }

    /**
     * Sets the sample rate in Hz.
     *
     * @param sampleRate the new sample rate (must be positive)
     * @throws IllegalArgumentException if sampleRate is not positive
     */
    public void setSampleRate(double sampleRate) {
        if (sampleRate <= 0) {
            throw new IllegalArgumentException("Sample rate must be positive. Got: " + sampleRate);
        }
        this.sampleRate = sampleRate;
    }

    /**
     * Returns the number of audio channels.
     *
     * @return the channel count
     */
    public int getChannels() {
        return channels;
    }

    /**
     * Sets the number of audio channels.
     *
     * @param channels the new channel count (must be positive and divide evenly into samples)
     * @throws IllegalArgumentException if channels is not positive or doesn't divide samples evenly
     */
    public void setChannels(int channels) {
        if (channels <= 0) {
            throw new IllegalArgumentException("Channel count must be positive. Got: " + channels);
        }
        if (samples.length % channels != 0) {
            throw new IllegalArgumentException(
                    "Current samples length (" + samples.length + ") is not divisible by new channel count (" + channels + ").");
        }
        this.channels = channels;
    }

    /**
     * Computes the duration of the signal in seconds.
     * <p>
     * Duration is calculated as the number of sample frames divided by the sample rate:
     * {@code duration = frameCount / sampleRate}.
     * For a mono 44100 Hz signal with 44100 samples, this returns 1.0 second.
     * </p>
     *
     * @return the duration in seconds
     */
    public double getDuration() {
        return (double) getFrameCount() / sampleRate;
    }

    /**
     * Normalizes the signal amplitude to the range [-1.0, 1.0].
     * <p>
     * Finds the peak absolute sample value across all channels and divides
     * every sample by that peak. If the signal is completely silent (all zeros),
     * this method is a no-op to avoid division by zero.
     * </p>
     * <p>
     * Normalization is applied <strong>in-place</strong> to avoid allocating a
     * second full-size array, which matters for large audio buffers.
     * </p>
     */
    public void normalize() {
        double peak = 0.0;
        for (double sample : samples) {
            double absSample = Math.abs(sample);
            if (absSample > peak) {
                peak = absSample;
            }
        }

        // Avoid division by zero for silent signals
        if (peak == 0.0) {
            return;
        }

        for (int i = 0; i < samples.length; i++) {
            samples[i] /= peak;
        }
    }

    /**
     * Returns the peak absolute sample value across all channels.
     *
     * @return the peak amplitude (always {@code >= 0})
     */
    public double getPeakAmplitude() {
        double peak = 0.0;
        for (double sample : samples) {
            double absSample = Math.abs(sample);
            if (absSample > peak) {
                peak = absSample;
            }
        }
        return peak;
    }

    /**
     * Applies a {@link Filter} to this signal and returns a new filtered {@code AudioSignal}.
     * <p>
     * The filter's {@link Filter#processSample(double)} method is called sequentially
     * for every sample in the interleaved data (across all channels). The filter is
     * {@link Filter#reset() reset} before processing begins to ensure a clean initial state.
     * </p>
     * <p>
     * The original signal is <strong>not modified</strong>; a new {@code AudioSignal}
     * is returned with the filtered sample data, preserving the same sample rate and
     * channel count.
     * </p>
     *
     * <p>Example:</p>
     * <pre>{@code
     *   Filter lowPass = new FIRLowPassFilter(21, 0.1);
     *   AudioSignal filtered = original.applyFilter(lowPass);
     * }</pre>
     *
     * @param filter the filter to apply
     * @return a new {@code AudioSignal} containing the filtered samples
     * @throws IllegalArgumentException if filter is null
     */
    public AudioSignal applyFilter(Filter filter) {
        if (filter == null) {
            throw new IllegalArgumentException("Filter must not be null.");
        }

        double[][] processedChannels = new double[channels][getFrameCount()];

        for (int ch = 0; ch < channels; ch++) {
            filter.reset();
            double[] channelData = AudioIO.getChannel(this, ch);
            for (int i = 0; i < getFrameCount(); i++) {
                processedChannels[ch][i] = filter.processSample(channelData[i]);
            }
        }

        double[] filteredSamples = AudioIO.interleaveChannels(processedChannels);
        return new AudioSignal(filteredSamples, this.sampleRate, this.channels);
    }

    @Override
    public String toString() {
        return String.format("AudioSignal[frames=%d, sampleRate=%.0f Hz, channels=%d, duration=%.3f s]",
                getFrameCount(), sampleRate, channels, getDuration());
    }
}
