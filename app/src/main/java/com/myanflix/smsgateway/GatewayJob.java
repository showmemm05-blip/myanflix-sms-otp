package com.myanflix.smsgateway;

import java.time.Instant;
import java.util.regex.Pattern;

final class GatewayJob {
    private static final Pattern ID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern MYANMAR_MOBILE = Pattern.compile("\\+959[0-9]{7,9}");
    private static final Pattern OTP_BODY = Pattern.compile("MyanFlix: [0-9]{3} [0-9]{3}");

    final String id;
    final String phone;
    final String body;
    final Instant expiresAt;

    GatewayJob(String id, String phone, String body, Instant expiresAt) {
        if (!validId(id)) throw new IllegalArgumentException("Invalid job ID");
        this.id = id;
        this.phone = phone;
        this.body = body;
        this.expiresAt = expiresAt;
    }

    static boolean validId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    String rejectionAt(Instant now) {
        if (!now.isBefore(expiresAt)) return "expired";
        if (!MYANMAR_MOBILE.matcher(phone).matches()) return "invalid_recipient";
        if (!OTP_BODY.matcher(body).matches()) return "invalid_otp_message";
        return null;
    }
}
