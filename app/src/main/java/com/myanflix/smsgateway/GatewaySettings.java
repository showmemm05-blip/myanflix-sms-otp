package com.myanflix.smsgateway;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class GatewaySettings {
    private static final String KEY_ALIAS = "myanflix-sms-gateway-token";
    private final SharedPreferences prefs;

    GatewaySettings(Context context) {
        prefs = context.getSharedPreferences("gateway", Context.MODE_PRIVATE);
    }

    static final class Config {
        final String url, token, deviceId;
        final int simId;

        Config(String url, String token, String deviceId, int simId) {
            this.url = url;
            this.token = token;
            this.deviceId = deviceId;
            this.simId = simId;
        }
    }

    String url() { return prefs.getString("url", ""); }
    int simId() { return prefs.getInt("sim", -1); }
    boolean hasToken() { return prefs.contains("token"); }
    boolean enabled() { return prefs.getBoolean("enabled", false); }

    void setEnabled(boolean enabled) {
        if (!prefs.edit().putBoolean("enabled", enabled).commit()) {
            throw new IllegalStateException("Could not save gateway status.");
        }
    }

    void save(String enteredUrl, String enteredToken, int simId) throws Exception {
        String url = GatewayApi.normalizeUrl(enteredUrl);
        String token = enteredToken.trim();
        if (token.isEmpty()) {
            if (!url.equals(url()) || !hasToken()) {
                throw new IllegalArgumentException("Enter the gateway token for this API address.");
            }
            read();
        } else if (token.length() < 32 || token.chars().anyMatch(Character::isWhitespace)
                || token.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Enter a valid gateway token of at least 32 characters.");
        }
        SharedPreferences.Editor edit = prefs.edit().putString("url", url).putInt("sim", simId);
        if (!prefs.contains("id")) edit.putString("id", UUID.randomUUID().toString());
        if (!token.isEmpty()) {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(true));
            cipher.updateAAD(url.getBytes(StandardCharsets.UTF_8));
            edit.putString("token", encode(cipher.doFinal(token.getBytes(StandardCharsets.UTF_8))));
            edit.putString("iv", encode(cipher.getIV()));
        }
        if (!edit.commit()) throw new IllegalStateException("Could not save gateway settings.");
    }

    Config read() throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128,
                Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP)));
        cipher.updateAAD(url().getBytes(StandardCharsets.UTF_8));
        byte[] token = cipher.doFinal(Base64.decode(prefs.getString("token", ""), Base64.NO_WRAP));
        return new Config(url(), new String(token, StandardCharsets.UTF_8), prefs.getString("id", ""), simId());
    }

    private SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new GeneralSecurityException("Re-enter the gateway token");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private static String encode(byte[] data) {
        return Base64.encodeToString(data, Base64.NO_WRAP);
    }
}
