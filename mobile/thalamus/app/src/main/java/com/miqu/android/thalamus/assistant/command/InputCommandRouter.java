package com.miqu.android.thalamus.assistant.command;

import android.app.UiModeManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.service.VoiceModePreferences;
import com.miqu.android.thalamus.location.LocationFeatureHelper;
import com.miqu.android.thalamus.search.BrowserSearchUrlBuilder;
import com.miqu.android.thalamus.textprocessors.define.DictionaryApiClient;
import com.miqu.android.thalamus.textprocessors.translate.TranslateClient;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import okhttp3.Call;

/**
 * Strict, deterministic command routing pipeline for Thalamus.
 *
 * <p>Matches exact no-arg commands and canonical leading-prefix commands only.
 * Everything else falls straight through to {@link Delegate#onRunCloudAi(String, long)}.
 */
public final class InputCommandRouter {

    private static final String TAG = "InputCommandRouter";

    private static final Map<String, String> LANGUAGE_CODES = new HashMap<>();
    static {
        LANGUAGE_CODES.put("arabic", "ar");
        LANGUAGE_CODES.put("assamese", "as");
        LANGUAGE_CODES.put("bengali", "bn");
        LANGUAGE_CODES.put("chinese", "zh");
        LANGUAGE_CODES.put("english", "en");
        LANGUAGE_CODES.put("french", "fr");
        LANGUAGE_CODES.put("german", "de");
        LANGUAGE_CODES.put("hindi", "hi");
        LANGUAGE_CODES.put("indonesian", "id");
        LANGUAGE_CODES.put("italian", "it");
        LANGUAGE_CODES.put("japanese", "ja");
        LANGUAGE_CODES.put("korean", "ko");
        LANGUAGE_CODES.put("malay", "ms");
        LANGUAGE_CODES.put("persian", "fa");
        LANGUAGE_CODES.put("portuguese", "pt");
        LANGUAGE_CODES.put("russian", "ru");
        LANGUAGE_CODES.put("spanish", "es");
        LANGUAGE_CODES.put("turkish", "tr");
        LANGUAGE_CODES.put("urdu", "ur");
    }

    public interface Delegate {
        void onOutputText(@NonNull String text);
        void onAwaitingExternalFeedback(@NonNull String message);
        void onCommand(@NonNull String command);
        void onRunOcr(@NonNull Uri imageUri, long requestToken);
        void onRunOllama(@NonNull String aiQuery, long requestToken);
        void onRunCloudAi(@NonNull String prompt, long requestToken);
        void onTrackActiveCall(@Nullable Call call);
    }

    private final Context context;

    public InputCommandRouter(@NonNull Context context) {
        this.context = context.getApplicationContext();
    }

    public void route(
            @NonNull String rawQuery,
            @Nullable Uri imageUri,
            long requestToken,
            @NonNull Delegate delegate) {
        String query = rawQuery.trim();
        if (query.isEmpty()) {
            delegate.onCommand(ThalamusContract.CMD_REQUEST_COMPLETED);
            return;
        }

        // Fast exact app label match (e.g. typing "Play Store" opens the app).
        if (AppLauncher.launchByExactLabel(context, query)) {
            delegate.onCommand(ThalamusContract.CMD_REQUEST_COMPLETED);
            return;
        }

        String lower = query.toLowerCase(Locale.ROOT);
        String exactLower = stripTrailingPunctuation(lower);
        AssistantActionHelper.ActionCallback actionCallback = createActionCallback(delegate);

        // Exact no-arg commands (trailing STT punctuation stripped for exact matching).
        switch (exactLower) {
            case "clear chat":
                Log.d(TAG, "route=CLEAR_CHAT");
                delegate.onCommand(ThalamusContract.CMD_CLEAR_CHAT);
                return;

            case "torch on":
                Log.d(TAG, "route=TORCH_ON");
                AssistantActionHelper.setTorch(context, true, actionCallback);
                return;

            case "torch off":
                Log.d(TAG, "route=TORCH_OFF");
                AssistantActionHelper.setTorch(context, false, actionCallback);
                return;

            case "sunrise":
                Log.d(TAG, "route=SUNRISE");
                handleSunQuery(true, false, delegate);
                return;

            case "sunset":
                Log.d(TAG, "route=SUNSET");
                handleSunQuery(false, true, delegate);
                return;

            case "news":
                Log.d(TAG, "route=NEWS_BRIEFING");
                requestNewsBriefing(delegate);
                return;

            case "voice on":
                Log.d(TAG, "route=VOICE_ON");
                VoiceModePreferences.setVoiceMode(context, true);
                delegate.onOutputText("Voice mode is turned on!");
                return;

            case "voice off":
                Log.d(TAG, "route=VOICE_OFF");
                delegate.onOutputText("Voice mode is turned off!");
                VoiceModePreferences.setVoiceMode(context, false);
                return;

            case "car mode on":
                Log.d(TAG, "route=CAR_MODE_ON");
                setCarMode(true, delegate);
                return;

            case "car mode off":
                Log.d(TAG, "route=CAR_MODE_OFF");
                setCarMode(false, delegate);
                return;

            case "ocr":
                Log.d(TAG, "route=OCR hasImage=" + (imageUri != null));
                if (imageUri == null) {
                    delegate.onOutputText("No image attached. Please attach an image first.");
                } else {
                    delegate.onRunOcr(imageUri, requestToken);
                }
                return;

            default:
                break;
        }

        // Strict leading-prefix commands
        String arg;

        if ((arg = stripPrefix(query, lower, "search ")) != null) {
            Log.d(TAG, "route=SEARCH query=" + arg);
            handleWebSearch(arg, delegate);
            return;
        }

        if ((arg = stripPrefix(query, lower, "define ")) != null) {
            String word = stripTrailingPunctuation(arg);
            if (!word.isEmpty()) {
                Log.d(TAG, "route=DEFINE word=" + word);
                handleDefine(word, delegate);
                return;
            }
        }

        if ((arg = stripPrefix(query, lower, "synonyms ")) != null) {
            String word = stripTrailingPunctuation(arg);
            if (!word.isEmpty()) {
                Log.d(TAG, "route=SYNONYMS word=" + word);
                new DictionaryApiClient().fetchSynonyms(word, createDictionaryCallback(delegate));
                return;
            }
        }

        if ((arg = stripPrefix(query, lower, "translate ")) != null) {
            Log.d(TAG, "route=TRANSLATE arg=" + arg);
            handleTranslateCommand(arg, delegate);
            return;
        }

        if ((arg = stripPrefix(query, lower, "play ")) != null) {
            Log.d(TAG, "route=PLAY_MEDIA query=" + arg);
            handlePlayMedia(arg, delegate);
            return;
        }

        if ((arg = stripPrefix(query, lower, "call ")) != null) {
            Log.d(TAG, "route=CALL contact=" + arg);
            AssistantActionHelper.handleCall(context, arg, actionCallback);
            return;
        }

        if ((arg = stripPrefix(query, lower, "whatsapp ")) != null) {
            Log.d(TAG, "route=WHATSAPP arg=" + arg);
            handleWhatsAppCommand(arg, actionCallback, delegate);
            return;
        }

        if ((arg = stripPrefix(query, lower, "open ")) != null) {
            Log.d(TAG, "route=OPEN_APP app=" + arg);
            if (AppLauncher.launchByExactLabel(context, arg)) {
                delegate.onCommand(ThalamusContract.CMD_REQUEST_COMPLETED);
            } else {
                delegate.onOutputText("App not found: " + arg);
            }
            return;
        }

        if (lower.startsWith("termux-")) {
            Log.d(TAG, "route=TERMUX");
            TermuxCommandRunner.run(context, query, delegate::onOutputText);
            return;
        }

        if ((arg = stripPrefix(query, lower, "dolphin ")) != null) {
            Log.d(TAG, "route=OLLAMA");
            delegate.onRunOllama(arg, requestToken);
            return;
        }

        // Everything else goes straight to cloud AI as plain text.
        Log.d(TAG, "route=CLOUD_AI");
        delegate.onRunCloudAi(query, requestToken);
    }

    @NonNull
    private static String stripTrailingPunctuation(@NonNull String value) {
        int end = value.length();
        while (end > 0) {
            char c = value.charAt(end - 1);
            if (c == '.' || c == '?' || c == '!' || Character.isWhitespace(c)) {
                end--;
            } else {
                break;
            }
        }
        return value.substring(0, end).trim();
    }

    @Nullable
    private static String stripPrefix(
            @NonNull String original,
            @NonNull String lower,
            @NonNull String prefixLower) {
        if (!lower.startsWith(prefixLower)) {
            return null;
        }
        String rest = original.substring(prefixLower.length()).trim();
        return rest.isEmpty() ? null : rest;
    }

    private void handleWebSearch(@NonNull String searchQuery, @NonNull Delegate delegate) {
        String url = BrowserSearchUrlBuilder.build(context, searchQuery);
        if (url == null) {
            delegate.onOutputText("Custom search URL is not configured.");
            return;
        }
        try {
            Intent viewIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(viewIntent);
            delegate.onCommand(ThalamusContract.CMD_CLOSE_VOICE_PLATE);
        } catch (ActivityNotFoundException e) {
            delegate.onOutputText("No browser found to open search.");
        }
    }

    private void handleWhatsAppCommand(
            @NonNull String arg,
            @NonNull AssistantActionHelper.ActionCallback actionCallback,
            @NonNull Delegate delegate) {
        int firstSpace = arg.indexOf(' ');
        if (firstSpace <= 0) {
            delegate.onOutputText("Usage: whatsapp <contact> <message>");
            return;
        }
        String contact = arg.substring(0, firstSpace).trim();
        String message = arg.substring(firstSpace + 1).trim();
        if (contact.isEmpty() || message.isEmpty()) {
            delegate.onOutputText("Usage: whatsapp <contact> <message>");
            return;
        }
        AssistantActionHelper.handleWhatsApp(context, contact, message, actionCallback);
    }

    private void handleTranslateCommand(@NonNull String arg, @NonNull Delegate delegate) {
        String textToTranslate = arg;
        String targetLangSlot = "";

        String lowerArg = arg.toLowerCase(Locale.ROOT);
        int toIdx = lowerArg.lastIndexOf(" to ");
        if (toIdx > 0) {
            String maybeLang = stripTrailingPunctuation(arg.substring(toIdx + " to ".length()));
            String maybeText = arg.substring(0, toIdx).trim();
            if (!maybeText.isEmpty() && LANGUAGE_CODES.containsKey(maybeLang.toLowerCase(Locale.ROOT))) {
                textToTranslate = maybeText;
                targetLangSlot = maybeLang;
            }
        }

        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String targetLang = resolveLanguageCode(
                targetLangSlot,
                prefs.getString(ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_CODE, "as"));
        String engine = prefs.getString(ThalamusContract.KEY_SAVED_TRANSLATION_ENGINE, "google");
        new TranslateClient().translateText(
                textToTranslate,
                "auto",
                targetLang,
                engine,
                new TranslateClient.TranslateCallback() {
                    @Override
                    public void onSuccess(String translatedText) {
                        delegate.onOutputText(translatedText);
                    }

                    @Override
                    public void onError(String message) {
                        delegate.onOutputText(message);
                    }
                });
    }

    private void setCarMode(boolean enable, @NonNull Delegate delegate) {
        UiModeManager uiModeManager = (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
        if (uiModeManager != null) {
            if (enable) {
                uiModeManager.enableCarMode(UiModeManager.ENABLE_CAR_MODE_GO_CAR_HOME);
            } else {
                uiModeManager.disableCarMode(UiModeManager.DISABLE_CAR_MODE_GO_HOME);
            }
        }
        delegate.onOutputText(enable ? "Turning on car mode!" : "Turning off car mode!");
    }

    private void handleDefine(@NonNull String word, @NonNull Delegate delegate) {
        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        boolean showPhonetics = prefs.getBoolean(ThalamusContract.KEY_DEFINE_SHOW_PHONETICS, true);
        boolean showExamples = prefs.getBoolean(ThalamusContract.KEY_DEFINE_SHOW_EXAMPLES, true);
        boolean showSynonyms = prefs.getBoolean(ThalamusContract.KEY_DEFINE_SHOW_SYNONYMS, true);
        new DictionaryApiClient().fetchFullData(
                word, showPhonetics, showExamples, showSynonyms, createDictionaryCallback(delegate));
    }

    private void handlePlayMedia(@NonNull String mediaQuery, @NonNull Delegate delegate) {
        String lower = mediaQuery.toLowerCase(Locale.ROOT);
        boolean isMusic = lower.startsWith("music ") || lower.startsWith("song ")
                || lower.endsWith(" music") || lower.endsWith(" song");
        Call fallbackCall = MediaPlaybackRouter.play(
                context,
                mediaQuery,
                isMusic,
                new MediaPlaybackRouter.PlaybackCallback() {
                    @Override
                    public void onAwaitingWatchFeedback(@NonNull String message) {
                        delegate.onAwaitingExternalFeedback(message);
                    }

                    @Override
                    public void onExternalAppLaunched() {
                        delegate.onCommand(ThalamusContract.CMD_CLOSE_VOICE_PLATE);
                    }

                    @Override
                    public void onMessage(@NonNull String message) {
                        delegate.onOutputText(message);
                    }
                });
        if (fallbackCall != null) {
            delegate.onTrackActiveCall(fallbackCall);
        }
    }

    private void handleSunQuery(boolean wantSunrise, boolean wantSunset, @NonNull Delegate delegate) {
        String sunResult = LocationFeatureHelper.formatSunQueryResponse(context, wantSunrise, wantSunset);
        delegate.onOutputText(sunResult != null
                ? sunResult
                : "Location is not configured. Please set latitude and longitude or enable GPS in Settings under Location & Sun Times.");
    }

    private void requestNewsBriefing(@NonNull Delegate delegate) {
        Intent serviceIntent = new Intent(ThalamusContract.NEWS_ACTION_GET_BRIEFING);
        serviceIntent.setClassName(
                ThalamusContract.NEWS_PACKAGE,
                ThalamusContract.NEWS_BRIEFING_SERVICE_CLASS);
        if (context.getPackageManager().resolveService(serviceIntent, 0) == null) {
            delegate.onOutputText("Miqu News is not installed, so I can't fetch your news briefing.");
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent);
            } else {
                context.startService(serviceIntent);
            }
            delegate.onAwaitingExternalFeedback("Asking News for your briefing...");
        } catch (Exception e) {
            delegate.onOutputText("Could not reach Miqu News: " + e.getMessage());
        }
    }

    private static AssistantActionHelper.ActionCallback createActionCallback(@NonNull Delegate delegate) {
        return new AssistantActionHelper.ActionCallback() {
            @Override
            public void onLaunched(String feedback) {
                delegate.onCommand(ThalamusContract.CMD_CLOSE_VOICE_PLATE);
                delegate.onOutputText(feedback);
            }

            @Override
            public void onMessage(String message) {
                delegate.onOutputText(message);
            }
        };
    }

    private static DictionaryApiClient.DictionaryApiCallback createDictionaryCallback(@NonNull Delegate delegate) {
        return new DictionaryApiClient.DictionaryApiCallback() {
            @Override
            public void onSuccess(String result) {
                delegate.onOutputText(result);
            }

            @Override
            public void onFailure(String errorMessage) {
                delegate.onOutputText(errorMessage);
            }
        };
    }

    @NonNull
    private static String resolveLanguageCode(@NonNull String rawLang, @NonNull String fallback) {
        String clean = rawLang.trim().toLowerCase(Locale.ROOT);
        if (clean.isEmpty()) {
            return fallback;
        }
        String mapped = LANGUAGE_CODES.get(clean);
        if (mapped != null) {
            return mapped;
        }
        return clean.length() == 2 ? clean : fallback;
    }
}
