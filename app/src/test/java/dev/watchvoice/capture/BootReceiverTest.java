package dev.watchvoice.capture;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class BootReceiverTest {
    private static final String BOOT = "android.intent.action.BOOT_COMPLETED";
    private static final String UPDATED = "android.intent.action.MY_PACKAGE_REPLACED";

    @Test public void restoresARequestedConnectionAfterBoot() {
        assertTrue(BootReceiver.shouldStart(BOOT, true, true, false));
    }

    @Test public void restoresARequestedConnectionAfterAnUpdate() {
        assertTrue(BootReceiver.shouldStart(UPDATED, true, true, false));
        assertFalse("user chose Disconnect", BootReceiver.shouldStart(UPDATED, false, true, false));
        assertFalse("already running", BootReceiver.shouldStart(UPDATED, true, true, true));
    }

    @Test public void leavesTheWatchAloneOtherwise() {
        assertFalse("user chose Disconnect", BootReceiver.shouldStart(BOOT, false, true, false));
        assertFalse("Bluetooth permission revoked", BootReceiver.shouldStart(BOOT, true, false, false));
        assertFalse("already running", BootReceiver.shouldStart(BOOT, true, true, true));
        assertFalse("other broadcast", BootReceiver.shouldStart(
                "android.intent.action.LOCKED_BOOT_COMPLETED", true, true, false));
        assertFalse("another app updated", BootReceiver.shouldStart(
                "android.intent.action.PACKAGE_REPLACED", true, true, false));
        assertFalse("no action", BootReceiver.shouldStart(null, true, true, false));
    }
}
