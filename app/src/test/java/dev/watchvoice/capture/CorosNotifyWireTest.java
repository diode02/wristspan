package dev.watchvoice.capture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class CorosNotifyWireTest {
    @Test public void encodesLikeCorosNotifications() {
        assertEquals("7900ff000b6465762e6578616d706c6510074578616d706c65200b5469746c653a48656c6c"
                        + "6f30010000",
                CorosVoiceWire.hex(
                        CorosNotifyWire.message("dev.example", "Example", "Title", "Hello")));
    }

    @Test public void staysInOnePacket() {
        byte[] frame = CorosNotifyWire.message(
                "dev.watchvoice.wristspan", "WristSpan", "WristSpan", "Added: " + "milk, ".repeat(80));
        assertTrue(frame.length <= CorosNotifyWire.MAX_FRAME);
        assertEquals(0x30, frame[frame.length - 4] & 255);
    }

    @Test public void rejectsOversizedPackages() {
        assertThrows(IllegalArgumentException.class,
                () -> CorosNotifyWire.message("x".repeat(65), "A", "B", "C"));
    }
}
