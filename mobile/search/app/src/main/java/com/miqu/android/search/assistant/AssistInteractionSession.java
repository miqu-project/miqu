package com.miqu.android.search.assistant;

import android.app.KeyguardManager;
import android.app.assist.AssistStructure;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AssistInteractionSession extends VoiceInteractionSession {
    public static final String ACTION_ASSIST_SCREENSHOT_READY =
            "com.miqu.android.search.assistant.ASSIST_SCREENSHOT_READY";
    public static final String EXTRA_SCREENSHOT_URI = "EXTRA_SCREENSHOT_URI";
    public static final String EXTRA_SESSION_TOKEN = "EXTRA_SESSION_TOKEN";

    private static final String SCREENSHOT_DIR = "images";
    private static final String SCREENSHOT_PREFIX = "assist_capture_";
    private static final String SCREENSHOT_EXT = ".jpg";

    public AssistInteractionSession(Context context) {
        super(context);
    } //Constructor


    private String TAG = "Assist Interaction Session";
    private volatile Uri screenShotUri = null;
    private volatile long currentSessionToken = 0L;
    private final ExecutorService screenshotExecutor = Executors.newSingleThreadExecutor();
    private StringBuilder collectedTextBuilder = new StringBuilder(); // To store concatenated text
//    private String onScreenUrl="";

    public static File getScreenshotFile(Context context, long sessionToken) {
        File cachePath = new File(context.getCacheDir(), SCREENSHOT_DIR);
        return new File(cachePath, SCREENSHOT_PREFIX + sessionToken + SCREENSHOT_EXT);
    }

    private long ensureSessionToken() {
        if (currentSessionToken == 0L) {
            currentSessionToken = System.nanoTime();
        }
        return currentSessionToken;
    }

    @Override
    public void onCreate() {
        super.onCreate();
    }

    @Override
    public void onHandleScreenshot(@Nullable Bitmap screenshot) {
        super.onHandleScreenshot(screenshot);
        if (screenshot == null) {
            screenShotUri = null;
            Log.w(TAG, "onHandleScreenshot received null bitmap (possibly FLAG_SECURE or locked screen)");
            return;
        }
        final long token = ensureSessionToken();
        final Bitmap copy = screenshot.copy(Bitmap.Config.ARGB_8888, false);
        final Bitmap bitmapToSave = (copy != null) ? copy : screenshot;
        screenshotExecutor.execute(() -> {
            File cachePath = new File(getContext().getCacheDir(), SCREENSHOT_DIR);
            if (!cachePath.exists() && !cachePath.mkdirs()) {
                Log.e(TAG, "Failed to create screenshot cache directory");
                if (copy != null) copy.recycle();
                return;
            }
            cleanupOldScreenshots(cachePath, token);
            File finalFile = getScreenshotFile(getContext(), token);
            File tempFile = new File(cachePath, SCREENSHOT_PREFIX + token + ".tmp");
            try (FileOutputStream stream = new FileOutputStream(tempFile)) {
                boolean ok = bitmapToSave.compress(Bitmap.CompressFormat.JPEG, 92, stream);
                stream.flush();
                if (!ok || !tempFile.renameTo(finalFile)) {
                    Log.e(TAG, "Failed to save assist screenshot");
                    tempFile.delete();
                    return;
                }
                Uri uri = Uri.fromFile(finalFile);
                if (currentSessionToken == token) {
                    screenShotUri = uri;
                }
                Intent readyIntent = new Intent(ACTION_ASSIST_SCREENSHOT_READY);
                readyIntent.setPackage(getContext().getPackageName());
                readyIntent.putExtra(EXTRA_SCREENSHOT_URI, uri.toString());
                readyIntent.putExtra(EXTRA_SESSION_TOKEN, token);
                getContext().sendBroadcast(readyIntent);
            } catch (IOException e) {
                Log.e(TAG, "Error saving assist screenshot", e);
                tempFile.delete();
            } finally {
                if (copy != null) {
                    copy.recycle();
                }
            }
        });
    }

    private void cleanupOldScreenshots(File cachePath, long keepToken) {
        File[] files = cachePath.listFiles();
        if (files == null) return;
        String keepName = SCREENSHOT_PREFIX + keepToken + SCREENSHOT_EXT;
        for (File f : files) {
            String name = f.getName();
            if (name.startsWith(SCREENSHOT_PREFIX) && !name.equals(keepName)) {
                f.delete();
            }
        }
    }

    @Override
    public void onPrepareShow(Bundle args, int showFlags) {
        super.onPrepareShow(args, showFlags);
        currentSessionToken = System.nanoTime();
        screenShotUri = null;
        Log.d("Session","OnPrepareShow: Pass");
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            setUiEnabled(false);
        }
    }

    @Override
    public void onShow(Bundle args, int showFlags) {
        closeSystemDialogs();
    }


    @Override
    public void onHandleAssist(@NonNull AssistState state) {
        super.onHandleAssist(state);

        //check if the current view has url.
//        Uri uri = Objects.requireNonNull(state.getAssistContent()).getWebUri();
//        if (uri!=null) {
//            onScreenUrl =  String.valueOf(state.getAssistContent().getWebUri());
//        }

        Bundle args = new Bundle();
        long token = ensureSessionToken();
        args.putLong(EXTRA_SESSION_TOKEN, token);
        KeyguardManager keyguardManager = (KeyguardManager) getContext().getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguardManager == null || !keyguardManager.isDeviceLocked()) {
            Uri capturedUri = screenShotUri;
            if (capturedUri != null) {
                args.putString("imageStringConvertedUri", capturedUri.toString());
            }
            android.app.assist.AssistStructure assistStructure =
                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
                            ? state.getAssistStructure()
                            : null;
            if (assistStructure != null) {
                collectedTextBuilder.setLength(0);
                String collectedText;
                int windowNodeCount = assistStructure.getWindowNodeCount();
                if (windowNodeCount > 0) {
                    AssistStructure.WindowNode windowNode = assistStructure.getWindowNodeAt(0);
                    logViewHierarchy(windowNode.getRootViewNode(), 0);
                    collectedText = collectedTextBuilder.toString();
                } else {
                    collectedText = "No UI text obtained. Try after a few seconds.";
                }
                args.putString("collected_text", collectedText);
            }
        }

        Intent intent = new Intent(getContext(), VoicePlateActivity.class);
        Log.d("AISession", "Launching Voice Plate");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(VoicePlateActivity.EXTRA_ARGS, args);
        startVoiceActivity(intent);
//The following is for Android 14
//        int startX = 100;
//        int startY = 100;
//        int width = 300;
//        int height = 300;
//        ActivityOptions options = ActivityOptions.makeClipRevealAnimation(null, startX, startY, width, height);
//        startAssistantActivity(intent, options.toBundle());
    }

    private void logViewHierarchy(AssistStructure.ViewNode node, int depth) {
        if (node == null) return;
//        ViewStructure.HtmlInfo htmlInfo = node.getHtmlInfo();
//        if (htmlInfo != null) {
//            List<Pair<String, String>> attributes = htmlInfo.getAttributes();
//
//
//            // Iterate through the list of attributes
//            for (Pair<String, String> attribute : attributes) {
//                String name = attribute.first;  // Key of the attribute e.g. "type"
//                String value = attribute.second; // Value of the attribute e.g. "password"
//                if ("type".equalsIgnoreCase(name) && "password".equalsIgnoreCase(value)) {
//                    Log.d("Need autofill for:",  onScreenUrl + " in " + name + " : " + value + "Depth is: " + depth);
//                    break; // Optionally break if only one password field needs to be detected
//                }
//            }
//        }
//
//

        if (node.getText() != null && !node.getText().toString().trim().isEmpty()) {
            String text = node.getText().toString().trim();
            collectedTextBuilder.append(text).append("\n");
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            logViewHierarchy(node.getChildAt(i), depth + 1);
        }
    }

    @Override
    public void onLockscreenShown() {
        super.onLockscreenShown();
    }

    @Override
    public void onHide() {
        super.onHide();
        currentSessionToken = 0L;
        screenShotUri = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        screenshotExecutor.shutdown();
    }



    @Override
    public void onRequestCommand(CommandRequest request) {
        //To implement these, use getVoiceInteractor from VoicePlateActivity. But problem is that, the voice recognition does not work
        //if device screen is off because in that state getVoiceInteractor returns null. So, new request can't be sumitted.
//        String command = request.getCommand();
//        if (command.equals("hello")) {
//            Bundle resultData = new Bundle();
//            resultData.putString("RESPONSE", "Hello There. How Can I help you.");
//            request.sendResult(resultData);
//        } else {
//            request.sendResult(null);
//        }


        //From VoicePlate, construct a VoiceInteractor.commandRequest
        // by passing query string and null as args bundle. then get voiceInteractor and submit request.
        //use the result inside the request constructor.
    }

}