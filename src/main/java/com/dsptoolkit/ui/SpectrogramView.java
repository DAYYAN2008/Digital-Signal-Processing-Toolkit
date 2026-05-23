package com.dsptoolkit.ui;

import com.dsptoolkit.*;
import javafx.concurrent.Task;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.layout.Region;

/**
 * Custom Canvas component for rendering spectral analysis output with
 * multi-channel support and perceptual colour mapping.
 * <p>
 * This view is perfectly static and scales to fit its container.
 * </p>
 *
 * <h3>Performance design:</h3>
 * <ul>
 *   <li>A static 256-entry <b>Magma LUT</b> ({@code int[]}) maps normalized
 *       magnitudes directly to packed ARGB integers — no {@link Color}
 *       objects are created during rasterization.</li>
 *   <li>The spectrogram is rasterized into a pre-allocated
 *       {@code int[] pixelBuffer} and written to the {@link WritableImage}
 *       via a single bulk {@link PixelWriter#setPixels} call instead of
 *       per-pixel {@code setColor()} calls.</li>
 *   <li>Stereo compositing uses {@link System#arraycopy} on int arrays
 *       instead of pixel-by-pixel Color read/write.</li>
 * </ul>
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

    // ── Magma colour map LUT (256 entries, pre-computed) ──
    private static final int LUT_SIZE = 256;
    private static final int[] MAGMA_LUT = new int[LUT_SIZE];

    // ── Magma colour map anchor points ──
    private static final double[] MAGMA_T = {
        0.00, 0.07, 0.13, 0.20, 0.27, 0.33, 0.40, 0.47,
        0.53, 0.60, 0.67, 0.73, 0.80, 0.87, 0.93, 1.00
    };
    private static final double[] MAGMA_R = {
        0.001, 0.035, 0.110, 0.212, 0.316, 0.420, 0.537, 0.652,
        0.749, 0.827, 0.894, 0.945, 0.976, 0.992, 0.996, 0.987
    };
    private static final double[] MAGMA_G = {
        0.000, 0.008, 0.047, 0.063, 0.072, 0.082, 0.107, 0.155,
        0.225, 0.322, 0.441, 0.573, 0.711, 0.839, 0.938, 0.991
    };
    private static final double[] MAGMA_B = {
        0.014, 0.120, 0.263, 0.389, 0.449, 0.465, 0.449, 0.399,
        0.333, 0.268, 0.212, 0.180, 0.192, 0.284, 0.476, 0.750
    };

    static {
        // Pre-compute the 256-entry Magma LUT once at class load time.
        // Each entry is a packed 0xAARRGGBB integer (fully opaque).
        for (int idx = 0; idx < LUT_SIZE; idx++) {
            double t = idx / (double) (LUT_SIZE - 1);
            MAGMA_LUT[idx] = magmaArgb(t);
        }
    }

    public SpectrogramView() {
        super(400, 200);
        this.analysisStrategy = new STFTStrategy();
        widthProperty().addListener((obs, o, n) -> redraw());
        heightProperty().addListener((obs, o, n) -> redraw());
    }

    /**
     * Binds this Canvas to its parent Region's size.
     * @param parent the parent container
     */
    public void bindToParent(Region parent) {
        this.widthProperty().bind(parent.widthProperty());
        this.heightProperty().bind(parent.heightProperty());
    }

    public void setAnalysisStrategy(AnalysisStrategy strategy) {
        if (strategy != null) {
            this.analysisStrategy = strategy;
            redraw();
        }
    }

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
                    double[] leftSamples  = AudioIO.getChannel(signal, 0);
                    double[] rightSamples = AudioIO.getChannel(signal, 1);

                    AnalysisResult leftResult  = strategy.analyze(leftSamples, signal.getSampleRate());
                    AnalysisResult rightResult = strategy.analyze(rightSamples, signal.getSampleRate());

                    int imgW = (int) canvasW;
                    int imgH = (int) canvasH;
                    int halfH = imgH / 2;
                    int rightH = imgH - halfH;

                    // Render each channel into separate int[] buffers
                    int[] leftPixels  = renderAnalysisToBuffer(leftResult, imgW, halfH);
                    int[] rightPixels = renderAnalysisToBuffer(rightResult, imgW, rightH);

                    // Composite into a single image via bulk arraycopy
                    int[] composite = new int[imgW * imgH];
                    System.arraycopy(leftPixels, 0, composite, 0, imgW * halfH);
                    System.arraycopy(rightPixels, 0, composite, imgW * halfH, imgW * rightH);

                    WritableImage image = new WritableImage(imgW, imgH);
                    image.getPixelWriter().setPixels(
                            0, 0, imgW, imgH,
                            PixelFormat.getIntArgbInstance(),
                            composite, 0, imgW);
                    return image;
                } else {
                    double[] monoSamples = AudioIO.getChannel(signal, 0);
                    AnalysisResult result = strategy.analyze(monoSamples, signal.getSampleRate());

                    int imgW = (int) canvasW;
                    int imgH = (int) canvasH;
                    int[] pixels = renderAnalysisToBuffer(result, imgW, imgH);

                    WritableImage image = new WritableImage(imgW, imgH);
                    image.getPixelWriter().setPixels(
                            0, 0, imgW, imgH,
                            PixelFormat.getIntArgbInstance(),
                            pixels, 0, imgW);
                    return image;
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

    /**
     * Dispatches to the correct renderer and returns the raw ARGB pixel buffer.
     */
    private int[] renderAnalysisToBuffer(AnalysisResult result, int imgW, int imgH) {
        return switch (result.getType()) {
            case SPECTROGRAM -> renderSpectrogramBuffer(result, imgW, imgH);
            case SPECTRUM    -> renderSpectrumBuffer(result, imgW, imgH);
        };
    }

    // ═══════════════════════════════════════════════════════════════════
    //  SPECTROGRAM RASTERIZATION (zero Color objects)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Rasterizes a spectrogram into a flat {@code int[]} ARGB pixel buffer.
     * <p>
     * Uses the pre-computed {@link #MAGMA_LUT} for O(1) colour lookup —
     * no {@link Color} objects are created. The entire buffer is written
     * to the {@link WritableImage} via a single bulk
     * {@link PixelWriter#setPixels} call by the caller.
     * </p>
     */
    private int[] renderSpectrogramBuffer(AnalysisResult result, int imgW, int imgH) {
        double[][] spectrogramDb = result.getSpectrogram();
        int numFrames = spectrogramDb.length;
        int freqBins = result.getFreqBins();
        double globalMax = result.getMaxDb();
        double floor = globalMax - dynamicRangeDb;
        double range = globalMax - floor;
        double invRange = (range > 0) ? 1.0 / range : 0.0;

        int[] pixels = new int[imgW * imgH];

        for (int px = 0; px < imgW; px++) {
            int frame = (int) ((px / (double) imgW) * numFrames);
            if (frame >= numFrames) frame = numFrames - 1;

            double[] frameData = spectrogramDb[frame];

            for (int py = 0; py < imgH; py++) {
                int bin = (int) (((imgH - 1 - py) / (double) (imgH - 1)) * (freqBins - 1));
                if (bin >= freqBins) bin = freqBins - 1;

                double db = frameData[bin];
                double normalized = (db - floor) * invRange;

                // Clamp and map to LUT index
                int lutIdx;
                if (normalized <= 0.0) lutIdx = 0;
                else if (normalized >= 1.0) lutIdx = LUT_SIZE - 1;
                else lutIdx = (int) (normalized * (LUT_SIZE - 1));

                pixels[py * imgW + px] = MAGMA_LUT[lutIdx];
            }
        }

        return pixels;
    }

    /**
     * Rasterizes a 1-D spectrum bar chart into a flat ARGB pixel buffer.
     */
    private int[] renderSpectrumBuffer(AnalysisResult result, int imgW, int imgH) {
        double[] spectrumDb = result.getSpectrum();
        int freqBins = spectrumDb.length;
        double globalMax = result.getMaxDb();
        double floor = globalMax - dynamicRangeDb;
        double range = globalMax - floor;
        double invRange = (range > 0) ? 1.0 / range : 0.0;

        int bgColor = MAGMA_LUT[0];
        int[] pixels = new int[imgW * imgH];

        // Fill background
        java.util.Arrays.fill(pixels, bgColor);

        for (int px = 0; px < imgW; px++) {
            int bin = (int) ((px / (double) imgW) * freqBins);
            if (bin >= freqBins) bin = freqBins - 1;

            double db = spectrumDb[bin];
            double normalized = (db - floor) * invRange;
            if (normalized < 0.0) normalized = 0.0;
            else if (normalized > 1.0) normalized = 1.0;

            int barHeight = (int) (normalized * imgH);
            int barTop = imgH - barHeight;

            for (int py = barTop; py < imgH; py++) {
                double vertNorm = 1.0 - ((py - barTop) / (double) Math.max(1, barHeight));
                double colorVal = vertNorm * normalized;

                int lutIdx;
                if (colorVal <= 0.0) lutIdx = 0;
                else if (colorVal >= 1.0) lutIdx = LUT_SIZE - 1;
                else lutIdx = (int) (colorVal * (LUT_SIZE - 1));

                pixels[py * imgW + px] = MAGMA_LUT[lutIdx];
            }
        }

        return pixels;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  LUT COMPUTATION (static, runs once at class load)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Computes the packed ARGB integer for a normalized value {@code t ∈ [0,1]}
     * by interpolating the Magma colour map anchor points.
     * <p>
     * This is called only during static initialization to populate the LUT.
     * At runtime, the LUT is indexed directly — this method is never called
     * in hot loops.
     * </p>
     */
    private static int magmaArgb(double t) {
        t = Math.max(0.0, Math.min(1.0, t));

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

        double span = MAGMA_T[i + 1] - MAGMA_T[i];
        double frac = (span > 0) ? (t - MAGMA_T[i]) / span : 0.0;

        double r = MAGMA_R[i] + frac * (MAGMA_R[i + 1] - MAGMA_R[i]);
        double g = MAGMA_G[i] + frac * (MAGMA_G[i + 1] - MAGMA_G[i]);
        double b = MAGMA_B[i] + frac * (MAGMA_B[i + 1] - MAGMA_B[i]);

        int ri = (int) (Math.max(0, Math.min(1, r)) * 255 + 0.5);
        int gi = (int) (Math.max(0, Math.min(1, g)) * 255 + 0.5);
        int bi = (int) (Math.max(0, Math.min(1, b)) * 255 + 0.5);

        return 0xFF000000 | (ri << 16) | (gi << 8) | bi;
    }

    /**
     * Converts a LUT index back to a JavaFX {@link Color} for the
     * overlay legend (which uses GC drawing, not pixel buffers).
     */
    private static Color magmaColor(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        int lutIdx;
        if (t <= 0.0) lutIdx = 0;
        else if (t >= 1.0) lutIdx = LUT_SIZE - 1;
        else lutIdx = (int) (t * (LUT_SIZE - 1));

        int argb = MAGMA_LUT[lutIdx];
        double r = ((argb >> 16) & 0xFF) / 255.0;
        double g = ((argb >> 8) & 0xFF) / 255.0;
        double b = (argb & 0xFF) / 255.0;
        return Color.color(r, g, b);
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
            drawFrequencyLabels(gc, 0, halfH, nyquist);
            drawChannelBadge(gc, w, 0, "L", Color.web("#00e5a0"));
            drawFrequencyLabels(gc, halfH, halfH, nyquist);
            drawChannelBadge(gc, w, halfH, "R", Color.web("#e040fb"));
        } else {
            drawFrequencyLabels(gc, 0, h, nyquist);
        }

        drawColorScaleLegend(gc, w, h);
    }

    private void drawFrequencyLabels(GraphicsContext gc, double yOffset, double regionH,
                                     double nyquist) {
        gc.setFont(Font.font("Monospace", 9));
        gc.setFill(LABEL_COLOR);
        gc.fillText(String.format("%.0f Hz", nyquist), 4, yOffset + 14);
        gc.fillText(String.format("%.0f Hz", nyquist / 2), 4, yOffset + regionH / 2);
        gc.fillText("0 Hz", 4, yOffset + regionH - 4);
    }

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

    private void drawColorScaleLegend(GraphicsContext gc, double w, double h) {
        double barX = w - 18;
        double barY = h * 0.35;
        double barW = 10;
        double barH = h * 0.30;

        for (int py = 0; py < (int) barH; py++) {
            double t = 1.0 - (py / barH);
            Color c = magmaColor(t);
            gc.setFill(c);
            gc.fillRect(barX, barY + py, barW, 1);
        }

        gc.setStroke(Color.web("#2a3a5c"));
        gc.setLineWidth(0.5);
        gc.strokeRect(barX, barY, barW, barH);

        gc.setFont(Font.font("Monospace", 8));
        gc.setFill(LABEL_COLOR);
        gc.fillText("0 dB", barX - 28, barY + 4);
        gc.fillText(String.format("-%.0f", dynamicRangeDb), barX - 28, barY + barH + 4);
    }
}
