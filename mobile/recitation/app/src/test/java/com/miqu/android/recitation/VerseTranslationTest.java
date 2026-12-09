package com.miqu.android.recitation;

import com.miqu.android.recitation.model.Verse;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VerseTranslationTest {

    private final Verse sampleVerse = new Verse(
            1,
            1,
            1,
            "بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ",
            "In the name of Allah, the Entirely Merciful, the Especially Merciful.",
            "In the name of God, Most Gracious, Most Merciful",
            "Dengan nama Allah Yang Maha Pengasih, Maha Penyayang.",
            "شروع اللہ کا نام لے کر جو بڑا مہربان نہایت رحم والا ہے",
            "পৰম কৰুণাময় অতি দয়ালু আল্লাহৰ নামত",
            "শুরু করছি আল্লাহর নামে যিনি পরম করুণাময়, অতি দয়ালু।"
    );

    @Test
    public void testEnglishTranslation() {
        assertEquals(
                "In the name of Allah, the Entirely Merciful, the Especially Merciful.",
                sampleVerse.getTranslation("english"));
    }

    @Test
    public void testBengaliTranslation() {
        assertEquals(
                "শুরু করছি আল্লাহর নামে যিনি পরম করুণাময়, অতি দয়ালু।",
                sampleVerse.getTranslation("bengali"));
    }

    @Test
    public void testUrduTranslation() {
        assertEquals(
                "شروع اللہ کا نام لے کر جو بڑا مہربان نہایت رحم والا ہے",
                sampleVerse.getTranslation("urdu"));
    }

    @Test
    public void testIndonesianTranslation() {
        assertEquals(
                "Dengan nama Allah Yang Maha Pengasih, Maha Penyayang.",
                sampleVerse.getTranslation("indonesian"));
    }

    @Test
    public void testAssameseTranslation() {
        assertEquals(
                "পৰম কৰুণাময় অতি দয়ালু আল্লাহৰ নামত",
                sampleVerse.getTranslation("assamese"));
    }

    @Test
    public void testFallbackToEnglish() {
        Verse verseWithEmptyUrdu = new Verse(
                sampleVerse.id, sampleVerse.surahNumber, sampleVerse.verseNumber,
                sampleVerse.arabic, sampleVerse.english, sampleVerse.englishY,
                sampleVerse.indonesian, "", sampleVerse.assamese, sampleVerse.bengali);
        assertEquals(
                "In the name of Allah, the Entirely Merciful, the Especially Merciful.",
                verseWithEmptyUrdu.getTranslation("urdu"));
    }
}
