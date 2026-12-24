package com.miqu.android.thalamus.textprocessors.translate;

import android.net.Uri;

import androidx.annotation.NonNull;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.miqu.android.thalamus.HttpClientProvider;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.IOException;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.FormBody;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Handles translation requests via Google Translate and SimplyTranslate (with automatic fallback).
 */
public class SimplyTranslateClient {

    public interface TranslateCallback {
        void onSuccess(String translatedText);
        void onError(String message);
    }

    public void translateText(
            String text,
            String sourceLang,
            String targetLang,
            String engine,
            TranslateCallback callback) {
        if (text == null || text.trim().isEmpty()) {
            callback.onError("Please enter text to translate.");
            return;
        }
        String normalizedEngine = engine != null ? engine.trim().toLowerCase() : "google";
        if ("reverso".equals(normalizedEngine) || "iciba".equals(normalizedEngine)) {
            translateViaSimplyTranslate(text, sourceLang, targetLang, normalizedEngine, callback);
        } else {
            translateViaGoogle(text, sourceLang, targetLang, callback);
        }
    }

    private void translateViaSimplyTranslate(
            String text,
            String sourceLang,
            String targetLang,
            String engine,
            TranslateCallback callback) {
        String url = "https://simplytranslate.org/?engine=" + Uri.encode(engine);
        RequestBody formBody = new FormBody.Builder()
                .add("from", sourceLang != null ? sourceLang : "auto")
                .add("to", targetLang != null ? targetLang : "en")
                .add("text", text)
                .build();

        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .post(formBody)
                .build();

        HttpClientProvider.getClient().newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                translateViaGoogle(text, sourceLang, targetLang, callback);
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                try (ResponseBody body = response.body()) {
                    if (response.isSuccessful() && body != null) {
                        Document doc = Jsoup.parse(body.string());
                        String output = doc.select("#output").text().trim();
                        if (!output.isEmpty()) {
                            callback.onSuccess(output);
                            return;
                        }
                    }
                } catch (Exception ignored) {
                }
                // Fallback to Google Translate when SimplyTranslate returns empty output
                translateViaGoogle(text, sourceLang, targetLang, callback);
            }
        });
    }

    private void translateViaGoogle(
            String text,
            String sourceLang,
            String targetLang,
            TranslateCallback callback) {
        String sl = (sourceLang == null || sourceLang.isEmpty()) ? "auto" : sourceLang;
        String tl = (targetLang == null || targetLang.isEmpty()) ? "en" : targetLang;
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl="
                + Uri.encode(sl)
                + "&tl=" + Uri.encode(tl)
                + "&dt=t&q=" + Uri.encode(text);

        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build();

        HttpClientProvider.getClient().newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                callback.onError("Could not reach translation service. Please check your internet connection.");
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                try (ResponseBody body = response.body()) {
                    if (!response.isSuccessful() || body == null) {
                        callback.onError("Translation failed (HTTP " + response.code() + "). Please try again.");
                        return;
                    }
                    String raw = body.string();
                    String parsed = parseGoogleTranslateResponse(raw);
                    if (parsed.isEmpty()) {
                        callback.onError("No translation returned for this text.");
                    } else {
                        callback.onSuccess(parsed);
                    }
                } catch (Exception e) {
                    callback.onError("Could not parse translation response.");
                }
            }
        });
    }

    private static String parseGoogleTranslateResponse(String json) {
        JsonArray root = JsonParser.parseString(json).getAsJsonArray();
        if (root.isEmpty() || !root.get(0).isJsonArray()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        JsonArray segments = root.get(0).getAsJsonArray();
        for (JsonElement element : segments) {
            if (element.isJsonArray()) {
                JsonArray part = element.getAsJsonArray();
                if (!part.isEmpty() && !part.get(0).isJsonNull()) {
                    sb.append(part.get(0).getAsString());
                }
            }
        }
        return sb.toString().trim();
    }
}
