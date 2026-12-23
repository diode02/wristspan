package dev.watchvoice.capture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.watchvoice.capture.TakeoverStatus.Access;
import org.junit.Test;

public final class TakeoverStatusTest {
    @Test public void switchedOffIsOffWhateverShizukuDoes() {
        for (Access access : Access.values()) {
            assertEquals(TakeoverStatus.OFF, TakeoverStatus.of(false, access, true, "failure"));
            assertEquals(TakeoverStatus.OFF,
                    TakeoverStatus.forSettings(false, false, access, true, "Ready"));
            assertFalse(TakeoverStatus.needsShizukuApp(false, access));
            assertFalse(TakeoverStatus.needsPermission(false, access));
        }
    }

    @Test public void serviceStatusFollowsShizukuSetup() {
        assertEquals(TakeoverStatus.NOT_RUNNING,
                TakeoverStatus.of(true, Access.NOT_RUNNING, false, null));
        assertEquals(TakeoverStatus.UNSUPPORTED,
                TakeoverStatus.of(true, Access.UNSUPPORTED, false, null));
        assertEquals(TakeoverStatus.NEEDS_PERMISSION,
                TakeoverStatus.of(true, Access.NEEDS_PERMISSION, false, null));
        assertEquals(TakeoverStatus.CONNECTING, TakeoverStatus.of(true, Access.GRANTED, false, null));
        assertEquals(TakeoverStatus.READY, TakeoverStatus.of(true, Access.GRANTED, true, null));
    }

    @Test public void failedStopIsReportedUntilAStopSucceeds() {
        String failure = "Could not stop COROS (code 1)";
        assertEquals(failure, TakeoverStatus.of(true, Access.GRANTED, true, failure));
        // A lost Shizuku connection outranks an older command failure.
        assertEquals(TakeoverStatus.NOT_RUNNING,
                TakeoverStatus.of(true, Access.NOT_RUNNING, false, failure));
    }

    @Test public void alertsOnlyWhenTheUserMustAct() {
        assertNull(TakeoverStatus.problem(TakeoverStatus.OFF));
        assertNull(TakeoverStatus.problem(TakeoverStatus.READY));
        assertEquals(TakeoverStatus.NOT_RUNNING, TakeoverStatus.problem(TakeoverStatus.NOT_RUNNING));
        assertEquals(TakeoverStatus.NEEDS_PERMISSION,
                TakeoverStatus.problem(TakeoverStatus.NEEDS_PERMISSION));
        assertEquals(TakeoverStatus.CONNECTING, TakeoverStatus.problem(TakeoverStatus.CONNECTING));
        assertEquals("Could not stop COROS (code -1)",
                TakeoverStatus.problem("Could not stop COROS (code -1)"));
    }

    @Test public void settingsGuidesSetupInOrder() {
        assertEquals(TakeoverStatus.NOT_INSTALLED,
                TakeoverStatus.forSettings(true, false, Access.NOT_RUNNING, true, "x"));
        assertEquals(TakeoverStatus.START_AND_RETURN,
                TakeoverStatus.forSettings(true, true, Access.NOT_RUNNING, true, "x"));
        assertEquals(TakeoverStatus.UNSUPPORTED,
                TakeoverStatus.forSettings(true, true, Access.UNSUPPORTED, true, "x"));
        assertEquals(TakeoverStatus.NEEDS_PERMISSION,
                TakeoverStatus.forSettings(true, true, Access.NEEDS_PERMISSION, true, "x"));
        assertEquals(TakeoverStatus.WAITING_FOR_WATCH,
                TakeoverStatus.forSettings(true, true, Access.GRANTED, false, "Ready"));
        assertEquals(TakeoverStatus.READY,
                TakeoverStatus.forSettings(true, true, Access.GRANTED, true, TakeoverStatus.READY));
        // A Shizuku fork under another package: the server runs, so don't ask to install.
        assertEquals(TakeoverStatus.READY,
                TakeoverStatus.forSettings(true, false, Access.GRANTED, true, TakeoverStatus.READY));
        assertEquals(TakeoverStatus.NEEDS_PERMISSION,
                TakeoverStatus.forSettings(true, false, Access.NEEDS_PERMISSION, true, "x"));
    }

    @Test public void settingsButtonsMatchTheMissingStep() {
        assertTrue(TakeoverStatus.needsShizukuApp(true, Access.NOT_RUNNING));
        assertTrue(TakeoverStatus.needsShizukuApp(true, Access.UNSUPPORTED));
        assertFalse(TakeoverStatus.needsShizukuApp(true, Access.NEEDS_PERMISSION));
        assertFalse(TakeoverStatus.needsShizukuApp(true, Access.GRANTED));
        assertTrue(TakeoverStatus.needsPermission(true, Access.NEEDS_PERMISSION));
        assertFalse(TakeoverStatus.needsPermission(true, Access.NOT_RUNNING));
        assertFalse(TakeoverStatus.needsPermission(true, Access.GRANTED));
    }

    @Test public void controlServiceOnlyTargetsCoros() {
        assertEquals("com.yf.smart.coros.dist", CorosControlService.COROS_PACKAGE);
    }

    @Test public void mentionsTakeoverBeingOffOnlyToPeopleWhoUsedIt() {
        assertTrue(TakeoverStatus.showOffNotice(true, false, false));
        assertFalse("never set up", TakeoverStatus.showOffNotice(false, false, false));
        assertFalse("on", TakeoverStatus.showOffNotice(true, true, false));
        assertFalse("hidden", TakeoverStatus.showOffNotice(true, false, true));
    }
}
