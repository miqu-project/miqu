package com.miqu.android.reader.pdfreader.utils;

import android.graphics.RectF;

import com.miqu.android.reader.pdfreader.dataclass.Matches;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * Extracts case-insensitive text matches on a PDF page along with accurate
 * top-down bounding rectangles in PDF point coordinates.
 */
public class PositionAwarePDFTextStripper extends PDFTextStripper {

    private static final Writer NO_OP_WRITER = new Writer() {
        @Override
        public void write(char[] cbuf, int off, int len) {}

        @Override
        public void flush() {}

        @Override
        public void close() {}
    };

    private final List<Matches> matches = new ArrayList<>();
    private final StringBuilder pageText = new StringBuilder();
    private final List<TextPosition> charPositions = new ArrayList<>();

    private String searchQuery = "";
    private int currentPageIndex = 0;

    public PositionAwarePDFTextStripper() throws IOException {
        super();
        setSortByPosition(true);
    }

    public List<Matches> findMatches(PDDocument document, String query, int pageIndex) throws IOException {
        this.matches.clear();
        this.searchQuery = query.toLowerCase();
        this.currentPageIndex = pageIndex;
        this.pageText.setLength(0);
        this.charPositions.clear();

        if (this.searchQuery.isEmpty()) {
            return new ArrayList<>();
        }

        setStartPage(pageIndex + 1);
        setEndPage(pageIndex + 1);
        writeText(document, NO_OP_WRITER);

        return new ArrayList<>(matches);
    }

    @Override
    protected void writePageStart() throws IOException {
        pageText.setLength(0);
        charPositions.clear();
        super.writePageStart();
    }

    @Override
    protected void writeString(String string, List<TextPosition> textPositions) throws IOException {
        if (string == null || string.isEmpty()) return;

        int posCount = textPositions != null ? textPositions.size() : 0;
        for (int i = 0; i < string.length(); i++) {
            pageText.append(Character.toLowerCase(string.charAt(i)));
            TextPosition tp = posCount > 0
                    ? textPositions.get(Math.min(i, posCount - 1))
                    : null;
            charPositions.add(tp);
        }
    }

    @Override
    protected void writeWordSeparator() throws IOException {
        appendSpace();
    }

    @Override
    protected void writeLineSeparator() throws IOException {
        appendSpace();
    }

    private void appendSpace() {
        if (pageText.length() > 0 && pageText.charAt(pageText.length() - 1) != ' ') {
            pageText.append(' ');
            charPositions.add(null);
        }
    }

    @Override
    protected void writePageEnd() throws IOException {
        findMatchesInPage();
        pageText.setLength(0);
        charPositions.clear();
        super.writePageEnd();
    }

    private void findMatchesInPage() {
        if (pageText.length() == 0 || searchQuery.isEmpty()) return;

        PDPage pdPage = getCurrentPage();
        if (pdPage == null) return;

        PDRectangle box = pdPage.getCropBox();
        if (box == null) {
            box = pdPage.getMediaBox();
        }
        if (box == null) return;

        int rotation = pdPage.getRotation();
        float pageWidth = (rotation == 90 || rotation == 270) ? box.getHeight() : box.getWidth();
        float pageHeight = (rotation == 90 || rotation == 270) ? box.getWidth() : box.getHeight();
        if (pageWidth <= 0 || pageHeight <= 0) return;

        String text = pageText.toString();
        int queryLen = searchQuery.length();
        int searchIndex = text.indexOf(searchQuery);

        while (searchIndex != -1) {
            int endIndex = searchIndex + queryLen;
            Matches match = new Matches(currentPageIndex, searchIndex);
            match.originalPageWidth = pageWidth;
            match.originalPageHeight = pageHeight;

            buildLineRects(searchIndex, endIndex, pageWidth, pageHeight, match);
            if (!match.textRects.isEmpty()) {
                matches.add(match);
            }

            searchIndex = text.indexOf(searchQuery, searchIndex + queryLen);
        }
    }

    private void buildLineRects(
            int startIndex,
            int endIndex,
            float pageWidth,
            float pageHeight,
            Matches match) {

        float lineLeft = Float.MAX_VALUE;
        float lineRight = -Float.MAX_VALUE;
        float lineTop = Float.MAX_VALUE;
        float lineBottom = -Float.MAX_VALUE;
        float currentBaselineY = Float.NaN;
        float currentLineHeight = 0f;
        boolean hasSegment = false;

        int limit = Math.min(endIndex, charPositions.size());
        for (int i = startIndex; i < limit; i++) {
            TextPosition tp = charPositions.get(i);
            if (tp == null) continue;

            float x = tp.getXDirAdj();
            float w = Math.max(tp.getWidthDirAdj(), 1f);
            float baselineY = tp.getYDirAdj();
            float h = tp.getHeightDir();
            float fontPt = tp.getFontSizeInPt();
            float effectiveH = Math.max(h > 0f ? h * 1.35f : 0f, fontPt > 0f ? fontPt * 1.05f : 12f);

            float charTop = baselineY - effectiveH * 0.92f;
            float charBottom = baselineY + effectiveH * 0.28f;
            float padX = effectiveH * 0.14f;

            // Split into a new highlight rectangle when the match wraps to a new line
            if (hasSegment && Math.abs(baselineY - currentBaselineY) > Math.max(currentLineHeight, effectiveH) * 0.6f) {
                addClampedRect(match, lineLeft, lineTop, lineRight, lineBottom, pageWidth, pageHeight);
                lineLeft = Float.MAX_VALUE;
                lineRight = -Float.MAX_VALUE;
                lineTop = Float.MAX_VALUE;
                lineBottom = -Float.MAX_VALUE;
                hasSegment = false;
            }

            if (!hasSegment) {
                currentBaselineY = baselineY;
                currentLineHeight = effectiveH;
                hasSegment = true;
            } else {
                currentLineHeight = Math.max(currentLineHeight, effectiveH);
            }

            lineLeft = Math.min(lineLeft, x - padX);
            lineRight = Math.max(lineRight, x + w + padX);
            lineTop = Math.min(lineTop, charTop);
            lineBottom = Math.max(lineBottom, charBottom);
        }

        if (hasSegment) {
            addClampedRect(match, lineLeft, lineTop, lineRight, lineBottom, pageWidth, pageHeight);
        }
    }

    private void addClampedRect(
            Matches match,
            float left,
            float top,
            float right,
            float bottom,
            float pageWidth,
            float pageHeight) {
        float clampedLeft = Math.max(0f, Math.min(left, pageWidth));
        float clampedTop = Math.max(0f, Math.min(top, pageHeight));
        float clampedRight = Math.max(clampedLeft, Math.min(right, pageWidth));
        float clampedBottom = Math.max(clampedTop, Math.min(bottom, pageHeight));
        if (clampedRight > clampedLeft && clampedBottom > clampedTop) {
            match.addRect(new RectF(clampedLeft, clampedTop, clampedRight, clampedBottom));
        }
    }
}
