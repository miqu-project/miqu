package com.miqu.android.thalamus.search;

import android.graphics.drawable.Drawable;

public class Suggestion {

    private final String text;
    private final Drawable iconDrawable;
    private final String address;
    private final String messageBody;
    private final SuggestionType type;
    private final boolean badgeIcon;

    public Suggestion(
            String text,
            Drawable iconDrawable,
            String address,
            String messageBody,
            SuggestionType type) {
        this(text, iconDrawable, address, messageBody, type, false);
    }

    public Suggestion(
            String text,
            Drawable iconDrawable,
            String address,
            String messageBody,
            SuggestionType type,
            boolean badgeIcon) {
        this.text = text;
        this.iconDrawable = iconDrawable;
        this.address = address;
        this.messageBody = messageBody;
        this.type = type;
        this.badgeIcon = badgeIcon;
    }

    public String getText() {
        return text;
    }

    public Drawable getIconDrawable() {
        return iconDrawable;
    }

    public String getAddress() {
        return address;
    }

    public String getMessageBody() {
        return messageBody;
    }

    public SuggestionType getType() {
        return type;
    }

    public boolean isBadgeIcon() {
        return badgeIcon;
    }
}
