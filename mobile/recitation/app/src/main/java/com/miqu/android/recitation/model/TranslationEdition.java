package com.miqu.android.recitation.model;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Unified registry of bundled Quran translation editions, linking each local DB column
 * and UI title to its canonical key, legacy key, TTS locale, and matching API audio edition.
 */
public final class TranslationEdition {

    public static final String KEY_EN_SAHIH = "en.sahih";
    public static final String KEY_EN_YUSUF_ALI = "en.yusufali";
    public static final String KEY_EN_PICKTHALL = "en.pickthall";
    public static final String KEY_EN_SHAKIR = "en.shakir";
    public static final String KEY_UR_AHMAD_ALI = "ur.ahmedali";
    public static final String KEY_UR_JALANDHRY = "ur.jalandhry";
    public static final String KEY_BN_MUHIUDDIN = "bn.muhiuddin";
    public static final String KEY_ID_INDONESIAN = "id.indonesian";
    public static final String KEY_AS_ASSAMESE = "as.assamese";

    public static final List<TranslationEdition> ALL = Collections.unmodifiableList(Arrays.asList(
            new TranslationEdition(
                    KEY_EN_SAHIH,
                    "english",
                    "english",
                    "English (Sahih International)",
                    "Sahih Intl",
                    "In the name of Allah, the Entirely Merciful, the Especially Merciful",
                    "en.walk",
                    "en",
                    Locale.US,
                    "verses_english.bin"
            ),
            new TranslationEdition(
                    KEY_BN_MUHIUDDIN,
                    "bengali",
                    "bengali",
                    "Bengali (মুহিউদ্দীন খান / ইসলামিক ফাউন্ডেশন)",
                    "Bengali",
                    "শুরু করছি আল্লাহর নামে যিনি পরম করুণাময়, অতি দয়ালু।",
                    null,
                    "bn",
                    new Locale("bn", "BD"),
                    "verses_bengali.bin"
            ),
            new TranslationEdition(
                    KEY_UR_AHMAD_ALI,
                    "urdu",
                    "urdu",
                    "Urdu (احمد علی - Ahmad Ali)",
                    "Urdu (Ahmad Ali)",
                    "اللہ کے نام سے جو رحمان و رحیم ہے",
                    null,
                    "ur",
                    new Locale("ur", "PK"),
                    "verses_urdu.bin"
            ),
            new TranslationEdition(
                    KEY_UR_JALANDHRY,
                    null,
                    "urdu_jalandhry",
                    "Urdu (جالندہری - Jalandhri)",
                    "Urdu (Jalandhri)",
                    "شروع الله کا نام لے کر جو بڑا مہربان نہایت رحم والا ہے",
                    "ur.khan",
                    "ur",
                    new Locale("ur", "PK"),
                    null
            ),
            new TranslationEdition(
                    KEY_ID_INDONESIAN,
                    "indonesian",
                    "indonesian",
                    "Indonesian (Bahasa Indonesia)",
                    "Indonesian",
                    "Dengan nama Allah Yang Maha Pengasih, Maha Penyayang",
                    null,
                    "id",
                    new Locale("id", "ID"),
                    "verses_indonesian.bin"
            ),
            new TranslationEdition(
                    KEY_AS_ASSAMESE,
                    "assamese",
                    "assamese",
                    "Assamese (অসমীয়া)",
                    "Assamese",
                    "(আৰম্ভ কৰিছোঁ) পৰম কৰুণাময় পৰম দয়ালু আল্লাহৰ নামত।",
                    null,
                    "as",
                    new Locale("as", "IN"),
                    "verses_assamese.bin"
            ),
            new TranslationEdition(
                    KEY_EN_YUSUF_ALI,
                    "yusufali",
                    "english_y",
                    "English (Abdullah Yusuf Ali)",
                    "Yusuf Ali",
                    "In the name of Allah, Most Gracious, Most Merciful.",
                    null,
                    "en",
                    Locale.US,
                    "verses_english_y.bin"
            ),
            new TranslationEdition(
                    KEY_EN_PICKTHALL,
                    "pickthall",
                    "english_pickthall",
                    "English (Marmaduke Pickthall)",
                    "Pickthall",
                    "In the name of Allah, the Beneficent, the Merciful.",
                    null,
                    "en",
                    Locale.US,
                    null
            ),
            new TranslationEdition(
                    KEY_EN_SHAKIR,
                    "shakir",
                    "english_shakir",
                    "English (M. H. Shakir)",
                    "Shakir",
                    "In the name of Allah, the Beneficent, the Merciful.",
                    null,
                    "en",
                    Locale.US,
                    null
            )
    ));

    public final String key;
    public final String legacyKey;
    public final String dbColumn;
    public final String title;
    public final String shortName;
    public final String sampleText;
    public final String audioReciterId;
    public final String languageCode;
    public final Locale ttsLocale;
    public final String embeddingBin;

    private TranslationEdition(
            String key,
            String legacyKey,
            String dbColumn,
            String title,
            String shortName,
            String sampleText,
            String audioReciterId,
            String languageCode,
            Locale ttsLocale,
            String embeddingBin) {
        this.key = key;
        this.legacyKey = legacyKey;
        this.dbColumn = dbColumn;
        this.title = title;
        this.shortName = shortName;
        this.sampleText = sampleText;
        this.audioReciterId = audioReciterId;
        this.languageCode = languageCode;
        this.ttsLocale = ttsLocale;
        this.embeddingBin = embeddingBin;
    }

    public static TranslationEdition findByKey(String rawKey) {
        if (rawKey == null || rawKey.isEmpty()) return ALL.get(0);
        String lower = rawKey.toLowerCase(Locale.ROOT);
        for (TranslationEdition edition : ALL) {
            if (edition.key.equalsIgnoreCase(lower)
                    || (edition.legacyKey != null && edition.legacyKey.equalsIgnoreCase(lower))
                    || edition.dbColumn.equalsIgnoreCase(lower)) {
                return edition;
            }
        }
        // Fallback for 2-letter language codes (e.g. "bn", "ur", "id", "as", "en")
        for (TranslationEdition edition : ALL) {
            if (edition.languageCode.equalsIgnoreCase(lower)) {
                return edition;
            }
        }
        return null;
    }

    public static TranslationEdition findOrDefault(String rawKey) {
        TranslationEdition found = findByKey(rawKey);
        return found != null ? found : ALL.get(0);
    }
}
