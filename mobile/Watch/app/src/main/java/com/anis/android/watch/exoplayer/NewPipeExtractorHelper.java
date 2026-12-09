package com.anis.android.watch.exoplayer;

import android.content.Context;
import android.util.Log;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.services.youtube.YoutubeService;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.VideoStream;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;

import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class NewPipeExtractorHelper {

    public interface StreamCallback {
        void onStreamFound(List<String> urls);
        void onAllFailed();
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public NewPipeExtractorHelper(Context context) {
        // Initialize NewPipe with your downloader
        NewPipe.init(new com.anis.android.watch.VolleyDownloader(context),
                /* localization= */ null,
                /* contentCountry= */ null);
    }

    public void getPlayableStreamsAndTryAll(String videoId, StreamCallback callback) {
        executor.execute(() -> {
            try {
                YoutubeService service = (YoutubeService) NewPipe.getService("YouTube");
                String videoUrl = "https://www.youtube.com/watch?v=" + videoId;

                StreamInfo info = StreamInfo.getInfo(service, videoUrl);
                List<VideoStream> streams = info.getVideoStreams();

                if (streams == null || streams.isEmpty()) {
                    Log.e("NewPipe", "No streams found for " + videoId);
                    callback.onAllFailed();
                    return;
                }

                // Sort by quality descending
                Collections.sort(streams, new Comparator<VideoStream>() {
                    @Override
                    public int compare(VideoStream o1, VideoStream o2) {
                        return parseHeight(o2.getQuality()) - parseHeight(o1.getQuality());
                    }
                });

                List<String> urls = new ArrayList<>();
                for (VideoStream s : streams) {
                    String u = s.getUrl();
                    if (u != null && !u.isEmpty()) {
                        urls.add(u);
                        Log.d("NewPipe", "Found stream: " + s.getQuality() + " → " + u);
                    }
                }

                if (urls.isEmpty()) {
                    callback.onAllFailed();
                } else {
                    callback.onStreamFound(urls);
                }

            } catch (ExtractionException e) {
                Log.e("NewPipe", "Extraction error", e);
                callback.onAllFailed();
            } catch (Exception e) {
                Log.e("NewPipe", "Unexpected error", e);
                callback.onAllFailed();
            }
        });
    }

    private int parseHeight(String quality) {
        if (quality == null) return 0;
        try {
            String digits = quality.replaceAll("[^0-9]", "");
            return Integer.parseInt(digits);
        } catch (Exception e) {
            return 0;
        }
    }
}
