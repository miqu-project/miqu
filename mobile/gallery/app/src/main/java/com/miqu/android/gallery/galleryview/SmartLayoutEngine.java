package com.miqu.android.gallery.galleryview;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class SmartLayoutEngine {
    // Keep formats for when we ACTUALLY need to generate a text header
    private static final SimpleDateFormat Y_FORMAT = new SimpleDateFormat("yyyy", Locale.getDefault());
    private static final SimpleDateFormat M_FORMAT = new SimpleDateFormat("MMMM", Locale.getDefault());
    private static final SimpleDateFormat D_FORMAT = new SimpleDateFormat("EEE, MMMM dd", Locale.getDefault());

    // --- OPTIMIZATION: Reusable Calendars to prevent Memory Churn ---
    private static final Calendar CAL = Calendar.getInstance();
    private static final Calendar LOOKAHEAD_CAL = Calendar.getInstance();

    private static final float RATIO_PANORAMA = 1.75f;
    private static final float RATIO_PORTRAIT = 0.85f;
    private static final float MAX_HERO_HEIGHT_PCT = 0.85f;
    private static final int TOTAL_SPANS = 60;
    private static final int MIN_SPAN_THRESHOLD = 10;

    private static int calculateItemWidth(int spanSize, int screenWidth) {
        return Math.round((screenWidth / (float) TOTAL_SPANS) * spanSize);
    }

    // OVERLOADED METHOD: If someone calls this without the boolean, default to true
    public static List<GalleryListItem> process(List<GalleryMediaItem> rawMedia, int targetColumns, int screenWidth, int screenHeight) {
        return process(rawMedia, targetColumns, screenWidth, screenHeight, true);
    }

    // MAIN METHOD: Now accepts the showHeaders boolean
    public static List<GalleryListItem> process(List<GalleryMediaItem> rawMedia, int targetColumns, int screenWidth, int screenHeight, boolean showHeaders) {
        List<GalleryListItem> processedList = new ArrayList<>();

        long systemTime = System.currentTimeMillis();
        CAL.setTimeInMillis(systemTime);
        int systemYear = CAL.get(Calendar.YEAR);
        int systemMonth = CAL.get(Calendar.MONTH);

        int defaultSpanSize = TOTAL_SPANS / targetColumns;
        int defaultSquareHeight = screenWidth / targetColumns;
        int currentMediaIndex = 0;

        int curY = -1;
        int curM = -1;
        int curDayOfYear = -1;
        int curDayYear = -1;

        for (int i = 0; i < rawMedia.size(); i++) {
            GalleryMediaItem item1 = rawMedia.get(i);
            long currentMillis = item1.getBestDateMillis();

            CAL.setTimeInMillis(currentMillis);
            int itemY = CAL.get(Calendar.YEAR);
            int itemM = CAL.get(Calendar.MONTH);
            int itemDayOfYear = CAL.get(Calendar.DAY_OF_YEAR);

            // --- 1. Headers ---
            // Wrapped entirely in the showHeaders condition!
            if (showHeaders) {
                boolean yearChanged = (itemY != curY);
                boolean monthChanged = (itemM != curM);

                if (yearChanged || monthChanged) {
                    boolean isCurrentMonthAndYear = (itemY == systemYear) && (itemM == systemMonth);
                    boolean shouldHideMonth = (targetColumns == 3 || targetColumns == 4) && isCurrentMonthAndYear;

                    if (!shouldHideMonth) {
                        GalleryListItem headerItem;
                        if (itemY == systemYear) {
                            headerItem = GalleryListItem.header(GalleryListItem.TYPE_MONTH, M_FORMAT.format(CAL.getTime()));
                        } else {
                            String headerText = M_FORMAT.format(CAL.getTime()) + ", " + Y_FORMAT.format(CAL.getTime());
                            headerItem = GalleryListItem.header(GalleryListItem.TYPE_MONTH, headerText);
                        }
                        headerItem.hideCheckButton = (targetColumns == 3 || targetColumns == 4);
                        processedList.add(headerItem);
                    }
                    curY = itemY;
                    curM = itemM;
                }

                // DATE HEADER: "Today", "Yesterday", "Tuesday", etc.
                if ((targetColumns == 3 || targetColumns == 4) && (itemDayOfYear != curDayOfYear || itemY != curDayYear)) {
                    String displayLabel = getRelativeDayLabel(currentMillis);
                    processedList.add(GalleryListItem.header(GalleryListItem.TYPE_DATE, displayLabel));
                    curDayOfYear = itemDayOfYear;
                    curDayYear = itemY; // Track year too, in case of Jan 1st rollover
                }
            }

            // --- 2. Smart Layout (ONLY for 3 Columns) ---
            if (targetColumns == 3) {
                float r1 = item1.getAspectRatio();

                if (r1 > RATIO_PANORAMA) {
                    int panH = Math.round(screenWidth / r1);
                    int panW = calculateItemWidth(TOTAL_SPANS, screenWidth);
                    processedList.add(GalleryListItem.media(item1, TOTAL_SPANS, panW, panH,  currentMediaIndex++));
                    continue;
                }

                boolean nextSame   = isSameDay(itemY, itemDayOfYear, i + 1, rawMedia);
                boolean thirdSame  = isSameDay(itemY, itemDayOfYear, i + 2, rawMedia);
                boolean fourthSame = isSameDay(itemY, itemDayOfYear, i + 3, rawMedia);
                boolean fifthSame  = isSameDay(itemY, itemDayOfYear, i + 4, rawMedia);

                // ==========================================
                // PENTAD LOGIC (5 Photos) - 2 on top, 3 below
                // ==========================================
                if (nextSame && thirdSame && fourthSame && fifthSame) {
                    boolean sixthSame = isSameDay(itemY, itemDayOfYear, i + 5, rawMedia);

                    if (!sixthSame) {
                        GalleryMediaItem item2 = rawMedia.get(i + 1);
                        GalleryMediaItem item3 = rawMedia.get(i + 2);
                        GalleryMediaItem item4 = rawMedia.get(i + 3);
                        GalleryMediaItem item5 = rawMedia.get(i + 4);

                        float r2 = item2.getAspectRatio();
                        float r3 = item3.getAspectRatio();
                        float r4 = item4.getAspectRatio();
                        float r5 = item5.getAspectRatio();

                        float row1Total = r1 + r2;
                        float row2Total = r3 + r4 + r5;

                        int p1 = Math.max(MIN_SPAN_THRESHOLD, Math.min(50, Math.round(TOTAL_SPANS * (r1 / row1Total))));
                        int p2 = TOTAL_SPANS - p1;

                        int p3 = Math.round(TOTAL_SPANS * (r3 / row2Total));
                        int p4 = Math.round(TOTAL_SPANS * (r4 / row2Total));
                        int p5 = TOTAL_SPANS - (p3 + p4);

                        if (p3 >= MIN_SPAN_THRESHOLD && p4 >= MIN_SPAN_THRESHOLD && p5 >= MIN_SPAN_THRESHOLD) {
                            int row1H = Math.round(screenWidth / row1Total);
                            int row2H = Math.round(screenWidth / row2Total);

                            int w1 = calculateItemWidth(p1, screenWidth);
                            int w2 = calculateItemWidth(p2, screenWidth);
                            int w3 = calculateItemWidth(p3, screenWidth);
                            int w4 = calculateItemWidth(p4, screenWidth);
                            int w5 = calculateItemWidth(p5, screenWidth);

                            processedList.add(GalleryListItem.media(item1, p1, w1, row1H, currentMediaIndex++));
                            processedList.add(GalleryListItem.media(item2, p2, w2, row1H,  currentMediaIndex++));
                            processedList.add(GalleryListItem.media(item3, p3, w3, row2H, currentMediaIndex++));
                            processedList.add(GalleryListItem.media(item4, p4, w4, row2H, currentMediaIndex++));
                            processedList.add(GalleryListItem.media(item5, p5, w5, row2H,  currentMediaIndex++));
                            i += 4;
                            continue;
                        }
                    }
                }

                // ==========================================
                // QUAD LOGIC (4 Photos) - 2 on top, 2 below
                // ==========================================
                if (nextSame && thirdSame && fourthSame) {
                    GalleryMediaItem item2 = rawMedia.get(i + 1);
                    GalleryMediaItem item3 = rawMedia.get(i + 2);
                    GalleryMediaItem item4 = rawMedia.get(i + 3);

                    float r2 = item2.getAspectRatio();
                    float r3 = item3.getAspectRatio();
                    float r4 = item4.getAspectRatio();

                    float minR = Math.min(Math.min(r1, r2), Math.min(r3, r4));
                    float maxR = Math.max(Math.max(r1, r2), Math.max(r3, r4));

                    if ((maxR / minR) < 1.65f) {
                        int qs1 = Math.max(MIN_SPAN_THRESHOLD, Math.min(50, Math.round(60f * (r1 / (r1 + r2)))));
                        int qs2 = TOTAL_SPANS - qs1;
                        int qs3 = Math.max(MIN_SPAN_THRESHOLD, Math.min(50, Math.round(60f * (r3 / (r3 + r4)))));
                        int qs4 = TOTAL_SPANS - qs3;
                        int row1H = Math.round(screenWidth / (r1 + r2));
                        int row2H = Math.round(screenWidth / (r3 + r4));

                        int w1 = calculateItemWidth(qs1, screenWidth);
                        int w2 = calculateItemWidth(qs2, screenWidth);
                        int w3 = calculateItemWidth(qs3, screenWidth);
                        int w4 = calculateItemWidth(qs4, screenWidth);

                        if (row1H <= screenHeight && row2H <= screenHeight) {
                            processedList.add(GalleryListItem.media(item1, qs1, w1, row1H, currentMediaIndex++));
                            processedList.add(GalleryListItem.media(item2, qs2, w2, row1H,  currentMediaIndex++));
                            processedList.add(GalleryListItem.media(item3, qs3, w3, row2H, currentMediaIndex++));
                            processedList.add(GalleryListItem.media(item4, qs4, w4, row2H,  currentMediaIndex++));
                            i += 3;
                            continue;
                        }
                    }
                }

                // ==========================================
                // TRIPLET LOGIC (3 Photos) - 1 Row
                // ==========================================
                if (nextSame && thirdSame) {
                    if (!(fourthSame && !fifthSame)) {
                        GalleryMediaItem item2 = rawMedia.get(i + 1);
                        GalleryMediaItem item3 = rawMedia.get(i + 2);

                        float r2 = item2.getAspectRatio();
                        float r3 = item3.getAspectRatio();

                        if (r2 <= RATIO_PANORAMA && r3 <= RATIO_PANORAMA) {
                            float totalR = r1 + r2 + r3;
                            int s1 = Math.round(TOTAL_SPANS * (r1 / totalR));
                            int s2 = Math.round(TOTAL_SPANS * (r2 / totalR));
                            int s3 = TOTAL_SPANS - (s1 + s2);

                            if (s1 >= MIN_SPAN_THRESHOLD && s2 >= MIN_SPAN_THRESHOLD && s3 >= MIN_SPAN_THRESHOLD) {
                                int rowH = Math.round(screenWidth / totalR);
                                int w1 = calculateItemWidth(s1, screenWidth);
                                int w2 = calculateItemWidth(s2, screenWidth);
                                int w3 = calculateItemWidth(s3, screenWidth);

                                processedList.add(GalleryListItem.media(item1, s1, w1, rowH, currentMediaIndex++));
                                processedList.add(GalleryListItem.media(item2, s2, w2, rowH, currentMediaIndex++));
                                processedList.add(GalleryListItem.media(item3, s3, w3, rowH,  currentMediaIndex++));
                                i += 2;
                                continue;
                            }
                        }
                    }
                }

                // ==========================================
                // PAIR LOGIC (2 Photos) - 1 Row
                // ==========================================
                if (nextSame) {
                    GalleryMediaItem item2 = rawMedia.get(i + 1);
                    float r2 = item2.getAspectRatio();

                    if (r2 <= RATIO_PANORAMA) {
                        int s1 = Math.round(TOTAL_SPANS * (r1 / (r1 + r2)));
                        int s2 = TOTAL_SPANS - s1;

                        if (s1 >= MIN_SPAN_THRESHOLD && s2 >= MIN_SPAN_THRESHOLD) {
                            int rowH = Math.round(screenWidth / (r1 + r2));
                            int w1 = calculateItemWidth(s1, screenWidth);
                            int w2 = calculateItemWidth(s2, screenWidth);

                            processedList.add(GalleryListItem.media(item1, s1, w1, rowH,  currentMediaIndex++));
                            processedList.add(GalleryListItem.media(item2, s2, w2, rowH, currentMediaIndex++));
                            i++;
                            continue;
                        }
                    }
                }

                // ==========================================
                // SOLO LOGIC (1 Photo)
                // ==========================================
                int soloSpan = TOTAL_SPANS;
                int soloHeight;
                if (r1 < RATIO_PORTRAIT) {
                    int fullWidthHeight = Math.round(screenWidth / r1);
                    if (fullWidthHeight <= screenHeight * 0.75f) {
                        soloSpan = TOTAL_SPANS;
                        soloHeight = fullWidthHeight;
                    } else {
                        soloSpan = 30;
                        soloHeight = Math.min(Math.round((screenWidth * 0.5f) / r1), (int)(screenHeight * 0.8f));
                    }
                } else {
                    if (r1 > 1.85f) {
                        soloSpan = 40;
                        soloHeight = Math.round((screenWidth * (40f / 60f)) / r1);
                    } else {
                        soloSpan = TOTAL_SPANS;
                        soloHeight = Math.round(screenWidth / r1);
                    }
                    soloHeight = Math.min(soloHeight, (int)(screenHeight * MAX_HERO_HEIGHT_PCT));
                }
                int soloWidth = calculateItemWidth(soloSpan, screenWidth);
                processedList.add(GalleryListItem.media(item1, soloSpan, soloWidth, soloHeight,  currentMediaIndex++));
                continue;
            }

            // --- 3. SQUARE GRID (For 4 and 5 Columns) ---
            int squareWidth = calculateItemWidth(defaultSpanSize, screenWidth);
            processedList.add(GalleryListItem.media(item1, defaultSpanSize, squareWidth, defaultSquareHeight,  currentMediaIndex++));
        }
        return processedList;
    }

    // --- OPTIMIZATION: Instant lookahead without object creation ---
    private static boolean isSameDay(int currentYear, int currentDayOfYear, int targetIndex, List<GalleryMediaItem> list) {
        if (targetIndex >= list.size()) return false;

        long targetMillis = list.get(targetIndex).getBestDateMillis();

        LOOKAHEAD_CAL.setTimeInMillis(targetMillis);
        return LOOKAHEAD_CAL.get(Calendar.DAY_OF_YEAR) == currentDayOfYear &&
                LOOKAHEAD_CAL.get(Calendar.YEAR) == currentYear;
    }

    // --- OPTIMIZATION: Cleaned up Relative label logic ---
    private static String getRelativeDayLabel(long timeInMillis) {
        LOOKAHEAD_CAL.setTimeInMillis(System.currentTimeMillis());
        int currentDay = LOOKAHEAD_CAL.get(Calendar.DAY_OF_YEAR);
        int currentYear = LOOKAHEAD_CAL.get(Calendar.YEAR);

        LOOKAHEAD_CAL.setTimeInMillis(timeInMillis);
        int targetDay = LOOKAHEAD_CAL.get(Calendar.DAY_OF_YEAR);
        int targetYear = LOOKAHEAD_CAL.get(Calendar.YEAR);

        if (currentYear == targetYear) {
            if (currentDay == targetDay) return "Today";
            if (currentDay - targetDay == 1) return "Yesterday";
        } else if (currentYear - targetYear == 1) {
            int maxDaysInPrevYear = LOOKAHEAD_CAL.getActualMaximum(Calendar.DAY_OF_YEAR);
            if (currentDay == 1 && targetDay == maxDaysInPrevYear) {
                return "Yesterday";
            }
        }

        return D_FORMAT.format(new Date(timeInMillis));
    }
}