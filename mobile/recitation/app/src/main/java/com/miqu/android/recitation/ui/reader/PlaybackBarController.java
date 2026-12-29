package com.miqu.android.recitation.ui.reader;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.miqu.android.recitation.R;
import com.miqu.android.recitation.audio.PlaybackService;
import com.miqu.android.recitation.data.ReciterCatalogRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.LayoutPlaybackBarBinding;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.ui.player.PlayerActivity;
import com.miqu.android.recitation.util.QuranAudioPlayer;

/**
 * Shared controller for the floating mini playback bar used by both
 * {@link ReaderActivity} and {@link com.miqu.android.recitation.ui.more.MushafActivity}.
 */
public class PlaybackBarController {

    public interface ContextProvider {
        int getSurahId();
        int getFallbackVerseNumber();
        @NonNull String getSurahName();
    }

    private final Context context;
    private final LayoutPlaybackBarBinding binding;
    private final UserSettings userSettings;

    public PlaybackBarController(
            @NonNull Context context,
            @NonNull LayoutPlaybackBarBinding binding,
            @NonNull UserSettings userSettings) {
        this.context = context;
        this.binding = binding;
        this.userSettings = userSettings;
    }

    public static void sendPlaybackAction(
            @NonNull Context context,
            @NonNull String action,
            int targetSurah,
            int targetVerse,
            @Nullable String surahName) {
        Intent intent = new Intent(context, PlaybackService.class);
        intent.setAction(action);
        intent.putExtra(PlaybackService.EXTRA_SURAH_ID, targetSurah);
        intent.putExtra(PlaybackService.EXTRA_VERSE_NUMBER, targetVerse);
        if (surahName != null) {
            intent.putExtra(PlaybackService.EXTRA_SURAH_NAME, surahName);
        }
        if (PlaybackService.ACTION_PLAY_SURAH.equals(action)
                || PlaybackService.ACTION_PLAY_SINGLE.equals(action)
                || PlaybackService.ACTION_RESUME.equals(action)) {
            ContextCompat.startForegroundService(context, intent);
        } else {
            context.startService(intent);
        }
    }

    public void bindControls(@NonNull ContextProvider provider, @Nullable Runnable onClosed) {
        binding.cardPlaybackBar.setOnClickListener(v -> {
            Intent intent = new Intent(context, PlayerActivity.class);
            int activeSurah = PlaybackService.sSurahId > 0
                    ? PlaybackService.sSurahId
                    : provider.getSurahId();
            int activeVerse = PlaybackService.sVerseNumber > 0
                    ? PlaybackService.sVerseNumber
                    : Math.max(1, provider.getFallbackVerseNumber());
            intent.putExtra(PlayerActivity.EXTRA_SURAH_ID, activeSurah);
            intent.putExtra(PlayerActivity.EXTRA_VERSE_NUMBER, activeVerse);
            context.startActivity(intent);
        });

        binding.btnPlaybackPlayPause.setOnClickListener(v -> {
            int surahId = provider.getSurahId();
            String surahName = provider.getSurahName();
            if (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering) {
                sendPlaybackAction(context, PlaybackService.ACTION_PAUSE, surahId, PlaybackService.sVerseNumber, surahName);
            } else {
                sendPlaybackAction(context, PlaybackService.ACTION_RESUME, surahId, PlaybackService.sVerseNumber, surahName);
            }
        });

        binding.btnPlaybackNext.setOnClickListener(v ->
                sendPlaybackAction(context, PlaybackService.ACTION_NEXT,
                        provider.getSurahId(), PlaybackService.sVerseNumber, provider.getSurahName()));

        binding.btnPlaybackPrev.setOnClickListener(v ->
                sendPlaybackAction(context, PlaybackService.ACTION_PREV,
                        provider.getSurahId(), PlaybackService.sVerseNumber, provider.getSurahName()));

        binding.btnPlaybackClose.setOnClickListener(v -> {
            sendPlaybackAction(context, PlaybackService.ACTION_STOP,
                    provider.getSurahId(), PlaybackService.sVerseNumber, provider.getSurahName());
            hideImmediately();
            if (onClosed != null) {
                onClosed.run();
            }
        });
    }

    public void update(boolean anyActive, int fallbackSurahId, @Nullable String fallbackSurahName) {
        if (anyActive) {
            if (binding.cardPlaybackBar.getVisibility() != View.VISIBLE) {
                binding.cardPlaybackBar.animate().cancel();
                binding.cardPlaybackBar.setAlpha(0f);
                binding.cardPlaybackBar.setTranslationY(24f * context.getResources().getDisplayMetrics().density);
                binding.cardPlaybackBar.setVisibility(View.VISIBLE);
                binding.cardPlaybackBar.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(220)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }
            binding.btnPlaybackPlayPause.setIconResource(
                    PlaybackService.sIsPlaying ? R.drawable.ic_pause : R.drawable.ic_play_arrow);
            binding.progressPlaybackBuffering.setVisibility(
                    PlaybackService.sIsBuffering ? View.VISIBLE : View.GONE);
            updateLabels(PlaybackService.sVerseNumber, fallbackSurahId, fallbackSurahName);
        } else {
            binding.progressPlaybackBuffering.setVisibility(View.GONE);
            if (binding.cardPlaybackBar.getVisibility() == View.VISIBLE) {
                binding.cardPlaybackBar.animate().cancel();
                binding.cardPlaybackBar.animate()
                        .alpha(0f)
                        .translationY(16f * context.getResources().getDisplayMetrics().density)
                        .setDuration(160)
                        .withEndAction(() -> {
                            binding.cardPlaybackBar.setVisibility(View.GONE);
                            binding.cardPlaybackBar.setAlpha(1f);
                            binding.cardPlaybackBar.setTranslationY(0f);
                        })
                        .start();
            }
        }
    }

    private void updateLabels(int verseNumber, int fallbackSurahId, @Nullable String fallbackSurahName) {
        if (verseNumber > 0) {
            String activeSurahName = PlaybackService.sSurahName;
            if ((activeSurahName == null || activeSurahName.isEmpty())
                    && (PlaybackService.sSurahId == fallbackSurahId || PlaybackService.sSurahId <= 0)) {
                activeSurahName = fallbackSurahName;
            }
            if (activeSurahName != null && !activeSurahName.isEmpty()) {
                binding.textPlaybackVerse.setText("Ayah " + verseNumber + " • " + activeSurahName);
            } else {
                int labelSurah = PlaybackService.sSurahId > 0 ? PlaybackService.sSurahId : fallbackSurahId;
                binding.textPlaybackVerse.setText("Ayah " + labelSurah + ":" + verseNumber);
            }
        }

        Reciter arabicReciter = ReciterCatalogRepository.findReciterById(
                context, userSettings.getReciterIdentifier());
        Reciter transReciter = ReciterCatalogRepository.findReciterById(
                context, userSettings.getTranslationReciterIdentifier());
        int mode = userSettings.getAudioRecitationMode();

        String label;
        if (PlaybackService.sIsBuffering) {
            label = "Buffering • " + arabicReciter.name;
        } else if (mode == QuranAudioPlayer.MODE_TRANSLATION_ONLY) {
            label = transReciter.name;
        } else if (mode == QuranAudioPlayer.MODE_BOTH) {
            label = PlaybackService.sIsTranslation
                    ? transReciter.name + " (Translation)"
                    : arabicReciter.name + " (Arabic)";
        } else {
            label = arabicReciter.name;
        }
        binding.textPlaybackReciter.setText(label);
    }

    public void hideImmediately() {
        binding.cardPlaybackBar.animate().cancel();
        binding.cardPlaybackBar.setVisibility(View.GONE);
        binding.cardPlaybackBar.setAlpha(1f);
        binding.cardPlaybackBar.setTranslationY(0f);
        binding.progressPlaybackBuffering.setVisibility(View.GONE);
    }

    public void applyBottomInset(int navBottomPx, int baseMarginPx) {
        ViewGroup.LayoutParams lp = binding.cardPlaybackBar.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            int targetBottom = navBottomPx + baseMarginPx;
            if (mlp.bottomMargin != targetBottom) {
                mlp.bottomMargin = targetBottom;
                binding.cardPlaybackBar.setLayoutParams(mlp);
            }
        }
    }

    public View getView() {
        return binding.cardPlaybackBar;
    }

    public boolean isVisible() {
        return binding.cardPlaybackBar.getVisibility() == View.VISIBLE;
    }
}
