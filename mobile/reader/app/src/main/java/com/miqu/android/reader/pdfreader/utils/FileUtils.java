package com.miqu.android.reader.pdfreader.utils;

public class FileUtils {
    private static final long KB = 1024;
    private static final long MB = KB * 1024;
    private static final long GB = MB * 1024;

    public static String getFileSizeString(long sizeInBytes) {
        if (sizeInBytes >= GB) {
            return String.format("%.2f GB", sizeInBytes / (float) GB);
        } else if (sizeInBytes >= MB) {
            return String.format("%.2f MB", sizeInBytes / (float) MB);
        } else if (sizeInBytes >= KB) {
            return String.format("%.2f KB", sizeInBytes / (float) KB);
        } else {
            return String.format("%d Bytes", sizeInBytes);
        }
    }
}
