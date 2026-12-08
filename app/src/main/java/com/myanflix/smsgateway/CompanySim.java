package com.myanflix.smsgateway;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.telephony.ServiceState;
import android.telephony.SmsManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import java.util.Collections;
import java.util.List;

final class CompanySim {
    private final Context context;

    CompanySim(Context context) { this.context = context; }

    boolean hasPermission(String permission) {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    List<SubscriptionInfo> subscriptions() {
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) return Collections.emptyList();
        try {
            List<SubscriptionInfo> active = context.getSystemService(SubscriptionManager.class)
                    .getActiveSubscriptionInfoList();
            return active == null ? Collections.emptyList() : active;
        } catch (SecurityException e) {
            return Collections.emptyList();
        }
    }

    String unavailableReason(int simId) {
        if (!hasPermission(Manifest.permission.SEND_SMS)) return "sms_permission";
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) return "phone_permission";
        if (subscriptions().stream().noneMatch(sim -> sim.getSubscriptionId() == simId)) return "no_company_sim";
        if (Settings.Global.getInt(context.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1) {
            return "airplane_mode";
        }
        try {
            ServiceState state = telephony(simId).getServiceState();
            if (state != null && state.getState() != ServiceState.STATE_IN_SERVICE) return "no_service";
        } catch (SecurityException ignored) {
            // The send callback is authoritative when Android hides service state.
        }
        return null;
    }

    TelephonyManager telephony(int simId) {
        return context.getSystemService(TelephonyManager.class).createForSubscriptionId(simId);
    }

    @SuppressWarnings("deprecation")
    void send(int simId, GatewayJob job) {
        SmsManager sms = Build.VERSION.SDK_INT >= 31
                ? context.getSystemService(SmsManager.class).createForSubscriptionId(simId)
                : SmsManager.getSmsManagerForSubscriptionId(simId);
        sms.sendTextMessage(job.phone, null, job.body,
                callback(job.id, SmsResultReceiver.SENT, false),
                callback(job.id, SmsResultReceiver.DELIVERED, true));
    }

    private PendingIntent callback(String id, String action, boolean allowCarrierExtras) {
        Intent intent = new Intent(context, SmsResultReceiver.class)
                .setAction(action)
                .setData(Uri.parse("myanflix-sms://result/" + id))
                .putExtra(SmsResultReceiver.JOB_ID, id);
        int mutability = allowCarrierExtras ? PendingIntent.FLAG_MUTABLE : PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_ONE_SHOT | mutability);
    }
}
