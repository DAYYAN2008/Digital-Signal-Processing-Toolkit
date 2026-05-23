# DSP ToolKit: System Architecture & Mathematical Analysis

The **DSP ToolKit** is a high-performance, JavaFX-based desktop application designed for real-time Digital Signal Processing (DSP), spectral analysis, and noise reduction. This document provides a complete technical and mathematical blueprint of the application, describing the system architecture, file capabilities, class interactions, step-by-step execution flows, and the underlying mathematical formulations.

---

## 1. System Architecture overview

The toolkit is constructed around a clean **Model-View-Controller (MVC)** architectural pattern, augmented with the **Observer** and **Strategy** design patterns. Crucially, the entire system is built with **zero external dependencies**—all mathematical operations, including complex arithmetic, FFTs, and windowing, are implemented from first principles.

```mermaid
graph TD
    subgraph View Layer
        WV[WaveformView]
        SV[SpectrogramView]
    end

    subgraph Controller Layer
        MC[MainController]
    end

    subgraph Model Layer
        SM[SignalModel]
        AS[AudioSignal]
    end

    subgraph DSP Engine
        AIO[AudioIO]
        FFT[FFT Engine]
        SS[SpectralSubtractor]
        SR[SignalReconstructor]
        FIL[Filters: FIR / Notch / LMS]
    end

    MC -->|Updates State| SM
    SM -->|Observable Properties| WV
    SM -->|Observable Properties| SV
    MC -->|Binds & Wires| WV
    MC -->|Binds & Wires| SV
    AIO -->|Decodes WAV to| AS
    AS -->|Stored in| SM
    MC -->|Triggers DSP Tasks| SS
    SS -->|Uses| FFT
    SR -->|Uses| FFT
    MC -->|Triggers Filtering| FIL
```

### 1.1. Architectural Patterns
*   **Model-View-Controller (MVC)**:
    *   **Model ([SignalModel.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/SignalModel.java))**: Serves as the single source of truth for the application state. It holds the original audio signal, the filtered audio signal, the current noise profile, and intermediate spectral subtraction results.
    *   **View ([WaveformView.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/ui/WaveformView.java), [SpectrogramView.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/ui/SpectrogramView.java))**: Reusable canvas-based GUI components designed for high-density rendering.
    *   **Controller ([MainController.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/ui/MainController.java))**: Connects FXML controls, manages user interactions, launches asynchronous processing tasks, and coordinates state updates.
*   **Observer Pattern**: The model exposes state properties as JavaFX `ObjectProperty` wrappers. The View layer listens to these properties and triggers a visual redraw automatically when properties change, maintaining decoupling.
*   **Strategy Pattern**: The interface `AnalysisStrategy` abstracts frequency analysis. Swapping strategies (e.g., standard FFT vs. STFT) is done at runtime via polymorphically executing `analyze(double[] samples, double sampleRate)` in the active strategy.
*   **Asynchronous Concurrency Model**: To keep the UI thread (60 FPS) responsive during heavy calculations, intensive DSP tasks are wrapped in JavaFX `Task` objects and executed on background daemon threads. To prevent thread contention, UI updates are throttled using an `AnimationTimer` acting as a single-bucket buffer (coalescing multiple requests into at most one redraw per 16.6ms).

---

## 2. Capability Directory of Core Files

Each file in the toolkit has a dedicated role in the signal processing pipeline:

### 2.1. Infrastructure & UI Components
1.  **[App.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/App.java)** & **[Main.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/Main.java)**: Bootstrap the JavaFX application environment, load FXML and CSS stylesheets, and establish window dimensions.
2.  **[MainController.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/ui/MainController.java)**: Directs user input events, wires listeners, orchestrates threading, and bridges UI and model elements.
3.  **[WaveformView.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/ui/WaveformView.java)**: Custom canvas that renders time-domain signals. Employs **Min-Max Decimation** and a rasterized off-screen render cache for high-performance visual updates.
4.  **[SpectrogramView.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/ui/SpectrogramView.java)**: Custom canvas that renders frequency-domain data using a perceptually uniform **Magma colormap** interpolation.

### 2.2. DSP Data Models
5.  **[SignalModel.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/SignalModel.java)**: Maintains observable states for raw, filtered, and reconstructed signals, along with intermediate profiles (e.g. estimated noise magnitude).
6.  **[AudioSignal.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/AudioSignal.java)**: Encapsulates discrete-time audio signals (mono or interleaved stereo) and provides properties like sample rate, durations, and amplitude peak normalization methods.
7.  **[Complex.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/Complex.java)**: An immutable complex number ($a + bi$) implementation providing vector addition, subtraction, multiplication, scaling, conjugate, magnitude (absolute value), and phase angle.
8.  **[AnalysisResult.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/AnalysisResult.java)**: An immutable container holding the output of spectral strategies (either a 1-D spectrum or a 2-D spectrogram matrix in dB).
9.  **[SpectralSubtractionResult.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/SpectralSubtractionResult.java)**: Holds the processed 2-D complex frame matrix resulting from noise subtraction, retaining phase data for overlap-add synthesis.

### 2.3. Mathematical & Algorithmic Engines
10. **[AudioIO.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/AudioIO.java)**: A stateless utility that reads/writes WAV files. Decapsulates PCM audio streams into normalized double samples and serializes sample buffers back to standard 16-bit PCM WAV.
11. **[FFT.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/FFT.java)**: Performs forward and inverse Fast Fourier Transforms using a Cooley-Tukey Radix-2 Decimation-in-Time algorithm.
12. **[AnalysisStrategy.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/AnalysisStrategy.java)**, **[StandardFFTStrategy.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/StandardFFTStrategy.java)** & **[STFTStrategy.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/STFTStrategy.java)**: Implementations of spectral analysis. `StandardFFTStrategy` processes the entire signal to find the average spectral shape, whereas `STFTStrategy` segments the signal with a sliding window to capture time-varying spectral contours.
13. **[Filter.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/Filter.java)**, **[FIRLowPassFilter.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/FIRLowPassFilter.java)**, **[NotchFilter.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/NotchFilter.java)**, & **[LMSAdaptiveFilter.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/LMSAdaptiveFilter.java)**: Time-domain filtering systems. The FIR low-pass uses a windowed-sinc design; the notch filter is a 2nd-order IIR band-reject; the LMS is a Normalized LMS (NLMS) adaptive filter for variable noise tracking.
14. **[SpectralSubtractor.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/SpectralSubtractor.java)**: Denoises signals in the frequency domain by subtracting a noise magnitude profile from overlapping frames while preserving original phase.
15. **[SignalReconstructor.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/SignalReconstructor.java)**: Transforms cleaned spectral frames back to a time-domain signal using an Inverse FFT and Weighted Overlap-Add (WOLA) synthesis.
16. **[VerificationSuite.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/VerificationSuite.java)**: Formulates a stand-alone benchmarking unit validating FFT outputs against a brute-force $O(N^2)$ reference DFT, confirming IIR attenuation, and verifying adaptive convergence.

---

## 3. Step-by-Step Execution Flows

### 3.1. Loading a WAV File
When the user clicks the "Load" button to open a WAV audio file, the application executes the following sequential steps across classes:

```
[UI Button Click] ──> MainController.loadWavFile()
                           │
                           ▼ (Launches FileChooser)
                      AudioIO.loadWav(absolutePath)
                           │
                           ▼ (Invokes Java Sound API)
                      AudioSystem.getAudioInputStream(File)
                           │
                           ▼ (Reads headers & metadata)
                      AudioFormat format = stream.getFormat()
                           │
                           ▼ (Reads raw byte stream)
                      byte[] rawBytes = stream.readAllBytes()
                           │
                           ▼ (Loops through frames & channels)
                      extractSample(rawBytes, offset, bytesPerSample, bigEndian)
                           │
                           ▼ (PCM Integer to Double normalization)
                      normalizeToDouble(rawValue, bitsPerSample)
                           │
                           ▼ (Wraps raw buffer)
                      new AudioSignal(samples, sampleRate, channels)
                           │
                           ▼ (Updates Application State)
                      SignalModel.setOriginalSignal(AudioSignal)
                           │
                           ├──────────────────────────────┐
                           ▼ (Observable Listener fires)   ▼ (Observable Listener fires)
                      WaveformView.draw(AudioSignal)      SpectrogramView.draw(AudioSignal)
```

1.  **Selection**: `MainController.loadWavFile()` triggers a native `FileChooser`. Once a file is chosen, it delegates loading to `AudioIO.loadWav(path)`.
2.  **Decoding Header**: `AudioIO.loadWav()` calls `AudioSystem.getAudioInputStream(file)` to extract format metadata:
    *   $\text{Sample Rate } (f_s)$ (e.g. 44100.0 Hz)
    *   $\text{Number of Channels } (C)$ (e.g. 1 for mono, 2 for stereo)
    *   $\text{Bits per Sample } (B)$ (e.g. 8, 16, 24, or 32-bit depths)
    *   $\text{Endianness}$ (Little-Endian or Big-Endian byte order representation)
3.  **Reading Buffer**: The raw audio stream is loaded into a flat byte array: `byte[] rawBytes = stream.readAllBytes()`.
4.  **Byte Assembly**: The engine computes the total frames: $N_{\text{frames}} = \text{length}(rawBytes) / \text{frameSize}$ (where $\text{frameSize} = C \times \frac{B}{8}$). It iterates frame-by-frame and channel-by-channel to assemble PCM integers via `extractSample()`.
5.  **Normalization**: The assembled raw integers are mapped to doubles in the range $[-1.0, 1.0]$ based on the bit depth:
    *   **8-bit (Unsigned)**: $s = \frac{x_{\text{raw}} - 128}{128.0}$
    *   **16-bit (Signed)**: $s = \frac{x_{\text{raw}}}{32768.0}$
    *   **24-bit (Signed)**: $s = \frac{x_{\text{raw}}}{8388608.0}$
    *   **32-bit (Signed)**: $s = \frac{x_{\text{raw}}}{2147483648.0}$
6.  **Wrapping**: These normalized double values are packed into a new `AudioSignal` instance. For multi-channel streams, samples are stored **interleaved** in a 1-D array: $[L_0, R_0, L_1, R_1, \dots]$.
7.  **Model Propagation**: The controller assigns this object to the model: `model.setOriginalSignal(signal)`. This assignment implicitly updates the `filteredSignal` property to match, resetting prior filter actions.
8.  **View Notification**: The `filteredSignal` property observer fires, triggering synchronous calls to `WaveformView.draw(signal)` and `SpectrogramView.draw(signal)`.

---

### 3.2. Processing & Rendering the Waveform View
Upon receiving the draw instruction, `WaveformView` processes the time-domain signal:

1.  **Cache Verification**: The view checks if its off-screen rasterization cache (`renderCache`) is matching current dimensions ($W \times H$) and matches the identity hash code of the signal.
2.  **Min-Max Decimation (Downsampling)**: If invalid, it executes downsampling to draw hundreds of thousands of audio samples on a narrow monitor screen without aliasing or dropping transient peaks.
    *   Let $N$ be the total sample frames in the channel, and $W$ be the width of the canvas in pixels.
    *   The downsampling factor is $S = N / W$.
    *   For each pixel column $x \in [0, W - 1]$, it defines a segment interval $I_x = [\lfloor x \cdot S \rfloor, \lfloor (x + 1) \cdot S \rfloor)$.
    *   It scans the signal buffer over $I_x$ to locate the extreme amplitudes:
        $$A_{\text{min}} = \min_{i \in I_x} s[i], \quad A_{\text{max}} = \max_{i \in I_x} s[i]$$
    *   The amplitude values are mapped to y-coordinates on the canvas relative to the lane's vertical center:
        $$y = y_{\text{center}} - A \cdot h_{\text{scale}}$$
    *   It draws a vertical line connecting $y(A_{\text{max}})$ and $y(A_{\text{min}})$.
3.  **Multi-channel Handling**:
    *   If mono ($C = 1$), it renders the single channel waveform across the full canvas height using a green-blue gradient.
    *   If stereo ($C = 2$), it splits the canvas vertically into two equal channels. It extracts the Left channel data ($s_{\text{left}}[i] = s_{\text{interleaved}}[2i]$) and draws it in the upper lane, and extracts the Right channel data ($s_{\text{right}}[i] = s_{\text{interleaved}}[2i + 1]$) and draws it in the lower lane using a purple-violet gradient.
4.  **Rasterization**: The canvas draws to a static off-screen cache using `offscreenCanvas.snapshot()`.
5.  **Overlay Blitting**: In subsequent rendering steps (e.g. while dragging to highlight noise), the view blits the cached background image in $O(1)$ and draws the interactive selection bounds on top, keeping frame rates high.

---

### 3.3. Calculating & Rendering the Spectrogram View
The frequency-domain view operates in a background thread task to maintain a smooth UI:

1.  **Task Launch**: `SpectrogramView.draw(signal)` instantiates a background `Task<WritableImage>`.
2.  **Channel Decomposition**: The task decomposes the signal into individual channel buffers using `AudioIO.getChannel()`.
3.  **Spectral Strategy Execution**: For each channel, the active `AnalysisStrategy` is executed:
    *   If `StandardFFTStrategy` is selected:
        *   The full channel data is zero-padded to the next power of two: $N_{\text{padded}} = 2^{\lceil \log_2(N) \rceil}$.
        *   Samples are converted to a `Complex` array (imaginary parts set to $0.0$).
        *   The Cooley-Tukey forward FFT is calculated.
        *   The first $N_{\text{padded}}/2$ bins (positive frequencies) are extracted, and their linear magnitudes are converted to decibels (dB).
        *   It returns a 1-D `AnalysisResult` representing the global spectrum.
    *   If `STFTStrategy` is selected (default):
        *   The signal is partitioned into overlapping windows of size $N_w = 1024$ samples, shifting forward by a hop size of $H = 512$ samples (50% overlap).
        *   For each segment $m$, a Hamming window is applied to suppress spectral leakage.
        *   A forward FFT is computed, converting the windowed time segment into its frequency representation.
        *   The positive bins are converted to decibels:
            $$\text{dB}[m][k] = 20 \log_{10}(|X(m, k)| + 10^{-10})$$
        *   It returns a 2-D time-frequency magnitude spectrogram.
4.  **Color Mapping & Image Generation**:
    *   The task maps each magnitude bin to a corresponding pixel using a perceptually uniform **Magma colormap**.
    *   The dB magnitudes are normalized relative to a configurable dynamic range (typically $80\text{ dB}$):
        $$\text{normalized} = \frac{\text{dB} - \text{floor}}{\text{max} - \text{floor}}, \quad \text{floor} = \text{max} - 80\text{ dB}$$
    *   The normalized float $t \in [0.0, 1.0]$ is mapped to red, green, and blue components using 1-D linear interpolation across a pre-calculated table of anchor colors.
5.  **Rendering**: Once complete, the JavaFX thread receives the resulting `WritableImage` and renders it onto the screen.

---

### 3.4. Advanced Denoising: Spectral Subtraction
The advanced denoising pipeline follows a four-phase execution flow:

```
                  PHASE 1: NOISE ESTIMATION
      [Right-Click Drag on Waveform] ──> Selected Region Bounds (sec)
                                                 │
                                                 ▼
                                     AudioIO.getChannel(signal, 0)
                                                 │
                                                 ▼ (Extracts Sub-array)
                                     STFTStrategy.analyze(...)
                                                 │
                                                 ▼ (Magnitude Conversion)
                                     |X(m, k)| = 10^(dB / 20)
                                                 │
                                                 ▼ (Computes Average Profile)
                                     noiseProfile[k] = Mean(|X(m, k)|)
                                                 │
                                                 ▼ (Saves in Model)
                                     SignalModel.setNoiseProfile(...)
                                                 │
                                                 ▼ (Enables Process Button)
                                                 │
                                                 │
                                                 ▼
                  PHASE 2: FREQUENCY CONVERSION & SUBTRACTION
                     MainController.applySpectralSubtraction()
                                                 │
                                                 ▼ (Launches Background Thread)
                                     SpectralSubtractor.process(...)
                                                 │
                                                 ├─► STFT Windowing (Hamming)
                                                 ├─► FFT.calculateFFT(...)
                                                 ├─► Magnitude / Phase Extraction
                                                 ├─► Subtract: |S| = Max(|X| - α * noise, floor)
                                                 └─► Recombine Phase: |S| * (cos(θ) + i*sin(θ))
                                                 │
                                                 ▼ (Output: SpectralSubtractionResult)
                                                 │
                                                 │
                                                 ▼
                  PHASE 3: SIGNAL RECONSTRUCTION & INTEGRATION
                              SignalReconstructor.reconstruct(...)
                                                 │
                                                 ├─► FFT.calculateIFFT(...)
                                                 ├─► Synthesis Windowing (Hann)
                                                 ├─► Overlap-Add (Accumulation)
                                                 ├─► Truncate to Original Length
                                                 └─► In-place Peak Normalization
                                                 │
                                                 ▼ (Output: double[] samples)
                                                 │
                                                 ▼
                             AudioSignal clean = new AudioSignal(...)
                             SignalModel.setFilteredSignal(clean) ──► Re-draw Views
```

#### Phase 1: Noise Estimation (Profiling)
1.  **User Selection**: The user right-clicks and drags across the `WaveformView` to highlight a silent region containing only background noise.
2.  **Region Boundaries**: The UI determines the time bounds of the selection ($t_{\text{start}}$ to $t_{\text{end}}$) and extracts the samples:
    $$\text{Index range} = [t_{\text{start}} \cdot f_s, t_{\text{end}} \cdot f_s]$$
3.  **STFT Analysis**: The extracted noise segment is analyzed using the STFT strategy.
4.  **Linear Conversion**: The resulting spectrogram dB coefficients are converted back to linear magnitudes:
    $$|X_n(m, k)| = 10^{\text{dB}[m][k] / 20}$$
5.  **Average Profile**: The average noise profile is computed by averaging the linear magnitudes across all noise frames ($M_n$):
    $$D[k] = \frac{1}{M_n} \sum_{m=0}^{M_n - 1} |X_n(m, k)|, \quad k \in \left[0, \frac{N_{\text{fft}}}{2} - 1\right]$$
6.  **Storage**: The resulting 1-D profile is stored in the model (`model.setNoiseProfile(D)`), enabling the "Apply Spectral Subtraction" button.

#### Phase 2: Frequency Conversion & Subtraction
1.  **Aggressiveness Parameter**: The user adjusts the over-subtraction slider to set $\alpha$ (typically $1.0$ to $4.0$), then clicks "Apply".
2.  **Background Processing**: The controller launches a background `Task` which processes each audio channel independently using `SpectralSubtractor.process(channelSamples, noiseProfile, alpha, sampleRate)`:
    *   It segments the signal into overlapping frames of size $N_w = 1024$ samples with a hop size of $H = 512$ samples.
    *   For each segment $x_m[n]$, it applies a Hamming window and computes the forward FFT, producing complex coefficients $X(m, k)$.
    *   It extracts the magnitude and phase for each positive frequency bin:
        $$|X(m, k)| = \text{abs}(X(m, k)), \quad \theta(m, k) = \text{phase}(X(m, k))$$
    *   It performs magnitude subtraction with a spectral floor ($\beta = 0.02$) to prevent bins from dropping to zero, which helps eliminate "musical noise" (isolated spectral spikes):
        $$|\hat{S}(m, k)| = \max\left(|X(m, k)| - \alpha \cdot D[k], \; \beta \cdot D[k]\right)$$
    *   It reconstructs the complex spectrum by combining the cleaned magnitude with the original phase:
        $$\hat{S}(m, k) = |\hat{S}(m, k)| \cdot \left(\cos(\theta(m, k)) + i \sin(\theta(m, k))\right)$$
    *   It enforces conjugate symmetry for real-signal reconstruction to populate the negative frequency bins ($N_w/2 \leq k < N_w$):
        $$\hat{S}(m, N_w - k) = \hat{S}^*(m, k)$$

#### Phase 3: Signal Reconstruction & Integration
1.  **Inverse Transform**: The cleaned complex frame matrix is sent to `SignalReconstructor.reconstruct(result)` to build a clean time-domain signal using Weighted Overlap-Add (WOLA) synthesis:
    *   It allocates a global output buffer of size $L = (M - 1) \cdot H + N_w$.
    *   For each frame $m$, it computes the real-valued inverse FFT:
        $$y_m[n] = \text{Re}\left(\text{IFFT}\{\hat{S}_m\}\right)$$
    *   It applies a Hann synthesis window to smooth out frame boundary discontinuities:
        $$x_m[n] = y_m[n] \cdot w_{\text{hann}}[n], \quad w_{\text{hann}}[n] = 0.5 \left(1.0 - \cos\left(\frac{2\pi n}{N_w - 1}\right)\right)$$
    *   It accumulates these windowed segments into the global buffer at the correct hop intervals:
        $$x_{\text{reconstructed}}[m \cdot H + n] \leftarrow x_{\text{reconstructed}}[m \cdot H + n] + x_m[n]$$
2.  **Trimming**: The accumulated buffer is truncated to the signal's original length, removing any trailing zero-padding.
3.  **Peak Normalization**: If the peak amplitude exceeds $1.0$, the entire buffer is scaled to prevent digital clipping:
    $$x_{\text{normalized}}[n] = \frac{x_{\text{reconstructed}}[n]}{\max_i |x_{\text{reconstructed}}[i]|}$$
4.  **UI Update**: The reconstructed channel arrays are interleaved (if stereo) and assigned to the model. This triggers the observers to redraw both views with the denoised signal.

---

## 4. Mathematical Backend

### 4.1. Fast Fourier Transform (FFT & IFFT)
The system uses the Radix-2 Cooley-Tukey Decimation-in-Time (DIT) algorithm, which reduces the computational complexity of the Discrete Fourier Transform from $O(N^2)$ to $O(N \log_2 N)$.

#### 4.1.1. Forward Transform (FFT)
Given a complex-valued input sequence $x[n]$ of length $N$ (where $N$ must be a power of two), the DFT is defined as:
$$X[k] = \sum_{n=0}^{N-1} x[n] W_N^{kn}, \quad k = 0, 1, \dots, N-1$$

where $W_N$ represents the complex twiddle factor:
$$W_N = e^{-j \frac{2\pi}{N}} = \cos\left(\frac{2\pi}{N}\right) - j \sin\left(\frac{2\pi}{N}\right)$$

The Cooley-Tukey algorithm splits the sum into even-indexed and odd-indexed samples:
$$X[k] = \sum_{r=0}^{N/2-1} x[2r] W_N^{2rk} + \sum_{r=0}^{N/2-1} x[2r+1] W_N^{(2r+1)k}$$

Since $W_N^{2rk} = W_{N/2}^{rk}$, we can rewrite the terms as two independent $N/2$-point transforms:
$$X[k] = E[k] + W_N^k O[k], \quad k = 0, 1, \dots, \frac{N}{2}-1$$

Due to the periodic properties of the complex exponential, the second half of the spectrum is computed as:
$$X\left[k + \frac{N}{2}\right] = E[k] - W_N^k O[k], \quad k = 0, 1, \dots, \frac{N}{2}-1$$

This combination is known as the **FFT Butterfly** structure:

```
E[k] ─────────► ( + ) ──────────► X[k]
          ╳
O[k] ──(x)───► ( - ) ──────────► X[k + N/2]
        │
      W_N^k
```

#### 4.1.2. Inverse Transform (IFFT)
The Inverse DFT is defined as:
$$x[n] = \frac{1}{N} \sum_{k=0}^{N-1} X[k] e^{j \frac{2\pi}{N} kn}$$

To avoid implementing separate butterfly logic, the system uses the conjugation property of the Fourier transform:
$$x^*[n] = \frac{1}{N} \sum_{k=0}^{N-1} X^*[k] e^{-j \frac{2\pi}{N} kn} = \frac{1}{N} \text{FFT}\left\{X^*[k]\right\}[n]$$

Taking the complex conjugate of both sides yields the IFFT formulation used in [FFT.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/FFT.java):
$$x[n] = \frac{1}{N} \left( \text{FFT}\left\{X^*[k]\right\} \right)^*$$

---

### 4.2. Time-Domain Filtering Subsystem

#### 4.2.1. FIR Low-Pass Filter (Windowed-Sinc)
The Finite Impulse Response (FIR) filter implements a linear-phase low-pass response using a windowed-sinc design. The output is computed via discrete convolution:
$$y[n] = \sum_{k=0}^{M-1} h[k] x[n-k]$$

where $h[k]$ are the filter coefficients and $M$ is the filter order (which is forced to be an odd number to maintain linear phase symmetry).

1.  **Ideal Sinc Response**: The impulse response of an ideal brick-wall low-pass filter is an infinite sinc function:
    $$h_{\text{ideal}}[n] = \frac{\sin(2\pi f_c (n - c))}{\pi (n - c)}$$
    where $c = \frac{M - 1}{2}$ is the center tap, and $f_c \in (0, 0.5)$ is the normalized cutoff frequency relative to the Nyquist frequency ($f_c = \text{cutoffHz} / f_s$). At the center tap, the limit resolves to:
    $$h_{\text{ideal}}[c] = 2 f_c$$
2.  **Hamming Window**: To truncate the infinite sinc to a finite length $M$ while minimizing spectral leakage, a Hamming window is applied:
    $$w[n] = 0.54 - 0.46 \cos\left(\frac{2\pi n}{M-1}\right)$$
    $$h[n] = h_{\text{ideal}}[n] \cdot w[n], \quad n = 0, 1, \dots, M-1$$
3.  **DC Gain Normalization**: To ensure that the filter does not amplify or attenuate DC frequencies (0 Hz), the coefficients are normalized so their sum equals $1.0$:
    $$h_{\text{normalized}}[n] = \frac{h[n]}{\sum_{k=0}^{M-1} h[k]}$$

*Implementation details*: To achieve $O(M)$ convolution per sample, [FIRLowPassFilter.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/FIRLowPassFilter.java) stores incoming samples in a circular delay line buffer, eliminating the need to shift array elements in memory.

---

#### 4.2.2. Second-Order IIR Notch Filter
The notch filter is a Infinite Impulse Response (IIR) filter designed to reject a single frequency component.

##### Z-Domain Transfer Function
$$H(z) = \frac{b_0 + b_1 z^{-1} + b_2 z^{-2}}{1 + a_1 z^{-1} + a_2 z^{-2}} = \frac{1 - 2\cos(\omega_0)z^{-1} + z^{-2}}{1 - 2r\cos(\omega_0)z^{-1} + r^2z^{-2}}$$

where:
*   $\omega_0 = \frac{2\pi f_0}{f_s}$ is the normalized angular frequency of the notch center ($f_0$ is the rejection frequency in Hz).
*   $r \in (0, 1)$ is the pole radius. It controls the bandwidth of the notch: values closer to $1.0$ produce a narrow rejection band, while smaller values widen the notch.

##### Difference Equation (Direct Form II Transposed)
To avoid numerical issues (such as coefficient quantization and limit cycles in narrow-band IIR filters), the filter implements the **Direct Form II Transposed** structure:

```
x[n] ────( b0 )───► ( + ) ─────────────────────────────► y[n]
                     ▲
                    (z⁻¹)
                     │
x[n] ────( b1 )───► ( + ) ◄───( -a1 )─── y[n]
                     ▲
                    (z⁻¹)
                     │
x[n] ────( b2 )───► ( + ) ◄───( -a2 )─── y[n]
```

This structure is computed at each step using two state variables, $s_1$ and $s_2$:
$$y[n] = b_0 x[n] + s_1[n-1]$$
$$s_1[n] = b_1 x[n] - a_1 y[n] + s_2[n-1]$$
$$s_2[n] = b_2 x[n] - a_2 y[n]$$

where the coefficients are mapped as:
$$\begin{aligned}
b_0 &= 1.0 \\
b_1 &= -2\cos(\omega_0) \\
b_2 &= 1.0 \\
a_1 &= -2r\cos(\omega_0) \\
a_2 &= r^2
\end{aligned}$$

---

#### 4.2.3. Normalized Least Mean Square (NLMS) Adaptive Filter
For dynamic noise cancellation, the LMS filter uses the **Normalized LMS** algorithm. Normalizing the update step by the instantaneous power of the input vector makes the convergence rate independent of the input signal amplitude.

```
                  ┌───────────────────┐
Input x[n] ──────►│   Adaptive FIR    ├──────► Output y[n]
             │    │   Weights w[n]    │          │
             │    └─────────┬─────────┘          ▼
             │              ▲                 ┌───┐
             │              └───── Update ◄───┤ - ◄── Desired d[n]
             │                                └───┘
             └──────────────────────────────────┘
```

1.  **Output Estimation**: The filter estimate is computed as the dot product of the weight vector $\mathbf{w}[n]$ and the input delay buffer $\mathbf{x}[n]$:
    $$y[n] = \mathbf{w}^T[n] \mathbf{x}[n] = \sum_{i=0}^{M-1} w_i[n] x[n-i]$$
2.  **Error Calculation**: The difference between the desired signal $d[n]$ (noisy audio) and the estimated signal $y[n]$ (modeled noise) is the error signal $e[n]$, which represents the clean output:
    $$e[n] = d[n] - y[n]$$
3.  **Coefficient Update**: The filter weights are adapted for the next sample using the NLMS update equation:
    $$\mathbf{w}[n+1] = \mathbf{w}[n] + \frac{\mu}{\epsilon + \|\mathbf{x}[n]\|^2} e[n] \mathbf{x}[n]$$
    where:
    *   $\mu$ is the adaptation step size ($0 < \mu < 2$).
    *   $\|\mathbf{x}[n]\|^2 = \sum_{i=0}^{M-1} x^2[n-i]$ is the instantaneous power of the input signal within the filter window.
    *   $\epsilon$ (typically $10^{-8}$) is a small regularization constant that prevents division by zero during silent passages.

---

## 5. Verification Suite & Numerical Validation

To guarantee the numerical correctness of the algorithms without external dependencies, [VerificationSuite.java](file:///c:/Users/yaaas/Desktop/DSP%20ToolKit/src/main/java/com/dsptoolkit/VerificationSuite.java) implements a validation framework.

### 5.1. Reference DFT
The FFT engine is validated against a brute-force Discrete Fourier Transform computed directly from the mathematical definition in $O(N^2)$ operations:
$$X_{\text{ref}}[k] = \sum_{n=0}^{N-1} x[n] \left( \cos\left(\frac{2\pi kn}{N}\right) - i\sin\left(\frac{2\pi kn}{N}\right) \right)$$

Comparing the Cooley-Tukey output $X_{\text{fft}}[k]$ with this reference for a 1024-sample test signal ensures the transform is numerically correct. The maximum allowed deviation is:
$$\max_{k} \left| X_{\text{fft}}[k] - X_{\text{ref}}[k] \right| < 10^{-9}$$
This tolerance checks the algorithm's correctness while allowing for minor rounding differences that arise from the different summation order of the butterfly operations.

### 5.2. Notch Filter Rejection Validation
The notch filter's performance is verified by processing a test signal containing a target frequency ($f_0 = 50\text{ Hz}$) and a passband frequency ($f_p = 150\text{ Hz}$):
$$s[n] = \sin\left(\frac{2\pi f_0 n}{f_s}\right) + \sin\left(\frac{2\pi f_p n}{f_s}\right)$$

After filtering, the transform is calculated, and the rejection performance is measured as the ratio of the passband magnitude to the notch frequency magnitude:
$$\text{Rejection} = 20 \log_{10}\left( \frac{|S_{\text{filtered}}(f_p)|}{|S_{\text{filtered}}(f_0)|} \right) \ge 40\text{ dB}$$
Passing this test verifies that the notch filter achieves at least $40\text{ dB}$ of attenuation at the target frequency.

### 5.3. NLMS Convergence Validation
The NLMS adaptive filter is validated by simulating a system identification scenario under two extreme amplitudes:
1.  **Low-amplitude condition**: Input signal scaled by $0.01$ (input variance $\sigma^2 = 10^{-4}$).
2.  **High-amplitude condition**: Input signal scaled by $100.0$ (input variance $\sigma^2 = 10^4$).

The convergence performance is evaluated by calculating the Mean Squared Error (MSE) over the final $256$ samples of a 2048-sample run:
$$\text{MSE} = \frac{1}{256} \sum_{i=1792}^{2047} e^2[i] < 0.1$$
Achieving an MSE below $0.1$ in both conditions confirms that the step-size normalization successfully ensures amplitude-invariant convergence.
