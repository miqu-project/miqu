package com.miqu.android.search.assistant;

import android.net.Uri;

import androidx.annotation.Nullable;

public class Message {
    private String message;
    private boolean isSent; // true if sent, false if received
    @Nullable
    private Uri attachmentUri;
    @Nullable
    private String attachmentName;
    private boolean isImageAttachment;

    public Message(String message, boolean isSent) {
        this.message = message;
        this.isSent = isSent;
    }

    public Message(
            String message,
            boolean isSent,
            @Nullable Uri attachmentUri,
            @Nullable String attachmentName,
            boolean isImageAttachment
    ) {
        this.message = message;
        this.isSent = isSent;
        this.attachmentUri = attachmentUri;
        this.attachmentName = attachmentName;
        this.isImageAttachment = isImageAttachment;
    }

    public String getMessage() {
        return message;
    }

    public boolean isSent() {
        return isSent;
    }

    public void setMessage(String message) {
        this.message = message;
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
}
