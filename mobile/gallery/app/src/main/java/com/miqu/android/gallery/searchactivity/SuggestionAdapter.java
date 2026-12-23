package com.miqu.android.gallery.searchactivity;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.miqu.android.gallery.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class SuggestionAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public static final int TYPE_HEADER = 0;
    public static final int TYPE_FOLDER = 1;
    public static final int TYPE_MEDIA = 2;
    public static final int TYPE_RECENT = 3;

    public interface OnSuggestionClickListener {
        void onSuggestionClick(Object suggestion);
    }

    public interface OnRecentRemoveListener {
        void onRecentRemove(String query);
    }

    private final List<Object> items = new ArrayList<>();
    private final int tileSizePx;
    private final int folderCoverSizePx;
    private final StringBuilder durationSb = new StringBuilder(8);
    private OnSuggestionClickListener listener;
    private OnRecentRemoveListener recentRemoveListener;

    public SuggestionAdapter(Context context) {
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        float density = context.getResources().getDisplayMetrics().density;
        this.tileSizePx = Math.max(1, screenWidth / 3);
        this.folderCoverSizePx = Math.max(1, Math.round(48f * density));
        setHasStableIds(true);
    }

    public int getTileSizePx() {
        return tileSizePx;
    }

    public List<Object> getItems() {
        return items;
    }

    public DiffUtil.DiffResult calculateDiff(@NonNull List<Object> oldSnapshot, @NonNull List<Object> newItems) {
        return DiffUtil.calculateDiff(new SuggestionDiffCallback(oldSnapshot, newItems));
    }

    public void applyDiffResult(@NonNull List<Object> newItems, @NonNull DiffUtil.DiffResult diff) {
        items.clear();
        items.addAll(newItems);
        diff.dispatchUpdatesTo(this);
    }

    public void submitList(@Nullable List<Object> newItems) {
        List<Object> target = newItems != null ? newItems : new ArrayList<>();
        if (items.isEmpty() && target.isEmpty()) {
            return;
        }
        if (items.isEmpty()) {
            items.addAll(target);
            notifyItemRangeInserted(0, target.size());
            return;
        }
        if (target.isEmpty()) {
            int count = items.size();
            items.clear();
            notifyItemRangeRemoved(0, count);
            return;
        }
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(
                new SuggestionDiffCallback(new ArrayList<>(items), target)
        );
        items.clear();
        items.addAll(target);
        diff.dispatchUpdatesTo(this);
    }

    public void setOnSuggestionClickListener(OnSuggestionClickListener l) {
        this.listener = l;
    }

    public void setOnRecentRemoveListener(OnRecentRemoveListener l) {
        this.recentRemoveListener = l;
    }

    @Override
    public long getItemId(int position) {
        Object item = items.get(position);
        if (item instanceof SuggestionHeaderItem) {
            String title = ((SuggestionHeaderItem) item).title;
            return (1L << 60) | ((title != null ? title.hashCode() : 0) & 0xffffffffL);
        } else if (item instanceof SuggestionAlbumItem) {
            String id = ((SuggestionAlbumItem) item).albumId;
            return (2L << 60) | ((id != null ? id.hashCode() : 0) & 0xffffffffL);
        } else if (item instanceof SuggestionRecentItem) {
            String q = ((SuggestionRecentItem) item).query;
            return (3L << 60) | ((q != null ? q.hashCode() : 0) & 0xffffffffL);
        } else if (item instanceof SuggestionMediaItem) {
            SuggestionMediaItem media = (SuggestionMediaItem) item;
            long typePrefix = (media.type == SuggestionMediaItem.TYPE_VIDEO ? 5L : 4L) << 60;
            try {
                return typePrefix | (Long.parseLong(media.mediaId) & 0x0fffffffffffffffL);
            } catch (NumberFormatException ignored) {
                return typePrefix | ((media.mediaId != null ? media.mediaId.hashCode() : position) & 0xffffffffL);
            }
        }
        return position;
    }

    @Override
    public int getItemViewType(int position) {
        Object item = items.get(position);
        if (item instanceof SuggestionHeaderItem) {
            return TYPE_HEADER;
        } else if (item instanceof SuggestionAlbumItem) {
            return TYPE_FOLDER;
        } else if (item instanceof SuggestionRecentItem) {
            return TYPE_RECENT;
        }
        return TYPE_MEDIA;
    }

    public boolean isFullWidth(int position) {
        if (position < 0 || position >= items.size()) {
            return true;
        }
        return getItemViewType(position) != TYPE_MEDIA;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        switch (viewType) {
            case TYPE_HEADER:
                return new HeaderHolder(inflater.inflate(R.layout.item_suggestion_header, parent, false));
            case TYPE_FOLDER:
                return new FolderHolder(inflater.inflate(R.layout.item_suggestion_folder, parent, false));
            case TYPE_RECENT:
                return new RecentHolder(inflater.inflate(R.layout.item_suggestion_recent, parent, false));
            case TYPE_MEDIA:
            default:
                return new MediaHolder(inflater.inflate(R.layout.item_suggestion_media, parent, false));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Object item = items.get(position);

        if (holder instanceof HeaderHolder && item instanceof SuggestionHeaderItem) {
            HeaderHolder h = (HeaderHolder) holder;
            SuggestionHeaderItem header = (SuggestionHeaderItem) item;
            h.title.setText(header.title);
            if (header.count > 0) {
                h.count.setText(String.valueOf(header.count));
                if (h.count.getVisibility() != View.VISIBLE) {
                    h.count.setVisibility(View.VISIBLE);
                }
            } else if (h.count.getVisibility() != View.GONE) {
                h.count.setVisibility(View.GONE);
            }
        } else if (holder instanceof FolderHolder && item instanceof SuggestionAlbumItem) {
            FolderHolder h = (FolderHolder) holder;
            SuggestionAlbumItem album = (SuggestionAlbumItem) item;
            h.title.setText(album.albumName);
            h.subtitle.setText(album.itemCount == 1
                    ? "1 item"
                    : album.itemCount + " items");
            Glide.with(h.cover)
                    .load(album.coverUri)
                    .override(folderCoverSizePx, folderCoverSizePx)
                    .centerCrop()
                    .format(DecodeFormat.PREFER_RGB_565)
                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                    .placeholder(R.drawable.ic_folder)
                    .error(R.drawable.ic_folder)
                    .dontAnimate()
                    .into(h.cover);
            h.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onSuggestionClick(album);
            });
        } else if (holder instanceof RecentHolder && item instanceof SuggestionRecentItem) {
            RecentHolder h = (RecentHolder) holder;
            SuggestionRecentItem recent = (SuggestionRecentItem) item;
            h.query.setText(recent.query);
            h.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onSuggestionClick(recent);
            });
            h.remove.setOnClickListener(v -> {
                if (recentRemoveListener != null) recentRemoveListener.onRecentRemove(recent.query);
            });
        } else if (holder instanceof MediaHolder && item instanceof SuggestionMediaItem) {
            MediaHolder h = (MediaHolder) holder;
            SuggestionMediaItem media = (SuggestionMediaItem) item;
            Glide.with(h.thumb)
                    .load(media.mediaUri)
                    .override(tileSizePx, tileSizePx)
                    .centerCrop()
                    .format(DecodeFormat.PREFER_RGB_565)
                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                    .placeholder(R.color.shimmer_placeholder)
                    .error(R.drawable.ic_image_broken)
                    .dontAnimate()
                    .into(h.thumb);
            if (media.type == SuggestionMediaItem.TYPE_VIDEO) {
                if (h.videoBadge.getVisibility() != View.VISIBLE) {
                    h.videoBadge.setVisibility(View.VISIBLE);
                }
                if (media.durationMs > 0) {
                    if (h.lastDurationMs != media.durationMs) {
                        h.lastDurationMs = media.durationMs;
                        h.videoDuration.setText(formatDuration(media.durationMs));
                    }
                    if (h.videoDuration.getVisibility() != View.VISIBLE) {
                        h.videoDuration.setVisibility(View.VISIBLE);
                    }
                } else if (h.videoDuration.getVisibility() != View.GONE) {
                    h.videoDuration.setVisibility(View.GONE);
                }
            } else if (h.videoBadge.getVisibility() != View.GONE) {
                h.videoBadge.setVisibility(View.GONE);
            }
            h.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onSuggestionClick(media);
            });
        }
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        if (holder instanceof MediaHolder) {
            Glide.with(((MediaHolder) holder).thumb).clear(((MediaHolder) holder).thumb);
        } else if (holder instanceof FolderHolder) {
            Glide.with(((FolderHolder) holder).cover).clear(((FolderHolder) holder).cover);
        }
        super.onViewRecycled(holder);
    }

    private String formatDuration(long durationMs) {
        long totalSec = durationMs / 1000L;
        long seconds = totalSec % 60L;
        long minutes = (totalSec / 60L) % 60L;
        long hours = totalSec / 3600L;
        durationSb.setLength(0);
        if (hours > 0) {
            durationSb.append(hours).append(':');
            if (minutes < 10) durationSb.append('0');
        }
        durationSb.append(minutes).append(':');
        if (seconds < 10) durationSb.append('0');
        durationSb.append(seconds);
        return durationSb.toString();
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static class SuggestionDiffCallback extends DiffUtil.Callback {
        private final List<Object> oldList;
        private final List<Object> newList;

        SuggestionDiffCallback(List<Object> oldList, List<Object> newList) {
            this.oldList = oldList;
            this.newList = newList;
        }

        @Override
        public int getOldListSize() {
            return oldList.size();
        }

        @Override
        public int getNewListSize() {
            return newList.size();
        }

        @Override
        public boolean areItemsTheSame(int oldPos, int newPos) {
            Object o = oldList.get(oldPos);
            Object n = newList.get(newPos);
            if (o.getClass() != n.getClass()) return false;
            if (o instanceof SuggestionHeaderItem) {
                return Objects.equals(((SuggestionHeaderItem) o).title, ((SuggestionHeaderItem) n).title);
            } else if (o instanceof SuggestionAlbumItem) {
                return Objects.equals(((SuggestionAlbumItem) o).albumId, ((SuggestionAlbumItem) n).albumId);
            } else if (o instanceof SuggestionRecentItem) {
                return Objects.equals(((SuggestionRecentItem) o).query, ((SuggestionRecentItem) n).query);
            } else if (o instanceof SuggestionMediaItem) {
                SuggestionMediaItem om = (SuggestionMediaItem) o;
                SuggestionMediaItem nm = (SuggestionMediaItem) n;
                return om.type == nm.type && Objects.equals(om.mediaId, nm.mediaId);
            }
            return o.equals(n);
        }

        @Override
        public boolean areContentsTheSame(int oldPos, int newPos) {
            Object o = oldList.get(oldPos);
            Object n = newList.get(newPos);
            if (o instanceof SuggestionHeaderItem) {
                SuggestionHeaderItem oh = (SuggestionHeaderItem) o;
                SuggestionHeaderItem nh = (SuggestionHeaderItem) n;
                return oh.count == nh.count && Objects.equals(oh.title, nh.title);
            } else if (o instanceof SuggestionAlbumItem) {
                SuggestionAlbumItem oa = (SuggestionAlbumItem) o;
                SuggestionAlbumItem na = (SuggestionAlbumItem) n;
                return oa.itemCount == na.itemCount
                        && Objects.equals(oa.albumName, na.albumName)
                        && Objects.equals(oa.coverUri, na.coverUri);
            } else if (o instanceof SuggestionRecentItem) {
                return Objects.equals(((SuggestionRecentItem) o).query, ((SuggestionRecentItem) n).query);
            } else if (o instanceof SuggestionMediaItem) {
                SuggestionMediaItem om = (SuggestionMediaItem) o;
                SuggestionMediaItem nm = (SuggestionMediaItem) n;
                return om.type == nm.type
                        && om.durationMs == nm.durationMs
                        && Objects.equals(om.mediaUri, nm.mediaUri);
            }
            return o.equals(n);
        }
    }

    static class HeaderHolder extends RecyclerView.ViewHolder {
        final AppCompatTextView title;
        final AppCompatTextView count;

        HeaderHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.header_title);
            count = itemView.findViewById(R.id.header_count);
        }
    }

    static class FolderHolder extends RecyclerView.ViewHolder {
        final AppCompatImageView cover;
        final AppCompatTextView title;
        final AppCompatTextView subtitle;

        FolderHolder(@NonNull View itemView) {
            super(itemView);
            cover = itemView.findViewById(R.id.folder_cover);
            title = itemView.findViewById(R.id.folder_title);
            subtitle = itemView.findViewById(R.id.folder_subtitle);
        }
    }

    static class RecentHolder extends RecyclerView.ViewHolder {
        final AppCompatTextView query;
        final AppCompatImageButton remove;

        RecentHolder(@NonNull View itemView) {
            super(itemView);
            query = itemView.findViewById(R.id.recent_query);
            remove = itemView.findViewById(R.id.recent_remove);
        }
    }

    static class MediaHolder extends RecyclerView.ViewHolder {
        final AppCompatImageView thumb;
        final View videoBadge;
        final AppCompatTextView videoDuration;
        long lastDurationMs = -1L;

        MediaHolder(@NonNull View itemView) {
            super(itemView);
            thumb = itemView.findViewById(R.id.media_thumb);
            videoBadge = itemView.findViewById(R.id.video_badge);
            videoDuration = itemView.findViewById(R.id.video_duration);
        }
    }
}
