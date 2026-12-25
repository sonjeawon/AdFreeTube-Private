package com.adfreetube.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.net.Uri;
import android.provider.Settings;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// 멜론/스포티파이 스타일 음악 앱.
// 화면은 앱이 직접 그리고, 소리는 뒤에 숨긴 유튜브 페이지(WebView)에서 재생함.
public class MusicActivity extends Activity implements MusicService.Controls {

    // ---------------- 색상 ----------------
    private static final int BG = 0xFF121212;
    private static final int SURFACE = 0xFF1E1E1E;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int SUB = 0xFFAAAAAA;
    private static final int ACCENT = 0xFF1ED760;

    // ---------------- 노래 ----------------
    static class Song {
        String id, title, artist, dur;

        Song(String id, String title, String artist, String dur) {
            this.id = id;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.dur = dur == null ? "" : dur;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("title", title);
                o.put("artist", artist);
                o.put("dur", dur);
            } catch (Exception ignored) {
            }
            return o;
        }

        static Song fromJson(JSONObject o) {
            return new Song(o.optString("id"), o.optString("title"),
                    o.optString("artist"), o.optString("dur"));
        }

        String thumb() {
            return "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg";
        }

        String bigThumb() {
            return "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg";
        }
    }

    // ---------------- 화면 요소 ----------------
    private FrameLayout root;
    private WebView player;     // 숨은 재생용
    private WebView searcher;   // 숨은 검색용
    private FrameLayout pages;
    private View searchPage, playlistsPage;
    private TextView tabSearch, tabLists;

    private EditText searchBox;
    private TextView searchStatus;
    private final List<Song> results = new ArrayList<>();
    private SongAdapter resultAdapter;

    private BaseAdapter playlistsAdapter;

    private LinearLayout miniBar;
    private ImageView miniArt;
    private TextView miniTitle, miniArtist;
    private ImageView miniPlay;

    private View playerPage;
    private ImageView bigArt;
    private TextView pTitle, pArtist, pCur, pDur, pStatus;
    private ImageView pPlay, pShuffle, pRepeat;
    private SeekBar seek;
    private boolean userSeeking = false;

    // ---------------- 재생 상태 ----------------
    private final List<Song> queue = new ArrayList<>();
    private int[] order = new int[0];
    private int pos = -1;
    private boolean shuffle = false;
    private int repeat = 0; // 0 끔, 1 전체, 2 한 곡
    private String expectedId = "";
    private String lastStateId = "";
    private boolean isPlaying = false;
    private boolean wantPlaying = false; // 사용자가 원하는 상태 (멈춤이면 유튜브가 다시 틀어도 다시 멈춤)
    private long lastForcePause = 0;
    private long lastSpeakerCheck = 0;

    // 폰 스피커로는 재생 안 하기 (기본 켜짐)
    private boolean noSpeaker() {
        return prefs.getBoolean("no_speaker", true);
    }

    private boolean speakerBlocked() {
        return noSpeaker() && !MusicService.externalConnected(this);
    }
    private double curT = 0, durT = 0;
    private long lastServiceUpdate = 0;
    private long lastSave = 0;
    private double resumeT = 0;     // 다시 켰을 때 이어서 재생할 위치
    private boolean pageLoaded = false; // 현재 곡 페이지를 불러왔는지

    private String injectJs = "";
    private String musicJs = "";
    private int searchToken = 0;

    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> imgCache = new LruCache<>(60);

    // =====================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("music", MODE_PRIVATE);
        shuffle = prefs.getBoolean("shuffle", false);
        repeat = prefs.getInt("repeat", 0);

        injectJs = loadAsset("inject.js");
        musicJs = loadAsset("music.js");

        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(0xFF000000);

        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        setContentView(root);

        // 숨은 웹뷰들 (화면 뒤에 깔림)
        player = new BgWebView(this);
        setupPlayer(player);
        root.addView(player, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        searcher = new WebView(this);
        setupSearcher(searcher);
        root.addView(searcher, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        searcher.setVisibility(View.INVISIBLE);

        // 앱 화면
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setBackgroundColor(BG);
        main.setClickable(true);
        root.addView(main, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pages = new FrameLayout(this);
        main.addView(pages, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        main.addView(buildMiniBar());
        main.addView(buildTabs());

        searchPage = buildSearchPage();
        playlistsPage = buildPlaylistsPage();
        showPage(searchPage);

        playerPage = buildPlayerPage();
        playerPage.setVisibility(View.GONE);
        root.addView(playerPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        MusicService.controls = this;
        startForegroundService(new Intent(this, MusicService.class));
        updateShuffleRepeat();
        restoreState();

        if (getIntent() != null && getIntent().getBooleanExtra("autoplay", false)) {
            // 차 연결로 켜진 경우: 재생하고 화면은 뒤로 보냄 (내비 등 가리지 않게)
            ctlAutoPlay();
            ui.postDelayed(() -> moveTaskToBack(true), 4000);
        }
    }

    // ---------------- 웹뷰 설정 ----------------

    private void commonSettings(WebView w) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        String ua = s.getUserAgentString()
                .replace("; wv", "")
                .replaceAll("Version/\\d+\\.\\d+ ", "");
        s.setUserAgentString(ua);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            try {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, Collections.emptySet());
            } catch (Exception ignored) {
            }
        }
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
    }

    private WebViewClient adBlockingClient(final String js) {
        return new WebViewClient() {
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
                return !("http".equals(scheme) || "https".equals(scheme));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (js != null) view.evaluateJavascript(js, null);
                if (view == searcher) extractResults(searchToken, 0);
            }
        };
    }

    private void setupPlayer(WebView w) {
        commonSettings(w);
        w.getSettings().setMediaPlaybackRequiresUserGesture(false);
        w.addJavascriptInterface(new PlayerBridge(), "AFT");
        String js = injectJs + "\n" + musicJs;
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(w, js, Collections.singleton("*"));
        }
        w.setWebViewClient(adBlockingClient(js));
    }

    private void setupSearcher(WebView w) {
        commonSettings(w);
        // 검색 화면의 미리보기 영상은 재생 안 되게
        w.getSettings().setMediaPlaybackRequiresUserGesture(true);
        w.setWebViewClient(adBlockingClient(null));
    }

    // ---------------- 검색 ----------------

    private void doSearch() {
        String q = searchBox.getText().toString().trim();
        if (q.isEmpty()) return;
        hideKeyboard();
        searchToken++;
        searchStatus.setText("검색 중…");
        searchStatus.setVisibility(View.VISIBLE);
        try {
            searcher.loadUrl("https://m.youtube.com/results?search_query="
                    + URLEncoder.encode(q, "UTF-8"));
        } catch (Exception e) {
            searchStatus.setText("검색 실패");
        }
    }

    private static final String EXTRACT_JS = "(function(){"
            + "var out=[],seen={};"
            + "function txt(o){if(!o)return '';if(typeof o==='string')return o;if(o.simpleText)return o.simpleText;"
            + "if(o.runs)return o.runs.map(function(r){return r.text}).join('');if(o.content)return o.content;return '';}"
            + "function walk(o,d){if(!o||typeof o!=='object'||d>40||out.length>=40)return;"
            + "if(Array.isArray(o)){for(var i=0;i<o.length;i++)walk(o[i],d+1);return;}"
            + "var r=o.videoWithContextRenderer||o.videoRenderer||o.compactVideoRenderer;"
            + "if(r&&r.videoId&&!seen[r.videoId]){seen[r.videoId]=1;"
            + "var t=txt(r.headline)||txt(r.title);var a=txt(r.shortBylineText)||txt(r.ownerText)||txt(r.longBylineText);"
            + "if(t)out.push({id:r.videoId,title:t,artist:a,dur:txt(r.lengthText)});}"
            + "for(var k in o){if(Object.prototype.hasOwnProperty.call(o,k))walk(o[k],d+1);}}"
            + "try{walk(window.ytInitialData,0);}catch(e){}"
            + "if(!out.length){var as=document.querySelectorAll('a[href*=\"/watch?v=\"]');"
            + "for(var j=0;j<as.length&&out.length<40;j++){var m=/[?&]v=([^&]+)/.exec(as[j].getAttribute('href'));"
            + "if(!m||seen[m[1]])continue;var tt=(as[j].getAttribute('aria-label')||as[j].innerText||'').trim();"
            + "if(!tt)continue;seen[m[1]]=1;out.push({id:m[1],title:tt.split('\\n')[0],artist:'',dur:''});}}"
            + "return JSON.stringify(out);})()";

    private void extractResults(final int token, final int attempt) {
        searcher.evaluateJavascript(EXTRACT_JS, value -> {
            if (token != searchToken) return;
            List<Song> list = new ArrayList<>();
            try {
                Object o = new JSONTokener(value).nextValue();
                JSONArray arr = new JSONArray(o instanceof String ? (String) o : "[]");
                for (int i = 0; i < arr.length(); i++) {
                    list.add(Song.fromJson(arr.getJSONObject(i)));
                }
            } catch (Exception ignored) {
            }
            if (list.isEmpty() && attempt < 5) {
                ui.postDelayed(() -> extractResults(token, attempt + 1), 700);
                return;
            }
            results.clear();
            results.addAll(list);
            resultAdapter.notifyDataSetChanged();
            if (list.isEmpty()) {
                searchStatus.setText("검색 결과가 없어요");
                searchStatus.setVisibility(View.VISIBLE);
            } else {
                searchStatus.setVisibility(View.GONE);
            }
        });
    }

    // ---------------- 재생 목록(큐) ----------------

    private void playList(List<Song> list, int start) {
        if (list.isEmpty()) return;
        queue.clear();
        queue.addAll(list);
        buildOrder(start); // 여기서 누른 곡 위치로 맞춰짐
        playCurrent();
    }

    private void buildOrder(int first) {
        int n = queue.size();
        order = new int[n];
        if (!shuffle) {
            for (int i = 0; i < n; i++) order[i] = i;
            // 순서대로일 때는 고른 곡부터 시작하도록 pos를 맞춰줌
            pos = Math.max(0, first);
            return;
        }
        List<Integer> rest = new ArrayList<>();
        for (int i = 0; i < n; i++) if (i != first) rest.add(i);
        Collections.shuffle(rest, new Random());
        order[0] = Math.max(0, first);
        for (int i = 0; i < rest.size(); i++) order[i + 1] = rest.get(i);
        pos = 0;
    }

    private Song current() {
        if (pos < 0 || pos >= order.length) return null;
        return queue.get(order[pos]);
    }

    private void playCurrent() {
        playCurrentAt(0);
    }

    private void playCurrentAt(double startT) {
        Song s = current();
        if (s == null) return;
        if (speakerBlocked()) {
            // 곡은 골라두고, 차/이어폰 연결되면 재생
            expectedId = s.id;
            pageLoaded = false;
            wantPlaying = false;
            isPlaying = false;
            resumeT = startT;
            curT = startT;
            showSongInfo(s);
            saveState();
            MusicService.title = s.title;
            MusicService.artist = s.artist;
            MusicService.playing = false;
            MusicService.update();
            toast("폰 스피커로는 재생 안 해요. 차나 이어폰에 연결해 주세요");
            return;
        }
        expectedId = s.id;
        curT = startT;
        durT = 0;
        int st = (int) startT;
        player.loadUrl("https://m.youtube.com/watch?v=" + s.id + (st > 0 ? "&t=" + st + "s" : ""));
        pageLoaded = true;
        wantPlaying = true;
        resumeT = 0;
        saveState();
        isPlaying = true;
        showSongInfo(s);
        MusicService.title = s.title;
        MusicService.artist = s.artist;
        MusicService.art = null;
        MusicService.playing = true;
        MusicService.posMs = (long) (startT * 1000);
        MusicService.durMs = 0;
        MusicService.update();
        loadBitmap(s.bigThumb(), bmp -> {
            Song now = current();
            if (now != null && now.id.equals(s.id)) {
                MusicService.art = bmp;
                MusicService.update();
            }
        });
    }

    private void next(boolean auto) {
        if (queue.isEmpty()) return;
        if (auto && repeat == 2) {
            playCurrent();
            return;
        }
        if (pos + 1 < order.length) {
            pos++;
        } else if (repeat == 1) {
            if (shuffle) buildOrder(order[0]);
            pos = 0;
        } else {
            // 마지막 곡이 끝남
            if (auto) {
                pause();
                return;
            }
            pos = 0;
        }
        playCurrent();
    }

    private void prev() {
        if (queue.isEmpty()) return;
        if (curT > 3) {
            seekTo(0);
            return;
        }
        if (pos > 0) {
            pos--;
        } else if (repeat == 1) {
            pos = order.length - 1;
        } else {
            seekTo(0);
            return;
        }
        playCurrent();
    }

    private void play() {
        if (current() == null) return;
        if (speakerBlocked()) {
            toast("폰 스피커로는 재생 안 해요. 차나 이어폰에 연결해 주세요");
            return;
        }
        if (!pageLoaded) {
            playCurrentAt(resumeT);
            return;
        }
        player.evaluateJavascript("window.__mp && window.__mp.play()", null);
        wantPlaying = true;
        isPlaying = true;
        updatePlayButtons();
        pushService();
    }

    private void pause() {
        player.evaluateJavascript("window.__mp && window.__mp.pause()", null);
        wantPlaying = false;
        isPlaying = false;
        updatePlayButtons();
        pushService();
    }

    private void togglePlay() {
        if (isPlaying) pause();
        else play();
    }

    private void seekTo(double t) {
        player.evaluateJavascript("window.__mp && window.__mp.seek(" + t + ")", null);
        curT = t;
        pushService();
    }

    private void pushService() {
        MusicService.playing = isPlaying;
        MusicService.posMs = (long) (curT * 1000);
        MusicService.durMs = (long) (durT * 1000);
        MusicService.update();
        lastServiceUpdate = System.currentTimeMillis();
    }

    private void toggleShuffle() {
        shuffle = !shuffle;
        prefs.edit().putBoolean("shuffle", shuffle).apply();
        Song s = current();
        if (s != null) {
            int idx = queue.indexOf(s);
            buildOrder(idx);
            if (!shuffle) pos = idx;
        }
        updateShuffleRepeat();
    }

    private void toggleRepeat() {
        repeat = (repeat + 1) % 3;
        prefs.edit().putInt("repeat", repeat).apply();
        updateShuffleRepeat();
    }

    // 블루투스/알림창/잠금화면 버튼
    @Override
    public void ctlPlay() {
        ui.post(this::play);
    }

    @Override
    public void ctlPause() {
        ui.post(this::pause);
    }

    @Override
    public void ctlNext() {
        ui.post(() -> next(false));
    }

    @Override
    public void ctlPrev() {
        ui.post(this::prev);
    }

    @Override
    public void ctlSeek(long ms) {
        ui.post(() -> seekTo(ms / 1000.0));
    }

    @Override
    public void ctlAutoPlay() {
        // 블루투스 소리 연결이 잡힐 때까지 잠깐 기다렸다가 재생
        ui.postDelayed(() -> {
            if (!isPlaying && current() != null) play();
        }, 2500);
    }

    // ---------------- 마지막 상태 저장/복원 ----------------

    private void saveState() {
        lastSave = System.currentTimeMillis();
        if (queue.isEmpty()) return;
        JSONArray q = new JSONArray();
        for (Song x : queue) q.put(x.toJson());
        JSONArray o = new JSONArray();
        for (int v : order) o.put(v);
        prefs.edit()
                .putString("last_queue", q.toString())
                .putString("last_order", o.toString())
                .putInt("last_pos", pos)
                .putFloat("last_t", (float) curT)
                .apply();
    }

    private void restoreState() {
        try {
            JSONArray q = new JSONArray(prefs.getString("last_queue", "[]"));
            JSONArray o = new JSONArray(prefs.getString("last_order", "[]"));
            if (q.length() == 0 || o.length() != q.length()) return;
            queue.clear();
            for (int i = 0; i < q.length(); i++) queue.add(Song.fromJson(q.getJSONObject(i)));
            order = new int[o.length()];
            for (int i = 0; i < o.length(); i++) order[i] = o.getInt(i);
            pos = Math.max(0, Math.min(prefs.getInt("last_pos", 0), order.length - 1));
            resumeT = prefs.getFloat("last_t", 0);
            curT = resumeT;
            pageLoaded = false;
            isPlaying = false;
            wantPlaying = false;
            Song s = current();
            if (s == null) return;
            expectedId = s.id;
            showSongInfo(s);
            pCur.setText(fmt(resumeT));
            MusicService.title = s.title;
            MusicService.artist = s.artist;
            MusicService.playing = false;
            MusicService.posMs = (long) (resumeT * 1000);
            MusicService.update();
        } catch (Exception ignored) {
        }
    }

    // ---------------- 차 자동 재생 설정 ----------------

    private void carMenu() {
        String car = prefs.getString("car_name", "");
        String[] items = {
                "차 블루투스 등록" + (car.isEmpty() ? "" : "  (" + car.replace("  ✓ 등록됨", "") + ")"),
                "폰 스피커 소리:  " + (noSpeaker() ? "꺼짐 (차·이어폰에서만 재생)" : "켜짐")
        };
        dlg().setTitle("차 / 재생 설정")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        carSettings();
                    } else {
                        boolean on = !noSpeaker();
                        prefs.edit().putBoolean("no_speaker", on).apply();
                        toast(on ? "이제 차나 이어폰에 연결됐을 때만 재생돼요"
                                : "폰 스피커로도 재생돼요");
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private void carSettings() {
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 2);
            return;
        }
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter ad = bm != null ? bm.getAdapter() : null;
        if (ad == null || !ad.isEnabled()) {
            toast("블루투스를 먼저 켜주세요");
            return;
        }
        final List<String> addrs = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        String saved = prefs.getString("car_addr", "");
        try {
            for (BluetoothDevice d : ad.getBondedDevices()) {
                String n = d.getName() == null ? d.getAddress() : d.getName();
                addrs.add(d.getAddress());
                names.add(d.getAddress().equalsIgnoreCase(saved) ? n + "  ✓ 등록됨" : n);
            }
        } catch (SecurityException e) {
            toast("블루투스 권한이 필요해요");
            return;
        }
        names.add("자동 재생 끄기");
        dlg().setTitle("차 블루투스 고르기")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    if (which >= addrs.size()) {
                        prefs.edit().remove("car_addr").remove("car_name").apply();
                        toast("차 자동 재생을 껐어요");
                        return;
                    }
                    prefs.edit().putString("car_addr", addrs.get(which))
                            .putString("car_name", names.get(which)).apply();
                    toast("등록했어요. 이 기기에 연결되면 자동으로 재생돼요");
                    askOverlayPermission();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void askOverlayPermission() {
        if (Settings.canDrawOverlays(this)) return;
        dlg().setTitle("권한 하나만 허용해 주세요")
                .setMessage("앱을 꺼둔 상태에서도 차에 연결되면 자동으로 켜지려면 "
                        + "'다른 앱 위에 표시' 권한이 필요해요.\n\n"
                        + "다음 화면에서 AdFreeMusic을 허용으로 바꿔주세요.")
                .setPositiveButton("설정 열기", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton("나중에", null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 2 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            carSettings();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.getBooleanExtra("autoplay", false)) ctlAutoPlay();
    }

    private class PlayerBridge {
        @JavascriptInterface
        public void setPlaying(boolean p) {
        }

        @JavascriptInterface
        public void setVideoRect(float x, float y, float w, float h) {
        }

        @JavascriptInterface
        public void onState(String id, double t, double d, boolean playing, boolean ad) {
            ui.post(() -> handleState(id, t, d, playing, ad));
        }

        @JavascriptInterface
        public void onEnded(String id, double d) {
            ui.post(() -> {
                if (id == null || !id.equals(expectedId)) return;
                // 광고 끝을 곡 끝으로 착각하지 않게 곡 길이와 비교
                Song cur = current();
                int known = cur != null ? parseDur(cur.dur) : 0;
                if (known > 0 && d > 0 && Math.abs(d - known) > 8) return;
                next(true);
            });
        }
    }

    private void handleState(String id, double t, double d, boolean playing, boolean ad) {
        if (id == null) id = "";
        // 유튜브가 알아서 다른 영상으로 넘어가면 → 내 목록의 다음 곡으로
        if (lastStateId.equals(expectedId) && !id.isEmpty() && !id.equals(expectedId)) {
            lastStateId = id;
            next(true);
            return;
        }
        lastStateId = id;
        if (!id.equals(expectedId)) return;

        pStatus.setText(ad ? "광고 건너뛰는 중…" : "");
        if (!ad) {
            curT = t;
            durT = d;
            if (!userSeeking) {
                seek.setMax((int) Math.max(1, d));
                seek.setProgress((int) t);
            }
            pCur.setText(fmt(t));
            pDur.setText(fmt(d));
            if (miniProgress != null) miniProgress.setScaleX(d > 0 ? (float) (t / d) : 0f);
        }
        // 재생 중에 폰 스피커로 바뀌었으면 → 끔
        if (wantPlaying && noSpeaker()) {
            long now = System.currentTimeMillis();
            if (now - lastSpeakerCheck > 1000) {
                lastSpeakerCheck = now;
                if (!MusicService.externalConnected(this)) {
                    pause();
                    return;
                }
            }
        }
        // 멈춤을 원하는데 재생 중이면 → 다시 멈춤 (1초에 한 번)
        if (!wantPlaying && playing && !ad) {
            long now = System.currentTimeMillis();
            if (now - lastForcePause > 1000) {
                lastForcePause = now;
                player.evaluateJavascript("window.__mp && window.__mp.pause()", null);
            }
        }
        boolean shown = wantPlaying && playing;
        boolean changed = shown != isPlaying;
        isPlaying = shown;
        updatePlayButtons();
        if (changed || System.currentTimeMillis() - lastServiceUpdate > 5000) pushService();
        if (System.currentTimeMillis() - lastSave > 10000) saveState();
    }

    // "3:28" / "1:02:03" → 초
    private static int parseDur(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            int total = 0;
            for (String part : s.trim().split(":")) total = total * 60 + Integer.parseInt(part.trim());
            return total;
        } catch (Exception e) {
            return 0;
        }
    }

    private static String fmt(double sec) {
        int s = (int) Math.max(0, sec);
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    // ---------------- 플레이리스트 저장 ----------------

    private JSONObject loadPlaylists() {
        try {
            return new JSONObject(prefs.getString("playlists", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void savePlaylists(JSONObject o) {
        prefs.edit().putString("playlists", o.toString()).apply();
        if (playlistsAdapter != null) playlistsAdapter.notifyDataSetChanged();
    }

    private List<String> playlistNames() {
        List<String> names = new ArrayList<>();
        Iterator<String> it = loadPlaylists().keys();
        while (it.hasNext()) names.add(it.next());
        return names;
    }

    private List<Song> playlistSongs(String name) {
        List<Song> list = new ArrayList<>();
        JSONArray arr = loadPlaylists().optJSONArray(name);
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) list.add(Song.fromJson(o));
        }
        return list;
    }

    private void addToPlaylist(String name, Song s) {
        JSONObject all = loadPlaylists();
        JSONArray arr = all.optJSONArray(name);
        if (arr == null) arr = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && s.id.equals(o.optString("id"))) {
                toast("이미 들어 있어요");
                return;
            }
        }
        arr.put(s.toJson());
        try {
            all.put(name, arr);
        } catch (Exception ignored) {
        }
        savePlaylists(all);
        toast("'" + name + "'에 담았어요");
    }

    // 플레이리스트 곡 순서 저장
    private void savePlaylistSongs(String name, List<Song> songs) {
        JSONObject all = loadPlaylists();
        JSONArray arr = new JSONArray();
        for (Song x : songs) arr.put(x.toJson());
        try {
            all.put(name, arr);
        } catch (Exception ignored) {
        }
        savePlaylists(all);
    }

    private void removeFromPlaylist(String name, int index) {
        JSONObject all = loadPlaylists();
        JSONArray arr = all.optJSONArray(name);
        if (arr == null) return;
        arr.remove(index);
        try {
            all.put(name, arr);
        } catch (Exception ignored) {
        }
        savePlaylists(all);
    }

    private void createPlaylist(Runnable after) {
        final EditText et = new EditText(this);
        et.setHint("플레이리스트 이름");
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        dlg()
                .setTitle("새 플레이리스트")
                .setView(et)
                .setPositiveButton("만들기", (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (n.isEmpty()) return;
                    JSONObject all = loadPlaylists();
                    if (!all.has(n)) {
                        try {
                            all.put(n, new JSONArray());
                        } catch (Exception ignored) {
                        }
                        savePlaylists(all);
                    }
                    lastCreated = n;
                    if (after != null) after.run();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private String lastCreated = "";

    private void choosePlaylistFor(final Song s) {
        if (s == null) return;
        final List<String> names = playlistNames();
        String[] items = new String[names.size() + 1];
        for (int i = 0; i < names.size(); i++) items[i] = names.get(i);
        items[names.size()] = "+ 새 플레이리스트";
        dlg()
                .setTitle("플레이리스트에 담기")
                .setItems(items, (d, which) -> {
                    if (which < names.size()) {
                        addToPlaylist(names.get(which), s);
                    } else {
                        createPlaylist(() -> addToPlaylist(lastCreated, s));
                    }
                })
                .show();
    }

    // ---------------- 가사 ----------------

    private void showLyrics() {
        Song s = current();
        if (s == null) return;
        player.evaluateJavascript("window.__mp ? window.__mp.desc() : ''", value -> {
            String text = "";
            try {
                Object o = new JSONTokener(value).nextValue();
                if (o instanceof String) text = (String) o;
            } catch (Exception ignored) {
            }
            if (text.trim().isEmpty()) text = "이 영상에는 가사나 설명이 없어요.";
            TextView tv = new TextView(this);
            tv.setText(text);
            tv.setTextColor(0xFFEEEEEE);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            tv.setTextIsSelectable(true);
            tv.setPadding(dp(20), dp(12), dp(20), dp(12));
            ScrollView sv = new ScrollView(this);
            sv.addView(tv);
            dlg()
                    .setTitle("가사 / 설명")
                    .setView(sv)
                    .setPositiveButton("닫기", null)
                    .show();
        });
    }

    // ---------------- 화면 만들기 ----------------

    private static final int CARD = 0xFF2A2A2A;

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private AlertDialog.Builder dlg() {
        return new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert);
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void ripple(View v, boolean borderless) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(borderless
                ? android.R.attr.selectableItemBackgroundBorderless
                : android.R.attr.selectableItemBackground, tv, true);
        v.setBackgroundResource(tv.resourceId);
    }

    private static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    // 알약 모양 버튼 (filled = 초록 배경)
    private TextView button(String s, boolean filled, View.OnClickListener l) {
        TextView b = text(s, 14, filled ? 0xFF000000 : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(10), dp(18), dp(10));
        if (filled) {
            b.setBackground(round(ACCENT, dp(22)));
        } else {
            GradientDrawable g = round(0x00000000, dp(22));
            g.setStroke(dp(1), 0xFF777777);
            b.setBackground(g);
        }
        b.setOnClickListener(l);
        return b;
    }

    private TextView button(String s, View.OnClickListener l) {
        return button(s, false, l);
    }

    private ImageView icon(int res, int sizeDp, int color, View.OnClickListener l) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(res);
        iv.setColorFilter(color);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = dp(sizeDp * 0.22f);
        iv.setPadding(pad, pad, pad, pad);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        if (l != null) {
            ripple(iv, true);
            iv.setOnClickListener(l);
        }
        return iv;
    }

    private void roundClip(View v, final float radiusPx) {
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        v.setClipToOutline(true);
    }

    private ImageView thumb(int wDp, int hDp, float radiusDp) {
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(CARD);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(wDp), dp(hDp)));
        roundClip(iv, dp(radiusDp));
        return iv;
    }

    private TextView header(String s) {
        TextView t = text(s, 26, TEXT, true);
        t.setPadding(0, dp(8), 0, dp(4));
        return t;
    }

    private void showPage(View page) {
        pages.removeAllViews();
        pages.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        boolean s = page == searchPage;
        if (tabSearch != null) {
            tabSearch.setTextColor(s ? TEXT : SUB);
            tabLists.setTextColor(s ? SUB : TEXT);
            tabSearchIcon.setColorFilter(s ? TEXT : SUB);
            tabListsIcon.setColorFilter(s ? SUB : TEXT);
        }
    }

    private ImageView tabSearchIcon, tabListsIcon;

    private View tab(int iconRes, String label, View.OnClickListener l, boolean first) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        ripple(t, false);
        t.setOnClickListener(l);
        ImageView iv = icon(iconRes, 26, SUB, null);
        iv.setPadding(0, 0, 0, 0);
        t.addView(iv);
        TextView tv = text(label, 11, SUB, true);
        tv.setGravity(Gravity.CENTER);
        t.addView(tv);
        if (first) {
            tabSearchIcon = iv;
            tabSearch = tv;
        } else {
            tabListsIcon = iv;
            tabLists = tv;
        }
        return t;
    }

    private View buildTabs() {
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackgroundColor(0xFF000000);
        tabs.setPadding(0, dp(6), 0, dp(6));
        tabs.addView(tab(R.drawable.ic_m_search, "검색", v -> showPage(searchPage), true),
                new LinearLayout.LayoutParams(0, dp(52), 1f));
        tabs.addView(tab(R.drawable.ic_m_library, "내 플레이리스트", v -> {
            playlistsAdapter.notifyDataSetChanged();
            showPage(playlistsPage);
        }, false), new LinearLayout.LayoutParams(0, dp(52), 1f));
        return tabs;
    }

    private View buildSearchPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(16), dp(16), 0);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(header("검색"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(icon(R.drawable.ic_m_car, 44, TEXT, v -> carMenu()));
        p.addView(head);

        // 검색창: 흰 알약 + 돋보기
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(round(0xFFFFFFFF, dp(10)));
        bar.setPadding(dp(6), 0, dp(10), 0);
        bar.addView(icon(R.drawable.ic_m_search, 40, 0xFF121212, v -> doSearch()));

        searchBox = new EditText(this);
        searchBox.setHint("어떤 노래를 듣고 싶으세요?");
        searchBox.setHintTextColor(0xFF777777);
        searchBox.setTextColor(0xFF121212);
        searchBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        searchBox.setSingleLine(true);
        searchBox.setBackground(null);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchBox.setInputType(InputType.TYPE_CLASS_TEXT);
        searchBox.setPadding(dp(4), dp(12), dp(4), dp(12));
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                doSearch();
                return true;
            }
            return false;
        });
        bar.addView(searchBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(8);
        p.addView(bar, blp);

        searchStatus = text("", 14, SUB, false);
        searchStatus.setPadding(0, dp(12), 0, dp(4));
        searchStatus.setVisibility(View.GONE);
        p.addView(searchStatus);

        TextView hint = text("곡을 누르면 재생 · 길게 누르면 플레이리스트에 담기", 12, SUB, false);
        hint.setPadding(0, dp(10), 0, dp(6));
        p.addView(hint);

        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setSelector(android.R.color.transparent);
        resultAdapter = new SongAdapter(results);
        lv.setAdapter(resultAdapter);
        lv.setOnItemClickListener((parent, view, position, id) -> playList(results, position));
        lv.setOnItemLongClickListener((parent, view, position, id) -> {
            choosePlaylistFor(results.get(position));
            return true;
        });
        p.addView(lv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return p;
    }

    private View buildPlaylistsPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(16), dp(16), 0);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(header("내 플레이리스트"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(button("+ 새로 만들기", v -> createPlaylist(null)));
        p.addView(head);

        TextView hint = text("누르면 열기 · 길게 누르면 삭제", 12, SUB, false);
        hint.setPadding(0, dp(4), 0, dp(10));
        p.addView(hint);

        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setSelector(android.R.color.transparent);
        playlistsAdapter = new BaseAdapter() {
            List<String> names = new ArrayList<>();

            @Override
            public void notifyDataSetChanged() {
                names = playlistNames();
                super.notifyDataSetChanged();
            }

            @Override
            public int getCount() {
                return names.size();
            }

            @Override
            public Object getItem(int i) {
                return names.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                LinearLayout row = new LinearLayout(MusicActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(8), 0, dp(8));
                ripple(row, false);
                String n = names.get(i);
                List<Song> songs = playlistSongs(n);

                ImageView cover = thumb(60, 60, 6);
                if (songs.isEmpty()) {
                    cover.setImageResource(R.drawable.ic_m_note);
                    cover.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                    cover.setColorFilter(SUB);
                } else {
                    loadImage(songs.get(0).thumb(), cover);
                }
                row.addView(cover);

                LinearLayout texts = new LinearLayout(MusicActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(14), 0, 0, 0);
                TextView t1 = text(n, 16, TEXT, true);
                t1.setSingleLine(true);
                t1.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(t1);
                texts.addView(text("플레이리스트 · " + songs.size() + "곡", 13, SUB, false));
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                return row;
            }
        };
        playlistsAdapter.notifyDataSetChanged();
        lv.setAdapter(playlistsAdapter);
        lv.setOnItemClickListener((parent, view, position, id) ->
                showPage(buildPlaylistDetail((String) playlistsAdapter.getItem(position))));
        lv.setOnItemLongClickListener((parent, view, position, id) -> {
            final String n = (String) playlistsAdapter.getItem(position);
            dlg().setTitle("'" + n + "' 삭제할까요?")
                    .setPositiveButton("삭제", (d, w) -> {
                        JSONObject all = loadPlaylists();
                        all.remove(n);
                        savePlaylists(all);
                    })
                    .setNegativeButton("취소", null)
                    .show();
            return true;
        });
        p.addView(lv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return p;
    }

    private View detailPage;
    private RecyclerView.Adapter<?> detailAdapter;

    private View buildPlaylistDetail(final String name) {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(8), dp(16), 0);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.addView(icon(R.drawable.ic_m_back, 44, TEXT, v -> showPage(playlistsPage)));
        p.addView(top);

        final List<Song> songs = playlistSongs(name);

        // 커버 + 이름
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.HORIZONTAL);
        info.setGravity(Gravity.CENTER_VERTICAL);
        info.setPadding(0, dp(4), 0, dp(12));
        ImageView cover = thumb(110, 110, 8);
        if (songs.isEmpty()) {
            cover.setImageResource(R.drawable.ic_m_note);
            cover.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            cover.setColorFilter(SUB);
        } else {
            loadImage(songs.get(0).bigThumb(), cover);
        }
        info.addView(cover);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(16), 0, 0, 0);
        TextView t = text(name, 24, TEXT, true);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(t);
        texts.addView(text(songs.size() + "곡", 13, SUB, false));
        info.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        p.addView(info);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, 0, 0, dp(10));
        actions.addView(button("▶  전체 재생", true, v -> playList(songs, 0)));
        TextView sh = button("셔플 재생", v -> {
            if (songs.isEmpty()) return;
            if (!shuffle) toggleShuffle();
            playList(songs, new Random().nextInt(songs.size()));
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(10);
        actions.addView(sh, slp);
        p.addView(actions);

        p.addView(text(songs.isEmpty() ? "아직 노래가 없어요. 검색에서 곡을 길게 눌러 담아보세요."
                : "누르면 재생 · 길게 누르면 빼기 · ≡ 잡고 끌어서 순서 바꾸기", 12, SUB, false));

        RecyclerView rv = new RecyclerView(this);
        rv.setLayoutManager(new LinearLayoutManager(this));
        final OrderAdapter oa = new OrderAdapter(name, songs);
        detailAdapter = oa;
        rv.setAdapter(oa);
        ItemTouchHelper helper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            private boolean moved = false;

            @Override
            public boolean onMove(RecyclerView r, RecyclerView.ViewHolder from, RecyclerView.ViewHolder to) {
                int f = from.getBindingAdapterPosition();
                int t = to.getBindingAdapterPosition();
                if (f < 0 || t < 0) return false;
                Collections.swap(songs, f, t);
                oa.notifyItemMoved(f, t);
                moved = true;
                return true;
            }

            @Override
            public void onSwiped(RecyclerView.ViewHolder vh, int dir) {
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return false; // 길게 누르기는 '빼기'로 씀, 끌기는 ≡ 손잡이로
            }

            @Override
            public void onSelectedChanged(RecyclerView.ViewHolder vh, int state) {
                super.onSelectedChanged(vh, state);
                if (vh != null && state == ItemTouchHelper.ACTION_STATE_DRAG) {
                    vh.itemView.setBackgroundColor(CARD);
                    vh.itemView.setElevation(dp(6));
                }
            }

            @Override
            public void clearView(RecyclerView r, RecyclerView.ViewHolder vh) {
                super.clearView(r, vh);
                vh.itemView.setElevation(0);
                ripple(vh.itemView, false);
                if (moved) {
                    moved = false;
                    savePlaylistSongs(name, songs);
                }
            }
        });
        helper.attachToRecyclerView(rv);
        oa.touch = helper;
        p.addView(rv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        detailPage = p;
        return p;
    }

    private View miniProgress;

    private View buildMiniBar() {
        // 둥근 카드 + 아래쪽 얇은 진행선
        FrameLayout outer = new FrameLayout(this);
        outer.setPadding(dp(8), dp(4), dp(8), dp(4));
        outer.setVisibility(View.GONE);
        miniBar = new LinearLayout(this);  // 보이기/숨기기는 outer로
        FrameLayout card = new FrameLayout(this);
        card.setBackground(round(CARD, dp(8)));
        roundClip(card, dp(8));
        outer.addView(card);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(8), dp(4), dp(8));
        ripple(row, false);
        row.setOnClickListener(v -> showPlayer(true));
        card.addView(row);

        miniArt = thumb(44, 44, 4);
        row.addView(miniArt);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, dp(6), 0);
        miniTitle = text("", 14, TEXT, true);
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        miniArtist = text("", 12, SUB, false);
        miniArtist.setSingleLine(true);
        miniArtist.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(miniTitle);
        texts.addView(miniArtist);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        miniPlay = icon(R.drawable.ic_m_pause, 44, TEXT, v -> togglePlay());
        row.addView(miniPlay);
        row.addView(icon(R.drawable.ic_m_next, 44, TEXT, v -> next(false)));

        miniProgress = new View(this);
        miniProgress.setBackgroundColor(TEXT);
        miniProgress.setPivotX(0);
        miniProgress.setScaleX(0);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2), Gravity.BOTTOM);
        plp.leftMargin = dp(8);
        plp.rightMargin = dp(8);
        card.addView(miniProgress, plp);

        miniOuter = outer;
        return outer;
    }

    private View miniOuter;
    private View playerBg;
    private TextView pTitleSmall;

    private View buildPlayerPage() {
        FrameLayout frame = new FrameLayout(this);
        frame.setClickable(true);
        frame.setBackgroundColor(BG);
        playerBg = new View(this);
        frame.addView(playerBg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(24), dp(12), dp(24), dp(24));
        frame.addView(p, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 위: 내리기 버튼 + 가운데 "지금 재생 중"
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(icon(R.drawable.ic_m_down, 44, TEXT, v -> showPlayer(false)));
        pTitleSmall = text("지금 재생 중", 12, TEXT, true);
        pTitleSmall.setGravity(Gravity.CENTER);
        top.addView(pTitleSmall, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(dp(44), dp(44)));
        p.addView(top);

        // 앨범아트 (정사각형, 둥근 모서리)
        int sw = getResources().getDisplayMetrics().widthPixels - dp(48);
        int sh = getResources().getDisplayMetrics().heightPixels;
        int size = Math.min(sw, Math.round(sh * 0.42f));
        FrameLayout artBox = new FrameLayout(this);
        LinearLayout.LayoutParams abl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        p.addView(artBox, abl);
        bigArt = new ImageView(this);
        bigArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bigArt.setBackgroundColor(CARD);
        bigArt.setElevation(dp(12));
        roundClip(bigArt, dp(10));
        artBox.addView(bigArt, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));

        // 제목 + 담기
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(0, dp(16), 0, 0);
        LinearLayout tt = new LinearLayout(this);
        tt.setOrientation(LinearLayout.VERTICAL);
        pTitle = text("", 21, TEXT, true);
        pTitle.setMaxLines(2);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        tt.addView(pTitle);
        pArtist = text("", 15, SUB, false);
        pArtist.setSingleLine(true);
        pArtist.setEllipsize(TextUtils.TruncateAt.END);
        pArtist.setPadding(0, dp(2), 0, 0);
        tt.addView(pArtist);
        titleRow.addView(tt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleRow.addView(icon(R.drawable.ic_m_add, 44, TEXT, v -> choosePlaylistFor(current())));
        p.addView(titleRow);

        pStatus = text("", 13, ACCENT, false);
        pStatus.setPadding(0, dp(4), 0, 0);
        p.addView(pStatus);

        seek = new SeekBar(this);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(TEXT));
        seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF777777));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(TEXT));
        seek.setPadding(dp(4), dp(8), dp(4), dp(8));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) pCur.setText(fmt(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                seekTo(sb.getProgress());
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        p.addView(seek, slp);

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        times.setPadding(dp(4), 0, dp(4), 0);
        pCur = text("0:00", 12, SUB, false);
        pDur = text("0:00", 12, SUB, false);
        pDur.setGravity(Gravity.END);
        times.addView(pCur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        times.addView(pDur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        p.addView(times);

        // 재생 버튼 줄
        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER_VERTICAL);
        ctl.setPadding(0, dp(12), 0, dp(12));
        pShuffle = icon(R.drawable.ic_m_shuffle, 44, SUB, v -> toggleShuffle());
        pRepeat = icon(R.drawable.ic_m_repeat, 44, SUB, v -> toggleRepeat());
        pPlay = icon(R.drawable.ic_m_pause, 72, 0xFF000000, v -> togglePlay());
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(TEXT);
        pPlay.setBackground(circle);
        int pp = dp(16);
        pPlay.setPadding(pp, pp, pp, pp);

        ctl.addView(pShuffle);
        ctl.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        ctl.addView(icon(R.drawable.ic_m_prev, 56, TEXT, v -> prev()));
        ctl.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        ctl.addView(pPlay);
        ctl.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        ctl.addView(icon(R.drawable.ic_m_next, 56, TEXT, v -> next(false)));
        ctl.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        ctl.addView(pRepeat);
        p.addView(ctl);

        // 아래: 가사
        LinearLayout extra = new LinearLayout(this);
        extra.setOrientation(LinearLayout.HORIZONTAL);
        extra.setGravity(Gravity.CENTER);
        TextView lyrics = button("가사 보기", v -> showLyrics());
        extra.addView(lyrics);
        p.addView(extra);
        return frame;
    }

    private void showPlayer(boolean show) {
        if (show) {
            playerPage.setVisibility(View.VISIBLE);
            playerPage.setTranslationY(playerPage.getHeight() > 0 ? playerPage.getHeight() : dp(600));
            playerPage.animate().translationY(0).setDuration(220).start();
        } else {
            playerPage.animate().translationY(playerPage.getHeight()).setDuration(200)
                    .withEndAction(() -> playerPage.setVisibility(View.GONE)).start();
        }
    }

    // 앨범 사진의 평균 색으로 재생 화면 배경을 칠함
    private void applyArtColor(Bitmap b) {
        int c = BG;
        try {
            Bitmap one = Bitmap.createScaledBitmap(b, 1, 1, true);
            c = one.getPixel(0, 0);
        } catch (Exception ignored) {
        }
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(c, hsv);
        hsv[2] = Math.min(hsv[2], 0.45f);
        hsv[1] = Math.min(1f, hsv[1] * 1.2f);
        int top = android.graphics.Color.HSVToColor(hsv);
        playerBg.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, BG}));
    }

    private void showSongInfo(Song s) {
        miniOuter.setVisibility(View.VISIBLE);
        miniTitle.setText(s.title);
        miniArtist.setText(s.artist);
        pTitle.setText(s.title);
        pArtist.setText(s.artist);
        pCur.setText("0:00");
        pDur.setText(s.dur.isEmpty() ? "0:00" : s.dur);
        seek.setProgress(0);
        miniProgress.setScaleX(0);
        miniArt.setImageDrawable(null);
        bigArt.setImageDrawable(null);
        loadImage(s.thumb(), miniArt);
        final String url = s.bigThumb();
        bigArt.setTag(url);
        loadBitmap(url, b -> {
            if (url.equals(bigArt.getTag())) {
                bigArt.setImageBitmap(b);
                applyArtColor(b);
            }
        });
        updatePlayButtons();
        if (resultAdapter != null) resultAdapter.notifyDataSetChanged();
        if (detailAdapter != null) detailAdapter.notifyDataSetChanged();
    }

    private void updatePlayButtons() {
        int res = isPlaying ? R.drawable.ic_m_pause : R.drawable.ic_m_play;
        if (miniPlay != null) miniPlay.setImageResource(res);
        if (pPlay != null) pPlay.setImageResource(res);
    }

    private void updateShuffleRepeat() {
        if (pShuffle == null) return;
        pShuffle.setColorFilter(shuffle ? ACCENT : SUB);
        pRepeat.setImageResource(repeat == 2 ? R.drawable.ic_m_repeat_one : R.drawable.ic_m_repeat);
        pRepeat.setColorFilter(repeat == 0 ? SUB : ACCENT);
        String msg = repeat == 0 ? "반복 끔" : repeat == 1 ? "전체 반복" : "한 곡 반복";
        pRepeat.setContentDescription(msg);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
        searchBox.clearFocus();
    }

    // ---------------- 플레이리스트 상세 (순서 바꾸기 가능) ----------------

    private class OrderHolder extends RecyclerView.ViewHolder {
        final ImageView img;
        final TextView t1, t2;
        final ImageView handle;

        OrderHolder(LinearLayout row, ImageView img, TextView t1, TextView t2, ImageView handle) {
            super(row);
            this.img = img;
            this.t1 = t1;
            this.t2 = t2;
            this.handle = handle;
        }
    }

    private class OrderAdapter extends RecyclerView.Adapter<OrderHolder> {
        final String name;
        final List<Song> songs;
        ItemTouchHelper touch;

        OrderAdapter(String name, List<Song> songs) {
            this.name = name;
            this.songs = songs;
        }

        @Override
        public OrderHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(MusicActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(7), 0, dp(7));
            row.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            ripple(row, false);
            ImageView img = thumb(56, 56, 4);
            row.addView(img);
            LinearLayout texts = new LinearLayout(MusicActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(12), 0, dp(4), 0);
            TextView t1 = text("", 15, TEXT, false);
            t1.setMaxLines(2);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            TextView t2 = text("", 13, SUB, false);
            t2.setSingleLine(true);
            t2.setEllipsize(TextUtils.TruncateAt.END);
            t2.setPadding(0, dp(2), 0, 0);
            texts.addView(t1);
            texts.addView(t2);
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            ImageView handle = icon(R.drawable.ic_m_drag, 44, SUB, null);
            row.addView(handle);
            return new OrderHolder(row, img, t1, t2, handle);
        }

        @Override
        public void onBindViewHolder(final OrderHolder h, int position) {
            Song s = songs.get(position);
            Song now = current();
            boolean playingThis = now != null && now.id.equals(s.id);
            h.t1.setText(s.title);
            h.t1.setTextColor(playingThis ? ACCENT : TEXT);
            h.t2.setText(s.dur.isEmpty() ? s.artist : s.artist + " · " + s.dur);
            h.img.setImageDrawable(null);
            loadImage(s.thumb(), h.img);
            h.itemView.setOnClickListener(v -> {
                int pos = h.getBindingAdapterPosition();
                if (pos >= 0) playList(songs, pos);
            });
            h.itemView.setOnLongClickListener(v -> {
                final int pos = h.getBindingAdapterPosition();
                if (pos < 0) return true;
                dlg().setTitle("플레이리스트에서 뺄까요?")
                        .setMessage(songs.get(pos).title)
                        .setPositiveButton("빼기", (d, w) -> {
                            songs.remove(pos);
                            savePlaylistSongs(name, songs);
                            showPage(buildPlaylistDetail(name));
                        })
                        .setNegativeButton("취소", null)
                        .show();
                return true;
            });
            h.handle.setOnTouchListener((v, e) -> {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && touch != null) {
                    touch.startDrag(h);
                }
                return false;
            });
        }

        @Override
        public int getItemCount() {
            return songs.size();
        }
    }

    // ---------------- 노래 목록 ----------------

    private class SongAdapter extends BaseAdapter {
        private final List<Song> list;

        SongAdapter(List<Song> list) {
            this.list = list;
        }

        @Override
        public int getCount() {
            return list.size();
        }

        @Override
        public Object getItem(int i) {
            return list.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            LinearLayout row;
            ImageView img;
            TextView t1, t2;
            if (convert instanceof LinearLayout && convert.getTag() instanceof Object[]) {
                row = (LinearLayout) convert;
                Object[] h = (Object[]) convert.getTag();
                img = (ImageView) h[0];
                t1 = (TextView) h[1];
                t2 = (TextView) h[2];
            } else {
                row = new LinearLayout(MusicActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(7), 0, dp(7));
                ripple(row, false);
                img = thumb(56, 56, 4);
                row.addView(img);
                LinearLayout texts = new LinearLayout(MusicActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(12), 0, 0, 0);
                t1 = text("", 15, TEXT, false);
                t1.setMaxLines(2);
                t1.setEllipsize(TextUtils.TruncateAt.END);
                t2 = text("", 13, SUB, false);
                t2.setSingleLine(true);
                t2.setEllipsize(TextUtils.TruncateAt.END);
                t2.setPadding(0, dp(2), 0, 0);
                texts.addView(t1);
                texts.addView(t2);
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.setTag(new Object[]{img, t1, t2});
            }
            Song s = list.get(i);
            Song now = current();
            boolean playingThis = now != null && now.id.equals(s.id);
            t1.setText(s.title);
            t1.setTextColor(playingThis ? ACCENT : TEXT);
            t2.setText(s.dur.isEmpty() ? s.artist : s.artist + " · " + s.dur);
            img.setImageDrawable(null);
            loadImage(s.thumb(), img);
            return row;
        }
    }

    // ---------------- 이미지 불러오기 ----------------

    interface BitmapCallback {
        void done(Bitmap b);
    }

    private void loadBitmap(final String url, final BitmapCallback cb) {
        Bitmap cached = imgCache.get(url);
        if (cached != null) {
            cb.done(cached);
            return;
        }
        io.execute(() -> {
            Bitmap b = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream()) {
                    b = BitmapFactory.decodeStream(in);
                }
                c.disconnect();
            } catch (Exception ignored) {
            }
            final Bitmap res = b;
            if (res != null) imgCache.put(url, res);
            ui.post(() -> {
                if (res != null) cb.done(res);
            });
        });
    }

    private void loadImage(final String url, final ImageView iv) {
        iv.setTag(url);
        loadBitmap(url, b -> {
            if (url.equals(iv.getTag())) iv.setImageBitmap(b);
        });
    }

    // ---------------- 생명주기 ----------------

    @Override
    protected void onPause() {
        super.onPause();
        saveState();
        // 백그라운드에서도 재생 유지 (웹뷰를 멈추지 않음)
        player.evaluateJavascript("window.__aftBg && window.__aftBg(true)", null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        player.onResume();
        player.resumeTimers();
        player.evaluateJavascript("window.__aftBg && window.__aftBg(false)", null);
    }

    @Override
    public void onBackPressed() {
        if (playerPage.getVisibility() == View.VISIBLE) {
            showPlayer(false);
        } else if (pages.getChildCount() > 0 && pages.getChildAt(0) == detailPage) {
            showPage(playlistsPage);
        } else {
            moveTaskToBack(true);
        }
    }

    @Override
    protected void onDestroy() {
        if (MusicService.controls == this) MusicService.controls = null;
        stopService(new Intent(this, MusicService.class));
        player.destroy();
        searcher.destroy();
        io.shutdownNow();
        super.onDestroy();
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
}
