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
 * Custom Canvas component for rendering time-domain waveforms.
 * <p>
 * For large audio files, a <strong>min/max per-pixel-column</strong> strategy is
 * used: each horizontal pixel represents a range of samples, and only the minimum
 * and maximum values within that range are drawn as a vertical line. This produces
 * the characteristic "filled waveform" look used by professional DAWs and ensures
 * O(N) rendering regardless of zoom level.
 * </p>
 * <p>
 * For zoomed-in views where fewer than one sample maps to each pixel, individual
 * sample points are connected with line segments for full detail.
 * </p>
 */
public class WaveformView extends Canvas {

    private static final Color BACKGROUND = Color.web("#0d1117");
    private static final Color GRID_COLOR = Color.web("#1c2333");
    private static final Color CENTER_LINE = Color.web("#2a3a5c");
    private static final Color LABEL_COLOR = Color.web("#6e7a91");
    private static final Color WAVEFORM_TOP = Color.web("#00e5a0");
    private static final Color WAVEFORM_BOTTOM = Color.web("#00b4d8");

    private AudioSignal currentSignal;
    private double zoomLevel = 1.0;
    private double scrollOffset = 0.0;

    public WaveformView() {
        // Redraw on resize
        widthProperty().addListener((obs, o, n) -> redraw());
        heightProperty().addListener((obs, o, n) -> redraw());
    }

    /**
     * Draws the waveform of the given audio signal onto this canvas.
     * <p>
     * The signal's first channel is extracted from the interleaved data and
     * mapped to the canvas coordinate system. The Y-axis maps sample amplitude
     * [-1.0, 1.0] to the canvas height, with 0.0 at the vertical centre.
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

    private void redraw() {
        GraphicsContext gc = getGraphicsContext2D();
        double w = getWidth();
        double h = getHeight();

        if (w < 10 || h < 10) return;

        // Clear with background
        gc.setFill(BACKGROUND);
        gc.fillRect(0, 0, w, h);

        drawGrid(gc, w, h);

        if (currentSignal == null || currentSignal.getSampleCount() == 0) {
            drawPlaceholder(gc, w, h);
            return;
        }

        drawWaveform(gc, w, h);
        drawOverlay(gc, w, h);
    }

    private void drawGrid(GraphicsContext gc, double w, double h) {
        gc.setStroke(GRID_COLOR);
        gc.setLineWidth(0.5);

        // Horizontal grid lines at amplitude markers
        double[] amplitudes = {-0.75, -0.5, -0.25, 0.25, 0.5, 0.75};
        for (double amp : amplitudes) {
            double y = h / 2 - amp * (h / 2) * 0.9;
            gc.strokeLine(0, y, w, y);
        }

        // Centre line (0 amplitude)
        gc.setStroke(CENTER_LINE);
        gc.setLineWidth(1.0);
        gc.strokeLine(0, h / 2, w, h / 2);

        // Vertical grid lines (time divisions)
        gc.setStroke(GRID_COLOR);
        gc.setLineWidth(0.5);
        int timedivisions = 10;
        for (int i = 1; i < timedivisions; i++) {
            double x = (i / (double) timedivisions) * w;
            gc.strokeLine(x, 0, x, h);
        }
    }

    private void drawWaveform(GraphicsContext gc, double w, double h) {
        double[] samples = currentSignal.getSamples();
        int channels = currentSignal.getChannels();
        int frameCount = currentSignal.getFrameCount();

        // How many frames are visible given zoom
        int visibleFrames = (int) (frameCount / zoomLevel);
        int startFrame = (int) (scrollOffset * (frameCount - visibleFrames));
        startFrame = Math.max(0, Math.min(startFrame, frameCount - visibleFrames));
        if (visibleFrames <= 0) visibleFrames = frameCount;

        double framesPerPixel = visibleFrames / w;
        double halfH = h / 2.0;
        double ampScale = halfH * 0.9;

        // Gradient stroke for the waveform
        LinearGradient gradient = new LinearGradient(
                0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, WAVEFORM_TOP),
                new Stop(0.5, WAVEFORM_TOP.interpolate(WAVEFORM_BOTTOM, 0.5)),
                new Stop(1.0, WAVEFORM_BOTTOM)
        );
        gc.setStroke(gradient);

        if (framesPerPixel > 1.0) {
            // === Min/Max per-pixel-column rendering ===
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
                    double s = samples[i * channels]; // first channel
                    if (s < min) min = s;
                    if (s > max) max = s;
                }

                double yTop = halfH - max * ampScale;
                double yBot = halfH - min * ampScale;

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
            // === Direct sample-by-sample rendering ===
            gc.setLineWidth(1.5);
            gc.beginPath();

            for (int i = 0; i < visibleFrames && (startFrame + i) < frameCount; i++) {
                double x = (i / (double) visibleFrames) * w;
                double sample = samples[(startFrame + i) * channels];
                double y = halfH - sample * ampScale;

                if (i == 0) {
                    gc.moveTo(x, y);
                } else {
                    gc.lineTo(x, y);
                }
            }
            gc.stroke();
        }
    }

    private void drawOverlay(GraphicsContext gc, double w, double h) {
        // Signal info overlay (top-left)
        gc.setFont(Font.font("Monospace", 11));
        gc.setFill(LABEL_COLOR);

        String info = String.format("%.0f Hz | %d ch | %.2f s",
                currentSignal.getSampleRate(),
                currentSignal.getChannels(),
                currentSignal.getDuration());
        gc.fillText(info, 8, 16);

        // Amplitude labels
        gc.setFont(Font.font("Monospace", 9));
        double halfH = h / 2.0;
        gc.fillText("+1.0", 4, halfH - halfH * 0.9 + 10);
        gc.fillText(" 0.0", 4, halfH + 3);
        gc.fillText("-1.0", 4, halfH + halfH * 0.9);

        // Title
        gc.setFont(Font.font("Inter", 12));
        gc.setFill(Color.web("#4a5568"));
        gc.fillText("WAVEFORM", w - 90, 16);
    }

    private void drawPlaceholder(GraphicsContext gc, double w, double h) {
        gc.setFont(Font.font("Inter", 14));
        gc.setFill(Color.web("#3a4556"));
        gc.fillText("No signal loaded — load a WAV or generate a test signal", w / 2 - 200, h / 2);
    }
}
