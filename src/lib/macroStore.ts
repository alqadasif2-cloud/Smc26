export type StrokeType = 'gesture' | 'open_url' | 'shot_next';

export interface Stroke {
  x1: number;
  y1: number;
  x2: number;
  y2: number;
  dur: number;
  gap: number;
  type?: StrokeType;
  url?: string;
}

const STORAGE_KEY = 'macros_all';

function readAll(): Record<string, Stroke[]> {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw);
    if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
      return {};
    }
    return parsed as Record<string, Stroke[]>;
  } catch {
    return {};
  }
}

function writeAll(all: Record<string, Stroke[]>): void {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(all));
  } catch {
    // Ignore storage quota errors
  }
}

function sanitizeStroke(raw: unknown): Stroke | null {
  if (typeof raw !== 'object' || raw === null) return null;
  const o = raw as Record<string, unknown>;
  const x1 = Number(o.x1);
  const y1 = Number(o.y1);
  const x2 = Number(o.x2);
  const y2 = Number(o.y2);
  const dur = Number(o.dur);
  const gap = Number(o.gap);
  if ([x1, y1, x2, y2, dur, gap].some((n) => Number.isNaN(n))) return null;
  const rawType = o.type;
  const type: StrokeType =
    rawType === 'open_url' || rawType === 'shot_next' ? rawType : 'gesture';
  const url = typeof o.url === 'string' ? o.url : undefined;
  return {
    x1: Math.min(1, Math.max(0, x1)),
    y1: Math.min(1, Math.max(0, y1)),
    x2: Math.min(1, Math.max(0, x2)),
    y2: Math.min(1, Math.max(0, y2)),
    dur: Math.min(60000, Math.max(1, Math.round(dur))),
    gap: Math.max(0, Math.round(gap)),
    type,
    ...(url ? { url } : {}),
  };
}

export const MacroStore = {
  names(): string[] {
    return Object.keys(readAll()).sort();
  },

  count(name: string): number {
    return readAll()[name]?.length ?? 0;
  },

  save(name: string, list: Stroke[]): void {
    const all = readAll();
    all[name] = list.map((s) => ({
      x1: Number(s.x1.toFixed(4)),
      y1: Number(s.y1.toFixed(4)),
      x2: Number(s.x2.toFixed(4)),
      y2: Number(s.y2.toFixed(4)),
      dur: Math.round(s.dur),
      gap: Math.round(s.gap),
      type: s.type ?? 'gesture',
      ...(s.url ? { url: s.url } : {}),
    }));
    writeAll(all);
  },

  load(name: string): Stroke[] {
    const arr = readAll()[name];
    if (!Array.isArray(arr)) return [];
    return arr.map(sanitizeStroke).filter((s): s is Stroke => s !== null);
  },

  delete(name: string): void {
    const all = readAll();
    delete all[name];
    writeAll(all);
  },

  exportAll(): string {
    return JSON.stringify(readAll(), null, 2);
  },

  importJson(rawJson: string): number {
    const parsed = JSON.parse(rawJson);
    if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
      throw new Error('صيغة JSON غير صالحة');
    }
    const all = readAll();
    let imported = 0;
    for (const [name, list] of Object.entries(parsed)) {
      if (!Array.isArray(list)) continue;
      const strokes = list.map(sanitizeStroke).filter((s): s is Stroke => s !== null);
      all[name] = strokes;
      imported++;
    }
    writeAll(all);
    return imported;
  },
};

export function isSwipeStroke(s: Stroke, width: number, height: number): boolean {
  const dx = Math.abs(s.x2 * width - s.x1 * width);
  const dy = Math.abs(s.y2 * height - s.y1 * height);
  return dx > 12 || dy > 12;
}
