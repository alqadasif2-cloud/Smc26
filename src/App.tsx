import { useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertTriangle,
  Bell,
  BellRing,
  Brain,
  CheckCircle2,
  Cloud,
  Copy,
  Download,
  FileCode2,
  FileText,
  FolderArchive,
  Layers,
  Pause,
  Play,
  Plus,
  RefreshCw,
  RotateCcw,
  Save,
  Send,
  Sparkles,
  Square,
  Terminal,
  Trash2,
  Wifi,
  Youtube,
  Zap,
} from 'lucide-react';
import { doc, getDocFromServer } from 'firebase/firestore';
import {
  db,
  DEFAULT_PAIR_CODE,
  FIREBASE_META,
  pairCodeToRoomId,
  publishRoomAnswer,
  publishRoomResp,
  sendRoomCommand,
  subscribeRoomItem,
  subscribeRoomState,
  type RoomState,
} from './firebase';
import {
  downloadMainActivityKt,
  downloadPythonScript,
  downloadAndroidGitHubZip,
  downloadTextAsset,
  EXPORT_PREVIEWS,
} from './utils/exportStudio';

import LiveCandleChart, {
  type ActiveChartIndicator,
  type AlertEntry,
  type ChartPayload,
  type Mt5IndicatorMeta,
  type WatchPlanItem,
  type WatchStatePayload,
} from './components/LiveCandleChart';
import YtMacroSection from './components/YtMacroSection';
import MergeShareSection from './components/MergeShareSection';

type WorkspaceTab = 'control' | 'chart' | 'files' | 'answer' | 'alerts' | 'export' | 'ytmacro' | 'merge_share';

const WATCH_MODE_OPTIONS = [
  { key: 'ai', label: '🧠 ذكاء اصطناعي (الأدق — يفهم أي صياغة)' },
  { key: 'auto', label: '⚡ تلقائي (قواعد محلية سريعة)' },
  { key: 'price_only', label: '🎯 بدون شروط (عند ملامسة السعر فقط)' },
] as const;

const DEFAULT_WATCH_STATE: WatchStatePayload = {
  running: false,
  status: '⏹ المراقب متوقف',
  next_ts: 0,
  active_count: 0,
  watch_tg: true,
  ai_ready: false,
  plans: [],
  last_msg: '',
};

const TF_LIST = ['M1', 'M5', 'M15', 'M30', 'H1', 'H4', 'D1'] as const;
const DEFAULT_PROVIDERS = ['Gemini', 'Claude (عبر API)', 'Claude Code (مباشر بدون API)'];
const DEFAULT_GEM_MODELS = ['gemini-flash-latest', 'gemini-pro-latest', 'gemini-2.5-flash', 'gemini-2.5-pro', 'gemini-2.0-flash'];
const DEFAULT_CLAUDE_MODELS = ['claude-sonnet-5-5', 'claude-opus-5-5', 'claude-haiku-5-5', 'claude-sonnet-4-5'];
const DEFAULT_TG_MODES = ['يدوي', 'تلقائي'];
const INDICATOR_COLORS = ['#F59E0B', '#38BDF8', '#A855F7', '#EC4899', '#22C55E', '#FB7185', '#14B8A6', '#EAB308'];
const DEFAULT_MT5_INDICATORS: Mt5IndicatorMeta[] = [
  { id: 'EMA_20', name: 'EMA (20)', mt5_path: 'Examples\\Moving Average', category: 'overlay', source: 'builtin' },
  { id: 'EMA_50', name: 'EMA (50)', mt5_path: 'Examples\\Moving Average', category: 'overlay', source: 'builtin' },
  { id: 'EMA_200', name: 'EMA (200)', mt5_path: 'Examples\\Moving Average', category: 'overlay', source: 'builtin' },
  { id: 'SMA_20', name: 'SMA (20)', mt5_path: 'Examples\\Moving Average', category: 'overlay', source: 'builtin' },
  { id: 'BB_20', name: 'Bollinger Bands (20, 2)', mt5_path: 'Examples\\BB', category: 'overlay', source: 'builtin' },
  { id: 'VWAP_50', name: 'VWAP (50)', mt5_path: '', category: 'overlay', source: 'builtin' },
  { id: 'SAR', name: 'Parabolic SAR', mt5_path: 'Examples\\ParabolicSAR', category: 'overlay', source: 'builtin' },
  { id: 'RSI_14', name: 'RSI (14)', mt5_path: 'Examples\\RSI', category: 'sub', source: 'builtin' },
  { id: 'MACD', name: 'MACD (12, 26, 9)', mt5_path: 'Examples\\MACD', category: 'sub', source: 'builtin' },
  { id: 'ADX_14', name: 'ADX (14)', mt5_path: 'Examples\\ADX', category: 'sub', source: 'builtin' },
  { id: 'ATR_14', name: 'ATR (14)', mt5_path: 'Examples\\ATR', category: 'sub', source: 'builtin' },
  { id: 'STOCH_14', name: 'Stochastic (14, 3, 3)', mt5_path: 'Examples\\Stochastic', category: 'sub', source: 'builtin' },
];
const COPY_BLOCK_PRESET = 'اجعل النتيجة النهائية وتفاصيل الصفقة داخل تعليمة (Code Block) واضحة وجاهزة للنسخ بضغطة واحدة.';

interface ListsPayload {
  symbols?: string[];
  providers?: string[];
  gem_models?: string[];
  claude_models?: string[];
  tg_modes?: string[];
  presets?: string[];
  mt5_indicators?: Mt5IndicatorMeta[];
  active_indicators?: ActiveChartIndicator[];
  alerts?: AlertEntry[];
  watch_state?: WatchStatePayload;
}

type SettingsSnapshot = {
  symbol: string;
  tfs: Record<string, boolean>;
  chain: boolean;
  provider: string;
  gem_model: string;
  claude_model: string;
  tg_mode: string;
};

export default function App() {
  const [activeTab, setActiveTab] = useState<WorkspaceTab>('control');
  const roomId = useMemo(() => pairCodeToRoomId(DEFAULT_PAIR_CODE), []);

  const [roomState, setRoomState] = useState<RoomState | null>(null);
  const [dataItem, setDataItem] = useState<{ name: string; text: string; ver: number }>({ name: 'SMC_data.txt', text: '', ver: 0 });
  const [fileItem, setFileItem] = useState<{ name: string; text: string; ver: number }>({ name: 'SMC_request.txt', text: '', ver: 0 });
  const [answerItem, setAnswerItem] = useState<{ name: string; text: string; ver: number }>({ name: 'SMC_answer.txt', text: '', ver: 0 });
  const [promptDraft, setPromptDraft] = useState<string>('');
  const [lists, setLists] = useState<ListsPayload>({});
  const [selectedPreset, setSelectedPreset] = useState<string>('');

  const [symbol, setSymbol] = useState<string>('XAUUSD');
  const [tfs, setTfs] = useState<Record<string, boolean>>({
    M1: true, M5: true, M15: true, M30: true, H1: true, H4: true, D1: false,
  });
  const [chain, setChain] = useState<boolean>(false);
  const [provider, setProvider] = useState<string>('Gemini');
  const [gemModel, setGemModel] = useState<string>('gemini-flash-latest');
  const [claudeModel, setClaudeModel] = useState<string>('claude-sonnet-5-5');
  const [tgMode, setTgMode] = useState<string>('يدوي');

  const [toastMsg, setToastMsg] = useState<string>('');
  const [errorMsg, setErrorMsg] = useState<string>('');
  const [isExportingZip, setIsExportingZip] = useState<boolean>(false);
  const [workflowRunning, setWorkflowRunning] = useState<boolean>(false);
  const [makeFileLoading, setMakeFileLoading] = useState<boolean>(false);
  const [internalGeminiLoading, setInternalGeminiLoading] = useState<boolean>(false);
  const [internalGeminiLabel, setInternalGeminiLabel] = useState<string>('');
  const [chartActive, setChartActive] = useState<boolean>(false);
  const [chartTf, setChartTf] = useState<string>('M15');
  const [chartPayload, setChartPayload] = useState<ChartPayload | null>(null);
  const [chartCountdown, setChartCountdown] = useState<number>(60);
  const [activeIndicators, setActiveIndicators] = useState<ActiveChartIndicator[]>([]);
  const [uploadingIndicator, setUploadingIndicator] = useState<boolean>(false);
  const [alertsList, setAlertsList] = useState<AlertEntry[]>([]);
  const [watchState, setWatchState] = useState<WatchStatePayload>(DEFAULT_WATCH_STATE);
  const [watchPanelOpen, setWatchPanelOpen] = useState<boolean>(false);
  const [watchInputText, setWatchInputText] = useState<string>('');
  const [watchSymbolInput, setWatchSymbolInput] = useState<string>('XAUUSD');
  const [watchMode, setWatchMode] = useState<string>('ai');
  const [watchAdding, setWatchAdding] = useState<boolean>(false);
  const [condPlanId, setCondPlanId] = useState<string | null>(null);
  const [condText, setCondText] = useState<string>('');
  const [condReplace, setCondReplace] = useState<boolean>(false);
  const [nowSec, setNowSec] = useState<number>(() => Math.floor(Date.now() / 1000));

  const chartSyncLockUntilRef = useRef<number>(0);
  const settingsSyncLockUntilRef = useRef<number>(0);
  const indSyncLockUntilRef = useRef<number>(0);
  const alertsInitializedRef = useRef<boolean>(false);
  const lastTopAlertSigRef = useRef<string>('');
  const pendingSettingsRef = useRef<SettingsSnapshot | null>(null);
  const settingsTimerRef = useRef<number | null>(null);
  const roomStateRef = useRef<RoomState | null>(null);
  const lastRespRef = useRef<{ id: string; ok: boolean; error: string; name: string; file_ver: number } | null>(null);

  const fileItemRef = useRef(fileItem);
  const dataItemRef = useRef(dataItem);
  const promptDraftRef = useRef(promptDraft);
  const symbolRef = useRef(symbol);
  const handledRemoteGeminiCmdRef = useRef<string | null>(null);

  useEffect(() => {
    fileItemRef.current = fileItem;
  }, [fileItem]);
  useEffect(() => {
    dataItemRef.current = dataItem;
  }, [dataItem]);
  useEffect(() => {
    promptDraftRef.current = promptDraft;
  }, [promptDraft]);
  useEffect(() => {
    symbolRef.current = symbol;
  }, [symbol]);

  useEffect(() => {
    roomStateRef.current = roomState;
  }, [roomState]);

  const showToast = (msg: string) => {
    setToastMsg(msg);
    setTimeout(() => setToastMsg((cur) => (cur === msg ? '' : cur)), 4500);
  };

  const playAlertChime = (isWarning = false) => {
    try {
      const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
      if (!AudioCtx) return;
      const ctx = new AudioCtx();
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = isWarning ? 'triangle' : 'sine';
      osc.frequency.setValueAtTime(isWarning ? 520 : 880, ctx.currentTime);
      osc.frequency.exponentialRampToValueAtTime(isWarning ? 340 : 1120, ctx.currentTime + 0.16);
      gain.gain.setValueAtTime(0.08, ctx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.25);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start();
      osc.stop(ctx.currentTime + 0.26);
      setTimeout(() => void ctx.close().catch(() => {}), 350);
    } catch {
      // Audio playback may be blocked prior to user interaction
    }
  };

  useEffect(() => {
    setErrorMsg('');
    const unsubs = [
      subscribeRoomState(
        roomId,
        (st) => {
          setRoomState(st);
          roomStateRef.current = st;
          if (!st) return;

          // Prevent cloud snapshot lag from reverting newly picked settings (symbol, TFs, AI provider/models)
          let allowSettingsSync = Date.now() > settingsSyncLockUntilRef.current;
          const pending = pendingSettingsRef.current;
          if (!allowSettingsSync && pending) {
            const tfsMatch =
              !st.tfs ||
              Object.keys(pending.tfs).every((k) => Boolean(st.tfs[k]) === Boolean(pending.tfs[k]));
            const matchesPending =
              st.symbol === pending.symbol &&
              Boolean(st.chain) === Boolean(pending.chain) &&
              st.provider === pending.provider &&
              st.gem_model === pending.gem_model &&
              st.claude_model === pending.claude_model &&
              st.tg_mode === pending.tg_mode &&
              tfsMatch;
            if (matchesPending) {
              allowSettingsSync = true;
              settingsSyncLockUntilRef.current = 0;
              pendingSettingsRef.current = null;
            }
          }

          if (allowSettingsSync) {
            setSymbol(st.symbol || 'XAUUSD');
            if (st.tfs && Object.keys(st.tfs).length > 0) setTfs(st.tfs);
            setChain(Boolean(st.chain));
            if (st.provider) setProvider(st.provider);
            if (st.gem_model) setGemModel(st.gem_model);
            if (st.claude_model) setClaudeModel(st.claude_model);
            if (st.tg_mode) setTgMode(st.tg_mode);
          }

          if (Date.now() > chartSyncLockUntilRef.current) {
            if (typeof st.chart_active === 'boolean') setChartActive(st.chart_active);
            if (st.chart_tf) setChartTf(st.chart_tf);
          }
        },
        (err) => setErrorMsg(err)
      ),
      subscribeRoomItem(
        roomId,
        'data',
        (d) => {
          if (d) {
            const next = { name: String(d.name ?? 'SMC_data.txt'), text: String(d.text ?? ''), ver: Number(d.ver ?? 0) };
            dataItemRef.current = next;
            setDataItem(next);
          }
        },
        (err) => setErrorMsg(err)
      ),
      subscribeRoomItem(
        roomId,
        'file',
        (d) => {
          if (d) {
            const next = { name: String(d.name ?? 'SMC_request.txt'), text: String(d.text ?? ''), ver: Number(d.ver ?? 0) };
            fileItemRef.current = next;
            setFileItem(next);
          }
        },
        (err) => setErrorMsg(err)
      ),
      subscribeRoomItem(
        roomId,
        'answer',
        (d) => {
          if (d) setAnswerItem({ name: String(d.name ?? 'SMC_answer.txt'), text: String(d.text ?? ''), ver: Number(d.ver ?? 0) });
        },
        (err) => setErrorMsg(err)
      ),
      subscribeRoomItem(
        roomId,
        'prompt',
        (d) => {
          if (d && typeof d.text === 'string') setPromptDraft(d.text);
        },
        (err) => setErrorMsg(err)
      ),
      subscribeRoomItem(
        roomId,
        'lists',
        (d) => {
          if (d && typeof d.text === 'string') {
            try {
              const parsed = JSON.parse(d.text) as ListsPayload;
              setLists(parsed);
              if (Array.isArray(parsed.active_indicators) && Date.now() > indSyncLockUntilRef.current) {
                setActiveIndicators(parsed.active_indicators);
              }
              if (Array.isArray(parsed.alerts)) {
                const top = parsed.alerts.length > 0 ? parsed.alerts[parsed.alerts.length - 1] : null;
                const sig = top ? `${top.ts}|${top.kind}|${top.text}` : '';
                const isNewAlert = alertsInitializedRef.current && Boolean(sig) && sig !== lastTopAlertSigRef.current;
                alertsInitializedRef.current = true;
                lastTopAlertSigRef.current = sig;
                setAlertsList(parsed.alerts);
                if (isNewAlert && top) {
                  const labelMap: Record<string, string> = {
                    trigger: '🔔 دخول الصفقة',
                    tp: '✅ تحقق هدف',
                    sl: '🛑 ضرب الوقف',
                    cancel: '🚫 إلغاء صفقة',
                    zone: '📍 لمس منطقة الدخول',
                  };
                  const firstLine = (top.text || '').split('\n')[0]?.slice(0, 90) || '';
                  showToast(`${labelMap[top.kind] || '🎯 تنبيه المراقب'}: ${firstLine}`);
                  playAlertChime(top.kind === 'sl' || top.kind === 'cancel');
                }
              }
              if (parsed.watch_state && typeof parsed.watch_state === 'object') {
                setWatchState({
                  ...DEFAULT_WATCH_STATE,
                  ...parsed.watch_state,
                  plans: Array.isArray(parsed.watch_state.plans) ? parsed.watch_state.plans : [],
                });
              }
            } catch {
              // ignore malformed lists
            }
          }
        },
        (err) => setErrorMsg(err)
      ),
      subscribeRoomItem(
        roomId,
        'chart',
        (d) => {
          if (d && typeof d.text === 'string' && d.text.trim()) {
            try {
              const parsed = JSON.parse(d.text) as ChartPayload;
              if (Array.isArray(parsed.candles)) setChartPayload(parsed);
            } catch {
              // ignore malformed chart
            }
          }
        },
        (err) => setErrorMsg(err)
      ),
      subscribeRoomItem(
        roomId,
        'resp',
        (d) => {
          if (!d) return;
          lastRespRef.current = {
            id: String(d.id ?? ''),
            ok: Boolean(d.ok),
            error: String(d.error ?? ''),
            name: String(d.name ?? ''),
            file_ver: Number(d.file_ver ?? 0),
          };
        },
        (err) => setErrorMsg(err)
      ),
      subscribeRoomItem(
        roomId,
        'cmd',
        (d) => {
          if (!d) return;
          const cmdId = String(d.id ?? '');
          const act = String(d.action ?? '');
          if (handledRemoteGeminiCmdRef.current === null) {
            handledRemoteGeminiCmdRef.current = cmdId;
            return;
          }
          if (!cmdId || cmdId === handledRemoteGeminiCmdRef.current) return;
          if (act === 'internal_gemini' || act === 'make_file_internal_gemini') {
            handledRemoteGeminiCmdRef.current = cmdId;
            void handleRemotePhoneGeminiCommand(cmdId, act);
          }
        },
        (err) => setErrorMsg(err)
      ),
    ];
    return () => {
      unsubs.forEach((u) => u());
    };
  }, [roomId]);

  useEffect(() => {
    if (!watchState.running || !watchState.next_ts) return;
    setNowSec(Math.floor(Date.now() / 1000));
    const timer = window.setInterval(() => {
      setNowSec(Math.floor(Date.now() / 1000));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [watchState.running, watchState.next_ts]);

  useEffect(() => {
    if (!chartActive) {
      setChartCountdown(60);
      return;
    }
    const timer = window.setInterval(() => {
      setChartCountdown((prev) => {
        if (prev <= 1) {
          void sendRoomCommand(roomId, 'chart_refresh', { tf: chartTf });
          return 60;
        }
        return prev - 1;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [chartActive, chartTf, roomId]);

  const currentParams = (): SettingsSnapshot => ({
    symbol: pendingSettingsRef.current?.symbol ?? symbol,
    tfs: pendingSettingsRef.current?.tfs ?? tfs,
    chain: pendingSettingsRef.current?.chain ?? chain,
    provider: pendingSettingsRef.current?.provider ?? provider,
    gem_model: pendingSettingsRef.current?.gem_model ?? gemModel,
    claude_model: pendingSettingsRef.current?.claude_model ?? claudeModel,
    tg_mode: pendingSettingsRef.current?.tg_mode ?? tgMode,
  });

  const applyLocalSettingChange = (patch: Partial<SettingsSnapshot>) => {
    const merged: SettingsSnapshot = {
      ...currentParams(),
      ...patch,
    };
    if (patch.symbol !== undefined) setSymbol(patch.symbol);
    if (patch.tfs !== undefined) setTfs(patch.tfs);
    if (patch.chain !== undefined) setChain(patch.chain);
    if (patch.provider !== undefined) setProvider(patch.provider);
    if (patch.gem_model !== undefined) setGemModel(patch.gem_model);
    if (patch.claude_model !== undefined) setClaudeModel(patch.claude_model);
    if (patch.tg_mode !== undefined) setTgMode(patch.tg_mode);

    pendingSettingsRef.current = merged;
    settingsSyncLockUntilRef.current = Date.now() + 9000;

    if (settingsTimerRef.current !== null) {
      window.clearTimeout(settingsTimerRef.current);
    }
    settingsTimerRef.current = window.setTimeout(() => {
      settingsTimerRef.current = null;
      const toSend = pendingSettingsRef.current || merged;
      void sendRoomCommand(roomId, 'set', toSend as unknown as Record<string, unknown>).catch((e) => {
        setErrorMsg(e instanceof Error ? e.message : String(e));
      });
    }, 120);
  };

  const dispatchCommand = async (action: string, params: Record<string, unknown> = {}): Promise<string | null> => {
    setErrorMsg('');
    try {
      if (action !== 'set' && settingsTimerRef.current !== null) {
        window.clearTimeout(settingsTimerRef.current);
        settingsTimerRef.current = null;
      }
      const cmdId = await sendRoomCommand(roomId, action, params);
      if (action !== 'set') showToast(`تم إرسال الأمر (${action}) عبر Firebase`);
      return cmdId;
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : String(e));
      return null;
    }
  };

  const waitForCmdResp = async (cmdId: string, timeoutMs = 15000) => {
    const deadline = Date.now() + timeoutMs;
    while (Date.now() < deadline) {
      if (lastRespRef.current && lastRespRef.current.id === cmdId) {
        return lastRespRef.current;
      }
      await new Promise((r) => setTimeout(r, 220));
    }
    return null;
  };

  const pullLatestFileFromServer = async () => {
    try {
      const snap = await getDocFromServer(doc(db, 'rooms', roomId, 'items', 'file'));
      if (snap.exists()) {
        const d = snap.data();
        const next = {
          name: String(d.name ?? 'SMC_request.txt'),
          text: String(d.text ?? ''),
          ver: Number(d.ver ?? 0),
        };
        fileItemRef.current = next;
        setFileItem(next);
        return next;
      }
    } catch {
      // ignore fallback fetch error
    }
    return fileItemRef.current;
  };

  const callInternalGemini = async (contentText: string, sym: string, promptText = '') => {
    const resp = await fetch('/api/gemini/analyze', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        content: contentText,
        symbol: sym,
        prompt: promptText,
        roomId,
        pushToFirebase: false,
      }),
    });
    const data = (await resp.json().catch(() => ({}))) as {
      ok?: boolean;
      answer?: string;
      label?: string;
      error?: string;
    };
    if (!resp.ok || !data.ok || !data.answer) {
      throw new Error(data.error || `تعذر تحليل الملف عبر Gemini الداخلي (HTTP ${resp.status})`);
    }
    setAnswerItem({
      name: 'SMC_gemini_answer.txt',
      text: data.answer,
      ver: Date.now(),
    });
    setInternalGeminiLabel(data.label || 'Gemini الداخلي (gemini-4-hydrogen)');
    await publishRoomAnswer(roomId, data.answer, 'SMC_gemini_answer.txt');
    return data.answer;
  };

  const handleRemotePhoneGeminiCommand = async (cmdId: string, act: string) => {
    setInternalGeminiLoading(true);
    try {
      if (act === 'make_file_internal_gemini') {
        await new Promise((r) => setTimeout(r, 1500));
      }
      const textToAnalyze = fileItemRef.current.text.trim() || dataItemRef.current.text.trim();
      if (!textToAnalyze) {
        await publishRoomResp(roomId, cmdId, false, 'لا يوجد ملف أو بيانات للتحليل بعد — اجلب البيانات وأنشئ الملف أولاً.');
        return;
      }
      await callInternalGemini(textToAnalyze, symbolRef.current || 'XAUUSD', promptDraftRef.current);
      await publishRoomResp(roomId, cmdId, true);
      showToast('✨ تم تحليل ملف الهاتف عبر جيمناي الداخلي وإرسال النتيجة إلى الهاتف');
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      await publishRoomResp(roomId, cmdId, false, msg);
      setErrorMsg(msg);
    } finally {
      setInternalGeminiLoading(false);
    }
  };

  const runAnalyzeCurrentWithInternalGemini = async () => {
    setErrorMsg('');
    const content = fileItem.text.trim() || dataItem.text.trim();
    if (!content) {
      setErrorMsg('لا يوجد ملف أو بيانات حية بعد — اضغط "جلب البيانات الحية" أو "إنشاء ملف ومشاركته مع جيمناي الداخلي".');
      return;
    }
    setInternalGeminiLoading(true);
    try {
      showToast('✨ جاري تحليل الملف عبر جيمناي الداخلي...');
      await callInternalGemini(content, symbol, fileItem.text.trim() ? '' : promptDraft);
      setActiveTab('answer');
      showToast('✅ اكتمل التحليل في جيمناي الداخلي وتم إرسال النتيجة إلى تطبيق الهاتف');
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setInternalGeminiLoading(false);
    }
  };

  const runCreateFileAndShareInternalGemini = async () => {
    setErrorMsg('');
    setInternalGeminiLoading(true);
    try {
      const prevVer = fileItemRef.current.ver;
      if (!dataItemRef.current.text.trim()) {
        showToast('📥 1/3 جاري جلب البيانات الحية من MT5...');
        await sendRoomCommand(roomId, 'fetch', currentParams());
        await new Promise((r) => setTimeout(r, 4500));
      }
      showToast('📄 2/3 جاري إنشاء ملف .txt على اللوحة الأم...');
      await sendRoomCommand(roomId, 'make_file', currentParams());

      // Wait up to 14s for updated fileItem from Firestore
      const deadline = Date.now() + 14000;
      while (Date.now() < deadline) {
        if (fileItemRef.current.ver !== prevVer && fileItemRef.current.text.trim()) break;
        await new Promise((r) => setTimeout(r, 450));
      }

      const content = fileItemRef.current.text.trim() || dataItemRef.current.text.trim();
      if (!content) {
        throw new Error('لم يصل محتوى الملف من الكمبيوتر بعد — تأكد من تشغيل smc_control_panel.py وجلب البيانات.');
      }

      showToast('✨ 3/3 جاري مشاركة الملف مع جيمناي الداخلي وعرض النتائج...');
      await callInternalGemini(content, symbol, fileItemRef.current.text.trim() ? '' : promptDraft);
      setActiveTab('answer');
      showToast('✅ تمت مشاركة الملف مع جيمناي الداخلي وتحديث النتيجة في التطبيق والهاتف');
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setInternalGeminiLoading(false);
    }
  };

  const runMakeFileOnly = async () => {
    setErrorMsg('');
    setMakeFileLoading(true);
    try {
      const prevVer = fileItemRef.current.ver;
      const cmdId = await dispatchCommand('make_file', currentParams() as unknown as Record<string, unknown>);
      if (!cmdId) return;
      showToast('📄 جاري إنشاء ملف (.txt) وتحديثه من الكمبيوتر...');
      const resp = await waitForCmdResp(cmdId, 16000);
      if (resp && !resp.ok) {
        throw new Error(resp.error || 'تعذر إنشاء الملف على الكمبيوتر');
      }
      const targetVer = resp?.file_ver || 0;
      const deadline = Date.now() + 8000;
      while (Date.now() < deadline) {
        const cur = fileItemRef.current;
        if (cur.text.trim() && (targetVer ? cur.ver === targetVer : cur.ver !== prevVer)) break;
        await new Promise((r) => setTimeout(r, 250));
      }
      if (targetVer && fileItemRef.current.ver !== targetVer) {
        await pullLatestFileFromServer();
      }
      setActiveTab('files');
      showToast(`✅ تم إنشاء الملف الجديد (${fileItemRef.current.name}) بنجاح`);
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setMakeFileLoading(false);
    }
  };

  const runFetchCreateDownload = async (stayOnTab = false) => {
    setErrorMsg('');
    setWorkflowRunning(true);
    try {
      const prevFileVer = fileItemRef.current.ver;
      showToast('⚡ جاري جلب البيانات الحية وإنشاء ملف (.txt)...');
      const cmdId = await dispatchCommand('fetch_make_file', currentParams() as unknown as Record<string, unknown>);
      if (!cmdId) return;

      const resp = await waitForCmdResp(cmdId, 16000);
      if (resp && !resp.ok) {
        throw new Error(resp.error || 'تعذر بدء جلب البيانات');
      }

      // Wait for MT5 fetch + make_file completion and fresh file item push
      const deadline = Date.now() + 90000;
      let sawBusy = false;
      while (Date.now() < deadline) {
        const curFile = fileItemRef.current;
        if (curFile.ver !== prevFileVer && curFile.text.trim()) {
          break;
        }
        const st = roomStateRef.current;
        if (st?.busy) sawBusy = true;
        if (sawBusy && st && !st.busy) {
          await new Promise((r) => setTimeout(r, 500));
          await pullLatestFileFromServer();
          if (fileItemRef.current.ver !== prevFileVer && fileItemRef.current.text.trim()) break;
          if (st.status.startsWith('❌') || st.status.startsWith('⚠')) {
            throw new Error(st.status);
          }
          break;
        }
        await new Promise((r) => setTimeout(r, 350));
      }

      if (fileItemRef.current.ver === prevFileVer) {
        await pullLatestFileFromServer();
      }
      if (!stayOnTab) {
        setActiveTab('files');
        showToast(`✅ تم جلب البيانات وإنشاء الملف (${fileItemRef.current.name}) والانتقال إلى صفحة الملف`);
      } else {
        showToast(`✅ تم جلب البيانات ودمج الأوامر في الملف (${fileItemRef.current.name}) بنجاح`);
      }
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setWorkflowRunning(false);
    }
  };

  const runFetchCreateMergeInSection = async () => {
    setErrorMsg('');
    if (promptDraftRef.current.trim()) {
      await dispatchCommand('set_prompt', { text: promptDraftRef.current });
      await new Promise((r) => setTimeout(r, 250));
    }
    await runFetchCreateDownload(true);
  };

  const handleMergeLocalPromptsAndData = () => {
    setErrorMsg('');
    const p = promptDraftRef.current.trim();
    const d = dataItemRef.current.text.trim();
    if (!p && !d) {
      setErrorMsg('اكتب الأوامر أو اجلب البيانات الحية أولاً.');
      return;
    }
    const parts: string[] = [];
    if (p) parts.push(`=== الأوامر والتعليمات ===\n${p}`);
    if (d) parts.push(`=== البيانات المجلوبة (${symbolRef.current || symbol}) ===\n${d}`);
    const mergedText = parts.join('\n\n');
    const mergedName = `SMC_${symbolRef.current || symbol}_merged.txt`;
    setFileItem((prev) => ({
      name: mergedName,
      text: mergedText,
      ver: prev.ver + 1,
    }));
    showToast(`✅ تم دمج الأوامر مع البيانات في الملف (${mergedName})`);
  };

  const handleCopy = async (text: string, label: string) => {
    if (!text) return;
    await navigator.clipboard.writeText(text);
    showToast(`تم نسخ ${label}`);
  };

  const handleZipDownload = async () => {
    setIsExportingZip(true);
    try {
      await downloadAndroidGitHubZip();
      showToast('تم تحميل SMC-Phone-GitHub-APK.zip بنجاح');
    } finally {
      setIsExportingZip(false);
    }
  };

  const symbolsList = useMemo(() => {
    const base = lists.symbols && lists.symbols.length > 0 ? [...lists.symbols] : ['XAUUSD', 'EURUSD', 'GBPUSD', 'BTCUSD'];
    if (symbol && !base.includes(symbol)) base.unshift(symbol);
    return base;
  }, [lists.symbols, symbol]);

  const providersList = lists.providers?.length ? lists.providers : DEFAULT_PROVIDERS;
  const gemModelsList = lists.gem_models?.length ? lists.gem_models : DEFAULT_GEM_MODELS;
  const claudeModelsList = lists.claude_models?.length ? lists.claude_models : DEFAULT_CLAUDE_MODELS;
  const tgModesList = lists.tg_modes?.length ? lists.tg_modes : DEFAULT_TG_MODES;
  const presetsList = useMemo(() => {
    const base = lists.presets?.length ? [...lists.presets] : [];
    if (!base.includes(COPY_BLOCK_PRESET)) base.unshift(COPY_BLOCK_PRESET);
    return base;
  }, [lists.presets]);
  const mt5IndicatorsList = useMemo(() => {
    return lists.mt5_indicators?.length ? lists.mt5_indicators : DEFAULT_MT5_INDICATORS;
  }, [lists.mt5_indicators]);

  const updateActiveIndicators = (next: ActiveChartIndicator[]) => {
    indSyncLockUntilRef.current = Date.now() + 8000;
    setActiveIndicators(next);
    void dispatchCommand('indicators_set', { indicators: next });
  };

  const handleUploadIndicatorFile = async (file: File) => {
    const fname = (file.name || '').trim();
    const low = fname.toLowerCase();
    if (!low.endsWith('.mq5') && !low.endsWith('.ex5')) {
      setErrorMsg('اختر ملف مؤشر MT5 بصيغة .mq5 أو .ex5');
      return;
    }
    if (file.size <= 0 || file.size > 2 * 1024 * 1024) {
      setErrorMsg('حجم ملف المؤشر يجب أن يكون بين 1 بايت و 2 ميجابايت');
      return;
    }
    setUploadingIndicator(true);
    setErrorMsg('');
    try {
      const b64 = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => {
          const res = String(reader.result || '');
          const idx = res.indexOf(',');
          resolve(idx >= 0 ? res.slice(idx + 1) : res);
        };
        reader.onerror = () => reject(new Error('تعذر قراءة ملف المؤشر'));
        reader.readAsDataURL(file);
      });

      if (b64.length <= 22000) {
        const cmdId = await dispatchCommand('upload_indicator', { filename: fname, data_b64: b64 });
        if (!cmdId) return;
        const resp = await waitForCmdResp(cmdId, 25000);
        if (resp && !resp.ok) {
          setErrorMsg(resp.error || 'تعذر تشغيل ملف المؤشر على الكمبيوتر/MT5');
          return;
        }
      } else {
        const chunkSize = 20000;
        const totalChunks = Math.ceil(b64.length / chunkSize);
        const uploadId = `ind_${Date.now()}`;
        for (let ci = 0; ci < totalChunks; ci++) {
          const chunkStr = b64.slice(ci * chunkSize, (ci + 1) * chunkSize);
          const cmdId = await sendRoomCommand(roomId, 'upload_indicator_chunk', {
            upload_id: uploadId,
            chunk_idx: ci,
            total_chunks: totalChunks,
            filename: fname,
            data_b64: chunkStr,
          });
          const resp = await waitForCmdResp(cmdId, 25000);
          if (resp && !resp.ok) {
            setErrorMsg(resp.error || 'فشل إرسال جزء من ملف المؤشر');
            return;
          }
        }
      }

      showToast(`✅ تمت إضافة وتشغيل المؤشر (${fname}) على MT5 واللوحة`);
      if (!chartActive) {
        chartSyncLockUntilRef.current = Date.now() + 5000;
        setChartActive(true);
        void dispatchCommand('chart_start', { tf: chartTf });
      }
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setUploadingIndicator(false);
    }
  };

  const watchActiveCount = useMemo(
    () => watchState.plans.filter((p) => p.active && (p.state === 'waiting' || p.state === 'triggered')).length,
    [watchState.plans]
  );

  const watchCountdownRem = watchState.running && watchState.next_ts > 0 ? Math.max(0, watchState.next_ts - nowSec) : 0;

  const submitWatchAdd = async () => {
    const txt = watchInputText.trim();
    if (!txt) {
      setErrorMsg('اكتب شروط الصفقة أو الصق نص التحليل أولاً');
      return;
    }
    const symVal = (watchSymbolInput || symbol || 'XAUUSD').trim().toUpperCase();
    setWatchAdding(true);
    setErrorMsg('');
    try {
      const cmdId = await dispatchCommand('watch_add', {
        text: txt,
        symbol: symVal,
        mode: watchMode,
        internal_ai_url: `${window.location.origin}/api/gemini/analyze`,
      });
      if (cmdId) {
        showToast('🧠 تم إرسال النص للمراقب الذكي لتحليله وإضافته...');
        const resp = await waitForCmdResp(cmdId, 25000);
        if (resp && !resp.ok) {
          setErrorMsg(resp.error || 'تعذر تحليل وإضافة الصفقة');
        } else if (resp?.ok) {
          setWatchInputText('');
          showToast('✅ تمت إضافة الصفقة للمراقب الذكي');
        }
      }
    } finally {
      setWatchAdding(false);
    }
  };

  const submitWatchCondition = async (plan: WatchPlanItem) => {
    const cond = condText.trim();
    if (!cond) {
      setErrorMsg('اكتب الشرط الإضافي أولاً');
      return;
    }
    const cmdId = await dispatchCommand('watch_add_condition', {
      pid: plan.id,
      text: cond,
      replace: condReplace,
      internal_ai_url: `${window.location.origin}/api/gemini/analyze`,
    });
    if (cmdId) {
      showToast('🧠 جاري تحليل الشرط الذكي وإضافته للصفقة...');
      const resp = await waitForCmdResp(cmdId, 25000);
      if (resp && !resp.ok) {
        setErrorMsg(resp.error || 'تعذر تحليل الشرط الإضافي');
      } else {
        setCondPlanId(null);
        setCondText('');
        setCondReplace(false);
        showToast('✅ تم تحديث شروط الصفقة بنجاح');
      }
    }
  };

  const formatWatchPrice = (v?: number | null) => {
    if (typeof v !== 'number' || !Number.isFinite(v)) return '—';
    return Number.isInteger(v) ? String(v) : v.toFixed(5).replace(/0+$/, '').replace(/\.$/, '');
  };

  const renderSmartWatcherPanel = (dark = false) => {
    const boxCls = dark
      ? 'bg-slate-900 border border-slate-800 rounded-xl p-4 space-y-4 text-slate-100'
      : 'bg-white border border-slate-200 rounded-xl p-5 space-y-4 text-slate-900';
    const subCardCls = dark
      ? 'bg-slate-950/80 border border-slate-800 rounded-lg p-3.5 space-y-3'
      : 'bg-slate-50 border border-slate-200 rounded-lg p-4 space-y-3';
    const inputCls = dark
      ? 'w-full px-3 py-2 text-xs bg-slate-900 border border-slate-700 text-slate-100 rounded-lg focus:outline-none focus:ring-2 focus:ring-violet-500'
      : 'w-full px-3 py-2 text-xs bg-white border border-slate-300 text-slate-900 rounded-lg focus:outline-none focus:ring-2 focus:ring-slate-900';

    return (
      <div className={boxCls}>
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="space-y-0.5">
            <h3 className={`text-sm font-bold flex items-center gap-2 ${dark ? 'text-amber-300' : 'text-slate-900'}`}>
              <BellRing className="w-4 h-4 text-violet-500" />
              <span>🎯 المراقب الذكي للصفقات (AI — عند إغلاق شمعة M1)</span>
            </h3>
            <div className={`text-xs ${watchState.running ? 'text-emerald-500 font-medium' : dark ? 'text-slate-400' : 'text-slate-500'}`}>
              {watchState.status}
              {watchState.running && watchState.next_ts > 0 ? ` — الفحص القادم بعد ${watchCountdownRem}ث` : ''}
            </div>
            {watchState.last_msg && (
              <div className="text-xs text-emerald-500">{watchState.last_msg}</div>
            )}
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => void dispatchCommand(watchState.running ? 'watch_stop' : 'watch_start')}
              className={`inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-semibold text-white rounded-lg ${
                watchState.running ? 'bg-rose-600 hover:bg-rose-500' : 'bg-blue-600 hover:bg-blue-500'
              }`}
            >
              {watchState.running ? <Pause className="w-3.5 h-3.5" /> : <Play className="w-3.5 h-3.5" />}
              <span>{watchState.running ? 'إيقاف المراقب' : 'تشغيل المراقب'}</span>
            </button>
            <button
              type="button"
              onClick={() => void dispatchCommand('watch_test')}
              className={`inline-flex items-center gap-1 px-2.5 py-1.5 text-xs font-medium rounded-lg border ${
                dark ? 'border-slate-700 bg-slate-800 text-slate-200 hover:bg-slate-700' : 'border-slate-300 bg-white text-slate-700 hover:bg-slate-50'
              }`}
            >
              <Bell className="w-3.5 h-3.5" />
              <span>اختبار</span>
            </button>
            <button
              type="button"
              onClick={() => void dispatchCommand('watch_clear_done')}
              className={`inline-flex items-center gap-1 px-2.5 py-1.5 text-xs font-medium rounded-lg border ${
                dark ? 'border-slate-700 bg-slate-800 text-slate-200 hover:bg-slate-700' : 'border-slate-300 bg-white text-slate-700 hover:bg-slate-50'
              }`}
            >
              <Trash2 className="w-3.5 h-3.5" />
              <span>مسح المنتهية</span>
            </button>
          </div>
        </div>

        <label className={`inline-flex items-center gap-2 text-xs cursor-pointer ${dark ? 'text-slate-200' : 'text-slate-700'}`}>
          <input
            type="checkbox"
            checked={watchState.watch_tg}
            onChange={(e) => void dispatchCommand('watch_set_tg', { enabled: e.target.checked })}
            className="rounded border-slate-400"
          />
          <span>📨 إرسال تنبيهات المراقب إلى Telegram تلقائياً</span>
        </label>

        {/* Add Trade / Conditions Form */}
        <div className={subCardCls}>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className={`text-xs font-bold ${dark ? 'text-sky-300' : 'text-slate-800'}`}>
              ➕ إضافة صفقة / شروط مراقبة جديدة
            </span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => {
                  if (!answerItem.text.trim()) {
                    setErrorMsg('لا توجد نتيجة تحليل للّصق بعد');
                    return;
                  }
                  setWatchInputText(answerItem.text);
                }}
                className="inline-flex items-center gap-1 px-2.5 py-1 text-[11px] font-medium bg-teal-700 text-white rounded-md hover:bg-teal-600"
              >
                <FileText className="w-3 h-3" />
                <span>لصق آخر تحليل</span>
              </button>
              <button
                type="button"
                onClick={() => setWatchInputText('')}
                className={`px-2.5 py-1 text-[11px] font-medium rounded-md ${
                  dark ? 'bg-slate-800 text-slate-300 hover:bg-slate-700' : 'bg-slate-200 text-slate-700 hover:bg-slate-300'
                }`}
              >
                مسح النص
              </button>
            </div>
          </div>

          <textarea
            rows={4}
            value={watchInputText}
            onChange={(e) => setWatchInputText(e.target.value)}
            placeholder="الصق نص التحليل أو اكتب شروطك بحرية (مثال: شراء XAUUSD من 2340-2342 بعد شمعة رفض أو ابتلاعية M5، الوقف 2334، الأهداف 2350، 2360 — إلغاء إذا كسر 2332)..."
            className={inputCls}
          />

          <div className="flex flex-wrap items-center gap-2">
            <input
              type="text"
              value={watchSymbolInput}
              onChange={(e) => setWatchSymbolInput(e.target.value)}
              placeholder="الرمز (XAUUSD)"
              className={`${inputCls} w-28 font-mono-num`}
              dir="ltr"
            />
            <select
              value={watchMode}
              onChange={(e) => setWatchMode(e.target.value)}
              className={`${inputCls} flex-1 min-w-[210px]`}
            >
              {WATCH_MODE_OPTIONS.map((m) => (
                <option key={m.key} value={m.key}>{m.label}</option>
              ))}
            </select>
            <button
              type="button"
              disabled={watchAdding}
              onClick={() => void submitWatchAdd()}
              className="inline-flex items-center gap-1.5 px-4 py-2 text-xs font-bold bg-violet-700 text-white rounded-lg hover:bg-violet-600 disabled:opacity-50"
            >
              <Brain className="w-3.5 h-3.5" />
              <span>{watchAdding ? 'جاري التحليل والإضافة...' : 'تحليل النص وإضافته للمراقبة'}</span>
            </button>
          </div>
        </div>

        {/* Plans List */}
        <div className="space-y-2.5">
          {watchState.plans.length === 0 ? (
            <div className={`text-xs py-3 text-center rounded-lg border border-dashed ${dark ? 'border-slate-800 text-slate-400' : 'border-slate-300 text-slate-500'}`}>
              لا توجد صفقات مراقَبة حالياً — الصق تحليلك أو اكتب شروطك أعلاه واضغط "تحليل النص وإضافته".
            </div>
          ) : (
            watchState.plans.map((p) => {
              const isSell = p.side === 'sell';
              const stateBadgeCls =
                p.state === 'triggered'
                  ? 'bg-emerald-500/15 text-emerald-500 border-emerald-500/40'
                  : p.state === 'sl'
                    ? 'bg-rose-500/15 text-rose-500 border-rose-500/40'
                    : p.state === 'cancelled'
                      ? 'bg-amber-500/15 text-amber-500 border-amber-500/40'
                      : p.state === 'done'
                        ? 'bg-teal-500/15 text-teal-500 border-teal-500/40'
                        : 'bg-violet-500/15 text-violet-400 border-violet-500/40';

              return (
                <div
                  key={p.id}
                  className={`rounded-lg border p-3.5 space-y-2 ${
                    dark ? 'bg-slate-950 border-slate-800' : 'bg-white border-slate-200'
                  }`}
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2 font-bold text-xs">
                      <span className="font-mono-num">{p.symbol}</span>
                      <span className={isSell ? 'text-rose-500' : 'text-emerald-500'}>
                        {isSell ? 'بيع SELL' : 'شراء BUY'}
                      </span>
                    </div>
                    <span className={`px-2 py-0.5 text-[11px] font-semibold rounded border ${stateBadgeCls}`}>
                      {p.state_ar || p.state}
                      {!p.active ? ' ⏸' : ''}
                    </span>
                  </div>

                  <div className={`text-xs font-mono-num ${dark ? 'text-sky-300' : 'text-sky-700'}`}>
                    النطاق: {p.zone_txt || '-'} | الوقف: {formatWatchPrice(p.sl)} | الأهداف:{' '}
                    {p.tps?.length ? p.tps.map((t) => formatWatchPrice(t)).join('، ') : '—'}
                  </div>

                  <div className={`text-xs leading-5 ${dark ? 'text-slate-300' : 'text-slate-700'}`}>
                    <div>
                      <span className="font-semibold">شرط الدخول:</span> {p.entry_desc}
                    </div>
                    <div>
                      <span className="font-semibold">شروط الإلغاء:</span> {p.cancel_desc || '—'}
                    </div>
                  </div>

                  {((p.unsupported && p.unsupported.length > 0) || (p.notes && p.notes.length > 0)) && (
                    <div className="flex items-start gap-1.5 text-[11px] text-amber-500">
                      <AlertTriangle className="w-3.5 h-3.5 shrink-0 mt-0.5" />
                      <span>{[...(p.unsupported || []), ...(p.notes || [])].slice(0, 3).join(' / ')}</span>
                    </div>
                  )}

                  <div className="flex flex-wrap items-center gap-2 pt-1">
                    <button
                      type="button"
                      onClick={() => {
                        if (condPlanId === p.id) {
                          setCondPlanId(null);
                        } else {
                          setCondPlanId(p.id);
                          setCondText('');
                          setCondReplace(false);
                        }
                      }}
                      className="inline-flex items-center gap-1 px-2.5 py-1 text-[11px] font-medium bg-violet-700 text-white rounded-md hover:bg-violet-600"
                    >
                      <Brain className="w-3 h-3" />
                      <span>شرط إضافي</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => void dispatchCommand('watch_toggle_plan', { pid: p.id })}
                      className={`inline-flex items-center gap-1 px-2.5 py-1 text-[11px] font-medium rounded-md ${
                        dark ? 'bg-slate-800 text-slate-200 hover:bg-slate-700' : 'bg-slate-200 text-slate-800 hover:bg-slate-300'
                      }`}
                    >
                      {p.active ? <Pause className="w-3 h-3" /> : <Play className="w-3 h-3" />}
                      <span>{p.active ? 'إيقاف' : 'تفعيل'}</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => void dispatchCommand('watch_delete', { pid: p.id })}
                      className="inline-flex items-center gap-1 px-2.5 py-1 text-[11px] font-medium bg-rose-700 text-white rounded-md hover:bg-rose-600"
                    >
                      <Trash2 className="w-3 h-3" />
                      <span>حذف</span>
                    </button>
                  </div>

                  {condPlanId === p.id && (
                    <div className={`mt-2 p-2.5 rounded-lg border space-y-2 ${dark ? 'bg-slate-900 border-slate-700' : 'bg-slate-50 border-slate-300'}`}>
                      <textarea
                        rows={2}
                        value={condText}
                        onChange={(e) => setCondText(e.target.value)}
                        placeholder="اكتب الشرط الإضافي بجملتك (مثال: لا تدخل إلا بعد شمعة ابتلاعية M5 — ألغِ إذا كسر 2331)..."
                        className={inputCls}
                      />
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <label className="inline-flex items-center gap-1.5 text-[11px] cursor-pointer">
                          <input
                            type="checkbox"
                            checked={condReplace}
                            onChange={(e) => setCondReplace(e.target.checked)}
                          />
                          <span>استبدال شرط الدخول الحالي</span>
                        </label>
                        <div className="flex items-center gap-1.5">
                          <button
                            type="button"
                            onClick={() => setCondPlanId(null)}
                            className={`px-2.5 py-1 text-[11px] rounded ${dark ? 'bg-slate-800 text-slate-300' : 'bg-slate-200 text-slate-700'}`}
                          >
                            إلغاء
                          </button>
                          <button
                            type="button"
                            onClick={() => void submitWatchCondition(p)}
                            className="px-3 py-1 text-[11px] font-semibold bg-violet-700 text-white rounded hover:bg-violet-600"
                          >
                            تحليل وإضافة
                          </button>
                        </div>
                      </div>
                    </div>
                  )}
                </div>
              );
            })
          )}
        </div>
      </div>
    );
  };

  const isPcOnline = Boolean(roomState && Math.floor(Date.now() / 1000) - roomState.ts < 35);

  return (
    <div dir="rtl" className="min-h-screen bg-slate-50 text-slate-900 flex flex-col">
      {/* Top Bar Contract: 3 zones */}
      <header className="bg-white border-b border-slate-200 px-6 py-3.5">
        <div className="max-w-[1320px] mx-auto flex items-center justify-between gap-8">
          <a href="#top" className="text-lg font-bold tracking-tight text-slate-900 whitespace-nowrap shrink-0">
            SMC Remote Bridge
          </a>

          <nav className="flex items-center gap-6 overflow-x-auto text-sm font-medium text-slate-600">
            <button
              type="button"
              onClick={() => setActiveTab('control')}
              className={`py-1 whitespace-nowrap shrink-0 transition-colors border-b-2 ${
                activeTab === 'control' ? 'text-slate-900 border-slate-900' : 'border-transparent hover:text-slate-900'
              }`}
            >
              لوحة التحكم الحية
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('chart')}
              className={`py-1 whitespace-nowrap shrink-0 transition-colors border-b-2 ${
                activeTab === 'chart' ? 'text-slate-900 border-slate-900' : 'border-transparent hover:text-slate-900'
              }`}
            >
              الرسم البياني المباشر
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('files')}
              className={`py-1 whitespace-nowrap shrink-0 transition-colors border-b-2 ${
                activeTab === 'files' ? 'text-slate-900 border-slate-900' : 'border-transparent hover:text-slate-900'
              }`}
            >
              البيانات والملف
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('answer')}
              className={`py-1 whitespace-nowrap shrink-0 transition-colors border-b-2 ${
                activeTab === 'answer' ? 'text-slate-900 border-slate-900' : 'border-transparent hover:text-slate-900'
              }`}
            >
              نتيجة التحليل
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('alerts')}
              className={`py-1 whitespace-nowrap shrink-0 transition-colors border-b-2 inline-flex items-center gap-1.5 ${
                activeTab === 'alerts' ? 'text-slate-900 border-slate-900' : 'border-transparent hover:text-slate-900'
              }`}
            >
              <span>🔔 التنبيهات والمراقب</span>
              {alertsList.length > 0 && (
                <span className="px-1.5 py-0.5 text-[10px] font-mono-num bg-rose-600 text-white rounded">
                  {alertsList.length}
                </span>
              )}
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('export')}
              className={`py-1 whitespace-nowrap shrink-0 transition-colors border-b-2 ${
                activeTab === 'export' ? 'text-slate-900 border-slate-900' : 'border-transparent hover:text-slate-900'
              }`}
            >
              تصدير Python و APK
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('ytmacro')}
              className={`py-1 whitespace-nowrap shrink-0 transition-colors border-b-2 inline-flex items-center gap-1.5 ${
                activeTab === 'ytmacro'
                  ? 'text-red-600 border-red-600 font-semibold'
                  : 'border-transparent hover:text-red-600'
              }`}
            >
              <Youtube className="w-4 h-4 text-red-600" />
              <span>YT Macro</span>
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('merge_share')}
              className={`py-1 whitespace-nowrap shrink-0 transition-colors border-b-2 inline-flex items-center gap-1.5 ${
                activeTab === 'merge_share'
                  ? 'text-emerald-700 border-emerald-700 font-semibold'
                  : 'border-transparent hover:text-emerald-700'
              }`}
            >
              <Layers className="w-4 h-4 text-emerald-700" />
              <span>الأوامر والدمج</span>
            </button>
          </nav>

          <div className="flex items-center gap-3 shrink-0">
            <button
              type="button"
              onClick={downloadPythonScript}
              className="inline-flex items-center gap-2 px-4 py-2 text-xs font-medium text-white bg-slate-900 rounded-lg hover:bg-slate-800 transition-colors whitespace-nowrap shrink-0"
            >
              <Download className="w-3.5 h-3.5" />
              <span>تحميل ملف Python</span>
            </button>
          </div>
        </div>
      </header>

      <main className="flex-1 max-w-[1320px] w-full mx-auto px-6 py-6 space-y-6">
        {(toastMsg || errorMsg) && (
          <div className="space-y-2">
            {toastMsg && (
              <div className="bg-emerald-50 border border-emerald-200 text-emerald-900 px-4 py-3 rounded-lg text-sm flex items-center justify-between">
                <span>{toastMsg}</span>
                <button type="button" onClick={() => setToastMsg('')} className="text-xs text-emerald-700 hover:underline">
                  إغلاق
                </button>
              </div>
            )}
            {errorMsg && (
              <div className="bg-rose-50 border border-rose-200 text-rose-900 px-4 py-3 rounded-lg text-sm flex items-center justify-between">
                <span className="break-words">{errorMsg}</span>
                <button type="button" onClick={() => setErrorMsg('')} className="text-xs text-rose-700 hover:underline">
                  إغلاق
                </button>
              </div>
            )}
          </div>
        )}

        {/* Direct Cloud Connection Strip (Zero Login / Zero Room Code) */}
        {activeTab !== 'ytmacro' && (
          <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-4">
            <div className="space-y-1">
              <h1 className="text-lg font-bold text-slate-900">اتصال مباشر تلقائي مع Firebase (بدون رمز غرفة أو تسجيل دخول)</h1>
              <div className="flex flex-wrap items-center gap-2 text-xs text-slate-500">
                <span>المشروع: <span className="font-mono-num text-slate-700">{FIREBASE_META.projectId}</span></span>
                <span aria-hidden="true">·</span>
                <span>حالة السكربت: {isPcOnline ? 'اللوحة الأم متصلة ومزامنة' : 'في انتظار تشغيل smc_control_panel.py على الكمبيوتر'}</span>
                {roomState && (
                  <>
                    <span aria-hidden="true">·</span>
                    <span>الجهاز: {roomState.name}</span>
                    <span aria-hidden="true">·</span>
                    <span>{roomState.conn || (roomState.mt5 ? 'MT5 متصل' : 'MT5 غير متصل')}</span>
                  </>
                )}
              </div>
            </div>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => void handleZipDownload()}
                disabled={isExportingZip}
                className="inline-flex items-center gap-2 px-4 py-2 text-xs font-medium bg-emerald-700 text-white rounded-lg hover:bg-emerald-800 transition-colors whitespace-nowrap shrink-0"
              >
                <FolderArchive className="w-3.5 h-3.5" />
                <span>{isExportingZip ? 'جاري التجهيز...' : 'تحميل مشروع APK لـ GitHub'}</span>
              </button>
            </div>
          </div>

          {roomState && (
            <div className="pt-3 border-t border-slate-100 grid grid-cols-1 md:grid-cols-4 gap-4 text-sm">
              <div>
                <div className="text-xs text-slate-500">السعر الحي (Bid / Ask)</div>
                <div className="font-mono-num font-semibold text-slate-900 mt-0.5">{roomState.price || '—'}</div>
              </div>
              <div>
                <div className="text-xs text-slate-500">الرمز النشط</div>
                <div className="font-mono-num font-semibold text-slate-900 mt-0.5">{roomState.symbol}</div>
              </div>
              <div className="md:col-span-2">
                <div className="text-xs text-slate-500">حالة التنفيذ</div>
                <div className="text-slate-800 mt-0.5 truncate">{roomState.status || 'جاهز'}</div>
              </div>
            </div>
          )}
        </section>
        )}

        {/* TAB 1: Live Control */}
        {activeTab === 'control' && (
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
            <div className="lg:col-span-7 space-y-6">
              <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-5">
                <div className="flex items-center justify-between">
                  <h2 className="text-base font-bold text-slate-900">إعدادات المنصة والفريمات والمزوّد</h2>
                  <button
                    type="button"
                    onClick={() => void dispatchCommand('connect')}
                    className="inline-flex items-center gap-2 px-4 py-2 text-xs font-medium bg-slate-900 text-white rounded-lg hover:bg-slate-800 whitespace-nowrap shrink-0"
                  >
                    <Wifi className="w-3.5 h-3.5" />
                    <span>اتصال / إعادة اتصال MT5</span>
                  </button>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <div>
                    <label className="block text-xs font-medium text-slate-600 mb-1">الرمز (Symbol)</label>
                    <select
                      value={symbol}
                      onChange={(e) => applyLocalSettingChange({ symbol: e.target.value })}
                      className="w-full px-3 py-2 text-sm border border-slate-300 rounded-lg bg-white font-mono-num"
                    >
                      {symbolsList.map((s) => (
                        <option key={s} value={s}>{s}</option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label className="block text-xs font-medium text-slate-600 mb-1">مزوّد التحليل</label>
                    <select
                      value={provider}
                      onChange={(e) => applyLocalSettingChange({ provider: e.target.value })}
                      className="w-full px-3 py-2 text-sm border border-slate-300 rounded-lg bg-white"
                    >
                      {providersList.map((p) => (
                        <option key={p} value={p}>{p}</option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label className="block text-xs font-medium text-slate-600 mb-1">موديل Gemini</label>
                    <select
                      value={gemModel}
                      onChange={(e) => applyLocalSettingChange({ gem_model: e.target.value })}
                      className="w-full px-3 py-2 text-sm border border-slate-300 rounded-lg bg-white font-mono-num"
                    >
                      {gemModelsList.map((m) => (
                        <option key={m} value={m}>{m}</option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label className="block text-xs font-medium text-slate-600 mb-1">موديل Claude</label>
                    <select
                      value={claudeModel}
                      onChange={(e) => applyLocalSettingChange({ claude_model: e.target.value })}
                      className="w-full px-3 py-2 text-sm border border-slate-300 rounded-lg bg-white font-mono-num"
                    >
                      {claudeModelsList.map((m) => (
                        <option key={m} value={m}>{m}</option>
                      ))}
                    </select>
                  </div>
                </div>

                <div>
                  <div className="text-xs font-medium text-slate-600 mb-2">الفريمات الزمنية</div>
                  <div className="flex flex-wrap items-center gap-3">
                    {TF_LIST.map((tf) => (
                      <label key={tf} className="inline-flex items-center gap-1.5 text-sm font-mono-num cursor-pointer">
                        <input
                          type="checkbox"
                          checked={Boolean(tfs[tf])}
                          onChange={(e) => {
                            const next = { ...tfs, [tf]: e.target.checked };
                            applyLocalSettingChange({ tfs: next });
                          }}
                          className="rounded border-slate-300 text-slate-900"
                        />
                        <span>{tf}</span>
                      </label>
                    ))}
                  </div>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-4 pt-2 border-t border-slate-100">
                  <label className="inline-flex items-center gap-2 text-sm cursor-pointer">
                    <input
                      type="checkbox"
                      checked={chain}
                      onChange={(e) => applyLocalSettingChange({ chain: e.target.checked })}
                      className="rounded border-slate-300 text-slate-900"
                    />
                    <span>تحليل تلقائياً بعد الجلب</span>
                  </label>

                  <div className="flex items-center gap-2">
                    <span className="text-xs text-slate-600">Telegram:</span>
                    <select
                      value={tgMode}
                      onChange={(e) => applyLocalSettingChange({ tg_mode: e.target.value })}
                      className="px-2.5 py-1.5 text-xs border border-slate-300 rounded-lg bg-white"
                    >
                      {tgModesList.map((m) => (
                        <option key={m} value={m}>{m}</option>
                      ))}
                    </select>
                    <button
                      type="button"
                      onClick={() => void dispatchCommand('models')}
                      className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium border border-slate-300 rounded-lg hover:bg-slate-50"
                    >
                      <RefreshCw className="w-3.5 h-3.5" />
                      <span>تحديث الموديلات</span>
                    </button>
                  </div>
                </div>
              </section>

              <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
                <h2 className="text-base font-bold text-slate-900">أزرار التحكم والتنفيذ</h2>

                {/* Primary Hero CTA Button */}
                <button
                  type="button"
                  disabled={workflowRunning}
                  onClick={() => void runFetchCreateDownload()}
                  className="w-full inline-flex items-center justify-center gap-2.5 px-5 py-3.5 text-base font-bold bg-emerald-600 text-white rounded-xl hover:bg-emerald-700 shadow-sm transition-colors disabled:opacity-60"
                >
                  <Zap className="w-5 h-5" />
                  <span>{workflowRunning ? 'جاري جلب البيانات وإنشاء الملف والانتقال...' : '⚡ جلب البيانات وإنشاء ملف (.txt) والانتقال للملف'}</span>
                </button>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  <button
                    type="button"
                    onClick={() => void dispatchCommand('fetch', currentParams() as unknown as Record<string, unknown>)}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium bg-sky-700 text-white rounded-lg hover:bg-sky-800 transition-colors"
                  >
                    <Download className="w-4 h-4" />
                    <span>جلب البيانات الحية</span>
                  </button>

                  <button
                    type="button"
                    disabled={makeFileLoading}
                    onClick={() => void runMakeFileOnly()}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium bg-blue-700 text-white rounded-lg hover:bg-blue-800 transition-colors disabled:opacity-60"
                  >
                    <FileText className="w-4 h-4" />
                    <span>{makeFileLoading ? 'جاري إنشاء الملف...' : 'إنشاء الملف فقط (.txt)'}</span>
                  </button>

                  <button
                    type="button"
                    disabled={internalGeminiLoading}
                    onClick={() => void runCreateFileAndShareInternalGemini()}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium bg-violet-700 text-white rounded-lg hover:bg-violet-800 transition-colors sm:col-span-2 disabled:opacity-60"
                  >
                    <Sparkles className="w-4 h-4" />
                    <span>{internalGeminiLoading ? 'جاري التحليل في جيمناي الداخلي...' : 'إنشاء ملف ومشاركته مع جيمناي الداخلي (مباشر)'}</span>
                  </button>

                  <button
                    type="button"
                    disabled={internalGeminiLoading}
                    onClick={() => void runAnalyzeCurrentWithInternalGemini()}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium bg-fuchsia-700 text-white rounded-lg hover:bg-fuchsia-800 transition-colors sm:col-span-2 disabled:opacity-60"
                  >
                    <Sparkles className="w-4 h-4" />
                    <span>تحليل الملف الحالي بجيمناي الداخلي وإرسال النتيجة للهاتف</span>
                  </button>

                  <button
                    type="button"
                    onClick={() => void dispatchCommand('ai', currentParams())}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium bg-indigo-700 text-white rounded-lg hover:bg-indigo-800 transition-colors"
                  >
                    <Play className="w-4 h-4" />
                    <span>إنشاء الملف وإرساله للمزوّد (PC)</span>
                  </button>

                  <button
                    type="button"
                    onClick={() => void dispatchCommand('fetch_ai', currentParams())}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium bg-slate-900 text-white rounded-lg hover:bg-slate-800 transition-colors"
                  >
                    <Zap className="w-4 h-4" />
                    <span>جلب + تحليل</span>
                  </button>

                  <button
                    type="button"
                    onClick={() => void dispatchCommand('tg_answer')}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium border border-slate-300 text-slate-800 rounded-lg hover:bg-slate-50 transition-colors"
                  >
                    <Send className="w-4 h-4" />
                    <span>إرسال النتيجة إلى Telegram</span>
                  </button>

                  <button
                    type="button"
                    onClick={() => void dispatchCommand('tg_file')}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium border border-slate-300 text-slate-800 rounded-lg hover:bg-slate-50 transition-colors"
                  >
                    <Send className="w-4 h-4" />
                    <span>إنشاء ملف وإرساله لـ Telegram</span>
                  </button>

                  <button
                    type="button"
                    onClick={() => void dispatchCommand('save')}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium border border-slate-300 text-slate-800 rounded-lg hover:bg-slate-50 transition-colors"
                  >
                    <Save className="w-4 h-4" />
                    <span>حفظ إعدادات الكمبيوتر</span>
                  </button>

                  <button
                    type="button"
                    onClick={() => void dispatchCommand('stop')}
                    className="inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium bg-rose-600 text-white rounded-lg hover:bg-rose-700 transition-colors"
                  >
                    <Square className="w-4 h-4" />
                    <span>إيقاف العملية</span>
                  </button>
                </div>
              </section>
            </div>

            <div className="lg:col-span-5 space-y-6">
              <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
                <div className="flex items-center justify-between">
                  <h2 className="text-base font-bold text-slate-900">الأوامر الافتراضية</h2>
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => void dispatchCommand('set_prompt', { text: promptDraft })}
                      className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium bg-slate-900 text-white rounded-lg hover:bg-slate-800"
                    >
                      <Save className="w-3.5 h-3.5" />
                      <span>حفظ الأوامر</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => void dispatchCommand('reset_prompt')}
                      className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium border border-slate-300 rounded-lg hover:bg-slate-50"
                    >
                      <RotateCcw className="w-3.5 h-3.5" />
                      <span>استعادة</span>
                    </button>
                  </div>
                </div>

                {presetsList.length > 0 && (
                  <div className="flex items-center gap-2">
                    <select
                      value={selectedPreset}
                      onChange={(e) => setSelectedPreset(e.target.value)}
                      className="flex-1 px-3 py-2 text-xs border border-slate-300 rounded-lg bg-white"
                    >
                      <option value="">اختر أمراً جاهزاً لإضافته...</option>
                      {presetsList.map((p) => (
                        <option key={p} value={p}>{p}</option>
                      ))}
                    </select>
                    <button
                      type="button"
                      onClick={() => {
                        if (!selectedPreset) return;
                        setPromptDraft((cur) => (cur.trim() ? `${cur.trim()}\n${selectedPreset}` : selectedPreset));
                      }}
                      className="inline-flex items-center gap-1 px-3 py-2 text-xs font-medium border border-slate-300 rounded-lg hover:bg-slate-50"
                    >
                      <Plus className="w-3.5 h-3.5" />
                      <span>إضافة</span>
                    </button>
                  </div>
                )}

                {!promptDraft.includes('Code Block') && (
                  <button
                    type="button"
                    onClick={() => {
                      const next = promptDraft.trim()
                        ? `${promptDraft.trim()}\n${COPY_BLOCK_PRESET}`
                        : COPY_BLOCK_PRESET;
                      setPromptDraft(next);
                      void dispatchCommand('set_prompt', { text: next });
                    }}
                    className="w-full text-right px-3 py-2 text-xs font-medium bg-amber-50 border border-amber-200 text-amber-900 rounded-lg hover:bg-amber-100 transition-colors"
                  >
                    + إضافة تنسيق التعليمة الجاهزة للنسخ (Code Block) إلى الأوامر وحفظها
                  </button>
                )}

                <textarea
                  rows={9}
                  value={promptDraft}
                  onChange={(e) => setPromptDraft(e.target.value)}
                  placeholder="تظهر الأوامر الافتراضية هنا عند الاتصال..."
                  className="w-full p-3 text-sm border border-slate-300 rounded-lg bg-slate-50 focus:outline-none focus:ring-2 focus:ring-slate-900"
                />
              </section>

              <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
                <div className="flex items-center justify-between">
                  <h2 className="text-base font-bold text-slate-900 flex items-center gap-2">
                    <Terminal className="w-4 h-4 text-slate-600" />
                    <span>سجل التنفيذ المباشر</span>
                  </h2>
                </div>
                <pre className="bg-slate-950 text-slate-100 text-xs font-mono-num p-3 rounded-lg h-56 overflow-auto whitespace-pre-wrap" dir="ltr">
                  {roomState?.log || 'بانتظار السجل من اللوحة الأم...'}
                </pre>
              </section>
            </div>
          </div>
        )}

        {/* TAB 1B: Live Interactive Chart */}
        {activeTab === 'chart' && (
          <LiveCandleChart
            payload={chartPayload}
            chartActive={chartActive}
            selectedTf={chartTf}
            countdownSec={chartCountdown}
            timeframes={TF_LIST}
            mt5Indicators={mt5IndicatorsList}
            activeIndicators={activeIndicators}
            watchPlans={watchState.plans}
            watchActiveCount={watchActiveCount}
            watchPanelOpen={watchPanelOpen}
            onToggleWatchPanel={() => {
              if (!watchPanelOpen && !watchSymbolInput.trim()) {
                setWatchSymbolInput(chartPayload?.symbol || symbol || 'XAUUSD');
              }
              setWatchPanelOpen((prev) => !prev);
            }}
            watchPanelNode={renderSmartWatcherPanel(true)}
            onStart={() => {
              chartSyncLockUntilRef.current = Date.now() + 5000;
              setChartActive(true);
              setChartCountdown(60);
              void dispatchCommand('chart_start', { tf: chartTf });
            }}
            onStop={() => {
              chartSyncLockUntilRef.current = Date.now() + 5000;
              setChartActive(false);
              void dispatchCommand('chart_stop');
            }}
            onSelectTf={(tf) => {
              chartSyncLockUntilRef.current = Date.now() + 5000;
              setChartTf(tf);
              setChartCountdown(60);
              if (chartActive) {
                void dispatchCommand('chart_tf', { tf });
              } else {
                setChartActive(true);
                void dispatchCommand('chart_start', { tf });
              }
            }}
            onRefreshNow={() => {
              chartSyncLockUntilRef.current = Date.now() + 5000;
              setChartCountdown(60);
              if (!chartActive) setChartActive(true);
              void dispatchCommand('chart_refresh', { tf: chartTf });
            }}
            onFetchIndicators={() => {
              void dispatchCommand('fetch_indicators');
            }}
            onAddIndicator={(ind) => {
              const existing = activeIndicators.find((x) => x.id === ind.id);
              const next = existing
                ? activeIndicators.map((x) => (x.id === ind.id ? { ...x, visible: true } : x))
                : [
                    ...activeIndicators,
                    {
                      ...ind,
                      visible: true,
                      color: INDICATOR_COLORS[activeIndicators.length % INDICATOR_COLORS.length],
                    },
                  ];
              updateActiveIndicators(next);
              if (!chartActive) {
                chartSyncLockUntilRef.current = Date.now() + 5000;
                setChartActive(true);
                void dispatchCommand('chart_start', { tf: chartTf });
              }
            }}
            onToggleIndicator={(id) => {
              const next = activeIndicators.map((x) => (x.id === id ? { ...x, visible: !x.visible } : x));
              updateActiveIndicators(next);
            }}
            onRemoveIndicator={(id) => {
              const next = activeIndicators.filter((x) => x.id !== id);
              updateActiveIndicators(next);
            }}
            onUploadIndicatorFile={handleUploadIndicatorFile}
            uploadingIndicator={uploadingIndicator}
          />
        )}

        {/* TAB 2: Live Data & Generated File */}
        {activeTab === 'files' && (
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
            <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
              <div className="flex items-center justify-between gap-2">
                <div>
                  <h2 className="text-base font-bold text-slate-900">البيانات المجلوبة الحية</h2>
                  <div className="text-xs text-slate-500 font-mono-num">{dataItem.name} · v{dataItem.ver}</div>
                </div>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => void handleCopy(dataItem.text, 'البيانات')}
                    className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium border border-slate-300 rounded-lg hover:bg-slate-50"
                  >
                    <Copy className="w-3.5 h-3.5" />
                    <span>نسخ</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => downloadTextAsset(dataItem.text, dataItem.name)}
                    disabled={!dataItem.text}
                    className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium bg-slate-900 text-white rounded-lg hover:bg-slate-800 disabled:opacity-40"
                  >
                    <Download className="w-3.5 h-3.5" />
                    <span>تنزيل</span>
                  </button>
                </div>
              </div>
              <pre className="bg-slate-50 border border-slate-200 p-3 rounded-lg text-xs font-mono-num h-[520px] overflow-auto whitespace-pre-wrap">
                {dataItem.text || 'لا توجد بيانات مجلوبة بعد — اضغط "جلب البيانات الحية".'}
              </pre>
            </section>

            <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
              <div className="flex items-center justify-between gap-2">
                <div>
                  <h2 className="text-base font-bold text-slate-900">الملف المُرسل (.txt)</h2>
                  <div className="text-xs text-slate-500 font-mono-num">{fileItem.name} · v{fileItem.ver}</div>
                </div>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    disabled={makeFileLoading}
                    onClick={() => void runMakeFileOnly()}
                    className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium border border-slate-300 rounded-lg hover:bg-slate-50 disabled:opacity-60"
                  >
                    <FileText className="w-3.5 h-3.5" />
                    <span>{makeFileLoading ? 'جاري الإنشاء...' : 'إنشاء الآن'}</span>
                  </button>
                  <button
                    type="button"
                    disabled={internalGeminiLoading}
                    onClick={() => void runCreateFileAndShareInternalGemini()}
                    className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium bg-violet-700 text-white rounded-lg hover:bg-violet-800 disabled:opacity-50"
                  >
                    <Sparkles className="w-3.5 h-3.5" />
                    <span>{internalGeminiLoading ? 'جاري التحليل...' : 'مشاركة مع جيمناي الداخلي'}</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => downloadTextAsset(fileItem.text, fileItem.name)}
                    disabled={!fileItem.text}
                    className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium bg-emerald-700 text-white rounded-lg hover:bg-emerald-800 disabled:opacity-40"
                  >
                    <Download className="w-3.5 h-3.5" />
                    <span>تحميل الملف</span>
                  </button>
                </div>
              </div>
              <pre className="bg-slate-50 border border-slate-200 p-3 rounded-lg text-xs font-mono-num h-[520px] overflow-auto whitespace-pre-wrap">
                {fileItem.text || 'لم يتم إنشاء ملف بعد — اضغط "إنشاء الملف فقط".'}
              </pre>
            </section>
          </div>
        )}

        {/* TAB 3: Analysis Result */}
        {activeTab === 'answer' && (
          <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h2 className="text-base font-bold text-slate-900">نتيجة التحليل</h2>
                <div className="text-xs text-slate-500">{internalGeminiLabel || roomState?.label || 'Gemini الداخلي / Claude'}</div>
              </div>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  disabled={internalGeminiLoading}
                  onClick={() => void runCreateFileAndShareInternalGemini()}
                  className="inline-flex items-center gap-1.5 px-3 py-2 text-xs font-medium bg-violet-700 text-white rounded-lg hover:bg-violet-800 disabled:opacity-50"
                >
                  <Sparkles className="w-3.5 h-3.5" />
                  <span>{internalGeminiLoading ? 'جاري التحليل...' : 'إنشاء ومشاركة مع جيمناي الداخلي'}</span>
                </button>
                <button
                  type="button"
                  onClick={() => void handleCopy(answerItem.text, 'نتيجة التحليل')}
                  className="inline-flex items-center gap-1.5 px-3 py-2 text-xs font-medium border border-slate-300 rounded-lg hover:bg-slate-50"
                >
                  <Copy className="w-3.5 h-3.5" />
                  <span>نسخ النتيجة</span>
                </button>
                <button
                  type="button"
                  onClick={() => void dispatchCommand('tg_answer')}
                  className="inline-flex items-center gap-1.5 px-3 py-2 text-xs font-medium bg-slate-900 text-white rounded-lg hover:bg-slate-800"
                >
                  <Send className="w-3.5 h-3.5" />
                  <span>إرسال إلى Telegram</span>
                </button>
              </div>
            </div>
            <div className="bg-slate-50 border border-slate-200 rounded-lg p-4 min-h-[420px] whitespace-pre-wrap text-sm leading-7 text-slate-800">
              {answerItem.text || 'لا توجد نتيجة تحليل بعد — ابدأ التحليل من تبويب "لوحة التحكم الحية".'}
            </div>
          </section>
        )}

        {/* TAB 4: Live Alerts & Smart Trade Watcher */}
        {activeTab === 'alerts' && (
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
            <div className="lg:col-span-6 space-y-4">
              <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h2 className="text-base font-bold text-slate-900">🔔 شاشة التنبيهات الحية (Alerts)</h2>
                    <div className="text-xs text-slate-500">
                      التنبيهات المسجلة: {alertsList.length} · الصفقات النشطة بالمراقب: {watchActiveCount}
                    </div>
                  </div>
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => void dispatchCommand('watch_test')}
                      className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium bg-slate-900 text-white rounded-lg hover:bg-slate-800"
                    >
                      <Bell className="w-3.5 h-3.5" />
                      <span>اختبار</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => void dispatchCommand('watch_clear_alerts')}
                      className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium bg-rose-700 text-white rounded-lg hover:bg-rose-800"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                      <span>مسح السجل</span>
                    </button>
                  </div>
                </div>

                {alertsList.length === 0 ? (
                  <div className="bg-slate-50 border border-dashed border-slate-300 rounded-lg p-6 text-center text-sm text-slate-500 leading-7">
                    لا توجد تنبيهات مسجلة بعد.
                    <br />
                    عند إضافة صفقات في «المراقب الذكي» ستظهر هنا تنبيهات لمس النطاق، تحقق الشروط، الأهداف، والوقف فورياً مع إشعار صوتي.
                  </div>
                ) : (
                  <div className="space-y-3 max-h-[680px] overflow-y-auto pr-1">
                    {[...alertsList].reverse().map((item, idx) => {
                      const styleMap: Record<string, { border: string; badge: string; title: string }> = {
                        trigger: { border: 'border-emerald-300 bg-emerald-50/70', badge: 'text-emerald-800', title: '🔔 دخول الصفقة' },
                        tp: { border: 'border-teal-300 bg-teal-50/70', badge: 'text-teal-800', title: '✅ تحقق هدف' },
                        sl: { border: 'border-rose-300 bg-rose-50/70', badge: 'text-rose-800', title: '🛑 ضرب الوقف' },
                        cancel: { border: 'border-amber-300 bg-amber-50/70', badge: 'text-amber-800', title: '🚫 إلغاء صفقة' },
                        zone: { border: 'border-violet-300 bg-violet-50/70', badge: 'text-violet-800', title: '📍 لمس منطقة الدخول' },
                      };
                      const st = styleMap[item.kind] || {
                        border: 'border-sky-300 bg-sky-50/70',
                        badge: 'text-sky-800',
                        title: '🎯 تنبيه المراقب',
                      };
                      return (
                        <div key={`${item.ts}-${idx}`} className={`rounded-lg border p-3.5 space-y-2 ${st.border}`}>
                          <div className="flex items-center justify-between gap-2">
                            <span className={`text-xs font-bold ${st.badge}`}>{st.title}</span>
                            <span className="text-[11px] font-mono-num text-slate-500">{item.ts}</span>
                          </div>
                          <div className="text-sm text-slate-800 whitespace-pre-wrap leading-6">{item.text}</div>
                          <div>
                            <button
                              type="button"
                              onClick={() => void handleCopy(`${item.ts} — ${st.title}\n${item.text}`, 'التنبيه')}
                              className="inline-flex items-center gap-1 px-2.5 py-1 text-[11px] font-medium bg-white border border-slate-300 text-slate-700 rounded hover:bg-slate-50"
                            >
                              <Copy className="w-3 h-3" />
                              <span>نسخ التنبيه</span>
                            </button>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                )}
              </section>
            </div>

            <div className="lg:col-span-6">{renderSmartWatcherPanel(false)}</div>
          </div>
        )}

        {/* TAB 5: Export Studio */}
        {activeTab === 'export' && (
          <div className="space-y-6">
            <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
              <div className="bg-white border border-slate-200 rounded-xl p-5 flex flex-col justify-between space-y-4">
                <div className="space-y-2">
                  <div className="flex items-center gap-2 text-slate-900 font-bold text-base">
                    <FileCode2 className="w-5 h-5 text-sky-700" />
                    <span>ملف الكمبيوتر (Python واحد)</span>
                  </div>
                  <p className="text-sm text-slate-600 leading-6">
                    سكربت <span className="font-mono-num">smc_control_panel.py</span> كامل في ملف واحد ({EXPORT_PREVIEWS.pythonLines} سطراً)،
                    يتصل مباشرة بـ Firebase بدون إدخال أي رمز غرفة.
                  </p>
                </div>
                <div className="flex gap-2">
                  <button
                    type="button"
                    onClick={downloadPythonScript}
                    className="flex-1 inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium bg-slate-900 text-white rounded-lg hover:bg-slate-800 transition-colors"
                  >
                    <Download className="w-4 h-4" />
                    <span>تحميل .py</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleCopy(EXPORT_PREVIEWS.pythonRaw, 'كود Python')}
                    className="inline-flex items-center justify-center gap-1.5 px-3 py-2.5 text-sm font-medium border border-slate-300 text-slate-900 rounded-lg hover:bg-slate-50 transition-colors"
                  >
                    <Copy className="w-4 h-4" />
                    <span>نسخ</span>
                  </button>
                </div>
              </div>

              <div className="bg-white border border-slate-200 rounded-xl p-5 flex flex-col justify-between space-y-4">
                <div className="space-y-2">
                  <div className="flex items-center gap-2 text-slate-900 font-bold text-base">
                    <FolderArchive className="w-5 h-5 text-emerald-700" />
                    <span>مشروع GitHub الكامل (APK + Python)</span>
                  </div>
                  <p className="text-sm text-slate-600 leading-6">
                    حزمة جاهزة للرفع إلى GitHub تحتوي على مشروع Android APK + <span className="font-mono-num">.github/workflows/build-apk.yml</span> + ملف Python.
                  </p>
                </div>
                <button
                  type="button"
                  disabled={isExportingZip}
                  onClick={() => void handleZipDownload()}
                  className="w-full inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium bg-emerald-700 text-white rounded-lg hover:bg-emerald-800 transition-colors disabled:opacity-60"
                >
                  <Download className="w-4 h-4" />
                  <span>{isExportingZip ? 'جاري التجهيز...' : 'تحميل SMC-Phone-GitHub-APK.zip'}</span>
                </button>
              </div>

              <div className="bg-white border border-slate-200 rounded-xl p-5 flex flex-col justify-between space-y-4">
                <div className="space-y-2">
                  <div className="flex items-center gap-2 text-slate-900 font-bold text-base">
                    <FileCode2 className="w-5 h-5 text-indigo-700" />
                    <span>كود الهاتف في ملف واحد</span>
                  </div>
                  <p className="text-sm text-slate-600 leading-6">
                    ملف <span className="font-mono-num">MainActivity.kt</span> ({EXPORT_PREVIEWS.kotlinLines} سطراً) يتصل تلقائياً عبر الشبكة المحلية أو Firebase بدون أي رمز أو تسجيل دخول.
                  </p>
                </div>
                <button
                  type="button"
                  onClick={downloadMainActivityKt}
                  className="w-full inline-flex items-center justify-center gap-2 px-4 py-2.5 text-sm font-medium border border-slate-300 text-slate-900 rounded-lg hover:bg-slate-50 transition-colors"
                >
                  <Download className="w-4 h-4" />
                  <span>تحميل MainActivity.kt</span>
                </button>
              </div>
            </div>

            <section className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
              <h2 className="text-base font-bold text-slate-900 flex items-center gap-2">
                <Cloud className="w-5 h-5 text-slate-700" />
                <span>الربط السحابي المباشر (مفعل افتراضياً بدون تسجيل دخول)</span>
              </h2>
              <div className="grid grid-cols-1 md:grid-cols-2 gap-6 text-sm text-slate-700 leading-7">
                <ol className="list-decimal list-inside space-y-2">
                  <li>حمّل <span className="font-mono-num font-semibold">smc_control_panel.py</span> وشغّله على الكمبيوتر: <code className="font-mono-num bg-slate-100 px-1.5 py-0.5 rounded">python smc_control_panel.py</code> — سيتصل مباشرة بـ Firebase.</li>
                  <li>حمّل <span className="font-mono-num font-semibold">SMC-Phone-GitHub-APK.zip</span> وفك ضغطه ثم ارفع المحتويات إلى GitHub (يحتوي على مسار Actions لبناء الـ APK + ملف Python).</li>
                  <li>افتح تبويب <strong>Actions</strong> في GitHub وحمّل <span className="font-mono-num">app-debug.apk</span> بعد انتهاء البناء.</li>
                  <li>افتح التطبيق على هاتفك: سيتعرف تلقائياً على الشبكة المحلية أو يتصل مباشرة بـ Firebase فوراً بدون كتابة أي رمز.</li>
                </ol>

                <div className="bg-slate-50 border border-slate-200 rounded-lg p-4 space-y-2 text-xs font-mono-num" dir="ltr">
                  <div className="font-semibold text-slate-900 flex items-center gap-1.5">
                    <CheckCircle2 className="w-4 h-4 text-emerald-600" />
                    <span>Zero-Config Direct Cloud Sync</span>
                  </div>
                  <div>Project ID: {FIREBASE_META.projectId}</div>
                  <div>Database ID: {FIREBASE_META.databaseId}</div>
                  <div>Auto Channel: {DEFAULT_PAIR_CODE}</div>
                  <div>Local Bridge: HTTP :8765 + UDP :8766</div>
                </div>
              </div>
            </section>
          </div>
        )}

        {/* TAB 6: YT Macro Section */}
        {activeTab === 'ytmacro' && (
          <YtMacroSection
            onAutoCompleteReturnToSmc={() => {
              setActiveTab('control');
              showToast('🎉 اكتمل الوضع التلقائي وتم إغلاق يوتيوب والعودة لواجهة SMC');
            }}
          />
        )}

        {/* TAB 7: Merge & Share Section */}
        {activeTab === 'merge_share' && (
          <MergeShareSection
            symbol={symbol}
            promptDraft={promptDraft}
            setPromptDraft={setPromptDraft}
            presetsList={presetsList}
            selectedPreset={selectedPreset}
            setSelectedPreset={setSelectedPreset}
            copyBlockPreset={COPY_BLOCK_PRESET}
            onSavePrompt={async (text) => {
              await dispatchCommand('set_prompt', { text });
            }}
            onResetPrompt={async () => {
              await dispatchCommand('reset_prompt');
            }}
            dataItem={dataItem}
            fileItem={fileItem}
            workflowRunning={workflowRunning}
            onFetchCreateMergePrompts={runFetchCreateMergeInSection}
            onMergeLocalPromptsAndData={handleMergeLocalPromptsAndData}
            onCopy={handleCopy}
            showToast={showToast}
            setErrorMsg={setErrorMsg}
          />
        )}
      </main>
    </div>
  );
}
