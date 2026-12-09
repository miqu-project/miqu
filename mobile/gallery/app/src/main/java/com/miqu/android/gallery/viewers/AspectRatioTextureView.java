package com.miqu.android.gallery.viewers;

import android.content.Context;
import android.graphics.Matrix;
import android.util.AttributeSet;
import android.view.TextureView;

public class AspectRatioTextureView extends TextureView {

    private int videoWidth = 0;
    private int videoHeight = 0;

    public AspectRatioTextureView(Context context) {
        super(context);
    }

    public AspectRatioTextureView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AspectRatioTextureView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setVideoSize(int width, int height) {
        if (width > 0 && height > 0) {
            videoWidth = width;
            videoHeight = height;
            requestLayout();
        }

    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);

        if (videoWidth == 0 || videoHeight == 0) {
            setMeasuredDimension(width, height);
            return;
        }

        float videoRatio = (float) videoWidth / videoHeight;
        float viewRatio = (float) width / height;

        if (viewRatio > videoRatio) {
            width = (int) (height * videoRatio);
        } else {
            height = (int) (width / videoRatio);
        }

        setMeasuredDimension(width, height);
    }
    public void setZoom(Matrix matrix, float scaleFactor) {
        int newWidth = (int) (getWidth() * scaleFactor);
        int newHeight = (int) (getHeight() * scaleFactor);
        setMeasuredDimension(newWidth, newHeight);
        setTransform(matrix);
    }

}
