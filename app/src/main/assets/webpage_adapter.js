// 播放事件驱动参考 WebViewTV 公开版本。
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
        // 真正恢复播放后才允许下一次卡顿重载计数
        try { sessionStorage.removeItem('wvt_stall_reload'); } catch (e) {}
        window.wvt_stallReloaded = false;
        window.wvt_startedOnce = true;
        window.wvt_nudgeCount = 0;
        window.wvt_pausedSince = 0;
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

// ---- 只保留画面：隐藏 video 之外的所有网页元素，避免网页痕迹和遮挡点击 ----
function wvt_hiddenList() {
    if (!window.wvt_hidden) { window.wvt_hidden = []; }
    return window.wvt_hidden;
}

function wvt_hideNode(el) {
    if (!el || el.nodeType !== 1) { return; }
    if (el.getAttribute('data-wvt-hidden') === '1') { return; }
    el.setAttribute('data-wvt-hidden', '1');
    el.setAttribute('data-wvt-style', el.getAttribute('style') || '');
    try {
        el.style.setProperty('visibility', 'hidden', 'important');
        el.style.setProperty('pointer-events', 'none', 'important');
    } catch (e) {}
    wvt_hiddenList().push(el);
}

function wvt_restoreHidden() {
    var list = wvt_hiddenList();
    for (var i = 0; i < list.length; i++) {
        var el = list[i];
        var old = el.getAttribute('data-wvt-style');
        if (old) { el.setAttribute('style', old); } else { el.removeAttribute('style'); }
        el.removeAttribute('data-wvt-hidden');
        el.removeAttribute('data-wvt-style');
    }
    window.wvt_hidden = [];
}

function wvt_isolate(video) {
    var node = video;
    var guard = 0;
    while (node && node !== document.body && node.parentNode && guard++ < 20) {
        var parent = node.parentNode;
        for (var i = 0; i < parent.children.length; i++) {
            var sib = parent.children[i];
            if (sib !== node) { wvt_hideNode(sib); }
        }
        node = parent;
    }
}

function wvt_loop() {
    if (window.wvt_video && !document.documentElement.contains(window.wvt_video)) {
        window.wvt_fullscreenSession = (window.wvt_fullscreenSession || 0) + 1;
        wvt_restoreCssFullscreen();
        wvt_restoreHidden();
        window.wvt_video = null;
        window.wvt_entering = false;
    }
    if (!window.wvt_video) {
        var element = null;
        try { element = document.querySelector(selector); } catch (e) {}
        if (element) {
            wvt_restoreHidden();
            window.wvt_video = element;
            window.wvt_lastTime = -1;
            window.wvt_stallTicks = 0;
            window.wvt_pausedSince = 0;
            // 换台 / 换视频后重新允许自动点击起播
            window.wvt_startedOnce = false;
            window.wvt_nudgeCount = 0;
            if (element.tagName === 'VIDEO') { wvt_setupVideo(element); }
            else { wvt_enterFullscreen(); }
        }
    }
    // 起播前先保留网页原始封面 / 播放按钮，避免把需要点击的按钮提前隐藏后点不到；
    // 真正出画面后再隐藏其余网页元素。
    if (window.wvt_video && (window.wvt_startedOnce || wvt_isPlaying(window.wvt_video))) {
        wvt_isolate(window.wvt_video);
    }
    setTimeout(wvt_loop, (wvt_hasNativeFullscreen() || window.wvt_cssState) ? 5000 : 1000);
}

// ---- 模拟点击播放按钮：不少网页播放器停在封面（白三角），必须先点一下才起播 ----
function wvt_visible(el) {
    if (!el || el.nodeType !== 1) { return false; }
    try {
        if (!el.getClientRects || el.getClientRects().length === 0) { return false; }
        var style = window.getComputedStyle(el);
        if (!style) { return true; }
        if (style.visibility === 'hidden' || style.display === 'none') { return false; }
        if (parseFloat(style.opacity) === 0) { return false; }
    } catch (e) {}
    return true;
}

function wvt_isPlaying(video) {
    return !!video && !video.paused && !video.ended && video.readyState >= 2;
}

function wvt_clickPlayButton() {
    var video = window.wvt_video;
    // 已经在播放时绝不点击：白三角只是起播封面，点到播放/暂停按钮反而会把它按停（卡死）
    if (wvt_isPlaying(video)) { return false; }
    var selectors = ['.prism-big-play-btn', '.vjs-big-play-button',
                     'button[aria-label*="播放"]', 'button[aria-label*="play"]',
                     '[class*="big-play"]', '[class*="bigPlay"]',
                     '[class*="play-btn"]', '[class*="playBtn"]'];
    for (var i = 0; i < selectors.length; i++) {
        var btn = null;
        try { btn = document.querySelector(selectors[i]); } catch (e) {}
        // 按钮可能被 wvt_isolate 隐藏（visibility/pointer-events 被改），
        // 这里直接调用 click() 仍能触发网页自己的起播逻辑，不能因为“看不见”就跳过。
        if (btn) {
            try { btn.click(); return true; } catch (e) {}
        }
    }
    // 没有明确的按钮：先点视频本身，再点屏幕中心，模拟一次真实点击
    var targets = [];
    if (video && wvt_visible(video)) { targets.push(video); }
    try {
        var center = document.elementFromPoint(Math.floor(window.innerWidth / 2),
                Math.floor(window.innerHeight / 2));
        if (center) { targets.push(center); }
    } catch (e5) {}
    if (document.body) { targets.push(document.body); }
    for (var t = 0; t < targets.length; t++) {
        var el = targets[t];
        if (!el) { continue; }
        try {
            var x = Math.floor(window.innerWidth / 2);
            var y = Math.floor(window.innerHeight / 2);
            var opts = { bubbles: true, cancelable: true, clientX: x, clientY: y, view: window };
            var types = ['mousedown', 'mouseup', 'click'];
            for (var k = 0; k < types.length; k++) {
                var ev;
                try { ev = new MouseEvent(types[k], opts); }
                catch (e2) {
                    ev = document.createEvent('MouseEvents');
                    ev.initMouseEvent(types[k], true, true, window, 0, x, y, x, y,
                            false, false, false, false, 0, null);
                }
                try { el.dispatchEvent(ev); } catch (e3) {}
            }
            return true;
        } catch (e4) {}
    }
    return false;
}

// 先尝试直接播放，仍暂停时再补一次点击；调用方只在“还没起播”时使用。
function wvt_kickPlay() {
    var video = window.wvt_video;
    if (wvt_isPlaying(video)) { return; }
    if (video) {
        try { video.muted = false; } catch (e) {}
        try {
            var promise = video.play();
            if (promise && promise.catch) { promise.catch(function () {}); }
        } catch (e) {}
    }
    wvt_clickPlayButton();
}

// ---- 播放看门狗：起播前反复尝试点击播放，起播后只处理卡顿，不再乱点 ----
function wvt_watchVideo() {
    var video = window.wvt_video;
    if (!video || !document.documentElement.contains(video)) {
        window.wvt_lastTime = -1;
        window.wvt_stallTicks = 0;
        window.wvt_pausedSince = 0;
        // 页面还没出现 video：多半是封面挡着，点一下播放按钮
        var nowN = Date.now();
        if (!window.wvt_nudgeCount) { window.wvt_nudgeCount = 0; }
        if (!window.wvt_startedOnce && window.wvt_nudgeCount < 90
                && (!window.wvt_nudgedAt || nowN - window.wvt_nudgedAt > 2000)) {
            window.wvt_nudgedAt = nowN;
            window.wvt_nudgeCount++;
            wvt_clickPlayButton();
        }
        return;
    }
    // 已经出过画面：只做卡顿监测，不再自动点击，避免把正常播放按停
    if (!video.paused && !video.ended && video.currentTime > 0) {
        window.wvt_startedOnce = true;
        window.wvt_pausedSince = 0;
    }
    var now = Date.now();
    if (video.paused || video.ended) {
        // 白三角封面：还没起播时每 1.5 秒补一次播放 / 点击，直到真正播放
        window.wvt_stallTicks = 0;
        window.wvt_lastTime = video.currentTime;
        if (window.wvt_startedOnce) { return; }
        if (!window.wvt_pausedSince) { window.wvt_pausedSince = now; }
        if (now - window.wvt_pausedSince >= 1500) {
            window.wvt_pausedSince = now;
            wvt_kickPlay();
        }
        return;
    }
    window.wvt_pausedSince = 0;
    var t = video.currentTime;
    if (window.wvt_lastTime >= 0 && t === window.wvt_lastTime && video.readyState >= 2) {
        window.wvt_stallTicks = (window.wvt_stallTicks || 0) + 1;
    } else {
        window.wvt_stallTicks = 0;
    }
    window.wvt_lastTime = t;
    // 连续 6 秒画面不动：先重试播放，不打断当前缓冲
    if (window.wvt_stallTicks === 6) {
        try { video.play(); } catch (e) {}
    }
    // 连续 20 秒仍不动：整页重载一次，避免一直卡在缓冲；同一会话最多重载 3 次
    if (window.wvt_stallTicks >= 20 && !window.wvt_stallReloaded) {
        window.wvt_stallReloaded = true;
        var reloads = 0;
        try {
            reloads = parseInt(sessionStorage.getItem('wvt_stall_reload') || '0', 10) || 0;
        } catch (e) {}
        if (reloads < 3) {
            try { sessionStorage.setItem('wvt_stall_reload', String(reloads + 1)); } catch (e) {}
            try { location.reload(); } catch (e) {}
        }
    }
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
    // 只改样式，绝不移出页面节点：移出 video 会强制浏览器重新加载并从头缓冲。
    element.style.setProperty('position', 'fixed', 'important');
    element.style.setProperty('left', '0', 'important');
    element.style.setProperty('top', '0', 'important');
    element.style.setProperty('width', '100vw', 'important');
    element.style.setProperty('height', '100vh', 'important');
    element.style.setProperty('max-width', 'none', 'important');
    element.style.setProperty('max-height', 'none', 'important');
    element.style.setProperty('min-width', '0', 'important');
    element.style.setProperty('min-height', '0', 'important');
    element.style.setProperty('margin', '0', 'important');
    element.style.setProperty('padding', '0', 'important');
    element.style.setProperty('transform', 'none', 'important');
    element.style.setProperty('object-fit', 'contain', 'important');
    element.style.setProperty('background', '#000', 'important');
    element.style.setProperty('z-index', '2147483647', 'important');
}

function wvt_forceFullscreen() {
    if (window.wvt_cssState || wvt_hasNativeFullscreen()) { return; }
    var target = window.wvt_video;
    if (!target || !document.documentElement.contains(target)) { return; }
    try {
        var state = {
            target: target,
            style: target.getAttribute('style'),
            box: null,
            boxStyle: null,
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
        // 播放器常把 video 放在有尺寸限制的父容器里，父容器一起铺满才能真正全屏。
        var box = target.parentNode;
        if (box && box.nodeType === 1 && box !== document.body
                && box !== document.documentElement) {
            state.box = box;
            state.boxStyle = box.getAttribute('style');
            wvt_setFullscreenStyle(box);
        }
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
        if (state.box) { wvt_restoreStyle(state.box, state.boxStyle); }
        for (var i = 0; i < state.nested.length; i++) {
            wvt_restoreStyle(state.nested[i].element, state.nested[i].style);
        }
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
    setInterval(wvt_watchVideo, 1000);
}

if (!window.wvt_javascriptInjected) {
    window.wvt_javascriptInjected = true;
    try {
        %site_init%
    } catch (e) {}
    wvt_main();
}
