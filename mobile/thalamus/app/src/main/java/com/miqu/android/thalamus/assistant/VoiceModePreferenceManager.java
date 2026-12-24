package com.miqu.android.thalamus.assistant;
import android.content.Context;
import android.content.SharedPreferences;

public class VoiceModePreferenceManager {
    private static final String PREF_NAME = "MyPreferences";
    private static final String KEY_VOICE_MODE = "voiceMode";

    // Method to store the voiceMode preference
    public static void setVoiceMode(Context context, boolean voiceMode) {
        SharedPreferences.Editor editor = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit();
        editor.putBoolean(KEY_VOICE_MODE, voiceMode);
        editor.apply();
    }

    // Method to retrieve the voiceMode preference
    public static boolean getVoiceMode(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        // If the voiceMode key doesn't exist, return true as the default value
        return prefs.getBoolean(KEY_VOICE_MODE, false);
    }
}
