package dev.watchvoice.ui;

import static dev.watchvoice.ui.UiViews.MATCH;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.watchvoice.R;
import dev.watchvoice.capture.CorosTakeover;
import dev.watchvoice.groq.GroqHealth;

import java.util.List;


public final class MainActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView inboxTab, shoppingTab;
    private LinearLayout setupPrompt, takeoverOff;
    private ShoppingPanel shoppingPanel;
    private InboxPanel inboxPanel;
    private Button statusNotice;
    private ImageButton statusIcon;
    private HealthCheck.Level shownLevel;
    private final SharedPreferences.OnSharedPreferenceChangeListener groqStatusListener =
            (preferences, key) -> updateStatus();
    private enum Page { INBOX, SHOPPING }
    private Page page = Page.INBOX;
    private boolean backRegistered;
    private final android.window.OnBackInvokedCallback onBack = () -> {
        if (page == Page.SHOPPING) showPage(Page.INBOX);
        else if (inboxPanel.isSelecting()) inboxPanel.endSelection();
    };
    private final Runnable refresh =
            new Runnable() {
                public void run() {
                    update();
                    updateStatus();
                    ui.postDelayed(this, 1200);
                }
            };
    private final UiViews views = new UiViews(this);

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        // Remove the retired channel and its notifications when upgrading from 0.9.
        getSystemService(NotificationManager.class).deleteNotificationChannel("voice_reminders");
        if (state != null) {
            String saved = state.getString("page", state.getBoolean("shopping") ? "SHOPPING" : "INBOX");
            try {
                page = Page.valueOf(saved);
            } catch (IllegalArgumentException ignored) {
                page = Page.INBOX;
            }
        }
        configureEdgeToEdge();
        LinearLayout root = views.column();
        root.setBackgroundColor(views.background());
        root.setOnApplyWindowInsetsListener(
                (v, insets) -> {
                    android.graphics.Insets bars =
                            insets.getInsets(
                                    WindowInsets.Type.systemBars()
                                            | WindowInsets.Type.displayCutout());
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return insets;
                });
        LinearLayout header = views.column();
        views.pad(header, 20, 12, 20, 10);
        root.addView(header);
        LinearLayout heading = views.row();
        views.grow(heading, views.title(getString(R.string.app_name), 28));
        statusIcon = views.icon(R.drawable.ic_status, "Status", this::openStatus);
        LinearLayout.LayoutParams statusParams =
                new LinearLayout.LayoutParams(views.dp(48), views.dp(48));
        statusParams.rightMargin = views.dp(8);
        heading.addView(statusIcon, statusParams);
        heading.addView(
                views.icon(R.drawable.ic_settings, "Settings",
                        this::openSettings),
                new LinearLayout.LayoutParams(views.dp(48), views.dp(48)));
        header.addView(heading);
        views.gap(header, 10);
        LinearLayout tabs = views.row();
        tabs.setBackground(views.shape(views.surface(), 16));
        views.pad(tabs, 4, 4, 4, 4);
        inboxTab = tab("Inbox", Page.INBOX);
        shoppingTab = tab("Shopping", Page.SHOPPING);
        views.grow(tabs, inboxTab);
        views.grow(tabs, shoppingTab);
        header.addView(tabs);
        statusNotice = views.action("", views.onWarning(), views.warning(), this::openStatus);
        statusNotice.setVisibility(View.GONE);
        LinearLayout.LayoutParams noticeParams =
                new LinearLayout.LayoutParams(MATCH, UiViews.WRAP);
        noticeParams.topMargin = views.dp(8);
        header.addView(statusNotice, noticeParams);


        setupPrompt = views.row();
        setupPrompt.setBackground(views.shape(views.surface(), 14));
        views.grow(setupPrompt, views.action("Set up your watch", views.accent(), 0,
                () -> startActivity(new Intent(this, SettingsActivity.class)
                        .putExtra(SettingsActivity.OPEN_CONNECTION, true))));
        setupPrompt.addView(views.action("Not now", views.muted(), 0, () -> {
            WatchConnection.dismissSetupPrompt(this);
            updateStatus();
        }));
        LinearLayout.LayoutParams setupParams =
                new LinearLayout.LayoutParams(MATCH, UiViews.WRAP);
        setupParams.topMargin = views.dp(8);
        header.addView(setupPrompt, setupParams);

        takeoverOff = views.column();
        takeoverOff.setBackground(views.shape(views.surface(), 14));
        views.pad(takeoverOff, 14, 12, 14, 0);
        takeoverOff.addView(views.title(getString(R.string.takeover_off_title), 15));
        TextView offDetail =
                views.label(getString(R.string.takeover_off_detail), 13, views.muted());
        views.pad(offDetail, 0, 3, 0, 0);
        takeoverOff.addView(offDetail);
        LinearLayout offActions = views.row();
        offActions.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        offActions.addView(views.action("Hide", views.muted(), 0, () -> {
            CorosTakeover.hideOffNotice(this);
            updateStatus();
        }));
        offActions.addView(views.action("Turn on", views.accent(), 0, () -> {
            // If Shizuku isn't ready, the status banner takes over and leads to the fix.
            CorosTakeover.setEnabled(this, true);
            updateStatus();
        }));
        takeoverOff.addView(offActions);
        LinearLayout.LayoutParams offParams =
                new LinearLayout.LayoutParams(MATCH, UiViews.WRAP);
        offParams.topMargin = views.dp(8);
        header.addView(takeoverOff, offParams);

        inboxPanel = new InboxPanel(this, views, state, this::syncBackCallback, this::openLinkedShopping);
        root.addView(inboxPanel.view(), new LinearLayout.LayoutParams(MATCH, 0, 1));
        shoppingPanel = new ShoppingPanel(this, views);
        root.addView(shoppingPanel.view(), new LinearLayout.LayoutParams(MATCH, 0, 1));
        setContentView(root);
        showPage(page);
        update();
    }

    @SuppressWarnings("deprecation") // Android 15+ enforces edge-to-edge for target SDK 35.
    private void configureEdgeToEdge() {
        if (android.os.Build.VERSION.SDK_INT < 35) getWindow().setDecorFitsSystemWindows(false);
    }

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    private void openStatus() {
        startActivity(new Intent(this, StatusActivity.class));
    }

    /** One icon and at most one notice: setup, the most important problem, or takeover off. */
    private void updateStatus() {
        boolean setup = WatchConnection.showSetupPrompt(this);
        setupPrompt.setVisibility(setup ? View.VISIBLE : View.GONE);
        List<HealthCheck.Item> items = HealthCheck.evaluate(PhoneHealth.read(this));
        HealthCheck.Item top = HealthCheck.top(items);
        boolean banner = !setup && top != null;
        statusNotice.setVisibility(banner ? View.VISIBLE : View.GONE);
        takeoverOff.setVisibility(!setup && !banner && page == Page.INBOX
                && CorosTakeover.showOffNotice(this) ? View.VISIBLE : View.GONE);
        if (banner) statusNotice.setText(top.title() + " · Fix");
        HealthCheck.Level level = HealthCheck.overall(items);
        if (level == shownLevel) return;
        shownLevel = level;
        boolean ok = level == HealthCheck.Level.OK;
        int tint = level == HealthCheck.Level.ERROR ? views.error()
                : ok ? views.text() : views.onWarning();
        statusIcon.setImageTintList(ColorStateList.valueOf(tint));
        statusIcon.setBackground(views.surface(ok ? views.surface() : views.warning(), 16));
        String description = ok ? "Status: all good"
                : level == HealthCheck.Level.ERROR ? "Status: problem" : "Status: needs attention";
        statusIcon.setContentDescription(description);
        statusIcon.setTooltipText(description);
    }

    private TextView tab(String name, Page tabPage) {
        TextView v = views.title(name, 15);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(views.dp(48));
        v.setOnClickListener(x -> showPage(tabPage));
        return v;
    }

    private void openLinkedShopping(String source) {
        shoppingPanel.focusRecording(source);
        showPage(Page.SHOPPING);
    }

    private void showPage(Page next) {
        page = next;
        inboxPanel.view().setVisibility(next == Page.INBOX ? View.VISIBLE : View.GONE);
        shoppingPanel.view().setVisibility(next == Page.SHOPPING ? View.VISIBLE : View.GONE);
        styleTab(inboxTab, next == Page.INBOX);
        styleTab(shoppingTab, next == Page.SHOPPING);
        if (next == Page.INBOX) {
            shoppingPanel.releasePlayer();
            shoppingPanel.focusRecording(null);
            inboxPanel.refresh();
        } else {
            inboxPanel.dismissPage();
            shoppingPanel.refresh();
        }
        updateStatus();
        syncBackCallback();
    }

    private void styleTab(TextView tab, boolean active) {
        tab.setSelected(active);
        tab.setTextColor(active ? views.accent() : views.muted());
        tab.setBackground(views.surface(active ? views.selected() : 0, 12));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("page", page.name());
        inboxPanel.saveState(out);
    }

    private void syncBackCallback() {
        boolean needsBack = page == Page.SHOPPING || inboxPanel.isSelecting();
        if (needsBack && !backRegistered) {
            getOnBackInvokedDispatcher()
                    .registerOnBackInvokedCallback(
                            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, onBack);
        } else if (!needsBack && backRegistered) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(onBack);
        }
        backRegistered = needsBack;
    }

    @Override
    public void onResume() {
        super.onResume();
        GroqHealth.preferences(this).registerOnSharedPreferenceChangeListener(groqStatusListener);
        WatchConnection.restore(this);
        updateStatus();
        ui.post(refresh);
    }

    @Override
    public void onPause() {
        GroqHealth.preferences(this).unregisterOnSharedPreferenceChangeListener(groqStatusListener);
        ui.removeCallbacks(refresh);
        inboxPanel.releasePlayer();
        shoppingPanel.releasePlayer();
        super.onPause();
    }

    @Override
    public void onDestroy() {
        if (backRegistered) getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(onBack);
        inboxPanel.close();
        super.onDestroy();
    }

    private void update() {
        if (page == Page.INBOX) inboxPanel.refresh();
        else shoppingPanel.refresh();
    }
}
