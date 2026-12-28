# Architecture

WristSpan has one Android application module, `app`, under the Java namespace `dev.watchvoice`.

| Package | Responsibility |
| --- | --- |
| `ui` | Recordings, playback and sharing, shopping, and Settings |
| `capture` | Foreground Bluetooth connection, packet parsing, recording processing, and DND sync |
| `audio` | Ogg/Opus encapsulation and Android PCM/WAV decoding |
| `groq` | Whisper transcription, the action schema, and response validation |
| `storage` | Local recordings, shopping persistence, and read-only audio sharing |

## Capture and actions

The watch sends Bluetooth notifications while COROS remains connected. A dedicated worker receives voice packets and finalizes Ogg recordings. A serialized processing executor decodes the audio, sends it to Groq Whisper, and saves the transcript before sending non-empty text to the action model. Network requests do not hold the recording file lock. A transcription or routing failure must not discard audio or invent a shopping action.

`VoiceAction` is the single action catalog. Each action owns its argument schema, its rules for the model, and the validation of the model's answer, so the model prompt is built from the catalog and cannot drift from what the app accepts. `RecordingProcessor.perform` runs a validated decision. To add an action, add a constant to `VoiceAction`, a case to `perform`, and tests for valid, invalid and no-action output. The request includes the phone's local date, time and weekday; the model only names a clock time or delay, and `VoiceAction` turns it into a local date and time and checks its range. The model does not read the existing shopping list or execute actions. Interrupted recordings may be classified but do not perform actions. A committed shopping change can notify Tasker locally.

## Voice takeover

COROS also receives the watch audio. When its own recognizer does not understand a command, it sends the watch a "try again" tip, and the watch starts listening again. **Answer the voice button** (Settings → Watch voice button, off by default) stops this. When a new voice session starts, `CorosTakeover` force-stops COROS through a Shizuku user service (`CorosControlService`). That service can only run `am force-stop` for the COROS package. Android restarts COROS within seconds through its notification listener, and COROS reconnects to the watch without answering the session it missed. WristSpan never relaunches COROS itself. If Shizuku is not running or not allowed, capture continues normally and Settings shows why takeover is unavailable.

`WatchActivity` follows the activity status frames the watch sends on the command channel. While an activity is open, including its start screen and pauses, WristSpan does not stop COROS and sends no voice replies; it still saves and processes the recording, as with takeover off. An open activity survives a lost link, and ends without a finish message after 10 minutes of silence on a live link. Only the state is read, not the location or heart rate in those frames, and only "open" and "ended" are logged.

With takeover on, WristSpan also answers the watch's voice screen itself (`CorosVoiceWire`). While audio arrives it sends a short hint about once a second, which keeps the watch listening, and it stops COROS again every 6 s. `LiveSpeechEnd` decodes the audio as it arrives and `SpeechEndDetector` finds the end of speech from loudness alone: 1.5 s of silence, 3 s after more than 6 s of speech, or 10 s without any speech. WristSpan then saves the recording but holds the watch session open with a "Working…" text, ignoring its later audio, because `done` would open a loading screen that hides text and notifications for about 7 s. If the detector can't decode or never fires, the dial or the 30 s limit ends the recording. After processing it sends `done`, followed for `timer.start`, `alarm.set`, `reminder.set` and `watch.open` by the watch's own intent result (the watch then shows its timer, alarm countdown, or reminder confirm screen). For `missing_time` on an alarm or reminder, and for a reminder time that has passed, it sends the watch's preset help tip for that intent instead. `ActionRunner` turns a validated decision into the outcome text and the watch message, without Android classes, so tests can run it. `watch.open` accepts only the screens in `WatchScreen`, whose codes were captured from COROS. Values are validated before anything reaches the watch: timers 1 s to 23 h 59 min 59 s, reminders up to 365 days ahead. An alarm rings the next time the clock shows its time; a repeating alarm starts on the next matching day. The model also names the day the user meant (today, tomorrow, another day, or none), and a one-off alarm whose day does not match its next ring time is not sent; the watch gets a notification saying why. When the result has no watch screen of its own (shopping, no action, a timer without a length, errors), WristSpan shows it as text on a held voice screen, which the watch closes about 8 s later. If the recording was ended with the dial, or the text is longer than 64 bytes, it sends `done` where needed and writes a watch notification (`CorosNotifyWire`) once the watch reports that its voice screen closed, about 7 s after `done`, or after 12 s at most. It skips the notification if a new recording has started. With takeover off, WristSpan sends nothing to the watch and COROS handles these commands itself. See [COROS protocol](coros-protocol.md#why-wristspan-stops-coros-instead-of-answering).

## Voice Inbox

Voice Inbox is a local view over finalized recordings and their existing transcript files. Inbox shows all finalized recordings, including those that added shopping items; source links let users move from a recording to Shopping. Search, open, copy, and playback do not send new requests or duplicate storage. Deleting a recording removes its audio and transcript but does not delete associated shopping items.

## Connection and data boundaries

`VoiceService` owns the local GATT client and the reconnect and timeout timers. It closes the client before replacing it and ignores stale callbacks. It searches for a watch that the platform already has connected. A successful connection resets the retry delay. With Bluetooth off, the service waits for the adapter state to change. User Connect/Disconnect choice is persisted. If Android stops the service, reopening WristSpan can restore the requested connection, and after a phone restart or an app update `BootReceiver` restores it without opening the app.

On supported hardware, [DND sync](dnd-sync.md) uses the **same** GATT client. Voice capture takes priority over initiating DND traffic. Keep protocol operations narrowly matched to the intended service, characteristic, and response.

Preserve package identity, launcher compatibility, data filenames, and preference keys for in-place upgrades. The audio provider is private except for temporary grants when the user explicitly shares a recording. Derive share URIs from the runtime application ID.

See [verification](verification.md) for device checks.
