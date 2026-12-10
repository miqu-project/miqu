package com.miqu.android.search.news;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.textview.MaterialTextView;
import com.miqu.android.search.R;

import java.util.List;

public class NewsAdapter extends RecyclerView.Adapter<NewsAdapter.NewsViewHolder> {
    private final List<NewsArticle> articles;

    public NewsAdapter(List<NewsArticle> articles) {
        this.articles = articles;
    }

    @NonNull
    @Override
    public NewsViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_news_article, parent, false);
        return new NewsViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull NewsViewHolder holder, int position) {
        NewsArticle article = articles.get(position);
        holder.titleTextView.setText(article.getTitle() != null ? article.getTitle() : "");
        holder.sourceTextView.setText(
                article.getSource() != null && !article.getSource().isEmpty() ? article.getSource() : "News"
        );

        String description = article.getDescription();
        if (description == null || description.trim().isEmpty() || "null".equalsIgnoreCase(description.trim())) {
            holder.descriptionTextView.setText("Tap to read the full story.");
        } else {
            holder.descriptionTextView.setText(description);
        }

        String imageUrl = article.getImageUrl();
        if (imageUrl == null || imageUrl.trim().isEmpty() || "null".equalsIgnoreCase(imageUrl.trim())) {
            holder.backgroundImageView.setVisibility(View.GONE);
        } else {
            holder.backgroundImageView.setVisibility(View.VISIBLE);
            Glide.with(holder.itemView.getContext())
                    .load(imageUrl)
                    .into(holder.backgroundImageView);
        }

        holder.itemView.setOnClickListener(v -> {
            String link = article.getLink();
            if (link == null || link.trim().isEmpty()) {
                return;
            }
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
                v.getContext().startActivity(intent);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(v.getContext(), "No browser found to open article.", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    public int getItemCount() {
        return articles.size();
    }

    public static class NewsViewHolder extends RecyclerView.ViewHolder {
        final MaterialTextView titleTextView;
        final MaterialTextView descriptionTextView;
        final MaterialTextView sourceTextView;
        final ShapeableImageView backgroundImageView;

        public NewsViewHolder(@NonNull View itemView) {
            super(itemView);
            titleTextView = itemView.findViewById(R.id.titleTextView);
            descriptionTextView = itemView.findViewById(R.id.descriptionTextView);
            sourceTextView = itemView.findViewById(R.id.source);
            backgroundImageView = itemView.findViewById(R.id.backgroundImageView);
        }
    }

    public void addArticles(List<NewsArticle> newArticles) {
        int startPos = articles.size();
        articles.addAll(newArticles);
        notifyItemRangeInserted(startPos, newArticles.size());
    }

    public void setArticles(List<NewsArticle> newArticles) {
        articles.clear();
        articles.addAll(newArticles);
        notifyDataSetChanged();
    }
}
