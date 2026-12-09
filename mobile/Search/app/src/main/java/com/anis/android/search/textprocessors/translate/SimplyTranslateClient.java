package com.anis.android.search.textprocessors.translate;
import okhttp3.*;

public class SimplyTranslateClient {
    private final OkHttpClient client = new OkHttpClient();


    public void translate(String text, String sourceLang, String targetLang,String engine, Callback callback) {
        String url = "https://simplytranslate.org/?engine=";

        if (engine.equals("google")) {
            url = url + "google";
        } else if(engine.equals("iciba")){
            url = url + "iciba";
        } else if(engine.equals("reverso")) {
            url = url + "reverso";
        } else {
            url = url + "google";
        }

        RequestBody formBody = new FormBody.Builder()
                .add("from", sourceLang)
                .add("to",targetLang)
                .add("text", text)
                .build();

        // Create the request
        Request request = new Request.Builder()
                .url(url) // Base URL
                .post(formBody) // POST method
                .build();

        // Execute the request asynchronously
        client.newCall(request).enqueue(callback);
    }
}

