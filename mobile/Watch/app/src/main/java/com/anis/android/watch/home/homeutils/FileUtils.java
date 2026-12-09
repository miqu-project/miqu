package com.anis.android.watch.home.homeutils;

import android.content.Context;

import com.anis.android.watch.R;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public class FileUtils {

    public static String loadHtmlFromRaw(Context context) {
        try (InputStream inputStream = context.getResources().openRawResource(R.raw.youtube_player);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {

            StringBuilder sb = new StringBuilder();
            String line;

            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }

            return sb.toString();

        } catch (IOException e) {
            e.printStackTrace();
            return "<html><body>Error loading player</body></html>";
        }
    }
}
