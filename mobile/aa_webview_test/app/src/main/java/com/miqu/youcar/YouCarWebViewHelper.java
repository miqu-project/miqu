package com.miqu.youcar;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

public final class YouCarWebViewHelper {
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    private static final String FLOATING_NAV_JS =
            "(function(){"
            + "if(window.__youcarNav||!window.YouCar)return;"
            + "window.__youcarNav=true;"
            + "var d=document.createElement('div');"
            + "d.id='youcar-float-nav';"
            + "d.style.cssText='position:fixed;bottom:16px;left:16px;z-index:2147483647;display:flex;gap:8px;padding:8px 10px;"
            + "border-radius:999px;background:rgba(15,23,42,0.82);backdrop-filter:blur(12px);border:1px solid rgba(255,255,255,0.16);"
            + "box-shadow:0 8px 24px rgba(0,0,0,0.45);font-family:system-ui,-apple-system,sans-serif;';"
            + "function mk(lbl,fn){"
            + "var b=document.createElement('button');"
            + "b.textContent=lbl;"
            + "b.style.cssText='border:0;background:rgba(255,255,255,0.1);color:#f8fafc;padding:8px 14px;border-radius:999px;"
            + "font-size:13px;font-weight:600;cursor:pointer;line-height:1;';"
            + "b.onclick=function(e){e.stopPropagation();fn();};"
            + "return b;"
            + "}"
            + "d.appendChild(mk('Home',function(){window.YouCar.goHome();}));"
            + "d.appendChild(mk('Back',function(){window.YouCar.goBack();}));"
            + "d.appendChild(mk('Reload',function(){window.YouCar.reload();}));"
            + "(document.body||document.documentElement).appendChild(d);"
            + "})();";

    private YouCarWebViewHelper() {}

    @SuppressLint("SetJavaScriptEnabled")
    public static WebView createConfiguredWebView(
            Context context,
            FrameLayout rootContainer,
            YouCarPrefs prefs,
            String homeAssetUrl,
            boolean isCarMode) {

        WebView webView = new WebView(context);
        webView.setBackgroundColor(Color.parseColor("#0B1120"));

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(false);
        settings.setSupportZoom(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        applyUserAgent(webView, prefs.isDesktopMode());

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false);

        YouCarBridge bridge = new YouCarBridge(context, webView, prefs, homeAssetUrl, isCarMode);
        webView.addJavascriptInterface(bridge, "YouCar");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                String scheme = request.getUrl().getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) ||
                        url.startsWith("file:///android_asset/")) {
                    return false;
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                bridge.setCurrentUrl(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                bridge.setCurrentUrl(url);
                if (prefs.isFloatingNav() && url != null && !url.startsWith("file:///android_asset/")) {
                    view.evaluateJavascript(FLOATING_NAV_JS, null);
                }
            }
        });

        webView.setWebChromeClient(new FullscreenWebChromeClient(rootContainer, webView));
        return webView;
    }

    public static void applyUserAgent(WebView webView, boolean desktopMode) {
        WebSettings settings = webView.getSettings();
        if (desktopMode) {
            settings.setUserAgentString(DESKTOP_UA);
        } else {
            settings.setUserAgentString(null);
        }
    }

    private static final class FullscreenWebChromeClient extends WebChromeClient {
        private final FrameLayout rootContainer;
        private final WebView webView;
        private View customView;
        private CustomViewCallback customViewCallback;

        FullscreenWebChromeClient(FrameLayout rootContainer, WebView webView) {
            this.rootContainer = rootContainer;
            this.webView = webView;
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (customView != null) {
                onHideCustomView();
            }
            customView = view;
            customViewCallback = callback;
            webView.setVisibility(View.GONE);
            rootContainer.addView(customView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }

        @Override
        public void onHideCustomView() {
            if (customView == null) {
                return;
            }
            rootContainer.removeView(customView);
            customView = null;
            if (customViewCallback != null) {
                customViewCallback.onCustomViewHidden();
                customViewCallback = null;
            }
            webView.setVisibility(View.VISIBLE);
        }
    }
}
