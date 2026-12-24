package com.miqu.android.thalamus.assistant.command;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.provider.ContactsContract;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

/**
 * Executes device-level assistant actions (phone calls, WhatsApp messages, flashlight)
 * with runtime permission checks and ContactsContract lookup.
 */
public final class AssistantActionHelper {

    public interface ActionCallback {
        void onLaunched(String feedback);
        void onMessage(String message);
    }

    private static final class ContactMatch {
        final String name;
        final String number;

        ContactMatch(String name, String number) {
            this.name = name;
            this.number = number;
        }
    }

    private AssistantActionHelper() {
    }

    public static void handleCall(Context context, String rawTarget, ActionCallback callback) {
        String target = rawTarget != null ? rawTarget.trim() : "";
        if (target.isEmpty()) {
            callback.onMessage("Please specify who to call or a phone number.");
            return;
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE)
                != PackageManager.PERMISSION_GRANTED) {
            callback.onMessage("Call permission is not granted. Please enable Phone permission in Settings.");
            return;
        }

        ContactMatch targetMatch = resolveTarget(context, target, callback);
        if (targetMatch == null) {
            return;
        }

        Intent intent = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(targetMatch.number)));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            callback.onLaunched("Calling " + targetMatch.name + "...");
        } catch (ActivityNotFoundException | SecurityException e) {
            callback.onMessage("Unable to place call: " + e.getMessage());
        }
    }

    public static void handleWhatsApp(Context context, String rawTarget, String rawMessage, ActionCallback callback) {
        String target = rawTarget != null ? rawTarget.trim() : "";
        String message = rawMessage != null ? rawMessage.trim() : "";
        if (target.isEmpty() || message.isEmpty()) {
            callback.onMessage("Format: send whatsapp message to <name or number> saying <message>");
            return;
        }

        ContactMatch targetMatch = resolveTarget(context, target, callback);
        if (targetMatch == null) {
            return;
        }

        String normalizedPhone = normalizeWhatsAppNumber(targetMatch.number);
        if (normalizedPhone.isEmpty()) {
            callback.onMessage("Invalid phone number for " + targetMatch.name + ".");
            return;
        }

        Uri uri = Uri.parse("https://api.whatsapp.com/send?phone="
                + Uri.encode(normalizedPhone)
                + "&text=" + Uri.encode(message));
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            callback.onLaunched("Opening WhatsApp for " + targetMatch.name + "...");
        } catch (ActivityNotFoundException e) {
            callback.onMessage("No app available to open WhatsApp.");
        }
    }

    public static void setTorch(Context context, boolean enable, ActionCallback callback) {
        CameraManager cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (cameraManager == null) {
            callback.onMessage("Flashlight is not available on this device.");
            return;
        }
        try {
            String flashCameraId = null;
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(id);
                Boolean hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(hasFlash)) {
                    flashCameraId = id;
                    break;
                }
            }
            if (flashCameraId == null) {
                callback.onMessage("No flashlight found on this device.");
                return;
            }
            cameraManager.setTorchMode(flashCameraId, enable);
            callback.onMessage("Flashlight turned " + (enable ? "on." : "off."));
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            callback.onMessage("Unable to toggle flashlight: " + e.getMessage());
        }
    }

    public static String normalizeWhatsAppNumber(String rawNumber) {
        String cleaned = rawNumber.replaceAll("[^\\d+]", "");
        if (cleaned.isEmpty()) {
            return "";
        }
        if (cleaned.startsWith("+")) {
            return cleaned;
        }
        if (cleaned.length() == 10) {
            return "+91" + cleaned;
        }
        return "+" + cleaned;
    }

    @Nullable
    private static ContactMatch resolveTarget(Context context, String target, ActionCallback callback) {
        String number = extractPhoneNumber(target);
        if (number != null) {
            return new ContactMatch(target, number);
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED) {
            callback.onMessage("Contacts permission is not granted. Please enable Contacts permission in Settings.");
            return null;
        }
        ContactMatch match = findContactByName(context, target);
        if (match == null) {
            callback.onMessage("Contact not found: " + target);
            return null;
        }
        return match;
    }

    @Nullable
    private static String extractPhoneNumber(String input) {
        String compact = input.replaceAll("[\\s\\-()]", "");
        return compact.matches("\\+?\\d{3,}") ? compact : null;
    }

    @Nullable
    private static ContactMatch findContactByName(Context context, String queryName) {
        String[] projection = {
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
        };
        String selection = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?";
        String[] selectionArgs = {"%" + queryName + "%"};

        try (Cursor cursor = context.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
            if (cursor == null) {
                return null;
            }
            int nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
            int numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER);
            if (nameIdx < 0 || numIdx < 0) {
                return null;
            }

            ContactMatch fallback = null;
            while (cursor.moveToNext()) {
                String name = cursor.getString(nameIdx);
                String number = cursor.getString(numIdx);
                if (name == null || number == null || number.trim().isEmpty()) {
                    continue;
                }
                if (name.trim().equalsIgnoreCase(queryName)) {
                    return new ContactMatch(name.trim(), number.trim());
                }
                if (fallback == null) {
                    fallback = new ContactMatch(name.trim(), number.trim());
                }
            }
            return fallback;
        } catch (SecurityException e) {
            return null;
        }
    }
}
