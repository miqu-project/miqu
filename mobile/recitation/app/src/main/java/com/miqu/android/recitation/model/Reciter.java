package com.miqu.android.recitation.model;

import java.util.Arrays;
import java.util.List;

public class Reciter {
    public static final String DEFAULT_ARABIC_RECITER_ID = "ar.alafasy";
    public static final String DEFAULT_TRANSLATION_RECITER_ID = "en.walk";

    public static final List<Reciter> ARABIC_RECITERS = Arrays.asList(
            new Reciter("Mishary Rashid Alafasy", "ar.alafasy", 64, false),
            new Reciter("Abdul Basit (Murattal)", "ar.abdulbasitmurattal", 64, false),
            new Reciter("Mahmoud Khalil Al-Husary", "ar.husary", 64, false),
            new Reciter("Husary (Mujawwad)", "ar.husarymujawwad", 64, false),
            new Reciter("Muhammad Siddiq Al-Minshawi", "ar.minshawi", 128, false),
            new Reciter("Minshawi (Mujawwad)", "ar.minshawimujawwad", 64, false),
            new Reciter("Abdurrahmaan As-Sudais", "ar.abdurrahmaansudais", 64, false),
            new Reciter("Saood bin Ibraaheem Ash-Shuraym", "ar.saoodshuraym", 64, false),
            new Reciter("Abu Bakr Ash-Shaatree", "ar.shaatree", 64, false),
            new Reciter("Ahmed ibn Ali al-Ajamy", "ar.ahmedajamy", 64, false),
            new Reciter("Maher Al Muaiqly", "ar.mahermuaiqly", 64, false),
            new Reciter("Hani Rifai", "ar.hanirifai", 64, false),
            new Reciter("Ayman Sowaid", "ar.aymanswoaid", 64, false),
            new Reciter("Muhammad Ayyoub", "ar.muhammadayyoub", 128, false)
    );

    public static final List<Reciter> TRANSLATION_RECITERS = Arrays.asList(
            new Reciter("Ibrahim Walk (English - Saheeh Int)", "en.walk", 192, true),
            new Reciter("Shamshad Ali Khan (Urdu - Jalandhri)", "ur.khan", 64, true)
    );

    public final String name;
    public final String identifier;
    public final int bitrate;
    public final boolean isTranslation;

    public Reciter(String name, String identifier, int bitrate, boolean isTranslation) {
        this.name = name;
        this.identifier = identifier;
        this.bitrate = bitrate;
        this.isTranslation = isTranslation;
    }

    @Override
    public String toString() {
        return name;
    }

    public static Reciter getArabicReciter(String id) {
        for (Reciter r : ARABIC_RECITERS) {
            if (r.identifier.equals(id)) return r;
        }
        return ARABIC_RECITERS.get(0);
    }

    public static Reciter getTranslationReciter(String id) {
        for (Reciter r : TRANSLATION_RECITERS) {
            if (r.identifier.equals(id)) return r;
        }
        return TRANSLATION_RECITERS.get(0);
    }

    public static Reciter getReciter(String id) {
        for (Reciter r : ARABIC_RECITERS) {
            if (r.identifier.equals(id)) return r;
        }
        for (Reciter r : TRANSLATION_RECITERS) {
            if (r.identifier.equals(id)) return r;
        }
        return ARABIC_RECITERS.get(0);
    }
}
