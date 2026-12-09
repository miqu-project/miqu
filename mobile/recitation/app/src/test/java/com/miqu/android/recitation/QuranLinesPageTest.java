package com.miqu.android.recitation;

import org.junit.Test;

import java.io.File;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class QuranLinesPageTest {

    private File getQuranLinesDir() {
        File[] candidates = {
                new File("src/main/assets/quran_lines"),
                new File("app/src/main/assets/quran_lines"),
                new File("/home/anisur/projects/miqu-android-apps/recitation/app/src/main/assets/quran_lines"),
                new File("/home/anisur/miqu-project/miqu/mobile/recitation/app/src/main/assets/quran_lines"),
                new File("/home/anisur/miqu-project/miqu/mobile/recitation/assets/quran_lines")
        };
        for (File c : candidates) {
            if (c.exists() && c.isDirectory()) return c;
        }
        return new File("src/main/assets/quran_lines");
    }

    private File findLineFile(File baseDir, String pageStr, int lineNum) {
        String lineStr = String.format(Locale.US, "line_%02d", lineNum);
        File webpFile = new File(baseDir, pageStr + "/" + lineStr + ".webp");
        if (webpFile.exists()) return webpFile;
        File pngFile = new File(baseDir, pageStr + "/" + lineStr + ".png");
        if (pngFile.exists()) return pngFile;
        return null;
    }

    @Test
    public void testPage004Line04FileExists() {
        File baseDir = getQuranLinesDir();
        File file = findLineFile(baseDir, "page_004", 4);
        assertNotNull("line_04 (.webp or .png) must exist", file);
        assertTrue("line_04 file must not be empty", file.length() > 0);
    }

    @Test
    public void testPage004All15LinesExist() {
        File baseDir = getQuranLinesDir();
        for (int i = 1; i <= 15; i++) {
            File lineFile = findLineFile(baseDir, "page_004", i);
            assertNotNull("Line " + i + " (.webp or .png) must exist", lineFile);
            assertTrue("Line " + i + " file must not be empty", lineFile.length() > 0);
        }
    }

    @Test
    public void testPage001Has7Lines() {
        File baseDir = getQuranLinesDir();
        for (int i = 1; i <= 7; i++) {
            File lineFile = findLineFile(baseDir, "page_001", i);
            assertNotNull("Page 1 Line " + i + " (.webp or .png) must exist", lineFile);
            assertTrue("Page 1 Line " + i + " file must not be empty", lineFile.length() > 0);
        }
    }

    @Test
    public void testTotalPagesCount() {
        File baseDir = getQuranLinesDir();
        assertTrue("quran_lines directory must exist", baseDir.exists());
        File[] pages = baseDir.listFiles(f -> f.isDirectory() && f.getName().startsWith("page_"));
        assertEquals("Total pages in quran_lines should be 615", 615, pages != null ? pages.length : 0);
    }
}
