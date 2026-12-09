package com.miqu.android.recitation.data;

import android.content.Context;

import com.miqu.android.recitation.model.RootEntry;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class LexiconRepository {
    private final Context context;
    private List<RootEntry> cachedEntries;
    private Map<String, RootEntry> rootMap;

    public LexiconRepository(Context context) {
        this.context = context;
    }

    private void loadLexicon() {
        if (cachedEntries != null) return;

        List<RootEntry> entries = new ArrayList<>();
        Map<String, RootEntry> map = new HashMap<>();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(context.getAssets().open("metadata/dictionary.md"), StandardCharsets.UTF_8))) {
            String currentRoot = null;
            StringBuilder currentDef = new StringBuilder();
            String line;

            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.startsWith("# ")) {
                    if (currentRoot != null && currentDef.length() > 0) {
                        RootEntry entry = new RootEntry(currentRoot, currentDef.toString().trim(), 0);
                        entries.add(entry);
                        map.put(currentRoot, entry);
                    }
                    currentRoot = trimmed.substring(2).trim();
                    currentDef.setLength(0);
                } else if (currentRoot != null) {
                    currentDef.append(line).append("\n");
                }
            }

            if (currentRoot != null && currentDef.length() > 0) {
                RootEntry entry = new RootEntry(currentRoot, currentDef.toString().trim(), 0);
                entries.add(entry);
                map.put(currentRoot, entry);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        cachedEntries = entries;
        rootMap = map;
    }

    public List<RootEntry> getAllRoots() {
        loadLexicon();
        return cachedEntries != null ? cachedEntries : Collections.emptyList();
    }

    public RootEntry getRootEntry(String root) {
        loadLexicon();
        return rootMap != null ? rootMap.get(root.trim()) : null;
    }

    public List<RootEntry> searchRoots(String query) {
        String q = query == null ? "" : query.trim();
        List<RootEntry> all = getAllRoots();
        if (q.isEmpty()) return all;

        String lowerQ = q.toLowerCase(Locale.ROOT);
        List<RootEntry> filtered = new ArrayList<>();
        for (RootEntry entry : all) {
            if (entry.root.contains(q) || entry.definition.toLowerCase(Locale.ROOT).contains(lowerQ)) {
                filtered.add(entry);
            }
        }
        return filtered;
    }
}
