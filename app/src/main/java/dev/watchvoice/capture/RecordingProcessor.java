package dev.watchvoice.capture;

import android.content.Context;

import dev.watchvoice.audio.WavDecoder;
import dev.watchvoice.groq.GroqActions;
import dev.watchvoice.groq.GroqHealth;
import dev.watchvoice.groq.SpeechEngine;
import dev.watchvoice.groq.VoiceAction;
import dev.watchvoice.storage.RecordingFiles;
import dev.watchvoice.storage.RecordingLinks;
import dev.watchvoice.storage.ShoppingStore;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.LongFunction;

/** Runs on the processing executor. Never holds the file lock during network calls. */
final class RecordingProcessor {
    private final Context context;
    private final Consumer<String> log;
    private final Consumer<String> onOutcome;

    RecordingProcessor(Context context, Consumer<String> log, Consumer<String> onOutcome) {
        this.context = context.getApplicationContext();
        this.log = log;
        this.onOutcome = onOutcome;
    }

    /** Progress for the watch. Called on the processing executor, outside the file lock. */
    interface Progress {
        Progress NONE = new Progress() {};

        default void transcript(String text) {}

        default void outcome(String text) {}

        /**
         * Ends the watch session with the watch's own action or help screen, built for the
         * session ID. Returns false if WristSpan is not answering the watch.
         */
        default boolean answer(String label, LongFunction<byte[]> frame) {
            return false;
        }
    }

    void process(File output, boolean usableForActions) {
        process(output, usableForActions, Progress.NONE);
    }

    void process(File output, boolean usableForActions, Progress progress) {
        File scratch = null;
        try {
            if (!output.isFile()) return;
            scratch = File.createTempFile("watch-decode-", ".wav", context.getCacheDir());
            long duration = WavDecoder.decode(output, scratch);
            File wav = RecordingFiles.sidecar(output, ".wav");
            synchronized (RecordingFiles.LOCK) {
                if (!output.isFile()) return;
                if (!scratch.renameTo(wav)) throw new IOException("Could not publish WAV");
            }
            log.accept("WAV_READY file=" + wav.getName() + " durationMs=" + duration);
            try {
                if (!output.isFile()) return;
                SpeechEngine.Result result = SpeechEngine.transcribe(context, wav);
                synchronized (RecordingFiles.LOCK) {
                    if (!output.isFile()) return;
                    SpeechEngine.lastTranscript = result.text;
                    SpeechEngine.lastAction =
                            result.text.isEmpty()
                                    ? NO_SPEECH
                                    : "Checking for a supported action…";
                    // Save the transcript before the second network call, even if Android stops the
                    // service.
                    saveSpeech(output, result, null, null, SpeechEngine.lastAction, null);
                }
                if (!result.text.isEmpty()) progress.transcript(result.text);
                VoiceAction.Decision decision = null;
                String routeError = null;
                if (!result.text.isEmpty()) {
                    try {
                        decision = GroqActions.classify(context, result.text);
                    } catch (Exception e) {
                        routeError =
                                e instanceof GroqHealth.Failure failure
                                        ? failure.state.title()
                                        : "Could not check the voice action";
                        log.accept("Action classification failed: " + e.getClass().getSimpleName());
                    }
                }
                String finalOutcome;
                synchronized (RecordingFiles.LOCK) {
                    if (!output.isFile()) return;
                    String outcome;
                    String performedAction = null;
                    if (result.text.isEmpty()) outcome = NO_SPEECH;
                    else if (routeError != null) outcome = routeError + "; transcript saved";
                    else if (!usableForActions) outcome = "Interrupted recording; no action taken";
                    else if (decision == null || decision.action == VoiceAction.NONE)
                        outcome = NO_ACTION;
                    else {
                        Performed performed = perform(decision, output, progress);
                        outcome = performed.outcome;
                        performedAction = performed.action;
                    }
                    SpeechEngine.lastAction = outcome;
                    saveSpeech(output, result, decision, performedAction, outcome, routeError);
                    onOutcome.accept(outcome);
                    finalOutcome = outcome;
                    log.accept(
                            "TRANSCRIPTION_READY file="
                                    + output.getName()
                                    + " routed="
                                    + (decision != null));
                }
                progress.outcome(finalOutcome);
            } catch (Exception e) {
                synchronized (RecordingFiles.LOCK) {
                    if (!output.isFile()) return;
                    String error = e instanceof GroqHealth.Failure failure
                            ? failure.state.title() : "Could not transcribe this recording";
                    SpeechEngine.lastTranscript = "";
                    SpeechEngine.lastAction = error + "; recording saved";
                    try {
                        // Do not replace a transcript already published before action routing.
                        if (!RecordingFiles.sidecar(output, ".speech.json").isFile()) {
                            saveSpeech(output, null, null, null, SpeechEngine.lastAction, error);
                        }
                    } catch (Exception saveError) {
                        log.accept("Could not save processing status");
                    }
                    onOutcome.accept(SpeechEngine.lastAction);
                    log.accept("ASR failed: " + e.getClass().getSimpleName());
                }
                progress.outcome(SpeechEngine.lastAction);
            }
        } catch (Exception e) {
            if (output.isFile())
                log.accept("WAV conversion failed; Ogg retained: " + e.getMessage());
        } finally {
            if (scratch != null) {
                scratch.delete();
                new File(scratch.getPath() + ".partial").delete();
            }
        }
    }

    /** What an action did: the outcome shown in the app, and the action ID if it ran. */
    private static final String NO_ACTION = "No supported action found";
    private static final String NO_SPEECH = "No speech recognized";

    /** Whether this outcome means there was no command to act on. */
    static boolean nothingDone(String outcome) {
        return NO_ACTION.equals(outcome) || NO_SPEECH.equals(outcome);
    }

    private record Performed(String action, String outcome) {}

    static final String ALARM_TOO_FAR =
            "Alarm not set: the watch only takes one-off alarms for the next 24 hours. Say it the"
                    + " day before, or ask for a repeating alarm";

    /** Runs a validated decision. Called under the file lock; watch writes are only queued. */
    private Performed perform(VoiceAction.Decision decision, File output, Progress progress) {
        switch (decision.action) {
            case SHOPPING_ADD:
                try {
                    List<String> added =
                            ShoppingStore.addAll(context, decision.items, output.getName());
                    return added.isEmpty()
                            ? new Performed(null, "Already on your shopping list")
                            : new Performed(
                                    RecordingLinks.SHOPPING_ADD,
                                    "Added: " + String.join(", ", added));
                } catch (Exception e) {
                    log.accept("Shopping save failed: " + e.getClass().getSimpleName());
                    return new Performed(null, "Could not add shopping items; transcript saved");
                }
            case TIMER_START: {
                int seconds = decision.seconds;
                return progress.answer("timer", s -> CorosVoiceWire.timer(s, seconds))
                        ? new Performed(
                                decision.action.id,
                                "Timer on watch: " + VoiceAction.duration(seconds))
                        : new Performed(null, "Timer not sent to the watch");
            }
            case ALARM_SET: {
                if (decision.wrongDay)
                    // The watch only takes a one-off alarm for the next time its clock shows it,
                    // and turns anything later into a reminder. Say so instead of guessing.
                    return new Performed(null, ALARM_TOO_FAR);
                Instant at = decision.at.atZone(ZoneId.systemDefault()).toInstant();
                int repeat = decision.repeatDays;
                String label =
                        repeat == 0
                                ? when(decision.at)
                                : decision.at.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
                                        + " " + VoiceAction.repeatLabel(repeat);
                return progress.answer("alarm", s -> CorosVoiceWire.alarm(s, at, repeat))
                        ? new Performed(decision.action.id, "Alarm sent to watch: " + label)
                        : new Performed(null, "Alarm not sent to the watch");
            }
            case REMINDER_SET: {
                if (!decision.at.isAfter(LocalDateTime.now())) {
                    tip(progress, VoiceAction.REMINDER_SET);
                    return new Performed(null, "Reminder time has already passed");
                }
                Instant at = decision.at.atZone(ZoneId.systemDefault()).toInstant();
                String note = decision.note;
                String label = when(decision.at) + (note.isEmpty() ? "" : " – " + note);
                return progress.answer("reminder", s -> CorosVoiceWire.reminder(s, at, note))
                        ? new Performed(decision.action.id, "Reminder sent to watch: " + label)
                        : new Performed(null, "Reminder not sent to the watch");
            }
            case MISSING_TIME:
                tip(progress, decision.missing);
                return new Performed(
                        null,
                        decision.missing == VoiceAction.TIMER_START
                                ? "Timer needs a length"
                                : decision.missing == VoiceAction.ALARM_SET
                                        ? "Alarm needs a time"
                                        : "Reminder needs a time");
            default:
                return new Performed(null, NO_ACTION);
        }
    }

    /** Shows the watch's own "say a time" help for alarms and reminders. */
    private static void tip(Progress progress, VoiceAction missing) {
        if (missing == VoiceAction.ALARM_SET)
            progress.answer("alarm tip", s -> CorosVoiceWire.tip(
                    s, CorosVoiceWire.INTENT_ALARM, CorosVoiceWire.TIP_ALARM_TIME));
        else if (missing == VoiceAction.REMINDER_SET)
            progress.answer("reminder tip", s -> CorosVoiceWire.tip(
                    s, CorosVoiceWire.INTENT_REMINDER, CorosVoiceWire.TIP_REMINDER_TIME));
    }

    /** "Mon 21 Dec, 17:00" in the phone's language. */
    private static String when(LocalDateTime at) {
        return at.format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.getDefault()));
    }

    private static void saveSpeech(
            File output,
            SpeechEngine.Result result,
            VoiceAction.Decision decision,
            String performedAction,
            String outcome,
            String error)
            throws Exception {
        JSONObject speech =
                new JSONObject()
                        .put("text", result == null ? "" : result.text)
                        .put(
                                "confidence",
                                result == null || Double.isNaN(result.confidence)
                                        ? JSONObject.NULL
                                        : result.confidence)
                        .put("decision", decision == null ? JSONObject.NULL : decision.action.id)
                        .put(
                                RecordingLinks.PERFORMED_ACTION,
                                performedAction == null ? JSONObject.NULL : performedAction)
                        .put("action", outcome)
                        .put("error", error == null ? JSONObject.NULL : error);
        File transcript = RecordingFiles.sidecar(output, ".speech.json");
        File temporary = RecordingFiles.sidecar(output, ".speech.json.partial");
        try {
            try (FileOutputStream file = new FileOutputStream(temporary)) {
                file.write(speech.toString(2).getBytes(StandardCharsets.UTF_8));
            }
            if (!temporary.renameTo(transcript)) throw new IOException("Could not save transcript");
        } finally {
            temporary.delete();
        }
    }
}
