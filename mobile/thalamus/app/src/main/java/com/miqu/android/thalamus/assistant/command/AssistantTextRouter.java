package com.miqu.android.thalamus.assistant.command;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;

import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.VoicePlateActivity;

/**
 * Extracts incoming text from PROCESS_TEXT / TRANSLATE / SEND / VIEW intents
 * and forwards a formatted command directly into {@link VoicePlateActivity}.
 */
public final class AssistantTextRouter {

    private AssistantTextRouter() {
    }

    public static String extractText(@Nullable Intent intent) {
        if (intent == null) {
            return "";
        }
        CharSequence processText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        if (processText != null && processText.length() > 0) {
            return processText.toString().trim();
        }
        CharSequence extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (extraText != null && extraText.length() > 0) {
            return extraText.toString().trim();
        }
        Uri data = intent.getData();
        if (data != null && data.getLastPathSegment() != null) {
            return data.getLastPathSegment().trim();
        }
        return "";
    }

    public static void forwardToAssistant(Activity activity, String prefix, @Nullable Intent sourceIntent) {
        String text = extractText(sourceIntent);
        boolean isProcessText = sourceIntent != null
                && Intent.ACTION_PROCESS_TEXT.equals(sourceIntent.getAction());
        Intent assistIntent = new Intent(activity, VoicePlateActivity.class);
        assistIntent.putExtra(ThalamusContract.EXTRA_IS_PROCESS_TEXT, isProcessText);
        if (!text.isEmpty()) {
            String query = (prefix != null && !prefix.isEmpty()) ? prefix + " " + text : text;
            assistIntent.putExtra(ThalamusContract.EXTRA_INITIAL_QUERY, query);
        }
        if (isProcessText) {
            assistIntent.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT);
            activity.startActivity(assistIntent);
        } else {
            activity.startActivity(assistIntent);
            activity.setResult(Activity.RESULT_CANCELED);
        }
        activity.finish();
    }
}
