package com.miqu.android.search.main;

import android.graphics.drawable.Drawable;

public class Suggestion {
    private final String text;
    private final Drawable iconDrawable;
    private final String address;
    private final String messageBody;

    private final SuggestionType type; // New field for suggestion type

    public Suggestion(String text, Drawable iconDrawable, String address, String messageBody,SuggestionType type) {
        this.text = text;
        this.iconDrawable = iconDrawable;
        this.address = address;
        this.messageBody = messageBody;
        this.type = type; // Initialize type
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

}
