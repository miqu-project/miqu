package com.miqu.android.thalamus.search;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.content.ContextCompat;

import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.core.CoreUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared debounced local suggestion engine for apps, contacts, files, SMS messages,
 * phone numbers, and math expressions.
 */
public class LocalSuggestionEngine {

    public static final long DEFAULT_DEBOUNCE_MS = 280L;
    public static final int MAX_CATEGORY_RESULTS = 60;

    private static final String TAG = "LocalSuggestionEngine";
    private static final int MIN_HEAVY_QUERY_LENGTH = 2;
    private static final int MAX_APPS = 6;
    private static final int MAX_CONTACTS = 6;
    private static final int MAX_FILES = 6;
    private static final int MAX_MESSAGES = 5;
    private static final int UNBOUNDED_LIMIT = 0;

    public enum Category {
        ALL,
        APPS,
        CONTACTS,
        FILES,
        MESSAGES
    }

    public interface Callback {
        void onSuggestionsReady(@NonNull String query, @NonNull List<Suggestion> results);
    }

    private static final class CachedApp {
        final String label;
        final String lowerLabel;
        final ResolveInfo resolveInfo;
        @Nullable Drawable icon;

        CachedApp(@NonNull String label, @NonNull ResolveInfo resolveInfo) {
            this.label = label;
            this.lowerLabel = label.toLowerCase(Locale.ROOT);
            this.resolveInfo = resolveInfo;
        }
    }

    private final Context appContext;
    private final MediaStoreFileSearch fileSearch;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger searchSeq = new AtomicInteger(0);
    private Runnable pendingDebounce;
    @Nullable private volatile List<CachedApp> cachedApps;

    public LocalSuggestionEngine(@NonNull Context context) {
        this(context, new MediaStoreFileSearch(context.getApplicationContext()));
    }

    public LocalSuggestionEngine(@NonNull Context context, @NonNull MediaStoreFileSearch fileSearch) {
        this.appContext = context.getApplicationContext();
        this.fileSearch = fileSearch;
    }

    public void searchDebounced(
            @Nullable String rawQuery,
            @NonNull Category category,
            boolean unbounded,
            long delayMs,
            @NonNull Callback callback) {
        cancel();
        String query = rawQuery != null ? rawQuery.trim() : "";
        if (query.isEmpty()) {
            callback.onSuggestionsReady("", new ArrayList<>());
            return;
        }
        final int scheduledSeq = searchSeq.get();
        pendingDebounce = () -> {
            if (scheduledSeq != searchSeq.get()) {
                return;
            }
            final int runSeq = searchSeq.incrementAndGet();
            executor.execute(() -> {
                if (isStale(runSeq)) {
                    return;
                }
                List<Suggestion> results = queryCategory(query, category, unbounded, runSeq);
                if (isStale(runSeq)) {
                    return;
                }
                mainHandler.post(() -> {
                    if (!isStale(runSeq)) {
                        callback.onSuggestionsReady(query, results);
                    }
                });
            });
        };
        if (delayMs <= 0) {
            mainHandler.post(pendingDebounce);
        } else {
            mainHandler.postDelayed(pendingDebounce, delayMs);
        }
    }

    public void cancel() {
        searchSeq.incrementAndGet();
        if (pendingDebounce != null) {
            mainHandler.removeCallbacks(pendingDebounce);
            pendingDebounce = null;
        }
    }

    public void shutdown() {
        cancel();
        executor.shutdownNow();
    }

    public static double evaluateExpression(@NonNull String expression) {
        return new Object() {
            int pos = -1;
            int ch;

            void nextChar() {
                ch = (++pos < expression.length()) ? expression.charAt(pos) : -1;
            }

            double parse() {
                nextChar();
                double x = parseExpression();
                if (pos < expression.length()) {
                    throw new RuntimeException("Unexpected: " + (char) ch);
                }
                return x;
            }

            double parseExpression() {
                double x = parseTerm();
                for (;;) {
                    if (eat('+')) {
                        x += parseTerm();
                    } else if (eat('-')) {
                        x -= parseTerm();
                    } else {
                        return x;
                    }
                }
            }

            double parseTerm() {
                double x = parseFactor();
                for (;;) {
                    if (eat('*')) {
                        x *= parseFactor();
                    } else if (eat('/')) {
                        double divisor = parseFactor();
                        if (divisor == 0) {
                            throw new ArithmeticException("Division by zero");
                        }
                        x /= divisor;
                    } else {
                        return x;
                    }
                }
            }

            double parseFactor() {
                if (eat('+')) {
                    return parseFactor();
                }
                if (eat('-')) {
                    return -parseFactor();
                }
                double x;
                int startPos = this.pos;
                if (eat('(')) {
                    x = parseExpression();
                    eat(')');
                } else if (Character.isDigit((char) ch) || ch == '.') {
                    while (Character.isDigit((char) ch) || ch == '.') {
                        nextChar();
                    }
                    x = Double.parseDouble(expression.substring(startPos, this.pos));
                } else {
                    throw new RuntimeException("Unexpected: " + (char) ch);
                }
                return x;
            }

            boolean eat(int charToEat) {
                while (ch == ' ') {
                    nextChar();
                }
                if (ch == charToEat) {
                    nextChar();
                    return true;
                }
                return false;
            }
        }.parse();
    }

    private boolean isStale(int runSeq) {
        return runSeq != searchSeq.get() || Thread.currentThread().isInterrupted();
    }

    @NonNull
    private List<Suggestion> queryCategory(
            @NonNull String query,
            @NonNull Category category,
            boolean unbounded,
            int runSeq) {
        SharedPreferences prefs = appContext.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        boolean includeApps = prefs.getBoolean(ThalamusContract.KEY_INCLUDE_APPS, true);
        boolean includeContacts = prefs.getBoolean(ThalamusContract.KEY_INCLUDE_CONTACTS, true);
        boolean includeFiles = prefs.getBoolean(ThalamusContract.KEY_INCLUDE_FILES, true);
        boolean includeMessages = prefs.getBoolean(ThalamusContract.KEY_INCLUDE_MESSAGES, true);

        List<Suggestion> results = new ArrayList<>();
        Set<String> unique = new HashSet<>();

        if (category == Category.ALL && query.matches("[+]?\\d+([+\\-*/]\\d+)*")) {
            addNumericOrMathSuggestion(query, results);
        }

        boolean singleCategory = category != Category.ALL;
        int categoryLimit = unbounded ? UNBOUNDED_LIMIT : MAX_CATEGORY_RESULTS;
        if ((category == Category.ALL || category == Category.APPS) && includeApps && !isStale(runSeq)) {
            addAppSuggestions(query, results, unique, runSeq,
                    singleCategory ? categoryLimit : MAX_APPS);
        }

        if (singleCategory || query.length() >= MIN_HEAVY_QUERY_LENGTH) {
            if ((category == Category.ALL || category == Category.CONTACTS)
                    && includeContacts && !isStale(runSeq)
                    && hasPermission(Manifest.permission.READ_CONTACTS)) {
                addContactSuggestions(query, results, unique, runSeq,
                        singleCategory ? categoryLimit : MAX_CONTACTS);
            }
            if ((category == Category.ALL || category == Category.FILES)
                    && includeFiles && !isStale(runSeq)) {
                addFileSuggestions(query, results, unique, runSeq,
                        singleCategory ? categoryLimit : MAX_FILES);
            }
            if ((category == Category.ALL || category == Category.MESSAGES)
                    && includeMessages && !isStale(runSeq)
                    && hasPermission(Manifest.permission.READ_SMS)) {
                addMessageSuggestions(query, results, unique, runSeq,
                        singleCategory ? categoryLimit : MAX_MESSAGES);
            }
        }

        if (category == Category.ALL && !query.isEmpty()) {
            results.add(new Suggestion(
                    "Search web for \"" + query + "\"",
                    AppCompatResources.getDrawable(appContext, R.drawable.ic_widget_search),
                    query,
                    null,
                    SuggestionType.WEB_SEARCH,
                    true));
        }

        return results;
    }

    private void addNumericOrMathSuggestion(@NonNull String query, @NonNull List<Suggestion> out) {
        if (query.matches("\\+?\\d+")) {
            out.add(new Suggestion(
                    "Call " + query,
                    AppCompatResources.getDrawable(appContext, R.drawable.ic_phone),
                    query,
                    null,
                    SuggestionType.PHONE_NUMBER,
                    true));
            return;
        }
        try {
            double result = evaluateExpression(query);
            String formatted = (result == Math.rint(result) && !Double.isInfinite(result))
                    ? String.valueOf((long) result)
                    : String.valueOf(result);
            out.add(new Suggestion(
                    formatted + " (Math)",
                    AppCompatResources.getDrawable(appContext, R.drawable.ic_equals),
                    formatted,
                    null,
                    SuggestionType.MATH_RESULT,
                    true));
        } catch (Exception ignored) {
        }
    }

    private void addAppSuggestions(
            @NonNull String query,
            @NonNull List<Suggestion> out,
            @NonNull Set<String> unique,
            int runSeq,
            int maxResults) {
        int cap = maxResults > 0 ? maxResults : Integer.MAX_VALUE;
        try {
            PackageManager pm = appContext.getPackageManager();
            String lowerQuery = query.toLowerCase(Locale.ROOT);
            Drawable fallbackIcon = AppCompatResources.getDrawable(appContext, R.drawable.ic_app);
            List<Suggestion> prefixMatches = new ArrayList<>();
            List<Suggestion> otherMatches = new ArrayList<>();

            for (CachedApp app : getOrLoadCachedApps()) {
                if (isStale(runSeq) || prefixMatches.size() >= cap) {
                    break;
                }
                if (app.lowerLabel.contains(lowerQuery) && unique.add(app.label)) {
                    if (app.icon == null) {
                        app.icon = app.resolveInfo.loadIcon(pm);
                    }
                    Suggestion item = new Suggestion(
                            app.label,
                            app.icon != null ? app.icon : fallbackIcon,
                            null,
                            null,
                            SuggestionType.APP);
                    if (app.lowerLabel.startsWith(lowerQuery)) {
                        prefixMatches.add(item);
                    } else if (otherMatches.size() < cap) {
                        otherMatches.add(item);
                    }
                }
            }
            appendRanked(prefixMatches, otherMatches, out, maxResults);
        } catch (Exception e) {
            Log.e(TAG, "Error querying apps", e);
        }
    }

    private void addContactSuggestions(
            @NonNull String query,
            @NonNull List<Suggestion> out,
            @NonNull Set<String> unique,
            int runSeq,
            int maxResults) {
        boolean phoneQuery = query.matches("\\d+");
        Uri contactQueryUri = phoneQuery
                ? ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                : ContactsContract.Contacts.CONTENT_URI;
        String[] projection = new String[]{
                phoneQuery
                        ? ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                        : ContactsContract.Contacts.DISPLAY_NAME,
                ContactsContract.Contacts.LOOKUP_KEY,
                ContactsContract.Contacts.PHOTO_URI
        };
        String selection = (phoneQuery
                ? ContactsContract.CommonDataKinds.Phone.NUMBER
                : ContactsContract.Contacts.DISPLAY_NAME) + " LIKE ?";
        int cap = maxResults > 0 ? maxResults : Integer.MAX_VALUE;
        int queryLimit = maxResults > 0 ? Math.max(maxResults * 3, 24) : UNBOUNDED_LIMIT;

        try (Cursor contacts = CoreUtils.queryWithLimit(
                appContext,
                contactQueryUri,
                projection,
                selection,
                new String[]{"%" + query + "%"},
                ContactsContract.Contacts.DISPLAY_NAME + " ASC",
                queryLimit)) {
            if (contacts == null) {
                return;
            }
            int nameIndex = contacts.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME);
            int lookupKeyIndex = contacts.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY);
            int photoUriIndex = contacts.getColumnIndex(ContactsContract.Contacts.PHOTO_URI);
            Drawable defaultContactIcon = AppCompatResources.getDrawable(appContext, R.drawable.ic_contact);
            String lowerQuery = query.toLowerCase(Locale.ROOT);
            List<Suggestion> prefixMatches = new ArrayList<>();
            List<Suggestion> otherMatches = new ArrayList<>();

            while (contacts.moveToNext()) {
                if (isStale(runSeq) || prefixMatches.size() >= cap) {
                    break;
                }
                if (nameIndex == -1 || lookupKeyIndex == -1) {
                    continue;
                }
                String name = contacts.getString(nameIndex);
                String lookupKey = contacts.getString(lookupKeyIndex);
                if (name == null || lookupKey == null || !unique.add(name)) {
                    continue;
                }
                String photoUri = photoUriIndex != -1 ? contacts.getString(photoUriIndex) : null;
                Drawable contactPhoto = photoUri != null ? getContactPhoto(photoUri) : null;
                boolean isFallback = contactPhoto == null;
                if (isFallback) {
                    contactPhoto = defaultContactIcon;
                }
                Uri contactUri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, lookupKey);
                Suggestion item = new Suggestion(name, contactPhoto, contactUri.toString(), null, SuggestionType.CONTACT, isFallback);
                if (!phoneQuery && name.toLowerCase(Locale.ROOT).startsWith(lowerQuery)) {
                    prefixMatches.add(item);
                } else if (otherMatches.size() < cap) {
                    otherMatches.add(item);
                }
            }
            appendRanked(prefixMatches, otherMatches, out, maxResults);
        } catch (Exception e) {
            Log.e(TAG, "Error querying contacts", e);
        }
    }

    private void addFileSuggestions(
            @NonNull String query,
            @NonNull List<Suggestion> out,
            @NonNull Set<String> unique,
            int runSeq,
            int maxResults) {
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        int cap = maxResults > 0 ? maxResults : Integer.MAX_VALUE;
        int queryLimit = maxResults > 0 ? Math.max(maxResults * 3, 24) : UNBOUNDED_LIMIT;
        try (Cursor cursor = fileSearch.getSuggestions("%" + lowerQuery + "%", queryLimit)) {
            if (cursor == null) {
                return;
            }
            int nameCol = cursor.getColumnIndex(MediaStoreFileSearch.COLUMN_NAME);
            int pathCol = cursor.getColumnIndex(MediaStoreFileSearch.COLUMN_PATH);
            if (nameCol < 0 || pathCol < 0) {
                return;
            }
            List<Suggestion> prefixMatches = new ArrayList<>();
            List<Suggestion> otherMatches = new ArrayList<>();
            while (cursor.moveToNext()) {
                if (isStale(runSeq) || (prefixMatches.size() >= cap && otherMatches.size() >= cap)) {
                    break;
                }
                String name = cursor.getString(nameCol);
                String path = cursor.getString(pathCol);
                if (name != null && path != null && !path.isEmpty() && unique.add(name)) {
                    Suggestion item = new Suggestion(name, getFileTypeIcon(name), path, null, SuggestionType.FILE, true);
                    if (name.toLowerCase(Locale.ROOT).startsWith(lowerQuery)) {
                        if (prefixMatches.size() < cap) {
                            prefixMatches.add(item);
                        }
                    } else if (otherMatches.size() < cap) {
                        otherMatches.add(item);
                    }
                }
            }
            appendRanked(prefixMatches, otherMatches, out, maxResults);
        } catch (Exception e) {
            Log.e(TAG, "Error retrieving file suggestions", e);
        }
    }

    private void addMessageSuggestions(
            @NonNull String query,
            @NonNull List<Suggestion> out,
            @NonNull Set<String> unique,
            int runSeq,
            int maxResults) {
        int cap = maxResults > 0 ? maxResults : Integer.MAX_VALUE;
        int queryLimit = maxResults > 0 ? Math.max(maxResults * 2, 16) : UNBOUNDED_LIMIT;
        try (Cursor messages = CoreUtils.queryWithLimit(
                appContext,
                Uri.parse("content://sms/"),
                new String[]{"_id", "body", "address"},
                "body LIKE ?",
                new String[]{"%" + query + "%"},
                "date DESC",
                queryLimit)) {
            if (messages == null) {
                return;
            }
            int bodyIndex = messages.getColumnIndex("body");
            int addressIndex = messages.getColumnIndex("address");
            Drawable msgIcon = AppCompatResources.getDrawable(appContext, R.drawable.ic_message);
            int added = 0;
            while (messages.moveToNext()) {
                if (isStale(runSeq) || added >= cap) {
                    break;
                }
                if (bodyIndex == -1 || addressIndex == -1) {
                    continue;
                }
                String messageSnippet = messages.getString(bodyIndex);
                String address = messages.getString(addressIndex);
                if (messageSnippet != null && unique.add(messageSnippet)) {
                    out.add(new Suggestion(messageSnippet, msgIcon, address, messageSnippet, SuggestionType.MESSAGE, true));
                    added++;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error querying messages", e);
        }
    }

    private boolean hasPermission(@NonNull String permission) {
        return ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED;
    }

    @NonNull
    private List<CachedApp> getOrLoadCachedApps() {
        List<CachedApp> existing = cachedApps;
        if (existing != null) {
            return existing;
        }
        PackageManager pm = appContext.getPackageManager();
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN, null);
        launcherIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(launcherIntent, 0);
        List<CachedApp> loaded = new ArrayList<>(resolved.size());
        for (ResolveInfo resolveInfo : resolved) {
            CharSequence label = resolveInfo.loadLabel(pm);
            if (label != null) {
                loaded.add(new CachedApp(label.toString(), resolveInfo));
            }
        }
        List<CachedApp> unmodifiable = Collections.unmodifiableList(loaded);
        cachedApps = unmodifiable;
        return unmodifiable;
    }

    private static void appendRanked(
            @NonNull List<Suggestion> prefixMatches,
            @NonNull List<Suggestion> otherMatches,
            @NonNull List<Suggestion> out,
            int maxResults) {
        int remaining = maxResults > 0 ? maxResults : Integer.MAX_VALUE;
        for (Suggestion item : prefixMatches) {
            if (remaining <= 0) {
                return;
            }
            out.add(item);
            remaining--;
        }
        for (Suggestion item : otherMatches) {
            if (remaining <= 0) {
                return;
            }
            out.add(item);
            remaining--;
        }
    }

    @Nullable
    private Drawable getFileTypeIcon(@NonNull String fileName) {
        int dot = fileName.lastIndexOf('.');
        String ext = (dot >= 0 && dot < fileName.length() - 1)
                ? fileName.substring(dot + 1).toLowerCase(Locale.ROOT)
                : "";
        int resId;
        switch (ext) {
            case "pdf":
                resId = R.drawable.ic_file_pdf;
                break;
            case "jpg":
            case "jpeg":
            case "png":
            case "webp":
            case "gif":
            case "bmp":
            case "heic":
                resId = R.drawable.ic_file_image;
                break;
            case "mp4":
            case "mkv":
            case "mov":
            case "webm":
            case "avi":
            case "3gp":
                resId = R.drawable.ic_file_video;
                break;
            case "mp3":
            case "wav":
            case "aac":
            case "flac":
            case "m4a":
            case "ogg":
                resId = R.drawable.ic_file_audio;
                break;
            case "zip":
            case "rar":
            case "7z":
            case "tar":
            case "gz":
                resId = R.drawable.ic_file_archive;
                break;
            case "txt":
            case "md":
            case "doc":
            case "docx":
            case "csv":
            case "json":
            case "xml":
            case "log":
                resId = R.drawable.ic_file_text;
                break;
            default:
                resId = R.drawable.ic_file;
                break;
        }
        return AppCompatResources.getDrawable(appContext, resId);
    }

    @Nullable
    private Drawable getContactPhoto(@NonNull String photoUri) {
        try (InputStream is = appContext.getContentResolver().openInputStream(Uri.parse(photoUri))) {
            return is != null ? Drawable.createFromStream(is, "contactPhoto") : null;
        } catch (IOException e) {
            return null;
        }
    }
}
