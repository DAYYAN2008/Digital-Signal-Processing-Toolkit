package com.dsptoolkit.ui;

import com.dsptoolkit.AudioSignal;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.paint.Color;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.paint.CycleMethod;
import javafx.scene.text.Font;
import javafx.scene.layout.Region;

import java.util.function.BiConsumer;

/**
 * Custom Canvas component for rendering time-domain waveforms with
 * multi-channel support.
 * <p>
 * This view is perfectly static and scales the full signal to fit its container width.
 * All horizontal scrolling, dragging, and animation loops have been removed.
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

    // ── Noise region selection colors ──
    private static final Color SELECTION_FILL   = Color.web("#00e5a0", 0.12);
    private static final Color SELECTION_STROKE = Color.web("#00e5a0", 0.6);
    private static final Color SELECTION_TEXT   = Color.web("#00e5a0", 0.9);

    /** Safe minimum canvas dimension to avoid 0×0 texture allocation. */
    private static final double SAFE_MIN = 10.0;

    private AudioSignal currentSignal;

    // ── Noise region selection state ──
    private boolean isDragging = false;
    private double dragStartX = -1;
    private double dragEndX = -1;
    private double selectionStartX = -1;
    private double selectionEndX = -1;
    private double noiseRegionStartSec = -1;
    private double noiseRegionEndSec = -1;

    /** Callback fired when the user completes a noise region selection. */
    private BiConsumer<Double, Double> onNoiseRegionSelected;

    /**
     * Constructs a WaveformView with safe default dimensions.
     */
    public WaveformView() {
        super(400, 200);
        
        // Redraw on size change
        widthProperty().addListener((obs, o, n) -> redraw());
        heightProperty().addListener((obs, o, n) -> redraw());

        // ── Right-click drag for noise region selection ──
        setOnMousePressed(this::handleMousePressed);
        setOnMouseDragged(this::handleMouseDragged);
        setOnMouseReleased(this::handleMouseReleased);
    }

    /**
     * Binds this Canvas to its parent Region's size.
     * @param parent the parent container
     */
    public void bindToParent(Region parent) {
        this.widthProperty().bind(parent.widthProperty());
        this.heightProperty().bind(parent.heightProperty());
    }

    /**
     * Draws the waveform of the given audio signal onto this canvas.
     *
     * @param signal the audio signal to visualize (may be {@code null} to clear)
     */
    public void draw(AudioSignal signal) {
        this.currentSignal = signal;
        clearNoiseSelection();
        redraw();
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

            double[] leftSamples  = AudioIO.getChannel(currentSignal, 0);
            double[] rightSamples = AudioIO.getChannel(currentSignal, 1);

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
            double[] monoSamples = AudioIO.getChannel(currentSignal, 0);
            drawChannelWaveform(gc, w, 0, h, monoSamples, MONO_TOP, MONO_BOTTOM);
        }

        drawNoiseRegionOverlay(gc, w, h);
        drawOverlay(gc, w, h);
    }

    private void drawGrid(GraphicsContext gc, double w, double yOffset, double regionH) {
        gc.setStroke(GRID_COLOR);
        gc.setLineWidth(0.5);

        double centerY = yOffset + regionH / 2.0;

        double[] amplitudes = {-0.75, -0.5, -0.25, 0.25, 0.5, 0.75};
        for (double amp : amplitudes) {
            double y = centerY - amp * (regionH / 2.0) * 0.9;
            gc.strokeLine(0, y, w, y);
        }

        gc.setStroke(CENTER_LINE);
        gc.setLineWidth(1.0);
        gc.strokeLine(0, centerY, w, centerY);

        gc.setStroke(GRID_COLOR);
        gc.setLineWidth(0.5);
        int timeDivisions = 10;
        for (int i = 1; i < timeDivisions; i++) {
            double x = (i / (double) timeDivisions) * w;
            gc.strokeLine(x, yOffset, x, yOffset + regionH);
        }
    }

    private void drawChannelWaveform(GraphicsContext gc, double w, double yOffset,
                                     double regionH, double[] samples,
                                     Color colorTop, Color colorBot) {
        int frameCount = samples.length;
        double framesPerPixel = frameCount / w;
        double centerY = yOffset + regionH / 2.0;
        double ampScale = (regionH / 2.0) * 0.9;

        LinearGradient gradient = new LinearGradient(
                0, yOffset, 0, yOffset + regionH, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, colorTop),
                new Stop(0.5, colorTop.interpolate(colorBot, 0.5)),
                new Stop(1.0, colorBot)
        );
        gc.setStroke(gradient);

        if (framesPerPixel > 1.0) {
            // ── Min/Max per-pixel-column rendering ──
            gc.setLineWidth(1.0);
            gc.setGlobalAlpha(0.85);

            for (int px = 0; px < (int) w; px++) {
                int sStart = (int) (px * framesPerPixel);
                int sEnd = (int) ((px + 1) * framesPerPixel);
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

            for (int i = 0; i < frameCount; i++) {
                // Calculation: double x = (i / (double) totalSamplesToDraw) * canvasWidth;
                double x = (i / (double) frameCount) * w;
                double sample = samples[i];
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

    private void drawChannelLabel(GraphicsContext gc, double w, double yOffset,
                                  double regionH, String label, Color color) {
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

        gc.setFont(Font.font("Monospace", 9));
        gc.setFill(LABEL_COLOR);
        double centerY = yOffset + regionH / 2.0;
        double ampScale = (regionH / 2.0) * 0.9;
        gc.fillText("+1.0", 4, centerY - ampScale + 10);
        gc.fillText(" 0.0", 4, centerY + 3);
        gc.fillText("-1.0", 4, centerY + ampScale);
    }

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

        gc.setFont(Font.font("Inter", 12));
        gc.setFill(Color.web("#4a5568"));
        gc.fillText("WAVEFORM", w - 90, h - 8);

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

    public void setOnNoiseRegionSelected(BiConsumer<Double, Double> callback) {
        this.onNoiseRegionSelected = callback;
    }

    public double getNoiseRegionStartSec() {
        return noiseRegionStartSec;
    }

    public double getNoiseRegionEndSec() {
        return noiseRegionEndSec;
    }

    public void clearNoiseSelection() {
        selectionStartX = -1;
        selectionEndX = -1;
        noiseRegionStartSec = -1;
        noiseRegionEndSec = -1;
        isDragging = false;
    }

    private void handleMousePressed(MouseEvent e) {
        if (e.getButton() != MouseButton.SECONDARY) return;
        if (currentSignal == null) return;

        isDragging = true;
        dragStartX = e.getX();
        dragEndX = e.getX();
        e.consume();
    }

    private void handleMouseDragged(MouseEvent e) {
        if (!isDragging) return;
        if (e.getButton() != MouseButton.SECONDARY) return;

        dragEndX = Math.max(0, Math.min(e.getX(), getWidth()));
        selectionStartX = Math.min(dragStartX, dragEndX);
        selectionEndX = Math.max(dragStartX, dragEndX);
        redraw();
        e.consume();
    }

    private void handleMouseReleased(MouseEvent e) {
        if (!isDragging) return;
        if (e.getButton() != MouseButton.SECONDARY) return;

        isDragging = false;
        dragEndX = Math.max(0, Math.min(e.getX(), getWidth()));

        selectionStartX = Math.min(dragStartX, dragEndX);
        selectionEndX = Math.max(dragStartX, dragEndX);

        if (Math.abs(selectionEndX - selectionStartX) < 5) {
            clearNoiseSelection();
            redraw();
            return;
        }

        noiseRegionStartSec = pixelToSeconds(selectionStartX);
        noiseRegionEndSec = pixelToSeconds(selectionEndX);

        redraw();

        if (onNoiseRegionSelected != null) {
            onNoiseRegionSelected.accept(noiseRegionStartSec, noiseRegionEndSec);
        }
        e.consume();
    }

    private double pixelToSeconds(double px) {
        if (currentSignal == null) return 0;

        int frameCount = currentSignal.getFrameCount();
        double sampleRate = currentSignal.getSampleRate();
        double w = getWidth();

        double fractionOfView = px / w;
        int frame = (int) (fractionOfView * frameCount);
        frame = Math.max(0, Math.min(frame, frameCount - 1));

        return frame / sampleRate;
    }

    private void drawNoiseRegionOverlay(GraphicsContext gc, double w, double h) {
        if (selectionStartX < 0 || selectionEndX < 0) return;
        if (selectionEndX - selectionStartX < 2) return;

        double x = selectionStartX;
        double regionW = selectionEndX - selectionStartX;

        gc.setFill(SELECTION_FILL);
        gc.fillRect(x, 0, regionW, h);

        gc.setStroke(SELECTION_STROKE);
        gc.setLineWidth(1.5);
        gc.setLineDashes(6, 4);
        gc.strokeRect(x, 0, regionW, h);
        gc.setLineDashes((double[]) null);

        gc.setLineWidth(1.0);
        gc.strokeLine(x, 0, x, h);
        gc.strokeLine(x + regionW, 0, x + regionW, h);

        if (noiseRegionStartSec >= 0 && noiseRegionEndSec >= 0) {
            String label = String.format("NOISE: %.2fs – %.2fs",
                    noiseRegionStartSec, noiseRegionEndSec);
            gc.setFont(Font.font("Inter", 11));
            gc.setFill(SELECTION_TEXT);

            double labelX = x + 6;
            double labelY = h - 10;
            if (regionW < 120) {
                labelX = x + regionW + 4;
            }
            gc.fillText(label, labelX, labelY);
        }
    }
}
