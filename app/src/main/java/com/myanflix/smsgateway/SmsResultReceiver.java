package com.myanflix.smsgateway;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telephony.SmsMessage;

public final class SmsResultReceiver extends BroadcastReceiver {
    static final String SENT = "com.myanflix.smsgateway.SENT";
    static final String DELIVERED = "com.myanflix.smsgateway.DELIVERED";
    static final String JOB_ID = "jobId";

    @Override public void onReceive(Context context, Intent intent) {
        String id = intent.getStringExtra(JOB_ID);
        if (!GatewayJob.validId(id)) return;
        try (SmsResults results = new SmsResults(context)) {
            if (SENT.equals(intent.getAction())) {
                int code = getResultCode();
                results.sent(id, code == Activity.RESULT_OK ? null : "android_send_" + code);
            } else if (DELIVERED.equals(intent.getAction())) {
                byte[] pdu = intent.getByteArrayExtra("pdu");
                String format = intent.getStringExtra("format");
                if (pdu == null || format == null) return;
                SmsMessage message = SmsMessage.createFromPdu(pdu, format);
                if (message == null || !message.isStatusReportMessage()) return;
                int status = message.getStatus();
                if (status == 0) results.delivered(id, true);
                else if ("3gpp".equals(format) && status >= 0x40 && status <= 0x7f) {
                    results.delivered(id, false);
                }
            }
        }
    }
}
