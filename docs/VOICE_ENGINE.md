# CONTROL Voice & Wake-Word Architecture Documentation

## 1. Voice Engine Evaluation (2025–2026)

| Engine | Architecture | Latency (TTFA) | English / Hindi / Hinglish | Offline | Android Integration |
|---|---|---|---|---|---|
| **Cartesia Sonic (`sonic-2`)** | Cloud Streaming PCM | ~40–90 ms | Strong cross-lingual English, Hindi & Hinglish | No | Direct HTTP/WebSocket raw `pcm_s16le` (24 kHz) into `AudioTrack(MODE_STREAM)` |
| **Sarvam AI Bulbul Flash** | Cloud Streaming | <250 ms | Best-in-class native Indian Hindi & Romanized Hinglish | No | Kotlin OkHttp streaming client |
| **ElevenLabs Flash v2.5** | Cloud Streaming | ~100 ms | Broad multilingual, cinematic voice expressiveness | No | OkHttp chunked stream |
| **On-Device Deep Male Neural TTS** | Local Android TTS + Phrase Cache | <10 ms (cached) / ~60 ms (local) | Full `en-IN`, `en-US`, `hi-IN` offline support | **Yes** | Built-in `TextToSpeech` tuned to deep masculine profile (`pitch=0.88`, `rate=0.98`) |

### Selected Hybrid Voice Architecture
- **Default (Zero-Setup / Offline-First)**: On-device deep masculine neural voice (`ControlVoiceEngine`) with automatic male voice selection (`en-IN` / `hi-IN` / `en-US`) and in-memory PCM phrase caching.
- **Ultra-Low-Latency Commercial Upgrade**: Pluggable **Cartesia Sonic**, **Sarvam Bulbul**, and **ElevenLabs Flash** providers in `ControlVoiceEngine.kt` streaming raw PCM directly into `AudioTrack(MODE_STREAM)` with automatic fallback to local offline TTS on network error.
- **Barge-In Interruption**: `StreamingSpeechRecognizer.onSpeechBargeIn` immediately calls `ControlVoiceEngine.stop()` the millisecond the user begins speaking.

## 2. Ultra-Low-Latency Wake-Word Engine (`"Hey Control"` / `"Control"`)

### Comparative Evaluation
| Engine | Typical CPU Load | RAM Footprint | Offline | Licensing |
|---|---|---|---|---|
| **CONTROL Native Acoustic KWS + VAD** (Implemented) | <1% single core | <2 MB | 100% Offline | Apache-2.0 / Open |
| **Sherpa-ONNX KWS** (Pluggable via `ExternalKwsModel`) | 1–3% single core | 5–15 MB | 100% Offline | Apache-2.0 |
| **openWakeWord (ONNX)** (Pluggable via `ExternalKwsModel`) | 2–5% single core | 10–20 MB | 100% Offline | Apache-2.0 |
| **Picovoice Porcupine** | 0.5–1.5% single core | 1–3 MB | Requires key handshake | Commercial ($6k+/yr) |

### Audio Pipeline Design (`HeyControlWakeWordEngine.kt`)
1. **16 kHz, 16-bit PCM Mono `AudioRecord`** (`VOICE_RECOGNITION` source) reading 20 ms frames (320 samples).
2. **Hardware DSP**: Automatically enables `AcousticEchoCanceler`, `NoiseSuppressor`, and `AutomaticGainControl` when supported by the Android chipset.
3. **3-Second Rolling Ring Buffer (`RollingPcmRingBuffer`)**: Preserves 48,000 samples of pre-roll audio so zero syllables of `"Hey Control, open WhatsApp"` are ever clipped.
4. **Zero-Pause Transition**: Detection triggers immediate visual orb illumination + `VibrationEffect.EFFECT_CLICK` haptic feedback and begins streaming command recognition with zero acknowledgement delay.
