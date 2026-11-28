package com.adfreetube.app;

import android.Manifest;
import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Outline;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.webkit.UserAgentMetadata;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

public class MainActivity extends Activity {

    private static final int YT_BG = 0xFF0F0F0F;
    private View loadBar;

    private FrameLayout root;
    private WebView webView;
    private WebChromeClient chromeClient;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private String injectJs = "";
    private volatile boolean playing = false;      // 큰 화면 영상 재생 중
    private volatile boolean miniPlaying = false;  // 미니 플레이어 재생 중

    // 앱 안 미니 플레이어
    private FrameLayout miniBox;
    private WebView miniWeb;
    private View miniOverlay;
    private View miniClose;
    private String miniUrl;
    private int miniFullW, miniFullH;
    private volatile float mvx, mvy, mvw, mvh;
    // 영상 위치 (WebView 안 픽셀 좌표) - JS가 계속 알려줌
    private volatile float vx, vy, vw, vh;
    private int fullW, fullH;
    private boolean pipZoomed = false;
    private boolean pipJustClosed = false;
    private boolean stopped = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(YT_BG);
        getWindow().setNavigationBarColor(YT_BG);

        root = new FrameLayout(this);
        root.setBackgroundColor(YT_BG);
        setContentView(root);
        // PIP 창 크기를 바꿀 때마다 영상이 창에 꽉 맞게 다시 계산
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (pipZoomed) applyZoom();
        });

        injectJs = loadAsset("inject.js");

        webView = new BgWebView(this);
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 페이지 불러오는 동안 위쪽 빨간 로딩 줄
        loadBar = new View(this);
        loadBar.setBackgroundColor(0xFFFF0033);
        loadBar.setPivotX(0);
        loadBar.setScaleX(0);
        root.addView(loadBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP));

        if (BuildConfig.DESKTOP) {
            injectJs = "window.__aftDesktop=true;" + injectJs;
        }
        setupWebView(webView, new Bridge(), injectJs);

        chromeClient = new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int progress) {
                if (progress >= 100) {
                    loadBar.animate().alpha(0f).setDuration(250).start();
                } else {
                    loadBar.animate().cancel();
                    loadBar.setAlpha(1f);
                    loadBar.setScaleX(Math.max(0.05f, progress / 100f));
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                root.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                webView.setVisibility(View.GONE);
                setSystemBarsHidden(true);
                // 가로 영상이면 전체화면 때 가로로 돌림 (세로 영상은 그대로)
                if (!isInPictureInPictureMode() && !(vw > 0 && vh > vw)) {
                    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                }
            }

            @Override
            public void onHideCustomView() {
                if (customView == null) return;
                root.removeView(customView);
                customView = null;
                webView.setVisibility(View.VISIBLE);
                setSystemBarsHidden(false);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                if (customViewCallback != null) customViewCallback.onCustomViewHidden();
                customViewCallback = null;
            }
        };
        webView.setWebChromeClient(chromeClient);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        // 화면이 꺼져도 앱이 죽지 않게 붙잡아 두는 서비스
        startForegroundService(new Intent(this, PlaybackService.class));

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(BuildConfig.START_URL);
        }
    }

    private void setupWebView(WebView w, Object bridge, String js) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        // WebView 표시("; wv")를 빼서 일반 모바일 크롬처럼 보이게 함
        String ua = s.getUserAgentString()
                .replace("; wv", "")
                .replaceAll("Version/\\d+\\.\\d+ ", "");
        s.setUserAgentString(ua);
        if (BuildConfig.DESKTOP) {
            // 유튜브 뮤직은 폰 브라우저로 접속하면 일반 유튜브로 보내버려서 PC 크롬처럼 접속
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("Chrome/[\\d.]+").matcher(ua);
            String chrome = m.find() ? m.group() : "Chrome/131.0.0.0";
            s.setUserAgentString("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) " + chrome + " Safari/537.36");
            // 브라우저가 따로 보내는 "안드로이드 폰" 정보(Client Hints)도 PC로 바꿈
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                try {
                    UserAgentMetadata old = WebSettingsCompat.getUserAgentMetadata(s);
                    UserAgentMetadata md = new UserAgentMetadata.Builder()
                            .setBrandVersionList(old.getBrandVersionList())
                            .setFullVersion(old.getFullVersion())
                            .setPlatform("Linux")
                            .setPlatformVersion("6.1.0")
                            .setArchitecture("x86")
                            .setModel("")
                            .setMobile(false)
                            .build();
                    WebSettingsCompat.setUserAgentMetadata(s, md);
                } catch (Exception ignored) {
                }
            }
        }

        // 요청마다 붙는 "앱 안의 브라우저" 표시(X-Requested-With 헤더)를 안 보냄
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            try {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, Collections.emptySet());
            } catch (Exception ignored) {
            }
        }

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);

        w.addJavascriptInterface(bridge, "AFT");

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(w, js, Collections.singleton("*"));
        }

        w.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (AdFilter.isAd(request.getUrl())) {
                    return new WebResourceResponse("text/plain", "utf-8",
                            new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                // http/https 는 앱 안에서 열고, intent:// 같은 외부 앱 호출은 무시
                return !("http".equals(scheme) || "https".equals(scheme));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // 문서 시작 주입이 안 되는 구형 WebView 대비 (스크립트 안에 중복 실행 방지 있음)
                view.evaluateJavascript(js, null);
            }
        });
    }

    // 백그라운드로 가도 webView.onPause()를 부르지 않음 → 소리가 계속 나옴
    @Override
    protected void onPause() {
        super.onPause();
        evalAll("window.__aftBg && window.__aftBg(true)");
    }

    @Override
    protected void onStart() {
        super.onStart();
        stopped = false;
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopped = true;
        if (pipJustClosed) {
            // PIP 창을 X로 닫은 경우 (PIP 해제 → 정지 순서) → 재생 멈춤
            stopPlayback();
        }
    }

    private void stopPlayback() {
        pipJustClosed = false;
        webView.evaluateJavascript("window.__aftStop && window.__aftStop()", null);
        closeMini();
    }

    private void evalAll(String js) {
        webView.evaluateJavascript(js, null);
        if (miniWeb != null) miniWeb.evaluateJavascript(js, null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        pipJustClosed = false;
        webView.onResume();
        webView.resumeTimers();
        evalAll("window.__aftBg && window.__aftBg(false)");
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // 재생 중에 홈으로 나가면 PIP 진입
        if (!BuildConfig.PIP || isInPictureInPictureMode()) return;
        try {
            if (miniBox != null && miniPlaying) {
                enterPictureInPictureMode(buildPipParams(mvx, mvy, mvw, mvh, null));
            } else if (playing) {
                fullW = webView.getWidth();
                fullH = webView.getHeight();
                enterPictureInPictureMode(buildPipParams(vx, vy, vw, vh, webView));
            }
        } catch (Exception ignored) {
        }
    }

    private PictureInPictureParams buildPipParams(float vx, float vy, float vw, float vh, View src) {
        int w = 16, h = 9;
        if (vw > 0 && vh > 0) {
            w = Math.round(vw);
            h = Math.round(vh);
            // 안드로이드가 허용하는 비율 범위(약 1:2.39 ~ 2.39:1)로 맞춤
            float r = (float) w / h;
            if (r > 2.38f) h = Math.round(w / 2.38f);
            if (r < 1 / 2.38f) w = Math.round(h / 2.38f);
        }
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(w, h));
        if (src != null && vw > 0 && vh > 0) {
            int[] loc = new int[2];
            src.getLocationInWindow(loc);
            b.setSourceRectHint(new android.graphics.Rect(
                    loc[0] + Math.round(vx), loc[1] + Math.round(vy),
                    loc[0] + Math.round(vx + vw), loc[1] + Math.round(vy + vh)));
        }
        if (Build.VERSION.SDK_INT >= 31) {
            b.setAutoEnterEnabled(false);
        }
        return b.build();
    }

    // PIP 동안 페이지는 원래 크기 그대로 두고, 영상 부분만 확대해서 작은 창에 꽉 차게 보여줌
    private void zoomToVideo() {
        if (customView != null || vw <= 0 || vh <= 0 || fullW <= 0 || fullH <= 0) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(fullW, fullH);
        webView.setLayoutParams(lp);
        // PIP 창 크기가 확정된 뒤에 맞추도록 두 번 적용
        root.post(this::applyZoom);
        root.postDelayed(this::applyZoom, 300);
    }

    private void applyZoom() {
        if (!isInPictureInPictureMode()) return;
        int pw = root.getWidth();
        int ph = root.getHeight();
        if (pw <= 0 || ph <= 0) return;
        float scale = Math.min(pw / vw, ph / vh);
        webView.setPivotX(0);
        webView.setPivotY(0);
        webView.setScaleX(scale);
        webView.setScaleY(scale);
        webView.setTranslationX(-vx * scale + (pw - vw * scale) / 2f);
        webView.setTranslationY(-vy * scale + (ph - vh * scale) / 2f);
        webView.setClipBounds(clipRect(vx, vy, vw, vh));
        pipZoomed = true;
    }

    private void unzoom() {
        webView.setScaleX(1);
        webView.setScaleY(1);
        webView.setTranslationX(0);
        webView.setTranslationY(0);
        webView.setClipBounds(null);
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pipZoomed = false;
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPip, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPip, newConfig);
        if (miniBox != null) {
            setMiniFullscreen(isInPip);
        } else if (isInPip) {
            zoomToVideo();
        } else if (pipZoomed) {
            unzoom();
        }
        if (!isInPip && stopped) {
            // PIP 창을 X로 닫은 경우 (정지 → PIP 해제 순서) → 재생 멈춤
            stopPlayback();
        } else {
            pipJustClosed = !isInPip;
        }
        webView.evaluateJavascript("window.__aftPip && window.__aftPip(" + isInPip + ")", null);
    }

    // ================= 앱 안 미니 플레이어 =================
    // 영상 보다가 다른 화면으로 가면, 작은 WebView에 같은 영상을 같은 시간부터 띄움.
    // 작은 WebView는 화면 크기 그대로 페이지를 그리고 영상 부분만 확대해서 보여줌.

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private static String withTime(String url, int t) {
        String u = url.replaceAll("([?&])t=[^&]*&?", "$1");
        if (u.endsWith("&") || u.endsWith("?")) u = u.substring(0, u.length() - 1);
        if (t <= 0) return u;
        return u + (u.contains("?") ? "&" : "?") + "t=" + t + "s";
    }

    private static String stripPlaylist(String url) {
        String u = url.replaceAll("([?&])(list|index|pp|start_radio|playnext)=[^&]*&?", "$1");
        u = u.replaceAll("([?&])(list|index|pp|start_radio|playnext)=[^&]*&?", "$1");
        if (u.endsWith("&") || u.endsWith("?")) u = u.substring(0, u.length() - 1);
        return u;
    }

    private void openMini(String watchUrl, int t) {
        if (miniBox == null) createMini();
        miniUrl = watchUrl;
        mvx = mvy = mvw = mvh = 0;
        applyMiniZoom();
        // 작은 창에서는 재생목록 없이 영상만 (재생목록 칸 때문에 화면이 밀리지 않게)
        miniWeb.loadUrl(withTime(stripPlaylist(watchUrl), t));
    }

    private void createMini() {
        miniFullW = root.getWidth();
        miniFullH = root.getHeight();
        int boxW = Math.round(miniFullW * 0.55f);
        int boxH = Math.round(boxW * 9f / 16f);

        miniBox = new FrameLayout(this);
        miniBox.setBackgroundColor(0xFF000000);
        miniBox.setElevation(dp(8));
        final float radius = dp(12);
        miniBox.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        miniBox.setClipToOutline(true);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                boxW, boxH, Gravity.BOTTOM | Gravity.END);
        lp.setMargins(0, 0, dp(12), dp(72));
        root.addView(miniBox, lp);

        miniWeb = new BgWebView(this);
        setupWebView(miniWeb, new MiniBridge(), "window.__aftMini=true;" + injectJs);
        miniWeb.setPivotX(0);
        miniWeb.setPivotY(0);
        miniBox.addView(miniWeb, new FrameLayout.LayoutParams(miniFullW, miniFullH));

        // 미니 화면을 누르면 크게 보기 (페이지 자체는 못 만지게 덮개를 씌움)
        miniOverlay = new View(this);
        miniOverlay.setOnClickListener(v -> expandMini());
        miniBox.addView(miniOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        android.widget.ImageView close = new android.widget.ImageView(this);
        close.setImageResource(R.drawable.ic_m_close);
        close.setPadding(dp(5), dp(5), dp(5), dp(5));
        android.graphics.drawable.GradientDrawable cbg = new android.graphics.drawable.GradientDrawable();
        cbg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        cbg.setColor(0x99000000);
        close.setBackground(cbg);
        close.setOnClickListener(v -> closeMini());
        miniClose = close;
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                dp(28), dp(28), Gravity.TOP | Gravity.END);
        clp.topMargin = dp(6);
        clp.rightMargin = dp(6);
        miniBox.addView(miniClose, clp);

        miniBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyMiniZoom());

        // 아래에서 부드럽게 올라오기
        miniBox.setAlpha(0f);
        miniBox.setTranslationY(dp(40));
        miniBox.animate().alpha(1f).translationY(0).setDuration(220).start();
    }

    private void applyMiniZoom() {
        if (miniBox == null || miniWeb == null) return;
        int bw = miniBox.getWidth();
        int bh = miniBox.getHeight();
        if (bw <= 0 || bh <= 0 || miniFullW <= 0) return;
        float scale, tx, ty;
        if (mvw > 0 && mvh > 0) {
            scale = Math.min(bw / mvw, bh / mvh);
            tx = -mvx * scale + (bw - mvw * scale) / 2f;
            ty = -mvy * scale + (bh - mvh * scale) / 2f;
        } else {
            scale = (float) bw / miniFullW;
            tx = 0;
            ty = 0;
        }
        miniWeb.setScaleX(scale);
        miniWeb.setScaleY(scale);
        miniWeb.setTranslationX(tx);
        miniWeb.setTranslationY(ty);
        // 영상 칸 바깥(제목 등)은 아예 안 그림
        miniWeb.setClipBounds(clipRect(mvx, mvy, mvw, mvh));

        // 작은 창 비율을 실제 영상 비율에 맞춤 (PIP로 꽉 찬 상태일 때는 제외)
        if (!isInPictureInPictureMode() && mvw > 0 && mvh > 0) {
            ViewGroup.LayoutParams lp = miniBox.getLayoutParams();
            int want = Math.round(bw * mvh / mvw);
            want = Math.max(Math.round(bw * 0.4f), Math.min(want, Math.round(bw * 1.2f)));
            if (lp.height > 0 && Math.abs(lp.height - want) > 2) {
                lp.height = want;
                miniBox.setLayoutParams(lp);
            }
        }
    }

    private static android.graphics.Rect clipRect(float x, float y, float w, float h) {
        if (w <= 0 || h <= 0) return null;
        return new android.graphics.Rect(Math.round(x), Math.round(y),
                Math.round(x + w), Math.round(y + h));
    }

    // PIP일 때는 미니 플레이어가 창 전체를 채움
    private void setMiniFullscreen(boolean full) {
        if (miniBox == null) return;
        FrameLayout.LayoutParams lp;
        if (full) {
            lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        } else {
            int boxW = Math.round(miniFullW * 0.55f);
            lp = new FrameLayout.LayoutParams(
                    boxW, Math.round(boxW * 9f / 16f), Gravity.BOTTOM | Gravity.END);
            lp.setMargins(0, 0, dp(12), dp(72));
        }
        miniBox.setLayoutParams(lp);
        miniClose.setVisibility(full ? View.GONE : View.VISIBLE);
        webView.setVisibility(full ? View.INVISIBLE : View.VISIBLE);
    }

    private void expandMini() {
        if (miniWeb == null) return;
        final String base = miniUrl;
        miniWeb.evaluateJavascript(
                "(function(){var v=document.querySelector('.html5-main-video')||document.querySelector('video');"
                        + "return v?Math.floor(v.currentTime):0;})()",
                value -> {
                    int t = 0;
                    try {
                        t = (int) Float.parseFloat(value);
                    } catch (Exception ignored) {
                    }
                    closeMini();
                    if (base != null) webView.loadUrl(withTime(base, t));
                });
    }

    private void closeMini() {
        if (miniBox == null) return;
        root.removeView(miniBox);
        if (miniWeb != null) miniWeb.destroy();
        miniBox = null;
        miniWeb = null;
        miniOverlay = null;
        miniClose = null;
        miniPlaying = false;
        webView.setVisibility(View.VISIBLE);
        PlaybackService.setPlaying(playing);
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            chromeClient.onHideCustomView();
        } else if (webView.canGoBack()) {
            webView.goBack();
        } else {
            // 앱을 닫지 않고 뒤로 보내서 재생 유지
            moveTaskToBack(true);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    @Override
    protected void onDestroy() {
        stopService(new Intent(this, PlaybackService.class));
        closeMini();
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }

    private void setSystemBarsHidden(boolean hidden) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            if (hidden) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else {
                c.show(WindowInsets.Type.systemBars());
            }
        } else {
            int flags = hidden
                    ? (View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
                    : 0;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    private String loadAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return "";
        }
    }

    private class Bridge {
        @JavascriptInterface
        public void setPlaying(boolean p) {
            playing = p;
            PlaybackService.setPlaying(playing || miniPlaying);
        }

        @JavascriptInterface
        public void openMini(String url, int t) {
            if (!BuildConfig.PIP) return;
            runOnUiThread(() -> MainActivity.this.openMini(url, t));
        }

        @JavascriptInterface
        public void closeMini() {
            runOnUiThread(MainActivity.this::closeMini);
        }

        @JavascriptInterface
        public void setVideoRect(float x, float y, float w, float h) {
            vx = x;
            vy = y;
            vw = w;
            vh = h;
        }
    }

    private class MiniBridge {
        @JavascriptInterface
        public void setPlaying(boolean p) {
            miniPlaying = p;
            PlaybackService.setPlaying(playing || miniPlaying);
        }

        @JavascriptInterface
        public void setVideoRect(float x, float y, float w, float h) {
            mvx = x;
            mvy = y;
            mvw = w;
            mvh = h;
            runOnUiThread(MainActivity.this::applyMiniZoom);
        }
    }
}
