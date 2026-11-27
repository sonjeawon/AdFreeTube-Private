package com.adfreetube.app;

import android.Manifest;
import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.util.Rational;
import android.view.View;
import android.view.ViewGroup;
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

    private FrameLayout root;
    private WebView webView;
    private WebChromeClient chromeClient;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private String injectJs = "";
    private volatile boolean playing = false;
    private boolean fsForPip = false;
    private boolean pipJustClosed = false;
    private boolean stopped = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        setContentView(root);

        injectJs = loadAsset("inject.js");

        webView = new BgWebView(this);
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        WebSettings s = webView.getSettings();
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
            injectJs = "window.__aftDesktop=true;" + injectJs;
        }

        // 요청마다 붙는 "앱 안의 브라우저" 표시(X-Requested-With 헤더)를 안 보냄
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            try {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, Collections.emptySet());
            } catch (Exception ignored) {
            }
        }

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new Bridge(), "AFT");

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, injectJs, Collections.singleton("*"));
        }

        webView.setWebViewClient(new WebViewClient() {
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
                view.evaluateJavascript(injectJs, null);
            }
        });

        chromeClient = new WebChromeClient() {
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
            }

            @Override
            public void onHideCustomView() {
                if (customView == null) return;
                root.removeView(customView);
                customView = null;
                webView.setVisibility(View.VISIBLE);
                setSystemBarsHidden(false);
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

    // 백그라운드로 가도 webView.onPause()를 부르지 않음 → 소리가 계속 나옴
    @Override
    protected void onPause() {
        super.onPause();
        webView.evaluateJavascript("window.__aftBg && window.__aftBg(true)", null);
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
    }

    @Override
    protected void onResume() {
        super.onResume();
        pipJustClosed = false;
        webView.onResume();
        webView.resumeTimers();
        webView.evaluateJavascript("window.__aftBg && window.__aftBg(false)", null);
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // 재생 중에 홈으로 나가면 PIP 진입 + 영상만 전체화면으로 바꿔서 PIP에 영상만 보이게 함
        if (BuildConfig.PIP && playing && !isInPictureInPictureMode()) {
            try {
                enterPictureInPictureMode(buildPipParams());
            } catch (Exception e) {
                return;
            }
            if (customView == null) requestVideoFullscreen();
        }
    }

    private PictureInPictureParams buildPipParams() {
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(16, 9));
        if (Build.VERSION.SDK_INT >= 31) {
            b.setAutoEnterEnabled(false);
        }
        return b.build();
    }

    // 전체화면은 "사용자 터치"가 있어야 허용돼서, 페이지가 터치를 가로채게 준비시킨 뒤 터치 한 번을 보냄
    private void requestVideoFullscreen() {
        webView.evaluateJavascript("window.__aftArmFs ? window.__aftArmFs() : false", value -> {
            if (!"true".equals(value)) return;
            fsForPip = true;
            long t = SystemClock.uptimeMillis();
            float x = webView.getWidth() / 2f;
            float y = webView.getHeight() / 2f;
            MotionEvent down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0);
            MotionEvent up = MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x, y, 0);
            down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            webView.dispatchTouchEvent(down);
            webView.dispatchTouchEvent(up);
            down.recycle();
            up.recycle();
        });
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPip, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPip, newConfig);
        if (!isInPip && stopped) {
            // PIP 창을 X로 닫은 경우 (정지 → PIP 해제 순서) → 재생 멈춤
            stopPlayback();
        } else {
            pipJustClosed = !isInPip;
        }
        if (!isInPip && fsForPip) {
            // PIP에서 앱으로 돌아오면 PIP용 전체화면 해제
            fsForPip = false;
            webView.evaluateJavascript(
                    "document.fullscreenElement && document.exitFullscreen()", null);
        }
        webView.evaluateJavascript("window.__aftPip && window.__aftPip(" + isInPip + ")", null);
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
            PlaybackService.setPlaying(p);
        }
    }
}
