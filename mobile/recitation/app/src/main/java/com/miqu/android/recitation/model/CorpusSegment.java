package com.miqu.android.recitation.model;

import java.util.ArrayList;
import java.util.List;

public class CorpusSegment {
    public final int word;
    public final int segment;
    public final String form;
    public final String tag;
    public final String tagDesc;
    public final String features;

    public CorpusSegment(int word, int segment, String form, String tag, String tagDesc, String features) {
        this.word = word;
        this.segment = segment;
        this.form = form;
        this.tag = tag;
        this.tagDesc = tagDesc;
        this.features = features;
    }

    public String formatDisplay() {
        String posLabel;
        if (tagDesc.contains("(") && tagDesc.contains(")")) {
            int open = tagDesc.indexOf('(');
            int close = tagDesc.indexOf(')', open);
            if (close > open) {
                String ar = tagDesc.substring(0, open).trim();
                String en = tagDesc.substring(open + 1, close).trim();
                posLabel = en + " (" + ar + ")";
            } else {
                posLabel = tagDesc;
            }
        } else {
            posLabel = tagDesc;
        }

        String[] parts = features.split("\\|");
        List<String> gram = new ArrayList<>();
        String lemma = null;
        for (String p : parts) {
            if ("GEN".equals(p)) gram.add("Genitive (مجرور)");
            else if ("NOM".equals(p)) gram.add("Nominative (مرفوع)");
            else if ("ACC".equals(p)) gram.add("Accusative (منصوب)");
            else if ("MS".equals(p)) gram.add("Masc. Sing.");
            else if ("FS".equals(p)) gram.add("Fem. Sing.");
            else if ("MP".equals(p)) gram.add("Masc. Plural");
            else if ("FP".equals(p)) gram.add("Fem. Plural");
            else if ("MD".equals(p)) gram.add("Masc. Dual");
            else if ("FD".equals(p)) gram.add("Fem. Dual");
            else if ("IMPF".equals(p)) gram.add("Imperfect (مضارع)");
            else if ("PERF".equals(p)) gram.add("Perfect (ماض)");
            else if ("IMPV".equals(p)) gram.add("Imperative (أمر)");
            else if ("PASS".equals(p)) gram.add("Passive (مجهول)");
            else if (p.startsWith("LEM:")) lemma = p.substring(4);
        }

        StringBuilder sb = new StringBuilder("• ").append(posLabel);
        if (!gram.isEmpty()) {
            sb.append(" — ").append(String.join(" • ", gram));
        }
        if (lemma != null && !lemma.trim().isEmpty()) {
            sb.append(" [Lemma: ").append(lemma).append("]");
        }
        return sb.toString();
    }
}
