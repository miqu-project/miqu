package com.miqu.android.gallery.galleryview;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SmartLayoutEngineTest {

    private static final int SCREEN_W = 1080;
    private static final int SCREEN_H = 2400;

    private static long dayMillis(int year, int month, int day, int hour) {
        Calendar cal = Calendar.getInstance();
        cal.set(year, month, day, hour, 0, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private static GalleryMediaItem item(long id, long dateMillis, int w, int h) {
        return new GalleryMediaItem(id, dateMillis, w, h, false, 0L);
    }

    private static void assertAllRowsFillTotalSpans(List<GalleryListItem> items) {
        int rowSpanSum = 0;
        for (GalleryListItem li : items) {
            if (!li.isMedia()) {
                assertEquals("Row before header must be complete", 0, rowSpanSum);
                assertEquals(GalleryListItem.TOTAL_SPANS, li.spanSize);
                continue;
            }
            assertTrue("Span must be >= 10, was " + li.spanSize, li.spanSize >= 10);
            assertTrue("Height must be > 0", li.targetHeight > 0);
            rowSpanSum += li.spanSize;
            if (rowSpanSum == GalleryListItem.TOTAL_SPANS) {
                rowSpanSum = 0;
            } else {
                assertTrue("Row overflowed TOTAL_SPANS: " + rowSpanSum, rowSpanSum < GalleryListItem.TOTAL_SPANS);
            }
        }
        assertEquals("Final row must be complete", 0, rowSpanSum);
    }

    @Test
    public void threeColumns_soloPortrait_fillsFullRowWithClampedHeight() {
        long day = dayMillis(2026, Calendar.JANUARY, 10, 12);
        List<GalleryMediaItem> media = new ArrayList<>();
        media.add(item(1, day, 900, 3000)); // tall portrait (r = 0.3)

        List<GalleryListItem> result = SmartLayoutEngine.process(media, 3, SCREEN_W, SCREEN_H, false);
        assertEquals(1, result.size());
        assertEquals(GalleryListItem.TOTAL_SPANS, result.get(0).spanSize);
        assertTrue(result.get(0).targetHeight <= Math.round(SCREEN_H * 0.85f));
    }

    @Test
    public void threeColumns_sameDayRuns_neverLeaveOrphansAndSumTo60() {
        long day1 = dayMillis(2026, Calendar.FEBRUARY, 5, 10);
        long day2 = dayMillis(2026, Calendar.FEBRUARY, 4, 10);

        for (int count = 1; count <= 9; count++) {
            List<GalleryMediaItem> media = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int w = (i % 2 == 0) ? 1200 : 900;
                int h = (i % 2 == 0) ? 900 : 1200;
                media.add(item(i + 1, day1 - i * 1000L, w, h));
            }
            media.add(item(100, day2, 1000, 1000));

            List<GalleryListItem> result = SmartLayoutEngine.process(media, 3, SCREEN_W, SCREEN_H, true);
            assertAllRowsFillTotalSpans(result);
        }
    }

    @Test
    public void threeColumns_panorama_getsFullRow() {
        long day = dayMillis(2026, Calendar.MARCH, 1, 14);
        List<GalleryMediaItem> media = new ArrayList<>();
        media.add(item(1, day, 1000, 1000));
        media.add(item(2, day - 1000L, 2400, 800)); // panorama r = 3.0
        media.add(item(3, day - 2000L, 1000, 1000));

        List<GalleryListItem> result = SmartLayoutEngine.process(media, 3, SCREEN_W, SCREEN_H, false);
        assertEquals(3, result.size());
        assertEquals(GalleryListItem.TOTAL_SPANS, result.get(0).spanSize);
        assertEquals(GalleryListItem.TOTAL_SPANS, result.get(1).spanSize);
        assertEquals(GalleryListItem.TOTAL_SPANS, result.get(2).spanSize);
    }

    @Test
    public void threeColumns_extremeAspectRatioDisparity_respectsMinSpanAndExactSum() {
        long day = dayMillis(2026, Calendar.APRIL, 12, 9);
        List<GalleryMediaItem> media = new ArrayList<>();
        media.add(item(1, day, 200, 1000));        // r = 0.2
        media.add(item(2, day - 1000L, 1700, 1000)); // r = 1.7
        media.add(item(3, day - 2000L, 1700, 1000)); // r = 1.7

        List<GalleryListItem> result = SmartLayoutEngine.process(media, 3, SCREEN_W, SCREEN_H, false);
        assertAllRowsFillTotalSpans(result);
    }

    @Test
    public void fourAndFiveColumns_useUniformSquareGrid() {
        long day = dayMillis(2026, Calendar.MAY, 20, 11);
        List<GalleryMediaItem> media = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            media.add(item(i + 1, day - i * 1000L, 1600, 900));
        }

        List<GalleryListItem> fourCol = SmartLayoutEngine.process(media, 4, SCREEN_W, SCREEN_H, false);
        for (GalleryListItem li : fourCol) {
            assertEquals(15, li.spanSize);
            assertEquals(SCREEN_W / 4, li.targetHeight);
        }

        List<GalleryListItem> fiveCol = SmartLayoutEngine.process(media, 5, SCREEN_W, SCREEN_H, false);
        for (GalleryListItem li : fiveCol) {
            assertEquals(12, li.spanSize);
            assertEquals(SCREEN_W / 5, li.targetHeight);
        }
    }
}
