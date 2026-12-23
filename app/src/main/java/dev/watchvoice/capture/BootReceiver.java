package dev.watchvoice.capture;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Log;

/**
 * Restores a connection the user had requested before the phone restarted or WristSpan was
 * updated, so capture and the voice takeover alert work without opening WristSpan first.
 */
public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "WatchVoice";

    /** Android-free start rule, kept separate for unit tests. */
    static boolean shouldStart(String action, boolean requested, boolean bluetoothGranted,
            boolean alreadyRunning) {
        return (Intent.ACTION_BOOT_COMPLETED.equals(action)
                        || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))
                && requested && bluetoothGranted && !alreadyRunning;
    }

    @Override public void onReceive(Context context, Intent intent) {
        boolean bluetooth = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
        if (!shouldStart(intent.getAction(), VoiceService.connectionRequested(context),
                bluetooth, VoiceService.running)) return;
        try {
            context.startForegroundService(new Intent(context, VoiceService.class));
        } catch (IllegalStateException | SecurityException e) {
            // The user can still reconnect from the app; keep their Connect choice.
            Log.w(TAG, "Could not restore the watch connection after restart or update");
        }
    }
}
