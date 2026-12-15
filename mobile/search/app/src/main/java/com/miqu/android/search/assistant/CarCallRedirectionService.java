package com.miqu.android.search.assistant;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.provider.CallLog;
import android.telecom.CallRedirectionService;
import android.telecom.PhoneAccountHandle;
import android.telephony.PhoneNumberUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;

/**
 * Intercepts Bluetooth HFP redial calls (triggered by the car's Call button)
 * and redirects them to Miqu Search Assistant instead of placing a cellular call.
 */
@RequiresApi(api = Build.VERSION_CODES.Q)
public final class CarCallRedirectionService extends CallRedirectionService {

    private static final String TAG = "CarCallRedirection";

    @Override
    public void onPlaceCall(@NonNull Uri handle,
                            @NonNull PhoneAccountHandle initialPhoneAccount,
                            boolean allowInteractiveResponse) {
        String number = handle.getSchemeSpecificPart();
        boolean btConnected = isCarBluetoothConnected();
        boolean isRedial = isLastOutgoingNumber(number);
        boolean isMagic = "*999".equals(number) || "0000".equals(number);

        Log.i(TAG, "onPlaceCall number=" + number
                + " btConnected=" + btConnected
                + " isRedial=" + isRedial
                + " allowInteractive=" + allowInteractiveResponse);

        if (isMagic || (btConnected && isRedial)) {
            Log.i(TAG, "Hijacking car redial -> launching VoicePlateActivity");
            cancelCall();
            launchAssistant();
            return;
        }

        placeCallUnmodified();
    }

    private void launchAssistant() {
        Intent intent = new Intent(this, VoicePlateActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
    }

    private boolean isCarBluetoothConnected() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED) {
            BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
            if (adapter != null && adapter.isEnabled()) {
                int hfp = adapter.getProfileConnectionState(BluetoothProfile.HEADSET);
                if (hfp == BluetoothProfile.STATE_CONNECTED) {
                    return true;
                }
            }
        }
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            for (AudioDeviceInfo dev : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                if (dev.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isLastOutgoingNumber(String dialedNumber) {
        if (dialedNumber == null || dialedNumber.trim().isEmpty()) {
            return false;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG)
                != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "READ_CALL_LOG not granted; cannot verify redial");
            return false;
        }
        try (Cursor cursor = getContentResolver().query(
                CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls.NUMBER},
                CallLog.Calls.TYPE + " = ?",
                new String[]{String.valueOf(CallLog.Calls.OUTGOING_TYPE)},
                CallLog.Calls.DATE + " DESC")) {
            if (cursor != null && cursor.moveToFirst()) {
                String lastNumber = cursor.getString(0);
                return lastNumber != null && PhoneNumberUtils.compare(dialedNumber, lastNumber);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed querying CallLog", t);
        }
        return false;
    }
}
