package com.miqu.android.services.sync;

import android.accessibilityservice.AccessibilityService;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

public class RemoteTypeAccessibilityService extends AccessibilityService {
    private static volatile RemoteTypeAccessibilityService instance;

    public static boolean isServiceEnabled() {
        return instance != null;
    }

    public static boolean injectText(String text, String[] outError) {
        RemoteTypeAccessibilityService svc = instance;
        if (svc == null) {
            if (outError != null && outError.length > 0) {
                outError[0] = "Enable MiquSync Remote Type in Android Accessibility settings";
            }
            return false;
        }
        if (text == null || text.isEmpty()) {
            if (outError != null && outError.length > 0) {
                outError[0] = "Empty text";
            }
            return false;
        }

        AccessibilityNodeInfo root = null;
        AccessibilityNodeInfo focused = null;
        try {
            focused = svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focused == null) {
                root = svc.getRootInActiveWindow();
                if (root != null) {
                    focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                }
            }
            if (focused == null) {
                if (outError != null && outError.length > 0) {
                    outError[0] = "No focused text input on screen";
                }
                return false;
            }

            boolean showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focused.isShowingHintText();
            CharSequence existing = showingHint ? "" : focused.getText();
            String base = existing != null ? existing.toString() : "";

            int selStart = focused.getTextSelectionStart();
            int selEnd = focused.getTextSelectionEnd();
            String newText;
            int newCursor;
            if (selStart >= 0 && selEnd >= selStart && selEnd <= base.length()) {
                newText = base.substring(0, selStart) + text + base.substring(selEnd);
                newCursor = selStart + text.length();
            } else {
                newText = base + text;
                newCursor = newText.length();
            }

            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText);
            boolean ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            if (ok) {
                Bundle selArgs = new Bundle();
                selArgs.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, newCursor);
                selArgs.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, newCursor);
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs);
            } else if (outError != null && outError.length > 0) {
                outError[0] = "Focused field rejected text input";
            }
            return ok;
        } catch (Exception e) {
            if (outError != null && outError.length > 0) {
                outError[0] = e.getMessage() != null ? e.getMessage() : "Accessibility inject failed";
            }
            return false;
        } finally {
            if (focused != null) focused.recycle();
            if (root != null) root.recycle();
        }
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No continuous event monitoring needed; on-demand FOCUS_INPUT lookup only.
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }
}
