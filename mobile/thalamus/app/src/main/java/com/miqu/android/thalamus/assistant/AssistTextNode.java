package com.miqu.android.thalamus.assistant;

import android.app.assist.AssistStructure;
import android.graphics.Rect;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;

/**
 * Snapshot of a visible text-bearing AssistStructure ViewNode with layout and typography metadata.
 */
public class AssistTextNode implements Parcelable {
    public final Rect bounds;
    public final String text;
    public final float textSize;
    public final int textStyle;
    public final int textColor;
    public final int textBgColor;
    public final int firstBaseline;
    public final int lastBaseline;
    public final int lineCount;
    public final boolean centerAligned;

    public AssistTextNode(
            @NonNull Rect bounds,
            @NonNull String text,
            float textSize,
            int textStyle,
            int textColor,
            int textBgColor,
            int firstBaseline,
            int lastBaseline,
            int lineCount,
            boolean centerAligned
    ) {
        this.bounds = bounds;
        this.text = text;
        this.textSize = textSize;
        this.textStyle = textStyle;
        this.textColor = textColor;
        this.textBgColor = textBgColor;
        this.firstBaseline = firstBaseline;
        this.lastBaseline = lastBaseline;
        this.lineCount = lineCount;
        this.centerAligned = centerAligned;
    }

    protected AssistTextNode(Parcel in) {
        bounds = in.readParcelable(Rect.class.getClassLoader());
        text = in.readString();
        textSize = in.readFloat();
        textStyle = in.readInt();
        textColor = in.readInt();
        textBgColor = in.readInt();
        firstBaseline = in.readInt();
        lastBaseline = in.readInt();
        lineCount = in.readInt();
        centerAligned = in.readByte() != 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeParcelable(bounds, flags);
        dest.writeString(text);
        dest.writeFloat(textSize);
        dest.writeInt(textStyle);
        dest.writeInt(textColor);
        dest.writeInt(textBgColor);
        dest.writeInt(firstBaseline);
        dest.writeInt(lastBaseline);
        dest.writeInt(lineCount);
        dest.writeByte((byte) (centerAligned ? 1 : 0));
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<AssistTextNode> CREATOR = new Creator<AssistTextNode>() {
        @Override
        public AssistTextNode createFromParcel(Parcel in) {
            return new AssistTextNode(in);
        }

        @Override
        public AssistTextNode[] newArray(int size) {
            return new AssistTextNode[size];
        }
    };

    public boolean hasDefinedTextColor() {
        return textColor != AssistStructure.ViewNode.TEXT_COLOR_UNDEFINED;
    }

    public boolean hasDefinedBgColor() {
        return textBgColor != AssistStructure.ViewNode.TEXT_COLOR_UNDEFINED;
    }
}
