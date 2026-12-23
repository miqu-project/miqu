package com.miqu.android.recitation.ui.learn;

import android.content.Context;
import android.content.Intent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.audio.SabaqYaadEngine;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.ui.player.PlayerActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class MemoriseBottomSheet {

    private MemoriseBottomSheet() {}

    public static void show(@NonNull Context context) {
        SurahRepository surahRepo = new SurahRepository(context);
        List<Surah> allSurahs = surahRepo.getSurahs();
        if (allSurahs.isEmpty()) {
            Toast.makeText(context, "No surahs available", Toast.LENGTH_SHORT).show();
            return;
        }

        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View sheetView = LayoutInflater.from(context).inflate(R.layout.bottom_sheet_memorise, null);

        MaterialCardView cardFromSurah = sheetView.findViewById(R.id.cardFromSurah);
        MaterialCardView cardToSurah = sheetView.findViewById(R.id.cardToSurah);
        TextView textFromSurah = sheetView.findViewById(R.id.textFromSurah);
        TextView textToSurah = sheetView.findViewById(R.id.textToSurah);
        TextInputEditText editStartVerse = sheetView.findViewById(R.id.editStartVerse);
        TextInputEditText editEndVerse = sheetView.findViewById(R.id.editEndVerse);
        TextView textRangeSummary = sheetView.findViewById(R.id.textRangeSummary);

        MaterialSwitch switchInteractive = sheetView.findViewById(R.id.switchInteractive);
        TextView textInteractiveTitle = sheetView.findViewById(R.id.textInteractiveTitle);
        TextView textInteractiveDesc = sheetView.findViewById(R.id.textInteractiveDesc);
        MaterialButton btnStart = sheetView.findViewById(R.id.btnStartMemorise);

        final Surah[] selected = {allSurahs.get(0), allSurahs.get(0)};
        final boolean[] suppressWatcher = {false};

        Runnable updateSummary = () -> {
            Surah from = selected[0];
            Surah to = selected[1];
            textFromSurah.setText(from.id + ". " + from.transliteration);
            textToSurah.setText(to.id + ". " + to.transliteration);

            int startV = parseVerse(editStartVerse, 1);
            int endV = parseVerse(editEndVerse, to.totalVerses);
            int clampedStart = Math.max(1, Math.min(from.totalVerses, startV));
            int clampedEnd = Math.max(1, Math.min(to.totalVerses, endV));
            if (from.id == to.id && clampedEnd < clampedStart) {
                clampedEnd = clampedStart;
            }
            int surahCount = Math.abs(to.id - from.id) + 1;
            int verseCount = SabaqYaadEngine.countVersesInRange(from.id, clampedStart, to.id, clampedEnd);
            int blocks = (verseCount + SabaqYaadEngine.DEFAULT_BLOCK_SIZE - 1) / SabaqYaadEngine.DEFAULT_BLOCK_SIZE;
            String surahLabel = surahCount == 1 ? "1 Surah" : (surahCount + " Surahs");
            String verseLabel = verseCount == 1 ? "1 verse" : (verseCount + " verses");
            String blockLabel = blocks == 1 ? "1 block" : (blocks + " blocks (max 15/block)");
            textRangeSummary.setText(surahLabel + " • " + verseLabel + " • " + blockLabel);
        };

        Runnable applyDefaultVerses = () -> {
            suppressWatcher[0] = true;
            editStartVerse.setText("1");
            editEndVerse.setText(String.valueOf(selected[1].totalVerses));
            suppressWatcher[0] = false;
            updateSummary.run();
        };

        applyDefaultVerses.run();

        TextWatcher verseWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!suppressWatcher[0]) {
                    updateSummary.run();
                }
            }

            @Override
            public void afterTextChanged(Editable s) {}
        };
        editStartVerse.addTextChangedListener(verseWatcher);
        editEndVerse.addTextChangedListener(verseWatcher);

        cardFromSurah.setOnClickListener(v -> showSurahPicker(
                context,
                allSurahs,
                selected[0].id,
                "Select starting Surah",
                chosen -> {
                    selected[0] = chosen;
                    if (selected[1].id < chosen.id) {
                        selected[1] = chosen;
                    }
                    applyDefaultVerses.run();
                }));

        cardToSurah.setOnClickListener(v -> showSurahPicker(
                context,
                allSurahs,
                selected[1].id,
                "Select ending Surah",
                chosen -> {
                    if (chosen.id < selected[0].id) {
                        selected[0] = chosen;
                    }
                    selected[1] = chosen;
                    applyDefaultVerses.run();
                }));

        Runnable updateInteractiveLabels = () -> {
            boolean interactive = switchInteractive.isChecked();
            textInteractiveTitle.setText(interactive ? "Interactive pause" : "Non-interactive (Auto)");
            textInteractiveDesc.setText(interactive
                    ? "Wait same duration silently for you to recite"
                    : "Same 3× cumulative flow with no silent pause");
            btnStart.setText(interactive ? "Start Sabaq Yaad" : "Start Sabaq Yaad (Auto)");
        };
        updateInteractiveLabels.run();
        switchInteractive.setOnCheckedChangeListener((buttonView, isChecked) -> updateInteractiveLabels.run());

        btnStart.setOnClickListener(v -> {
            Surah from = selected[0];
            Surah to = selected[1];
            int startV = parseVerse(editStartVerse, -1);
            int endV = parseVerse(editEndVerse, -1);
            if (startV < 1 || startV > from.totalVerses) {
                Toast.makeText(context,
                        "Start Ayah must be between 1 and " + from.totalVerses,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (endV < 1 || endV > to.totalVerses) {
                Toast.makeText(context,
                        "End Ayah must be between 1 and " + to.totalVerses,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (from.id == to.id && endV < startV) {
                Toast.makeText(context,
                        "End Ayah must be greater than or equal to Start Ayah",
                        Toast.LENGTH_SHORT).show();
                return;
            }

            boolean interactive = switchInteractive.isChecked();
            dialog.dismiss();

            Intent intent = new Intent(context, PlayerActivity.class);
            intent.putExtra(PlayerActivity.EXTRA_SURAH_ID, from.id);
            intent.putExtra(PlayerActivity.EXTRA_VERSE_NUMBER, startV);
            intent.putExtra(PlayerActivity.EXTRA_MEMORISE_MODE, true);
            intent.putExtra(PlayerActivity.EXTRA_MEM_START_SURAH, from.id);
            intent.putExtra(PlayerActivity.EXTRA_MEM_START_VERSE, startV);
            intent.putExtra(PlayerActivity.EXTRA_MEM_END_SURAH, to.id);
            intent.putExtra(PlayerActivity.EXTRA_MEM_END_VERSE, endV);
            intent.putExtra(PlayerActivity.EXTRA_MEM_INTERACTIVE, interactive);
            context.startActivity(intent);
        });

        dialog.setContentView(sheetView);
        dialog.getBehavior().setSkipCollapsed(true);
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.show();
    }

    private interface OnSurahPickedListener {
        void onPicked(Surah surah);
    }

    private static void showSurahPicker(
            Context context,
            List<Surah> allSurahs,
            int activeSurahId,
            String subtitleText,
            OnSurahPickedListener listener) {
        BottomSheetDialog picker = new BottomSheetDialog(context);
        View sheetView = LayoutInflater.from(context).inflate(R.layout.bottom_sheet_surah_playlist, null);

        TextView subtitleView = sheetView.findViewById(R.id.textPlaylistSubtitle);
        MaterialButton btnJumpCurrent = sheetView.findViewById(R.id.btnJumpCurrentSurah);
        TextInputEditText searchInput = sheetView.findViewById(R.id.editSearchSurah);
        RecyclerView recycler = sheetView.findViewById(R.id.recyclerSurahPlaylist);
        TextView emptyView = sheetView.findViewById(R.id.textEmptySurahSearch);

        subtitleView.setText(subtitleText);
        LinearLayoutManager layoutManager = new LinearLayoutManager(context);
        recycler.setLayoutManager(layoutManager);

        List<Surah> filtered = new ArrayList<>(allSurahs);
        int colorSurfaceLow = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainerLow, 0);
        int colorOutlineVariant = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, 0);
        int colorPrimaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimaryContainer, 0);
        int colorOnPrimaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimaryContainer, 0);
        int colorPrimary = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, 0);
        int colorOnPrimary = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimary, 0);
        int colorSecondaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSecondaryContainer, 0);
        int colorOnSecondaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSecondaryContainer, 0);
        int colorOnSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, 0);
        int colorOnSurfaceVariant = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0);

        RecyclerView.Adapter<RecyclerView.ViewHolder> adapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                View item = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_surah_playlist, parent, false);
                return new RecyclerView.ViewHolder(item) {};
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                Surah s = filtered.get(position);
                MaterialCardView cardRow = holder.itemView.findViewById(R.id.cardSurahRow);
                MaterialCardView cardNum = holder.itemView.findViewById(R.id.cardSurahNumber);
                TextView textNum = holder.itemView.findViewById(R.id.textSurahNumber);
                TextView textTranslit = holder.itemView.findViewById(R.id.textSurahTransliteration);
                View badgePlaying = holder.itemView.findViewById(R.id.badgePlaying);
                TextView textMeta = holder.itemView.findViewById(R.id.textSurahMeta);
                TextView textArabic = holder.itemView.findViewById(R.id.textSurahArabic);

                boolean active = s.id == activeSurahId;
                textNum.setText(String.valueOf(s.id));
                textTranslit.setText(s.transliteration);
                String meaning = (s.english != null && !s.english.isEmpty()) ? s.english : s.type;
                textMeta.setText(meaning + " • " + s.totalVerses + " Ayahs");
                textArabic.setText(s.name);
                badgePlaying.setVisibility(View.GONE);

                if (active) {
                    cardRow.setCardBackgroundColor(colorPrimaryContainer);
                    cardRow.setStrokeColor(colorPrimary);
                    cardNum.setCardBackgroundColor(colorPrimary);
                    textNum.setTextColor(colorOnPrimary);
                    textTranslit.setTextColor(colorOnPrimaryContainer);
                    textMeta.setTextColor(colorOnPrimaryContainer);
                    textArabic.setTextColor(colorOnPrimaryContainer);
                } else {
                    cardRow.setCardBackgroundColor(colorSurfaceLow);
                    cardRow.setStrokeColor(colorOutlineVariant);
                    cardNum.setCardBackgroundColor(colorSecondaryContainer);
                    textNum.setTextColor(colorOnSecondaryContainer);
                    textTranslit.setTextColor(colorOnSurface);
                    textMeta.setTextColor(colorOnSurfaceVariant);
                    textArabic.setTextColor(colorOnSurface);
                }

                cardRow.setOnClickListener(v -> {
                    picker.dismiss();
                    listener.onPicked(s);
                });
            }

            @Override
            public int getItemCount() {
                return filtered.size();
            }
        };
        recycler.setAdapter(adapter);

        int idx = findIndex(filtered, activeSurahId);
        if (idx >= 0) {
            layoutManager.scrollToPositionWithOffset(idx, 120);
        }

        btnJumpCurrent.setOnClickListener(v -> {
            if (searchInput.getText() != null && searchInput.getText().length() > 0) {
                searchInput.setText("");
            }
            int i = findIndex(filtered, activeSurahId);
            if (i >= 0) recycler.smoothScrollToPosition(i);
        });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
                filtered.clear();
                for (Surah item : allSurahs) {
                    if (q.isEmpty()
                            || String.valueOf(item.id).contains(q)
                            || item.transliteration.toLowerCase(Locale.ROOT).contains(q)
                            || (item.english != null && item.english.toLowerCase(Locale.ROOT).contains(q))
                            || item.name.contains(q)) {
                        filtered.add(item);
                    }
                }
                adapter.notifyDataSetChanged();
                emptyView.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        picker.setContentView(sheetView);
        picker.getBehavior().setSkipCollapsed(true);
        picker.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        picker.show();
    }

    private static int findIndex(List<Surah> list, int surahId) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == surahId) return i;
        }
        return -1;
    }

    private static int parseVerse(TextInputEditText editText, int fallback) {
        if (editText == null || editText.getText() == null) return fallback;
        String raw = editText.getText().toString().trim();
        if (raw.isEmpty()) return fallback;
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
