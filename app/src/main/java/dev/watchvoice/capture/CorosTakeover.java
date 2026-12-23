package dev.watchvoice.capture;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import rikka.shizuku.Shizuku;

/**
 * Voice takeover: when the watch starts a voice session, force-stop COROS through Shizuku so its
 * speech recognition cannot answer with "try again". Android restarts COROS on its own through
 * its notification listener, and COROS reconnects to the watch after the session.
 */
public final class CorosTakeover {
    public static final String ENABLED = "enabled";
    private static final String OFF_NOTICE_HIDDEN = "off_notice_hidden";
    public static volatile String status = TakeoverStatus.OFF;

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("voice_takeover", Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context context) {
        return prefs(context).getBoolean(ENABLED, false);
    }

    /** Turns takeover on or off. A hidden "off" notice comes back the next time it is off. */
    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(ENABLED, enabled).remove(OFF_NOTICE_HIDDEN).apply();
    }

    public static boolean showOffNotice(Context context) {
        SharedPreferences prefs = prefs(context);
        return TakeoverStatus.showOffNotice(prefs.contains(ENABLED),
                prefs.getBoolean(ENABLED, false), prefs.getBoolean(OFF_NOTICE_HIDDEN, false));
    }

    public static void hideOffNotice(Context context) {
        prefs(context).edit().putBoolean(OFF_NOTICE_HIDDEN, true).apply();
    }

    public static TakeoverStatus.Access access() {
        try {
            if (!Shizuku.pingBinder()) return TakeoverStatus.Access.NOT_RUNNING;
            if (Shizuku.isPreV11()) return TakeoverStatus.Access.UNSUPPORTED;
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                    ? TakeoverStatus.Access.GRANTED : TakeoverStatus.Access.NEEDS_PERMISSION;
        } catch (RuntimeException e) {
            return TakeoverStatus.Access.NOT_RUNNING;
        }
    }

    private final Context context;
    private final Consumer<String> log;
    private final Consumer<String> problemChanged;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String problem;
    private String commandFailure;
    private boolean closed;
    private final SharedPreferences prefs;
    private final ExecutorService commands = Executors.newSingleThreadExecutor();
    private final Shizuku.UserServiceArgs args;
    private volatile ICorosControl control;
    private boolean bound;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (binder == null || !binder.pingBinder()) return;
            control = ICorosControl.Stub.asInterface(binder);
            refreshStatus();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            control = null;
            bound = false;
            refreshStatus();
        }
    };
    private final Shizuku.OnBinderReceivedListener binderReceived = this::sync;
    private final Shizuku.OnBinderDeadListener binderDead = () -> {
        control = null;
        bound = false;
        refreshStatus();
    };
    private final Shizuku.OnRequestPermissionResultListener permissionResult =
            (code, result) -> sync();
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceChanged =
            (preferences, key) -> sync();

    /**
     * @param problemChanged called on the main thread with a user-facing reason when takeover is
     *     enabled but cannot work, or null when it is ready or switched off
     */
    public CorosTakeover(Context context, Consumer<String> log, Consumer<String> problemChanged) {
        this.context = context.getApplicationContext();
        this.log = log;
        this.problemChanged = problemChanged;
        prefs = prefs(this.context);
        boolean debuggable =
                (this.context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        args = new Shizuku.UserServiceArgs(new ComponentName(
                        this.context.getPackageName(), CorosControlService.class.getName()))
                .daemon(false)
                .processNameSuffix("coros_control")
                .debuggable(debuggable)
                .version(1);
    }

    /** Call on the main thread. Shizuku callbacks arrive on the main thread. */
    public void start() {
        prefs.registerOnSharedPreferenceChangeListener(preferenceChanged);
        Shizuku.addBinderReceivedListenerSticky(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);
        Shizuku.addRequestPermissionResultListener(permissionResult);
        sync();
    }

    public void close() {
        closed = true;
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceChanged);
        Shizuku.removeBinderReceivedListener(binderReceived);
        Shizuku.removeBinderDeadListener(binderDead);
        Shizuku.removeRequestPermissionResultListener(permissionResult);
        unbind();
        commands.shutdown();
        main.removeCallbacksAndMessages(null);
        status = TakeoverStatus.OFF;
    }

    /** Called when the watch starts a new voice session. Never blocks the caller. */
    public void voiceStarted() {
        if (!prefs.getBoolean(ENABLED, false)) return;
        ICorosControl current = control;
        if (current == null) {
            log.accept("VOICE_TAKEOVER unavailable: " + status);
            return;
        }
        commands.execute(() -> {
            int result;
            try {
                result = current.stopCoros();
            } catch (RemoteException | RuntimeException e) {
                result = -4;
            }
            log.accept("VOICE_TAKEOVER stopped COROS result=" + result);
            String failure = result == 0 ? null : "Could not stop COROS (code " + result + ")";
            main.post(() -> {
                if (closed) return;
                commandFailure = failure;
                refreshStatus();
            });
        });
    }

    private void sync() {
        boolean wanted = prefs.getBoolean(ENABLED, false);
        if (wanted && access() == TakeoverStatus.Access.GRANTED) {
            if (!bound) {
                try {
                    Shizuku.bindUserService(args, connection);
                    bound = true;
                } catch (RuntimeException e) {
                    log.accept("VOICE_TAKEOVER bind failed: " + e.getClass().getSimpleName());
                }
            }
        } else if (!wanted) {
            unbind();
        }
        refreshStatus();
    }

    private void unbind() {
        if (!bound) return;
        try {
            Shizuku.unbindUserService(args, connection, true);
        } catch (RuntimeException ignored) {
            // Shizuku may already be gone; the service process ends with it.
        }
        bound = false;
        control = null;
    }

    private void refreshStatus() {
        boolean enabled = prefs.getBoolean(ENABLED, false);
        if (!enabled) commandFailure = null;
        status = TakeoverStatus.of(enabled, access(), control != null, commandFailure);
        report(TakeoverStatus.problem(status));
    }

    private void report(String value) {
        if (value == null ? problem == null : value.equals(problem)) return;
        problem = value;
        problemChanged.accept(value);
    }
}
