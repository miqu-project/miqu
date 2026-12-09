package com.miqu.android.reader.pdfreader.utils;

import android.graphics.RectF;
import android.util.Log;

import com.miqu.android.reader.pdfreader.dataclass.Matches;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class PositionAwarePDFTextStripper extends PDFTextStripper {
    private List<Matches> matches = new ArrayList<>();
    private String searchQuery;
    private int currentPage;
    private StringBuilder currentText = new StringBuilder();
    private List<TextPosition> currentTextPositions = new ArrayList<>();

    public PositionAwarePDFTextStripper() throws IOException {
        super();
        setSortByPosition(true); // Important for getting correct coordinates
    }

    public List<Matches> findMatches(PDDocument document, String query, int page) throws IOException {
        this.matches.clear();
        this.searchQuery = query.toLowerCase();
        this.currentPage = page;
        this.currentText.setLength(0);
        this.currentTextPositions.clear();

        setStartPage(page + 1);
        setEndPage(page + 1);
        getText(document);

        return new ArrayList<>(matches);
    }

    @Override
    protected void writeString(String string, List<TextPosition> textPositions) throws IOException {
        // Add to current text buffer
        currentText.append(string.toLowerCase());
        currentTextPositions.addAll(textPositions);

        // Check for matches in the accumulated text
        findMatchesInCurrentText();
    }

    @Override
    protected void writeLineSeparator() throws IOException {
        // Reset when we hit a line separator
        currentText.setLength(0);
        currentTextPositions.clear();
    }

    @Override
    protected void writePageStart() throws IOException {
        // Reset at start of each page
        currentText.setLength(0);
        currentTextPositions.clear();
        super.writePageStart();
    }

    private void findMatchesInCurrentText() {
        String text = currentText.toString();
        int searchIndex = text.indexOf(searchQuery);

        float pageHeight = getCurrentPage().getMediaBox().getHeight();
        float pageWidth = getCurrentPage().getMediaBox().getWidth();

        while (searchIndex != -1) {
            Matches match = new Matches(currentPage, searchIndex);

            // 🔥 NEW: Set original page size
            match.originalPageHeight = pageHeight;
            match.originalPageWidth = pageWidth;

            int startPos = findTextPositionIndex(searchIndex);
            int endPos = findTextPositionIndex(searchIndex + searchQuery.length() - 1);

            if (startPos != -1 && endPos != -1 && startPos < currentTextPositions.size() && endPos < currentTextPositions.size()) {
                TextPosition start = currentTextPositions.get(startPos);
                TextPosition end = currentTextPositions.get(endPos);

                float x = start.getXDirAdj();
                float y = start.getYDirAdj();
                float width = (end.getXDirAdj() + end.getWidthDirAdj()) - x;
                float height = start.getHeightDir();

                float top = pageHeight - y;
                float bottom = top + height;
                RectF rect = new RectF(x, top, x + width, bottom);

                match.addRect(rect);

                matches.add(match);

                Log.d("SearchDebug", String.format(
                        "Found match on page %d: query='%s', rect=[x=%.2f, y=%.2f, w=%.2f, h=%.2f], originalPageSize=[w=%.2f, h=%.2f]",
                        currentPage, searchQuery, rect.left, rect.top, rect.width(), rect.height(), pageWidth, pageHeight
                ));
            }

            searchIndex = text.indexOf(searchQuery, searchIndex + 1);
        }
    }


    private int findTextPositionIndex(int charIndex) {
        if (charIndex >= currentText.length() || currentTextPositions.isEmpty()) {
            return -1;
        }

        // Simple mapping: each TextPosition corresponds to a character
        // This might need adjustment based on the PDF structure
        return Math.min(charIndex, currentTextPositions.size() - 1);
    }
}