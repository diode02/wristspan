package dev.watchvoice.groq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public final class EvalAnswersTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void remembersAnswersAcrossRuns() throws Exception {
        Path file = folder.getRoot().toPath().resolve("new/model.jsonl");
        new EvalAnswers(file).save("one", "Check sleep.", "{\"a\":\"1\\n2\"}", 12);
        // A run that was cut off while writing.
        Files.write(file, "{\"request\":\"tw".getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        EvalAnswers next = new EvalAnswers(file);
        assertEquals("{\"a\":\"1\\n2\"}", next.get("one").getString("response"));
        assertNotNull(next.latest("Check sleep."));
        assertNull(next.get("two"));
        next.save("three", "Open hike.", "{}", 5);
        assertNotNull(new EvalAnswers(file).get("three"));
        assertNotNull(new EvalAnswers(file).get("one"));
    }

    @Test public void anyChangeToTheRequestIsANewRequest() {
        String base = EvalAnswers.request("https://a.example", "{\"prompt\":\"x\"}", 0);
        assertEquals(base, EvalAnswers.request("https://a.example", "{\"prompt\":\"x\"}", 0));
        assertNotEquals(base, EvalAnswers.request("https://a.example", "{\"prompt\":\"y\"}", 0));
        assertNotEquals(base, EvalAnswers.request("https://b.example", "{\"prompt\":\"x\"}", 0));
        assertNotEquals(base, EvalAnswers.request("https://a.example", "{\"prompt\":\"x\"}", 1));
    }

    @Test public void readsResetTimes() {
        assertEquals(56160, EvalAnswers.seconds("15h36m0s"), 0.001);
        assertEquals(864, EvalAnswers.seconds("14m24s"), 0.001);
        assertEquals(0.547, EvalAnswers.seconds("547ms"), 0.001);
        assertEquals(12.5, EvalAnswers.seconds("12.5"), 0.001);
        assertEquals(0, EvalAnswers.seconds(null), 0);
    }

    @Test public void estimatesWhenEnoughRequestsAreBack() {
        // 65 of 100 used, all back in 15 h 36 min: one every 14 min 24 s.
        assertEquals(0, EvalAnswers.refillWait(35, 35, 100, 56160), 0);
        assertEquals(864, EvalAnswers.refillWait(36, 35, 100, 56160), 0.001);
        assertEquals(0, EvalAnswers.refillWait(5, 100, 100, 0), 0);
    }
}
