package com.miqu.android.gallery.storage;

import android.content.Context;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.android.material.card.MaterialCardView;
import com.miqu.android.gallery.R;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * RecyclerView adapter for displaying MediaStore items with size, app source, selection, and metadata trigger.
 */
public class StorageManagerAdapter extends ListAdapter<StorageMediaItem, StorageManagerAdapter.ViewHolder> {

    public interface Listener {
        void onItemClick(StorageMediaItem item, int position);
        void onItemLongClick(StorageMediaItem item, int position);
        void onInspectMetadata(StorageMediaItem item);
    }

    private final Listener listener;
    private final Set<Long> selectedIds = new HashSet<>();

    private static final DiffUtil.ItemCallback<StorageMediaItem> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<StorageMediaItem>() {
                @Override
                public boolean areItemsTheSame(@NonNull StorageMediaItem oldItem, @NonNull StorageMediaItem newItem) {
                    return oldItem.id == newItem.id;
                }

                @Override
                public boolean areContentsTheSame(@NonNull StorageMediaItem oldItem, @NonNull StorageMediaItem newItem) {
                    return oldItem.sizeBytes == newItem.sizeBytes
                            && oldItem.dateModifiedSeconds == newItem.dateModifiedSeconds
                            && oldItem.displayName.equals(newItem.displayName);
                }
            };

    public StorageManagerAdapter(Listener listener) {
        super(DIFF_CALLBACK);
        this.listener = listener;
        setHasStableIds(true);
    }

    @Override
    public long getItemId(int position) {
        return getItem(position).id;
    }

    public boolean isSelectionMode() {
        return !selectedIds.isEmpty();
    }

    public void toggleSelection(long id) {
        if (!selectedIds.remove(id)) {
            selectedIds.add(id);
        }
        notifyDataSetChanged();
    }

    public void selectAllCurrent() {
        for (StorageMediaItem item : getCurrentList()) {
            selectedIds.add(item.id);
        }
        notifyDataSetChanged();
    }

    public void clearSelection() {
        if (selectedIds.isEmpty()) return;
        selectedIds.clear();
        notifyDataSetChanged();
    }

    public int getSelectedCount() {
        return selectedIds.size();
    }

    public long getSelectedBytes() {
        long total = 0L;
        for (StorageMediaItem item : getCurrentList()) {
            if (selectedIds.contains(item.id)) {
                total += item.sizeBytes;
            }
        }
        return total;
    }

    public List<StorageMediaItem> getSelectedItems() {
        List<StorageMediaItem> out = new ArrayList<>();
        for (StorageMediaItem item : getCurrentList()) {
            if (selectedIds.contains(item.id)) {
                out.add(item);
            }
        }
        return out;
    }

    public void retainVisibleSelections(List<StorageMediaItem> current) {
        if (selectedIds.isEmpty()) return;
        Set<Long> valid = new HashSet<>();
        for (StorageMediaItem item : current) {
            if (selectedIds.contains(item.id)) {
                valid.add(item.id);
            }
        }
        selectedIds.clear();
        selectedIds.addAll(valid);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_storage_file, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        StorageMediaItem item = getItem(position);
        Context context = holder.itemView.getContext();
        boolean selected = selectedIds.contains(item.id);

        holder.textName.setText(item.displayName.isEmpty() ? ("Media #" + item.id) : item.displayName);

        StringBuilder details = new StringBuilder(Formatter.formatFileSize(context, item.sizeBytes));
        if (item.width > 0 && item.height > 0) {
            details.append(" • ").append(item.width).append("×").append(item.height);
        }
        if (!TextUtils.isEmpty(item.bucketName)) {
            details.append(" • ").append(item.bucketName);
        }
        holder.textDetails.setText(details.toString());

        holder.textSourceApp.setText("Source: " + item.ownerAppLabel);

        if (item.isVideo && item.durationMillis > 0) {
            holder.badgeDuration.setVisibility(View.VISIBLE);
            holder.badgeDuration.setText(StorageScanner.formatDuration(item.durationMillis));
        } else {
            holder.badgeDuration.setVisibility(View.GONE);
        }

        holder.checkOverlay.setVisibility(selected ? View.VISIBLE : View.GONE);
        int strokePx = selected ? Math.round(2 * context.getResources().getDisplayMetrics().density) : 0;
        holder.card.setStrokeWidth(strokePx);

        Glide.with(holder.thumb)
                .load(item.uri)
                .centerCrop()
                .override(200, 200)
                .into(holder.thumb);

        holder.card.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                listener.onItemClick(getItem(pos), pos);
            }
        });

        holder.card.setOnLongClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                listener.onItemLongClick(getItem(pos), pos);
                return true;
            }
            return false;
        });

        holder.btnInfo.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                listener.onInspectMetadata(getItem(pos));
            }
        });
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final ImageView thumb;
        final TextView badgeDuration;
        final ImageView checkOverlay;
        final TextView textName;
        final TextView textDetails;
        final TextView textSourceApp;
        final ImageButton btnInfo;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.itemCard);
            thumb = itemView.findViewById(R.id.thumb);
            badgeDuration = itemView.findViewById(R.id.badgeDuration);
            checkOverlay = itemView.findViewById(R.id.checkOverlay);
            textName = itemView.findViewById(R.id.textName);
            textDetails = itemView.findViewById(R.id.textDetails);
            textSourceApp = itemView.findViewById(R.id.textSourceApp);
            btnInfo = itemView.findViewById(R.id.btnInfo);
        }
    }
}
