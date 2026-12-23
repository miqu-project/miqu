package com.miqu.android.gallery.galleryview;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class SmartLayoutEngine {
    public static final int MODE_COMFORTABLE = 2;
    private static final float RATIO_PANORAMA = 1.75f;
    private static final float MAX_HERO_HEIGHT_PCT = 0.85f;
    private static final float MAX_ROW_HEIGHT_PCT = 0.65f;
    private static final float MIN_ROW_WIDTH_PCT = 0.22f;
    private static final float MAX_TRIPLET_RATIO_SUM = 4.2f;
    private static final int TOTAL_SPANS = 60;
    private static final int MIN_SPAN_THRESHOLD = 10;

    private static int calculateItemWidth(int spanSize, int screenWidth) {
        return Math.round((screenWidth / (float) TOTAL_SPANS) * spanSize);
    }

    private static int clamp(int value, int min, int max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, value));
    }

    // OVERLOADED METHOD: If someone calls this without the boolean, default to true
    public static List<GalleryListItem> process(List<GalleryMediaItem> rawMedia, int targetColumns, int screenWidth, int screenHeight) {
        return process(rawMedia, targetColumns, screenWidth, screenHeight, true);
    }

    // MAIN METHOD: Now accepts the showHeaders boolean
    public static List<GalleryListItem> process(List<GalleryMediaItem> rawMedia, int targetColumns, int screenWidth, int screenHeight, boolean showHeaders) {
        List<GalleryListItem> processedList = new ArrayList<>();
        if (rawMedia == null || rawMedia.isEmpty() || targetColumns <= 0) {
            return processedList;
        }

        // Per-call instances so concurrent background pre-warming and UI-thread layout passes are thread-safe.
        SimpleDateFormat yFormat = new SimpleDateFormat("yyyy", Locale.getDefault());
        SimpleDateFormat mFormat = new SimpleDateFormat("MMMM", Locale.getDefault());
        SimpleDateFormat dFormat = new SimpleDateFormat("EEE, MMMM dd", Locale.getDefault());
        Calendar cal = Calendar.getInstance();
        Calendar lookaheadCal = Calendar.getInstance();

        long systemTime = System.currentTimeMillis();
        cal.setTimeInMillis(systemTime);
        int systemYear = cal.get(Calendar.YEAR);
        int systemMonth = cal.get(Calendar.MONTH);
        int systemDayOfYear = cal.get(Calendar.DAY_OF_YEAR);

        boolean isComfortable = (targetColumns == MODE_COMFORTABLE);
        boolean isDense = (targetColumns >= 5);
        int gridColumns = isComfortable ? 3 : Math.max(1, targetColumns);
        int defaultSpanSize = TOTAL_SPANS / gridColumns;
        int defaultSquareHeight = screenWidth / gridColumns;
        int minRowHeight = Math.round(screenWidth * MIN_ROW_WIDTH_PCT);
        int maxHeroHeight = Math.max(minRowHeight, Math.round(screenHeight * MAX_HERO_HEIGHT_PCT));
        int maxMultiRowHeight = Math.max(minRowHeight, Math.round(screenHeight * MAX_ROW_HEIGHT_PCT));
        int currentMediaIndex = 0;

        int curY = -1;
        int curM = -1;
        int curDayOfYear = -1;
        int curDayYear = -1;

        for (int i = 0; i < rawMedia.size(); i++) {
            GalleryMediaItem item1 = rawMedia.get(i);
            long currentMillis = item1.getBestDateMillis();

            cal.setTimeInMillis(currentMillis);
            int itemY = cal.get(Calendar.YEAR);
            int itemM = cal.get(Calendar.MONTH);
            int itemDayOfYear = cal.get(Calendar.DAY_OF_YEAR);

            // --- 1. Headers ---
            if (showHeaders) {
                boolean yearChanged = (itemY != curY);
                boolean monthChanged = (itemM != curM);

                if (yearChanged || monthChanged) {
                    boolean isCurrentMonthAndYear = (itemY == systemYear) && (itemM == systemMonth);
                    boolean shouldHideMonth = !isDense && isCurrentMonthAndYear;

                    if (!shouldHideMonth) {
                        GalleryListItem headerItem;
                        Date headerDate = cal.getTime();
                        if (itemY == systemYear) {
                            headerItem = GalleryListItem.header(GalleryListItem.TYPE_MONTH, mFormat.format(headerDate));
                        } else {
                            String headerText = mFormat.format(headerDate) + ", " + yFormat.format(headerDate);
                            headerItem = GalleryListItem.header(GalleryListItem.TYPE_MONTH, headerText);
                        }
                        headerItem.hideCheckButton = !isDense;
                        processedList.add(headerItem);
                    }
                    curY = itemY;
                    curM = itemM;
                }

                // DATE HEADER: "Today", "Yesterday", "Tuesday", etc.
                if (!isDense && (itemDayOfYear != curDayOfYear || itemY != curDayYear)) {
                    String displayLabel = getRelativeDayLabel(currentMillis, systemYear, systemDayOfYear, lookaheadCal, dFormat);
                    processedList.add(GalleryListItem.header(GalleryListItem.TYPE_DATE, displayLabel));
                    curDayOfYear = itemDayOfYear;
                    curDayYear = itemY;
                }
            }

            // --- 2. Smart Layout (ONLY for Smart mode) ---
            if (isComfortable) {
                float r1 = item1.getAspectRatio();

                // Panorama / ultra-wide items always get their own full-width hero row.
                if (r1 > RATIO_PANORAMA) {
                    int panH = clamp(Math.round(screenWidth / r1), minRowHeight, maxHeroHeight);
                    int panW = calculateItemWidth(TOTAL_SPANS, screenWidth);
                    processedList.add(GalleryListItem.media(item1, TOTAL_SPANS, panW, panH, currentMediaIndex++));
                    continue;
                }

                // When headers are shown, group contiguous same-day non-panorama runs so rows never leave orphans.
                // When headers are hidden, collapse day boundaries so items flow continuously across dates.
                int runEnd = i + 1;
                while (runEnd < rawMedia.size()
                        && (!showHeaders || isSameDay(itemY, itemDayOfYear, runEnd, rawMedia, lookaheadCal))
                        && rawMedia.get(runEnd).getAspectRatio() <= RATIO_PANORAMA) {
                    runEnd++;
                }

                int remaining = runEnd - i;
                if (remaining == 1) {
                    int soloHeight = clamp(Math.round(screenWidth / r1), minRowHeight, maxHeroHeight);
                    int soloWidth = calculateItemWidth(TOTAL_SPANS, screenWidth);
                    processedList.add(GalleryListItem.media(item1, TOTAL_SPANS, soloWidth, soloHeight, currentMediaIndex++));
                    continue;
                }

                int rowCount = chooseRowCount(rawMedia, i, remaining);
                float[] ratios = new float[rowCount];
                float ratioSum = 0f;
                for (int k = 0; k < rowCount; k++) {
                    float r = rawMedia.get(i + k).getAspectRatio();
                    ratios[k] = r;
                    ratioSum += r;
                }

                int[] spans = allocateSpans(ratios, ratioSum);
                int rowH = clamp(Math.round(screenWidth / ratioSum), minRowHeight, maxMultiRowHeight);
                for (int k = 0; k < rowCount; k++) {
                    int w = calculateItemWidth(spans[k], screenWidth);
                    processedList.add(GalleryListItem.media(
                            rawMedia.get(i + k), spans[k], w, rowH, currentMediaIndex++));
                }
                i += rowCount - 1;
                continue;
            }

            // --- 3. SQUARE GRID (For 4 and 5 Columns) ---
            int squareWidth = calculateItemWidth(defaultSpanSize, screenWidth);
            processedList.add(GalleryListItem.media(item1, defaultSpanSize, squareWidth, defaultSquareHeight, currentMediaIndex++));
        }
        return processedList;
    }

    /**
     * Picks 2 or 3 items for the next mosaic row within a same-day non-panorama run of length
     * {@code remaining >= 2}, ensuring we never strand a single-item orphan at the end of a run
     * and keeping wide landscapes from being overly squished into 3-up rows.
     */
    private static int chooseRowCount(List<GalleryMediaItem> media, int startIndex, int remaining) {
        if (remaining == 2 || remaining == 4 || remaining == 5) {
            // 2 -> [2], 4 -> [2, 2], 5 -> [2, 3]
            return 2;
        }
        if (remaining == 3) {
            return 3;
        }

        // remaining >= 6: both 2 (leaves >= 4) and 3 (leaves >= 3) avoid orphans.
        float r1 = media.get(startIndex).getAspectRatio();
        float r2 = media.get(startIndex + 1).getAspectRatio();
        float r3 = media.get(startIndex + 2).getAspectRatio();
        float sum3 = r1 + r2 + r3;
        if (sum3 > MAX_TRIPLET_RATIO_SUM) {
            return 2;
        }
        float minR = Math.min(r1, Math.min(r2, r3));
        if (TOTAL_SPANS * (minR / sum3) < MIN_SPAN_THRESHOLD) {
            return 2;
        }
        return 3;
    }

    /**
     * Allocates {@link #TOTAL_SPANS} across {@code ratios.length} items using largest-remainder
     * rounding while enforcing {@link #MIN_SPAN_THRESHOLD} per item so the sum is always exact.
     */
    private static int[] allocateSpans(float[] ratios, float ratioSum) {
        int n = ratios.length;
        int[] spans = new int[n];
        boolean[] locked = new boolean[n];
        int remainingSpans = TOTAL_SPANS;
        float unlockedRatioSum = ratioSum;

        // Iteratively lock any item whose proportional share falls below MIN_SPAN_THRESHOLD.
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int k = 0; k < n; k++) {
                if (locked[k]) continue;
                float share = remainingSpans * (ratios[k] / unlockedRatioSum);
                if (share < MIN_SPAN_THRESHOLD) {
                    spans[k] = MIN_SPAN_THRESHOLD;
                    locked[k] = true;
                    remainingSpans -= MIN_SPAN_THRESHOLD;
                    unlockedRatioSum -= ratios[k];
                    changed = true;
                }
            }
        }

        // Largest-remainder rounding across unlocked items.
        double[] remainders = new double[n];
        int assigned = 0;
        for (int k = 0; k < n; k++) {
            if (locked[k]) {
                assigned += spans[k];
                remainders[k] = -1.0;
            } else {
                double exact = unlockedRatioSum > 0f
                        ? remainingSpans * (ratios[k] / (double) unlockedRatioSum)
                        : (double) remainingSpans / n;
                int floorVal = (int) Math.floor(exact);
                spans[k] = floorVal;
                assigned += floorVal;
                remainders[k] = exact - floorVal;
            }
        }

        int leftover = TOTAL_SPANS - assigned;
        while (leftover > 0) {
            int bestIdx = -1;
            double bestRem = -1.0;
            for (int k = 0; k < n; k++) {
                if (!locked[k] && remainders[k] > bestRem) {
                    bestRem = remainders[k];
                    bestIdx = k;
                }
            }
            if (bestIdx == -1) {
                bestIdx = 0;
            }
            spans[bestIdx]++;
            remainders[bestIdx] = -1.0;
            leftover--;
        }

        return spans;
    }

    private static boolean isSameDay(int currentYear, int currentDayOfYear, int targetIndex,
                                     List<GalleryMediaItem> list, Calendar lookaheadCal) {
        if (targetIndex >= list.size()) return false;

        long targetMillis = list.get(targetIndex).getBestDateMillis();
        lookaheadCal.setTimeInMillis(targetMillis);
        return lookaheadCal.get(Calendar.DAY_OF_YEAR) == currentDayOfYear
                && lookaheadCal.get(Calendar.YEAR) == currentYear;
    }

    private static String getRelativeDayLabel(long timeInMillis, int currentYear, int currentDay,
                                              Calendar lookaheadCal, SimpleDateFormat dFormat) {
        lookaheadCal.setTimeInMillis(timeInMillis);
        int targetDay = lookaheadCal.get(Calendar.DAY_OF_YEAR);
        int targetYear = lookaheadCal.get(Calendar.YEAR);

        if (currentYear == targetYear) {
            if (currentDay == targetDay) return "Today";
            if (currentDay - targetDay == 1) return "Yesterday";
        } else if (currentYear - targetYear == 1) {
            int maxDaysInPrevYear = lookaheadCal.getActualMaximum(Calendar.DAY_OF_YEAR);
            if (currentDay == 1 && targetDay == maxDaysInPrevYear) {
                return "Yesterday";
            }
        }

        return dFormat.format(new Date(timeInMillis));
    }
}
