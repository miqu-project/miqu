package com.anis.android.search.assistant;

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
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Objects;

public class AssistInteractionSession extends VoiceInteractionSession {
    public AssistInteractionSession(Context context) {
        super(context);
    } //Constructor


    private String TAG = "Assist Interaction Session";
    private  Uri screenShotUri=null;
    private StringBuilder collectedTextBuilder = new StringBuilder(); // To store concatenated text
//    private String onScreenUrl="";

    @Override
    public void onCreate() {
        super.onCreate();
    }

    @Override
    public void onHandleScreenshot(@Nullable Bitmap screenshot) {
        super.onHandleScreenshot(screenshot);
        if (screenshot!=null) {
            File cachePath = new File(getContext().getCacheDir(), "images");
            cachePath.mkdirs();
            File file = new File(cachePath, "image.png");
            FileOutputStream stream = null;
            try {
                stream = new FileOutputStream(file);
            } catch (FileNotFoundException e) {
                throw new RuntimeException(e);
            }
            screenshot.compress(Bitmap.CompressFormat.PNG, 50, stream);
            try {
                stream.close();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            screenShotUri = Uri.fromFile(file);
        }
    }

    @Override
    public void onPrepareShow(Bundle args, int showFlags) {
        super.onPrepareShow(args, showFlags);
        Log.d("Session","OnPrepareShow: Pass");
        setUiEnabled(false);
    }

    @Override
    public void onShow(Bundle args, int showFlags) {
        closeSystemDialogs();
    }
    @Override
    public void onDestroy() {
        super.onDestroy();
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
        KeyguardManager keyguardManager = (KeyguardManager) getContext().getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguardManager != null) {
            if (!keyguardManager.isDeviceLocked()) {
                if (state.getAssistStructure() != null) {
                    collectedTextBuilder.setLength(0);
                    String collectedText;
                    int windowNodeCount = state.getAssistStructure().getWindowNodeCount();
                    if (windowNodeCount > 0) {
                        AssistStructure.WindowNode windowNode = Objects.requireNonNull(state.getAssistStructure()).getWindowNodeAt(0);
                        logViewHierarchy(windowNode.getRootViewNode(), 0);
                        collectedText = collectedTextBuilder.toString();
                    } else {
                        collectedText = "No UI text obtained. Try after a few seconds.";
                    }
                    args.putString("collected_text", collectedText);
                    args.putString("imageStringConvertedUri", String.valueOf(screenShotUri));
                }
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