package com.miqu.android.recitation.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import com.google.android.material.color.MaterialColors;

public class VerseBitmapHelper {

    public static Bitmap createVerseBitmap(
            Context context,
            String reference,
            String arabicText,
            String translationText,
            boolean includeRef,
            boolean includeArabic,
            boolean includeTranslation) {
        int bgColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, Color.WHITE);
        return createVerseBitmap(context, reference, arabicText, translationText,
                includeRef, includeArabic, includeTranslation, bgColor, true);
    }

    public static Bitmap createVerseBitmap(
            Context context,
            String reference,
            String arabicText,
            String translationText,
            boolean includeRef,
            boolean includeArabic,
            boolean includeTranslation,
            int customBgColor,
            boolean useThemeColors) {

        int width = 1080;
        int padding = 72;
        int contentWidth = width - padding * 2;

        int bgColor = customBgColor;
        int cardColor;
        int primaryColor;
        int onSurfaceColor;
        int onSurfaceVarColor;

        if (useThemeColors) {
            cardColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainerLow, 0xFFF5F5F5);
            primaryColor = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, 0xFF1B5E20);
            onSurfaceColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK);
            onSurfaceVarColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF555555);
        } else {
            double luminance = (0.299 * Color.red(bgColor)
                    + 0.587 * Color.green(bgColor)
                    + 0.114 * Color.blue(bgColor)) / 255.0;
            boolean isDark = luminance < 0.5;
            cardColor = isDark
                    ? Color.argb(40, 255, 255, 255)
                    : Color.argb(18, 0, 0, 0);
            primaryColor = isDark ? 0xFFA5D6A7 : 0xFF1B5E20;
            onSurfaceColor = isDark ? 0xFFF5F5F5 : 0xFF141414;
            onSurfaceVarColor = isDark ? 0xFFD0D5DD : 0xFF475467;
        }

        TextPaint refPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        refPaint.setColor(primaryColor);
        refPaint.setTextSize(34f);
        refPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        TextPaint arabicPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        arabicPaint.setColor(onSurfaceColor);
        arabicPaint.setTextSize(56f);
        arabicPaint.setTypeface(FontHelper.getArabicTypeface(context));

        TextPaint transPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        transPaint.setColor(onSurfaceVarColor);
        transPaint.setTextSize(34f);

        StaticLayout refLayout = includeRef && reference != null
                ? StaticLayout.Builder.obtain(reference, 0, reference.length(), refPaint, contentWidth).build()
                : null;
        StaticLayout arabicLayout = includeArabic && arabicText != null
                ? StaticLayout.Builder.obtain(arabicText, 0, arabicText.length(), arabicPaint, contentWidth)
                        .setAlignment(Layout.Alignment.ALIGN_OPPOSITE)
                        .setLineSpacing(12f, 1.25f)
                        .build()
                : null;
        StaticLayout transLayout = includeTranslation && translationText != null
                ? StaticLayout.Builder.obtain(translationText, 0, translationText.length(), transPaint, contentWidth)
                        .setLineSpacing(8f, 1.2f)
                        .build()
                : null;

        int totalHeight = padding * 2;
        if (refLayout != null) totalHeight += refLayout.getHeight() + 36;
        if (arabicLayout != null) totalHeight += arabicLayout.getHeight() + 40;
        if (transLayout != null) totalHeight += transLayout.getHeight() + 24;
        totalHeight = Math.max(totalHeight, 360);

        Bitmap bitmap = Bitmap.createBitmap(width, totalHeight, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(bgColor);

        Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        cardPaint.setColor(cardColor);
        RectF cardRect = new RectF(32f, 32f, width - 32f, totalHeight - 32f);
        canvas.drawRoundRect(cardRect, 36f, 36f, cardPaint);

        float y = padding;
        if (refLayout != null) {
            canvas.save();
            canvas.translate(padding, y);
            refLayout.draw(canvas);
            canvas.restore();
            y += refLayout.getHeight() + 36;
        }
        if (arabicLayout != null) {
            canvas.save();
            canvas.translate(padding, y);
            arabicLayout.draw(canvas);
            canvas.restore();
            y += arabicLayout.getHeight() + 40;
        }
        if (transLayout != null) {
            canvas.save();
            canvas.translate(padding, y);
            transLayout.draw(canvas);
            canvas.restore();
        }

        return bitmap;
    }
}
