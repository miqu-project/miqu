package com.miqu.android.recitation.ui.reader;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.data.TafsirRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.ItemTafsirPageBinding;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.util.FontHelper;

import java.util.List;

import io.noties.markwon.Markwon;

public class TafsirPagerAdapter extends RecyclerView.Adapter<TafsirPagerAdapter.TafsirPageViewHolder> {

    private final Context context;
    private final List<Verse> verses;
    private final TafsirRepository tafsirRepo;
    private final Markwon markwon;
    private final UserSettings userSettings;
    public String currentTafsirFile;

    public TafsirPagerAdapter(
            Context context,
            List<Verse> verses,
            TafsirRepository tafsirRepo,
            Markwon markwon,
            UserSettings userSettings,
            String currentTafsirFile) {
        this.context = context;
        this.verses = verses;
        this.tafsirRepo = tafsirRepo;
        this.markwon = markwon;
        this.userSettings = userSettings;
        this.currentTafsirFile = currentTafsirFile;
    }

    @NonNull
    @Override
    public TafsirPageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemTafsirPageBinding binding = ItemTafsirPageBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new TafsirPageViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull TafsirPageViewHolder holder, int position) {
        holder.bind(verses.get(position));
    }

    @Override
    public int getItemCount() {
        return verses.size();
    }

    public class TafsirPageViewHolder extends RecyclerView.ViewHolder {
        private final ItemTafsirPageBinding binding;

        public TafsirPageViewHolder(ItemTafsirPageBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(Verse verse) {
            binding.textVerseKey.setText("Ayah " + verse.surahNumber + ":" + verse.verseNumber);
            binding.textArabicVerse.setText(verse.arabic);
            binding.textArabicVerse.setTypeface(FontHelper.getArabicTypeface(context));

            String translationLang = userSettings.getTranslation();
            binding.textTranslation.setText(verse.getTranslation(translationLang));

            final String bookFile = currentTafsirFile;
            binding.progressBar.setVisibility(View.VISIBLE);
            binding.textTafsirContent.setText("Loading exegesis...");

            new Thread(() -> {
                String commentary = tafsirRepo.getTafsirForVerse(bookFile, verse.id);
                binding.getRoot().post(() -> {
                    if (bookFile.equals(currentTafsirFile)) {
                        binding.progressBar.setVisibility(View.GONE);
                        markwon.setMarkdown(binding.textTafsirContent, commentary);
                    }
                });
            }, "tafsir-page-loader-" + verse.id).start();
        }
    }
}
