package com.miqu.android.gallery.viewers;

import android.view.View;

public interface ViewerInteractionListener {
    void onRequireViewPagerSwipeDisable(boolean required);
    void onRequestFullScreen(boolean fullscreen, boolean includeStatusBar);
    void onRequestShowStatusBar(boolean showStatusBar);
    void onRequestDarkMode(boolean dark);
    void onShareSharedView(View sharedViewFromFragment);
    void onTransparencyRequested(float alpha);
}