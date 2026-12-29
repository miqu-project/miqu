package com.miqu.android.thalamus;

/**
 * Single source of truth for Thalamus package identifiers, broadcast/service actions,
 * intent extras, cross-app ecosystem contracts, and SharedPreferences keys.
 */
public final class ThalamusContract {

    public static final String APP_NAME = "Thalamus";
    public static final String PACKAGE_NAME = "com.miqu.android.thalamus";
    public static final String FILE_PROVIDER_AUTHORITY = PACKAGE_NAME + ".fileprovider";

    // Internal UI / service broadcast contracts
    public static final String ACTION_RESPONSE_TO_ASSIST =
            PACKAGE_NAME + ".assistant.RESPONSE_TO_ASSIST";
    public static final String ACTION_ECOSYSTEM_FEEDBACK =
            PACKAGE_NAME + ".assistant.ACTION_ECOSYSTEM_FEEDBACK";
    public static final String ACTION_ASSIST_SCREENSHOT_READY =
            PACKAGE_NAME + ".assistant.ASSIST_SCREENSHOT_READY";
    public static final String ACTION_ASSIST_TEXT_BOUNDS_READY =
            PACKAGE_NAME + ".assistant.ASSIST_TEXT_BOUNDS_READY";
    public static final String ACTION_CANCEL_REQUEST =
            PACKAGE_NAME + ".assistant.ACTION_CANCEL_REQUEST";
    public static final String ACTION_STOP_SPEAKING =
            PACKAGE_NAME + ".assistant.ACTION_STOP_SPEAKING";
    public static final String ACTION_DELIVER_FEEDBACK =
            PACKAGE_NAME + ".assistant.ACTION_DELIVER_FEEDBACK";

    // Widget actions
    public static final String ACTION_WIDGET_SEARCH = PACKAGE_NAME + ".WIDGET_SEARCH";
    public static final String ACTION_WIDGET_VOICE = PACKAGE_NAME + ".WIDGET_VOICE";
    public static final String ACTION_WIDGET_LENS = PACKAGE_NAME + ".WIDGET_LENS";

    // VoicePlate intent extras
    public static final String EXTRA_SETUP_ONLY = PACKAGE_NAME + ".EXTRA_ASSISTANT_SETUP_ONLY";
    public static final String EXTRA_INITIAL_QUERY = PACKAGE_NAME + ".EXTRA_INITIAL_QUERY";
    public static final String EXTRA_IS_PROCESS_TEXT = PACKAGE_NAME + ".EXTRA_IS_PROCESS_TEXT";
    public static final String EXTRA_OPEN_IMAGE_PICKER = PACKAGE_NAME + ".EXTRA_OPEN_IMAGE_PICKER";
    public static final String EXTRA_OPEN_SEARCH = PACKAGE_NAME + ".EXTRA_OPEN_SEARCH";
    public static final String EXTRA_FROM_WIDGET = PACKAGE_NAME + ".EXTRA_FROM_WIDGET";

    // ProcessInputService extras
    public static final String EXTRA_MAIN_QUERY = "MAIN_QUERY";
    public static final String EXTRA_IMAGE_URI = "IMAGE_URI";
    public static final String EXTRA_USER_REPLY = "USER_REPLY";
    public static final String EXTRA_QUESTION_TO_USER = "QUESTION_TO_USER";

    // Broadcast payload extras & commands
    public static final String EXTRA_RESPONSE = "RESPONSE";
    public static final String EXTRA_COMMAND = "COMMAND";
    public static final String EXTRA_VOICE_QUERY = "VOICE_QUERY";
    public static final String EXTRA_KEEP_LOADING = "KEEP_LOADING";
    public static final String EXTRA_MESSAGE_ACTION = "MESSAGE_ACTION";
    public static final String EXTRA_STREAM_START = "STREAM_START";
    public static final String EXTRA_STREAM_DONE = "STREAM_DONE";
    public static final String EXTRA_RESPONSE_SOURCE = "RESPONSE_SOURCE";
    public static final String EXTRA_RESPONSE_MODEL = "RESPONSE_MODEL";
    public static final String EXTRA_RESPONSE_IS_LOCAL = "RESPONSE_IS_LOCAL";

    public static final String MESSAGE_ACTION_OPEN_AI_SETTINGS = "OPEN_AI_SETTINGS";

    public static final String CMD_CLEAR_CHAT = "CLEAR_CHAT";
    public static final String CMD_CLOSE_VOICE_PLATE = "CLOSE_VOICE_PLATE";
    public static final String CMD_REQUEST_COMPLETED = "REQUEST_COMPLETED";
    public static final String CMD_REQUEST_CANCELLED = "REQUEST_CANCELLED";
    public static final String CMD_GET_VOICE_READY = "GET_VOICE_READY";
    public static final String CMD_GET_VOICE_SUCCESS = "GET_VOICE_SUCCESS";
    public static final String CMD_GET_VOICE_ERROR = "GET_VOICE_ERROR";
    public static final String CMD_TTS_STARTED = "TTS_STARTED";
    public static final String CMD_TTS_STOPPED = "TTS_STOPPED";

    // Watch ecosystem playback contract
    public static final String WATCH_PACKAGE = "com.anis.android.watch";
    public static final String WATCH_SERVICE_CLASS =
            "com.anis.android.watch.nativeplayer.NativePlaybackService";
    public static final String WATCH_ACTION_PLAY_HEADLESS =
            "com.anis.android.watch.ACTION_PLAY_HEADLESS";
    public static final String WATCH_ACTION_SEARCH_AND_PLAY =
            "com.anis.android.watch.ACTION_SEARCH_AND_PLAY";
    public static final String WATCH_EXTRA_QUERY = "query";

    // News ecosystem briefing contract
    public static final String NEWS_PACKAGE = "com.miqu.android.news";
    public static final String NEWS_BRIEFING_SERVICE_CLASS =
            "com.miqu.android.news.NewsBriefingService";
    public static final String NEWS_ACTION_GET_BRIEFING =
            "com.miqu.android.news.ACTION_GET_BRIEFING";
    public static final String NEWS_ACTION_BRIEFING_SETTINGS =
            "com.miqu.android.news.ACTION_BRIEFING_SETTINGS";

    // SharedPreferences files
    public static final String PREFS_SETTINGS = "SettingsPrefs";
    public static final String PREFS_ASSISTANT_SAVED = "AssistantSavedData";

    // Focus & suggestion settings
    public static final String KEY_DIRECT_SEARCH_FOCUS = "direct_search_focus";
    public static final String KEY_WIDGET_DIRECT_SEARCH_FOCUS = "widget_direct_search_focus";
    public static final String KEY_INCLUDE_APPS = "include_apps";
    public static final String KEY_INCLUDE_CONTACTS = "include_contacts";
    public static final String KEY_INCLUDE_FILES = "include_files";
    public static final String KEY_INCLUDE_MESSAGES = "include_messages";

    // Web search settings
    public static final String KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER = "open_search_in_default_browser";
    public static final String KEY_CREATE_CUSTOM_LINK_FOR_SEARCH = "create_custom_link_for_search";
    public static final String KEY_SELECTED_SEARCH_ENGINE_BROWSER = "selected_search_engine_browser";
    public static final String KEY_CUSTOM_URL_TEMPLATE = "custom_url_template";

    // AI provider settings
    public static final String KEY_SELECTED_AI_PROVIDER = "selected_ai_provider";
    public static final String KEY_API_KEY_CHAT_GPT = "api_key_chat_gpt";
    public static final String KEY_API_KEY_MISTRAL = "api_key_mistral";
    public static final String KEY_API_KEY_GEMINI = "api_key_gemini";
    public static final String KEY_API_KEY_DEEPSEEK = "api_key_deepseek";
    public static final String KEY_API_KEY_LOCAL = "api_key_local";
    public static final String KEY_MODEL_CHAT_GPT = "ai_model_chat_gpt";
    public static final String KEY_MODEL_MISTRAL = "ai_model_mistral";
    public static final String KEY_MODEL_GEMINI = "ai_model_gemini";
    public static final String KEY_MODEL_DEEPSEEK = "ai_model_deepseek";
    public static final String KEY_MODEL_LOCAL = "ai_model_local";
    public static final String KEY_MODEL_LOCAL_HISTORY = "ai_model_local_history";
    public static final String KEY_LOCAL_AI_URL = "local_ai_url";
    public static final String KEY_AI_BRIEF_ANSWERS = "ai_brief_answers";

    // Translation & Dictionary settings
    public static final String KEY_SAVED_TRANSLATION_ENGINE = "saved_translation_engine";
    public static final String KEY_SAVED_TRANSLATE_TARGET_LANG_NAME = "saved_translate_target_lang_name";
    public static final String KEY_SAVED_TRANSLATE_TARGET_LANG_CODE = "saved_translate_target_lang_code";
    public static final String KEY_DEFINE_SHOW_PHONETICS = "define_show_phonetics";
    public static final String KEY_DEFINE_SHOW_EXAMPLES = "define_show_examples";
    public static final String KEY_DEFINE_SHOW_SYNONYMS = "define_show_synonyms";

    // Voice, TTS & Termux settings
    public static final String KEY_VOICE_RECOGNITION_LANG = "voice_recognition_lang";
    public static final String KEY_TTS_CUTOFF_CHARS = "tts_cutoff_chars";
    public static final String KEY_TERMUX_SCRIPT_DIR = "termux_script_dir";

    // Location & Sun Times settings
    public static final String KEY_USE_GPS_LOCATION = "use_gps_location";
    public static final String KEY_MANUAL_LATITUDE = "manual_latitude";
    public static final String KEY_MANUAL_LONGITUDE = "manual_longitude";
    public static final String KEY_MANUAL_TIMEZONE = "manual_timezone";

    // Defaults
    public static final String DEFAULT_MODEL_CHAT_GPT = "gpt-4o-mini";
    public static final String DEFAULT_MODEL_MISTRAL = "mistral-small-latest";
    public static final String DEFAULT_MODEL_GEMINI = "gemini-2.5-flash";
    public static final String DEFAULT_MODEL_DEEPSEEK = "deepseek-flash";
    public static final String DEFAULT_LOCAL_AI_URL = "http://127.0.0.1:11434/v1/chat/completions";
    public static final String DEFAULT_VOICE_RECOGNITION_LANG = "en-US";
    public static final int DEFAULT_TTS_CUTOFF_CHARS = 200;
    public static final String DEFAULT_TERMUX_SCRIPT_DIR = "thalamus";

    // Assistant saved state keys
    public static final String KEY_REMAINING_TEXT_TO_SPEAK = "remaining_text_to_speak";
    public static final String QUESTION_CONTINUE_SPEAKING = "do you want me to continue";

    private ThalamusContract() {
    }
}
