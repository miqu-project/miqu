package com.miqu.android.recitation.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.miqu.android.recitation.model.Reciter;

import java.util.Locale;

public class UserSettings {
    public static final String PREF_SCRIPT = "pref_script";
    public static final String PREF_TRANSLATION = "pref_translation";
    public static final String PREF_TAFSIR = "pref_tafsir";
    public static final String PREF_ARABIC_SIZE = "pref_arabic_size";
    public static final String PREF_TRANSLATION_SIZE = "pref_translation_size";
    public static final String PREF_SHOW_ARABIC = "pref_show_arabic";
    public static final String PREF_SHOW_TRANSLATION = "pref_show_translation";
    public static final String PREF_RECITER = "pref_reciter";
    public static final String PREF_TRANSLATION_RECITER = "pref_translation_reciter";
    public static final String PREF_AUDIO_MODE = "pref_audio_mode"; // 0: Arabic, 1: Translation, 2: Both
    public static final String PREF_FONT_ARABIC = "pref_font_arabic";
    public static final String PREF_FONT_ENGLISH = "pref_font_english";
    public static final String PREF_FONT_BENGALI = "pref_font_bengali";
    public static final String PREF_LAST_READ_SURAH = "pref_last_read_surah";
    public static final String PREF_LAST_READ_VERSE = "pref_last_read_verse";
    public static final String PREF_LAST_READ_SURAH_NAME = "pref_last_read_surah_name";
    public static final String PREF_LAST_PLAYED_SURAH = "pref_last_played_surah";
    public static final String PREF_LAST_PLAYED_VERSE = "pref_last_played_verse";
    public static final String PREF_LAST_PLAYED_SURAH_NAME = "pref_last_played_surah_name";
    public static final String PREF_AUTOPLAY_NEXT_SURAH = "pref_autoplay_next_surah";
    public static final String PREF_ARABIC_BITRATE = "pref_arabic_bitrate";
    public static final String PREF_TRANSLATION_BITRATE = "pref_translation_bitrate";
    public static final String PREF_TRANSLATION_TTS_ENABLED = "pref_translation_tts_enabled";

    public static final String FONT_UTHMAN = "uthman";
    public static final String FONT_DEFAULT = "default";
    public static final String FONT_RAISIN_TOPPING = "raisin_topping";
    public static final String FONT_BANGLA1 = "bangla1";

    public static final String SCRIPT_UTHMANI = "uthmani";
    public static final String SCRIPT_INDOPAK = "indopak";

    public static final String TRANS_ENGLISH = "english";
    public static final String TRANS_BENGALI = "bengali";
    public static final String TRANS_URDU = "urdu";
    public static final String TRANS_INDONESIAN = "indonesian";
    public static final String TRANS_ASSAMESE = "assamese";
    public static final String TRANS_YUSUF_ALI = "yusufali";

    public static final String TAFSIR_EN_IBN_KATHIR = "tafsir_en_ibne_katheer.md";
    public static final String TAFSIR_BEN_IBN_KATHIR = "tafsir_ben_ibne_katheer.md";
    public static final String TAFSIR_UR_IBN_KATHIR = "tafsir_ur_ibne_katheer.md";
    public static final String TAFSIR_EN_MAARIF = "tafsir_en_maarif_ul_quran.md";
    public static final String TAFSIR_INDO_JALALAYN = "tafsir_indo_jalalayn_tanzil.md";
    public static final String TAFSIR_AS_MOKHTASAR = "tafsir_as_mokhtasar_islamhouse.md";

    private final SharedPreferences prefs;

    public UserSettings(Context context) {
        this.prefs = context.getSharedPreferences("recitation_prefs", Context.MODE_PRIVATE);
    }

    public static String getTranslationDisplayName(String transKey) {
        if (transKey == null || transKey.isEmpty()) return "";
        String lower = transKey.toLowerCase(Locale.ROOT);
        switch (lower) {
            case TRANS_ENGLISH:
                return "Sahih Intl";
            case TRANS_YUSUF_ALI:
                return "Yusuf Ali";
            case TRANS_BENGALI:
                return "Bengali";
            case TRANS_URDU:
                return "Urdu";
            case TRANS_INDONESIAN:
                return "Indonesian";
            case TRANS_ASSAMESE:
                return "Assamese";
            default:
                return Character.toUpperCase(transKey.charAt(0)) + transKey.substring(1);
        }
    }

    public String getScript() {
        String val = prefs.getString(PREF_SCRIPT, SCRIPT_UTHMANI);
        return val != null ? val : SCRIPT_UTHMANI;
    }

    public void setScript(String value) {
        prefs.edit().putString(PREF_SCRIPT, value).apply();
    }

    public String getTranslation() {
        String val = prefs.getString(PREF_TRANSLATION, TRANS_ENGLISH);
        return val != null ? val : TRANS_ENGLISH;
    }

    public void setTranslation(String value) {
        prefs.edit().putString(PREF_TRANSLATION, value).apply();
    }

    public String getTafsir() {
        String val = prefs.getString(PREF_TAFSIR, TAFSIR_EN_IBN_KATHIR);
        return val != null ? val : TAFSIR_EN_IBN_KATHIR;
    }

    public void setTafsir(String value) {
        prefs.edit().putString(PREF_TAFSIR, value).apply();
    }

    public float getArabicFontSize() {
        return prefs.getFloat(PREF_ARABIC_SIZE, 26f);
    }

    public void setArabicFontSize(float value) {
        prefs.edit().putFloat(PREF_ARABIC_SIZE, value).apply();
    }

    public float getTranslationFontSize() {
        return prefs.getFloat(PREF_TRANSLATION_SIZE, 15f);
    }

    public void setTranslationFontSize(float value) {
        prefs.edit().putFloat(PREF_TRANSLATION_SIZE, value).apply();
    }

    public boolean isShowArabic() {
        return prefs.getBoolean(PREF_SHOW_ARABIC, true);
    }

    public void setShowArabic(boolean value) {
        prefs.edit().putBoolean(PREF_SHOW_ARABIC, value).apply();
    }

    public boolean isShowTranslation() {
        return prefs.getBoolean(PREF_SHOW_TRANSLATION, true);
    }

    public void setShowTranslation(boolean value) {
        prefs.edit().putBoolean(PREF_SHOW_TRANSLATION, value).apply();
    }

    public String getReciterIdentifier() {
        String val = prefs.getString(PREF_RECITER, Reciter.DEFAULT_ARABIC_RECITER_ID);
        return val != null ? val : Reciter.DEFAULT_ARABIC_RECITER_ID;
    }

    public void setReciterIdentifier(String value) {
        prefs.edit().putString(PREF_RECITER, value).apply();
    }

    public String getTranslationReciterIdentifier() {
        String val = prefs.getString(PREF_TRANSLATION_RECITER, Reciter.DEFAULT_TRANSLATION_RECITER_ID);
        return val != null ? val : Reciter.DEFAULT_TRANSLATION_RECITER_ID;
    }

    public void setTranslationReciterIdentifier(String value) {
        prefs.edit().putString(PREF_TRANSLATION_RECITER, value).apply();
    }

    public int getAudioRecitationMode() {
        return prefs.getInt(PREF_AUDIO_MODE, 0);
    }

    public void setAudioRecitationMode(int value) {
        prefs.edit().putInt(PREF_AUDIO_MODE, value).apply();
    }

    public String getFontArabic() {
        String val = prefs.getString(PREF_FONT_ARABIC, FONT_UTHMAN);
        return val != null ? val : FONT_UTHMAN;
    }

    public void setFontArabic(String value) {
        prefs.edit().putString(PREF_FONT_ARABIC, value).apply();
    }

    public String getFontEnglish() {
        String val = prefs.getString(PREF_FONT_ENGLISH, FONT_DEFAULT);
        return val != null ? val : FONT_DEFAULT;
    }

    public void setFontEnglish(String value) {
        prefs.edit().putString(PREF_FONT_ENGLISH, value).apply();
    }

    public String getFontBengali() {
        String val = prefs.getString(PREF_FONT_BENGALI, FONT_DEFAULT);
        return val != null ? val : FONT_DEFAULT;
    }

    public void setFontBengali(String value) {
        prefs.edit().putString(PREF_FONT_BENGALI, value).apply();
    }

    public boolean hasLastRead() {
        return prefs.getInt(PREF_LAST_READ_SURAH, -1) > 0;
    }

    public int getLastReadSurah() {
        return prefs.getInt(PREF_LAST_READ_SURAH, 1);
    }

    public int getLastReadVerse() {
        return prefs.getInt(PREF_LAST_READ_VERSE, 1);
    }

    public String getLastReadSurahName() {
        String val = prefs.getString(PREF_LAST_READ_SURAH_NAME, "Al-Fatihah");
        return val != null ? val : "Al-Fatihah";
    }

    public void setLastRead(int surahId, int verseNumber, String surahName) {
        prefs.edit()
                .putInt(PREF_LAST_READ_SURAH, surahId)
                .putInt(PREF_LAST_READ_VERSE, Math.max(1, verseNumber))
                .putString(PREF_LAST_READ_SURAH_NAME, surahName != null ? surahName : ("Surah " + surahId))
                .apply();
    }

    public boolean hasLastPlayed() {
        return prefs.getInt(PREF_LAST_PLAYED_SURAH, -1) > 0;
    }

    public int getLastPlayedSurah() {
        return prefs.getInt(PREF_LAST_PLAYED_SURAH, 1);
    }

    public int getLastPlayedVerse() {
        return prefs.getInt(PREF_LAST_PLAYED_VERSE, 1);
    }

    public String getLastPlayedSurahName() {
        String val = prefs.getString(PREF_LAST_PLAYED_SURAH_NAME, "Al-Fatihah");
        return val != null ? val : "Al-Fatihah";
    }

    public void setLastPlayed(int surahId, int verseNumber, String surahName) {
        prefs.edit()
                .putInt(PREF_LAST_PLAYED_SURAH, surahId)
                .putInt(PREF_LAST_PLAYED_VERSE, Math.max(1, verseNumber))
                .putString(PREF_LAST_PLAYED_SURAH_NAME, surahName != null ? surahName : ("Surah " + surahId))
                .apply();
    }

    public boolean isAutoplayNextSurah() {
        return prefs.getBoolean(PREF_AUTOPLAY_NEXT_SURAH, true);
    }

    public void setAutoplayNextSurah(boolean value) {
        prefs.edit().putBoolean(PREF_AUTOPLAY_NEXT_SURAH, value).apply();
    }

    public int getArabicBitrate() {
        return prefs.getInt(PREF_ARABIC_BITRATE, 128);
    }

    public void setArabicBitrate(int value) {
        prefs.edit().putInt(PREF_ARABIC_BITRATE, value).apply();
    }

    public int getTranslationBitrate() {
        return prefs.getInt(PREF_TRANSLATION_BITRATE, 192);
    }

    public void setTranslationBitrate(int value) {
        prefs.edit().putInt(PREF_TRANSLATION_BITRATE, value).apply();
    }

    public boolean isTranslationTtsEnabled() {
        return prefs.getBoolean(PREF_TRANSLATION_TTS_ENABLED, false);
    }

    public void setTranslationTtsEnabled(boolean value) {
        prefs.edit().putBoolean(PREF_TRANSLATION_TTS_ENABLED, value).apply();
    }
}
