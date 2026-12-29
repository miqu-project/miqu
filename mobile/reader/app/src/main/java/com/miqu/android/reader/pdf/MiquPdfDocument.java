package com.miqu.android.reader.pdf;

import android.graphics.Bitmap;
import android.graphics.RectF;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.reader.pdfreader.dataclass.Matches;

import java.io.Closeable;

/**
 * Thread-safe Java wrapper around the shared C++20 miqupdf core (PDFium).
 */
public class MiquPdfDocument implements Closeable {

    static {
        System.loadLibrary("pdfium");
        System.loadLibrary("miqupdf_jni");
    }

    public static final int ERROR_NONE = 0;
    public static final int ERROR_NOT_FOUND = 1;
    public static final int ERROR_INVALID_FORMAT = 2;
    public static final int ERROR_INVALID_PASSWORD = 3;
    public static final int ERROR_SECURITY = 4;
    public static final int ERROR_PAGE_OUT_OF_RANGE = 5;
    public static final int ERROR_IO = 6;
    public static final int ERROR_INTERNAL = 7;

    public static final class PdfException extends Exception {
        public final int errorCode;

        public PdfException(int errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }
    }

    public static final class Metadata {
        public final String title;
        public final String author;
        public final String subject;
        public final String keywords;
        public final String creator;
        public final String creationDate;
        public final String modDate;

        Metadata(String[] arr) {
            this.title = arr != null && arr.length > 0 && arr[0] != null ? arr[0] : "";
            this.author = arr != null && arr.length > 1 && arr[1] != null ? arr[1] : "";
            this.subject = arr != null && arr.length > 2 && arr[2] != null ? arr[2] : "";
            this.keywords = arr != null && arr.length > 3 && arr[3] != null ? arr[3] : "";
            this.creator = arr != null && arr.length > 4 && arr[4] != null ? arr[4] : "";
            this.creationDate = arr != null && arr.length > 5 && arr[5] != null ? arr[5] : "";
            this.modDate = arr != null && arr.length > 6 && arr[6] != null ? arr[6] : "";
        }
    }

    public static final class Bookmark {
        public final String title;
        public final int pageIndex;
        public final Bookmark[] children;

        public Bookmark(String title, int pageIndex, Bookmark[] children) {
            this.title = title != null ? title : "";
            this.pageIndex = pageIndex;
            this.children = children != null ? children : new Bookmark[0];
        }

        public boolean hasChildren() {
            return children.length > 0;
        }
    }

    public static final class Link {
        public final RectF rect;
        public final String uri;
        public final int destPage;

        public Link(RectF rect, String uri, int destPage) {
            this.rect = rect;
            this.uri = uri != null ? uri : "";
            this.destPage = destPage;
        }
    }

    public static final class Selection {
        public final int pageIndex;
        public final String text;
        public final RectF[] rects;

        public Selection(int pageIndex, String text, RectF[] rects) {
            this.pageIndex = pageIndex;
            this.text = text != null ? text : "";
            this.rects = rects != null ? rects : new RectF[0];
        }
    }

    private long handle;

    private MiquPdfDocument(long handle) {
        this.handle = handle;
    }

    @NonNull
    public static MiquPdfDocument openPath(@NonNull String path, @Nullable String password) throws PdfException {
        long[] res = nativeOpenPath(path, password != null ? password : "");
        return unwrapResult(res);
    }

    @NonNull
    public static MiquPdfDocument openFd(int fd, @Nullable String password) throws PdfException {
        long[] res = nativeOpenFd(fd, password != null ? password : "");
        return unwrapResult(res);
    }

    private static MiquPdfDocument unwrapResult(long[] res) throws PdfException {
        long h = res != null && res.length > 0 ? res[0] : 0L;
        int err = res != null && res.length > 1 ? (int) res[1] : ERROR_INTERNAL;
        if (h == 0L || err != ERROR_NONE) {
            throw new PdfException(err, describeError(err));
        }
        return new MiquPdfDocument(h);
    }

    private static String describeError(int code) {
        switch (code) {
            case ERROR_NOT_FOUND: return "File not found or could not be opened";
            case ERROR_INVALID_FORMAT: return "Invalid or corrupted PDF format";
            case ERROR_INVALID_PASSWORD: return "Password required or incorrect";
            case ERROR_SECURITY: return "Unsupported PDF security handler";
            case ERROR_PAGE_OUT_OF_RANGE: return "Page index out of range";
            case ERROR_IO: return "I/O error reading PDF";
            default: return "PDFium internal error";
        }
    }

    public synchronized boolean isClosed() {
        return handle == 0L;
    }

    public synchronized int getPageCount() {
        return handle == 0L ? 0 : nativeGetPageCount(handle);
    }

    public synchronized float[] getPageSizes() {
        return handle == 0L ? new float[0] : nativeGetPageSizes(handle);
    }

    public synchronized Metadata getMetadata() {
        return handle == 0L ? new Metadata(new String[0]) : new Metadata(nativeGetMetadata(handle));
    }

    public synchronized Bookmark[] getBookmarks() {
        return handle == 0L ? new Bookmark[0] : nativeGetBookmarks(handle);
    }

    public synchronized Link[] getPageLinks(int pageIndex) {
        return handle == 0L ? new Link[0] : nativeGetPageLinks(handle, pageIndex);
    }

    public synchronized boolean renderPage(int pageIndex,
                                           int fullPageW,
                                           int fullPageH,
                                           int clipX,
                                           int clipY,
                                           @NonNull Bitmap target,
                                           boolean nightMode) {
        if (handle == 0L) return false;
        return nativeRenderPage(handle, pageIndex, fullPageW, fullPageH, clipX, clipY, target, nightMode);
    }

    public synchronized Matches[] searchPage(int pageIndex, @NonNull String query) {
        if (handle == 0L || query.isEmpty()) return new Matches[0];
        return nativeSearchPage(handle, pageIndex, query);
    }

    public synchronized String extractPageText(int pageIndex) {
        if (handle == 0L) return "";
        return nativeExtractPageText(handle, pageIndex);
    }

    @Nullable
    public synchronized Selection selectWordAt(int pageIndex, double normX, double normY) {
        if (handle == 0L) return null;
        return nativeSelectWordAt(handle, pageIndex, normX, normY);
    }

    @Override
    public synchronized void close() {
        if (handle != 0L) {
            nativeClose(handle);
            handle = 0L;
        }
    }

    private static native long[] nativeOpenPath(String path, String password);
    private static native long[] nativeOpenFd(int fd, String password);
    private static native void nativeClose(long handle);
    private static native int nativeGetPageCount(long handle);
    private static native float[] nativeGetPageSizes(long handle);
    private static native String[] nativeGetMetadata(long handle);
    private static native Bookmark[] nativeGetBookmarks(long handle);
    private static native Link[] nativeGetPageLinks(long handle, int pageIndex);
    private static native boolean nativeRenderPage(long handle, int pageIndex, int fullPageW, int fullPageH,
                                                   int clipX, int clipY, Bitmap target, boolean nightMode);
    private static native Matches[] nativeSearchPage(long handle, int pageIndex, String query);
    private static native String nativeExtractPageText(long handle, int pageIndex);
    private static native Selection nativeSelectWordAt(long handle, int pageIndex, double normX, double normY);
}
