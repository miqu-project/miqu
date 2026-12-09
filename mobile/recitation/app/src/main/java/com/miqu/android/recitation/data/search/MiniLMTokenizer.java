package com.miqu.android.recitation.data.search;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MiniLMTokenizer {

    private final Map<String, Integer> vocab = new HashMap<>();
    private final int clsId;
    private final int sepId;
    private final int unkId;

    public MiniLMTokenizer(Context context) throws Exception {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(context.getAssets().open("model/vocab.txt")))) {
            String line;
            int index = 0;
            while ((line = reader.readLine()) != null) {
                vocab.put(line.trim(), index++);
            }
        }
        clsId = getOrDefault("[CLS]", 101);
        sepId = getOrDefault("[SEP]", 102);
        unkId = getOrDefault("[UNK]", 100);
    }

    private int getOrDefault(String token, int fallback) {
        Integer id = vocab.get(token);
        return id != null ? id : fallback;
    }

    public int[] tokenize(String text, int maxLen) {
        List<Integer> inputIds = new ArrayList<>();
        inputIds.add(clsId);

        String cleaned = (text == null ? "" : text)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9 ]", " ")
                .trim();

        if (!cleaned.isEmpty()) {
            for (String token : cleaned.split("\\s+")) {
                if (token.isEmpty()) continue;
                inputIds.add(getOrDefault(token, unkId));
                if (inputIds.size() >= maxLen - 1) break;
            }
        }

        inputIds.add(sepId);
        while (inputIds.size() < maxLen) {
            inputIds.add(0);
        }
        if (inputIds.size() > maxLen) {
            inputIds = inputIds.subList(0, maxLen);
        }

        int[] result = new int[inputIds.size()];
        for (int i = 0; i < inputIds.size(); i++) {
            result[i] = inputIds.get(i);
        }
        return result;
    }
}
