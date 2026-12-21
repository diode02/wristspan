package dev.watchvoice.ui;

import static dev.watchvoice.ui.UiViews.MATCH;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import dev.watchvoice.R;
import dev.watchvoice.capture.CorosTakeover;
import dev.watchvoice.capture.VoiceService;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/** Shows each local check with a one-tap fix, plus tools for reporting a problem. */
public final class StatusActivity extends Activity {
    private static final int REQUEST_BLUETOOTH = 51;
    private static final String ISSUES_URL = "https://github.com/diode02/wristspan/issues/new";
    private final UiViews views = new UiViews(this);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout checks;
    private Button testNotice;
    private List<HealthCheck.Item> shown;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            update();
            ui.postDelayed(this, 1_500);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT < 35) getWindow().setDecorFitsSystemWindows(false);
        LinearLayout root = views.column();
        root.setBackgroundColor(views.background());
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        LinearLayout toolbar = views.row();
        views.pad(toolbar, 12, 8, 20, 8);
        toolbar.addView(views.icon(R.drawable.ic_back, "Back", this::finish),
                new LinearLayout.LayoutParams(views.dp(48), views.dp(48)));
        TextView title = views.title("Status", 27);
        title.setAccessibilityHeading(true);
        views.pad(title, 8, 0, 0, 0);
        views.grow(toolbar, title);
        root.addView(toolbar);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = views.column();
        views.pad(content, 20, 4, 20, 22);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));

        checks = section(content, "Checks");
        LinearLayout tools = section(content, "Troubleshooting");
        testNotice = tool(tools, "Send a test notification to the watch", () -> {
            VoiceService.sendTestNotice(this);
            Toast.makeText(this, "Sent. Check your watch.", Toast.LENGTH_SHORT).show();
        });
        tool(tools, "Connection details", this::diagnostics);
        tool(tools, "Copy status for a bug report", this::copyStatus);
        tool(tools, "Report a problem ↗", () -> reportProblem(this));
        setContentView(root);
    }

    private LinearLayout section(LinearLayout content, String label) {
        TextView heading = views.title(label, 15);
        heading.setTextColor(views.muted());
        heading.setAccessibilityHeading(true);
        views.pad(heading, 2, 12, 0, 8);
        content.addView(heading);
        LinearLayout card = views.column();
        card.setBackground(views.shape(views.surface(), 20));
        views.pad(card, 16, 8, 16, 8);
        content.addView(card);
        views.gap(content, 8);
        return card;
    }

    private Button tool(LinearLayout card, String label, Runnable run) {
        Button button = views.link(label, run);
        card.addView(button, new LinearLayout.LayoutParams(MATCH, UiViews.WRAP));
        return button;
    }

    private void update() {
        List<HealthCheck.Item> items = HealthCheck.evaluate(PhoneHealth.read(this));
        testNotice.setEnabled(VoiceService.linked);
        testNotice.setAlpha(VoiceService.linked ? 1f : 0.45f);
        if (Objects.equals(items, shown)) return;
        shown = items;
        checks.removeAllViews();
        for (HealthCheck.Item item : items) checks.addView(row(item));
    }

    private View row(HealthCheck.Item item) {
        LinearLayout row = views.row();
        views.pad(row, 0, 8, 0, 8);
        View dot = new View(this);
        dot.setBackground(views.shape(levelColor(item.level()), 6));
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(views.dp(12), views.dp(12));
        dotParams.rightMargin = views.dp(12);
        row.addView(dot, dotParams);
        LinearLayout text = views.column();
        TextView name = views.title(item.title(), 16);
        text.addView(name);
        TextView detail = views.label(item.detail(), 14, views.muted());
        views.pad(detail, 0, 2, 0, 0);
        text.addView(detail);
        text.setContentDescription(levelName(item.level()) + ". " + item.title() + ". " + item.detail());
        views.grow(row, text);
        if (item.fix() != HealthCheck.Fix.NONE) {
            Button fix = views.action(item.fixLabel(), views.accent(), views.selected(),
                    () -> fix(item.fix()));
            LinearLayout.LayoutParams fixParams =
                    new LinearLayout.LayoutParams(UiViews.WRAP, UiViews.WRAP);
            fixParams.leftMargin = views.dp(10);
            row.addView(fix, fixParams);
        }
        return row;
    }

    private int levelColor(HealthCheck.Level level) {
        return switch (level) {
            case OK -> views.accent();
            case NOTE -> views.muted();
            case WARN -> views.onWarning();
            case ERROR -> views.error();
        };
    }

    private static String levelName(HealthCheck.Level level) {
        return switch (level) {
            case OK -> "OK";
            case NOTE -> "Note";
            case WARN -> "Needs attention";
            case ERROR -> "Problem";
        };
    }

    private void fix(HealthCheck.Fix fix) {
        switch (fix) {
            case ALLOW_BLUETOOTH -> requestPermissions(
                    new String[] {Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_BLUETOOTH);
            case TURN_ON_BLUETOOTH -> turnOnBluetooth();
            case GET_COROS -> open(new Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://play.google.com/store/apps/details?id=" + PhoneHealth.COROS_PACKAGE)));
            case OPEN_COROS -> open(getPackageManager()
                    .getLaunchIntentForPackage(PhoneHealth.COROS_PACKAGE));
            case CONNECT -> WatchConnection.toggle(this);
            case RECONNECT -> {
                if (VoiceService.running) VoiceService.reconnectNow(this);
                else WatchConnection.restore(this);
            }
            case OPEN_GROQ -> open(new Intent(this, SettingsActivity.class));
            case OPEN_TAKEOVER -> open(new Intent(this, SettingsActivity.class)
                    .putExtra(SettingsActivity.OPEN_TAKEOVER, true));
            case NOTIFICATIONS -> open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            case BATTERY -> requestUnrestrictedBattery(this);
            case APP_DETAILS -> appDetails(getPackageName());
            case COROS_BATTERY -> appDetails(PhoneHealth.COROS_PACKAGE);
            case DND_ACCESS -> open(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
            case NONE -> { }
        }
        update();
    }

    private void turnOnBluetooth() {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED) {
            open(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
        }
    }

    // Asks once with Android's own prompt; WristSpan must keep the watch link alive in the
    // background, which is the reason this permission exists.
    static void requestUnrestrictedBattery(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + activity.getPackageName())));
        } catch (ActivityNotFoundException e) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (ActivityNotFoundException ignored) {
                Toast.makeText(activity, "Open Android Settings → Apps → WristSpan → Battery",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void appDetails(String packageName) {
        open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + packageName)));
    }

    private void open(Intent intent) {
        if (intent == null) {
            Toast.makeText(this, "That app isn't available", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "This phone doesn't have that screen", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == REQUEST_BLUETOOTH && !PhoneHealth.bluetoothPermission(this)
                && !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)) {
            // Android stops asking after two refusals; the toggle lives in app settings.
            appDetails(getPackageName());
        }
        WatchConnection.permissionResult(this, code);
        update();
    }

    private void diagnostics() {
        String details = "Watch packets: " + VoiceService.notifications + "  ·  Voice packets: "
                + VoiceService.voicePackets + "\n\n";
        try (RandomAccessFile file = new RandomAccessFile(
                new File(getFilesDir(), "diagnostic.txt"), "r")) {
            int length = (int) Math.min(file.length(), 10000);
            byte[] bytes = new byte[length];
            file.seek(file.length() - length);
            file.readFully(bytes);
            details += new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            details += "No connection details yet.";
        }
        TextView data = views.label(details, 13, views.text());
        data.setTextIsSelectable(true);
        views.pad(data, 22, 9, 22, 12);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(data);
        new AlertDialog.Builder(this).setTitle("Connection details").setView(scroll)
                .setPositiveButton("Done", null).show();
    }

    /** App, phone and check results only: no keys, recordings, transcripts or watch IDs. */
    private String statusReport() {
        StringBuilder text = new StringBuilder()
                .append("WristSpan ").append(PhoneHealth.version(this)).append('\n')
                .append("Android ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
                .append("Phone: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append('\n')
                .append("Voice takeover: ").append(CorosTakeover.enabled(this) ? "on" : "off")
                .append('\n');
        for (HealthCheck.Item item : HealthCheck.evaluate(PhoneHealth.read(this))) {
            text.append("- ").append(levelName(item.level())).append(": ")
                    .append(item.title()).append(" · ").append(item.detail()).append('\n');
        }
        return text.toString();
    }

    private void copyStatus() {
        getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("WristSpan status", statusReport()));
        Toast.makeText(this, "Copied. Paste it into your bug report.", Toast.LENGTH_SHORT).show();
    }

    static void reportProblem(Activity activity) {
        // Fills in the issue form fields by their ids; the user still reviews before sending.
        Uri url = Uri.parse(ISSUES_URL).buildUpon()
                .appendQueryParameter("template", "bug_report.yml")
                .appendQueryParameter("phone", Build.MANUFACTURER + " " + Build.MODEL)
                .appendQueryParameter("android", "Android " + Build.VERSION.RELEASE)
                .appendQueryParameter("version", PhoneHealth.version(activity))
                .appendQueryParameter("takeover", CorosTakeover.enabled(activity) ? "Yes" : "No")
                .build();
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, url));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "Open github.com/diode02/wristspan/issues in a browser",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        WatchConnection.restore(this);
        ui.removeCallbacks(refresh);
        ui.post(refresh);
    }

    @Override protected void onPause() {
        ui.removeCallbacks(refresh);
        super.onPause();
    }
}
