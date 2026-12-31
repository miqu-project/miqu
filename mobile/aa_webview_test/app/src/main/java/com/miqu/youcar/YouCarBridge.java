package com.miqu.youcar;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

public class YouCarBridge {
    private static final String AA_PACKAGE = "com.google.android.projection.gearhead";

    private final Context context;
    private final WebView webView;
    private final YouCarPrefs prefs;
    private final String homeAssetUrl;
    private final boolean isCarMode;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile String currentUrl = "";

    public void setCurrentUrl(String url) {
        this.currentUrl = url != null ? url : "";
    }

    private boolean isTrustedAsset() {
        return currentUrl.startsWith("file:///android_asset/");
    }

    public YouCarBridge(Context context, WebView webView, YouCarPrefs prefs, String homeAssetUrl, boolean isCarMode) {
        this.context = context;
        this.webView = webView;
        this.prefs = prefs;
        this.homeAssetUrl = homeAssetUrl;
        this.isCarMode = isCarMode;
    }

    @JavascriptInterface
    public String getState() {
        if (!isTrustedAsset()) return "{}";
        JSONObject root = new JSONObject();
        try {
            root.put("isCarMode", isCarMode);
            root.put("packageName", context.getPackageName());
            root.put("androidVersion", Build.VERSION.RELEASE);
            root.put("sdkInt", Build.VERSION.SDK_INT);
            root.put("deviceModel", Build.MANUFACTURER + " " + Build.MODEL);
            root.put("startMode", prefs.getStartMode());
            root.put("homeUrl", prefs.getHomeUrl());
            root.put("desktopMode", prefs.isDesktopMode());
            root.put("floatingNav", prefs.isFloatingNav());
            root.put("bookmarks", new JSONArray(prefs.getBookmarksJson()));
            root.put("rootSteps", new JSONArray(prefs.getRootStepsJson()));
            root.put("installer", getInstallerName());

            PackageInfo aaInfo = getPackageInfo(AA_PACKAGE);
            root.put("aaInstalled", aaInfo != null);
            root.put("aaVersion", aaInfo != null ? aaInfo.versionName : "Not installed");
            root.put("suBinaryFound", hasSuBinary());
        } catch (JSONException ignored) {
        }
        return root.toString();
    }

    @JavascriptInterface
    public String checkRoot() {
        if (!isTrustedAsset()) return "{\"suBinaryFound\":false,\"suGranted\":false,\"detail\":\"Blocked on remote origin\"}";
        JSONObject result = new JSONObject();
        boolean binaryFound = hasSuBinary();
        boolean suGranted = false;
        String detail;

        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            boolean finished = process.waitFor(3, TimeUnit.SECONDS);
            if (finished && process.exitValue() == 0) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line = reader.readLine();
                    suGranted = line != null && line.contains("uid=0");
                    detail = line != null ? line : "uid=0(root)";
                }
            } else {
                detail = finished ? "su exited with code " + process.exitValue() : "su timed out waiting for prompt";
            }
        } catch (Exception e) {
            detail = binaryFound ? "su binary found, but permission denied or not granted" : "No su binary found (device appears unrooted)";
        } finally {
            if (process != null) {
                process.destroy();
            }
        }

        try {
            result.put("suBinaryFound", binaryFound);
            result.put("suGranted", suGranted);
            result.put("detail", detail);
        } catch (JSONException ignored) {
        }
        return result.toString();
    }

    @JavascriptInterface
    public void saveSettings(String startMode, String homeUrl, boolean desktopMode, boolean floatingNav) {
        if (!isTrustedAsset()) return;
        prefs.setStartMode(startMode);
        prefs.setHomeUrl(homeUrl);
        prefs.setDesktopMode(desktopMode);
        prefs.setFloatingNav(floatingNav);
        mainHandler.post(() -> YouCarWebViewHelper.applyUserAgent(webView, desktopMode));
    }

    @JavascriptInterface
    public void saveBookmarks(String json) {
        if (!isTrustedAsset()) return;
        prefs.setBookmarksJson(json);
    }

    @JavascriptInterface
    public void saveRootSteps(String json) {
        if (!isTrustedAsset()) return;
        prefs.setRootStepsJson(json);
    }

    @JavascriptInterface
    public void navigate(String rawUrl) {
        String url = YouCarPrefs.normalizeUrl(rawUrl);
        mainHandler.post(() -> webView.loadUrl(url));
    }

    @JavascriptInterface
    public void goHome() {
        mainHandler.post(() -> webView.loadUrl(homeAssetUrl));
    }

    @JavascriptInterface
    public void goBack() {
        mainHandler.post(() -> {
            if (webView.canGoBack()) {
                webView.goBack();
            } else {
                webView.loadUrl(homeAssetUrl);
            }
        });
    }

    @JavascriptInterface
    public void reload() {
        mainHandler.post(webView::reload);
    }

    @JavascriptInterface
    public void clearCache() {
        mainHandler.post(() -> {
            webView.clearCache(true);
            Toast.makeText(context, "WebView cache cleared", Toast.LENGTH_SHORT).show();
        });
    }

    @JavascriptInterface
    public void copyText(String text, String label) {
        mainHandler.post(() -> {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label != null ? label : "YouCar", text));
                Toast.makeText(context, "Copied: " + text, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @JavascriptInterface
    public void openExternalUrl(String url) {
        if (!isTrustedAsset() || url == null) return;
        Uri parsed = Uri.parse(url);
        String scheme = parsed.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return;
        mainHandler.post(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, parsed);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(context, "Cannot open link on this screen", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @JavascriptInterface
    public void openAndroidAutoSettings() {
        if (!isTrustedAsset()) return;
        mainHandler.post(() -> {
            try {
                Intent intent = context.getPackageManager().getLaunchIntentForPackage(AA_PACKAGE);
                if (intent == null) {
                    intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + AA_PACKAGE));
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(context, "Open Android Auto from System Settings -> Connected devices", Toast.LENGTH_LONG).show();
            }
        });
    }

    private boolean hasSuBinary() {
        String[] paths = {
                "/system/bin/su",
                "/system/xbin/su",
                "/sbin/su",
                "/su/bin/su",
                "/data/adb/magisk/magisk",
                "/data/adb/ksu/bin/ksud"
        };
        for (String path : paths) {
            if (new File(path).exists()) {
                return true;
            }
        }
        return false;
    }

    private PackageInfo getPackageInfo(String pkg) {
        try {
            return context.getPackageManager().getPackageInfo(pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private String getInstallerName() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                InstallSourceInfo info = context.getPackageManager().getInstallSourceInfo(context.getPackageName());
                String installer = info.getInstallingPackageName();
                return installer != null ? installer : "sideloaded";
            }
            @SuppressWarnings("deprecation")
            String installer = context.getPackageManager().getInstallerPackageName(context.getPackageName());
            return installer != null ? installer : "sideloaded";
        } catch (Exception e) {
            return "unknown";
        }
    }
}
