# DSP ToolKit Architecture Analysis

## 1. Executive Summary
The **DSP ToolKit** is a high-performance, JavaFX-based desktop application designed for Digital Signal Processing (DSP) and spectral analysis. It provides users with real-time visualization and advanced audio manipulation tools, including both standard filtering and sophisticated spectral subtraction for noise reduction.

## 2. Architectural Patterns
The application's design is highly modular, promoting maintainability and extensibility. It relies heavily on three core architectural patterns:

### 2.1. Model-View-Controller (MVC)
The application strictly separates data representation, user interface, and control logic:
*   **Model (`SignalModel.java`)**: Manages the application's state, holding references to the raw audio, filtered output, noise profiles, and intermediate processing results.
*   **View (`MainView.fxml`, `WaveformView.java`, `SpectrogramView.java`)**: Defines the visual layout and handles the rendering of high-density audio data onto custom Canvas elements.
*   **Controller (`MainController.java`)**: Acts as the intermediary. It binds the Views to the Model and executes business logic (e.g., initiating DSP tasks) based on user interactions.

### 2.2. Observer Pattern
The `SignalModel` leverages JavaFX's `ObjectProperty` wrappers to make its state observable. UI components attach listeners to these properties. When a background thread completes a DSP operation and updates the model, the views are automatically notified and trigger a re-render. This eliminates the need for manual UI refresh calls from the controller.

### 2.3. Strategy Pattern
The application abstracts the frequency-domain analysis logic behind the `AnalysisStrategy` interface. This allows the application to swap out different algorithms at runtime—such as moving from a Short-Time Fourier Transform (`STFTStrategy`) to a standard Fast Fourier Transform (`StandardFFTStrategy`)—without altering the controller or view logic.

### 2.4. Concurrency Model
To ensure a responsive user interface during heavy mathematical computations, the application utilizes the JavaFX `Task` API. Intensive operations (like computing STFT frames across millions of samples) are executed on daemon background threads. Upon completion, results are safely pushed back to the main UI thread via `Platform.runLater()`.

---

## 3. Core Components and Purpose

### 3.1. Data Models
*   **`AudioSignal.java`**: A robust data class encapsulating a discrete-time audio signal. It stores the raw `double[]` samples (interleaved for stereo), the sample rate, and the channel count. It utilizes defensive copying to prevent external mutation.
*   **`SignalModel.java`**: The observable state holder for the application. It maintains the pipeline state, from the `originalSignal` to the final `reconstructedSignal`.
*   **`Complex.java`**: Represents a complex number (real + imaginary parts), fundamental for the mathematics of the Fourier Transform.

### 3.2. DSP Engine & Algorithms
*   **`FFT.java`**: A highly optimized, static utility class providing the Cooley-Tukey radix-2 Decimation-in-Time Fast Fourier Transform (both forward FFT and inverse IFFT).
*   **`AnalysisStrategy.java`**, **`STFTStrategy.java`**, & **`StandardFFTStrategy.java`**: The concrete implementations of the Strategy pattern. `STFTStrategy` breaks the audio into overlapping frames with a Hamming window to compute a time-varying spectrum (spectrogram), while `StandardFFT` computes a single, global frequency distribution.
*   **`Filter.java`** (Base), **`FIRLowPassFilter.java`**, & **`LMSAdaptiveFilter.java`**: The time-domain filtering subsystem. The `LMSAdaptiveFilter` uses the Normalized Least Mean Square (NLMS) algorithm to dynamically adjust its filter weights based on instantaneous input power, effectively mitigating dynamic noise.
*   **`SpectralSubtractor.java`** & **`SignalReconstructor.java`**: These classes form the core of the advanced denoising feature. The subtractor performs phase-preserving math to subtract an estimated noise magnitude profile from the signal. The reconstructor uses an Inverse FFT and overlap-add technique to convert the cleaned frequency data back into a time-domain audio signal.
*   **`AudioIO.java`**: A stateless utility for reading/writing WAV files. It reads raw bytes, handles little/big-endian byte ordering, accommodates 8, 16, 24, and 32-bit depths, and normalizes the output to floating-point values between `[-1.0, 1.0]`.

---

## 4. GUI Structure and Implementation

The graphical user interface combines **FXML** for declarative layout, **CSS** for dark-mode styling, and **Custom Java Canvas** classes for high-performance rendering.

### 4.1. The FXML Layout (`MainView.fxml`)
The primary layout uses a `BorderPane` divided into three distinct regions:
1.  **Top (Toolbar):** A `VBox` containing a `ScrollPane` with interactive elements. This includes buttons (Load, Export, Generate), Sliders (FIR Cutoff, Subtraction Alpha), and a ComboBox for selecting the active `AnalysisStrategy`.
2.  **Center (Visualizations):** A vertical layout (`VBox`) containing two empty `StackPane` placeholders: `waveformContainer` and `spectrogramContainer`.
3.  **Bottom (Status Bar):** An `HBox` that provides contextual feedback, showing file loading status, error messages, and DSP progress.

### 4.2. The MVC Controller (`ui/MainController.java`)
The `MainController` dynamically bridges the FXML to the underlying Java code. During its `@FXML initialize()` phase, it:
*   Instantiates the custom `WaveformView` and `SpectrogramView` components and injects them into the placeholder `StackPanes`.
*   Binds the canvases to listen for changes in the `SignalModel`.
*   Wires UI control events to their corresponding business logic methods.

### 4.3. Custom Canvas Rendering
Due to the massive data volume of audio signals (e.g., 44,100 samples per second), standard JavaFX chart components are insufficient. Instead, custom `Canvas` implementations are used:
*   **`WaveformView.java`**: Renders the time-domain signal. It intelligently detects mono vs. stereo. For stereo signals, it splits the view horizontally, rendering the Left channel with a green/blue gradient and the Right channel with a purple gradient. It also implements mouse event handlers to allow the user to right-click and drag a selection overlay to define a "noise-only" region.
*   **`SpectrogramView.java`**: Renders the frequency-domain data. To prevent UI lockups, pixel color calculations are delegated to a background task. It utilizes a custom mathematical **Magma color map** (mapping from black to purple, orange, yellow, and white) to represent dB magnitudes visually.

---

## 5. Application Capabilities

Currently, the DSP ToolKit provides the following functionalities:

1.  **Audio I/O:** Complete support for loading and exporting PCM WAV files (up to 32-bit depth, stereo or mono).
2.  **Signal Generation:** Built-in generators for testing, capable of producing complex mono and stereo signals combining various sine waves and white noise.
3.  **Real-Time Dual Visualization:** Simultaneous, synchronized display of both time-domain (Waveform) and frequency-domain (Spectrogram/Spectrum) representations.
4.  **Standard Filtering:** Dynamic FIR Low-Pass filtering with a real-time adjustable cutoff frequency slider.
5.  **Adaptive Filtering:** LMS (Least Mean Square) filtering capabilities.
6.  **Advanced Spectral Subtraction:**
    *   **Noise Estimation:** Users can visually highlight a segment of the waveform containing pure noise. The system computes a precise magnitude profile of this noise across all frequency bins.
    *   **Denoising:** The application subtracts this estimated noise profile from the entire audio signal, applying user-controlled over-subtraction ("Alpha" factor) to effectively clean the audio while preserving phase integrity.
