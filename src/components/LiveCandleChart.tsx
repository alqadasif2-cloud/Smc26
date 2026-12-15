import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { BellRing, Clock, Eye, EyeOff, FileUp, Layers, Play, Plus, RefreshCw, RotateCcw, Square, X, ZoomIn, ZoomOut } from 'lucide-react';

export interface Mt5IndicatorMeta {
  id: string;
  name: string;
  mt5_path?: string;
  category?: 'overlay' | 'sub' | string;
  source?: string;
}

export interface ActiveChartIndicator extends Mt5IndicatorMeta {
  visible: boolean;
  color: string;
}

export interface ChartIndicatorSeries {
  id: string;
  name: string;
  mt5_path?: string;
  category?: 'overlay' | 'sub' | string;
  visible?: boolean;
  color?: string;
  style?: 'line' | 'dots' | string;
  values?: (number | null)[];
  extraLines?: { label?: string; color?: string; values: (number | null)[] }[];
  histogram?: (number | null)[];
  levels?: number[];
  min?: number;
  max?: number;
}

export interface ChartPayload {
  symbol: string;
  tf: string;
  digits: number;
  bid: number;
  ask: number;
  updated: string;
  candle_close_ts?: number;
  candles: [number, number, number, number, number, number][];
  indicators?: ChartIndicatorSeries[];
}

export interface WatchChartLevel {
  price: number;
  color: string;
  label: string;
}

export interface WatchPlanItem {
  id: string;
  symbol: string;
  side: 'buy' | 'sell' | string;
  entry?: number | null;
  zone_lo?: number | null;
  zone_hi?: number | null;
  zone_txt: string;
  sl?: number | null;
  tps: number[];
  state: string;
  state_ar: string;
  active: boolean;
  hits?: number[];
  rules_short?: string;
  entry_desc: string;
  cancel_desc: string;
  brief?: string;
  unsupported?: string[];
  notes?: string[];
  levels?: WatchChartLevel[];
  added?: number;
  src?: string;
}

export interface WatchStatePayload {
  running: boolean;
  status: string;
  next_ts: number;
  active_count: number;
  watch_tg: boolean;
  ai_ready: boolean;
  modes?: string[];
  mode_keys?: string[];
  plans: WatchPlanItem[];
  last_msg?: string;
}

export interface AlertEntry {
  ts: string;
  kind: 'trigger' | 'tp' | 'sl' | 'cancel' | 'zone' | string;
  text: string;
}

interface LiveCandleChartProps {
  payload: ChartPayload | null;
  chartActive: boolean;
  selectedTf: string;
  countdownSec: number;
  timeframes: readonly string[];
  mt5Indicators: Mt5IndicatorMeta[];
  activeIndicators: ActiveChartIndicator[];
  watchPlans?: WatchPlanItem[];
  watchActiveCount?: number;
  watchPanelOpen?: boolean;
  onToggleWatchPanel?: () => void;
  watchPanelNode?: ReactNode;
  onStart: () => void;
  onStop: () => void;
  onSelectTf: (tf: string) => void;
  onRefreshNow: () => void;
  onFetchIndicators: () => void;
  onAddIndicator: (ind: Mt5IndicatorMeta) => void;
  onToggleIndicator: (id: string) => void;
  onRemoveIndicator: (id: string) => void;
  onUploadIndicatorFile?: (file: File) => void | Promise<void>;
  uploadingIndicator?: boolean;
}

const TF_SECONDS_MAP: Record<string, number> = {
  M1: 60,
  M5: 300,
  M15: 900,
  M30: 1800,
  H1: 3600,
  H4: 14400,
  D1: 86400,
};

function formatCandleCloseCountdown(closeTs: number | undefined, tfName: string, nowSec: number, hasCandles: boolean): string {
  const tfSec = TF_SECONDS_MAP[tfName] || 900;
  let rem: number;
  if (typeof closeTs === 'number' && closeTs > 0) {
    const r = Math.floor(closeTs - nowSec);
    if (r < -(tfSec * 3)) return 'مغلق';
    rem = Math.max(0, r);
  } else {
    if (tfSec > 3600 || !hasCandles) return '';
    rem = tfSec - (nowSec % tfSec);
  }
  const h = Math.floor(rem / 3600);
  const m = Math.floor((rem % 3600) / 60);
  const s = rem % 60;
  if (h > 0) {
    return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
  }
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

export default function LiveCandleChart({
  payload,
  chartActive,
  selectedTf,
  countdownSec,
  timeframes,
  mt5Indicators,
  activeIndicators,
  watchPlans = [],
  watchActiveCount = 0,
  watchPanelOpen = false,
  onToggleWatchPanel,
  watchPanelNode,
  onStart,
  onStop,
  onSelectTf,
  onRefreshNow,
  onFetchIndicators,
  onAddIndicator,
  onToggleIndicator,
  onRemoveIndicator,
  onUploadIndicatorFile,
  uploadingIndicator = false,
}: LiveCandleChartProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const [candleWidth, setCandleWidth] = useState<number>(10);
  const [viewOffset, setViewOffset] = useState<number>(0);
  const [hoverPos, setHoverPos] = useState<{ x: number; y: number } | null>(null);
  const [selectedIndId, setSelectedIndId] = useState<string>('');
  const [showWatchTrades, setShowWatchTrades] = useState<boolean>(true);
  const [clockNowSec, setClockNowSec] = useState<number>(() => Math.floor(Date.now() / 1000));
  const dragRef = useRef<{ x: number; offset: number } | null>(null);

  const candles = payload?.candles || [];
  const digits = Math.max(0, Math.min(6, payload?.digits ?? 2));
  const bid = payload?.bid ?? 0;
  const ask = payload?.ask ?? 0;

  useEffect(() => {
    if (!candles.length) return;
    setClockNowSec(Math.floor(Date.now() / 1000));
    const t = window.setInterval(() => {
      setClockNowSec(Math.floor(Date.now() / 1000));
    }, 1000);
    return () => window.clearInterval(t);
  }, [candles.length]);

  const candleCloseCountdown = useMemo(
    () => formatCandleCloseCountdown(payload?.candle_close_ts, payload?.tf || selectedTf, clockNowSec, candles.length > 0),
    [payload?.candle_close_ts, payload?.tf, selectedTf, clockNowSec, candles.length]
  );

  useEffect(() => {
    if (mt5Indicators.length > 0 && (!selectedIndId || !mt5Indicators.some((x) => x.id === selectedIndId))) {
      setSelectedIndId(mt5Indicators[0].id);
    }
  }, [mt5Indicators, selectedIndId]);

  const visibleIndicatorSeries = useMemo(() => {
    const raw = payload?.indicators || [];
    if (!raw.length) return [];
    const activeMap = new Map(activeIndicators.map((a) => [a.id, a]));
    return raw.filter((ind) => {
      if (activeMap.size > 0) {
        const localMeta = activeMap.get(ind.id);
        return localMeta ? localMeta.visible : false;
      }
      return ind.visible !== false;
    });
  }, [payload?.indicators, activeIndicators]);

  const visibleSlice = useMemo(() => {
    if (!candles.length) return { vis: [], startIdx: 0 };
    const endIdx = Math.max(1, candles.length - viewOffset);
    const estCount = Math.max(12, Math.floor(820 / Math.max(4, candleWidth)));
    const startIdx = Math.max(0, endIdx - estCount);
    return { vis: candles.slice(startIdx, endIdx), startIdx };
  }, [candles, viewOffset, candleWidth]);

  const hoveredCandle = useMemo(() => {
    if (!candles.length) return null;
    if (!hoverPos || !canvasRef.current) return candles[candles.length - 1];
    const padL = 14;
    const idx = Math.floor((hoverPos.x - padL) / Math.max(4, candleWidth));
    if (idx >= 0 && idx < visibleSlice.vis.length) return visibleSlice.vis[idx];
    return candles[candles.length - 1];
  }, [candles, hoverPos, candleWidth, visibleSlice]);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const draw = () => {
      const rect = canvas.getBoundingClientRect();
      const dpr = window.devicePixelRatio || 1;
      const w = Math.max(320, Math.floor(rect.width));
      const h = Math.max(320, Math.floor(rect.height));
      if (canvas.width !== w * dpr || canvas.height !== h * dpr) {
        canvas.width = w * dpr;
        canvas.height = h * dpr;
      }
      const ctx = canvas.getContext('2d');
      if (!ctx) return;
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

      ctx.fillStyle = '#0B1120';
      ctx.fillRect(0, 0, w, h);

      if (!candles.length) {
        ctx.fillStyle = '#64748B';
        ctx.font = '14px sans-serif';
        ctx.textAlign = 'center';
        ctx.fillText('اضغط "عرض الرسم البياني" لنقل الشموع الحية من MT5 مباشرة', w / 2, h / 2);
        return;
      }

      const overlayInds = visibleIndicatorSeries.filter((x) => x.category !== 'sub');
      const subInds = visibleIndicatorSeries.filter(
        (x) => x.category === 'sub' && Array.isArray(x.values) && x.values.some((v) => v !== null && v !== undefined)
      );

      const padL = 14;
      const padT = 16;
      const padR = 76;
      const padB = 26;
      const plotW = Math.max(40, w - padL - padR);
      const totalPlotH = Math.max(60, h - padT - padB);
      const subGap = subInds.length > 0 ? 14 : 0;
      const mainH = subInds.length > 0 ? Math.max(50, Math.floor(totalPlotH * 0.7)) : totalPlotH;
      const subTop = padT + mainH + subGap;
      const subH = subInds.length > 0 ? Math.max(40, totalPlotH - mainH - subGap) : 0;

      const step = Math.max(4, candleWidth);
      const visCount = Math.max(8, Math.floor(plotW / step));
      const total = candles.length;
      const endIdx = Math.max(1, total - viewOffset);
      const startIdx = Math.max(0, endIdx - visCount);
      const vis = candles.slice(startIdx, endIdx);
      if (!vis.length) return;

      let hi = Math.max(...vis.map((c) => c[2]));
      let lo = Math.min(...vis.map((c) => c[3]));
      if (bid > 0 && viewOffset === 0) {
        hi = Math.max(hi, bid);
        lo = Math.min(lo, bid);
      }

      for (const ind of overlayInds) {
        const seriesList = [ind.values || [], ...(ind.extraLines || []).map((e) => e.values || [])];
        for (const s of seriesList) {
          const slen = s.length;
          if (!slen) continue;
          for (let i = 0; i < vis.length; i++) {
            const sIdx = startIdx + i - (total - slen);
            if (sIdx >= 0 && sIdx < slen) {
              const v = s[sIdx];
              if (typeof v === 'number' && Number.isFinite(v) && v > 0) {
                hi = Math.max(hi, v);
                lo = Math.min(lo, v);
              }
            }
          }
        }
      }

      let rng = hi - lo;
      if (rng <= 0) rng = Math.max(Math.abs(hi) * 0.001, 0.01);
      const pMax = hi + rng * 0.08;
      const pMin = lo - rng * 0.08;
      const pRng = Math.max(1e-9, pMax - pMin);
      const yOf = (p: number) => padT + ((pMax - p) / pRng) * mainH;

      // Grid + Price labels
      ctx.font = '11px monospace';
      ctx.textAlign = 'left';
      for (let i = 0; i <= 5; i++) {
        const frac = i / 5;
        const yy = padT + frac * mainH;
        const pv = pMax - frac * pRng;
        ctx.strokeStyle = '#1E293B';
        ctx.setLineDash([4, 4]);
        ctx.beginPath();
        ctx.moveTo(padL, yy);
        ctx.lineTo(w - padR, yy);
        ctx.stroke();
        ctx.setLineDash([]);
        ctx.fillStyle = '#94A3B8';
        ctx.fillText(pv.toFixed(digits), w - padR + 6, yy + 3);
      }

      ctx.strokeStyle = '#334155';
      ctx.beginPath();
      ctx.moveTo(w - padR, padT);
      ctx.lineTo(w - padR, h - padB);
      ctx.moveTo(padL, padT + mainH);
      ctx.lineTo(w - padR, padT + mainH);
      if (subInds.length > 0) {
        ctx.moveTo(padL, h - padB);
        ctx.lineTo(w - padR, h - padB);
      }
      ctx.stroke();

      const bodyW = Math.max(2, step * 0.64);
      const lblEvery = Math.max(1, Math.floor(vis.length / 6));
      vis.forEach((c, i) => {
        const cx = padL + (i + 0.5) * step;
        if (cx > w - padR - 2) return;
        const bull = c[4] >= c[1];
        const col = bull ? '#10B981' : '#EF4444';
        ctx.strokeStyle = col;
        ctx.fillStyle = col;
        ctx.lineWidth = 1.3;
        ctx.beginPath();
        ctx.moveTo(cx, yOf(c[2]));
        ctx.lineTo(cx, yOf(c[3]));
        ctx.stroke();

        const topY = Math.min(yOf(c[1]), yOf(c[4]));
        const botY = Math.max(Math.max(yOf(c[1]), yOf(c[4])), topY + 1.5);
        ctx.fillRect(cx - bodyW / 2, topY, bodyW, botY - topY);

        if (i % lblEvery === 0) {
          const dt = new Date(c[0] * 1000);
          const lbl =
            selectedTf === 'H4' || selectedTf === 'D1'
              ? `${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}`
              : `${String(dt.getHours()).padStart(2, '0')}:${String(dt.getMinutes()).padStart(2, '0')}`;
          ctx.fillStyle = '#94A3B8';
          ctx.textAlign = 'center';
          ctx.fillText(lbl, cx, h - 8);
        }
      });

      // Overlay Indicators
      for (const ind of overlayInds) {
        const baseColor = ind.color || '#F59E0B';
        const lines: { values: (number | null)[]; color: string }[] = [
          { values: ind.values || [], color: baseColor },
          ...(ind.extraLines || []).map((e) => ({ values: e.values || [], color: e.color || baseColor })),
        ];
        for (const line of lines) {
          const slen = line.values.length;
          if (!slen) continue;
          if (ind.style === 'dots') {
            ctx.fillStyle = line.color;
            for (let i = 0; i < vis.length; i++) {
              const cx = padL + (i + 0.5) * step;
              if (cx > w - padR - 2) break;
              const sIdx = startIdx + i - (total - slen);
              const val = sIdx >= 0 && sIdx < slen ? line.values[sIdx] : null;
              if (typeof val === 'number' && Number.isFinite(val)) {
                ctx.beginPath();
                ctx.arc(cx, yOf(val), 2.3, 0, Math.PI * 2);
                ctx.fill();
              }
            }
          } else {
            ctx.strokeStyle = line.color;
            ctx.lineWidth = 1.7;
            ctx.beginPath();
            let started = false;
            for (let i = 0; i < vis.length; i++) {
              const cx = padL + (i + 0.5) * step;
              if (cx > w - padR - 2) break;
              const sIdx = startIdx + i - (total - slen);
              const val = sIdx >= 0 && sIdx < slen ? line.values[sIdx] : null;
              if (typeof val === 'number' && Number.isFinite(val)) {
                const yy = yOf(val);
                if (!started) {
                  ctx.moveTo(cx, yy);
                  started = true;
                } else {
                  ctx.lineTo(cx, yy);
                }
              } else if (ind.style !== 'section') {
                started = false;
              }
            }
            ctx.stroke();
          }
        }
      }

      // Sub-window Indicators
      if (subInds.length > 0 && subH > 20) {
        ctx.fillStyle = '#080E1A';
        ctx.fillRect(padL, subTop, plotW, subH);
        ctx.strokeStyle = '#1E293B';
        ctx.strokeRect(padL, subTop, plotW, subH);

        subInds.forEach((sind, idxS) => {
          const scol = sind.color || '#38BDF8';
          const sVals = sind.values || [];
          const hist = sind.histogram || [];
          const extras = sind.extraLines || [];

          const allNums: number[] = [];
          for (const arr of [sVals, hist, ...extras.map((e) => e.values || [])]) {
            const alen = arr.length;
            for (let i = 0; i < vis.length; i++) {
              const si = startIdx + i - (total - alen);
              const v = si >= 0 && si < alen ? arr[si] : null;
              if (typeof v === 'number' && Number.isFinite(v)) allNums.push(v);
            }
          }

          const sMin = typeof sind.min === 'number' ? sind.min : allNums.length ? Math.min(...allNums) : 0;
          let sMax = typeof sind.max === 'number' ? sind.max : allNums.length ? Math.max(...allNums) : 100;
          if (sMax <= sMin) sMax = sMin + 1;
          const sRng = sMax - sMin;
          const syOf = (v: number) => subTop + 4 + ((sMax - v) / sRng) * Math.max(10, subH - 8);

          if (idxS === 0) {
            ctx.font = '10px monospace';
            ctx.textAlign = 'left';
            for (const lvl of sind.levels || []) {
              if (lvl >= sMin && lvl <= sMax) {
                const ly = syOf(lvl);
                ctx.strokeStyle = '#334155';
                ctx.setLineDash([3, 3]);
                ctx.beginPath();
                ctx.moveTo(padL, ly);
                ctx.lineTo(w - padR, ly);
                ctx.stroke();
                ctx.setLineDash([]);
                ctx.fillStyle = '#64748B';
                ctx.fillText(String(lvl), w - padR + 6, ly + 3);
              }
            }
            ctx.fillStyle = '#64748B';
            ctx.fillText(sMax.toFixed(1), w - padR + 6, subTop + 10);
            ctx.fillText(sMin.toFixed(1), w - padR + 6, subTop + subH - 3);
          }

          if (hist.length > 0) {
            const hlen = hist.length;
            const zeroY = syOf(Math.max(sMin, Math.min(sMax, 0)));
            for (let i = 0; i < vis.length; i++) {
              const cx = padL + (i + 0.5) * step;
              if (cx > w - padR - 2) break;
              const si = startIdx + i - (total - hlen);
              const hv = si >= 0 && si < hlen ? hist[si] : null;
              if (typeof hv === 'number' && Number.isFinite(hv)) {
                const hy = syOf(hv);
                ctx.fillStyle = hv >= 0 ? '#10B981' : '#EF4444';
                ctx.fillRect(cx - bodyW * 0.35, Math.min(hy, zeroY), Math.max(1.5, bodyW * 0.7), Math.max(1, Math.abs(hy - zeroY)));
              }
            }
          }

          const sLines = [
            { values: sVals, color: scol },
            ...extras.map((e) => ({ values: e.values || [], color: e.color || scol })),
          ];
          for (const sl of sLines) {
            const alen = sl.values.length;
            ctx.strokeStyle = sl.color;
            ctx.lineWidth = 1.5;
            ctx.beginPath();
            let started = false;
            for (let i = 0; i < vis.length; i++) {
              const cx = padL + (i + 0.5) * step;
              if (cx > w - padR - 2) break;
              const si = startIdx + i - (total - alen);
              const val = si >= 0 && si < alen ? sl.values[si] : null;
              if (typeof val === 'number' && Number.isFinite(val)) {
                const yy = syOf(val);
                if (!started) {
                  ctx.moveTo(cx, yy);
                  started = true;
                } else {
                  ctx.lineTo(cx, yy);
                }
              } else if (sind.style !== 'section') {
                started = false;
              }
            }
            ctx.stroke();
          }
        });

        ctx.fillStyle = '#94A3B8';
        ctx.font = '11px sans-serif';
        ctx.textAlign = 'left';
        ctx.fillText(subInds.map((x) => x.name).join(' | '), padL + 8, subTop + 13);
      }

      // Legend for active visible indicators
      if (visibleIndicatorSeries.length > 0) {
        let ly = padT + 14;
        ctx.font = '11px sans-serif';
        ctx.textAlign = 'left';
        for (const ind of visibleIndicatorSeries.slice(0, 6)) {
          ctx.fillStyle = ind.color || '#F59E0B';
          ctx.fillText(`● ${ind.name}`, padL + 8, ly);
          ly += 15;
        }
      }

      // Live Bid line + Candle close countdown badge
      if (bid > 0 && bid >= pMin && bid <= pMax) {
        const yb = yOf(bid);
        ctx.strokeStyle = '#38BDF8';
        ctx.setLineDash([6, 4]);
        ctx.beginPath();
        ctx.moveTo(padL, yb);
        ctx.lineTo(w - padR, yb);
        ctx.stroke();
        ctx.setLineDash([]);
        ctx.fillStyle = '#0284C7';
        ctx.fillRect(w - padR + 2, yb - 9, padR - 4, 18);
        ctx.fillStyle = '#FFFFFF';
        ctx.textAlign = 'left';
        ctx.font = '11px monospace';
        ctx.fillText(bid.toFixed(digits), w - padR + 6, yb + 4);
        if (candleCloseCountdown) {
          const cTop = Math.min(padT + mainH - 16, yb + 10);
          ctx.fillStyle = '#1E293B';
          ctx.fillRect(w - padR + 2, cTop, padR - 4, 15);
          ctx.fillStyle = '#FBBF24';
          ctx.font = 'bold 10px monospace';
          ctx.fillText(`⏱ ${candleCloseCountdown}`, w - padR + 5, cTop + 11);
        }
      } else if (candleCloseCountdown) {
        const cTop = padT + mainH - 16;
        ctx.fillStyle = '#1E293B';
        ctx.fillRect(w - padR + 2, cTop, padR - 4, 15);
        ctx.fillStyle = '#FBBF24';
        ctx.font = 'bold 10px monospace';
        ctx.textAlign = 'left';
        ctx.fillText(`⏱ ${candleCloseCountdown}`, w - padR + 5, cTop + 11);
      }

      // Draw Active Smart Trade Watcher Zones & Levels for current symbol
      if (showWatchTrades) {
        const symUp = (payload?.symbol || '').toUpperCase();
        for (const wp of watchPlans) {
          if (!wp.active || wp.symbol.toUpperCase() !== symUp) continue;
          if (wp.state === 'cancelled' || wp.state === 'done' || wp.state === 'sl') continue;
          const zlo = wp.zone_lo;
          const zhi = wp.zone_hi;
          if (typeof zlo === 'number' && typeof zhi === 'number' && zhi - zlo > 1e-9 && zhi >= pMin && zlo <= pMax) {
            const y1 = yOf(Math.min(zhi, pMax));
            const y2 = yOf(Math.max(zlo, pMin));
            ctx.fillStyle = 'rgba(124, 58, 237, 0.20)';
            ctx.fillRect(padL, y1, plotW, Math.max(2, y2 - y1));
          }
          for (const lv of wp.levels || []) {
            if (typeof lv.price !== 'number' || lv.price < pMin || lv.price > pMax) continue;
            const yy = yOf(lv.price);
            ctx.strokeStyle = lv.color || '#A78BFA';
            ctx.lineWidth = 1.6;
            ctx.setLineDash([8, 4]);
            ctx.beginPath();
            ctx.moveTo(padL, yy);
            ctx.lineTo(w - padR, yy);
            ctx.stroke();
            ctx.setLineDash([]);
            ctx.fillStyle = lv.color || '#A78BFA';
            ctx.font = 'bold 11px sans-serif';
            ctx.textAlign = 'left';
            ctx.fillText(`${lv.label} ${lv.price.toFixed(digits)}`, padL + 8, yy - 4);
          }
        }
      }

      // Crosshair
      if (hoverPos && hoverPos.x >= padL && hoverPos.x <= w - padR && hoverPos.y >= padT && hoverPos.y <= h - padB) {
        const idx = Math.min(vis.length - 1, Math.max(0, Math.floor((hoverPos.x - padL) / step)));
        const sx = padL + (idx + 0.5) * step;
        ctx.strokeStyle = '#64748B';
        ctx.setLineDash([4, 4]);
        ctx.beginPath();
        ctx.moveTo(sx, padT);
        ctx.lineTo(sx, h - padB);
        ctx.moveTo(padL, hoverPos.y);
        ctx.lineTo(w - padR, hoverPos.y);
        ctx.stroke();
        ctx.setLineDash([]);
      }
    };

    draw();
    window.addEventListener('resize', draw);
    return () => window.removeEventListener('resize', draw);
  }, [candles, digits, bid, candleWidth, viewOffset, hoverPos, selectedTf, visibleIndicatorSeries, watchPlans, payload?.symbol, showWatchTrades, candleCloseCountdown]);

  const formatTime = (sec: number) => {
    const d = new Date(sec * 1000);
    return `${d.toISOString().slice(0, 10)} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
  };

  return (
    <section className="bg-slate-950 border border-slate-800 rounded-xl p-4 space-y-3 text-slate-100">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={onStart}
            disabled={chartActive}
            className="inline-flex items-center gap-1.5 px-3.5 py-2 text-xs font-medium bg-emerald-600 text-white rounded-lg hover:bg-emerald-500 disabled:opacity-50"
          >
            <Play className="w-3.5 h-3.5" />
            <span>عرض الرسم البياني</span>
          </button>
          <button
            type="button"
            onClick={onStop}
            disabled={!chartActive}
            className="inline-flex items-center gap-1.5 px-3.5 py-2 text-xs font-medium bg-rose-600 text-white rounded-lg hover:bg-rose-500 disabled:opacity-50"
          >
            <Square className="w-3.5 h-3.5" />
            <span>إيقاف عرض الرسم البياني</span>
          </button>
          <button
            type="button"
            onClick={onRefreshNow}
            className="inline-flex items-center gap-1.5 px-3 py-2 text-xs font-medium bg-sky-700 text-white rounded-lg hover:bg-sky-600"
          >
            <RefreshCw className="w-3.5 h-3.5" />
            <span>تحديث الآن</span>
          </button>
          {onToggleWatchPanel && (
            <button
              type="button"
              onClick={onToggleWatchPanel}
              className={`inline-flex items-center gap-1.5 px-3.5 py-2 text-xs font-semibold rounded-lg transition-colors ${
                watchPanelOpen
                  ? 'bg-amber-600 text-white hover:bg-amber-500'
                  : 'bg-violet-700 text-white hover:bg-violet-600'
              }`}
            >
              <BellRing className="w-3.5 h-3.5" />
              <span>
                {watchPanelOpen
                  ? 'إغلاق المراقب الذكي'
                  : watchActiveCount > 0
                    ? `🎯 المراقب الذكي (${watchActiveCount})`
                    : '🎯 المراقب الذكي'}
              </span>
            </button>
          )}
          <button
            type="button"
            onClick={() => setShowWatchTrades((v) => !v)}
            className={`inline-flex items-center gap-1.5 px-3 py-2 text-xs font-medium rounded-lg transition-colors ${
              showWatchTrades
                ? 'bg-teal-700 text-white hover:bg-teal-600'
                : 'bg-slate-800 text-slate-300 hover:bg-slate-700'
            }`}
          >
            {showWatchTrades ? <Eye className="w-3.5 h-3.5" /> : <EyeOff className="w-3.5 h-3.5" />}
            <span>{showWatchTrades ? 'صفقات المراقب: ظاهرة' : 'صفقات المراقب: مخفية'}</span>
          </button>
        </div>

        <div className="flex flex-wrap items-center gap-1.5" dir="ltr">
          {timeframes.map((tf) => (
            <button
              key={tf}
              type="button"
              onClick={() => onSelectTf(tf)}
              className={`px-2.5 py-1.5 text-xs font-mono-num rounded-md transition-colors ${
                selectedTf === tf
                  ? 'bg-sky-600 text-white font-semibold'
                  : 'bg-slate-800 text-slate-300 hover:bg-slate-700'
              }`}
            >
              {tf}
            </button>
          ))}
        </div>

        <div className="flex items-center gap-1.5">
          <button
            type="button"
            onClick={() => setCandleWidth((w) => Math.min(36, w * 1.25))}
            className="p-2 bg-slate-800 hover:bg-slate-700 rounded-md"
            title="تكبير"
          >
            <ZoomIn className="w-3.5 h-3.5" />
          </button>
          <button
            type="button"
            onClick={() => setCandleWidth((w) => Math.max(4, w * 0.8))}
            className="p-2 bg-slate-800 hover:bg-slate-700 rounded-md"
            title="تصغير"
          >
            <ZoomOut className="w-3.5 h-3.5" />
          </button>
          <button
            type="button"
            onClick={() => {
              setViewOffset(0);
              setCandleWidth(10);
            }}
            className="p-2 bg-slate-800 hover:bg-slate-700 rounded-md"
            title="أحدث شمعة"
          >
            <RotateCcw className="w-3.5 h-3.5" />
          </button>
        </div>
      </div>

      {/* MT5 Indicators Section */}
      <div className="bg-slate-900/90 border border-slate-800 rounded-lg p-3 space-y-2.5">
        <div className="flex flex-wrap items-center gap-2">
          <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-sky-300">
            <Layers className="w-3.5 h-3.5" />
            <span>مؤشرات منصة MT5:</span>
          </span>
          <button
            type="button"
            onClick={onFetchIndicators}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium bg-sky-700 text-white rounded-md hover:bg-sky-600"
          >
            <RefreshCw className="w-3.5 h-3.5" />
            <span>جلب مؤشرات المنصة</span>
          </button>
          {onUploadIndicatorFile && (
            <>
              <input
                ref={fileInputRef}
                type="file"
                accept=".mq5,.ex5"
                className="hidden"
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  e.target.value = '';
                  if (file) void onUploadIndicatorFile(file);
                }}
              />
              <button
                type="button"
                disabled={uploadingIndicator}
                onClick={() => fileInputRef.current?.click()}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium bg-indigo-600 text-white rounded-md hover:bg-indigo-500 disabled:opacity-50"
              >
                <FileUp className="w-3.5 h-3.5" />
                <span>{uploadingIndicator ? 'جاري رفع وتشغيل المؤشر...' : 'إضافة ملف مؤشر (MQ5/EX5)'}</span>
              </button>
            </>
          )}
          <select
            value={selectedIndId}
            onChange={(e) => setSelectedIndId(e.target.value)}
            className="flex-1 min-w-[210px] px-2.5 py-1.5 text-xs bg-slate-800 border border-slate-700 text-slate-100 rounded-md"
          >
            {mt5Indicators.length === 0 ? (
              <option value="">اضغط "جلب مؤشرات المنصة" لتحميل القائمة...</option>
            ) : (
              mt5Indicators.map((ind) => (
                <option key={ind.id} value={ind.id}>
                  {ind.name} ({ind.category === 'sub' ? 'نافذة سفلية' : 'على الشموع'})
                </option>
              ))
            )}
          </select>
          <button
            type="button"
            disabled={!selectedIndId}
            onClick={() => {
              const found = mt5Indicators.find((x) => x.id === selectedIndId);
              if (found) onAddIndicator(found);
            }}
            className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium bg-teal-600 text-white rounded-md hover:bg-teal-500 disabled:opacity-40"
          >
            <Plus className="w-3.5 h-3.5" />
            <span>إظهار على المنصة واللوحة والتطبيق</span>
          </button>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {activeIndicators.length === 0 ? (
            <span className="text-[11px] text-slate-400">
              لم تتم إضافة مؤشرات بعد — عند اختيار مؤشر سيتم إظهاره على منصة MT5 وعلى لوحة الكمبيوتر وعلى هذا الرسم البياني.
            </span>
          ) : (
            activeIndicators.map((ind) => (
              <div
                key={ind.id}
                className={`inline-flex items-center gap-2 px-2.5 py-1 rounded-md border text-xs ${
                  ind.visible
                    ? 'bg-slate-800 border-slate-700 text-slate-100'
                    : 'bg-slate-900 border-slate-800 text-slate-500'
                }`}
              >
                <span
                  className="w-2.5 h-2.5 rounded-full shrink-0"
                  style={{ backgroundColor: ind.visible ? ind.color : '#475569' }}
                />
                <span className="font-medium">{ind.name}</span>
                <button
                  type="button"
                  onClick={() => onToggleIndicator(ind.id)}
                  title={ind.visible ? 'إخفاء المؤشر' : 'إظهار المؤشر'}
                  className="inline-flex items-center gap-1 px-1.5 py-0.5 rounded bg-slate-700/80 hover:bg-slate-600 text-[11px] text-slate-200"
                >
                  {ind.visible ? <Eye className="w-3 h-3" /> : <EyeOff className="w-3 h-3" />}
                  <span>{ind.visible ? 'إخفاء' : 'إظهار'}</span>
                </button>
                <button
                  type="button"
                  onClick={() => onRemoveIndicator(ind.id)}
                  title="إزالة المؤشر"
                  className="p-0.5 rounded hover:bg-rose-900/70 text-rose-400"
                >
                  <X className="w-3.5 h-3.5" />
                </button>
              </div>
            ))
          )}
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2 text-xs bg-slate-900 border border-slate-800 rounded-lg px-3 py-2">
        <div className="font-mono-num text-sky-400" dir="ltr">
          {hoveredCandle ? (
            <span>
              {payload?.symbol} ({payload?.tf || selectedTf}) | {formatTime(hoveredCandle[0])} | O:{hoveredCandle[1].toFixed(digits)} H:{hoveredCandle[2].toFixed(digits)} L:{hoveredCandle[3].toFixed(digits)} C:{hoveredCandle[4].toFixed(digits)} | Bid:{bid.toFixed(digits)} / Ask:{ask.toFixed(digits)}
            </span>
          ) : (
            <span>اسحب للتحريك، واستخدم عجلة الفأرة للتكبير والتصغير</span>
          )}
        </div>
        <div className="flex items-center gap-3">
          {candleCloseCountdown && (
            <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded bg-slate-800 text-amber-300 font-mono-num">
              <Clock className="w-3 h-3" />
              <span>الشمعة: {candleCloseCountdown}</span>
            </span>
          )}
          <div className={chartActive ? 'text-emerald-400 font-medium' : 'text-slate-400'}>
            {chartActive
              ? `بث مباشر • تحديث كل 60ث (${countdownSec}ث)`
              : 'متوقف — لا يتم نقل بيانات'}
          </div>
        </div>
      </div>

      <div className="w-full h-[520px] rounded-lg overflow-hidden border border-slate-800">
        <canvas
          ref={canvasRef}
          className="w-full h-full cursor-crosshair block"
          onMouseDown={(e) => {
            dragRef.current = { x: e.clientX, offset: viewOffset };
          }}
          onMouseMove={(e) => {
            const rect = e.currentTarget.getBoundingClientRect();
            setHoverPos({ x: e.clientX - rect.left, y: e.clientY - rect.top });
            if (dragRef.current) {
              const dx = e.clientX - dragRef.current.x;
              const shift = Math.round(dx / Math.max(4, candleWidth));
              const maxOff = Math.max(0, candles.length - 8);
              setViewOffset(Math.max(0, Math.min(maxOff, dragRef.current.offset + shift)));
            }
          }}
          onMouseUp={() => {
            dragRef.current = null;
          }}
          onMouseLeave={() => {
            dragRef.current = null;
            setHoverPos(null);
          }}
          onWheel={(e) => {
            e.preventDefault();
            setCandleWidth((w) => Math.max(4, Math.min(36, w * (e.deltaY < 0 ? 1.15 : 0.87))));
          }}
        />
      </div>
      {watchPanelOpen && watchPanelNode && (
        <div className="border-t border-slate-800 pt-3">{watchPanelNode}</div>
      )}
    </section>
  );
}
