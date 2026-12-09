package com.miqu.android.recitation;

import com.miqu.android.recitation.model.RootEntry;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class LexiconParserTest {

    @Test
    public void testRootEntryCreationAndSearch() {
        RootEntry entry = new RootEntry(
                "سلم",
                "to be safe, sound, secure, unimpaired, free of blemish, surrender, submit, pay in advance, peace.",
                140);

        assertEquals("سلم", entry.root);
        assertEquals(140, entry.occurrencesCount);
        assertNotNull(entry.definition);
    }

    @Test
    public void testRootFormatting() {
        String root = "سلم";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < root.length(); i++) {
            if (i > 0) sb.append(' ');
            sb.append(root.charAt(i));
        }
        assertEquals("س ل م", sb.toString());
    }
}
