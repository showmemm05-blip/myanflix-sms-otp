package com.myanflix.smsgateway;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

final class GatewayApi {
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private final String baseUrl;
    private final String token;
    private final String deviceId;

    GatewayApi(String baseUrl, String token, String deviceId) {
        this.baseUrl = normalizeUrl(baseUrl);
        this.token = token;
        this.deviceId = deviceId;
    }

    static String normalizeUrl(String entered) {
        URI uri = URI.create(entered.trim()).normalize();
        String path = uri.getRawPath();
        String host = uri.getHost();
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        boolean localHttp = BuildConfig.DEBUG && "http".equalsIgnoreCase(uri.getScheme())
                && host != null && isLocalTestHost(host);
        if ((!https && !localHttp) || host == null || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null || path.contains("%")) {
            String message = BuildConfig.DEBUG
                    ? "Enter an HTTPS API address or a private IPv4 HTTP address for local testing."
                    : "Enter the HTTPS address of the MyanFlix API.";
            throw new IllegalArgumentException(message);
        }
        String base = uri.toASCIIString().replaceAll("/+$", "");
        return path.isEmpty() || path.equals("/") ? base + "/api" : base;
    }

    private static boolean isLocalTestHost(String host) {
        return "localhost".equalsIgnoreCase(host)
                || host.matches("(?:10[.]\\d{1,3}|127[.]\\d{1,3}|172[.](?:1[6-9]|2[0-9]|3[01])|192[.]168)[.]\\d{1,3}[.]\\d{1,3}");
    }

    String poll() throws IOException {
        return request("GET", "/jobs?wait=25", null, 35_000);
    }

    String heartbeat(String json) throws IOException {
        return request("POST", "/heartbeat", json, 8_000);
    }

    String result(String id, String json) throws IOException {
        return request("POST", "/jobs/" + id + "/result", json, 8_000);
    }

    private String request(String method, String path, String body, int timeout) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI
                .create(baseUrl + "/sms-gateway/device" + path).toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(6_000);
            connection.setReadTimeout(timeout);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("X-Device-Id", deviceId);
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(bytes.length);
                connection.setRequestProperty("Content-Type", "application/json");
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(bytes);
                }
            }
            int status = connection.getResponseCode();
            if (status != 200) throw new HttpFailure(status);
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int read; (read = input.read(buffer)) != -1;) {
                    if (bytes.size() + read > MAX_RESPONSE_BYTES) throw new IOException("Response too large");
                    bytes.write(buffer, 0, read);
                }
                return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    static final class HttpFailure extends IOException {
        final int status;

        HttpFailure(int status) {
            super("MyanFlix returned HTTP " + status);
            this.status = status;
        }
    }
}
