package com.miqu.android.recitation;

import com.miqu.android.recitation.model.WordRoot;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WordOccurrenceTest {

    @Test
    public void testExactWordMatchFiltering() {
        List<WordRoot> allWords = Arrays.asList(
                new WordRoot(1, 7, "1:7", "أَنْعَمْتَ", "You have bestowed (Your) Favors", "نعم", 3),
                new WordRoot(2, 40, "2:40", "أَنْعَمْتُ", "I bestowed", "نعم", 7),
                new WordRoot(2, 47, "2:47", "أَنْعَمْتُ", "I bestowed", "نعم", 7),
                new WordRoot(4, 69, "4:69", "أَنْعَمَ", "bestowed", "نعم", 6),
                new WordRoot(5, 110, "5:110", "أَنْعَمْتُ", "I bestowed", "نعم", 7),
                new WordRoot(19, 58, "19:58", "أَنْعَمَ", "bestowed", "نعم", 4),
                new WordRoot(48, 12, "48:12", "أَنْعَمْتَ", "You have bestowed", "نعم", 5)
        );

        String targetWord = "أَنْعَمْتَ";
        List<WordRoot> exactMatches = new ArrayList<>();
        for (WordRoot w : allWords) {
            if (targetWord.equals(w.arabic)) {
                exactMatches.add(w);
            }
        }

        assertEquals(2, exactMatches.size());
        for (WordRoot w : exactMatches) {
            assertTrue(targetWord.equals(w.arabic));
        }
        assertEquals("You have bestowed (Your) Favors", exactMatches.get(0).english);
        assertEquals("You have bestowed", exactMatches.get(1).english);
    }
}
