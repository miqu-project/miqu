package com.miqu.android.reader.pdfreader.dataclass;

import android.graphics.RectF;
import java.util.ArrayList;
import java.util.List;

public class Matches {
    public int page;
    public int indexInPage;
    public List<RectF> textRects;

    public float originalPageWidth;
    public float originalPageHeight;

    public Matches(int page, int indexInPage) {
        this.page = page;
        this.indexInPage = indexInPage;
        this.textRects = new ArrayList<>();
    }

    public void addRect(RectF rect) {
        textRects.add(rect);
    }
}
