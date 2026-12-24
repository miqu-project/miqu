package com.miqu.android.thalamus.assistant;

import android.app.assist.AssistStructure;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Overlay that supports circle-to-select and translated text rendering using full
 * AssistStructure typography, color, baseline, and alignment metadata.
 */
public class AssistTextTestOverlayView extends View {
    public interface OnCircleSelectedListener {
        void onCircleSelected(@NonNull String selectedText, @NonNull Rect selectionScreenRect);
    }

    private static final String DEFAULT_LABEL = "...";
    private static final int DEFAULT_DARK_BG = 0xEE181C20;
    private static final int DEFAULT_LIGHT_BG = 0xF2F3F5F8;
    private static final int DEFAULT_DARK_FG = 0xFF14171A;

    private final List<AssistTextNode> textNodes = new ArrayList<>();
    private final List<String> displayLabels = new ArrayList<>();
    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint circleGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint circleStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path circlePath = new Path();
    private final RectF pathBounds = new RectF();
    private final Rect selectionScreenRect = new Rect();
    private final RectF drawRect = new RectF();
    private final int[] screenLoc = new int[2];

    private int insetLeft = 0;
    private int insetTop = 0;
    private int insetRight = 0;
    private int insetBottom = 0;
    private boolean showTestLabels = false;

    private float touchSlopSq = 0f;
    private float minSelectionPx = 0f;
    private float downX = 0f;
    private float downY = 0f;
    private float lastX = 0f;
    private float lastY = 0f;
    private boolean isDragging = false;
    private boolean hasPath = false;

    @Nullable
    private OnCircleSelectedListener onCircleSelectedListener;
    @Nullable
    private Runnable onTapOutsideListener;

    public AssistTextTestOverlayView(Context context) {
        super(context);
        init();
    }

    public AssistTextTestOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public AssistTextTestOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        float density = getResources().getDisplayMetrics().density;
        int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        touchSlopSq = slop * (float) slop;
        minSelectionPx = 12f * density;

        boxPaint.setColor(DEFAULT_DARK_BG);
        boxPaint.setStyle(Paint.Style.FILL);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(density);

        textPaint.setColor(Color.WHITE);
        textPaint.setTextAlign(Paint.Align.LEFT);

        circleGlowPaint.setColor(0x5580CBC4);
        circleGlowPaint.setStyle(Paint.Style.STROKE);
        circleGlowPaint.setStrokeWidth(14f * density);
        circleGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        circleGlowPaint.setStrokeJoin(Paint.Join.ROUND);

        circleStrokePaint.setColor(0xFFE0F2F1);
        circleStrokePaint.setStyle(Paint.Style.STROKE);
        circleStrokePaint.setStrokeWidth(4.5f * density);
        circleStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        circleStrokePaint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setOnCircleSelectedListener(@Nullable OnCircleSelectedListener listener) {
        this.onCircleSelectedListener = listener;
    }

    public void setOnTapOutsideListener(@Nullable Runnable listener) {
        this.onTapOutsideListener = listener;
    }

    public void setTextNodes(@Nullable List<AssistTextNode> nodes) {
        textNodes.clear();
        displayLabels.clear();
        if (nodes != null) {
            textNodes.addAll(nodes);
        }
        invalidate();
    }

    @NonNull
    public List<String> getTextValues() {
        List<String> values = new ArrayList<>(textNodes.size());
        for (AssistTextNode node : textNodes) {
            values.add(node.text);
        }
        return values;
    }

    public void setDisplayLabels(@Nullable List<String> labels) {
        displayLabels.clear();
        if (labels != null) {
            displayLabels.addAll(labels);
        }
        invalidate();
    }

    public void setShowTestLabels(boolean show) {
        if (showTestLabels != show) {
            showTestLabels = show;
            invalidate();
        }
    }

    public boolean hasTextBounds() {
        return !textNodes.isEmpty();
    }

    public void setSystemBarInsets(int left, int top, int right, int bottom) {
        if (insetLeft != left || insetTop != top || insetRight != right || insetBottom != bottom) {
            insetLeft = left;
            insetTop = top;
            insetRight = right;
            insetBottom = bottom;
            invalidate();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        float x = event.getX();
        float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                lastX = x;
                lastY = y;
                isDragging = false;
                hasPath = true;
                circlePath.reset();
                circlePath.moveTo(x, y);
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!hasPath) {
                    return false;
                }
                float dx = x - downX;
                float dy = y - downY;
                if (!isDragging && (dx * dx + dy * dy) > touchSlopSq) {
                    isDragging = true;
                }
                float midX = (lastX + x) * 0.5f;
                float midY = (lastY + y) * 0.5f;
                circlePath.quadTo(lastX, lastY, midX, midY);
                lastX = x;
                lastY = y;
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
                if (!hasPath) {
                    return false;
                }
                circlePath.lineTo(x, y);
                circlePath.computeBounds(pathBounds, true);
                boolean validCircle = isDragging
                        && (pathBounds.width() >= minSelectionPx || pathBounds.height() >= minSelectionPx);
                clearCirclePath();
                if (validCircle) {
                    String selectedText = extractSelectedText(pathBounds);
                    if (onCircleSelectedListener != null) {
                        onCircleSelectedListener.onCircleSelected(selectedText, new Rect(selectionScreenRect));
                    }
                } else if (onTapOutsideListener != null) {
                    onTapOutsideListener.run();
                }
                return true;

            case MotionEvent.ACTION_CANCEL:
                clearCirclePath();
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    private void clearCirclePath() {
        hasPath = false;
        isDragging = false;
        circlePath.reset();
        invalidate();
    }

    @NonNull
    private String extractSelectedText(@NonNull RectF localBounds) {
        getLocationOnScreen(screenLoc);
        selectionScreenRect.set(
                Math.round(localBounds.left) + screenLoc[0],
                Math.round(localBounds.top) + screenLoc[1],
                Math.round(localBounds.right) + screenLoc[0],
                Math.round(localBounds.bottom) + screenLoc[1]
        );
        if (textNodes.isEmpty()) {
            return "";
        }
        Set<String> uniqueTexts = new LinkedHashSet<>();
        for (AssistTextNode node : textNodes) {
            if (Rect.intersects(selectionScreenRect, node.bounds)) {
                if (node.text != null && !node.text.isEmpty()) {
                    uniqueTexts.add(node.text);
                }
            }
        }
        if (uniqueTexts.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String part : uniqueTexts) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(part);
        }
        return sb.toString();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (showTestLabels && !textNodes.isEmpty()) {
            getLocationOnScreen(screenLoc);
            int offsetX = screenLoc[0];
            int offsetY = screenLoc[1];

            int safeLeft = Math.max(0, insetLeft - offsetX);
            int safeTop = Math.max(0, insetTop - offsetY);
            int safeRight = getWidth();
            int safeBottom = Math.max(safeTop, getHeight() - insetBottom);
            if (safeRight > safeLeft && safeBottom > safeTop) {
                float density = getResources().getDisplayMetrics().density;
                float cornerRadius = 6f * density;
                float minTextSize = 9f * density;
                float maxTextSize = 26f * density;
                float horizontalPad = 4f * density;
                float verticalPad = 2f * density;

                canvas.save();
                canvas.clipRect(safeLeft, safeTop, safeRight, safeBottom);
                for (int i = 0; i < textNodes.size(); i++) {
                    AssistTextNode node = textNodes.get(i);
                    Rect nodeRect = node.bounds;
                    float l = nodeRect.left - offsetX;
                    float t = nodeRect.top - offsetY;
                    float r = nodeRect.right - offsetX;
                    float b = nodeRect.bottom - offsetY;
                    if (r <= safeLeft || l >= safeRight || b <= safeTop || t >= safeBottom) {
                        continue;
                    }

                    String label = (i < displayLabels.size() && displayLabels.get(i) != null)
                            ? displayLabels.get(i)
                            : DEFAULT_LABEL;
                    applyTextStyle(node);

                    float boxHeight = b - t;
                    float targetSize = node.textSize > 0f
                            ? Math.max(minTextSize, Math.min(maxTextSize, node.textSize))
                            : Math.max(minTextSize, Math.min(maxTextSize, boxHeight * 0.62f));
                    textPaint.setTextSize(targetSize);
                    Paint.FontMetrics fm = textPaint.getFontMetrics();
                    float lineHeight = fm.descent - fm.ascent;

                    float boxTop = t;
                    float boxBottom = b;
                    if (node.firstBaseline > 0) {
                        boxTop = Math.max(t, t + node.firstBaseline + fm.ascent - verticalPad);
                        if (node.lastBaseline >= node.firstBaseline) {
                            float measuredBottom = t + node.lastBaseline + fm.descent + verticalPad;
                            if (measuredBottom > boxTop) {
                                boxBottom = Math.min(b, measuredBottom);
                            }
                        }
                    }

                    drawRect.set(l, boxTop, r, boxBottom);
                    int availWidth = Math.max(1, Math.round(drawRect.width() - horizontalPad * 2f));
                    float availHeight = Math.max(1f, drawRect.height() - verticalPad * 2f);
                    Layout.Alignment alignment = node.centerAligned
                            ? Layout.Alignment.ALIGN_CENTER
                            : Layout.Alignment.ALIGN_NORMAL;

                    StaticLayout layout = buildFittedLayout(
                            label, availWidth, availHeight, targetSize, minTextSize, alignment);

                    int pillBg = resolvePillBgColor(node);
                    int pillFg = resolvePillFgColor(node, pillBg);
                    boxPaint.setColor(pillBg);
                    borderPaint.setColor(ColorUtils.setAlphaComponent(pillFg, 0x33));
                    textPaint.setColor(pillFg);

                    canvas.drawRoundRect(drawRect, cornerRadius, cornerRadius, boxPaint);
                    canvas.drawRoundRect(drawRect, cornerRadius, cornerRadius, borderPaint);

                    float textBlockTop = drawRect.top + Math.max(0f, (drawRect.height() - layout.getHeight()) * 0.5f);
                    canvas.save();
                    canvas.clipRect(drawRect);
                    canvas.translate(drawRect.left + horizontalPad, textBlockTop);
                    layout.draw(canvas);
                    canvas.restore();
                }
                canvas.restore();
            }
        }

        if (hasPath && isDragging) {
            canvas.drawPath(circlePath, circleGlowPaint);
            canvas.drawPath(circlePath, circleStrokePaint);
        }
    }

    private void applyTextStyle(@NonNull AssistTextNode node) {
        int style = node.textStyle;
        boolean bold = (style & AssistStructure.ViewNode.TEXT_STYLE_BOLD) != 0;
        boolean italic = (style & AssistStructure.ViewNode.TEXT_STYLE_ITALIC) != 0;
        int tfStyle = Typeface.NORMAL;
        if (bold && italic) {
            tfStyle = Typeface.BOLD_ITALIC;
        } else if (bold) {
            tfStyle = Typeface.BOLD;
        } else if (italic) {
            tfStyle = Typeface.ITALIC;
        }
        textPaint.setTypeface(Typeface.defaultFromStyle(tfStyle));
        textPaint.setUnderlineText((style & AssistStructure.ViewNode.TEXT_STYLE_UNDERLINE) != 0);
        textPaint.setStrikeThruText((style & AssistStructure.ViewNode.TEXT_STYLE_STRIKE_THRU) != 0);
    }

    @NonNull
    private StaticLayout buildFittedLayout(
            @NonNull String label,
            int availWidth,
            float availHeight,
            float startSize,
            float minSize,
            @NonNull Layout.Alignment alignment
    ) {
        float currentSize = startSize;
        StaticLayout layout = null;
        for (int attempt = 0; attempt < 5; attempt++) {
            textPaint.setTextSize(currentSize);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float lineHeight = Math.max(1f, fm.descent - fm.ascent);
            int maxLines = Math.max(1, (int) Math.floor(availHeight / lineHeight));
            layout = StaticLayout.Builder
                    .obtain(label, 0, label.length(), textPaint, availWidth)
                    .setAlignment(alignment)
                    .setIncludePad(false)
                    .setMaxLines(maxLines)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build();
            boolean truncated = layout.getLineCount() > 0
                    && layout.getEllipsisCount(layout.getLineCount() - 1) > 0;
            if (!truncated || currentSize <= minSize) {
                break;
            }
            currentSize = Math.max(minSize, currentSize * 0.85f);
        }
        return layout;
    }

    private static int resolvePillBgColor(@NonNull AssistTextNode node) {
        if (node.hasDefinedBgColor() && Color.alpha(node.textBgColor) > 0x40) {
            return ColorUtils.setAlphaComponent(node.textBgColor, 0xF2);
        }
        if (node.hasDefinedTextColor() && Color.alpha(node.textColor) > 0x40) {
            double fgLum = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(node.textColor, 0xFF));
            return fgLum < 0.35 ? DEFAULT_LIGHT_BG : DEFAULT_DARK_BG;
        }
        return DEFAULT_DARK_BG;
    }

    private static int resolvePillFgColor(@NonNull AssistTextNode node, int bgColor) {
        int opaqueBg = ColorUtils.setAlphaComponent(bgColor, 0xFF);
        if (node.hasDefinedTextColor() && Color.alpha(node.textColor) > 0x40) {
            int opaqueFg = ColorUtils.setAlphaComponent(node.textColor, 0xFF);
            if (ColorUtils.calculateContrast(opaqueFg, opaqueBg) >= 3.2) {
                return opaqueFg;
            }
        }
        return ColorUtils.calculateLuminance(opaqueBg) > 0.5 ? DEFAULT_DARK_FG : Color.WHITE;
    }
}
