package com.myanflix.smsgateway;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int REQUEST_GATEWAY_PERMISSIONS = 1;
    private static final int REQUEST_NOTIFICATIONS = 2;
    private static final String GATEWAY_PERMISSIONS_REQUESTED = "gatewayPermissionsRequested";
    private static final int BACKGROUND = Color.rgb(18, 17, 27);
    private static final int SURFACE = Color.rgb(31, 29, 44);
    private static final int INK = Color.rgb(248, 246, 255);
    private static final int MUTED = Color.rgb(184, 179, 203);
    private static final int ACCENT = Color.rgb(197, 177, 255);
    private static final int GREEN = Color.rgb(136, 228, 188);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            refreshStatus();
            main.postDelayed(this, 1_000);
        }
    };
    private GatewaySettings settings;
    private CompanySim companySim;
    private TextView status, detail, error;
    private Button start, stop;
    private EditText url, token;
    private Spinner sims;
    private List<SubscriptionInfo> subscriptions = Collections.emptyList();
    private boolean starting;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new GatewaySettings(this);
        companySim = new CompanySim(this);
        getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets edges = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                scroll.setPadding(edges.left, edges.top, edges.right, edges.bottom);
                return WindowInsets.CONSUMED;
            }
            return insets;
        });
        LinearLayout page = column(20);
        scroll.addView(page);
        setContentView(scroll);

        TextView brand = text("MYANFLIX", 13, ACCENT, true);
        brand.setLetterSpacing(0.15f);
        add(page, brand, 0);
        TextView title = text("SMS Gateway", 32, INK, true);
        title.setAccessibilityHeading(true);
        add(page, title, 7);

        LinearLayout health = column(16);
        health.setBackground(surface(SURFACE));
        status = text("Gateway is stopped", 18, INK, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(health, status, 0);
        detail = text("", 14, MUTED, false);
        add(health, detail, 6);
        add(page, health, 22);

        String apiHint = BuildConfig.DEBUG ? "http://192.168.1.10:3001/api" : "https://api.example.com/api";
        url = field(apiHint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(settings.url());
        fieldWithLabel(page, "MyanFlix API address", url, 22);
        token = field(settings.hasToken() ? "Token saved" : "Enter the gateway token",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        token.setSaveEnabled(false);
        fieldWithLabel(page, "Gateway token", token, 15);

        sims = new Spinner(this);
        sims.setId(View.generateViewId());
        sims.setMinimumHeight(dp(48));
        fieldWithLabel(page, "Company SIM", sims, 15);

        error = text("", 14, Color.rgb(255, 178, 184), false);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setVisibility(View.GONE);
        add(page, error, 12);

        start = button("Start gateway", ACCENT, BACKGROUND);
        stop = button("Stop gateway", SURFACE, INK);
        start.setOnClickListener(v -> startGateway());
        stop.setOnClickListener(v -> stopGateway());
        add(page, start, 20);
        add(page, stop, 9);
    }

    @Override protected void onResume() {
        super.onResume();
        loadSubscriptions();
        main.removeCallbacks(refresh);
        refresh.run();
    }

    @Override protected void onPause() {
        main.removeCallbacks(refresh);
        super.onPause();
    }

    private void loadSubscriptions() {
        int previous = selectedSim();
        int saved = previous >= 0 ? previous : settings.simId();
        subscriptions = companySim.subscriptions();
        List<String> labels = new ArrayList<>();
        labels.add(subscriptions.isEmpty() ? "No company SIM available" : "Select the company SIM");
        int selected = 0;
        for (SubscriptionInfo sim : subscriptions) {
            labels.add("SIM " + (sim.getSimSlotIndex() + 1) + " · " + sim.getDisplayName());
            if (sim.getSubscriptionId() == saved) selected = labels.size() - 1;
        }
        if (saved < 0 && subscriptions.size() == 1) selected = 1;
        ArrayAdapter<String> options = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sims.setAdapter(options);
        sims.setSelection(selected);
    }

    private int selectedSim() {
        int index = sims.getSelectedItemPosition() - 1;
        return index >= 0 && index < subscriptions.size() ? subscriptions.get(index).getSubscriptionId() : -1;
    }

    private boolean requestMissingPermissions() {
        List<String> missing = new ArrayList<>();
        if (!companySim.hasPermission(Manifest.permission.SEND_SMS)) missing.add(Manifest.permission.SEND_SMS);
        if (!companySim.hasPermission(Manifest.permission.READ_PHONE_STATE)) missing.add(Manifest.permission.READ_PHONE_STATE);
        if (missing.isEmpty()) return false;
        if (needsPermissionSettings()) {
            Intent info = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null));
            startActivity(info);
        } else {
            requestPermissions(missing.toArray(new String[0]), REQUEST_GATEWAY_PERMISSIONS);
        }
        return true;
    }

    private boolean needsPermissionSettings() {
        return getPreferences(MODE_PRIVATE).getBoolean(GATEWAY_PERMISSIONS_REQUESTED, false)
                && (permissionDialogUnavailable(Manifest.permission.SEND_SMS)
                        || permissionDialogUnavailable(Manifest.permission.READ_PHONE_STATE));
    }

    private boolean permissionDialogUnavailable(String permission) {
        return !companySim.hasPermission(permission) && !shouldShowRequestPermissionRationale(permission);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_GATEWAY_PERMISSIONS && results.length > 0) {
            getPreferences(MODE_PRIVATE).edit().putBoolean(GATEWAY_PERMISSIONS_REQUESTED, true).apply();
            loadSubscriptions();
            refreshStatus();
        }
    }

    private void offerNotificationsPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !companySim.hasPermission(Manifest.permission.POST_NOTIFICATIONS)
                && !getPreferences(MODE_PRIVATE).getBoolean("notificationAsked", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("notificationAsked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
        }
    }

    private void startGateway() {
        showError(null);
        if (requestMissingPermissions()) return;
        int simId = selectedSim();
        if (simId < 0) {
            showError("Select the SIM that should send OTP messages.");
            return;
        }
        try {
            settings.save(url.getText().toString(), token.getText().toString(), simId);
            settings.setEnabled(true);
            startForegroundService(new Intent(this, GatewayService.class));
            starting = true;
            token.setText("");
            token.setHint("Token saved");
            url.setText(settings.url());
            refreshStatus();
            main.postDelayed(() -> {
                starting = false;
                refreshStatus();
            }, 1_500);
            offerNotificationsPermission();
        } catch (IllegalArgumentException e) {
            showError(e.getMessage());
        } catch (Exception e) {
            showError("Could not start the gateway. Check your settings and try again.");
        }
    }

    private void stopGateway() {
        try {
            settings.setEnabled(false);
            stopService(new Intent(this, GatewayService.class));
        } catch (IllegalStateException e) {
            showError("Could not save the stopped state.");
        }
        starting = false;
        refreshStatus();
    }

    private void refreshStatus() {
        boolean running = GatewayService.active || starting;
        status.setTextColor(GatewayService.active && GatewayService.connection.startsWith("Online") ? GREEN : INK);
        String unavailable = running ? null : companySim.unavailableReason(selectedSim());
        String headline = running ? GatewayService.connection
                : unavailable == null ? "Gateway is stopped" : GatewayService.simStatus(unavailable);
        setLabel(status, headline);
        boolean missingPermission = unavailable != null && unavailable.endsWith("_permission");
        boolean openSettings = missingPermission && needsPermissionSettings();
        String message = running ? GatewayService.lastResult : "Ready when you start the gateway.";
        if (openSettings) {
            message = permissionDialogUnavailable(Manifest.permission.SEND_SMS)
                    ? "In App settings, allow SMS. If SMS is unavailable there, the installer must allow SMS access."
                    : "In App settings, allow Phone access so you can select the company SIM.";
        } else if (missingPermission) {
            message = "Android needs SMS access to send OTPs and Phone access to select the company SIM.";
        } else if (!running && unavailable != null) {
            message = "Set up the company phone below.";
        }
        setLabel(detail, message);
        start.setEnabled(!running);
        stop.setEnabled(running);
        url.setEnabled(!running);
        token.setEnabled(!running);
        sims.setEnabled(!running);
        String action = openSettings ? "Open app settings" : missingPermission ? "Grant permissions" : "Start gateway";
        setLabel(start, action);
    }

    private void setLabel(TextView view, String label) {
        if (!label.contentEquals(view.getText())) view.setText(label);
    }

    private void fieldWithLabel(LinearLayout page, String label, View input, int margin) {
        TextView text = text(label, 14, INK, true);
        text.setLabelFor(input.getId());
        add(page, text, margin);
        add(page, input, 5);
    }

    private void showError(String message) {
        error.setText(message);
        error.setVisibility(message == null ? View.GONE : View.VISIBLE);
    }

    private EditText field(String hint, int inputType) {
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setTextSize(16);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setHint(hint);
        field.setBackground(surface(SURFACE));
        field.setPadding(dp(14), dp(8), dp(14), dp(8));
        field.setMinimumHeight(dp(50));
        return field;
    }

    private Button button(String label, int background, int foreground) {
        Button view = new Button(this);
        view.setText(label);
        view.setAllCaps(false);
        view.setTextColor(foreground);
        view.setMinHeight(dp(48));
        view.setBackground(surface(background));
        return view;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private LinearLayout column(int padding) {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        return view;
    }

    private void add(LinearLayout parent, View child, int margin) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(margin);
        parent.addView(child, layout);
    }

    private GradientDrawable surface(int fill) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(13));
        return background;
    }

    private int dp(int pixels) {
        return Math.round(pixels * getResources().getDisplayMetrics().density);
    }
}
