package dev.watchvoice.capture;

import dev.watchvoice.groq.VoiceAction;
import dev.watchvoice.groq.WatchScreen;
import dev.watchvoice.storage.RecordingLinks;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Carries out a validated decision. Free of Android classes, so tests can follow a phrase to the
 * exact watch message without a phone.
 */
final class ActionRunner {
    /** Adds items to the shopping list and returns the new ones. */
    interface Shopping {
        List<String> add(List<String> items) throws Exception;
    }

    private final Shopping shopping;
    private final Clock clock;
    private final Consumer<String> log;

    ActionRunner(Shopping shopping, Clock clock, Consumer<String> log) {
        this.shopping = shopping;
        this.clock = clock;
        this.log = log;
    }

    /** What an action did: the action ID if it ran, and the outcome shown in the app. */
    record Performed(String action, String outcome) {}

    static final String ALARM_TOO_FAR =
            "Alarm not set: the watch only takes one-off alarms for the next 24 hours. Say it the"
                    + " day before, or ask for a repeating alarm";

    /** Runs a validated decision. Called under the file lock; watch writes are only queued. */
    Performed run(VoiceAction.Decision decision, RecordingProcessor.Progress progress) {
        switch (decision.action) {
            case SHOPPING_ADD:
                try {
                    List<String> added = shopping.add(decision.items);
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
                Instant at = decision.at.atZone(clock.getZone()).toInstant();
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
                if (!decision.at.isAfter(LocalDateTime.now(clock))) {
                    tip(progress, VoiceAction.REMINDER_SET);
                    return new Performed(null, "Reminder time has already passed");
                }
                Instant at = decision.at.atZone(clock.getZone()).toInstant();
                String note = decision.note;
                String label = when(decision.at) + (note.isEmpty() ? "" : " – " + note);
                return progress.answer("reminder", s -> CorosVoiceWire.reminder(s, at, note))
                        ? new Performed(decision.action.id, "Reminder sent to watch: " + label)
                        : new Performed(null, "Reminder not sent to the watch");
            }
            case WATCH_OPEN: {
                WatchScreen screen = decision.screen;
                return progress.answer("open", s -> CorosVoiceWire.open(s, screen))
                        ? new Performed(decision.action.id, "Opened on watch: " + screen.label)
                        : new Performed(null, screen.label + " not opened on the watch");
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
                return new Performed(null, RecordingProcessor.NO_ACTION);
        }
    }

    /** Shows the watch's own "say a time" help for alarms and reminders. */
    private static void tip(RecordingProcessor.Progress progress, VoiceAction missing) {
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
}
