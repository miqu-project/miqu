package com.miqu.android.thalamus.assistant.service;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists whether spoken TTS voice mode is active.
 */
public final class VoiceModePreferences {

    private static final String PREF_NAME = "MyPreferences";
    private static final String KEY_VOICE_MODE = "voiceMode";

    private VoiceModePreferences() {
    }

    public static void setVoiceMode(Context context, boolean voiceMode) {
        SharedPreferences.Editor editor =
                context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit();
        editor.putBoolean(KEY_VOICE_MODE, voiceMode);
        editor.apply();
    }

    public static boolean getVoiceMode(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_VOICE_MODE, false);
    }
}
