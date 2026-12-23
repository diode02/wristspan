package dev.watchvoice.groq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
        VoiceAction.Decision later = parse("{\"action\":\"alarm.set\",\"time\":\"17:30\",\"day\":\"next\",\"repeat\":[]}");
        assertEquals(VoiceAction.ALARM_SET, later.action);
        assertEquals(LocalDateTime.of(2026, 12, 21, 17, 30), later.at);
        assertEquals(LocalDateTime.of(2026, 12, 22, 7, 0),
                parse("{\"action\":\"alarm.set\",\"time\":\"07:00\",\"day\":\"next\",\"repeat\":[]}").at);
        assertEquals(LocalDateTime.of(2026, 12, 22, 14, 5),
                parse("{\"action\":\"alarm.set\",\"time\":\"14:05\",\"day\":\"next\",\"repeat\":[]}").at);
    }

    @Test public void alarmForTomorrowOrTodayMatchesTheNextClockTime() throws Exception {
        VoiceAction.Decision tomorrow =
                parse("{\"action\":\"alarm.set\",\"time\":\"08:30\",\"day\":\"tomorrow\",\"repeat\":[]}");
        assertEquals(LocalDateTime.of(2026, 12, 22, 8, 30), tomorrow.at);
        assertFalse(tomorrow.wrongDay);
        VoiceAction.Decision tonight =
                parse("{\"action\":\"alarm.set\",\"time\":\"23:00\",\"day\":\"today\",\"repeat\":[]}");
        assertEquals(LocalDateTime.of(2026, 12, 21, 23, 0), tonight.at);
        assertFalse(tonight.wrongDay);
        assertFalse(parse("{\"action\":\"alarm.set\",\"time\":\"07:00\",\"day\":\"next\",\"repeat\":[]}")
                .wrongDay);
    }

    @Test public void flagsAnAlarmTheWatchCannotRingOnTheNamedDay() throws Exception {
        // At 14:05, the next 23:00 is today, not tomorrow; the next 08:00 is tomorrow.
        VoiceAction.Decision late =
                parse("{\"action\":\"alarm.set\",\"time\":\"23:00\",\"day\":\"tomorrow\",\"repeat\":[]}");
        assertEquals(LocalDateTime.of(2026, 12, 21, 23, 0), late.at);
        assertTrue(late.wrongDay);
        assertTrue(parse("{\"action\":\"alarm.set\",\"time\":\"08:00\",\"day\":\"today\",\"repeat\":[]}")
                .wrongDay);
    }

    @Test public void repeatingAlarmStartsOnTheNextMatchingDay() throws Exception {
        // Monday 14:05: weekdays at 07:00 start Tuesday; weekends at 09:00 start Saturday.
        VoiceAction.Decision weekdays = parse("{\"action\":\"alarm.set\",\"time\":\"07:00\","
                + "\"day\":\"next\",\"repeat\":[\"monday\",\"tuesday\",\"wednesday\","
                + "\"thursday\",\"friday\"]}");
        assertEquals(0x1f, weekdays.repeatDays);
        assertEquals(LocalDateTime.of(2026, 12, 22, 7, 0), weekdays.at);
        assertFalse(weekdays.wrongDay);
        VoiceAction.Decision weekends = parse("{\"action\":\"alarm.set\",\"time\":\"09:00\","
                + "\"day\":\"next\",\"repeat\":[\"sunday\",\"saturday\",\"sunday\"]}");
        assertEquals(0x60, weekends.repeatDays);
        assertEquals(LocalDateTime.of(2026, 12, 26, 9, 0), weekends.at);
        // Later today on a matching day rings today.
        assertEquals(LocalDateTime.of(2026, 12, 21, 18, 0), parse("{\"action\":\"alarm.set\","
                + "\"time\":\"18:00\",\"day\":\"next\",\"repeat\":[\"monday\"]}").at);
        assertEquals("on weekdays", VoiceAction.repeatLabel(0x1f));
        assertEquals("on weekends", VoiceAction.repeatLabel(0x60));
        assertEquals("every day", VoiceAction.repeatLabel(0x7f));
    }

    @Test public void oneOffAlarmOnAnotherDayIsNotSet() throws Exception {
        VoiceAction.Decision friday = parse("{\"action\":\"alarm.set\",\"time\":\"07:00\","
                + "\"day\":\"other\",\"repeat\":[]}");
        assertTrue(friday.wrongDay);
        assertEquals(0, friday.repeatDays);
    }

    @Test public void rejectsInvalidAlarms() {
        reject("{\"action\":\"alarm.set\",\"time\":\"07:00\",\"day\":\"next\"}");
        reject("{\"action\":\"alarm.set\",\"time\":\"07:00\",\"day\":\"next\","
                + "\"repeat\":[\"funday\"]}");
        reject("{\"action\":\"alarm.set\",\"time\":\"07:00\",\"day\":\"next\","
                + "\"repeat\":\"monday\"}");
        reject("{\"action\":\"alarm.set\",\"time\":\"7 am\",\"day\":\"next\",\"repeat\":[]}");
        reject("{\"action\":\"alarm.set\",\"time\":\"24:00\",\"day\":\"next\",\"repeat\":[]}");
        reject("{\"action\":\"alarm.set\",\"time\":\"7:00\",\"day\":\"next\",\"repeat\":[]}");
        reject("{\"action\":\"alarm.set\",\"time\":700,\"day\":\"next\",\"repeat\":[]}");
        reject("{\"action\":\"alarm.set\"}");
        reject("{\"action\":\"alarm.set\",\"time\":\"07:00\"}");
        reject("{\"action\":\"alarm.set\",\"time\":\"07:00\",\"day\":\"friday\",\"repeat\":[]}");
        reject("{\"action\":\"alarm.set\",\"time\":\"07:00\",\"day\":\"next\",\"repeat\":[],\"note\":\"\"}");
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
