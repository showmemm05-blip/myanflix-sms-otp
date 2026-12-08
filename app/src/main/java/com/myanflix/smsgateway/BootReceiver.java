package com.myanflix.smsgateway;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (new GatewaySettings(context).enabled()) {
            try {
                context.startForegroundService(new Intent(context, GatewayService.class));
            } catch (IllegalStateException | SecurityException ignored) {
                // An OEM background policy may require opening the app to resume after a reboot.
            }
        }
    }
}
