package com.dsptoolkit.ui;

import com.dsptoolkit.*;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.layout.StackPane;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.File;
import java.io.IOException;

/**
 * MVC Controller for the DSP ToolKit main dashboard.
 * <p>
 * Wires the UI controls (slider, buttons, combo box) to the underlying DSP
 * operations (filtering, FFT) and manages view refreshes via the
 * {@link SignalModel} observer pattern.
 * </p>
 *
 * <h3>Strategy Pattern integration:</h3>
 * <p>
 * This controller acts as the <em>context</em> in the Strategy Pattern. It
 * holds a reference to the current {@link AnalysisStrategy} and passes it to
 * the {@link SpectrogramView}. When the user selects a different analysis mode
 * from the {@code ComboBox}, the strategy is swapped and the view re-renders.
 * </p>
 *
 * <h3>Multi-channel support:</h3>
 * <p>
 * The "Generate Stereo" button creates a 2-channel test signal with different
 * harmonic content in each channel, demonstrating the split-view rendering
 * in both {@link WaveformView} and {@link SpectrogramView}.
 * </p>
 */
public class MainController {

    // ── FXML-injected controls ──
    @FXML private StackPane waveformContainer;
    @FXML private StackPane spectrogramContainer;
    @FXML private Slider cutoffSlider;
    @FXML private Label cutoffLabel;
    @FXML private Button loadButton;
    @FXML private Button generateButton;
    @FXML private Button generateStereoButton;
    @FXML private Button applyLmsButton;
    @FXML private Label statusLabel;
    @FXML private Slider zoomSlider;
    @FXML private Label zoomLabel;
    @FXML private ComboBox<String> analysisComboBox;

    // ── Canvas views ──
    private WaveformView waveformView;
    private SpectrogramView spectrogramView;

    // ── Model & Strategy ──
    private final SignalModel model = new SignalModel();
    private AnalysisStrategy currentStrategy;

    /** Available analysis strategies. */
    private final AnalysisStrategy[] strategies = {
            new STFTStrategy(),
            new StandardFFTStrategy()
    };

    /**
     * Called by FXMLLoader after all @FXML fields are injected.
     * Sets up canvas views, binds to the model, wires event handlers,
     * and initializes the strategy combo box.
     */
    @FXML
    public void initialize() {
        // ── Create canvas views with safe dimensions ──
        // Non-zero initial size prevents NGCanvas RTTexture NullPointerException
        // on drivers that cannot allocate a 0×0 GPU texture.
        waveformView = new WaveformView();
        spectrogramView = new SpectrogramView();

        // Defer adding canvases until the container layout pass is complete
        Platform.runLater(() -> {
            waveformContainer.getChildren().add(waveformView);
            spectrogramContainer.getChildren().add(spectrogramView);

            // Sync to actual container sizes (with safe minimum)
            syncCanvasSize(waveformContainer, waveformView);
            syncCanvasSize(spectrogramContainer, spectrogramView);
        });

        // ── Resize canvases on container resize ──
        bindCanvasResize(waveformContainer, waveformView);
        bindCanvasResize(spectrogramContainer, spectrogramView);

        // ── Observer: redraw views when filtered signal changes ──
        model.filteredSignalProperty().addListener((obs, oldSig, newSig) -> {
            waveformView.draw(newSig);
            spectrogramView.draw(newSig);
            updateStatus(newSig);
        });

        // ── Cutoff slider ──
        cutoffSlider.setMin(0.01);
        cutoffSlider.setMax(0.99);
        cutoffSlider.setValue(0.3);
        updateCutoffLabel(0.3);

        cutoffSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double cutoff = newVal.doubleValue();
            updateCutoffLabel(cutoff);
            applyFIRFilter(cutoff);
        });

        // ── Zoom slider ──
        zoomSlider.setMin(1.0);
        zoomSlider.setMax(50.0);
        zoomSlider.setValue(1.0);
        updateZoomLabel(1.0);

        zoomSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double zoom = newVal.doubleValue();
            updateZoomLabel(zoom);
            waveformView.setZoomLevel(zoom);
        });

        // ── Analysis strategy ComboBox ──
        String[] strategyNames = new String[strategies.length];
        for (int i = 0; i < strategies.length; i++) {
            strategyNames[i] = strategies[i].getName();
        }
        analysisComboBox.setItems(FXCollections.observableArrayList(strategyNames));
        analysisComboBox.getSelectionModel().select(0);
        currentStrategy = strategies[0];
        spectrogramView.setAnalysisStrategy(currentStrategy);

        analysisComboBox.getSelectionModel().selectedIndexProperty().addListener(
                (obs, oldIdx, newIdx) -> {
                    int idx = newIdx.intValue();
                    if (idx >= 0 && idx < strategies.length) {
                        currentStrategy = strategies[idx];
                        spectrogramView.setAnalysisStrategy(currentStrategy);
                        statusLabel.setText("Analysis mode: " + currentStrategy.getName());

                        // Re-render with current signal
                        AudioSignal sig = model.getFilteredSignal();
                        if (sig != null) {
                            spectrogramView.draw(sig);
                        }
                    }
                });

        // ── Button handlers ──
        loadButton.setOnAction(e -> loadWavFile());
        generateButton.setOnAction(e -> generateTestSignal());
        generateStereoButton.setOnAction(e -> generateStereoTestSignal());
        applyLmsButton.setOnAction(e -> applyLmsFilter());

        // ── Initial UI state ──
        statusLabel.setText("Ready — load a WAV file or generate a test signal.");
    }

    // ═══════════════════════════════════════════════════════════════════
    //  CANVAS SIZE MANAGEMENT
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Syncs a canvas to its container's current size if both dimensions
     * are above the safe minimum (10px).
     */
    private void syncCanvasSize(StackPane container, Canvas canvas) {
        double w = container.getWidth();
        double h = container.getHeight();
        if (w > 10 && h > 10) {
            canvas.setWidth(w);
            canvas.setHeight(h);
        }
    }

    /**
     * Binds resize listeners with safe minimum guards.
     */
    private void bindCanvasResize(StackPane container, Canvas canvas) {
        container.widthProperty().addListener((obs, o, n) -> {
            if (n.doubleValue() > 10) canvas.setWidth(n.doubleValue());
        });
        container.heightProperty().addListener((obs, o, n) -> {
            if (n.doubleValue() > 10) canvas.setHeight(n.doubleValue());
        });
    }

    // ═══════════════════════════════════════════════════════════════════
    //  SIGNAL LOADING
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Opens a file chooser and loads a WAV file via {@link AudioIO}.
     */
    private void loadWavFile() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Open WAV File");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("WAV Audio", "*.wav")
        );

        Stage stage = (Stage) loadButton.getScene().getWindow();
        File file = chooser.showOpenDialog(stage);

        if (file != null) {
            try {
                statusLabel.setText("Loading: " + file.getName() + "...");
                AudioSignal signal = AudioIO.loadWav(file.getAbsolutePath());
                model.setOriginalSignal(signal);
                String mode = signal.getChannels() >= 2 ? "Stereo" : "Mono";
                statusLabel.setText("Loaded: " + file.getName()
                        + " [" + mode + "] — " + signal);
            } catch (IOException | UnsupportedAudioFileException ex) {
                statusLabel.setText("Error loading file: " + ex.getMessage());
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  TEST SIGNAL GENERATION
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Generates a compound mono test signal for demonstration.
     * <p>
     * Creates a 2-second mono signal at 44100 Hz containing:
     * <ul>
     *   <li>440 Hz sine wave (A4 note)</li>
     *   <li>880 Hz sine wave (with varying amplitude)</li>
     *   <li>2200 Hz sine wave (higher harmonic)</li>
     *   <li>Random noise component</li>
     * </ul>
     * </p>
     */
    private void generateTestSignal() {
        double sampleRate = 44100.0;
        double duration = 2.0;
        int numSamples = (int) (sampleRate * duration);
        double[] samples = new double[numSamples];

        for (int i = 0; i < numSamples; i++) {
            double t = i / sampleRate;

            // Fundamental (440 Hz)
            double s = 0.4 * Math.sin(2.0 * Math.PI * 440 * t);

            // Harmonic that sweeps in amplitude (880 Hz)
            double envelope = 0.5 * (1.0 + Math.sin(2.0 * Math.PI * 0.5 * t));
            s += 0.25 * envelope * Math.sin(2.0 * Math.PI * 880 * t);

            // Higher harmonic (2200 Hz)
            s += 0.15 * Math.sin(2.0 * Math.PI * 2200 * t);

            // Noise
            s += 0.05 * (Math.random() * 2.0 - 1.0);

            samples[i] = s;
        }

        AudioSignal signal = new AudioSignal(samples, sampleRate, 1);
        signal.normalize();
        model.setOriginalSignal(signal);
        statusLabel.setText("Generated: Mono test signal (440+880+2200 Hz, 2.0 s)");
    }

    /**
     * Generates a stereo test signal with different harmonic content in each
     * channel, demonstrating the split-view rendering.
     * <p>
     * <b>Left channel:</b> 440 Hz fundamental + 1320 Hz harmonic + noise.
     * <br>
     * <b>Right channel:</b> 880 Hz fundamental + frequency sweep (500→2000 Hz) + noise.
     * </p>
     */
    private void generateStereoTestSignal() {
        double sampleRate = 44100.0;
        double duration = 2.0;
        int framesPerChannel = (int) (sampleRate * duration);
        int totalSamples = framesPerChannel * 2; // stereo = 2 channels interleaved
        double[] samples = new double[totalSamples];

        for (int i = 0; i < framesPerChannel; i++) {
            double t = i / sampleRate;

            // Left channel: 440 Hz + 1320 Hz + noise
            double left = 0.4 * Math.sin(2.0 * Math.PI * 440 * t)
                    + 0.2 * Math.sin(2.0 * Math.PI * 1320 * t)
                    + 0.05 * (Math.random() * 2.0 - 1.0);

            // Right channel: 880 Hz + frequency sweep 500→2000 Hz + noise
            double sweepFreq = 500.0 + 1500.0 * (t / duration);
            double right = 0.35 * Math.sin(2.0 * Math.PI * 880 * t)
                    + 0.25 * Math.sin(2.0 * Math.PI * sweepFreq * t)
                    + 0.05 * (Math.random() * 2.0 - 1.0);

            // Interleaved layout: [L0, R0, L1, R1, ...]
            samples[i * 2]     = left;
            samples[i * 2 + 1] = right;
        }

        AudioSignal signal = new AudioSignal(samples, sampleRate, 2);
        signal.normalize();
        model.setOriginalSignal(signal);
        statusLabel.setText("Generated: Stereo test signal (L: 440+1320 Hz, R: 880+sweep Hz, 2.0 s)");
    }

    // ═══════════════════════════════════════════════════════════════════
    //  FILTER APPLICATION
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Applies an FIR low-pass filter at the given normalized cutoff
     * frequency to the original signal and updates the model.
     */
    private void applyFIRFilter(double normalizedCutoff) {
        AudioSignal original = model.getOriginalSignal();
        if (original == null) return;

        FIRLowPassFilter filter = new FIRLowPassFilter(51, normalizedCutoff);
        AudioSignal filtered = original.applyFilter(filter);
        model.setFilteredSignal(filtered);

        statusLabel.setText(String.format("FIR Low-Pass applied (cutoff: %.2f × Nyquist, 51 taps)", normalizedCutoff));
    }

    /**
     * Applies an LMS adaptive filter for noise reduction.
     * <p>
     * Uses the original signal as the desired reference and creates a
     * noisy version as input. The LMS filter adapts to cancel the noise,
     * producing a cleaned output.
     * </p>
     */
    private void applyLmsFilter() {
        AudioSignal original = model.getOriginalSignal();
        if (original == null) {
            statusLabel.setText("No signal loaded to apply LMS filter.");
            return;
        }

        statusLabel.setText("Applying LMS adaptive filter...");

        double[] cleanSamples = original.getSamples();

        // Create a noisy version (add white noise to simulate noise reference)
        double[] noisySamples = new double[cleanSamples.length];
        for (int i = 0; i < cleanSamples.length; i++) {
            noisySamples[i] = cleanSamples[i] + 0.2 * (Math.random() * 2.0 - 1.0);
        }

        // LMS: desired = noisy input, filter input = noise estimate
        // The error signal = cleaned output
        LMSAdaptiveFilter lmsFilter = new LMSAdaptiveFilter(32, 0.005, noisySamples);

        AudioSignal noisySignal = new AudioSignal(noisySamples, original.getSampleRate(), original.getChannels());
        AudioSignal filtered = noisySignal.applyFilter(lmsFilter);

        model.setFilteredSignal(filtered);
        statusLabel.setText("LMS adaptive filter applied (32 taps, μ=0.005)");
    }

    // ═══════════════════════════════════════════════════════════════════
    //  UI HELPERS
    // ═══════════════════════════════════════════════════════════════════

    private void updateCutoffLabel(double cutoff) {
        cutoffLabel.setText(String.format("Cutoff: %.2f", cutoff));
    }

    private void updateZoomLabel(double zoom) {
        zoomLabel.setText(String.format("Zoom: %.1fx", zoom));
    }

    private void updateStatus(AudioSignal signal) {
        if (signal == null) {
            statusLabel.setText("No signal.");
        }
    }
}
