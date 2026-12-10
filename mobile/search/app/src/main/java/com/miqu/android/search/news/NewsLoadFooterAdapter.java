package com.miqu.android.search.news;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.search.R;

/**
 * 0-or-1 item footer adapter showing a loading spinner while paginating the news feed.
 */
public class NewsLoadFooterAdapter extends RecyclerView.Adapter<NewsLoadFooterAdapter.FooterViewHolder> {

    private boolean isLoadingMore;

    public void setLoadingMore(boolean loadingMore) {
        if (this.isLoadingMore == loadingMore) {
            return;
        }
        this.isLoadingMore = loadingMore;
        if (loadingMore) {
            notifyItemInserted(0);
        } else {
            notifyItemRemoved(0);
        }
    }

    @NonNull
    @Override
    public FooterViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_news_footer, parent, false);
        return new FooterViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull FooterViewHolder holder, int position) {
        // Static spinner layout
    }

    @Override
    public int getItemCount() {
        return isLoadingMore ? 1 : 0;
    }

    static final class FooterViewHolder extends RecyclerView.ViewHolder {
        FooterViewHolder(@NonNull View itemView) {
            super(itemView);
        }
    }
}
