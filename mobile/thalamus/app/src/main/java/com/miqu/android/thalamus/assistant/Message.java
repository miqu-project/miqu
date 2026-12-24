package com.miqu.android.thalamus.assistant;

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
    @Nullable
    private String searchQuery;
    private int nextSearchStartIndex;
    private boolean loadingMore;
    private boolean openAiSettingsAction;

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

    @Nullable
    public String getSearchQuery() {
        return searchQuery;
    }

    public int getNextSearchStartIndex() {
        return nextSearchStartIndex;
    }

    public boolean isSearchResultsMessage() {
        return searchQuery != null && !searchQuery.isEmpty();
    }

    public boolean hasMoreSearchResults() {
        return isSearchResultsMessage() && nextSearchStartIndex > 0;
    }

    public void setSearchPagination(@Nullable String searchQuery, int nextSearchStartIndex) {
        this.searchQuery = searchQuery;
        this.nextSearchStartIndex = nextSearchStartIndex;
    }

    public boolean isLoadingMore() {
        return loadingMore;
    }

    public void setLoadingMore(boolean loadingMore) {
        this.loadingMore = loadingMore;
    }

    public boolean hasOpenAiSettingsAction() {
        return openAiSettingsAction;
    }

    public void setOpenAiSettingsAction(boolean openAiSettingsAction) {
        this.openAiSettingsAction = openAiSettingsAction;
    }
}
