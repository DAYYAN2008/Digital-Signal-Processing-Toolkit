package com.dsptoolkit.ui;

import com.dsptoolkit.*;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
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
 * Wires the UI controls (slider, buttons) to the underlying DSP operations
 * (filtering, FFT) and manages view refreshes via the {@link SignalModel}
 * observer pattern. When the model's filtered signal changes, both
 * {@link WaveformView} and {@link SpectrogramView} are redrawn automatically.
 * </p>
 */
public class MainController {

    @FXML private StackPane waveformContainer;
    @FXML private StackPane spectrogramContainer;
    @FXML private Slider cutoffSlider;
    @FXML private Label cutoffLabel;
    @FXML private Button loadButton;
    @FXML private Button generateButton;
    @FXML private Button applyLmsButton;
    @FXML private Label statusLabel;
    @FXML private Slider zoomSlider;
    @FXML private Label zoomLabel;

    private WaveformView waveformView;
    private SpectrogramView spectrogramView;
    private final SignalModel model = new SignalModel();

    /**
     * Called by FXMLLoader after all @FXML fields are injected.
     * Sets up the canvas views, binds to the model, and wires event handlers.
     */
    @FXML
    public void initialize() {
        // Create canvas views with safe initial dimensions to prevent
        // the GPU from trying to allocate a 0×0 texture (which causes
        // NGCanvas RTTexture NullPointerException on some drivers).
        waveformView = new WaveformView();
        spectrogramView = new SpectrogramView();
        waveformView.setWidth(400);
        waveformView.setHeight(200);
        spectrogramView.setWidth(400);
        spectrogramView.setHeight(200);

        // Defer adding canvases until the container layout pass is complete
        Platform.runLater(() -> {
            waveformContainer.getChildren().add(waveformView);
            spectrogramContainer.getChildren().add(spectrogramView);

            // Now sync to actual container sizes
            double ww = waveformContainer.getWidth();
            double wh = waveformContainer.getHeight();
            if (ww > 10 && wh > 10) {
                waveformView.setWidth(ww);
                waveformView.setHeight(wh);
            }
            double sw = spectrogramContainer.getWidth();
            double sh = spectrogramContainer.getHeight();
            if (sw > 10 && sh > 10) {
                spectrogramView.setWidth(sw);
                spectrogramView.setHeight(sh);
            }
        });

        // Resize canvases when containers change size
        waveformContainer.widthProperty().addListener((obs, o, n) -> {
            if (n.doubleValue() > 10) waveformView.setWidth(n.doubleValue());
        });
        waveformContainer.heightProperty().addListener((obs, o, n) -> {
            if (n.doubleValue() > 10) waveformView.setHeight(n.doubleValue());
        });
        spectrogramContainer.widthProperty().addListener((obs, o, n) -> {
            if (n.doubleValue() > 10) spectrogramView.setWidth(n.doubleValue());
        });
        spectrogramContainer.heightProperty().addListener((obs, o, n) -> {
            if (n.doubleValue() > 10) spectrogramView.setHeight(n.doubleValue());
        });

        // === Observer: redraw when filtered signal changes ===
        model.filteredSignalProperty().addListener((obs, oldSig, newSig) -> {
            waveformView.draw(newSig);
            spectrogramView.draw(newSig);
            updateStatus(newSig);
        });

        // === Cutoff slider ===
        cutoffSlider.setMin(0.01);
        cutoffSlider.setMax(0.99);
        cutoffSlider.setValue(0.3);
        updateCutoffLabel(0.3);

        cutoffSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double cutoff = newVal.doubleValue();
            updateCutoffLabel(cutoff);
            applyFIRFilter(cutoff);
        });

        // === Zoom slider ===
        zoomSlider.setMin(1.0);
        zoomSlider.setMax(50.0);
        zoomSlider.setValue(1.0);
        updateZoomLabel(1.0);

        zoomSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            double zoom = newVal.doubleValue();
            updateZoomLabel(zoom);
            waveformView.setZoomLevel(zoom);
        });

        // === Button handlers ===
        loadButton.setOnAction(e -> loadWavFile());
        generateButton.setOnAction(e -> generateTestSignal());
        applyLmsButton.setOnAction(e -> applyLmsFilter());

        // Initial UI state
        statusLabel.setText("Ready — load a WAV file or generate a test signal.");
    }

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
                statusLabel.setText("Loaded: " + file.getName() + " — " + signal);
            } catch (IOException | UnsupportedAudioFileException ex) {
                statusLabel.setText("Error loading file: " + ex.getMessage());
            }
        }
    }

    /**
     * Generates a compound test signal for demonstration.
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
        statusLabel.setText("Generated: test signal (440+880+2200 Hz, 2.0 s)");
    }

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
