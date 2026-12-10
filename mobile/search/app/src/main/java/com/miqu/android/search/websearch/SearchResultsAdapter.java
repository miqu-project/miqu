package com.miqu.android.search.websearch;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.search.R;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.textview.MaterialTextView;

import java.util.List;

public class SearchResultsAdapter extends RecyclerView.Adapter<SearchResultsAdapter.ViewHolder> {

    private final List<SearchResultItem> items;
    private final Context context;

    public SearchResultsAdapter(Context context, List<SearchResultItem> items) {
        this.context = context;
        this.items = items;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_search_result, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        SearchResultItem item = items.get(position);
        holder.titleTextView.setText(item.getTitle());
        holder.displayLinkTextView.setText(item.getDisplayLink());
        holder.snippetTextView.setText(item.getSnippet());
        holder.linkTextView.setText(item.getLink());

        // Load thumbnail with Glide, if available
        if (item.getThumbnail() != null && !item.getThumbnail().isEmpty()) {
            holder.imageView.setVisibility(View.VISIBLE);
            Glide.with(context)
                    .load(item.getThumbnail())
                    .apply(RequestOptions.bitmapTransform(new RoundedCorners(20)))
                    .into(holder.imageView);
        } else {
            holder.imageView.setVisibility(View.GONE);
        }

        holder.itemView.setOnClickListener(v -> {
            if (item.getLink() == null || item.getLink().isEmpty()) {
                return;
            }
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(item.getLink()));
                context.startActivity(intent);
            } catch (android.content.ActivityNotFoundException ignored) {
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        MaterialTextView titleTextView, displayLinkTextView, snippetTextView, linkTextView;
        ShapeableImageView imageView;

        ViewHolder(View itemView) {
            super(itemView);
            titleTextView = itemView.findViewById(R.id.resultTitleTextView);
            displayLinkTextView = itemView.findViewById(R.id.resultDisplayLinkTextView);
            snippetTextView = itemView.findViewById(R.id.resultSnippetTextView);
            linkTextView = itemView.findViewById(R.id.resultLinkTextView);
            imageView = itemView.findViewById(R.id.resultImageView);
        }
    }
}
