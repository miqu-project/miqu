package com.anis.android.watch.nativeplayer;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Uses a lightweight headless Android WebView on YouTube's embed/watch page to execute BotGuard
 * and extract a live Proof-of-Origin token (poToken), visitorData, signatureTimestamp, and any
 * player response payload captured from Chromium's own v1/player call.
 */
public final class WebViewPoTokenProvider {

    private static final String TAG = "WebViewPoToken";
    private static final long CAPTURE_TIMEOUT_MS = 10000L;
    private static final String SAFARI_IOS_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.3 Mobile/15E148 Safari/604.1";

    public static final class CapturedToken {
        public final String poToken;
        public final String visitorData;
        public final int signatureTimestamp;
        public final String clientName;
        public final String clientVersion;
        public final String userAgent;
        public final JSONObject playerResponse;
        public final String observedMediaUrl;

        public CapturedToken(
                String poToken,
                String visitorData,
                int signatureTimestamp,
                String clientName,
                String clientVersion,
                String userAgent,
                JSONObject playerResponse,
                String observedMediaUrl
        ) {
            this.poToken = poToken != null ? poToken : "";
            this.visitorData = visitorData != null ? visitorData : "";
            this.signatureTimestamp = signatureTimestamp;
            this.clientName = clientName != null ? clientName : "";
            this.clientVersion = clientVersion != null ? clientVersion : "";
            this.userAgent = userAgent != null ? userAgent : "";
            this.playerResponse = playerResponse;
            this.observedMediaUrl = observedMediaUrl != null ? observedMediaUrl : "";
        }
    }

    private static final String HOOK_BODY =
            "(function(){"
                    + "if(window.__watchHookInstalled)return;window.__watchHookInstalled=true;"
                    + "try{Object.defineProperty(window,'MediaSource',{configurable:true,get:function(){return undefined;}});}catch(e){}"
                    + "try{Object.defineProperty(window,'ManagedMediaSource',{configurable:true,get:function(){return undefined;}});}catch(e){}"
                    + "console.log('WatchHook installed mse='+(typeof window.MediaSource)+' bridge='+(typeof window.__WatchBridge));"
                    + "function toPayload(b){"
                    + "  try{"
                    + "    if(!b)return '';"
                    + "    if(typeof b==='string')return 'STR:'+b;"
                    + "    var u8=null;"
                    + "    if(b instanceof ArrayBuffer)u8=new Uint8Array(b);"
                    + "    else if(ArrayBuffer.isView(b))u8=new Uint8Array(b.buffer,b.byteOffset,b.byteLength);"
                    + "    if(u8){"
                    + "      var bin='';for(var i=0;i<u8.length;i++)bin+=String.fromCharCode(u8[i]);"
                    + "      return 'B64:'+btoa(bin);"
                    + "    }"
                    + "    return 'STR:'+String(b);"
                    + "  }catch(e){return '';}"
                    + "}"
                    + "function inspectBody(url,payloadStr,respText){"
                    + "  try{"
                    + "    if(!url||url.indexOf('/youtubei/v1/player')===-1)return;"
                    + "    console.log('WatchHook captured v1/player payloadLen='+(payloadStr?payloadStr.length:0));"
                    + "    if(window.__WatchBridge&&window.__WatchBridge.onPlayerCall){window.__WatchBridge.onPlayerCall(String(payloadStr||''),String(respText||''));}"
                    + "  }catch(e){console.log('WatchHook inspect err='+e);}"
                    + "}"
                    + "var origFetch=window.fetch;"
                    + "if(origFetch){"
                    + "  window.fetch=function(input,init){"
                    + "    var url=(typeof input==='string')?input:(input&&input.url?input.url:'');"
                    + "    var body=(init&&init.body)?init.body:null;"
                    + "    var reqClone=(input&&typeof input==='object'&&!body&&typeof input.clone==='function')?input.clone():null;"
                    + "    return origFetch.apply(this,arguments).then(function(resp){"
                    + "      if(url&&url.indexOf('/youtubei/v1/player')!==-1){"
                    + "        var readBody=reqClone?reqClone.arrayBuffer().then(toPayload).catch(function(){return '';}):Promise.resolve(toPayload(body));"
                    + "        Promise.all([readBody,resp.clone().text().catch(function(){return '';})]).then(function(res){inspectBody(url,res[0],res[1]);});"
                    + "      }"
                    + "      return resp;"
                    + "    });"
                    + "  };"
                    + "}"
                    + "var origOpen=XMLHttpRequest.prototype.open;"
                    + "var origSend=XMLHttpRequest.prototype.send;"
                    + "XMLHttpRequest.prototype.open=function(m,u){this.__watchUrl=u;return origOpen.apply(this,arguments);};"
                    + "XMLHttpRequest.prototype.send=function(b){"
                    + "  var xhr=this;"
                    + "  var pTxt=toPayload(b);"
                    + "  if(xhr.__watchUrl&&xhr.__watchUrl.indexOf('/youtubei/v1/player')!==-1){"
                    + "    xhr.addEventListener('load',function(){inspectBody(xhr.__watchUrl,pTxt,xhr.responseText||'');});"
                    + "  }"
                    + "  return origSend.apply(this,arguments);"
                    + "};"
                    + "})();";

    private interface TokenCaptureSink {
        void onCaptured(String reqBody, String respBody);
    }

    public static final class WatchBridge {
        private volatile TokenCaptureSink sink;

        void setSink(TokenCaptureSink sink) {
            this.sink = sink;
        }

        @JavascriptInterface
        public void onPlayerCall(String reqBody, String respBody) {
            Log.d(TAG, "WatchBridge.onPlayerCall reqLen="
                    + (reqBody != null ? reqBody.length() : -1)
                    + " respLen=" + (respBody != null ? respBody.length() : -1));
            TokenCaptureSink s = this.sink;
            if (s != null) {
                s.onCaptured(reqBody, respBody);
            }
        }
    }

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static WebView sharedWebView;
    private static final WatchBridge SHARED_BRIDGE = new WatchBridge();
    private static final AtomicReference<CountDownLatch> ACTIVE_LATCH = new AtomicReference<>(null);

    private WebViewPoTokenProvider() {}

    @Nullable
    public static CapturedToken captureForVideoSync(
            @NonNull Context context,
            @NonNull String videoId
    ) {
        final Context appContext = context.getApplicationContext();
        final CountDownLatch latch = new CountDownLatch(1);
        CountDownLatch previous = ACTIVE_LATCH.getAndSet(latch);
        if (previous != null) {
            previous.countDown();
        }
        final AtomicReference<CapturedToken> capturedRef = new AtomicReference<>(null);
        final AtomicReference<String> webUaRef = new AtomicReference<>("");
        final java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean(false);

        long startMs = System.currentTimeMillis();
        MAIN_HANDLER.post(() -> {
            try {
                WebView wv = ensureWebView(context, appContext);
                wv.onResume();
                wv.resumeTimers();
                webUaRef.set(wv.getSettings().getUserAgentString());

                SHARED_BRIDGE.setSink((reqBody, respBody) -> {
                    try {
                        String decodedReq = decodePayload(reqBody);
                        JSONObject reqJson = (decodedReq != null && decodedReq.trim().startsWith("{"))
                                ? new JSONObject(decodedReq) : null;
                        JSONObject respJson = (respBody != null && respBody.trim().startsWith("{"))
                                ? new JSONObject(respBody) : null;

                        String pot = "";
                        String visitor = "";
                        int sts = 0;
                        String cName = "";
                        String cVer = "";

                        if (reqJson != null) {
                            JSONObject sid = reqJson.optJSONObject("serviceIntegrityDimensions");
                            if (sid != null) {
                                pot = sid.optString("poToken", "");
                            }
                            JSONObject ctx = reqJson.optJSONObject("context");
                            JSONObject client = ctx != null ? ctx.optJSONObject("client") : null;
                            if (client != null) {
                                visitor = client.optString("visitorData", "");
                                cName = client.optString("clientName", "");
                                cVer = client.optString("clientVersion", "");
                            }
                            JSONObject pbCtx = reqJson.optJSONObject("playbackContext");
                            JSONObject cpc = pbCtx != null ? pbCtx.optJSONObject("contentPlaybackContext") : null;
                            if (cpc != null) {
                                sts = cpc.optInt("signatureTimestamp", 0);
                            }
                        }

                        String playStatus = "";
                        String sdSummary = "";
                        if (respJson != null) {
                            JSONObject ps = respJson.optJSONObject("playabilityStatus");
                            if (ps != null) {
                                playStatus = ps.optString("status", "") + ":" + ps.optString("reason", "");
                            }
                            JSONObject sd = respJson.optJSONObject("streamingData");
                            if (sd != null) {
                                sdSummary = " hls=" + !sd.optString("hlsManifestUrl", "").isEmpty()
                                        + " dash=" + !sd.optString("dashManifestUrl", "").isEmpty()
                                        + " mf=" + (sd.optJSONArray("formats") != null ? sd.optJSONArray("formats").length() : 0)
                                        + " af=" + (sd.optJSONArray("adaptiveFormats") != null ? sd.optJSONArray("adaptiveFormats").length() : 0);
                            }
                        }

                        Log.d(TAG, "Captured player call videoId=" + videoId
                                + " client=" + cName + "/" + cVer
                                + " pot=" + pot
                                + " visLen=" + visitor.length()
                                + " sts=" + sts
                                + " respStatus=" + playStatus + sdSummary);

                        if (respJson != null && "OK".equals(respJson.optJSONObject("playabilityStatus") != null
                                ? respJson.optJSONObject("playabilityStatus").optString("status") : "")) {
                            capturedRef.compareAndSet(null, new CapturedToken(
                                    pot, visitor, sts, cName, cVer, webUaRef.get(), respJson, null
                            ));
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "onPlayerCall parse err: " + e.getMessage());
                    }
                });

                wv.setWebChromeClient(new WebChromeClient() {
                    @Override
                    public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                        if (finished.get() || consoleMessage == null) return true;
                        String msg = consoleMessage.message();
                        if (msg != null && !msg.contains("preloaded using link preload")) {
                            Log.d(TAG, "JS [" + consoleMessage.messageLevel() + "]: " + msg);
                        }
                        return true;
                    }
                });

                wv.setWebViewClient(new WebViewClient() {
                    @Override
                    public void onPageFinished(WebView view, String url) {
                        super.onPageFinished(view, url);
                        if (finished.get() || url == null || "about:blank".equals(url)) return;
                        Log.d(TAG, "onPageFinished url=" + url);
                        if (capturedRef.get() == null || capturedRef.get().observedMediaUrl.isEmpty()) {
                            triggerPlayIfNeeded(view);
                        }
                    }

                    @Nullable
                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                        if (finished.get()) {
                            return super.shouldInterceptRequest(view, request);
                        }
                        String url = request.getUrl() != null ? request.getUrl().toString() : "";
                        if (url.contains("/youtubei/v1/player") || url.contains("GenerateIT")) {
                            Log.d(TAG, "WebView req: " + url);
                        }
                        if (request.isForMainFrame() && (url.contains("youtube.com/embed/") || url.contains("m.youtube.com/watch"))) {
                            try {
                                Request.Builder rb = new Request.Builder().url(url);
                                Map<String, String> reqHdrs = request.getRequestHeaders();
                                if (reqHdrs != null) {
                                    for (Map.Entry<String, String> entry : reqHdrs.entrySet()) {
                                        if (entry.getKey() != null && entry.getValue() != null) {
                                            rb.header(entry.getKey(), entry.getValue());
                                        }
                                    }
                                }
                                if (reqHdrs == null || !reqHdrs.containsKey("Referer")) {
                                    rb.header("Referer", "https://www.youtube.com/");
                                }
                                String cookies = CookieManager.getInstance().getCookie(url);
                                if (cookies != null && !cookies.isEmpty()) {
                                    rb.header("Cookie", cookies);
                                }
                                try (Response resp = ScrapperHttpClient.getClient(appContext).newCall(rb.build()).execute()) {
                                    ResponseBody body = resp.body();
                                    if (resp.isSuccessful() && body != null) {
                                        String html = body.string();
                                        String patched = injectHookIntoHtml(html);
                                        Log.d(TAG, "Injected WatchHook into HTML len=" + html.length());
                                        return new WebResourceResponse(
                                                "text/html",
                                                "utf-8",
                                                new ByteArrayInputStream(patched.getBytes(StandardCharsets.UTF_8))
                                        );
                                    } else {
                                        Log.w(TAG, "Embed HTML fetch HTTP " + resp.code());
                                    }
                                }
                            } catch (Exception e) {
                                Log.w(TAG, "HTML intercept failed, falling back to default load: " + e.getMessage());
                            }
                        } else if (url.contains("googlevideo.com/") || url.contains(".m3u8")) {
                            android.net.Uri u = request.getUrl();
                            String itag = u.getQueryParameter("itag");
                            String mime = u.getQueryParameter("mime");
                            String clen = u.getQueryParameter("clen");
                            String potParam = u.getQueryParameter("pot");
                            String umps = u.getQueryParameter("umps");
                            String rangeP = u.getQueryParameter("range");
                            Log.d(TAG, "WebView media URL observed: path=" + u.getPath()
                                    + " itag=" + itag + " mime=" + mime + " clen=" + clen
                                    + " range=" + rangeP + " umps=" + umps
                                    + " potLen=" + (potParam != null ? potParam.length() : 0));
                            boolean isMedia = (url.contains(".m3u8") || (url.contains("videoplayback") && !"1".equals(umps)));
                            if (isMedia) {
                                // Strip query "range=" if WebView appended one so YoutubeRangeDataSource controls chunks cleanly
                                String cleanUrl = stripRangeParam(url);
                                CapturedToken prev = capturedRef.get();
                                capturedRef.set(new CapturedToken(
                                        prev != null ? prev.poToken : "",
                                        prev != null ? prev.visitorData : "",
                                        prev != null ? prev.signatureTimestamp : 0,
                                        prev != null ? prev.clientName : "MWEB_WV",
                                        prev != null ? prev.clientVersion : "",
                                        webUaRef.get(),
                                        prev != null ? prev.playerResponse : null,
                                        cleanUrl
                                ));
                                // Return tiny empty response so background WebView doesn't waste bandwidth playing it
                                Log.d(TAG, "Captured playable WebView media URL! clen=" + clen + " itag=" + itag);
                                latch.countDown();
                                return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                            }
                        }
                        return super.shouldInterceptRequest(view, request);
                    }
                });

                String watchUrl = "https://m.youtube.com/watch?v=" + videoId;
                Log.d(TAG, "Loading m.youtube watch WebView (no-MSE Safari UA) target=" + videoId);
                wv.loadUrl(watchUrl);
            } catch (Exception e) {
                Log.e(TAG, "WebView setup error: " + e.getMessage());
                latch.countDown();
            }
        });

        try {
            latch.await(CAPTURE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        finished.set(true);
        ACTIVE_LATCH.compareAndSet(latch, null);
        SHARED_BRIDGE.setSink(null);
        MAIN_HANDLER.post(() -> {
            if (sharedWebView != null) {
                sharedWebView.stopLoading();
                sharedWebView.loadUrl("about:blank");
                if (sharedWebView.getParent() instanceof ViewGroup) {
                    ((ViewGroup) sharedWebView.getParent()).removeView(sharedWebView);
                }
            }
        });

        CapturedToken token = capturedRef.get();
        Log.d(TAG, "captureForVideoSync finished videoId=" + videoId
                + " elapsedMs=" + (System.currentTimeMillis() - startMs)
                + " success=" + (token != null));
        return token;
    }

    private static void triggerPlayIfNeeded(WebView view) {
        String js = "(function(){"
                + "try{"
                + "  var p=document.getElementById('movie_player');"
                + "  if(p&&typeof p.mute==='function')p.mute();"
                + "  if(p&&typeof p.playVideo==='function'){p.playVideo();return 'playVideo';}"
                + "  var v=document.querySelector('video');"
                + "  if(v){v.muted=true;v.play().catch(function(){});return 'video_play';}"
                + "  var b=document.querySelector('.ytp-large-play-button');"
                + "  if(b){b.click();return 'clicked_play';}"
                + "  return 'idle';"
                + "}catch(e){return 'err:'+e;}"
                + "})();";
        view.evaluateJavascript(js, val -> Log.d(TAG, "triggerPlayIfNeeded=" + val));
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static WebView ensureWebView(Context callerContext, Context appContext) {
        if (sharedWebView == null) {
            sharedWebView = new WebView(appContext);
            WebSettings settings = sharedWebView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setUserAgentString(SAFARI_IOS_UA);
            sharedWebView.addJavascriptInterface(SHARED_BRIDGE, "__WatchBridge");
            sharedWebView.setAlpha(0.01f);
            sharedWebView.setClickable(false);
            sharedWebView.setFocusable(false);
            sharedWebView.measure(
                    View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(202, View.MeasureSpec.EXACTLY)
            );
            sharedWebView.layout(0, 0, 360, 202);
            CookieManager.getInstance().setAcceptCookie(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(sharedWebView, true);
        }
        if (sharedWebView.getParent() == null && callerContext instanceof Activity) {
            Activity act = (Activity) callerContext;
            if (!act.isFinishing() && !act.isDestroyed()) {
                ViewGroup root = act.findViewById(android.R.id.content);
                if (root != null) {
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(2, 2);
                    root.addView(sharedWebView, 0, lp);
                    Log.d(TAG, "Attached 2x2 invisible WebView to Activity content");
                }
            }
        }
        return sharedWebView;
    }

    private static String injectHookIntoHtml(String html) {
        if (html == null) return "";
        String nonceAttr = "";
        int nIdx = html.indexOf("nonce=\"");
        if (nIdx >= 0) {
            int start = nIdx + 7;
            int end = html.indexOf('"', start);
            if (end > start && end - start < 64) {
                nonceAttr = " nonce=\"" + html.substring(start, end) + "\"";
            }
        }
        String scriptTag = "<script" + nonceAttr + ">" + HOOK_BODY + "</script>";
        int headIdx = html.indexOf("<head>");
        if (headIdx >= 0) {
            int pos = headIdx + "<head>".length();
            return html.substring(0, pos) + scriptTag + html.substring(pos);
        }
        int headOpen = html.indexOf("<head ");
        if (headOpen >= 0) {
            int close = html.indexOf('>', headOpen);
            if (close >= 0) {
                int pos = close + 1;
                return html.substring(0, pos) + scriptTag + html.substring(pos);
            }
        }
        return scriptTag + html;
    }

    private static String decodePayload(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if (raw.startsWith("STR:")) {
            return raw.substring(4);
        }
        if (raw.startsWith("B64:")) {
            try {
                byte[] bytes = Base64.decode(raw.substring(4), Base64.DEFAULT);
                if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0x1F && (bytes[1] & 0xFF) == 0x8B) {
                    try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(bytes));
                         ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                        byte[] buf = new byte[2048];
                        int n;
                        while ((n = gis.read(buf)) != -1) {
                            baos.write(buf, 0, n);
                        }
                        return baos.toString(StandardCharsets.UTF_8.name());
                    }
                }
                return new String(bytes, StandardCharsets.UTF_8);
            } catch (Exception e) {
                Log.w(TAG, "decodePayload B64 err: " + e.getMessage());
                return "";
            }
        }
        return raw;
    }

    private static String stripRangeParam(String url) {
        if (url == null || !url.contains("range=")) return url;
        return url.replaceAll("([?&])range=[^&]*&?", "$1").replaceAll("[?&]$", "");
    }

    private static String safePrefix(String s, int maxLen) {
        if (s == null) return "null";
        String clean = s.replace('\n', ' ').replace('\r', ' ');
        return clean.length() <= maxLen ? clean : clean.substring(0, maxLen);
    }
}
