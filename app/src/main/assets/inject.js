(function () {
  if (window.__aftLoaded) return;
  window.__aftLoaded = true;

  // ---------- 0. (뮤직 앱) 자바스크립트에서도 PC로 보이게 ----------
  if (window.__aftDesktop) {
    try {
      Object.defineProperty(Navigator.prototype, 'platform', { get: function () { return 'Linux x86_64'; }, configurable: true });
      var orig = navigator.userAgentData;
      if (orig) {
        var fake = {
          brands: orig.brands,
          mobile: false,
          platform: 'Linux',
          toJSON: function () { return { brands: orig.brands, mobile: false, platform: 'Linux' }; },
          getHighEntropyValues: function (hints) {
            return orig.getHighEntropyValues(hints).then(function (v) {
              v.mobile = false; v.platform = 'Linux'; v.platformVersion = '6.1.0';
              v.model = ''; v.architecture = 'x86';
              return v;
            });
          }
        };
        Object.defineProperty(Navigator.prototype, 'userAgentData', { get: function () { return fake; }, configurable: true });
      }
    } catch (e) {}
  }

  // ---------- 광고 원천 차단: 유튜브가 보내는 영상 정보에서 광고 목록을 지움 ----------
  var AD_KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams'];
  function pruneAds(o, depth) {
    if (!o || typeof o !== 'object' || (depth || 0) > 3) return o;
    try {
      if (Array.isArray(o)) {
        for (var i = 0; i < o.length; i++) pruneAds(o[i], (depth || 0) + 1);
        return o;
      }
      for (var k = 0; k < AD_KEYS.length; k++) {
        if (AD_KEYS[k] in o) delete o[AD_KEYS[k]];
      }
      if (o.playerResponse) pruneAds(o.playerResponse, (depth || 0) + 1);
      if (o.response) pruneAds(o.response, (depth || 0) + 1);
    } catch (e) {}
    return o;
  }
  try {
    var origParse = JSON.parse;
    JSON.parse = function () {
      return pruneAds(origParse.apply(this, arguments), 0);
    };
  } catch (e) {}
  try {
    var origJson = Response.prototype.json;
    Response.prototype.json = function () {
      return origJson.apply(this, arguments).then(function (o) { return pruneAds(o, 0); });
    };
  } catch (e) {}
  try {
    var initPR;
    Object.defineProperty(window, 'ytInitialPlayerResponse', {
      configurable: true,
      get: function () { return initPR; },
      set: function (v) { initPR = pruneAds(v, 0); }
    });
  } catch (e) {}

  // ---------- 1. 화면 꺼져도 재생: 페이지가 항상 "보이는 중"이라고 믿게 함 ----------
  try {
    Object.defineProperty(Document.prototype, 'hidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(Document.prototype, 'webkitHidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(Document.prototype, 'visibilityState', { get: function () { return 'visible'; }, configurable: true });
    Object.defineProperty(Document.prototype, 'webkitVisibilityState', { get: function () { return 'visible'; }, configurable: true });
  } catch (e) {}
  try { Document.prototype.hasFocus = function () { return true; }; } catch (e) {}

  function blockPageEvent(e) {
    if (e.target === window || e.target === document) {
      e.stopImmediatePropagation();
    }
  }
  ['visibilitychange', 'webkitvisibilitychange', 'blur', 'pagehide', 'freeze'].forEach(function (name) {
    window.addEventListener(name, blockPageEvent, true);
    document.addEventListener(name, blockPageEvent, true);
  });

  // ---------- 광고 중인지 판별 (유튜브가 표시 방식을 바꿔도 잡히게 여러 기준) ----------
  var AD_MARKERS = [
    '.ytp-ad-player-overlay', '.ytp-ad-player-overlay-layout', '.ytp-ad-badge',
    '.ytp-ad-simple-ad-badge', '.ytp-ad-preview-container', '.ytp-ad-duration-remaining',
    '.ytp-ad-skip-button', '.ytp-ad-skip-button-modern', '.ytp-skip-ad-button',
    '.ytp-ad-skip-button-slot', '[class*="ad-badge"]', '[class*="skip-ad"]',
    '[class*="ad-countdown"]', '.ytp-ad-text'
  ].join(',');
  function adPlayerEl() {
    var p = document.querySelector('.ad-showing, .ad-interrupting');
    if (p) return p;
    var mp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
    if (mp && mp.querySelector(AD_MARKERS)) return mp;
    return null;
  }
  window.__aftAdPlayer = adPlayerEl;

  // 플레이어 안에서 "건너뛰기 / Skip" 글자가 있는 버튼을 찾아 누름
  function clickSkipByText(player) {
    if (!player) return;
    var els = player.querySelectorAll('button, [role="button"], .ytp-ad-skip-button-container, [class*="skip"]');
    for (var i = 0; i < els.length; i++) {
      var t = (els[i].innerText || els[i].getAttribute('aria-label') || '').replace(/\s+/g, '');
      if (/건너뛰기|광고건너뛰기|^Skip|SkipAd|Skip$/i.test(t)) {
        try { els[i].click(); } catch (e) {}
      }
    }
  }

  // ---------- 2. 광고 영역 숨기기 + PIP 화면 ----------
  var CSS = [
    'ytm-promoted-sparkles-web-renderer',
    'ytm-promoted-sparkles-text-search-renderer',
    'ytm-promoted-video-renderer',
    'ytm-companion-ad-renderer',
    'ytm-companion-slot',
    'ad-slot-renderer',
    'ytm-ad-slot-renderer',
    'ytd-ad-slot-renderer',
    'ytm-in-feed-ad-layout-renderer',
    'ytm-display-ad-renderer',
    'ytm-banner-promo-renderer',
    'ytm-mealbar-promo-renderer',
    'ytmusic-mealbar-promo-renderer',
    'ytm-statement-banner-renderer',
    'ytm-upsell-dialog-renderer',
    'ytm-open-app-banner',
    'ytm-app-promo-banner-renderer',
    '#player-ads',
    '.ytp-ad-overlay-container',
    '.ytp-ad-image-overlay',
    '.ytp-ad-text-overlay',
    '.ytp-ad-player-overlay-layout'
  ].join(',') + '{display:none !important;}';

  if (window.__aftMini) {
    // 작은 창 페이지는 스크롤 고정 (영상이 화면 밖으로 밀리지 않게)
    CSS += 'html,body{overflow:hidden !important;}';
  }

  function ensureStyle() {
    if (document.getElementById('__aft_style')) return;
    var parent = document.head || document.documentElement;
    if (!parent) return;
    var st = document.createElement('style');
    st.id = '__aft_style';
    st.textContent = CSS;
    parent.appendChild(st);
  }

  // 본 영상 플레이어의 video만 찾음 (피드 미리보기 영상은 제외)
  function mainVideo() {
    return document.querySelector('.html5-main-video') ||
      document.querySelector('#movie_player video') ||
      document.querySelector('ytmusic-player video') || null;
  }

  function isMain(v) {
    return !!v && v === mainVideo();
  }

  // PIP 들어갈 때 피드 미리보기 영상은 멈춤 (본 영상만 재생)
  window.__aftPip = function (on) {
    if (!on) return;
    var main = mainVideo();
    var vids = document.querySelectorAll('video');
    for (var i = 0; i < vids.length; i++) {
      if (vids[i] !== main && !vids[i].paused) { try { origPause.call(vids[i]); } catch (e) {} }
    }
  };

  // ---------- 3. 영상 광고 건너뛰기 ----------
  var SKIP_BUTTONS = [
    '.ytp-ad-skip-button',
    '.ytp-ad-skip-button-modern',
    '.ytp-skip-ad-button',
    '.ytp-ad-skip-button-container button',
    '.ytp-skip-ad-button',
    '.ytp-ad-skip-button-slot button'
  ].join(',');

  var bg = false;        // 앱이 백그라운드/PIP 상태인지
  var wantPlay = false;  // 사용자가 재생을 원하는 상태인지
  var lastTouch = 0;
  ['touchstart', 'pointerdown', 'mousedown', 'keydown', 'click'].forEach(function (name) {
    document.addEventListener(name, function () { lastTouch = Date.now(); }, true);
  });

  var lastResume = 0;
  function resumeIfNeeded(v) {
    if (!isMain(v) || !bg || !wantPlay || !v.paused || v.ended) return;
    var now = Date.now();
    if (now - lastResume < 1000) return; // 멈춤/재생이 계속 반복되지 않게 1초에 한 번만
    lastResume = now;
    try { var p = v.play(); if (p && p.catch) p.catch(function () {}); } catch (e) {}
  }

  // 백그라운드/PIP에서 유튜브가 영상을 멈추라고 하면 무시 (사용자가 직접 누른 건 허용)
  var origPause = HTMLMediaElement.prototype.pause;
  HTMLMediaElement.prototype.pause = function () {
    if (bg && wantPlay && isMain(this) && Date.now() - lastTouch > 1500 &&
        !adPlayerEl()) {
      return;
    }
    return origPause.apply(this, arguments);
  };

  // 앱 버튼(알림창, 블루투스 등)으로 누른 일시정지는 항상 허용
  window.__aftPauseNow = function () {
    wantPlay = false;
    var v = mainVideo();
    if (v) { try { origPause.call(v); } catch (e) {} }
  };

  // PIP 창을 닫았을 때는 진짜로 멈춤
  window.__aftStop = function () {
    bg = false;
    wantPlay = false;
    var v = mainVideo();
    if (v) { try { origPause.call(v); } catch (e) {} }
  };

  window.__aftBg = function (on) {
    bg = !!on;
    if (bg) resumeIfNeeded(mainVideo());
  };

  var mutedByUs = false;
  var rateByUs = false;
  var lastPlaying = null;

  function report(p) {
    if (p === lastPlaying) return;
    lastPlaying = p;
    try { if (window.AFT) window.AFT.setPlaying(p); } catch (e) {}
  }

  function hookVideo(v) {
    if (v.__aftHooked) return;
    v.__aftHooked = true;
    v.addEventListener('playing', function () {
      if (!isMain(v)) return;
      wantPlay = true; report(true);
    });
    v.addEventListener('pause', function () {
      if (!isMain(v)) return;
      if (bg && wantPlay && Date.now() - lastTouch > 1500) {
        // 사용자가 누른 게 아닌데 멈춤 → 백그라운드라서 멈춘 것이므로 다시 재생
        setTimeout(function () { resumeIfNeeded(v); }, 50);
        return;
      }
      wantPlay = false;
      report(false);
    });
    v.addEventListener('ended', function () {
      if (!isMain(v)) return;
      wantPlay = false; report(false);
    });
  }


  // ---------- 4. 앱 안 미니 플레이어: 영상 보다가 다른 화면으로 가면 앱에 알려줌 ----------
  function isWatchUrl(u) {
    try { return new URL(u).pathname === '/watch'; } catch (e) { return false; }
  }
  var lastHref = location.href;
  var lastWatchUrl = '';
  var lastWatchTime = 0;
  var lastWatchPlaying = false;

  function pauseAllHere() {
    var vids = document.querySelectorAll('video');
    for (var i = 0; i < vids.length; i++) {
      if (!vids[i].paused) { try { origPause.call(vids[i]); } catch (e) {} }
    }
  }

  function trackWatch() {
    if (window.__aftMini || !isWatchUrl(location.href)) return;
    if (adPlayerEl()) return;
    var v = mainVideo();
    if (!v) return;
    lastWatchUrl = location.href;
    lastWatchTime = v.currentTime || 0;
    lastWatchPlaying = !v.paused;
  }

  function checkNav() {
    if (window.__aftMini || !window.AFT || !window.AFT.openMini) return;
    var h = location.href;
    if (h === lastHref) return;
    var wasWatch = isWatchUrl(lastHref);
    lastHref = h;
    if (isWatchUrl(h)) {
      // 새 영상을 크게 보면 미니 플레이어는 닫음
      window.AFT.closeMini();
      return;
    }
    if (wasWatch && lastWatchPlaying && lastWatchUrl) {
      window.AFT.openMini(lastWatchUrl, Math.floor(lastWatchTime));
      lastWatchPlaying = false;
      setTimeout(pauseAllHere, 100);
      setTimeout(pauseAllHere, 800);
    }
  }

  if (!window.__aftMini) {
    ['pushState', 'replaceState'].forEach(function (fn) {
      var orig = history[fn];
      history[fn] = function () {
        trackWatch();
        var r = orig.apply(this, arguments);
        setTimeout(checkNav, 0);
        return r;
      };
    });
    window.addEventListener('popstate', function () { setTimeout(checkNav, 0); });
  }

  // ---------- 5. 새로 열린 영상이 유튜브 자동 음소거로 시작하면 처음 몇 초 안에 풀어줌 ----------
  var watchStart = Date.now();
  var lastWatchHref = '';
  function autoUnmute() {
    if (!isWatchUrl(location.href)) return;
    if (location.href !== lastWatchHref) { lastWatchHref = location.href; watchStart = Date.now(); }
    if (Date.now() - watchStart > 6000) return;
    if (adPlayerEl()) return;
    var v = mainVideo();
    if (!v || mutedByUs) return;
    var mp = document.getElementById('movie_player');
    try {
      if (mp && mp.isMuted && mp.isMuted()) mp.unMute();
    } catch (e) {}
    if (v.muted) { try { v.muted = false; } catch (e) {} }
    var btn = document.querySelector('.ytp-unmute');
    if (btn && btn.offsetParent) { try { btn.click(); } catch (e) {} }
  }

  var lastRect = '';
  function reportRect() {
    var v = mainVideo();
    if (!v || !window.AFT || !window.AFT.setVideoRect) return;
    // 영상 요소보다 플레이어 칸이 실제로 보이는 영역이라 그걸 기준으로 함
    var box = v.closest('.html5-video-player') || v.closest('#player-container-id') || v;
    var r = box.getBoundingClientRect();
    if (r.width < 10 || r.height < 10) return;
    var d = window.devicePixelRatio || 1;
    var key = [r.left, r.top, r.width, r.height].map(Math.round).join(',');
    if (key === lastRect) return;
    lastRect = key;
    try { window.AFT.setVideoRect(r.left * d, r.top * d, r.width * d, r.height * d); } catch (e) {}
  }

  function tick() {
    ensureStyle();
    if (window.__aftMini && (window.scrollY || window.scrollX)) window.scrollTo(0, 0);
    if (!bg) reportRect();
    checkNav();
    trackWatch();
    autoUnmute();

    var videos = document.querySelectorAll('video');
    for (var i = 0; i < videos.length; i++) hookVideo(videos[i]);
    var adPlayer = adPlayerEl();
    var v = (adPlayer && adPlayer.querySelector('video')) || mainVideo();

    var skip = document.querySelector(SKIP_BUTTONS);
    if (skip) { try { skip.click(); } catch (e) {} }
    if (adPlayer) clickSkipByText(adPlayer);

    if (v && adPlayer) {
      if (!v.muted) { v.muted = true; mutedByUs = true; }
      try { v.playbackRate = 16; rateByUs = true; } catch (e) {}
      if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.2) {
        try { v.currentTime = v.duration; } catch (e) {}
      }
    } else if (v) {
      resumeIfNeeded(v);
      if (mutedByUs) { v.muted = false; mutedByUs = false; }
      if (rateByUs) { v.playbackRate = 1; rateByUs = false; }
    }
  }

  setInterval(tick, 250);
})();
