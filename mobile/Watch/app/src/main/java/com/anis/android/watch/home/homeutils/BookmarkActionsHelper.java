package com.anis.android.watch.home.homeutils;

import android.content.Context;
import android.text.InputType;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.R;
import com.anis.android.watch.offline.OfflineItem;
import com.anis.android.watch.offline.OfflineManager;
import com.anis.android.watch.playlist.Playlist;
import com.anis.android.watch.playlist.PlaylistItem;
import com.anis.android.watch.playlist.PlaylistManager;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONObject;

import java.util.List;

/**
 * Shared bookmark action sheet used by both video feed cards and the player description bar.
 * Offers exactly two options:
 *   1. Save to Playlist (Watch Later + custom playlists)
 *   2. Make Offline (with Nerdy pipe warning + quality choice)
 */
public final class BookmarkActionsHelper {

    private BookmarkActionsHelper() {}

    public static void show(
            @NonNull Context context,
            @NonNull PlaylistItem video,
            @Nullable Runnable onStateChanged
    ) {
        if (TextUtils.isEmpty(video.videoId)) {
            Toast.makeText(context, "Video ID missing", Toast.LENGTH_SHORT).show();
            return;
        }

        BottomSheetDialog sheet = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.bottom_sheet_bookmark, null);
        sheet.setContentView(view);

        TextView titleView = view.findViewById(R.id.bookmark_sheet_title);
        if (titleView != null) {
            titleView.setText(video.title.isEmpty() ? video.videoId : video.title);
        }

        OfflineManager offlineManager = OfflineManager.getInstance(context);
        OfflineItem existingOffline = offlineManager.getItem(video.videoId);
        TextView offlineSubtitle = view.findViewById(R.id.action_make_offline_subtitle);
        if (offlineSubtitle != null && existingOffline != null && existingOffline.isPlayableOffline()) {
            offlineSubtitle.setText("Already offline (" + existingOffline.qualityLabel + ") — tap to replace");
        }

        view.findViewById(R.id.action_save_playlist).setOnClickListener(v -> {
            sheet.dismiss();
            showPlaylistPicker(context, video, onStateChanged);
        });

        view.findViewById(R.id.action_make_offline).setOnClickListener(v -> {
            sheet.dismiss();
            showMakeOfflineDialog(context, video);
        });

        sheet.show();
    }

    private static void showPlaylistPicker(
            @NonNull Context context,
            @NonNull PlaylistItem video,
            @Nullable Runnable onStateChanged
    ) {
        PlaylistManager pm = new PlaylistManager(context);
        List<Playlist> playlists = pm.getPlaylists();

        CharSequence[] names = new CharSequence[playlists.size()];
        boolean[] checked = new boolean[playlists.size()];
        for (int i = 0; i < playlists.size(); i++) {
            Playlist p = playlists.get(i);
            names[i] = p.name;
            checked[i] = pm.containsVideo(p.id, video.videoId);
        }

        new MaterialAlertDialogBuilder(context)
                .setTitle("Save to Playlist")
                .setMultiChoiceItems(names, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
                .setNeutralButton("New playlist", (dialog, which) -> showCreatePlaylistAndAdd(context, video, onStateChanged))
                .setPositiveButton("Done", (dialog, which) -> {
                    for (int i = 0; i < playlists.size(); i++) {
                        Playlist p = playlists.get(i);
                        if (checked[i]) {
                            pm.addItem(p.id, video);
                        } else {
                            pm.removeItem(p.id, video.videoId);
                        }
                    }
                    if (onStateChanged != null) onStateChanged.run();
                    Toast.makeText(context, "Playlists updated", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void showCreatePlaylistAndAdd(
            @NonNull Context context,
            @NonNull PlaylistItem video,
            @Nullable Runnable onStateChanged
    ) {
        EditText input = new EditText(context);
        input.setHint("Playlist name");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);

        FrameLayout container = new FrameLayout(context);
        int pad = (int) (20 * context.getResources().getDisplayMetrics().density);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = pad;
        lp.rightMargin = pad;
        lp.topMargin = pad / 2;
        container.addView(input, lp);

        new MaterialAlertDialogBuilder(context)
                .setTitle("New playlist")
                .setView(container)
                .setPositiveButton("Create & Save", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(context, "Enter a name", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    PlaylistManager pm = new PlaylistManager(context);
                    Playlist created = pm.createPlaylist(name);
                    if (created != null) {
                        pm.addItem(created.id, video);
                        if (onStateChanged != null) onStateChanged.run();
                        Toast.makeText(context, "Saved to " + created.name, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void showMakeOfflineDialog(@NonNull Context context, @NonNull PlaylistItem video) {
        OfflineManager offlineManager = OfflineManager.getInstance(context);
        boolean skipWarning = offlineManager.shouldSkipNerdyWarning();

        float density = context.getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(pad, (int) (12 * density), pad, 0);

        if (!skipWarning) {
            TextView warning = new TextView(context);
            warning.setText("Making a video offline uses the Nerdy pipe (v1/player) to fetch stream URLs. "
                    + "It saves inside Watch first — from Offline Videos you can later save Video or Audio to device storage.");
            warning.setTextSize(13f);
            warning.setPadding(0, 0, 0, (int) (12 * density));
            layout.addView(warning);
        }

        String[] labels = {"Audio only", "360p", "720p (Recommended)", "1080p"};
        String[] values = {"audio", "360p", "720p", "1080p"};

        RadioGroup radioGroup = new RadioGroup(context);
        for (int i = 0; i < labels.length; i++) {
            RadioButton rb = new RadioButton(context);
            rb.setId(View.generateViewId());
            rb.setText(labels[i]);
            rb.setTag(values[i]);
            radioGroup.addView(rb);
            if (i == 2) rb.setChecked(true);
        }
        layout.addView(radioGroup);

        CheckBox dontAskAgain = null;
        if (!skipWarning) {
            dontAskAgain = new CheckBox(context);
            dontAskAgain.setText("Don't show this warning again");
            dontAskAgain.setPadding(0, (int) (8 * density), 0, 0);
            layout.addView(dontAskAgain);
        }
        final CheckBox finalDontAsk = dontAskAgain;

        new MaterialAlertDialogBuilder(context)
                .setTitle("Make Offline")
                .setView(layout)
                .setPositiveButton("Start", (dialog, which) -> {
                    if (finalDontAsk != null && finalDontAsk.isChecked()) {
                        offlineManager.setSkipNerdyWarning(true);
                    }
                    int checkedId = radioGroup.getCheckedRadioButtonId();
                    View checkedBtn = radioGroup.findViewById(checkedId);
                    String chosen = checkedBtn != null && checkedBtn.getTag() != null
                            ? checkedBtn.getTag().toString() : "720p";
                    boolean audioOnly = "audio".equals(chosen);

                    String apiKey = HomeFeedCache.getInnerTubeApiKey();
                    JSONObject ctx = HomeFeedCache.getInnerTubeContext();
                    offlineManager.enqueueDownload(
                            video.videoId,
                            video.title,
                            video.channelName,
                            video.duration,
                            video.thumbnailUrl,
                            audioOnly ? "Audio only" : chosen,
                            audioOnly,
                            apiKey,
                            ctx
                    );
                    Toast.makeText(context, "Queued offline download (see Library → Offline Videos)", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
