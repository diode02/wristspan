package dev.watchvoice.capture;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class BootReceiverTest {
    private static final String BOOT = "android.intent.action.BOOT_COMPLETED";

    @Test public void restoresARequestedConnectionAfterBoot() {
        assertTrue(BootReceiver.shouldStart(BOOT, true, true, false));
    }

    @Test public void leavesTheWatchAloneOtherwise() {
        assertFalse("user chose Disconnect", BootReceiver.shouldStart(BOOT, false, true, false));
        assertFalse("Bluetooth permission revoked", BootReceiver.shouldStart(BOOT, true, false, false));
        assertFalse("already running", BootReceiver.shouldStart(BOOT, true, true, true));
        assertFalse("other broadcast", BootReceiver.shouldStart(
                "android.intent.action.LOCKED_BOOT_COMPLETED", true, true, false));
        assertFalse("no action", BootReceiver.shouldStart(null, true, true, false));
    }
}
