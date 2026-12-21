package dev.watchvoice.groq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public final class VoiceActionTimerTest {
    private static VoiceAction.Decision parse(String decision) throws JSONException {
        return VoiceAction.parse("{\"decision\":" + decision + "}",
                java.time.LocalDateTime.of(2026, 12, 21, 14, 5));
    }

    private static void reject(String decision) {
        try {
            parse(decision);
            fail("Accepted " + decision);
        } catch (JSONException expected) {
            // Rejected as required.
        }
    }

    @Test public void acceptsATimerLength() throws Exception {
        VoiceAction.Decision timer = parse("{\"action\":\"timer.start\",\"duration_seconds\":120}");
        assertEquals(VoiceAction.TIMER_START, timer.action);
        assertEquals(120, timer.seconds);
        assertTrue(timer.items.isEmpty());
        assertEquals(VoiceAction.MAX_TIMER_SECONDS, parse("{\"action\":\"timer.start\","
                + "\"duration_seconds\":" + VoiceAction.MAX_TIMER_SECONDS + "}").seconds);
    }

    @Test public void rejectsInvalidTimers() {
        reject("{\"action\":\"timer.start\",\"duration_seconds\":0}");
        reject("{\"action\":\"timer.start\",\"duration_seconds\":-5}");
        reject("{\"action\":\"timer.start\",\"duration_seconds\":86400}");
        reject("{\"action\":\"timer.start\",\"duration_seconds\":99999999999}");
        reject("{\"action\":\"timer.start\",\"duration_seconds\":1.5}");
        reject("{\"action\":\"timer.start\",\"duration_seconds\":\"120\"}");
        reject("{\"action\":\"timer.start\"}");
        reject("{\"action\":\"timer.start\",\"duration_seconds\":60,\"items\":[]}");
    }

    @Test public void schemaAndInstructionsDescribeTimers() throws Exception {
        JSONObject schema = VoiceAction.TIMER_START.schema();
        assertEquals("integer", schema.getJSONObject("properties")
                .getJSONObject("duration_seconds").getString("type"));
        String rules = VoiceAction.instructions();
        assertTrue(rules.contains("timer.start"));
        assertTrue(rules.contains(String.valueOf(VoiceAction.MAX_TIMER_SECONDS)));
    }

    @Test public void formatsDurations() {
        assertEquals("45 s", VoiceAction.duration(45));
        assertEquals("2 min", VoiceAction.duration(120));
        assertEquals("1 h 30 min", VoiceAction.duration(5400));
        assertEquals("1 h 1 s", VoiceAction.duration(3601));
        assertEquals("23 h 59 min 59 s", VoiceAction.duration(VoiceAction.MAX_TIMER_SECONDS));
    }
}
