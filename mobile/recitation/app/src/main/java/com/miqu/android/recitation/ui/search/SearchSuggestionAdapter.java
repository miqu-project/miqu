package com.miqu.android.recitation.ui.search;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.R;
import com.miqu.android.recitation.databinding.ItemSearchSuggestionBinding;
import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.model.SearchSuggestion;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;

public class SearchSuggestionAdapter extends ListAdapter<SearchSuggestion, SearchSuggestionAdapter.SuggestionViewHolder> {

    public interface OnItemClickListener {
        void onItemClick(SearchSuggestion item);
    }

    private final OnItemClickListener onItemClick;

    public SearchSuggestionAdapter(OnItemClickListener onItemClick) {
        super(DIFF_CALLBACK);
        this.onItemClick = onItemClick;
    }

    @NonNull
    @Override
    public SuggestionViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemSearchSuggestionBinding binding = ItemSearchSuggestionBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new SuggestionViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull SuggestionViewHolder holder, int position) {
        holder.bind(getItem(position));
    }

    public class SuggestionViewHolder extends RecyclerView.ViewHolder {
        private final ItemSearchSuggestionBinding binding;

        public SuggestionViewHolder(ItemSearchSuggestionBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(SearchSuggestion item) {
            binding.getRoot().setOnClickListener(v -> onItemClick.onItemClick(item));

            if (item instanceof SearchSuggestion.SurahItem) {
                Surah s = ((SearchSuggestion.SurahItem) item).surah;
                binding.imageSuggestionIcon.setImageResource(R.drawable.ic_quran);
                binding.textSuggestionTitle.setText(s.id + ". " + s.transliteration + " (" + s.name + ")");
                binding.textSuggestionBadge.setText("Surah");
                String typeCap = s.type.isEmpty()
                        ? ""
                        : Character.toUpperCase(s.type.charAt(0)) + s.type.substring(1);
                String meaning = !s.english.isEmpty() ? " • " + s.english : "";
                binding.textSuggestionSubtitle.setText(typeCap + " • " + s.totalVerses + " Verses" + meaning);
            } else if (item instanceof SearchSuggestion.AyahJumpItem) {
                SearchSuggestion.AyahJumpItem jump = (SearchSuggestion.AyahJumpItem) item;
                binding.imageSuggestionIcon.setImageResource(R.drawable.ic_book);
                binding.textSuggestionTitle.setText(jump.surahName + " : " + jump.ayahNumber);
                binding.textSuggestionBadge.setText("Ayah Jump");
                binding.textSuggestionSubtitle.setText(
                        "Jump directly to Ayah " + jump.ayahNumber + " of " + jump.totalVerses + " in Surah #" + jump.surahId);
            } else if (item instanceof SearchSuggestion.VerseTextItem) {
                SearchSuggestion.VerseTextItem vt = (SearchSuggestion.VerseTextItem) item;
                Verse v = vt.verse;
                binding.imageSuggestionIcon.setImageResource(R.drawable.ic_book);
                binding.textSuggestionTitle.setText(vt.surahName + " : " + v.verseNumber);
                binding.textSuggestionBadge.setText(!vt.translationMarker.isEmpty() ? vt.translationMarker : "Verse");
                String markerPrefix = !vt.translationMarker.isEmpty() ? "[" + vt.translationMarker + "] " : "";
                String snippet = vt.matchedSnippet;
                if (snippet.isEmpty()) {
                    if (!v.english.isEmpty()) snippet = v.english;
                    else if (!v.englishY.isEmpty()) snippet = v.englishY;
                    else if (!v.bengali.isEmpty()) snippet = v.bengali;
                    else if (!v.urdu.isEmpty()) snippet = v.urdu;
                    else if (!v.indonesian.isEmpty()) snippet = v.indonesian;
                    else snippet = v.arabic;
                }
                binding.textSuggestionSubtitle.setText(markerPrefix + snippet);
            } else if (item instanceof SearchSuggestion.RootItem) {
                RootEntry r = ((SearchSuggestion.RootItem) item).rootEntry;
                binding.imageSuggestionIcon.setImageResource(R.drawable.ic_tree);
                binding.textSuggestionTitle.setText(r.root);
                binding.textSuggestionBadge.setText("Root");
                binding.textSuggestionSubtitle.setText(r.definition);
            }
        }
    }

    private static final DiffUtil.ItemCallback<SearchSuggestion> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<SearchSuggestion>() {
                @Override
                public boolean areItemsTheSame(@NonNull SearchSuggestion oldItem, @NonNull SearchSuggestion newItem) {
                    if (oldItem instanceof SearchSuggestion.SurahItem && newItem instanceof SearchSuggestion.SurahItem) {
                        return ((SearchSuggestion.SurahItem) oldItem).surah.id
                                == ((SearchSuggestion.SurahItem) newItem).surah.id;
                    }
                    if (oldItem instanceof SearchSuggestion.AyahJumpItem && newItem instanceof SearchSuggestion.AyahJumpItem) {
                        SearchSuggestion.AyahJumpItem o = (SearchSuggestion.AyahJumpItem) oldItem;
                        SearchSuggestion.AyahJumpItem n = (SearchSuggestion.AyahJumpItem) newItem;
                        return o.surahId == n.surahId && o.ayahNumber == n.ayahNumber;
                    }
                    if (oldItem instanceof SearchSuggestion.VerseTextItem && newItem instanceof SearchSuggestion.VerseTextItem) {
                        SearchSuggestion.VerseTextItem o = (SearchSuggestion.VerseTextItem) oldItem;
                        SearchSuggestion.VerseTextItem n = (SearchSuggestion.VerseTextItem) newItem;
                        return o.verse.id == n.verse.id && o.translationMarker.equals(n.translationMarker);
                    }
                    if (oldItem instanceof SearchSuggestion.RootItem && newItem instanceof SearchSuggestion.RootItem) {
                        return ((SearchSuggestion.RootItem) oldItem).rootEntry.root
                                .equals(((SearchSuggestion.RootItem) newItem).rootEntry.root);
                    }
                    return false;
                }

                @Override
                public boolean areContentsTheSame(@NonNull SearchSuggestion oldItem, @NonNull SearchSuggestion newItem) {
                    return areItemsTheSame(oldItem, newItem);
                }
            };
}
