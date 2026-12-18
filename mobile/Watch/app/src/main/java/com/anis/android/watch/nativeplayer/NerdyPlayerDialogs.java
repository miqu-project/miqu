package com.anis.android.watch.nativeplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared Material 3 settings & telemetry dialogs for the Nerdy ExoPlayer pipe,
 * reused across both MainActivity (long videos) and ReelFragment (Shorts).
 */
public final class NerdyPlayerDialogs {

    public interface HostCallbacks {
        void onSpeedSelected(float speed);
        void onStatsVisibilityToggled(boolean enabled);
        @Nullable
        default Runnable getToggleResizeAction() { return null; }
        @Nullable
        default String getResizeLabel() { return null; }
        default boolean isStatsOverlayEnabled() { return false; }
        default boolean includeLongFormExtras() { return true; }
    }

    private static final float[] SPEED_VALUES = {0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f};
    private static final String[] SPEED_LABELS = {
            "0.25x", "0.5x", "0.75x", "Normal (1.0x)", "1.25x", "1.5x", "1.75x", "2.0x", "2.5x", "3.0x"
    };

    private NerdyPlayerDialogs() {}

    public static void showSettingsMenu(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller,
            @NonNull SharedPreferences prefs,
            @NonNull HostCallbacks callbacks
    ) {
        boolean isMain = callbacks.includeLongFormExtras();
        String resLabel = controller.getActiveQualitySummary();
        String videoCodecLabel = StreamingManifest.AUTO.equalsIgnoreCase(controller.getPreferredVideoCodec())
                ? "Auto" : controller.getPreferredVideoCodec();
        StreamFormat activeAudio = controller.getActiveAudioFormat();
        String audioLabel = activeAudio != null
                ? activeAudio.getAudioDisplayLabel()
                : (StreamingManifest.AUTO.equalsIgnoreCase(controller.getPreferredAudioCodec())
                        ? "Auto" : controller.getPreferredAudioCodec());
        CaptionTrack activeCc = controller.getActiveCaptionTrack();
        String ccLabel = activeCc != null ? activeCc.getDisplayLabel() : "Off";
        float speed = controller.getPlaybackSpeed();
        String speedLabel = Math.abs(speed - 1.0f) < 0.01f ? "Normal (1.0x)" : speed + "x";
        String boostLabel = formatAudioEnhancementSummary(controller);

        List<String> titles = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        titles.add("Resolution (" + resLabel + ")");
        actions.add(() -> showResolutionPicker(context, controller));

        titles.add("Video Codec (" + videoCodecLabel + ")");
        actions.add(() -> showVideoCodecPicker(context, controller));

        titles.add("Exact Video Stream");
        actions.add(() -> showExactVideoPicker(context, controller));

        titles.add("Audio Stream (" + audioLabel + ")");
        actions.add(() -> showExactAudioPicker(context, controller));

        titles.add("Captions / CC (" + ccLabel + ")");
        actions.add(() -> showCaptionsPicker(context, controller));

        if (isMain) {
            titles.add("Audio-Only Mode (" + (controller.isAudioOnlyMode() ? "On" : "Off") + ")");
            actions.add(() -> {
                boolean next = !controller.isAudioOnlyMode();
                controller.setAudioOnlyMode(next);
                Toast.makeText(context, next ? "Audio-Only Mode enabled" : "Video + Audio restored", Toast.LENGTH_SHORT).show();
            });
        }

        titles.add("Skip Silence (" + (controller.isSkipSilenceEnabled() ? "On" : "Off") + ")");
        actions.add(() -> {
            boolean next = !controller.isSkipSilenceEnabled();
            controller.setSkipSilenceEnabled(next);
            Toast.makeText(context, next ? "Skip Silence enabled" : "Skip Silence disabled", Toast.LENGTH_SHORT).show();
        });

        titles.add("Audio Boost & Norm (" + boostLabel + ")");
        actions.add(() -> showAudioBoostDialog(context, controller));

        titles.add("Playback Speed (" + speedLabel + ")");
        actions.add(() -> showSpeedPicker(context, controller, callbacks));

        Runnable resizeAction = callbacks.getToggleResizeAction();
        String resizeLabel = callbacks.getResizeLabel();
        if (resizeAction != null && resizeLabel != null) {
            titles.add(resizeLabel);
            actions.add(resizeAction);
        }

        if (isMain) {
            String abLabel = formatAbSummary(controller);
            titles.add("A–B Loop (" + abLabel + ")");
            actions.add(() -> showAbLoopDialog(context, controller));

            String sleepLabel = formatSleepSummary(controller);
            titles.add("Sleep Timer (" + sleepLabel + ")");
            actions.add(() -> showSleepTimerDialog(context, controller));
        }

        boolean statsOn = prefs.getBoolean(NativeExoPlayerController.PREF_NATIVE_STATS_ENABLED, false)
                || callbacks.isStatsOverlayEnabled();
        titles.add("Stats for Nerds (" + (statsOn ? "On" : "Off") + ")");
        actions.add(() -> {
            boolean next = !statsOn;
            prefs.edit().putBoolean(NativeExoPlayerController.PREF_NATIVE_STATS_ENABLED, next).apply();
            callbacks.onStatsVisibilityToggled(next);
        });

        new MaterialAlertDialogBuilder(context)
                .setTitle("Nerdy ExoPlayer Settings")
                .setItems(titles.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    public static void showResolutionPicker(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller
    ) {
        List<String> resolutions = controller.getAvailableResolutions();
        List<String> values = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        values.add(StreamingManifest.AUTO);
        labels.add("Auto (Best <= 1080p)");
        for (String res : resolutions) {
            values.add(res);
            labels.add(res);
        }

        String currentPref = controller.getPreferredResolution();
        int checked = 0;
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).equalsIgnoreCase(currentPref)) {
                checked = i;
                break;
            }
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle("Select Resolution")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    controller.selectResolution(values.get(which));
                    d.dismiss();
                })
                .setNegativeButton("Cancel", (d, w) -> d.dismiss())
                .show();
    }

    public static void showVideoCodecPicker(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller
    ) {
        List<String> codecs = controller.getAvailableVideoCodecs();
        List<String> values = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        values.add(StreamingManifest.AUTO);
        labels.add("Auto");
        for (String c : codecs) {
            values.add(c);
            labels.add(c);
        }

        String currentPref = controller.getPreferredVideoCodec();
        int checked = 0;
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).equalsIgnoreCase(currentPref)) {
                checked = i;
                break;
            }
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle("Prefer Video Codec")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    controller.selectVideoCodec(values.get(which));
                    d.dismiss();
                })
                .setNegativeButton("Cancel", (d, w) -> d.dismiss())
                .show();
    }

    public static void showExactVideoPicker(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller
    ) {
        StreamingManifest manifest = controller.getCurrentManifest();
        if (manifest == null) {
            Toast.makeText(context, "No stream formats loaded yet", Toast.LENGTH_SHORT).show();
            return;
        }
        List<StreamFormat> formats = !manifest.videoFormats.isEmpty()
                ? manifest.videoFormats
                : manifest.muxedFormats;
        if (formats.isEmpty()) {
            Toast.makeText(context, "Using adaptive manifest stream", Toast.LENGTH_SHORT).show();
            return;
        }
        StreamFormat active = controller.getActiveVideoFormat();
        String[] labels = new String[formats.size()];
        int checked = -1;
        for (int i = 0; i < formats.size(); i++) {
            StreamFormat fmt = formats.get(i);
            labels[i] = fmt.getVideoDisplayLabel() + " [itag " + fmt.itag + "]";
            if (active != null && active.itag == fmt.itag) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle("Exact Video Format")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    controller.selectExactVideoFormat(formats.get(which));
                    d.dismiss();
                })
                .setNegativeButton("Cancel", (d, w) -> d.dismiss())
                .show();
    }

    public static void showExactAudioPicker(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller
    ) {
        StreamingManifest manifest = controller.getCurrentManifest();
        if (manifest == null || manifest.audioFormats.isEmpty()) {
            Toast.makeText(context, "No separate audio formats available", Toast.LENGTH_SHORT).show();
            return;
        }
        List<StreamFormat> audioFormats = manifest.audioFormats;
        StreamFormat active = controller.getActiveAudioFormat();
        String[] labels = new String[audioFormats.size()];
        int checked = -1;
        for (int i = 0; i < audioFormats.size(); i++) {
            StreamFormat fmt = audioFormats.get(i);
            labels[i] = fmt.getAudioDisplayLabel() + " [itag " + fmt.itag + "]";
            if (active != null && active.itag == fmt.itag) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle("Select Audio Stream")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    controller.selectExactAudioFormat(audioFormats.get(which));
                    d.dismiss();
                })
                .setNegativeButton("Cancel", (d, w) -> d.dismiss())
                .show();
    }

    public static void showCaptionsPicker(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller
    ) {
        List<CaptionTrack> tracks = controller.getAvailableCaptionTracks();
        if (tracks.isEmpty()) {
            Toast.makeText(context, "No captions available for this video", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[tracks.size() + 1];
        labels[0] = "Off (No captions)";
        CaptionTrack active = controller.getActiveCaptionTrack();
        int checked = 0;
        for (int i = 0; i < tracks.size(); i++) {
            CaptionTrack t = tracks.get(i);
            labels[i + 1] = t.getDisplayLabel();
            if (active != null && active.baseUrl.equals(t.baseUrl)) {
                checked = i + 1;
            }
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle("Captions / Subtitles (CC)")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    if (which == 0) {
                        controller.setActiveCaptionTrack(null);
                    } else {
                        controller.setActiveCaptionTrack(tracks.get(which - 1));
                    }
                    d.dismiss();
                })
                .setNegativeButton("Cancel", (d, w) -> d.dismiss())
                .show();
    }

    public static void showAudioBoostDialog(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller
    ) {
        boolean normOn = controller.isLoudnessNormalizeEnabled();
        String normLabel = "Loudness Auto-Normalize: " + (normOn ? "On" : "Off");
        String[] options = {
                normLabel + " (Tap to toggle)",
                "Volume Boost: 0 dB (Flat)",
                "Volume Boost: +3 dB",
                "Volume Boost: +6 dB",
                "Volume Boost: +9 dB",
                "Volume Boost: +12 dB (Max)"
        };
        new MaterialAlertDialogBuilder(context)
                .setTitle("Audio Boost & Normalization")
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        boolean next = !controller.isLoudnessNormalizeEnabled();
                        controller.setLoudnessNormalizeEnabled(next);
                        Toast.makeText(context, next ? "Auto-normalize enabled" : "Auto-normalize disabled", Toast.LENGTH_SHORT).show();
                    } else {
                        int[] dbs = {0, 3, 6, 9, 12};
                        int chosenDb = dbs[which - 1];
                        controller.setVolumeBoostDb(chosenDb);
                        Toast.makeText(context, "Volume boost set to +" + chosenDb + " dB", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Close", (d, w) -> d.dismiss())
                .show();
    }

    public static void showSpeedPicker(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller,
            @NonNull HostCallbacks callbacks
    ) {
        float current = controller.getPlaybackSpeed();
        int checked = 3;
        for (int i = 0; i < SPEED_VALUES.length; i++) {
            if (Math.abs(current - SPEED_VALUES[i]) < 0.05f) {
                checked = i;
                break;
            }
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle("Playback Speed")
                .setSingleChoiceItems(SPEED_LABELS, checked, (d, which) -> {
                    float chosen = SPEED_VALUES[which];
                    controller.setPlaybackSpeed(chosen);
                    callbacks.onSpeedSelected(chosen);
                    d.dismiss();
                })
                .setNegativeButton("Cancel", (d, w) -> d.dismiss())
                .show();
    }

    public static void showAbLoopDialog(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller
    ) {
        long a = controller.getLoopPointAMs();
        long b = controller.getLoopPointBMs();
        String aText = a >= 0L ? ChapterParser.formatMs(a) : "Unset";
        String bText = b >= 0L ? ChapterParser.formatMs(b) : "Unset";
        String nowText = ChapterParser.formatMs(controller.getCurrentPositionMs());

        String[] items = {
                "Set Start Point A (Current: " + nowText + " | A=" + aText + ")",
                "Set End Point B & Loop (Current: " + nowText + " | B=" + bText + ")",
                "Clear A–B Loop"
        };
        new MaterialAlertDialogBuilder(context)
                .setTitle("A–B Segment Loop")
                .setItems(items, (d, which) -> {
                    long cur = controller.getCurrentPositionMs();
                    if (which == 0) {
                        long nextB = (b > cur + 500L) ? b : -1L;
                        controller.setAbLoopMarkers(cur, nextB);
                        Toast.makeText(context, "Loop Start A set to " + ChapterParser.formatMs(cur), Toast.LENGTH_SHORT).show();
                    } else if (which == 1) {
                        long startA = controller.getLoopPointAMs() >= 0L ? controller.getLoopPointAMs() : 0L;
                        if (cur <= startA + 500L) {
                            Toast.makeText(context, "Move past Start A (" + ChapterParser.formatMs(startA) + ") first", Toast.LENGTH_SHORT).show();
                        } else {
                            controller.setAbLoopMarkers(startA, cur);
                            Toast.makeText(context, "Looping " + ChapterParser.formatMs(startA) + " ↔ " + ChapterParser.formatMs(cur), Toast.LENGTH_SHORT).show();
                        }
                    } else {
                        controller.setAbLoopMarkers(-1L, -1L);
                        Toast.makeText(context, "A–B Loop cleared", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Close", (d, w) -> d.dismiss())
                .show();
    }

    public static void showSleepTimerDialog(
            @NonNull Context context,
            @NonNull NativeExoPlayerController controller
    ) {
        String[] labels = {
                "Off (Cancel timer)",
                "15 minutes",
                "30 minutes",
                "45 minutes",
                "60 minutes",
                "Pause at end of video"
        };
        int[] mins = {0, 15, 30, 45, 60, -1};
        new MaterialAlertDialogBuilder(context)
                .setTitle("Sleep Timer")
                .setItems(labels, (d, which) -> {
                    int m = mins[which];
                    if (m == 0) {
                        controller.cancelSleepTimer();
                        Toast.makeText(context, "Sleep timer turned off", Toast.LENGTH_SHORT).show();
                    } else if (m < 0) {
                        controller.setSleepAtEndOfVideo();
                        Toast.makeText(context, "Will pause at end of video", Toast.LENGTH_SHORT).show();
                    } else {
                        controller.startSleepTimerMinutes(m);
                        Toast.makeText(context, "Sleep timer set for " + m + " min", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Close", (d, w) -> d.dismiss())
                .show();
    }

    public static void showChaptersDialog(
            @NonNull Context context,
            @NonNull List<ChapterItem> chapters,
            long currentPosMs,
            @NonNull OnChapterSelectedListener onSelect
    ) {
        if (chapters.isEmpty()) return;
        String[] labels = new String[chapters.size()];
        int currentIdx = ChapterParser.findCurrentChapterIndex(chapters, currentPosMs);
        for (int i = 0; i < chapters.size(); i++) {
            ChapterItem c = chapters.get(i);
            labels[i] = c.formattedTime + "  •  " + c.title;
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle("Chapters (" + chapters.size() + ")")
                .setSingleChoiceItems(labels, currentIdx, (d, which) -> {
                    onSelect.onChapterSelected(chapters.get(which));
                    d.dismiss();
                })
                .setNegativeButton("Close", (d, w) -> d.dismiss())
                .show();
    }

    public interface OnChapterSelectedListener {
        void onChapterSelected(@NonNull ChapterItem chapter);
    }

    private static String formatAudioEnhancementSummary(NativeExoPlayerController controller) {
        int db = controller.getVolumeBoostDb();
        boolean norm = controller.isLoudnessNormalizeEnabled();
        if (db > 0 && norm) return "+" + db + "dB, Norm";
        if (db > 0) return "+" + db + "dB";
        return norm ? "Norm" : "Off";
    }

    private static String formatAbSummary(NativeExoPlayerController controller) {
        long a = controller.getLoopPointAMs();
        long b = controller.getLoopPointBMs();
        if (a >= 0L && b > a) {
            return ChapterParser.formatMs(a) + "–" + ChapterParser.formatMs(b);
        }
        if (a >= 0L) {
            return "A=" + ChapterParser.formatMs(a);
        }
        return "Off";
    }

    private static String formatSleepSummary(NativeExoPlayerController controller) {
        if (!controller.isSleepTimerActive()) return "Off";
        long rem = controller.getSleepRemainingMs();
        if (rem < 0L) return "End of video";
        long mins = Math.max(1L, (rem + 59_999L) / 60_000L);
        return String.format(Locale.US, "%dm", mins);
    }
}
