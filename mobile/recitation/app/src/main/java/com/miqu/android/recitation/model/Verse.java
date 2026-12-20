package com.miqu.android.recitation.model;

public class Verse {
    public final int id;
    public final int surahNumber;
    public final int verseNumber;
    public final String arabic;
    public final String english;
    public final String englishY;
    public final String englishPickthall;
    public final String englishShakir;
    public final String indonesian;
    public final String urdu;
    public final String urduJalandhry;
    public final String assamese;
    public final String bengali;

    public Verse(
            int id,
            int surahNumber,
            int verseNumber,
            String arabic,
            String english,
            String englishY,
            String indonesian,
            String urdu,
            String assamese,
            String bengali) {
        this(id, surahNumber, verseNumber, arabic, english, englishY,
                "", "", indonesian, urdu, "", assamese, bengali);
    }

    public Verse(
            int id,
            int surahNumber,
            int verseNumber,
            String arabic,
            String english,
            String englishY,
            String indonesian,
            String urdu,
            String urduJalandhry,
            String assamese,
            String bengali) {
        this(id, surahNumber, verseNumber, arabic, english, englishY,
                "", "", indonesian, urdu, urduJalandhry, assamese, bengali);
    }

    public Verse(
            int id,
            int surahNumber,
            int verseNumber,
            String arabic,
            String english,
            String englishY,
            String englishPickthall,
            String englishShakir,
            String indonesian,
            String urdu,
            String urduJalandhry,
            String assamese,
            String bengali) {
        this.id = id;
        this.surahNumber = surahNumber;
        this.verseNumber = verseNumber;
        this.arabic = arabic;
        this.english = english;
        this.englishY = englishY;
        this.englishPickthall = englishPickthall != null ? englishPickthall : "";
        this.englishShakir = englishShakir != null ? englishShakir : "";
        this.indonesian = indonesian;
        this.urdu = urdu;
        this.urduJalandhry = urduJalandhry != null ? urduJalandhry : "";
        this.assamese = assamese;
        this.bengali = bengali;
    }

    public String getTranslation(String languageKey) {
        TranslationEdition edition = TranslationEdition.findOrDefault(languageKey);
        switch (edition.key) {
            case TranslationEdition.KEY_BN_MUHIUDDIN:
                return bengali.isEmpty() ? english : bengali;
            case TranslationEdition.KEY_UR_AHMAD_ALI:
                return urdu.isEmpty() ? english : urdu;
            case TranslationEdition.KEY_UR_JALANDHRY:
                return urduJalandhry.isEmpty() ? english : urduJalandhry;
            case TranslationEdition.KEY_ID_INDONESIAN:
                return indonesian.isEmpty() ? english : indonesian;
            case TranslationEdition.KEY_AS_ASSAMESE:
                return assamese.isEmpty() ? english : assamese;
            case TranslationEdition.KEY_EN_YUSUF_ALI:
                return englishY.isEmpty() ? english : englishY;
            case TranslationEdition.KEY_EN_PICKTHALL:
                return englishPickthall.isEmpty() ? english : englishPickthall;
            case TranslationEdition.KEY_EN_SHAKIR:
                return englishShakir.isEmpty() ? english : englishShakir;
            default:
                return english;
        }
    }
}
