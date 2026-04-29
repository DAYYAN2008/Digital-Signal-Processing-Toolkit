package com.dsptoolkit.ui;

import com.dsptoolkit.AudioSignal;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.paint.CycleMethod;
import javafx.scene.text.Font;

/**
 * Custom Canvas component for rendering time-domain waveforms with
 * multi-channel support.
 * <p>
 * <b>Mono signals</b> are drawn centred on the full canvas height.
 * <b>Stereo signals</b> are rendered in a "Split View" where the canvas
 * is vertically bisected: the <em>left channel</em> occupies the top half
 * and the <em>right channel</em> the bottom half, each with its own
 * centre line and amplitude labels.
 * </p>
 *
 * <h3>Rendering strategies:</h3>
 * <ul>
 *   <li><b>Min/max per-pixel-column</b> (zoomed out): Each horizontal pixel
 *       represents a range of samples. Only the min and max values within
 *       that range are drawn as a vertical line, producing the "filled
 *       waveform" look used by professional DAWs. Guarantees O(N) rendering
 *       regardless of zoom.</li>
 *   <li><b>Direct sample-by-sample</b> (zoomed in): Individual sample points
 *       are connected with line segments for full detail.</li>
 * </ul>
 *
 * <h3>Safe initialization:</h3>
 * <p>
 * The canvas is constructed with safe non-zero default dimensions (400×200)
 * to prevent the JavaFX GPU pipeline from attempting to allocate a 0×0
 * texture, which causes a {@code NullPointerException} in
 * {@code NGCanvas.RTTexture} on some graphics drivers.
 * </p>
 */
public class WaveformView extends Canvas {

    // ── Color palette ──
    private static final Color BACKGROUND    = Color.web("#0d1117");
    private static final Color GRID_COLOR    = Color.web("#1c2333");
    private static final Color CENTER_LINE   = Color.web("#2a3a5c");
    private static final Color LABEL_COLOR   = Color.web("#6e7a91");
    private static final Color SEPARATOR     = Color.web("#3a4a6c");

    // Gradient colors per channel
    private static final Color LEFT_TOP      = Color.web("#00e5a0");
    private static final Color LEFT_BOTTOM   = Color.web("#00b4d8");
    private static final Color RIGHT_TOP     = Color.web("#e040fb");
    private static final Color RIGHT_BOTTOM  = Color.web("#7c4dff");
    private static final Color MONO_TOP      = Color.web("#00e5a0");
    private static final Color MONO_BOTTOM   = Color.web("#00b4d8");

    /** Safe minimum canvas dimension to avoid 0×0 texture allocation. */
    private static final double SAFE_MIN = 10.0;

    private AudioSignal currentSignal;
    private double zoomLevel = 1.0;
    private double scrollOffset = 0.0;

    /**
     * Constructs a WaveformView with safe default dimensions.
     */
    public WaveformView() {
        super(400, 200);
        widthProperty().addListener((obs, o, n) -> redraw());
        heightProperty().addListener((obs, o, n) -> redraw());
    }

    /**
     * Draws the waveform of the given audio signal onto this canvas.
     * <p>
     * Automatically selects mono or split-view rendering based on the
     * signal's channel count.
     * </p>
     *
     * @param signal the audio signal to visualize (may be {@code null} to clear)
     */
    public void draw(AudioSignal signal) {
        this.currentSignal = signal;
        redraw();
    }

    /**
     * Sets the zoom level for horizontal scaling.
     *
     * @param zoom zoom factor (1.0 = fit entire signal, &gt;1.0 = zoomed in)
     */
    public void setZoomLevel(double zoom) {
        this.zoomLevel = Math.max(0.1, zoom);
        redraw();
    }

    public double getZoomLevel() {
        return zoomLevel;
    }

    public void setScrollOffset(double offset) {
        this.scrollOffset = Math.max(0, offset);
        redraw();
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

    // ═══════════════════════════════════════════════════════════════════
    //  CORE RENDERING
    // ═══════════════════════════════════════════════════════════════════

    private void redraw() {
        GraphicsContext gc = getGraphicsContext2D();
        double w = getWidth();
        double h = getHeight();

        if (w < SAFE_MIN || h < SAFE_MIN) return;

        // Clear with background
        gc.setFill(BACKGROUND);
        gc.fillRect(0, 0, w, h);

        if (currentSignal == null || currentSignal.getSampleCount() == 0) {
            drawPlaceholder(gc, w, h);
            return;
        }

        int channels = currentSignal.getChannels();

        if (channels >= 2) {
            // ── STEREO: Split View ──
            double halfH = h / 2.0;

            double[] leftSamples  = extractChannel(currentSignal, 0);
            double[] rightSamples = extractChannel(currentSignal, 1);

            // Top half: Left channel
            drawGrid(gc, w, 0, halfH);
            drawChannelWaveform(gc, w, 0, halfH, leftSamples, LEFT_TOP, LEFT_BOTTOM);
            drawChannelLabel(gc, w, 0, halfH, "L", LEFT_TOP);

            // Separator line
            gc.setStroke(SEPARATOR);
            gc.setLineWidth(1.5);
            gc.setLineDashes(6, 4);
            gc.strokeLine(0, halfH, w, halfH);
            gc.setLineDashes((double[]) null);

            // Bottom half: Right channel
            drawGrid(gc, w, halfH, halfH);
            drawChannelWaveform(gc, w, halfH, halfH, rightSamples, RIGHT_TOP, RIGHT_BOTTOM);
            drawChannelLabel(gc, w, halfH, halfH, "R", RIGHT_TOP);
        } else {
            // ── MONO: Full View ──
            drawGrid(gc, w, 0, h);
            double[] monoSamples = extractChannel(currentSignal, 0);
            drawChannelWaveform(gc, w, 0, h, monoSamples, MONO_TOP, MONO_BOTTOM);
        }

        drawOverlay(gc, w, h);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  CHANNEL EXTRACTION
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Extracts a single channel from the interleaved sample data.
     *
     * @param signal  the audio signal
     * @param channel the channel index (0 = left, 1 = right)
     * @return the de-interleaved channel samples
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
    //  GRID DRAWING (per region)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Draws grid lines within a vertical region.
     *
     * @param gc      the graphics context
     * @param w       canvas width
     * @param yOffset vertical offset for this region
     * @param regionH height of this region
     */
    private void drawGrid(GraphicsContext gc, double w, double yOffset, double regionH) {
        gc.setStroke(GRID_COLOR);
        gc.setLineWidth(0.5);

        double centerY = yOffset + regionH / 2.0;

        // Horizontal amplitude grid lines
        double[] amplitudes = {-0.75, -0.5, -0.25, 0.25, 0.5, 0.75};
        for (double amp : amplitudes) {
            double y = centerY - amp * (regionH / 2.0) * 0.9;
            gc.strokeLine(0, y, w, y);
        }

        // Centre line (0 amplitude)
        gc.setStroke(CENTER_LINE);
        gc.setLineWidth(1.0);
        gc.strokeLine(0, centerY, w, centerY);

        // Vertical time divisions
        gc.setStroke(GRID_COLOR);
        gc.setLineWidth(0.5);
        int timeDivisions = 10;
        for (int i = 1; i < timeDivisions; i++) {
            double x = (i / (double) timeDivisions) * w;
            gc.strokeLine(x, yOffset, x, yOffset + regionH);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  WAVEFORM DRAWING (per channel)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Draws a single channel's waveform within the specified vertical region.
     * <p>
     * Uses <b>min/max per-pixel-column</b> decimation when the signal is
     * zoomed out (more than one sample per pixel), and direct sample-by-sample
     * line rendering when zoomed in.
     * </p>
     *
     * @param gc        the graphics context
     * @param w         canvas width
     * @param yOffset   vertical offset for this region
     * @param regionH   height of this region
     * @param samples   the mono channel samples
     * @param colorTop  gradient top color
     * @param colorBot  gradient bottom color
     */
    private void drawChannelWaveform(GraphicsContext gc, double w, double yOffset,
                                     double regionH, double[] samples,
                                     Color colorTop, Color colorBot) {
        int frameCount = samples.length;

        // Visible frame range considering zoom
        int visibleFrames = (int) (frameCount / zoomLevel);
        if (visibleFrames <= 0) visibleFrames = frameCount;
        int startFrame = (int) (scrollOffset * (frameCount - visibleFrames));
        startFrame = Math.max(0, Math.min(startFrame, frameCount - visibleFrames));

        double framesPerPixel = visibleFrames / w;
        double centerY = yOffset + regionH / 2.0;
        double ampScale = (regionH / 2.0) * 0.9;

        // Gradient stroke
        LinearGradient gradient = new LinearGradient(
                0, yOffset, 0, yOffset + regionH, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, colorTop),
                new Stop(0.5, colorTop.interpolate(colorBot, 0.5)),
                new Stop(1.0, colorBot)
        );
        gc.setStroke(gradient);

        if (framesPerPixel > 1.0) {
            // ── Min/Max per-pixel-column rendering (O(N)) ──
            gc.setLineWidth(1.0);
            gc.setGlobalAlpha(0.85);

            for (int px = 0; px < (int) w; px++) {
                int sStart = startFrame + (int) (px * framesPerPixel);
                int sEnd = startFrame + (int) ((px + 1) * framesPerPixel);
                sEnd = Math.min(sEnd, frameCount);

                if (sStart >= frameCount) break;

                double min = Double.MAX_VALUE;
                double max = -Double.MAX_VALUE;
                for (int i = sStart; i < sEnd; i++) {
                    double s = samples[i];
                    if (s < min) min = s;
                    if (s > max) max = s;
                }

                double yTop = centerY - max * ampScale;
                double yBot = centerY - min * ampScale;

                // Ensure at least 1px line for thin signals
                if (yBot - yTop < 1.0) {
                    double mid = (yTop + yBot) / 2.0;
                    yTop = mid - 0.5;
                    yBot = mid + 0.5;
                }

                gc.strokeLine(px, yTop, px, yBot);
            }

            gc.setGlobalAlpha(1.0);
        } else {
            // ── Direct sample-by-sample rendering ──
            gc.setLineWidth(1.5);
            gc.beginPath();

            for (int i = 0; i < visibleFrames && (startFrame + i) < frameCount; i++) {
                double x = (i / (double) visibleFrames) * w;
                double sample = samples[startFrame + i];
                double y = centerY - sample * ampScale;

                if (i == 0) {
                    gc.moveTo(x, y);
                } else {
                    gc.lineTo(x, y);
                }
            }
            gc.stroke();
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  CHANNEL LABEL
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Draws a channel badge label (e.g. "L" or "R") in the top-right corner
     * of a channel region.
     */
    private void drawChannelLabel(GraphicsContext gc, double w, double yOffset,
                                  double regionH, String label, Color color) {
        // Channel badge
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

        // Amplitude labels for this region
        gc.setFont(Font.font("Monospace", 9));
        gc.setFill(LABEL_COLOR);
        double centerY = yOffset + regionH / 2.0;
        double ampScale = (regionH / 2.0) * 0.9;
        gc.fillText("+1.0", 4, centerY - ampScale + 10);
        gc.fillText(" 0.0", 4, centerY + 3);
        gc.fillText("-1.0", 4, centerY + ampScale);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  OVERLAY & PLACEHOLDER
    // ═══════════════════════════════════════════════════════════════════

    private void drawOverlay(GraphicsContext gc, double w, double h) {
        gc.setFont(Font.font("Monospace", 11));
        gc.setFill(LABEL_COLOR);

        int channels = currentSignal.getChannels();
        String mode = channels >= 2 ? "STEREO" : "MONO";

        String info = String.format("%.0f Hz | %s | %.2f s",
                currentSignal.getSampleRate(),
                mode,
                currentSignal.getDuration());
        gc.fillText(info, 8, 16);

        // Title
        gc.setFont(Font.font("Inter", 12));
        gc.setFill(Color.web("#4a5568"));
        gc.fillText("WAVEFORM", w - 90, h - 8);

        // Mono amplitude labels (stereo labels drawn in drawChannelLabel)
        if (channels < 2) {
            gc.setFont(Font.font("Monospace", 9));
            gc.setFill(LABEL_COLOR);
            double halfH = h / 2.0;
            gc.fillText("+1.0", 4, halfH - halfH * 0.9 + 10);
            gc.fillText(" 0.0", 4, halfH + 3);
            gc.fillText("-1.0", 4, halfH + halfH * 0.9);
        }
    }

    private void drawPlaceholder(GraphicsContext gc, double w, double h) {
        gc.setFont(Font.font("Inter", 14));
        gc.setFill(Color.web("#3a4556"));
        gc.fillText("No signal loaded — load a WAV or generate a test signal", w / 2 - 200, h / 2);
    }
}
