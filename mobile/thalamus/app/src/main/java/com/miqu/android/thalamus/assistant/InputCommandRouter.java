package com.miqu.android.thalamus.assistant;

import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.main.LocationFeatureHelper;
import com.miqu.android.thalamus.textprocessors.define.DictionaryApiClient;
import com.miqu.android.thalamus.textprocessors.translate.SimplyTranslateClient;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;

/**
 * Thoughtful, deterministic command classification and routing pipeline for Thalamus.
 *
 * <p>Priority order:
 * <ol>
 *   <li>Chat / system mode controls ({@code clear}, {@code voice on/off}, {@code car mode on/off})</li>
 *   <li>Explicit app launch ({@code open &lt;app name&gt;})</li>
 *   <li>Explicit device actions ({@code call}, {@code whatsapp}, {@code flashlight/torch})</li>
 *   <li>Explicit language tools ({@code translate}, {@code define}, {@code synonyms})</li>
 *   <li>Exact installed app label match (so e.g. {@code Play Store} launches the app, not media search)</li>
 *   <li>Explicit media playback ({@code play ...}, word-boundary guarded so e.g. {@code display} never misfires)</li>
 *   <li>Utilities ({@code sunrise/sunset}, {@code termux-&lt;script&gt;-...})</li>
 *   <li>Explicit AI triggers ({@code dolphin [@model] ...} for Ollama, {@code ask/ai ...} for cloud AI)</li>
 *   <li>Fallback to configured cloud AI provider</li>
 * </ol>
 */
final class InputCommandRouter {

    private static final Pattern OPEN_APP_PATTERN =
            Pattern.compile("(?i)^(?:please\\s+)?open\\s+(.+)$");
    private static final Pattern CALL_PATTERN =
            Pattern.compile("(?i)^(?:please\\s+)?(?:make\\s+a\\s+)?call(?:\\s+to)?\\s+(.+)$");
    private static final Pattern WHATSAPP_PATTERN_1 =
            Pattern.compile("(?i)^(?:send\\s+(?:a\\s+)?)?whatsapp\\s+(?:message\\s+)?to\\s+(.+?)\\s+saying\\s+(.+)$");
    private static final Pattern WHATSAPP_PATTERN_2 =
            Pattern.compile("(?i)^message\\s+(.+?)\\s+on\\s+whatsapp\\s+saying\\s+(.+)$");
    private static final Pattern TORCH_PATTERN =
            Pattern.compile("(?i)^(?:turn\\s+)?(?:(on|off)\\s+(?:the\\s+)?(?:flashlight|torch)|(?:the\\s+)?(?:flashlight|torch)\\s+(on|off))$");
    private static final Pattern DEFINE_PATTERN =
            Pattern.compile("(?i)^(?:what\\s+is\\s+the\\s+meaning\\s+of|meaning\\s+of|define)\\s+([\\w-]+)\\??$");
    private static final Pattern SYNONYM_PATTERN =
            Pattern.compile("(?i)^synonyms?\\s+(?:of|for)\\s+([\\w-]+)\\??$");
    private static final Pattern TRANSLATE_PATTERN =
            Pattern.compile("(?is)^translate\\s+(.+?)(?:\\s+to\\s+([a-z]{2}))?$");
    private static final Pattern PLAY_PATTERN =
            Pattern.compile("(?i)^(?:please\\s+)?play(?:\\s+(.*))?$");
    private static final Pattern EXPLICIT_AI_PATTERN =
            Pattern.compile("(?is)^(?:ask|ai)\\s+(.+)$");

    interface Delegate {
        void onOutputText(@NonNull String text);
        void onAwaitingExternalFeedback(@NonNull String message);
        void onCommand(@NonNull String command);
        void onRunOllama(@NonNull String aiQuery, long requestToken);
        void onRunCloudAi(@NonNull String prompt, long requestToken);
        void onTrackActiveCall(@Nullable Call call);
    }

    private final Context context;

    InputCommandRouter(@NonNull Context context) {
        this.context = context.getApplicationContext();
    }

    void route(@NonNull String rawQuery, long requestToken, @NonNull Delegate delegate) {
        String query = rawQuery.trim();
        if (query.isEmpty()) {
            delegate.onCommand(ThalamusContract.CMD_REQUEST_COMPLETED);
            return;
        }
        String lower = query.toLowerCase(Locale.ROOT);

        // 1. System & chat controls
        if (handleModeOrControl(lower, delegate)) {
            return;
        }

        // 2. Explicit "open <app>"
        Matcher openMatcher = OPEN_APP_PATTERN.matcher(query);
        if (openMatcher.matches()) {
            String appName = openMatcher.group(1) != null ? openMatcher.group(1).trim() : "";
            if (AppLauncher.launchByExactLabel(context, appName)) {
                delegate.onCommand(ThalamusContract.CMD_REQUEST_COMPLETED);
                return;
            }
        }

        // 3. Explicit device actions (call, WhatsApp, flashlight)
        if (handleDeviceAction(query, delegate)) {
            return;
        }

        // 4. Explicit language tools (define, synonym, translate)
        if (handleLanguageTool(query, delegate)) {
            return;
        }

        // 5. Exact installed app label match (protects app names like "Play Store")
        if (AppLauncher.launchByExactLabel(context, query)) {
            delegate.onCommand(ThalamusContract.CMD_REQUEST_COMPLETED);
            return;
        }

        // 6. Media playback (word-boundary guarded so "display" / "gameplay" don't misfire)
        if (handlePlayCommand(query, delegate)) {
            return;
        }

        // 7. Utilities (sunrise/sunset, Termux)
        if (handleUtilityCommand(query, lower, delegate)) {
            return;
        }

        // 8. Explicit AI triggers (local Ollama or cloud AI)
        if (lower.startsWith("dolphin ") || lower.equals("dolphin") || lower.contains("dolphin")) {
            String ollamaQuery = query.replaceAll("(?i)\\bdolphin\\b", "").trim();
            delegate.onRunOllama(ollamaQuery, requestToken);
            return;
        }
        Matcher explicitAiMatcher = EXPLICIT_AI_PATTERN.matcher(query);
        if (explicitAiMatcher.matches()) {
            String prompt = explicitAiMatcher.group(1) != null ? explicitAiMatcher.group(1).trim() : "";
            if (!prompt.isEmpty()) {
                delegate.onRunCloudAi(prompt, requestToken);
                return;
            }
        }

        // 9. Cloud AI fallback
        delegate.onRunCloudAi(query, requestToken);
    }

    private boolean handleModeOrControl(@NonNull String lower, @NonNull Delegate delegate) {
        if (lower.equals("clear")) {
            delegate.onCommand(ThalamusContract.CMD_CLEAR_CHAT);
            return true;
        }
        if (lower.equals("voice on") || lower.contains("voice on")) {
            VoiceModePreferenceManager.setVoiceMode(context, true);
            delegate.onOutputText("Voice mode is turned on!");
            return true;
        }
        if (lower.equals("voice off") || lower.contains("voice off")) {
            delegate.onOutputText("Voice mode is turned off!");
            VoiceModePreferenceManager.setVoiceMode(context, false);
            return true;
        }
        if (lower.contains("car mode off")) {
            UiModeManager uiModeManager = (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
            if (uiModeManager != null) {
                uiModeManager.disableCarMode(UiModeManager.DISABLE_CAR_MODE_GO_HOME);
            }
            delegate.onOutputText("Turning off car mode!");
            return true;
        }
        if (lower.contains("car mode on")) {
            UiModeManager uiModeManager = (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
            if (uiModeManager != null) {
                uiModeManager.enableCarMode(UiModeManager.ENABLE_CAR_MODE_GO_CAR_HOME);
            }
            delegate.onOutputText("Turning on car mode!");
            return true;
        }
        return false;
    }

    private boolean handleDeviceAction(@NonNull String query, @NonNull Delegate delegate) {
        AssistantActionHelper.ActionCallback actionCallback = new AssistantActionHelper.ActionCallback() {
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

        Matcher callMatcher = CALL_PATTERN.matcher(query);
        if (callMatcher.matches()) {
            AssistantActionHelper.handleCall(context, callMatcher.group(1), actionCallback);
            return true;
        }

        Matcher whatsappMatcher = WHATSAPP_PATTERN_1.matcher(query);
        if (!whatsappMatcher.matches()) {
            whatsappMatcher = WHATSAPP_PATTERN_2.matcher(query);
        }
        if (whatsappMatcher.matches()) {
            AssistantActionHelper.handleWhatsApp(
                    context,
                    whatsappMatcher.group(1),
                    whatsappMatcher.group(2),
                    actionCallback);
            return true;
        }

        Matcher torchMatcher = TORCH_PATTERN.matcher(query);
        if (torchMatcher.matches()) {
            String state = torchMatcher.group(1) != null ? torchMatcher.group(1) : torchMatcher.group(2);
            AssistantActionHelper.setTorch(context, "on".equalsIgnoreCase(state), actionCallback);
            return true;
        }
        return false;
    }

    private boolean handleLanguageTool(@NonNull String query, @NonNull Delegate delegate) {
        DictionaryApiClient.DictionaryApiCallback dictionaryCallback =
                new DictionaryApiClient.DictionaryApiCallback() {
                    @Override
                    public void onSuccess(String result) {
                        delegate.onOutputText(result);
                    }

                    @Override
                    public void onFailure(String errorMessage) {
                        delegate.onOutputText(errorMessage);
                    }
                };

        Matcher defineMatcher = DEFINE_PATTERN.matcher(query);
        if (defineMatcher.matches()) {
            String word = defineMatcher.group(1);
            SharedPreferences prefs = context.getSharedPreferences(
                    ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
            boolean showPhonetics = prefs.getBoolean(ThalamusContract.KEY_DEFINE_SHOW_PHONETICS, true);
            boolean showExamples = prefs.getBoolean(ThalamusContract.KEY_DEFINE_SHOW_EXAMPLES, true);
            boolean showSynonyms = prefs.getBoolean(ThalamusContract.KEY_DEFINE_SHOW_SYNONYMS, true);
            new DictionaryApiClient().fetchFullData(
                    word, showPhonetics, showExamples, showSynonyms, dictionaryCallback);
            return true;
        }

        Matcher synonymMatcher = SYNONYM_PATTERN.matcher(query);
        if (synonymMatcher.matches()) {
            new DictionaryApiClient().fetchSynonyms(synonymMatcher.group(1), dictionaryCallback);
            return true;
        }

        Matcher translateMatcher = TRANSLATE_PATTERN.matcher(query);
        if (translateMatcher.matches()) {
            String textToTranslate = translateMatcher.group(1) != null ? translateMatcher.group(1).trim() : "";
            String explicitLang = translateMatcher.group(2);
            SharedPreferences prefs = context.getSharedPreferences(
                    ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
            String targetLang = (explicitLang != null && !explicitLang.isEmpty())
                    ? explicitLang.toLowerCase(Locale.ROOT)
                    : prefs.getString(ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_CODE, "as");
            String engine = prefs.getString(ThalamusContract.KEY_SAVED_TRANSLATION_ENGINE, "google");
            new SimplyTranslateClient().translateText(
                    textToTranslate,
                    "auto",
                    targetLang,
                    engine,
                    new SimplyTranslateClient.TranslateCallback() {
                        @Override
                        public void onSuccess(String translatedText) {
                            delegate.onOutputText(translatedText);
                        }

                        @Override
                        public void onError(String message) {
                            delegate.onOutputText(message);
                        }
                    });
            return true;
        }
        return false;
    }

    private boolean handlePlayCommand(@NonNull String query, @NonNull Delegate delegate) {
        Matcher playMatcher = PLAY_PATTERN.matcher(query);
        if (!playMatcher.matches()) {
            return false;
        }
        String rest = playMatcher.group(1) != null ? playMatcher.group(1).trim() : "";
        String lowerRest = rest.toLowerCase(Locale.ROOT);
        boolean isMusic = lowerRest.matches(".*\\bmusic\\b.*");
        String cleaned = rest
                .replaceAll("(?i)\\bvideo\\b", "")
                .replaceAll("(?i)\\bmusic\\b", "")
                .trim();

        Call fallbackCall = MediaPlaybackRouter.play(
                context,
                cleaned,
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
        return true;
    }

    private boolean handleUtilityCommand(
            @NonNull String query,
            @NonNull String lower,
            @NonNull Delegate delegate) {
        if (lower.contains("sunrise") || lower.contains("sunset")) {
            boolean wantSunrise = lower.contains("sunrise");
            boolean wantSunset = lower.contains("sunset");
            String sunResult = LocationFeatureHelper.formatSunQueryResponse(context, wantSunrise, wantSunset);
            delegate.onOutputText(sunResult != null
                    ? sunResult
                    : "Location is not configured. Please set latitude and longitude or enable GPS in Settings under Location & Sun Times.");
            return true;
        }
        if (lower.equals("termux") || lower.contains("termux-")) {
            TermuxCommandRunner.run(context, query, delegate::onOutputText);
            return true;
        }
        return false;
    }
}
