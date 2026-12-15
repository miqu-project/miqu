package com.miqu.android.recitation.ui.surah;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.audio.PlaybackService;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.BottomSheetSurahOptionsBinding;
import com.miqu.android.recitation.databinding.FragmentSurahListBinding;
import com.miqu.android.recitation.databinding.HeaderSurahListBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.ui.reader.ReaderActivity;
import com.miqu.android.recitation.ui.reader.TafsirActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class SurahListFragment extends Fragment {

    private FragmentSurahListBinding binding;
    private HeaderSurahListBinding headerBinding;
    private SurahRepository surahRepository;
    private UserSettings userSettings;
    private SurahAdapter adapter;
    private List<Surah> allSurahs = Collections.emptyList();

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentSurahListBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        surahRepository = new SurahRepository(requireContext());
        userSettings = new UserSettings(requireContext());
        allSurahs = surahRepository.getSurahs();

        adapter = new SurahAdapter(
                surah -> openSurah(surah),
                surah -> showSurahOptions(surah)
        );

        binding.recyclerViewSurahs.setLayoutManager(new LinearLayoutManager(requireContext()));

        headerBinding = HeaderSurahListBinding.inflate(
                getLayoutInflater(), binding.recyclerViewSurahs, false);
        RecyclerView.Adapter<RecyclerView.ViewHolder> headerAdapter =
                new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                    @NonNull
                    @Override
                    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                        return new RecyclerView.ViewHolder(headerBinding.getRoot()) {};
                    }

                    @Override
                    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {}

                    @Override
                    public int getItemCount() {
                        return 1;
                    }
                };

        binding.recyclerViewSurahs.setAdapter(new ConcatAdapter(headerAdapter, adapter));
        adapter.submitList(allSurahs);
        headerBinding.textSurahCount.setText(String.valueOf(allSurahs.size()));

        headerBinding.chipGroupFilter.setOnCheckedStateChangeListener((group, checkedIds) -> filterSurahs());
    }

    private void openSurah(Surah surah) {
        Intent intent = new Intent(requireContext(), ReaderActivity.class);
        intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, surah.id);
        intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, surah.name);
        intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, surah.transliteration);
        intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, surah.totalVerses);
        startActivity(intent);
    }

    private void showSurahOptions(Surah surah) {
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        BottomSheetSurahOptionsBinding sheetBinding =
                BottomSheetSurahOptionsBinding.inflate(getLayoutInflater());
        dialog.setContentView(sheetBinding.getRoot());

        sheetBinding.textSheetSurahNumber.setText(String.valueOf(surah.id));
        sheetBinding.textSheetSurahTitle.setText(surah.transliteration);
        String typeLabel = "meccan".equalsIgnoreCase(surah.type) ? "Meccan" : "Medinan";
        String subtitle = (surah.english != null && !surah.english.isEmpty() ? surah.english + " • " : "")
                + typeLabel + " • " + surah.totalVerses + " Verses";
        sheetBinding.textSheetSurahSubtitle.setText(subtitle);
        sheetBinding.textSheetSurahArabic.setText(surah.name);

        sheetBinding.actionPlaySurah.setOnClickListener(v -> {
            dialog.dismiss();
            Intent playIntent = new Intent(requireContext(), PlaybackService.class);
            playIntent.setAction(PlaybackService.ACTION_PLAY_SURAH);
            playIntent.putExtra(PlaybackService.EXTRA_SURAH_ID, surah.id);
            playIntent.putExtra(PlaybackService.EXTRA_VERSE_NUMBER, 1);
            playIntent.putExtra(PlaybackService.EXTRA_SURAH_NAME, surah.transliteration);
            ContextCompat.startForegroundService(requireContext(), playIntent);
            Intent playerIntent = new Intent(requireContext(), com.miqu.android.recitation.ui.player.PlayerActivity.class);
            playerIntent.putExtra(com.miqu.android.recitation.ui.player.PlayerActivity.EXTRA_SURAH_ID, surah.id);
            playerIntent.putExtra(com.miqu.android.recitation.ui.player.PlayerActivity.EXTRA_VERSE_NUMBER, 1);
            startActivity(playerIntent);
        });

        sheetBinding.actionOpenReader.setOnClickListener(v -> {
            dialog.dismiss();
            openSurah(surah);
        });

        sheetBinding.actionOpenTafsir.setOnClickListener(v -> {
            dialog.dismiss();
            Intent tafsirIntent = new Intent(requireContext(), TafsirActivity.class);
            tafsirIntent.putExtra(TafsirActivity.EXTRA_SURAH, surah.id);
            tafsirIntent.putExtra(TafsirActivity.EXTRA_VERSE, 1);
            startActivity(tafsirIntent);
        });

        dialog.show();
    }

    private final BroadcastReceiver playbackReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (PlaybackService.ACTION_STATE_CHANGED.equals(intent.getAction()) && binding != null) {
                updateContinueCards();
            }
        }
    };

    @Override
    public void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(PlaybackService.ACTION_STATE_CHANGED);
        ContextCompat.registerReceiver(
                requireContext(), playbackReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onStop() {
        super.onStop();
        try {
            requireContext().unregisterReceiver(playbackReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (headerBinding != null) {
            updateContinueCards();
        }
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden && headerBinding != null) {
            updateContinueCards();
        }
    }

    private void updateContinueCards() {
        if (headerBinding == null) return;
        boolean showRead = userSettings.hasLastRead();
        boolean isServiceActive = PlaybackService.sSurahId > 0
                && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering || PlaybackService.sVerseNumber > 0);
        boolean showPlay = isServiceActive || userSettings.hasLastPlayed();

        if (!showRead && !showPlay) {
            headerBinding.layoutContinueRow.setVisibility(View.GONE);
            return;
        }
        headerBinding.layoutContinueRow.setVisibility(View.VISIBLE);
        headerBinding.spaceContinueGap.setVisibility((showRead && showPlay) ? View.VISIBLE : View.GONE);

        if (showRead) {
            int surahId = userSettings.getLastReadSurah();
            int verseNum = userSettings.getLastReadVerse();
            String surahName = userSettings.getLastReadSurahName();
            headerBinding.textContinueReadingSubtitle.setText(surahName + " • Ayah " + verseNum);
            headerBinding.cardContinueReading.setVisibility(View.VISIBLE);
            headerBinding.cardContinueReading.setOnClickListener(v -> {
                Surah surah = surahRepository.getSurahById(surahId);
                Intent intent = new Intent(requireContext(), ReaderActivity.class);
                intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, surahId);
                intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, verseNum);
                if (surah != null) {
                    intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, surah.name);
                    intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, surah.transliteration);
                    intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, surah.totalVerses);
                }
                startActivity(intent);
            });
        } else {
            headerBinding.cardContinueReading.setVisibility(View.GONE);
        }

        if (showPlay) {
            int playSurah = isServiceActive ? PlaybackService.sSurahId : userSettings.getLastPlayedSurah();
            int playVerse = isServiceActive
                    ? Math.max(1, PlaybackService.sVerseNumber)
                    : userSettings.getLastPlayedVerse();
            String playName = isServiceActive && PlaybackService.sSurahName != null
                    && !PlaybackService.sSurahName.isEmpty()
                    ? PlaybackService.sSurahName
                    : userSettings.getLastPlayedSurahName();

            String title;
            if (isServiceActive && PlaybackService.sIsBuffering) {
                title = "Buffering...";
            } else if (isServiceActive && PlaybackService.sIsPlaying) {
                title = "Now Playing";
            } else {
                title = "Continue Playing";
            }
            headerBinding.textContinuePlayingTitle.setText(title);
            headerBinding.textContinuePlayingSubtitle.setText(playName + " • Ayah " + playVerse);
            headerBinding.iconContinuePlaying.setImageResource(
                    (isServiceActive && PlaybackService.sIsPlaying)
                            ? com.miqu.android.recitation.R.drawable.ic_pause
                            : com.miqu.android.recitation.R.drawable.ic_play_arrow);
            headerBinding.cardContinuePlaying.setVisibility(View.VISIBLE);
            headerBinding.cardContinuePlaying.setOnClickListener(v -> {
                Intent playerIntent = new Intent(requireContext(),
                        com.miqu.android.recitation.ui.player.PlayerActivity.class);
                playerIntent.putExtra(
                        com.miqu.android.recitation.ui.player.PlayerActivity.EXTRA_SURAH_ID, playSurah);
                playerIntent.putExtra(
                        com.miqu.android.recitation.ui.player.PlayerActivity.EXTRA_VERSE_NUMBER, playVerse);
                startActivity(playerIntent);
            });
        } else {
            headerBinding.cardContinuePlaying.setVisibility(View.GONE);
        }
    }

    private void filterSurahs() {
        if (headerBinding == null) return;
        int checkedChipId = headerBinding.chipGroupFilter.getCheckedChipId();
        List<Surah> filtered = new ArrayList<>();
        for (Surah surah : allSurahs) {
            if (checkedChipId == R.id.chipMeccan) {
                if ("meccan".equalsIgnoreCase(surah.type)) filtered.add(surah);
            } else if (checkedChipId == R.id.chipMedinan) {
                if ("medinan".equalsIgnoreCase(surah.type)) filtered.add(surah);
            } else {
                filtered.add(surah);
            }
        }
        adapter.submitList(filtered);
        headerBinding.textSurahCount.setText(String.valueOf(filtered.size()));
        binding.textEmptyContainer.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        headerBinding = null;
        binding = null;
    }
}
