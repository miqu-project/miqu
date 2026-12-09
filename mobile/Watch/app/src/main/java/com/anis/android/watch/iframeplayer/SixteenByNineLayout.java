package com.anis.android.watch.iframeplayer;


import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

public class SixteenByNineLayout extends FrameLayout {

    private static final int RATIO_WIDTH = 16;
    private static final int RATIO_HEIGHT = 9;

    public SixteenByNineLayout(Context context) {
        super(context);
    }

    public SixteenByNineLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SixteenByNineLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int originalWidth = MeasureSpec.getSize(widthMeasureSpec);
        int calculatedHeight = originalWidth * RATIO_HEIGHT / RATIO_WIDTH;

        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);

        int finalHeight;

        if (heightMode == MeasureSpec.EXACTLY) {
            // If parent says exactly, use min(calculated, exact)
            finalHeight = Math.min(calculatedHeight, heightSize);
        } else if (heightMode == MeasureSpec.AT_MOST) {
            // Use min(calculated, at_most)
            finalHeight = Math.min(calculatedHeight, heightSize);
        } else {
            // heightMode == UNSPECIFIED, just use calculated
            finalHeight = calculatedHeight;
        }

        // Now set the measured dimensions
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(originalWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(finalHeight, MeasureSpec.EXACTLY)
        );

        // Also measure children accordingly
        int childWidthSpec = MeasureSpec.makeMeasureSpec(originalWidth, MeasureSpec.EXACTLY);
        int childHeightSpec = MeasureSpec.makeMeasureSpec(finalHeight, MeasureSpec.EXACTLY);

        final int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != GONE) {
                child.measure(childWidthSpec, childHeightSpec);
            }
        }
    }
}