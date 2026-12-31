package com.miqu.android.services;

/**
 * Pure, dependency-free ecosystem contract constants shared by Miqu Android apps.
 * Contains package names, service actions, and shared capability identifiers only —
 * zero domain logic lives here to preserve plug-and-play modularity across apps.
 */
public final class MiquContracts {

    private MiquContracts() {}

    // Core Services host
    public static final String SERVICES_PACKAGE = "com.miqu.android.services";
    public static final String ACTION_OCR_SERVICE = SERVICES_PACKAGE + ".ACTION_OCR_SERVICE";
    public static final String ACTION_ONNX_SERVICE = SERVICES_PACKAGE + ".ACTION_ONNX_SERVICE";
    public static final String ACTION_SYNC_SERVICE = SERVICES_PACKAGE + ".ACTION_SYNC_SERVICE";

    // Ecosystem sibling packages (preserved applicationIds)
    public static final String THALAMUS_PACKAGE = "com.miqu.android.thalamus";
    public static final String GALLERY_PACKAGE = "com.miqu.android.gallery";
    public static final String MIQUSYNC_PACKAGE = "com.miqu.android.miqusync";
    public static final String MIQUPASS_PACKAGE = "com.miqu.android.miqupass";
    public static final String WATCH_PACKAGE = "com.anis.android.watch";
    public static final String READER_PACKAGE = "com.miqu.android.reader";
    public static final String RECITATION_PACKAGE = "com.miqu.android.recitation";
    public static final String NEWS_PACKAGE = "com.miqu.android.news";
    public static final String DOCTOR_PACKAGE = "com.miqu.android.doctor";

    // Cross-app ecosystem intents
    public static final String NEWS_BRIEFING_SERVICE_CLASS = NEWS_PACKAGE + ".NewsBriefingService";
    public static final String NEWS_ACTION_GET_BRIEFING = NEWS_PACKAGE + ".ACTION_GET_BRIEFING";
    public static final String NEWS_ACTION_BRIEFING_SETTINGS = NEWS_PACKAGE + ".ACTION_BRIEFING_SETTINGS";

    public static final String WATCH_SERVICE_CLASS = WATCH_PACKAGE + ".nativeplayer.NativePlaybackService";
    public static final String WATCH_ACTION_PLAY_HEADLESS = WATCH_PACKAGE + ".ACTION_PLAY_HEADLESS";
    public static final String WATCH_ACTION_SEARCH_AND_PLAY = WATCH_PACKAGE + ".ACTION_SEARCH_AND_PLAY";
    public static final String WATCH_EXTRA_QUERY = "query";

    // Shared LAN sync protocol ports (aligned with desktop miqusyncd)
    public static final int SYNC_UDP_DISCOVERY_PORT = 53318;
    public static final int SYNC_TCP_TRANSFER_PORT = 53319;
    public static final int SYNC_MTLS_PORT = 53320;
}
