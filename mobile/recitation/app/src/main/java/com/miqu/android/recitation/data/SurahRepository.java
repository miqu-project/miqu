package com.miqu.android.recitation.data;

import android.content.Context;

import com.miqu.android.recitation.model.Surah;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class SurahRepository {
    private static volatile List<Surah> cachedSurahs;
    private final Context context;

    public SurahRepository(Context context) {
        this.context = context.getApplicationContext();
    }

    public List<Surah> getSurahs() {
        if (cachedSurahs != null) return cachedSurahs;

        List<Surah> list = new ArrayList<>();
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(context.getAssets().open("metadata/surahs.json"), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
            }
            JSONArray array = new JSONArray(sb.toString());
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                list.add(new Surah(
                        obj.getInt("id"),
                        obj.getString("name"),
                        obj.getString("transliteration"),
                        obj.optString("type", "meccan"),
                        obj.getInt("total_verses"),
                        obj.optString("english", ""),
                        obj.optString("bengali", ""),
                        obj.optString("urdu", ""),
                        obj.optString("indonesian", "")
                ));
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        if (!list.isEmpty()) {
            cachedSurahs = java.util.Collections.unmodifiableList(list);
            return cachedSurahs;
        }
        return list;
    }

    public Surah getSurahById(int id) {
        for (Surah s : getSurahs()) {
            if (s.id == id) return s;
        }
        return null;
    }
}
