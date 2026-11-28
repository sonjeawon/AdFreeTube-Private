(function () {
  if (window.__mpLoaded) return;
  window.__mpLoaded = true;
  window.__mpWant = true; // 앱이 재생을 원하는 상태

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
