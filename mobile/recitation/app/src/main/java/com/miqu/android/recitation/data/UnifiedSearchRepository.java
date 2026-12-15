package com.miqu.android.recitation.data;

import android.content.Context;

import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.model.SearchSuggestion;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UnifiedSearchRepository {

    private final SurahRepository surahRepo;
    private final QuranDatabaseHelper quranDbHelper;
    private final LexiconRepository lexiconRepo;
    private final RootsDatabaseHelper rootsDbHelper;

    private List<Surah> allSurahs;
    private Map<Integer, String> surahNameMap;

    private final Pattern versePattern1 = Pattern.compile("^(\\d{1,3})\\s*[:\\.]\\s*(\\d{1,3})$");
    private final Pattern versePattern2 = Pattern.compile(
            "^(?:surah|s)?\\s*(\\d{1,3})\\s*(?:ayah|a|v|verse)?\\s*(\\d{1,3})$",
            Pattern.CASE_INSENSITIVE);

    public UnifiedSearchRepository(Context context) {
        this.surahRepo = new SurahRepository(context);
        this.quranDbHelper = QuranDatabaseHelper.getInstance(context);
        this.lexiconRepo = new LexiconRepository(context);
        this.rootsDbHelper = RootsDatabaseHelper.getInstance(context);
    }

    private List<Surah> getAllSurahs() {
        if (allSurahs == null) {
            allSurahs = surahRepo.getSurahs();
        }
        return allSurahs;
    }

    private Map<Integer, String> getSurahNameMap() {
        if (surahNameMap == null) {
            surahNameMap = new HashMap<>();
            for (Surah s : getAllSurahs()) {
                surahNameMap.put(s.id, s.transliteration);
            }
        }
        return surahNameMap;
    }

    public List<SearchSuggestion> search(String rawQuery) {
        String query = rawQuery == null ? "" : rawQuery.trim();
        List<SearchSuggestion> results = new ArrayList<>();

        if (query.isEmpty()) {
            int[] popularIds = {1, 2, 18, 36, 55, 67, 112, 114};
            for (int id : popularIds) {
                Surah surah = surahRepo.getSurahById(id);
                if (surah != null) {
                    results.add(new SearchSuggestion.SurahItem(surah));
                }
            }
            return results;
        }

        Matcher m = versePattern1.matcher(query);
        if (!m.matches()) {
            m = versePattern2.matcher(query);
        }
        if (m.matches()) {
            try {
                int sId = Integer.parseInt(m.group(1));
                int aNum = Integer.parseInt(m.group(2));
                if (sId >= 1 && sId <= 114) {
                    Surah surah = surahRepo.getSurahById(sId);
                    if (surah != null && aNum >= 1 && aNum <= surah.totalVerses) {
                        results.add(new SearchSuggestion.AyahJumpItem(sId, surah.transliteration, aNum, surah.totalVerses));
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }

        String lowerQuery = query.toLowerCase(Locale.ROOT);
        int surahCount = 0;
        for (Surah s : getAllSurahs()) {
            if (String.valueOf(s.id).equals(query)
                    || s.transliteration.toLowerCase(Locale.ROOT).contains(lowerQuery)
                    || s.english.toLowerCase(Locale.ROOT).contains(lowerQuery)
                    || s.name.contains(query)
                    || s.urdu.contains(query)
                    || s.bengali.contains(query)) {
                results.add(new SearchSuggestion.SurahItem(s));
                surahCount++;
                if (surahCount >= 6) break;
            }
        }

        boolean hasArabic = false;
        for (int i = 0; i < query.length(); i++) {
            char ch = query.charAt(i);
            if (ch >= '\u0600' && ch <= '\u06FF') {
                hasArabic = true;
                break;
            }
        }
        if (hasArabic || (query.length() >= 2 && query.length() <= 5)) {
            List<RootEntry> matchedRoots = lexiconRepo.searchRoots(query);
            int rootLimit = Math.min(4, matchedRoots.size());
            if (rootLimit > 0) {
                List<String> rootKeys = new ArrayList<>(rootLimit);
                for (int i = 0; i < rootLimit; i++) {
                    rootKeys.add(matchedRoots.get(i).root);
                }
                Map<String, Integer> counts = rootsDbHelper.getOccurrenceCounts(rootKeys);
                for (int i = 0; i < rootLimit; i++) {
                    RootEntry r = matchedRoots.get(i);
                    int count = counts.getOrDefault(r.root.trim(), r.occurrencesCount);
                    results.add(new SearchSuggestion.RootItem(
                            new RootEntry(r.root, r.definition, count)));
                }
            }
        }

        boolean allDigits = true;
        for (int i = 0; i < query.length(); i++) {
            if (!Character.isDigit(query.charAt(i))) {
                allDigits = false;
                break;
            }
        }
        if (query.length() >= 2 && !allDigits) {
            List<Verse> verses = quranDbHelper.searchVerses(query, 12);
            Map<Integer, String> nameMap = getSurahNameMap();
            for (Verse v : verses) {
                String sName = nameMap.get(v.surahNumber);
                if (sName == null) sName = "Surah " + v.surahNumber;

                String marker;
                String snippet;
                String transKey;
                if (v.bengali.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    marker = "Bengali";
                    snippet = v.bengali;
                    transKey = UserSettings.TRANS_BENGALI;
                } else if (v.urdu.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    marker = "Urdu";
                    snippet = v.urdu;
                    transKey = UserSettings.TRANS_URDU;
                } else if (v.indonesian.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    marker = "Indonesian";
                    snippet = v.indonesian;
                    transKey = UserSettings.TRANS_INDONESIAN;
                } else if (v.assamese.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    marker = "Assamese";
                    snippet = v.assamese;
                    transKey = UserSettings.TRANS_ASSAMESE;
                } else if (v.arabic.contains(query)) {
                    marker = "Arabic";
                    snippet = v.arabic;
                    transKey = null;
                } else if (v.englishY.toLowerCase(Locale.ROOT).contains(lowerQuery)
                        && !v.english.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    marker = "Yusuf Ali";
                    snippet = v.englishY;
                    transKey = UserSettings.TRANS_YUSUF_ALI;
                } else if (v.english.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    marker = "Sahih Intl";
                    snippet = v.english;
                    transKey = UserSettings.TRANS_ENGLISH;
                } else if (!v.englishY.isEmpty()) {
                    marker = "Yusuf Ali";
                    snippet = v.englishY;
                    transKey = UserSettings.TRANS_YUSUF_ALI;
                } else {
                    marker = "Sahih Intl";
                    snippet = v.english;
                    transKey = UserSettings.TRANS_ENGLISH;
                }

                results.add(new SearchSuggestion.VerseTextItem(v, sName, snippet, marker, transKey));
            }
        }

        return results;
    }
}
