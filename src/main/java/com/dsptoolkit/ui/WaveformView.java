package com.dsptoolkit.ui;

import com.dsptoolkit.AudioSignal;
import com.dsptoolkit.AudioIO;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.paint.Color;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.paint.CycleMethod;
import javafx.scene.text.Font;
import javafx.scene.layout.Region;
import javafx.scene.SnapshotParameters;
import javafx.animation.AnimationTimer;

import java.util.function.BiConsumer;
import java.util.logging.Logger;

/**
 * Custom Canvas component for rendering time-domain waveforms with
 * multi-channel support, using Min-Max Decimation for accuracy at scale.
 *
 * <h2>Rendering Pipeline</h2>
 * <ol>
 *   <li>When {@link #draw(AudioSignal)} is called with a new signal, or when
 *       the canvas is resized, the waveform is rasterised into a
 *       {@link WritableImage} <em>render cache</em>.</li>
 *   <li>All subsequent calls to {@link #redraw()} (e.g. during a right-click
 *       drag to mark a noise region) blit the cached image in a single
 *       {@link GraphicsContext#drawImage} call and then paint only the
 *       lightweight overlay on top — no sample-scanning occurs.</li>
 * </ol>
 *
 * <h2>Min-Max Decimation</h2>
 * For each pixel column {@code x} the renderer finds the minimum and maximum
 * amplitude within the corresponding sample range
 * {@code [x * stepSize, (x+1) * stepSize)} and draws a single vertical line
 * between those two y-coordinates.  This preserves peak detail that a naive
 * "every Nth sample" approach would alias away.
 */
public class WaveformView extends Canvas {

    private static final Logger LOG = Logger.getLogger(WaveformView.class.getName());

    /**
     * Persistent offscreen canvas reused across cache rebuilds.
     * Avoids allocating a new GPU-backed Canvas object on every cache miss.
     */
    private Canvas offscreenCanvas;

    // ── Color palette ────────────────────────────────────────────────────────
    private static final Color BACKGROUND    = Color.web("#0d1117");
    private static final Color GRID_COLOR    = Color.web("#1c2333");
    private static final Color CENTER_LINE   = Color.web("#2a3a5c");
    private static final Color LABEL_COLOR   = Color.web("#6e7a91");
    private static final Color SEPARATOR     = Color.web("#3a4a6c");

    /** Gradient stops per channel (top → bottom). */
    private static final Color LEFT_TOP      = Color.web("#00e5a0");
    private static final Color LEFT_BOTTOM   = Color.web("#00b4d8");
    private static final Color RIGHT_TOP     = Color.web("#e040fb");
    private static final Color RIGHT_BOTTOM  = Color.web("#7c4dff");
    private static final Color MONO_TOP      = Color.web("#00e5a0");
    private static final Color MONO_BOTTOM   = Color.web("#00b4d8");

    // ── Noise-region selection colors ─────────────────────────────────────
    private static final Color SELECTION_FILL   = Color.web("#00e5a0", 0.12);
    private static final Color SELECTION_STROKE = Color.web("#00e5a0", 0.6);
    private static final Color SELECTION_TEXT   = Color.web("#00e5a0", 0.9);

    /** Minimum canvas dimension — guards against 0×0 texture allocation. */
    private static final double SAFE_MIN = 10.0;

    // ── State ─────────────────────────────────────────────────────────────
    private AudioSignal currentSignal;

    // ── Render cache ───────────────────────────────────────────────────────
    /**
     * Off-screen image containing the fully-rendered waveform (background +
     * grid + waveform + static labels).  {@code null} when the cache is stale
     * and must be rebuilt on the next redraw.
     */
    private WritableImage renderCache;

    /**
     * The canvas dimensions at the time the cache was last built.  Used to
     * detect resize events that invalidate the cache.
     */
    private double cacheWidth  = -1;
    private double cacheHeight = -1;

    /**
     * Identity token of the signal whose data is stored in the cache.  We use
     * {@link System#identityHashCode} so that a new {@code AudioSignal} object
     * (even with the same data) always triggers a cache rebuild, while
     * in-place mutations surfaced by the same object reference also trigger a
     * rebuild via {@link #invalidateCache()}.
     */
    private int cacheSignalId = -1;

    /**
     * Dirty flag set by resize listeners to request a deferred cache rebuild.
     * The {@link AnimationTimer} polls this flag at 60 FPS and triggers at
     * most one rebuild per frame, preventing the cascade of 30+ expensive
     * {@link #buildWaveformCache} calls during a single resize drag.
     */
    private volatile boolean resizeDirty = false;

    // ── Noise-region selection state ──────────────────────────────────────
    private boolean isDragging      = false;
    private double  dragStartX      = -1;
    private double  dragEndX        = -1;
    private double  selectionStartX = -1;
    private double  selectionEndX   = -1;
    private double  noiseRegionStartSec = -1;
    private double  noiseRegionEndSec   = -1;

    /** Callback fired when the user completes a noise-region selection. */
    private BiConsumer<Double, Double> onNoiseRegionSelected;

    // ─────────────────────────────────────────────────────────────────────
    //  Constructor
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Constructs a {@code WaveformView} with safe default dimensions.
     */
    public WaveformView() {
        super(400, 200);

        // Mark dirty on resize — the AnimationTimer will coalesce and rebuild.
        widthProperty().addListener((obs, o, n) -> {
            invalidateCache();
            resizeDirty = true;
        });
        heightProperty().addListener((obs, o, n) -> {
            invalidateCache();
            resizeDirty = true;
        });

        // ── Debounced rebuild: at most one cache rebuild per 16 ms frame ──
        AnimationTimer resizeTimer = new AnimationTimer() {
            private long lastUpdate = 0;
            @Override
            public void handle(long now) {
                if (resizeDirty && now - lastUpdate >= 16_000_000L) {
                    resizeDirty = false;
                    lastUpdate = now;
                    redraw();
                }
            }
        };
        resizeTimer.start();

        // Right-click drag → noise region selection.
        setOnMousePressed(this::handleMousePressed);
        setOnMouseDragged(this::handleMouseDragged);
        setOnMouseReleased(this::handleMouseReleased);
    }

    // ─────────────────────────────────────────────────────────────────────
    //  Public API
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Binds this Canvas to its parent Region's size.
     *
     * @param parent the parent container
     */
    public void bindToParent(Region parent) {
        this.widthProperty().bind(parent.widthProperty());
        this.heightProperty().bind(parent.heightProperty());
    }

    /**
     * Draws the waveform of the given audio signal onto this canvas.
     * <p>
     * If {@code signal} is a <em>different object</em> from the one currently
     * displayed, the render cache is invalidated so that the waveform is
     * re-rasterised on the next {@link #redraw()} call.
     * </p>
     *
     * @param signal the audio signal to visualise (may be {@code null} to clear)
     */
    public void draw(AudioSignal signal) {
        // Invalidate cache only when the signal reference changes.
        if (signal != this.currentSignal) {
            invalidateCache();
        }
        this.currentSignal = signal;
        clearNoiseSelection();
        redraw();
    }

    /**
     * Explicitly marks the render cache as stale.
     * <p>
     * Call this after in-place mutations of the current {@code AudioSignal}'s
     * sample data (e.g. after applying a filter) to force a full re-render on
     * the next frame.
     * </p>
     */
    public void invalidateCache() {
        renderCache   = null;
        cacheWidth    = -1;
        cacheHeight   = -1;
        cacheSignalId = -1;
    }

    // ─────────────────────────────────────────────────────────────────────
    //  Getters / setters for noise-region selection
    // ─────────────────────────────────────────────────────────────────────

    public void setOnNoiseRegionSelected(BiConsumer<Double, Double> callback) {
        this.onNoiseRegionSelected = callback;
    }

    public double getNoiseRegionStartSec() { return noiseRegionStartSec; }
    public double getNoiseRegionEndSec()   { return noiseRegionEndSec;   }

    public void clearNoiseSelection() {
        selectionStartX     = -1;
        selectionEndX       = -1;
        noiseRegionStartSec = -1;
        noiseRegionEndSec   = -1;
        isDragging          = false;
    }

    // ═════════════════════════════════════════════════════════════════════
    //  CORE RENDERING
    // ═════════════════════════════════════════════════════════════════════

    /**
     * Main render entry point called on every visual update.
     *
     * <p>Strategy:</p>
     * <ol>
     *   <li>If the render cache is valid, blit it directly.</li>
     *   <li>Otherwise, build the cache by rasterising the waveform into a
     *       {@link WritableImage}, then blit it.</li>
     *   <li>Paint the lightweight noise-selection overlay on top (never cached,
     *       because it changes every mouse-drag event).</li>
     * </ol>
     */
    private void redraw() {
        GraphicsContext gc = getGraphicsContext2D();
        double w = getWidth();
        double h = getHeight();

        if (w < SAFE_MIN || h < SAFE_MIN) return;

        // ── 1. Ensure cache is valid ────────────────────────────────────
        boolean cacheValid = renderCache != null
                && cacheWidth  == w
                && cacheHeight == h
                && currentSignal != null
                && cacheSignalId == System.identityHashCode(currentSignal);

        if (!cacheValid) {
            renderCache = buildWaveformCache((int) w, (int) h);
            cacheWidth    = w;
            cacheHeight   = h;
            cacheSignalId = (currentSignal != null)
                    ? System.identityHashCode(currentSignal)
                    : -1;
        }

        // ── 2. Blit the cached waveform image ───────────────────────────
        gc.drawImage(renderCache, 0, 0);

        // ── 3. Paint lightweight overlays (not cached) ──────────────────
        if (currentSignal != null && currentSignal.getSampleCount() > 0) {
            drawNoiseRegionOverlay(gc, w, h);
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    //  Cache builder — rasterises waveform into a WritableImage
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Rasterises the complete waveform (background, grid, waveform, labels)
     * into a new {@link WritableImage} of the given dimensions.
     *
     * <p><b>Performance notes:</b></p>
     * <ul>
     *   <li>The offscreen {@link Canvas} is reused across calls (allocated once
     *       per resize) to avoid repeated GPU texture allocation.</li>
     *   <li>{@link Canvas#snapshot} is <em>asynchronous</em> — it schedules a
     *       render job and returns a blank image immediately. We therefore use
     *       {@link SnapshotParameters} with {@code Platform.runLater} avoidance:
     *       the canvas is resized, drawn synchronously via its
     *       {@link GraphicsContext}, then snapshotted with
     *       {@code snapshot(params, img)} which IS synchronous when called from
     *       the JavaFX Application Thread with a pre-allocated target image.</li>
     *   <li>A {@link System#nanoTime()} guard logs any rebuild that exceeds 16 ms
     *       (one 60 Hz frame budget) so regressions are immediately visible.</li>
     * </ul>
     *
     * @param w canvas width  in pixels
     * @param h canvas height in pixels
     * @return the fully-rendered off-screen image
     */
    private WritableImage buildWaveformCache(int w, int h) {
        long t0 = System.nanoTime();

        // ── Reuse the offscreen canvas; only reallocate on size change ──
        if (offscreenCanvas == null
                || offscreenCanvas.getWidth()  != w
                || offscreenCanvas.getHeight() != h) {
            offscreenCanvas = new Canvas(w, h);
        }

        GraphicsContext gc = offscreenCanvas.getGraphicsContext2D();

        // ── Background ──────────────────────────────────────────────────
        gc.setFill(BACKGROUND);
        gc.fillRect(0, 0, w, h);

        if (currentSignal == null || currentSignal.getSampleCount() == 0) {
            drawPlaceholder(gc, w, h);
        } else {
            int channels = currentSignal.getChannels();

            if (channels >= 2) {
                // ── STEREO: split view ──────────────────────────────────
                double halfH = h / 2.0;
                double[] leftSamples  = AudioIO.getChannel(currentSignal, 0);
                double[] rightSamples = AudioIO.getChannel(currentSignal, 1);

                drawGrid(gc, w, 0,     halfH);
                drawMinMaxWaveform(gc, w, 0,     halfH, leftSamples,  LEFT_TOP,  LEFT_BOTTOM);
                drawChannelLabel(gc, w, 0,     halfH, "L", LEFT_TOP);

                gc.setStroke(SEPARATOR);
                gc.setLineWidth(1.5);
                gc.setLineDashes(6, 4);
                gc.strokeLine(0, halfH, w, halfH);
                gc.setLineDashes((double[]) null);

                drawGrid(gc, w, halfH, halfH);
                drawMinMaxWaveform(gc, w, halfH, halfH, rightSamples, RIGHT_TOP, RIGHT_BOTTOM);
                drawChannelLabel(gc, w, halfH, halfH, "R", RIGHT_TOP);
            } else {
                // ── MONO: full view ─────────────────────────────────────
                double[] monoSamples = AudioIO.getChannel(currentSignal, 0);
                drawGrid(gc, w, 0, h);
                drawMinMaxWaveform(gc, w, 0, h, monoSamples, MONO_TOP, MONO_BOTTOM);
            }

            drawOverlay(gc, w, h);
        }

        // ── Snapshot synchronously into a pre-allocated WritableImage ───
        // snapshot(SnapshotParameters, WritableImage) is synchronous on the
        // JavaFX Application Thread when the target image is pre-allocated.
        WritableImage img = new WritableImage(w, h);
        SnapshotParameters params = new SnapshotParameters();
        offscreenCanvas.snapshot(params, img);

        // ── Timing guard: warn if this rebuild took longer than one frame ─
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        if (elapsedMs > 16) {
            LOG.warning(String.format(
                    "[WaveformView] buildWaveformCache took %d ms (>16 ms frame budget)! "
                    + "w=%d h=%d signal=%s",
                    elapsedMs, w, h,
                    currentSignal != null ? currentSignal.toString() : "null"));
        }

        return img;
    }

    // ─────────────────────────────────────────────────────────────────────
    //  Min-Max Decimation waveform renderer
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Renders a channel's waveform using Min-Max Decimation.
     *
     * <p>For each pixel column {@code x} in {@code [0, canvasWidth)}:</p>
     * <ol>
     *   <li>Calculate {@code stepSize = frameCount / canvasWidth}.</li>
     *   <li>Map {@code x} → sample range {@code [x*stepSize, (x+1)*stepSize)}.</li>
     *   <li>Scan that range for the minimum and maximum amplitude values.</li>
     *   <li>Draw exactly <strong>one vertical line</strong> from
     *       {@code y(max)} to {@code y(min)}.</li>
     * </ol>
     *
     * <p>When the signal is sparse (fewer frames than pixels) the renderer falls
     * back to a connected polyline so thin signals are still visible.</p>
     *
     * @param gc        the graphics context of the offscreen canvas
     * @param w         canvas width  in pixels
     * @param yOffset   top y-coordinate of the channel's lane
     * @param regionH   height of the channel's lane in pixels
     * @param samples   de-interleaved per-channel sample array
     * @param colorTop  gradient colour at the top of the lane
     * @param colorBot  gradient colour at the bottom of the lane
     */
    private void drawMinMaxWaveform(GraphicsContext gc,
                                    double w, double yOffset, double regionH,
                                    double[] samples,
                                    Color colorTop, Color colorBot) {

        int   frameCount = samples.length;
        double centerY   = yOffset + regionH / 2.0;
        double ampScale  = (regionH / 2.0) * 0.9;

        // Gradient spanning the full channel lane
        LinearGradient gradient = new LinearGradient(
                0, yOffset, 0, yOffset + regionH, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, colorTop),
                new Stop(0.5, colorTop.interpolate(colorBot, 0.5)),
                new Stop(1.0, colorBot));
        gc.setStroke(gradient);

        // ── Calculate step size ────────────────────────────────────────
        double stepSize = (double) frameCount / w;   // samples per pixel column

        if (stepSize > 1.0) {
            // ── MIN-MAX DECIMATION ─────────────────────────────────────
            gc.setLineWidth(1.0);
            gc.setGlobalAlpha(0.85);

            int canvasW = (int) w;
            for (int x = 0; x < canvasW; x++) {
                int sStart = (int) (x * stepSize);
                int sEnd   = Math.min((int) ((x + 1) * stepSize), frameCount);

                if (sStart >= frameCount) break;

                // Scan sample range for min/max
                double minAmp = Double.MAX_VALUE;
                double maxAmp = -Double.MAX_VALUE;
                for (int i = sStart; i < sEnd; i++) {
                    double s = samples[i];
                    if (s < minAmp) minAmp = s;
                    if (s > maxAmp) maxAmp = s;
                }

                // Convert amplitude → canvas y-coordinates
                double yTop = centerY - maxAmp * ampScale;
                double yBot = centerY - minAmp * ampScale;

                // Guarantee at least 1 px tall so silent signals are visible
                if (yBot - yTop < 1.0) {
                    double mid = (yTop + yBot) / 2.0;
                    yTop = mid - 0.5;
                    yBot = mid + 0.5;
                }

                // One vertical line per pixel column
                gc.strokeLine(x, yTop, x, yBot);
            }

            gc.setGlobalAlpha(1.0);

        } else {
            // ── SPARSE SIGNAL: direct polyline ─────────────────────────
            // Fewer samples than pixels — connect them with a smooth line.
            gc.setLineWidth(1.5);
            gc.beginPath();

            for (int i = 0; i < frameCount; i++) {
                double x = (i / (double) frameCount) * w;
                double y = centerY - samples[i] * ampScale;
                if (i == 0) gc.moveTo(x, y);
                else        gc.lineTo(x, y);
            }
            gc.stroke();
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    //  Supporting drawing helpers
    // ─────────────────────────────────────────────────────────────────────

    private void drawGrid(GraphicsContext gc, double w, double yOffset, double regionH) {
        double centerY = yOffset + regionH / 2.0;

        gc.setStroke(GRID_COLOR);
        gc.setLineWidth(0.5);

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

    private void drawChannelLabel(GraphicsContext gc, double w,
                                  double yOffset, double regionH,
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

        gc.setFont(Font.font("Monospace", 9));
        gc.setFill(LABEL_COLOR);
        double centerY  = yOffset + regionH / 2.0;
        double ampScale = (regionH / 2.0) * 0.9;
        gc.fillText("+1.0", 4, centerY - ampScale + 10);
        gc.fillText(" 0.0", 4, centerY + 3);
        gc.fillText("-1.0", 4, centerY + ampScale);
    }

    private void drawOverlay(GraphicsContext gc, double w, double h) {
        gc.setFont(Font.font("Monospace", 11));
        gc.setFill(LABEL_COLOR);

        int    channels = currentSignal.getChannels();
        String mode     = channels >= 2 ? "STEREO" : "MONO";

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
        gc.fillText("No signal loaded — load a WAV or generate a test signal",
                w / 2 - 200, h / 2);
    }

    // ─────────────────────────────────────────────────────────────────────
    //  Noise-region overlay (painted directly onto main canvas, not cached)
    // ─────────────────────────────────────────────────────────────────────

    private void drawNoiseRegionOverlay(GraphicsContext gc, double w, double h) {
        if (selectionStartX < 0 || selectionEndX < 0) return;
        if (selectionEndX - selectionStartX < 2) return;

        double x       = selectionStartX;
        double regionW = selectionEndX - selectionStartX;

        gc.setFill(SELECTION_FILL);
        gc.fillRect(x, 0, regionW, h);

        gc.setStroke(SELECTION_STROKE);
        gc.setLineWidth(1.5);
        gc.setLineDashes(6, 4);
        gc.strokeRect(x, 0, regionW, h);
        gc.setLineDashes((double[]) null);

        gc.setLineWidth(1.0);
        gc.strokeLine(x,           0, x,           h);
        gc.strokeLine(x + regionW, 0, x + regionW, h);

        if (noiseRegionStartSec >= 0 && noiseRegionEndSec >= 0) {
            String label = String.format("NOISE: %.2fs – %.2fs",
                    noiseRegionStartSec, noiseRegionEndSec);
            gc.setFont(Font.font("Inter", 11));
            gc.setFill(SELECTION_TEXT);

            double labelX = x + 6;
            double labelY = h - 10;
            if (regionW < 120) labelX = x + regionW + 4;
            gc.fillText(label, labelX, labelY);
        }
    }

    // ═════════════════════════════════════════════════════════════════════
    //  MOUSE EVENT HANDLERS (noise-region selection)
    // ═════════════════════════════════════════════════════════════════════

    private void handleMousePressed(MouseEvent e) {
        if (e.getButton() != MouseButton.SECONDARY) return;
        if (currentSignal == null) return;

        isDragging  = true;
        dragStartX  = e.getX();
        dragEndX    = e.getX();
        e.consume();
    }

    private void handleMouseDragged(MouseEvent e) {
        if (!isDragging) return;
        if (e.getButton() != MouseButton.SECONDARY) return;

        dragEndX        = Math.max(0, Math.min(e.getX(), getWidth()));
        selectionStartX = Math.min(dragStartX, dragEndX);
        selectionEndX   = Math.max(dragStartX, dragEndX);
        redraw();   // cheap: blits cache + repaints overlay only
        e.consume();
    }

    private void handleMouseReleased(MouseEvent e) {
        if (!isDragging) return;
        if (e.getButton() != MouseButton.SECONDARY) return;

        isDragging      = false;
        dragEndX        = Math.max(0, Math.min(e.getX(), getWidth()));
        selectionStartX = Math.min(dragStartX, dragEndX);
        selectionEndX   = Math.max(dragStartX, dragEndX);

        if (Math.abs(selectionEndX - selectionStartX) < 5) {
            clearNoiseSelection();
            redraw();
            return;
        }

        noiseRegionStartSec = pixelToSeconds(selectionStartX);
        noiseRegionEndSec   = pixelToSeconds(selectionEndX);
        redraw();

        if (onNoiseRegionSelected != null) {
            onNoiseRegionSelected.accept(noiseRegionStartSec, noiseRegionEndSec);
        }
        e.consume();
    }

    // ─────────────────────────────────────────────────────────────────────
    //  Coordinate helpers
    // ─────────────────────────────────────────────────────────────────────

    private double pixelToSeconds(double px) {
        if (currentSignal == null) return 0;

        int    frameCount  = currentSignal.getFrameCount();
        double sampleRate  = currentSignal.getSampleRate();
        double w           = getWidth();

        double fractionOfView = px / w;
        int    frame          = (int) (fractionOfView * frameCount);
        frame = Math.max(0, Math.min(frame, frameCount - 1));

        return frame / sampleRate;
    }
}
