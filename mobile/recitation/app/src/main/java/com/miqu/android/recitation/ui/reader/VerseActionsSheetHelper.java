package com.miqu.android.recitation.ui.reader;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.audio.PlaybackService;
import com.miqu.android.recitation.data.FavoritesRepository;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.model.FavoriteVerse;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;

/**
 * Shared BottomSheetDialog helper for full verse actions (play, play onwards,
 * copy, bookmark/note, morphology, tafsir, all translations, share text/image).
 * Used by both {@link ReaderActivity} and {@link com.miqu.android.recitation.ui.more.MushafActivity}.
 */
public class VerseActionsSheetHelper {

    private final AppCompatActivity activity;
    private final UserSettings userSettings;
    private @Nullable BottomSheetDialog activeSheet;

    public VerseActionsSheetHelper(
            @NonNull AppCompatActivity activity,
            @NonNull UserSettings userSettings) {
        this.activity = activity;
        this.userSettings = userSettings;
    }

    /**
     * Loads the verse and surah metadata off the main thread and opens the actions sheet.
     */
    public void showForReference(int surahNumber, int verseNumber, @Nullable Runnable onDismiss) {
        showForReference(surahNumber, verseNumber, null, onDismiss);
    }

    public void showForReference(
            int surahNumber,
            int verseNumber,
            @Nullable String subtitleNote,
            @Nullable Runnable onDismiss) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new Thread(() -> {
            Verse verse = QuranDatabaseHelper.getInstance(activity)
                    .getVerseBySurahAndNumber(surahNumber, verseNumber);
            Surah surah = new SurahRepository(activity).getSurahById(surahNumber);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (verse == null) {
                    Toast.makeText(activity, "Ayah " + surahNumber + ":" + verseNumber + " not found", Toast.LENGTH_SHORT).show();
                    if (onDismiss != null) onDismiss.run();
                    return;
                }
                String transliteration = (surah != null && surah.transliteration != null && !surah.transliteration.isEmpty())
                        ? surah.transliteration
                        : "Surah " + surahNumber;
                int totalVerses = surah != null ? surah.totalVerses : 0;
                show(verse, transliteration, totalVerses, subtitleNote, onDismiss);
            });
        }, "verse-actions-loader").start();
    }

    public void show(
            @NonNull Verse verse,
            @NonNull String surahTransliteration,
            int totalVerses) {
        show(verse, surahTransliteration, totalVerses, null, null);
    }

    public void show(
            @NonNull Verse verse,
            @NonNull String surahTransliteration,
            int totalVerses,
            @Nullable String subtitleNote,
            @Nullable Runnable onDismiss) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (activeSheet != null && activeSheet.isShowing()) return;

        BottomSheetDialog dialog = new BottomSheetDialog(activity);
        activeSheet = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeSheet == dialog) activeSheet = null;
            if (onDismiss != null) onDismiss.run();
        });

        View sheetView = activity.getLayoutInflater().inflate(R.layout.bottom_sheet_verse_actions, null);
        dialog.setContentView(sheetView);

        TextView title = sheetView.findViewById(R.id.textSheetTitle);
        TextView subtitle = sheetView.findViewById(R.id.textSheetSubtitle);
        MaterialButton btnPlay = sheetView.findViewById(R.id.btnSheetPlay);
        MaterialButton btnCopy = sheetView.findViewById(R.id.btnSheetCopy);
        MaterialButton btnMorphology = sheetView.findViewById(R.id.btnSheetMorphology);
        MaterialButton btnTafsir = sheetView.findViewById(R.id.btnSheetTafsir);
        MaterialButton btnBookmark = sheetView.findViewById(R.id.btnSheetBookmark);
        MaterialButton btnAllTrans = sheetView.findViewById(R.id.btnSheetAllTranslations);
        MaterialButton btnShareToggle = sheetView.findViewById(R.id.btnSheetShareToggle);
        MaterialButton btnPlayOnwards = sheetView.findViewById(R.id.btnSheetPlayOnwards);
        LinearLayout layoutShare = sheetView.findViewById(R.id.layoutShareOptions);
        MaterialSwitch swRef = sheetView.findViewById(R.id.switchIncludeRef);
        MaterialSwitch swArabic = sheetView.findViewById(R.id.switchIncludeArabic);
        MaterialSwitch swTrans = sheetView.findViewById(R.id.switchIncludeTranslation);
        MaterialButton btnShareText = sheetView.findViewById(R.id.btnShareText);
        MaterialButton btnShareImage = sheetView.findViewById(R.id.btnShareImage);

        String ayahLabel = totalVerses > 0
                ? "Ayah " + verse.verseNumber + "/" + totalVerses
                : "Ayah " + verse.verseNumber;
        String surahLabel = surahTransliteration.startsWith("Surah ")
                ? surahTransliteration
                : "Surah " + surahTransliteration;

        title.setText(ayahLabel);
        String subtitleText = surahLabel + " " + verse.surahNumber + "/114";
        if (subtitleNote != null && !subtitleNote.isEmpty()) {
            subtitleText += " · " + subtitleNote;
            subtitle.setMaxLines(2);
        }
        subtitle.setText(subtitleText);

        int surahId = verse.surahNumber;
        boolean isSameVerse = PlaybackService.sSurahId == surahId
                && PlaybackService.sVerseNumber == verse.verseNumber;
        if (isSameVerse && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
            btnPlay.setIconResource(R.drawable.ic_pause);
            btnPlay.setText("Pause Ayah");
        } else if (isSameVerse) {
            btnPlay.setIconResource(R.drawable.ic_play_arrow);
            btnPlay.setText("Resume Ayah");
        } else {
            btnPlay.setIconResource(R.drawable.ic_play_arrow);
            btnPlay.setText("Play Ayah");
        }

        btnPlay.setOnClickListener(v -> {
            dialog.dismiss();
            if (isSameVerse && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
                PlaybackBarController.sendPlaybackAction(
                        activity, PlaybackService.ACTION_PAUSE, surahId, verse.verseNumber, surahTransliteration);
            } else if (isSameVerse) {
                PlaybackBarController.sendPlaybackAction(
                        activity, PlaybackService.ACTION_RESUME, surahId, verse.verseNumber, surahTransliteration);
            } else {
                PlaybackBarController.sendPlaybackAction(
                        activity, PlaybackService.ACTION_PLAY_SINGLE, surahId, verse.verseNumber, surahTransliteration);
            }
        });

        btnPlayOnwards.setText("From Ayah " + verse.verseNumber);
        btnPlayOnwards.setOnClickListener(v -> {
            dialog.dismiss();
            PlaybackBarController.sendPlaybackAction(
                    activity, PlaybackService.ACTION_PLAY_SURAH, surahId, verse.verseNumber, surahTransliteration);
        });

        String translationText = verse.getTranslation(userSettings.getTranslation());
        btnCopy.setOnClickListener(v -> {
            dialog.dismiss();
            ClipboardManager clipboard =
                    (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText(
                    "Ayah " + verse.surahNumber + ":" + verse.verseNumber,
                    verse.arabic + "\n\n" + translationText + "\n(" + verse.surahNumber + ":" + verse.verseNumber + ")"
            );
            if (clipboard != null) {
                clipboard.setPrimaryClip(clip);
            }
            Toast.makeText(activity, activity.getString(R.string.verse_copied), Toast.LENGTH_SHORT).show();
        });

        btnMorphology.setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(activity, MorphologyActivity.class);
            intent.putExtra(MorphologyActivity.EXTRA_SURAH, verse.surahNumber);
            intent.putExtra(MorphologyActivity.EXTRA_VERSE, verse.verseNumber);
            activity.startActivity(intent);
        });

        btnTafsir.setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(activity, TafsirActivity.class);
            intent.putExtra(TafsirActivity.EXTRA_SURAH, verse.surahNumber);
            intent.putExtra(TafsirActivity.EXTRA_VERSE, verse.verseNumber);
            intent.putExtra(TafsirActivity.EXTRA_GLOBAL_ID, verse.id);
            activity.startActivity(intent);
        });

        FavoritesRepository favRepo = new FavoritesRepository(activity);
        FavoriteVerse existingFav = favRepo.getFavorite(verse.surahNumber, verse.verseNumber);
        if (existingFav != null) {
            btnBookmark.setText(R.string.edit_note);
            btnBookmark.setIconResource(R.drawable.ic_favorite);
        }

        btnBookmark.setOnClickListener(v -> {
            dialog.dismiss();
            showFavoriteNoteDialog(verse, surahTransliteration, favRepo, existingFav);
        });

        btnAllTrans.setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(activity, SingleVerseAllTranslationsActivity.class);
            intent.putExtra(SingleVerseAllTranslationsActivity.EXTRA_SURAH, verse.surahNumber);
            intent.putExtra(SingleVerseAllTranslationsActivity.EXTRA_VERSE, verse.verseNumber);
            activity.startActivity(intent);
        });

        btnShareToggle.setOnClickListener(v -> layoutShare.setVisibility(
                layoutShare.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));

        String reference = "Surah " + verse.surahNumber + " (" + surahTransliteration + "), Ayah " + verse.verseNumber;

        btnShareText.setOnClickListener(v -> {
            dialog.dismiss();
            StringBuilder sb = new StringBuilder();
            if (swRef.isChecked()) sb.append(reference).append("\n\n");
            if (swArabic.isChecked()) sb.append(verse.arabic).append("\n\n");
            if (swTrans.isChecked()) sb.append(translationText);
            Intent sendIntent = new Intent(Intent.ACTION_SEND);
            sendIntent.setType("text/plain");
            sendIntent.putExtra(Intent.EXTRA_TEXT, sb.toString().trim());
            activity.startActivity(Intent.createChooser(sendIntent, activity.getString(R.string.share_verse)));
        });

        btnShareImage.setOnClickListener(v -> {
            dialog.dismiss();
            Intent previewIntent = new Intent(activity, VerseSharePreviewActivity.class);
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_REFERENCE, reference);
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_ARABIC, verse.arabic);
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_TRANSLATION, translationText);
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_INCLUDE_REF, swRef.isChecked());
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_INCLUDE_ARABIC, swArabic.isChecked());
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_INCLUDE_TRANS, swTrans.isChecked());
            activity.startActivity(previewIntent);
        });

        dialog.show();
    }

    private void showFavoriteNoteDialog(
            @NonNull Verse verse,
            @NonNull String surahTransliteration,
            @NonNull FavoritesRepository favRepo,
            @Nullable FavoriteVerse existing) {
        View dialogView = activity.getLayoutInflater().inflate(R.layout.dialog_text_input, null);
        TextInputLayout inputLayout = dialogView.findViewById(R.id.textInputLayout);
        TextInputEditText input = dialogView.findViewById(R.id.editText);
        inputLayout.setHint(R.string.note_hint);
        if (existing != null) {
            input.setText(existing.note);
            if (input.getText() != null) {
                input.setSelection(input.getText().length());
            }
        }

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                .setTitle(existing != null ? R.string.edit_note : R.string.add_note)
                .setView(dialogView)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String note = input.getText() != null ? input.getText().toString().trim() : "";
                    String trans = verse.getTranslation(userSettings.getTranslation());
                    favRepo.saveFavorite(new FavoriteVerse(
                            verse.surahNumber,
                            surahTransliteration,
                            verse.verseNumber,
                            verse.arabic,
                            trans,
                            note,
                            System.currentTimeMillis()));
                    Toast.makeText(activity, R.string.favorite_saved, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null);

        if (existing != null) {
            builder.setNeutralButton(R.string.remove_favorite, (d, w) -> {
                favRepo.removeFavorite(verse.surahNumber, verse.verseNumber);
                Toast.makeText(activity, R.string.favorite_removed, Toast.LENGTH_SHORT).show();
            });
        }
        builder.show();
    }

    public void dismiss() {
        if (activeSheet != null && activeSheet.isShowing()) {
            activeSheet.dismiss();
        }
    }
}
