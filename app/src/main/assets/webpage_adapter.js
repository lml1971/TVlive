// 播放事件驱动参考 WebViewTV 1.6（hxh19950701/WebViewTvLive）。
// 增加直接全屏与独立网页全屏层，避免设备不响应 F 键时无法铺满。
var selector = %selector%;
var enterFullscreenButton = %enter_fullscreen_button%;

function wvt_call(name, value) {
    try {
        if (!window.main || !window.main[name]) { return; }
        if (arguments.length > 1) { window.main[name](value); }
        else { window.main[name](); }
    } catch (e) {}
}

function wvt_hasNativeFullscreen() {
    return !!(document.fullscreenElement || document.webkitFullscreenElement);
}

function wvt_notifyFullscreenState() {
    wvt_call('notifyFullscreen', wvt_hasNativeFullscreen() || !!window.wvt_cssState);
}

function wvt_notifyPlaying() {
    var now = Date.now();
    if (!window.wvt_lastNotifyVideoPlaying || now - window.wvt_lastNotifyVideoPlaying >= 1000) {
        window.wvt_lastNotifyVideoPlaying = now;
        wvt_call('notifyVideoPlaying');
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
        wvt_enterFullscreen();
        wvt_notifyPlaying();
    });
    video.addEventListener('playing', function() {
        wvt_enterFullscreen();
        wvt_notifyPlaying();
    });
    video.addEventListener('timeupdate', wvt_notifyPlaying);

    if (!video.paused) {
        wvt_enterFullscreen();
        wvt_notifyPlaying();
    } else {
        try {
            var promise = video.play();
            if (promise && promise.catch) { promise.catch(function() {}); }
        } catch (e) {}
    }
}

function wvt_loop() {
    if (window.wvt_video && !document.documentElement.contains(window.wvt_video)) {
        window.wvt_fullscreenSession = (window.wvt_fullscreenSession || 0) + 1;
        wvt_restoreCssFullscreen();
        window.wvt_video = null;
        window.wvt_entering = false;
    }
    if (!window.wvt_video) {
        var element = null;
        try { element = document.querySelector(selector); } catch (e) {}
        if (element) {
            window.wvt_video = element;
            if (element.tagName === 'VIDEO') { wvt_setupVideo(element); }
            else { wvt_enterFullscreen(); }
        }
    }
    setTimeout(wvt_loop, (wvt_hasNativeFullscreen() || window.wvt_cssState) ? 5000 : 1000);
}

function wvt_clickFullscreenButton() {
    if (!enterFullscreenButton) { return; }
    try {
        var button = document.querySelector(enterFullscreenButton);
        if (button) { button.click(); }
    } catch (e) {}
}

function wvt_fullscreenVideo() {
    if (wvt_hasNativeFullscreen()) { return; }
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
            var session = window.wvt_fullscreenSession;
            promise.catch(function() {
                if (session === window.wvt_fullscreenSession) { wvt_clickFullscreenButton(); }
            });
        } else if (!requested) {
            wvt_clickFullscreenButton();
        }
    } catch (e) {
        wvt_clickFullscreenButton();
    }
}

function wvt_setFullscreenStyle(element) {
    element.style.setProperty('position', 'absolute', 'important');
    element.style.setProperty('left', '0', 'important');
    element.style.setProperty('top', '0', 'important');
    element.style.setProperty('width', '100%', 'important');
    element.style.setProperty('height', '100%', 'important');
    element.style.setProperty('max-width', 'none', 'important');
    element.style.setProperty('max-height', 'none', 'important');
    element.style.setProperty('min-width', '0', 'important');
    element.style.setProperty('min-height', '0', 'important');
    element.style.setProperty('margin', '0', 'important');
    element.style.setProperty('transform', 'none', 'important');
    element.style.setProperty('object-fit', 'contain', 'important');
    element.style.setProperty('background', '#000', 'important');
}

function wvt_forceFullscreen() {
    if (window.wvt_cssState || wvt_hasNativeFullscreen()) { return; }
    var target = window.wvt_video;
    if (!target || !target.parentNode || !document.documentElement.contains(target)) { return; }
    try {
        var placeholder = document.createComment('maoge-fullscreen-placeholder');
        var overlay = document.createElement('div');
        overlay.setAttribute('data-maoge-fullscreen', '');
        overlay.style.setProperty('position', 'fixed', 'important');
        overlay.style.setProperty('left', '0', 'important');
        overlay.style.setProperty('top', '0', 'important');
        overlay.style.setProperty('right', '0', 'important');
        overlay.style.setProperty('bottom', '0', 'important');
        overlay.style.setProperty('width', '100vw', 'important');
        overlay.style.setProperty('height', '100vh', 'important');
        overlay.style.setProperty('margin', '0', 'important');
        overlay.style.setProperty('padding', '0', 'important');
        overlay.style.setProperty('overflow', 'hidden', 'important');
        overlay.style.setProperty('background', '#000', 'important');
        overlay.style.setProperty('z-index', '2147483647', 'important');

        var state = {
            target: target,
            parent: target.parentNode,
            placeholder: placeholder,
            overlay: overlay,
            style: target.getAttribute('style'),
            nested: [],
            htmlOverflow: document.documentElement.style.overflow,
            bodyOverflow: document.body ? document.body.style.overflow : ''
        };
        if (target.getElementsByTagName) {
            var videos = target.getElementsByTagName('video');
            for (var i = 0; i < videos.length; i++) {
                state.nested.push({element: videos[i], style: videos[i].getAttribute('style')});
            }
        }
        window.wvt_cssState = state;
        target.parentNode.insertBefore(placeholder, target);
        document.documentElement.appendChild(overlay);
        overlay.appendChild(target);
        wvt_setFullscreenStyle(target);
        for (var j = 0; j < state.nested.length; j++) {
            wvt_setFullscreenStyle(state.nested[j].element);
        }
        document.documentElement.style.overflow = 'hidden';
        if (document.body) { document.body.style.overflow = 'hidden'; }
        if (target.tagName === 'VIDEO' && target.paused) {
            try { target.play(); } catch (e) {}
        }
        wvt_notifyFullscreenState();
    } catch (e) {
        wvt_restoreCssFullscreen();
    }
}

function wvt_restoreStyle(element, style) {
    if (style === null || typeof style === 'undefined') { element.removeAttribute('style'); }
    else { element.setAttribute('style', style); }
}

function wvt_restoreCssFullscreen() {
    var state = window.wvt_cssState;
    if (!state) { return; }
    window.wvt_cssState = null;
    try {
        wvt_restoreStyle(state.target, state.style);
        for (var i = 0; i < state.nested.length; i++) {
            wvt_restoreStyle(state.nested[i].element, state.nested[i].style);
        }
        if (state.placeholder.parentNode) {
            state.placeholder.parentNode.replaceChild(state.target, state.placeholder);
        } else if (state.parent) {
            state.parent.appendChild(state.target);
        }
        if (state.overlay.parentNode) { state.overlay.parentNode.removeChild(state.overlay); }
        document.documentElement.style.overflow = state.htmlOverflow;
        if (document.body) { document.body.style.overflow = state.bodyOverflow; }
    } catch (e) {}
    wvt_notifyFullscreenState();
}

function wvt_enterFullscreen() {
    if (window.wvt_cssState || wvt_hasNativeFullscreen() || window.wvt_entering) { return; }
    if (!window.wvt_video) { return; }
    window.wvt_entering = true;
    var session = (window.wvt_fullscreenSession || 0) + 1;
    window.wvt_fullscreenSession = session;
    // 先安装兜底计时器，再尝试任何可能被网站拒绝的全屏方式。
    setTimeout(function() {
        if (session !== window.wvt_fullscreenSession) { return; }
        window.wvt_entering = false;
        if (!wvt_hasNativeFullscreen()) { wvt_forceFullscreen(); }
    }, 1000);
    wvt_fullscreenVideo();
    wvt_call('schemeEnterFullscreen');
}

function wvt_exitFullscreen() {
    window.wvt_entering = false;
    window.wvt_fullscreenSession = (window.wvt_fullscreenSession || 0) + 1;
    wvt_restoreCssFullscreen();
    try {
        if (document.exitFullscreen && document.fullscreenElement) { document.exitFullscreen(); }
        else if (document.webkitExitFullscreen && document.webkitFullscreenElement) {
            document.webkitExitFullscreen();
        }
    } catch (e) {}
    wvt_call('notifyFullscreen', false);
}

function wvt_main() {
    document.onkeydown = function(e) {
        if (e.key === 'f' || e.key === 'F') { wvt_fullscreenVideo(); }
    };
    document.addEventListener('fullscreenchange', function() {
        window.wvt_entering = false;
        if (!wvt_hasNativeFullscreen() && !window.wvt_cssState) {
            window.wvt_fullscreenSession = (window.wvt_fullscreenSession || 0) + 1;
        }
        wvt_notifyFullscreenState();
    });
    document.addEventListener('webkitfullscreenchange', function() {
        window.wvt_entering = false;
        if (!wvt_hasNativeFullscreen() && !window.wvt_cssState) {
            window.wvt_fullscreenSession = (window.wvt_fullscreenSession || 0) + 1;
        }
        wvt_notifyFullscreenState();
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
