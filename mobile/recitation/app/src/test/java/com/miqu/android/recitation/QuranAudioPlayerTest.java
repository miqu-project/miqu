package com.miqu.android.recitation;

import com.miqu.android.recitation.util.QuranAudioPlayer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class QuranAudioPlayerTest {

    @Test
    public void testSurahTotalVersesCountAndSum() {
        assertEquals(114, QuranAudioPlayer.SURAH_TOTAL_VERSES.length);
        int sum = 0;
        for (int c : QuranAudioPlayer.SURAH_TOTAL_VERSES) {
            sum += c;
        }
        assertEquals(6236, sum);
    }

    @Test
    public void testGlobalVerseIndexCalculation() {
        assertEquals(1, QuranAudioPlayer.getGlobalVerseIndex(1, 1));
        assertEquals(7, QuranAudioPlayer.getGlobalVerseIndex(1, 7));
        assertEquals(8, QuranAudioPlayer.getGlobalVerseIndex(2, 1));
        assertEquals(293, QuranAudioPlayer.getGlobalVerseIndex(2, 286));
        assertEquals(6236, QuranAudioPlayer.getGlobalVerseIndex(114, 6));
    }
}
