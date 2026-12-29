package com.miqu.android.recitation.ui.more;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PorterDuff;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.databinding.ItemTestPageBinding;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class QuranPageAdapter extends RecyclerView.Adapter<QuranPageAdapter.PageViewHolder> {

    private final Context context;
    private final int totalPages;
    private final String mushafId;
    private final boolean isFullPageVector;
    private final String vectorAssetDir;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(4);

    public int targetFrameWidth = 0;
    public int targetFrameHeight = 0;

    private static final Object PAYLOAD_PLAYBACK_HIGHLIGHT = new Object();
    private static final Object PAYLOAD_CLEAR_SELECTION = new Object();

    private final LruCache<String, Bitmap> bitmapCache;
    private final Map<Integer, List<VerseHighlightView.VerseSegment>> verseSegmentsByPage = new HashMap<>();
    private VerseHighlightView.OnVerseSelectedListener verseSelectedListener;
    private Runnable onSegmentsLoadedListener;
    private boolean segmentsLoaded = false;
    private int activePlaybackSurah = -1;
    private int activePlaybackAyah = -1;

    public QuranPageAdapter(Context context, int totalPages, String mushafId) {
        this.context = context;
        this.totalPages = totalPages;
        this.mushafId = mushafId != null ? mushafId : MushafActivity.MUSHAF_INDOPAK_15_HIFZ;
        if (MushafActivity.MUSHAF_MADANI_KING_FAHAD.equals(this.mushafId)) {
            this.isFullPageVector = true;
            this.vectorAssetDir = "mushaf_kfqc";
        } else {
            this.isFullPageVector = false;
            this.vectorAssetDir = null;
        }
        int maxKb = (int) ((Runtime.getRuntime().maxMemory() / 1024) / 8);
        int cacheSize = Math.max(16 * 1024, maxKb);
        this.bitmapCache = new LruCache<String, Bitmap>(cacheSize) {
            @Override
            protected int sizeOf(String key, Bitmap bitmap) {
                return Math.max(1, bitmap.getByteCount() / 1024);
            }
        };
        loadVerseSegmentsAsync();
    }

    public void setOnVerseSelectedListener(VerseHighlightView.OnVerseSelectedListener listener) {
        this.verseSelectedListener = listener;
    }

    public void setOnSegmentsLoadedListener(Runnable listener) {
        this.onSegmentsLoadedListener = listener;
        if (segmentsLoaded && listener != null) {
            listener.run();
        }
    }

    public boolean isSegmentsLoaded() {
        return segmentsLoaded;
    }

    public void setPlaybackVerse(int surah, int ayah) {
        if (activePlaybackSurah == surah && activePlaybackAyah == ayah) {
            return;
        }
        activePlaybackSurah = surah;
        activePlaybackAyah = ayah;
        notifyItemRangeChanged(0, getItemCount(), PAYLOAD_PLAYBACK_HIGHLIGHT);
    }

    public void clearSelection() {
        notifyItemRangeChanged(0, getItemCount(), PAYLOAD_CLEAR_SELECTION);
    }

    /**
     * Returns the first verse segment present on the given 1-based page, or null if unavailable.
     */
    public VerseHighlightView.VerseSegment getFirstVerseOnPage(int pageNum) {
        List<VerseHighlightView.VerseSegment> list = verseSegmentsByPage.get(pageNum);
        if (list == null || list.isEmpty()) {
            return null;
        }
        return list.get(0);
    }

    /**
     * Find the first 1-based page containing the given Surah and Ayah, or -1 if not found.
     */
    public int findPageForVerse(int surah, int ayah) {
        int bestPage = -1;
        for (Map.Entry<Integer, List<VerseHighlightView.VerseSegment>> entry : verseSegmentsByPage.entrySet()) {
            for (VerseHighlightView.VerseSegment seg : entry.getValue()) {
                if (seg.surah == surah && seg.ayah == ayah) {
                    if (bestPage == -1 || entry.getKey() < bestPage) {
                        bestPage = entry.getKey();
                    }
                }
            }
        }
        return bestPage;
    }

    /**
     * Find the first 1-based page containing the given Surah, or -1 if not found.
     */
    public int findPageForSurah(int surah) {
        int bestPage = -1;
        for (Map.Entry<Integer, List<VerseHighlightView.VerseSegment>> entry : verseSegmentsByPage.entrySet()) {
            for (VerseHighlightView.VerseSegment seg : entry.getValue()) {
                if (seg.surah == surah) {
                    if (bestPage == -1 || entry.getKey() < bestPage) {
                        bestPage = entry.getKey();
                    }
                }
            }
        }
        return bestPage;
    }

    private void loadVerseSegmentsAsync() {
        executor.execute(() -> {
            Map<Integer, List<VerseHighlightView.VerseSegment>> parsed = new HashMap<>();
            String jsonAsset = isFullPageVector ? (vectorAssetDir + "/polygons.json") : "verse_segments.json";
            try (InputStream is = context.getAssets().open(jsonAsset);
                 BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
                JSONObject root = new JSONObject(sb.toString());
                Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    int pageNum = Integer.parseInt(key);
                    JSONArray arr = root.getJSONArray(key);
                    List<VerseHighlightView.VerseSegment> list = new ArrayList<>(arr.length());
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject obj = arr.getJSONObject(i);
                        int s = obj.getInt("s");
                        int a = obj.getInt("a");
                        if (isFullPageVector) {
                            JSONArray polysArr = obj.getJSONArray("p");
                            List<float[]> polys = new ArrayList<>(polysArr.length());
                            for (int j = 0; j < polysArr.length(); j++) {
                                JSONArray ptsArr = polysArr.getJSONArray(j);
                                float[] flat = new float[ptsArr.length() * 2];
                                for (int k = 0; k < ptsArr.length(); k++) {
                                    JSONArray pt = ptsArr.getJSONArray(k);
                                    flat[k * 2] = (float) pt.getDouble(0);
                                    flat[k * 2 + 1] = (float) pt.getDouble(1);
                                }
                                polys.add(flat);
                            }
                            list.add(new VerseHighlightView.VerseSegment(s, a, Collections.emptyList(), polys));
                        } else {
                            JSONArray rectsArr = obj.getJSONArray("r");
                            List<VerseHighlightView.LineRect> rects = new ArrayList<>(rectsArr.length());
                            for (int j = 0; j < rectsArr.length(); j++) {
                                JSONArray r = rectsArr.getJSONArray(j);
                                rects.add(new VerseHighlightView.LineRect(
                                        r.getInt(0),
                                        (float) r.getDouble(1),
                                        (float) r.getDouble(2)
                                ));
                            }
                            list.add(new VerseHighlightView.VerseSegment(s, a, rects));
                        }
                    }
                    parsed.put(pageNum, list);
                }
            } catch (Exception ignored) {
            }
            mainHandler.post(() -> {
                verseSegmentsByPage.clear();
                verseSegmentsByPage.putAll(parsed);
                segmentsLoaded = true;
                notifyDataSetChanged();
                if (onSegmentsLoadedListener != null) {
                    onSegmentsLoadedListener.run();
                }
            });
        });
    }

    @Override
    public int getItemCount() {
        return totalPages;
    }

    @NonNull
    @Override
    public PageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemTestPageBinding binding = ItemTestPageBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new PageViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull PageViewHolder holder, int position) {
        holder.bind(position + 1);
    }

    @Override
    public void onBindViewHolder(@NonNull PageViewHolder holder, int position, @NonNull List<Object> payloads) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads);
            return;
        }
        for (Object payload : payloads) {
            if (payload == PAYLOAD_PLAYBACK_HIGHLIGHT) {
                holder.binding.verseHighlightOverlay.setPlaybackVerse(activePlaybackSurah, activePlaybackAyah);
            } else if (payload == PAYLOAD_CLEAR_SELECTION) {
                holder.binding.verseHighlightOverlay.clearSelection();
            }
        }
    }

    @Override
    public void onViewRecycled(@NonNull PageViewHolder holder) {
        super.onViewRecycled(holder);
        holder.cancelLoading();
    }

    public class PageViewHolder extends RecyclerView.ViewHolder {
        public final ItemTestPageBinding binding;
        private int currentBoundPage = -1;
        private final List<ImageView> lineImageViews;
        private final List<View> dividerViews;

        public PageViewHolder(ItemTestPageBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            this.lineImageViews = Arrays.asList(
                    binding.imageLine01, binding.imageLine02, binding.imageLine03,
                    binding.imageLine04, binding.imageLine05, binding.imageLine06,
                    binding.imageLine07, binding.imageLine08, binding.imageLine09,
                    binding.imageLine10, binding.imageLine11, binding.imageLine12,
                    binding.imageLine13, binding.imageLine14, binding.imageLine15
            );
            this.dividerViews = Arrays.asList(
                    binding.divider01, binding.divider02, binding.divider03,
                    binding.divider04, binding.divider05, binding.divider06,
                    binding.divider07, binding.divider08, binding.divider09,
                    binding.divider10, binding.divider11, binding.divider12,
                    binding.divider13, binding.divider14
            );
        }

        public void cancelLoading() {
            currentBoundPage = -1;
            binding.imageFullPage.setImageBitmap(null);
            for (ImageView iv : lineImageViews) {
                iv.setImageBitmap(null);
            }
        }

        public void bind(int pageNum) {
            currentBoundPage = pageNum;

            if (targetFrameWidth > 0 && targetFrameHeight > 0) {
                FrameLayout.LayoutParams params =
                        (FrameLayout.LayoutParams) binding.cardPageFrame.getLayoutParams();
                if (params.width != targetFrameWidth || params.height != targetFrameHeight) {
                    params.width = targetFrameWidth;
                    params.height = targetFrameHeight;
                    params.gravity = Gravity.CENTER;
                    binding.cardPageFrame.setLayoutParams(params);
                }
            }

            binding.imageFullPage.setImageBitmap(null);
            for (ImageView iv : lineImageViews) {
                iv.setImageBitmap(null);
            }

            int tintColor = MaterialColors.getColor(
                    binding.getRoot(), com.google.android.material.R.attr.colorOnSurface);

            if (isFullPageVector) {
                binding.layoutLinesContainer.setVisibility(View.GONE);
                binding.imageFullPage.setVisibility(View.VISIBLE);

                List<VerseHighlightView.VerseSegment> pageSegs =
                        verseSegmentsByPage.getOrDefault(pageNum, Collections.emptyList());
                binding.verseHighlightOverlay.setPageData(pageSegs, 0, 15);
                binding.verseHighlightOverlay.setPlaybackVerse(activePlaybackSurah, activePlaybackAyah);
                binding.verseHighlightOverlay.setOnVerseSelectedListener(verseSelectedListener);

                final int expectedPage = pageNum;
                executor.execute(() -> {
                    Bitmap bm = loadFullPageBitmap(context, expectedPage);
                    mainHandler.post(() -> {
                        if (currentBoundPage != expectedPage) return;
                        binding.imageFullPage.setImageBitmap(bm);
                        if (bm != null) {
                            binding.imageFullPage.setColorFilter(tintColor, PorterDuff.Mode.SRC_IN);
                        }
                    });
                });
                return;
            }

            binding.layoutLinesContainer.setVisibility(View.VISIBLE);
            binding.imageFullPage.setVisibility(View.GONE);

            final int startRowIndex;
            final int expectedLines;
            if (pageNum == 1 || pageNum == 2) {
                startRowIndex = 8;
                expectedLines = 7;
            } else {
                startRowIndex = 0;
                expectedLines = 15;
            }

            for (int index = 0; index < dividerViews.size(); index++) {
                boolean isBetweenActiveLines =
                        index >= startRowIndex && index < (startRowIndex + expectedLines - 1);
                dividerViews.get(index).setVisibility(
                        isBetweenActiveLines ? View.VISIBLE : View.INVISIBLE);
            }

            List<VerseHighlightView.VerseSegment> pageSegs =
                    verseSegmentsByPage.getOrDefault(pageNum, Collections.emptyList());
            binding.verseHighlightOverlay.setPageData(pageSegs, startRowIndex, expectedLines);
            binding.verseHighlightOverlay.setPlaybackVerse(activePlaybackSurah, activePlaybackAyah);
            binding.verseHighlightOverlay.setOnVerseSelectedListener(verseSelectedListener);

            final int expectedPage = pageNum;
            executor.execute(() -> {
                Map<Integer, Bitmap> bitmaps = new HashMap<>();
                for (int lineIdx = 1; lineIdx <= expectedLines; lineIdx++) {
                    Bitmap bm = loadLineBitmap(context, expectedPage, lineIdx);
                    if (bm != null) {
                        bitmaps.put(lineIdx, bm);
                    }
                }

                mainHandler.post(() -> {
                    if (currentBoundPage != expectedPage) return;

                    for (int lineIdx = 1; lineIdx <= expectedLines; lineIdx++) {
                        int rowIndex = startRowIndex + (lineIdx - 1);
                        if (rowIndex >= 0 && rowIndex < lineImageViews.size()) {
                            ImageView iv = lineImageViews.get(rowIndex);
                            Bitmap bm = bitmaps.get(lineIdx);
                            iv.setImageBitmap(bm);
                            if (bm != null) {
                                iv.setColorFilter(tintColor, PorterDuff.Mode.SRC_IN);
                            }
                        }
                    }
                });
            });
        }
    }

    private Bitmap loadFullPageBitmap(Context context, int pageNum) {
        String cacheKey = vectorAssetDir + "/" + pageNum;

        Bitmap cached = bitmapCache.get(cacheKey);
        if (cached != null) return cached;

        String[] extensions = {"png", "webp"};
        for (String ext : extensions) {
            String assetPath = String.format(Locale.US, "%s/pages/page_%03d.%s", vectorAssetDir, pageNum, ext);
            try (InputStream stream = context.getAssets().open(assetPath)) {
                Bitmap bm = BitmapFactory.decodeStream(stream);
                if (bm != null) {
                    bitmapCache.put(cacheKey, bm);
                    return bm;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private Bitmap loadLineBitmap(Context context, int pageNum, int lineNum) {
        String pageStr = String.format(Locale.US, "page_%03d", pageNum);
        String baseName = String.format(Locale.US, "line_%02d", lineNum);
        String cacheKey = pageStr + "/" + baseName;

        Bitmap cached = bitmapCache.get(cacheKey);
        if (cached != null) return cached;

        String[] extensions = {"png", "webp"};
        for (String ext : extensions) {
            String fileName = baseName + "." + ext;
            String assetPath = "quran_lines/" + pageStr + "/" + fileName;

            File explicitFile = new File("/home/anisur/projects/miqu-android-apps/recitation/app/src/main/assets/" + assetPath);
            if (explicitFile.exists() && explicitFile.canRead()) {
                try {
                    Bitmap bm = BitmapFactory.decodeFile(explicitFile.getAbsolutePath());
                    if (bm != null) {
                        bitmapCache.put(cacheKey, bm);
                        return bm;
                    }
                } catch (Exception ignored) {
                }
            }

            try (InputStream stream = context.getAssets().open(assetPath)) {
                Bitmap bm = BitmapFactory.decodeStream(stream);
                if (bm != null) {
                    bitmapCache.put(cacheKey, bm);
                    return bm;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }
}
