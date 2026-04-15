package com.dsptoolkit.ui;

import com.dsptoolkit.AudioSignal;
import com.dsptoolkit.Complex;
import com.dsptoolkit.FFT;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

/**
 * Custom Canvas component for rendering spectrograms via Short-Time Fourier Transform (STFT).
 * <p>
 * The spectrogram displays frequency content over time as a 2D colour heatmap:
 * </p>
 * <ul>
 *   <li><b>X-axis:</b> Time (left to right)</li>
 *   <li><b>Y-axis:</b> Frequency (bottom = 0 Hz, top = Nyquist frequency)</li>
 *   <li><b>Colour:</b> Magnitude in dB (dark blue = low energy → red/white = high energy)</li>
 * </ul>
 *
 * <h3>STFT procedure:</h3>
 * <ol>
 *   <li>Break the signal into overlapping windows of {@code windowSize} samples,
 *       advancing by {@code hopSize} samples each step.</li>
 *   <li>Apply a Hamming window to each segment to reduce spectral leakage.</li>
 *   <li>Compute the FFT of each windowed segment using {@link FFT#calculateFFT(Complex[])}.</li>
 *   <li>Take the magnitude of each frequency bin and convert to dB scale:
 *       {@code dB = 20 · log10(magnitude + ε)}, where ε avoids log(0).</li>
 *   <li>Normalize dB values to [0, 1] and map to a perceptual colour gradient.</li>
 * </ol>
 *
 * <p>STFT computation is performed in a <strong>background thread</strong> via
 * {@link javafx.concurrent.Task} to avoid blocking the JavaFX UI thread.
 * The resulting image is drawn on the FX thread via {@link Platform#runLater(Runnable)}.</p>
 */
public class SpectrogramView extends Canvas {

    private static final Color BACKGROUND = Color.web("#0d1117");
    private static final Color LABEL_COLOR = Color.web("#6e7a91");

    /** Number of samples per STFT window (must be power of two for FFT). */
    private int windowSize = 1024;

    /** Number of samples to advance between consecutive windows. */
    private int hopSize = 512;

    /** Dynamic range in dB for the colour mapping. */
    private double dynamicRangeDb = 80.0;

    private AudioSignal currentSignal;
    private WritableImage spectrogramImage;
    private volatile boolean computing = false;

    public SpectrogramView() {
        widthProperty().addListener((obs, o, n) -> redraw());
        heightProperty().addListener((obs, o, n) -> redraw());
    }

    /**
     * Triggers spectrogram computation and rendering for the given signal.
     * <p>
     * The STFT is computed in a background thread. Once complete, the
     * spectrogram image is drawn onto the canvas on the JavaFX Application Thread.
     * </p>
     *
     * @param signal the audio signal to visualize (may be {@code null} to clear)
     */
    public void draw(AudioSignal signal) {
        this.currentSignal = signal;

        if (signal == null || signal.getSampleCount() == 0) {
            clearCanvas();
            return;
        }

        computeAndRender();
    }

    public void setWindowSize(int windowSize) {
        this.windowSize = windowSize;
    }

    public void setHopSize(int hopSize) {
        this.hopSize = hopSize;
    }

    @Override
    public boolean isResizable() {
        return true;
    }

    @Override
    public double prefWidth(double height) {
        return getWidth();
    }

    @Override
    public double prefHeight(double width) {
        return getHeight();
    }

    /**
     * Performs the STFT computation in a background thread and renders
     * the result as a heatmap image.
     */
    private void computeAndRender() {
        if (computing) return; // skip if already computing
        computing = true;

        final AudioSignal signal = currentSignal;
        final double canvasW = getWidth();
        final double canvasH = getHeight();

        if (canvasW < 10 || canvasH < 10) {
            computing = false;
            return;
        }

        Task<WritableImage> stftTask = new Task<>() {
            @Override
            protected WritableImage call() {
                return computeSTFT(signal, (int) canvasW, (int) canvasH);
            }
        };

        stftTask.setOnSucceeded(event -> {
            spectrogramImage = stftTask.getValue();
            renderToCanvas();
            computing = false;
        });

        stftTask.setOnFailed(event -> {
            computing = false;
            Throwable ex = stftTask.getException();
            if (ex != null) ex.printStackTrace();
        });

        Thread thread = new Thread(stftTask, "STFT-Compute");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Computes the Short-Time Fourier Transform and generates a heatmap image.
     * <p>
     * Each column of the image represents one time window. Each row represents
     * one frequency bin (bottom = DC, top = Nyquist). The colour of each pixel
     * is determined by the magnitude at that time-frequency point.
     * </p>
     *
     * @param signal  the audio signal
     * @param imgW    the desired image width in pixels
     * @param imgH    the desired image height in pixels
     * @return a {@link WritableImage} containing the spectrogram heatmap
     */
    private WritableImage computeSTFT(AudioSignal signal, int imgW, int imgH) {
        double[] samples = signal.getSamples();
        int channels = signal.getChannels();
        int frameCount = signal.getFrameCount();

        // Extract first channel (mono)
        double[] mono = new double[frameCount];
        for (int i = 0; i < frameCount; i++) {
            mono[i] = samples[i * channels];
        }

        // Pre-compute Hamming window coefficients
        double[] window = hammingWindow(windowSize);

        // Determine number of STFT time-frames
        int numFrames = Math.max(1, (frameCount - windowSize) / hopSize + 1);
        int freqBins = windowSize / 2; // only positive frequencies

        // Compute magnitude matrix (dB scale)
        double[][] magnitudeDb = new double[numFrames][freqBins];
        double globalMax = -Double.MAX_VALUE;
        double globalMin = Double.MAX_VALUE;

        for (int frame = 0; frame < numFrames; frame++) {
            int offset = frame * hopSize;

            // Extract and window the segment
            double[] segment = new double[windowSize];
            for (int i = 0; i < windowSize; i++) {
                int idx = offset + i;
                if (idx < mono.length) {
                    segment[i] = mono[idx] * window[i];
                }
            }

            // FFT
            Complex[] fftInput = FFT.toComplexArray(segment);
            Complex[] fftResult = FFT.calculateFFT(fftInput);

            // Magnitude → dB for positive frequencies
            for (int bin = 0; bin < freqBins; bin++) {
                double mag = fftResult[bin].abs();
                double db = 20.0 * Math.log10(mag + 1e-10); // ε to avoid log(0)
                magnitudeDb[frame][bin] = db;

                if (db > globalMax) globalMax = db;
                if (db < globalMin) globalMin = db;
            }
        }

        // Clamp the dynamic range
        double floor = globalMax - dynamicRangeDb;

        // Generate the image
        WritableImage image = new WritableImage(imgW, imgH);
        PixelWriter pw = image.getPixelWriter();

        for (int px = 0; px < imgW; px++) {
            // Map pixel column → STFT frame
            int frame = (int) ((px / (double) imgW) * numFrames);
            frame = Math.min(frame, numFrames - 1);

            for (int py = 0; py < imgH; py++) {
                // Map pixel row → frequency bin (y=0 is top = Nyquist, y=imgH is bottom = DC)
                int bin = (int) (((imgH - 1 - py) / (double) (imgH - 1)) * (freqBins - 1));
                bin = Math.min(bin, freqBins - 1);

                double db = magnitudeDb[frame][bin];

                // Normalize to [0, 1] within dynamic range
                double normalized = (db - floor) / (globalMax - floor);
                normalized = Math.max(0.0, Math.min(1.0, normalized));

                Color color = magnitudeToColor(normalized);
                pw.setColor(px, py, color);
            }
        }

        return image;
    }

    /**
     * Maps a normalized magnitude value [0, 1] to a perceptual colour.
     * <p>
     * The colour gradient progresses through:
     * <strong>Black → Dark Blue → Cyan → Green → Yellow → Red → White</strong>,
     * approximating the "inferno" / "magma" style used in scientific visualization.
     * </p>
     *
     * @param value normalized magnitude in [0, 1]
     * @return the corresponding heatmap colour
     */
    private Color magnitudeToColor(double value) {
        if (value <= 0.0) return Color.web("#070b14");

        double r, g, b;

        if (value < 0.15) {
            // Black → Dark blue
            double t = value / 0.15;
            r = 0.03;
            g = 0.02 + t * 0.03;
            b = 0.08 + t * 0.30;
        } else if (value < 0.35) {
            // Dark blue → Cyan-blue
            double t = (value - 0.15) / 0.20;
            r = 0.03;
            g = 0.05 + t * 0.55;
            b = 0.38 + t * 0.40;
        } else if (value < 0.55) {
            // Cyan → Green
            double t = (value - 0.35) / 0.20;
            r = 0.03 + t * 0.25;
            g = 0.60 + t * 0.30;
            b = 0.78 - t * 0.50;
        } else if (value < 0.75) {
            // Green → Yellow
            double t = (value - 0.55) / 0.20;
            r = 0.28 + t * 0.70;
            g = 0.90 + t * 0.10;
            b = 0.28 - t * 0.20;
        } else if (value < 0.90) {
            // Yellow → Red
            double t = (value - 0.75) / 0.15;
            r = 0.98;
            g = 1.00 - t * 0.70;
            b = 0.08;
        } else {
            // Red → White
            double t = (value - 0.90) / 0.10;
            r = 0.98 + t * 0.02;
            g = 0.30 + t * 0.70;
            b = 0.08 + t * 0.92;
        }

        return Color.color(
                Math.max(0, Math.min(1, r)),
                Math.max(0, Math.min(1, g)),
                Math.max(0, Math.min(1, b))
        );
    }

    /**
     * Generates a Hamming window of the given length.
     * <p>
     * The Hamming window is defined as:
     * {@code w[n] = 0.54 - 0.46 · cos(2πn / (N-1))}
     * </p>
     *
     * @param length the window length
     * @return the window coefficients
     */
    private double[] hammingWindow(int length) {
        double[] window = new double[length];
        for (int i = 0; i < length; i++) {
            window[i] = 0.54 - 0.46 * Math.cos(2.0 * Math.PI * i / (length - 1));
        }
        return window;
    }

    private void renderToCanvas() {
        GraphicsContext gc = getGraphicsContext2D();
        double w = getWidth();
        double h = getHeight();

        gc.setFill(BACKGROUND);
        gc.fillRect(0, 0, w, h);

        if (spectrogramImage != null) {
            gc.drawImage(spectrogramImage, 0, 0, w, h);
        }

        drawOverlay(gc, w, h);
    }

    private void redraw() {
        if (currentSignal != null && currentSignal.getSampleCount() > 0) {
            computeAndRender();
        } else {
            clearCanvas();
        }
    }

    private void clearCanvas() {
        GraphicsContext gc = getGraphicsContext2D();
        double w = getWidth();
        double h = getHeight();

        gc.setFill(BACKGROUND);
        gc.fillRect(0, 0, w, h);

        gc.setFont(Font.font("Inter", 14));
        gc.setFill(Color.web("#3a4556"));
        gc.fillText("No spectrogram data", w / 2 - 80, h / 2);

        drawOverlay(gc, w, h);
    }

    private void drawOverlay(GraphicsContext gc, double w, double h) {
        gc.setFont(Font.font("Inter", 12));
        gc.setFill(Color.web("#4a5568"));
        gc.fillText("SPECTROGRAM", w - 110, 16);

        // Frequency axis labels
        if (currentSignal != null) {
            gc.setFont(Font.font("Monospace", 9));
            gc.setFill(LABEL_COLOR);
            double nyquist = currentSignal.getSampleRate() / 2.0;
            gc.fillText(String.format("%.0f Hz", nyquist), 4, 14);
            gc.fillText(String.format("%.0f Hz", nyquist / 2), 4, h / 2);
            gc.fillText("0 Hz", 4, h - 4);
        }
    }
}
