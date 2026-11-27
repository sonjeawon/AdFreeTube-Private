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
    '#player-ads',
    '.ytp-ad-overlay-container',
    '.ytp-ad-image-overlay',
    '.ytp-ad-text-overlay',
    '.ytp-ad-player-overlay-layout'
  ].join(',') + '{display:none !important;}' +
    'html.aft-pip, html.aft-pip body{background:#000 !important;overflow:hidden !important;}' +
    'html.aft-pip body *{visibility:hidden !important;}' +
    'html.aft-pip video{visibility:visible !important;position:fixed !important;top:0 !important;left:0 !important;' +
    'width:100vw !important;height:100vh !important;z-index:2147483647 !important;background:#000 !important;object-fit:contain !important;transform:none !important;margin:0 !important;}' +
    '.aft-pip-anc{transform:none !important;will-change:auto !important;contain:none !important;filter:none !important;' +
    'perspective:none !important;backdrop-filter:none !important;content-visibility:visible !important;}';

  function ensureStyle() {
    if (document.getElementById('__aft_style')) return;
    var parent = document.head || document.documentElement;
    if (!parent) return;
    var st = document.createElement('style');
    st.id = '__aft_style';
    st.textContent = CSS;
    parent.appendChild(st);
  }

  // PIP 때 영상 위쪽 요소들이 영상 위치를 붙잡지 않게 풀어줌
  function markAncestors(on) {
    var old = document.querySelectorAll('.aft-pip-anc');
    for (var i = 0; i < old.length; i++) old[i].classList.remove('aft-pip-anc');
    if (!on) return;
    var v = mainVideo();
    var el = v ? v.parentElement : null;
    while (el && el !== document.documentElement) {
      el.classList.add('aft-pip-anc');
      el = el.parentElement;
    }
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

  // PIP 진입 시 앱이 보내는 터치 한 번을 가로채서 영상 전체화면 요청에 씀
  window.__aftArmFs = function () {
    var v = mainVideo();
    if (!v || document.fullscreenElement) return false;
    var opts = { capture: true, passive: false };
    var done = false;
    function swallow(e) { e.preventDefault(); e.stopImmediatePropagation(); }
    function onEnd(e) {
      swallow(e);
      if (done) return;
      done = true;
      try {
        var req = v.requestFullscreen || v.webkitRequestFullscreen;
        var p = req && req.call(v);
        if (p && p.catch) p.catch(function () {});
      } catch (err) {}
      setTimeout(disarm, 500);
    }
    var swallowNames = ['touchstart', 'touchmove', 'pointerdown', 'pointerup', 'mousedown', 'mouseup', 'click'];
    function disarm() {
      swallowNames.forEach(function (n) { window.removeEventListener(n, swallow, opts); });
      window.removeEventListener('touchend', onEnd, opts);
    }
    swallowNames.forEach(function (n) { window.addEventListener(n, swallow, opts); });
    window.addEventListener('touchend', onEnd, opts);
    setTimeout(disarm, 2000);
    return true;
  };

  window.__aftPip = function (on) {
    document.documentElement.classList.toggle('aft-pip', !!on);
    markAncestors(!!on);
    if (on) {
      window.scrollTo(0, 0);
      var main = mainVideo();
      var vids = document.querySelectorAll('video');
      for (var i = 0; i < vids.length; i++) {
        if (vids[i] !== main && !vids[i].paused) { try { vids[i].pause(); } catch (e) {} }
      }
    }
  };

  // ---------- 3. 영상 광고 건너뛰기 ----------
  var SKIP_BUTTONS = [
    '.ytp-ad-skip-button',
    '.ytp-ad-skip-button-modern',
    '.ytp-skip-ad-button',
    '.ytp-ad-skip-button-container button'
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
        !document.querySelector('.ad-showing, .ad-interrupting')) {
      return;
    }
    return origPause.apply(this, arguments);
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


  function tick() {
    ensureStyle();

    var videos = document.querySelectorAll('video');
    for (var i = 0; i < videos.length; i++) hookVideo(videos[i]);
    var adPlayer = document.querySelector('.ad-showing, .ad-interrupting');
    var v = (adPlayer && adPlayer.querySelector('video')) || mainVideo();

    var skip = document.querySelector(SKIP_BUTTONS);
    if (skip) { try { skip.click(); } catch (e) {} }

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
