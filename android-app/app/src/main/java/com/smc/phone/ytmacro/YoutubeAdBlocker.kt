package com.smc.phone.ytmacro

import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * حظر وتخطي إعلانات يوتيوب داخل WebView التطبيق (على مستوى الشبكة والواجهة).
 */
object YoutubeAdBlocker {

    private val AD_HOSTS = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.",
        "2mdn.net",
        "google-analytics.com",
        "googletagmanager.com",
        "moatads.com",
        "adsafeprotected.com"
    )

    private val SAFE_HOSTS = listOf(
        "accounts.google.com",
        "apis.google.com",
        "gstatic.com",
        "googlevideo.com",
        "ytimg.com",
        "ggpht.com",
        "googleusercontent.com"
    )

    private val YOUTUBE_AD_PATHS = listOf(
        "/pagead/",
        "/api/stats/ads",
        "/ptracking",
        "/get_midroll_",
        "/pcs/activeview",
        "/ad_data_204"
    )

    fun isBlockedRequest(url: String, host: String): Boolean {
        if (host.isEmpty()) return false
        if (SAFE_HOSTS.any { host == it || host.endsWith(".$it") }) {
            return false
        }
        if (AD_HOSTS.any { host.contains(it) }) {
            return true
        }
        if (host.endsWith("youtube.com") || host.endsWith("youtube-nocookie.com")) {
            if (YOUTUBE_AD_PATHS.any { url.contains(it) }) {
                return true
            }
            if (url.contains("adformat=") || url.contains("ad_type=") || url.contains("&adunit=")) {
                return true
            }
        }
        return false
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    val INJECTION_SCRIPT = """
        (function() {
            if (window.__ytMacroAdBlockInstalled) return;
            window.__ytMacroAdBlockInstalled = true;

            var styleId = 'ytmacro-adblock-style';
            function ensureStyle() {
                if (document.getElementById(styleId)) return;
                var style = document.createElement('style');
                style.id = styleId;
                style.textContent = [
                    'ytm-ad-slot-renderer',
                    'ytm-promoted-sparkles-web-renderer',
                    'ytm-promoted-sparkles-text-search-renderer',
                    'ytm-companion-ad-renderer',
                    'ytm-mealbar-promo-renderer',
                    'ytd-ad-slot-renderer',
                    'ytd-promoted-sparkles-web-renderer',
                    'ytd-display-ad-renderer',
                    'ytd-companion-slot-renderer',
                    'ytd-banner-promo-renderer',
                    'ytd-statement-banner-renderer',
                    '.ytd-mealbar-promo-renderer',
                    '#masthead-ad',
                    '#player-ads',
                    '.ytp-ad-overlay-container',
                    '.ytp-ad-message-container',
                    '.ytp-ad-action-interstitial',
                    '.ad-showing .ytp-ad-player-overlay',
                    '.ad-showing .ytp-ad-player-overlay-layout'
                ].join(', ') + ' { display: none !important; visibility: hidden !important; height: 0 !important; }';
                (document.head || document.documentElement).appendChild(style);
            }

            var savedMute = null;

            function cleanAds() {
                ensureStyle();

                var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                var video = document.querySelector('video.html5-main-video') || document.querySelector('video');
                var isAd = player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'));

                if (isAd) {
                    var skipSelectors = [
                        '.ytp-ad-skip-button',
                        '.ytp-ad-skip-button-modern',
                        '.ytp-skip-ad-button',
                        '.ytp-ad-skip-button-slot button',
                        'button[class*="skip-ad"]'
                    ];
                    for (var i = 0; i < skipSelectors.length; i++) {
                        var btn = document.querySelector(skipSelectors[i]);
                        if (btn && typeof btn.click === 'function') {
                            btn.click();
                        }
                    }

                    if (video) {
                        if (savedMute === null) {
                            savedMute = !!video.muted;
                        }
                        video.muted = true;
                        if (isFinite(video.duration) && video.duration > 0.4) {
                            if (video.currentTime < video.duration - 0.25) {
                                video.currentTime = video.duration - 0.1;
                            }
                        } else {
                            video.playbackRate = 16;
                        }
                    }
                } else if (video && savedMute !== null) {
                    video.muted = savedMute;
                    video.playbackRate = 1;
                    savedMute = null;
                }

                var adNodes = document.querySelectorAll('ytm-ad-slot-renderer, ytm-promoted-sparkles-web-renderer, ytm-promoted-sparkles-text-search-renderer, ytm-companion-ad-renderer');
                for (var j = 0; j < adNodes.length; j++) {
                    adNodes[j].style.setProperty('display', 'none', 'important');
                }
            }

            cleanAds();
            setInterval(cleanAds, 300);

            try {
                var observer = new MutationObserver(cleanAds);
                observer.observe(document.documentElement || document.body, {
                    childList: true,
                    subtree: true,
                    attributes: true,
                    attributeFilter: ['class']
                });
            } catch (e) {}
        })();
    """.trimIndent()
}
