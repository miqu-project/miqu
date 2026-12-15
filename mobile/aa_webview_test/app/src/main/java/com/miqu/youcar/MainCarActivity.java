package com.miqu.youcar;

import android.os.Bundle;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;

import com.google.android.apps.auto.sdk.CarActivity;
import com.google.android.apps.auto.sdk.CarUiController;

public class MainCarActivity extends CarActivity {
    private static final String CAR_HOME_URL = "file:///android_asset/car.html";

    private WebView webView;

    @Override
    public void onCreate(Bundle bundle) {
        super.onCreate(bundle);

        CarUiController carUiController = getCarUiController();
        carUiController.getStatusBarController().setTitle("YouCar");

        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        YouCarPrefs prefs = new YouCarPrefs(this);
        webView = YouCarWebViewHelper.createConfiguredWebView(this, root, prefs, CAR_HOME_URL, true);
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);

        if ("direct".equals(prefs.getStartMode())) {
            webView.loadUrl(prefs.getHomeUrl());
        } else {
            webView.loadUrl(CAR_HOME_URL);
        }
    }

    @Override
    public void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
