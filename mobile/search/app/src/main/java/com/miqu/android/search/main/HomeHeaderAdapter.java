package com.miqu.android.search.main;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.search.R;

/**
 * Single-item header adapter for the home RecyclerView displaying quick tool
 * bookmark tiles and the "Top stories" section title.
 */
public class HomeHeaderAdapter extends RecyclerView.Adapter<HomeHeaderAdapter.HeaderViewHolder> {

    public interface Listener {
        void onAiChatClick();
        void onLensClick();
        void onTranslateClick();
        void onDefineClick();
        void onSettingsClick();
    }

    private final Listener listener;
    private boolean showNewsHeader;

    public HomeHeaderAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setShowNewsHeader(boolean show) {
        if (this.showNewsHeader != show) {
            this.showNewsHeader = show;
            notifyItemChanged(0);
        }
    }

    @NonNull
    @Override
    public HeaderViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_home_header, parent, false);
        return new HeaderViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull HeaderViewHolder holder, int position) {
        holder.aiChatCard.setOnClickListener(v -> listener.onAiChatClick());
        holder.lensCard.setOnClickListener(v -> listener.onLensClick());
        holder.translateCard.setOnClickListener(v -> listener.onTranslateClick());
        holder.defineCard.setOnClickListener(v -> listener.onDefineClick());
        holder.settingsCard.setOnClickListener(v -> listener.onSettingsClick());
        holder.newsHeader.setVisibility(showNewsHeader ? View.VISIBLE : View.GONE);
    }

    @Override
    public int getItemCount() {
        return 1;
    }

    static final class HeaderViewHolder extends RecyclerView.ViewHolder {
        final View aiChatCard;
        final View lensCard;
        final View translateCard;
        final View defineCard;
        final View settingsCard;
        final View newsHeader;

        HeaderViewHolder(@NonNull View itemView) {
            super(itemView);
            aiChatCard = itemView.findViewById(R.id.bookmark_ai_chat);
            lensCard = itemView.findViewById(R.id.bookmark_lens);
            translateCard = itemView.findViewById(R.id.bookmark_translate);
            defineCard = itemView.findViewById(R.id.bookmark_define);
            settingsCard = itemView.findViewById(R.id.bookmark_settings);
            newsHeader = itemView.findViewById(R.id.home_news_header);
        }
    }
}
