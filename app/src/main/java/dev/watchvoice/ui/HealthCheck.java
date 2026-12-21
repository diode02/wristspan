package dev.watchvoice.ui;

import dev.watchvoice.capture.TakeoverStatus;
import dev.watchvoice.groq.GroqHealth;

import java.util.ArrayList;
import java.util.List;

/** Android-free rules that turn the phone's current state into ordered status checks. */
final class HealthCheck {
    /** NOTE rows are shown but never change the home icon: Android can't tell if they matter. */
    enum Level { OK, NOTE, WARN, ERROR }

    enum Fix {
        NONE, ALLOW_BLUETOOTH, TURN_ON_BLUETOOTH, GET_COROS, OPEN_COROS, CONNECT, RECONNECT,
        OPEN_GROQ, OPEN_TAKEOVER, NOTIFICATIONS, BATTERY, APP_DETAILS, COROS_BATTERY, DND_ACCESS
    }

    record Item(String title, String detail, Level level, Fix fix, String fixLabel) {}

    /** What the screen observed; -1 watches means Bluetooth could not be asked. */
    record Snapshot(
            boolean bluetoothPermission,
            boolean bluetoothOn,
            boolean corosInstalled,
            int corosWatches,
            boolean connectionRequested,
            boolean serviceRunning,
            boolean linked,
            String linkStatus,
            GroqHealth groq,
            boolean takeoverEnabled,
            String takeoverStatus,
            boolean notificationsOn,
            boolean batteryUnrestricted,
            boolean backgroundRestricted,
            boolean corosBatteryUnrestricted,
            boolean dndSyncOn,
            boolean dndAccess) {}

    private HealthCheck() {}

    static List<Item> evaluate(Snapshot s) {
        List<Item> items = new ArrayList<>();
        boolean bluetoothUsable = s.bluetoothPermission() && s.bluetoothOn();
        if (!s.bluetoothPermission()) {
            items.add(new Item("Bluetooth access needed",
                    "Allow Nearby devices so WristSpan can reach the watch.",
                    Level.ERROR, Fix.ALLOW_BLUETOOTH, "Allow"));
        } else if (!s.bluetoothOn()) {
            items.add(new Item("Bluetooth is off", "The watch reconnects when it's on.",
                    Level.ERROR, Fix.TURN_ON_BLUETOOTH, "Turn on"));
        } else {
            items.add(new Item("Bluetooth", "On", Level.OK, Fix.NONE, null));
        }

        if (!s.corosInstalled()) {
            items.add(new Item("COROS app not found",
                    "WristSpan works alongside the COROS app, which pairs the watch.",
                    Level.ERROR, Fix.GET_COROS, "Get COROS"));
        } else if (bluetoothUsable && !s.linked() && s.corosWatches() == 0) {
            items.add(new Item("COROS isn't connected to the watch",
                    "Open COROS so it connects the watch, then WristSpan joins in.",
                    Level.WARN, Fix.OPEN_COROS, "Open COROS"));
        } else if (bluetoothUsable && !s.linked() && s.corosWatches() > 1) {
            items.add(new Item("More than one COROS watch connected",
                    "Keep just one watch connected in COROS.",
                    Level.WARN, Fix.OPEN_COROS, "Open COROS"));
        } else {
            items.add(new Item("COROS app", s.corosWatches() > 0 || s.linked()
                    ? "Connected to the watch" : "Installed", Level.OK, Fix.NONE, null));
        }

        items.add(link(s, bluetoothUsable));
        items.add(groq(s.groq()));

        if (s.takeoverEnabled()) {
            String problem = TakeoverStatus.problem(s.takeoverStatus());
            items.add(problem == null
                    ? new Item("Watch voice button", "Ready", Level.OK, Fix.NONE, null)
                    : new Item("Watch voice button needs attention", problem,
                            Level.WARN, Fix.OPEN_TAKEOVER, "Fix"));
        }

        items.add(s.notificationsOn()
                ? new Item("Notifications", "On", Level.OK, Fix.NONE, null)
                : new Item("Notifications are off", s.takeoverEnabled()
                        ? "WristSpan can't tell you when the voice button stops working."
                        : "WristSpan can't show its connection status.",
                        s.takeoverEnabled() ? Level.ERROR : Level.WARN,
                        Fix.NOTIFICATIONS, "Turn on"));

        if (s.backgroundRestricted()) {
            items.add(new Item("Background use is restricted",
                    "Android stops WristSpan in the background. Set battery use to Unrestricted.",
                    Level.ERROR, Fix.APP_DETAILS, "App settings"));
        } else if (!s.batteryUnrestricted()) {
            items.add(new Item("Battery optimization is on",
                    "Android may stop WristSpan while the screen is off.",
                    Level.WARN, Fix.BATTERY, "Allow"));
        } else {
            items.add(new Item("Battery", "Unrestricted", Level.OK, Fix.NONE, null));
        }

        if (s.corosInstalled() && !s.corosBatteryUnrestricted()) {
            items.add(new Item("COROS battery optimization is on",
                    "If the watch often disconnects, set COROS battery use to Unrestricted.",
                    Level.NOTE, Fix.COROS_BATTERY, "COROS settings"));
        }

        if (s.dndSyncOn()) {
            items.add(s.dndAccess()
                    ? new Item("Do Not Disturb sync", "Access allowed", Level.OK, Fix.NONE, null)
                    : new Item("Do Not Disturb access needed",
                            "Allow Do Not Disturb access so WristSpan can match the watch.",
                            Level.WARN, Fix.DND_ACCESS, "Allow"));
        }
        return items;
    }

    private static Item link(Snapshot s, boolean bluetoothUsable) {
        if (!s.connectionRequested()) {
            return new Item("Watch not connected", "Connect to receive voice recordings.",
                    Level.WARN, Fix.CONNECT, "Connect");
        }
        if (s.linked()) {
            return new Item("Watch", "Connected", Level.OK, Fix.NONE, null);
        }
        if (!s.serviceRunning()) {
            return new Item("Watch connection stopped", "Android closed the connection.",
                    Level.ERROR, Fix.RECONNECT, "Reconnect");
        }
        String status = s.linkStatus() == null || s.linkStatus().isEmpty()
                ? "Connecting…" : s.linkStatus();
        return new Item("Watch connecting", status, Level.WARN,
                bluetoothUsable ? Fix.RECONNECT : Fix.NONE, bluetoothUsable ? "Retry now" : null);
    }

    private static Item groq(GroqHealth groq) {
        return switch (groq) {
            case CONNECTED -> new Item("Groq transcription", groq.title(), Level.OK, Fix.NONE, null);
            case NOT_CHECKED -> new Item("Groq transcription", groq.title(), Level.OK,
                    Fix.OPEN_GROQ, "Check");
            case MISSING, INVALID, REJECTED, FORBIDDEN ->
                    new Item(groq.title(), groq.detail(), Level.ERROR, Fix.OPEN_GROQ, "Settings");
            default -> new Item(groq.title(), groq.detail(), Level.WARN, Fix.OPEN_GROQ, "Settings");
        };
    }

    /** The worst level among the items that may change the home icon. */
    static Level overall(List<Item> items) {
        Level worst = Level.OK;
        for (Item item : items) {
            if (item.level() == Level.NOTE) continue;
            if (item.level().compareTo(worst) > 0) worst = item.level();
        }
        return worst;
    }

    /** The first, most important problem for the home banner, or null when all is well. */
    static Item top(List<Item> items) {
        Level worst = overall(items);
        if (worst == Level.OK) return null;
        for (Item item : items) {
            if (item.level() == worst) return item;
        }
        return null;
    }
}
