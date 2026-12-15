import { useEffect, useState } from 'react';
import JSZip from 'jszip';
import {
  Copy,
  Download,
  FileText,
  FolderArchive,
  Image as ImageIcon,
  Layers,
  Plus,
  RefreshCw,
  RotateCcw,
  Save,
  Share2,
  Trash2,
} from 'lucide-react';
import { downloadTextAsset } from '../utils/exportStudio';
import {
  CapturedShot,
  SHOTS_UPDATED_EVENT,
  ScreenshotStore,
} from '../lib/screenshotStore';

interface MergeShareSectionProps {
  symbol: string;
  promptDraft: string;
  setPromptDraft: React.Dispatch<React.SetStateAction<string>>;
  presetsList: string[];
  selectedPreset: string;
  setSelectedPreset: (v: string) => void;
  copyBlockPreset: string;
  onSavePrompt: (text: string) => Promise<void>;
  onResetPrompt: () => Promise<void>;
  dataItem: { name: string; text: string; ver: number };
  fileItem: { name: string; text: string; ver: number };
  workflowRunning: boolean;
  onFetchCreateMergePrompts: () => Promise<void>;
  onMergeLocalPromptsAndData: () => void;
  onCopy: (text: string, label: string) => Promise<void>;
  showToast: (msg: string) => void;
  setErrorMsg: (msg: string) => void;
}

function dataUrlToBlob(dataUrl: string): Blob {
  const parts = dataUrl.split(',');
  const mimeMatch = parts[0]?.match(/:(.*?);/);
  const mime = mimeMatch ? mimeMatch[1] : 'image/png';
  const bstr = atob(parts[1] || '');
  const u8 = new Uint8Array(bstr.length);
  for (let i = 0; i < bstr.length; i++) {
    u8[i] = bstr.charCodeAt(i);
  }
  return new Blob([u8], { type: mime });
}

export default function MergeShareSection({
  symbol,
  promptDraft,
  setPromptDraft,
  presetsList,
  selectedPreset,
  setSelectedPreset,
  copyBlockPreset,
  onSavePrompt,
  onResetPrompt,
  dataItem,
  fileItem,
  workflowRunning,
  onFetchCreateMergePrompts,
  onMergeLocalPromptsAndData,
  onCopy,
  showToast,
  setErrorMsg,
}: MergeShareSectionProps) {
  const [shots, setShots] = useState<CapturedShot[]>(() => ScreenshotStore.load());
  const [sharingBusy, setSharingBusy] = useState(false);

  useEffect(() => {
    const sync = () => setShots(ScreenshotStore.load());
    sync();
    window.addEventListener(SHOTS_UPDATED_EVENT, sync);
    window.addEventListener('storage', sync);
    return () => {
      window.removeEventListener(SHOTS_UPDATED_EVENT, sync);
      window.removeEventListener('storage', sync);
    };
  }, []);

  const buildEffectiveFileContent = (): { name: string; text: string } => {
    const cleanFileText = fileItem.text.trim();
    if (cleanFileText) {
      return {
        name: fileItem.name || `SMC_${symbol}_merged.txt`,
        text: fileItem.text,
      };
    }
    const cleanPrompt = promptDraft.trim();
    const cleanData = dataItem.text.trim();
    if (!cleanPrompt && !cleanData) {
      return { name: `SMC_${symbol}_merged.txt`, text: '' };
    }
    const sections: string[] = [];
    if (cleanPrompt) {
      sections.push(`=== الأوامر والتعليمات ===\n${cleanPrompt}`);
    }
    if (cleanData) {
      sections.push(`=== البيانات المجلوبة (${symbol}) ===\n${cleanData}`);
    }
    return {
      name: `SMC_${symbol}_merged.txt`,
      text: sections.join('\n\n'),
    };
  };

  const buildBundleZip = async (mergedName: string, mergedText: string, images: CapturedShot[]) => {
    const zip = new JSZip();
    if (mergedText.trim()) {
      zip.file(mergedName, mergedText);
    }
    images.forEach((shot, idx) => {
      const safeFileName = shot.name || `YTMacro_shot_${idx + 1}.png`;
      zip.file(`images/${safeFileName}`, dataUrlToBlob(shot.dataUrl));
    });
    const blob = await zip.generateAsync({ type: 'blob' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `SMC_${symbol}_With_YTMacro_Shots.zip`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  };

  const handleMergeAndShareWithImages = async () => {
    setErrorMsg('');
    const effective = buildEffectiveFileContent();
    if (!effective.text.trim() && shots.length === 0) {
      setErrorMsg('لا يوجد ملف مدمج ولا صور من YT Macro بعد — أنشئ الملف أو التقط صوراً من YT Macro أولاً.');
      return;
    }

    setSharingBusy(true);
    try {
      const filesToShare: File[] = [];
      if (effective.text.trim()) {
        const txtBlob = new Blob([effective.text], { type: 'text/plain;charset=utf-8' });
        filesToShare.push(new File([txtBlob], effective.name, { type: 'text/plain' }));
      }
      shots.forEach((shot, idx) => {
        const imgBlob = dataUrlToBlob(shot.dataUrl);
        const imgName = shot.name || `YTMacro_shot_${idx + 1}.png`;
        filesToShare.push(new File([imgBlob], imgName, { type: imgBlob.type || 'image/png' }));
      });

      const nav = navigator as Navigator & {
        canShare?: (data: ShareData) => boolean;
      };

      if (typeof nav.share === 'function' && (!nav.canShare || nav.canShare({ files: filesToShare }))) {
        await nav.share({
          title: `SMC (${symbol}) + YT Macro`,
          text: `ملف الأوامر والبيانات (${effective.name}) مع ${shots.length} صورة من YT Macro`,
          files: filesToShare,
        });
        showToast(`✅ تمت مشاركة الملف مع ${shots.length} صورة بنجاح`);
        return;
      }

      // Fallback when Web Share API with files is unavailable in desktop/iframe browsers
      await buildBundleZip(effective.name, effective.text, shots);
      showToast(
        `📦 تم دمج الملف مع ${shots.length} صورة وتنزيلها كحزمة ZIP جاهزة للمشاركة`
      );
    } catch (err) {
      if (err instanceof Error && err.name === 'AbortError') {
        return;
      }
      // If navigator.share failed (e.g., iframe restriction), fall back to ZIP download
      try {
        await buildBundleZip(effective.name, effective.text, shots);
        showToast(
          `📦 تم دمج الملف مع ${shots.length} صورة وتنزيلها كحزمة ZIP جاهزة للمشاركة`
        );
      } catch (zipErr) {
        setErrorMsg(zipErr instanceof Error ? zipErr.message : String(zipErr));
      }
    } finally {
      setSharingBusy(false);
    }
  };

  const handleDownloadMergedZip = async () => {
    setErrorMsg('');
    const effective = buildEffectiveFileContent();
    if (!effective.text.trim() && shots.length === 0) {
      setErrorMsg('لا يوجد ملف ولا صور للدمج بعد.');
      return;
    }
    setSharingBusy(true);
    try {
      await buildBundleZip(effective.name, effective.text, shots);
      showToast(`📦 تم تنزيل حزمة الدمج (${shots.length} صورة + الملف النصي)`);
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setSharingBusy(false);
    }
  };

  const effectiveFile = buildEffectiveFileContent();

  return (
    <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
      {/* Column 1: Prompts & Fetch+Create+Merge */}
      <div className="lg:col-span-6 space-y-6">
        <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className="text-base font-bold text-slate-900">1) القسم الخاص بالأوامر</h2>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => void onSavePrompt(promptDraft)}
                className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium bg-slate-900 text-white rounded-lg hover:bg-slate-800"
              >
                <Save className="w-3.5 h-3.5" />
                <span>حفظ الأوامر</span>
              </button>
              <button
                type="button"
                onClick={() => void onResetPrompt()}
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
                  <option key={p} value={p}>
                    {p}
                  </option>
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
                  ? `${promptDraft.trim()}\n${copyBlockPreset}`
                  : copyBlockPreset;
                setPromptDraft(next);
                void onSavePrompt(next);
              }}
              className="w-full text-right px-3 py-2 text-xs font-medium bg-amber-50 border border-amber-200 text-amber-900 rounded-lg hover:bg-amber-100 transition-colors"
            >
              + إضافة تنسيق التعليمة الجاهزة للنسخ (Code Block) إلى الأوامر وحفظها
            </button>
          )}

          <textarea
            rows={8}
            value={promptDraft}
            onChange={(e) => setPromptDraft(e.target.value)}
            placeholder="اكتب أو عدّل الأوامر التي سيتم دمجها مع البيانات المجلوبة..."
            className="w-full p-3 text-sm border border-slate-300 rounded-lg bg-slate-50 focus:outline-none focus:ring-2 focus:ring-slate-900"
          />
        </section>

        <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
          <div className="space-y-1">
            <h2 className="text-base font-bold text-slate-900">2) جلب البيانات وإنشاء ملف ودمج الأوامر</h2>
            <p className="text-xs text-slate-500">
              يحفظ الأوامر الحالية ثم يجلب البيانات الحية من المنصة وينشئ الملف المدمج (.txt) جاهزاً للمشاركة.
            </p>
          </div>

          <div className="flex flex-wrap gap-2.5">
            <button
              type="button"
              disabled={workflowRunning}
              onClick={() => void onFetchCreateMergePrompts()}
              className="flex-1 min-w-[230px] inline-flex items-center justify-center gap-2 px-4 py-3 text-sm font-semibold bg-sky-700 text-white rounded-lg hover:bg-sky-800 disabled:opacity-50 transition-colors"
            >
              <RefreshCw className={`w-4 h-4 ${workflowRunning ? 'animate-spin' : ''}`} />
              <span>
                {workflowRunning
                  ? 'جاري جلب البيانات ودمج الأوامر...'
                  : 'جلب البيانات وإنشاء ملف ودمج الأوامر'}
              </span>
            </button>

            <button
              type="button"
              onClick={onMergeLocalPromptsAndData}
              className="inline-flex items-center justify-center gap-2 px-4 py-3 text-xs font-semibold border border-slate-300 bg-white text-slate-800 rounded-lg hover:bg-slate-50 transition-colors"
              title="دمج الأوامر المكتوبة أعلاه مع آخر بيانات مجلوبة على الجهاز فوراً"
            >
              <Layers className="w-4 h-4 text-slate-700" />
              <span>دمج محلي فوري</span>
            </button>
          </div>
        </section>
      </div>

      {/* Column 2: Merged File Preview + YT Macro Images Merge & Share */}
      <div className="lg:col-span-6 space-y-6">
        <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <ImageIcon className="w-5 h-5 text-red-600" />
              <h2 className="text-base font-bold text-slate-900">
                3) دمج الملف مع صور YT Macro ({shots.length}) ومشاركتها
              </h2>
            </div>
            {shots.length > 0 && (
              <button
                type="button"
                onClick={() => setShots(ScreenshotStore.clear())}
                className="inline-flex items-center gap-1 px-2.5 py-1 text-xs font-medium text-rose-700 bg-rose-50 border border-rose-200 rounded-lg hover:bg-rose-100"
              >
                <Trash2 className="w-3.5 h-3.5" />
                <span>مسح الصور</span>
              </button>
            )}
          </div>

          {shots.length === 0 ? (
            <div className="text-xs text-slate-500 bg-slate-50 border border-dashed border-slate-300 rounded-lg p-4 text-center">
              لا توجد صور ملتقطة من YT Macro بعد — افتح تبويب YT Macro وشغّل الوضع التلقائي أو زر اللقطة 📷 لتظهر هنا تلقائياً.
            </div>
          ) : (
            <div className="flex gap-2.5 overflow-x-auto pb-1">
              {shots.map((shot) => (
                <div
                  key={shot.id}
                  className="relative shrink-0 rounded-lg overflow-hidden border border-slate-300 bg-black w-32"
                >
                  <img
                    src={shot.dataUrl}
                    alt={shot.name}
                    className="h-20 w-full object-cover"
                  />
                  <button
                    type="button"
                    onClick={() => setShots(ScreenshotStore.remove(shot.id))}
                    className="absolute top-1 left-1 w-5 h-5 rounded-full bg-black/75 text-white text-[10px] flex items-center justify-center hover:bg-rose-600"
                    title="إزالة الصورة"
                  >
                    ✕
                  </button>
                  <div className="bg-slate-900 text-white text-[10px] px-1.5 py-1 truncate" dir="ltr">
                    {shot.name}
                  </div>
                </div>
              ))}
            </div>
          )}

          <div className="flex flex-wrap gap-2.5">
            <button
              type="button"
              disabled={sharingBusy}
              onClick={() => void handleMergeAndShareWithImages()}
              className="flex-1 min-w-[230px] inline-flex items-center justify-center gap-2 px-4 py-3 text-sm font-semibold bg-emerald-700 text-white rounded-lg hover:bg-emerald-800 disabled:opacity-50 transition-colors"
            >
              <Share2 className="w-4 h-4" />
              <span>
                {sharingBusy
                  ? 'جاري تجهيز الدمج والمشاركة...'
                  : `دمج الملف مع الصور (${shots.length}) ومشاركتها`}
              </span>
            </button>

            <button
              type="button"
              disabled={sharingBusy}
              onClick={() => void handleDownloadMergedZip()}
              className="inline-flex items-center justify-center gap-2 px-4 py-3 text-xs font-semibold border border-slate-300 bg-white text-slate-800 rounded-lg hover:bg-slate-50 disabled:opacity-50 transition-colors"
            >
              <FolderArchive className="w-4 h-4 text-emerald-700" />
              <span>تنزيل ZIP</span>
            </button>
          </div>
        </section>

        <section className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h3 className="text-sm font-bold text-slate-900 flex items-center gap-1.5">
                <FileText className="w-4 h-4 text-slate-600" />
                <span>معاينة الملف المدمج: {effectiveFile.name}</span>
              </h3>
              <p className="text-[11px] text-slate-500 font-mono-num">
                {effectiveFile.text
                  ? `${effectiveFile.text.length.toLocaleString()} حرف`
                  : 'لم يتم إنشاء ملف مدمج بعد'}
              </p>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                disabled={!effectiveFile.text}
                onClick={() => downloadTextAsset(effectiveFile.text, effectiveFile.name)}
                className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium bg-slate-900 text-white rounded-lg hover:bg-slate-800 disabled:opacity-40"
              >
                <Download className="w-3.5 h-3.5" />
                <span>حفظ .txt</span>
              </button>
              <button
                type="button"
                disabled={!effectiveFile.text}
                onClick={() => void onCopy(effectiveFile.text, 'الملف المدمج')}
                className="inline-flex items-center gap-1 px-3 py-1.5 text-xs font-medium border border-slate-300 rounded-lg hover:bg-slate-50 disabled:opacity-40"
              >
                <Copy className="w-3.5 h-3.5" />
                <span>نسخ</span>
              </button>
            </div>
          </div>
          <pre
            className="bg-slate-950 text-slate-100 text-xs font-mono-num p-4 rounded-lg h-80 overflow-auto whitespace-pre-wrap"
            dir="ltr"
          >
            {effectiveFile.text || 'اضغط "جلب البيانات وإنشاء ملف ودمج الأوامر" أو "دمج محلي فوري" لعرض الملف المدمج هنا...'}
          </pre>
        </section>
      </div>
    </div>
  );
}
