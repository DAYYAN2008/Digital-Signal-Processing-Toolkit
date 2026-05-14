package com.dsptoolkit;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.File;
import java.io.IOException;

/**
 * Utility class for audio file I/O operations.
 * <p>
 * Provides methods to load WAV files into {@link AudioSignal} instances using
 * the {@code javax.sound.sampled} API. Supports standard PCM WAV formats at
 * 8, 16, 24, and 32 bits per sample.
 * </p>
 * <p>
 * This is a stateless utility class and cannot be instantiated.
 * </p>
 */
public final class AudioIO {

    // Prevent instantiation
    private AudioIO() {
        throw new UnsupportedOperationException("AudioIO is a utility class and cannot be instantiated.");
    }

    /**
     * Extracts a single channel's non-interleaved data from an AudioSignal.
     *
     * @param signal the source audio signal
     * @param channel the channel index to extract (0 for left, 1 for right)
     * @return a non-interleaved array of samples for the requested channel
     */
    public static double[] getChannel(AudioSignal signal, int channel) {
        int frameCount = signal.getFrameCount();
        int numChannels = signal.getChannels();
        double[] interleaved = signal.getSamples();
        double[] channelData = new double[frameCount];
        for (int i = 0; i < frameCount; i++) {
            channelData[i] = interleaved[i * numChannels + channel];
        }
        return channelData;
    }

    /**
     * Recombines multiple non-interleaved channels into a single interleaved array.
     *
     * @param channelsData an array of channel data arrays (e.g. [left[], right[]])
     * @return an interleaved sample array
     */
    public static double[] interleaveChannels(double[][] channelsData) {
        if (channelsData == null || channelsData.length == 0) return new double[0];
        int numChannels = channelsData.length;
        int frameCount = channelsData[0].length;
        double[] interleaved = new double[frameCount * numChannels];
        for (int i = 0; i < frameCount; i++) {
            for (int ch = 0; ch < numChannels; ch++) {
                interleaved[i * numChannels + ch] = channelsData[ch][i];
            }
        }
        return interleaved;
    }

    /**
     * Loads a WAV file from the specified path and returns it as an {@link AudioSignal}.
     * <p>
     * The raw byte stream is decoded according to the WAV file's audio format
     * (sample size, endianness, signed/unsigned encoding) and converted to
     * {@code double[]} samples normalized to the range [-1.0, 1.0].
     * </p>
     *
     * <h3>Supported formats:</h3>
     * <ul>
     *   <li>8-bit unsigned PCM</li>
     *   <li>16-bit signed PCM (little-endian or big-endian)</li>
     *   <li>24-bit signed PCM (little-endian or big-endian)</li>
     *   <li>32-bit signed PCM (little-endian or big-endian)</li>
     * </ul>
     *
     * <h3>Byte-to-sample conversion:</h3>
     * <p>
     * Each sample is assembled from its constituent bytes according to the
     * format's endianness, then normalized by dividing by the maximum value
     * for the given bit depth. For example, a 16-bit signed sample with raw
     * integer value 16384 becomes {@code 16384 / 32768.0 ≈ 0.5}.
     * </p>
     *
     * @param path the file system path to the WAV file
     * @return an {@link AudioSignal} containing the decoded sample data
     * @throws IOException                   if the file cannot be read
     * @throws UnsupportedAudioFileException if the file is not a valid/supported WAV format
     * @throws IllegalArgumentException      if the path is null or empty, or the bit depth
     *                                       is not supported
     */
    public static AudioSignal loadWav(String path) throws IOException, UnsupportedAudioFileException {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("File path must not be null or empty.");
        }

        File file = new File(path);
        if (!file.exists()) {
            throw new IOException("File not found: " + path);
        }

        try (AudioInputStream audioStream = AudioSystem.getAudioInputStream(file)) {
            AudioFormat format = audioStream.getFormat();

            float sampleRate = format.getSampleRate();
            int channels = format.getChannels();
            int bitsPerSample = format.getSampleSizeInBits();
            boolean bigEndian = format.isBigEndian();
            int bytesPerSample = bitsPerSample / 8;
            int frameSize = format.getFrameSize(); // bytes per frame (all channels)

            // Read all bytes from the audio stream
            byte[] rawBytes = audioStream.readAllBytes();

            int totalFrames = rawBytes.length / frameSize;
            int totalSamples = totalFrames * channels;
            double[] samples = new double[totalSamples];

            // Convert raw bytes to double samples normalized to [-1.0, 1.0]
            for (int frame = 0; frame < totalFrames; frame++) {
                for (int ch = 0; ch < channels; ch++) {
                    int byteOffset = frame * frameSize + ch * bytesPerSample;
                    long rawValue = extractSample(rawBytes, byteOffset, bytesPerSample, bigEndian);
                    samples[frame * channels + ch] = normalizeToDouble(rawValue, bitsPerSample);
                }
            }

            return new AudioSignal(samples, sampleRate, channels);
        }
    }

    /**
     * Extracts a single integer sample value from a byte array.
     * <p>
     * Assembles bytes in the correct order based on endianness and performs
     * sign extension for bit depths above 8 bits. Eight-bit PCM is treated
     * as unsigned per the WAV specification.
     * </p>
     *
     * @param data           the raw byte array
     * @param offset         the starting byte offset for this sample
     * @param bytesPerSample the number of bytes per sample (1, 2, 3, or 4)
     * @param bigEndian      {@code true} if the format is big-endian
     * @return the assembled integer sample value (sign-extended)
     * @throws IllegalArgumentException if bytesPerSample is not 1, 2, 3, or 4
     */
    private static long extractSample(byte[] data, int offset, int bytesPerSample, boolean bigEndian) {
        return switch (bytesPerSample) {
            case 1 ->
                // 8-bit WAV is unsigned: range [0, 255]
                    data[offset] & 0xFF;
            case 2 -> {
                int low, high;
                if (bigEndian) {
                    high = data[offset];
                    low = data[offset + 1] & 0xFF;
                } else {
                    low = data[offset] & 0xFF;
                    high = data[offset + 1];
                }
                // The high byte retains its sign bit for sign extension
                yield (short) ((high << 8) | low);
            }
            case 3 -> {
                int b0, b1, b2;
                if (bigEndian) {
                    b0 = data[offset];
                    b1 = data[offset + 1] & 0xFF;
                    b2 = data[offset + 2] & 0xFF;
                } else {
                    b2 = data[offset] & 0xFF;
                    b1 = data[offset + 1] & 0xFF;
                    b0 = data[offset + 2];
                }
                // Sign-extend 24-bit to 32-bit
                int value = (b0 << 16) | (b1 << 8) | b2;
                yield value;
            }
            case 4 -> {
                int b0, b1, b2, b3;
                if (bigEndian) {
                    b0 = data[offset] & 0xFF;
                    b1 = data[offset + 1] & 0xFF;
                    b2 = data[offset + 2] & 0xFF;
                    b3 = data[offset + 3] & 0xFF;
                } else {
                    b3 = data[offset] & 0xFF;
                    b2 = data[offset + 1] & 0xFF;
                    b1 = data[offset + 2] & 0xFF;
                    b0 = data[offset + 3] & 0xFF;
                }
                yield (b0 << 24) | (b1 << 16) | (b2 << 8) | b3;
            }
            default -> throw new IllegalArgumentException("Unsupported bytes per sample: " + bytesPerSample
                    + ". Supported values are 1 (8-bit), 2 (16-bit), 3 (24-bit), and 4 (32-bit).");
        };
    }

    /**
     * Normalizes a raw integer sample value to the range [-1.0, 1.0].
     * <p>
     * The normalization divisor depends on the bit depth:
     * </p>
     * <ul>
     *   <li><b>8-bit (unsigned)</b>: Raw range is [0, 255]. Centre is 128,
     *       so the formula is {@code (raw - 128) / 128.0}.</li>
     *   <li><b>16-bit (signed)</b>: Divided by 2^15 = 32768.</li>
     *   <li><b>24-bit (signed)</b>: Divided by 2^23 = 8388608.</li>
     *   <li><b>32-bit (signed)</b>: Divided by 2^31 = 2147483648.</li>
     * </ul>
     *
     * @param rawValue      the raw integer sample value
     * @param bitsPerSample the bit depth of the sample
     * @return the normalized double value in [-1.0, 1.0]
     */
    private static double normalizeToDouble(long rawValue, int bitsPerSample) {
        return switch (bitsPerSample) {
            case 8 -> (rawValue - 128) / 128.0;
            case 16 -> rawValue / 32768.0;
            case 24 -> rawValue / 8388608.0;
            case 32 -> rawValue / 2147483648.0;
            default -> throw new IllegalArgumentException("Unsupported bit depth: " + bitsPerSample);
        };
    }

    /**
     * Saves a normalized double array as a 16-bit PCM WAV file.
     *
     * @param outputFile the file to write to
     * @param audioData  the audio samples, normalized to [-1.0, 1.0]
     * @param sampleRate the sample rate (e.g. 44100)
     * @throws IOException if an I/O error occurs
     */
    public static void saveWav(File outputFile, double[] audioData, int sampleRate) throws IOException {
        int numChannels = 1;
        int bitsPerSample = 16;
        int byteRate = sampleRate * numChannels * (bitsPerSample / 8);
        int blockAlign = numChannels * (bitsPerSample / 8);
        int subchunk2Size = audioData.length * numChannels * (bitsPerSample / 8);
        int chunkSize = 36 + subchunk2Size;

        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outputFile)) {
            // RIFF header
            fos.write("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            writeLittleEndianInt(fos, chunkSize);
            fos.write("WAVE".getBytes(java.nio.charset.StandardCharsets.US_ASCII));

            // fmt subchunk
            fos.write("fmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            writeLittleEndianInt(fos, 16); // Subchunk1Size (16 for PCM)
            writeLittleEndianShort(fos, (short) 1); // AudioFormat (1 for PCM)
            writeLittleEndianShort(fos, (short) numChannels);
            writeLittleEndianInt(fos, sampleRate);
            writeLittleEndianInt(fos, byteRate);
            writeLittleEndianShort(fos, (short) blockAlign);
            writeLittleEndianShort(fos, (short) bitsPerSample);

            // data subchunk
            fos.write("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            writeLittleEndianInt(fos, subchunk2Size);

            // Write audio data
            for (int i = 0; i < audioData.length; i++) {
                double sample = audioData[i];
                // Clip to [-1.0, 1.0]
                if (sample > 1.0) sample = 1.0;
                else if (sample < -1.0) sample = -1.0;

                short pcm = (short) (sample * 32767.0);
                writeLittleEndianShort(fos, pcm);
            }
        }
    }

    private static void writeLittleEndianInt(java.io.OutputStream os, int value) throws IOException {
        os.write(value & 0xFF);
        os.write((value >> 8) & 0xFF);
        os.write((value >> 16) & 0xFF);
        os.write((value >> 24) & 0xFF);
    }

    private static void writeLittleEndianShort(java.io.OutputStream os, short value) throws IOException {
        os.write(value & 0xFF);
        os.write((value >> 8) & 0xFF);
    }
}
