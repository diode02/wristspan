package dev.watchvoice.groq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONException;
import org.junit.Test;

import java.time.LocalDateTime;
import java.util.Arrays;

/** Alarms, reminders, missing times, and shopping lists. Synthetic decisions only. */
public final class VoiceActionTimesTest {
    /** Monday 2026-12-21 14:05 on the phone. */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 21, 14, 5);

    private static VoiceAction.Decision parse(String decision) throws JSONException {
        return VoiceAction.parse("{\"decision\":" + decision + "}", NOW);
    }

    private static void reject(String decision) {
        try {
            parse(decision);
            fail("Accepted " + decision);
        } catch (JSONException expected) {
            // Rejected as required.
        }
    }

    @Test public void alarmRingsAtTheNextMatchingClockTime() throws Exception {
        VoiceAction.Decision later = parse("{\"action\":\"alarm.set\",\"time\":\"17:30\"}");
        assertEquals(VoiceAction.ALARM_SET, later.action);
        assertEquals(LocalDateTime.of(2026, 12, 21, 17, 30), later.at);
        assertEquals(LocalDateTime.of(2026, 12, 22, 7, 0),
                parse("{\"action\":\"alarm.set\",\"time\":\"07:00\"}").at);
        assertEquals(LocalDateTime.of(2026, 12, 22, 14, 5),
                parse("{\"action\":\"alarm.set\",\"time\":\"14:05\"}").at);
    }

    @Test public void rejectsInvalidAlarms() {
        reject("{\"action\":\"alarm.set\",\"time\":\"7 am\"}");
        reject("{\"action\":\"alarm.set\",\"time\":\"24:00\"}");
        reject("{\"action\":\"alarm.set\",\"time\":\"7:00\"}");
        reject("{\"action\":\"alarm.set\",\"time\":700}");
        reject("{\"action\":\"alarm.set\"}");
        reject("{\"action\":\"alarm.set\",\"time\":\"07:00\",\"note\":\"\"}");
    }

    @Test public void reminderAtADateAndTime() throws Exception {
        VoiceAction.Decision reminder = parse("{\"action\":\"reminder.set\",\"when\":{\"date\":"
                + "\"2026-12-21\",\"time\":\"17:00\"},\"note\":\"  Call   mum \"}");
        assertEquals(VoiceAction.REMINDER_SET, reminder.action);
        assertEquals(LocalDateTime.of(2026, 12, 21, 17, 0), reminder.at);
        assertEquals("Call mum", reminder.note);
    }

    @Test public void reminderAfterADelayWithoutANote() throws Exception {
        VoiceAction.Decision reminder = parse(
                "{\"action\":\"reminder.set\",\"when\":{\"in_minutes\":20},\"note\":\"\"}");
        assertEquals(LocalDateTime.of(2026, 12, 21, 14, 25), reminder.at);
        assertEquals("", reminder.note);
    }

    @Test public void rejectsInvalidReminders() {
        reject("{\"action\":\"reminder.set\",\"when\":{\"in_minutes\":0},\"note\":\"x\"}");
        reject("{\"action\":\"reminder.set\",\"when\":{\"in_minutes\":600000},\"note\":\"x\"}");
        reject("{\"action\":\"reminder.set\",\"when\":{\"in_minutes\":\"20\"},\"note\":\"x\"}");
        reject("{\"action\":\"reminder.set\",\"when\":{\"date\":\"21/12/2026\",\"time\":\"17:00\"},"
                + "\"note\":\"x\"}");
        reject("{\"action\":\"reminder.set\",\"when\":{\"date\":\"2028-01-01\",\"time\":\"17:00\"},"
                + "\"note\":\"x\"}");
        reject("{\"action\":\"reminder.set\",\"when\":{\"date\":\"2026-12-21\"},\"note\":\"x\"}");
        reject("{\"action\":\"reminder.set\",\"when\":{\"in_minutes\":5,\"date\":\"2026-12-21\"},"
                + "\"note\":\"x\"}");
        reject("{\"action\":\"reminder.set\",\"when\":{\"in_minutes\":5}}");
        reject("{\"action\":\"reminder.set\",\"when\":{\"in_minutes\":5},\"note\":\"a\\nb\"}");
        reject("{\"action\":\"reminder.set\",\"when\":{\"in_minutes\":5},\"note\":\""
                + "x".repeat(VoiceAction.MAX_NOTE_LENGTH + 1) + "\"}");
    }

    @Test public void missingTimeNamesTheTimedAction() throws Exception {
        assertEquals(VoiceAction.REMINDER_SET,
                parse("{\"action\":\"missing_time\",\"request\":\"reminder.set\"}").missing);
        assertEquals(VoiceAction.ALARM_SET,
                parse("{\"action\":\"missing_time\",\"request\":\"alarm.set\"}").missing);
        assertEquals(VoiceAction.TIMER_START,
                parse("{\"action\":\"missing_time\",\"request\":\"timer.start\"}").missing);
        reject("{\"action\":\"missing_time\",\"request\":\"shopping.add\"}");
        reject("{\"action\":\"missing_time\"}");
    }

    @Test public void shoppingKeepsEveryItem() throws Exception {
        VoiceAction.Decision list = parse(
                "{\"action\":\"shopping.add\",\"items\":[\"milk\",\"eggs\",\"bread\"]}");
        assertEquals(Arrays.asList("milk", "eggs", "bread"), list.items);
    }

    @Test public void instructionsCoverEveryAction() {
        String rules = VoiceAction.instructions();
        for (VoiceAction action : VoiceAction.values())
            assertTrue(action.id, rules.contains(action.id + ": "));
        assertTrue(rules.contains("[\"milk\", \"eggs\", \"bread\"]"));
        assertTrue(rules.contains("We need milk"));
    }
}
