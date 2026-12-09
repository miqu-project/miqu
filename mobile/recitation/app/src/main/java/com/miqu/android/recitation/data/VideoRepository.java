package com.miqu.android.recitation.data;

import android.content.Context;

import com.miqu.android.recitation.model.VideoEntry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class VideoRepository {
    private final Context context;
    private List<VideoEntry> cachedVideos;

    public VideoRepository(Context context) {
        this.context = context;
    }

    public List<VideoEntry> getVideos() {
        if (cachedVideos != null) return cachedVideos;

        List<VideoEntry> list = new ArrayList<>();
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(context.getAssets().open("metadata/videos.json"), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
            }
            JSONArray array = new JSONArray(sb.toString());
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                list.add(new VideoEntry(
                        obj.getString("id"),
                        obj.getString("title"),
                        obj.optString("desc", "")
                ));
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        cachedVideos = list;
        return list;
    }
}
