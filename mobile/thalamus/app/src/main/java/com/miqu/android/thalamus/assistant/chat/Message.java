package com.miqu.android.thalamus.assistant.chat;

import android.graphics.RectF;
import android.net.Uri;

import androidx.annotation.Nullable;

/**
 * Represents a single chat message (and optional attachment or action) in Voice Plate.
 */
public class Message {

    private String message;
    private final boolean isSent;
    @Nullable private final Uri attachmentUri;
    @Nullable private Uri originalAttachmentUri;
    @Nullable private final String attachmentName;
    private final boolean isImageAttachment;
    private boolean isAssistScreenshot;
    private long assistSessionToken = -1L;
    @Nullable private RectF normalizedCropRect;
    private boolean openAiSettingsAction;
    @Nullable private String sourceLabel;
    @Nullable private String modelLabel;
    private boolean isLocalModel;
    private boolean isStreaming;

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

    public boolean isAssistScreenshot() {
        return isAssistScreenshot;
    }

    public void setAssistScreenshotMetadata(boolean isAssistScreenshot, @Nullable RectF normalizedCropRect) {
        this.isAssistScreenshot = isAssistScreenshot;
        this.normalizedCropRect = normalizedCropRect != null ? new RectF(normalizedCropRect) : null;
    }

    public void setAssistSessionToken(long assistSessionToken) {
        this.assistSessionToken = assistSessionToken;
    }

    public long getAssistSessionToken() {
        return assistSessionToken;
    }

    @Nullable
    public Uri getOriginalAttachmentUri() {
        return originalAttachmentUri;
    }

    public void setOriginalAttachmentUri(@Nullable Uri originalAttachmentUri) {
        this.originalAttachmentUri = originalAttachmentUri;
    }

    @Nullable
    public RectF getNormalizedCropRect() {
        return normalizedCropRect != null ? new RectF(normalizedCropRect) : null;
    }

    public boolean hasOpenAiSettingsAction() {
        return openAiSettingsAction;
    }

    public void setOpenAiSettingsAction(boolean openAiSettingsAction) {
        this.openAiSettingsAction = openAiSettingsAction;
    }

    @Nullable
    public String getSourceLabel() {
        return sourceLabel;
    }

    @Nullable
    public String getModelLabel() {
        return modelLabel;
    }

    public boolean isLocalModel() {
        return isLocalModel;
    }

    public void setModelMetadata(@Nullable String sourceLabel, @Nullable String modelLabel, boolean isLocalModel) {
        this.sourceLabel = sourceLabel;
        this.modelLabel = modelLabel;
        this.isLocalModel = isLocalModel;
    }

    public boolean isStreaming() {
        return isStreaming;
    }

    public void setStreaming(boolean streaming) {
        this.isStreaming = streaming;
    }
}
