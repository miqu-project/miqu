package com.miqu.android.thalamus.assistant.chat;

import android.net.Uri;

import androidx.annotation.Nullable;

/**
 * Represents a single chat message (and optional attachment or action) in Voice Plate.
 */
public class Message {

    private String message;
    private final boolean isSent;
    @Nullable private final Uri attachmentUri;
    @Nullable private final String attachmentName;
    private final boolean isImageAttachment;
    private boolean openAiSettingsAction;

    public Message(String message, boolean isSent) {
        this(message, isSent, null, null, false);
    }

    public Message(
            String message,
            boolean isSent,
            @Nullable Uri attachmentUri,
            @Nullable String attachmentName,
            boolean isImageAttachment) {
        this.message = message;
        this.isSent = isSent;
        this.attachmentUri = attachmentUri;
        this.attachmentName = attachmentName;
        this.isImageAttachment = isImageAttachment;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public boolean isSent() {
        return isSent;
    }

    @Nullable
    public Uri getAttachmentUri() {
        return attachmentUri;
    }

    @Nullable
    public String getAttachmentName() {
        return attachmentName;
    }

    public boolean isImageAttachment() {
        return isImageAttachment;
    }

    public boolean hasOpenAiSettingsAction() {
        return openAiSettingsAction;
    }

    public void setOpenAiSettingsAction(boolean openAiSettingsAction) {
        this.openAiSettingsAction = openAiSettingsAction;
    }
}
