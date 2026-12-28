package dev.watchvoice.capture;

import static org.junit.Assert.assertEquals;

import dev.watchvoice.groq.VoicePhrases;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.function.LongFunction;

/**
 * Follows every phrase from its expected decision to the Inbox text and the exact watch message,
 * and compares them with voice-commands-watch.txt. After an intended change, run with
 * UPDATE_WATCH_MESSAGES=1 and review the diff of that file.
 */
public final class VoiceCommandWatchTest {
    private static final long SESSION = 300;
    private static final ZoneOffset ZONE = ZoneOffset.ofHours(2);

    @Test public void sendsTheReviewedWatchMessages() throws Exception {
        Locale locale = Locale.getDefault();
        Locale.setDefault(Locale.UK);
        StringBuilder actual = new StringBuilder();
        try {
            Clock clock = Clock.fixed(VoicePhrases.NOW.toInstant(ZONE), ZONE);
            for (VoicePhrases.Phrase phrase : VoicePhrases.all()) {
                StringBuilder sent = new StringBuilder();
                ActionRunner.Performed done =
                        new ActionRunner(items -> items, clock, line -> {})
                                .run(phrase.decision(), new RecordingProcessor.Progress() {
                                    @Override
                                    public boolean answer(String label, LongFunction<byte[]> frame) {
                                        sent.append(label).append(' ')
                                                .append(CorosVoiceWire.hex(frame.apply(SESSION)));
                                        return true;
                                    }
                                });
                actual.append(phrase.say).append("\n    ").append(done.outcome())
                        .append("\n    ").append(sent.length() == 0 ? "text only" : sent)
                        .append('\n');
            }
        } finally {
            Locale.setDefault(locale);
        }
        if ("1".equals(System.getenv("UPDATE_WATCH_MESSAGES")))
            Files.write(Paths.get("src/test/resources/voice-commands-watch.txt"),
                    actual.toString().getBytes(StandardCharsets.UTF_8));
        else
            assertEquals(VoicePhrases.resource("/voice-commands-watch.txt"), actual.toString());
    }
}
