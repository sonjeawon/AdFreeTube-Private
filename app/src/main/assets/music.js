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

  var hooked = null;
  setInterval(function () {
    var v = vid();
    if (!v) return;
    if (hooked !== v) {
      hooked = v;
      v.addEventListener('ended', function () {
        if (!isAd() && window.AFT && window.AFT.onEnded) window.AFT.onEnded(curId());
      });
    }
    var ad = isAd();
    if (!ad) forceLowQuality();
    // 자동 재생이 안 됐거나 유튜브가 멈췄으면 다시 재생
    if (window.__mpWant && v.paused && !v.ended && v.readyState >= 2) {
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
