package com.adfreetube.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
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
    private TextView miniTitle, miniArtist, miniPlay;

    private View playerPage;
    private ImageView bigArt;
    private TextView pTitle, pArtist, pCur, pDur, pPlay, pShuffle, pRepeat, pStatus;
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
    private double curT = 0, durT = 0;
    private long lastServiceUpdate = 0;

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
        Song s = current();
        if (s == null) return;
        expectedId = s.id;
        curT = 0;
        durT = 0;
        player.loadUrl("https://m.youtube.com/watch?v=" + s.id);
        isPlaying = true;
        showSongInfo(s);
        MusicService.title = s.title;
        MusicService.artist = s.artist;
        MusicService.art = null;
        MusicService.playing = true;
        MusicService.posMs = 0;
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
        player.evaluateJavascript("window.__mp && window.__mp.play()", null);
        isPlaying = true;
        updatePlayButtons();
        pushService();
    }

    private void pause() {
        player.evaluateJavascript("window.__mp && window.__mp.pause()", null);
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
        public void onEnded(String id) {
            ui.post(() -> {
                if (id != null && id.equals(expectedId)) next(true);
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
        }
        boolean changed = playing != isPlaying;
        // 앱이 멈춘 상태로 원하는데 아직 재생 중이면 상태는 앱 기준으로 유지
        if (playing || !isPlaying) {
            isPlaying = playing;
        }
        updatePlayButtons();
        if (changed || System.currentTimeMillis() - lastServiceUpdate > 5000) pushService();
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
        new AlertDialog.Builder(this)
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
        new AlertDialog.Builder(this)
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
            tv.setTextColor(0xFF222222);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            tv.setTextIsSelectable(true);
            tv.setPadding(dp(20), dp(12), dp(20), dp(12));
            ScrollView sv = new ScrollView(this);
            sv.addView(tv);
            new AlertDialog.Builder(this)
                    .setTitle("가사 / 설명")
                    .setView(sv)
                    .setPositiveButton("닫기", null)
                    .show();
        });
    }

    // ---------------- 화면 만들기 ----------------

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView button(String s, View.OnClickListener l) {
        TextView b = text(s, 15, TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(SURFACE);
        bg.setCornerRadius(dp(20));
        b.setBackground(bg);
        b.setOnClickListener(l);
        return b;
    }

    private TextView iconButton(String s, float sp, View.OnClickListener l) {
        TextView b = text(s, sp, TEXT, false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setOnClickListener(l);
        return b;
    }

    private void showPage(View page) {
        pages.removeAllViews();
        pages.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (tabSearch != null) {
            tabSearch.setTextColor(page == searchPage ? ACCENT : SUB);
            tabLists.setTextColor(page == searchPage ? SUB : ACCENT);
        }
    }

    private View buildTabs() {
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackgroundColor(0xFF000000);
        tabSearch = iconButton("검색", 15, v -> showPage(searchPage));
        tabLists = iconButton("플레이리스트", 15, v -> {
            playlistsAdapter.notifyDataSetChanged();
            showPage(playlistsPage);
        });
        tabs.addView(tabSearch, new LinearLayout.LayoutParams(0, dp(52), 1f));
        tabs.addView(tabLists, new LinearLayout.LayoutParams(0, dp(52), 1f));
        return tabs;
    }

    private View buildSearchPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(12), dp(12), dp(12), 0);

        TextView title = text("AdFreeMusic", 24, TEXT, true);
        p.addView(title);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(6));

        searchBox = new EditText(this);
        searchBox.setHint("노래, 가수 검색");
        searchBox.setHintTextColor(SUB);
        searchBox.setTextColor(TEXT);
        searchBox.setSingleLine(true);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchBox.setInputType(InputType.TYPE_CLASS_TEXT);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(SURFACE);
        sbg.setCornerRadius(dp(10));
        searchBox.setBackground(sbg);
        searchBox.setPadding(dp(14), dp(10), dp(14), dp(10));
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                doSearch();
                return true;
            }
            return false;
        });
        row.addView(searchBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = button("검색", v -> doSearch());
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.leftMargin = dp(8);
        row.addView(go, glp);
        p.addView(row);

        searchStatus = text("", 14, SUB, false);
        searchStatus.setPadding(0, dp(8), 0, dp(8));
        searchStatus.setVisibility(View.GONE);
        p.addView(searchStatus);

        TextView hint = text("곡을 누르면 재생, 길게 누르면 플레이리스트에 담기", 12, SUB, false);
        hint.setPadding(0, 0, 0, dp(6));
        p.addView(hint);

        ListView lv = new ListView(this);
        lv.setDivider(null);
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
        p.setPadding(dp(12), dp(12), dp(12), 0);
        p.addView(text("플레이리스트", 24, TEXT, true));

        TextView add = button("+ 새 플레이리스트", v -> createPlaylist(null));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(10);
        alp.bottomMargin = dp(10);
        p.addView(add, alp);

        p.addView(text("누르면 열기, 길게 누르면 삭제", 12, SUB, false));

        ListView lv = new ListView(this);
        lv.setDivider(null);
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
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(4), dp(14), dp(4), dp(14));
                String n = names.get(i);
                row.addView(text(n, 17, TEXT, true));
                row.addView(text(playlistSongs(n).size() + "곡", 13, SUB, false));
                return row;
            }
        };
        playlistsAdapter.notifyDataSetChanged();
        lv.setAdapter(playlistsAdapter);
        lv.setOnItemClickListener((parent, view, position, id) ->
                showPage(buildPlaylistDetail((String) playlistsAdapter.getItem(position))));
        lv.setOnItemLongClickListener((parent, view, position, id) -> {
            final String n = (String) playlistsAdapter.getItem(position);
            new AlertDialog.Builder(this)
                    .setTitle("'" + n + "' 삭제할까요?")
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

    private View buildPlaylistDetail(final String name) {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(12), dp(12), dp(12), 0);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconButton("←", 22, v -> showPage(playlistsPage)));
        TextView t = text(name, 22, TEXT, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        p.addView(head);

        final List<Song> songs = playlistSongs(name);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(10), 0, dp(10));
        actions.addView(button("▶ 전체 재생", v -> playList(songs, 0)));
        TextView sh = button("셔플 재생", v -> {
            if (songs.isEmpty()) return;
            if (!shuffle) toggleShuffle();
            playList(songs, new Random().nextInt(songs.size()));
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(8);
        actions.addView(sh, slp);
        p.addView(actions);

        p.addView(text(songs.isEmpty() ? "아직 노래가 없어요. 검색에서 곡을 길게 눌러 담아보세요."
                : "누르면 재생, 길게 누르면 빼기", 12, SUB, false));

        ListView lv = new ListView(this);
        lv.setDivider(null);
        final SongAdapter ad = new SongAdapter(songs);
        lv.setAdapter(ad);
        lv.setOnItemClickListener((parent, view, position, id) -> playList(songs, position));
        lv.setOnItemLongClickListener((parent, view, position, id) -> {
            new AlertDialog.Builder(this)
                    .setTitle("플레이리스트에서 뺄까요?")
                    .setMessage(songs.get(position).title)
                    .setPositiveButton("빼기", (d, w) -> {
                        removeFromPlaylist(name, position);
                        showPage(buildPlaylistDetail(name));
                    })
                    .setNegativeButton("취소", null)
                    .show();
            return true;
        });
        p.addView(lv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        detailPage = p;
        return p;
    }

    private View buildMiniBar() {
        miniBar = new LinearLayout(this);
        miniBar.setOrientation(LinearLayout.HORIZONTAL);
        miniBar.setGravity(Gravity.CENTER_VERTICAL);
        miniBar.setBackgroundColor(SURFACE);
        miniBar.setPadding(dp(8), dp(6), dp(4), dp(6));
        miniBar.setVisibility(View.GONE);
        miniBar.setOnClickListener(v -> showPlayer(true));

        miniArt = new ImageView(this);
        miniArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniBar.addView(miniArt, new LinearLayout.LayoutParams(dp(48), dp(48)));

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
        miniBar.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        miniPlay = iconButton("⏸", 24, v -> togglePlay());
        miniBar.addView(miniPlay);
        miniBar.addView(iconButton("⏭", 24, v -> next(false)));
        return miniBar;
    }

    private View buildPlayerPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackgroundColor(BG);
        p.setClickable(true);
        p.setPadding(dp(24), dp(16), dp(24), dp(24));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.addView(iconButton("⌄", 28, v -> showPlayer(false)));
        p.addView(top);

        bigArt = new ImageView(this);
        bigArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int w = getResources().getDisplayMetrics().widthPixels - dp(48);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(w, Math.round(w * 9f / 16f));
        alp.topMargin = dp(24);
        p.addView(bigArt, alp);

        pTitle = text("", 22, TEXT, true);
        pTitle.setPadding(0, dp(24), 0, dp(4));
        pTitle.setMaxLines(2);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        p.addView(pTitle);
        pArtist = text("", 15, SUB, false);
        p.addView(pArtist);

        pStatus = text("", 13, ACCENT, false);
        pStatus.setPadding(0, dp(6), 0, 0);
        p.addView(pStatus);

        seek = new SeekBar(this);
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
        slp.topMargin = dp(16);
        p.addView(seek, slp);

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        pCur = text("0:00", 12, SUB, false);
        pDur = text("0:00", 12, SUB, false);
        pDur.setGravity(Gravity.END);
        times.addView(pCur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        times.addView(pDur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        p.addView(times);

        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER);
        ctl.setPadding(0, dp(16), 0, dp(16));
        pShuffle = iconButton("🔀", 22, v -> toggleShuffle());
        pPlay = iconButton("⏸", 40, v -> togglePlay());
        pRepeat = iconButton("🔁", 22, v -> toggleRepeat());
        ctl.addView(pShuffle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ctl.addView(iconButton("⏮", 30, v -> prev()), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ctl.addView(pPlay, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
        ctl.addView(iconButton("⏭", 30, v -> next(false)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ctl.addView(pRepeat, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        p.addView(ctl);

        LinearLayout extra = new LinearLayout(this);
        extra.setOrientation(LinearLayout.HORIZONTAL);
        extra.setGravity(Gravity.CENTER);
        extra.addView(button("가사", v -> showLyrics()));
        TextView add = button("+ 담기", v -> choosePlaylistFor(current()));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.leftMargin = dp(12);
        extra.addView(add, elp);
        p.addView(extra);
        return p;
    }

    private void showPlayer(boolean show) {
        playerPage.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void showSongInfo(Song s) {
        miniBar.setVisibility(View.VISIBLE);
        miniTitle.setText(s.title);
        miniArtist.setText(s.artist);
        pTitle.setText(s.title);
        pArtist.setText(s.artist);
        pCur.setText("0:00");
        pDur.setText(s.dur.isEmpty() ? "0:00" : s.dur);
        seek.setProgress(0);
        miniArt.setImageDrawable(null);
        bigArt.setImageDrawable(null);
        loadImage(s.thumb(), miniArt);
        loadImage(s.bigThumb(), bigArt);
        updatePlayButtons();
    }

    private void updatePlayButtons() {
        String icon = isPlaying ? "⏸" : "▶";
        if (miniPlay != null) miniPlay.setText(icon);
        if (pPlay != null) pPlay.setText(icon);
    }

    private void updateShuffleRepeat() {
        if (pShuffle == null) return;
        pShuffle.setTextColor(shuffle ? ACCENT : SUB);
        pShuffle.setAlpha(shuffle ? 1f : 0.5f);
        pRepeat.setText(repeat == 2 ? "🔂" : "🔁");
        pRepeat.setAlpha(repeat == 0 ? 0.5f : 1f);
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
                row.setPadding(0, dp(6), 0, dp(6));
                img = new ImageView(MusicActivity.this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                row.addView(img, new LinearLayout.LayoutParams(dp(96), dp(54)));
                LinearLayout texts = new LinearLayout(MusicActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(10), 0, 0, 0);
                t1 = text("", 15, TEXT, false);
                t1.setMaxLines(2);
                t1.setEllipsize(TextUtils.TruncateAt.END);
                t2 = text("", 12, SUB, false);
                t2.setSingleLine(true);
                t2.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(t1);
                texts.addView(t2);
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.setTag(new Object[]{img, t1, t2});
            }
            Song s = list.get(i);
            t1.setText(s.title);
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
