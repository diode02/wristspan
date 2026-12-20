package dev.watchvoice.capture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

    private static String checksum(String hexBody) {
        int sum = 0;
        for (int i = 0; i < hexBody.length(); i += 2)
            sum += Integer.parseInt(hexBody.substring(i, i + 2), 16);
        return String.format("%02x", sum & 255);
    }
}
