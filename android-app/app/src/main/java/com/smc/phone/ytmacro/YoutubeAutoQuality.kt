package com.smc.phone.ytmacro

/**
 * سكربت الوضع التلقائي داخل WebView يوتيوب:
 * يبدأ التشغيل، يرفع الجودة لأعلى دقة متاحة، يتأكد من تغيير الدقة الفعلي وظهور الإطار، ثم يُبلّغ التطبيق لالتقاط الشاشة.
 */
object YoutubeAutoQuality {

    val LIVE_EDGE_SYNC_SCRIPT: String = """
        (function() {
            try {
                var attempts = 0;
                var timer = setInterval(function() {
                    attempts++;
                    if (attempts > 15) {
                        clearInterval(timer);
                        return;
                    }
                    var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                    var video = document.querySelector('video.html5-main-video') || document.querySelector('video');
                    if (!player || !video) return;
                    var isLive = false;
                    if (typeof player.getVideoData === 'function') {
                        var vd = player.getVideoData();
                        if (vd && vd.isLive) isLive = true;
                    }
                    if (!isLive && typeof player.isLive === 'function' && player.isLive()) isLive = true;
                    if (!isLive && window.location && window.location.pathname && window.location.pathname.indexOf('/live') !== -1) isLive = true;
                    if (!isLive) {
                        var lb = document.querySelector('.ytp-live-badge, ytm-badge-supported-renderer[data-style="BADGE_STYLE_TYPE_LIVE_NOW"], [data-is-live="true"], .ytp-time-display.ytp-live');
                        if (lb) {
                            var cs = window.getComputedStyle(lb);
                            if (cs && cs.display !== 'none' && cs.visibility !== 'hidden') isLive = true;
                        }
                    }
                    if (!isLive) return;
                    var liveBadge = document.querySelector('.ytp-live-badge');
                    if (liveBadge && !liveBadge.classList.contains('ytp-live-badge-is-livehead') && !liveBadge.disabled) {
                        liveBadge.click();
                    }
                    if (typeof player.getDuration === 'function' && typeof player.seekTo === 'function') {
                        var dur = player.getDuration();
                        var cur = (typeof player.getCurrentTime === 'function') ? player.getCurrentTime() : 0;
                        if (dur > 0 && (dur - cur) > 8) {
                            player.seekTo(dur, true);
                        }
                        if (dur > 0 && (dur - cur) <= 8) {
                            clearInterval(timer);
                        }
                    }
                }, 500);
            } catch (e) {}
        })();
    """.trimIndent()

    fun buildScript(runId: Int): String = """
        (function() {
            var RUN_ID = $runId;
            if (window.__ytAutoRunId === RUN_ID && window.__ytAutoTimer) {
                return;
            }
            window.__ytAutoRunId = RUN_ID;
            if (window.__ytAutoTimer) {
                clearInterval(window.__ytAutoTimer);
                window.__ytAutoTimer = null;
            }

            var QUALITY_RANK = {
                'highres': 9,
                'hd2160': 8,
                'hd1440': 7,
                'hd1080': 6,
                'hd720': 5,
                'large': 4,
                'medium': 3,
                'small': 2,
                'tiny': 1
            };

            var QUALITY_LABELS = {
                'highres': '4320p Max',
                'hd2160': '2160p 4K',
                'hd1440': '1440p 2K',
                'hd1080': '1080p HD',
                'hd720': '720p HD',
                'large': '480p',
                'medium': '360p',
                'small': '240p',
                'tiny': '144p'
            };

            var QUALITY_MIN_HEIGHT = {
                'highres': 2160,
                'hd2160': 2160,
                'hd1440': 1440,
                'hd1080': 1080,
                'hd720': 720,
                'large': 480,
                'medium': 360,
                'small': 240,
                'tiny': 144
            };

            var startTime = Date.now();
            var requestedQuality = null;
            var qualityAppliedAt = 0;
            var seekNudged = false;
            var lastLiveSyncAt = 0;
            var liveSyncAttempts = 0;
            var domTried = false;
            var confirmCount = 0;
            var firstConfirmPlayTime = -1;
            var initialVideoHeight = 0;
            var done = false;

            function isLiveStream(player) {
                try {
                    if (player && typeof player.getVideoData === 'function') {
                        var vd = player.getVideoData();
                        if (vd && vd.isLive) return true;
                    }
                    if (player && typeof player.isLive === 'function' && player.isLive()) return true;
                    if (window.location && window.location.pathname && window.location.pathname.indexOf('/live') !== -1) return true;
                    var liveBadge = document.querySelector(
                        '.ytp-live-badge, .ytp-live, ytm-badge-supported-renderer[data-style="BADGE_STYLE_TYPE_LIVE_NOW"], [data-is-live="true"], .ytp-time-display.ytp-live'
                    );
                    if (liveBadge) {
                        var cs = window.getComputedStyle(liveBadge);
                        if (cs && cs.display !== 'none' && cs.visibility !== 'hidden') return true;
                    }
                } catch (e) {}
                return false;
            }

            function isNearLiveEdge(player, video) {
                try {
                    var liveBadge = document.querySelector('.ytp-live-badge');
                    if (liveBadge && liveBadge.classList.contains('ytp-live-badge-is-livehead')) {
                        return true;
                    }
                    if (player && typeof player.getDuration === 'function' && typeof player.getCurrentTime === 'function') {
                        var dur = player.getDuration();
                        var cur = player.getCurrentTime();
                        if (isFinite(dur) && dur > 20 && (dur - cur) > 15) {
                            return false;
                        }
                    } else if (video && video.seekable && video.seekable.length > 0) {
                        var end = video.seekable.end(video.seekable.length - 1);
                        if (isFinite(end) && end > 20 && (end - video.currentTime) > 15) {
                            return false;
                        }
                    }
                } catch (e) {}
                return true;
            }

            function jumpToLiveEdge(player, video) {
                try {
                    var liveBadge = document.querySelector('.ytp-live-badge');
                    if (liveBadge && !liveBadge.classList.contains('ytp-live-badge-is-livehead') && !liveBadge.disabled) {
                        liveBadge.click();
                    }
                    if (player && typeof player.getDuration === 'function' && typeof player.seekTo === 'function') {
                        var dur = player.getDuration();
                        var cur = (typeof player.getCurrentTime === 'function') ? player.getCurrentTime() : 0;
                        if (isFinite(dur) && dur > 15 && (dur - cur) > 8) {
                            player.seekTo(dur, true);
                        }
                    } else if (video && video.seekable && video.seekable.length > 0) {
                        var end = video.seekable.end(video.seekable.length - 1);
                        if (isFinite(end) && (end - video.currentTime) > 8) {
                            video.currentTime = Math.max(0, end - 0.5);
                        }
                    }
                } catch (e) {}
            }

            function notifyProgress(stage, label) {
                try {
                    if (window.AndroidAutoBridge && window.__ytAutoRunId === RUN_ID) {
                        window.AndroidAutoBridge.onAutoProgress(RUN_ID, stage, String(label || ''));
                    }
                } catch (e) {}
            }

            function finish(ok, label, w, h) {
                if (done || window.__ytAutoRunId !== RUN_ID) return;
                done = true;
                if (window.__ytAutoTimer) {
                    clearInterval(window.__ytAutoTimer);
                    window.__ytAutoTimer = null;
                }
                try {
                    if (window.AndroidAutoBridge) {
                        window.AndroidAutoBridge.onQualityVerified(
                            RUN_ID,
                            !!ok,
                            String(label || ''),
                            Number(w || 0),
                            Number(h || 0)
                        );
                    }
                } catch (e) {}
            }

            function pickHighestQuality(player) {
                var levels = [];
                try {
                    if (typeof player.getAvailableQualityData === 'function') {
                        var qData = player.getAvailableQualityData();
                        if (Array.isArray(qData)) {
                            for (var i = 0; i < qData.length; i++) {
                                var item = qData[i];
                                if (item && item.quality && item.quality !== 'auto' && item.isPlayable !== false) {
                                    levels.push(item.quality);
                                }
                            }
                        }
                    }
                } catch (e) {}

                if (levels.length === 0) {
                    try {
                        if (typeof player.getAvailableQualityLevels === 'function') {
                            var raw = player.getAvailableQualityLevels();
                            if (Array.isArray(raw)) {
                                for (var j = 0; j < raw.length; j++) {
                                    if (raw[j] && raw[j] !== 'auto' && raw[j] !== 'unknown') {
                                        levels.push(raw[j]);
                                    }
                                }
                            }
                        }
                    } catch (e) {}
                }

                if (levels.length === 0) return null;
                levels.sort(function(a, b) {
                    return (QUALITY_RANK[b] || 0) - (QUALITY_RANK[a] || 0);
                });
                return levels[0];
            }

            function tryDomQualityMenu() {
                if (domTried) return;
                domTried = true;
                try {
                    var playerEl = document.getElementById('movie_player') || document.querySelector('.html5-video-player, ytm-player');
                    if (playerEl && typeof playerEl.click === 'function') {
                        playerEl.click();
                    }
                    setTimeout(function() {
                        if (window.__ytAutoRunId !== RUN_ID || done) return;
                        var settingsBtn = document.querySelector(
                            '.ytp-settings-button, button[aria-label*="Settings"], button[aria-label*="الإعدادات"], button[aria-label*="إعدادات"], ytm-player-settings-button button, .player-settings-icon'
                        );
                        if (settingsBtn && typeof settingsBtn.click === 'function') {
                            settingsBtn.click();
                            setTimeout(function() {
                                if (window.__ytAutoRunId !== RUN_ID || done) return;
                                var items = document.querySelectorAll('.ytp-menuitem, ytm-menu-item, [role="menuitem"], [role="option"]');
                                for (var i = 0; i < items.length; i++) {
                                    var txt = (items[i].textContent || '').toLowerCase();
                                    if (txt.indexOf('quality') !== -1 || txt.indexOf('الجودة') !== -1) {
                                        items[i].click();
                                        setTimeout(function() {
                                            if (window.__ytAutoRunId !== RUN_ID || done) return;
                                            var opts = document.querySelectorAll('.ytp-menuitem, ytm-menu-item, [role="menuitem"], [role="menuitemradio"], [role="option"]');
                                            var bestOpt = null;
                                            var bestRes = -1;
                                            for (var k = 0; k < opts.length; k++) {
                                                var t = opts[k].textContent || '';
                                                var m = t.match(/(\d{3,4})p/i);
                                                if (m) {
                                                    var res = parseInt(m[1], 10);
                                                    if (res > bestRes) {
                                                        bestRes = res;
                                                        bestOpt = opts[k];
                                                    }
                                                }
                                            }
                                            if (bestOpt && typeof bestOpt.click === 'function') {
                                                bestOpt.click();
                                            }
                                        }, 350);
                                        break;
                                    }
                                }
                            }, 350);
                        }
                    }, 250);
                } catch (e) {}
            }

            function hideTransientOverlays() {
                try {
                    window.scrollTo(0, 0);
                    var menu = document.querySelector('.ytp-settings-menu');
                    if (menu && menu.style && menu.style.display !== 'none') {
                        var btn = document.querySelector('.ytp-settings-button');
                        if (btn) btn.click();
                    }
                } catch (e) {}
            }

            function ensureVideoPlaying(player, video, elapsed) {
                try {
                    if (video.paused || (player && player.classList.contains('unstarted-mode'))) {
                        if (typeof player.playVideo === 'function') player.playVideo();
                        var p = video.play();
                        if (p && typeof p.catch === 'function') p.catch(function() {});
                        if (elapsed > 1200) {
                            var playBtn = document.querySelector(
                                '.ytp-large-play-button, button.ytp-play-button[aria-label*="Play"], button.ytp-play-button[aria-label*="تشغيل"], button[aria-label*="Play video"], button[aria-label*="تشغيل الفيديو"], .player-controls-content button[aria-label*="Play"], .player-controls-content button[aria-label*="تشغيل"]'
                            );
                            if (playBtn && typeof playBtn.click === 'function') {
                                playBtn.click();
                            }
                        }
                    }
                } catch (e) {}
            }

            function applyQualityAndNudge(player, video, q) {
                try {
                    if (typeof player.setPlaybackQualityRange === 'function') {
                        player.setPlaybackQualityRange(q, q);
                    }
                    if (typeof player.setPlaybackQuality === 'function') {
                        player.setPlaybackQuality(q);
                    }
                } catch (e) {}
                if (isLiveStream(player)) {
                    if (!isNearLiveEdge(player, video) && (Date.now() - lastLiveSyncAt) > 1000) {
                        lastLiveSyncAt = Date.now();
                        liveSyncAttempts++;
                        jumpToLiveEdge(player, video);
                    }
                    return;
                }
                if (!seekNudged && !video.paused && video.readyState >= 2 && video.currentTime > 0.25) {
                    seekNudged = true;
                    try {
                        var t0 = video.currentTime + 0.25;
                        if (typeof player.seekTo === 'function') {
                            player.seekTo(t0, true);
                        } else {
                            video.currentTime = t0;
                        }
                    } catch (e) {}
                }
            }

            var firstConfirmDecodedFrames = 0;

            notifyProgress('loading', 'جاري فتح وتشغيل الفيديو...');

            window.__ytAutoTimer = setInterval(function() {
                if (window.__ytAutoRunId !== RUN_ID || done) {
                    clearInterval(window.__ytAutoTimer);
                    window.__ytAutoTimer = null;
                    return;
                }

                var elapsed = Date.now() - startTime;
                var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                var video = document.querySelector('video.html5-main-video') || document.querySelector('video');

                var isAd = player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'));
                if (isAd) {
                    notifyProgress('ad', 'جاري تخطي الإعلان...');
                    if (elapsed > 25000) {
                        finish(false, 'تعذر تخطي الإعلان', 0, 0);
                    }
                    return;
                }

                if (!player || !video) {
                    if (elapsed > 20000) {
                        finish(false, 'لم يتم العثور على مشغل الفيديو', 0, 0);
                    }
                    return;
                }

                if (initialVideoHeight === 0 && (video.videoHeight || 0) > 0) {
                    initialVideoHeight = video.videoHeight;
                }

                ensureVideoPlaying(player, video, elapsed);

                var live = isLiveStream(player);
                if (live && !video.paused && video.readyState >= 2 && !isNearLiveEdge(player, video) &&
                    (Date.now() - lastLiveSyncAt) > 1200 && liveSyncAttempts < 6) {
                    lastLiveSyncAt = Date.now();
                    liveSyncAttempts++;
                    notifyProgress('loading', 'الانتقال إلى التوقيت المباشر الحالي للبث...');
                    jumpToLiveEdge(player, video);
                }

                var vr = video.getBoundingClientRect();
                var videoVisible = vr.width >= 80 && vr.height >= 45 && !player.classList.contains('unstarted-mode');

                if (!requestedQuality) {
                    var best = pickHighestQuality(player);
                    if (best) {
                        requestedQuality = best;
                        qualityAppliedAt = Date.now();
                        notifyProgress('raising', 'رفع الدقة إلى ' + (QUALITY_LABELS[best] || best) + '...');
                        applyQualityAndNudge(player, video, best);
                    } else if (elapsed > 4500) {
                        tryDomQualityMenu();
                    }
                } else {
                    var curQ = '';
                    try {
                        if (typeof player.getPlaybackQuality === 'function') {
                            curQ = player.getPlaybackQuality() || '';
                        }
                    } catch (e) {}

                    var vh = video.videoHeight || 0;
                    var vw = video.videoWidth || 0;
                    var minTargetH = QUALITY_MIN_HEIGHT[requestedQuality] || 0;
                    var curRank = QUALITY_RANK[curQ] || 0;
                    var reqRank = QUALITY_RANK[requestedQuality] || 0;
                    var sinceApplied = Date.now() - qualityAppliedAt;
                    var decoded = Number(video.webkitDecodedFrameCount || 0);

                    // التحقق الفعلي من دقة الإطار المعروض على الشاشة (videoHeight) وليس اسم الجودة فقط
                    var strictPixelMatch = (minTargetH > 0 && vh >= minTargetH);
                    // في حال حدّت WebView الشاشة على 1080p أو 1440p للفيديوهات 4K، نقبل >= 1080p بعد 6 ثوانٍ من المحاولة
                    var cappedHighResMatch = (sinceApplied > 6000 && minTargetH > 1080 && vh >= 1080 && curRank >= 6);
                    var qualityMatches = strictPixelMatch || cappedHighResMatch;

                    var liveReady = !live || isNearLiveEdge(player, video) || liveSyncAttempts >= 5;
                    var frameReady = videoVisible && liveReady && video.readyState >= 3 && !video.seeking && !video.paused && !video.ended && vw > 0 && vh > 0 && video.currentTime > 0.3;

                    if (qualityMatches && frameReady) {
                        if (confirmCount === 0) {
                            firstConfirmPlayTime = video.currentTime;
                            firstConfirmDecodedFrames = decoded;
                        }
                        confirmCount++;
                        var activeResLabel = vh >= 2160 ? '2160p 4K' :
                            (vh >= 1440 ? '1440p 2K' :
                            (vh >= 1080 ? '1080p HD' :
                            (vh >= 720 ? '720p HD' : (QUALITY_LABELS[curQ] || (vh + 'p')))));
                        notifyProgress('verifying', 'تحديث الفيديو وظهور الدقة ' + activeResLabel + ' (' + confirmCount + '/4)...');

                        var timeProgressed = (video.currentTime - firstConfirmPlayTime) >= 0.7;
                        var framesProgressed = (decoded === 0) || (decoded >= firstConfirmDecodedFrames + 5);

                        // انتظار ~1.6 ثانية مع تقدم فعلي للإطارات بعد ارتفاع الدقة للتأكد من تحديث الفيديو وظهوره بوضوح
                        if (confirmCount >= 4 && timeProgressed && framesProgressed) {
                            hideTransientOverlays();
                            finish(true, activeResLabel, vw, vh);
                        }
                    } else {
                        confirmCount = 0;
                        firstConfirmPlayTime = -1;
                        firstConfirmDecodedFrames = 0;
                        if (sinceApplied > 2000 && !seekNudged && !live) {
                            applyQualityAndNudge(player, video, requestedQuality);
                        }
                        if (sinceApplied > 4500 && !domTried) {
                            notifyProgress('raising', 'تثبيت أعلى دقة (' + (vh > 0 ? (vh + 'p حالياً') : 'جاري التحميل') + ')...');
                            tryDomQualityMenu();
                        }
                        if (elapsed > 26000) {
                            if (videoVisible && video.readyState >= 3 && !video.paused && vw > 0 && vh > 0 && video.currentTime > 0.3) {
                                var fallbackLabel = vh > 0 ? (vh + 'p') : (QUALITY_LABELS[curQ] || requestedQuality);
                                hideTransientOverlays();
                                finish(vh >= 720 || curRank >= reqRank, fallbackLabel, vw, vh);
                            } else {
                                finish(false, 'تعذر تشغيل الفيديو أو تحديث الدقة', vw, vh);
                            }
                        }
                    }
                }

                if (!requestedQuality && elapsed > 22000) {
                    var ready = videoVisible && video.readyState >= 3 && !video.paused && video.videoWidth > 0 && video.videoHeight > 0 && video.currentTime > 0.3;
                    if (ready) {
                        hideTransientOverlays();
                        finish(true, video.videoHeight + 'p', video.videoWidth, video.videoHeight);
                    } else {
                        finish(false, 'تعذر تشغيل الفيديو أو تحديد الدقة', 0, 0);
                    }
                }
            }, 400);
        })();
    """.trimIndent()
}
