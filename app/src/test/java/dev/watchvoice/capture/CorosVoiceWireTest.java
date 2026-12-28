package dev.watchvoice.capture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.watchvoice.groq.WatchScreen;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public final class CorosVoiceWireTest {
    @Test public void encodesTextReply() {
        // Synthetic session 300 (varint ac 02), state 3, text "Hi".
        assertEquals("c300010910ac0218032a024869"
                        + checksum("00010910ac0218032a024869"),
                CorosVoiceWire.hex(CorosVoiceWire.text(300, "Hi")));
    }

    @Test public void encodesDone() {
        assertEquals("c300010410011804" + checksum("00010410011804"),
                CorosVoiceWire.hex(CorosVoiceWire.done(1)));
    }

    @Test public void encodesTimerLikeCoros() {
        // Same layout as a captured COROS timer result, with synthetic session IDs.
        assertEquals("c30002120010ac021802200d2a09070a05088f0210780083",
                CorosVoiceWire.hex(CorosVoiceWire.timer(300, 120)));
        assertEquals("c30002120010011802200d2a0a080a06088f0210982a0023",
                CorosVoiceWire.hex(CorosVoiceWire.timer(1, 5400)));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsZeroTimer() {
        CorosVoiceWire.timer(1, 0);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsDayLongTimer() {
        CorosVoiceWire.timer(1, CorosVoiceWire.MAX_TIMER_SECONDS + 1);
    }

    @Test public void recognisesAcks() {
        assertTrue(CorosVoiceWire.isAck(new byte[] {(byte) 0xc3, 0, 1, 1, 2}));
        assertFalse(CorosVoiceWire.isAck(new byte[] {(byte) 0xc2, 0, 1, 1, 2}));
        assertFalse(CorosVoiceWire.isAck(new byte[] {(byte) 0xc3, 0, 1, 1}));
    }

    @Test public void fitsLongTextOnCharacterBoundaries() {
        assertEquals("Added: oat milk", CorosVoiceWire.fit("  Added:\n oat   milk ", 64));
        String fitted = CorosVoiceWire.fit("ééééééééééééééééééééééééééééééééééééééé", 20);
        assertTrue(fitted.endsWith("…"));
        assertTrue(fitted.getBytes(StandardCharsets.UTF_8).length <= 20);
        assertEquals(0, fitted.replace("…", "").replace("é", "").length());
        byte[] frame = CorosVoiceWire.text(1, "x".repeat(500));
        assertTrue(frame.length <= CorosVoiceWire.MAX_TEXT_BYTES + 16);
    }

    @Test public void knowsWhichTextsFitTheVoiceScreen() {
        assertTrue(CorosVoiceWire.fits("Added: milk, eggs"));
        assertTrue(CorosVoiceWire.fits("Working…"));
        assertTrue(CorosVoiceWire.fits("é".repeat(CorosVoiceWire.MAX_TEXT_BYTES / 2)));
        assertFalse(CorosVoiceWire.fits("é".repeat(CorosVoiceWire.MAX_TEXT_BYTES / 2 + 1)));
        assertFalse(CorosVoiceWire.fits(ActionRunner.ALARM_TOO_FAR));
    }

    private static String checksum(String hexBody) {
        int sum = 0;
        for (int i = 0; i < hexBody.length(); i += 2)
            sum += Integer.parseInt(hexBody.substring(i, i + 2), 16);
        return String.format("%02x", sum & 255);
    }

    // Times from capture 2026-12-20e: 07:00 and 17:00 on 2026-12-21 at UTC+2.
    private static final java.time.Instant SEVEN_AM = java.time.Instant.parse("2026-12-21T05:00:00Z");
    private static final java.time.Instant FIVE_PM = java.time.Instant.parse("2026-12-21T15:00:00Z");

    @Test public void encodesAlarmLikeCoros() {
        assertEquals(409294800L, CorosVoiceWire.watchTime(SEVEN_AM));
        assertEquals("c300021a0010ac02180220012a110f0a08080110d0af95c3010a0308830200fc",
                CorosVoiceWire.hex(CorosVoiceWire.alarm(300, SEVEN_AM)));
    }

    @Test public void encodesRepeatingAlarmLikeCoros() {
        // Capture 2026-12-23: "7 am every weekday", next ring Thu 2026-12-24 07:00 at UTC+2,
        // week_repeat 0x1f (Monday bit 0 … Sunday bit 6). Session ID is synthetic.
        java.time.Instant thursday = java.time.Instant.parse("2026-12-24T05:00:00Z");
        assertEquals("c300021c0010ac02180220012a13110a08080110d098a5c3010a05088302101f002c",
                CorosVoiceWire.hex(CorosVoiceWire.alarm(300, thursday, 0x1f)));
        assertEquals(CorosVoiceWire.hex(CorosVoiceWire.alarm(300, SEVEN_AM)),
                CorosVoiceWire.hex(CorosVoiceWire.alarm(300, SEVEN_AM, 0)));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsInvalidRepeatDays() {
        CorosVoiceWire.alarm(300, SEVEN_AM, 0x80);
    }

    @Test public void encodesReminderLikeCoros() {
        assertEquals("c30002240010ac02180220ff012a1a100a08080110f0c897c3010a04080210080843616c6c"
                        + "206d6f6dcd",
                CorosVoiceWire.hex(CorosVoiceWire.reminder(300, FIVE_PM, "Call mom")));
        assertEquals("c30002160010ac02180220ff012a0c0a0a08080110f0c897c301008e",
                CorosVoiceWire.hex(CorosVoiceWire.reminder(300, FIVE_PM, "  ")));
    }

    private static void assertOpens(WatchScreen screen, String payload) {
        // Layout and codes from captures 2026-12-26; the session ID (300) is synthetic.
        String body = "0002" + String.format("%02x", payload.length() / 2) + "00" + payload;
        assertEquals(screen.name(), "c3" + body + checksum(body),
                CorosVoiceWire.hex(CorosVoiceWire.open(300, screen)));
    }

    @Test public void opensWatchScreensLikeCoros() {
        String daily = "10ac02180220062a1a180a0608810210%s0a0e08920210ffffffffffffffffff0100";
        assertOpens(WatchScreen.SLEEP, String.format(daily, "8602"));
        assertOpens(WatchScreen.WEATHER, String.format(daily, "8e02"));
        assertOpens(WatchScreen.HEART_RATE, String.format(daily, "8502"));
        assertOpens(WatchScreen.HEART_RATE_BROADCAST, String.format(daily, "8a04"));
        assertOpens(WatchScreen.NAVIGATION, String.format(daily, "8d04"));
        assertOpens(WatchScreen.FLASHLIGHT, "10ac02180220062a110f0a0608810210a4040a05089202100100");
    }

    @Test public void opensActivityStartScreensLikeCoros() {
        String sport = "10ac02180220052a100e0a0508800210%s0a05089202100100";
        assertOpens(WatchScreen.RUN, "10ac02180220052a0e0c0a030880020a05089202100100");
        assertOpens(WatchScreen.TRAIL_RUN, String.format(sport, "02"));
        assertOpens(WatchScreen.HIKE, String.format(sport, "04"));
        assertOpens(WatchScreen.WALK, String.format(sport, "05"));
        assertOpens(WatchScreen.STRENGTH, String.format(sport, "17"));
    }

    @Test public void encodesKnownTipsOnly() {
        assertEquals("c300012d10ac0220ff012a2576635f7365745f72656d696e6465725f7469702c76615f6461"
                        + "696c795f6e6f74655f74697076",
                CorosVoiceWire.hex(CorosVoiceWire.tip(300, CorosVoiceWire.INTENT_REMINDER,
                        CorosVoiceWire.TIP_REMINDER_TIME)));
        assertThrows(IllegalArgumentException.class,
                () -> CorosVoiceWire.tip(300, 255, "Call mum,now"));
    }

    @Test public void rejectsTimesBeforeTheWatchEpoch() {
        assertThrows(IllegalArgumentException.class,
                () -> CorosVoiceWire.alarm(1, java.time.Instant.parse("2013-12-31T23:59:59Z")));
    }
}
