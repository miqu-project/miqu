package com.miqu.android.gallery.galleryview;

import android.content.ContentUris;
import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public class GalleryViewAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private final List<GalleryListItem> itemList;
    private final Context context;
    private final int screenWidth;
    private final OnMediaClickListener listener;
    private static final Uri IMAGE_BASE = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    private static final Uri VIDEO_BASE = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;

    // --- FOR ACTION MODE ---
    private final SelectionModeListener selectionListener;

    // --- SELECTION TRACKING VARIABLES ---
    private final HashSet<Uri> selectedItems = new HashSet<>();
    public boolean isSelectionMode = false;
    public static final String PAYLOAD_SELECTION = "PAYLOAD_SELECTION";
    private final int themeColorBg;
    private final int themeColorFg;

    public GalleryViewAdapter(Context context, List<GalleryListItem> itemList, OnMediaClickListener listener, SelectionModeListener selectionListener) {
        this.context = context;
        this.itemList = itemList;
        this.listener = listener;
        this.selectionListener = selectionListener;
        this.screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        this.themeColorBg = getThemeColor(context, android.R.attr.colorBackground);
        this.themeColorFg = getThemeColor(context, android.R.attr.colorForeground);
        setHasStableIds(true);
    }

    // --- THE MAGIC URI BUILDER ---

    // OPTIMIZATION: Faster than ContentUris.withAppendedId
    public Uri getMediaUri(GalleryMediaItem item) {
        return item.getUri();
    }

    // --- SELECTION HELPER METHODS (OPTIMIZED) ---
    public void enterSelectionMode(Uri uri) {
        if (isSelectionMode) return;
        isSelectionMode = true;
        if(uri != null){
            selectedItems.add(uri);
        }
        notifyItemRangeChanged(0, itemList.size(), PAYLOAD_SELECTION);
        if (selectionListener != null) selectionListener.onSelectionChanged(selectedItems.size());
    }

    public void exitSelectionMode() {
        if (!isSelectionMode) return;

        isSelectionMode = false;
        selectedItems.clear();

        notifyItemRangeChanged(0, itemList.size(), PAYLOAD_SELECTION);

        if (selectionListener != null) selectionListener.onSelectionChanged(0);
    }
    // Add this anywhere in your GalleryViewAdapter class
    public void selectAll() {
        if (itemList == null || itemList.isEmpty()) return;

        isSelectionMode = true;
        selectedItems.clear(); // Clear first to avoid duplicates

        for (GalleryListItem item : itemList) {
            if (item.isMedia()) {
                selectedItems.add(getMediaUri(item.media));
            }
        }

        // Notify the adapter to update the checkboxes for all items
        notifyItemRangeChanged(0, itemList.size(), PAYLOAD_SELECTION);

        // Notify the Activity so the Action Mode title updates (e.g., "50 Selected")
        if (selectionListener != null) {
            selectionListener.onSelectionChanged(selectedItems.size());
        }
    }
    private void notifyParentHeader(int position) {
        boolean foundDate = false;
        boolean foundMonth = false;
        for (int i = position - 1; i >= 0; i--) {
            GalleryListItem item = itemList.get(i);
            if (!foundDate && item.type == GalleryListItem.TYPE_DATE) {
                notifyItemChanged(i, "SELECTION_STATE");
                foundDate = true;
            }
            if (!foundMonth && item.type == GalleryListItem.TYPE_MONTH) {
                notifyItemChanged(i, "SELECTION_STATE");
                foundMonth = true;
            }
            if (foundDate && foundMonth) break;
        }
    }

    public void toggleSelection(Uri uri, int position) {
        if (selectedItems.contains(uri)) {
            selectedItems.remove(uri);
            if (selectedItems.isEmpty()) {
                exitSelectionMode();
                return;
            }
        } else {
            selectedItems.add(uri);
        }

        notifyItemChanged(position, "SELECTION_STATE");
        notifyParentHeader(position);
        if (selectionListener != null) selectionListener.onSelectionChanged(selectedItems.size());
    }

    public void selectRange(int start, int end) {
        int min = Math.min(start, end);
        int max = Math.max(start, end);
        for (int i = min; i <= max; i++) {
            if (itemList.get(i).isMedia()) {
                selectedItems.add(getMediaUri(itemList.get(i).media));
            }
        }
        notifyItemRangeChanged(min, max - min + 1, "SELECTION_STATE");
        notifyParentHeader(min);
        notifyParentHeader(max);
        if (selectionListener != null) selectionListener.onSelectionChanged(selectedItems.size());
    }

    private boolean isHeaderFullySelected(int headerPosition) {
        GalleryListItem headerItem = itemList.get(headerPosition);
        boolean hasMedia = false;

        for (int i = headerPosition + 1; i < itemList.size(); i++) {
            GalleryListItem nextItem = itemList.get(i);

            if (headerItem.type == GalleryListItem.TYPE_MONTH) {
                if (nextItem.type == GalleryListItem.TYPE_MONTH) break;
            } else if (headerItem.type == GalleryListItem.TYPE_DATE) {
                if (nextItem.type == GalleryListItem.TYPE_MONTH || nextItem.type == GalleryListItem.TYPE_DATE) break;
            }

            if (nextItem.isMedia()) {
                hasMedia = true;
                if (!selectedItems.contains(getMediaUri(nextItem.media))) {
                    return false;
                }
            }
        }
        return hasMedia;
    }

    public void toggleHeaderSelection(int headerPosition) {
        GalleryListItem headerItem = itemList.get(headerPosition);
        if (headerItem.hideCheckButton) return;

        boolean isFullySelected = isHeaderFullySelected(headerPosition);
        List<Uri> urisToToggle = new ArrayList<>();
        List<Integer> positionsToNotify = new ArrayList<>();

        for (int i = headerPosition + 1; i < itemList.size(); i++) {
            GalleryListItem nextItem = itemList.get(i);
            if (headerItem.type == GalleryListItem.TYPE_MONTH) {
                if (nextItem.type == GalleryListItem.TYPE_MONTH) break;
            } else if (headerItem.type == GalleryListItem.TYPE_DATE) {
                if (nextItem.type == GalleryListItem.TYPE_MONTH || nextItem.type == GalleryListItem.TYPE_DATE) break;
            }

            if (nextItem.isMedia()) {
                urisToToggle.add(getMediaUri(nextItem.media));
                positionsToNotify.add(i);
            } else if (!isFullySelected) {
                positionsToNotify.add(i);
            }
        }

        if (urisToToggle.isEmpty()) return;

        if (!isSelectionMode) {
            isSelectionMode = true;
            notifyItemRangeChanged(0, itemList.size(), "SELECTION_STATE");
        }

        if (isFullySelected) {
            selectedItems.removeAll(urisToToggle);
            if (selectedItems.isEmpty()) {
                exitSelectionMode();
                return;
            }
        } else {
            selectedItems.addAll(urisToToggle);
        }

        for (int pos : positionsToNotify) {
            notifyItemChanged(pos, "SELECTION_STATE");
        }
        notifyItemChanged(headerPosition, "SELECTION_STATE");
        notifyParentHeader(headerPosition);

        if (selectionListener != null) selectionListener.onSelectionChanged(selectedItems.size());
    }

    public HashSet<Uri> getSelectedItems() {
        return selectedItems;
    }

    @Override
    public int getItemViewType(int position) {
        return itemList.get(position).type;
    }

    @Override
    public long getItemId(int position) {
        GalleryListItem item = itemList.get(position);
        // FIXED: Use primitive ID
        return item.isMedia() ? item.media.id : (item.title + item.type).hashCode();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(context);
        switch (viewType) {
            case GalleryListItem.TYPE_MEDIA:
                return new MediaViewHolder(inflater.inflate(R.layout.item_gallery_media, parent, false), listener, this);
            case GalleryListItem.TYPE_MONTH:
                return new HeaderViewHolder(inflater.inflate(R.layout.item_header_month, parent, false), this);
            case GalleryListItem.TYPE_DATE:
                return new HeaderViewHolder(inflater.inflate(R.layout.item_header_date, parent, false), this);
            default:
                return new HeaderViewHolder(inflater.inflate(R.layout.item_header_date, parent, false), this);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        GalleryListItem item = itemList.get(position);

        if (holder instanceof MediaViewHolder) {
            bindMedia((MediaViewHolder) holder, item, position);
        } else if (holder instanceof HeaderViewHolder) {
            bindHeader((HeaderViewHolder) holder, item, position);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty()) {
            for (Object p : payloads) {
                if (PAYLOAD_SELECTION.equals(p)) {
                    if (holder instanceof MediaViewHolder) {
                        updateMediaSelectionState((MediaViewHolder) holder, position);
                    } else if (holder instanceof HeaderViewHolder) {
                        updateHeaderSelectionState((HeaderViewHolder) holder, position);
                    }
                    return;
                }
            }
        }
        super.onBindViewHolder(holder, position, payloads);
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        if (holder instanceof MediaViewHolder) {
            Glide.with(((MediaViewHolder) holder).imageView)
                    .clear(((MediaViewHolder) holder).imageView);
        }
        super.onViewRecycled(holder);
    }

    private void updateMediaSelectionState(MediaViewHolder h, int position) {
        if (!isSelectionMode) {
            if (h.itemCheckBtn.getVisibility() != View.GONE) {
                h.itemCheckBtn.setVisibility(View.GONE);
            }
            if (h.isBoundSelected) {
                h.isBoundSelected = false;
                if (h.imageContainerCard.getRadius() != 0f) {
                    h.imageContainerCard.setRadius(0f);
                }
                if (h.imageContainerCard.getScaleX() != 1.0f) {
                    h.imageContainerCard.setScaleX(1.0f);
                    h.imageContainerCard.setScaleY(1.0f);
                }
                h.itemCheckBtn.setImageDrawable(null);
                h.itemCheckBtn.setBackgroundResource(R.drawable.bg_selection_not_selected);
            }
            return;
        }

        GalleryListItem item = itemList.get(position);
        boolean isSelected = selectedItems.contains(getMediaUri(item.media));

        if (h.itemCheckBtn.getVisibility() != View.VISIBLE) {
            h.itemCheckBtn.setVisibility(View.VISIBLE);
        }

        if (isSelected) {
            if (!h.isBoundSelected) {
                h.isBoundSelected = true;
                h.itemCheckBtn.setImageResource(R.drawable.ic_check);
                h.itemCheckBtn.setBackgroundResource(R.drawable.bg_selection_selected);
            }
            if (h.imageContainerCard.getRadius() != 30f) {
                h.imageContainerCard.setRadius(30f);
            }
            if (h.imageContainerCard.getScaleX() != 0.90f) {
                h.imageContainerCard.setScaleX(0.90f);
                h.imageContainerCard.setScaleY(0.90f);
            }
        } else {
            if (h.isBoundSelected || h.itemCheckBtn.getDrawable() != null) {
                h.isBoundSelected = false;
                h.itemCheckBtn.setImageDrawable(null);
                h.itemCheckBtn.setBackgroundResource(R.drawable.bg_selection_not_selected);
            }
            if (h.imageContainerCard.getRadius() != 0f) {
                h.imageContainerCard.setRadius(0f);
            }
            if (h.imageContainerCard.getScaleX() != 1.0f) {
                h.imageContainerCard.setScaleX(1.0f);
                h.imageContainerCard.setScaleY(1.0f);
            }
        }
    }

    private void bindMedia(MediaViewHolder h, GalleryListItem item, int position) {
        h.boundItem = item.media;
        int newWidth = item.targetWidth;
        int newHeight = item.targetHeight;

        // 1. Layout Stability - Fill span width inside the 1dp-margined card while keeping pre-calculated height
        if (h.lastHeight != newHeight) {
            ViewGroup.LayoutParams lp = h.imageView.getLayoutParams();
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = newHeight;
            h.imageView.setLayoutParams(lp);
            h.lastWidth = newWidth;
            h.lastHeight = newHeight;
        }

        // 2. Transition Mapping (skip string allocation when recycled with same mediaIndex)
        if (h.lastTransitionMediaIndex != item.mediaIndex) {
            h.lastTransitionMediaIndex = item.mediaIndex;
            ViewCompat.setTransitionName(h.imageView, "media_" + item.mediaIndex);
        }

        // 3. Pre-calculated URI (No object churn)
        Uri mediaUri = getMediaUri(item.media);

        // 4. THE LEAN GLIDE REQUEST (No Thumbnail)
        Glide.with(context)
                .load(mediaUri)
                .override(newWidth, newHeight)
                .centerCrop()
                .format(DecodeFormat.PREFER_RGB_565)
                // Caches the resized result. This is why the second scroll is instant.
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .placeholder(R.color.shimmer_placeholder)
                .error(R.drawable.ic_image_broken)
                .dontAnimate() // Essential for removing jitter during high-speed flings
                .into(h.imageView);

        // 5. Video Indicator Logic
        if (item.media.isVideo) {
            if (h.videoTag.getVisibility() != View.VISIBLE) {
                h.videoTag.setVisibility(View.VISIBLE);
            }
            if (h.durationText.getVisibility() != View.VISIBLE) {
                h.durationText.setVisibility(View.VISIBLE);
            }
            if (h.lastDurationMs != item.media.duration) {
                h.lastDurationMs = item.media.duration;
                h.durationText.setText(formatDuration(item.media.duration));
            }
        } else {
            if (h.videoTag.getVisibility() != View.GONE) {
                h.videoTag.setVisibility(View.GONE);
            }
        }

        updateMediaSelectionState(h, position);
    }

    private static int getThemeColor(Context context, int attr) {
        android.util.TypedValue typedValue = new android.util.TypedValue();
        android.content.res.TypedArray a = context.obtainStyledAttributes(typedValue.data, new int[]{attr});
        int color = a.getColor(0, 0);
        a.recycle();
        return color;
    }

    private void updateHeaderSelectionState(HeaderViewHolder h, int position) {
        GalleryListItem item = itemList.get(position);
        if (h.headerCheckBtn == null || item.hideCheckButton) return;

        boolean allSelected = isSelectionMode && isHeaderFullySelected(position);

        if (allSelected) {
            h.headerCheckBtn.setBackgroundResource(R.drawable.bg_selection_selected);
            h.headerCheckBtn.setColorFilter(themeColorBg);
        } else {
            h.headerCheckBtn.setBackgroundResource(R.drawable.bg_selection_not_selected);
            h.headerCheckBtn.setColorFilter(themeColorFg);
        }
    }

    private void bindHeader(HeaderViewHolder h, GalleryListItem item, int position) {
        h.bind(item.title);
        if (h.headerCheckBtn != null) {
            h.headerCheckBtn.setVisibility(item.hideCheckButton ? View.GONE : View.VISIBLE);
            if (!item.hideCheckButton) {
                updateHeaderSelectionState(h, position);
            }
        }
    }

    public DiffUtil.DiffResult calculateDiff(List<GalleryListItem> newList) {
        return DiffUtil.calculateDiff(new GalleryDiffCallback(new ArrayList<>(itemList), newList));
    }

    public void applyDiffResult(List<GalleryListItem> newList, DiffUtil.DiffResult diff) {
        itemList.clear();
        itemList.addAll(newList);
        diff.dispatchUpdatesTo(this);
    }

    public void updateList(List<GalleryListItem> newList) {
        if (itemList.isEmpty()) {
            if (!newList.isEmpty()) {
                itemList.addAll(newList);
                notifyItemRangeInserted(0, newList.size());
            }
            return;
        }
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(
                new GalleryDiffCallback(new ArrayList<>(itemList), newList)
        );

        itemList.clear();
        itemList.addAll(newList);

        diff.dispatchUpdatesTo(this);
    }

    public void updateListFast(List<GalleryListItem> newList) {
        itemList.clear();
        itemList.addAll(newList);
        notifyDataSetChanged();
    }

    public int getAdapterPositionForMediaIndex(int mediaIdx) {
        int count = -1;
        for (int i = 0; i < itemList.size(); i++) {
            if (itemList.get(i).isMedia()) {
                count++;
                if (count == mediaIdx) return i;
            }
        }
        return -1;
    }

    private final StringBuilder durationSb = new StringBuilder(8);

    private String formatDuration(long ms) {
        long totalSec = ms / 1000;
        long s = totalSec % 60;
        long m = (totalSec / 60) % 60;
        long h = totalSec / 3600;
        durationSb.setLength(0);
        if (h > 0) {
            durationSb.append(h).append(':');
            if (m < 10) durationSb.append('0');
            durationSb.append(m).append(':');
        } else {
            if (m < 10) durationSb.append('0');
            durationSb.append(m).append(':');
        }
        if (s < 10) durationSb.append('0');
        durationSb.append(s);
        return durationSb.toString();
    }

    @Override
    public int getItemCount() {
        return itemList.size();
    }

    public List<GalleryListItem> getItemList() {
        return itemList;
    }

    // --- VIEW HOLDERS ---

    public static class MediaViewHolder extends RecyclerView.ViewHolder {
        public AppCompatImageView imageView;
        public TextView durationText;
        public LinearLayout videoTag;
        public GalleryMediaItem boundItem;
        public AppCompatImageButton itemCheckBtn;
        public MaterialCardView imageContainerCard;

        public int lastWidth = -1;
        public int lastHeight = -1;
        public int lastTransitionMediaIndex = -1;
        public long lastDurationMs = -1L;
        public boolean isBoundSelected = false;

        public MediaViewHolder(View v, OnMediaClickListener listener, GalleryViewAdapter adapter) {
            super(v);
            imageView = v.findViewById(R.id.imageView);
            durationText = v.findViewById(R.id.durationText);
            videoTag = v.findViewById(R.id.video_tag);
            itemCheckBtn = v.findViewById(R.id.check_btn);
            imageContainerCard = v.findViewById(R.id.image_container_card);

            v.setOnClickListener(view -> {
                int pos = getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    if (adapter.isSelectionMode) {
                        adapter.toggleSelection(adapter.getMediaUri(boundItem), pos);
                    } else {
                        GalleryListItem currentItem = adapter.getItemList().get(pos);
                        listener.onMediaClick(boundItem, pos, currentItem.mediaIndex, imageView, ViewCompat.getTransitionName(imageView));
                    }
                }
            });

            v.setOnLongClickListener(view -> {
                int pos = getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    if (!adapter.isSelectionMode) {
                        adapter.enterSelectionMode(adapter.getMediaUri(boundItem));
                        return true;
                    }
                }
                return false;
            });
        }
    }

    public static class HeaderViewHolder extends RecyclerView.ViewHolder {
        public TextView titleText;
        public AppCompatImageButton headerCheckBtn;
        private String currentTitle = "";

        public HeaderViewHolder(View v, GalleryViewAdapter adapter) {
            super(v);
            titleText = v.findViewById(R.id.headerTitle);
            headerCheckBtn = v.findViewById(R.id.check_btn);

            if (headerCheckBtn != null && adapter != null) {
                headerCheckBtn.setOnClickListener(view -> {
                    int pos = getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION) {
                        adapter.toggleHeaderSelection(pos);
                    }
                });
                if (v instanceof ViewGroup) {
                    int extraPx = Math.round(12f * v.getResources().getDisplayMetrics().density);
                    v.post(() -> {
                        android.graphics.Rect hitRect = new android.graphics.Rect();
                        headerCheckBtn.getHitRect(hitRect);
                        hitRect.inset(-extraPx, -extraPx);
                        v.setTouchDelegate(new android.view.TouchDelegate(hitRect, headerCheckBtn));
                    });
                }
            }
        }

        public void bind(String title) {
            if (!title.equals(currentTitle)) {
                titleText.setText(title);
                currentTitle = title;
            }
        }
    }
}