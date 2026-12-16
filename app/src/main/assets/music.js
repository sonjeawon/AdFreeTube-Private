(function () {
  if (window.__mpLoaded) return;
  window.__mpLoaded = true;
  window.__mpWant = true; // 앱이 재생을 원하는 상태

  // 데이터 절약: 유튜브 화질 설정을 최저(144p)로 저장
  try {
    var now = Date.now();
    localStorage.setItem('yt-player-quality', JSON.stringify({
      data: JSON.stringify({ quality: 144, previousQuality: 144 }),
      expiration: now + 365 * 24 * 3600 * 1000,
      creation: now
    }));
  } catch (e) {}

  // 플레이어에도 직접 최저 화질 지정 (화질이 바뀌어 있으면 다시 낮춤)
  var lastQualityTry = 0;
  function forceLowQuality() {
    var t = Date.now();
    if (t - lastQualityTry < 2000) return;
    lastQualityTry = t;
    var mp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
    if (!mp) return;
    try {
      var q = mp.getPlaybackQuality ? mp.getPlaybackQuality() : '';
      if (q === 'tiny') return;
      if (mp.setPlaybackQualityRange) mp.setPlaybackQualityRange('tiny', 'tiny');
      if (mp.setPlaybackQuality) mp.setPlaybackQuality('tiny');
    } catch (e) {}
  }

  function vid() {
    return document.querySelector('.html5-main-video') ||
      document.querySelector('#movie_player video') ||
      document.querySelector('video');
  }
  function curId() {
    try { return new URL(location.href).searchParams.get('v') || ''; } catch (e) { return ''; }
  }
  function isAd() {
    if (window.__aftAdPlayer) return !!window.__aftAdPlayer();
    return !!document.querySelector('.ad-showing, .ad-interrupting');
  }

  window.__mp = {
    play: function () {
      window.__mpWant = true;
      var v = vid();
      if (v) { try { var p = v.play(); if (p && p.catch) p.catch(function () {}); } catch (e) {} }
    },
    pause: function () {
      window.__mpWant = false;
      if (window.__aftPauseNow) { window.__aftPauseNow(); return; }
      var v = vid();
      if (v) { try { v.pause(); } catch (e) {} }
    },
    seek: function (t) {
      var v = vid();
      if (v && !isAd()) { try { v.currentTime = t; } catch (e) {} }
    },
    desc: function () {
      try {
        var d = window.ytInitialPlayerResponse.videoDetails.shortDescription;
        if (d) return d;
      } catch (e) {}
      var el = document.querySelector('ytm-expandable-video-description-body-renderer, .expandable-video-description-body-main, #description');
      return el ? el.innerText : '';
    }
  };

  // ---------- 곡이 끝났는지 여러 기준으로 판단 ----------
  // 유튜브는 끝나도 'ended' 신호 없이 처음으로 되감거나 멈추는 경우가 있음
  var endedSent = false;
  var lastT = 0;
  function sendEnded(v) {
    if (endedSent) return;
    endedSent = true;
    var d = (v && isFinite(v.duration)) ? v.duration : 0;
    if (window.AFT && window.AFT.onEnded) window.AFT.onEnded(curId(), d);
  }

  var hooked = null;
  setInterval(function () {
    var v = vid();
    if (!v) return;
    if (hooked !== v) {
      hooked = v;
      v.addEventListener('ended', function () {
        if (!isAd()) sendEnded(v);
      });
    }
    var ad = isAd();
    if (!ad) {
      forceLowQuality();
      var d = v.duration, t = v.currentTime || 0;
      if (isFinite(d) && d > 0) {
        var mp = document.getElementById('movie_player');
        var st = -2;
        try { if (mp && mp.getPlayerState) st = mp.getPlayerState(); } catch (e) {}
        if (st === 0 || v.ended || (t >= d - 0.8 && v.paused)) sendEnded(v);
        // 끝 부근에서 갑자기 처음으로 되감김 = 끝난 것
        if (d > 15 && lastT > d - 4 && t < 3) sendEnded(v);
      }
      lastT = t;
    }
    // 자동 재생이 안 됐거나 유튜브가 멈췄으면 다시 재생 (곡이 끝났으면 안 함)
    if (window.__mpWant && !endedSent && v.paused && !v.ended && v.readyState >= 2) {
      try { var p = v.play(); if (p && p.catch) p.catch(function () {}); } catch (e) {}
    }
    if (window.AFT && window.AFT.onState) {
      window.AFT.onState(curId(),
        ad ? 0 : (v.currentTime || 0),
        ad ? 0 : (isFinite(v.duration) ? v.duration : 0),
        !v.paused, ad);
    }
  }, 500);
})();
