package com.dsptoolkit.ui;

import com.dsptoolkit.*;
import javafx.concurrent.Task;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

/**
 * Custom Canvas component for rendering spectral analysis output with
 * multi-channel support and perceptual colour mapping.
 * <p>
 * This view supports two rendering modes, determined by the active
 * {@link AnalysisStrategy}:
 * </p>
 * <ul>
 *   <li><b>SPECTROGRAM</b> (from {@link STFTStrategy}): A 2-D heatmap where
 *       the X-axis is time, Y-axis is frequency, and colour represents
 *       magnitude in dB.</li>
 *   <li><b>SPECTRUM</b> (from {@link StandardFFTStrategy}): A 1-D frequency
 *       spectrum rendered as a filled area chart with the same perceptual
 *       colour mapping for intensity.</li>
 * </ul>
 *
 * <h3>Multi-channel rendering:</h3>
 * <p>
 * <b>Stereo (2-channel)</b> signals are displayed in a "Split View": the canvas
 * is vertically bisected with the Left channel on top and the Right channel on
 * the bottom, each with its own frequency axis labels.
 * <b>Mono (1-channel)</b> signals occupy the full canvas height.
 * </p>
 *
 * <h3>Perceptual colour map — Magma:</h3>
 * <p>
 * The heatmap uses the <b>Magma</b> perceptual colour map (Stéfan van der Walt
 * &amp; Nathaniel Smith, 2015), which is designed to be:
 * </p>
 * <ul>
 *   <li><b>Perceptually uniform</b>: Equal steps in data produce equal steps
 *       in perceived brightness.</li>
 *   <li><b>Colour-blind safe</b>: Readable by viewers with deuteranopia and
 *       protanopia.</li>
 *   <li><b>Print-friendly</b>: Degrades gracefully to greyscale.</li>
 * </ul>
 *
 * <h3>Safe initialization:</h3>
 * <p>
 * Constructed with 400×200 default dimensions to avoid the 0×0 texture
 * {@code NullPointerException} in {@code NGCanvas.RTTexture} on some
 * graphics drivers (identified in beta testing).
 * </p>
 */
public class SpectrogramView extends Canvas {

    // ── UI constants ──
    private static final Color BACKGROUND  = Color.web("#0d1117");
    private static final Color LABEL_COLOR = Color.web("#6e7a91");
    private static final Color SEPARATOR   = Color.web("#3a4a6c");
    private static final double SAFE_MIN   = 10.0;

    /** Dynamic range in dB for the colour mapping. */
    private double dynamicRangeDb = 80.0;

    private AudioSignal currentSignal;
    private AnalysisStrategy analysisStrategy;
    private WritableImage spectrogramImage;
    private volatile boolean computing = false;

    // ═══════════════════════════════════════════════════════════════════
    //  MAGMA COLOUR MAP
    //  Key stops from Stéfan van der Walt & Nathaniel Smith (2015).
    //  Values are normalized RGB in [0,1].
    // ═══════════════════════════════════════════════════════════════════

    /** Magma colour map: parameter t values. */
    private static final double[] MAGMA_T = {
        0.00, 0.07, 0.13, 0.20, 0.27, 0.33, 0.40, 0.47,
        0.53, 0.60, 0.67, 0.73, 0.80, 0.87, 0.93, 1.00
    };
    /** Magma colour map: red channel values. */
    private static final double[] MAGMA_R = {
        0.001, 0.035, 0.110, 0.212, 0.316, 0.420, 0.537, 0.652,
        0.749, 0.827, 0.894, 0.945, 0.976, 0.992, 0.996, 0.987
    };
    /** Magma colour map: green channel values. */
    private static final double[] MAGMA_G = {
        0.000, 0.008, 0.047, 0.063, 0.072, 0.082, 0.107, 0.155,
        0.225, 0.322, 0.441, 0.573, 0.711, 0.839, 0.938, 0.991
    };
    /** Magma colour map: blue channel values. */
    private static final double[] MAGMA_B = {
        0.014, 0.120, 0.263, 0.389, 0.449, 0.465, 0.449, 0.399,
        0.333, 0.268, 0.212, 0.180, 0.192, 0.284, 0.476, 0.750
    };

    /**
     * Constructs a SpectrogramView with safe default dimensions and default
     * STFT analysis strategy.
     */
    public SpectrogramView() {
        super(400, 200);
        this.analysisStrategy = new STFTStrategy();
        widthProperty().addListener((obs, o, n) -> redraw());
        heightProperty().addListener((obs, o, n) -> redraw());
    }

    /**
     * Sets the analysis strategy used for spectral computation.
     * <p>
     * Changing the strategy triggers an immediate re-analysis and re-render
     * of the current signal.
     * </p>
     *
     * @param strategy the new analysis strategy
     */
    public void setAnalysisStrategy(AnalysisStrategy strategy) {
        if (strategy != null) {
            this.analysisStrategy = strategy;
            redraw();
        }
    }

    /**
     * Triggers analysis and rendering for the given signal.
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

    public void setDynamicRangeDb(double range) {
        this.dynamicRangeDb = range;
    }

    @Override
    public boolean isResizable() { return true; }

    @Override
    public double prefWidth(double height) { return getWidth(); }

    @Override
    public double prefHeight(double width) { return getHeight(); }

    // ═══════════════════════════════════════════════════════════════════
    //  BACKGROUND COMPUTATION
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Launches background analysis for each channel and renders the result.
     */
    private void computeAndRender() {
        if (computing) return;
        computing = true;

        final AudioSignal signal = currentSignal;
        final double canvasW = getWidth();
        final double canvasH = getHeight();
        final AnalysisStrategy strategy = this.analysisStrategy;

        if (canvasW < SAFE_MIN || canvasH < SAFE_MIN) {
            computing = false;
            return;
        }

        Task<WritableImage> task = new Task<>() {
            @Override
            protected WritableImage call() {
                int channels = signal.getChannels();

                if (channels >= 2) {
                    // Stereo: split view — top half L, bottom half R
                    double[] leftSamples  = extractChannel(signal, 0);
                    double[] rightSamples = extractChannel(signal, 1);

                    AnalysisResult leftResult  = strategy.analyze(leftSamples, signal.getSampleRate());
                    AnalysisResult rightResult = strategy.analyze(rightSamples, signal.getSampleRate());

                    int halfH = (int) canvasH / 2;
                    WritableImage leftImg  = renderAnalysisResult(leftResult, (int) canvasW, halfH);
                    WritableImage rightImg = renderAnalysisResult(rightResult, (int) canvasW, (int) canvasH - halfH);

                    // Composite into a single image
                    WritableImage composite = new WritableImage((int) canvasW, (int) canvasH);
                    PixelWriter cw = composite.getPixelWriter();

                    // Copy left image (top half)
                    for (int y = 0; y < halfH; y++) {
                        for (int x = 0; x < (int) canvasW; x++) {
                            cw.setColor(x, y, leftImg.getPixelReader().getColor(x, y));
                        }
                    }
                    // Copy right image (bottom half)
                    int rightH = (int) canvasH - halfH;
                    for (int y = 0; y < rightH; y++) {
                        for (int x = 0; x < (int) canvasW; x++) {
                            cw.setColor(x, halfH + y, rightImg.getPixelReader().getColor(x, y));
                        }
                    }

                    return composite;
                } else {
                    // Mono: full canvas
                    double[] monoSamples = extractChannel(signal, 0);
                    AnalysisResult result = strategy.analyze(monoSamples, signal.getSampleRate());
                    return renderAnalysisResult(result, (int) canvasW, (int) canvasH);
                }
            }
        };

        task.setOnSucceeded(event -> {
            spectrogramImage = task.getValue();
            renderToCanvas();
            computing = false;
        });

        task.setOnFailed(event -> {
            computing = false;
            Throwable ex = task.getException();
            if (ex != null) ex.printStackTrace();
        });

        Thread thread = new Thread(task, "Analysis-Compute");
        thread.setDaemon(true);
        thread.start();
    }

    // ═══════════════════════════════════════════════════════════════════
    //  RESULT RENDERING
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Renders an {@link AnalysisResult} into a {@link WritableImage},
     * dispatching to the appropriate renderer based on result type.
     */
    private WritableImage renderAnalysisResult(AnalysisResult result, int imgW, int imgH) {
        return switch (result.getType()) {
            case SPECTROGRAM -> renderSpectrogram(result, imgW, imgH);
            case SPECTRUM    -> renderSpectrum(result, imgW, imgH);
        };
    }

    /**
     * Renders a 2-D STFT spectrogram as a heatmap image using the Magma
     * perceptual colour map.
     */
    private WritableImage renderSpectrogram(AnalysisResult result, int imgW, int imgH) {
        double[][] spectrogramDb = result.getSpectrogram();
        int numFrames = spectrogramDb.length;
        int freqBins = result.getFreqBins();
        double globalMax = result.getMaxDb();
        double floor = globalMax - dynamicRangeDb;

        WritableImage image = new WritableImage(imgW, imgH);
        PixelWriter pw = image.getPixelWriter();

        for (int px = 0; px < imgW; px++) {
            int frame = (int) ((px / (double) imgW) * numFrames);
            frame = Math.min(frame, numFrames - 1);

            for (int py = 0; py < imgH; py++) {
                // y=0 → top → Nyquist; y=imgH → bottom → DC
                int bin = (int) (((imgH - 1 - py) / (double) (imgH - 1)) * (freqBins - 1));
                bin = Math.min(bin, freqBins - 1);

                double db = spectrogramDb[frame][bin];
                double normalized = (db - floor) / (globalMax - floor);
                normalized = Math.max(0.0, Math.min(1.0, normalized));

                pw.setColor(px, py, magmaColor(normalized));
            }
        }

        return image;
    }

    /**
     * Renders a 1-D frequency spectrum as a filled area chart with Magma
     * colour mapping applied vertically.
     */
    private WritableImage renderSpectrum(AnalysisResult result, int imgW, int imgH) {
        double[] spectrumDb = result.getSpectrum();
        int freqBins = spectrumDb.length;
        double globalMax = result.getMaxDb();
        double floor = globalMax - dynamicRangeDb;

        WritableImage image = new WritableImage(imgW, imgH);
        PixelWriter pw = image.getPixelWriter();

        // Render background
        Color bg = magmaColor(0.0);
        for (int x = 0; x < imgW; x++) {
            for (int y = 0; y < imgH; y++) {
                pw.setColor(x, y, bg);
            }
        }

        // Map each pixel-column to a frequency bin and draw the filled spectrum
        for (int px = 0; px < imgW; px++) {
            int bin = (int) ((px / (double) imgW) * freqBins);
            bin = Math.min(bin, freqBins - 1);

            double db = spectrumDb[bin];
            double normalized = (db - floor) / (globalMax - floor);
            normalized = Math.max(0.0, Math.min(1.0, normalized));

            // Height of the filled bar
            int barHeight = (int) (normalized * imgH);
            int barTop = imgH - barHeight;

            // Fill the bar with Magma gradient (brighter at top of bar)
            for (int py = barTop; py < imgH; py++) {
                double vertNorm = 1.0 - ((py - barTop) / (double) Math.max(1, barHeight));
                double colorVal = vertNorm * normalized;
                pw.setColor(px, py, magmaColor(colorVal));
            }
        }

        return image;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  MAGMA COLOUR MAP IMPLEMENTATION
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Maps a normalized value [0, 1] to a colour using the Magma perceptual
     * colour map.
     * <p>
     * Uses piecewise linear interpolation between 16 key stops sampled from
     * the original Magma lookup table. This achieves perceptual uniformity:
     * equal steps in data produce equal steps in perceived brightness.
     * </p>
     *
     * @param t normalized value in [0, 1] (0 = lowest energy, 1 = highest)
     * @return the corresponding Magma colour
     */
    private static Color magmaColor(double t) {
        t = Math.max(0.0, Math.min(1.0, t));

        // Find the interval containing t
        int i = 0;
        for (int j = 1; j < MAGMA_T.length; j++) {
            if (MAGMA_T[j] >= t) {
                i = j - 1;
                break;
            }
        }
        if (t >= MAGMA_T[MAGMA_T.length - 1]) {
            i = MAGMA_T.length - 2;
        }

        // Interpolation fraction within the interval
        double span = MAGMA_T[i + 1] - MAGMA_T[i];
        double frac = (span > 0) ? (t - MAGMA_T[i]) / span : 0.0;

        double r = MAGMA_R[i] + frac * (MAGMA_R[i + 1] - MAGMA_R[i]);
        double g = MAGMA_G[i] + frac * (MAGMA_G[i + 1] - MAGMA_G[i]);
        double b = MAGMA_B[i] + frac * (MAGMA_B[i + 1] - MAGMA_B[i]);

        return Color.color(
                Math.max(0, Math.min(1, r)),
                Math.max(0, Math.min(1, g)),
                Math.max(0, Math.min(1, b))
        );
    }

    // ═══════════════════════════════════════════════════════════════════
    //  CHANNEL EXTRACTION
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Extracts a single channel from interleaved sample data.
     */
    private double[] extractChannel(AudioSignal signal, int channel) {
        int frameCount = signal.getFrameCount();
        int channels = signal.getChannels();
        double[] allSamples = signal.getSamples();
        double[] channelData = new double[frameCount];
        for (int i = 0; i < frameCount; i++) {
            channelData[i] = allSamples[i * channels + channel];
        }
        return channelData;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  CANVAS RENDERING
    // ═══════════════════════════════════════════════════════════════════

    private void renderToCanvas() {
        GraphicsContext gc = getGraphicsContext2D();
        double w = getWidth();
        double h = getHeight();

        gc.setFill(BACKGROUND);
        gc.fillRect(0, 0, w, h);

        if (spectrogramImage != null) {
            gc.drawImage(spectrogramImage, 0, 0, w, h);
        }

        // Stereo separator line
        if (currentSignal != null && currentSignal.getChannels() >= 2) {
            double halfH = h / 2.0;
            gc.setStroke(SEPARATOR);
            gc.setLineWidth(1.5);
            gc.setLineDashes(6, 4);
            gc.strokeLine(0, halfH, w, halfH);
            gc.setLineDashes((double[]) null);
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
        // Title (strategy name)
        String title = (analysisStrategy != null)
                ? analysisStrategy.getName().toUpperCase()
                : "SPECTROGRAM";
        gc.setFont(Font.font("Inter", 12));
        gc.setFill(Color.web("#4a5568"));
        gc.fillText(title, w - 10 - title.length() * 7, 16);

        if (currentSignal == null) return;

        int channels = currentSignal.getChannels();
        double nyquist = currentSignal.getSampleRate() / 2.0;

        if (channels >= 2) {
            double halfH = h / 2.0;

            // Left channel labels
            drawFrequencyLabels(gc, 0, halfH, nyquist);
            drawChannelBadge(gc, w, 0, "L", Color.web("#00e5a0"));

            // Right channel labels
            drawFrequencyLabels(gc, halfH, halfH, nyquist);
            drawChannelBadge(gc, w, halfH, "R", Color.web("#e040fb"));
        } else {
            drawFrequencyLabels(gc, 0, h, nyquist);
        }

        // dB colour scale legend
        drawColorScaleLegend(gc, w, h);
    }

    /**
     * Draws frequency axis labels within a vertical region.
     */
    private void drawFrequencyLabels(GraphicsContext gc, double yOffset, double regionH,
                                     double nyquist) {
        gc.setFont(Font.font("Monospace", 9));
        gc.setFill(LABEL_COLOR);
        gc.fillText(String.format("%.0f Hz", nyquist), 4, yOffset + 14);
        gc.fillText(String.format("%.0f Hz", nyquist / 2), 4, yOffset + regionH / 2);
        gc.fillText("0 Hz", 4, yOffset + regionH - 4);
    }

    /**
     * Draws a channel badge (L/R) in the top-right corner of a region.
     */
    private void drawChannelBadge(GraphicsContext gc, double w, double yOffset,
                                  String label, Color color) {
        double badgeX = w - 36;
        double badgeY = yOffset + 8;
        double badgeW = 28;
        double badgeH = 20;

        gc.setFill(color.deriveColor(0, 1, 1, 0.15));
        gc.fillRoundRect(badgeX, badgeY, badgeW, badgeH, 6, 6);
        gc.setStroke(color.deriveColor(0, 1, 1, 0.4));
        gc.setLineWidth(1.0);
        gc.strokeRoundRect(badgeX, badgeY, badgeW, badgeH, 6, 6);
        gc.setFont(Font.font("Inter", 12));
        gc.setFill(color);
        gc.fillText(label, badgeX + 9, badgeY + 15);
    }

    /**
     * Draws a vertical colour scale legend showing the dB mapping.
     */
    private void drawColorScaleLegend(GraphicsContext gc, double w, double h) {
        double barX = w - 18;
        double barY = h * 0.35;
        double barW = 10;
        double barH = h * 0.30;

        // Draw colour gradient bar
        for (int py = 0; py < (int) barH; py++) {
            double t = 1.0 - (py / barH);
            Color c = magmaColor(t);
            gc.setFill(c);
            gc.fillRect(barX, barY + py, barW, 1);
        }

        // Border
        gc.setStroke(Color.web("#2a3a5c"));
        gc.setLineWidth(0.5);
        gc.strokeRect(barX, barY, barW, barH);

        // Labels
        gc.setFont(Font.font("Monospace", 8));
        gc.setFill(LABEL_COLOR);
        gc.fillText("0 dB", barX - 28, barY + 4);
        gc.fillText(String.format("-%.0f", dynamicRangeDb), barX - 28, barY + barH + 4);
    }
}
