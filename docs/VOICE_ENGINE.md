# CONTROL voice entry and replies

## Speak entry points

- Main screen microphone and floating orb: tap to start Android `SpeechRecognizer`.
- Persistent Speak notification: optional shortcut that opens the voice overlay. It does not keep the microphone running.
- Quick Settings tile and default assistant gesture: open the same voice overlay with listening enabled.

The previous acoustic `Hey Control` background listener could open speech recognition after the beginning of an utterance. On a Samsung A21s this caused intermittent recognition and ignored commands. The listener is no longer started by the app. `HeyControlWakeWordEngine` remains in the source tree for experiments but is not part of the active voice path.

## Recognition and reply

`StreamingSpeechRecognizer` wraps the installed Android recognition service. It emits partial text for display and routes only a final result (or a rescued partial result after a recognizer error). If Android has no compatible recognition service, the app can open the system speech input activity.

`ControlVoiceEngine` uses Android `TextToSpeech` by default. The selected voice and language depend on the voices installed on the phone; offline speech requires the relevant voice data. Cartesia playback is available only when an API key is configured. Sarvam and ElevenLabs appear as enum placeholders and are not connected to working providers.

After a command runs, the app waits for TTS completion before another microphone session. The spoken reply can be interrupted when the user starts a new voice command.
