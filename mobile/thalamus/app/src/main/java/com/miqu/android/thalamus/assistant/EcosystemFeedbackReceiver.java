package com.miqu.android.thalamus.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.service.ProcessInputService;

/**
 * Receives structured status/feedback broadcasts from other Miqu ecosystem apps
 * (e.g. Watch, Reader, Gallery, Recitation) and routes them into Thalamus's
 * chat UI and TTS pipeline via {@link ProcessInputService}.
 *
 * <p>Contract:
 * <ul>
 *   <li>Action: {@link #ACTION_ECOSYSTEM_FEEDBACK}</li>
 *   <li>Target package: {@code com.miqu.android.thalamus}</li>
 *   <li>Extras: {@link #EXTRA_SOURCE}, {@link #EXTRA_STATUS}, {@link #EXTRA_MESSAGE},
 *       optional {@link #EXTRA_CLOSE_ASSISTANT}</li>
 * </ul>
 */
public class EcosystemFeedbackReceiver extends BroadcastReceiver {
    private static final String TAG = "EcosystemFeedback";

    public static final String ACTION_ECOSYSTEM_FEEDBACK = ThalamusContract.ACTION_ECOSYSTEM_FEEDBACK;
    public static final String EXTRA_SOURCE = "source";
    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_MESSAGE = "message";
    public static final String EXTRA_CLOSE_ASSISTANT = "close_assistant";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_ECOSYSTEM_FEEDBACK.equals(intent.getAction())) {
            return;
        }
        String message = intent.getStringExtra(EXTRA_MESSAGE);
        if (message == null || message.trim().isEmpty()) {
            return;
        }
        String source = intent.getStringExtra(EXTRA_SOURCE);
        String status = intent.getStringExtra(EXTRA_STATUS);
        boolean closeAssistant = intent.getBooleanExtra(EXTRA_CLOSE_ASSISTANT, false);

        Log.d(TAG, "Feedback from " + source + " [" + status + "]: " + message);

        Intent processIntent = new Intent(context, ProcessInputService.class);
        processIntent.setAction(ThalamusContract.ACTION_DELIVER_FEEDBACK);
        processIntent.putExtra(EXTRA_SOURCE, source != null ? source.trim() : "");
        processIntent.putExtra(EXTRA_STATUS, status != null ? status.trim() : "info");
        processIntent.putExtra(EXTRA_MESSAGE, message.trim());
        processIntent.putExtra(EXTRA_CLOSE_ASSISTANT, closeAssistant);
        try {
            context.startService(processIntent);
        } catch (Exception e) {
            Log.w(TAG, "Unable to start ProcessInputService for feedback; broadcasting directly to UI", e);
            Intent uiBroadcast = new Intent(ThalamusContract.ACTION_RESPONSE_TO_ASSIST);
            uiBroadcast.putExtra(ThalamusContract.EXTRA_RESPONSE, formatFeedbackMessage(source, message));
            uiBroadcast.setPackage(context.getPackageName());
            context.sendBroadcast(uiBroadcast);
            if (closeAssistant) {
                Intent closeBroadcast = new Intent(ThalamusContract.ACTION_RESPONSE_TO_ASSIST);
                closeBroadcast.putExtra(ThalamusContract.EXTRA_COMMAND, ThalamusContract.CMD_CLOSE_VOICE_PLATE);
                closeBroadcast.setPackage(context.getPackageName());
                context.sendBroadcast(closeBroadcast);
            }
        }
    }

    public static String formatFeedbackMessage(String source, String message) {
        String cleanMsg = message != null ? message.trim() : "";
        String cleanSource = source != null ? source.trim() : "";
        if (cleanSource.isEmpty() || cleanMsg.toLowerCase().startsWith(cleanSource.toLowerCase())) {
            return cleanMsg;
        }
        return cleanSource + ": " + cleanMsg;
    }
}
