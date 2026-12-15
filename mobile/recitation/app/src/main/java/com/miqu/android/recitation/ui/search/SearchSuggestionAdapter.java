package com.miqu.android.recitation.ui.search;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.R;
import com.miqu.android.recitation.databinding.ItemRootBinding;
import com.miqu.android.recitation.databinding.ItemSearchSuggestionBinding;
import com.miqu.android.recitation.databinding.ItemSurahBinding;
import com.miqu.android.recitation.model.SearchSuggestion;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.ui.lexicon.LexiconAdapter;
import com.miqu.android.recitation.ui.surah.SurahAdapter;

public class SearchSuggestionAdapter extends ListAdapter<SearchSuggestion, RecyclerView.ViewHolder> {

    private static final int VIEW_TYPE_SUGGESTION = 0;
    private static final int VIEW_TYPE_SURAH = 1;
    private static final int VIEW_TYPE_ROOT = 2;

    public interface OnItemClickListener {
        void onItemClick(SearchSuggestion item);
    }

    private final OnItemClickListener onItemClick;

    public SearchSuggestionAdapter(OnItemClickListener onItemClick) {
        super(DIFF_CALLBACK);
        this.onItemClick = onItemClick;
    }

    @Override
    public int getItemViewType(int position) {
        SearchSuggestion item = getItem(position);
        if (item instanceof SearchSuggestion.SurahItem) {
            return VIEW_TYPE_SURAH;
        }
        if (item instanceof SearchSuggestion.RootItem) {
            return VIEW_TYPE_ROOT;
        }
        return VIEW_TYPE_SUGGESTION;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == VIEW_TYPE_SURAH) {
            ItemSurahBinding surahBinding = ItemSurahBinding.inflate(inflater, parent, false);
            return new SurahSuggestionViewHolder(surahBinding);
        }
        if (viewType == VIEW_TYPE_ROOT) {
            ItemRootBinding rootBinding = ItemRootBinding.inflate(inflater, parent, false);
            return new RootSuggestionViewHolder(rootBinding);
        }
        ItemSearchSuggestionBinding binding = ItemSearchSuggestionBinding.inflate(inflater, parent, false);
        return new SuggestionViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        SearchSuggestion item = getItem(position);
        if (holder instanceof SurahSuggestionViewHolder) {
            ((SurahSuggestionViewHolder) holder).bind((SearchSuggestion.SurahItem) item);
        } else if (holder instanceof RootSuggestionViewHolder) {
            ((RootSuggestionViewHolder) holder).bind((SearchSuggestion.RootItem) item);
        } else if (holder instanceof SuggestionViewHolder) {
            ((SuggestionViewHolder) holder).bind(item);
        }
    }

    public class SurahSuggestionViewHolder extends RecyclerView.ViewHolder {
        private final ItemSurahBinding binding;

        public SurahSuggestionViewHolder(ItemSurahBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(SearchSuggestion.SurahItem item) {
            SurahAdapter.bindSurahItem(binding, item.surah);
            binding.getRoot().setOnClickListener(v -> onItemClick.onItemClick(item));
        }
    }

    public class RootSuggestionViewHolder extends RecyclerView.ViewHolder {
        private final ItemRootBinding binding;

        public RootSuggestionViewHolder(ItemRootBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(SearchSuggestion.RootItem item) {
            LexiconAdapter.bindRootItem(binding, item.rootEntry);
            binding.getRoot().setOnClickListener(v -> onItemClick.onItemClick(item));
        }
    }

    public class SuggestionViewHolder extends RecyclerView.ViewHolder {
        private final ItemSearchSuggestionBinding binding;

        public SuggestionViewHolder(ItemSearchSuggestionBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(SearchSuggestion item) {
            binding.getRoot().setOnClickListener(v -> onItemClick.onItemClick(item));

            if (item instanceof SearchSuggestion.AyahJumpItem) {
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
