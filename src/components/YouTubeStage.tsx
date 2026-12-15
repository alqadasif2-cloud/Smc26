import React, { useEffect, useRef, useState } from 'react';
import {
  Bell,
  Bookmark,
  Camera,
  Check,
  Link2,
  Maximize2,
  MessageSquare,
  Minimize2,
  Pause,
  Play,
  Search,
  Share2,
  ShieldCheck,
  SkipForward,
  ThumbsUp,
  Youtube,
} from 'lucide-react';
import { Stroke, isSwipeStroke } from '../lib/macroStore';

export interface ActiveCursor {
  x: number;
  y: number;
  x1: number;
  y1: number;
  x2: number;
  y2: number;
  isSwipe: boolean;
  progress: number;
}

interface TouchEffect {
  id: number;
  x: number;
  y: number;
  x2?: number;
  y2?: number;
  isSwipe: boolean;
}

interface YouTubeVideoItem {
  id: string;
  ytId: string;
  title: string;
  channel: string;
  views: string;
  duration: string;
  accent: string;
}

const VIDEOS: YouTubeVideoItem[] = [
  {
    id: 'vid-1',
    ytId: 'aqz-KE-bpKQ',
    title: 'Big Buck Bunny • عرض فيديو داخل التطبيق',
    channel: 'YouTube Demo',
    views: '142 ألف مشاهدة • منذ يومين',
    duration: '10:34',
    accent: 'from-red-600 to-rose-800',
  },
  {
    id: 'vid-2',
    ytId: 'M7lc1UVf-VE',
    title: 'YouTube IFrame Player • تشغيل مباشر داخل التطبيق',
    channel: 'YouTube Developers',
    views: '89 ألف مشاهدة • منذ 5 أيام',
    duration: '04:18',
    accent: 'from-slate-800 to-neutral-900',
  },
  {
    id: 'vid-3',
    ytId: 'LXb3EKWsInQ',
    title: 'Costa Rica 4K • تجربة المشاهدة المدمجة',
    channel: '4K Nature',
    views: '215 ألف مشاهدة • منذ أسبوع',
    duration: '05:13',
    accent: 'from-blue-700 to-indigo-900',
  },
  {
    id: 'vid-4',
    ytId: 'jfKfPfyJRdk',
    title: 'lofi hip hop radio • بث مباشر داخل التطبيق',
    channel: 'Lofi Girl',
    views: '54 ألف مشاهدة • بث مباشر',
    duration: 'LIVE',
    accent: 'from-emerald-700 to-teal-900',
  },
];

function extractYoutubeId(input: string): string | null {
  const trimmed = input.trim();
  if (!trimmed) return null;
  if (/^[a-zA-Z0-9_-]{11}$/.test(trimmed)) return trimmed;
  try {
    const url = new URL(trimmed.startsWith('http') ? trimmed : `https://${trimmed}`);
    if (url.hostname.includes('youtu.be')) {
      const seg = url.pathname.split('/').filter(Boolean)[0];
      return seg && /^[a-zA-Z0-9_-]{11}$/.test(seg) ? seg : null;
    }
    const v = url.searchParams.get('v');
    if (v && /^[a-zA-Z0-9_-]{11}$/.test(v)) return v;
    const parts = url.pathname.split('/').filter(Boolean);
    for (const key of ['shorts', 'embed', 'live']) {
      const idx = parts.indexOf(key);
      if (idx !== -1 && parts[idx + 1] && /^[a-zA-Z0-9_-]{11}$/.test(parts[idx + 1])) {
        return parts[idx + 1];
      }
    }
  } catch {
    return null;
  }
  return null;
}

export interface ScreenshotMeta {
  width: number;
  height: number;
  isLandscape: boolean;
  verified: boolean;
  reason?: string;
}

interface YouTubeStageProps {
  recording: boolean;
  playing: boolean;
  shotShown: boolean;
  inAppActive: boolean;
  adBlockEnabled: boolean;
  externalVideoUrl?: string | null;
  externalVideoTitle?: string | null;
  queueStatusText?: string | null;
  autoModeRunning?: boolean;
  autoStatusText?: string | null;
  autoQualityLabel?: string | null;
  autoLandscapeExpanded?: boolean;
  autoPausedForShot?: boolean;
  onStopAutoMode?: () => void;
  shotTriggerSignal?: number;
  activeCursor: ActiveCursor | null;
  playbackLoopText: string | null;
  stageRef: React.RefObject<HTMLDivElement | null>;
  onRecordStroke: (stroke: Stroke) => void;
  onStopRecord: () => void;
  onStopPlay: () => void;
  onTakeScreenshot: (dataUrl: string, meta?: ScreenshotMeta) => void;
  onToast: (msg: string) => void;
}

export const YouTubeStage: React.FC<YouTubeStageProps> = ({
  recording,
  playing,
  shotShown,
  inAppActive,
  adBlockEnabled,
  externalVideoUrl,
  externalVideoTitle,
  queueStatusText,
  autoModeRunning = false,
  autoStatusText,
  autoQualityLabel,
  autoLandscapeExpanded = false,
  autoPausedForShot = false,
  onStopAutoMode,
  shotTriggerSignal,
  activeCursor,
  playbackLoopText,
  stageRef,
  onRecordStroke,
  onStopRecord,
  onStopPlay,
  onTakeScreenshot,
  onToast,
}) => {
  const feedScrollRef = useRef<HTMLDivElement | null>(null);
  const captureOverlayRef = useRef<HTMLDivElement | null>(null);
  const iframeRef = useRef<HTMLIFrameElement | null>(null);
  const wideIframeRef = useRef<HTMLIFrameElement | null>(null);

  // Interactive YouTube state
  const [currentIndex, setCurrentIndex] = useState(0);
  const [customYtId, setCustomYtId] = useState<string | null>(null);
  const [urlInput, setUrlInput] = useState('');
  const [showUrlBar, setShowUrlBar] = useState(false);
  const [embedEnabled, setEmbedEnabled] = useState(true);
  const [isLandscapeExpanded, setIsLandscapeExpanded] = useState(false);
  const [isVideoPlaying, setIsVideoPlaying] = useState(true);
  const [progressPct, setProgressPct] = useState(28);
  const [likedIds, setLikedIds] = useState<Record<string, boolean>>({});
  const [savedIds, setSavedIds] = useState<Record<string, boolean>>({});
  const [subscribed, setSubscribed] = useState(false);
  const [commentsCount, setCommentsCount] = useState(48);
  const [actionLog, setActionLog] = useState<string>('يوتيوب مفتوح داخل التطبيق');

  // Touch recording state (matching MacroService.kt)
  const gestureStartRef = useRef<{
    sx: number;
    sy: number;
    st: number;
    lastEnd: number;
  }>({ sx: 0, sy: 0, st: 0, lastEnd: 0 });
  const [liveDrag, setLiveDrag] = useState<{
    x1: number;
    y1: number;
    x2: number;
    y2: number;
  } | null>(null);
  const [effects, setEffects] = useState<TouchEffect[]>([]);
  const effectIdRef = useRef(1);

  // Floating screenshot button drag state (viewport-wide floating & movable)
  const [shotPos, setShotPos] = useState<{ x: number; y: number }>(() => ({
    x: 24,
    y: 220,
  }));
  const shotDragRef = useRef<{
    active: boolean;
    dx: number;
    dy: number;
    ox: number;
    oy: number;
    moved: boolean;
  }>({ active: false, dx: 0, dy: 0, ox: 0, oy: 0, moved: false });
  const [overlaysHiddenForShot, setOverlaysHiddenForShot] = useState(false);
  const [flashActive, setFlashActive] = useState(false);
  const preloadedThumbRef = useRef<{ ytId: string; img: HTMLImageElement } | null>(null);
  const suppressClickRef = useRef(false);

  useEffect(() => {
    const clampToViewport = () => {
      setShotPos((prev) => ({
        x: Math.min(Math.max(12, prev.x), Math.max(12, window.innerWidth - 68)),
        y: Math.min(Math.max(12, prev.y), Math.max(12, window.innerHeight - 68)),
      }));
    };
    clampToViewport();
    window.addEventListener('resize', clampToViewport);
    return () => window.removeEventListener('resize', clampToViewport);
  }, []);

  const currentVideo = VIDEOS[currentIndex];
  const activeYtId = customYtId ?? currentVideo.ytId;
  const isLiked = !!likedIds[currentVideo.id];
  const isSaved = !!savedIds[currentVideo.id];

  // Preload thumbnail with CORS so screenshot rendering & download stay synchronous
  useEffect(() => {
    let cancelled = false;
    const img = new Image();
    img.crossOrigin = 'anonymous';
    img.onload = () => {
      if (!cancelled) {
        preloadedThumbRef.current = { ytId: activeYtId, img };
      }
    };
    img.onerror = () => {
      if (!cancelled && preloadedThumbRef.current?.ytId === activeYtId) {
        preloadedThumbRef.current = null;
      }
    };
    img.src = `https://i.ytimg.com/vi/${activeYtId}/hqdefault.jpg`;
    return () => {
      cancelled = true;
    };
  }, [activeYtId]);

  // Reset lastEnd when a new recording session starts
  useEffect(() => {
    if (recording) {
      gestureStartRef.current.lastEnd = 0;
    } else {
      setLiveDrag(null);
    }
  }, [recording]);

  // Sync external queue URL into embedded YouTube player
  useEffect(() => {
    if (!externalVideoUrl) return;
    const id = extractYoutubeId(externalVideoUrl);
    if (id) {
      setCustomYtId(id);
      setEmbedEnabled(true);
      setShowUrlBar(false);
      setActionLog(`تم فتح المقطع (${id}) داخل التطبيق`);
    }
  }, [externalVideoUrl]);

  // Sync Auto Mode widescreen expansion state
  const prevAutoExpandedRef = useRef(false);
  useEffect(() => {
    if (autoLandscapeExpanded) {
      prevAutoExpandedRef.current = true;
      setIsLandscapeExpanded(true);
      setActionLog('تم تكبير الشاشة للوضع العريض تلقائيًا ⛶');
      try {
        const orient = window.screen?.orientation as
          | (ScreenOrientation & { lock?: (o: string) => Promise<void> })
          | undefined;
        void orient?.lock?.('landscape')?.catch(() => {});
      } catch {
        // Ignore browser orientation lock restriction
      }
    } else if (prevAutoExpandedRef.current) {
      prevAutoExpandedRef.current = false;
      setIsLandscapeExpanded(false);
      try {
        window.screen?.orientation?.unlock?.();
      } catch {
        // Ignore
      }
    }
  }, [autoLandscapeExpanded]);

  // Send YouTube IFrame API commands when Auto Mode requests highest quality
  useEffect(() => {
    if (!autoModeRunning || !autoQualityLabel || autoQualityLabel === 'تلقائي' || autoPausedForShot) return;
    const targets = [iframeRef.current?.contentWindow, wideIframeRef.current?.contentWindow];
    for (const win of targets) {
      if (!win) continue;
      try {
        win.postMessage(JSON.stringify({ event: 'command', func: 'playVideo', args: [] }), '*');
        win.postMessage(
          JSON.stringify({ event: 'command', func: 'setPlaybackQuality', args: ['hd2160'] }),
          '*'
        );
      } catch {
        // Ignore cross-origin frame postMessage issues
      }
    }
  }, [autoModeRunning, autoQualityLabel, isLandscapeExpanded, autoPausedForShot]);

  // Pause stream/video playback before screenshot capture when Auto Mode requests pause
  useEffect(() => {
    if (!autoModeRunning) return;
    if (autoPausedForShot) {
      setIsVideoPlaying(false);
      setActionLog('تم إيقاف تشغيل البث مؤقتًا قبل التصوير ⏸');
      const targets = [iframeRef.current?.contentWindow, wideIframeRef.current?.contentWindow];
      for (const win of targets) {
        if (!win) continue;
        try {
          win.postMessage(JSON.stringify({ event: 'command', func: 'pauseVideo', args: [] }), '*');
        } catch {
          // Ignore cross-origin frame postMessage issues
        }
      }
    } else {
      setIsVideoPlaying(true);
    }
  }, [autoModeRunning, autoPausedForShot, isLandscapeExpanded]);

  // Keep live streams synced to the current live edge (never restart from 00:00)
  const liveSyncedYtKeyRef = useRef<string>('');
  useEffect(() => {
    const curKey = `${activeYtId}:${isLandscapeExpanded ? 'wide' : 'mini'}`;
    liveSyncedYtKeyRef.current = '';

    const sendListening = () => {
      const targets = [iframeRef.current?.contentWindow, wideIframeRef.current?.contentWindow];
      for (const win of targets) {
        if (!win) continue;
        try {
          win.postMessage(JSON.stringify({ event: 'listening', id: 1 }), '*');
        } catch {
          // Ignore cross-origin postMessage restrictions
        }
      }
    };

    const timer = window.setInterval(sendListening, 800);
    const stopTimer = window.setTimeout(() => window.clearInterval(timer), 8000);

    const onMessage = (event: MessageEvent) => {
      if (
        typeof event.origin !== 'string' ||
        (!event.origin.includes('youtube.com') && !event.origin.includes('youtube-nocookie.com'))
      ) {
        return;
      }
      try {
        const data = typeof event.data === 'string' ? JSON.parse(event.data) : event.data;
        if (!data || data.event !== 'infoDelivery' || !data.info) return;
        const info = data.info as {
          duration?: number;
          currentTime?: number;
          videoData?: { isLive?: boolean };
        };
        const isLive = Boolean(info.videoData?.isLive) || Boolean(externalVideoUrl?.includes('/live'));
        if (!isLive) return;
        if (
          typeof info.duration === 'number' &&
          info.duration > 0 &&
          typeof info.currentTime === 'number' &&
          info.duration - info.currentTime > 12 &&
          liveSyncedYtKeyRef.current !== curKey
        ) {
          liveSyncedYtKeyRef.current = curKey;
          const targets = [iframeRef.current?.contentWindow, wideIframeRef.current?.contentWindow];
          for (const win of targets) {
            if (!win) continue;
            win.postMessage(
              JSON.stringify({ event: 'command', func: 'seekTo', args: [info.duration, true] }),
              '*'
            );
          }
        }
      } catch {
        // Ignore non-JSON postMessage frames
      }
    };

    window.addEventListener('message', onMessage);
    return () => {
      window.clearInterval(timer);
      window.clearTimeout(stopTimer);
      window.removeEventListener('message', onMessage);
    };
  }, [activeYtId, isLandscapeExpanded, externalVideoUrl]);

  // Trigger screenshot programmatically during macro playback
  const lastShotSignalRef = useRef<number>(shotTriggerSignal ?? 0);
  useEffect(() => {
    if (shotTriggerSignal && shotTriggerSignal !== lastShotSignalRef.current) {
      lastShotSignalRef.current = shotTriggerSignal;
      triggerScreenshot(false);
    }
  }, [shotTriggerSignal]);

  // Simulate video playback timer
  useEffect(() => {
    if (!isVideoPlaying) return;
    const id = window.setInterval(() => {
      setProgressPct((prev) => (prev >= 100 ? 0 : +(prev + 0.5).toFixed(1)));
    }, 500);
    return () => window.clearInterval(id);
  }, [isVideoPlaying]);

  // Execute synthetic pass-through gesture on underlying YouTube UI (mirrors passThrough & dispatchGesture)
  const dispatchSyntheticGesture = (stroke: Stroke) => {
    const stage = stageRef.current;
    if (!stage) return;
    const rect = stage.getBoundingClientRect();
    const x1 = rect.left + stroke.x1 * rect.width;
    const y1 = rect.top + stroke.y1 * rect.height;
    const x2 = rect.left + stroke.x2 * rect.width;
    const y2 = rect.top + stroke.y2 * rect.height;

    const swipe = isSwipeStroke(stroke, rect.width, rect.height);
    addTouchEffect(stroke.x1, stroke.y1, stroke.x2, stroke.y2, swipe);

    if (swipe) {
      const feed = feedScrollRef.current;
      if (feed) {
        const deltaY = (stroke.y1 - stroke.y2) * rect.height;
        feed.scrollBy({ top: deltaY, behavior: 'smooth' });
        setActionLog(deltaY > 0 ? 'تمرير للأسفل في القائمة' : 'تمرير للأعلى في القائمة');
      }
      return;
    }

    // Temporarily disable capture overlay pointer-events to find underlying target element
    const overlay = captureOverlayRef.current;
    const prevPointer = overlay?.style.pointerEvents;
    if (overlay) overlay.style.pointerEvents = 'none';
    const target = (document.elementFromPoint(x2, y2) ??
      document.elementFromPoint(x1, y1)) as HTMLElement | null;
    if (overlay) overlay.style.pointerEvents = prevPointer || '';

    if (target && stage.contains(target)) {
      const clickable = target.closest(
        'button, a, input, [role="button"], [data-macro-target]'
      ) as HTMLElement | null;
      if (clickable) {
        if (clickable instanceof HTMLInputElement) {
          clickable.focus();
        }
        clickable.click();
      }
    }
  };

  // Expose playback gesture trigger via custom event or effect when activeCursor begins a stroke
  const lastDispatchedCursorRef = useRef<string>('');
  useEffect(() => {
    if (!playing || !activeCursor) {
      lastDispatchedCursorRef.current = '';
      return;
    }
    const key = `${activeCursor.x1}-${activeCursor.y1}-${activeCursor.x2}-${activeCursor.y2}`;
    if (activeCursor.progress >= 0.99 && lastDispatchedCursorRef.current !== key) {
      lastDispatchedCursorRef.current = key;
      dispatchSyntheticGesture({
        x1: activeCursor.x1,
        y1: activeCursor.y1,
        x2: activeCursor.x2,
        y2: activeCursor.y2,
        dur: 100,
        gap: 0,
      });
    }
  }, [playing, activeCursor]);

  const addTouchEffect = (
    nx1: number,
    ny1: number,
    nx2: number,
    ny2: number,
    isSwipe: boolean
  ) => {
    const id = effectIdRef.current++;
    setEffects((prev) => [
      ...prev.slice(-6),
      { id, x: nx1 * 100, y: ny1 * 100, x2: nx2 * 100, y2: ny2 * 100, isSwipe },
    ]);
    window.setTimeout(() => {
      setEffects((prev) => prev.filter((e) => e.id !== id));
    }, 650);
  };

  // Recording overlay pointer handlers
  const handleCapturePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!recording) return;
    const stage = stageRef.current;
    if (!stage) return;
    const rect = stage.getBoundingClientRect();
    const sx = e.clientX - rect.left;
    const sy = e.clientY - rect.top;
    gestureStartRef.current.sx = sx;
    gestureStartRef.current.sy = sy;
    gestureStartRef.current.st = performance.now();
    e.currentTarget.setPointerCapture(e.pointerId);
    setLiveDrag({
      x1: sx / rect.width,
      y1: sy / rect.height,
      x2: sx / rect.width,
      y2: sy / rect.height,
    });
  };

  const handleCapturePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!recording || !liveDrag) return;
    const stage = stageRef.current;
    if (!stage) return;
    const rect = stage.getBoundingClientRect();
    const ex = Math.min(rect.width, Math.max(0, e.clientX - rect.left));
    const ey = Math.min(rect.height, Math.max(0, e.clientY - rect.top));
    setLiveDrag({
      x1: gestureStartRef.current.sx / rect.width,
      y1: gestureStartRef.current.sy / rect.height,
      x2: ex / rect.width,
      y2: ey / rect.height,
    });
  };

  const handleCapturePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!recording) return;
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    const stage = stageRef.current;
    if (!stage) return;
    const rect = stage.getBoundingClientRect();
    const ex = Math.min(rect.width, Math.max(0, e.clientX - rect.left));
    const ey = Math.min(rect.height, Math.max(0, e.clientY - rect.top));
    const now = performance.now();
    const { sx, sy, st, lastEnd } = gestureStartRef.current;

    const stroke: Stroke = {
      x1: Math.min(1, Math.max(0, sx / rect.width)),
      y1: Math.min(1, Math.max(0, sy / rect.height)),
      x2: Math.min(1, Math.max(0, ex / rect.width)),
      y2: Math.min(1, Math.max(0, ey / rect.height)),
      dur: Math.min(60000, Math.max(1, Math.round(now - st))),
      gap: lastEnd > 0 ? Math.max(0, Math.round(st - lastEnd)) : 0,
    };

    gestureStartRef.current.lastEnd = now;
    setLiveDrag(null);
    onRecordStroke(stroke);
    dispatchSyntheticGesture(stroke);
  };

  // Floating screenshot button drag/tap (mirrors MacroService.kt)
  const handleShotPointerDown = (e: React.PointerEvent<HTMLButtonElement>) => {
    e.stopPropagation();
    e.currentTarget.setPointerCapture(e.pointerId);
    shotDragRef.current = {
      active: true,
      dx: e.clientX,
      dy: e.clientY,
      ox: shotPos.x,
      oy: shotPos.y,
      moved: false,
    };
  };

  const handleShotPointerMove = (e: React.PointerEvent<HTMLButtonElement>) => {
    if (!shotDragRef.current.active) return;
    const mx = e.clientX - shotDragRef.current.dx;
    const my = e.clientY - shotDragRef.current.dy;
    if (Math.abs(mx) > 8 || Math.abs(my) > 8) {
      shotDragRef.current.moved = true;
    }
    if (shotDragRef.current.moved) {
      const nextX = Math.min(window.innerWidth - 64, Math.max(8, shotDragRef.current.ox + mx));
      const nextY = Math.min(window.innerHeight - 64, Math.max(8, shotDragRef.current.oy + my));
      setShotPos({ x: nextX, y: nextY });
    }
  };

  const handleShotPointerUp = (e: React.PointerEvent<HTMLButtonElement>) => {
    e.stopPropagation();
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    const wasMoved = shotDragRef.current.moved;
    shotDragRef.current.active = false;
    suppressClickRef.current = wasMoved;
  };

  const handleShotClick = (e: React.MouseEvent<HTMLButtonElement>) => {
    e.stopPropagation();
    if (suppressClickRef.current) {
      suppressClickRef.current = false;
      return;
    }
    triggerScreenshot(true);
  };

  const triggerScreenshot = (downloadFile = true) => {
    const ytId = customYtId ?? currentVideo.ytId;
    const thumbImg =
      preloadedThumbRef.current?.ytId === ytId ? preloadedThumbRef.current.img : null;

    const canvas = document.createElement('canvas');
    const displayTitle = externalVideoTitle?.trim()
      ? externalVideoTitle.trim()
      : customYtId
        ? `YouTube Video (${customYtId})`
        : currentVideo.title;

    if (isLandscapeExpanded) {
      canvas.width = 960;
      canvas.height = 540;
      const ctx = canvas.getContext('2d');
      if (ctx) {
        ctx.fillStyle = '#000000';
        ctx.fillRect(0, 0, canvas.width, canvas.height);

        let drewThumb = false;
        if (thumbImg) {
          try {
            ctx.drawImage(thumbImg, 0, 0, 960, 540);
            ctx.fillStyle = 'rgba(0, 0, 0, 0.22)';
            ctx.fillRect(0, 0, 960, 540);
            drewThumb = true;
          } catch {
            drewThumb = false;
          }
        }
        if (!drewThumb) {
          const grad = ctx.createLinearGradient(0, 0, 960, 540);
          grad.addColorStop(0, '#991b1b');
          grad.addColorStop(1, '#09090b');
          ctx.fillStyle = grad;
          ctx.fillRect(0, 0, 960, 540);
        }

        // Top subtle title & quality badge in widescreen
        ctx.fillStyle = 'rgba(0, 0, 0, 0.55)';
        ctx.fillRect(0, 0, 960, 52);
        ctx.fillStyle = '#ffffff';
        ctx.font = 'bold 20px sans-serif';
        ctx.textAlign = 'right';
        ctx.fillText(displayTitle.slice(0, 56), 936, 33);

        if (autoQualityLabel) {
          ctx.fillStyle = '#0f766e';
          ctx.fillRect(20, 12, 190, 28);
          ctx.fillStyle = '#ecfdf5';
          ctx.font = 'bold 14px sans-serif';
          ctx.textAlign = 'center';
          ctx.fillText(autoQualityLabel, 115, 31);
        }

        // Progress bar at bottom of widescreen frame
        ctx.fillStyle = 'rgba(255, 255, 255, 0.25)';
        ctx.fillRect(0, 532, 960, 8);
        ctx.fillStyle = '#ef4444';
        ctx.fillRect(0, 532, (960 * progressPct) / 100, 8);

        ctx.fillStyle = 'rgba(255, 255, 255, 0.75)';
        ctx.font = '14px sans-serif';
        ctx.textAlign = 'left';
        ctx.fillText(`YT Macro • وضع عريض 16:9 • ${new Date().toLocaleTimeString('ar-EG')}`, 20, 518);
      }
    } else {
      canvas.width = 540;
      canvas.height = 960;
      const ctx = canvas.getContext('2d');
      if (ctx) {
        ctx.fillStyle = '#0f0f0f';
        ctx.fillRect(0, 0, canvas.width, canvas.height);

        // Header
        ctx.fillStyle = '#18181b';
        ctx.fillRect(0, 0, canvas.width, 84);
        ctx.fillStyle = '#ef4444';
        ctx.fillRect(430, 24, 72, 36);
        ctx.fillStyle = '#ffffff';
        ctx.font = 'bold 26px sans-serif';
        ctx.textAlign = 'right';
        ctx.fillText('YouTube', 416, 52);

        // Video Player area (real preloaded thumbnail if available, fallback gradient)
        let drewThumb = false;
        if (thumbImg) {
          try {
            ctx.drawImage(thumbImg, 0, 84, 540, 310);
            ctx.fillStyle = 'rgba(0, 0, 0, 0.25)';
            ctx.fillRect(0, 84, 540, 310);
            drewThumb = true;
          } catch {
            drewThumb = false;
          }
        }
        if (!drewThumb) {
          const grad = ctx.createLinearGradient(0, 84, 540, 390);
          grad.addColorStop(0, '#991b1b');
          grad.addColorStop(1, '#18181b');
          ctx.fillStyle = grad;
          ctx.fillRect(0, 84, 540, 310);
        }

        ctx.fillStyle = '#ffffff';
        ctx.font = 'bold 22px sans-serif';
        ctx.textAlign = 'center';
        ctx.fillText(displayTitle.slice(0, 42), 270, 235);
        ctx.font = '17px sans-serif';
        ctx.fillStyle = '#e5e7eb';
        ctx.fillText(customYtId ? 'YouTube In-App' : currentVideo.channel, 270, 272);

        // Progress bar
        ctx.fillStyle = '#3f3f46';
        ctx.fillRect(0, 390, 540, 6);
        ctx.fillStyle = '#ef4444';
        ctx.fillRect(0, 390, (540 * progressPct) / 100, 6);

        // Info panel
        ctx.fillStyle = '#ffffff';
        ctx.textAlign = 'right';
        ctx.font = 'bold 21px sans-serif';
        ctx.fillText(displayTitle.slice(0, 44), 512, 445);
        ctx.fillStyle = '#a1a1aa';
        ctx.font = '17px sans-serif';
        ctx.fillText(currentVideo.views, 512, 480);
        ctx.fillText(
          `${isLiked ? 'معجب ✓' : 'إعجاب'} • ${subscribed ? 'مشترك ✓' : 'اشتراك'} • ${commentsCount} تعليق`,
          512,
          520
        );

        // Action log
        ctx.fillStyle = '#27272a';
        ctx.fillRect(28, 556, 484, 46);
        ctx.fillStyle = '#34d399';
        ctx.font = '16px sans-serif';
        ctx.fillText(
          autoQualityLabel ? `${actionLog} • الدقة: ${autoQualityLabel}` : actionLog,
          494,
          585
        );

        // Snapshot timestamp
        ctx.fillStyle = '#71717a';
        ctx.font = '15px sans-serif';
        ctx.textAlign = 'left';
        ctx.fillText(`YT Macro • ${new Date().toLocaleTimeString('ar-EG')}`, 24, 932);
      }
    }

    const ctx = canvas.getContext('2d');
    let verified = Boolean(ctx) && canvas.width >= 200 && canvas.height >= 200;
    let reason: string | undefined;

    if ((autoLandscapeExpanded || isLandscapeExpanded) && canvas.width <= canvas.height) {
      verified = false;
      reason = 'اللقطة ليست بالوضع العريض المطلوب';
    }

    if (verified && ctx) {
      try {
        const sampleW = Math.min(canvas.width, 64);
        const sampleH = Math.min(canvas.height, 64);
        const data = ctx.getImageData(
          Math.floor((canvas.width - sampleW) / 2),
          Math.floor((canvas.height - sampleH) / 2),
          sampleW,
          sampleH
        ).data;
        let minLum = 255;
        let maxLum = 0;
        let nonDark = 0;
        for (let i = 0; i < data.length; i += 16) {
          const lum = (data[i] * 30 + data[i + 1] * 59 + data[i + 2] * 11) / 100;
          if (lum < minLum) minLum = lum;
          if (lum > maxLum) maxLum = lum;
          if (lum > 14) nonDark++;
        }
        if (nonDark < 4 || maxLum - minLum < 8) {
          verified = false;
          reason = 'اللقطة فارغة أو بدون تباين بصري';
        }
      } catch {
        // Ignore SecurityError if tainted canvas, fallback to dataUrl check
      }
    }

    const dataUrl = canvas.toDataURL('image/png');
    if (verified && (!dataUrl.startsWith('data:image/png') || dataUrl.length < 1000)) {
      verified = false;
      reason = 'تعذّر توليد ملف الصورة بشكل سليم';
    }

    if (verified && downloadFile) {
      const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
      const safeName = (externalVideoTitle?.trim() || '')
        .replace(/[\\/:*?"<>|]+/g, '_')
        .slice(0, 40);
      const link = document.createElement('a');
      link.href = dataUrl;
      link.download = safeName ? `ytmacro-${safeName}-${stamp}.png` : `ytmacro-shot-${stamp}.png`;
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
    }

    setOverlaysHiddenForShot(true);
    setFlashActive(true);
    onTakeScreenshot(dataUrl, {
      width: canvas.width,
      height: canvas.height,
      isLandscape: canvas.width > canvas.height,
      verified,
      reason,
    });
    if (verified && !autoModeRunning) {
      onToast('تم التحقق والتقاط وحفظ الصورة 📷 ✅');
    } else if (!verified) {
      onToast(reason || 'فشل التحقق من صحة اللقطة ❌');
    }
    window.setTimeout(() => setFlashActive(false), 180);
    window.setTimeout(() => setOverlaysHiddenForShot(false), 450);
  };

  const handleLoadUrl = (e: React.FormEvent) => {
    e.preventDefault();
    const id = extractYoutubeId(urlInput);
    if (!id) {
      onToast('الرجاء إدخال رابط أو معرف فيديو يوتيوب صحيح');
      return;
    }
    setCustomYtId(id);
    setEmbedEnabled(true);
    setShowUrlBar(false);
    setActionLog(`تم فتح الفيديو (${id}) داخل التطبيق`);
    onToast('تم فتح الفيديو داخل التطبيق ✅');
  };

  return (
    <div className="flex flex-col items-center">
      <div
        ref={stageRef}
        className={`relative w-full max-w-[360px] h-[640px] rounded-[28px] border-[6px] bg-neutral-950 text-white shadow-2xl overflow-hidden select-none transition-colors ${
          inAppActive ? 'border-red-600/80' : 'border-neutral-900'
        }`}
      >
        {/* In-App YouTube Mobile Header */}
        <div className="flex items-center justify-between px-4 py-3 bg-neutral-900 border-b border-neutral-800">
          <div className="flex items-center gap-2">
            <div className="w-7 h-5 rounded bg-red-600 flex items-center justify-center">
              <Youtube className="w-4 h-4 text-white" />
            </div>
            <span className="font-bold text-sm tracking-tight">YouTube</span>
            {queueStatusText && (
              <span className="text-[10px] px-1.5 py-0.5 rounded bg-sky-900/70 text-sky-200 border border-sky-700/50">
                {queueStatusText}
              </span>
            )}
            {adBlockEnabled && (
              <span className="inline-flex items-center gap-0.5 text-[10px] px-1.5 py-0.5 rounded bg-emerald-900/70 text-emerald-300 border border-emerald-700/50">
                <ShieldCheck className="w-3 h-3" />
                <span>بدون إعلانات</span>
              </span>
            )}
          </div>
          <div className="flex items-center gap-1.5 text-neutral-300">
            <button
              type="button"
              onClick={() => setShowUrlBar((v) => !v)}
              className={`p-1.5 rounded-full transition ${
                showUrlBar ? 'bg-red-600 text-white' : 'hover:bg-neutral-800'
              }`}
              title="فتح رابط فيديو يوتيوب داخل التطبيق"
              aria-label="فتح رابط يوتيوب"
            >
              <Link2 className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={() => {
                setShowUrlBar((v) => !v);
                setActionLog('تم فتح شريط الرابط/البحث داخل التطبيق');
              }}
              className="p-1.5 rounded-full hover:bg-neutral-800"
              aria-label="بحث"
            >
              <Search className="w-4 h-4" />
            </button>
            <button
              type="button"
              onClick={() => setActionLog('تم فتح الإشعارات')}
              className="p-1.5 rounded-full hover:bg-neutral-800"
              aria-label="إشعارات"
            >
              <Bell className="w-4 h-4" />
            </button>
          </div>
        </div>

        {/* In-App YouTube URL Bar */}
        {showUrlBar && (
          <form
            onSubmit={handleLoadUrl}
            className="flex items-center gap-1.5 px-3 py-2 bg-neutral-900/95 border-b border-neutral-800"
          >
            <input
              type="text"
              dir="ltr"
              value={urlInput}
              onChange={(e) => setUrlInput(e.target.value)}
              placeholder="الصق رابط يوتيوب (watch?v=... أو youtu.be/...)"
              className="flex-1 min-w-0 bg-neutral-950 border border-neutral-700 rounded-lg px-2.5 py-1 text-xs text-white placeholder:text-neutral-500 focus:outline-none focus:border-red-500"
            />
            <button
              type="submit"
              className="shrink-0 bg-red-600 hover:bg-red-700 text-white text-xs font-medium px-2.5 py-1 rounded-lg transition"
            >
              تشغيل
            </button>
          </form>
        )}

        {/* In-App Real YouTube Player (or Simulated Fallback) */}
        <div className="relative h-48 bg-black">
          {!isLandscapeExpanded && (
            <>
              {embedEnabled ? (
                <iframe
                  ref={iframeRef}
                  key={`${activeYtId}-${adBlockEnabled ? 'nocookie' : 'std'}`}
                  src={
                    adBlockEnabled
                      ? `https://www.youtube-nocookie.com/embed/${activeYtId}?rel=0&playsinline=1&iv_load_policy=3&enablejsapi=1${autoModeRunning ? '&autoplay=1&vq=hd2160' : ''}`
                      : `https://www.youtube.com/embed/${activeYtId}?rel=0&playsinline=1&enablejsapi=1${autoModeRunning ? '&autoplay=1&vq=hd2160' : ''}`
                  }
                  title={customYtId ? `YouTube (${customYtId})` : currentVideo.title}
                  allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share"
                  allowFullScreen
                  className="w-full h-full border-0"
                />
              ) : (
                <div
                  className={`relative h-full bg-gradient-to-br ${currentVideo.accent} flex flex-col justify-between p-3`}
                >
                  <div className="flex items-center justify-between text-[11px] text-white/80">
                    <span className="bg-black/45 px-2 py-0.5 rounded">{currentVideo.duration}</span>
                    <span className="bg-black/45 px-2 py-0.5 rounded">
                      {isVideoPlaying ? 'قيد التشغيل' : 'متوقف مؤقتًا'}
                    </span>
                  </div>

                  <div className="flex items-center justify-center gap-4">
                    <button
                      type="button"
                      onClick={() => {
                        setIsVideoPlaying((p) => {
                          const next = !p;
                          setActionLog(next ? 'تم تشغيل الفيديو' : 'تم إيقاف الفيديو مؤقتًا');
                          return next;
                        });
                      }}
                      className="w-12 h-12 rounded-full bg-black/55 hover:bg-black/75 flex items-center justify-center transition"
                      aria-label="تشغيل أو إيقاف"
                    >
                      {isVideoPlaying ? <Pause className="w-6 h-6" /> : <Play className="w-6 h-6" />}
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        setCustomYtId(null);
                        setCurrentIndex((i) => (i + 1) % VIDEOS.length);
                        setProgressPct(0);
                        setIsVideoPlaying(true);
                        setActionLog('تم الانتقال إلى الفيديو التالي');
                      }}
                      className="w-9 h-9 rounded-full bg-black/45 hover:bg-black/70 flex items-center justify-center transition"
                      aria-label="الفيديو التالي"
                    >
                      <SkipForward className="w-4 h-4" />
                    </button>
                  </div>

                  <div className="space-y-1">
                    <div className="text-xs font-medium line-clamp-1 drop-shadow">
                      {currentVideo.title}
                    </div>
                    <div className="h-1 w-full bg-white/25 rounded overflow-hidden">
                      <div
                        className="h-full bg-red-500 transition-all duration-300"
                        style={{ width: `${progressPct}%` }}
                      />
                    </div>
                  </div>
                </div>
              )}
            </>
          )}

          <button
            type="button"
            onClick={() => setEmbedEnabled((v) => !v)}
            className="absolute top-2 start-2 z-10 bg-black/70 hover:bg-black/90 text-[10px] text-neutral-200 px-2 py-0.5 rounded border border-white/15 transition"
          >
            {embedEnabled ? 'وضع المحاكاة' : 'مشغل يوتيوب الحقيقي'}
          </button>

          <button
            type="button"
            onClick={() => {
              setIsLandscapeExpanded(true);
              setActionLog('تم توسيع الفيديو بالوضع العريض ⛶');
              try {
                const orient = window.screen?.orientation as
                  | (ScreenOrientation & { lock?: (o: string) => Promise<void> })
                  | undefined;
                void orient?.lock?.('landscape')?.catch(() => {});
              } catch {
                // Ignore browser orientation lock restriction
              }
            }}
            className="absolute top-2 end-2 z-10 inline-flex items-center gap-1 bg-black/75 hover:bg-black text-[10px] text-white px-2 py-0.5 rounded border border-white/20 transition"
            title="توسيع الفيديو بالوضع العريض"
            aria-label="توسيع الفيديو بالوضع العريض"
          >
            <Maximize2 className="w-3 h-3" />
            <span>عريض</span>
          </button>
        </div>

        {/* Scrollable YouTube Watch Page Content */}
        <div
          ref={feedScrollRef}
          className={`${showUrlBar ? 'h-[346px]' : 'h-[388px]'} overflow-y-auto px-3.5 py-3 space-y-3 bg-neutral-950`}
        >
          <div>
            <h3 className="text-sm font-semibold leading-snug text-white">
              {currentVideo.title}
            </h3>
            <p className="text-[11px] text-neutral-400 mt-1">{currentVideo.views}</p>
          </div>

          {/* Channel + Subscribe */}
          <div className="flex items-center justify-between py-1 border-y border-neutral-800/80">
            <div className="flex items-center gap-2.5">
              <div className="w-8 h-8 rounded-full bg-red-600/80 flex items-center justify-center text-xs font-bold">
                {currentVideo.channel.slice(0, 1)}
              </div>
              <div>
                <div className="text-xs font-medium text-white">{currentVideo.channel}</div>
                <div className="text-[10px] text-neutral-400">240 ألف مشترك</div>
              </div>
            </div>
            <button
              type="button"
              onClick={() => {
                setSubscribed((s) => {
                  const next = !s;
                  setActionLog(next ? 'تم الاشتراك في القناة' : 'تم إلغاء الاشتراك');
                  return next;
                });
              }}
              className={`px-3 py-1.5 rounded-full text-xs font-semibold transition ${
                subscribed
                  ? 'bg-neutral-800 text-neutral-200'
                  : 'bg-white text-neutral-950 hover:bg-neutral-200'
              }`}
            >
              {subscribed ? 'مشترك ✓' : 'اشتراك'}
            </button>
          </div>

          {/* Action Buttons Row */}
          <div className="grid grid-cols-4 gap-1.5 text-[11px]">
            <button
              type="button"
              onClick={() => {
                setLikedIds((prev) => {
                  const next = !prev[currentVideo.id];
                  setActionLog(next ? 'تم تسجيل الإعجاب 👍' : 'تمت إزالة الإعجاب');
                  return { ...prev, [currentVideo.id]: next };
                });
              }}
              className={`flex flex-col items-center gap-1 py-2 rounded-xl border transition ${
                isLiked
                  ? 'bg-red-600/20 border-red-500/60 text-red-300'
                  : 'bg-neutral-900 border-neutral-800 text-neutral-300 hover:bg-neutral-800'
              }`}
            >
              <ThumbsUp className="w-3.5 h-3.5" />
              <span>{isLiked ? 'أعجبني' : 'إعجاب'}</span>
            </button>

            <button
              type="button"
              onClick={() => {
                setCommentsCount((c) => c + 1);
                setActionLog('تمت إضافة تعليق سريع');
              }}
              className="flex flex-col items-center gap-1 py-2 rounded-xl bg-neutral-900 border border-neutral-800 text-neutral-300 hover:bg-neutral-800 transition"
            >
              <MessageSquare className="w-3.5 h-3.5" />
              <span>{commentsCount} تعليق</span>
            </button>

            <button
              type="button"
              onClick={() => {
                setSavedIds((prev) => {
                  const next = !prev[currentVideo.id];
                  setActionLog(next ? 'تم حفظ الفيديو' : 'تمت إزالة الحفظ');
                  return { ...prev, [currentVideo.id]: next };
                });
              }}
              className={`flex flex-col items-center gap-1 py-2 rounded-xl border transition ${
                isSaved
                  ? 'bg-blue-600/20 border-blue-500/60 text-blue-300'
                  : 'bg-neutral-900 border-neutral-800 text-neutral-300 hover:bg-neutral-800'
              }`}
            >
              {isSaved ? <Check className="w-3.5 h-3.5" /> : <Bookmark className="w-3.5 h-3.5" />}
              <span>{isSaved ? 'محفوظ' : 'حفظ'}</span>
            </button>

            <button
              type="button"
              onClick={() => setActionLog('تم نسخ رابط المشاركة')}
              className="flex flex-col items-center gap-1 py-2 rounded-xl bg-neutral-900 border border-neutral-800 text-neutral-300 hover:bg-neutral-800 transition"
            >
              <Share2 className="w-3.5 h-3.5" />
              <span>مشاركة</span>
            </button>
          </div>

          {/* Last UI Interaction Pill */}
          <div className="text-[11px] bg-neutral-900/90 border border-neutral-800 rounded-lg px-2.5 py-1.5 text-neutral-300 flex items-center justify-between">
            <span>آخر إجراء:</span>
            <span className="text-emerald-400 font-medium">{actionLog}</span>
          </div>

          {/* Related Videos List (for tap & scroll macro testing) */}
          <div className="space-y-2 pt-1">
            <div className="text-xs font-semibold text-neutral-400">فيديوهات مقترحة</div>
            {VIDEOS.map((vid, idx) => (
              <button
                key={vid.id}
                type="button"
                onClick={() => {
                  setCustomYtId(null);
                  setCurrentIndex(idx);
                  setProgressPct(0);
                  setIsVideoPlaying(true);
                  setActionLog(`تم تشغيل: ${vid.title}`);
                }}
                className={`w-full text-right flex items-center gap-2.5 p-2 rounded-xl border transition ${
                  idx === currentIndex
                    ? 'bg-neutral-900 border-red-500/60'
                    : 'bg-neutral-900/60 border-neutral-800 hover:bg-neutral-900'
                }`}
              >
                <div
                  className={`w-20 h-12 rounded-lg bg-gradient-to-br ${vid.accent} shrink-0 flex items-end justify-end p-1`}
                >
                  <span className="text-[9px] bg-black/70 px-1 rounded">{vid.duration}</span>
                </div>
                <div className="min-w-0 flex-1">
                  <div className="text-xs font-medium text-white line-clamp-2 leading-tight">
                    {vid.title}
                  </div>
                  <div className="text-[10px] text-neutral-400 mt-0.5">{vid.channel}</div>
                </div>
              </button>
            ))}
          </div>
        </div>

        {/* Full-Stage Transparent Touch Capture Overlay (Recording Mode) */}
        {recording && (
          <div
            ref={captureOverlayRef}
            onPointerDown={handleCapturePointerDown}
            onPointerMove={handleCapturePointerMove}
            onPointerUp={handleCapturePointerUp}
            onPointerCancel={handleCapturePointerUp}
            className="absolute inset-0 z-20 cursor-crosshair bg-red-500/5 border-2 border-dashed border-red-500/50 touch-none"
          >
            <div className="absolute top-2 start-3 bg-black/75 text-red-300 text-[11px] px-2.5 py-1 rounded-md pointer-events-none">
              ● وضع التسجيل: انقر أو اسحب هنا
            </div>
          </div>
        )}

        {/* Live Drag Preview SVG */}
        {liveDrag && (
          <svg className="absolute inset-0 w-full h-full pointer-events-none z-25">
            <line
              x1={`${liveDrag.x1 * 100}%`}
              y1={`${liveDrag.y1 * 100}%`}
              x2={`${liveDrag.x2 * 100}%`}
              y2={`${liveDrag.y2 * 100}%`}
              stroke="#ef4444"
              strokeWidth="3"
              strokeDasharray="6 4"
            />
            <circle
              cx={`${liveDrag.x1 * 100}%`}
              cy={`${liveDrag.y1 * 100}%`}
              r="7"
              fill="#ef4444"
              fillOpacity="0.6"
            />
            <circle
              cx={`${liveDrag.x2 * 100}%`}
              cy={`${liveDrag.y2 * 100}%`}
              r="9"
              stroke="#ffffff"
              strokeWidth="2"
              fill="#ef4444"
            />
          </svg>
        )}

        {/* Playback Cursor & Trail */}
        {playing && activeCursor && (
          <svg className="absolute inset-0 w-full h-full pointer-events-none z-25">
            {activeCursor.isSwipe && (
              <line
                x1={`${activeCursor.x1 * 100}%`}
                y1={`${activeCursor.y1 * 100}%`}
                x2={`${activeCursor.x2 * 100}%`}
                y2={`${activeCursor.y2 * 100}%`}
                stroke="#38bdf8"
                strokeWidth="3"
                strokeLinecap="round"
              />
            )}
            <circle
              cx={`${activeCursor.x * 100}%`}
              cy={`${activeCursor.y * 100}%`}
              r="14"
              fill="#38bdf8"
              fillOpacity="0.3"
              stroke="#38bdf8"
              strokeWidth="2.5"
            />
          </svg>
        )}

        {/* Touch Ripples */}
        {effects.map((fx) => (
          <React.Fragment key={fx.id}>
            <div
              className="absolute w-7 h-7 rounded-full border-2 border-red-400 bg-red-500/30 pointer-events-none z-25 animate-touch-ripple"
              style={{ left: `${fx.x}%`, top: `${fx.y}%` }}
            />
            {fx.isSwipe && fx.x2 !== undefined && fx.y2 !== undefined && (
              <svg className="absolute inset-0 w-full h-full pointer-events-none z-25">
                <line
                  x1={`${fx.x}%`}
                  y1={`${fx.y}%`}
                  x2={`${fx.x2}%`}
                  y2={`${fx.y2}%`}
                  stroke="#f87171"
                  strokeWidth="2.5"
                  strokeOpacity="0.85"
                />
              </svg>
            )}
          </React.Fragment>
        ))}

        {/* Red Floating Stop Button (mirrors showStopButton in MacroService.kt) */}
        {!overlaysHiddenForShot && (recording || playing) && (
          <button
            type="button"
            onClick={recording ? onStopRecord : onStopPlay}
            className="absolute top-12 end-3 z-30 bg-[#D32F2F] hover:bg-red-700 text-white text-xs font-semibold px-3.5 py-2 rounded-md shadow-lg transition"
          >
            {recording ? '⏹ إيقاف وحفظ التسجيل' : '⏹ إيقاف التشغيل'}
          </button>
        )}

        {/* Auto Mode Progress Banner + Stop Button */}
        {!overlaysHiddenForShot && autoModeRunning && autoStatusText && (
          <div className="absolute bottom-3 inset-x-3 z-30 flex items-center justify-between gap-2 bg-teal-950/95 text-teal-100 text-[11px] px-3 py-2 rounded-xl border border-teal-500/40 shadow-lg">
            <span className="truncate font-medium">{autoStatusText}</span>
            {onStopAutoMode && (
              <button
                type="button"
                onClick={onStopAutoMode}
                className="shrink-0 bg-red-600 hover:bg-red-700 text-white text-[10px] font-semibold px-2 py-1 rounded-md transition"
              >
                ⏹ إيقاف
              </button>
            )}
          </div>
        )}

        {/* Playback Loop Badge */}
        {!overlaysHiddenForShot && playing && playbackLoopText && (
          <div className="absolute bottom-3 start-3 z-30 bg-black/80 text-sky-300 text-[11px] px-2.5 py-1 rounded-md border border-sky-500/40 pointer-events-none">
            {playbackLoopText}
          </div>
        )}

        {/* Screenshot Flash */}
        {flashActive && (
          <div className="absolute inset-0 bg-white/80 z-50 pointer-events-none" />
        )}
      </div>

      {/* Landscape / Widescreen Expanded Video Overlay */}
      {isLandscapeExpanded && (
        <div className="fixed inset-0 z-40 bg-black/95 flex flex-col items-center justify-center p-2 sm:p-6">
          <div className="w-full max-w-6xl flex items-center justify-between mb-2 px-1">
            <span className="text-xs text-neutral-300 font-medium truncate">
              {externalVideoTitle?.trim()
                ? externalVideoTitle.trim()
                : customYtId
                  ? `YouTube (${customYtId})`
                  : currentVideo.title}
            </span>
            <button
              type="button"
              onClick={() => {
                setIsLandscapeExpanded(false);
                setActionLog('تم تصغير الفيديو');
                try {
                  window.screen?.orientation?.unlock?.();
                } catch {
                  // Ignore
                }
              }}
              className="inline-flex items-center gap-1.5 bg-neutral-800 hover:bg-neutral-700 text-white text-xs px-3 py-1.5 rounded-lg border border-white/15 transition"
            >
              <Minimize2 className="w-3.5 h-3.5" />
              <span>إغلاق الوضع العريض</span>
            </button>
          </div>
          <div className="w-full max-w-6xl aspect-video bg-black rounded-xl overflow-hidden border border-white/10 shadow-2xl">
            {embedEnabled ? (
              <iframe
                ref={wideIframeRef}
                key={`wide-${activeYtId}-${adBlockEnabled ? 'nocookie' : 'std'}`}
                src={
                  adBlockEnabled
                    ? `https://www.youtube-nocookie.com/embed/${activeYtId}?rel=0&playsinline=1&iv_load_policy=3&enablejsapi=1${autoModeRunning ? '&autoplay=1&vq=hd2160' : ''}`
                    : `https://www.youtube.com/embed/${activeYtId}?rel=0&playsinline=1&enablejsapi=1${autoModeRunning ? '&autoplay=1&vq=hd2160' : ''}`
                }
                title={customYtId ? `YouTube (${customYtId})` : currentVideo.title}
                allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share"
                allowFullScreen
                className="w-full h-full border-0"
              />
            ) : (
              <div
                className={`relative h-full bg-gradient-to-br ${currentVideo.accent} flex flex-col justify-between p-5`}
              >
                <div className="flex items-center justify-between text-xs text-white/80">
                  <span className="bg-black/45 px-2.5 py-1 rounded">{currentVideo.duration}</span>
                  <span className="bg-black/45 px-2.5 py-1 rounded">وضع عريض (16:9)</span>
                </div>
                <div className="flex items-center justify-center gap-6">
                  <button
                    type="button"
                    onClick={() => setIsVideoPlaying((p) => !p)}
                    className="w-16 h-16 rounded-full bg-black/55 hover:bg-black/75 flex items-center justify-center transition"
                    aria-label="تشغيل أو إيقاف"
                  >
                    {isVideoPlaying ? <Pause className="w-8 h-8" /> : <Play className="w-8 h-8" />}
                  </button>
                </div>
                <div className="space-y-1.5">
                  <div className="text-sm font-medium drop-shadow">{currentVideo.title}</div>
                  <div className="h-1.5 w-full bg-white/25 rounded overflow-hidden">
                    <div
                      className="h-full bg-red-500 transition-all duration-300"
                      style={{ width: `${progressPct}%` }}
                    />
                  </div>
                </div>
              </div>
            )}
          </div>

          {!overlaysHiddenForShot && autoModeRunning && autoStatusText && (
            <div className="w-full max-w-6xl mt-3 flex items-center justify-between gap-2 bg-teal-950/95 text-teal-100 text-xs px-4 py-2.5 rounded-xl border border-teal-500/40 shadow-lg">
              <span className="truncate font-medium">{autoStatusText}</span>
              {onStopAutoMode && (
                <button
                  type="button"
                  onClick={onStopAutoMode}
                  className="shrink-0 bg-red-600 hover:bg-red-700 text-white text-xs font-semibold px-3 py-1 rounded-md transition"
                >
                  ⏹ إيقاف
                </button>
              )}
            </div>
          )}
        </div>
      )}

      {/* Viewport-wide Draggable Floating Screenshot Button */}
      {!overlaysHiddenForShot && shotShown && (
        <button
          type="button"
          onPointerDown={handleShotPointerDown}
          onPointerMove={handleShotPointerMove}
          onPointerUp={handleShotPointerUp}
          onPointerCancel={handleShotPointerUp}
          onClick={handleShotClick}
          style={{ left: `${shotPos.x}px`, top: `${shotPos.y}px` }}
          className="fixed z-50 w-14 h-14 rounded-full bg-[#1565C0]/95 hover:bg-[#1565C0] border-2 border-white/90 text-white flex items-center justify-center shadow-2xl cursor-grab active:cursor-grabbing touch-none select-none"
          title="اسحب لتحريك الزر في أي مكان أو اضغط لالتقاط وحفظ الصورة"
          aria-label="التقاط وحفظ لقطة الشاشة"
        >
          <Camera className="w-6 h-6" />
        </button>
      )}
    </div>
  );
};
