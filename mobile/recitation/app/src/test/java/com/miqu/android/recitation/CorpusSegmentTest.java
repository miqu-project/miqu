package com.miqu.android.recitation;

import com.miqu.android.recitation.model.CorpusSegment;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class CorpusSegmentTest {

    @Test
    public void testCorpusSegmentFormatting() {
        CorpusSegment segment = new CorpusSegment(
                1, 2, "somi", "N", "اسم (Noun)", "STEM|POS:N|LEM:{som|ROOT:smw|M|GEN");

        String formatted = segment.formatDisplay();
        assertTrue(formatted.contains("Noun"));
        assertTrue(formatted.contains("Genitive"));
        assertTrue(formatted.contains("Lemma: {som"));
    }
}
