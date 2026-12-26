package dev.watchvoice.capture;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import dev.watchvoice.R;
import dev.watchvoice.audio.LiveSpeechEnd;
import dev.watchvoice.audio.OggOpus;
import dev.watchvoice.groq.SpeechEngine;
import dev.watchvoice.storage.RecordingFiles;
import dev.watchvoice.ui.MainActivity;
import dev.watchvoice.ui.SettingsActivity;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongFunction;

public final class VoiceService extends Service {
    public static volatile String status = "";
    public static volatile boolean running;
    /** True while the watch link is fully set up and can carry voice and notifications. */
    public static volatile boolean linked;
    public static volatile String dndStatus = "Waiting for the watch";
    public static volatile String dndLastAction = "";
    private static final UUID DND_SERVICE = UUID.fromString("6e400001-b5a3-f393-e0a9-77656c6f6f70");
    private static final UUID DND_SEND = UUID.fromString("6e400002-b5a3-f393-e0a9-77656c6f6f70");
    private static final UUID DND_RECEIVE = UUID.fromString("6e400003-b5a3-f393-e0a9-77656c6f6f70");
    public static volatile int notifications, voicePackets;
    private static final String TAG = "WatchVoice";
    private static final String ACTION_STOP = "dev.watchvoice.action.STOP_CAPTURE";
    private static final String ACTION_RECONNECT = "dev.watchvoice.action.RECONNECT";
    private static final String ACTION_TEST_NOTICE = "dev.watchvoice.action.TEST_NOTICE";
    private static final int NOTIFICATION_ID = 23;
    private static final int TAKEOVER_NOTIFICATION_ID = 24;
    private static final String TAKEOVER_CHANNEL = "voice_takeover";
    // Shizuku can take a moment to answer after the service starts; avoid false alarms.
    private static final long TAKEOVER_ALERT_DELAY_MS = 10_000;
    private static final long CONNECTION_TIMEOUT_MS = 20_000;

    public static boolean connectionRequested(Context context) {
        return context.getSharedPreferences("watch_connection", MODE_PRIVATE)
                .getBoolean("enabled", false);
    }

    public static void setConnectionRequested(Context context, boolean requested) {
        context.getSharedPreferences("watch_connection", MODE_PRIVATE)
                .edit()
                .putBoolean("enabled", requested)
                .apply();
    }

    /** COROS watches advertise as "COROS …" or, for some APEX models, "APEX …". */
    public static boolean corosName(String name) {
        if (name == null) return false;
        String normalized = name.toUpperCase(Locale.ROOT);
        return normalized.contains("COROS") || normalized.contains("APEX");
    }

    /** Skips the retry wait; ignored while a recording is in progress. */
    public static void reconnectNow(Context context) {
        if (running) context.startService(
                new Intent(context, VoiceService.class).setAction(ACTION_RECONNECT));
    }

    /** Shows a short test notification on the watch when the link is up. */
    public static void sendTestNotice(Context context) {
        if (running) context.startService(
                new Intent(context, VoiceService.class).setAction(ACTION_TEST_NOTICE));
    }

    private HandlerThread thread;
    private Handler worker;
    // All link/recording fields and timers are owned by the Bluetooth worker.
    private BluetoothGatt gatt;
    private boolean linkReady;
    private DndSync dnd;
    private BluetoothGattCharacteristic dndTx, dndRx;
    // Voice takeover replies on the watch's voice screen (see docs/coros-protocol.md).
    private volatile BluetoothGattCharacteristic voiceReply;
    private volatile BluetoothGattCharacteristic watchNotify;
    private volatile long replySession = -1;
    private long replyStartedAt, replyKeepaliveAt;
    private int replyWatchState;
    private boolean replyEndSent;
    /** The watch closed its voice screen for the current reply session. */
    private volatile boolean replyClosed;
    // Session whose recording WristSpan ended while the watch still listens. Its later audio is
    // ignored, and the voice screen stays open with WristSpan's text until the result is shown.
    private long heldSession = -1;
    private long heldSince;
    private boolean heldSilent;
    private final Runnable holdScreen = this::holdScreen;
    private static final long MAX_HOLD_MS = 25_000;
    // Ends the recording when the user stops talking; null while WristSpan is not answering.
    private LiveSpeechEnd speechEnd;
    // Outcome waiting for the watch to close its voice screen; it drops notifications before.
    private long noticeSession = -1;
    private String noticeText;
    private final Runnable sendNotice = this::sendNotice;
    private static final long NOTICE_FALLBACK_MS = 12_000;
    // COROS ends recordings itself; without it the watch would listen until finish is pressed.
    private static final long MAX_LISTEN_MS = 30_000;
    // Android restarts COROS within seconds; it rejoins a long session and asks to try again.
    private static final long COROS_RESTOP_MS = 6000;
    private long corosStoppedAt;
    private boolean apexFour;
    private boolean dndListenerRegistered;
    private final BroadcastReceiver dndListener = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            worker.post(() -> { if (!stopping) dnd.systemChanged(); });
        }
    };
    private final ReconnectBackoff retryDelay = new ReconnectBackoff();
    private final Runnable reconnect = this::connect;
    private final Runnable connectionTimeout = this::onConnectionTimeout;
    private boolean adapterListenerRegistered;
    private final BroadcastReceiver adapterListener =
            new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                        // The Bluetooth framework sends this broadcast from its own process. Query
                        // the
                        // actual adapter on our worker instead of trusting broadcast extras.
                        worker.post(VoiceService.this::onAdapterStateChanged);
                    }
                }
            };
    // COROS must keep running, and answer the watch, while an activity is open on it.
    private final WatchActivity activity = new WatchActivity();
    private boolean activityLogged;
    private RecordingProcessor processor;
    private CorosTakeover takeover;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String takeoverProblem;
    private final Runnable showTakeoverProblem = this::postTakeoverProblem;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private OggOpus recording;
    private File partial;
    private String basename;
    private long session, lastFinished = -1, lastFinishedAt;
    private int sequence = -1, missing, packets;
    private boolean beganAtStart;
    private volatile boolean stopping;
    private final Runnable idle = () -> finishRecording("Watch stopped sending audio");

    public void onCreate() {
        super.onCreate();
        thread = new HandlerThread("WatchVoiceBluetooth");
        thread.start();
        worker = new Handler(thread.getLooper());
        dnd = new DndSync(this, worker, new DndSync.Transport() {
            @Override public boolean send(byte[] data) { return writeDnd(data); }
            @Override public boolean voiceBusy() { return recording != null; }
        });
        worker.post(dnd::begin);
        takeover = new CorosTakeover(this, this::log, this::takeoverChanged);
        takeover.start();
        IntentFilter dndSignals = new IntentFilter(Intent.ACTION_SCREEN_ON);
        dndSignals.addAction(Intent.ACTION_SCREEN_OFF);
        dndSignals.addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED);
        dndSignals.addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED);
        registerReceiver(dndListener, dndSignals, Context.RECEIVER_NOT_EXPORTED);
        dndListenerRegistered = true;
        processor =
                new RecordingProcessor(
                        this,
                        this::log,
                        message -> {
                            worker.post(
                                    () -> {
                                        if (!stopping && linkReady && recording == null) {
                                            updateNotification(message);
                                        }
                                    });
                        });
        decoder.submit(
                () -> {
                    try {
                        SpeechEngine.prepare(this);
                    } catch (Exception e) {
                        SpeechEngine.status = "Speech setup failed";
                        log("ASR setup failed: " + e.getMessage());
                    }
                });
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(
                new NotificationChannel(
                        "watch_voice", "Watch connection", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(
                new NotificationChannel(
                        TAKEOVER_CHANNEL, "Voice takeover", NotificationManager.IMPORTANCE_DEFAULT));
    }

    /** Main thread. Alerts when voice takeover is switched on but cannot stop COROS. */
    private void takeoverChanged(String problem) {
        takeoverProblem = problem;
        main.removeCallbacks(showTakeoverProblem);
        if (problem == null) {
            getSystemService(NotificationManager.class).cancel(TAKEOVER_NOTIFICATION_ID);
        } else {
            main.postDelayed(showTakeoverProblem, TAKEOVER_ALERT_DELAY_MS);
        }
    }

    private void postTakeoverProblem() {
        String problem = takeoverProblem;
        if (problem == null || stopping) return;
        log("VOICE_TAKEOVER alert: " + problem);
        PendingIntent fix =
                PendingIntent.getActivity(
                        this,
                        2,
                        new Intent(this, SettingsActivity.class)
                                .putExtra(SettingsActivity.OPEN_TAKEOVER, true)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification alert = new Notification.Builder(this, TAKEOVER_CHANNEL)
                .setSmallIcon(R.drawable.ic_wristspan_notification)
                .setContentTitle("Voice takeover is paused")
                .setContentText(problem + ". The watch may ask you to try again.")
                .setStyle(new Notification.BigTextStyle().bigText(problem
                        + ". Until this is fixed, COROS also answers the watch and may ask you to try again. Tap to fix."))
                .setContentIntent(fix)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build();
        getSystemService(NotificationManager.class).notify(TAKEOVER_NOTIFICATION_ID, alert);
    }

    private Notification notification(String message) {
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        0,
                        new Intent(this, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stop = new Intent(this, VoiceService.class).setAction(ACTION_STOP);
        PendingIntent end =
                PendingIntent.getService(
                        this,
                        1,
                        stop,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, "watch_voice")
                .setSmallIcon(R.drawable.ic_wristspan_notification)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(message)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(
                        new Notification.Action.Builder(
                                        null, getString(R.string.watch_disconnect), end)
                                .build())
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            setConnectionRequested(this, false);
            worker.removeCallbacks(reconnect);
            worker.post(() -> dnd.shutdownWhenClean(this::stopSelf));
            return START_NOT_STICKY;
        }
        if (intent != null && running && ACTION_RECONNECT.equals(intent.getAction())) {
            worker.post(this::skipRetryWait);
            return START_STICKY;
        }
        if (intent != null && running && ACTION_TEST_NOTICE.equals(intent.getAction())) {
            worker.post(() -> writeNotice(getString(R.string.watch_test_notice), 0));
            return START_STICKY;
        }
        if (!connectionRequested(this) || !canConnect()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            status = getString(R.string.watch_connecting);
            try {
                startForeground(
                        NOTIFICATION_ID,
                        notification(status),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } catch (SecurityException | IllegalStateException unavailable) {
                log(
                        "Could not start foreground capture: "
                                + unavailable.getClass().getSimpleName());
                stopSelf();
                return START_NOT_STICKY;
            }
            registerReceiver(
                    adapterListener,
                    new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                    // A protected system broadcast: other apps can't send it to us.
                    Context.RECEIVER_NOT_EXPORTED);
            adapterListenerRegistered = true;
            running = true;
            notifications = 0;
            voicePackets = 0;
            worker.post(reconnect);
        }
        // If a battery manager kills the process, let Android restart the connection. A
        // restart arrives with no intent and goes through the same checks above.
        return START_STICKY;
    }

    public static void requestDisconnect(Context context) {
        setConnectionRequested(context, false);
        Intent intent = new Intent(context, VoiceService.class).setAction(ACTION_STOP);
        if (!running) return;
        try { context.startService(intent); }
        catch (IllegalStateException | SecurityException e) { context.stopService(intent); }
    }

    @SuppressLint("MissingPermission") // The existing link already passed the permission gate.
    private boolean writeDnd(byte[] packet) {
        if (stopping || gatt == null || dndTx == null || !linkReady || !canConnect()) return false;
        try {
            return gatt.writeCharacteristic(dndTx, packet,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS;
        } catch (RuntimeException e) {
            log("DND control unavailable: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean canConnect() {
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    private synchronized void log(String message) {
        Log.i(TAG, message);
        File diagnostics = new File(getFilesDir(), "diagnostic.txt");
        try (FileOutputStream stream =
                new FileOutputStream(diagnostics, diagnostics.length() < 128 * 1024)) {
            stream.write(
                    (new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date())
                                    + " "
                                    + message
                                    + "\n")
                            .getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            Log.e(TAG, "Diagnostic file could not be written");
        }
    }

    private void updateNotification(String value) {
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification(value));
    }

    private void state(String value) {
        if (stopping) return;
        status = value;
        log(value);
        updateNotification(value);
    }

    private BluetoothAdapter adapter() {
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        return manager == null ? null : manager.getAdapter();
    }

    @SuppressLint("MissingPermission") // canConnect() is checked before each connection attempt.
    private void connect() {
        worker.removeCallbacks(reconnect);
        if (stopping || gatt != null) return;
        if (!canConnect()) {
            stopSelf();
            return;
        }

        BluetoothAdapter bluetooth = adapter();
        if (bluetooth == null || !bluetooth.isEnabled()) {
            state(getString(R.string.watch_bluetooth_off));
            return; // A Bluetooth state change will wake the worker again.
        }

        try {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            List<BluetoothDevice> matches = new ArrayList<>();
            for (BluetoothDevice device : manager.getConnectedDevices(BluetoothProfile.GATT)) {
                if (corosName(device.getName())) matches.add(device);
            }
            log("Connected COROS candidates: " + matches.size());
            if (matches.size() != 1) {
                scheduleRetry(
                        matches.isEmpty()
                                ? R.string.watch_waiting_coros
                                : R.string.watch_multiple_devices);
                return;
            }
            state(getString(R.string.watch_connecting));
            BluetoothDevice watch = matches.get(0);
            String name = watch.getName();
            apexFour = name != null && name.toUpperCase(Locale.ROOT).contains("APEX 4");
            gatt = watch.connectGatt(this, false, callback, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                scheduleRetry(R.string.watch_retrying);
                return;
            }
            // Covers both the GATT connection and service discovery, even if callbacks never
            // arrive.
            worker.postDelayed(connectionTimeout, CONNECTION_TIMEOUT_MS);
        } catch (RuntimeException e) {
            log("GATT connection failed: " + e.getClass().getSimpleName());
            if (!canConnect()) stopSelf();
            else restartLink("Connection failed");
        }
    }

    private void onConnectionTimeout() {
        if (!stopping && gatt != null && !linkReady) restartLink("Connection timed out");
    }

    private void onAdapterStateChanged() {
        if (stopping) return;
        BluetoothAdapter bluetooth = adapter();
        if (bluetooth == null || !bluetooth.isEnabled()) {
            worker.removeCallbacks(reconnect);
            closeGatt();
            finishRecording("Bluetooth turned off");
            retryDelay.reset();
            state(getString(R.string.watch_bluetooth_off));
        } else if (gatt == null) {
            retryDelay.reset();
            connect();
        }
    }

    private void scheduleRetry(int summary) {
        worker.removeCallbacks(reconnect);
        if (stopping) return;
        BluetoothAdapter bluetooth = adapter();
        if (bluetooth == null || !bluetooth.isEnabled()) {
            state(getString(R.string.watch_bluetooth_off));
            return;
        }
        int delay = retryDelay.nextDelaySeconds();
        state(getString(R.string.watch_retry_with_delay, getString(summary), delay));
        worker.postDelayed(reconnect, delay * 1000L);
    }

    private void restartLink(String reason) {
        log(reason);
        closeGatt();
        finishRecording(reason);
        scheduleRetry(R.string.watch_retrying);
    }

    private void skipRetryWait() {
        if (stopping || recording != null || linkReady) return;
        log("Reconnect requested");
        retryDelay.reset();
        closeGatt();
        connect();
    }

    @SuppressLint("MissingPermission") // close must tolerate permission removal after connect.
    private void closeGatt() {
        worker.removeCallbacks(connectionTimeout);
        BluetoothGatt old = gatt;
        gatt = null; // Reject callbacks for this client before asking the platform to close it.
        linkReady = false;
        linked = false;
        dndTx = dndRx = null;
        voiceReply = null;
        watchNotify = null;
        apexFour = false;
        dnd.unlinked();
        if (old != null) {
            try {
                old.close();
            } catch (RuntimeException e) {
                log("Closing GATT client failed: " + e.getClass().getSimpleName());
            }
        }
    }

    @SuppressLint("MissingPermission") // These callbacks apply only to an active, checked client.
    private final BluetoothGattCallback callback =
            new BluetoothGattCallback() {
                @Override
                public void onConnectionStateChange(
                        BluetoothGatt client, int result, int newState) {
                    worker.post(
                            () -> {
                                if (stopping || client != gatt) return;
                                log("GATT connection status=" + result + " state=" + newState);
                                if (result != BluetoothGatt.GATT_SUCCESS
                                        || newState == BluetoothProfile.STATE_DISCONNECTED) {
                                    restartLink("Watch disconnected");
                                    return;
                                }
                                if (newState != BluetoothProfile.STATE_CONNECTED || linkReady)
                                    return;
                                state(getString(R.string.watch_discovering));
                                try {
                                    if (!client.discoverServices())
                                        restartLink("Service discovery could not start");
                                } catch (RuntimeException e) {
                                    restartLink("Service discovery could not start");
                                }
                            });
                }

                @Override
                public void onServicesDiscovered(BluetoothGatt client, int result) {
                    worker.post(
                            () -> {
                                if (stopping || client != gatt || linkReady) return;
                                if (result != BluetoothGatt.GATT_SUCCESS) {
                                    restartLink("Service discovery failed: " + result);
                                    return;
                                }
                                int registered = 0;
                                try {
                                    for (BluetoothGattService service : client.getServices()) {
                                        log("SERVICE " + service.getUuid());
                                        for (BluetoothGattCharacteristic characteristic :
                                                service.getCharacteristics()) {
                                            int properties = characteristic.getProperties();
                                            log(
                                                    "CHAR "
                                                            + characteristic.getUuid()
                                                            + " handle="
                                                            + characteristic.getInstanceId()
                                                            + " properties="
                                                            + properties);
                                            if (CorosVoiceWire.SERVICE.equals(service.getUuid())
                                                    && CorosVoiceWire.REPLY.equals(
                                                            characteristic.getUuid())
                                                    && (properties
                                                                    & BluetoothGattCharacteristic
                                                                            .PROPERTY_WRITE_NO_RESPONSE)
                                                            != 0) {
                                                voiceReply = characteristic;
                                            }
                                            if (CorosNotifyWire.NOTIFY.equals(
                                                            characteristic.getUuid())
                                                    && (properties
                                                                    & BluetoothGattCharacteristic
                                                                            .PROPERTY_WRITE_NO_RESPONSE)
                                                            != 0) {
                                                watchNotify = characteristic;
                                            }
                                            if ((properties
                                                            & (BluetoothGattCharacteristic
                                                                            .PROPERTY_NOTIFY
                                                                    | BluetoothGattCharacteristic
                                                                            .PROPERTY_INDICATE))
                                                    != 0) {
                                                // Only this app's local callback. COROS enables the
                                                // remote CCCD.
                                                boolean ok =
                                                        client.setCharacteristicNotification(
                                                                characteristic, true);
                                                log(
                                                        "REGISTER "
                                                                + characteristic.getUuid()
                                                                + " result="
                                                                + ok);
                                                if (ok) registered++;
                                            }
                                        }
                                    }
                                } catch (RuntimeException e) {
                                    restartLink("Could not subscribe to watch notifications");
                                    return;
                                }
                                if (registered == 0) {
                                    restartLink("No watch notification channels found");
                                    return;
                                }
                                worker.removeCallbacks(connectionTimeout);
                                retryDelay.reset();
                                linkReady = true;
                                activity.linked(SystemClock.elapsedRealtime());
                                linked = true;
                                configureDnd(client);
                                state(getString(R.string.watch_connected));
                            });
                }

                @Override
                public void onCharacteristicChanged(
                        BluetoothGatt client,
                        BluetoothGattCharacteristic characteristic,
                        byte[] value) {
                    byte[] copy = value.clone();
                    String uuid = characteristic.getUuid().toString();
                    int handle = characteristic.getInstanceId();
                    worker.post(
                            () -> {
                                if (!stopping && linkReady && client == gatt) {
                                    if (dndRx != null && DND_RECEIVE.equals(characteristic.getUuid())
                                            && handle == dndRx.getInstanceId() && dnd.received(copy)) return;
                                    receive(uuid, handle, copy);
                                }
                            });
                }

                @Override
                @SuppressWarnings("deprecation")
                public void onCharacteristicChanged(
                        BluetoothGatt client, BluetoothGattCharacteristic characteristic) {
                    byte[] data = characteristic.getValue();
                    if (data != null) onCharacteristicChanged(client, characteristic, data);
                }
            };

    @SuppressLint("MissingPermission") // Local callback subscription only, on the checked link.
    private void configureDnd(BluetoothGatt client) {
        if (!apexFour) {
            dndStatus = "Requires a COROS APEX 4";
            return;
        }
        try {
            BluetoothGattService service = client.getService(DND_SERVICE);
            if (service != null) {
                BluetoothGattCharacteristic send = service.getCharacteristic(DND_SEND);
                BluetoothGattCharacteristic receive = service.getCharacteristic(DND_RECEIVE);
                if (send != null && receive != null
                        && (send.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                        && (receive.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                        && client.setCharacteristicNotification(receive, true)) {
                    dndTx = send;
                    dndRx = receive;
                    dnd.linked();
                    return;
                }
            }
        } catch (RuntimeException e) {
            log("DND control channel unavailable: " + e.getClass().getSimpleName());
        }
        dndStatus = "Watch DND control unavailable";
    }

    private void receive(String uuid, int handle, byte[] data) {
        if (stopping) return;
        notifications++;
        if (notifications == 1 || notifications % 100 == 0)
            log(
                    "Notifications="
                            + notifications
                            + " voicePackets="
                            + voicePackets
                            + " latestHandle="
                            + handle);
        long now = SystemClock.elapsedRealtime();
        boolean activityFrame = activity.received(data, now);
        if (activity.open(now) != activityLogged) {
            activityLogged = !activityLogged;
            log("WATCH_ACTIVITY " + (activityLogged ? "open" : "ended"));
        }
        if (activityFrame) return;
        if (replySession >= 0 && CorosVoiceWire.isAck(data)) {
            log("VOICE_REPLY ack=" + CorosVoiceWire.hex(data) + " t+" + replyElapsed());
            return;
        }
        try {
            VoicePacket p = VoicePacket.parse(data);
            if (p == null) return;
            if (p.session == replySession && p.status != replyWatchState
                    && (p.status == 2 || p.status == 4)) {
                replyWatchState = p.status;
                if (p.status == 4) replyClosed = true;
                worker.removeCallbacks(holdScreen);
                log("VOICE_REPLY watchState=" + p.status + " t+" + replyElapsed());
            }
            if (p.status == 4 && p.session == noticeSession) {
                worker.removeCallbacks(sendNotice);
                worker.postDelayed(sendNotice, 500);
            }
            if (recording == null && p.session == heldSession) return;
            if (recording == null
                    && p.session == lastFinished
                    && SystemClock.elapsedRealtime() - lastFinishedAt < 5000) return;
            if (p.audio != null && p.audio.length > 0) {
                if (recording != null && p.session != session) finishRecording("New watch session");
                if (recording == null) {
                    // Stop COROS before it can answer this session with "try again".
                    stopCoros();
                    corosStoppedAt = SystemClock.elapsedRealtime();
                    session = p.session;
                    beginReplies();
                    sequence = -1;
                    packets = 0;
                    missing = 0;
                    beganAtStart = p.status == 1 && p.sequence == 0;
                    basename =
                            "Note-"
                                    + new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US)
                                            .format(new Date());
                    partial = new File(RecordingFiles.directory(this), basename + ".ogg.partial");
                    recording = new OggOpus(partial);
                    state("Recording from your watch…");
                    log("VOICE_CHARACTERISTIC " + uuid + " handle=" + handle);
                }
                if (p.sequence <= sequence) return;
                if (p.sequence > sequence + 1) missing += p.sequence - sequence - 1;
                sequence = p.sequence;
                packets++;
                voicePackets++;
                for (int i = 0; i < p.audio.length; i += p.frameBytes) {
                    byte[] frame = Arrays.copyOfRange(p.audio, i, i + p.frameBytes);
                    recording.add(frame);
                    if (speechEnd != null) speechEnd.add(frame);
                }
                worker.removeCallbacks(idle);
                worker.postDelayed(idle, 4000);
                if (SystemClock.elapsedRealtime() - corosStoppedAt >= COROS_RESTOP_MS) {
                    corosStoppedAt = SystemClock.elapsedRealtime();
                    stopCoros();
                }
                keepReplying();
                if (recording.frameCount() >= 18000) finishRecording("90-second recording limit");
            }
            if (recording != null && p.session == session && (p.status == 2 || p.status == 4))
                finishRecording(p.status == 2 ? "Complete" : "Cancelled on watch");
        } catch (Exception e) {
            log("Voice packet rejected: " + e.getMessage());
            if (recording != null) {
                missing++;
                finishRecording("Unsupported or damaged packet");
            }
        }
    }

    private void finishRecording(String reason) {
        worker.removeCallbacks(idle);
        stopSpeechEnd();
        if (recording == null) return;
        OggOpus writer = recording;
        recording = null;
        lastFinished = session;
        lastFinishedAt = SystemClock.elapsedRealtime();
        File output = new File(RecordingFiles.directory(this), basename + ".ogg");
        File metadata = new File(RecordingFiles.directory(this), basename + ".json");
        final int count = packets, gaps = missing, frames = writer.frameCount();
        final boolean complete = beganAtStart && gaps == 0 && "Complete".equals(reason);
        final boolean usableForActions =
                beganAtStart
                        && gaps == 0
                        && ("Complete".equals(reason) || "Cancelled on watch".equals(reason));
        try {
            writer.close();
            synchronized (RecordingFiles.LOCK) {
                if (!partial.renameTo(output))
                    throw new IOException("Could not finalize recording");
                JSONObject info =
                        new JSONObject()
                                .put("frames", frames)
                                .put("packets", count)
                                .put("missingPackets", gaps)
                                .put("durationSeconds", frames * 0.005)
                                .put("complete", complete)
                                .put("reason", reason);
                try (FileOutputStream file = new FileOutputStream(metadata)) {
                    file.write(info.toString(2).getBytes(StandardCharsets.UTF_8));
                }
            }
            if (linkReady && !stopping) {
                state(getString(R.string.watch_connected));
            }
            log(
                    "SAVED file="
                            + output.getName()
                            + " frames="
                            + frames
                            + " packets="
                            + count
                            + " gaps="
                            + gaps
                            + " complete="
                            + complete);
            RecordingProcessor.Progress progress = startReplies();
            decoder.execute(() -> processor.process(output, usableForActions, progress));
        } catch (Exception e) {
            log("Could not save recording: " + e.getMessage());
            if (linkReady && !stopping) state(getString(R.string.watch_capture_save_failed));
        }
    }

    /**
     * Worker thread. Voice replies need voice takeover: otherwise COROS answers the watch itself,
     * as it also does during an activity.
     */
    private boolean repliesEnabled() {
        return CorosTakeover.enabled(this) && !activity.open(SystemClock.elapsedRealtime());
    }

    /** Worker thread. Every stop goes through here, so COROS is never stopped in an activity. */
    private void stopCoros() {
        if (!activity.open(SystemClock.elapsedRealtime())) takeover.voiceStarted();
        else if (CorosTakeover.enabled(this)) log("VOICE_TAKEOVER skipped: activity open");
    }

    /** Worker thread. A new watch session started. */
    private void beginReplies() {
        replyWatchState = 0;
        replyClosed = false;
        heldSession = -1;
        worker.removeCallbacks(holdScreen);
        replyKeepaliveAt = 0;
        replyEndSent = false;
        replyStartedAt = SystemClock.elapsedRealtime();
        replySession = repliesEnabled() && voiceReply != null ? session : -1;
        stopSpeechEnd();
        if (replySession == session) {
            final long target = session;
            speechEnd = new LiveSpeechEnd(
                    heard -> worker.post(() -> speechEnded(target, heard)),
                    error -> log("SPEECH_END unavailable: " + error));
        }
        keepReplying();
    }

    private void stopSpeechEnd() {
        if (speechEnd == null) return;
        speechEnd.close();
        speechEnd = null;
    }

    /**
     * Worker thread. Ends the recording but not the watch session. After "done" the watch shows
     * a loading screen for about 7 s that drops text and notifications, so "done" has to wait
     * for a result that replaces that screen.
     */
    private void speechEnded(long target, boolean heard) {
        if (recording == null || session != target || replySession != target || replyEndSent)
            return;
        log("VOICE_REPLY " + (heard ? "speech ended" : "no speech") + " t+" + replyElapsed());
        heldSilent = !heard;
        heldSession = target;
        heldSince = SystemClock.elapsedRealtime();
        finishRecording("Complete");
        holdScreen();
    }

    /** Worker thread. Keeps the watch's voice screen open while a held recording is processed. */
    private void holdScreen() {
        worker.removeCallbacks(holdScreen);
        if (heldSession < 0 || heldSession != replySession || replyWatchState != 0) return;
        long now = SystemClock.elapsedRealtime();
        if (now - heldSince >= MAX_HOLD_MS) return;
        if (now - corosStoppedAt >= COROS_RESTOP_MS) {
            corosStoppedAt = now;
            stopCoros();
        }
        sendReply(heldSession, "working",
                CorosVoiceWire.text(heldSession, getString(R.string.watch_voice_working)), 0);
        worker.postDelayed(holdScreen, 1000);
    }

    /** Worker thread. Asks the watch to stop recording, as COROS does. It then reports state 2. */
    private void endListening(long target, String reason) {
        if (recording == null || session != target || replySession != target || replyEndSent)
            return;
        replyEndSent = true;
        log("VOICE_REPLY " + reason + " t+" + replyElapsed());
        sendReply(target, "done", CorosVoiceWire.done(target), 0);
    }

    /**
     * Worker thread. The watch closes a session after about 8 s without phone replies, so
     * send text while audio arrives, and end long recordings the way COROS does.
     */
    private void keepReplying() {
        if (replySession != session || recording == null || replyEndSent) return;
        long now = SystemClock.elapsedRealtime();
        if (now - replyStartedAt >= MAX_LISTEN_MS) {
            endListening(session, "listening limit reached");
            return;
        }
        if (now - replyKeepaliveAt < 1000) return;
        replyKeepaliveAt = now;
        sendReply(session, "listening",
                CorosVoiceWire.text(session, getString(R.string.watch_voice_finish_hint)), 0);
    }

    /** Worker thread. Finishes the watch session after processing, when replies are on. */
    private RecordingProcessor.Progress startReplies() {
        if (replySession != session) return RecordingProcessor.Progress.NONE;
        final long target = session;
        log("VOICE_REPLY recordingEnded t+" + replyElapsed() + (replyClosed ? " closed" : ""));
        return new RecordingProcessor.Progress() {
            private volatile boolean answered;

            @Override public boolean answer(String label, LongFunction<byte[]> frame) {
                if (replyClosed || answered || target != replySession) return false;
                byte[] done = CorosVoiceWire.done(target);
                byte[] result;
                try {
                    result = frame.apply(target);
                } catch (IllegalArgumentException e) {
                    log("VOICE_REPLY " + label + " rejected");
                    return false;
                }
                answered = true;
                // COROS sends "done", then the result about 70 ms later.
                worker.post(() -> {
                    worker.removeCallbacks(holdScreen);
                    sendReply(target, "done", done, 0);
                    worker.postDelayed(() -> sendReply(target, label, result, 0), 70);
                });
                return true;
            }

            @Override public void outcome(String text) {
                if (answered) return;
                worker.post(() -> {
                    boolean current = target == replySession;
                    if (current) worker.removeCallbacks(holdScreen);
                    worker.removeCallbacks(sendNotice);
                    if (current && heldSession == target && replyWatchState == 0) {
                        // The watch closes the screen itself about 8 s after the last text. Stop
                        // COROS once more so it can't rejoin and cover the result by then.
                        corosStoppedAt = SystemClock.elapsedRealtime();
                        stopCoros();
                        // Transcription can invent words for silence, so don't report on them.
                        if (heldSilent && RecordingProcessor.nothingDone(text)) {
                            sendReply(target, "result", CorosVoiceWire.text(
                                    target, getString(R.string.watch_voice_silent)), 0);
                            return;
                        }
                        sendReply(target, "result", CorosVoiceWire.text(target, text), 0);
                        if (CorosVoiceWire.fits(text)) return;
                    } else if (current && !replyClosed) {
                        sendReply(target, "done", CorosVoiceWire.done(target), 0);
                    }
                    // Not shown, or not in full: use a notification once the screen has closed.
                    noticeSession = target;
                    noticeText = text;
                    worker.postDelayed(sendNotice, current && replyClosed ? 500 : NOTICE_FALLBACK_MS);
                });
            }
        };
    }

    @SuppressLint("MissingPermission") // The existing link already passed the permission gate.
    private void sendReply(long target, String label, byte[] frame, int attempt) {
        if (stopping || gatt == null || voiceReply == null || !linkReady
                || target != replySession || !canConnect()) return;
        int result;
        try {
            result = gatt.writeCharacteristic(voiceReply, frame,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        } catch (RuntimeException e) {
            log("VOICE_REPLY " + label + " failed: " + e.getClass().getSimpleName());
            return;
        }
        if (result == BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY && attempt < 10) {
            worker.postDelayed(() -> sendReply(target, label, frame, attempt + 1), 50);
            return;
        }
        log("VOICE_REPLY " + label + " bytes=" + frame.length + " result=" + result
                + " t+" + replyElapsed());
    }

    /**
     * Worker thread. Shows a pending outcome as a watch notification, once the voice screen has
     * closed or the fallback delay has passed. Skipped if the user is already recording again.
     */
    private void sendNotice() {
        String text = noticeText;
        noticeSession = -1;
        noticeText = null;
        writeNotice(text, 0);
    }

    @SuppressLint("MissingPermission") // The existing link already passed the permission gate.
    private void writeNotice(String text, int attempt) {
        BluetoothGattCharacteristic target = watchNotify;
        if (text == null || recording != null || stopping || gatt == null || target == null
                || !linkReady || !canConnect()) {
            if (text != null) log("WATCH_NOTICE skipped");
            return;
        }
        byte[] frame;
        try {
            frame = CorosNotifyWire.message(getPackageName(), getString(R.string.app_name),
                    getString(R.string.app_name), text);
        } catch (IllegalArgumentException e) {
            log("WATCH_NOTICE rejected");
            return;
        }
        int result;
        try {
            result = gatt.writeCharacteristic(target, frame,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        } catch (RuntimeException e) {
            log("WATCH_NOTICE failed: " + e.getClass().getSimpleName());
            return;
        }
        if (result == BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY && attempt < 10) {
            worker.postDelayed(() -> writeNotice(text, attempt + 1), 50);
            return;
        }
        log("WATCH_NOTICE bytes=" + frame.length + " result=" + result);
    }

    private long replyElapsed() {
        return SystemClock.elapsedRealtime() - replyStartedAt;
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        stopping = true;
        running = false;
        linked = false;
        status = "";
        if (adapterListenerRegistered) unregisterReceiver(adapterListener);
        if (dndListenerRegistered) unregisterReceiver(dndListener);
        takeover.close();
        main.removeCallbacks(showTakeoverProblem);
        getSystemService(NotificationManager.class).cancel(TAKEOVER_NOTIFICATION_ID);
        worker.post(
                () -> {
                    worker.removeCallbacks(reconnect);
                    dnd.close();
                    closeGatt();
                    finishRecording("Stopped early");
                    decoder.shutdown();
                    worker.removeCallbacksAndMessages(null);
                    thread.quitSafely();
                    log("Capture service stopped");
                });
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
