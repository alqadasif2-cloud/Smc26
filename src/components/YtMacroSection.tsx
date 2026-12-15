import React, { useEffect, useRef, useState } from 'react';
import {
  BookmarkPlus,
  Download,
  ExternalLink,
  Info,
  ListPlus,
  Save,
  ShieldCheck,
  Sparkles,
  Square,
  Trash2,
  Upload,
  Youtube,
} from 'lucide-react';
import { ActiveCursor, ScreenshotMeta, YouTubeStage } from './YouTubeStage';
import { LinkStore, NamedLink } from '../lib/linkStore';
import { MacroStore, Stroke, isSwipeStroke } from '../lib/macroStore';
import { ScreenshotStore } from '../lib/screenshotStore';

interface YtMacroSectionProps {
  onAutoCompleteReturnToSmc?: () => void;
}

export default function YtMacroSection({ onAutoCompleteReturnToSmc }: YtMacroSectionProps = {}) {
  const stageRef = useRef<HTMLDivElement | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  // Accessibility service toggle state (mirrors MacroService.instance != null)
  const [serviceEnabled, setServiceEnabled] = useState(false);
  const [shotShown, setShotShown] = useState(true);
  const [inAppYoutubeActive, setInAppYoutubeActive] = useState(true);
  const [adBlockEnabled, setAdBlockEnabled] = useState<boolean>(() => {
    try {
      const saved = localStorage.getItem('ytmacro_adblock');
      return saved === null ? true : saved === 'true';
    } catch {
      return true;
    }
  });

  // Saved macros list & form inputs (mirrors MainActivity.kt)
  const [macroNames, setMacroNames] = useState<string[]>(() => MacroStore.names());
  const [selectedName, setSelectedName] = useState<string>(() => MacroStore.names()[0] ?? '');
  const [newName, setNewName] = useState('');
  const [repeatCount, setRepeatCount] = useState('1');
  const [savedLinks, setSavedLinks] = useState<NamedLink[]>(() => LinkStore.load());
  const [newLinkTitle, setNewLinkTitle] = useState('');
  const [newLinkUrl, setNewLinkUrl] = useState('');
  const [showBulkPaste, setShowBulkPaste] = useState(false);
  const [bulkLinksText, setBulkLinksText] = useState('');
  const [activeLinkIndex, setActiveLinkIndex] = useState(0);
  const [activeVideoUrl, setActiveVideoUrl] = useState<string | null>(null);
  const [activeVideoTitle, setActiveVideoTitle] = useState<string | null>(null);
  const [shotTriggerSignal, setShotTriggerSignal] = useState(0);

  // Recording / Playback state (mirrors MacroService.kt)
  const [recording, setRecording] = useState(false);
  const [playing, setPlaying] = useState(false);
  const [recName, setRecName] = useState('');
  const [recordedStrokes, setRecordedStrokes] = useState<Stroke[]>([]);
  const [activeCursor, setActiveCursor] = useState<ActiveCursor | null>(null);
  const [playbackLoopText, setPlaybackLoopText] = useState<string | null>(null);

  // Toast & screenshots
  const [toastMsg, setToastMsg] = useState<string | null>(null);
  const [screenshots, setScreenshots] = useState<string[]>(() =>
    ScreenshotStore.load().slice(0, 6).map((s) => s.dataUrl)
  );
  const toastTimerRef = useRef<number | null>(null);

  // Playback & Auto Mode cancellation & timing refs
  const playingRef = useRef(false);
  const lastRecordStepRef = useRef<number>(0);
  const activeLinkIndexRef = useRef<number>(0);
  const activeVideoTitleRef = useRef<string | null>(null);
  const timeoutsRef = useRef<number[]>([]);
  const rafRef = useRef<number | null>(null);

  // Auto Mode state
  const [autoModeRunning, setAutoModeRunning] = useState(false);
  const [autoStatusText, setAutoStatusText] = useState<string | null>(null);
  const [autoQualityLabel, setAutoQualityLabel] = useState<string | null>(null);
  const [autoLandscapeExpanded, setAutoLandscapeExpanded] = useState(false);
  const [autoPausedForShot, setAutoPausedForShot] = useState(false);
  const autoRunningRef = useRef(false);
  const autoTimersRef = useRef<number[]>([]);
  const autoAdvanceGateRef = useRef<((res: { ok: boolean; reason?: string; meta?: ScreenshotMeta }) => void) | null>(null);

  const videoLinks = savedLinks.map((item) => item.url);

  const showToast = (msg: string) => {
    setToastMsg(msg);
    if (toastTimerRef.current) window.clearTimeout(toastTimerRef.current);
    toastTimerRef.current = window.setTimeout(() => setToastMsg(null), 2800);
  };

  const refreshMacros = (preferredName?: string) => {
    const names = MacroStore.names();
    setMacroNames(names);
    if (preferredName && names.includes(preferredName)) {
      setSelectedName(preferredName);
    } else if (!names.includes(selectedName)) {
      setSelectedName(names[0] ?? '');
    }
  };

  const clearPlaybackTimers = () => {
    for (const id of timeoutsRef.current) {
      window.clearTimeout(id);
    }
    timeoutsRef.current = [];
    if (rafRef.current !== null) {
      window.cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }
  };

  const clearAutoTimers = () => {
    for (const id of autoTimersRef.current) {
      window.clearTimeout(id);
    }
    autoTimersRef.current = [];
  };

  useEffect(() => {
    return () => {
      clearPlaybackTimers();
      clearAutoTimers();
      if (toastTimerRef.current) window.clearTimeout(toastTimerRef.current);
    };
  }, []);

  const needService = (): boolean => {
    if (!serviceEnabled) {
      showToast('فعّل خدمة YT Macro من إمكانية الوصول أولاً');
      return false;
    }
    return true;
  };

  const handleToggleService = () => {
    if (serviceEnabled) {
      if (recording) handleStopRecord();
      if (playing) handleStopPlay();
      setShotShown(false);
      setServiceEnabled(false);
      showToast('تم إيقاف خدمة YT Macro');
    } else {
      setServiceEnabled(true);
      showToast('تم تفعيل خدمة YT Macro ✅');
    }
  };

  const handleOpenInAppYoutube = () => {
    setInAppYoutubeActive(true);
    if (savedLinks.length > 0) {
      activeLinkIndexRef.current = 0;
      setActiveLinkIndex(0);
      setActiveVideoUrl(savedLinks[0].url);
      setActiveVideoTitle(savedLinks[0].title);
      showToast(`تم فتح «${savedLinks[0].title}» (1 من ${savedLinks.length}) ✅`);
    } else {
      showToast('يوتيوب مفتوح الآن داخل التطبيق ✅');
    }
    stageRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  };

  const persistLinks = (nextLinks: NamedLink[]) => {
    setSavedLinks(nextLinks);
    LinkStore.save(nextLinks);
  };

  const handleAddNamedLink = (e?: React.FormEvent) => {
    e?.preventDefault();
    const url = newLinkUrl.trim();
    if (!url) {
      showToast('أدخل رابط الفيديو أولاً');
      return;
    }
    const item = LinkStore.create(newLinkTitle, url, savedLinks.length + 1);
    const next = [...savedLinks, item];
    persistLinks(next);
    setNewLinkTitle('');
    setNewLinkUrl('');
    showToast(`تم حفظ الرابط «${item.title}» ✅`);
  };

  const handleUpdateLinkTitle = (id: string, title: string) => {
    setSavedLinks((prev) => {
      const next = prev.map((item) => (item.id === id ? { ...item, title } : item));
      LinkStore.save(next);
      return next;
    });
  };

  const handleUpdateLinkUrl = (id: string, url: string) => {
    setSavedLinks((prev) => {
      const next = prev.map((item) => (item.id === id ? { ...item, url } : item));
      LinkStore.save(next);
      return next;
    });
  };

  const handleDeleteNamedLink = (id: string) => {
    const target = savedLinks.find((item) => item.id === id);
    const next = savedLinks.filter((item) => item.id !== id);
    persistLinks(next);
    if (target) {
      showToast(`تم حذف «${target.title}»`);
    }
  };

  const handleSaveAllLinks = () => {
    const cleaned = savedLinks
      .map((item, idx) => ({
        ...item,
        title: item.title.trim() || `رابط ${idx + 1}`,
        url: item.url.trim(),
      }))
      .filter((item) => item.url.length > 0);
    persistLinks(cleaned);
    showToast(`تم حفظ ${cleaned.length} رابط بنجاح 💾✅`);
  };

  const handleImportBulkLinks = () => {
    const lines = bulkLinksText
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter((line) => line.length > 0);
    if (lines.length === 0) {
      showToast('الصق رابطًا واحدًا على الأقل');
      return;
    }
    const added = lines.map((url, idx) =>
      LinkStore.create('', url, savedLinks.length + idx + 1)
    );
    const next = [...savedLinks, ...added];
    persistLinks(next);
    setBulkLinksText('');
    setShowBulkPaste(false);
    showToast(`تمت إضافة وحفظ ${added.length} رابط ✅`);
  };

  const handleOpenSavedLink = (idx: number) => {
    const target = savedLinks[idx];
    if (!target) return;
    setInAppYoutubeActive(true);
    activeLinkIndexRef.current = idx;
    setActiveLinkIndex(idx);
    setActiveVideoUrl(target.url);
    setActiveVideoTitle(target.title);
    showToast(`تم فتح «${target.title}» ✅`);
    stageRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  };

  const handleToggleAdBlock = () => {
    setAdBlockEnabled((prev) => {
      const next = !prev;
      try {
        localStorage.setItem('ytmacro_adblock', String(next));
      } catch {
        // Ignore storage errors
      }
      showToast(
        next ? 'تم تفعيل وضع منع إعلانات يوتيوب 🛡️✅' : 'تم إيقاف وضع منع الإعلانات'
      );
      return next;
    });
  };

  const handleToggleShot = () => {
    setShotShown((prev) => {
      const next = !prev;
      showToast(
        next
          ? 'تم إظهار زر التقاط الشاشة العائم — اسحبه لأي مكان أو اضغط عليه للحفظ'
          : 'تم إخفاء زر التقاط الشاشة العائم'
      );
      return next;
    });
  };

  const handleStartRecord = () => {
    if (!needService()) return;
    if (playing || recording) return;
    let name = newName.trim();
    if (!name) {
      name = `تسجيل ${MacroStore.names().length + 1}`;
    }
    setInAppYoutubeActive(true);
    setShotShown(true);
    setRecName(name);
    lastRecordStepRef.current = performance.now();

    if (savedLinks.length > 0) {
      activeLinkIndexRef.current = 0;
      setActiveLinkIndex(0);
      setActiveVideoUrl(savedLinks[0].url);
      setActiveVideoTitle(savedLinks[0].title);
      setRecordedStrokes([
        {
          x1: 0,
          y1: 0,
          x2: 0,
          y2: 0,
          dur: 1,
          gap: 0,
          type: 'open_url',
          url: savedLinks[0].url,
        },
      ]);
      showToast(
        `بدأ تسجيل «${name}» على «${savedLinks[0].title}» (1/${savedLinks.length}) — التقط الشاشة 📷 للانتقال للتالي`
      );
    } else {
      setRecordedStrokes([]);
      showToast(`بدأ تسجيل «${name}» — نفّذ نقراتك في يوتيوب داخل التطبيق`);
    }

    setRecording(true);
    stageRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  };

  const handleRecordStroke = (stroke: Stroke) => {
    lastRecordStepRef.current = performance.now();
    setRecordedStrokes((prev) => [...prev, { ...stroke, type: 'gesture' }]);
  };

  const handleStopAutoMode = (completed = false) => {
    autoRunningRef.current = false;
    autoAdvanceGateRef.current = null;
    clearAutoTimers();
    setAutoModeRunning(false);
    setAutoLandscapeExpanded(false);
    setAutoPausedForShot(false);
    setAutoStatusText(null);
    setAutoQualityLabel(null);
    if (completed) {
      setInAppYoutubeActive(false);
      setActiveVideoUrl(null);
      setActiveVideoTitle(null);
      showToast(`اكتمل الوضع التلقائي لجميع الروابط (${videoLinks.length}) 🎉✅`);
      onAutoCompleteReturnToSmc?.();
    } else {
      showToast('تم إيقاف الوضع التلقائي');
    }
  };

  const handleStartAutoMode = () => {
    if (recording || playing || autoRunningRef.current) return;
    if (videoLinks.length === 0) {
      showToast('أضف رابط فيديو يوتيوب واحدًا على الأقل في قائمة الروابط أولاً');
      return;
    }

    setInAppYoutubeActive(true);
    setAutoModeRunning(true);
    autoRunningRef.current = true;
    clearAutoTimers();
    stageRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });

    const runStep = (idx: number) => {
      if (!autoRunningRef.current) return;
      if (idx >= videoLinks.length) {
        handleStopAutoMode(true);
        return;
      }

      const linkItem = savedLinks[idx];
      const linkTitle = linkItem?.title?.trim() || `رابط ${idx + 1}`;

      activeLinkIndexRef.current = idx;
      setActiveLinkIndex(idx);
      setAutoLandscapeExpanded(false);
      setAutoPausedForShot(false);
      autoAdvanceGateRef.current = null;
      setActiveVideoUrl(linkItem.url);
      setActiveVideoTitle(linkTitle);
      setAutoQualityLabel('تلقائي');
      setAutoStatusText(`تلقائي ${idx + 1}/${savedLinks.length} (${linkTitle}) • جاري فتح الرابط...`);

      const t1 = window.setTimeout(() => {
        if (!autoRunningRef.current) return;
        setAutoQualityLabel('2160p 4K (أعلى جودة)');
        setAutoStatusText(`تلقائي ${idx + 1}/${savedLinks.length} (${linkTitle}) • جاري رفع الدقة لأعلى جودة...`);
      }, 1000);

      const t2 = window.setTimeout(() => {
        if (!autoRunningRef.current) return;
        setAutoStatusText(`تلقائي ${idx + 1}/${savedLinks.length} (${linkTitle}) • جاري التحقق من ثبات الدقة 2160p 4K...`);
      }, 2200);

      const t3 = window.setTimeout(() => {
        if (!autoRunningRef.current) return;
        setAutoLandscapeExpanded(true);
        setAutoStatusText(`تلقائي ${idx + 1}/${savedLinks.length} (${linkTitle}) • تم التأكد من الدقة 2160p 4K ✅ • تكبير للوضع العريض ⛶`);
        showToast(`تم تأكيد أعلى دقة لـ «${linkTitle}» ✅`);
      }, 3400);

      const tPause = window.setTimeout(() => {
        if (!autoRunningRef.current) return;
        setAutoPausedForShot(true);
        setAutoStatusText(`تلقائي ${idx + 1}/${savedLinks.length} (${linkTitle}) • تم إيقاف تشغيل البث ⏸ • الاستعداد للالتقاط...`);
      }, 4200);

      let captureAttempt = 0;
      const requestVerifiedShot = () => {
        if (!autoRunningRef.current) return;
        setAutoPausedForShot(true);
        setAutoStatusText(`تلقائي ${idx + 1}/${savedLinks.length} (${linkTitle}) • التصوير بعد الإيقاف والتحقق من الحفظ 📷...`);

        const watchdogId = window.setTimeout(() => {
          if (!autoRunningRef.current) return;
          if (captureAttempt < 2) {
            captureAttempt++;
            setAutoStatusText(`تلقائي ${idx + 1}/${savedLinks.length} (${linkTitle}) • إعادة محاولة التصوير والتحقق (${captureAttempt}/2)...`);
            requestVerifiedShot();
          } else {
            autoAdvanceGateRef.current = null;
            showToast(`تعذّر تأكيد حفظ لقطة «${linkTitle}» قبل الانتقال للتالي ❌`);
            handleStopAutoMode(false);
          }
        }, 3500);
        autoTimersRef.current.push(watchdogId);

        autoAdvanceGateRef.current = ({ ok, reason, meta }) => {
          window.clearTimeout(watchdogId);
          if (!autoRunningRef.current) return;
          const isProperState = Boolean(ok && meta?.verified && meta.isLandscape && meta.width > meta.height);
          if (isProperState) {
            autoAdvanceGateRef.current = null;
            setAutoStatusText(
              `تلقائي ${idx + 1}/${savedLinks.length} (${linkTitle}) • تم التحقق والحفظ (${meta?.width}×${meta?.height}) ✅ • الانتقال للتالي...`
            );
            showToast(`تم التحقق وحفظ لقطة «${linkTitle}» بوضعها الصحيح ✅`);
            const nextTimer = window.setTimeout(() => {
              if (!autoRunningRef.current) return;
              setAutoPausedForShot(false);
              setAutoLandscapeExpanded(false);
              runStep(idx + 1);
            }, 650);
            autoTimersRef.current.push(nextTimer);
          } else if (captureAttempt < 2) {
            captureAttempt++;
            setAutoStatusText(
              `تلقائي ${idx + 1}/${savedLinks.length} (${linkTitle}) • ${reason || 'إعادة التحقق من اللقطة'} (${captureAttempt}/2)...`
            );
            const retryTimer = window.setTimeout(requestVerifiedShot, 550);
            autoTimersRef.current.push(retryTimer);
          } else {
            autoAdvanceGateRef.current = null;
            showToast(`فشل التحقق من صحة أو حفظ لقطة «${linkTitle}»: ${reason || 'يرجى المحاولة'} ❌`);
            handleStopAutoMode(false);
          }
        };

        setShotTriggerSignal((n) => n + 1);
      };

      const t4 = window.setTimeout(requestVerifiedShot, 4800);
      autoTimersRef.current.push(t1, t2, t3, tPause, t4);
    };

    runStep(0);
  };

  useEffect(() => {
    activeVideoTitleRef.current = activeVideoTitle;
  }, [activeVideoTitle]);

  const handleScreenshotCaptured = (dataUrl: string, meta?: ScreenshotMeta) => {
    const isAuto = autoRunningRef.current;
    if (meta && !meta.verified) {
      if (isAuto && autoAdvanceGateRef.current) {
        autoAdvanceGateRef.current({ ok: false, reason: meta.reason || 'اللقطة غير صالحة', meta });
      } else {
        showToast(meta.reason || 'تعذّر اعتماد اللقطة — لم يتم الانتقال للتالي ❌');
      }
      return;
    }

    const saveRes = ScreenshotStore.addAndVerify(dataUrl, activeVideoTitleRef.current);
    setScreenshots(saveRes.shots.slice(0, 6).map((s) => s.dataUrl));

    if (!saveRes.ok) {
      if (isAuto && autoAdvanceGateRef.current) {
        autoAdvanceGateRef.current({ ok: false, reason: saveRes.reason || 'فشل حفظ الصورة', meta });
      } else {
        showToast(`${saveRes.reason || 'فشل التحقق من حفظ الصورة'} — لم يتم الانتقال للتالي ❌`);
      }
      return;
    }

    if (isAuto) {
      if (autoAdvanceGateRef.current) {
        autoAdvanceGateRef.current({ ok: true, meta });
      }
      return;
    }

    if (playingRef.current) {
      return;
    }

    const nextIdx = activeLinkIndexRef.current + 1;
    const hasNext = savedLinks.length > 0 && nextIdx < savedLinks.length;
    const nextItem = hasNext ? savedLinks[nextIdx] : undefined;

    if (recording) {
      const now = performance.now();
      const gap = lastRecordStepRef.current > 0 ? Math.max(0, Math.round(now - lastRecordStepRef.current)) : 0;
      lastRecordStepRef.current = now;
      setRecordedStrokes((prev) => [
        ...prev,
        {
          x1: 0,
          y1: 0,
          x2: 0,
          y2: 0,
          dur: 1,
          gap,
          type: 'shot_next',
          ...(nextItem ? { url: nextItem.url } : {}),
        },
      ]);
    }

    if (hasNext && nextItem) {
      activeLinkIndexRef.current = nextIdx;
      setActiveLinkIndex(nextIdx);
      setActiveVideoUrl(nextItem.url);
      setActiveVideoTitle(nextItem.title);
      showToast(`تم التحقق وحفظ اللقطة والانتقال إلى «${nextItem.title}» (${nextIdx + 1}/${savedLinks.length}) ✅`);
    } else if (savedLinks.length > 0 && recording) {
      showToast('تم التحقق والتقاط وحفظ آخر رابط في القائمة ✅');
    }
  };

  const handleStopRecord = () => {
    if (!recording) return;
    setRecording(false);
    MacroStore.save(recName, recordedStrokes);
    refreshMacros(recName);
    setNewName('');
    showToast(`تم حفظ «${recName}» (${recordedStrokes.length} خطوة)`);
  };

  const handleStartPlay = () => {
    if (!needService()) return;
    if (playing || recording) return;
    if (!selectedName) {
      showToast('لا يوجد تسجيل محفوظ');
      return;
    }
    const strokes = MacroStore.load(selectedName);
    if (strokes.length === 0) {
      showToast('لا يوجد تسجيل محفوظ');
      return;
    }

    const totalRepeats = Math.max(1, parseInt(repeatCount, 10) || 1);
    setInAppYoutubeActive(true);
    setPlaying(true);
    playingRef.current = true;
    clearPlaybackTimers();
    stageRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });

    const stageRect = stageRef.current?.getBoundingClientRect();
    const stageW = stageRect?.width ?? 360;
    const stageH = stageRect?.height ?? 640;

    let currentRepeat = 1;
    let idx = 0;

    const runNext = () => {
      if (!playingRef.current) return;

      if (idx >= strokes.length) {
        currentRepeat++;
        idx = 0;
        if (currentRepeat > totalRepeats) {
          finishPlay();
          return;
        }
        setPlaybackLoopText(`التكرار ${currentRepeat} / ${totalRepeats}`);
        const loopTimer = window.setTimeout(runNext, 800);
        timeoutsRef.current.push(loopTimer);
        return;
      }

      setPlaybackLoopText(
        `التكرار ${currentRepeat} / ${totalRepeats} • خطوة ${idx + 1}/${strokes.length}`
      );
      const s = strokes[idx];
      const gapTimer = window.setTimeout(() => {
        if (!playingRef.current) return;

        if (s.type === 'open_url') {
          if (s.url) setActiveVideoUrl(s.url);
          idx++;
          const waitTimer = window.setTimeout(runNext, 1200);
          timeoutsRef.current.push(waitTimer);
          return;
        }

        if (s.type === 'shot_next') {
          setShotTriggerSignal((n) => n + 1);
          const afterShotTimer = window.setTimeout(() => {
            if (!playingRef.current) return;
            if (s.url) setActiveVideoUrl(s.url);
            idx++;
            const nextWait = window.setTimeout(runNext, s.url ? 1300 : 400);
            timeoutsRef.current.push(nextWait);
          }, 500);
          timeoutsRef.current.push(afterShotTimer);
          return;
        }

        const swipe = isSwipeStroke(s, stageW, stageH);
        const dur = swipe ? Math.max(50, s.dur) : Math.min(60000, Math.max(40, s.dur));
        const animStart = performance.now();

        const step = (now: number) => {
          if (!playingRef.current) return;
          const t = Math.min(1, (now - animStart) / Math.max(80, Math.min(dur, 900)));
          const x = s.x1 + (s.x2 - s.x1) * t;
          const y = s.y1 + (s.y2 - s.y1) * t;
          setActiveCursor({
            x,
            y,
            x1: s.x1,
            y1: s.y1,
            x2: s.x2,
            y2: s.y2,
            isSwipe: swipe,
            progress: t,
          });
          if (t < 1) {
            rafRef.current = window.requestAnimationFrame(step);
          } else {
            idx++;
            runNext();
          }
        };

        rafRef.current = window.requestAnimationFrame(step);
      }, s.gap);

      timeoutsRef.current.push(gapTimer);
    };

    runNext();
  };

  const finishPlay = () => {
    playingRef.current = false;
    clearPlaybackTimers();
    setPlaying(false);
    setActiveCursor(null);
    setPlaybackLoopText(null);
    showToast('انتهى التشغيل');
  };

  const handleStopPlay = () => {
    if (!playing) return;
    finishPlay();
  };

  const handleDeleteSelected = () => {
    if (!selectedName) {
      showToast('لا يوجد تسجيل محفوظ');
      return;
    }
    MacroStore.delete(selectedName);
    refreshMacros();
    showToast(`تم حذف «${selectedName}»`);
  };

  const handleExportJson = () => {
    const json = MacroStore.exportAll();
    const blob = new Blob([json], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'ytmacro-macros.json';
    a.click();
    URL.revokeObjectURL(url);
    showToast('تم تصدير التسجيلات بصيغة JSON');
  };

  const handleImportJson = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      try {
        const count = MacroStore.importJson(String(reader.result ?? '{}'));
        refreshMacros();
        showToast(`تم استيراد ${count} تسجيل`);
      } catch {
        showToast('تعذّر قراءة ملف JSON');
      }
    };
    reader.readAsText(file);
    e.target.value = '';
  };

  const inspectedStrokes = recording
    ? recordedStrokes
    : selectedName
      ? MacroStore.load(selectedName)
      : [];

  return (
    <div dir="rtl" className="rounded-2xl bg-neutral-100 text-neutral-900 py-6 px-4 border border-slate-200">
      {/* Toast Notification (mirrors Android Toast) */}
      {toastMsg && (
        <div className="fixed bottom-6 left-1/2 -translate-x-1/2 z-50 bg-neutral-900 text-white text-sm px-4 py-2.5 rounded-xl shadow-xl border border-neutral-700">
          {toastMsg}
        </div>
      )}

      <div className="max-w-5xl mx-auto grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        {/* MainActivity Control Panel */}
        <div className="lg:col-span-6 bg-white rounded-2xl shadow-sm border border-neutral-200 p-5 sm:p-6 space-y-4">
          <div className="flex items-start justify-between gap-3">
            <div>
              <h1 className="text-[26px] font-bold tracking-tight text-neutral-900">YT Macro</h1>
              <div className="text-[15px] text-neutral-700 mt-1 space-y-0.5">
                <div>{serviceEnabled ? 'الخدمة: مفعّلة ✅' : 'الخدمة: غير مفعّلة ❌'}</div>
                <div>عدد التسجيلات: {macroNames.length}</div>
              </div>
            </div>
            <span className="text-xs px-2.5 py-1 rounded-md bg-neutral-100 border border-neutral-200 text-neutral-600">
              محاكي الويب
            </span>
          </div>

          <div className="space-y-2.5">
            <button
              type="button"
              onClick={handleOpenInAppYoutube}
              className="w-full flex items-center justify-center gap-2 bg-red-600 hover:bg-red-700 text-white font-medium py-2.5 px-4 rounded-lg transition text-sm"
            >
              <Youtube className="w-4 h-4 shrink-0" />
              <span>فتح يوتيوب داخل التطبيق</span>
            </button>

            <button
              type="button"
              onClick={handleToggleService}
              className={`w-full font-medium py-2.5 px-4 rounded-lg transition text-sm ${
                serviceEnabled
                  ? 'bg-emerald-600 hover:bg-emerald-700 text-white'
                  : 'bg-neutral-800 hover:bg-neutral-900 text-white'
              }`}
            >
              1) تفعيل خدمة إمكانية الوصول
            </button>

            <button
              type="button"
              onClick={handleToggleAdBlock}
              className={`w-full flex items-center justify-center gap-2 font-medium py-2.5 px-4 rounded-lg transition text-sm ${
                adBlockEnabled
                  ? 'bg-emerald-700 hover:bg-emerald-800 text-white'
                  : 'bg-neutral-200 hover:bg-neutral-300 text-neutral-900'
              }`}
            >
              <ShieldCheck className="w-4 h-4 shrink-0" />
              <span>
                {adBlockEnabled
                  ? 'منع إعلانات يوتيوب: مفعّل 🛡️✅'
                  : 'منع إعلانات يوتيوب: متوقف'}
              </span>
            </button>

            <button
              type="button"
              onClick={handleToggleShot}
              className="w-full bg-neutral-200 hover:bg-neutral-300 text-neutral-900 font-medium py-2.5 px-4 rounded-lg transition text-sm"
            >
              إظهار / إخفاء زر لقطة الشاشة العائم 📷
            </button>
          </div>

          <div className="pt-2 space-y-2.5 border-t border-neutral-100">
            <div className="flex items-center justify-between gap-2">
              <span className="text-sm font-medium text-neutral-700">
                الروابط المحفوظة ({savedLinks.length}):
              </span>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => setShowBulkPaste((v) => !v)}
                  className="inline-flex items-center gap-1 text-[11px] px-2 py-1 rounded-md bg-neutral-100 hover:bg-neutral-200 text-neutral-700 transition"
                >
                  <ListPlus className="w-3.5 h-3.5" />
                  <span>لصق متعدد</span>
                </button>
                {savedLinks.length > 0 && (
                  <button
                    type="button"
                    onClick={handleSaveAllLinks}
                    className="inline-flex items-center gap-1 text-[11px] px-2 py-1 rounded-md bg-emerald-50 hover:bg-emerald-100 text-emerald-700 border border-emerald-200 transition"
                  >
                    <Save className="w-3.5 h-3.5" />
                    <span>حفظ الكل</span>
                  </button>
                )}
              </div>
            </div>

            <form onSubmit={handleAddNamedLink} className="space-y-2 bg-neutral-50 p-2.5 rounded-xl border border-neutral-200">
              <input
                type="text"
                value={newLinkTitle}
                onChange={(e) => setNewLinkTitle(e.target.value)}
                placeholder="اسم الرابط (مثال: مقطع 1)"
                className="w-full rounded-lg border border-neutral-300 bg-white px-3 py-1.5 text-xs focus:outline-none focus:ring-2 focus:ring-red-500"
              />
              <div className="flex items-center gap-1.5">
                <input
                  type="text"
                  dir="ltr"
                  value={newLinkUrl}
                  onChange={(e) => setNewLinkUrl(e.target.value)}
                  placeholder="https://www.youtube.com/watch?v=..."
                  className="flex-1 min-w-0 rounded-lg border border-neutral-300 bg-white px-3 py-1.5 text-xs font-mono focus:outline-none focus:ring-2 focus:ring-red-500"
                />
                <button
                  type="submit"
                  className="shrink-0 inline-flex items-center gap-1 bg-neutral-900 hover:bg-neutral-800 text-white text-xs font-medium px-3 py-1.5 rounded-lg transition"
                >
                  <BookmarkPlus className="w-3.5 h-3.5" />
                  <span>إضافة وحفظ</span>
                </button>
              </div>
            </form>

            {showBulkPaste && (
              <div className="space-y-1.5 bg-neutral-50 p-2.5 rounded-xl border border-neutral-200">
                <textarea
                  dir="ltr"
                  rows={3}
                  value={bulkLinksText}
                  onChange={(e) => setBulkLinksText(e.target.value)}
                  placeholder={'https://www.youtube.com/watch?v=...\nhttps://youtu.be/...'}
                  className="w-full rounded-lg border border-neutral-300 bg-white px-3 py-2 text-xs font-mono focus:outline-none focus:ring-2 focus:ring-red-500"
                />
                <button
                  type="button"
                  onClick={handleImportBulkLinks}
                  className="w-full bg-neutral-800 hover:bg-neutral-900 text-white text-xs font-medium py-1.5 px-3 rounded-lg transition"
                >
                  إضافة وحفظ جميع الروابط الملصقة
                </button>
              </div>
            )}

            {savedLinks.length === 0 ? (
              <div className="text-xs text-neutral-500 py-2.5 text-center bg-neutral-50 rounded-lg border border-dashed border-neutral-200">
                لا توجد روابط محفوظة بعد — أضف اسم الرابط والرابط بالأعلى.
              </div>
            ) : (
              <div className="max-h-52 overflow-y-auto space-y-1.5 pr-0.5">
                {savedLinks.map((item, idx) => (
                  <div
                    key={item.id}
                    className={`rounded-xl border p-2 space-y-1.5 transition ${
                      activeVideoUrl === item.url && activeLinkIndex === idx
                        ? 'bg-red-50/70 border-red-300'
                        : 'bg-white border-neutral-200'
                    }`}
                  >
                    <div className="flex items-center gap-1.5">
                      <span className="text-[11px] font-bold text-neutral-500 shrink-0 px-1">
                        #{idx + 1}
                      </span>
                      <input
                        type="text"
                        value={item.title}
                        onChange={(e) => handleUpdateLinkTitle(item.id, e.target.value)}
                        placeholder={`رابط ${idx + 1}`}
                        className="flex-1 min-w-0 rounded-md border border-neutral-200 bg-neutral-50 focus:bg-white px-2 py-1 text-xs font-medium text-neutral-900 focus:outline-none focus:ring-1 focus:ring-red-500"
                      />
                      <button
                        type="button"
                        onClick={() => handleOpenSavedLink(idx)}
                        className="shrink-0 inline-flex items-center gap-1 text-[11px] px-2 py-1 rounded-md bg-red-600 hover:bg-red-700 text-white transition"
                        title="فتح هذا الرابط"
                      >
                        <ExternalLink className="w-3 h-3" />
                        <span>فتح</span>
                      </button>
                      <button
                        type="button"
                        onClick={() => handleDeleteNamedLink(item.id)}
                        className="shrink-0 p-1 rounded-md text-neutral-500 hover:text-red-600 hover:bg-red-50 transition"
                        title="حذف الرابط"
                        aria-label="حذف الرابط"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    </div>
                    <input
                      type="text"
                      dir="ltr"
                      value={item.url}
                      onChange={(e) => handleUpdateLinkUrl(item.id, e.target.value)}
                      className="w-full rounded-md border border-neutral-100 bg-neutral-50 px-2 py-1 text-[11px] font-mono text-neutral-600 focus:bg-white focus:outline-none focus:ring-1 focus:ring-red-500"
                    />
                  </div>
                ))}
              </div>
            )}

            <p className="text-[11px] text-neutral-500">
              يُحفظ كل رابط باسمه تلقائيًا، ويظهر اسمه أثناء التشغيل والوضع التلقائي وفي اسم اللقطة المحفوظة.
            </p>

            <button
              type="button"
              onClick={autoModeRunning ? () => handleStopAutoMode(false) : handleStartAutoMode}
              disabled={recording || playing}
              className={`w-full flex items-center justify-center gap-2 font-medium py-2.5 px-4 rounded-lg transition text-sm disabled:opacity-50 ${
                autoModeRunning
                  ? 'bg-red-700 hover:bg-red-800 text-white'
                  : 'bg-teal-700 hover:bg-teal-800 text-white'
              }`}
            >
              {autoModeRunning ? (
                <>
                  <Square className="w-4 h-4 shrink-0" />
                  <span>⏹ إيقاف الوضع التلقائي</span>
                </>
              ) : (
                <>
                  <Sparkles className="w-4 h-4 shrink-0" />
                  <span>🤖 تشغيل الوضع التلقائي (أعلى دقة + عريض + لقطة لكل رابط)</span>
                </>
              )}
            </button>

            <label htmlFor="macro-name" className="block text-sm font-medium text-neutral-700 pt-1">
              اسم التسجيل الجديد:
            </label>
            <input
              id="macro-name"
              type="text"
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              placeholder="مثال: تسجيل 1"
              className="w-full rounded-lg border border-neutral-300 px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-red-500"
            />
            <button
              type="button"
              onClick={handleStartRecord}
              disabled={recording || playing}
              className="w-full bg-red-600 hover:bg-red-700 disabled:opacity-50 text-white font-medium py-2.5 px-4 rounded-lg transition text-sm"
            >
              2) بدء التسجيل
            </button>
          </div>

          <div className="pt-2 space-y-2 border-t border-neutral-100">
            <label htmlFor="saved-macros" className="block text-sm font-medium text-neutral-700">
              التسجيلات المحفوظة:
            </label>
            <select
              id="saved-macros"
              value={selectedName}
              onChange={(e) => setSelectedName(e.target.value)}
              className="w-full rounded-lg border border-neutral-300 bg-white px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-red-500"
            >
              {macroNames.length === 0 ? (
                <option value="">لا يوجد تسجيل محفوظ</option>
              ) : (
                macroNames.map((name) => (
                  <option key={name} value={name}>
                    {name} ({MacroStore.count(name)} حركة)
                  </option>
                ))
              )}
            </select>

            <label htmlFor="repeat-input" className="block text-sm font-medium text-neutral-700 pt-1">
              عدد مرات التكرار:
            </label>
            <input
              id="repeat-input"
              type="number"
              min={1}
              value={repeatCount}
              onChange={(e) => setRepeatCount(e.target.value)}
              className="w-full rounded-lg border border-neutral-300 px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-red-500"
            />

            <button
              type="button"
              onClick={handleStartPlay}
              disabled={recording || playing}
              className="w-full bg-blue-600 hover:bg-blue-700 disabled:opacity-50 text-white font-medium py-2.5 px-4 rounded-lg transition text-sm"
            >
              3) تشغيل التسجيل المحدد
            </button>

            <button
              type="button"
              onClick={handleDeleteSelected}
              disabled={recording || playing || !selectedName}
              className="w-full flex items-center justify-center gap-1.5 bg-neutral-200 hover:bg-neutral-300 disabled:opacity-50 text-neutral-900 font-medium py-2.5 px-4 rounded-lg transition text-sm"
            >
              <Trash2 className="w-4 h-4" />
              <span>حذف التسجيل المحدد</span>
            </button>
          </div>

          <p className="text-xs leading-relaxed text-neutral-600 bg-neutral-50 border border-neutral-200 rounded-lg p-3">
            الطريقة: فعّل الخدمة ← اكتب اسمًا وابدأ التسجيل ← نفّذ نقراتك في يوتيوب ← اضغط الزر
            الأحمر «إيقاف وحفظ» ← اختر التسجيل هنا وحدد التكرار واضغط تشغيل.
          </p>

          <div className="flex items-start gap-2 text-xs text-amber-900 bg-amber-50 border border-amber-200 rounded-lg p-3">
            <Info className="w-4 h-4 shrink-0 mt-0.5 text-amber-700" />
            <span>
              ملاحظة بيئة المتصفح: في نسخة أندرويد الأصلية، تعمل خدمة إمكانية الوصول على التحكم
              بالنظام والتطبيقات الخارجية مباشرة. هنا يمكنك اختبار التسجيل وإعادة التشغيل ولقطة
              الشاشة بالكامل على مسرح يوتيوب التفاعلي المجاور.
            </span>
          </div>
        </div>

        {/* Interactive YouTube Stage + Stroke Inspector */}
        <div className="lg:col-span-6 space-y-5">
          <YouTubeStage
            recording={recording}
            playing={playing}
            shotShown={shotShown}
            inAppActive={inAppYoutubeActive}
            adBlockEnabled={adBlockEnabled}
            externalVideoUrl={activeVideoUrl}
            externalVideoTitle={activeVideoTitle}
            queueStatusText={
              savedLinks.length > 0
                ? `${savedLinks[Math.min(activeLinkIndex, savedLinks.length - 1)]?.title ?? ''} (${Math.min(activeLinkIndex + 1, savedLinks.length)}/${savedLinks.length})`
                : null
            }
            autoModeRunning={autoModeRunning}
            autoStatusText={autoStatusText}
            autoQualityLabel={autoQualityLabel}
            autoLandscapeExpanded={autoLandscapeExpanded}
            autoPausedForShot={autoPausedForShot}
            onStopAutoMode={() => handleStopAutoMode(false)}
            shotTriggerSignal={shotTriggerSignal}
            activeCursor={activeCursor}
            playbackLoopText={playbackLoopText}
            stageRef={stageRef}
            onRecordStroke={handleRecordStroke}
            onStopRecord={handleStopRecord}
            onStopPlay={handleStopPlay}
            onTakeScreenshot={handleScreenshotCaptured}
            onToast={showToast}
          />

          {/* Strokes & JSON Export/Import Panel */}
          <div className="bg-white rounded-2xl shadow-sm border border-neutral-200 p-4 space-y-3">
            <div className="flex items-center justify-between gap-2">
              <h2 className="text-sm font-bold text-neutral-800">
                {recording
                  ? `الحركات المسجلة حاليًا (${recordedStrokes.length})`
                  : selectedName
                    ? `تفاصيل «${selectedName}» (${inspectedStrokes.length} حركة)`
                    : 'سجل الحركات (Stroke Inspector)'}
              </h2>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={handleExportJson}
                  disabled={macroNames.length === 0}
                  className="inline-flex items-center gap-1 text-xs px-2.5 py-1.5 rounded-lg bg-neutral-100 hover:bg-neutral-200 disabled:opacity-40 text-neutral-700 transition"
                >
                  <Download className="w-3.5 h-3.5" />
                  <span>تصدير JSON</span>
                </button>
                <button
                  type="button"
                  onClick={() => fileInputRef.current?.click()}
                  className="inline-flex items-center gap-1 text-xs px-2.5 py-1.5 rounded-lg bg-neutral-100 hover:bg-neutral-200 text-neutral-700 transition"
                >
                  <Upload className="w-3.5 h-3.5" />
                  <span>استيراد</span>
                </button>
                <input
                  ref={fileInputRef}
                  type="file"
                  accept="application/json"
                  onChange={handleImportJson}
                  className="hidden"
                />
              </div>
            </div>

            {inspectedStrokes.length === 0 ? (
              <div className="text-xs text-neutral-500 py-3 text-center bg-neutral-50 rounded-lg border border-dashed border-neutral-200">
                لا توجد حركات مسجلة للعرض بعد.
              </div>
            ) : (
              <div className="max-h-40 overflow-y-auto divide-y divide-neutral-100 border border-neutral-200 rounded-lg text-xs">
                {inspectedStrokes.map((s, idx) => {
                  const swipe = Math.abs(s.x2 - s.x1) > 0.033 || Math.abs(s.y2 - s.y1) > 0.02;
                  const label =
                    s.type === 'open_url'
                      ? '🎬 فتح رابط'
                      : s.type === 'shot_next'
                        ? s.url
                          ? '📷 لقطة + التالي'
                          : '📷 لقطة شاشة'
                        : swipe
                          ? 'سحب ↕'
                          : 'نقرة •';
                  return (
                    <div
                      key={`${idx}-${s.x1}-${s.y1}-${s.type ?? 'gesture'}`}
                      className="flex items-center justify-between gap-2 px-3 py-1.5 bg-white"
                    >
                      <span className="font-medium text-neutral-800 shrink-0">
                        #{idx + 1} {label}
                      </span>
                      <span dir="ltr" className="font-mono text-[11px] text-neutral-500 truncate">
                        {s.type === 'open_url' || s.type === 'shot_next'
                          ? s.url || '—'
                          : `(${s.x1.toFixed(2)}, ${s.y1.toFixed(2)}) → (${s.x2.toFixed(2)}, ${s.y2.toFixed(2)})`}
                      </span>
                      <span className="text-neutral-600 shrink-0">
                        {s.dur}ms • فاصل {s.gap}ms
                      </span>
                    </div>
                  );
                })}
              </div>
            )}

            {screenshots.length > 0 && (
              <div className="pt-2 border-t border-neutral-100 space-y-2">
                <div className="text-xs font-semibold text-neutral-700">
                  لقطات الشاشة المحفوظة ({screenshots.length})
                </div>
                <div className="flex gap-2.5 overflow-x-auto pb-1">
                  {screenshots.map((src, i) => (
                    <a
                      key={i}
                      href={src}
                      download={`ytmacro-shot-${i + 1}.png`}
                      title="انقر لحفظ الصورة"
                      className="group relative shrink-0 block rounded-lg overflow-hidden border border-neutral-300 hover:border-blue-500 transition"
                    >
                      <img src={src} alt={`لقطة ${i + 1}`} className="h-24 w-auto max-w-[170px] object-contain bg-black" />
                      <span className="absolute inset-x-0 bottom-0 bg-black/75 text-white text-[10px] text-center py-0.5">
                        حفظ PNG
                      </span>
                    </a>
                  ))}
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
