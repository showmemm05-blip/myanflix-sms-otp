# MyanFlix SMS Gateway

This Android app sends MyanFlix OTPs from the selected company SIM. It connects to the existing backend SMS gateway and reports progress to the SMS Gateway card in Admin.

## Build and install

Use JDK 17 or newer and Android SDK Platform 35. From this folder, run:

```sh
./gradlew :app:assembleDebug
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
```

The test APK supports Android 9 or later. The ADB install above grants the runtime permissions for testing. SMS and Phone permissions are required. Notification permission is optional and controls whether the gateway appears in the notification shade. Android requires the installer to allowlist the SMS permission, so an install from a phone's Downloads app can leave SMS unavailable. If that happens, use the ADB install command above and verify SMS and Phone under App info → Permissions. See [Android's SMS permission reference](https://developer.android.com/reference/android/Manifest.permission#SEND_SMS).

## Pair and test

1. Open the app and enter the MyanFlix API address and the SMS gateway token. Choose the company SIM. A URL without a path gets `/api` appended. For local testing, the debug APK accepts HTTP on private IPv4 addresses and localhost. On a physical phone, use the Mac's LAN address and connect both devices to the same network. Release builds require HTTPS. Re-enter the gateway token when changing the saved API address.
2. Start the gateway. Keep the phone charged and connected. Admin's SMS Gateway card shows the phone's last check-in and whether it can send. The first phone that authenticates with the token pairs with the backend. A super admin can reset the pairing when moving to another phone.
3. In the environment used for real SMS, set `SMS_PROVIDER=phone-gateway`, configure `SMS_GATEWAY_TOKEN` and leave `OTP_DEV_CODE` empty. Keep the token private.
4. Request an OTP for an approved test number in MyanFlix. Verify that the SMS comes from the selected SIM and that sign-in accepts the code. Check the SMS Gateway card for the send outcome. A delivery status appears when the carrier provides a final report the app can interpret.

The app starts in the foreground and shows a persistent notification while listening. It attempts to resume after reboot when the gateway was enabled. If the phone's Android settings prevent it from restarting, open the app and start it again.

## Sending and reporting

The backend leases one message at a time. The app checks the expiry, Myanmar mobile number and the current MyanFlix OTP message format before submission. It records the job ID before submitting it to Android and can retry uploading the outcome without sending the same job again. The gateway token is encrypted using Android Keystore.

For company rollout, sign the APK with a company-controlled key and keep that key for updates.
# myanflix-sms-otp
