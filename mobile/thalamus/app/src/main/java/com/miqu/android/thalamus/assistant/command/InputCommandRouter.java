package com.miqu.android.thalamus.assistant.command;

import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.service.VoiceModePreferences;
import com.miqu.android.thalamus.location.LocationFeatureHelper;
import com.miqu.android.thalamus.textprocessors.define.DictionaryApiClient;
import com.miqu.android.thalamus.textprocessors.translate.TranslateClient;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import okhttp3.Call;

/**
 * AI-powered command classification and routing pipeline for Thalamus.
 *
 * <p>Uses {@link IntentExtractor} (on-device INT8 ONNX ELECTRA dual-head model) to classify
 * the user's intent and extract BIO slots, then dispatches to the matching Android handler.
 * Low-confidence predictions or missing required slots fall back cleanly to cloud AI.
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
        void onRunOllama(@NonNull String aiQuery, long requestToken);
        void onRunCloudAi(@NonNull String prompt, long requestToken);
        void onTrackActiveCall(@Nullable Call call);
    }

    private final Context context;
    private final IntentExtractor intentExtractor;

    public InputCommandRouter(@NonNull Context context) {
        this.context = context.getApplicationContext();
        this.intentExtractor = new IntentExtractor(this.context);
    }

    public void route(@NonNull String rawQuery, long requestToken, @NonNull Delegate delegate) {
        String query = rawQuery.trim();
        if (query.isEmpty()) {
            delegate.onCommand(ThalamusContract.CMD_REQUEST_COMPLETED);
            return;
        }

        // Fast exact app label match (e.g. typing "Play Store" opens the app instead of searching media).
        if (AppLauncher.launchByExactLabel(context, query)) {
            delegate.onCommand(ThalamusContract.CMD_REQUEST_COMPLETED);
            return;
        }

        IntentExtractor.Prediction pred = intentExtractor.predict(query);
        Log.d(TAG, String.format(Locale.ROOT,
                "intent=%s effective=%s conf=%.3f slots=%s fallback=%s",
                pred.intent, pred.effectiveIntent, pred.confidence, pred.slots, pred.fellBack));

        AssistantActionHelper.ActionCallback actionCallback = createActionCallback(delegate);

        switch (pred.effectiveIntent) {
            case "CLEAR_CHAT":
                delegate.onCommand(ThalamusContract.CMD_CLEAR_CHAT);
                return;

            case "VOICE_ON":
                VoiceModePreferences.setVoiceMode(context, true);
                delegate.onOutputText("Voice mode is turned on!");
                return;

            case "VOICE_OFF":
                delegate.onOutputText("Voice mode is turned off!");
                VoiceModePreferences.setVoiceMode(context, false);
                return;

            case "CAR_MODE_ON":
                setCarMode(true, delegate);
                return;

            case "CAR_MODE_OFF":
                setCarMode(false, delegate);
                return;

            case "OPEN_APP": {
                String appName = pred.slot("APP_NAME");
                if (!appName.isEmpty() && AppLauncher.launchByExactLabel(context, appName)) {
                    delegate.onCommand(ThalamusContract.CMD_REQUEST_COMPLETED);
                    return;
                }
                delegate.onRunCloudAi(query, requestToken);
                return;
            }

            case "CALL":
                AssistantActionHelper.handleCall(context, pred.slot("CONTACT"), actionCallback);
                return;

            case "WHATSAPP":
                AssistantActionHelper.handleWhatsApp(
                        context, pred.slot("CONTACT"), pred.slot("MESSAGE"), actionCallback);
                return;

            case "TORCH_ON":
                AssistantActionHelper.setTorch(context, true, actionCallback);
                return;

            case "TORCH_OFF":
                AssistantActionHelper.setTorch(context, false, actionCallback);
                return;

            case "DEFINE":
                handleDefine(pred.slot("WORD"), delegate);
                return;

            case "SYNONYMS":
                new DictionaryApiClient().fetchSynonyms(pred.slot("WORD"), createDictionaryCallback(delegate));
                return;

            case "TRANSLATE":
                handleTranslate(pred.slot("TEXT_TO_TRANSLATE"), pred.slot("TARGET_LANG"), delegate);
                return;

            case "PLAY_MEDIA":
                handlePlayMedia(pred.slot("MEDIA_QUERY"), pred.slot("MEDIA_TYPE"), delegate);
                return;

            case "SUNRISE":
                handleSunQuery(true, false, delegate);
                return;

            case "SUNSET":
                handleSunQuery(false, true, delegate);
                return;

            case "NEWS_BRIEFING":
                requestNewsBriefing(delegate);
                return;

            case "TERMUX":
                TermuxCommandRunner.run(context, query, delegate::onOutputText);
                return;

            case "OLLAMA":
                delegate.onRunOllama(stripKeywordWord(query, "dolphin"), requestToken);
                return;

            case "CLOUD_AI":
            default:
                delegate.onRunCloudAi(query, requestToken);
        }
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

    private void handleTranslate(
            @NonNull String textToTranslate,
            @NonNull String targetLangSlot,
            @NonNull Delegate delegate) {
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

    private void handlePlayMedia(
            @NonNull String mediaQuery,
            @NonNull String mediaType,
            @NonNull Delegate delegate) {
        String lowerType = mediaType.toLowerCase(Locale.ROOT);
        boolean isMusic = lowerType.equals("music") || lowerType.equals("song") || lowerType.equals("audio");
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

    @NonNull
    private static String stripKeywordWord(@NonNull String text, @NonNull String keywordLower) {
        StringBuilder out = new StringBuilder();
        for (String token : text.split("\\s+")) {
            if (token.equalsIgnoreCase(keywordLower)) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(token);
        }
        return out.toString().trim();
    }
}
