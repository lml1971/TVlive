// 播放事件驱动与 F 键全屏机制参考 WebViewTV 1.6（hxh19950701/WebViewTvLive）。
var selector = %selector%;
var enterFullscreenButton = %enter_fullscreen_button%;

function wvt_notifyPlaying(video) {
    var now = Date.now();
    if (!window.wvt_lastNotifyVideoPlaying || now - window.wvt_lastNotifyVideoPlaying >= 1000) {
        window.wvt_lastNotifyVideoPlaying = now;
        window.main.notifyVideoPlaying();
    }
}

function wvt_setupVideo(video) {
    if (video.wvt_setup) { return; }
    video.wvt_setup = true;
    video.autoplay = true;
    video.defaultMuted = false;
    video.muted = false;
    video.volume = 1;
    video.setAttribute('playsinline', '');
    video.setAttribute('webkit-playsinline', '');
    video.style['object-fit'] = 'contain';

    video.addEventListener('play', function() {
        window.main.schemeEnterFullscreen();
        wvt_notifyPlaying(video);
    });
    video.addEventListener('playing', function() { wvt_notifyPlaying(video); });
    video.addEventListener('timeupdate', function() { wvt_notifyPlaying(video); });

    if (!video.paused) {
        window.main.schemeEnterFullscreen();
        wvt_notifyPlaying(video);
    } else {
        try {
            var promise = video.play();
            if (promise && promise.catch) { promise.catch(function() {}); }
        } catch (e) {}
    }
}

function wvt_loop() {
    if (window.wvt_video && !document.documentElement.contains(window.wvt_video)) {
        window.wvt_video = null;
    }
    if (!window.wvt_video) {
        var element = null;
        try { element = document.querySelector(selector); } catch (e) {}
        if (element) {
            window.wvt_video = element;
            if (element.tagName === 'VIDEO') {
                wvt_setupVideo(element);
            } else {
                window.main.schemeEnterFullscreen();
            }
        }
    }
    setTimeout(wvt_loop, document.fullscreenElement ? 5000 : 1000);
}

function wvt_clickFullscreenButton() {
    if (!enterFullscreenButton) { return; }
    try {
        var button = document.querySelector(enterFullscreenButton);
        if (button) { button.click(); }
    } catch (e) {}
}

function wvt_fullscreenVideo() {
    if (document.fullscreenElement || document.webkitFullscreenElement) { return; }
    var target = window.wvt_video;
    if (!target || !document.documentElement.contains(target)) { return; }
    try {
        var promise = null;
        var requested = false;
        if (target.requestFullscreen) {
            promise = target.requestFullscreen();
            requested = true;
        } else if (target.webkitRequestFullscreen) {
            promise = target.webkitRequestFullscreen();
            requested = true;
        } else if (target.webkitEnterFullscreen) {
            target.webkitEnterFullscreen();
            requested = true;
        }
        if (promise && promise.catch) {
            promise.catch(function() { wvt_clickFullscreenButton(); });
        } else if (!requested) {
            wvt_clickFullscreenButton();
        }
    } catch (e) {
        wvt_clickFullscreenButton();
    }
}

function wvt_main() {
    // 原生侧分发的是可信 KeyEvent；网页自身的 F 快捷键与此处理器都可生效。
    document.onkeydown = function(e) {
        if (e.key === 'f' || e.key === 'F') { wvt_fullscreenVideo(); }
    };
    document.addEventListener('fullscreenchange', function() {
        window.main.notifyFullscreen(!!document.fullscreenElement);
    });
    document.addEventListener('webkitfullscreenchange', function() {
        window.main.notifyFullscreen(!!document.webkitFullscreenElement);
    });
    setTimeout(wvt_loop, 300);
}

if (!window.wvt_javascriptInjected) {
    window.wvt_javascriptInjected = true;
    try {
        %site_init%
    } catch (e) {}
    wvt_main();
}
