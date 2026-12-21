package dev.watchvoice.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import dev.watchvoice.capture.TakeoverStatus;
import dev.watchvoice.groq.GroqHealth;
import dev.watchvoice.ui.HealthCheck.Fix;
import dev.watchvoice.ui.HealthCheck.Item;
import dev.watchvoice.ui.HealthCheck.Level;
import dev.watchvoice.ui.HealthCheck.Snapshot;

import java.util.List;
import org.junit.Test;

public final class HealthCheckTest {
    private static Snapshot healthy() {
        return new Snapshot(true, true, true, 1, true, true, true, "Connected",
                GroqHealth.CONNECTED, false, TakeoverStatus.OFF, true, true, false, true,
                false, false);
    }

    private static Snapshot with(java.util.function.UnaryOperator<Object[]> change) {
        Snapshot h = healthy();
        Object[] f = {h.bluetoothPermission(), h.bluetoothOn(), h.corosInstalled(),
                h.corosWatches(), h.connectionRequested(), h.serviceRunning(), h.linked(),
                h.linkStatus(), h.groq(), h.takeoverEnabled(), h.takeoverStatus(),
                h.notificationsOn(), h.batteryUnrestricted(), h.backgroundRestricted(),
                h.corosBatteryUnrestricted(), h.dndSyncOn(), h.dndAccess()};
        f = change.apply(f);
        return new Snapshot((boolean) f[0], (boolean) f[1], (boolean) f[2], (int) f[3],
                (boolean) f[4], (boolean) f[5], (boolean) f[6], (String) f[7],
                (GroqHealth) f[8], (boolean) f[9], (String) f[10], (boolean) f[11],
                (boolean) f[12], (boolean) f[13], (boolean) f[14], (boolean) f[15],
                (boolean) f[16]);
    }

    @Test public void healthyPhoneIsAllGood() {
        List<Item> items = HealthCheck.evaluate(healthy());
        assertEquals(Level.OK, HealthCheck.overall(items));
        assertNull(HealthCheck.top(items));
        for (Item item : items) assertEquals(item.title(), Level.OK, item.level());
    }

    @Test public void bluetoothOffIsTheTopProblem() {
        List<Item> items = HealthCheck.evaluate(with(f -> {
            f[1] = false; f[5] = true; f[6] = false; f[7] = "Bluetooth is off"; f[3] = -1;
            return f;
        }));
        Item top = HealthCheck.top(items);
        assertEquals(Level.ERROR, top.level());
        assertEquals(Fix.TURN_ON_BLUETOOTH, top.fix());
    }

    @Test public void missingPermissionComesBeforeBluetoothOff() {
        Item top = HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[0] = false; f[1] = false; return f;
        })));
        assertEquals(Fix.ALLOW_BLUETOOTH, top.fix());
    }

    @Test public void corosWithoutWatchAsksToOpenCoros() {
        Item top = HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[3] = 0; f[6] = false; f[7] = "Waiting for COROS"; return f;
        })));
        assertEquals(Level.WARN, top.level());
        assertEquals(Fix.OPEN_COROS, top.fix());
    }

    @Test public void stoppedServiceOffersReconnect() {
        Item top = HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[5] = false; f[6] = false; return f;
        })));
        assertEquals(Level.ERROR, top.level());
        assertEquals(Fix.RECONNECT, top.fix());
    }

    @Test public void notConnectedOffersConnect() {
        Item top = HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[4] = false; f[5] = false; f[6] = false; return f;
        })));
        assertEquals(Fix.CONNECT, top.fix());
    }

    @Test public void rejectedGroqKeyIsAnError() {
        Item top = HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[8] = GroqHealth.REJECTED; return f;
        })));
        assertEquals(Level.ERROR, top.level());
        assertEquals(Fix.OPEN_GROQ, top.fix());
    }

    @Test public void uncheckedGroqKeyIsNotAProblem() {
        assertEquals(Level.OK, HealthCheck.overall(HealthCheck.evaluate(with(f -> {
            f[8] = GroqHealth.NOT_CHECKED; return f;
        }))));
    }

    @Test public void takeoverIsHiddenWhenOffAndWarnsWhenPaused() {
        for (Item item : HealthCheck.evaluate(healthy())) {
            assertFalse(item.title().startsWith("Watch voice button"));
        }
        Item top = HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[9] = true; f[10] = "Start Shizuku to use voice takeover"; return f;
        })));
        assertEquals(Fix.OPEN_TAKEOVER, top.fix());
        assertEquals(Level.WARN, top.level());
    }

    @Test public void notificationsOffMattersMoreWithTakeover() {
        Item plain = HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[11] = false; return f;
        })));
        assertEquals(Level.WARN, plain.level());
        Item takeover = HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[11] = false; f[9] = true; f[10] = TakeoverStatus.READY; return f;
        })));
        assertEquals(Level.ERROR, takeover.level());
    }

    @Test public void batteryChecks() {
        assertEquals(Fix.BATTERY, HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[12] = false; return f;
        }))).fix());
        assertEquals(Fix.APP_DETAILS, HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[13] = true; return f;
        }))).fix());
    }

    @Test public void corosBatteryIsANoteThatNeverChangesTheIcon() {
        List<Item> items = HealthCheck.evaluate(with(f -> { f[14] = false; return f; }));
        assertTrue(items.stream().anyMatch(i -> i.level() == Level.NOTE));
        assertEquals(Level.OK, HealthCheck.overall(items));
    }

    @Test public void dndAccessOnlyCheckedWhenSyncIsOn() {
        Item top = HealthCheck.top(HealthCheck.evaluate(with(f -> {
            f[15] = true; f[16] = false; return f;
        })));
        assertEquals(Fix.DND_ACCESS, top.fix());
    }
}
