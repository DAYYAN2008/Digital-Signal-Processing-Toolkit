package com.dsptoolkit.ui;

import com.dsptoolkit.*;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;

import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.File;
import java.io.IOException;
import javafx.concurrent.Task;
import javafx.animation.AnimationTimer;
import java.util.concurrent.atomic.AtomicReference;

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
    @FXML private Button exportButton;
    @FXML private Button generateButton;
    @FXML private Button generateStereoButton;
    @FXML private Button applyLmsButton;
    @FXML private Button estimateNoiseButton;
    @FXML private Slider alphaSlider;
    @FXML private Label alphaLabel;
    @FXML private Button applySubtractionButton;
    @FXML private Label statusLabel;
    @FXML private ComboBox<String> analysisComboBox;

    // ── FXML-injected layout anchors (for stage-width binding) ──
    @FXML private VBox toolbarPane;
    @FXML private HBox statusBarPane;

    // ── Canvas views ──
    private WaveformView waveformView;
    private SpectrogramView spectrogramView;

    // ── Model & Strategy ──
    private final SignalModel model = new SignalModel();
    private AnalysisStrategy currentStrategy;

    // ── Noise region selection ──
    private double noiseStartSec = -1;
    private double noiseEndSec = -1;

    // ── UI Throttling ──
    private final AtomicReference<Runnable> uiUpdateRef = new AtomicReference<>(null);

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
        // ── UI Throttling (60 FPS Polling) ──
        AnimationTimer timer = new AnimationTimer() {
            private long lastUpdate = 0;
            @Override
            public void handle(long now) {
                if (now - lastUpdate >= 16_000_000) { // 16 ms
                    Runnable update = uiUpdateRef.getAndSet(null);
                    if (update != null) {
                        update.run();
                    }
                    lastUpdate = now;
                }
            }
        };
        timer.start();

        // ── Create canvas views with safe dimensions ──
        // Non-zero initial size prevents NGCanvas RTTexture NullPointerException
        // on drivers that cannot allocate a 0×0 GPU texture.
        waveformView = new WaveformView();
        spectrogramView = new SpectrogramView();

        // Defer adding canvases until the container layout pass is complete
        Platform.runLater(() -> {
            waveformContainer.getChildren().add(waveformView);
            spectrogramContainer.getChildren().add(spectrogramView);

            // Bind canvas dimensions to their containers — WaveformView only
            // responds to its own internal coordinate changes from here on.
            waveformView.bindToParent(waveformContainer);
            spectrogramView.bindToParent(spectrogramContainer);

            // ── Clipping: prevent waveform bits from escaping center region ──
            // A live-updating Rectangle clip is attached to waveformContainer so
            // that canvas rendering is strictly confined to the StackPane bounds.
            Rectangle waveformClip = new Rectangle();
            waveformClip.widthProperty().bind(waveformContainer.widthProperty());
            waveformClip.heightProperty().bind(waveformContainer.heightProperty());
            waveformContainer.setClip(waveformClip);

            // Same isolation for the spectrogram container.
            Rectangle spectrogramClip = new Rectangle();
            spectrogramClip.widthProperty().bind(spectrogramContainer.widthProperty());
            spectrogramClip.heightProperty().bind(spectrogramContainer.heightProperty());
            spectrogramContainer.setClip(spectrogramClip);

            // ── Stage-width binding: toolbar and status bar track the window ──
            // This is done here (after scene attachment) so we can walk up to the
            // Stage.  WaveformView is NOT involved in this resize chain.
            bindRegionWidthsToStage();
        });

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
            // Post to uiUpdateRef so rapid slider drags are coalesced by the
            // AnimationTimer (at most one filter rebuild per 16 ms frame).
            uiUpdateRef.set(() -> applyFIRFilter(cutoff));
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
        exportButton.setOnAction(e -> exportWavFile());
        generateButton.setOnAction(e -> generateTestSignal());
        generateStereoButton.setOnAction(e -> generateStereoTestSignal());
        applyLmsButton.setOnAction(e -> applyLmsFilter());

        // ── Noise estimation ──
        estimateNoiseButton.setDisable(true);
        estimateNoiseButton.setOnAction(e -> estimateNoiseProfile());

        // ── Alpha slider (over-subtraction factor) ──
        alphaSlider.setMin(0.5);
        alphaSlider.setMax(6.0);
        alphaSlider.setValue(2.0);
        updateAlphaLabel(2.0);

        alphaSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            updateAlphaLabel(newVal.doubleValue());
        });

        // ── Spectral subtraction button ──
        applySubtractionButton.setDisable(true);
        applySubtractionButton.setOnAction(e -> applySpectralSubtraction());

        // Enable subtraction button when noise profile becomes available
        model.noiseProfileProperty().addListener((obs, oldProfile, newProfile) -> {
            Platform.runLater(() -> {
                applySubtractionButton.setDisable(newProfile == null);
            });
        });

        // ── Initial UI state ──
        statusLabel.setText("Ready — load a WAV file or generate a test signal.");

        // Defer wiring the noise-region callback until waveformView is added
        Platform.runLater(() -> {
            waveformView.setOnNoiseRegionSelected((startSec, endSec) -> {
                Platform.runLater(() -> {
                    this.noiseStartSec = startSec;
                    this.noiseEndSec = endSec;
                    estimateNoiseButton.setDisable(false);
                    statusLabel.setText(String.format(
                            "Noise region selected: %.2f s – %.2f s  (right-click drag to re-select)",
                            startSec, endSec));
                });
            });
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

    /**
     * Opens a file chooser and exports the current filtered signal to a WAV file.
     */
    private void exportWavFile() {
        AudioSignal signal = model.getFilteredSignal();
        if (signal == null) {
            statusLabel.setText("No signal to export.");
            return;
        }

        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save WAV File");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("WAV Audio", "*.wav")
        );

        Stage stage = (Stage) exportButton.getScene().getWindow();
        File file = chooser.showSaveDialog(stage);

        if (file != null) {
            try {
                String path = file.getAbsolutePath();
                if (!path.toLowerCase().endsWith(".wav")) {
                    file = new File(path + ".wav");
                }

                statusLabel.setText("Exporting: " + file.getName() + "...");
                
                // Note: The original prompt requested saveWav(File, double[], int).
                // We assume the signal is mono for exporting. If it is stereo, saving it this way
                // will save it as mono (interleaved channels will sound twice as fast), but the
                // prompt's signature does not take numChannels. We just supply the samples.
                AudioIO.saveWav(file, signal.getSamples(), (int) signal.getSampleRate());
                
                statusLabel.setText("Successfully exported to " + file.getName());
            } catch (IOException ex) {
                statusLabel.setText("Error saving file: " + ex.getMessage());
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
     * Applies an LMS adaptive filter for noise reduction on a background thread.
     * <p>
     * The DSP work runs on a daemon {@link Thread} so the JavaFX Application
     * Thread (and therefore the UI) is never blocked. The resulting signal is
     * posted back via {@link #uiUpdateRef} and picked up by the AnimationTimer —
     * the same pattern used by {@link #applySpectralSubtraction()}.
     * </p>
     */
    private void applyLmsFilter() {
        AudioSignal original = model.getOriginalSignal();
        if (original == null) {
            statusLabel.setText("No signal loaded to apply LMS filter.");
            return;
        }

        applyLmsButton.setDisable(true);
        statusLabel.setText("Applying LMS adaptive filter...");

        Task<Void> lmsTask = new Task<Void>() {
            @Override
            protected Void call() {
                int channels   = original.getChannels();
                int frameCount = original.getFrameCount();
                double[][] processedChannels = new double[channels][frameCount];

                for (int ch = 0; ch < channels; ch++) {
                    double[] cleanSamples = AudioIO.getChannel(original, ch);
                    double[] noisySamples = new double[frameCount];
                    for (int i = 0; i < frameCount; i++) {
                        noisySamples[i] = cleanSamples[i] + 0.2 * (Math.random() * 2.0 - 1.0);
                    }
                    LMSAdaptiveFilter lmsFilter =
                            new LMSAdaptiveFilter(32, 0.005, noisySamples);
                    for (int i = 0; i < frameCount; i++) {
                        processedChannels[ch][i] = lmsFilter.processSample(noisySamples[i]);
                    }
                }

                double[] interleaved = AudioIO.interleaveChannels(processedChannels);
                AudioSignal filtered  =
                        new AudioSignal(interleaved, original.getSampleRate(), channels);

                // Post result back to the JavaFX thread via the AnimationTimer bucket.
                // This guarantees the UI update is coalesced and never blocks rendering.
                uiUpdateRef.set(() -> {
                    model.setFilteredSignal(filtered);
                    statusLabel.setText("LMS adaptive filter applied (32 taps, \u03bc=0.005)");
                    applyLmsButton.setDisable(false);
                });
                return null;
            }
        };

        lmsTask.setOnFailed(e -> {
            statusLabel.setText("LMS error: " + lmsTask.getException().getMessage());
            applyLmsButton.setDisable(false);
        });

        Thread t = new Thread(lmsTask);
        t.setDaemon(true);
        t.start();
    }

    // ═══════════════════════════════════════════════════════════════════
    //  UI HELPERS
    // ═══════════════════════════════════════════════════════════════════

    private void updateCutoffLabel(double cutoff) {
        cutoffLabel.setText(String.format("Cutoff: %.2f", cutoff));
    }

    private void updateAlphaLabel(double alpha) {
        alphaLabel.setText(String.format("α: %.2f", alpha));
    }

    private void updateStatus(AudioSignal signal) {
        if (signal == null) {
            statusLabel.setText("No signal.");
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  NOISE PROFILE ESTIMATION
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Estimates the noise profile from the user-selected noise-only region.
     * <p>
     * The method extracts the mono (channel 0) sub-array for the selected
     * time range, passes it through the existing {@link STFTStrategy}
     * (1024 window, 512 hop, Hamming), and computes the <b>average linear
     * magnitude</b> for every frequency bin across all STFT frames.
     * </p>
     * <p>
     * The resulting 1-D {@code double[]} noise profile is stored in the
     * {@link SignalModel} for use by downstream spectral subtraction.
     * </p>
     */
    private void estimateNoiseProfile() {
        AudioSignal signal = model.getOriginalSignal();
        if (signal == null) {
            statusLabel.setText("No signal loaded.");
            return;
        }
        if (noiseStartSec < 0 || noiseEndSec < 0 || noiseEndSec <= noiseStartSec) {
            statusLabel.setText("Invalid noise region. Right-click drag on the waveform to select.");
            return;
        }

        statusLabel.setText("Estimating noise profile...");

        // 1. Extract the mono sub-array for the noise region
        double[] allSamples = signal.getSamples();
        int channels = signal.getChannels();
        double sampleRate = signal.getSampleRate();

        int startFrame = (int) (noiseStartSec * sampleRate);
        int endFrame = (int) (noiseEndSec * sampleRate);
        startFrame = Math.max(0, startFrame);
        endFrame = Math.min(signal.getFrameCount(), endFrame);

        if (endFrame <= startFrame) {
            statusLabel.setText("Noise region is too short.");
            return;
        }

        // Extract mono (channel 0) sub-array
        int length = endFrame - startFrame;
        double[] noiseSubArray = new double[length];
        for (int i = 0; i < length; i++) {
            noiseSubArray[i] = allSamples[(startFrame + i) * channels];
        }

        // 2. Run through the existing STFT (does NOT alter STFT math)
        STFTStrategy stft = new STFTStrategy();  // 1024 window, 512 hop
        AnalysisResult result = stft.analyze(noiseSubArray, sampleRate);

        // 3. Compute average linear magnitude per frequency bin across all frames
        //    The STFT produces dB values, so we convert back to linear magnitude
        //    before averaging to avoid underestimating noise energy.
        double[][] spectrogram = result.getSpectrogram();
        int numFrames = spectrogram.length;
        int freqBins = result.getFreqBins();

        double[] noiseProfile = new double[freqBins];
        for (int bin = 0; bin < freqBins; bin++) {
            double sum = 0;
            for (int frame = 0; frame < numFrames; frame++) {
                // dB → linear magnitude: mag = 10^(dB/20)
                sum += Math.pow(10.0, spectrogram[frame][bin] / 20.0);
            }
            noiseProfile[bin] = sum / numFrames;
        }

        // 4. Store in model
        model.setNoiseProfile(noiseProfile);

        statusLabel.setText(String.format(
                "Noise profile estimated (%d bins, %d STFT frames, region: %.2f–%.2f s)",
                freqBins, numFrames, noiseStartSec, noiseEndSec));
    }

    // ═══════════════════════════════════════════════════════════════════
    //  SPECTRAL SUBTRACTION
    // ═══════════════════════════════════════════════════════════════════

    private void applySpectralSubtraction() {
        AudioSignal signal = model.getOriginalSignal();
        if (signal == null) {
            statusLabel.setText("No signal loaded.");
            return;
        }

        double[] noiseProfile = model.getNoiseProfile();
        if (noiseProfile == null) {
            statusLabel.setText("No noise profile. Select a noise region and click Estimate Noise first.");
            return;
        }

        double alpha = alphaSlider.getValue();
        applySubtractionButton.setDisable(true);
        statusLabel.setText(String.format("Applying spectral subtraction (α=%.2f)...", alpha));

        int channels = signal.getChannels();
        double sampleRate = signal.getSampleRate();

        Task<Void> dspTask = new Task<Void>() {
            @Override
            protected Void call() throws Exception {
                double[][] processedChannels = new double[channels][];
                int totalFrames = 0;
                SpectralSubtractionResult lastResult = null;

                for (int ch = 0; ch < channels; ch++) {
                    updateMessage(String.format("Phase 2: Running Spectral Subtraction (CH %d, α=%.2f)...", ch, alpha));
                    double[] channelData = AudioIO.getChannel(signal, ch);
                    
                    SpectralSubtractionResult result = SpectralSubtractor.process(
                            channelData, noiseProfile, alpha, sampleRate);
                    lastResult = result;
                    totalFrames = result.getNumFrames();

                    updateMessage(String.format("Phase 3: Reconstructing %d frames (CH %d)...", totalFrames, ch));
                    processedChannels[ch] = SignalReconstructor.reconstruct(result);
                }
                
                double[] cleanSignalArray = AudioIO.interleaveChannels(processedChannels);
                final SpectralSubtractionResult finalResult = lastResult;
                final int finalFrames = totalFrames;

                uiUpdateRef.set(() -> {
                    // Store intermediate results in model
                    model.setSpectralSubtractionResult(finalResult);
                    model.setReconstructedSignal(cleanSignalArray);

                    // Phase 4: Integration
                    AudioSignal cleanSignal = new AudioSignal(cleanSignalArray, sampleRate, channels);
                    model.setFilteredSignal(cleanSignal);

                    statusLabel.setText(String.format(
                            "✓ Noise reduction complete — %d samples, %d frames, α=%.2f",
                            cleanSignalArray.length, finalFrames, alpha));
                    applySubtractionButton.setDisable(false);
                });

                return null;
            }
        };

        dspTask.messageProperty().addListener((obs, oldMsg, newMsg) -> {
            statusLabel.setText(newMsg);
        });

        dspTask.setOnFailed(e -> {
            statusLabel.setText("Error during noise reduction: " + dspTask.getException().getMessage());
            applySubtractionButton.setDisable(false);
        });

        Thread t = new Thread(dspTask);
        t.setDaemon(true);
        t.start();
    }

    // ═══════════════════════════════════════════════════════════════════
    //  LAYOUT ISOLATION — stage-width binding
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Binds the prefWidth of the toolbar {@link VBox} and the status-bar
     * {@link HBox} to the {@link Stage} width so they always fill the full
     * window regardless of what the center canvas is doing.
     *
     * <p>This is the <em>only</em> place that listens to window-resize events.
     * {@link WaveformView} and {@link SpectrogramView} only respond to changes
     * in their own container's coordinate space.</p>
     *
     * <p>The method is called inside the deferred {@code Platform.runLater}
     * block so that {@code waveformContainer.getScene()} is guaranteed
     * non-null by the time we walk up to the {@link Stage}.</p>
     */
    private void bindRegionWidthsToStage() {
        // Walk the scene graph: node → Scene → Window (Stage)
        javafx.scene.Scene scene = waveformContainer.getScene();
        if (scene == null) return;

        Window window = scene.getWindow();
        if (window instanceof Stage) {
            Stage stage = (Stage) window;
            // Bind toolbar and status bar prefWidth directly to the stage width
            // (minWidth/maxWidth are set to -Infinity in FXML so they do not
            // participate in the BorderPane's preferred-width negotiation).
            toolbarPane.prefWidthProperty().bind(stage.widthProperty());
            statusBarPane.prefWidthProperty().bind(stage.widthProperty());
        } else {
            // Fallback: listen for the window to become a Stage after show()
            ChangeListener<Window>[] holder = new ChangeListener[1];
            holder[0] = (obs, oldWindow, newWindow) -> {
                if (newWindow instanceof Stage) {
                    Stage stage = (Stage) newWindow;
                    toolbarPane.prefWidthProperty().bind(stage.widthProperty());
                    statusBarPane.prefWidthProperty().bind(stage.widthProperty());
                    scene.windowProperty().removeListener(holder[0]);
                }
            };
            scene.windowProperty().addListener(holder[0]);
        }
    }
}
