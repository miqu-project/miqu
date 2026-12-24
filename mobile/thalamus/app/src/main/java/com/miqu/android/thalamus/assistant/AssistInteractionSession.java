package com.miqu.android.thalamus.assistant;

import android.app.KeyguardManager;
import android.app.assist.AssistContent;
import android.app.assist.AssistStructure;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.miqu.android.thalamus.ThalamusContract;

public class AssistInteractionSession extends VoiceInteractionSession {
    public static final String ACTION_ASSIST_SCREENSHOT_READY =
            ThalamusContract.ACTION_ASSIST_SCREENSHOT_READY;
    public static final String ACTION_ASSIST_TEXT_BOUNDS_READY =
            ThalamusContract.ACTION_ASSIST_TEXT_BOUNDS_READY;
    public static final String EXTRA_SCREENSHOT_URI = "EXTRA_SCREENSHOT_URI";
    public static final String EXTRA_SESSION_TOKEN = "EXTRA_SESSION_TOKEN";
    public static final String EXTRA_ASSIST_WEB_URI = "EXTRA_ASSIST_WEB_URI";
    public static final String EXTRA_ASSIST_TEXT_NODES = "EXTRA_ASSIST_TEXT_NODES";

    private static final String SCREENSHOT_DIR = "images";
    private static final String SCREENSHOT_PREFIX = "assist_capture_";
    private static final String SCREENSHOT_EXT = ".jpg";

    public AssistInteractionSession(Context context) {
        super(context);
    } //Constructor


    private String TAG = "Assist Interaction Session";
    private volatile Uri screenShotUri = null;
    private volatile long currentSessionToken = 0L;
    private volatile long launchedSessionToken = 0L;
    private final ArrayList<AssistTextNode> currentSessionTextNodes = new ArrayList<>();
    private final ExecutorService screenshotExecutor = Executors.newSingleThreadExecutor();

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
        launchedSessionToken = 0L;
        screenShotUri = null;
        currentSessionTextNodes.clear();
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

        long token = ensureSessionToken();
        KeyguardManager keyguardManager = (KeyguardManager) getContext().getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguardManager == null || !keyguardManager.isDeviceLocked()) {
            ArrayList<AssistTextNode> extracted = new ArrayList<>();
            extractTextNodes(getContext(), state.getAssistStructure(), extracted);
            if (!extracted.isEmpty()) {
                currentSessionTextNodes.clear();
                currentSessionTextNodes.addAll(extracted);
            }
        }

        if (launchedSessionToken == token) {
            if (!currentSessionTextNodes.isEmpty()) {
                Intent boundsIntent = new Intent(ACTION_ASSIST_TEXT_BOUNDS_READY);
                boundsIntent.setPackage(getContext().getPackageName());
                boundsIntent.putExtra(EXTRA_SESSION_TOKEN, token);
                boundsIntent.putParcelableArrayListExtra(
                        EXTRA_ASSIST_TEXT_NODES, new ArrayList<>(currentSessionTextNodes));
                getContext().sendBroadcast(boundsIntent);
            }
            return;
        }
        launchedSessionToken = token;

        Bundle args = new Bundle();
        args.putLong(EXTRA_SESSION_TOKEN, token);
        if (keyguardManager == null || !keyguardManager.isDeviceLocked()) {
            Uri capturedUri = screenShotUri;
            if (capturedUri != null) {
                args.putString("imageStringConvertedUri", capturedUri.toString());
            }
            AssistContent assistContent =
                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
                            ? state.getAssistContent()
                            : null;
            Uri assistUri = resolveAssistUri(assistContent);
            if (assistUri != null) {
                args.putString(EXTRA_ASSIST_WEB_URI, assistUri.toString());
            }
            if (!currentSessionTextNodes.isEmpty()) {
                args.putParcelableArrayList(
                        EXTRA_ASSIST_TEXT_NODES, new ArrayList<>(currentSessionTextNodes));
            }
        }

        Intent intent = new Intent(getContext(), VoicePlateActivity.class);
        Log.d("AISession", "Launching Voice Plate");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(VoicePlateActivity.EXTRA_ARGS, args);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startAssistantActivity(intent);
        } else {
            startVoiceActivity(intent);
        }
    }

    @Nullable
    private static Uri resolveAssistUri(@Nullable AssistContent assistContent) {
        if (assistContent == null) {
            return null;
        }
        Uri webUri = assistContent.getWebUri();
        if (webUri != null && !webUri.toString().trim().isEmpty()) {
            return webUri;
        }
        Intent contentIntent = assistContent.getIntent();
        if (contentIntent != null) {
            Uri dataUri = contentIntent.getData();
            if (dataUri != null) {
                String scheme = dataUri.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    return dataUri;
                }
            }
        }
        return null;
    }

    private static void extractTextNodes(
            @NonNull Context context,
            @Nullable AssistStructure structure,
            @NonNull List<AssistTextNode> outNodes
    ) {
        if (structure == null) {
            return;
        }
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int screenWidth = dm.widthPixels;
        int screenHeight = dm.heightPixels;
        int windowCount = structure.getWindowNodeCount();
        for (int i = 0; i < windowCount; i++) {
            AssistStructure.WindowNode wn = structure.getWindowNodeAt(i);
            if (wn == null) {
                continue;
            }
            Matrix rootMatrix = new Matrix();
            rootMatrix.setTranslate(wn.getLeft(), wn.getTop());
            collectTextNodes(
                    wn.getRootViewNode(),
                    rootMatrix,
                    screenWidth,
                    screenHeight,
                    outNodes);
        }
    }

    private static void collectTextNodes(
            @Nullable AssistStructure.ViewNode node,
            @NonNull Matrix parentMatrix,
            int screenWidth,
            int screenHeight,
            @NonNull List<AssistTextNode> outNodes
    ) {
        if (node == null || node.getVisibility() != View.VISIBLE || node.getAlpha() <= 0f) {
            return;
        }
        Matrix nodeMatrix = new Matrix(parentMatrix);
        nodeMatrix.preTranslate(node.getLeft(), node.getTop());
        Matrix localTransform = node.getTransformation();
        if (localTransform != null && !localTransform.isIdentity()) {
            nodeMatrix.preConcat(localTransform);
        }

        int width = node.getWidth();
        int height = node.getHeight();
        String className = node.getClassName();
        boolean isNonTextWidget = className != null && (
                className.endsWith("ImageView")
                        || className.endsWith("ImageButton")
                        || className.endsWith("ProgressBar")
                        || className.endsWith("SeekBar"));

        CharSequence text = node.getText();
        String trimmed = text != null ? text.toString().trim() : "";
        boolean fromHint = false;
        if (trimmed.isEmpty() && node.getHint() != null) {
            trimmed = node.getHint().toString().trim();
            fromHint = !trimmed.isEmpty();
        }
        if (trimmed.isEmpty() && className != null && className.contains("EditText")
                && node.getContentDescription() != null) {
            trimmed = node.getContentDescription().toString().trim();
            fromHint = !trimmed.isEmpty();
        }

        int textColor = node.getTextColor();
        float textSize = node.getTextSize();
        int[] baselines = node.getTextLineBaselines();
        boolean hasInvisibleTextColor = !fromHint
                && textColor != AssistStructure.ViewNode.TEXT_COLOR_UNDEFINED
                && Color.alpha(textColor) <= 10;
        boolean hasZeroTextSize = textSize <= 0f
                && className != null
                && (className.contains("TextView") || className.contains("BubbleTextView"));
        boolean hasZeroLaidOutLines = !fromHint && baselines != null && baselines.length == 0;

        if (!isNonTextWidget
                && !hasInvisibleTextColor
                && !hasZeroTextSize
                && !hasZeroLaidOutLines
                && width > 0 && height > 0 && !trimmed.isEmpty()) {
            RectF mapped = new RectF(0f, 0f, width, height);
            nodeMatrix.mapRect(mapped);
            int left = Math.round(mapped.left);
            int top = Math.round(mapped.top);
            int right = Math.round(mapped.right);
            int bottom = Math.round(mapped.bottom);
            if (right > left && bottom > top
                    && right > 0 && bottom > 0 && left < screenWidth && top < screenHeight) {
                int firstBaseline = (baselines != null && baselines.length > 0) ? baselines[0] : -1;
                int lastBaseline = (baselines != null && baselines.length > 0)
                        ? baselines[baselines.length - 1]
                        : -1;
                int lineCount = baselines != null ? baselines.length : 0;
                boolean centerAligned = className != null && (
                        className.endsWith("Button")
                                || className.contains("Chip")
                                || className.contains("Tab"));
                outNodes.add(new AssistTextNode(
                        new Rect(left, top, right, bottom),
                        trimmed,
                        textSize,
                        node.getTextStyle(),
                        textColor,
                        node.getTextBackgroundColor(),
                        firstBaseline,
                        lastBaseline,
                        lineCount,
                        centerAligned));
            }
        }

        Matrix childMatrix = new Matrix(nodeMatrix);
        childMatrix.preTranslate(-node.getScrollX(), -node.getScrollY());
        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            collectTextNodes(
                    node.getChildAt(i),
                    childMatrix,
                    screenWidth,
                    screenHeight,
                    outNodes);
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
        // Screen-off voice recognition cannot submit new VoiceInteractor commands because
        // getVoiceInteractor() returns null in that state.
    }

}