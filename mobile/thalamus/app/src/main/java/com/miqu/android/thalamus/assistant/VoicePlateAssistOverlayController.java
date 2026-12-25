package com.miqu.android.thalamus.assistant;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.util.DisplayMetrics;
import android.view.Menu;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;

import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.core.CoreUtils;
import com.miqu.android.thalamus.textprocessors.translate.TranslateClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages the on-screen assist text overlay (circle-to-select, live screen translation)
 * and the detected web-URI chip/menu in VoicePlateActivity.
 */
final class VoicePlateAssistOverlayController {

    interface Host {
        void onTapOutside();
        void onExitVoiceModeForOverlay();
        void onCircleTextSelected(@NonNull String text);
        void onCircleImageCropRequested(@NonNull Rect selectionScreenRect);
        void onAskLinkInInput(@NonNull String webUri);
    }

    private final Activity activity;
    private final Host host;
    @Nullable private final AssistTextOverlayView overlayView;
    @Nullable private final View assistUriChip;
    @Nullable private final TextView assistUriChipText;

    @Nullable private String assistWebUri = null;
    private final List<AssistTextNode> assistTextNodes = new ArrayList<>();
    private boolean overlayVisible = false;
    private boolean textTranslated = false;
    private int translateGeneration = 0;

    VoicePlateAssistOverlayController(
            @NonNull Activity activity,
            @NonNull Host host,
            @Nullable AssistTextOverlayView overlayView,
            @Nullable View assistUriChip,
            @Nullable TextView assistUriChipText
    ) {
        this.activity = activity;
        this.host = host;
        this.overlayView = overlayView;
        this.assistUriChip = assistUriChip;
        this.assistUriChipText = assistUriChipText;

        wire();
    }

    private void wire() {
        if (assistUriChip != null) {
            assistUriChip.setOnClickListener(this::showAssistUriMenu);
        }
        if (overlayView != null) {
            overlayView.setOnTapOutsideListener(host::onTapOutside);
            overlayView.setOnCircleSelectedListener((selectedText, selectionScreenRect) -> {
                host.onExitVoiceModeForOverlay();
                if (!selectedText.isEmpty()) {
                    host.onCircleTextSelected(selectedText);
                    return;
                }
                host.onCircleImageCropRequested(selectionScreenRect);
            });
        }
    }

    void setSystemBarInsets(int left, int top, int right, int bottom) {
        if (overlayView != null) {
            overlayView.setSystemBarInsets(left, top, right, bottom);
        }
    }

    void updateForIntent(@Nullable String webUri, @Nullable ArrayList<AssistTextNode> textNodes) {
        this.assistWebUri = (webUri != null && !webUri.trim().isEmpty()) ? webUri.trim() : null;
        updateAssistUriChip();
        assistTextNodes.clear();
        if (textNodes != null) {
            assistTextNodes.addAll(textNodes);
        }
        overlayVisible = false;
        textTranslated = false;
        translateGeneration++;
        if (overlayView != null) {
            overlayView.setShowTestLabels(false);
            overlayView.setTextNodes(textNodes);
        }
    }

    void onLateTextBoundsReady(@Nullable ArrayList<AssistTextNode> lateNodes, boolean isFullHeight) {
        if (overlayView == null || lateNodes == null || lateNodes.isEmpty()) {
            return;
        }
        assistTextNodes.clear();
        assistTextNodes.addAll(lateNodes);
        textTranslated = false;
        translateGeneration++;
        overlayView.setTextNodes(lateNodes);
        overlayView.setShowTestLabels(overlayVisible && !isFullHeight);
        if (overlayVisible && !isFullHeight) {
            translateScreenNodes();
        }
    }

    /**
     * Extracts text directly from the current session's AssistStructure nodes.
     * When {@code normalizedCropRect} is non-null, only nodes intersecting that region are returned.
     */
    @NonNull
    String extractAssistText(@Nullable RectF normalizedCropRect) {
        if (assistTextNodes.isEmpty()) {
            return "";
        }
        Rect cropScreenRect = null;
        if (normalizedCropRect != null) {
            DisplayMetrics realMetrics = new DisplayMetrics();
            WindowManager wm = (WindowManager) activity.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && wm.getDefaultDisplay() != null) {
                wm.getDefaultDisplay().getRealMetrics(realMetrics);
            } else {
                realMetrics = activity.getResources().getDisplayMetrics();
            }
            int displayW = Math.max(1, realMetrics.widthPixels);
            int displayH = Math.max(1, realMetrics.heightPixels);
            cropScreenRect = new Rect(
                    Math.round(normalizedCropRect.left * displayW),
                    Math.round(normalizedCropRect.top * displayH),
                    Math.round(normalizedCropRect.right * displayW),
                    Math.round(normalizedCropRect.bottom * displayH)
            );
        }
        StringBuilder sb = new StringBuilder();
        for (AssistTextNode node : assistTextNodes) {
            if (node == null || node.text == null) {
                continue;
            }
            if (cropScreenRect != null && !Rect.intersects(cropScreenRect, node.bounds)) {
                continue;
            }
            String trimmed = node.text.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(trimmed);
        }
        return sb.toString();
    }

    void setFullHeight(boolean fullHeight) {
        if (overlayView != null) {
            overlayView.setVisibility(fullHeight ? View.GONE : View.VISIBLE);
            overlayView.setShowTestLabels(!fullHeight && overlayVisible);
        }
    }

    void toggleTranslateOverlay() {
        if (overlayView != null && overlayView.hasTextBounds()) {
            overlayVisible = !overlayVisible;
            overlayView.setShowTestLabels(overlayVisible);
            if (overlayVisible && !textTranslated) {
                translateScreenNodes();
            }
        } else {
            Toast.makeText(activity, "No screen text detected", Toast.LENGTH_SHORT).show();
        }
    }

    private void translateScreenNodes() {
        if (overlayView == null || !overlayView.hasTextBounds()) {
            return;
        }
        final List<String> rawValues = overlayView.getTextValues();
        if (rawValues.isEmpty()) {
            return;
        }
        final List<String> uniqueTexts = new ArrayList<>();
        final Map<String, Integer> uniqueIndexByText = new HashMap<>();
        final int[] nodeToUniqueIndex = new int[rawValues.size()];
        for (int i = 0; i < rawValues.size(); i++) {
            String normalized = rawValues.get(i).replaceAll("\\r?\\n+", " ").trim();
            Integer idx = uniqueIndexByText.get(normalized);
            if (idx == null) {
                idx = uniqueTexts.size();
                uniqueIndexByText.put(normalized, idx);
                uniqueTexts.add(normalized);
            }
            nodeToUniqueIndex[i] = idx;
        }

        StringBuilder payload = new StringBuilder();
        for (int i = 0; i < uniqueTexts.size(); i++) {
            if (i > 0) {
                payload.append('\n');
            }
            payload.append(uniqueTexts.get(i));
        }

        SharedPreferences prefs = activity.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String targetLang = prefs.getString(
                ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_CODE, "as");
        String engine = prefs.getString(
                ThalamusContract.KEY_SAVED_TRANSLATION_ENGINE, "google");
        final int generation = translateGeneration;

        new TranslateClient().translateText(
                payload.toString(),
                "auto",
                targetLang,
                engine,
                new TranslateClient.TranslateCallback() {
                    @Override
                    public void onSuccess(String translatedText) {
                        activity.runOnUiThread(() -> {
                            if (activity.isFinishing() || activity.isDestroyed()
                                    || generation != translateGeneration
                                    || overlayView == null) {
                                return;
                            }
                            String[] lines = translatedText != null
                                    ? translatedText.split("\\r?\\n", -1)
                                    : new String[0];
                            List<String> mapped = new ArrayList<>(rawValues.size());
                            for (int i = 0; i < rawValues.size(); i++) {
                                int uIdx = nodeToUniqueIndex[i];
                                String translated = (uIdx >= 0 && uIdx < lines.length && !lines[uIdx].trim().isEmpty())
                                        ? lines[uIdx].trim()
                                        : rawValues.get(i);
                                mapped.add(translated);
                            }
                            textTranslated = true;
                            overlayView.setDisplayLabels(mapped);
                        });
                    }

                    @Override
                    public void onError(String message) {
                        activity.runOnUiThread(() -> {
                            if (activity.isFinishing() || activity.isDestroyed()
                                    || generation != translateGeneration
                                    || overlayView == null) {
                                return;
                            }
                            overlayVisible = false;
                            overlayView.setShowTestLabels(false);
                            Toast.makeText(activity,
                                    message != null ? message : "Translation failed",
                                    Toast.LENGTH_SHORT).show();
                        });
                    }
                });
    }

    private void updateAssistUriChip() {
        if (assistUriChip == null || assistUriChipText == null) {
            return;
        }
        if (assistWebUri == null || assistWebUri.isEmpty()) {
            assistUriChip.setVisibility(View.GONE);
            return;
        }
        assistUriChipText.setText(formatAssistUriLabel(assistWebUri));
        assistUriChip.setVisibility(View.VISIBLE);
    }

    private static String formatAssistUriLabel(@NonNull String uriString) {
        try {
            Uri uri = Uri.parse(uriString);
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) {
                return host.startsWith("www.") ? host.substring(4) : host;
            }
        } catch (Exception ignored) {
        }
        return uriString;
    }

    private void showAssistUriMenu(View anchor) {
        if (assistWebUri == null || assistWebUri.isEmpty()) {
            return;
        }
        PopupMenu popup = new PopupMenu(activity, anchor);
        final int menuAsk = 1;
        final int menuCopy = 2;
        final int menuShare = 3;
        final int menuOpen = 4;
        popup.getMenu().add(Menu.NONE, menuAsk, 0, "Ask Thalamus about this link");
        popup.getMenu().add(Menu.NONE, menuCopy, 1, "Copy link");
        popup.getMenu().add(Menu.NONE, menuShare, 2, "Share link");
        popup.getMenu().add(Menu.NONE, menuOpen, 3, "Open in browser");
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == menuAsk) {
                host.onAskLinkInInput(assistWebUri);
                return true;
            } else if (id == menuCopy) {
                CoreUtils.copyToClipboard(activity, "Link", assistWebUri, false);
                Toast.makeText(activity, "Link copied", Toast.LENGTH_SHORT).show();
                return true;
            } else if (id == menuShare) {
                CoreUtils.shareText(activity, assistWebUri, "Share link");
                return true;
            } else if (id == menuOpen) {
                try {
                    activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(assistWebUri)));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(activity, "No browser found to open link", Toast.LENGTH_SHORT).show();
                }
                return true;
            }
            return false;
        });
        popup.show();
    }
}
