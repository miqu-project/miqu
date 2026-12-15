package com.miqu.android.recitation.util;

import android.content.Context;
import android.graphics.Typeface;

import androidx.core.content.res.ResourcesCompat;

import com.miqu.android.recitation.R;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.model.TranslationEdition;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class FontHelper {

    public static class FontOption {
        public final String key;
        public final String label;

        public FontOption(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    private static Typeface cachedUthman;
    private static Typeface cachedRaisin;
    private static Typeface cachedBangla1;

    public static final List<FontOption> ARABIC_FONTS = Collections.singletonList(
            new FontOption(UserSettings.FONT_UTHMAN, "Uthman (King Fahad Hafs)")
    );

    public static final List<FontOption> ENGLISH_FONTS = Arrays.asList(
            new FontOption(UserSettings.FONT_DEFAULT, "Default Mobile Font"),
            new FontOption(UserSettings.FONT_RAISIN_TOPPING, "Raisin Topping")
    );

    public static final List<FontOption> BENGALI_FONTS = Arrays.asList(
            new FontOption(UserSettings.FONT_DEFAULT, "Default Mobile Font"),
            new FontOption(UserSettings.FONT_BANGLA1, "Bangla 1")
    );

    private FontHelper() {}

    public static Typeface getArabicTypeface(Context context) {
        if (cachedUthman == null) {
            try {
                cachedUthman = ResourcesCompat.getFont(context, R.font.uthman);
            } catch (Exception e) {
                cachedUthman = Typeface.DEFAULT;
            }
        }
        return cachedUthman;
    }

    public static Typeface getEnglishTypeface(Context context, String fontKey) {
        if (UserSettings.FONT_RAISIN_TOPPING.equals(fontKey)) {
            if (cachedRaisin == null) {
                try {
                    cachedRaisin = ResourcesCompat.getFont(context, R.font.raisin_topping);
                } catch (Exception e) {
                    cachedRaisin = Typeface.DEFAULT;
                }
            }
            return cachedRaisin;
        }
        return Typeface.DEFAULT;
    }

    public static Typeface getBengaliTypeface(Context context, String fontKey) {
        if (UserSettings.FONT_BANGLA1.equals(fontKey)) {
            if (cachedBangla1 == null) {
                try {
                    cachedBangla1 = ResourcesCompat.getFont(context, R.font.bangla1);
                } catch (Exception e) {
                    cachedBangla1 = Typeface.DEFAULT;
                }
            }
            return cachedBangla1;
        }
        return Typeface.DEFAULT;
    }

    public static Typeface getTranslationTypeface(Context context, UserSettings userSettings) {
        return getTranslationTypeface(context, userSettings.getTranslation(), userSettings);
    }

    public static Typeface getTranslationTypeface(Context context, String translationKey, UserSettings userSettings) {
        String lang = TranslationEdition.findOrDefault(translationKey).languageCode;
        if ("bn".equals(lang)) {
            return getBengaliTypeface(context, userSettings.getFontBengali());
        } else if ("en".equals(lang)) {
            return getEnglishTypeface(context, userSettings.getFontEnglish());
        }
        return Typeface.DEFAULT;
    }

    public static List<FontOption> getFontsForLanguage(String translationLang) {
        String lang = TranslationEdition.findOrDefault(translationLang).languageCode;
        if ("en".equals(lang)) {
            return ENGLISH_FONTS;
        } else if ("bn".equals(lang)) {
            return BENGALI_FONTS;
        }
        return Collections.singletonList(new FontOption(UserSettings.FONT_DEFAULT, "Default Mobile Font"));
    }

    public static String getSelectedFontForLanguage(UserSettings settings, String translationLang) {
        String lang = TranslationEdition.findOrDefault(translationLang).languageCode;
        if ("en".equals(lang)) {
            return settings.getFontEnglish();
        } else if ("bn".equals(lang)) {
            return settings.getFontBengali();
        }
        return UserSettings.FONT_DEFAULT;
    }

    public static void setSelectedFontForLanguage(UserSettings settings, String translationLang, String fontKey) {
        String lang = TranslationEdition.findOrDefault(translationLang).languageCode;
        if ("en".equals(lang)) {
            settings.setFontEnglish(fontKey);
        } else if ("bn".equals(lang)) {
            settings.setFontBengali(fontKey);
        }
    }
}
