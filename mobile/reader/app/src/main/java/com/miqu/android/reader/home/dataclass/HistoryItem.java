package com.miqu.android.reader.home.dataclass;

public class HistoryItem {
    private String fileName;
    private String fileUri;
    private long lastOpenedTime; // Timestamp in milliseconds

    public HistoryItem(String fileName, String fileUri) {
        this.fileName = fileName;
        this.fileUri = fileUri;
        this.lastOpenedTime = System.currentTimeMillis(); // Default to now
    }
    public String getFileName() {
        return fileName;
    }

    public String getFileUri() {
        return fileUri;
    }

    public long getLastOpenedTime() {
        return lastOpenedTime;
    }

    public void setLastOpenedTime(long lastOpenedTime) {
        this.lastOpenedTime = lastOpenedTime;
    }
}
