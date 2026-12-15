export interface CapturedShot {
  id: string;
  name: string;
  dataUrl: string;
  ts: number;
}

const SHOTS_STORAGE_KEY = 'ytmacro_captured_shots';
export const SHOTS_UPDATED_EVENT = 'ytmacro-shots-updated';

let memoryFallback: CapturedShot[] = [];

function notifyUpdated(): void {
  try {
    window.dispatchEvent(new Event(SHOTS_UPDATED_EVENT));
  } catch {
    // Ignore dispatch errors
  }
}

export interface SaveVerifiedResult {
  ok: boolean;
  shot?: CapturedShot;
  reason?: string;
  shots: CapturedShot[];
}

export const ScreenshotStore = {
  load(): CapturedShot[] {
    try {
      const raw = localStorage.getItem(SHOTS_STORAGE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) {
          const valid = parsed.filter(
            (item): item is CapturedShot =>
              typeof item === 'object' &&
              item !== null &&
              typeof (item as { dataUrl?: unknown }).dataUrl === 'string' &&
              typeof (item as { name?: unknown }).name === 'string'
          );
          memoryFallback = valid;
          return valid;
        }
      }
    } catch {
      // Ignore storage read errors
    }
    return memoryFallback;
  },

  addAndVerify(dataUrl: string, label?: string | null): SaveVerifiedResult {
    const current = this.load();
    if (
      typeof dataUrl !== 'string' ||
      !dataUrl.startsWith('data:image/') ||
      dataUrl.length < 1000
    ) {
      return {
        ok: false,
        reason: 'بيانات الصورة الملتقطة غير صالحة أو فارغة',
        shots: current,
      };
    }

    const safeLabel = (label || '')
      .trim()
      .replace(/[\\/:*?"<>|\s]+/g, '_')
      .replace(/^_+|_+$/g, '')
      .slice(0, 40);
    const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
    const name = safeLabel ? `YTMacro_${safeLabel}_${stamp}.png` : `YTMacro_${stamp}.png`;
    const entry: CapturedShot = {
      id: `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`,
      name,
      dataUrl,
      ts: Date.now(),
    };
    const next = [entry, ...current].slice(0, 30);
    this.saveAll(next);

    const verifiedList = this.load();
    const persisted = verifiedList.find(
      (item) => item.id === entry.id && item.dataUrl === dataUrl && item.dataUrl.length >= 1000
    );
    if (!persisted) {
      return {
        ok: false,
        reason: 'تعذّر التحقق من حفظ الصورة في ذاكرة المتصفح',
        shots: current,
      };
    }

    return {
      ok: true,
      shot: persisted,
      shots: verifiedList,
    };
  },

  add(dataUrl: string, label?: string | null): CapturedShot[] {
    return this.addAndVerify(dataUrl, label).shots;
  },

  remove(id: string): CapturedShot[] {
    const next = this.load().filter((s) => s.id !== id);
    this.saveAll(next);
    return next;
  },

  clear(): CapturedShot[] {
    this.saveAll([]);
    return [];
  },

  saveAll(list: CapturedShot[]): void {
    memoryFallback = list;
    let candidate = list;
    while (candidate.length >= 0) {
      try {
        localStorage.setItem(SHOTS_STORAGE_KEY, JSON.stringify(candidate));
        break;
      } catch {
        if (candidate.length === 0) break;
        candidate = candidate.slice(0, candidate.length - 1);
      }
    }
    notifyUpdated();
  },
};
