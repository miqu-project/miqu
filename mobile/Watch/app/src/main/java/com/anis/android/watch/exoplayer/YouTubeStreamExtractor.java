package com.anis.android.watch.exoplayer;

import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class YouTubeStreamExtractor {
    private static final String TAG = "YouTubeStreamExtractor";
    private final JSONObject playerResponse;
    private final List<StreamInfo> playableStreams = new ArrayList<>();

    public YouTubeStreamExtractor(JSONObject playerResponse) {
        this.playerResponse = playerResponse;
    }

    /** Main entry point: only process "formats" array */
    public List<StreamInfo> extractAllStreams() {
        Log.d(TAG, "🚀 Starting YouTube stream extraction...");

        try {
            if (!checkPlayability()) return playableStreams;

            JSONObject streamingData = playerResponse.optJSONObject("streamingData");
            if (streamingData == null) {
                Log.e(TAG, "❌ No streamingData found");
                return playableStreams;
            }

            if (streamingData.has("formats")) {
                JSONArray formats = streamingData.getJSONArray("formats");
                Log.d(TAG, "📹 Found " + formats.length() + " format(s)");
                processFormatsArray(formats);
            } else {
                Log.w(TAG, "⚠️ No 'formats' array found — nothing to extract.");
            }

            logExtractionSummary();

        } catch (JSONException e) {
            Log.e(TAG, "❌ JSON error: " + e.getMessage(), e);
        } catch (Exception e) {
            Log.e(TAG, "❌ Extraction failed: " + e.getMessage(), e);
        }

        return playableStreams;
    }

    private boolean checkPlayability() throws JSONException {
        JSONObject status = playerResponse.optJSONObject("playabilityStatus");
        if (status == null) {
            Log.e(TAG, "❌ No playabilityStatus found");
            return false;
        }

        String playStatus = status.optString("status", "UNKNOWN");
        String reason = status.optString("reason", "");
        Log.d(TAG, "📋 Playability: " + playStatus + " " + reason);

        return "OK".equals(playStatus);
    }

    private void processFormatsArray(JSONArray formats) throws JSONException {
        for (int i = 0; i < formats.length(); i++) {
            JSONObject format = formats.getJSONObject(i);
            Log.d(TAG, "\n🎞 Processing format #" + i);

            StreamInfo info = extractStreamInfo(format, i);
            if (info != null && info.finalUrl != null) {
                playableStreams.add(info);
                Log.i(TAG, "✅ Added playable stream: " + info.qualityLabel + " (" + info.mimeType + ")");
            }
        }
    }

    private StreamInfo extractStreamInfo(JSONObject format, int index) throws JSONException {
        StreamInfo stream = new StreamInfo();
        stream.itag = format.optInt("itag");
        stream.mimeType = format.optString("mimeType");
        stream.qualityLabel = format.optString("qualityLabel", "");
        stream.quality = format.optString("quality", "");

        if (format.has("url")) {
            stream.type = StreamType.DIRECT;
            stream.finalUrl = format.getString("url");
            return stream;
        }

        if (format.has("signatureCipher")) {
            stream.type = StreamType.ENCRYPTED;
            try {
                JSONObject cipher = parseSignatureCipher(format.getString("signatureCipher"));
                stream.finalUrl = buildFinalUrl(cipher);
                return stream;
            } catch (Exception e) {
                Log.e(TAG, "❌ Failed to decrypt cipher: " + e.getMessage());
                stream.type = StreamType.ENCRYPTED_FAILED;
            }
        }

        return null;
    }

    private JSONObject parseSignatureCipher(String cipherText)
            throws UnsupportedEncodingException, JSONException {

        String[] parts = cipherText.split("&");
        String baseUrl = null;
        String encryptedSig = null;
        String sigParam = "sig";

        for (String param : parts) {
            if (param.startsWith("url="))
                baseUrl = URLDecoder.decode(param.substring(4), "UTF-8");
            else if (param.startsWith("s="))
                encryptedSig = param.substring(2);
            else if (param.startsWith("sp="))
                sigParam = param.substring(3);
        }

        if (baseUrl == null || encryptedSig == null)
            throw new JSONException("Missing URL or signature in cipher");

        JSONObject data = new JSONObject();
        data.put("baseUrl", baseUrl);
        data.put("encryptedSignature", encryptedSig);
        data.put("signatureParam", sigParam);
        return data;
    }

    private String buildFinalUrl(JSONObject cipher) throws JSONException {
        String baseUrl = cipher.getString("baseUrl");
        String sigParam = cipher.getString("signatureParam");
        String encrypted = cipher.getString("encryptedSignature");

        String decrypted = decryptSignature(encrypted);

        // clean potential wrong prefix
        decrypted = decrypted.replaceFirst("^=+", "");

        // append properly
        String finalUrl = baseUrl + "&" + sigParam + "=" + decrypted;
        Log.d(TAG, "🔗 Final URL: " + finalUrl.substring(0, Math.min(150, finalUrl.length())) + "...");
        return finalUrl;
    }

    /** Minimal static signature cipher — good for standard itag=18,22 */
    private String decryptSignature(String s) {
        try {
            String decoded = URLDecoder.decode(s, "UTF-8");
            char[] c = decoded.toCharArray();

            // Basic stable pattern for YouTube signatures (reverse, swap, slice)
            c = reverseArray(c);
            if (c.length > 25) c = swapCharacters(c, 0, 25);
            if (c.length > 3) c = Arrays.copyOfRange(c, 1, c.length);

            String result = new String(c).replaceFirst("^=+", "");
            Log.d(TAG, "✅ Decrypted signature: " + result);
            return result;
        } catch (Exception e) {
            Log.e(TAG, "⚠️ Signature decrypt failed: " + e.getMessage());
            return s;
        }
    }

    private char[] reverseArray(char[] a) {
        for (int i = 0; i < a.length / 2; i++) {
            char tmp = a[i];
            a[i] = a[a.length - 1 - i];
            a[a.length - 1 - i] = tmp;
        }
        return a;
    }

    private char[] swapCharacters(char[] array, int pos1, int pos2) {
        if (pos1 < array.length && pos2 < array.length) {
            char t = array[pos1];
            array[pos1] = array[pos2];
            array[pos2] = t;
        }
        return array;
    }

    private void logExtractionSummary() {
        Log.i(TAG, "\n🎉 EXTRACTION SUMMARY");
        Log.i(TAG, "====================");
        Log.i(TAG, "Total playable: " + playableStreams.size());
        for (StreamInfo s : playableStreams) {
            Log.i(TAG, "  • " + s.qualityLabel + " (" + s.mimeType + ")");
        }
    }

    // Data class
    public static class StreamInfo {
        public StreamType type;
        public String finalUrl;
        public String mimeType;
        public String quality;
        public String qualityLabel;
        public int itag;
    }

    public enum StreamType {
        DIRECT, ENCRYPTED, ENCRYPTED_FAILED
    }
}
