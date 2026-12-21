package dev.watchvoice.ui;

import android.Manifest;
import android.app.ActivityManager;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;

import dev.watchvoice.capture.CorosTakeover;
import dev.watchvoice.capture.DndSettings;
import dev.watchvoice.capture.TakeoverStatus;
import dev.watchvoice.capture.VoiceService;
import dev.watchvoice.groq.GroqHealth;

/** Reads the phone's state for {@link HealthCheck}; local checks only, no network. */
final class PhoneHealth {
    static final String COROS_PACKAGE = "com.yf.smart.coros.dist";
    static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    private PhoneHealth() {}

    static HealthCheck.Snapshot read(Context context) {
        boolean permission = bluetoothPermission(context);
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        boolean bluetoothOn = permission && adapter != null && adapter.isEnabled();
        PackageManager packages = context.getPackageManager();
        boolean coros = installed(packages, COROS_PACKAGE);
        boolean takeover = CorosTakeover.enabled(context);
        String takeoverStatus = !takeover ? TakeoverStatus.OFF
                : TakeoverStatus.forSettings(true, installed(packages, SHIZUKU_PACKAGE),
                        CorosTakeover.access(), VoiceService.running, CorosTakeover.status);
        PowerManager power = context.getSystemService(PowerManager.class);
        ActivityManager activities = context.getSystemService(ActivityManager.class);
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        boolean dndSync = Build.VERSION.SDK_INT >= 35
                && DndSettings.prefs(context).getBoolean(DndSettings.ENABLED, false);
        return new HealthCheck.Snapshot(
                permission,
                bluetoothOn,
                coros,
                bluetoothOn && !VoiceService.linked ? corosWatches(context, manager) : -1,
                VoiceService.connectionRequested(context),
                VoiceService.running,
                VoiceService.linked,
                VoiceService.status,
                GroqHealth.current(context),
                takeover,
                takeoverStatus,
                notifications.areNotificationsEnabled(),
                power.isIgnoringBatteryOptimizations(context.getPackageName()),
                activities.isBackgroundRestricted(),
                !coros || power.isIgnoringBatteryOptimizations(COROS_PACKAGE),
                dndSync,
                notifications.isNotificationPolicyAccessGranted());
    }

    /** "0.22 (22)", as the bug report form asks for it. */
    static String version(Context context) {
        try {
            android.content.pm.PackageInfo info = context.getPackageManager().getPackageInfo(
                    context.getPackageName(), PackageManager.PackageInfoFlags.of(0));
            return info.versionName + " (" + info.getLongVersionCode() + ")";
        } catch (PackageManager.NameNotFoundException e) {
            return "unknown";
        }
    }

    static boolean bluetoothPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean installed(PackageManager packages, String name) {
        try {
            packages.getPackageInfo(name, PackageManager.PackageInfoFlags.of(0));
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static int corosWatches(Context context, BluetoothManager manager) {
        if (manager == null || !bluetoothPermission(context)) return -1;
        try {
            int count = 0;
            for (BluetoothDevice device : manager.getConnectedDevices(BluetoothProfile.GATT)) {
                if (VoiceService.corosName(device.getName())) count++;
            }
            return count;
        } catch (SecurityException e) {
            return -1;
        }
    }
}
