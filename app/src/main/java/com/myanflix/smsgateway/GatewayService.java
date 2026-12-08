package com.myanflix.smsgateway;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.IBinder;
import android.telephony.SignalStrength;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class GatewayService extends Service {
    static final String STOP = "com.myanflix.smsgateway.STOP";
    private static final String CHANNEL = "sms_gateway";
    private static final int NOTIFICATION_ID = 1;

    static volatile boolean active;
    static volatile String connection = "Gateway is stopped";
    static volatile String lastResult = "Waiting for an OTP request";
    private volatile boolean running;
    private volatile boolean reportedReady;
    private GatewaySettings.Config config;
    private GatewayApi api;
    private CompanySim sim;
    private ScheduledExecutorService heartbeatWorker;
    private ScheduledExecutorService jobsWorker;
    private ScheduledExecutorService resultsWorker;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        GatewaySettings settings = new GatewaySettings(this);
        if (intent != null && STOP.equals(intent.getAction())) {
            try { settings.setEnabled(false); } finally {
                running = false;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (running) return START_STICKY;
        if (!settings.enabled()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            startGatewayNotification();
            config = settings.read();
            api = new GatewayApi(config.url, config.token, config.deviceId);
        } catch (Exception e) {
            connection = "Open the app and check the gateway settings";
            stopSelf();
            return START_NOT_STICKY;
        }

        sim = new CompanySim(this);
        running = active = true;
        connection = "Connecting to MyanFlix";
        heartbeatWorker = Executors.newSingleThreadScheduledExecutor();
        jobsWorker = Executors.newSingleThreadScheduledExecutor();
        resultsWorker = Executors.newSingleThreadScheduledExecutor();
        heartbeatWorker.scheduleWithFixedDelay(this::heartbeat, 0, 25, TimeUnit.SECONDS);
        resultsWorker.scheduleWithFixedDelay(this::uploadResults, 0, 3, TimeUnit.SECONDS);
        jobsWorker.execute(this::pollJobs);
        return START_STICKY;
    }

    private void startGatewayNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(
                CHANNEL, "OTP gateway", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, GatewayService.class).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_gateway)
                .setContentTitle(getString(R.string.app_name))
                .setContentText("Listening for OTP requests")
                .setContentIntent(open)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void heartbeat() {
        if (!running) return;
        try (SmsResults results = new SmsResults(this)) {
            results.prune();
            String unavailable = sim.unavailableReason(config.simId);
            BatteryManager battery = getSystemService(BatteryManager.class);
            int level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            JSONObject data = new JSONObject()
                    .put("appVersion", "1.0.0")
                    .put("battery", Math.max(0, Math.min(100, level)))
                    .put("charging", battery.isCharging())
                    .put("pendingResults", results.pending(config.url))
                    .put("canSend", unavailable == null)
                    .put("notReadyReason", unavailable);
            ConnectivityManager network = getSystemService(ConnectivityManager.class);
            NetworkCapabilities capabilities = network.getNetworkCapabilities(network.getActiveNetwork());
            if (capabilities != null) {
                data.put("networkType", capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        ? "Wi-Fi" : "Mobile data");
            }
            if (unavailable == null) addSimDetails(data);
            responseData(api.heartbeat(data.toString()));
            if (running) {
                reportedReady = unavailable == null;
                connection = unavailable == null ? "Online · ready to send" : simStatus(unavailable);
            }
        } catch (Exception e) {
            reportedReady = false;
            if (running) connection = connectionError(e);
        }
    }

    private void addSimDetails(JSONObject data) throws Exception {
        try {
            SignalStrength signal = sim.telephony(config.simId).getSignalStrength();
            if (signal != null) data.put("signalLevel", signal.getLevel());
            String operator = sim.telephony(config.simId).getSimOperatorName();
            if (operator != null && !operator.trim().isEmpty()) {
                data.put("simOperator", operator.substring(0, Math.min(operator.length(), 64)));
            }
        } catch (SecurityException ignored) {
            // These fields are optional on the gateway API.
        }
    }

    private void pollJobs() {
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                if (!reportedReady || sim.unavailableReason(config.simId) != null) {
                    Thread.sleep(1_000);
                    continue;
                }
                JSONObject payload = responseData(api.poll());
                if (!running) return;
                JSONArray jobs = payload.getJSONArray("jobs");
                if (jobs.length() == 0) continue;
                JSONObject row = jobs.getJSONObject(0);
                GatewayJob job = new GatewayJob(row.getString("id"), row.getString("phone"),
                        row.getString("body"), Instant.parse(row.getString("expiresAt")));
                handleJob(job);
                // At most 20 submissions per minute. Wait before leasing the next job.
                Thread.sleep(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                if (!running) return;
                connection = connectionError(e);
                try { Thread.sleep(5_000); } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private void handleJob(GatewayJob job) {
        try (SmsResults results = new SmsResults(this)) {
            if (!results.begin(job.id, config.url)) return;
            String rejected = job.rejectionAt(Instant.now());
            if (rejected == null) rejected = sim.unavailableReason(config.simId);
            if (rejected != null || !running) {
                results.sent(job.id, rejected != null ? rejected : "gateway_stopped");
                return;
            }
            try {
                sim.send(config.simId, job);
                lastResult = "Submitted to Android for sending";
            } catch (SecurityException e) {
                results.sent(job.id, "sms_permission");
            } catch (RuntimeException e) {
                results.sent(job.id, "android_sms_error");
            }
        }
    }

    private void uploadResults() {
        if (!running) return;
        try (SmsResults results = new SmsResults(this)) {
            for (int index = 0; running && index < 8; index++) {
                SmsResults.Report report = results.next(config.url);
                if (report == null) return;
                JSONObject data = new JSONObject()
                        .put("status", report.status)
                        .put("occurredAt", report.time)
                        .put("errorCode", report.error);
                try {
                    responseData(api.result(report.id, data.toString()));
                    lastResult = switch (report.status) {
                        case "SENT" -> "Last OTP sent";
                        case "DELIVERED" -> "Carrier confirmed delivery";
                        case "DELIVERY_FAILED" -> "Carrier reported a delivery failure";
                        default -> "Last OTP failed to send";
                    };
                } catch (GatewayApi.HttpFailure e) {
                    if (e.status != 409) throw e;
                    lastResult = "MyanFlix already closed the last SMS job";
                }
                results.acknowledge(report);
            }
        } catch (Exception ignored) {
            // The result stays on disk and will be retried by the next tick.
        }
    }

    static String simStatus(String reason) {
        return switch (reason) {
            case "sms_permission" -> "Allow SMS permission";
            case "phone_permission" -> "Allow phone permission to select the company SIM";
            case "no_company_sim" -> "Select an active company SIM";
            case "airplane_mode" -> "Turn off airplane mode";
            default -> "Company SIM has no service";
        };
    }

    private static JSONObject responseData(String response) throws JSONException {
        JSONObject envelope = new JSONObject(response);
        if (!envelope.optBoolean("success")) throw new JSONException("MyanFlix rejected the response");
        return envelope.getJSONObject("data");
    }

    private static String connectionError(Exception e) {
        if (e instanceof GatewayApi.HttpFailure failure) {
            if (failure.status == 401 || failure.status == 403) return "Phone refused · check token or Admin pairing";
            if (failure.status == 404) return "Gateway endpoint missing · check the API address";
            if (failure.status == 429) return "MyanFlix is busy · retrying";
        }
        return "Cannot reach MyanFlix · retrying";
    }

    @Override public void onDestroy() {
        running = reportedReady = active = false;
        if (heartbeatWorker != null) heartbeatWorker.shutdownNow();
        if (jobsWorker != null) jobsWorker.shutdownNow();
        if (resultsWorker != null) resultsWorker.shutdownNow();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
