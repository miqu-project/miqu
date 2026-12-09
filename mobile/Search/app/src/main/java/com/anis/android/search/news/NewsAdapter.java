package com.anis.android.search.news;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.search.R;

import java.util.List;
import android.content.Intent;
import android.net.Uri;
import android.widget.ImageView;

import com.bumptech.glide.Glide;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.textview.MaterialTextView;

public class NewsAdapter extends RecyclerView.Adapter<NewsAdapter.NewsViewHolder> {
    private List<NewsArticle> articles;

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
        holder.titleTextView.setText(article.getTitle());
        if (article.getDescription().equals("null")) {
            holder.descriptionTextView.setText("Click to read further.");
        } else {
            holder.descriptionTextView.setText(article.getDescription());
        }



        if (article.getImageUrl() == null || article.getImageUrl().equals("null")) {
            // Hide the ImageView if imageUrl is "null"
            holder.backgroundImageView.setVisibility(View.GONE);
        } else {
            // Show the ImageView and load the image using Glide
            holder.backgroundImageView.setVisibility(View.VISIBLE);
            Glide.with(holder.itemView.getContext())
                    .load(article.getImageUrl())
                    .into(holder.backgroundImageView);
        }








        // Set click listener to open link in browser
        holder.itemView.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(article.getLink()));
            v.getContext().startActivity(intent);
        });
    }

    @Override
    public int getItemCount() {
        return articles.size();
    }

    public static class NewsViewHolder extends RecyclerView.ViewHolder {
        MaterialTextView titleTextView, descriptionTextView;
        ShapeableImageView backgroundImageView;

        public NewsViewHolder(@NonNull View itemView) {
            super(itemView);
            titleTextView = itemView.findViewById(R.id.titleTextView);
            descriptionTextView = itemView.findViewById(R.id.descriptionTextView);
            backgroundImageView = itemView.findViewById(R.id.backgroundImageView);
        }
    }

    public void addArticles(List<NewsArticle> newArticles) {
        articles.addAll(newArticles);
        notifyDataSetChanged();
    }

}
