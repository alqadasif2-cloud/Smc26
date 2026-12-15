# -*- coding: utf-8 -*-
"""
SMC Control Panel + Gemini / Claude  (ملف واحد - لا يحتاج أي ملفات خارجية)
---------------------------------------------------------------------------
التشغيل:  python smc_control_panel.py
المتطلبات: pip install MetaTrader5 pandas numpy requests   (tkinter مدمجة مع بايثون)

سير العمل:
 1) تفتح لوحة التحكم ثم تتصل بمنصة MT5 تلقائياً.
 2) زر "جلب البيانات الحية" يحلل الفريمات المحددة ويعرض النتائج في اللوحة.
 3) زر "إنشاء الملف وإرساله للمزوّد" ينشئ ملف .txt (الأوامر + البيانات) ويرسله إلى المزوّد المختار:
    Gemini أو Claude (عبر API) أو Claude Code مباشرة بدون API، ويمكنك إيقاف الطلب بزر ⏹ في أي لحظة.
 4) تظهر النتيجة مرتبة في اللوحة، مع إرسالها إلى Telegram (يدوي أو تلقائي). زر "مشاركة" لحفظ الملف أو إرساله بلوتوث.
 5) المستقبل الخارجي موجود في الكود لكنه معلّق (EXTERNAL_RECEIVER_ENABLED = False).
 6) الربط مع تطبيق الأندرويد (SMC Phone) واللوحة السحابية:
    - محلي (نفس الواي فاي - اكتشاف تلقائي عبر UDP 8766 + HTTP 8765)
    - Firebase Firestore (مفعّل افتراضياً ومربوط بقاعدة بيانات واحدة جاهزة بدون أي إعداد يدوي)
    يختار تطبيق الهاتف القناة المتاحة تلقائياً (المحلي أولاً إن كان على نفس الشبكة، وإلا Firebase).
"""
import os
import re
import ast
import copy
import math
import json
import time
import queue
import zlib
import hmac
import socket
import secrets
import platform
import logging
import shutil
import base64
import bisect
import subprocess
import threading
from datetime import datetime, timedelta, timezone
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs

import tkinter as tk
from tkinter import ttk, messagebox, filedialog, colorchooser

import MetaTrader5 as mt5
import pandas as pd
import numpy as np
import requests

# --------------------------
# Config
# --------------------------
SCRIPT_DIR = Path(__file__).resolve().parent if "__file__" in globals() else Path.cwd()
SETTINGS_PATH = SCRIPT_DIR / "smc_panel_settings.json"   # يُنشأ تلقائياً (إعدادات اللوحة)
REQUESTS_DIR = SCRIPT_DIR / "gemini_requests"            # تُحفظ فيه ملفات txt المُرسلة

SYMBOL = "XAUUSD"
MIN_BARS = 300
VOL_BIN_COUNT = 40
HV_MULTIPLIER = 2.0
PIVOT_LENGTH = 30
PIVOT_LOOKBACK = 3
SLOPE_MULTIPLIER = 1.0
FIB_DEPTH = 100
DEVIATION_MULT = 3.0
ATR_PERIOD = 10
VWAP_WINDOW_BARS = 50
MAX_TICKS_FETCH = 100000
ADX_PERIOD = 14
D1_CANDLES_LIMIT = 400
DELTA_WINDOW_MIN = 15

DEFAULT_DELTA_PCT_TRIGGER = 12.0
DEFAULT_TICK_RATE_MULT = 2.5
DEFAULT_VOLUME_SPIKE_MULT = 3.0
XAU_DELTA_PCT_TRIGGER = 20.0
XAU_TICK_RATE_MULT = 3.0
XAU_VOLUME_SPIKE_MULT = 4.0

EXTERNAL_RECEIVER_ENABLED = False

# --------------------------
# إعدادات Firebase الافتراضية (قاعدة البيانات المشتركة الجاهزة)
# --------------------------
DEFAULT_FB_PROJECT_ID = "gen-lang-client-0819396986"
DEFAULT_FB_DATABASE_ID = "ai-studio-remotecontrolsyn-df2f1204-af22-4100-8861-97c8a605fa68"
DEFAULT_FB_API_KEY = "AIzaSyCtdkKUAcEa5pZjKxxk1t9HayIq_Pi-ehw"
DEFAULT_FB_URL = f"firestore://{DEFAULT_FB_PROJECT_ID}/{DEFAULT_FB_DATABASE_ID}"
DEFAULT_PAIR_CODE = "SMC-AUTO-BRIDGE"
DEFAULT_INTERNAL_AI_URL = "https://ais-pre-5as3ie4knpzuvhxk3weepk-38839718891.europe-west3.run.app/api/gemini/analyze"

# --------------------------
# مزوّدو التحليل
# --------------------------
PROV_GEMINI = "Gemini"
PROV_CLAUDE_API = "Claude (عبر API)"
PROV_CLAUDE_CLI = "Claude Code (مباشر بدون API)"
PROVIDERS = [PROV_GEMINI, PROV_CLAUDE_API, PROV_CLAUDE_CLI]

GEMINI_DEFAULT_MODEL = "gemini-flash-latest"
GEMINI_PREFERRED = ["gemini-flash-latest", "gemini-pro-latest", "gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"]
GEMINI_MODELS_FALLBACK = list(GEMINI_PREFERRED)
CLAUDE_DEFAULT_MODEL = "claude-sonnet-5-5"
CLAUDE_PREFERRED = ["claude-sonnet-5-5", "claude-haiku-5-5", "claude-sonnet-4-5", "claude-opus-5-5"]
CLAUDE_MODELS_FALLBACK = ["claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5", "claude-sonnet-4-5"]

SAUDI_TZ = timezone(timedelta(hours=3))
TF_MAP = {
    "M1": mt5.TIMEFRAME_M1, "M5": mt5.TIMEFRAME_M5, "M15": mt5.TIMEFRAME_M15,
    "M30": mt5.TIMEFRAME_M30, "H1": mt5.TIMEFRAME_H1, "H4": mt5.TIMEFRAME_H4,
    "D1": mt5.TIMEFRAME_D1,
}

DEFAULT_PROMPTS_TEMPLATE = """أنت محلل فني محترف في {asset} وخبير في SMC وتدفق الأوامر.
المطلوب:
1. قم بتحليل البيانات الحية الموجودة أسفل هذا الملف وأعطني صفقة (شراء أو بيع أو لا صفقة) إن وجدت فرصة مناسبة.
2. حدّد: نقطة الدخول، وقف الخسارة، الهدف الأول والثاني والثالث، نسبة العائد/المخاطرة، ودرجة الثقة من 100.
3. اشرح سبب الصفقة بإيجاز مع توافق الفريمات وADX وVWAP وOrder Block والسيولة وفيبوناتشي وحالة الاختراق الكاذب.
4. اذكر شروط إلغاء الصفقة وأي تحذيرات.
5. إن لم تكن هناك فرصة واضحة فقل ذلك صراحة ولا تخترع صفقة.
6. اكتب الإجابة بالعربية وبتنسيق مرتب: عناوين، قوائم نقطية، وجدول مختصر للصفقة، واجعل النتيجة النهائية وتفاصيل الصفقة داخل تعليمة (Code Block) واضحة وجاهزة للنسخ بضغطة واحدة."""


def asset_label(symbol):
    u = str(symbol or "").upper()
    return f"الذهب ({symbol})" if ("XAU" in u or "GOLD" in u) else str(symbol)


def default_prompts(symbol):
    return DEFAULT_PROMPTS_TEMPLATE.replace("{asset}", asset_label(symbol))


def swap_symbol_in_text(text, old, new):
    if not old or old == new:
        return text
    pats = sorted({asset_label(old), str(old)}, key=len, reverse=True)
    rx = re.compile("|".join(re.escape(p) for p in pats))
    return rx.sub(lambda mm: asset_label(new) if mm.group(0) == asset_label(old) else str(new), text)


PRESET_PROMPTS = [
    "اجعل النتيجة النهائية وتفاصيل الصفقة داخل تعليمة (Code Block) واضحة وجاهزة للنسخ بضغطة واحدة.",
    "حدّد أقرب مناطق الدعم والمقاومة وأهم مستويات السيولة.",
    "قيّم قوة الاتجاه على كل الفريمات باستخدام ADX وDI.",
    "ابحث عن اختراقات كاذبة أو فخاخ سيولة في البيانات.",
    "أعطني خطة سكالبينج قصيرة على M1/M5.",
    "أعطني خطة سوينغ على H1/H4.",
    "قيّم المخاطر وحجم المركز المناسب لحساب 1000 دولار.",
]

INDICATOR_PALETTE = [
    "#F59E0B", "#38BDF8", "#A855F7", "#EC4899", "#22C55E",
    "#FB7185", "#14B8A6", "#EAB308", "#60A5FA", "#F97316",
]

BUILTIN_MT5_INDICATORS = [
    {"id": "EMA_20", "name": "EMA (20)", "mt5_path": "Examples\\Moving Average", "category": "overlay", "source": "builtin"},
    {"id": "EMA_50", "name": "EMA (50)", "mt5_path": "Examples\\Moving Average", "category": "overlay", "source": "builtin"},
    {"id": "EMA_200", "name": "EMA (200)", "mt5_path": "Examples\\Moving Average", "category": "overlay", "source": "builtin"},
    {"id": "SMA_10", "name": "SMA (10)", "mt5_path": "Examples\\Moving Average", "category": "overlay", "source": "builtin"},
    {"id": "SMA_20", "name": "SMA (20)", "mt5_path": "Examples\\Moving Average", "category": "overlay", "source": "builtin"},
    {"id": "SMA_50", "name": "SMA (50)", "mt5_path": "Examples\\Moving Average", "category": "overlay", "source": "builtin"},
    {"id": "SMA_100", "name": "SMA (100)", "mt5_path": "Examples\\Moving Average", "category": "overlay", "source": "builtin"},
    {"id": "SMA_200", "name": "SMA (200)", "mt5_path": "Examples\\Moving Average", "category": "overlay", "source": "builtin"},
    {"id": "BB_20", "name": "Bollinger Bands (20, 2)", "mt5_path": "Examples\\BB", "category": "overlay", "source": "builtin"},
    {"id": "VWAP_50", "name": "VWAP (50)", "mt5_path": "", "category": "overlay", "source": "builtin"},
    {"id": "SAR", "name": "Parabolic SAR", "mt5_path": "Examples\\ParabolicSAR", "category": "overlay", "source": "builtin"},
    {"id": "ENV_14", "name": "Envelopes (14)", "mt5_path": "Examples\\Envelopes", "category": "overlay", "source": "builtin"},
    {"id": "ICHIMOKU", "name": "Ichimoku Kinko Hyo", "mt5_path": "Examples\\Ichimoku", "category": "overlay", "source": "builtin"},
    {"id": "PIVOT", "name": "Pivot Points", "mt5_path": "", "category": "overlay", "source": "builtin"},
    {"id": "RSI_14", "name": "RSI (14)", "mt5_path": "Examples\\RSI", "category": "sub", "source": "builtin"},
    {"id": "MACD", "name": "MACD (12, 26, 9)", "mt5_path": "Examples\\MACD", "category": "sub", "source": "builtin"},
    {"id": "ADX_14", "name": "ADX (14)", "mt5_path": "Examples\\ADX", "category": "sub", "source": "builtin"},
    {"id": "ATR_14", "name": "ATR (14)", "mt5_path": "Examples\\ATR", "category": "sub", "source": "builtin"},
    {"id": "STOCH_14", "name": "Stochastic (14, 3, 3)", "mt5_path": "Examples\\Stochastic", "category": "sub", "source": "builtin"},
    {"id": "CCI_14", "name": "CCI (14)", "mt5_path": "Examples\\CCI", "category": "sub", "source": "builtin"},
    {"id": "WPR_14", "name": "Williams %R (14)", "mt5_path": "Examples\\WPR", "category": "sub", "source": "builtin"},
    {"id": "MOM_14", "name": "Momentum (14)", "mt5_path": "Examples\\Momentum", "category": "sub", "source": "builtin"},
]

_SUB_IND_RE = re.compile(
    r'(rsi|macd|adx|atr|stoch|cci|wpr|williams|momentum|mfi|obv|volume|osc|osma|ao\b|ac\b|bears|bulls|demarker|force|rvi|trix|chaikin)',
    re.I,
)


_DP_CACHE = {"p": None, "t": 0.0}


def _mt5_data_dir():
    if _DP_CACHE["p"] is not None and time.time() - _DP_CACHE["t"] < 60:
        return _DP_CACHE["p"]
    try:
        ti = mt5.terminal_info()
        if ti and getattr(ti, "data_path", ""):
            _DP_CACHE["p"] = Path(ti.data_path)
            _DP_CACHE["t"] = time.time()
            return _DP_CACHE["p"]
    except Exception:
        pass
    return None


def _mt5_install_dir():
    try:
        ti = mt5.terminal_info()
        if ti and getattr(ti, "path", ""):
            return Path(ti.path)
    except Exception:
        pass
    return None


CUSTOM_IND_SKIP_FOLDERS = {"examples"}
CUSTOM_PICK_PLACEHOLDER = "— اختر من مؤشراتي —"
CHART_FETCH_BARS = 1000
CHART_RIGHT_MARGIN_BARS = 12
_MQ5_META = {}
EXTRA_IND_ROOTS = []
_LAST_DISCOVERY = {"roots": [], "custom": 0, "others": [], "imported": 0}


def _norm_ind_root(p):
    p = Path(p)
    for cand in (p / "MQL5" / "Indicators", p / "Indicators", p):
        if cand.exists():
            return cand
    return None


def _foreign_roots(dp, ip, extra_roots):
    """مجلدات خارج MQL5\\Indicators قد يحفظ فيها MetaEditor مؤشراتك (Experts/Scripts + منصات MT5 أخرى)."""
    out = []
    def add(p):
        try:
            if p.exists() and p not in out:
                out.append(p)
        except Exception:
            pass
    for base in (dp, ip):
        if base:
            add(base / "MQL5" / "Experts")
            add(base / "MQL5" / "Scripts")
    for ep in extra_roots:
        p = Path(ep)
        for cand in (p / "MQL5" / "Experts", p / "Experts", p / "MQL5" / "Scripts"):
            add(cand)
    try:
        tb = Path(os.environ.get("APPDATA", "")) / "MetaQuotes" / "Terminal"
        if tb.exists():
            for t in tb.iterdir():
                if dp and t.resolve() == Path(dp).resolve():
                    continue
                for sub in ("Indicators", "Experts"):
                    add(t / "MQL5" / sub)
    except Exception:
        pass
    return out


def _import_foreign_indicators(dp, foreign, found, seen_paths):
    """ينسخ أي مؤشر (يحتوي #property indicator_*) من تلك المجلدات إلى Indicators\\SMC_Imported ليستطيع iCustom تحميله."""
    if dp is None:
        return 0
    n = 0
    dest_dir = Path(dp) / "MQL5" / "Indicators" / "SMC_Imported"
    for root in foreign:
        try:
            for f in root.rglob("*.mq5"):
                if "examples" in [x.lower() for x in f.relative_to(root).parts[:-1]]:
                    continue
                meta = _parse_mq5_source(f)
                if not meta or not meta.get("is_indicator"):
                    continue
                stem = f.stem
                rel = "SMC_Imported\\" + stem
                key = rel.lower()
                try:
                    dest_dir.mkdir(parents=True, exist_ok=True)
                    d_mq = dest_dir / (stem + ".mq5")
                    if not d_mq.exists() or d_mq.stat().st_mtime < f.stat().st_mtime:
                        shutil.copy2(f, d_mq)
                    ex_src = f.with_suffix(".ex5")
                    d_ex = dest_dir / (stem + ".ex5")
                    if ex_src.exists() and (not d_ex.exists() or d_ex.stat().st_mtime < ex_src.stat().st_mtime):
                        shutil.copy2(ex_src, d_ex)
                except Exception as e:
                    logger.error("import indicator %s: %s", f, e)
                    continue
                if key in seen_paths:
                    continue
                rec = found.setdefault(key, {"rel": rel, "ex5": False, "mq5": None})
                rec["ex5"] = rec["ex5"] or d_ex.exists()
                rec["mq5"] = rec["mq5"] or d_mq
                n += 1
        except Exception as e:
            logger.error("scan foreign %s: %s", root, e)
    return n


def _other_terminal_roots(scanned):
    out = []
    try:
        base = Path(os.environ.get("APPDATA", "")) / "MetaQuotes" / "Terminal"
        if base.exists():
            sc = {str(x).lower() for x in scanned}
            for t in base.iterdir():
                r = t / "MQL5" / "Indicators"
                if r.exists() and str(r).lower() not in sc:
                    n = sum(1 for f in r.rglob("*") if f.suffix.lower() in (".ex5", ".mq5")
                            and "examples" not in [x.lower() for x in f.relative_to(r).parts[:-1]])
                    if n:
                        out.append(f"{r} ({n})")
    except Exception:
        pass
    return out

_MQL_COLOR_MAP = {
    "clrBlack": "#000000", "clrWhite": "#FFFFFF", "clrRed": "#FF0000", "clrGreen": "#008000",
    "clrBlue": "#0000FF", "clrYellow": "#FFFF00", "clrOrange": "#FFA500", "clrLime": "#00FF00",
    "clrAqua": "#00FFFF", "clrMagenta": "#FF00FF", "clrFuchsia": "#FF00FF", "clrGray": "#808080",
    "clrSilver": "#C0C0C0", "clrGold": "#FFD700", "clrDodgerBlue": "#1E90FF", "clrDeepSkyBlue": "#00BFFF",
    "clrOrangeRed": "#FF4500", "clrCrimson": "#DC143C", "clrTomato": "#FF6347", "clrSteelBlue": "#4682B4",
    "clrRoyalBlue": "#4169E1", "clrPurple": "#800080", "clrViolet": "#EE82EE", "clrDarkOrange": "#FF8C00",
    "clrForestGreen": "#228B22", "clrLimeGreen": "#32CD32", "clrSeaGreen": "#2E8B57", "clrTeal": "#008080",
    "clrNavy": "#000080", "clrMaroon": "#800000", "clrOlive": "#808000", "clrBrown": "#A52A2A",
    "clrPink": "#FFC0CB", "clrHotPink": "#FF69B4", "clrDeepPink": "#FF1493", "clrCoral": "#FF7F50",
    "clrSalmon": "#FA8072", "clrKhaki": "#F0E68C", "clrTurquoise": "#40E0D0", "clrDarkGray": "#A9A9A9",
    "clrLightGray": "#D3D3D3", "clrDimGray": "#696969", "clrGoldenrod": "#DAA520", "clrIndigo": "#4B0082",
    "clrBlueViolet": "#8A2BE2", "clrSpringGreen": "#00FF7F", "clrDarkGreen": "#006400",
    "clrDarkBlue": "#00008B", "clrDarkRed": "#8B0000", "clrFireBrick": "#B22222", "clrLightBlue": "#ADD8E6",
    "clrLightGreen": "#90EE90", "clrSkyBlue": "#87CEEB", "clrChartreuse": "#7FFF00",
    "clrYellowGreen": "#9ACD32", "clrOrchid": "#DA70D6", "clrSienna": "#A0522D", "clrPeru": "#CD853F",
    "clrMediumSeaGreen": "#3CB371", "clrMediumPurple": "#9370DB", "clrSlateBlue": "#6A5ACD",
}

_DRAW_BUF_COUNT = {
    "DRAW_NONE": 1, "DRAW_LINE": 1, "DRAW_SECTION": 1, "DRAW_HISTOGRAM": 1, "DRAW_ARROW": 1,
    "DRAW_ZIGZAG": 2, "DRAW_FILLING": 2, "DRAW_HISTOGRAM2": 2, "DRAW_BARS": 4, "DRAW_CANDLES": 4,
    "DRAW_COLOR_LINE": 2, "DRAW_COLOR_SECTION": 2, "DRAW_COLOR_HISTOGRAM": 2, "DRAW_COLOR_ARROW": 2,
    "DRAW_COLOR_ZIGZAG": 3, "DRAW_COLOR_HISTOGRAM2": 3, "DRAW_COLOR_BARS": 5, "DRAW_COLOR_CANDLES": 5,
}

_TF_SECONDS = {"M1": 60, "M5": 300, "M15": 900, "M30": 1800, "H1": 3600, "H4": 14400, "D1": 86400}


def _format_candle_countdown(close_ts, tf_name):
    tf_sec = _TF_SECONDS.get(tf_name, 900)
    now = time.time()
    if close_ts and close_ts > 0:
        rem = int(round(close_ts - now))
        if rem <= 0:
            if (-rem) < tf_sec * 3:
                rem = tf_sec - ((-rem) % tf_sec)
            else:
                return "مغلق"
    else:
        rem = tf_sec - (int(now) % tf_sec)
    if rem >= 3600:
        h = rem // 3600
        m = (rem % 3600) // 60
        s = rem % 60
        return f"{h:02d}:{m:02d}:{s:02d}"
    return f"{rem // 60:02d}:{rem % 60:02d}"


def _find_metaeditor_exe():
    candidates = []
    ip = _mt5_install_dir()
    if ip:
        candidates.append(ip)
    dp = _mt5_data_dir()
    if dp:
        candidates.extend([dp, dp.parent])
    for pf in (os.environ.get("ProgramFiles", ""), os.environ.get("ProgramFiles(x86)", "")):
        if pf:
            for d in Path(pf).glob("*MetaTrader*"):
                candidates.append(d)
    for base in candidates:
        if not base or not Path(base).exists():
            continue
        for nm in ("metaeditor64.exe", "MetaEditor64.exe", "metaeditor.exe"):
            ed = Path(base) / nm
            if ed.exists():
                return ed
    return None


def _compile_mq5_file(mq5_path, timeout=15):
    ed = _find_metaeditor_exe()
    if not ed:
        return False, "لم يتم العثور على MetaEditor64.exe"
    try:
        subprocess.run(
            [str(ed), f"/compile:{mq5_path}", "/log"],
            capture_output=True,
            timeout=timeout,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0) if os.name == "nt" else 0,
        )
        ex5 = Path(mq5_path).with_suffix(".ex5")
        if ex5.exists():
            return True, ""
        log_f = Path(mq5_path).with_suffix(".log")
        msg = _read_text_smart(log_f).strip()[-300:] if log_f.exists() else "فشل الترجمة إلى .ex5"
        return False, msg
    except Exception as e:
        return False, str(e)


def _mql_color_to_hex(tok):
    t = (tok or "").strip().strip(";")
    if not t or t in ("clrNONE", "CLR_NONE"):
        return None
    m = re.match(r"C'\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*'$", t)
    if m:
        r, g, b = (min(255, int(x)) for x in m.groups())
        return "#%02X%02X%02X" % (r, g, b)
    if t in _MQL_COLOR_MAP:
        return _MQL_COLOR_MAP[t]
    if re.match(r"(0x[0-9A-Fa-f]+|\d+)$", t):
        v = int(t, 16) if t.lower().startswith("0x") else int(t)
        return "#%02X%02X%02X" % (v & 255, (v >> 8) & 255, (v >> 16) & 255)
    return None


def _read_text_smart(path):
    try:
        raw = Path(path).read_bytes()
    except Exception:
        return ""
    if raw[:2] in (b"\xff\xfe", b"\xfe\xff"):
        return raw.decode("utf-16", errors="ignore")
    if raw[:3] == b"\xef\xbb\xbf":
        return raw[3:].decode("utf-8", errors="ignore")
    if raw[:400].count(b"\x00") > 20:
        return raw.decode("utf-16-le", errors="ignore")
    return raw.decode("utf-8", errors="ignore")


def _parse_mq5_source(path):
    """يقرأ خصائص #property من كود المؤشر (.mq5) لمعرفة نافذته وألوانه وعدد خطوطه."""
    txt = _read_text_smart(path)
    if not txt:
        return None
    props = {}
    for line in txt.splitlines():
        s = line.split("//", 1)[0].strip()
        if not s.startswith("#property"):
            continue
        parts = s.split(None, 2)
        if len(parts) < 2:
            continue
        props.setdefault(parts[1].strip(), parts[2].strip() if len(parts) > 2 else "")

    def _num(v):
        try:
            return float(str(v).split()[0])
        except Exception:
            return None

    meta = {"is_indicator": any(k.startswith("indicator_") for k in props),
            "separate": "indicator_separate_window" in props, "plots": None, "buffers": None,
            "labels": {}, "colors": {}, "types": {}, "min": None, "max": None, "levels": []}
    n = _num(props.get("indicator_plots"))
    if n:
        meta["plots"] = int(n)
    n = _num(props.get("indicator_buffers"))
    if n:
        meta["buffers"] = int(n)
    meta["min"] = _num(props.get("indicator_minimum"))
    meta["max"] = _num(props.get("indicator_maximum"))
    for key, val in props.items():
        m = re.match(r"indicator_(label|color|type|level)(\d+)$", key)
        if not m:
            continue
        kind, k = m.group(1), int(m.group(2))
        if kind == "label":
            meta["labels"][k] = val.strip().strip('"')
        elif kind == "color":
            mc = re.match(r"\s*(C'[^']*'|[^,\s]+)", val)
            hx = _mql_color_to_hex(mc.group(1)) if mc else None
            if hx:
                meta["colors"][k] = hx
        elif kind == "type":
            meta["types"][k] = (val.split()[0].upper() if val.strip() else "")
        else:
            lv = _num(val)
            if lv is not None:
                meta["levels"].append(lv)
    if not meta["plots"]:
        ks = list(meta["labels"]) + list(meta["colors"]) + list(meta["types"])
        if ks:
            meta["plots"] = max(ks)
    return meta


def _plan_plots(meta, n_buf):
    plots = int((meta or {}).get("plots") or 0)
    if plots <= 0:
        return None
    plan, cur = [], 0
    for k in range(1, plots + 1):
        t = (meta["types"].get(k) or "DRAW_LINE").upper()
        cnt = _DRAW_BUF_COUNT.get(t, 1)
        if t == "DRAW_NONE":
            cur += cnt
            continue
        if cur >= n_buf:
            break
        base = t.replace("DRAW_COLOR_", "DRAW_")
        kind, idxs = "line", [cur]
        if base in ("DRAW_BARS", "DRAW_CANDLES"):
            idxs = [cur + 3]
        elif base in ("DRAW_HISTOGRAM", "DRAW_HISTOGRAM2"):
            kind = "hist"
        elif base == "DRAW_ARROW":
            kind = "dots"
        elif base == "DRAW_SECTION":
            kind = "section"
        elif base == "DRAW_ZIGZAG":
            kind, idxs = "section", [cur, cur + 1]
        elif base == "DRAW_FILLING":
            idxs = [cur, cur + 1]
        for bi in idxs:
            if bi < n_buf:
                plan.append({"buf": bi, "kind": kind, "label": meta["labels"].get(k, ""), "color": meta["colors"].get(k)})
        cur += cnt
    return plan


def discover_mt5_indicators():
    out = []
    seen_ids = set()
    seen_paths = set()

    for item in BUILTIN_MT5_INDICATORS:
        out.append(dict(item))
        seen_ids.add(item["id"])
        if item["mt5_path"]:
            seen_paths.add(item["mt5_path"].replace("/", "\\").lower())

    roots = []
    dp = _mt5_data_dir()
    ip = _mt5_install_dir()
    if dp and (dp / "MQL5" / "Indicators").exists():
        roots.append(dp / "MQL5" / "Indicators")
    if ip and (ip / "MQL5" / "Indicators").exists() and (not dp or ip != dp):
        roots.append(ip / "MQL5" / "Indicators")

    for ep in list(EXTRA_IND_ROOTS):
        r = _norm_ind_root(ep)
        if r and r not in roots:
            roots.append(r)
    found = {}
    for root in roots:
        try:
            for f in root.rglob("*"):
                suf = f.suffix.lower()
                if suf not in (".ex5", ".mq5"):
                    continue
                rel_str = str(f.relative_to(root).with_suffix("")).replace("/", "\\")
                key = rel_str.lower()
                if key in seen_paths:
                    continue
                rec = found.setdefault(key, {"rel": rel_str, "ex5": False, "mq5": None})
                if suf == ".ex5":
                    rec["ex5"] = True
                else:
                    rec["mq5"] = f
        except Exception as e:
            logger.error("discover_mt5_indicators scan: %s", e)

    imported = _import_foreign_indicators(dp, _foreign_roots(dp, ip, EXTRA_IND_ROOTS), found, seen_paths)
    custom, examples = [], []
    for key in sorted(found):
        rec = found[key]
        rel_str = rec["rel"]
        parts = rel_str.split("\\")
        top = parts[0].lower() if len(parts) > 1 else ""
        is_custom = top not in CUSTOM_IND_SKIP_FOLDERS
        meta = _parse_mq5_source(rec["mq5"]) if rec["mq5"] else None
        base = re.sub(r'[^A-Za-z0-9_]+', '_', rel_str).strip("_")[:48]
        if not base or not rel_str.isascii():
            crc = format(zlib.crc32(rel_str.lower().encode("utf-8")) & 0xffffffff, "08x")
            base = (base[:36] + "_" if base else "") + crc
        safe_id = "MT5_" + base
        n = 2
        while safe_id in seen_ids:
            safe_id = f"{safe_id[:56]}_{n}"
            n += 1
        seen_ids.add(safe_id)
        if meta is not None:
            cat = "sub" if meta.get("separate") else "overlay"
            _MQ5_META[safe_id] = meta
        else:
            cat = "sub" if _SUB_IND_RE.search(rel_str) else "overlay"
        entry = {"id": safe_id, "name": "", "mt5_path": rel_str, "category": cat, "source": "mt5",
                 "group": "custom" if is_custom else "examples", "_stem": parts[-1], "_folder": " / ".join(parts[:-1])}
        (custom if is_custom else examples).append((entry, rec["ex5"]))

    stems = {}
    for e, _ in custom:
        stems[e["_stem"].lower()] = stems.get(e["_stem"].lower(), 0) + 1
    final_custom, final_ex = [], []
    for e, has_ex5 in custom:
        nm = e["_stem"] if stems[e["_stem"].lower()] == 1 else (f"{e['_folder']} / {e['_stem']}" if e["_folder"] else e["_stem"])
        e["name"] = nm + ("" if has_ex5 else " (غير مترجم)")
        final_custom.append(e)
    for e, _ in examples:
        e["name"] = "MT5: " + (e["_folder"] + " / " if e["_folder"] else "") + e["_stem"]
        final_ex.append(e)
    for e in final_custom + final_ex:
        e.pop("_stem", None)
        e.pop("_folder", None)
    final_custom.sort(key=lambda x: x["name"].lower())
    final_ex.sort(key=lambda x: x["name"].lower())
    out.extend(final_custom[:300])
    out.extend(final_ex[:150])
    _LAST_DISCOVERY.update({"roots": [str(r) for r in roots], "custom": len(final_custom), "imported": imported,
                            "others": _other_terminal_roots(roots)})
    return out


_MQL5_BRIDGE_SERVICE = r"""//+------------------------------------------------------------------+
//| SMC_Indicator_Bridge.mq5 (Auto-generated by SMC Control Panel)   |
//| v2: exports indicator buffers + MT5 chart mirror (indicators and |
//|     objects) + heartbeat / status files used for diagnostics     |
//+------------------------------------------------------------------+
#property service
#property strict

#define BRIDGE_VER           2
#define MAX_INDS             24
#define MAX_BUFS             8
#define MIR_MAX_BUFS         16
#define MIR_MAX_OBJS         700
#define EXPORT_BARS          1000
#define MIRROR_TO_MT5_CHART  true

string g_last_spec = "";
string g_sym = "";
string g_tf  = "M15";
int    g_cnt = 0;
string g_ids[MAX_INDS];
int    g_handles[MAX_INDS];
string g_status = "";
string g_add_name[];
long   g_add_chart[];
int    g_add_win[];

ENUM_TIMEFRAMES TfFromString(string tf)
{
   if(tf == "M1")  return PERIOD_M1;
   if(tf == "M5")  return PERIOD_M5;
   if(tf == "M15") return PERIOD_M15;
   if(tf == "M30") return PERIOD_M30;
   if(tf == "H1")  return PERIOD_H1;
   if(tf == "H4")  return PERIOD_H4;
   if(tf == "D1")  return PERIOD_D1;
   return PERIOD_M15;
}

string TfToString(ENUM_TIMEFRAMES p)
{
   if(p == PERIOD_M1)  return "M1";
   if(p == PERIOD_M5)  return "M5";
   if(p == PERIOD_M15) return "M15";
   if(p == PERIOD_M30) return "M30";
   if(p == PERIOD_H1)  return "H1";
   if(p == PERIOD_H4)  return "H4";
   if(p == PERIOD_D1)  return "D1";
   return "OTHER";
}

int CreateBuiltinHandle(string sym, ENUM_TIMEFRAMES tf, string id, string mt5_path)
{
   if(StringFind(id, "EMA_") == 0) {
      int p = (int)StringToInteger(StringSubstr(id, 4));
      if(p <= 0) p = 20;
      return iMA(sym, tf, p, 0, MODE_EMA, PRICE_CLOSE);
   }
   if(StringFind(id, "SMA_") == 0) {
      int p = (int)StringToInteger(StringSubstr(id, 4));
      if(p <= 0) p = 20;
      return iMA(sym, tf, p, 0, MODE_SMA, PRICE_CLOSE);
   }
   if(id == "BB_20")      return iBands(sym, tf, 20, 0, 2.0, PRICE_CLOSE);
   if(id == "SAR")        return iSAR(sym, tf, 0.02, 0.2);
   if(id == "ENV_14")     return iEnvelopes(sym, tf, 14, 0, MODE_SMA, PRICE_CLOSE, 0.1);
   if(id == "ICHIMOKU")   return iIchimoku(sym, tf, 9, 26, 52);
   if(id == "RSI_14")     return iRSI(sym, tf, 14, PRICE_CLOSE);
   if(id == "MACD")       return iMACD(sym, tf, 12, 26, 9, PRICE_CLOSE);
   if(id == "ADX_14")     return iADX(sym, tf, 14);
   if(id == "ATR_14")     return iATR(sym, tf, 14);
   if(id == "STOCH_14")   return iStochastic(sym, tf, 14, 3, 3, MODE_SMA, STO_LOWHIGH);
   if(id == "CCI_14")     return iCCI(sym, tf, 14, PRICE_TYPICAL);
   if(id == "WPR_14")     return iWPR(sym, tf, 14);
   if(id == "MOM_14")     return iMomentum(sym, tf, 14, PRICE_CLOSE);
   if(StringLen(mt5_path) > 0) return iCustom(sym, tf, mt5_path);
   return INVALID_HANDLE;
}

void ClearMirrored()
{
   for(int i = ArraySize(g_add_name) - 1; i >= 0; i--)
      ChartIndicatorDelete(g_add_chart[i], g_add_win[i], g_add_name[i]);
   ArrayResize(g_add_name, 0);
   ArrayResize(g_add_chart, 0);
   ArrayResize(g_add_win, 0);
}

void ReleaseAll()
{
   for(int i = 0; i < g_cnt; i++)
      if(g_handles[i] != INVALID_HANDLE) IndicatorRelease(g_handles[i]);
   g_cnt = 0;
}

void WaitReady(int h)
{
   for(int k = 0; k < 40; k++) {
      if(BarsCalculated(h) > 0) return;
      Sleep(100);
   }
}

// returns the number of exported buffers (0 = nothing exported)
int ExportHandle(int h, string id)
{
   string content = "#" + g_sym + "|" + g_tf + "|" + IntegerToString((long)iTime(g_sym, TfFromString(g_tf), 0)) + "\n";
   int nb = 0;
   for(int b = 0; b < MAX_BUFS; b++) {
      double buf[];
      ArraySetAsSeries(buf, false);
      int copied = CopyBuffer(h, b, 0, EXPORT_BARS, buf);
      if(copied <= 0) break;
      string line = "";
      for(int i = 0; i < copied; i++) {
         if(i > 0) line += ",";
         if(buf[i] == EMPTY_VALUE || !MathIsValidNumber(buf[i]) || MathAbs(buf[i]) > 1.0e12)
            line += "null";
         else
            line += DoubleToString(buf[i], 8);
      }
      content += line + "\n";
      nb++;
   }
   if(nb == 0) return 0;
   int fh = FileOpen("smc_ind_buf_" + id + ".txt", FILE_WRITE|FILE_TXT|FILE_ANSI|FILE_SHARE_READ);
   if(fh == INVALID_HANDLE) return nb;
   FileWriteString(fh, content);
   FileClose(fh);
   return nb;
}

void MirrorToChart(int h, string cat)
{
   ENUM_TIMEFRAMES want = TfFromString(g_tf);
   long cid = ChartFirst();
   long matched = -1;
   long anysym = -1;
   while(cid >= 0) {
      if(ChartSymbol(cid) == g_sym) {
         if(ChartPeriod(cid) == want) { matched = cid; break; }
         if(anysym < 0) anysym = cid;
      }
      cid = ChartNext(cid);
   }
   if(matched < 0) matched = anysym;
   if(matched < 0) matched = ChartOpen(g_sym, want);
   if(matched < 0) return;
   int sub = (cat == "sub") ? (int)ChartGetInteger(matched, CHART_WINDOWS_TOTAL) : 0;
   if(!ChartIndicatorAdd(matched, sub, h)) return;
   int tot = ChartIndicatorsTotal(matched, sub);
   if(tot <= 0) return;
   int k = ArraySize(g_add_name);
   ArrayResize(g_add_name, k + 1);
   ArrayResize(g_add_chart, k + 1);
   ArrayResize(g_add_win, k + 1);
   g_add_name[k]  = ChartIndicatorName(matched, sub, tot - 1);
   g_add_chart[k] = matched;
   g_add_win[k]   = sub;
}

void ApplySpec(string content)
{
   string lines[];
   int n = StringSplit(content, '\n', lines);
   g_sym = "";
   g_tf  = "M15";
   g_cnt = 0;
   g_status = "";
   if(n <= 0) return;
   for(int i = 0; i < n; i++) {
      string ln = lines[i];
      StringTrimRight(ln);
      StringTrimLeft(ln);
      if(StringLen(ln) == 0) continue;
      string cols[];
      int c = StringSplit(ln, '|', cols);
      if(c < 7) continue;
      if(g_sym == "") {
         g_sym = cols[0];
         g_tf  = cols[1];
         SymbolSelect(g_sym, true);
      }
      string id = cols[2];
      if(id == "NONE") continue;
      if(cols[6] != "1") continue;
      if(g_cnt >= MAX_INDS) break;
      ResetLastError();
      int h = CreateBuiltinHandle(g_sym, TfFromString(g_tf), id, cols[4]);
      if(h == INVALID_HANDLE) {
         g_status += id + "|badhandle|" + IntegerToString(GetLastError()) + "\n";
         continue;
      }
      g_ids[g_cnt] = id;
      g_handles[g_cnt] = h;
      g_cnt++;
      WaitReady(h);
      if(MIRROR_TO_MT5_CHART) MirrorToChart(h, cols[5]);
   }
}

//------------------------- heartbeat / status / flag -----------------
void WriteAlive()
{
   int fh = FileOpen("smc_bridge_alive.txt", FILE_WRITE|FILE_TXT|FILE_ANSI|FILE_SHARE_READ);
   if(fh == INVALID_HANDLE) return;
   FileWriteString(fh, IntegerToString(BRIDGE_VER) + "|" + IntegerToString((long)TimeLocal()));
   FileClose(fh);
}

void WriteStatus(string st)
{
   int fh = FileOpen("smc_ind_status.txt", FILE_WRITE|FILE_TXT|FILE_ANSI|FILE_SHARE_READ);
   if(fh == INVALID_HANDLE) return;
   FileWriteString(fh, st);
   FileClose(fh);
}

bool ReadMirrorFlag()
{
   int fh = FileOpen("smc_mirror_flag.txt", FILE_READ|FILE_TXT|FILE_ANSI|FILE_SHARE_READ|FILE_SHARE_WRITE);
   if(fh == INVALID_HANDLE) return false;
   string s = FileReadString(fh);
   FileClose(fh);
   StringTrimLeft(s);
   StringTrimRight(s);
   return (s == "1");
}

//------------------------- MT5 chart mirror --------------------------
bool IsBridgeAdded(long cid, int win, string name)
{
   for(int i = 0; i < ArraySize(g_add_name); i++)
      if(g_add_chart[i] == cid && g_add_win[i] == win && g_add_name[i] == name) return true;
   return false;
}

long FindMirrorChart(string sym, ENUM_TIMEFRAMES tf, bool &exact)
{
   long cid = ChartFirst();
   long other = -1;
   exact = false;
   while(cid >= 0) {
      if(ChartSymbol(cid) == sym) {
         if(ChartPeriod(cid) == tf) { exact = true; return cid; }
         if(other < 0) other = cid;
      }
      cid = ChartNext(cid);
   }
   return other;
}

bool ObjShownOnTf(long flags, ENUM_TIMEFRAMES p)
{
   long f = 0;
   if(p == PERIOD_M1)       f = OBJ_PERIOD_M1;
   else if(p == PERIOD_M5)  f = OBJ_PERIOD_M5;
   else if(p == PERIOD_M15) f = OBJ_PERIOD_M15;
   else if(p == PERIOD_M30) f = OBJ_PERIOD_M30;
   else if(p == PERIOD_H1)  f = OBJ_PERIOD_H1;
   else if(p == PERIOD_H4)  f = OBJ_PERIOD_H4;
   else if(p == PERIOD_D1)  f = OBJ_PERIOD_D1;
   else return true;
   return ((flags & f) != 0);
}

string ObjTag(long type)
{
   if(type == OBJ_VLINE) return "V";
   if(type == OBJ_HLINE) return "H";
   if(type == OBJ_TREND || type == OBJ_ARROWED_LINE) return "T";
   if(type == OBJ_RECTANGLE) return "R";
   if(type == OBJ_TEXT) return "X";
   if(type == OBJ_ARROW) return "A";
   if(type == OBJ_ARROW_UP || type == OBJ_ARROW_BUY) return "AU";
   if(type == OBJ_ARROW_DOWN || type == OBJ_ARROW_SELL) return "AD";
   return "";
}

string CleanTxt(string s)
{
   StringReplace(s, "|", "/");
   StringReplace(s, "\r", " ");
   StringReplace(s, "\n", " ");
   return s;
}

void ExportMirror()
{
   string sym = g_sym;
   if(sym == "") {
      long c0 = ChartFirst();
      if(c0 < 0) return;
      sym = ChartSymbol(c0);
   }
   ENUM_TIMEFRAMES want = TfFromString(g_tf);
   bool exact = false;
   long cid = FindMirrorChart(sym, want, exact);
   int fh = FileOpen("smc_mt5_mirror.txt", FILE_WRITE|FILE_TXT|FILE_UNICODE|FILE_SHARE_READ);
   if(fh == INVALID_HANDLE) return;
   string ver = IntegerToString(BRIDGE_VER);
   if(cid < 0) {
      FileWriteString(fh, "#MIR|" + ver + "|" + sym + "|" + g_tf + "|0|NOCHART|" + g_tf + "\r\n#END\r\n");
      FileClose(fh);
      return;
   }
   ENUM_TIMEFRAMES cp = ChartPeriod(cid);
   if(!exact) {
      FileWriteString(fh, "#MIR|" + ver + "|" + sym + "|" + TfToString(cp) + "|0|PERIOD|" + g_tf + "\r\n#END\r\n");
      FileClose(fh);
      return;
   }
   FileWriteString(fh, "#MIR|" + ver + "|" + sym + "|" + TfToString(cp) + "|" +
                   IntegerToString((long)iTime(sym, cp, 0)) + "|OK|" + g_tf + "\r\n");

   // ---- indicators on every window of the MT5 chart ----
   int wins = (int)ChartGetInteger(cid, CHART_WINDOWS_TOTAL);
   for(int w = 0; w < wins; w++) {
      int tot = ChartIndicatorsTotal(cid, w);
      for(int k = 0; k < tot; k++) {
         string nm = ChartIndicatorName(cid, w, k);
         if(StringLen(nm) == 0) continue;
         if(IsBridgeAdded(cid, w, nm)) continue;
         int h = ChartIndicatorGet(cid, w, nm);
         if(h == INVALID_HANDLE) continue;
         string blk = "";
         int nb = 0;
         for(int b = 0; b < MIR_MAX_BUFS; b++) {
            double buf[];
            ArraySetAsSeries(buf, false);
            int copied = CopyBuffer(h, b, 0, EXPORT_BARS, buf);
            if(copied <= 0) break;
            string line = "";
            bool has_data = false;
            for(int i = 0; i < copied; i++) {
               if(i > 0) line += ",";
               if(buf[i] == EMPTY_VALUE || !MathIsValidNumber(buf[i]) || MathAbs(buf[i]) > 1.0e12) continue;
               has_data = true;
               line += DoubleToString(buf[i], 8);
            }
            blk += "B|" + IntegerToString(b) + "|" + (has_data ? line : "") + "\r\n";
            nb++;
         }
         IndicatorRelease(h);
         FileWriteString(fh, "I|" + IntegerToString(w) + "|" + CleanTxt(nm) + "|" + IntegerToString(nb) + "\r\n" + blk);
      }
   }

   // ---- chart objects (main window only) ----
   int tot_o = ObjectsTotal(cid, 0, -1);
   int cnt = 0;
   for(int i = 0; i < tot_o && cnt < MIR_MAX_OBJS; i++) {
      string oname = ObjectName(cid, i, 0, -1);
      if(StringLen(oname) == 0) continue;
      long otype = ObjectGetInteger(cid, oname, OBJPROP_TYPE);
      string tag = ObjTag(otype);
      if(tag == "") continue;
      long tfs = ObjectGetInteger(cid, oname, OBJPROP_TIMEFRAMES);
      if(!ObjShownOnTf(tfs, cp)) continue;
      long col   = ObjectGetInteger(cid, oname, OBJPROP_COLOR);
      long t1    = ObjectGetInteger(cid, oname, OBJPROP_TIME, 0);
      long t2    = ObjectGetInteger(cid, oname, OBJPROP_TIME, 1);
      double p1  = ObjectGetDouble(cid, oname, OBJPROP_PRICE, 0);
      double p2  = ObjectGetDouble(cid, oname, OBJPROP_PRICE, 1);
      long width = ObjectGetInteger(cid, oname, OBJPROP_WIDTH);
      long style = ObjectGetInteger(cid, oname, OBJPROP_STYLE);
      long ray   = ObjectGetInteger(cid, oname, OBJPROP_RAY_RIGHT);
      long fill  = ObjectGetInteger(cid, oname, OBJPROP_FILL);
      string txt = ObjectGetString(cid, oname, OBJPROP_TEXT);
      FileWriteString(fh, "O|" + tag + "|" + CleanTxt(oname) + "|" + IntegerToString(t1) + "|" + DoubleToString(p1, 8) + "|" +
                      IntegerToString(t2) + "|" + DoubleToString(p2, 8) + "|" + IntegerToString(col) + "|" +
                      IntegerToString(width) + "|" + IntegerToString(style) + "|" + IntegerToString(ray) + "|" +
                      IntegerToString(fill) + "|0|" + CleanTxt(txt) + "\r\n");
      cnt++;
   }
   FileWriteString(fh, "#END\r\n");
   FileClose(fh);
}

//------------------------------ main loop ----------------------------
void OnStart()
{
   int tick = 0;
   while(!IsStopped()) {
      int fh = FileOpen("smc_chart_indicators.txt", FILE_READ|FILE_TXT|FILE_UNICODE|FILE_SHARE_READ|FILE_SHARE_WRITE);
      if(fh != INVALID_HANDLE) {
         string content = "";
         while(!FileIsEnding(fh))
            content += FileReadString(fh) + "\n";
         FileClose(fh);
         if(content != g_last_spec) {
            g_last_spec = content;
            ClearMirrored();
            ReleaseAll();
            ApplySpec(content);
            tick = 0;
         }
      }
      if((tick % 4) == 0) {
         WriteAlive();
         string st = g_status;
         for(int i = 0; i < g_cnt; i++) {
            int nb = ExportHandle(g_handles[i], g_ids[i]);
            if(nb > 0)
               st += g_ids[i] + "|ok|" + IntegerToString(nb) + "\n";
            else if(BarsCalculated(g_handles[i]) <= 0)
               st += g_ids[i] + "|calc|0\n";
            else
               st += g_ids[i] + "|nobuf|" + IntegerToString(BarsCalculated(g_handles[i])) + "\n";
         }
         WriteStatus(st);
      }
      if((tick % 6) == 0) {
         if(ReadMirrorFlag()) ExportMirror();
      }
      tick++;
      Sleep(500);
   }
   ClearMirrored();
   ReleaseAll();
}
"""


BRIDGE_VER = 2
_BRIDGE_NONCE = [0]
_MIRROR_FLAG = [False]
_BRIDGE_COMPILE = {"ok": None, "msg": "", "ts": 0.0}
MIRROR_MAX_AGE = 20.0
MIRROR_OBJ_TYPES = [
    ("H", "خطوط أفقية"), ("V", "خطوط رأسية"), ("T", "خطوط اتجاه"),
    ("R", "مستطيلات / مناطق"), ("X", "نصوص"), ("A", "أسهم / علامات"),
]


def sync_mt5_indicator_bridge(symbol, tf_name, active_indicators):
    dp = _mt5_data_dir()
    if dp is None:
        return
    try:
        files_dir = dp / "MQL5" / "Files"
        files_dir.mkdir(parents=True, exist_ok=True)
        lines = []
        for ind in active_indicators:
            vis_flag = "1" if ind.get("visible", True) else "0"
            mt5_path = str(ind.get("mt5_path") or "").replace("|", "")
            ind_name = str(ind.get("name") or ind.get("id") or "").replace("|", "")
            lines.append(
                f"{symbol}|{tf_name}|{ind['id']}|{ind_name}|{mt5_path}|{ind.get('category', 'overlay')}|{vis_flag}|{ind.get('color', '#F59E0B')}"
            )
        if not lines:
            lines.append(f"{symbol}|{tf_name}|NONE||None|overlay|0|#F59E0B")
        if _BRIDGE_NONCE[0]:
            lines.append(f"#nonce|{_BRIDGE_NONCE[0]}")     # يُجبر الخدمة على إعادة تحميل المؤشرات
        (files_dir / "smc_chart_indicators.txt").write_text("\n".join(lines), encoding="utf-16")
        try:
            (files_dir / "smc_mirror_flag.txt").write_text("1" if _MIRROR_FLAG[0] else "0", encoding="ascii")
        except Exception:
            pass

        svc_dir = dp / "MQL5" / "Services"
        svc_dir.mkdir(parents=True, exist_ok=True)
        svc_src = svc_dir / "SMC_Indicator_Bridge.mq5"
        svc_ex5 = svc_dir / "SMC_Indicator_Bridge.ex5"
        try:
            cur_src = svc_src.read_text(encoding="utf-8", errors="ignore") if svc_src.exists() else ""
        except Exception:
            cur_src = ""
        changed = cur_src != _MQL5_BRIDGE_SERVICE
        if changed:
            svc_src.write_text(_MQL5_BRIDGE_SERVICE, encoding="utf-8")
            info_ar("🧩 تم تحديث خدمة SMC_Indicator_Bridge (نسخة 2) — أعد تشغيلها من Navigator ← Services (Stop ثم Start)")
        stale_ex5 = (not svc_ex5.exists()) or (svc_ex5.stat().st_mtime + 1 < svc_src.stat().st_mtime)
        # إعادة المحاولة كل 90 ثانية كحد أدنى (سابقاً كانت تُجرّب مرة واحدة فقط ثم تتوقف للأبد)
        if stale_ex5 and (changed or time.time() - _BRIDGE_COMPILE["ts"] > 90):
            _BRIDGE_COMPILE["ts"] = time.time()
            t0 = time.time()
            _compile_mq5_file(svc_src, timeout=45)
            fresh = svc_ex5.exists() and svc_ex5.stat().st_mtime >= t0 - 2
            msg = ""
            if not fresh:
                lg = svc_src.with_suffix(".log")
                msg = _read_text_smart(lg).strip()[-300:] if lg.exists() else "فشلت الترجمة"
            _BRIDGE_COMPILE.update(ok=bool(fresh), msg=msg)
            if fresh:
                info_ar("🧩 تمت ترجمة خدمة SMC_Indicator_Bridge بنجاح")
            else:
                logger.error("bridge compile failed: %s", msg)
    except Exception as e:
        logger.error("sync_mt5_indicator_bridge: %s", e)


def bridge_service_status():
    """يشخّص حالة خدمة الجسر داخل MT5: ok / noex5 / never / stale / nomt5"""
    dp = _mt5_data_dir()
    if dp is None:
        return {"state": "nomt5", "msg": "MT5 غير متصل — اتصل بالمنصة أولاً"}
    ex5 = dp / "MQL5" / "Services" / "SMC_Indicator_Bridge.ex5"
    alive = dp / "MQL5" / "Files" / "smc_bridge_alive.txt"
    ver, age = 0, None
    try:
        if alive.exists():
            age = time.time() - alive.stat().st_mtime
            ver = int(alive.read_text(encoding="utf-8", errors="ignore").strip().split("|")[0])
    except Exception:
        pass
    if age is not None and age <= 15:
        if ver < BRIDGE_VER:
            return {"state": "oldver", "msg": "تعمل نسخة قديمة من الخدمة — اعمل Stop ثم Start للخدمة SMC_Indicator_Bridge"}
        return {"state": "ok", "msg": ""}
    if not ex5.exists():
        m = "خدمة الجسر غير مترجمة"
        if _BRIDGE_COMPILE.get("ok") is False and _BRIDGE_COMPILE.get("msg"):
            m += " (" + _BRIDGE_COMPILE["msg"].replace("\n", " ")[-120:] + ")"
        return {"state": "noex5", "msg": m + " — افتح MetaEditor وترجم MQL5\\Services\\SMC_Indicator_Bridge.mq5 (F7)، ثم من Navigator ← Services كليك يمين ← Add Service ثم Start"}
    if age is None:
        return {"state": "never", "msg": "الخدمة غير مشغّلة — Navigator ← Services ← كليك يمين على SMC_Indicator_Bridge (أو Add Service إن لم تظهر) ← Start. إن كانت تعمل بنسخة قديمة اعمل Stop ثم Start"}
    return {"state": "stale", "msg": "الخدمة متوقفة — Navigator ← Services ← SMC_Indicator_Bridge ← كليك يمين ← Start"}


def read_ind_status():
    """حالة كل مؤشر كما تراها الخدمة: id -> (ok|nobuf|calc|badhandle, detail)"""
    out = {}
    dp = _mt5_data_dir()
    if dp is None:
        return out
    p = dp / "MQL5" / "Files" / "smc_ind_status.txt"
    try:
        if not p.exists() or time.time() - p.stat().st_mtime > 30:
            return out
        for ln in _read_text_smart(p).replace("\x00", "").splitlines():
            parts = ln.strip().split("|")
            if len(parts) >= 2 and parts[0]:
                out[parts[0]] = (parts[1], parts[2] if len(parts) > 2 else "")
    except Exception:
        pass
    return out


def _mir_color(v):
    try:
        v = int(v)
    except Exception:
        return None
    if v < 0 or v > 0xFFFFFF:
        return None
    return "#%02X%02X%02X" % (v & 255, (v >> 8) & 255, (v >> 16) & 255)


def _mir_align(vals, tail_len, shift):
    if shift > 0:
        vals = vals + [None] * shift
    elif shift < 0:
        vals = vals[:shift]
    vals = vals[-tail_len:]
    if len(vals) < tail_len:
        vals = [None] * (tail_len - len(vals)) + vals
    return vals


def read_mt5_mirror(sym, tf_name, cand_times, tail_len):
    """يقرأ ما هو معروض على شارت MT5 (مؤشرات + كائنات) كما صدّرته الخدمة.
    يعيد None إذا كان الملف قيد الكتابة (نُبقي آخر بيانات)."""
    res = {"state": "nofile", "inds": [], "objs": [], "mt5_tf": None}
    dp = _mt5_data_dir()
    if dp is None:
        res["state"] = "nomt5"
        return res
    p = dp / "MQL5" / "Files" / "smc_mt5_mirror.txt"
    try:
        if not p.exists():
            return res
        age = time.time() - p.stat().st_mtime
    except Exception:
        return res
    if age > MIRROR_MAX_AGE:
        res["state"] = "stale"
        return res
    txt = _read_text_smart(p)
    lines = [ln.strip() for ln in txt.replace("\x00", "").splitlines() if ln.strip()]
    if not lines or not lines[0].startswith("#MIR") or lines[-1] != "#END":
        return None
    hdr = lines[0].split("|")
    status = hdr[5] if len(hdr) > 5 else "OK"
    if status == "NOCHART":
        res["state"] = "nochart"
        return res
    if status == "PERIOD":
        res["state"] = "period"
        res["mt5_tf"] = hdr[3] if len(hdr) > 3 else None
        return res
    shift = 0
    try:
        ht = int(hdr[4])
        if cand_times:
            if ht in cand_times:
                shift = (len(cand_times) - 1) - cand_times.index(ht)
            elif ht > cand_times[-1]:
                shift = -1
    except Exception:
        shift = 0
    cur = None
    for ln in lines[1:-1]:
        try:
            if ln.startswith("I|"):
                parts = ln.split("|", 3)
                cur = {"win": int(parts[1]), "name": parts[2], "bufs": []}
                res["inds"].append(cur)
            elif ln.startswith("B|") and cur is not None:
                parts = ln.split("|", 2)
                vals = []
                for x in (parts[2] if len(parts) > 2 else "").split(","):
                    if x == "":
                        vals.append(None)
                    else:
                        try:
                            vals.append(round(float(x), 6))
                        except Exception:
                            vals.append(None)
                cur["bufs"].append((int(parts[1]), _mir_align(vals, tail_len, shift)))
            elif ln.startswith("O|"):
                f = ln.split("|", 13)
                if len(f) < 14:
                    continue
                res["objs"].append({
                    "tag": f[1], "name": f[2], "t1": int(f[3]), "p1": float(f[4]), "t2": int(f[5]), "p2": float(f[6]),
                    "color": _mir_color(f[7]), "width": int(f[8] or 1), "style": int(f[9] or 0),
                    "ray": f[10] == "1", "fill": f[11] == "1", "text": f[13],
                })
        except Exception:
            continue
    res["objs"].sort(key=lambda o: 0 if o["tag"] == "R" else 1)
    res["state"] = "ok"
    return res


def _mir_key(win, name, bi):
    return f"{win}:{name}:{bi}"


def _mir_default_color(key):
    return INDICATOR_PALETTE[zlib.crc32(key.encode("utf-8", "ignore")) % len(INDICATOR_PALETTE)]


def build_mirror_entries(mir, cfg, lo, hi):
    """يحوّل مؤشرات شارت MT5 إلى مدخلات قابلة للرسم + كتالوج لنافذة الإعدادات."""
    entries, catalog = [], []
    for ind in (mir or {}).get("inds", []):
        win, name = ind["win"], ind["name"]
        cat = "overlay" if win == 0 else "sub"
        gkey = f"{win}:{name}"
        gvis = bool((cfg.get(gkey) or {}).get("visible", True))
        group = {"key": gkey, "win": win, "name": name, "vis": gvis, "bufs": []}
        lines, hist = [], None
        for bi, vals in ind["bufs"]:
            if not any(v is not None for v in vals):
                continue
            key = _mir_key(win, name, bi)
            c = cfg.get(key) or {}
            dflt = True if win != 0 else _price_like(vals, lo, hi)
            vis = bool(c["visible"]) if "visible" in c else dflt
            color = c.get("color") or _mir_default_color(key)
            try:
                width = float(c.get("width") or 1.6)
            except Exception:
                width = 1.6
            style = c.get("style") or "line"
            group["bufs"].append({"key": key, "bi": bi, "vis": vis, "color": color, "width": width, "style": style})
            if not (gvis and vis):
                continue
            series = vals
            if cat == "overlay":
                series = [None if (v is not None and v <= 0) else v for v in vals]
            if style == "hist" and cat == "sub" and hist is None:
                hist = series
                continue
            lines.append({"label": f"#{bi}", "color": color, "values": series, "width": width,
                          "style": "dots" if style == "dots" else "line"})
        catalog.append(group)
        if not lines and hist is None:
            continue
        first = lines[0] if lines else None
        entry = {
            "id": f"MIR:{win}:{name}", "name": f"MT5·{name}", "mt5_path": "", "category": cat, "visible": True,
            "color": first["color"] if first else "#94a3b8", "mirror": True,
            "values": first["values"] if first else [], "width": first["width"] if first else 1.4,
            "style": first["style"] if first else "line", "extraLines": lines[1:],
        }
        if hist is not None:
            entry["histogram"] = hist
        entries.append(entry)
    return entries, catalog


def _mir_t_to_j(t, times, tf_sec):
    n = len(times)
    if n == 0:
        return 0.0
    if t >= times[-1]:
        return (n - 1) + (t - times[-1]) / float(tf_sec)
    if t <= times[0]:
        return -(times[0] - t) / float(tf_sec)
    k = bisect.bisect_right(times, t) - 1
    if k + 1 < n:
        span = times[k + 1] - times[k]
        return k + ((t - times[k]) / float(span) if span > 0 else 0.0)
    return float(k)


class ReadOnlyText(tk.Text):
    """مربع نص للقراءة فقط لكن قابل للتحديد والنسخ (بديل Label غير القابل للنسخ)."""
    def __init__(self, master, **kw):
        kw.setdefault("height", 3)
        kw.setdefault("wrap", "word")
        kw.setdefault("relief", "flat")
        kw.setdefault("highlightthickness", 0)
        super().__init__(master, **kw)
        super().configure(state="disabled")

    def configure(self, cnf=None, **kw):
        if "text" in kw:
            t = kw.pop("text")
            kw.pop("wraplength", None)
            super().configure(state="normal")
            self.delete("1.0", "end")
            self.insert("1.0", t)
            super().configure(state="disabled")
        if cnf or kw:
            return super().configure(cnf, **kw)
        return None
    config = configure



def write_mirror_flag(on):
    dp = _mt5_data_dir()
    if dp is None:
        return False
    try:
        fd = dp / "MQL5" / "Files"
        fd.mkdir(parents=True, exist_ok=True)
        (fd / "smc_mirror_flag.txt").write_text("1" if on else "0", encoding="ascii")
        return True
    except Exception as e:
        logger.error("write_mirror_flag: %s", e)
        return False


def _series_tail_list(s, n=180, digits=2):
    vals = []
    tail = s.iloc[-n:] if len(s) >= n else s
    for v in tail:
        try:
            fv = float(v)
            if math.isnan(fv) or math.isinf(fv):
                vals.append(None)
            else:
                vals.append(round(fv, digits))
        except Exception:
            vals.append(None)
    return vals


def _read_exported_mt5_buffers(ind_id, tail_len, digits, sym=None, tf_name=None, cand_times=None):
    """يقرأ كل خطوط المؤشر المصدّرة من MT5 (خدمة الجسر) ويحاذيها مع آخر شمعة."""
    dp = _mt5_data_dir()
    if dp is None:
        return None
    p = dp / "MQL5" / "Files" / f"smc_ind_buf_{ind_id}.txt"
    try:
        if not p.exists() or (time.time() - p.stat().st_mtime) > 45:
            return None
        raw = p.read_text(encoding="utf-8", errors="ignore")
    except Exception:
        return None
    lines = [ln.strip() for ln in raw.replace("\x00", "").splitlines() if ln.strip()]
    if not lines:
        return None
    shift = 0
    if lines[0].startswith("#"):
        hdr = lines[0][1:].split("|")
        lines = lines[1:]
        if sym and len(hdr) >= 2 and (hdr[0] != sym or hdr[1] != tf_name):
            return None
        if cand_times and len(hdr) >= 3:
            try:
                ht = int(hdr[2])
                if ht in cand_times:
                    shift = (len(cand_times) - 1) - cand_times.index(ht)   # >0: الشموع أحدث من التصدير
                elif ht > cand_times[-1]:
                    shift = -1
            except Exception:
                shift = 0
    out = []
    for ln in lines:
        vals = []
        for x in ln.split(","):
            if x in ("null", ""):
                vals.append(None)
            else:
                try:
                    vals.append(round(float(x), 6))
                except Exception:
                    vals.append(None)
        if shift > 0:
            vals = vals + [None] * shift
        elif shift < 0:
            vals = vals[:shift]
        vals = vals[-tail_len:]
        if len(vals) < tail_len:
            vals = [None] * (tail_len - len(vals)) + vals
        out.append(vals)
    return out or None


def _price_like(series, lo, hi):
    vals = [v for v in series if v is not None]
    if not vals:
        return False
    inside = sum(1 for v in vals if 0.5 * lo <= v <= 1.5 * hi)
    return inside >= 0.8 * len(vals)


def _ind_has_data(x):
    if any(v is not None for v in (x.get("values") or [])):
        return True
    if any(v is not None for v in (x.get("histogram") or [])):
        return True
    return any(any(v is not None for v in (e.get("values") or [])) for e in (x.get("extraLines") or []))


def _trim_indicator_payload(inds, n=180):
    out = []
    for e in inds or []:
        e2 = dict(e)
        for k in ("values", "histogram"):
            if isinstance(e2.get(k), list):
                e2[k] = e2[k][-n:]
        if isinstance(e2.get("extraLines"), list):
            e2["extraLines"] = [dict(x, values=(x.get("values") or [])[-n:]) for x in e2["extraLines"]]
        out.append(e2)
    return out


def _fill_custom_entry(entry, bufs, meta, df, base_color):
    n_buf = len(bufs)
    plan = _plan_plots(meta, n_buf) if meta else None
    if not plan:
        plan = [{"buf": i, "kind": "line", "label": "", "color": None} for i in range(min(n_buf, 4))]
    plan = [p for p in plan if any(v is not None for v in bufs[p["buf"]])]
    if not plan:
        entry["values"] = []
        entry["mt5_only"] = True
        return
    lo = float(df["low"].min())
    hi = float(df["high"].max())
    if meta and meta.get("separate") is not None:
        cat = "sub" if meta["separate"] else "overlay"
    else:
        cat = "overlay" if _price_like(bufs[plan[0]["buf"]], lo, hi) else "sub"
    if cat == "overlay":
        keep = [p for p in plan if _price_like(bufs[p["buf"]], lo, hi)]
        if keep:
            plan = keep
        else:
            cat = "sub"
    entry["category"] = cat
    series = {}
    for p in plan:
        s = bufs[p["buf"]]
        if cat == "overlay":
            s = [None if (v is not None and v <= 0) else v for v in s]
        series[p["buf"]] = s
    lines = [p for p in plan if p["kind"] != "hist"]
    hists = [p for p in plan if p["kind"] == "hist"]
    if cat == "overlay" and hists:
        lines, hists = lines + hists, []
    seed = zlib.crc32(str(entry.get("id", "")).encode()) % len(INDICATOR_PALETTE)
    style_of = {"dots": "dots", "section": "section"}
    if lines:
        entry["values"] = series[lines[0]["buf"]]
        if lines[0]["kind"] in style_of:
            entry["style"] = style_of[lines[0]["kind"]]
        extra = []
        for i, p in enumerate(lines[1:], start=1):
            extra.append({
                "label": p["label"] or f"#{p['buf']}",
                "color": p.get("color") or INDICATOR_PALETTE[(seed + i) % len(INDICATOR_PALETTE)],
                "values": series[p["buf"]],
                "style": style_of.get(p["kind"], "line"),
            })
        if extra:
            entry["extraLines"] = extra
    else:
        entry["values"] = []
    if hists:
        entry["histogram"] = series[hists[0]["buf"]]
    if cat == "sub" and meta:
        if meta.get("min") is not None:
            entry["min"] = meta["min"]
        if meta.get("max") is not None:
            entry["max"] = meta["max"]
        if meta.get("levels"):
            entry["levels"] = meta["levels"][:4]
    entry["labels"] = [p["label"] for p in plan if p["label"]][:4]


def compute_chart_indicators(candles, active_indicators, digits=2, sym=None, tf_name=None):
    if not candles or not active_indicators:
        return []
    df = pd.DataFrame(candles, columns=["time", "open", "high", "low", "close", "tick_volume"])
    for c in ("open", "high", "low", "close", "tick_volume"):
        df[c] = pd.to_numeric(df[c], errors="coerce")
    n_tail = len(df)
    cand_times = [int(t) for t in df["time"].tolist()]
    out = []

    for ind in active_indicators:
        ind_id = str(ind.get("id") or "")
        name = str(ind.get("name") or ind_id)
        cat = str(ind.get("category") or "overlay")
        vis = bool(ind.get("visible", True))
        color = str(ind.get("color") or "#F59E0B")
        mt5_path = str(ind.get("mt5_path") or "")
        low_key = (ind_id + " " + name + " " + mt5_path).lower()

        entry = {
            "id": ind_id,
            "name": name,
            "mt5_path": mt5_path,
            "category": cat,
            "visible": vis,
            "color": color,
        }

        try:
            # 1) Moving Averages (EMA / SMA)
            m_ema = re.search(r'ema[_\s(]*(\d+)', low_key)
            m_sma = re.search(r'sma[_\s(]*(\d+)', low_key)
            if m_ema:
                p = max(2, int(m_ema.group(1)))
                s = df["close"].ewm(span=p, adjust=False).mean()
                entry["values"] = _series_tail_list(s, n_tail, digits)
            elif m_sma or "moving average" in low_key:
                p = max(2, int(m_sma.group(1))) if m_sma else 20
                s = df["close"].rolling(p, min_periods=1).mean()
                entry["values"] = _series_tail_list(s, n_tail, digits)
            elif "bollinger" in low_key or ind_id == "BB_20" or low_key.endswith("\\bb") or low_key.endswith("/ bb"):
                mid = df["close"].rolling(20, min_periods=1).mean()
                std = df["close"].rolling(20, min_periods=1).std().fillna(0.0)
                entry["values"] = _series_tail_list(mid, n_tail, digits)
                entry["extraLines"] = [
                    {"label": "Upper", "color": color, "values": _series_tail_list(mid + 2 * std, n_tail, digits)},
                    {"label": "Lower", "color": color, "values": _series_tail_list(mid - 2 * std, n_tail, digits)},
                ]
            elif "envelope" in low_key or ind_id == "ENV_14":
                mid = df["close"].rolling(14, min_periods=1).mean()
                entry["values"] = _series_tail_list(mid * 1.002, n_tail, digits)
                entry["extraLines"] = [
                    {"label": "Lower", "color": color, "values": _series_tail_list(mid * 0.998, n_tail, digits)},
                ]
            elif "vwap" in low_key:
                tp = (df["high"] + df["low"] + df["close"]) / 3.0
                vol = df["tick_volume"].replace(0, 1.0)
                pv = (tp * vol).rolling(50, min_periods=1).sum()
                vv = vol.rolling(50, min_periods=1).sum()
                entry["values"] = _series_tail_list(pv / vv, n_tail, digits)
            elif "sar" in low_key:
                # Standard Parabolic SAR approximation
                highs, lows = df["high"].values, df["low"].values
                sar = np.zeros(len(df))
                bull = True
                af, max_af = 0.02, 0.2
                ep = highs[0]
                sar[0] = lows[0]
                for i in range(1, len(df)):
                    prev_sar = sar[i - 1]
                    if bull:
                        sar[i] = prev_sar + af * (ep - prev_sar)
                        sar[i] = min(sar[i], lows[i - 1], lows[max(0, i - 2)])
                        if lows[i] < sar[i]:
                            bull = False
                            sar[i] = ep
                            ep = lows[i]
                            af = 0.02
                        else:
                            if highs[i] > ep:
                                ep = highs[i]
                                af = min(max_af, af + 0.02)
                    else:
                        sar[i] = prev_sar + af * (ep - prev_sar)
                        sar[i] = max(sar[i], highs[i - 1], highs[max(0, i - 2)])
                        if highs[i] > sar[i]:
                            bull = True
                            sar[i] = ep
                            ep = highs[i]
                            af = 0.02
                        else:
                            if lows[i] < ep:
                                ep = lows[i]
                                af = min(max_af, af + 0.02)
                entry["style"] = "dots"
                entry["values"] = _series_tail_list(pd.Series(sar), n_tail, digits)
            elif "ichimoku" in low_key:
                tenkan = (df["high"].rolling(9, min_periods=1).max() + df["low"].rolling(9, min_periods=1).min()) / 2.0
                kijun = (df["high"].rolling(26, min_periods=1).max() + df["low"].rolling(26, min_periods=1).min()) / 2.0
                entry["values"] = _series_tail_list(tenkan, n_tail, digits)
                entry["extraLines"] = [
                    {"label": "Kijun", "color": "#38BDF8", "values": _series_tail_list(kijun, n_tail, digits)},
                ]
            elif "pivot" in low_key:
                h_prev = float(df["high"].iloc[:-1].max()) if len(df) > 1 else float(df["high"].iloc[-1])
                l_prev = float(df["low"].iloc[:-1].min()) if len(df) > 1 else float(df["low"].iloc[-1])
                c_prev = float(df["close"].iloc[-2]) if len(df) > 1 else float(df["close"].iloc[-1])
                pp = round((h_prev + l_prev + c_prev) / 3.0, digits)
                r1 = round(2 * pp - l_prev, digits)
                s1 = round(2 * pp - h_prev, digits)
                entry["values"] = [pp] * n_tail
                entry["extraLines"] = [
                    {"label": "R1", "color": "#EF4444", "values": [r1] * n_tail},
                    {"label": "S1", "color": "#10B981", "values": [s1] * n_tail},
                ]
            elif "rsi" in low_key:
                entry["category"] = "sub"
                delta = df["close"].diff()
                gain = delta.clip(lower=0.0).ewm(alpha=1.0 / 14.0, adjust=False).mean()
                loss = (-delta.clip(upper=0.0)).ewm(alpha=1.0 / 14.0, adjust=False).mean()
                rs = gain / loss.replace(0, np.nan)
                rsi = 100.0 - (100.0 / (1.0 + rs))
                entry["values"] = _series_tail_list(rsi.fillna(50.0), n_tail, 2)
                entry["min"] = 0
                entry["max"] = 100
                entry["levels"] = [30, 70]
            elif "macd" in low_key:
                entry["category"] = "sub"
                ema12 = df["close"].ewm(span=12, adjust=False).mean()
                ema26 = df["close"].ewm(span=26, adjust=False).mean()
                macd_line = ema12 - ema26
                sig_line = macd_line.ewm(span=9, adjust=False).mean()
                hist = macd_line - sig_line
                d_m = max(2, digits)
                entry["values"] = _series_tail_list(macd_line, n_tail, d_m)
                entry["extraLines"] = [
                    {"label": "Signal", "color": "#F59E0B", "values": _series_tail_list(sig_line, n_tail, d_m)},
                ]
                entry["histogram"] = _series_tail_list(hist, n_tail, d_m)
                entry["levels"] = [0]
            elif "adx" in low_key:
                entry["category"] = "sub"
                tr = pd.concat([
                    df["high"] - df["low"],
                    (df["high"] - df["close"].shift(1)).abs(),
                    (df["low"] - df["close"].shift(1)).abs(),
                ], axis=1).max(axis=1)
                up = df["high"].diff()
                dn = -df["low"].diff()
                pdm = np.where((up > dn) & (up > 0), up, 0.0)
                mdm = np.where((dn > up) & (dn > 0), dn, 0.0)
                al = 1.0 / 14.0
                trs = tr.ewm(alpha=al, adjust=False).mean()
                pdi = 100.0 * pd.Series(pdm).ewm(alpha=al, adjust=False).mean() / trs.replace(0, np.nan)
                mdi = 100.0 * pd.Series(mdm).ewm(alpha=al, adjust=False).mean() / trs.replace(0, np.nan)
                dx = 100.0 * (pdi - mdi).abs() / (pdi + mdi).replace(0, np.nan)
                adx = dx.ewm(alpha=al, adjust=False).mean()
                entry["values"] = _series_tail_list(adx.fillna(0.0), n_tail, 2)
                entry["extraLines"] = [
                    {"label": "+DI", "color": "#10B981", "values": _series_tail_list(pdi.fillna(0.0), n_tail, 2)},
                    {"label": "-DI", "color": "#EF4444", "values": _series_tail_list(mdi.fillna(0.0), n_tail, 2)},
                ]
                entry["min"] = 0
                entry["max"] = 100
                entry["levels"] = [25]
            elif "atr" in low_key:
                entry["category"] = "sub"
                tr = pd.concat([
                    df["high"] - df["low"],
                    (df["high"] - df["close"].shift(1)).abs(),
                    (df["low"] - df["close"].shift(1)).abs(),
                ], axis=1).max(axis=1)
                atr = tr.rolling(14, min_periods=1).mean()
                entry["values"] = _series_tail_list(atr, n_tail, max(2, digits))
            elif "stoch" in low_key:
                entry["category"] = "sub"
                lo14 = df["low"].rolling(14, min_periods=1).min()
                hi14 = df["high"].rolling(14, min_periods=1).max()
                k = 100.0 * (df["close"] - lo14) / (hi14 - lo14).replace(0, np.nan)
                d = k.rolling(3, min_periods=1).mean()
                entry["values"] = _series_tail_list(k.fillna(50.0), n_tail, 2)
                entry["extraLines"] = [
                    {"label": "%D", "color": "#F59E0B", "values": _series_tail_list(d.fillna(50.0), n_tail, 2)},
                ]
                entry["min"] = 0
                entry["max"] = 100
                entry["levels"] = [20, 80]
            elif "cci" in low_key:
                entry["category"] = "sub"
                tp = (df["high"] + df["low"] + df["close"]) / 3.0
                sma_tp = tp.rolling(14, min_periods=1).mean()
                mad = (tp - sma_tp).abs().rolling(14, min_periods=1).mean().replace(0, np.nan)
                cci = (tp - sma_tp) / (0.015 * mad)
                entry["values"] = _series_tail_list(cci.fillna(0.0), n_tail, 2)
                entry["levels"] = [-100, 100]
            elif "wpr" in low_key or "williams" in low_key:
                entry["category"] = "sub"
                hi14 = df["high"].rolling(14, min_periods=1).max()
                lo14 = df["low"].rolling(14, min_periods=1).min()
                wpr = -100.0 * (hi14 - df["close"]) / (hi14 - lo14).replace(0, np.nan)
                entry["values"] = _series_tail_list(wpr.fillna(-50.0), n_tail, 2)
                entry["min"] = -100
                entry["max"] = 0
                entry["levels"] = [-80, -20]
            elif "momentum" in low_key:
                entry["category"] = "sub"
                mom = 100.0 * df["close"] / df["close"].shift(14).replace(0, np.nan)
                entry["values"] = _series_tail_list(mom.fillna(100.0), n_tail, 2)
                entry["levels"] = [100]
            else:
                meta = _MQ5_META.get(ind_id) or {}
                bufs = _read_exported_mt5_buffers(ind_id, n_tail, digits, sym, tf_name, cand_times)
                if not bufs or not any(any(v is not None for v in bb) for bb in bufs):
                    entry["values"] = []
                    entry["mt5_only"] = True
                else:
                    _fill_custom_entry(entry, bufs, meta, df, color)
        except Exception as e:
            logger.error("compute_chart_indicators %s: %s", ind_id, e)
            entry["values"] = []

        out.append(entry)
    return out

# --------------------------
# Logging
# --------------------------
LOG_FILE = SCRIPT_DIR / "smc_panel.log"
logging.basicConfig(filename=str(LOG_FILE), filemode="a",
                    format="%(asctime)s | %(levelname)s | %(message)s", level=logging.INFO)
logger = logging.getLogger(__name__)
UI_LOG_Q = queue.Queue()


def _out(text):
    try:
        print(text)
    except Exception:
        pass
    UI_LOG_Q.put(str(text))


def info_ar(text):
    _out(text)
    logger.info(text)


def error_ar(text):
    _out(text)
    logger.error(text)


def exception_ar(text, exc=None):
    _out(text)
    logger.exception(text + (f" | Exception: {exc}" if exc is not None else ""))


def set_symbol(s):
    global SYMBOL
    SYMBOL = s


def get_thresholds():
    u = SYMBOL.upper()
    if 'XAU' in u or 'GOLD' in u:
        return {'delta_pct': XAU_DELTA_PCT_TRIGGER, 'tick_rate_mult': XAU_TICK_RATE_MULT, 'volume_mult': XAU_VOLUME_SPIKE_MULT}
    return {'delta_pct': DEFAULT_DELTA_PCT_TRIGGER, 'tick_rate_mult': DEFAULT_TICK_RATE_MULT, 'volume_mult': DEFAULT_VOLUME_SPIKE_MULT}


# ==========================================================
# Analysis core
# ==========================================================
def get_rates_tf(tf, count=1200, end_dt_utc=None):
    try:
        if end_dt_utc is None:
            info_ar(f"⏳ جلب بيانات الفريم: {tf} (عدد الشموع: {count}) - بيانات فورية ...")
            rates = mt5.copy_rates_from_pos(SYMBOL, tf, 0, count)
        else:
            info_ar(f"⏳ جلب بيانات الفريم: {tf} حتى التاريخ/الوقت UTC {end_dt_utc.isoformat()} (عدد الشموع: {count}) ...")
            rates = mt5.copy_rates_from(SYMBOL, tf, end_dt_utc, count)
        if rates is None:
            error_ar(f"⚠ لم يتم إرجاع بيانات من MT5 للفريم {tf} (rates is None).")
            return None
        if len(rates) < MIN_BARS:
            error_ar(f"⚠ عدد الشموع للفريم {tf} أقل من الحد الأدنى ({len(rates)} < {MIN_BARS}).")
            return None
        df = pd.DataFrame(rates)
        df['time'] = pd.to_datetime(df['time'], unit='s').dt.tz_localize('UTC')
        for c in ['open', 'high', 'low', 'close', 'tick_volume']:
            df[c] = pd.to_numeric(df[c], errors='coerce')
        info_ar(f"✅ تم جلب وتحضير بيانات الفريم {tf} بنجاح. عدد الشموع: {len(df)}")
        return df
    except Exception as e:
        exception_ar(f"❌ استثناء عند جلب البيانات للفريم {tf}.", e)
        return None


def add_indicators(df):
    try:
        info_ar("🔢 حساب المؤشرات الأساسية (SMA, EMA, ATR, body, ADX)...")
        for p in [10, 14, 50, 100, 200]:
            df[f'SMA_{p}'] = df['close'].rolling(p, min_periods=1).mean()
        df['EMA_200'] = df['close'].ewm(span=200, adjust=False).mean()
        df['body'] = (df['close'] - df['open']).abs()
        df['tr1'] = df['high'] - df['low']
        df['tr2'] = (df['high'] - df['close'].shift(1)).abs()
        df['tr3'] = (df['low'] - df['close'].shift(1)).abs()
        df['TR'] = df[['tr1', 'tr2', 'tr3']].max(axis=1)
        df['ATR'] = df['TR'].rolling(ATR_PERIOD, min_periods=1).mean()

        df['up_move'] = df['high'].diff()
        df['down_move'] = -df['low'].diff()
        df['plus_dm'] = np.where((df['up_move'] > df['down_move']) & (df['up_move'] > 0), df['up_move'], 0.0)
        df['minus_dm'] = np.where((df['down_move'] > df['up_move']) & (df['down_move'] > 0), df['down_move'], 0.0)

        alpha = 1.0 / float(ADX_PERIOD)
        df['TR_smooth'] = df['TR'].ewm(alpha=alpha, adjust=False).mean()
        df['plus_dm_smooth'] = df['plus_dm'].ewm(alpha=alpha, adjust=False).mean()
        df['minus_dm_smooth'] = df['minus_dm'].ewm(alpha=alpha, adjust=False).mean()

        df['PLUS_DI_14'] = np.where(df['TR_smooth'] > 0, 100.0 * (df['plus_dm_smooth'] / df['TR_smooth']), 0.0)
        df['MINUS_DI_14'] = np.where(df['TR_smooth'] > 0, 100.0 * (df['minus_dm_smooth'] / df['TR_smooth']), 0.0)
        df['DX_14'] = np.where(
            (df['PLUS_DI_14'] + df['MINUS_DI_14']) > 0,
            100.0 * (np.abs(df['PLUS_DI_14'] - df['MINUS_DI_14']) / (df['PLUS_DI_14'] + df['MINUS_DI_14'])),
            0.0,
        )
        df['ADX_14'] = df['DX_14'].ewm(alpha=alpha, adjust=False).mean()
        info_ar("✅ انتهى حساب المؤشرات.")
        return df
    except Exception as e:
        exception_ar("❌ خطأ أثناء حساب المؤشرات.", e)
        raise


def pivothigh_series(df, length):
    highs = df['high'].values
    n = len(highs)
    ph = np.full(n, np.nan)
    for i in range(length, n - length):
        window = highs[i - length:i + length + 1]
        if highs[i] == np.max(window):
            ph[i] = highs[i]
    return pd.Series(ph, index=df.index)


def pivotlow_series(df, length):
    lows = df['low'].values
    n = len(lows)
    pl = np.full(n, np.nan)
    for i in range(length, n - length):
        window = lows[i - length:i + length + 1]
        if lows[i] == np.min(window):
            pl[i] = lows[i]
    return pd.Series(pl, index=df.index)


def collect_recent_pivots(df, length=PIVOT_LENGTH, max_count=PIVOT_LOOKBACK):
    try:
        ph_series = pivothigh_series(df, length).dropna()
        pl_series = pivotlow_series(df, length).dropna()
        ph_vals = list(ph_series.iloc[-max_count:]) if not ph_series.empty else []
        pl_vals = list(pl_series.iloc[-max_count:]) if not pl_series.empty else []
        ph_idx = list(ph_series.index[-max_count:]) if not ph_series.empty else []
        pl_idx = list(pl_series.index[-max_count:]) if not pl_series.empty else []
        return ph_vals, ph_idx, pl_vals, pl_idx
    except Exception as e:
        exception_ar("❌ استثناء في collect_recent_pivots.", e)
        return [], [], [], []


def last_swings(df):
    ph = pivothigh_series(df, PIVOT_LENGTH).dropna()
    pl = pivotlow_series(df, PIVOT_LENGTH).dropna()
    last_high = float(ph.iloc[-1]) if len(ph) >= 1 else float(df['high'].rolling(200).max().iloc[-1])
    last_low = float(pl.iloc[-1]) if len(pl) >= 1 else float(df['low'].rolling(200).min().iloc[-1])
    prev_high = float(ph.iloc[-2]) if len(ph) >= 2 else None
    prev_low = float(pl.iloc[-2]) if len(pl) >= 2 else None
    return last_high, last_low, prev_high, prev_low


def detect_structure(df):
    last_high, last_low, prev_high, prev_low = last_swings(df)
    curr = float(df['close'].iloc[-1])
    prev_close = float(df['close'].iloc[-2]) if len(df) >= 2 else curr
    structure = "Range"
    if curr > last_high:
        if prev_high is not None and last_high < prev_high and prev_close <= prev_high:
            structure = "CHoCH (Bullish)"
        else:
            structure = "BOS (Bullish)"
    elif curr < last_low:
        if prev_low is not None and last_low > prev_low and prev_close >= prev_low:
            structure = "CHoCH (Bearish)"
        else:
            structure = "BOS (Bearish)"
    return structure, last_high, last_low


def detect_order_block(df, lookback=600, body_factor=1.7, confirm_bars=3):
    d = df.reset_index(drop=True).copy()
    d['avg_body'] = d['body'].rolling(20, min_periods=5).mean().bfill()
    max_look = min(len(d) - confirm_bars - 2, lookback)
    for i in range(len(d) - confirm_bars - 2, len(d) - max_look - 1, -1):
        if i <= 0:
            continue
        avg_b = d.at[i, 'avg_body']
        if avg_b <= 0 or math.isnan(avg_b):
            continue
        if d.at[i, 'body'] > avg_b * body_factor:
            is_bull = d.at[i, 'close'] > d.at[i, 'open']
            end_idx = i + confirm_bars
            if end_idx >= len(d):
                continue
            net = d.at[end_idx, 'close'] - d.at[i, 'close']
            if is_bull and net > avg_b * 0.6:
                zl = float(d.at[i - 1, 'low'])
                zh = float(d.at[i - 1, 'high'])
            elif (not is_bull) and net < -avg_b * 0.6:
                zl = float(d.at[i - 1, 'low'])
                zh = float(d.at[i - 1, 'high'])
            else:
                continue
            post = d.loc[i + 1:, 'close']
            tested = post[(post >= zl) & (post <= zh)]
            status = "Tested" if not tested.empty else "Untested"
            zone_str = f"{'Bull' if is_bull else 'Bear'}_Zone[{round(zl, 4)}-{round(zh, 4)}]"
            info_ar(f"🔍 تم العثور على Order Block: {zone_str} (Status: {status})")
            return zone_str, i - 1, status
    info_ar("ℹ️ لم يتم العثور على Order Block حديث.")
    return "None", None, None


def volume_profile_poc_boxes(df, bins=VOL_BIN_COUNT, threshold_mult=HV_MULTIPLIER):
    prices = df['close'].values
    vols = df['tick_volume'].values.astype(float)
    if np.nansum(vols) == 0:
        return None, []
    hist, edges = np.histogram(prices, bins=bins, weights=vols)
    centers = (edges[:-1] + edges[1:]) / 2
    idx = int(np.nanargmax(hist))
    poc = float(centers[idx])
    meanv = float(np.nanmean(hist))
    hv_idx = np.where(hist > meanv * threshold_mult)[0]
    boxes = []
    if len(hv_idx) > 0:
        group = [hv_idx[0]]
        for k in hv_idx[1:]:
            if k == group[-1] + 1:
                group.append(k)
            else:
                lo = float(edges[group[0]])
                hi = float(edges[group[-1] + 1])
                boxes.append((round(lo, 4), round(hi, 4)))
                group = [k]
        lo = float(edges[group[0]])
        hi = float(edges[group[-1] + 1])
        boxes.append((round(lo, 4), round(hi, 4)))
    return round(poc, 4), boxes


def auto_fib_levels(df):
    ph = pivothigh_series(df, PIVOT_LENGTH).dropna()
    pl = pivotlow_series(df, PIVOT_LENGTH).dropna()
    if ph.empty or pl.empty:
        max_p = df['high'].rolling(FIB_DEPTH).max().iloc[-1]
        min_p = df['low'].rolling(FIB_DEPTH).min().iloc[-1]
    else:
        last_high = ph.iloc[-1]
        last_low = pl.iloc[-1]
        if last_high > last_low:
            max_p = last_high
            min_p = last_low
        else:
            max_p = df['high'].rolling(FIB_DEPTH).max().iloc[-1]
            min_p = df['low'].rolling(FIB_DEPTH).min().iloc[-1]
    diff = max_p - min_p
    if diff == 0:
        return {}
    return {
        "0.236": round(min_p + 0.236 * diff, 4),
        "0.382": round(min_p + 0.382 * diff, 4),
        "0.5": round(min_p + 0.5 * diff, 4),
        "0.618": round(min_p + 0.618 * diff, 4),
        "0.786": round(min_p + 0.786 * diff, 4),
        "1.0": round(max_p, 4),
        "1.272": round(min_p + 1.272 * diff, 4),
        "1.414": round(min_p + 1.414 * diff, 4),
        "1.618": round(min_p + 1.618 * diff, 4),
        "1.786": round(min_p + 1.786 * diff, 4),
        "2.0": round(min_p + 2.0 * diff, 4),
    }


def detect_liquidity_raid(df, lookback=30):
    try:
        h_target = float(df['high'].iloc[-lookback:-1].max())
        l_target = float(df['low'].iloc[-lookback:-1].min())
    except Exception:
        return "Stable", None, None
    c_h = float(df['high'].iloc[-1])
    c_c = float(df['close'].iloc[-1])
    c_l = float(df['low'].iloc[-1])
    if c_h > h_target and c_c < h_target:
        return "Raid High ⚡", h_target, l_target
    if c_l < l_target and c_c > l_target:
        return "Raid Low ⚡", h_target, l_target
    return "Stable", h_target, l_target


def compute_vwap_deviation_last_n(df, n_bars=VWAP_WINDOW_BARS):
    n = min(len(df), int(n_bars))
    if n <= 0:
        return {'vwap': None, 'last_price': float(df['close'].iloc[-1]), 'deviation_pct': None, 'session_volume': 0.0}
    window = df.iloc[-n:].copy()
    tp = (window['high'] + window['low'] + window['close']) / 3.0
    vol = window['tick_volume'].astype(float).replace(0, np.nan).fillna(0.0)
    num = (tp * vol).sum()
    den = vol.sum()
    if den == 0:
        return {'vwap': None, 'last_price': float(df['close'].iloc[-1]), 'deviation_pct': None, 'session_volume': 0.0}
    vwap = float(num / den)
    last_price = float(df['close'].iloc[-1])
    deviation_pct = (last_price - vwap) / vwap * 100.0
    return {'vwap': vwap, 'last_price': last_price, 'deviation_pct': deviation_pct, 'session_volume': den}


def detect_volume_spike(df, lookback_bars=5, mult=DEFAULT_VOLUME_SPIKE_MULT):
    if len(df) < lookback_bars + 1:
        return False, None, None
    last_vol = float(df['tick_volume'].iloc[-1])
    avg_vol = float(df['tick_volume'].iloc[-(lookback_bars + 1):-1].mean())
    if avg_vol == 0:
        return False, last_vol, avg_vol
    return (last_vol >= (mult * avg_vol)), last_vol, avg_vol


def compute_signal_for_tf(symbol, df, ob_zone, ob_status, vwap_info, delta_info, tick_rates, is_volume_spike, thresholds):
    score = 0.0
    delta_pct = delta_info.get('delta_pct', 0.0)
    vwap_dev = vwap_info.get('deviation_pct') if vwap_info is not None else 0.0
    tick_rate_now = tick_rates.get('tick_rate_now', 0.0)
    avg_tick_rate = tick_rates.get('avg_tick_rate', 0.0)
    tick_rate_condition = avg_tick_rate > 0 and tick_rate_now >= (thresholds['tick_rate_mult'] * avg_tick_rate)
    vol_cond = bool(is_volume_spike)
    ob_cond = (ob_zone is not None and ob_zone != "None" and (ob_status == "Tested"))
    delta_cond = abs(delta_pct) >= thresholds['delta_pct']
    vwap_dir_cond = (delta_pct > 0 and vwap_dev is not None and vwap_dev > 0) or (
        delta_pct < 0 and vwap_dev is not None and vwap_dev < 0
    )

    weights = {'delta': 35, 'vwap_dir': 20, 'tick_rate': 15, 'volume_spike': 15, 'order_block': 15}
    if delta_cond:
        score += weights['delta']
    if vwap_dir_cond:
        score += weights['vwap_dir']
    if tick_rate_condition:
        score += weights['tick_rate']
    if vol_cond:
        score += weights['volume_spike']
    if ob_cond:
        score += weights['order_block']

    direction = None
    if delta_cond and vwap_dir_cond:
        direction = 'Long' if delta_pct > 0 else 'Short'
    else:
        satisfied = sum([delta_cond, vwap_dir_cond, tick_rate_condition, vol_cond, ob_cond])
        if satisfied >= 3:
            direction = 'Long' if delta_pct > 0 else 'Short'

    score = min(max(score, 0.0), 100.0)
    checks = {
        'delta_pct': delta_pct, 'vwap_dev': vwap_dev,
        'tick_rate_now': tick_rate_now, 'avg_tick_rate': avg_tick_rate,
        'tick_rate_condition': tick_rate_condition, 'volume_spike': vol_cond,
        'order_block_tested': ob_cond,
    }
    return direction, int(score), checks


def detect_false_breakout(df, level_price, direction, delta_info, tick_rate_info, vwap_info, thresholds,
                          lookahead_bars=3, retest_bars=5, wick_factor=1.2, atr_multiplier_noise=0.25):
    try:
        res = {'is_false': False, 'reason': None, 'score': 0, 'details': {}}
        if df is None or len(df) < 3:
            res['reason'] = 'insufficient_data'
            return res

        last_close = float(df['close'].iloc[-1])
        atr = float(df['ATR'].iloc[-1]) if 'ATR' in df.columns and not pd.isna(df['ATR'].iloc[-1]) else None
        if atr is None:
            atr = float((df['high'] - df['low']).rolling(5, min_periods=1).mean().iloc[-1])

        movement = abs(last_close - level_price)
        if atr > 0 and movement < (atr * atr_multiplier_noise):
            res['is_false'] = True
            res['reason'] = 'noise_vs_ATR'
            return res

        looked = df.iloc[-(lookahead_bars + 1):].copy()
        reversed_inside = False
        for idx in range(1, len(looked)):
            c = float(looked['close'].iloc[idx])
            if (direction == 'Long' and c <= level_price) or (direction == 'Short' and c >= level_price):
                reversed_inside = True
                break
        if reversed_inside:
            res['is_false'] = True
            res['reason'] = 'quick_reversal'
            return res

        max_wick = 0.0
        for i in range(1, min(lookahead_bars + 1, len(looked))):
            o = float(looked['open'].iloc[i])
            h = float(looked['high'].iloc[i])
            l = float(looked['low'].iloc[i])
            c = float(looked['close'].iloc[i])
            if direction == 'Long':
                wick = max(0.0, h - max(c, o))
                rejection = max(0.0, max(c, o) - l)
            else:
                wick = max(0.0, min(c, o) - l)
                rejection = max(0.0, h - min(c, o))
            max_wick = max(max_wick, wick, rejection)
        if atr is not None and max_wick >= (wick_factor * atr):
            res['is_false'] = True
            res['reason'] = 'wick_rejection'
            return res

        ticks_now = tick_rate_info.get('tick_rate_now', 0.0)
        avg_tick = tick_rate_info.get('avg_tick_rate', 0.0)
        tick_cond = avg_tick > 0 and ticks_now >= thresholds.get('tick_rate_mult', 2.0) * avg_tick
        last_vol = float(df['tick_volume'].iloc[-1]) if 'tick_volume' in df.columns else 0.0
        avg_vol = float(df['tick_volume'].iloc[-6:-1].mean()) if len(df) >= 6 else last_vol
        vol_cond = avg_vol > 0 and last_vol >= thresholds.get('volume_mult', 3.0) * avg_vol
        delta_pct = delta_info.get('delta_pct', 0.0)
        delta_dir_cond = (delta_pct > 0 and direction == 'Long') or (delta_pct < 0 and direction == 'Short')
        confirm_count = sum([tick_cond, vol_cond, delta_dir_cond])
        if confirm_count < 2:
            res['is_false'] = True
            res['reason'] = 'lack_of_confirmation'
            return res

        if len(df) >= retest_bars + 1:
            recent = df.iloc[-retest_bars:].copy()
            for i in range(len(recent)):
                rc = float(recent['close'].iloc[i])
                rh = float(recent['high'].iloc[i])
                rl = float(recent['low'].iloc[i])
                if (direction == 'Long' and rl <= level_price and rc <= level_price) or (
                    direction == 'Short' and rh >= level_price and rc >= level_price
                ):
                    res['is_false'] = True
                    res['reason'] = 'failed_retest'
                    return res

        score = (30 if tick_cond else 0) + (30 if vol_cond else 0) + (30 if delta_dir_cond else 0)
        vwap_dev = vwap_info.get('deviation_pct') if vwap_info else 0.0
        if (direction == 'Long' and vwap_dev and vwap_dev > 0) or (direction == 'Short' and vwap_dev and vwap_dev < 0):
            score += 10
        res['score'] = min(100, int(score))
        res['reason'] = 'confirmed_by_checks'
        return res
    except Exception as e:
        return {'is_false': False, 'reason': 'error', 'score': 0, 'details': {'exception': str(e)}}


_TICK_CACHE = {"key": None, "ts": 0.0, "val": None}


def _recent_ticks(symbol, minutes=60, max_ticks=MAX_TICKS_FETCH):
    key = (symbol, minutes)
    if _TICK_CACHE["key"] == key and time.time() - _TICK_CACHE["ts"] < 15:
        return _TICK_CACHE["val"]
    t = mt5.symbol_info_tick(symbol)
    end = datetime.fromtimestamp(t.time, tz=timezone.utc) if t is not None else datetime.now(timezone.utc)
    start = end - timedelta(minutes=minutes)
    ticks = mt5.copy_ticks_range(symbol, start, end, mt5.COPY_TICKS_ALL)
    if ticks is not None and len(ticks) > max_ticks:
        ticks = ticks[-max_ticks:]
    _TICK_CACHE.update({"key": key, "ts": time.time(), "val": ticks})
    return ticks


def _delta_from_ticks(arr):
    if arr is None or len(arr) < 2:
        return {'delta': 0.0, 'delta_abs': 0.0, 'delta_pct': 0.0, 'ticks': 0 if arr is None else len(arr)}
    mid = (arr['bid'].astype(float) + arr['ask'].astype(float)) / 2.0
    sign = np.sign(np.diff(mid))
    vol = arr['volume'][1:].astype(float)
    w = np.where(vol > 0, vol, 1.0)
    delta = float((sign * w).sum())
    total = float(w.sum())
    return {
        'delta': delta,
        'delta_abs': abs(delta),
        'delta_pct': (delta / total * 100.0) if total > 0 else 0.0,
        'ticks': int(len(arr)),
    }


def compute_tick_rate_and_avg(symbol, df=None, window_minutes=60, max_ticks=MAX_TICKS_FETCH):
    empty = {'delta': 0.0, 'delta_abs': 0.0, 'delta_pct': 0.0, 'ticks': 0}
    try:
        ticks = _recent_ticks(symbol, window_minutes, max_ticks)
        if ticks is None or len(ticks) == 0:
            return {'tick_rate_now': 0.0, 'avg_tick_rate': 0.0, 'ticks_now': 0, 'ticks_hist': 0, 'delta_info': empty}
        avg_rate = len(ticks) / float(window_minutes)
        cutoff = int(ticks['time_msc'][-1]) - DELTA_WINDOW_MIN * 60 * 1000
        recent = ticks[ticks['time_msc'] >= cutoff]
        delta_info = _delta_from_ticks(recent)
        return {
            'tick_rate_now': len(recent) / float(DELTA_WINDOW_MIN),
            'avg_tick_rate': avg_rate,
            'ticks_now': len(recent),
            'ticks_hist': len(ticks),
            'delta_info': delta_info,
        }
    except Exception as e:
        exception_ar("❌ خطأ أثناء حساب tick rates/delta.", e)
        return {'tick_rate_now': 0.0, 'avg_tick_rate': 0.0, 'ticks_now': 0, 'ticks_hist': 0, 'delta_info': empty}


def detect_false_breakout_safe(df, level_price, direction, **kw):
    look = df.iloc[-4:]
    attempted = bool((look['high'] > level_price).any()) if direction == 'Long' else bool((look['low'] < level_price).any())
    if not attempted:
        return {'is_false': False, 'reason': 'no_breakout_attempt', 'score': 0, 'details': {}}
    return detect_false_breakout(df, level_price, direction, **kw)


def _r(x, n=3):
    try:
        return None if x is None or (isinstance(x, float) and math.isnan(x)) else round(float(x), n)
    except Exception:
        return None


def analyze_timeframe(name, tf):
    try:
        df = get_rates_tf(tf, count=D1_CANDLES_LIMIT if name == "D1" else 1200)
        if df is None:
            return None
        df = add_indicators(df)
        th = get_thresholds()
        price = float(df['close'].iloc[-1])

        window = max(10, PIVOT_LENGTH * 2)
        slope = float(np.polyfit(np.arange(window), df['close'].values[-window:], 1)[0]) * SLOPE_MULTIPLIER
        structure, last_h, last_l = detect_structure(df)
        ob_zone, _, ob_status = detect_order_block(df, lookback=600, body_factor=1.7, confirm_bars=3)
        raid, raid_h, raid_l = detect_liquidity_raid(df, lookback=30)
        poc, hv_boxes = volume_profile_poc_boxes(df, bins=VOL_BIN_COUNT, threshold_mult=HV_MULTIPLIER)
        fibs = auto_fib_levels(df)
        ph_vals, _, pl_vals, _ = collect_recent_pivots(df, length=PIVOT_LENGTH, max_count=PIVOT_LOOKBACK)
        vwap = compute_vwap_deviation_last_n(df, n_bars=VWAP_WINDOW_BARS)
        tr = compute_tick_rate_and_avg(SYMBOL, df, window_minutes=60)
        delta = tr['delta_info']
        spike, last_vol, avg_vol = detect_volume_spike(df.iloc[:-1], lookback_bars=5, mult=th['volume_mult'])
        session_start = bool(tr['avg_tick_rate'] > 0 and tr['tick_rate_now'] >= th['tick_rate_mult'] * tr['avg_tick_rate'] and spike)
        direction, score, _ = compute_signal_for_tf(SYMBOL, df, ob_zone, ob_status, vwap, delta, tr, spike, th)

        kw = dict(delta_info=delta, tick_rate_info=tr, vwap_info=vwap, thresholds=th,
                  lookahead_bars=3, retest_bars=5, wick_factor=1.2, atr_multiplier_noise=0.25)
        fb_long = detect_false_breakout_safe(df, last_h, 'Long', **kw) if last_h is not None else {'is_false': False, 'reason': 'no_level', 'score': 0}
        fb_short = detect_false_breakout_safe(df, last_l, 'Short', **kw) if last_l is not None else {'is_false': False, 'reason': 'no_level', 'score': 0}

        last = df.iloc[-1]
        fields = {
            "سعر آخر شمعة (Close)": _r(price),
            "وقت آخر شمعة (وقت الخادم)": df['time'].iloc[-1].strftime('%Y-%m-%d %H:%M'),
            "الهيكل": structure,
            "آخر Swing High": _r(last_h), "آخر Swing Low": _r(last_l),
            "آخر قمم Pivot": [_r(x) for x in ph_vals], "آخر قيعان Pivot": [_r(x) for x in pl_vals],
            "Order Block": f"{ob_zone} ({ob_status})",
            "Raid": raid, "مرجع Raid علوي / سفلي": f"{_r(raid_h)} / {_r(raid_l)}",
            "POC": poc, "مناطق الحجم العالي": hv_boxes,
            "ATR": _r(last['ATR']), "الانحدار (Slope)": _r(slope, 5),
            "SMA 10/50/100/200": f"{_r(last['SMA_10'])} / {_r(last['SMA_50'])} / {_r(last['SMA_100'])} / {_r(last['SMA_200'])}",
            "EMA200": _r(last['EMA_200']),
            "ADX(14)": _r(last['ADX_14'], 2), "+DI": _r(last['PLUS_DI_14'], 2), "-DI": _r(last['MINUS_DI_14'], 2),
            "VWAP (آخر 50 شمعة)": _r(vwap.get('vwap')), "انحراف VWAP %": _r(vwap.get('deviation_pct'), 4),
            f"Delta % (آخر {DELTA_WINDOW_MIN}د)": _r(delta.get('delta_pct'), 2),
            "TickRate الحالي/دقيقة": _r(tr['tick_rate_now'], 1), "متوسط TickRate/دقيقة (60د)": _r(tr['avg_tick_rate'], 1),
            "حجم آخر شمعة مكتملة / المتوسط": f"{_r(last_vol, 0)} / {_r(avg_vol, 0)}", "طفرة حجم": bool(spike),
            "نشاط مفاجئ (SessionStart)": session_start,
            "إشارة النظام": f"{direction or '-'} (ثقة {score}/100)",
            "فيبوناتشي": ", ".join(f"{k}={v}" for k, v in fibs.items()) if fibs else "-",
            "اختراق كاذب Long": f"{fb_long['is_false']} ({fb_long['reason']}, score {fb_long.get('score', 0)})",
            "اختراق كاذب Short": f"{fb_short['is_false']} ({fb_short['reason']}, score {fb_short.get('score', 0)})",
        }
        candles = [
            f"  {t:%m-%d %H:%M} | O {o:.2f} H {h:.2f} L {l:.2f} C {c:.2f} | V {int(v)}"
            for t, o, h, l, c, v in df[['time', 'open', 'high', 'low', 'close', 'tick_volume']].tail(8).itertuples(index=False)
        ]
        return {"TimeFrame": name, "fields": fields, "candles": candles}
    except Exception as e:
        exception_ar(f"❌ فشل تحليل الفريم {name}.", e)
        return None


def get_current_price(symbol):
    try:
        mt5.symbol_select(symbol, True)
        t = mt5.symbol_info_tick(symbol)
        if t is None:
            return None
        bid, ask = float(t.bid), float(t.ask)
        if bid <= 0 and ask <= 0:
            last = float(getattr(t, "last", 0) or 0)
            if last <= 0:
                return None
            bid = ask = last
        elif bid <= 0:
            bid = ask
        elif ask <= 0:
            ask = bid
        si = mt5.symbol_info(symbol)
        digits = int(si.digits) if si is not None else 2
        return {
            "bid": bid, "ask": ask, "mid": (bid + ask) / 2.0, "spread": ask - bid, "digits": digits,
            "tick_time": datetime.fromtimestamp(int(t.time), tz=timezone.utc),
            "captured": datetime.now(SAUDI_TZ),
        }
    except Exception as e:
        exception_ar("⚠ تعذر جلب السعر الحالي.", e)
        return None


def fmt_price(price, key="bid"):
    return f"{price[key]:.{price['digits']}f}"


def rows_to_text(rows, symbol, price=None, fetch_time=None):
    now = (fetch_time or datetime.now(SAUDI_TZ)).strftime('%d/%m/%Y %H:%M:%S')
    out = [f"الرمز: {symbol}", f"وقت الجلب (الرياض): {now}", "=" * 50]
    if price:
        out.append(f"💰 السعر الحالي الآن: {fmt_price(price)}  (Bid) — هذا هو السعر الحالي الحي لحظة جلب البيانات")
        out.append(f"   Bid: {fmt_price(price)} | Ask: {fmt_price(price, 'ask')} | Spread: {price['spread']:.{price['digits']}f}")
        out.append(f"   وقت التيك (وقت خادم المنصة): {price['tick_time']:%Y-%m-%d %H:%M:%S} | وقت الجلب (الرياض): {price['captured']:%H:%M:%S}")
    else:
        out.append("⚠ تعذّر جلب السعر الحالي (لا يوجد تيك من المنصة — قد يكون السوق مغلقاً).")
    out.append("=" * 50)
    out += [
        "ملاحظة: الشمعة الأخيرة في كل فريم قد تكون غير مكتملة، و'سعر آخر شمعة' هو إغلاق الشمعة الجارية وليس بالضرورة السعر الحالي.",
        f"ملاحظة: Delta وTickRate محسوبان من تيكات آخر {DELTA_WINDOW_MIN} دقيقة وهما متطابقان في كل الفريمات.",
        "",
    ]
    for r in rows:
        out.append("-" * 50)
        out.append(f"## الفريم {r['TimeFrame']}")
        for k, v in r['fields'].items():
            out.append(f"{k}: {v}")
        out.append("آخر 8 شموع:")
        out.extend(r['candles'])
        out.append("")
    return "\n".join(out)


def build_request_file(prompts, data_text, symbol):
    REQUESTS_DIR.mkdir(exist_ok=True)
    path = REQUESTS_DIR / f"SMC_{symbol}_{datetime.now():%Y%m%d_%H%M%S}.txt"
    content = (prompts.strip() + "\n\n" + "=" * 60 + "\nالبيانات المجلوبة (حية من MT5)\n" + "=" * 60 + "\n" + data_text)
    path.write_text(content, encoding="utf-8")
    return path


# --------------------------
# Gemini / Claude / Telegram
# --------------------------
GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta"
CLAUDE_BASE = "https://api.anthropic.com/v1"
CLAUDE_API_VERSION = "2023-06-01"
GEMINI_EXCLUDE = re.compile(r'embed|tts|image|live|audio|aqa|robot|computer|veo|imagen|deep-research|learnlm', re.I)
CLI_PROMPT = ("Read the attached file content (provided via stdin) and follow the instructions inside it "
              "exactly. Write the whole answer in Arabic.")


class Cancelled(Exception):
    pass


def _kill_process_tree(p):
    try:
        if os.name == "nt":
            subprocess.run(["taskkill", "/F", "/T", "/PID", str(p.pid)], capture_output=True,
                           creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        else:
            import signal
            os.killpg(os.getpgid(p.pid), signal.SIGKILL)
    except Exception:
        try:
            p.kill()
        except Exception:
            pass


class CancelToken:
    def __init__(self):
        self.event = threading.Event()
        self.proc = None

    def cancel(self):
        self.event.set()
        p = self.proc
        if p is not None:
            _kill_process_tree(p)

    def is_set(self):
        return self.event.is_set()

    def check(self):
        if self.event.is_set():
            raise Cancelled()

    def sleep(self, sec):
        if self.event.wait(sec):
            raise Cancelled()


def http_call(cancel, method, url, **kw):
    box = {}

    def run():
        try:
            box["r"] = requests.request(method, url, **kw)
        except Exception as e:
            box["e"] = e

    th = threading.Thread(target=run, daemon=True)
    th.start()
    while th.is_alive():
        th.join(0.2)
        cancel.check()
    cancel.check()
    if "e" in box:
        raise box["e"]
    return box["r"]


def _api_error_text(r):
    try:
        js = r.json()
        err = js.get("error") if isinstance(js, dict) else None
        if isinstance(err, dict):
            return str(err.get("message") or err)[:400]
        return str(js)[:400]
    except Exception:
        return (r.text or "")[:400]


def _run_models(first_model, send_fn, list_fn, preferred, cancel, label):
    queue_ = [first_model]
    tried, errs, listed = [], {}, False
    while queue_:
        mdl = queue_.pop(0)
        if not mdl or mdl in tried:
            continue
        tried.append(mdl)
        for attempt in range(4):
            cancel.check()
            kind, data = send_fn(mdl)
            if kind == "ok":
                note = f"(تم استخدام الموديل البديل: {mdl})\n\n" if mdl != first_model else ""
                return note + data
            if kind == "fatal":
                raise RuntimeError(data)
            errs[mdl] = data
            if kind == "retry" and attempt < 3:
                wait = 5 * (attempt + 1)
                info_ar(f"⚠ {label} / {mdl} مشغول — محاولة {attempt + 1}/4، انتظار {wait}ث")
                cancel.sleep(wait)
                continue
            break
        if not listed:
            listed = True
            try:
                avail = list_fn()
            except Cancelled:
                raise
            except Exception as e:
                avail = []
                info_ar(f"ℹ️ تعذر جلب قائمة موديلات {label}: {e}")
            extra = [m for m in preferred if m in avail] if avail else list(preferred)
            extra += [m for m in avail if m not in extra]
            queue_.extend([m for m in extra if m not in tried][:5])
    lines = "\n".join(f"- {m}: {e}" for m, e in errs.items())
    raise RuntimeError(f"فشل الاتصال بـ {label}:\n{lines}")


def _gemini_sort_key(n):
    m = re.search(r'gemini-(\d+(?:\.\d+)?)', n)
    ver = float(m.group(1)) if m else 0.0
    pen = 1 if re.search(r'preview|exp|lite|thinking|\d{2,3}$', n) else 0
    tier = 0 if 'flash' in n else (1 if 'pro' in n else 2)
    return (pen, tier, -ver, n)


def list_gemini_models(api_key, cancel=None):
    cancel = cancel or CancelToken()
    names, token = [], None
    for _ in range(5):
        params = {"pageSize": 1000}
        if token:
            params["pageToken"] = token
        r = http_call(cancel, "GET", f"{GEMINI_BASE}/models", headers={"x-goog-api-key": api_key}, params=params, timeout=25)
        if r.status_code != 200:
            raise RuntimeError(f"HTTP {r.status_code}: {_api_error_text(r)}")
        js = r.json()
        for m in js.get("models", []):
            if "generateContent" not in (m.get("supportedGenerationMethods") or []):
                continue
            n = (m.get("name") or "").replace("models/", "")
            if n.startswith("gemini") and not GEMINI_EXCLUDE.search(n):
                names.append(n)
        token = js.get("nextPageToken")
        if not token:
            break
    return sorted(set(names), key=_gemini_sort_key)


def call_gemini(api_key, model, file_path, instruction="اقرأ الملف", cancel=None, timeout=240):
    cancel = cancel or CancelToken()
    file_text = Path(file_path).read_text(encoding="utf-8")
    body = {"contents": [{"role": "user", "parts": [
        {"text": f"محتوى الملف المرفق ({Path(file_path).name}):\n\n{file_text}"},
        {"text": instruction},
    ]}]}
    headers = {"x-goog-api-key": api_key, "Content-Type": "application/json"}

    def send(mdl):
        url = f"{GEMINI_BASE}/models/{mdl}:generateContent"
        try:
            r = http_call(cancel, "POST", url, headers=headers, json=body, timeout=timeout)
        except requests.RequestException as e:
            return "retry", f"خطأ شبكة: {e}"
        if r.status_code == 200:
            try:
                js = r.json()
            except ValueError:
                return "retry", "ردّ غير صالح (ليس JSON)"
            cands = js.get("candidates") or []
            if not cands:
                return "bad_model", f"لم يرجع نتيجة: {js.get('promptFeedback') or js}"
            parts = (cands[0].get("content") or {}).get("parts") or []
            text = "\n".join(p.get("text", "") for p in parts if p.get("text") and not p.get("thought"))
            if not text.strip():
                return "bad_model", f"ردّ فارغ (finishReason={cands[0].get('finishReason')})"
            return "ok", text
        msg = _api_error_text(r)
        low = msg.lower()
        if r.status_code in (400, 401, 403) and ("api key" in low or "api_key" in low or "location is not supported" in low):
            return "fatal", f"Gemini رفض الطلب (HTTP {r.status_code}): {msg}"
        if r.status_code in (429, 500, 502, 503, 504):
            return "retry", f"HTTP {r.status_code}: {msg}"
        return "bad_model", f"HTTP {r.status_code}: {msg}"

    return _run_models(model, send, lambda: list_gemini_models(api_key, cancel), GEMINI_PREFERRED, cancel, "Gemini")


def list_claude_models(api_key, cancel=None):
    cancel = cancel or CancelToken()
    headers = {"x-api-key": api_key, "anthropic-version": CLAUDE_API_VERSION}
    r = http_call(cancel, "GET", f"{CLAUDE_BASE}/models", headers=headers, params={"limit": 100}, timeout=25)
    if r.status_code != 200:
        raise RuntimeError(f"HTTP {r.status_code}: {_api_error_text(r)}")
    return [m.get("id") for m in r.json().get("data", []) if m.get("id")]


def call_claude_api(api_key, model, file_path, instruction="اقرأ الملف", cancel=None, timeout=300):
    cancel = cancel or CancelToken()
    file_text = Path(file_path).read_text(encoding="utf-8")
    headers = {"x-api-key": api_key, "anthropic-version": CLAUDE_API_VERSION, "content-type": "application/json"}
    content = [{"type": "text", "text": f"محتوى الملف المرفق ({Path(file_path).name}):\n\n{file_text}"},
               {"type": "text", "text": instruction}]

    def send(mdl):
        body = {"model": mdl, "max_tokens": 8192, "messages": [{"role": "user", "content": content}]}
        try:
            r = http_call(cancel, "POST", f"{CLAUDE_BASE}/messages", headers=headers, json=body, timeout=timeout)
        except requests.RequestException as e:
            return "retry", f"خطأ شبكة: {e}"
        if r.status_code == 200:
            try:
                js = r.json()
            except ValueError:
                return "retry", "ردّ غير صالح (ليس JSON)"
            text = "\n".join(b.get("text", "") for b in js.get("content", []) if b.get("type") == "text")
            if not text.strip():
                return "bad_model", f"ردّ فارغ (stop_reason={js.get('stop_reason')})"
            return "ok", text
        msg = _api_error_text(r)
        if r.status_code in (401, 403) or "credit balance" in msg.lower():
            return "fatal", f"Claude API رفض الطلب (HTTP {r.status_code}): {msg}"
        if r.status_code in (429, 500, 502, 503, 504, 529):
            return "retry", f"HTTP {r.status_code}: {msg}"
        return "bad_model", f"HTTP {r.status_code}: {msg}"

    return _run_models(model, send, lambda: list_claude_models(api_key, cancel), CLAUDE_PREFERRED, cancel, "Claude API")


def find_claude_cli():
    for name in ("claude", "claude.cmd", "claude.exe"):
        p = shutil.which(name)
        if p:
            return p
    home = Path.home()
    for c in (home / ".local" / "bin" / "claude.exe", home / ".local" / "bin" / "claude",
              home / "AppData" / "Roaming" / "npm" / "claude.cmd", home / ".claude" / "local" / "claude"):
        try:
            if c.exists():
                return str(c)
        except OSError:
            pass
    return None


def call_claude_cli(file_path, cancel=None, timeout=900):
    cancel = cancel or CancelToken()
    exe = find_claude_cli()
    if not exe:
        raise RuntimeError("Claude Code غير مثبّت على هذا الجهاز.\nالتثبيت: npm install -g @anthropic-ai/claude-code\n"
                           "ثم شغّل الأمر claude في الطرفية مرة واحدة وسجّل الدخول.")
    data = Path(file_path).read_bytes()
    env = os.environ.copy()
    env.pop("ANTHROPIC_API_KEY", None)
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0) if os.name == "nt" else 0
    REQUESTS_DIR.mkdir(exist_ok=True)
    info_ar(f"⏳ تشغيل Claude Code مباشرة: {exe}")
    cancel.check()
    proc = subprocess.Popen([exe, "-p", CLI_PROMPT], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, cwd=str(REQUESTS_DIR), env=env, creationflags=flags,
                            start_new_session=(os.name != "nt"))
    cancel.proc = proc
    box = {}

    def run():
        try:
            box["res"] = proc.communicate(input=data)
        except Exception as e:
            box["exc"] = e

    th = threading.Thread(target=run, daemon=True)
    th.start()
    started = time.time()
    try:
        while th.is_alive():
            th.join(0.2)
            if cancel.is_set():
                _kill_process_tree(proc)
                raise Cancelled()
            if time.time() - started > timeout:
                _kill_process_tree(proc)
                raise RuntimeError(f"انتهت مهلة Claude Code ({timeout}ث).")
    finally:
        cancel.proc = None
    cancel.check()
    if "exc" in box:
        raise box["exc"]
    out, err = box["res"]
    out_t = (out or b"").decode("utf-8", errors="replace").strip()
    err_t = (err or b"").decode("utf-8", errors="replace").strip()
    if proc.returncode != 0:
        msg = (err_t or out_t or "بدون رسالة")[:600]
        hint = "\nشغّل claude في الطرفية وسجّل الدخول (/login) ثم أعد المحاولة." if re.search(r'log ?in|auth|credential|sign ?in', msg, re.I) else ""
        raise RuntimeError(f"Claude Code أعاد خطأ (رمز {proc.returncode}):\n{msg}{hint}")
    if not out_t:
        raise RuntimeError("ردّ Claude Code فارغ." + (f"\n{err_t[:400]}" if err_t else ""))
    return out_t


def ask_ai(cfg, path, cancel):
    prov = cfg["provider"]
    if prov == PROV_CLAUDE_API:
        return call_claude_api(cfg["claude_key"], cfg["claude_model"], path, "اقرأ الملف", cancel)
    if prov == PROV_CLAUDE_CLI:
        return call_claude_cli(path, cancel)
    return call_gemini(cfg["gem_key"], cfg["gem_model"], path, "اقرأ الملف", cancel)


def provider_label(cfg):
    prov = cfg["provider"]
    if prov == PROV_CLAUDE_API:
        return f"Claude API ({cfg['claude_model']})"
    if prov == PROV_CLAUDE_CLI:
        return "Claude Code (مباشر)"
    return f"Gemini ({cfg['gem_model']})"


def clean_for_telegram(t):
    t = re.sub(r'\*\*', '', t)
    t = re.sub(r'^#{1,6}\s*', '', t, flags=re.M)
    t = re.sub(r'^\s*[\*\-]\s+', '• ', t, flags=re.M)
    return t.replace('`', '')


def split_text(text, limit=3800):
    chunks, cur = [], ""
    for line in text.splitlines(True):
        if len(cur) + len(line) > limit and cur:
            chunks.append(cur)
            cur = ""
        while len(line) > limit:
            chunks.append(line[:limit])
            line = line[limit:]
        cur += line
    if cur.strip():
        chunks.append(cur)
    return chunks


def send_telegram(token, chat_id, text):
    url = f"https://api.telegram.org/bot{token}/sendMessage"
    chunks = split_text(text)
    for ch in chunks:
        r = requests.post(url, data={'chat_id': chat_id, 'text': ch, 'disable_web_page_preview': True}, timeout=20)
        if r.status_code != 200:
            return False, f"HTTP {r.status_code}: {r.text[:200]}"
        time.sleep(0.5)
    return True, f"{len(chunks)} رسالة"


def send_telegram_file(token, chat_id, path, caption=""):
    url = f"https://api.telegram.org/bot{token}/sendDocument"
    with open(path, "rb") as f:
        r = requests.post(url, data={'chat_id': chat_id, 'caption': caption[:1000]},
                          files={'document': (Path(path).name, f, 'text/plain')}, timeout=60)
    if r.status_code != 200:
        return False, f"HTTP {r.status_code}: {r.text[:200]}"
    return True, Path(path).name


def send_to_external(url, text):
    if not EXTERNAL_RECEIVER_ENABLED:
        return False, "المستقبل الخارجي معلّق مؤقتاً"
    r = requests.post(url, json={"symbol": SYMBOL, "text": text, "time": datetime.now().isoformat()}, timeout=20)
    return r.status_code < 300, f"HTTP {r.status_code}"


# ==========================================================
# جسر الهاتف (Phone Bridge): محلي + Firebase Firestore (افتراضي)
# ==========================================================
BRIDGE_HTTP_PORT = 8765
BRIDGE_UDP_PORT = 8766
BRIDGE_QUIET_SEC = 25
BUSY_ACTIONS = ("connect", "fetch", "fetch_ai", "ai", "make_file", "tg_file")
CHART_REMOTE_INTERVAL = 60.0
LAST_REMOTE = [0.0]
LAST_DIALOG = [""]


def new_pair_code():
    alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    raw = "".join(secrets.choice(alphabet) for _ in range(12))
    return "-".join(raw[i:i + 4] for i in range(0, 12, 4))


def norm_code(c):
    return re.sub(r'[^A-Za-z0-9]', '', str(c or '')).upper()


def _ver(text):
    if not text:
        return 0
    return (zlib.crc32(text.encode("utf-8")) & 0x7FFFFFFF) or 1


def local_ip():
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        try:
            return socket.gethostbyname(socket.gethostname())
        except Exception:
            return "127.0.0.1"


def _patch_dialogs():
    for n in ("showinfo", "showwarning", "showerror"):
        real = getattr(messagebox, n)

        def mk(real=real):
            def f(title=None, message=None, **kw):
                if time.time() - LAST_REMOTE[0] < BRIDGE_QUIET_SEC:
                    LAST_DIALOG[0] = str(message)
                    return None
                return real(title, message, **kw)
            return f
        setattr(messagebox, n, mk())


_patch_dialogs()


def _fs_encode_val(v):
    if isinstance(v, bool):
        return {"booleanValue": v}
    if isinstance(v, int):
        return {"integerValue": str(v)}
    if isinstance(v, float):
        return {"doubleValue": v}
    return {"stringValue": str(v)}


def _fs_encode_doc(d):
    return {"fields": {str(k): _fs_encode_val(v) for k, v in d.items() if v is not None}}


def _fs_decode_val(obj):
    if not isinstance(obj, dict):
        return None
    if "stringValue" in obj:
        return obj["stringValue"]
    if "booleanValue" in obj:
        return bool(obj["booleanValue"])
    if "integerValue" in obj:
        return int(obj["integerValue"])
    if "doubleValue" in obj:
        return float(obj["doubleValue"])
    if "mapValue" in obj:
        f = obj["mapValue"].get("fields") or {}
        return {k: _fs_decode_val(v) for k, v in f.items()}
    return None


def _fs_decode_doc(js):
    if not isinstance(js, dict) or "fields" not in js:
        return {}
    return {k: _fs_decode_val(v) for k, v in (js.get("fields") or {}).items()}


def _make_handler(br):
    class H(BaseHTTPRequestHandler):
        server_version = "SMCBridge/1.0"

        def log_message(self, fmt, *args):
            pass

        def _send(self, code, obj):
            b = json.dumps(obj, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(b)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(b)

        def _authed(self):
            t = norm_code(self.headers.get("X-Token", ""))
            return bool(t) and hmac.compare_digest(t.encode(), br.code_norm.encode())

        def do_GET(self):
            try:
                path, _, qs = self.path.partition("?")
                if path == "/ping":
                    return self._send(200, {"smc": 1, "name": br.name})
                if not self._authed():
                    return self._send(401, {"ok": False, "error": "رمز الربط غير صحيح"})
                LAST_REMOTE[0] = time.time()
                if path == "/state":
                    return self._send(200, br.snap)
                if path == "/content":
                    k = parse_qs(qs).get("k", [""])[0]
                    c = br.contents.get(k)
                    return self._send(200 if c else 404, c or {"ok": False, "error": "لا يوجد محتوى"})
                self._send(404, {"ok": False, "error": "مسار غير معروف"})
            except Exception as e:
                logger.error("bridge GET: %s", e)

        def do_POST(self):
            try:
                path = self.path.split("?")[0]
                if not self._authed():
                    return self._send(401, {"ok": False, "error": "رمز الربط غير صحيح"})
                LAST_REMOTE[0] = time.time()
                n = int(self.headers.get("Content-Length", "0") or 0)
                raw = self.rfile.read(n).decode("utf-8") if n else ""
                body = json.loads(raw) if raw.strip() else {}
                if path == "/act":
                    return self._send(200, br.handle(body.get("action"), body.get("params") or {}))
                self._send(404, {"ok": False, "error": "مسار غير معروف"})
            except Exception as e:
                try:
                    self._send(500, {"ok": False, "error": str(e)})
                except Exception:
                    pass
    return H


class Bridge:
    def __init__(self, app):
        self.app = app
        self.name = (platform.node() or "PC")[:120]
        self.stop_ev = threading.Event()
        self.snap = {}
        self.contents = {}
        self.code_norm = ""
        self.fb_on = True
        self.fb_url = DEFAULT_FB_URL
        self.fb_secret = DEFAULT_FB_API_KEY
        self.fb_status = "جاري الاتصال..."
        self.http_port = 0
        self.httpd = None
        self.ip = "?"
        self._last_tick = 0.0
        self._fkey = None
        self._ftext = ""
        self._shown_dialog = ""
        self._ind_uploads = {}
        self.started = False

    def start(self):
        if self.started:
            return
        self.started = True
        self.ip = local_ip()
        self.tick(force=True)
        try:
            self.app.save_settings()
        except Exception:
            pass
        for port in range(BRIDGE_HTTP_PORT, BRIDGE_HTTP_PORT + 10):
            try:
                self.httpd = ThreadingHTTPServer(("0.0.0.0", port), _make_handler(self))
                self.http_port = port
                break
            except OSError:
                continue
        if self.httpd is not None:
            threading.Thread(target=self.httpd.serve_forever, daemon=True).start()
            info_ar(f"📱 الخادم المحلي للهاتف يعمل: http://{self.ip}:{self.http_port}")
        else:
            error_ar("⚠ تعذر تشغيل الخادم المحلي للهاتف (المنافذ مشغولة).")
        threading.Thread(target=self._udp_loop, daemon=True).start()
        threading.Thread(target=self._fb_loop, daemon=True).start()

    def stop(self):
        self.stop_ev.set()
        try:
            if self.httpd is not None:
                threading.Thread(target=self.httpd.shutdown, daemon=True).start()
        except Exception:
            pass

    def status_text(self):
        loc = f"محلي: {self.ip}:{self.http_port}" if self.http_port else "محلي: متوقف"
        return f"{loc}  |  Firebase: {self.fb_status}"

    def _udp_loop(self):
        try:
            s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            s.bind(("", BRIDGE_UDP_PORT))
            s.settimeout(1.0)
        except OSError as e:
            error_ar(f"⚠ تعذر تشغيل الاكتشاف التلقائي (UDP {BRIDGE_UDP_PORT}): {e}")
            return
        while not self.stop_ev.is_set():
            try:
                data, addr = s.recvfrom(1024)
            except socket.timeout:
                continue
            except OSError:
                break
            if data.strip() == b"SMC_DISCOVER":
                msg = json.dumps({"smc": 1, "port": self.http_port, "name": self.name}).encode("utf-8")
                try:
                    s.sendto(msg, addr)
                except OSError:
                    pass
        try:
            s.close()
        except Exception:
            pass

    @staticmethod
    def _as_list(app, v):
        try:
            if isinstance(v, (list, tuple)):
                return [str(x) for x in v]
            return [str(x) for x in app.tk.splitlist(v)]
        except Exception:
            return []

    def _c(self, name, text):
        t = (text or "")[:700000]
        return {"name": name[:160], "text": t, "ver": _ver(t)}

    def _file_info(self):
        p = self.app.last_file
        if not p:
            return "", ""
        try:
            st = os.stat(p)
            key = (str(p), st.st_mtime_ns, st.st_size)
            if key != self._fkey:
                self._fkey = key
                self._ftext = Path(p).read_text(encoding="utf-8")
            return Path(p).name, self._ftext
        except Exception:
            return "", ""

    def tick(self, force=False):
        now = time.time()
        if not force and now - self._last_tick < 0.6:
            return
        self._last_tick = now
        a = self.app
        try:
            cfg = a.cfg()
            if not norm_code(cfg.get("br_code")):
                a.v["br_code"].set(DEFAULT_PAIR_CODE)
                cfg = a.cfg()
            self.code_norm = norm_code(cfg["br_code"])
            self.fb_on = bool(a.br_fb_on.get())
            self.fb_url = cfg.get("br_fb_url", "") or DEFAULT_FB_URL
            self.fb_secret = cfg.get("br_fb_secret", "") or DEFAULT_FB_API_KEY

            fname, ftext = self._file_info()
            a._refresh_watch_state_json()
            try:
                watch_payload = json.loads(a.watch_state_json) if a.watch_state_json else a._watch_payload()
            except Exception:
                watch_payload = a._watch_payload()
            try:
                alerts_arr = json.loads(a.watch_json or "[]")
                if not isinstance(alerts_arr, list):
                    alerts_arr = []
            except Exception:
                alerts_arr = []
            lists = {
                "symbols": (list(a.sym_vis or a.sym_all) or [cfg["symbol"]])[:400],
                "providers": PROVIDERS,
                "gem_models": self._as_list(a, a.cb_gem.cget("values")),
                "claude_models": self._as_list(a, a.cb_claude.cget("values")),
                "tg_modes": ["يدوي", "تلقائي"],
                "presets": PRESET_PROMPTS,
                "mt5_indicators": list(a.available_indicators)[:250],
                "active_indicators": list(a.active_indicators),
                "ind_hint": str(a.lbl_ind_hint.cget("text") if hasattr(a, "lbl_ind_hint") else ""),
                "mirror": {
                    "on": bool(getattr(a, "mirror_enabled", False)),
                    "show": bool(getattr(a, "mirror_show", True)),
                    "obj_show": bool(getattr(a, "mirror_obj_show", True)),
                    "obj_types": dict(getattr(a, "mirror_obj_types", {})),
                    "cfg": copy.deepcopy(getattr(a, "mirror_cfg", {})),
                    "catalog": copy.deepcopy(list(getattr(a, "mirror_catalog", []))[:40]),
                    "state_txt": str(a.lbl_mirror_state.cget("text") if hasattr(a, "lbl_mirror_state") else ""),
                },
                "watch_state": watch_payload,
                "alerts": alerts_arr[-80:],
            }
            file_ver_key = f"{fname}|{ftext}" if (fname or ftext) else ""
            contents = {
                "data": self._c("SMC_data.txt", a.data_text),
                "file": {"name": (fname or "SMC_request.txt")[:160], "text": (ftext or "")[:700000], "ver": _ver(file_ver_key)},
                "answer": self._c("SMC_answer.txt", a.last_answer),
                "prompt": self._c("prompt.txt", a.prompt_text.get("1.0", "end").rstrip("\n")),
                "lists": self._c("lists.json", json.dumps(lists, ensure_ascii=False)),
                "chart": self._c("SMC_chart.json", a.chart_json),
                "alerts": self._c("SMC_alerts.json", a.watch_json or "[]"),
                "watch": self._c("SMC_watch.json", a.watch_state_json or "{}"),
            }
            try:
                log_tail = a.log_box.get("end-41l", "end-1c")
            except Exception:
                log_tail = ""
            snap = {
                "ok": 1, "name": self.name[:120],
                "mt5": bool(a.mt5_ok), "conn": str(a.lbl_conn.cget("text"))[:120],
                "busy": bool(a.busy), "ai": bool(a.ai_running),
                "status": str(a.lbl_status.cget("text"))[:400],
                "price": str(a.lbl_price.cget("text"))[:240],
                "symbol": str(cfg["symbol"])[:40],
                "tfs": {n: bool(v.get()) for n, v in a.tf_vars.items()},
                "chain": bool(a.chain.get()),
                "provider": str(cfg["provider"])[:80],
                "gem_model": str(cfg["gem_model"])[:100],
                "claude_model": str(cfg["claude_model"])[:100],
                "tg_mode": str(cfg["tg_mode"])[:30],
                "label": str(a.last_label or "")[:120],
                "chart_active": bool(a.chart_active),
                "chart_tf": str(a.chart_tf or "M15")[:12],
                "vers": {k: c["ver"] for k, c in contents.items()},
                "log": log_tail.strip()[-3500:],
            }
            self.contents = contents
            self.snap = snap
            d = LAST_DIALOG[0]
            if d and d != self._shown_dialog:
                self._shown_dialog = d
                a.lbl_status.config(text="ℹ️ " + d.splitlines()[0][:160])
            a.lbl_bridge.config(text=self.status_text())
        except Exception as e:
            logger.error("bridge tick: %s", e)

    def handle(self, action, params):
        if action == "hb":
            return {"ok": True}
        LAST_REMOTE[0] = time.time()
        box = {}
        ev = threading.Event()

        def job():
            try:
                box["r"] = self._do(action, params if isinstance(params, dict) else {})
            except Exception as e:
                logger.exception("bridge action %s", action)
                box["r"] = {"ok": False, "error": f"خطأ على الكمبيوتر: {e}"}
            finally:
                ev.set()

        info_ar(f"📱 أمر من الهاتف: {action}")
        self.app.ui(job)
        if not ev.wait(28):
            return {"ok": False, "error": "انتهت مهلة التنفيذ على الكمبيوتر (هل اللوحة مفتوحة؟)"}
        return box.get("r") or {"ok": False, "error": "بدون ردّ"}

    def _apply(self, p):
        a = self.app
        sym = str(p.get("symbol") or "").strip()
        if sym and sym != a.v["symbol"].get().strip():
            a.v["symbol"].set(sym)
            a._apply_symbol_change()
        tfs = p.get("tfs")
        if isinstance(tfs, dict):
            for n, val in tfs.items():
                if n in a.tf_vars:
                    a.tf_vars[n].set(bool(val))
        if "chain" in p:
            a.chain.set(bool(p["chain"]))
        prov = p.get("provider")
        if prov in PROVIDERS and prov != a.v["provider"].get():
            a.v["provider"].set(prov)
            a._on_provider_change()
        for k in ("gem_model", "claude_model"):
            if p.get(k):
                a.v[k].set(str(p[k]))
        if p.get("tg_mode") in ("يدوي", "تلقائي"):
            a.v["tg_mode"].set(p["tg_mode"])

    def _do(self, action, p):
        a = self.app
        LAST_DIALOG[0] = ""
        if action in BUSY_ACTIONS and a.busy:
            return {"ok": False, "error": "الكمبيوتر مشغول بعملية أخرى — انتظر أو اضغط إيقاف"}
        if action == "connect":
            a.connect_async()
        elif action in ("fetch", "fetch_ai", "fetch_make_file"):
            self._apply(p)
            a.start_fetch(then_ai=(action == "fetch_ai"), then_make_file=(action == "fetch_make_file"))
        elif action == "ai":
            self._apply(p)
            a.start_ai()
        elif action == "make_file":
            self._apply(p)
            pth = a._prepare_file()
            if pth is None:
                return {"ok": False, "error": LAST_DIALOG[0] or "تعذر إنشاء الملف"}
            self.tick(force=True)
            text = Path(pth).read_text(encoding="utf-8")
            return {"ok": True, "name": Path(pth).name, "file_ver": _ver(f"{Path(pth).name}|{text}")}
        elif action == "tg_answer":
            a.send_telegram_async()
        elif action == "tg_file":
            a.send_file_telegram_async()
        elif action == "stop":
            a.stop_ai()
        elif action == "set":
            self._apply(p)
        elif action == "set_prompt":
            a._set_box(a.prompt_text, str(p.get("text", "")))
            a.prompt_text.tag_add("rtl", "1.0", "end")
        elif action == "reset_prompt":
            a.reset_prompts()
        elif action == "models":
            a.refresh_models_async()
        elif action == "save":
            a.save_settings()
        elif action == "chart_start":
            tf = str(p.get("tf") or "").strip()
            a.start_live_chart(tf=(tf if tf in TF_MAP else None), switch_tab=True, force_remote=True)
        elif action == "chart_stop":
            a.stop_live_chart()
        elif action == "chart_tf":
            tf = str(p.get("tf") or "").strip()
            if tf in TF_MAP:
                a.set_chart_timeframe(tf, force_remote=True)
        elif action == "chart_refresh":
            tf = str(p.get("tf") or "").strip()
            if tf in TF_MAP:
                a.chart_tf = tf
            a.refresh_live_chart_once()
        elif action == "fetch_indicators":
            a.refresh_mt5_indicators()
        elif action == "indicators_set":
            inds = p.get("indicators")
            if isinstance(inds, list):
                a.set_active_indicators(inds, sync_remote=False)
        elif action == "upload_indicator":
            fname = str(p.get("filename") or "").strip()
            b64 = str(p.get("data_b64") or "").strip()
            if not fname or not b64:
                return {"ok": False, "error": "ملف المؤشر غير مكتمل"}
            try:
                raw = base64.b64decode(b64)
            except Exception:
                return {"ok": False, "error": "فشل فك تشفير ملف المؤشر"}
            return a.install_mt5_indicator_bytes(fname, raw)
        elif action == "upload_indicator_chunk":
            uid = str(p.get("upload_id") or "").strip()
            fname = str(p.get("filename") or "").strip()
            c_idx = int(p.get("chunk_idx") or 0)
            total_c = int(p.get("total_chunks") or 1)
            chunk = str(p.get("data_b64") or "")
            if not uid or not fname or total_c <= 0 or c_idx < 0 or c_idx >= total_c:
                return {"ok": False, "error": "بيانات جزء الملف غير صالحة"}
            rec = self._ind_uploads.setdefault(uid, {"filename": fname, "total": total_c, "parts": {}})
            rec["parts"][c_idx] = chunk
            if len(rec["parts"]) < rec["total"]:
                return {"ok": True, "partial": True, "received": len(rec["parts"])}
            full_b64 = "".join(rec["parts"][i] for i in range(rec["total"]))
            self._ind_uploads.pop(uid, None)
            try:
                raw = base64.b64decode(full_b64)
            except Exception:
                return {"ok": False, "error": "فشل تجميع وفك تشفير ملف المؤشر"}
            return a.install_mt5_indicator_bytes(rec["filename"], raw)
        elif action == "watch_start":
            a.watcher.start()
            a.watch_remote_msg = "🟢 تم تشغيل المراقب الذكي"
            a.watch_update_status()
            a.save_settings()
        elif action == "watch_stop":
            a.watcher.stop()
            a.watch_remote_msg = "⏹ تم إيقاف المراقب الذكي"
            a.watch_update_status()
            a.save_settings()
        elif action == "watch_toggle_run":
            a.watch_toggle_run()
            a.watch_remote_msg = "🟢 تم تشغيل المراقب الذكي" if a.watcher.running else "⏹ تم إيقاف المراقب الذكي"
        elif action == "watch_set_tg":
            en = bool(p.get("enabled", True))
            a.watch_tg.set(en)
            a.watch_remote_msg = "📨 تيليجرام المراقب: مفعّل" if en else "🔕 تيليجرام المراقب: معطّل"
            a.save_settings()
        elif action == "watch_toggle_plan":
            pid = str(p.get("pid") or "").strip()
            if not pid or not any(x["id"] == pid for x in a.watcher.snapshot()):
                return {"ok": False, "error": "لم يتم العثور على الصفقة المحددة"}
            a.watcher.toggle(pid)
            a.refresh_watch_tree()
            a.save_settings()
        elif action == "watch_toggle_plan_vis":
            pid = str(p.get("pid") or "").strip()
            res = a.watch_toggle_plan_chart_vis_remote(pid)
            if not res.get("ok"):
                return res
        elif action == "watch_set_chart_vis":
            a.watch_set_chart_vis_remote(bool(p.get("show", True)))
        elif action == "mirror_toggle":
            a.toggle_mirror()
        elif action == "mirror_toggle_show":
            a.toggle_mirror_show()
        elif action == "mirror_set_obj_show":
            a.mirror_obj_show = bool(p.get("visible", True))
            a._request_draw()
            a.save_settings()
            if a.chart_active:
                a.chart_push_remote_ev.set()
                a.chart_wake_ev.set()
        elif action == "mirror_set_obj_type":
            tag = str(p.get("tag") or "").strip()
            if tag in a.mirror_obj_types:
                a.mirror_obj_types[tag] = bool(p.get("visible", True))
                a._request_draw()
                a.save_settings()
                if a.chart_active:
                    a.chart_push_remote_ev.set()
                    a.chart_wake_ev.set()
        elif action == "mirror_cfg_set":
            k = str(p.get("key") or "").strip()
            field = str(p.get("field") or "").strip()
            if k and field in ("visible", "color", "width", "style"):
                val = p.get("value")
                if field == "visible":
                    val = bool(val)
                elif field == "width":
                    try:
                        val = max(0.5, min(6.0, float(val)))
                    except Exception:
                        val = 1.6
                elif field == "style":
                    val = str(val) if str(val) in ("line", "dots", "hist") else "line"
                else:
                    val = str(val or "#F59E0B")
                a._mirror_cfg_set(k, field, val)
                a.save_settings()
        elif action == "mirror_set_all":
            a._mirror_set_all(bool(p.get("visible", True)))
            a.save_settings()
        elif action == "mirror_reset":
            a._mirror_reset_cfg()
            a.save_settings()
        elif action == "watch_delete":
            pid = str(p.get("pid") or "").strip()
            a.watcher.remove(pid)
            a.refresh_watch_tree()
            a.save_settings()
        elif action == "watch_clear_done":
            a.watcher.clear_finished()
            a.refresh_watch_tree()
            a.save_settings()
        elif action == "watch_test":
            a.watch_test_alert()
        elif action == "watch_clear_alerts":
            a.watch_clear_alerts()
        elif action == "watch_add":
            res = a.watch_add_remote(
                str(p.get("text") or ""),
                str(p.get("symbol") or ""),
                str(p.get("mode") or "ai"),
                str(p.get("internal_ai_url") or ""),
            )
            if not res.get("ok"):
                return res
        elif action == "watch_add_condition":
            res = a.watch_add_condition_remote(
                str(p.get("pid") or ""),
                str(p.get("text") or ""),
                bool(p.get("replace", False)),
                str(p.get("internal_ai_url") or ""),
            )
            if not res.get("ok"):
                return res
        elif action in ("internal_gemini", "make_file_internal_gemini"):
            if action == "make_file_internal_gemini":
                self._apply(p)
                pth = a._prepare_file()
                if pth is None:
                    return {"ok": False, "error": LAST_DIALOG[0] or "اجلب البيانات الحية أولاً"}
                self.tick(force=True)
            a.start_internal_gemini(remote_relay=True)
        else:
            return {"ok": False, "error": f"أمر غير معروف: {action}"}
        msg = LAST_DIALOG[0]
        if msg and action != "set":
            return {"ok": False, "error": msg}
        self.tick(force=True)
        return {"ok": True}

    # ---------- Firebase (Firestore REST افتراضياً + دعم RTDB) ----------
    def _is_firestore(self):
        u = (self.fb_url or "").strip()
        return u.startswith("firestore://") or "firestore.googleapis.com" in u

    def _fs_base(self):
        u = (self.fb_url or "").strip()
        if u.startswith("firestore://"):
            rest = u[len("firestore://"):].strip("/")
            parts = rest.split("/", 1)
            proj = parts[0] or DEFAULT_FB_PROJECT_ID
            db = parts[1] if len(parts) > 1 and parts[1] else "(default)"
            return f"https://firestore.googleapis.com/v1/projects/{proj}/databases/{db}/documents"
        return u.rstrip("/")

    def _fs_req(self, method, doc_path, payload=None):
        url = f"{self._fs_base()}/{doc_path.lstrip('/')}"
        key = (self.fb_secret or "").strip() or DEFAULT_FB_API_KEY
        params = {"key": key} if key else None
        body = json.dumps(_fs_encode_doc(payload), ensure_ascii=False).encode("utf-8") if payload is not None else None
        return requests.request(method, url, params=params, data=body, timeout=12,
                                headers={"Content-Type": "application/json; charset=utf-8"})

    def _rtdb(self, method, room, path, data=None):
        url = f"{self.fb_url.rstrip('/')}/rooms/{room}/{path}.json"
        params = {"auth": self.fb_secret} if self.fb_secret else None
        body = json.dumps(data, ensure_ascii=False).encode("utf-8") if data is not None else None
        return requests.request(method, url, params=params, data=body, timeout=10,
                                headers={"Content-Type": "application/json; charset=utf-8"})

    @staticmethod
    def _fb_check(r, allow_404=False):
        if allow_404 and r.status_code == 404:
            return
        if r.status_code in (401, 403):
            raise RuntimeError(f"Firebase رفض الوصول ({r.status_code}) — راجع Rules أو المفتاح")
        if r.status_code != 200:
            raise RuntimeError(f"Firebase HTTP {r.status_code}: {r.text[:140]}")

    def _fb_loop(self):
        last_cmd = None
        last_state_json = ""
        last_state_at = 0.0
        pushed = {}
        last_err = ""
        while not self.stop_ev.wait(0.4):
            if not (self.fb_on and self.fb_url.strip() and len(self.code_norm) >= 12):
                self.fb_status = "معطّل"
                last_cmd = None
                pushed.clear()
                last_state_json = ""
                continue
            room = self.code_norm.lower()
            try:
                if self._is_firestore():
                    pending_resp_doc = None
                    # 1) قراءة أوامر الهاتف / الويب
                    r = self._fs_req("GET", f"rooms/{room}/items/cmd")
                    self._fb_check(r, allow_404=True)
                    cmd = _fs_decode_doc(r.json()) if r.status_code == 200 else None
                    if last_cmd is None:
                        last_cmd = cmd.get("id", "") if isinstance(cmd, dict) else ""
                    elif isinstance(cmd, dict) and cmd.get("id") and cmd.get("id") != last_cmd:
                        last_cmd = cmd["id"]
                        act = cmd.get("action")
                        LAST_REMOTE[0] = time.time()
                        if act != "hb":
                            try:
                                params = json.loads(cmd.get("paramsJson") or "{}")
                            except Exception:
                                params = {}
                            res = self.handle(act, params)
                            if not (act in ("internal_gemini", "make_file_internal_gemini") and res.get("ok") and not self.app.v["gem_key"].get().strip()):
                                pending_resp_doc = {
                                    "kind": "resp",
                                    "id": str(last_cmd)[:80],
                                    "ok": bool(res.get("ok")),
                                    "error": str(res.get("error") or "")[:1200],
                                    "name": str(res.get("name") or "")[:160],
                                    "file_ver": int(res.get("file_ver") or 0),
                                    "ts": int(time.time()),
                                }

                    # 2) تحديث حالة اللوحة الأم أولاً
                    snap = dict(self.snap)
                    if snap:
                        fs_snap = {
                            "ok": 1,
                            "name": str(snap.get("name") or "PC")[:120],
                            "mt5": bool(snap.get("mt5")),
                            "conn": str(snap.get("conn") or "")[:120],
                            "busy": bool(snap.get("busy")),
                            "ai": bool(snap.get("ai")),
                            "status": str(snap.get("status") or "")[:400],
                            "price": str(snap.get("price") or "")[:240],
                            "symbol": str(snap.get("symbol") or "XAUUSD")[:40],
                            "tfsJson": json.dumps(snap.get("tfs") or {}, ensure_ascii=False)[:500],
                            "chain": bool(snap.get("chain")),
                            "provider": str(snap.get("provider") or PROV_GEMINI)[:80],
                            "gem_model": str(snap.get("gem_model") or GEMINI_DEFAULT_MODEL)[:100],
                            "claude_model": str(snap.get("claude_model") or CLAUDE_DEFAULT_MODEL)[:100],
                            "tg_mode": str(snap.get("tg_mode") or "يدوي")[:30],
                            "label": str(snap.get("label") or "")[:120],
                            "chart_active": bool(snap.get("chart_active")),
                            "chart_tf": str(snap.get("chart_tf") or "M15")[:12],
                            "versJson": json.dumps(snap.get("vers") or {}, ensure_ascii=False)[:1000],
                            "log": str(snap.get("log") or "")[:5500],
                            "ts": int(time.time()),
                        }
                        cmp_obj = dict(fs_snap)
                        cmp_obj.pop("ts", None)
                        js = json.dumps(cmp_obj, ensure_ascii=False, sort_keys=True)
                        now = time.time()
                        if js != last_state_json or now - last_state_at > 8:
                            self._fb_check(self._fs_req("PATCH", f"rooms/{room}", fs_snap))
                            last_state_json, last_state_at = js, now

                    # 3) رفع المحتويات والملفات المتغيرة قبل إرسال resp لضمان وصول الملف الجديد فوراً
                    for k, c in list(self.contents.items()):
                        if k == "chart" and not snap.get("chart_active"):
                            continue
                        if c["ver"] and pushed.get(k) != c["ver"]:
                            item_doc = {
                                "kind": k,
                                "name": str(c["name"])[:160],
                                "text": str(c["text"])[:700000],
                                "ver": int(c["ver"]),
                                "ts": int(time.time()),
                            }
                            resp_push = self._fs_req("PATCH", f"rooms/{room}/items/{k}", item_doc)
                            if k in ("alerts", "watch") and resp_push.status_code in (401, 403):
                                # Fallback cleanly: alerts & watch_state are already embedded inside lists
                                pushed[k] = c["ver"]
                                continue
                            self._fb_check(resp_push)
                            pushed[k] = c["ver"]

                    # 4) إرسال رد التنفيذ بعد اكتمال رفع الملف والمحتوى
                    if pending_resp_doc is not None:
                        self._fb_check(self._fs_req("PATCH", f"rooms/{room}/items/resp", pending_resp_doc))
                else:
                    # وضع Realtime Database الاختياري
                    r = self._rtdb("GET", room, "cmd")
                    self._fb_check(r)
                    cmd = r.json() if r.text.strip() not in ("", "null") else None
                    if last_cmd is None:
                        last_cmd = cmd.get("id", "") if isinstance(cmd, dict) else ""
                    elif isinstance(cmd, dict) and cmd.get("id") and cmd.get("id") != last_cmd:
                        last_cmd = cmd["id"]
                        act = cmd.get("action")
                        LAST_REMOTE[0] = time.time()
                        if act != "hb":
                            res = self.handle(act, cmd.get("params") or {})
                            self._rtdb("PUT", room, "resp", {"id": last_cmd, "res": res})
                    snap = dict(self.snap)
                    js = json.dumps(snap, ensure_ascii=False, sort_keys=True)
                    now = time.time()
                    if snap and (js != last_state_json or now - last_state_at > 10):
                        snap["ts"] = int(now)
                        self._fb_check(self._rtdb("PUT", room, "state", snap))
                        last_state_json, last_state_at = js, now
                    for k, c in list(self.contents.items()):
                        if k == "chart" and not snap.get("chart_active"):
                            continue
                        if c["ver"] and pushed.get(k) != c["ver"]:
                            self._fb_check(self._rtdb("PUT", room, f"content/{k}", c))
                            pushed[k] = c["ver"]

                self.fb_status = "متصل ✅"
                last_err = ""
            except Exception as e:
                self.fb_status = f"خطأ ❌ {str(e)[:60]}"
                if str(e) != last_err:
                    last_err = str(e)
                    error_ar(f"⚠ Firebase: {e}")


# ==========================================================
# 🎯 المراقب الذكي للصفقات v2 (متزامن مع إغلاق شموع الدقيقة)
# ----------------------------------------------------------
# 1) تلصق تحليلك (أو أي شروط تكتبها بحرّية) فيحوّلها الذكاء الاصطناعي إلى قواعد منظّمة (مرة واحدة فقط عند الإضافة)،
#    وبدون مفتاح يعمل المحلّل المحلي (Regex) كاحتياط.
# 2) خيط مراقبة ينام حتى حدود الدقيقة التالية، وعند إغلاق كل شمعة M1 يقرأ الشمعة الجديدة فقط
#    (والفريمات الأعلى فقط عند إغلاقها) ثم يقيّم الشروط. لا فحص في منتصف الشمعة ولا استعلام كل ثانية.
# 3) عند تحقق الشروط: تنبيه صوتي + نافذة + Telegram + تحديث لتطبيق الهاتف.
# ==========================================================
WATCH_DELAY_SEC = 1.5     # ننتظر هذه الثواني بعد حدود الدقيقة ليُغلق الوسيط الشمعة
WATCH_RETRY_SEC = 2.0     # إعادة المحاولة إن لم تظهر الشمعة الجديدة بعد
WATCH_RETRY_MAX = 9       # أقصى محاولات (~18 ثانية) ثم ننتظر الدقيقة التالية
WATCH_TF_PREF = ("M5", "M15", "M1", "M30", "H1", "H4")
WATCH_MODES = ["🧠 ذكاء اصطناعي (يفهم أي شروط)", "محلّل محلي (حسب نص التحليل)", "لمس النطاق فقط", "لمس + شمعة رفض"]
WATCH_MODE_KEYS = ("ai", "auto", "touch", "reject")
WATCH_STATE_AR = {
    "waiting": "⏳ ينتظر الدخول",
    "triggered": "🔔 تحققت شروط الدخول",
    "cancelled": "🚫 ملغاة",
    "sl": "🛑 ضرب الوقف",
    "done": "✅ اكتملت الأهداف",
}
_WP_DIGITS = str.maketrans("٠١٢٣٤٥٦٧٨٩٫", "0123456789.")
_WP_N = r'(\d+(?:\.\d+)?)'
_WP_TF = r'(?:(M15|M30|M1|M5|H1|H4|D1)\s*)?'
_WP_BUL = r'^[ \t•\-\u2022▪●]*'
_WP_CLOSE = re.compile(r'[اإ]غلاق\s*(?:شمعة\s*)?' + _WP_TF + r'(?:شمعة\s*)?(فوق|أعلى|اعلى|تحت|أسفل|اسفل)\s*(?:مستوى\s*)?' + _WP_N, re.I)
_WP_BREAK = re.compile(r'كسر\s*(?:مستوى\s*)?' + _WP_N + r'\s*(للأسفل|للاسفل|لأسفل|لاسفل|للأعلى|للاعلى|لأعلى|لاعلى)?', re.I)
_WP_TRIG = re.compile(r'عند\s*[اإ]غلاق\s*(?:شمعة\s*)?' + _WP_TF + r'(?:شمعة\s*)?(فوق|أعلى|اعلى|تحت|أسفل|اسفل)\s*(?:مستوى\s*)?' + _WP_N, re.I)
_WP_TPW = {"الأول": 1, "الاول": 1, "الثاني": 2, "الثالث": 3, "الرابع": 4}


def _wp_norm(t):
    t = str(t or "").translate(_WP_DIGITS)
    t = re.sub(r'(?<=\d),(?=\d{3}(?!\d))', '', t)
    for a in ("\u200f", "\u200e", "\u202b", "\u202c", "\u2066", "\u2069"):
        t = t.replace(a, "")
    for a in ("–", "—", "‑", "−"):
        t = t.replace(a, "-")
    t = t.replace("،", ",").replace("：", ":")
    t = re.sub(r'[`*#|]', ' ', t)
    return t


def _wp_fmt(x):
    if x is None:
        return "-"
    return f"{float(x):.5f}".rstrip("0").rstrip(".")


def _wp_dir(w):
    w = w or ""
    if "سفل" in w or w == "تحت":
        return "below"
    if "علي" in w or "على" in w or w == "فوق":
        return "above"
    return None


def _wp_val(label_rx, block):
    m = re.search(_WP_BUL + label_rx + r'[ \t]*[:：]?[ \t]*[^\d\n]{0,28}\n?[ \t]*' + _WP_N, block, re.M | re.I)
    return float(m.group(1)) if m else None


def _wp_tps(block):
    got = {}
    nxt = 1
    rx = re.compile(_WP_BUL + r'(?:الهدف|TP|Target)[ \t]*(\d|الأول|الاول|الثاني|الثالث|الرابع)?[ \t]*[:：]?[ \t]*[^\d\n]{0,28}\n?[ \t]*' + _WP_N, re.M | re.I)
    for m in rx.finditer(block):
        g, val = m.group(1), float(m.group(2))
        if g is None:
            if val == int(val) and val < 10:
                continue
            idx = nxt
        else:
            idx = int(g) if g.isdigit() else _WP_TPW.get(g, nxt)
        if idx not in got:
            got[idx] = val
        nxt = max(got) + 1
    if got:
        return [got[k] for k in sorted(got)]
    for m in re.finditer(_WP_BUL + r'(?:الأهداف|الاهداف|Targets|TPs)[ \t]*[:：]?(.*)$', block, re.M | re.I):
        s = re.sub(r'\([^)]*\)', ' ', m.group(1))
        nums = [float(x) for x in re.findall(_WP_N, s)]
        if nums:
            return nums
    return []


def _wp_pick_tf(line, default="M5"):
    found = {x.upper() for x in re.findall(r'\b(M1|M5|M15|M30|H1|H4)\b', line, re.I)}
    for tf in WATCH_TF_PREF:
        if tf in found:
            return tf
    return default


def _wp_side(text):
    m = re.search(r'\b(sell|short)\b|بيع', text, re.I)
    n = re.search(r'\b(buy|long)\b|شراء', text, re.I)
    if m and n:
        return "sell" if m.start() < n.start() else "buy"
    if m:
        return "sell"
    if n:
        return "buy"
    return None


def _wp_zone_txt(p):
    if p.get("zone_lo") is None:
        return "-"
    if abs(p["zone_hi"] - p["zone_lo"]) < 1e-12:
        return _wp_fmt(p["zone_lo"])
    return f"{_wp_fmt(p['zone_lo'])}–{_wp_fmt(p['zone_hi'])}"


def _wp_strip(o):
    if isinstance(o, dict):
        return {k: _wp_strip(v) for k, v in o.items() if not str(k).startswith("_")}
    if isinstance(o, list):
        return [_wp_strip(x) for x in o]
    return o


def parse_trade_plans(text, symbol, mode="auto"):
    """يحوّل نص التحليل إلى صفقات منظّمة. يرجع (plans, warnings). mode: auto | touch | reject"""
    t = _wp_norm(text)
    lines = t.split("\n")
    hdr = [i for i, l in enumerate(lines)
           if re.match(r'^\W*سيناريو\s*(?:ال)?(?:بيع|شراء)', l.strip()) or re.match(r'^\W*(?:sell|buy)\s+scenario\b', l.strip(), re.I)]
    blocks = []
    if hdr:
        for k, i in enumerate(hdr):
            j = hdr[k + 1] if k + 1 < len(hdr) else len(lines)
            blocks.append((_wp_side(lines[i]), i, j))
    else:
        blocks.append((_wp_side(t), 0, len(lines)))

    cflag, cancels, notes = [], [], []
    in_c = False
    for s0 in lines:
        s = s0.strip()
        if not s:
            cflag.append(in_c)
            continue
        is_head = bool(re.search(r'شروط\s*ال[إا]لغاء', s))
        if is_head or re.match(r'^\W*ال[إا]لغاء\s*:', s):
            in_c = True
        elif re.match(r'^\W*(?:تحذيرات|تحذير|تنبيهات|تنبيه|إدارة|ادارة|ملاحظ|سيناريو|الهدف|الأهداف|الاهداف|الدخول|وقف|الثقة|السبب)', s):
            in_c = False
        is_c = bool(in_c or re.search(r'يلغي|يلغى|يضعف|[إا]لغاء', s))
        cflag.append(is_c)
        if not is_c:
            continue
        scope = None
        if re.search(r'سيناريو\s*(?:ال)?بيع|للبيع|البيع|\bsell\b', s, re.I):
            scope = "sell"
        elif re.search(r'الشراء|للشراء|\bbuy\b', s, re.I):
            scope = "buy"
        found = False
        for m in _WP_CLOSE.finditer(s):
            cancels.append({"kind": "close", "tf": (m.group(1) or "M15").upper(), "dir": _wp_dir(m.group(2)),
                            "level": float(m.group(3)), "scope": scope})
            found = True
        for m in _WP_BREAK.finditer(s):
            cancels.append({"kind": "break", "tf": None, "dir": _wp_dir(m.group(2)),
                            "level": float(m.group(1)), "scope": scope})
            found = True
        if not found and in_c and not is_head and len(s) > 6:
            notes.append(s.lstrip("•-▪● ").strip()[:160])

    plans, warns = [], []
    for side, i0, i1 in blocks:
        blk = "\n".join(lines[i0:i1])
        if side is None:
            warns.append("تعذر تحديد الاتجاه (بيع/شراء) لأحد الأجزاء.")
            continue
        sa = "بيع" if side == "sell" else "شراء"
        entry = _wp_val(r'(?:سعر\s*)?(?:الدخول|دخول|Entry\b)', blk)
        sl = _wp_val(r'(?:وقف\s*الخسارة|الوقف|stop\s*loss\b|SL\b)', blk)
        tps = _wp_tps(blk)
        zone = None
        mz = re.search(r'(?:نطاق|بين|zone)\s*' + _WP_N + r'\s*(?:-|الى|إلى|و|to)\s*' + _WP_N, blk, re.I)
        if mz:
            zone = sorted((float(mz.group(1)), float(mz.group(2))))
        trig = None
        if entry is None:
            mt = _WP_TRIG.search(blk)
            if mt:
                trig = {"tf": (mt.group(1) or "H1").upper(), "dir": _wp_dir(mt.group(2)), "level": float(mt.group(3))}
        if sl is None:
            warns.append(f"سيناريو {sa}: لم أجد وقف الخسارة.")
            continue
        if entry is None and zone is None and trig is None:
            warns.append(f"سيناريو {sa}: لم أجد سعر/نطاق الدخول.")
            continue
        entry_on_trigger = False
        if zone:
            lo, hi = zone
            if entry is None:
                entry = (lo + hi) / 2.0
        elif entry is not None:
            lo = hi = entry
        else:
            entry = trig["level"]
            lo = hi = entry
            entry_on_trigger = True
        lo, hi = min(lo, entry), max(hi, entry)
        if side == "sell" and sl <= hi:
            warns.append(f"سيناريو {sa}: الوقف {_wp_fmt(sl)} ليس أعلى من الدخول — تم تجاهل هذا السيناريو.")
            continue
        if side == "buy" and sl >= lo:
            warns.append(f"سيناريو {sa}: الوقف {_wp_fmt(sl)} ليس أدنى من الدخول — تم تجاهل هذا السيناريو.")
            continue
        bad_tp = [x for x in tps if (side == "sell" and x >= lo) or (side == "buy" and x <= hi)]
        if bad_tp:
            warns.append(f"سيناريو {sa}: أهداف في الاتجاه الخاطئ تم حذفها: {', '.join(_wp_fmt(x) for x in bad_tp)}")
            tps = [x for x in tps if x not in bad_tp]

        confirm, ctf = "touch", "M5"
        rej_lines = [lines[i] for i in range(i0, i1) if not cflag[i] and re.search(r'رفض|rejection|choch', lines[i], re.I)]
        if mode == "reject" or (mode == "auto" and rej_lines):
            confirm = "reject"
            ctf = _wp_pick_tf(rej_lines[0]) if rej_lines else "M5"
        if entry_on_trigger or mode == "touch":
            confirm = "touch"

        cl, seen = [], set()
        for c in cancels:
            if c["scope"] and c["scope"] != side:
                continue
            lvl, d = c["level"], c["dir"]
            if d is None:
                d = "below" if lvl < entry else "above"
            if not ((d == "above" and lvl > entry) or (d == "below" and lvl < entry)):
                continue
            key = (c["kind"], c["tf"], d, lvl)
            if key in seen:
                continue
            seen.add(key)
            cl.append({"kind": c["kind"], "tf": c["tf"], "dir": d, "level": lvl})

        plans.append({
            "id": secrets.token_hex(3), "symbol": symbol, "side": side,
            "entry": entry, "zone_lo": lo, "zone_hi": hi, "sl": sl, "tps": tps,
            "trigger": trig, "entry_on_trigger": entry_on_trigger,
            "cancels": cl, "confirm": confirm, "confirm_tf": ctf,
            "notes": list(notes[:4]), "state": "waiting", "active": True,
            "hits": [], "entry_price": None, "added": time.time(),
        })
    for pl in plans:
        plan_ensure_rules(pl)
    return plans, warns



# ----------------------------------------------------------
# ⚙️ محرك الشروط المرن (DSL)
# كل شرط = عقدة JSON. الأنواع مسجّلة في COND_TYPES، ولإضافة نوع جديد يكفي استدعاء _reg(...) مرة واحدة
# (التحقق + التنفيذ + الوصف العربي + وصف الذكاء الاصطناعي كلها تُولَّد من نفس التسجيل).
# كل التقييم يتم على الشموع *المغلقة* فقط، وعند إغلاق كل شمعة دقيقة (M1) — لا فحص في منتصف الشمعة.
# ----------------------------------------------------------
TF_SEC = {"M1": 60, "M5": 300, "M15": 900, "M30": 1800, "H1": 3600, "H4": 14400, "D1": 86400}
COND_TYPES = {}
_EXPR_FUNCS = {"abs": abs, "min": min, "max": max, "round": round}
_EXPR_CACHE = {}
_IND_RX = re.compile(r'^(ema|sma|rsi|atr|hh|ll|volavg)(\d+)$')
_ARITH_NODES = (ast.Expression, ast.BoolOp, ast.BinOp, ast.UnaryOp, ast.Compare, ast.IfExp, ast.Load,
                ast.And, ast.Or, ast.Not, ast.Add, ast.Sub, ast.Mult, ast.Div, ast.Mod, ast.USub, ast.UAdd,
                ast.Lt, ast.LtE, ast.Gt, ast.GtE, ast.Eq, ast.NotEq)


class _Bars:
    """شموع مغلقة فقط (بدون الشمعة الحالية) لفريم واحد."""
    __slots__ = ("sec", "t", "o", "h", "l", "c", "v")

    def __init__(self, sec, t, o, h, l, c, v):
        self.sec, self.t, self.o, self.h, self.l, self.c, self.v = sec, t, o, h, l, c, v

    @classmethod
    def from_rates(cls, sec, r):
        v = r["tick_volume"] if "tick_volume" in r.dtype.names else np.zeros(len(r))
        return cls(sec, r["time"].astype("int64"), r["open"].astype(float), r["high"].astype(float),
                   r["low"].astype(float), r["close"].astype(float), v.astype(float))

    def __len__(self):
        return len(self.t)

    def last_time(self):
        return int(self.t[-1]) if len(self.t) else 0

    def at(self, k=0):
        i = len(self.t) - 1 - int(k)
        if i < 0:
            return None
        return {"time": int(self.t[i]), "open": float(self.o[i]), "high": float(self.h[i]),
                "low": float(self.l[i]), "close": float(self.c[i]), "vol": float(self.v[i])}


class _WEnv:
    """سياق التقييم لرمز واحد في لحظة إغلاق شمعة دقيقة."""

    def __init__(self, sym, bars, new_m1, m1_last):
        self.sym, self.bars, self.new_m1, self.m1_last = sym, bars, new_m1, m1_last
        self.now_end = int(m1_last["time"]) + 60
        self.t0 = 0
        self.plan = None
        self.events = []
        self._ind = {}

    def bar(self, tf, k=0):
        b = self.bars.get(tf)
        if b is None:
            return None
        x = b.at(k)
        if x is None or (k == 0 and x["time"] < self.t0):
            return None          # شمعة بدأت قبل بدء مراقبة الصفقة → تُتجاهل
        return x

    def var(self, tf, name):
        """قيمة متغير داخل شرط expr. يرمي KeyError/ValueError إن لم يُعرف أو لم تكفِ البيانات."""
        m = re.match(r'^(.*?)(?:_(\d+))?$', name)
        base, k = m.group(1), int(m.group(2) or 0)
        p = self.plan or {}
        if base in ("entry", "sl", "zone_lo", "zone_hi"):
            return float(p[base])
        if base in ("sell", "buy"):
            return p.get("side") == base
        mt = re.match(r'^tp(\d)$', base)
        if mt:
            return float(p["tps"][int(mt.group(1)) - 1])
        x = self.bar(tf, k) if k == 0 else (self.bars[tf].at(k) if tf in self.bars else None)
        if x is None:
            raise ValueError("no bar")
        o, h, l, c = x["open"], x["high"], x["low"], x["close"]
        simple = {"open": o, "high": h, "low": l, "close": c, "vol": x["vol"], "body": abs(c - o),
                  "range": h - l, "upper_wick": h - max(o, c), "lower_wick": min(o, c) - l,
                  "bull": c > o, "bear": c < o}
        if base in simple:
            return simple[base]
        mi = _IND_RX.match(base)
        if mi:
            bs = self.bars.get(tf)
            if bs is None:
                raise ValueError("no bars")
            key = (tf, base)
            if key not in self._ind:
                self._ind[key] = _ind_series(bs, mi.group(1), int(mi.group(2)))
            s = self._ind[key]
            if len(s) <= k or not np.isfinite(s[-1 - k]):
                raise ValueError("not enough data")
            return float(s[-1 - k])
        raise KeyError(name)


def _ind_series(bs, kind, n):
    n = max(1, min(int(n), 500))
    c = pd.Series(bs.c)
    if kind == "sma":
        s = c.rolling(n).mean()
    elif kind == "ema":
        s = c.ewm(span=n, adjust=False, min_periods=n).mean()
    elif kind == "rsi":
        d = c.diff()
        up = d.clip(lower=0).ewm(alpha=1.0 / n, adjust=False, min_periods=n).mean()
        dn = (-d.clip(upper=0)).ewm(alpha=1.0 / n, adjust=False, min_periods=n).mean()
        s = 100 - 100 / (1 + up / dn.replace(0, np.nan))
        s = s.where(dn != 0, 100.0)
    elif kind == "atr":
        h, l = pd.Series(bs.h), pd.Series(bs.l)
        pc = c.shift(1)
        tr = pd.concat([h - l, (h - pc).abs(), (l - pc).abs()], axis=1).max(axis=1)
        s = tr.ewm(alpha=1.0 / n, adjust=False, min_periods=n).mean()
    elif kind == "hh":
        s = pd.Series(bs.h).shift(1).rolling(n).max()
    elif kind == "ll":
        s = pd.Series(bs.l).shift(1).rolling(n).min()
    else:  # volavg
        s = pd.Series(bs.v).rolling(n).mean()
    return s.to_numpy(dtype=float)


def _expr_compile(src):
    src = str(src or "").strip()
    if not src or len(src) > 300:
        raise ValueError("شرط expr فارغ أو طويل جداً")
    if src in _EXPR_CACHE:
        return _EXPR_CACHE[src]
    tree = ast.parse(src, mode="eval")
    names = set()
    for n in ast.walk(tree):
        if isinstance(n, _ARITH_NODES):
            continue
        if isinstance(n, ast.Constant) and isinstance(n.value, (int, float, bool)):
            continue
        if isinstance(n, ast.Name):
            names.add(n.id)
            continue
        if isinstance(n, ast.Call):
            if isinstance(n.func, ast.Name) and n.func.id in _EXPR_FUNCS and not n.keywords:
                continue
        raise ValueError("عنصر غير مسموح داخل expr")
    names -= set(_EXPR_FUNCS)
    for nm in names:
        m = re.match(r'^(.*?)(?:_(\d+))?$', nm)
        b = m.group(1)
        if not (b in ("open", "high", "low", "close", "vol", "body", "range", "upper_wick", "lower_wick", "bull",
                      "bear", "entry", "sl", "zone_lo", "zone_hi", "sell", "buy") or re.match(r'^tp\d$', b) or _IND_RX.match(b)):
            raise ValueError(f"متغير غير معروف في expr: {nm}")
    out = (compile(tree, "<expr>", "eval"), names)
    _EXPR_CACHE[src] = out
    return out


def _expr_need(src):
    try:
        _, names = _expr_compile(src)
    except Exception:
        return 3
    need = 3
    for nm in names:
        m = re.match(r'^(.*?)(?:_(\d+))?$', nm)
        b, k = m.group(1), int(m.group(2) or 0)
        mi = _IND_RX.match(b)
        if mi:
            n = int(mi.group(2))
            need = max(need, (n * 3 + 30) if mi.group(1) in ("ema", "rsi", "atr") else n + k + 3)
        else:
            need = max(need, k + 2)
    return min(need, 1000)


def _reg(name, ev, ds, doc, ex, tf="M5", req=(), nums=(), ints=(), enums=None, free=(), defaults=None, chk=None, need=None):
    COND_TYPES[name] = {"ev": ev, "ds": ds, "doc": doc, "ex": ex, "tf": tf, "req": tuple(req), "nums": tuple(nums),
                        "ints": tuple(ints), "enums": enums or {}, "free": tuple(free), "defaults": defaults or {},
                        "chk": chk, "need": need}


def _f(x):
    return _wp_fmt(x)


def _ev_close_above(n, env):
    b = env.bar(n["tf"])
    return bool(b and b["close"] > n["level"])


def _ev_close_below(n, env):
    b = env.bar(n["tf"])
    return bool(b and b["close"] < n["level"])


def _ev_break_up(n, env):
    b = env.bar(n["tf"])
    return bool(b and b["high"] > n["level"])


def _ev_break_down(n, env):
    b = env.bar(n["tf"])
    return bool(b and b["low"] < n["level"])


def _ev_touch(n, env):
    b = env.bar(n["tf"])
    return bool(b and b["high"] >= n["lo"] and b["low"] <= n["hi"])


def _ev_close_in(n, env):
    b = env.bar(n["tf"])
    return bool(b and n["lo"] <= b["close"] <= n["hi"])


def _ev_close_out(n, env):
    b = env.bar(n["tf"])
    return bool(b and not (n["lo"] <= b["close"] <= n["hi"]))


def _ev_candle(n, env):
    tf = n["tf"]
    b = env.bar(tf)
    if not b:
        return False
    side = (env.plan or {}).get("side")
    d, pat = n.get("dir", "any"), n["pattern"]
    if d == "trade":
        d = "bear" if side == "sell" else "bull"
    elif d == "counter":
        d = "bull" if side == "sell" else "bear"
    o, h, l, c = b["open"], b["high"], b["low"], b["close"]
    rng, body = max(h - l, 1e-9), abs(c - o)
    lo, hi = n.get("lo"), n.get("hi")
    if lo is not None and hi is not None and not (h >= lo and l <= hi):
        return False
    if d == "any" and pat in ("rejection", "engulfing", "strong", "color"):
        return _ev_candle({**n, "dir": "bear"}, env) or _ev_candle({**n, "dir": "bull"}, env)
    if pat == "rejection":
        mw = float(n.get("min_wick", 0.35))
        sl = n.get("sl")
        if d == "bear":
            if sl is not None and h > sl:
                return False
            return c < o and ((h - max(o, c)) >= mw * rng or (lo is not None and c < lo))
        if sl is not None and l < sl:
            return False
        return c > o and ((min(o, c) - l) >= mw * rng or (hi is not None and c > hi))
    if pat == "engulfing":
        pb = env.bars[tf].at(1) if tf in env.bars else None
        if not pb:
            return False
        po, pc = pb["open"], pb["close"]
        if d == "bull":
            return pc < po and c > o and c >= po and o <= pc
        return pc > po and c < o and c <= po and o >= pc
    if pat == "strong":
        if body < float(n.get("min_body", 0.7)) * rng:
            return False
        return c > o if d == "bull" else c < o
    if pat == "color":
        return c > o if d == "bull" else c < o
    if pat == "doji":
        return body <= 0.1 * rng
    if pat == "inside":
        pb = env.bars[tf].at(1) if tf in env.bars else None
        return bool(pb and h <= pb["high"] and l >= pb["low"])
    return False


def _ev_bos(n, env):
    tf, N = n["tf"], int(n.get("lookback", 10))
    b, bs = env.bar(tf), env.bars.get(tf)
    if not b or bs is None or len(bs) < N + 1:
        return False
    wick = n.get("use") == "wick"
    if n["dir"] == "up":
        return (b["high"] if wick else b["close"]) > float(np.max(bs.h[-1 - N:-1]))
    return (b["low"] if wick else b["close"]) < float(np.min(bs.l[-1 - N:-1]))


def _ev_false_break(n, env):
    tf = n["tf"]
    b, bs = env.bar(tf), env.bars.get(tf)
    if not b or bs is None:
        return False
    lvl = n.get("level")
    if lvl is None:
        N = int(n.get("lookback", 10))
        if len(bs) < N + 1:
            return False
        lvl = float(np.max(bs.h[-1 - N:-1])) if n["dir"] == "up" else float(np.min(bs.l[-1 - N:-1]))
    if n["dir"] == "up":
        return b["high"] > lvl and b["close"] < lvl
    return b["low"] < lvl and b["close"] > lvl


def _ev_expr(n, env):
    tf = n["tf"]
    if env.bar(tf) is None:
        return False
    code, names = _expr_compile(n["expr"])
    loc = dict(_EXPR_FUNCS)
    for nm in names:
        loc[nm] = env.var(tf, nm)
    return bool(eval(code, {"__builtins__": {}}, loc))


_PAT_AR = {"rejection": "شمعة رفض", "engulfing": "شمعة ابتلاعية", "doji": "شمعة دوجي", "strong": "شمعة قوية (جسم كبير)",
           "inside": "شمعة داخلية", "color": "شمعة"}
_DIR_AR = {"bull": "صاعدة", "bear": "هابطة", "trade": "باتجاه الصفقة", "counter": "عكس اتجاه الصفقة", "any": ""}


def _ds_candle(n):
    z = f" داخل {_f(n['lo'])}–{_f(n['hi'])}" if n.get("lo") is not None and n.get("hi") is not None else ""
    return f"{_PAT_AR.get(n['pattern'], n['pattern'])} {_DIR_AR.get(n.get('dir', 'any'), '')} على {n['tf']}{z}".replace("  ", " ")


def _chk_touch(o):
    o.setdefault("hi", o["lo"])
    if o["hi"] < o["lo"]:
        o["lo"], o["hi"] = o["hi"], o["lo"]


def _chk_range(o):
    if o["hi"] < o["lo"]:
        o["lo"], o["hi"] = o["hi"], o["lo"]


def _chk_candle(o):
    if o.get("dir") in (None, ""):
        o["dir"] = "trade" if o["pattern"] == "rejection" else "any"
    for k in ("lo", "hi"):
        if (k in o) != ("lo" in o and "hi" in o):
            o.pop("lo", None)
            o.pop("hi", None)


def _chk_fb(o):
    if "level" not in o:
        o.setdefault("lookback", 10)


def _chk_expr(o):
    _expr_compile(o["expr"])


_reg("close_above", _ev_close_above, lambda n: f"إغلاق شمعة {n['tf']} فوق {_f(n['level'])}",
     "الشمعة المغلقة على الفريم أغلقت فوق المستوى.", {"type": "close_above", "tf": "M15", "level": 2350.5}, req=("level",), nums=("level",))
_reg("close_below", _ev_close_below, lambda n: f"إغلاق شمعة {n['tf']} تحت {_f(n['level'])}",
     "الشمعة المغلقة أغلقت تحت المستوى.", {"type": "close_below", "tf": "M15", "level": 2330}, req=("level",), nums=("level",))
_reg("break_up", _ev_break_up, lambda n: f"كسر {_f(n['level'])} للأعلى (ولو بفتيلة) على {n['tf']}",
     "قمة الشمعة المغلقة تجاوزت المستوى (اختراق ولو بدون إغلاق).", {"type": "break_up", "tf": "M1", "level": 2360}, tf="M1", req=("level",), nums=("level",))
_reg("break_down", _ev_break_down, lambda n: f"كسر {_f(n['level'])} للأسفل (ولو بفتيلة) على {n['tf']}",
     "قاع الشمعة المغلقة نزل تحت المستوى.", {"type": "break_down", "tf": "M1", "level": 2320}, tf="M1", req=("level",), nums=("level",))
_reg("touch", _ev_touch, lambda n: (f"لمس السعر {_f(n['lo'])} ({n['tf']})" if n['lo'] == n['hi'] else f"لمس النطاق {_f(n['lo'])}–{_f(n['hi'])} ({n['tf']})"),
     "مدى الشمعة المغلقة (قمة/قاع) لمس النطاق. hi اختياري (إن غاب فهو سعر واحد).", {"type": "touch", "tf": "M1", "lo": 2345, "hi": 2348},
     tf="M1", req=("lo",), nums=("lo", "hi"), chk=_chk_touch)
_reg("close_in", _ev_close_in, lambda n: f"إغلاق {n['tf']} داخل {_f(n['lo'])}–{_f(n['hi'])}",
     "الإغلاق داخل النطاق.", {"type": "close_in", "tf": "M5", "lo": 2345, "hi": 2348}, req=("lo", "hi"), nums=("lo", "hi"), chk=_chk_range)
_reg("close_out", _ev_close_out, lambda n: f"إغلاق {n['tf']} خارج {_f(n['lo'])}–{_f(n['hi'])}",
     "الإغلاق خارج النطاق.", {"type": "close_out", "tf": "M5", "lo": 2345, "hi": 2348}, req=("lo", "hi"), nums=("lo", "hi"), chk=_chk_range)
_reg("candle", _ev_candle, _ds_candle,
     "نموذج شمعة مغلقة. pattern: rejection(رفض/فتيل)|engulfing(ابتلاعية)|doji|strong(جسم كبير)|inside(داخلية)|color(لون فقط). "
     "dir: bull|bear|trade(باتجاه الصفقة)|counter|any. اختياري: lo,hi (يجب أن تلمس الشمعة النطاق)، sl (إبطال)، min_wick (0.35)، min_body (0.7).",
     {"type": "candle", "tf": "M5", "pattern": "rejection", "dir": "bear", "lo": 2345, "hi": 2348, "sl": 2352},
     nums=("lo", "hi", "sl", "min_wick", "min_body"), req=("pattern",),
     enums={"pattern": ("rejection", "engulfing", "doji", "strong", "inside", "color"),
            "dir": ("bull", "bear", "trade", "counter", "any")}, chk=_chk_candle,
     need=lambda n: {n["tf"]: 3})
_reg("bos", _ev_bos, lambda n: f"كسر هيكل {'صاعد' if n['dir'] == 'up' else 'هابط'} على {n['tf']} ({'فتيلة' if n.get('use') == 'wick' else 'إغلاق'} "
                                f"{'فوق أعلى' if n['dir'] == 'up' else 'تحت أدنى'} {n.get('lookback', 10)} شموع)",
     "كسر هيكل/تغير اتجاه: الإغلاق (أو الفتيلة إن use=wick) يتجاوز أعلى قمة/أدنى قاع لآخر lookback شمعة.",
     {"type": "bos", "tf": "M15", "dir": "down", "lookback": 10, "use": "close"}, tf="M15", req=("dir",), nums=("lookback",),
     ints=("lookback",), enums={"dir": ("up", "down"), "use": ("close", "wick")}, defaults={"lookback": 10, "use": "close"},
     need=lambda n: {n["tf"]: int(n.get("lookback", 10)) + 2})
_reg("false_break", _ev_false_break, lambda n: f"اختراق كاذب {'أعلى' if n['dir'] == 'up' else 'أسفل'} "
                                                f"{_f(n['level']) if n.get('level') is not None else 'آخر ' + str(n.get('lookback', 10)) + ' شموع'} على {n['tf']}",
     "اختراق كاذب/سحب سيولة: الفتيلة تجاوزت المستوى والإغلاق عاد داخله. dir=up يعني اختراق للأعلى ثم عودة. "
     "level اختياري (وإلا يُستخدم أعلى/أدنى lookback شمعة).", {"type": "false_break", "tf": "M5", "dir": "up", "level": 2360},
     req=("dir",), nums=("level", "lookback"), ints=("lookback",), enums={"dir": ("up", "down")}, chk=_chk_fb,
     need=lambda n: {n["tf"]: int(n.get("lookback", 10)) + 2})
_reg("expr", _ev_expr, lambda n: f"شرط مخصص على {n['tf']}: {n['expr']}",
     "تعبير حسابي/منطقي حر على الشمعة المغلقة. متغيرات: open high low close vol body range upper_wick lower_wick bull bear، "
     "ومؤشرات ema20 sma50 rsi14 atr14 hh10 ll10 volavg20، ولاحقة _1 _2 للشموع السابقة (close_1، ema20_1)، "
     "ومن الصفقة: entry sl zone_lo zone_hi tp1..tp4 sell buy. العمليات: + - * / % and or not و < > <= >= == != وabs/min/max.",
     {"type": "expr", "tf": "M15", "expr": "ema20 < ema50 and ema20_1 >= ema50_1 and rsi14 < 50"}, free=("expr",), req=("expr",), chk=_chk_expr,
     need=lambda n: {n["tf"]: _expr_need(n["expr"])})

_COMBO_DOC = [
    ('and', 'كل الشروط في args صحيحة معاً (كل شرط يُقيَّم على آخر شمعة مغلقة لفريمه).', {"type": "and", "args": ["..."]}),
    ('or', 'أي شرط من args يكفي.', {"type": "or", "args": ["..."]}),
    ('not', 'نفي شرط واحد.', {"type": "not", "args": ["..."]}),
    ('seq', 'تسلسل: الخطوة 2 لا تُفحص إلا بعد تحقق الخطوة 1 (في شمعة دقيقة لاحقة)، وهكذا. مثال: إغلاق فوق مستوى ثم لمس إعادة اختبار ثم شمعة رفض. '
            'within_min اختياري: إن مضت هذه الدقائق بين خطوتين يُعاد التسلسل من البداية.',
     {"type": "seq", "steps": ["..."], "within_min": 180}),
]


def validate_node(n, depth=0):
    """ينظّف عقدة شرط (من الذكاء الاصطناعي أو من ملف محفوظ) ويرمي ValueError برسالة عربية إن كانت غير صالحة."""
    if depth > 6:
        raise ValueError("تداخل الشروط عميق جداً")
    if not isinstance(n, dict):
        raise ValueError("شرط غير صالح (ليس كائناً)")
    t = str(n.get("type") or "").strip().lower()
    t = {"all": "and", "any": "or", "sequence": "seq", "then": "seq"}.get(t, t)
    if t in ("and", "or", "not", "seq"):
        raw = n.get("steps") if t == "seq" else n.get("args")
        if t == "not" and not raw and "arg" in n:
            raw = [n["arg"]]
        args = [validate_node(x, depth + 1) for x in (raw or [])]
        if not args:
            raise ValueError(f"الشرط المركّب {t} بلا عناصر")
        if t == "not":
            return {"type": "not", "args": args[:1]}
        if t == "seq":
            out = {"type": "seq", "steps": args}
            try:
                w = float(n.get("within_min") or 0)
            except (TypeError, ValueError):
                w = 0
            if w > 0:
                out["within_min"] = min(w, 100000)
            return out
        return args[0] if len(args) == 1 else {"type": t, "args": args}
    spec = COND_TYPES.get(t)
    if not spec:
        raise ValueError(f"نوع شرط غير معروف: {t or '؟'}")
    out = {"type": t}
    tf = str(n.get("tf") or spec["tf"]).upper()
    if tf not in TF_SEC:
        raise ValueError(f"فريم غير مدعوم: {tf}")
    out["tf"] = tf
    for k in spec["nums"]:
        v = n.get(k, spec["defaults"].get(k))
        if v is None or v == "":
            continue
        try:
            fv = float(v)
        except (TypeError, ValueError):
            raise ValueError(f"قيمة {k} ليست رقماً في شرط {t}")
        if not math.isfinite(fv):
            raise ValueError(f"قيمة {k} غير صالحة")
        out[k] = int(fv) if k in spec["ints"] else fv
    for k, enum in spec["enums"].items():
        v = n.get(k, spec["defaults"].get(k))
        if v is None or v == "":
            continue
        v = str(v).strip().lower()
        if v not in enum:
            raise ValueError(f"قيمة {k}={v} غير مدعومة في {t}")
        out[k] = v
    for k in spec["free"]:
        if n.get(k) is not None:
            out[k] = str(n[k]).strip()[:300]
    for k in spec["req"]:
        if k not in out:
            raise ValueError(f"الحقل {k} مطلوب في شرط {t}")
    if spec["chk"]:
        try:
            spec["chk"](out)
        except SyntaxError:
            raise ValueError("صياغة expr غير صحيحة")
    return out


def describe_node(n, top=True):
    t = n.get("type")
    if t == "and":
        return " + ".join(describe_node(x, False) for x in n["args"]) if top else "(" + " + ".join(describe_node(x, False) for x in n["args"]) + ")"
    if t == "or":
        s = " أو ".join(describe_node(x, False) for x in n["args"])
        return s if top else f"({s})"
    if t == "not":
        return f"ليس ({describe_node(n['args'][0], False)})"
    if t == "seq":
        return " ثم ".join(describe_node(x, False) for x in n["steps"])
    return COND_TYPES[t]["ds"](n)


def _node_needs(n, needs):
    t = n.get("type")
    if t in ("and", "or", "not", "seq"):
        for x in (n.get("steps") if t == "seq" else n.get("args")) or []:
            _node_needs(x, needs)
        return
    spec = COND_TYPES.get(t)
    if not spec:
        return
    d = spec["need"](n) if spec["need"] else {n["tf"]: 3}
    for tf, c in d.items():
        needs[tf] = max(needs.get(tf, 0), c)


def _node_levels(n, out):
    t = n.get("type")
    if t in ("and", "or", "not", "seq"):
        for x in (n.get("steps") if t == "seq" else n.get("args")) or []:
            _node_levels(x, out)
    elif t in ("close_above", "close_below", "break_up", "break_down") or (t == "false_break" and n.get("level") is not None):
        out.append((float(n["level"]), n["tf"], describe_node(n)))


def _eval_node(n, env):
    t = n["type"]
    if t == "and":
        return all([_eval_node(x, env) for x in n["args"]])
    if t == "or":
        return any([_eval_node(x, env) for x in n["args"]])
    if t == "not":
        return not _eval_node(n["args"][0], env)
    if t == "seq":
        steps = n["steps"]
        i = int(n.get("_i", 0))
        w = n.get("within_min")
        if 0 < i < len(steps) and w and env.now_end - n.get("_at", env.now_end) > w * 60:
            i = n["_i"] = 0
        while i < len(steps):
            if n.get("_at") == env.now_end and i > 0:
                break                       # الخطوة التالية تُفحص في شمعة لاحقة فقط
            old_t0 = env.t0
            if i > 0:
                env.t0 = max(old_t0, int(n.get("_at", 0)))     # "ثم": شمعة الخطوة التالية يجب أن تُفتح بعد تحقق السابقة
            try:
                okk = _eval_node(steps[i], env)
            finally:
                env.t0 = old_t0
            if not okk:
                break
            i += 1
            n["_i"], n["_at"] = i, env.now_end
            if i < len(steps):
                env.events.append(("info", f"✔ تحقق الشرط {i}/{len(steps)}: {describe_node(steps[i - 1], False)} — بانتظار: {describe_node(steps[i], False)}"))
        return i >= len(steps)
    try:
        return bool(COND_TYPES[t]["ev"](n, env))
    except Exception as e:
        if not n.get("_err"):
            n["_err"] = True
            logger.warning("watch cond %s: %s", t, e)
        return False


# ----------------------------------------------------------
# تحويل الصفقة (الصيغة القديمة أو أي صيغة) إلى قواعد
# ----------------------------------------------------------
def _legacy_rules(p):
    lo, hi, sl = p["zone_lo"], p["zone_hi"], p["sl"]
    steps = []
    trg = p.get("trigger")
    if trg:
        steps.append({"type": "close_above" if trg["dir"] == "above" else "close_below", "tf": trg["tf"], "level": float(trg["level"])})
    if not p.get("entry_on_trigger"):
        if p.get("confirm") == "reject":
            steps.append({"type": "candle", "tf": p.get("confirm_tf", "M5"), "pattern": "rejection", "dir": "trade",
                          "lo": lo, "hi": hi, "sl": sl})
        else:
            steps.append({"type": "touch", "tf": "M1", "lo": lo, "hi": hi})
    if not steps:
        steps.append({"type": "touch", "tf": "M1", "lo": lo, "hi": hi})
    entry = steps[0] if len(steps) == 1 else {"type": "seq", "steps": steps}
    cancels = []
    for c in p.get("cancels") or []:
        if c.get("kind") == "break":
            cancels.append({"type": "break_down" if c["dir"] == "below" else "break_up", "tf": "M1", "level": float(c["level"])})
        else:
            cancels.append({"type": "close_below" if c["dir"] == "below" else "close_above", "tf": c.get("tf") or "M15", "level": float(c["level"])})
    return entry, cancels


def plan_ensure_rules(p):
    """يضمن وجود entry_rules / cancel_rules صالحة داخل الصفقة (ويحوّل الصيغة القديمة تلقائياً).
    يُنفَّذ التحقق مرة واحدة فقط (العلامة _rok) كي لا تُمسح حالة التسلسل أثناء المراقبة."""
    if p.get("_rok"):
        return p
    ok = False
    if p.get("entry_rules"):
        try:
            p["entry_rules"] = validate_node(p["entry_rules"])
            cr = []
            for c in p.get("cancel_rules") or []:
                try:
                    cr.append(validate_node(c))
                except ValueError as e:
                    logger.warning("watch: شرط إلغاء مرفوض: %s", e)
            p["cancel_rules"] = cr
            ok = True
        except ValueError as e:
            logger.warning("watch: entry_rules غير صالحة: %s", e)
    if not ok:
        e, cs = _legacy_rules(p)
        p["entry_rules"] = validate_node(e)
        p["cancel_rules"] = [validate_node(c) for c in cs]
    p.setdefault("unsupported", [])
    p["_rok"] = True
    return p


def plan_needs(p):
    needs = {"M1": 3}
    if p["state"] == "waiting":
        for n in [p["entry_rules"]] + list(p["cancel_rules"]):
            _node_needs(n, needs)
    return {k: v for k, v in needs.items() if k in TF_MAP}


def watch_plan_brief(p):
    plan_ensure_rules(p)
    sell = p["side"] == "sell"
    L = [f"{p['symbol']} — {'بيع (SELL)' if sell else 'شراء (BUY)'}"]
    tps_txt = ", ".join(_wp_fmt(x) for x in p["tps"]) or "-"
    L.append(f"النطاق: {_wp_zone_txt(p)}  |  الوقف: {_wp_fmt(p['sl'])}  |  الأهداف: {tps_txt}")
    L.append("شرط الدخول: " + describe_node(p["entry_rules"]))
    cs = [describe_node(c, False) for c in p["cancel_rules"]]
    L.append("شروط الإلغاء (أي واحد منها): " + ("، ".join(cs) if cs else "—"))
    extra = list(p.get("unsupported") or []) + list(p.get("notes") or [])
    if extra:
        L.append("غير مُراقَب تلقائياً (للعلم): " + " / ".join(str(n)[:90] for n in extra[:4]))
    return "\n".join(L)


def rules_short(p):
    try:
        return describe_node(p["entry_rules"])[:60]
    except Exception:
        return "-"


def _collect_plan_chart_levels(p):
    tag = "SELL" if p.get("side") == "sell" else "BUY"
    out = []
    if p.get("entry") is not None:
        out.append({"price": float(p["entry"]), "color": "#a78bfa", "label": f"{tag} دخول"})
    if p.get("sl") is not None:
        out.append({"price": float(p["sl"]), "color": "#ef4444", "label": f"{tag} SL"})
    for i, tp in enumerate(p.get("tps") or [], 1):
        out.append({"price": float(tp), "color": "#22c55e", "label": f"{tag} TP{i}"})
    try:
        lv = []
        _node_levels(p["entry_rules"], lv)
        for x, tf, _ in lv:
            out.append({"price": float(x), "color": "#22d3ee", "label": f"{tag} شرط {tf}"})
        lv = []
        for cn in p.get("cancel_rules") or []:
            _node_levels(cn, lv)
        for x, tf, _ in lv:
            out.append({"price": float(x), "color": "#f59e0b", "label": f"إلغاء {tf}"})
    except Exception:
        pass
    return out


def watch_step(p, env):
    """خطوة واحدة لصفقة عند إغلاق شمعة دقيقة جديدة. تعدّل حالتها وترجع أحداثاً [(النوع, النص)]."""
    plan_ensure_rules(p)
    ev = env.events = []
    env.plan = p
    sell = p["side"] == "sell"
    sl, lo, hi = p["sl"], p["zone_lo"], p["zone_hi"]
    if "_t0" not in p:
        p["_t0"] = int(env.m1_last["time"]) + 60       # أول شمعة تُقيَّم هي أول شمعة تُفتح بعد إضافة الصفقة
    env.t0 = p["_t0"]
    st = p["state"]

    if st == "triggered":
        after = p.get("_after", 0)
        for b in env.new_m1:
            if b["time"] < after:
                continue
            if (sell and b["high"] >= sl) or ((not sell) and b["low"] <= sl):
                p["state"] = "sl"
                ev.append(("sl", f"🛑 ضرب وقف الخسارة {_wp_fmt(sl)}"))
                return ev
            for i, tp in enumerate(p["tps"], 1):
                if i not in p["hits"] and ((sell and b["low"] <= tp) or ((not sell) and b["high"] >= tp)):
                    p["hits"].append(i)
                    ev.append(("tp", f"✅ تحقق الهدف {i}: {_wp_fmt(tp)}"))
        if p["tps"] and len(p["hits"]) >= len(p["tps"]):
            p["state"] = "done"
        return ev
    if st != "waiting":
        return ev

    fresh = [b for b in env.new_m1 if b["time"] >= p["_t0"]]
    for b in fresh:
        if (sell and b["high"] > sl) or ((not sell) and b["low"] < sl):
            p["state"] = "cancelled"
            ev.append(("cancel", f"🚫 أُلغيت الصفقة: السعر تجاوز وقف الخسارة {_wp_fmt(sl)} قبل الدخول"))
            return ev
    for c in p["cancel_rules"]:
        if _eval_node(c, env):
            p["state"] = "cancelled"
            ev.append(("cancel", f"🚫 أُلغيت الصفقة: {describe_node(c, False)}"))
            return ev
    if (not p.get("_zone_noted")) and p["entry_rules"].get("type") != "touch" and any(b["high"] >= lo and b["low"] <= hi for b in fresh):
        p["_zone_noted"] = True
        ev.append(("zone", f"📍 لمس السعر منطقة الدخول — بانتظار: {describe_node(p['entry_rules'])}"))
    if _eval_node(p["entry_rules"], env):
        p["state"] = "triggered"
        p["entry_price"] = float(env.m1_last["close"])
        p["_after"] = int(env.m1_last["time"]) + 60
        ev.append(("trigger", f"🔔 تحققت شروط الدخول ({'بيع' if sell else 'شراء'}): {describe_node(p['entry_rules'])}"))
    return ev


# ----------------------------------------------------------
# 🧠 فهم الشروط بالذكاء الاصطناعي (يُستدعى مرة واحدة عند الإضافة فقط — لا استهلاك أثناء المراقبة)
# ----------------------------------------------------------
def _ai_dsl_doc():
    L = []
    for name, s in COND_TYPES.items():
        L.append(f"- {name}: {s['doc']}\n  مثال: {json.dumps(s['ex'], ensure_ascii=False)}")
    for name, doc, ex in _COMBO_DOC:
        L.append(f"- {name}: {doc}\n  مثال: {json.dumps(ex, ensure_ascii=False)}")
    return "\n".join(L)


_AI_COMMON = """قواعد صارمة:
1) أخرج كائن JSON واحداً فقط (بدون markdown وبدون أي شرح). المفاتيح بالإنجليزية.
2) استخدم فقط الأرقام الموجودة في النص حرفياً. لا تخترع ولا تحسب أرقاماً جديدة (الدخول = منتصف النطاق مسموح).
3) المراقب يقيّم على الشموع المغلقة فقط، وعند إغلاق كل دقيقة. اختر فريم (tf) مطابقاً لما ذُكر في النص؛ وإن لم يُذكر فريم فاستخدم M5 للشموع/التأكيدات وM15 للإغلاقات، وM1 للمس النطاق.
4) "إغلاق شمعة فوق/تحت" => close_above/close_below. "كسر/اختراق" بدون كلمة إغلاق => break_up/break_down. "رفض/فتيل/بن بار" => candle rejection. "ابتلاع" => candle engulfing. "تغير اتجاه/كسر هيكل/CHoCH/BOS" => bos. "اختراق كاذب/سحب سيولة/Sweep" => false_break. أي شيء آخر (مؤشرات، تقاطعات، RSI...) => expr.
5) ما لا يمكن التعبير عنه بالأنواع أعلاه ضعه نصاً في unsupported ولا تخمّنه.
6) اجمع عدة شروط بـ and / or، واستعمل seq للتسلسل ("بعد أن... ثم...").
أنواع الشروط المتاحة (type):
"""


def build_ai_plans_prompt(text, symbol):
    return (
        "أنت مترجم دقيق: تحوّل نص تحليل تداول إلى خطة مراقبة آلية.\n"
        + _AI_COMMON + _ai_dsl_doc() + "\n\n"
        "صيغة الإخراج:\n"
        '{"plans":[{"side":"sell|buy","zone_lo":رقم,"zone_hi":رقم,"entry":رقم أو null,"sl":رقم,"tps":[أرقام],'
        '"entry_rules":عقدة شرط أو null,"cancel_rules":[عقد شروط],"unsupported":["نص"],"notes":["نص"]}]}\n'
        "- خطة منفصلة لكل سيناريو (شراء/بيع) في النص. zone_lo/zone_hi هما نطاق الدخول (إن كان سعراً واحداً فهما متساويان).\n"
        "- entry_rules = ما يجب أن يتحقق ليُعتبر الدخول مفعّلاً (بعد لمس النطاق عادةً). إن لم يذكر النص إلا الدخول عند النطاق فاجعلها null.\n"
        "- cancel_rules = قائمة؛ تحقق أي شرط منها يلغي الصفقة قبل الدخول (من 'شروط الإلغاء/يلغي/يضعف').\n\n"
        f"الرمز: {symbol}\n\n===== نص التحليل =====\n{text}\n===== نهاية النص =====\n"
    )


def build_ai_rule_prompt(user_cond, plan):
    ctx = {"side": plan["side"], "zone": [plan["zone_lo"], plan["zone_hi"]], "sl": plan["sl"], "tps": plan["tps"],
           "current_entry_rules": plan.get("entry_rules"), "current_cancel_rules": plan.get("cancel_rules")}
    return (
        "أنت مترجم دقيق: تحوّل شرطاً يكتبه المتداول إلى قواعد مراقبة آلية تُضاف لصفقة موجودة.\n"
        + _AI_COMMON + _ai_dsl_doc() + "\n\n"
        'صيغة الإخراج: {"entry_rules":عقدة أو null,"cancel_rules":[عقد],"unsupported":["نص"]}\n'
        "- entry_rules: شروط يجب أن تتحقق (إضافة إلى الشروط الحالية) قبل الدخول. cancel_rules: شروط إلغاء جديدة.\n"
        "- إن قال المتداول 'ألغِ إذا/لا تدخل إذا' فهذا cancel_rules. وإن قال 'ادخل فقط إذا/أكّد بـ' فهذا entry_rules.\n\n"
        f"الصفقة الحالية: {json.dumps(ctx, ensure_ascii=False)}\n\n===== شرط المتداول =====\n{user_cond}\n===== نهاية =====\n"
    )


def parse_ai_json(raw):
    t = str(raw or "").strip()
    t = re.sub(r'^```(?:json)?\s*|\s*```$', '', t, flags=re.I | re.M).strip()
    try:
        return json.loads(t)
    except ValueError:
        pass
    a, b = t.find("{"), t.rfind("}")
    if a >= 0 and b > a:
        return json.loads(t[a:b + 1])
    raise ValueError("ردّ الذكاء الاصطناعي ليس JSON صالحاً.")


def _num(x):
    try:
        v = float(x)
        return v if math.isfinite(v) else None
    except (TypeError, ValueError):
        return None


def _all_numbers(n, out):
    """كل الأرقام الحرفية المستخدمة في عقدة (لفحصها مقابل نص التحليل)."""
    if isinstance(n, dict):
        for k, v in n.items():
            if k.startswith("_") or k in ("type", "tf", "lookback", "min_wick", "min_body", "within_min", "pattern", "dir", "use"):
                continue
            if k == "expr":
                out.extend(float(x) for x in re.findall(r'(?<![\w.])\d+(?:\.\d+)?', str(v)) if float(x) >= 100)
            else:
                _all_numbers(v, out)
    elif isinstance(n, list):
        for x in n:
            _all_numbers(x, out)
    elif isinstance(n, (int, float)) and not isinstance(n, bool):
        out.append(float(n))


def _check_numbers(p, text):
    present = [float(x) for x in re.findall(r'\d+(?:\.\d+)?', _wp_norm(text))]
    nums = []
    _all_numbers({"zl": p["zone_lo"], "zh": p["zone_hi"], "sl": p["sl"], "tps": p["tps"],
                  "e": p["entry_rules"], "c": p["cancel_rules"]}, nums)
    miss = []
    for x in nums:
        if not any(abs(x - y) < 1e-6 for y in present) and x not in miss:
            miss.append(x)
    return [f"الرقم {_wp_fmt(x)} غير موجود حرفياً في نصك — تأكد منه." for x in miss]


def plans_from_ai(data, symbol, src_text):
    """يحوّل JSON الذكاء الاصطناعي إلى صفقات صالحة (بعد التحقق الصارم). يرجع (plans, warnings)."""
    plans, warns = [], []
    items = data.get("plans") if isinstance(data, dict) else data
    if not isinstance(items, list):
        raise ValueError("لا توجد خطط في ردّ الذكاء الاصطناعي.")
    for it in items:
        if not isinstance(it, dict):
            continue
        side = str(it.get("side") or "").lower()
        if side not in ("sell", "buy"):
            warns.append("تعذر تحديد اتجاه إحدى الخطط.")
            continue
        sa = "بيع" if side == "sell" else "شراء"
        sell = side == "sell"
        sl, entry = _num(it.get("sl")), _num(it.get("entry"))
        lo, hi = _num(it.get("zone_lo")), _num(it.get("zone_hi"))
        if lo is None and hi is None:
            lo = hi = entry
        elif lo is None:
            lo = hi
        elif hi is None:
            hi = lo
        if sl is None or lo is None:
            warns.append(f"سيناريو {sa}: ينقصه الوقف أو نطاق الدخول — تم تجاهله.")
            continue
        lo, hi = min(lo, hi), max(lo, hi)
        if entry is None:
            entry = (lo + hi) / 2.0
        lo, hi = min(lo, entry), max(hi, entry)
        if (sell and sl <= hi) or ((not sell) and sl >= lo):
            warns.append(f"سيناريو {sa}: الوقف {_wp_fmt(sl)} في الجهة الخاطئة من الدخول — تم تجاهل السيناريو.")
            continue
        tps = [x for x in (_num(t) for t in (it.get("tps") or [])) if x is not None]
        bad = [x for x in tps if (sell and x >= lo) or ((not sell) and x <= hi)]
        if bad:
            warns.append(f"سيناريو {sa}: أهداف في الاتجاه الخاطئ حُذفت: {', '.join(_wp_fmt(x) for x in bad)}")
            tps = [x for x in tps if x not in bad]
        unsup = [str(x)[:160] for x in (it.get("unsupported") or [])]
        entry_rules = None
        if it.get("entry_rules"):
            try:
                entry_rules = validate_node(it["entry_rules"])
            except ValueError as e:
                unsup.append(f"شرط دخول مرفوض ({e}): {json.dumps(it['entry_rules'], ensure_ascii=False)[:120]}")
        if entry_rules is None:
            entry_rules = {"type": "touch", "tf": "M1", "lo": lo, "hi": hi}
        cancels = []
        for c in it.get("cancel_rules") or []:
            try:
                cancels.append(validate_node(c))
            except ValueError as e:
                unsup.append(f"شرط إلغاء مرفوض ({e}): {json.dumps(c, ensure_ascii=False)[:120]}")
        p = {"id": secrets.token_hex(3), "symbol": symbol, "side": side, "entry": entry, "zone_lo": lo, "zone_hi": hi,
             "sl": sl, "tps": tps, "entry_rules": entry_rules, "cancel_rules": cancels, "unsupported": unsup,
             "notes": [str(x)[:160] for x in (it.get("notes") or [])][:4], "state": "waiting", "active": True,
             "hits": [], "entry_price": None, "added": time.time(), "src": "ai"}
        warns.extend(f"{sa}: {w}" for w in _check_numbers(p, src_text))
        plans.append(p)
    return plans, warns


def rules_from_ai(data):
    """يرجع (entry_node|None, [cancel_nodes], [unsupported])."""
    if not isinstance(data, dict):
        raise ValueError("ردّ غير صالح.")
    unsup = [str(x)[:160] for x in (data.get("unsupported") or [])]
    entry = None
    if data.get("entry_rules"):
        try:
            entry = validate_node(data["entry_rules"])
        except ValueError as e:
            unsup.append(f"شرط دخول مرفوض: {e}")
    cancels = []
    for c in data.get("cancel_rules") or []:
        try:
            cancels.append(validate_node(c))
        except ValueError as e:
            unsup.append(f"شرط إلغاء مرفوض: {e}")
    return entry, cancels, unsup


def ai_ready(cfg):
    prov = cfg["provider"]
    if prov == PROV_CLAUDE_API:
        return bool(cfg["claude_key"])
    if prov == PROV_CLAUDE_CLI:
        return bool(find_claude_cli())
    return bool(cfg["gem_key"])


def ai_call_text(cfg, prompt, cancel):
    """يرسل prompt للمزوّد المختار (Gemini / Claude API / Claude Code) ويرجع النص."""
    REQUESTS_DIR.mkdir(exist_ok=True)
    path = REQUESTS_DIR / f"watch_parse_{secrets.token_hex(3)}.txt"
    path.write_text(prompt, encoding="utf-8")
    instr = "نفّذ التعليمات الموجودة في الملف وأعد كائن JSON فقط بلا أي شرح أو markdown."
    try:
        prov = cfg["provider"]
        if prov == PROV_CLAUDE_API:
            return call_claude_api(cfg["claude_key"], cfg["claude_model"], path, instr, cancel, timeout=120)
        if prov == PROV_CLAUDE_CLI:
            return call_claude_cli(path, cancel, timeout=300)
        return call_gemini(cfg["gem_key"], cfg["gem_model"], path, instr, cancel, timeout=120)
    finally:
        try:
            path.unlink()
        except OSError:
            pass


class TradeWatcher:
    """مراقب يعمل مرة واحدة عند إغلاق كل شمعة دقيقة (لا فحص مستمر) ويقرأ من MT5 فقط الشموع الجديدة."""

    def __init__(self, app):
        self.app = app
        self.plans = []
        self.lock = threading.RLock()
        self.stop_ev = threading.Event()
        self.thread = None
        self._status = "⏹ المراقب متوقف"
        self.next_ts = 0.0
        self.cache = {}

    @property
    def status(self):
        s = self._status
        if self.running and self.next_ts and not s.startswith("⚠"):
            s += f" — الفحص القادم بعد {max(0, int(self.next_ts - time.time()))}ث"
        return s

    @status.setter
    def status(self, v):
        self._status = v

    @property
    def running(self):
        return bool(self.thread is not None and self.thread.is_alive() and not self.stop_ev.is_set())

    def start(self):
        if self.running:
            return
        ev = threading.Event()
        self.stop_ev = ev
        self.cache = {}
        self.status = "🟢 المراقب يعمل — بانتظار إغلاق الشمعة القادمة"
        self.thread = threading.Thread(target=self._loop, args=(ev,), daemon=True)
        self.thread.start()

    def stop(self):
        self.stop_ev.set()
        self.status = "⏹ المراقب متوقف"

    def has_active(self):
        with self.lock:
            return any(p["active"] and p["state"] in ("waiting", "triggered") for p in self.plans)

    def active_count(self):
        with self.lock:
            return sum(1 for p in self.plans if p["active"] and p["state"] in ("waiting", "triggered"))

    def snapshot(self):
        with self.lock:
            return copy.deepcopy(self.plans)

    def add_plans(self, plans):
        with self.lock:
            for p in plans:
                plan_ensure_rules(p)
            self.plans.extend(plans)

    def add_rules(self, pid, entry_node, cancel_nodes, unsup=(), replace_entry=False):
        with self.lock:
            for p in self.plans:
                if p["id"] == pid:
                    if entry_node is not None:
                        old = p.get("entry_rules")
                        p["entry_rules"] = entry_node if (replace_entry or not old) else validate_node({"type": "and", "args": [old, entry_node]})
                    p["cancel_rules"] = list(p.get("cancel_rules") or []) + list(cancel_nodes)
                    p["unsupported"] = list(p.get("unsupported") or []) + list(unsup)
                    p.pop("_t0", None)                   # الشرط الجديد يبدأ من أول شمعة تُفتح بعد الإضافة
                    p.pop("_zone_noted", None)
                    return True
        return False

    def remove(self, pid):
        with self.lock:
            self.plans = [p for p in self.plans if p["id"] != pid]

    def toggle(self, pid):
        with self.lock:
            for p in self.plans:
                if p["id"] == pid:
                    p["active"] = not p["active"]
                    p.pop("_t0", None)

    def clear_finished(self):
        with self.lock:
            self.plans = [p for p in self.plans if p["state"] in ("waiting", "triggered")]

    def export_plans(self):
        with self.lock:
            return _wp_strip(copy.deepcopy(self.plans))

    def import_plans(self, data):
        out = []
        for p in (data or []):
            try:
                if p.get("side") in ("sell", "buy") and p.get("sl") is not None and p.get("zone_lo") is not None:
                    p.setdefault("id", secrets.token_hex(3))
                    p.setdefault("tps", [])
                    p.setdefault("cancels", [])
                    p.setdefault("confirm", "touch")
                    p.setdefault("confirm_tf", "M5")
                    p.setdefault("notes", [])
                    p.setdefault("state", "waiting")
                    p.setdefault("active", True)
                    p.setdefault("hits", [])
                    plan_ensure_rules(p)
                    out.append(p)
            except Exception as e:
                logger.warning("watch import: %s", e)
                continue
        with self.lock:
            self.plans = out

    # ---------- جلب البيانات: شمعة M1 الجديدة فقط + الفريمات الأعلى عند إغلاقها فقط ----------
    def _fetch_env(self, sym, needs):
        """يرجع (status, env): ok | nonew | fail."""
        a = self.app
        if not a.mt5_lock.acquire(timeout=3.0):
            return "fail", None
        try:
            if not a.mt5_ok:
                return "fail", None
            mt5.symbol_select(sym, True)
            c = self.cache.setdefault(sym, {"m1": None, "bars": {}})
            r = mt5.copy_rates_from_pos(sym, TF_MAP["M1"], 0, 3)
            if r is None or len(r) < 2:
                return "fail", None
            last_t = int(r[-2]["time"])
            prev = c["m1"]
            if prev is not None and last_t <= prev:
                return "nonew", None
            gap = 1 if prev is None else max(1, (last_t - prev) // 60)
            n_m1 = max(3, needs.get("M1", 3), min(gap + 2, 400))
            if n_m1 > 3:
                r = mt5.copy_rates_from_pos(sym, TF_MAP["M1"], 0, n_m1 + 1)
                if r is None or len(r) < 2:
                    return "fail", None
            closed = _Bars.from_rates(60, r[:-1])
            new = []
            for i in range(len(closed)):
                x = closed.at(len(closed) - 1 - i)
                if (prev is None and x["time"] == last_t) or (prev is not None and x["time"] > prev):
                    new.append(x)
            m1_end = last_t + 60
            bars = {"M1": closed}
            for tf, cnt in needs.items():
                if tf == "M1" or tf not in TF_SEC:
                    continue
                sec = TF_SEC[tf]
                cb = c["bars"].get(tf)
                due = (cb is None or len(cb) < cnt or m1_end % min(sec, 3600) == 0 or m1_end - cb.last_time() >= 2 * sec)
                if due:
                    chk = mt5.copy_rates_from_pos(sym, TF_MAP[tf], 0, 2)
                    if chk is not None and len(chk) >= 2:
                        if cb is None or int(chk[-2]["time"]) != cb.last_time() or len(cb) < cnt:
                            full = mt5.copy_rates_from_pos(sym, TF_MAP[tf], 0, max(cnt, 3) + 1)
                            if full is not None and len(full) >= 2:
                                cb = _Bars.from_rates(sec, full[:-1])
                                c["bars"][tf] = cb
                if cb is not None:
                    bars[tf] = cb
            c["bars"] = {k: v for k, v in c["bars"].items() if k in needs}
            c["m1"] = last_t
            return "ok", _WEnv(sym, bars, new, closed.at(0))
        finally:
            a.mt5_lock.release()

    def _notify(self, p, kind, text, price):
        head = f"{p['symbol']} {'SELL' if p['side'] == 'sell' else 'BUY'}"
        tps_txt = ", ".join(_wp_fmt(x) for x in p["tps"]) or "-"
        body = (f"{text}\n{head} | النطاق: {_wp_zone_txt(p)} | الوقف: {_wp_fmt(p['sl'])} | "
                f"الأهداف: {tps_txt} | آخر إغلاق دقيقة: {_wp_fmt(price)}")
        self.app.ui(lambda k=kind, b=body: self.app.watch_alert_ui(k, b))

    def _minute(self, ev):
        with self.lock:
            live = [p for p in self.plans if p["active"] and p["state"] in ("waiting", "triggered")]
        if not live:
            self.status = "🟢 المراقب يعمل — لا توجد صفقات نشطة"
            return
        by_sym = {}
        for p in live:
            by_sym.setdefault(p["symbol"], []).append(p)
        changed, problems, stale, last_txt = False, [], [], ""
        for sym, plans in by_sym.items():
            with self.lock:
                needs = {}
                for p in plans:
                    for k, v in plan_needs(p).items():
                        needs[k] = max(needs.get(k, 0), v)
            status, env = "nonew", None
            for _ in range(WATCH_RETRY_MAX):          # الوسيط أحياناً يتأخر ثوانٍ في إظهار الشمعة المغلقة
                status, env = self._fetch_env(sym, needs)
                if status != "nonew":
                    break
                if ev.wait(WATCH_RETRY_SEC):
                    return
            if status == "fail":
                problems.append(sym)
                continue
            if status == "nonew":
                stale.append(sym)
                continue
            price = env.m1_last["close"]
            last_txt = datetime.now(SAUDI_TZ).strftime("%H:%M:%S")
            for p in plans:
                with self.lock:
                    if p["state"] not in ("waiting", "triggered") or not p["active"]:
                        continue
                    events = watch_step(p, env)
                    if events:
                        changed = True
                for kind, text in events:
                    self._notify(p, kind, text, price)
        if problems:
            self.status = f"⚠ تعذر جلب {', '.join(problems)} من MT5 (هل المنصة متصلة؟)"
        elif stale and not last_txt:
            self.status = f"🟡 لا توجد شمعة دقيقة جديدة لـ {', '.join(stale)} (السوق مغلق؟)"
        else:
            self.status = f"🟢 يراقب {len(live)} صفقة — آخر إغلاق شمعة فُحص {last_txt}"
        if changed:
            self.app.ui(self.app.refresh_watch_tree)

    def _loop(self, ev):
        while not ev.is_set():
            self.next_ts = (int(time.time() // 60) + 1) * 60 + WATCH_DELAY_SEC     # حدود الدقيقة التالية
            while True:
                rem = self.next_ts - time.time()
                if rem <= 0:
                    break
                if ev.wait(min(1.0, rem)):
                    return
                try:
                    self.app.ui(self.app.watch_update_status)                      # عدّاد فقط — بلا أي اتصال بالمنصة
                except Exception:
                    pass
            if ev.is_set():
                return
            try:
                self._minute(ev)
            except Exception as e:
                logger.exception("watcher minute: %s", e)
                self.status = f"⚠ خطأ في المراقب: {str(e)[:80]}"
            try:
                self.app.ui(self.app.watch_update_status)
            except Exception:
                pass



# ==========================================================
# Control Panel (tkinter)
# ==========================================================
class App(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title("لوحة تحكم SMC + Gemini / Claude")
        self.geometry("1180x820")
        self.minsize(980, 660)
        self.q = queue.Queue()
        self.busy = False
        self.mt5_ok = False
        self.mt5_lock = threading.Lock()
        self.data_text = ""
        self.last_answer = ""
        self.last_file = None
        self.last_label = ""
        self.cancel_token = None
        self.run_id = 0
        self.ai_running = False
        self.prompt_symbol = ""
        self.sym_all, self.sym_vis = [], []
        self.show_all_syms = tk.BooleanVar(value=False)
        self.v = {k: tk.StringVar() for k in [
            "login", "password", "server", "symbol", "gem_key", "gem_model", "claude_key", "claude_model",
            "provider", "tg_token", "tg_chat", "tg_mode", "br_code", "br_fb_url", "br_fb_secret"
        ]}
        self.chain = tk.BooleanVar(value=False)
        self.save_keys = tk.BooleanVar(value=False)
        self.br_fb_on = tk.BooleanVar(value=True)
        self.tf_vars = {n: tk.BooleanVar(value=(n != "D1")) for n in TF_MAP}
        self.chart_active = False
        self.chart_tf = "M15"
        self.chart_candles = []
        self.chart_digits = 2
        self.chart_bid = 0.0
        self.chart_ask = 0.0
        self.chart_updated = ""
        self.chart_close_ts = 0
        self.chart_json = ""
        self.chart_last_push = 0.0
        self.chart_view_offset = -float(CHART_RIGHT_MARGIN_BARS)
        self.chart_candle_w = 10.0
        self.chart_price_auto = True
        self.chart_pcenter = 0.0
        self.chart_pspan = 0.0
        self.chart_geom = None
        self.chart_drag = None
        self.chart_fullscreen = False
        self.show_watch_on_chart = True
        self.watch_hidden_ids = set()
        self.mirror_enabled = False
        self.mirror_show = True
        self.mirror_obj_show = True
        self.mirror_obj_types = {k: True for k, _ in MIRROR_OBJ_TYPES}
        self.mirror_cfg = {}
        self.mirror_data = None
        self.mirror_entries = []
        self.mirror_catalog = []
        self._base_inds = []
        self._auto_mirror_ids = set()
        self._fs_saved = []
        self.ind_folder = ""
        self._disc_msg = ""
        self._chart_draw_pending = False
        self._ind_wait_tries = 0
        self._ind_tick_scheduled = False
        self.chart_drag_x = None
        self.chart_drag_offset = 0
        self.chart_crosshair = None
        self.available_indicators = [dict(x) for x in BUILTIN_MT5_INDICATORS]
        self.active_indicators = []
        self.chart_indicators_data = []
        self.chart_stop_ev = threading.Event()
        self.chart_wake_ev = threading.Event()
        self.chart_push_remote_ev = threading.Event()
        self.watcher = TradeWatcher(self)
        self.watch_alerts = []
        self.watch_json = "[]"
        self.watch_state_json = "{}"
        self.watch_remote_msg = ""
        self._build_ui()
        self._install_clipboard_support()
        self._load_settings()
        self.bridge = Bridge(self)
        self.after(900, self.bridge.start)
        self.after(1000, self._candle_countdown_loop)
        threading.Thread(target=self._chart_worker_loop, daemon=True).start()
        self.protocol("WM_DELETE_WINDOW", self.on_close)
        self.after(100, self._poll)
        self.after(1800, lambda: self.refresh_models_async(True))
        self.after(600, self.connect_async)

    def _entry(self, parent, label, key, row, col, show=None, w=16):
        ttk.Label(parent, text=label).grid(row=row, column=col * 2, sticky="e", padx=4, pady=3)
        e = ttk.Entry(parent, textvariable=self.v[key], show=show, width=w)
        e.grid(row=row, column=col * 2 + 1, sticky="w", padx=4, pady=3)
        return e

    def _text_tab(self, nb, title, font=("Consolas", 10), wrap="word"):
        fr = ttk.Frame(nb)
        nb.add(fr, text=title)
        t = tk.Text(fr, wrap=wrap, font=font, undo=True)
        sb = ttk.Scrollbar(fr, command=t.yview)
        t.config(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        t.pack(side="left", fill="both", expand=True)
        return fr, t

    def _build_ui(self):
        try:
            ttk.Style(self).theme_use("clam")
        except Exception:
            pass
        pad = dict(padx=4, pady=3)

        f1 = ttk.LabelFrame(self, text=" 1) منصة MT5 (اترك رقم الحساب فارغاً لاستخدام الحساب المسجّل في المنصة) ")
        f1.pack(fill="x", padx=8, pady=(8, 3))
        self._entry(f1, "رقم الحساب", "login", 0, 0, w=12)
        self._entry(f1, "كلمة السر", "password", 0, 1, show="*", w=14)
        self._entry(f1, "السيرفر", "server", 0, 2, w=22)
        ttk.Label(f1, text="الرمز").grid(row=0, column=6, sticky="e", padx=4, pady=3)
        self.cb_symbol = ttk.Combobox(f1, textvariable=self.v["symbol"], width=16, state="readonly", values=[])
        self.cb_symbol.grid(row=0, column=7, sticky="w", padx=4, pady=3)
        self.cb_symbol.bind("<<ComboboxSelected>>", self.on_symbol_selected)
        ttk.Checkbutton(f1, text="عرض كل رموز المنصة", variable=self.show_all_syms,
                        command=self._fill_symbols).grid(row=1, column=6, columnspan=3, sticky="w", padx=4)
        self.b_connect = ttk.Button(f1, text="🔌 اتصال / إعادة اتصال", command=self.connect_async)
        self.b_connect.grid(row=0, column=8, **pad)
        self.lbl_conn = ttk.Label(f1, text="● غير متصل", foreground="#c0392b")
        self.lbl_conn.grid(row=0, column=9, **pad)

        f2 = ttk.LabelFrame(self, text=" 2) مفاتيح المزوّدين (Gemini / Claude) و Telegram ")
        f2.pack(fill="x", padx=8, pady=3)
        self._entry(f2, "Gemini API Key", "gem_key", 0, 0, show="*", w=30)
        ttk.Label(f2, text="موديل Gemini").grid(row=0, column=2, sticky="e", **pad)
        self.cb_gem = ttk.Combobox(f2, textvariable=self.v["gem_model"], width=26, values=GEMINI_MODELS_FALLBACK)
        self.cb_gem.grid(row=0, column=3, sticky="w", **pad)
        ttk.Checkbutton(f2, text="حفظ المفاتيح في ملف الإعدادات", variable=self.save_keys).grid(row=0, column=4, columnspan=3, sticky="w", **pad)
        self.b_models = ttk.Button(f2, text="🔄 تحديث قوائم الموديلات", command=self.refresh_models_async)
        self.b_models.grid(row=0, column=7, **pad)
        self._entry(f2, "Claude API Key", "claude_key", 1, 0, show="*", w=30)
        ttk.Label(f2, text="موديل Claude").grid(row=1, column=2, sticky="e", **pad)
        self.cb_claude = ttk.Combobox(f2, textvariable=self.v["claude_model"], width=26, values=CLAUDE_MODELS_FALLBACK)
        self.cb_claude.grid(row=1, column=3, sticky="w", **pad)
        self._entry(f2, "Telegram Token", "tg_token", 2, 0, show="*", w=30)
        self._entry(f2, "Chat ID", "tg_chat", 2, 1, w=16)
        ttk.Label(f2, text="إرسال النتيجة لـ Telegram").grid(row=2, column=4, sticky="e", **pad)
        ttk.Combobox(f2, textvariable=self.v["tg_mode"], width=10, state="readonly",
                     values=["يدوي", "تلقائي"]).grid(row=2, column=5, sticky="w", **pad)
        ttk.Checkbutton(f2, text="🌐 إرسال إلى مستقبل خارجي (معلّق مؤقتاً)", state="disabled").grid(row=3, column=0, columnspan=2, sticky="w", **pad)
        ttk.Entry(f2, state="disabled", width=40).grid(row=3, column=2, columnspan=3, sticky="w", **pad)

        f3 = ttk.LabelFrame(self, text=" 3) الفريمات والتنفيذ ")
        f3.pack(fill="x", padx=8, pady=3)
        for i, n in enumerate(TF_MAP):
            ttk.Checkbutton(f3, text=n, variable=self.tf_vars[n]).grid(row=0, column=i, **pad)
        ttk.Checkbutton(f3, text="تحليل تلقائياً بعد الجلب", variable=self.chain).grid(row=0, column=8, padx=14)
        pr = ttk.Frame(f3)
        pr.grid(row=1, column=0, columnspan=12, sticky="w", pady=2)
        ttk.Label(pr, text="مزوّد التحليل:").pack(side="left", padx=4)
        self.cb_provider = ttk.Combobox(pr, textvariable=self.v["provider"], values=PROVIDERS, state="readonly", width=34)
        self.cb_provider.pack(side="left", padx=4)
        self.cb_provider.bind("<<ComboboxSelected>>", lambda e: self._on_provider_change())
        self.lbl_cli = ttk.Label(pr, text="")
        self.lbl_cli.pack(side="left", padx=10)
        bf = ttk.Frame(f3)
        bf.grid(row=2, column=0, columnspan=12, sticky="w", pady=4)
        self.b_fetch = ttk.Button(bf, text="📥 جلب البيانات الحية", command=lambda: self.start_fetch(False))
        self.b_fetch_file = ttk.Button(bf, text="⚡ جلب + إنشاء ملف txt", command=lambda: self.start_fetch(False, True))
        self.b_gem = ttk.Button(bf, text="🤖 إنشاء الملف وإرساله للمزوّد", command=self.start_ai)
        self.b_all = ttk.Button(bf, text="⚡ جلب + تحليل", command=lambda: self.start_fetch(True))
        self.b_tg = ttk.Button(bf, text="📨 إرسال النتيجة إلى Telegram", command=self.send_telegram_async)
        self.b_tgfile = ttk.Button(bf, text="📎 إنشاء ملف وإرساله إلى Telegram", command=self.send_file_telegram_async)
        self.b_share = ttk.Menubutton(bf, text="📤 مشاركة ▾")
        share_menu = tk.Menu(self.b_share, tearoff=0)
        share_menu.add_command(label="📡 إنشاء ملف ومشاركته عبر البلوتوث", command=self.share_bluetooth)
        share_menu.add_command(label="💾 إنشاء ملف وحفظه في الجهاز...", command=self.save_file_to_device)
        self.b_share["menu"] = share_menu
        self.b_stop = ttk.Button(bf, text="⏹ إيقاف", command=self.stop_ai, state="disabled")
        self.b_chart = ttk.Button(bf, text="📈 عرض الرسم البياني", command=lambda: self.start_live_chart(switch_tab=True, force_remote=True))
        self.b_internal_gem = ttk.Button(bf, text="✨ إنشاء ملف ومشاركته مع جيمناي الداخلي", command=self.start_internal_gemini)
        for b in (self.b_fetch, self.b_fetch_file, self.b_gem, self.b_internal_gem, self.b_all, self.b_tg, self.b_tgfile, self.b_share, self.b_chart, self.b_stop):
            b.pack(side="left", padx=3)
        self.action_buttons = [self.b_connect, self.b_fetch, self.b_fetch_file, self.b_gem, self.b_internal_gem, self.b_all, self.b_tg, self.b_tgfile,
                               self.b_share, self.b_models]

        f4 = ttk.LabelFrame(self, text=" 4) الربط مع تطبيق الهاتف (SMC Phone) — محلي تلقائي + Firebase افتراضياً ")
        f4.pack(fill="x", padx=8, pady=3)
        self._entry(f4, "رمز الربط", "br_code", 0, 0, w=18)
        ttk.Button(f4, text="📋 نسخ", command=self.br_copy).grid(row=0, column=2, **pad)
        ttk.Button(f4, text="🔁 رمز جديد", command=self.br_newcode).grid(row=0, column=3, **pad)
        self.lbl_bridge = ttk.Label(f4, text="...", foreground="#1f4e79")
        self.lbl_bridge.grid(row=0, column=4, columnspan=4, sticky="w", **pad)
        ttk.Checkbutton(f4, text="تفعيل Firebase (افتراضي)", variable=self.br_fb_on).grid(row=1, column=0, columnspan=2, sticky="w", **pad)
        self._entry(f4, "Firebase URL", "br_fb_url", 1, 1, w=40)
        self._entry(f4, "API Key / Secret", "br_fb_secret", 1, 2, show="*", w=18)

        self.nb = ttk.Notebook(self)
        self.nb.pack(fill="both", expand=True, padx=8, pady=3)

        fr = ttk.Frame(self.nb)
        self.nb.add(fr, text="الأوامر الافتراضية")
        bar = ttk.Frame(fr)
        bar.pack(fill="x", pady=3)
        self.preset_var = tk.StringVar()
        ttk.Combobox(bar, textvariable=self.preset_var, values=PRESET_PROMPTS, width=60).pack(side="left", padx=4)
        ttk.Button(bar, text="➕ إضافة أمر", command=self.add_preset).pack(side="left", padx=2)
        ttk.Button(bar, text="💾 حفظ كأوامر افتراضية", command=self.save_settings).pack(side="left", padx=2)
        ttk.Button(bar, text="↩ استعادة الأصلي", command=self.reset_prompts).pack(side="left", padx=2)
        pf = ttk.Frame(fr)
        pf.pack(fill="both", expand=True)
        self.prompt_text = tk.Text(pf, wrap="word", font=("Segoe UI", 11), undo=True)
        sb = ttk.Scrollbar(pf, command=self.prompt_text.yview)
        self.prompt_text.config(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        self.prompt_text.pack(side="left", fill="both", expand=True)
        self.prompt_text.tag_configure("rtl", justify="right")
        self.prompt_text.bind("<KeyRelease>", lambda e: self.prompt_text.tag_add("rtl", "1.0", "end"))

        _, self.data_box = self._text_tab(self.nb, "البيانات المجلوبة")
        _, self.file_box = self._text_tab(self.nb, "الملف المُرسل (txt)")
        _, self.res_text = self._text_tab(self.nb, "نتيجة التحليل", font=("Segoe UI", 11))
        self.chart_tab = self._build_chart_tab(self.nb)
        _, self.log_box = self._text_tab(self.nb, "السجل", font=("Consolas", 9))
        w = self.res_text
        w.tag_configure("rtl", justify="right")
        w.tag_configure("h1", font=("Segoe UI", 15, "bold"), foreground="#1f4e79", spacing1=10, spacing3=4)
        w.tag_configure("h2", font=("Segoe UI", 12, "bold"), foreground="#2e75b6", spacing1=6, spacing3=2)
        w.tag_configure("bold", font=("Segoe UI", 11, "bold"))

        sbar = ttk.Frame(self)
        sbar.pack(fill="x", padx=8, pady=(2, 6))
        self.progress = ttk.Progressbar(sbar, mode="indeterminate", length=140)
        self.progress.pack(side="left")
        self.lbl_status = ttk.Label(sbar, text="جاهز")
        self.lbl_status.pack(side="left", padx=8)
        self.lbl_price = ttk.Label(sbar, text="", foreground="#1f4e79", font=("Segoe UI", 10, "bold"))
        self.lbl_price.pack(side="right", padx=8)

    # ---------- bridge helpers ----------
    def br_copy(self):
        try:
            self.clipboard_clear()
            self.clipboard_append(self.v["br_code"].get().strip())
            self.lbl_status.config(text="📋 تم نسخ رمز الربط")
        except Exception:
            pass

    def br_newcode(self):
        self.v["br_code"].set(new_pair_code())
        self.save_settings()
        self.lbl_status.config(text="🔁 تم إنشاء رمز ربط جديد — أدخله في التطبيق")

    # ---------- helpers ----------
    def ui(self, fn):
        self.q.put(fn)

    def _poll(self):
        try:
            while True:
                self.q.get_nowait()()
        except queue.Empty:
            pass
        try:
            n = 0
            while n < 200:
                line = UI_LOG_Q.get_nowait()
                self.log_box.insert("end", f"{datetime.now():%H:%M:%S}  {line}\n")
                n += 1
            if n:
                self.log_box.see("end")
        except queue.Empty:
            pass
        try:
            self.bridge.tick()
        except Exception:
            pass
        self.after(100, self._poll)

    def cfg(self):
        c = {k: v.get().strip() for k, v in self.v.items()}
        c["symbol"] = c["symbol"] or "XAUUSD"
        c["gem_model"] = c["gem_model"] or GEMINI_DEFAULT_MODEL
        c["claude_model"] = c["claude_model"] or CLAUDE_DEFAULT_MODEL
        c["tg_mode"] = c["tg_mode"] if c["tg_mode"] in ("يدوي", "تلقائي") else "يدوي"
        if c["provider"] not in PROVIDERS:
            c["provider"] = PROV_GEMINI
        return c

    def set_busy(self, busy, text=None, ai=False):
        self.busy = busy
        self.ai_running = bool(busy and ai)
        for b in self.action_buttons:
            b.config(state="disabled" if busy else "normal")
        self.b_stop.config(state="normal" if self.ai_running else "disabled")
        self.progress.start(12) if busy else self.progress.stop()
        if text is not None:
            self.lbl_status.config(text=text)

    def status(self, text):
        self.ui(lambda: self.lbl_status.config(text=text))

    def _fail(self, msg):
        self.set_busy(False, "❌ " + msg)
        messagebox.showerror("خطأ", str(msg)[:900])

    def _set_box(self, box, text):
        box.config(state="normal")
        box.delete("1.0", "end")
        box.insert("1.0", text)

    # ---------- prompts ----------
    def add_preset(self):
        p = self.preset_var.get().strip()
        if p:
            n = len(re.findall(r'^\d+\.', self.prompt_text.get("1.0", "end"), flags=re.M)) + 1
            self.prompt_text.insert("end", f"\n{n}. {p}")
            self.prompt_text.tag_add("rtl", "1.0", "end")

    def reset_prompts(self):
        sym = self.v["symbol"].get().strip() or "XAUUSD"
        self.prompt_symbol = sym
        self._set_box(self.prompt_text, default_prompts(sym))
        self.prompt_text.tag_add("rtl", "1.0", "end")

    # ---------- symbols ----------
    def _fill_symbols(self):
        names = self.sym_all if self.show_all_syms.get() else (self.sym_vis or self.sym_all)
        cur = self.v["symbol"].get().strip()
        names = list(names)
        if cur and cur not in names:
            names.insert(0, cur)
        self.cb_symbol["values"] = names

    def _set_symbol_lists(self, names_all, names_vis):
        self.sym_all, self.sym_vis = names_all, names_vis
        cur = self.v["symbol"].get().strip()
        if names_all and cur not in names_all:
            cand = [n for n in names_all if n.upper().startswith(cur.upper())] if cur else []
            new = cand[0] if cand else (names_vis[0] if names_vis else names_all[0])
            info_ar(f"ℹ️ الرمز '{cur}' غير موجود في المنصة — تم اختيار '{new}' تلقائياً.")
            self.v["symbol"].set(new)
        self._fill_symbols()
        self._apply_symbol_change()

    def on_symbol_selected(self, event=None):
        self._apply_symbol_change()

    def _apply_symbol_change(self):
        sym = self.v["symbol"].get().strip() or "XAUUSD"
        set_symbol(sym)
        if self.prompt_symbol and self.prompt_symbol != sym:
            cur_prompt = self.prompt_text.get("1.0", "end").rstrip("\n")
            updated = swap_symbol_in_text(cur_prompt, self.prompt_symbol, sym)
            if updated != cur_prompt:
                self._set_box(self.prompt_text, updated)
                self.prompt_text.tag_add("rtl", "1.0", "end")
        self.prompt_symbol = sym
        if getattr(self, "chart_active", False):
            self._chart_home_view()
            self.chart_push_remote_ev.set()
            self.chart_wake_ev.set()

    def _on_provider_change(self):
        prov = self.v["provider"].get()
        if prov == PROV_CLAUDE_CLI:
            exe = find_claude_cli()
            self.lbl_cli.config(
                text=("✅ Claude Code جاهز" if exe else "⚠ Claude Code غير مثبت"),
                foreground=("#1e8449" if exe else "#c0392b"),
            )
        else:
            self.lbl_cli.config(text="")

    # ---------- MT5 Connect ----------
    def connect_async(self):
        if self.busy:
            return
        c = self.cfg()
        self.set_busy(True, "🔌 جاري الاتصال بمنصة MT5...")

        def work():
            try:
                with self.mt5_lock:
                    mt5.shutdown()
                    kw = {}
                    if c["login"]:
                        try:
                            kw["login"] = int(c["login"])
                        except ValueError:
                            raise RuntimeError("رقم الحساب يجب أن يكون أرقاماً فقط.")
                    if c["password"]:
                        kw["password"] = c["password"]
                    if c["server"]:
                        kw["server"] = c["server"]
                    if not mt5.initialize(**kw):
                        raise RuntimeError(f"فشل الاتصال بـ MT5: {mt5.last_error()}")
                    ai = mt5.account_info()
                    syms = mt5.symbols_get() or []
                    names_all = sorted({s.name for s in syms})
                    names_vis = sorted({s.name for s in syms if getattr(s, "visible", False)})
                    set_symbol(c["symbol"])
                    price = get_current_price(SYMBOL)
                acc_str = f"● متصل ({ai.login} / {ai.server})" if ai else "● متصل"

                def ok():
                    self.mt5_ok = True
                    self.lbl_conn.config(text=acc_str, foreground="#1e8449")
                    self._set_symbol_lists(names_all, names_vis)
                    self.refresh_mt5_indicators(quiet=True)
                    if price:
                        self.lbl_price.config(text=f"{SYMBOL}: {fmt_price(price)} / {fmt_price(price, 'ask')}")
                    self.set_busy(False, "✅ تم الاتصال بمنصة MT5")
                    info_ar(f"✅ تم الاتصال بـ MT5: {acc_str}")

                self.ui(ok)
            except Exception as e:
                err_msg = str(e)

                def fail():
                    self.mt5_ok = False
                    self.lbl_conn.config(text="● غير متصل", foreground="#c0392b")
                    self._fail(err_msg)

                self.ui(fail)

        threading.Thread(target=work, daemon=True).start()

    # ---------- Fetch Live Data ----------
    def start_fetch(self, then_ai=False, then_make_file=False):
        if self.busy:
            return
        tfs = [n for n, v in self.tf_vars.items() if v.get()]
        if not tfs:
            messagebox.showwarning("تنبيه", "اختر فريماً واحداً على الأقل.")
            return
        c = self.cfg()
        set_symbol(c["symbol"])
        self.set_busy(True, f"📥 جاري جلب البيانات الحية ({c['symbol']})...")

        def work():
            try:
                with self.mt5_lock:
                    if not self.mt5_ok and not mt5.initialize():
                        raise RuntimeError(f"منصة MT5 غير متصلة: {mt5.last_error()}")
                    price = get_current_price(c["symbol"])
                    rows = []
                    for i, tf_name in enumerate(tfs, 1):
                        self.status(f"📥 تحليل {c['symbol']} ({tf_name}) [{i}/{len(tfs)}]...")
                        row = analyze_timeframe(tf_name, TF_MAP[tf_name])
                        if row:
                            rows.append(row)
                if not rows:
                    raise RuntimeError("لم يتم جلب أي فريم بنجاح — تحقق من الرمز واتصال المنصة.")
                txt = rows_to_text(rows, c["symbol"], price=price)

                def ok():
                    self.mt5_ok = True
                    self.lbl_conn.config(text="● متصل", foreground="#1e8449")
                    self.data_text = txt
                    self._set_box(self.data_box, txt)
                    if price:
                        self.lbl_price.config(text=f"{c['symbol']}: {fmt_price(price)} / {fmt_price(price, 'ask')}")
                    if then_make_file:
                        self.set_busy(False, f"✅ تم جلب البيانات — جاري إنشاء الملف...")
                        pth = self._prepare_file()
                        if pth is not None:
                            self.nb.select(self.file_box.master)
                            self.lbl_status.config(text=f"✅ تم جلب البيانات وإنشاء الملف: {pth.name}")
                            self.bridge.tick(force=True)
                    else:
                        self.nb.select(self.data_box.master)
                        self.set_busy(False, f"✅ تم جلب {len(rows)} فريمات لـ {c['symbol']}")
                        if then_ai or self.chain.get():
                            self.start_ai()

                self.ui(ok)
            except Exception as e:
                err_msg = str(e)
                self.ui(lambda: self._fail(err_msg))

        threading.Thread(target=work, daemon=True).start()

    # ---------- Request File & AI ----------
    def _prepare_file(self):
        if not self.data_text.strip():
            messagebox.showwarning("تنبيه", "اجلب البيانات الحية أولاً.")
            return None
        prompts = self.prompt_text.get("1.0", "end").strip() or default_prompts(self.cfg()["symbol"])
        sym = self.cfg()["symbol"]
        path = build_request_file(prompts, self.data_text, sym)
        self.last_file = path
        self._set_box(self.file_box, path.read_text(encoding="utf-8"))
        info_ar(f"📄 تم إنشاء الملف: {path.name}")
        return path

    def _render_answer(self, text, label):
        w = self.res_text
        w.config(state="normal")
        w.delete("1.0", "end")
        if label:
            w.insert("end", f"{label}\n{'─' * 50}\n", ("h2", "rtl"))
        for line in text.splitlines():
            s = line.strip()
            if s.startswith("# "):
                w.insert("end", s[2:] + "\n", ("h1", "rtl"))
            elif s.startswith("## ") or s.startswith("### "):
                w.insert("end", re.sub(r'^#+\s*', '', s) + "\n", ("h2", "rtl"))
            elif "**" in line:
                parts = re.split(r'(\*\*.*?\*\*)', line)
                for p in parts:
                    if p.startswith("**") and p.endswith("**"):
                        w.insert("end", p[2:-2], ("bold", "rtl"))
                    else:
                        w.insert("end", p, ("rtl",))
                w.insert("end", "\n", ("rtl",))
            else:
                w.insert("end", line + "\n", ("rtl",))

    def start_ai(self):
        if self.busy:
            return
        c = self.cfg()
        if c["provider"] == PROV_GEMINI and not c["gem_key"]:
            messagebox.showwarning("تنبيه", "أدخل Gemini API Key أولاً.")
            return
        if c["provider"] == PROV_CLAUDE_API and not c["claude_key"]:
            messagebox.showwarning("تنبيه", "أدخل Claude API Key أولاً.")
            return
        path = self._prepare_file()
        if path is None:
            return
        self.run_id += 1
        rid = self.run_id
        tok = CancelToken()
        self.cancel_token = tok
        lbl = provider_label(c)
        self.set_busy(True, f"🤖 جاري التحليل عبر {lbl}...", ai=True)

        def work():
            try:
                ans = ask_ai(c, path, tok)
                if rid != self.run_id or tok.is_set():
                    return

                def ok():
                    self.last_answer = ans
                    self.last_label = lbl
                    self._render_answer(ans, f"التحليل ({c['symbol']}) — {lbl}")
                    self.nb.select(self.res_text.master)
                    self.set_busy(False, f"✅ اكتمل التحليل ({lbl})")
                    if c["tg_mode"] == "تلقائي" and c["tg_token"] and c["tg_chat"]:
                        self.send_telegram_async()

                self.ui(ok)
            except Cancelled:
                if rid == self.run_id:
                    self.ui(lambda: self.set_busy(False, "⏹ تم إيقاف التحليل"))
            except Exception as e:
                if rid == self.run_id:
                    err_msg = str(e)
                    self.ui(lambda: self._fail(err_msg))

        threading.Thread(target=work, daemon=True).start()

    def start_internal_gemini(self, remote_relay=False):
        if self.busy:
            return
        c = self.cfg()
        path = self._prepare_file()
        if path is None:
            return
        self.run_id += 1
        rid = self.run_id
        tok = CancelToken()
        self.cancel_token = tok
        lbl = "Gemini الداخلي (مباشر)"
        self.set_busy(True, "✨ جاري إنشاء الملف ومشاركته مع جيمناي الداخلي...", ai=True)

        def work():
            try:
                file_txt = Path(path).read_text(encoding="utf-8")
                room = norm_code(c.get("br_code") or DEFAULT_PAIR_CODE).lower()
                ans = None
                try:
                    r = http_call(
                        tok, "POST", DEFAULT_INTERNAL_AI_URL,
                        json={"content": file_txt, "symbol": c["symbol"], "roomId": room, "pushToFirebase": True},
                        timeout=120,
                    )
                    ct = (r.headers.get("Content-Type") or "").lower()
                    if r.status_code == 200 and "application/json" in ct:
                        js = r.json()
                        if js.get("ok") and js.get("answer"):
                            ans = str(js["answer"]).strip()
                            lbl_used = str(js.get("label") or lbl)
                except Cancelled:
                    raise
                except Exception:
                    ans = None

                if not ans and c["gem_key"]:
                    ans = call_gemini(c["gem_key"], c["gem_model"], path, "اقرأ الملف", tok)
                    lbl_used = f"Gemini ({c['gem_model']})"

                if not ans:
                    if remote_relay:
                        self.ui(lambda: self.set_busy(False, "✨ تم رفع الملف — لوحة الويب ستكمل التحليل وإرسال النتيجة"))
                        return
                    raise RuntimeError(
                        "تعذر الوصول إلى نقطة Gemini الداخلية مباشرة من هذا الجهاز.\n"
                        "افتح لوحة الويب السحابية واضغط 'إنشاء ملف ومشاركته مع جيمناي الداخلي' أو أدخل Gemini API Key."
                    )

                if rid != self.run_id or tok.is_set():
                    return

                def ok():
                    self.last_answer = ans
                    self.last_label = lbl_used
                    self._render_answer(ans, f"التحليل ({c['symbol']}) — {lbl_used}")
                    self.nb.select(self.res_text.master)
                    self.set_busy(False, f"✅ اكتمل تحليل جيمناي الداخلي ({c['symbol']})")
                    self.bridge.tick(force=True)
                    if c["tg_mode"] == "تلقائي" and c["tg_token"] and c["tg_chat"]:
                        self.send_telegram_async()

                self.ui(ok)
            except Cancelled:
                if rid == self.run_id:
                    self.ui(lambda: self.set_busy(False, "⏹ تم إيقاف التحليل"))
            except Exception as e:
                if rid == self.run_id:
                    err_msg = str(e)
                    self.ui(lambda: self._fail(err_msg))

        threading.Thread(target=work, daemon=True).start()

    def stop_ai(self):
        if self.cancel_token is not None:
            self.cancel_token.cancel()
        self.set_busy(False, "⏹ تم الإيقاف")

    # ---------- Telegram & Share ----------
    def send_telegram_async(self):
        c = self.cfg()
        if not self.last_answer.strip():
            messagebox.showwarning("تنبيه", "لا توجد نتيجة تحليل لإرسالها.")
            return
        if not c["tg_token"] or not c["tg_chat"]:
            messagebox.showwarning("تنبيه", "أدخل Telegram Token و Chat ID.")
            return
        txt = clean_for_telegram(self.last_answer)

        def work():
            ok, msg = send_telegram(c["tg_token"], c["tg_chat"], txt)
            self.ui(lambda: self.lbl_status.config(
                text=(f"📨 تم الإرسال إلى Telegram ({msg})" if ok else f"❌ Telegram: {msg}")
            ))

        threading.Thread(target=work, daemon=True).start()

    def send_file_telegram_async(self):
        if self.busy:
            return
        c = self.cfg()
        if not c["tg_token"] or not c["tg_chat"]:
            messagebox.showwarning("تنبيه", "أدخل Telegram Token و Chat ID.")
            return
        path = self._prepare_file()
        if path is None:
            return
        self.set_busy(True, "📎 جاري إرسال الملف إلى Telegram...")

        def work():
            ok, msg = send_telegram_file(c["tg_token"], c["tg_chat"], path, caption=f"SMC {c['symbol']}")
            self.ui(lambda: self.set_busy(False, f"📎 تم إرسال الملف: {msg}" if ok else f"❌ Telegram: {msg}"))

        threading.Thread(target=work, daemon=True).start()

    def share_bluetooth(self):
        path = self._prepare_file()
        if path is None:
            return
        try:
            if os.name == "nt":
                subprocess.Popen(["fsquirt.exe"], shell=False)
                self.lbl_status.config(text=f"📡 افتح نافذة البلوتوث واختر الملف: {path.name}")
            else:
                messagebox.showinfo("مشاركة", f"تم إنشاء الملف:\n{path}")
        except Exception as e:
            messagebox.showinfo("مشاركة", f"تم إنشاء الملف:\n{path}\n(تعذر فتح البلوتوث تلقائياً: {e})")

    def save_file_to_device(self):
        path = self._prepare_file()
        if path is None:
            return
        dst = filedialog.asksaveasfilename(
            title="حفظ الملف",
            initialfile=path.name,
            defaultextension=".txt",
            filetypes=[("Text files", "*.txt"), ("All files", "*.*")],
        )
        if dst:
            shutil.copy2(path, dst)
            self.lbl_status.config(text=f"💾 تم حفظ الملف: {Path(dst).name}")

    # ---------- Models ----------
    def refresh_models_async(self, silent=False):
        c = self.cfg()
        if not c["gem_key"] and not c["claude_key"]:
            if not silent:
                messagebox.showinfo("تنبيه", "أدخل Gemini API Key أو Claude API Key لتحديث القوائم.")
            return
        if not silent:
            self.set_busy(True, "🔄 جاري تحديث قوائم الموديلات...")

        def work():
            gem_list, claude_list, errs = None, None, []
            if c["gem_key"]:
                try:
                    gem_list = list_gemini_models(c["gem_key"])
                except Exception as e:
                    errs.append(f"Gemini: {e}")
            if c["claude_key"]:
                try:
                    claude_list = list_claude_models(c["claude_key"])
                except Exception as e:
                    errs.append(f"Claude: {e}")

            def apply():
                if gem_list:
                    self.cb_gem["values"] = gem_list
                if claude_list:
                    self.cb_claude["values"] = claude_list
                if not silent:
                    msg = "✅ تم تحديث الموديلات" if not errs else "⚠ " + " | ".join(errs)
                    self.set_busy(False, msg)

            self.ui(apply)

        threading.Thread(target=work, daemon=True).start()

    # ---------- Live Interactive Candlestick Chart ----------
    def _build_chart_tab(self, nb):
        fr = ttk.Frame(nb)
        nb.add(fr, text="📈 الرسم البياني المباشر")

        tb = tk.Frame(fr, bg="#0f172a", padx=8, pady=6)
        tb.pack(fill="x")
        tb2 = tk.Frame(fr, bg="#0f172a", padx=8, pady=0)
        tb2.pack(fill="x")

        self.btn_chart_start = tk.Button(
            tb, text="📈 عرض الرسم البياني", bg="#059669", fg="#ffffff",
            relief="flat", padx=10, pady=4, font=("Segoe UI", 9, "bold"),
            command=lambda: self.start_live_chart(switch_tab=False, force_remote=True)
        )
        self.btn_chart_start.pack(side="left", padx=3)

        self.btn_chart_stop = tk.Button(
            tb, text="⏹ إيقاف العرض", bg="#dc2626", fg="#ffffff",
            relief="flat", padx=10, pady=4, font=("Segoe UI", 9, "bold"),
            state="disabled", command=self.stop_live_chart
        )
        self.btn_chart_stop.pack(side="left", padx=3)

        tk.Frame(tb, width=1, bg="#334155").pack(side="left", fill="y", padx=6)

        self.chart_tf_btns = {}
        for tf_name in TF_MAP:
            b = tk.Button(
                tb, text=tf_name, bg="#1e293b", fg="#cbd5e1",
                relief="flat", padx=8, pady=3, font=("Consolas", 9, "bold"),
                command=lambda t=tf_name: self.set_chart_timeframe(t, force_remote=True)
            )
            b.pack(side="left", padx=2)
            self.chart_tf_btns[tf_name] = b

        tk.Frame(tb, width=1, bg="#334155").pack(side="left", fill="y", padx=6)

        for lbl, cmd in (
            ("🔍+", lambda: self._chart_zoom(1.25)),
            ("🔍-", lambda: self._chart_zoom(0.8)),
            ("↺ أحدث شمعة", self._chart_reset_view),
        ):
            tk.Button(
                tb, text=lbl, bg="#1e293b", fg="#e2e8f0",
                relief="flat", padx=8, pady=3, font=("Segoe UI", 9),
                command=cmd
            ).pack(side="left", padx=2)

        self.btn_auto_scale = tk.Button(
            tb, text="⇕ تلقائي", bg="#0284c7", fg="#ffffff",
            relief="flat", padx=8, pady=3, font=("Segoe UI", 9, "bold"),
            command=self._chart_toggle_auto
        )
        self.btn_auto_scale.pack(side="left", padx=2)

        self.lbl_chart_state = tk.Label(
            tb2, text="⏹ متوقف", bg="#0f172a", fg="#94a3b8", font=("Segoe UI", 9, "bold")
        )
        self.lbl_chart_state.pack(side="left", padx=8)

        self.btn_chart_fs = tk.Button(
            tb2, text="⛶ ملء الشاشة", bg="#7c3aed", fg="#ffffff",
            relief="flat", padx=10, pady=3, font=("Segoe UI", 9, "bold"),
            command=self.toggle_chart_fullscreen
        )
        self.btn_chart_fs.pack(side="left", padx=4)
        self.btn_watch = tk.Button(
            tb2, text="🎯 المراقب الذكي", bg="#b45309", fg="#ffffff",
            relief="flat", padx=10, pady=3, font=("Segoe UI", 9, "bold"),
            command=self.toggle_watch_panel
        )
        self.btn_watch.pack(side="left", padx=4)
        self.btn_watch_vis = tk.Button(
            tb2, text="👁 الصفقات على الشارت: ظاهرة", bg="#0f766e", fg="#ffffff",
            relief="flat", padx=12, pady=3, font=("Segoe UI", 9, "bold"),
            command=self.toggle_watch_on_chart
        )
        self.btn_watch_vis.pack(side="left", padx=3)

        # Indicators control bar
        ind_bar = tk.Frame(fr, bg="#0f172a", padx=8, pady=5)
        ind_bar.pack(fill="x")
        row1 = tk.Frame(ind_bar, bg="#0f172a")
        row1.pack(fill="x")

        self.btn_fetch_inds = tk.Button(
            row1, text="🔄 جلب مؤشرات المنصة", bg="#0369a1", fg="#ffffff",
            relief="flat", padx=9, pady=3, font=("Segoe UI", 9, "bold"),
            command=lambda: self.refresh_mt5_indicators(quiet=False)
        )
        self.btn_fetch_inds.pack(side="left", padx=(0, 6))

        self.ind_pick_var = tk.StringVar()
        self.cb_ind_pick = ttk.Combobox(
            row1, textvariable=self.ind_pick_var, width=26, state="readonly", values=[]
        )
        self.cb_ind_pick.pack(side="left", padx=3)

        self.btn_add_ind = tk.Button(
            row1, text="➕ إضافة مؤشر", bg="#0d9488", fg="#ffffff",
            relief="flat", padx=9, pady=3, font=("Segoe UI", 9, "bold"),
            command=self.add_chart_indicator
        )
        self.btn_add_ind.pack(side="left", padx=4)

        self.btn_upload_ind = tk.Button(
            row1, text="📂 إضافة ملف مؤشر (MQ5/EX5)", bg="#6d28d9", fg="#ffffff",
            relief="flat", padx=9, pady=3, font=("Segoe UI", 9, "bold"),
            command=self.upload_mt5_indicator_file
        )
        self.btn_upload_ind.pack(side="left", padx=4)

        tk.Button(
            row1, text="📁 مجلد المؤشرات", bg="#334155", fg="#e2e8f0", relief="flat", padx=8, pady=3,
            font=("Segoe UI", 9), command=self.pick_ind_folder
        ).pack(side="left", padx=2)
        tk.Frame(row1, width=1, bg="#334155").pack(side="left", fill="y", padx=8)
        tk.Label(row1, text="🧩 مؤشراتي (من المنصة):", bg="#0f172a", fg="#fbbf24",
                 font=("Segoe UI", 9, "bold")).pack(side="left", padx=(0, 4))
        self.cust_pick_var = tk.StringVar(value=CUSTOM_PICK_PLACEHOLDER)
        self.cb_cust_pick = ttk.Combobox(
            row1, textvariable=self.cust_pick_var, width=30, state="readonly", values=[]
        )
        self.cb_cust_pick.pack(side="left", padx=3)
        self.cb_cust_pick.bind("<<ComboboxSelected>>", self._on_custom_ind_selected)
        self.lbl_cust_count = tk.Label(row1, text="", bg="#0f172a", fg="#94a3b8", font=("Segoe UI", 8))
        self.lbl_cust_count.pack(side="left", padx=3)

        row2 = tk.Frame(ind_bar, bg="#0f172a")
        row2.pack(fill="x", pady=(4, 0))
        self.ind_chips_frame = tk.Frame(row2, bg="#0f172a")
        self.ind_chips_frame.pack(side="left", fill="x", expand=True)
        row3 = tk.Frame(ind_bar, bg="#0f172a")
        row3.pack(fill="x", pady=(4, 0))
        self.btn_mirror = tk.Button(
            row3, text="🪞 مرآة MT5: متوقفة", bg="#475569", fg="#ffffff", relief="flat", padx=9, pady=3,
            font=("Segoe UI", 9, "bold"), command=self.toggle_mirror)
        self.btn_mirror.pack(side="left", padx=(0, 4))
        self.btn_mirror_vis = tk.Button(
            row3, text="👁 المرآة: ظاهرة", bg="#0f766e", fg="#ffffff", relief="flat", padx=9, pady=3,
            font=("Segoe UI", 9, "bold"), command=self.toggle_mirror_show)
        self.btn_mirror_vis.pack(side="left", padx=2)
        tk.Button(row3, text="⚙ إعدادات المرآة", bg="#334155", fg="#e2e8f0", relief="flat", padx=9, pady=3,
                  font=("Segoe UI", 9), command=self.open_mirror_settings).pack(side="left", padx=2)
        self.lbl_mirror_state = tk.Label(row3, text="", bg="#0f172a", fg="#34d399", font=("Segoe UI", 8),
                                         anchor="w", justify="left")
        self.lbl_mirror_state.pack(side="left", padx=8)
        self.lbl_ind_hint = tk.Label(ind_bar, text="", bg="#0f172a", fg="#fbbf24",
                                     font=("Segoe UI", 8), anchor="w", justify="left")
        self.lbl_ind_hint.pack(fill="x")

        hud = tk.Frame(fr, bg="#111827", padx=10, pady=4)
        hud.pack(fill="x")
        self.lbl_chart_hud = tk.Label(
            hud,
            text="اضغط 'عرض الرسم البياني' — اسحب للتحريك بحرية • عجلة الفأرة: تكبير/تصغير • اسحب على محور الأسعار (اليمين) لتمديد الشارت عمودياً • نقر مزدوج على المحور = تلقائي • Esc = خروج من ملء الشاشة",
            bg="#111827", fg="#38bdf8", font=("Consolas", 9), anchor="w"
        )
        self.lbl_chart_hud.pack(fill="x")

        self._build_watch_panel(fr)
        self.chart_canvas = tk.Canvas(fr, bg="#0b1220", highlightthickness=0, cursor="crosshair")
        self.chart_canvas.pack(fill="both", expand=True)
        self.chart_canvas.bind("<Configure>", lambda e: self._request_draw())
        self.chart_canvas.bind("<ButtonPress-1>", self._on_chart_press)
        self.chart_canvas.bind("<B1-Motion>", self._on_chart_drag)
        self.chart_canvas.bind("<ButtonRelease-1>", self._on_chart_release)
        self.chart_canvas.bind("<Double-Button-1>", self._on_chart_double)
        self.chart_canvas.bind("<Motion>", self._on_chart_motion)
        self.chart_canvas.bind("<Leave>", self._on_chart_leave)
        self.chart_canvas.bind("<MouseWheel>", self._on_chart_wheel)
        self.chart_canvas.bind("<Button-4>", self._on_chart_wheel)
        self.chart_canvas.bind("<Button-5>", self._on_chart_wheel)
        self.bind("<Escape>", lambda e: self.toggle_chart_fullscreen(False) if self.chart_fullscreen else None)
        self.bind("<F11>", lambda e: self.toggle_chart_fullscreen() if self._chart_tab_selected() else None)
        nb.bind("<<NotebookTabChanged>>", self._on_nb_tab_changed)
        self._populate_ind_picker()
        self._update_chart_tf_buttons()
        self._update_auto_btn()
        self._render_indicator_chips()
        return fr

    # ---------- Fullscreen ----------
    def _chart_tab_selected(self):
        try:
            return self.nb.select() == str(self.chart_tab)
        except Exception:
            return False

    def _on_nb_tab_changed(self, event=None):
        if self.chart_fullscreen and not self._chart_tab_selected():
            self.toggle_chart_fullscreen(False)

    def toggle_chart_fullscreen(self, force=None):
        want = (not self.chart_fullscreen) if force is None else bool(force)
        if want == self.chart_fullscreen:
            return
        st = ttk.Style(self)
        if want:
            self.nb.select(self.chart_tab)
            self._fs_saved = []
            for wdg in self.pack_slaves():
                info = dict(wdg.pack_info())
                info.pop("in", None)
                self._fs_saved.append((wdg, info))
            for wdg, _ in self._fs_saved:
                if wdg is not self.nb:
                    wdg.pack_forget()
            try:
                st.layout("Fullscreen.TNotebook", [("Notebook.client", {"sticky": "nswe"})])
                self.nb.configure(style="Fullscreen.TNotebook")
            except Exception:
                pass
            self.nb.pack_configure(padx=0, pady=0)
            self.chart_fullscreen = True
            self.attributes("-fullscreen", True)
            self.btn_chart_fs.config(text="🗗 خروج من ملء الشاشة", bg="#b45309")
        else:
            self.chart_fullscreen = False
            self.attributes("-fullscreen", False)
            try:
                self.nb.configure(style="TNotebook")
            except Exception:
                pass
            for wdg, _ in self._fs_saved:
                wdg.pack_forget()
            for wdg, info in self._fs_saved:
                wdg.pack(**info)
            self._fs_saved = []
            self.btn_chart_fs.config(text="⛶ ملء الشاشة", bg="#7c3aed")
        self.after(80, self._request_draw)

    # ---------- MT5 Platform Indicators ----------
    def _populate_ind_picker(self):
        if not hasattr(self, "cb_ind_pick"):
            return
        main = [x["name"] for x in self.available_indicators if x.get("group") != "custom"]
        self.cb_ind_pick["values"] = main
        cur = self.ind_pick_var.get().strip()
        if main and cur not in main:
            self.ind_pick_var.set(main[0])
        cust = [x["name"] for x in self.available_indicators if x.get("group") == "custom"]
        self.cb_cust_pick["values"] = cust
        self.cust_pick_var.set(CUSTOM_PICK_PLACEHOLDER if cust else "لا توجد مؤشرات (اضغط جلب مؤشرات المنصة)")
        self.lbl_cust_count.config(text=f"({len(cust)})" if cust else "")

    def _on_custom_ind_selected(self, event=None):
        picked = self.cust_pick_var.get().strip()
        self.cust_pick_var.set(CUSTOM_PICK_PLACEHOLDER)
        try:
            self.cb_cust_pick.selection_clear()
        except Exception:
            pass
        meta = next((x for x in self.available_indicators if x.get("group") == "custom" and x["name"] == picked), None)
        if not meta:
            return
        self._compile_custom_if_needed(meta)
        cur = [dict(x) for x in self.active_indicators]
        existing = next((x for x in cur if x["id"] == meta["id"]), None)
        if existing:
            existing["visible"] = True
        else:
            mm = _MQ5_META.get(meta["id"]) or {}
            color = None
            for k in sorted((mm.get("colors") or {})):
                if "HISTOGRAM" not in str((mm.get("types") or {}).get(k, "")):
                    color = mm["colors"][k]
                    break
            if not color:
                color = (mm.get("colors") or {}).get(1) or INDICATOR_PALETTE[len(cur) % len(INDICATOR_PALETTE)]
            cur.append({
                "id": meta["id"], "name": meta["name"], "mt5_path": meta.get("mt5_path", ""),
                "category": meta.get("category", "overlay"), "visible": True, "color": color,
            })
        self.set_active_indicators(cur, sync_remote=True)
        if not self.chart_active:
            self.lbl_status.config(text="ℹ️ تمت إضافة المؤشر — اضغط «عرض الرسم البياني» ليظهر")

    def pick_ind_folder(self):
        p = filedialog.askdirectory(title="اختر مجلد بيانات MT5 (أو MQL5\\Indicators)")
        if not p:
            return
        self.ind_folder = p
        EXTRA_IND_ROOTS[:] = [p]
        self.refresh_mt5_indicators(quiet=False)

    def _apply_watch_vis_btn(self):
        if hasattr(self, "btn_watch_vis"):
            if getattr(self, "show_watch_on_chart", True):
                self.btn_watch_vis.config(text="👁 الصفقات على الشارت: ظاهرة", bg="#0f766e")
            else:
                self.btn_watch_vis.config(text="🚫 الصفقات على الشارت: مخفية", bg="#475569")

    def toggle_watch_on_chart(self):
        self.show_watch_on_chart = not getattr(self, "show_watch_on_chart", True)
        self._apply_watch_vis_btn()
        self._request_draw()
        self.save_settings()
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

    def _candle_countdown_loop(self):
        try:
            if self.chart_candles and self._chart_tab_selected():
                self._request_draw()
        except Exception:
            pass
        self.after(1000, self._candle_countdown_loop)

    def upload_mt5_indicator_file(self):
        p = filedialog.askopenfilename(
            title="اختر ملف مؤشر ميتاتريدر 5 (.mq5 أو .ex5)",
            filetypes=[("MetaTrader 5 Indicator", "*.mq5 *.ex5"), ("All files", "*.*")],
        )
        if not p:
            return
        try:
            raw = Path(p).read_bytes()
        except Exception as e:
            self.lbl_status.config(text=f"❌ تعذر قراءة الملف: {e}")
            return
        fname = Path(p).name
        def work():
            res = self.install_mt5_indicator_bytes(fname, raw)
            def done():
                if res.get("ok"):
                    self.lbl_status.config(text=res.get("msg", f"✅ تم إضافة وتشغيل المؤشر {fname}"))
                else:
                    self.lbl_status.config(text=f"❌ {res.get('error', 'فشل تثبيت المؤشر')}")
            self.ui(done)
        threading.Thread(target=work, daemon=True).start()

    def install_mt5_indicator_bytes(self, filename, raw_bytes):
        clean_name = Path(str(filename or "")).name
        ext = Path(clean_name).suffix.lower()
        if ext not in (".mq5", ".ex5"):
            return {"ok": False, "error": "صيغة غير مدعومة — يجب أن يكون الملف بصيغة .mq5 أو .ex5"}
        if not raw_bytes or len(raw_bytes) > 4 * 1024 * 1024:
            return {"ok": False, "error": "حجم ملف المؤشر غير صالح"}
        stem = re.sub(r'[^A-Za-z0-9_\-\u0600-\u06FF]+', '_', Path(clean_name).stem).strip("_") or "CustomIndicator"

        dp = _mt5_data_dir()
        if dp is None:
            try:
                mt5.initialize()
                dp = _mt5_data_dir()
            except Exception:
                dp = None
        if dp is None and EXTRA_IND_ROOTS:
            dp = _norm_ind_root(EXTRA_IND_ROOTS[0])
            if dp and dp.name.lower() == "indicators":
                dp = dp.parent.parent
        if dp is None:
            return {"ok": False, "error": "تعذر تحديد مجلد بيانات MT5 — افتح منصة MT5 واتصل بها أولاً"}

        custom_dir = Path(dp) / "MQL5" / "Indicators" / "SMC_Custom"
        custom_dir.mkdir(parents=True, exist_ok=True)
        dest_file = custom_dir / f"{stem}{ext}"
        try:
            dest_file.write_bytes(raw_bytes)
        except Exception as e:
            return {"ok": False, "error": f"تعذر حفظ المؤشر في MT5: {e}"}

        compile_note = ""
        if ext == ".mq5":
            ok_c, err_c = _compile_mq5_file(dest_file, timeout=14)
            if ok_c:
                compile_note = " (تمت ترجمته إلى .ex5)"
            else:
                compile_note = f" (⚠ ملاحظة ترجمة: {err_c[:80]})" if err_c else ""

        found = discover_mt5_indicators()
        rel_target = f"smc_custom\\{stem}".lower()
        meta = next((x for x in found if x.get("mt5_path", "").lower() == rel_target), None)
        if meta is None:
            meta = next((x for x in found if Path(x.get("mt5_path", "")).stem.lower() == stem.lower()), None)

        def apply_on_ui():
            self.available_indicators = found
            self._populate_ind_picker()
            if meta is not None:
                cur = [dict(x) for x in self.active_indicators]
                existing = next((x for x in cur if x["id"] == meta["id"]), None)
                if existing:
                    existing["visible"] = True
                else:
                    mm = _MQ5_META.get(meta["id"]) or {}
                    color = None
                    for k in sorted((mm.get("colors") or {})):
                        if "HISTOGRAM" not in str((mm.get("types") or {}).get(k, "")):
                            color = mm["colors"][k]
                            break
                    if not color:
                        color = (mm.get("colors") or {}).get(1) or INDICATOR_PALETTE[len(cur) % len(INDICATOR_PALETTE)]
                    cur.append({
                        "id": meta["id"],
                        "name": meta["name"],
                        "mt5_path": meta.get("mt5_path", ""),
                        "category": meta.get("category", "overlay"),
                        "visible": True,
                        "color": color,
                    })
                self.set_active_indicators(cur, sync_remote=True)
                self._kick_custom_data_refresh(20)
                if not self.chart_active and self.mt5_ok:
                    self.start_live_chart(switch_tab=False, force_remote=True)
            if hasattr(self, "bridge"):
                self.bridge.tick(force=True)
            info_ar(f"📂 تم نقل وتشغيل المؤشر {stem}{ext} في MT5 وإضافته للرسم البياني{compile_note}")

        self.ui(apply_on_ui)
        return {"ok": True, "msg": f"✅ تم نقل وتشغيل المؤشر {stem}{ext} في MT5 وعرضه بالرسم البياني{compile_note}"}

    def _update_ind_hint(self):
        if not hasattr(self, "lbl_ind_hint"):
            return
        waiting = [x for x in (self.chart_indicators_data or []) if x.get("visible", True) and x.get("mt5_only")]
        if waiting:
            names = "، ".join(str(x.get("name", ""))[:24] for x in waiting[:3])
            svc = bridge_service_status()
            if svc["state"] != "ok":
                txt = f"⏳ بانتظار بيانات المؤشر: {names} — {svc['msg']}"
            else:
                st = read_ind_status()
                rec = st.get(waiting[0].get("id", ""))
                kind = rec[0] if rec else ""
                if kind == "badhandle":
                    txt = (f"❌ تعذّر تحميل المؤشر {names} داخل MT5 (iCustom خطأ {rec[1]}) — غالباً غير مترجم أو مساره غير صحيح: "
                           "افتحه في MetaEditor واضغط F7 ثم اضغط «🔄 جلب مؤشرات المنصة»")
                elif kind == "nobuf":
                    txt = f"ℹ️ المؤشر {names} لا يصدّر خطوطاً (يرسم بكائنات/أشكال) — تم تفعيل «🪞 مرآة MT5» ليظهر كما في المنصة"
                    for x in waiting:
                        xid = x.get("id", "")
                        if xid not in self._auto_mirror_ids:
                            self._auto_mirror_ids.add(xid)
                            if not self.mirror_enabled:
                                self.after(50, lambda: self._set_mirror(True, auto=True))
                elif kind == "ok":
                    txt = f"ℹ️ المؤشر {names} يعمل لكن لا قيم له في آخر 1000 شمعة (قد يرسم بكائنات) — جرّب «🪞 مرآة MT5»"
                else:
                    txt = f"⏳ جارٍ جلب بيانات المؤشر {names} من MT5 ..."
            self.lbl_ind_hint.config(text=txt)
        else:
            self.lbl_ind_hint.config(text=getattr(self, "_disc_msg", ""))

    def _kick_custom_data_refresh(self, tries=40):
        self._ind_wait_tries = tries
        if not self._ind_tick_scheduled:
            self._ind_tick_scheduled = True
            self.after(1000, self._custom_data_tick)

    def _custom_data_tick(self):
        self._ind_tick_scheduled = False
        if self._ind_wait_tries <= 0 or not self.chart_candles:
            return
        self._ind_wait_tries -= 1
        sym = self.v["symbol"].get().strip() or SYMBOL
        try:
            inds = compute_chart_indicators(self.chart_candles, self.active_indicators, self.chart_digits, sym, self.chart_tf)
        except Exception:
            inds = getattr(self, "_base_inds", [])
        self.chart_indicators_data = self._merged_inds(inds)
        self._update_ind_hint()
        self._request_draw()
        if any(x.get("mt5_only") and x.get("visible", True) for x in inds):
            self._ind_tick_scheduled = True
            self.after(1500, self._custom_data_tick)
        else:
            self._ind_wait_tries = 0

    def refresh_mt5_indicators(self, quiet=False):
        def work():
            try:
                found = discover_mt5_indicators()
                def apply():
                    self.available_indicators = found
                    self._populate_ind_picker()
                    self._resync_bridge(bump=True)
                    if hasattr(self, "bridge"):
                        self.bridge.tick(force=True)
                    d = _LAST_DISCOVERY
                    if d["custom"] > 0:
                        self._disc_msg = ""
                    elif not d["roots"]:
                        self._disc_msg = "⚠ تعذر تحديد مجلد بيانات MT5 — اتصل بالمنصة أولاً أو اضغط «📁 مجلد المؤشرات» واختر مجلد المنصة"
                    else:
                        self._disc_msg = "⚠ لم أجد مؤشرات مخصصة في: " + " ؛ ".join(d["roots"]) + (
                            " — لكن وجدت مؤشرات في: " + " ؛ ".join(d["others"]) + " (اضغط «📁 مجلد المؤشرات» لاختيار المنصة الصحيحة)"
                            if d["others"] else " — تأكد أنك حفظتها داخل MQL5\\Indicators ثم اضغط جلب")
                    self._update_ind_hint()
                    if not quiet:
                        self.lbl_status.config(text=f"📊 تم جلب {len(found)} مؤشر ({d['custom']} مخصص{'، منها ' + str(d.get('imported', 0)) + ' نُسخت من Experts/منصات أخرى' if d.get('imported') else ''}) من {'; '.join(d['roots']) or '—'}")
                        info_ar(f"📊 تم جلب {len(found)} مؤشر من منصة MT5")
                self.ui(apply)
            except Exception as e:
                if not quiet:
                    self.ui(lambda err=str(e): self.lbl_status.config(text=f"❌ تعذر جلب المؤشرات: {err}"))

        threading.Thread(target=work, daemon=True).start()

    def _render_indicator_chips(self):
        if not hasattr(self, "ind_chips_frame"):
            return
        for child in self.ind_chips_frame.winfo_children():
            child.destroy()
        if not self.active_indicators:
            tk.Label(
                self.ind_chips_frame,
                text="لا توجد مؤشرات مضافة",
                bg="#0f172a", fg="#64748b", font=("Segoe UI", 8)
            ).pack(side="left", padx=4)
            return
        for ind in self.active_indicators:
            vis = bool(ind.get("visible", True))
            col = ind.get("color", "#F59E0B")
            chip = tk.Frame(self.ind_chips_frame, bg=("#1e293b" if vis else "#111827"), padx=5, pady=2)
            chip.pack(side="left", padx=2, pady=1)
            tk.Label(chip, text="●", bg=chip["bg"], fg=(col if vis else "#475569"), font=("Segoe UI", 9, "bold")).pack(side="left")
            tk.Label(
                chip, text=ind.get("name", ind.get("id", ""))[:20],
                bg=chip["bg"], fg=("#f8fafc" if vis else "#64748b"), font=("Segoe UI", 8, "bold")
            ).pack(side="left", padx=(2, 4))
            ind_id = ind["id"]
            tk.Button(
                chip, text=("👁" if vis else "🚫"), bg="#334155", fg="#f8fafc",
                relief="flat", padx=4, pady=0, font=("Segoe UI", 8),
                command=lambda iid=ind_id: self.toggle_chart_indicator(iid)
            ).pack(side="left", padx=1)
            tk.Button(
                chip, text="✖", bg="#7f1d1d", fg="#fecaca",
                relief="flat", padx=4, pady=0, font=("Segoe UI", 8),
                command=lambda iid=ind_id: self.remove_chart_indicator(iid)
            ).pack(side="left", padx=(1, 0))

    def add_chart_indicator(self):
        picked = self.ind_pick_var.get().strip()
        if not picked:
            return
        meta = next((x for x in self.available_indicators if x["name"] == picked), None)
        if not meta:
            return
        self._compile_custom_if_needed(meta)
        cur = [dict(x) for x in self.active_indicators]
        existing = next((x for x in cur if x["id"] == meta["id"]), None)
        if existing:
            existing["visible"] = True
        else:
            color = INDICATOR_PALETTE[len(cur) % len(INDICATOR_PALETTE)]
            cur.append({
                "id": meta["id"],
                "name": meta["name"],
                "mt5_path": meta.get("mt5_path", ""),
                "category": meta.get("category", "overlay"),
                "visible": True,
                "color": color,
            })
        self.set_active_indicators(cur, sync_remote=True)

    def toggle_chart_indicator(self, ind_id):
        cur = [dict(x) for x in self.active_indicators]
        for x in cur:
            if x.get("id") == ind_id:
                x["visible"] = not bool(x.get("visible", True))
        self.set_active_indicators(cur, sync_remote=True)

    def remove_chart_indicator(self, ind_id):
        cur = [dict(x) for x in self.active_indicators if x.get("id") != ind_id]
        self.set_active_indicators(cur, sync_remote=True)

    def set_active_indicators(self, inds, sync_remote=True):
        cleaned = []
        seen = set()
        for idx, item in enumerate(inds or []):
            if not isinstance(item, dict):
                continue
            iid = str(item.get("id") or "").strip()
            if not iid or iid in seen:
                continue
            seen.add(iid)
            meta = next((m for m in self.available_indicators if m["id"] == iid), None)
            if (not sync_remote) and meta and bool(item.get("visible", True)):
                self._compile_custom_if_needed(meta)
            cleaned.append({
                "id": iid,
                "name": str(item.get("name") or (meta["name"] if meta else iid))[:64],
                "mt5_path": str(item.get("mt5_path") or (meta.get("mt5_path", "") if meta else ""))[:120],
                "category": str(item.get("category") or (meta.get("category", "overlay") if meta else "overlay")),
                "visible": bool(item.get("visible", True)),
                "color": str(item.get("color") or INDICATOR_PALETTE[idx % len(INDICATOR_PALETTE)]),
            })
        self.active_indicators = cleaned
        self._render_indicator_chips()
        sym = self.v["symbol"].get().strip() or SYMBOL
        tf_name = self.chart_tf if self.chart_tf in TF_MAP else "M15"
        threading.Thread(
            target=sync_mt5_indicator_bridge,
            args=(sym, tf_name, list(cleaned)),
            daemon=True,
        ).start()
        if self.chart_candles:
            self.chart_indicators_data = self._merged_inds(
                compute_chart_indicators(self.chart_candles, cleaned, self.chart_digits, sym, tf_name))
        else:
            self.chart_indicators_data = self._merged_inds([])
        self._update_ind_hint()
        if any(x.get("mt5_only") and x.get("visible", True) for x in self.chart_indicators_data):
            self._kick_custom_data_refresh()
        self._draw_chart()
        if self.chart_active:
            self.chart_push_remote_ev.set()
            self.chart_wake_ev.set()
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

    def _update_chart_tf_buttons(self):
        if not hasattr(self, "chart_tf_btns"):
            return
        for tf_name, btn in self.chart_tf_btns.items():
            active = (tf_name == self.chart_tf)
            btn.config(
                bg=("#0284c7" if active else "#1e293b"),
                fg=("#ffffff" if active else "#cbd5e1"),
            )
        if hasattr(self, "btn_chart_start"):
            self.btn_chart_start.config(state=("disabled" if self.chart_active else "normal"))
            self.btn_chart_stop.config(state=("normal" if self.chart_active else "disabled"))
            if self.chart_active:
                sym = self.v["symbol"].get().strip() or SYMBOL
                self.lbl_chart_state.config(
                    text=f"🟢 مباشر • {sym} • {self.chart_tf}", fg="#34d399"
                )
            else:
                self.lbl_chart_state.config(text="⏹ متوقف (توفير الاستهلاك)", fg="#94a3b8")

    def start_live_chart(self, tf=None, switch_tab=False, force_remote=True):
        if tf and tf in TF_MAP:
            self.chart_tf = tf
        self.chart_active = True
        self._chart_home_view()
        if force_remote:
            self.chart_push_remote_ev.set()
        self.chart_wake_ev.set()
        self._update_chart_tf_buttons()
        if switch_tab and hasattr(self, "chart_tab"):
            self.nb.select(self.chart_tab)
        self.lbl_status.config(text=f"📈 تم تشغيل الرسم البياني المباشر ({self.chart_tf})")
        info_ar(f"📈 بدء عرض الرسم البياني المباشر ({self.v['symbol'].get().strip() or SYMBOL} / {self.chart_tf})")

    def stop_live_chart(self):
        self.chart_active = False
        self.chart_wake_ev.set()
        self._update_chart_tf_buttons()
        self.lbl_status.config(text="⏹ تم إيقاف الرسم البياني وتوفير الاستهلاك")
        info_ar("⏹ تم إيقاف نقل وعرض الرسم البياني")

    def set_chart_timeframe(self, tf, force_remote=True):
        if tf not in TF_MAP:
            return
        self.chart_tf = tf
        self._chart_home_view()
        self._update_chart_tf_buttons()
        if self.chart_active:
            if force_remote:
                self.chart_push_remote_ev.set()
            self.chart_wake_ev.set()
        else:
            self.start_live_chart(tf=tf, switch_tab=False, force_remote=force_remote)

    def refresh_live_chart_once(self):
        self.chart_push_remote_ev.set()
        if not self.chart_active:
            self.start_live_chart(switch_tab=False, force_remote=True)
        else:
            self.chart_wake_ev.set()

    # ---------- View control (free pan / zoom / price scale) ----------
    def _chart_home_view(self):
        self.chart_view_offset = -float(CHART_RIGHT_MARGIN_BARS)
        self.chart_price_auto = True
        self._update_auto_btn()

    def _update_auto_btn(self):
        if hasattr(self, "btn_auto_scale"):
            if self.chart_price_auto:
                self.btn_auto_scale.config(text="⇕ تلقائي", bg="#0284c7")
            else:
                self.btn_auto_scale.config(text="⇕ يدوي", bg="#b45309")

    def _set_manual_price(self, center, span):
        self.chart_price_auto = False
        self.chart_pcenter = float(center)
        self.chart_pspan = float(span)
        self._update_auto_btn()

    def _clamp_span(self, span):
        min_span = (10.0 ** (-int(self.chart_digits))) * 6.0
        return max(min_span, min(float(span), 1e9))

    def _clamp_view_offset(self, off, plot_w=None):
        total = len(self.chart_candles)
        if total <= 0:
            return 0.0
        if plot_w is None:
            g = self.chart_geom
            plot_w = g["plot_w"] if g else 600
        step = max(1.5, float(self.chart_candle_w))
        vis = max(4.0, plot_w / step)
        return max(-(vis - 3.0), min(float(total - 3), float(off)))

    def _request_draw(self):
        if self._chart_draw_pending:
            return
        self._chart_draw_pending = True
        self.after(16, self._flush_draw)

    def _flush_draw(self):
        self._chart_draw_pending = False
        self._draw_chart()

    def _chart_zone(self, x, y):
        g = self.chart_geom
        if g and x > g["plot_right"] and g["pad_t"] <= y <= g["pad_t"] + g["main_h"]:
            return "axis"
        return "plot"

    def _cur_price_view(self):
        g = self.chart_geom
        if not self.chart_price_auto:
            return self.chart_pcenter, self.chart_pspan
        if g:
            return (g["p_min"] + g["p_max"]) / 2.0, g["p_max"] - g["p_min"]
        return 0.0, 0.0

    def _chart_toggle_auto(self):
        if self.chart_price_auto:
            c, s = self._cur_price_view()
            if s > 0:
                self._set_manual_price(c, s)
        else:
            self.chart_price_auto = True
        self._update_auto_btn()
        self._request_draw()

    def _chart_zoom(self, factor, anchor_x=None):
        old = max(1.5, float(self.chart_candle_w))
        new = max(2.0, min(60.0, old * factor))
        g = self.chart_geom
        total = len(self.chart_candles)
        if g and total:
            plot_right = g["plot_right"]
            ax = plot_right if anchor_x is None else min(max(anchor_x, g["pad_l"]), plot_right)
            right_pos = total - self.chart_view_offset
            pos = right_pos - (plot_right - ax) / old
            self.chart_candle_w = new
            right_pos2 = pos + (plot_right - ax) / new
            self.chart_view_offset = self._clamp_view_offset(total - right_pos2)
        else:
            self.chart_candle_w = new
        self._request_draw()

    def _chart_reset_view(self):
        self.chart_candle_w = 10.0
        self._chart_home_view()
        self._request_draw()

    def _on_chart_press(self, event):
        if not self.chart_candles:
            return
        zone = self._chart_zone(event.x, event.y)
        c, s = self._cur_price_view()
        self.chart_drag = {"zone": zone, "x0": event.x, "y0": event.y,
                           "off0": float(self.chart_view_offset), "center0": c, "span0": s}
        if zone == "axis" and s > 0:
            self._set_manual_price(c, s)
            self.chart_canvas.config(cursor="sb_v_double_arrow")

    def _on_chart_drag(self, event):
        d = self.chart_drag
        if not d or not self.chart_candles:
            return
        dx = event.x - d["x0"]
        dy = event.y - d["y0"]
        if d["zone"] == "axis":
            if d["span0"] > 0:
                self._set_manual_price(d["center0"], self._clamp_span(d["span0"] * math.exp(dy * 0.006)))
        else:
            step = max(1.5, float(self.chart_candle_w))
            self.chart_view_offset = self._clamp_view_offset(d["off0"] + dx / step)
            if d["span0"] > 0 and (abs(dy) >= 3 or not self.chart_price_auto):
                main_h = max(1.0, float((self.chart_geom or {}).get("main_h", 300)))
                self._set_manual_price(d["center0"] + dy * (d["span0"] / main_h), d["span0"])
        self.chart_crosshair = (event.x, event.y)
        self._request_draw()

    def _on_chart_release(self, event):
        self.chart_drag = None
        self._on_chart_motion(event)

    def _on_chart_double(self, event):
        if self._chart_zone(event.x, event.y) == "axis":
            self.chart_price_auto = True
            self._update_auto_btn()
            self._request_draw()

    def _on_chart_motion(self, event):
        self.chart_crosshair = (event.x, event.y)
        cur = "sb_v_double_arrow" if self._chart_zone(event.x, event.y) == "axis" else "crosshair"
        try:
            if str(self.chart_canvas.cget("cursor")) != cur:
                self.chart_canvas.config(cursor=cur)
        except Exception:
            pass
        self._request_draw()

    def _on_chart_leave(self, event):
        self.chart_crosshair = None
        self._request_draw()

    def _on_chart_wheel(self, event):
        up = getattr(event, "delta", 0) > 0 or getattr(event, "num", 0) == 4
        if self._chart_zone(event.x, event.y) == "axis":
            c, s = self._cur_price_view()
            if s > 0:
                self._set_manual_price(c, self._clamp_span(s * (0.85 if up else 1 / 0.85)))
                self._request_draw()
        else:
            self._chart_zoom(1.18 if up else 0.85, anchor_x=event.x)

    def _chart_worker_loop(self):
        last_mt5_ind_sig = None
        while not self.chart_stop_ev.is_set():
            if not self.chart_active:
                self.chart_wake_ev.wait(0.8)
                self.chart_wake_ev.clear()
                continue
            self.chart_wake_ev.clear()
            sym = (self.v["symbol"].get().strip() or SYMBOL)
            tf_name = self.chart_tf if self.chart_tf in TF_MAP else "M15"
            active_inds = [dict(x) for x in self.active_indicators]
            ind_sig = (sym, tf_name, json.dumps(active_inds, sort_keys=True, ensure_ascii=False))
            if ind_sig != last_mt5_ind_sig:
                last_mt5_ind_sig = ind_sig
                sync_mt5_indicator_bridge(sym, tf_name, active_inds)

            acquired = self.mt5_lock.acquire(timeout=0.35)
            if acquired:
                try:
                    if not self.mt5_ok:
                        mt5.initialize()
                    mt5.symbol_select(sym, True)
                    rates = mt5.copy_rates_from_pos(sym, TF_MAP[tf_name], 0, CHART_FETCH_BARS)
                    info = mt5.symbol_info(sym)
                    digits = int(getattr(info, "digits", 2) or 2) if info else (2 if ("XAU" in sym.upper() or "JPY" in sym.upper()) else 5)
                    tick = mt5.symbol_info_tick(sym)
                    bid = float(tick.bid) if tick else 0.0
                    ask = float(tick.ask) if tick else 0.0
                    if rates is not None and len(rates) > 0:
                        candles = [
                            [
                                int(r["time"]),
                                round(float(r["open"]), digits),
                                round(float(r["high"]), digits),
                                round(float(r["low"]), digits),
                                round(float(r["close"]), digits),
                                int(r["tick_volume"]),
                            ]
                            for r in rates
                        ]
                        if bid <= 0:
                            bid = float(candles[-1][4])
                        if ask <= 0:
                            ask = bid
                        ind_series = compute_chart_indicators(candles, active_inds, digits, sym, tf_name)
                        mir = None
                        mir_entries = []
                        mir_objs_out = []
                        if self.mirror_enabled:
                            try:
                                mir = read_mt5_mirror(sym, tf_name, [x[0] for x in candles], len(candles))
                            except Exception as e:
                                logger.error("mirror read: %s", e)
                        now_str = datetime.now(SAUDI_TZ).strftime("%H:%M:%S")
                        now_ts = time.time()
                        tf_sec = _TF_SECONDS.get(tf_name, 900)
                        tick_t = int(getattr(tick, "time", 0) or 0) if tick else 0
                        srv_off = int(round((tick_t - now_ts) / 900.0) * 900) if tick_t > 0 else 0
                        candle_close_ts = int(candles[-1][0]) + tf_sec - srv_off
                        force_push = self.chart_push_remote_ev.is_set()
                        need_remote = force_push or (now_ts - self.chart_last_push >= CHART_REMOTE_INTERVAL) or (not self.chart_json)
                        payload_json = self.chart_json
                        if need_remote:
                            self.chart_push_remote_ev.clear()
                            self.chart_last_push = now_ts
                            if self.mirror_enabled and self.mirror_show and mir and mir.get("state") == "ok":
                                try:
                                    lo_all = min(c[3] for c in candles)
                                    hi_all = max(c[2] for c in candles)
                                    mir_entries, _ = build_mirror_entries(mir, copy.deepcopy(self.mirror_cfg), lo_all, hi_all)
                                except Exception:
                                    mir_entries = []
                                if self.mirror_obj_show and mir.get("objs"):
                                    ot = dict(self.mirror_obj_types)
                                    for o in mir["objs"]:
                                        tag = o.get("tag", "")
                                        grp = "A" if tag in ("AU", "AD", "A") else tag
                                        if not ot.get(grp, True) or not o.get("color"):
                                            continue
                                        mir_objs_out.append({
                                            "tag": tag,
                                            "name": str(o.get("name", ""))[:40],
                                            "t1": int(o.get("t1", 0)),
                                            "p1": float(o.get("p1", 0.0)),
                                            "t2": int(o.get("t2", 0)),
                                            "p2": float(o.get("p2", 0.0)),
                                            "color": str(o.get("color", "")),
                                            "width": int(o.get("width", 1) or 1),
                                            "style": int(o.get("style", 0) or 0),
                                            "ray": bool(o.get("ray", False)),
                                            "fill": bool(o.get("fill", False)),
                                            "text": str(o.get("text", ""))[:60],
                                        })
                                        if len(mir_objs_out) >= 250:
                                            break
                            all_remote_inds = list(ind_series) + list(mir_entries)
                            payload_json = json.dumps({
                                "symbol": sym,
                                "tf": tf_name,
                                "digits": digits,
                                "bid": round(bid, digits),
                                "ask": round(ask, digits),
                                "updated": now_str,
                                "candle_close_ts": candle_close_ts,
                                "candles": candles[-180:],
                                "indicators": _trim_indicator_payload(all_remote_inds, 180),
                                "mirror_objs": mir_objs_out,
                            }, ensure_ascii=False, separators=(",", ":"))

                        def apply_chart(c=candles, d=digits, b=bid, a=ask, u=now_str, cts=candle_close_ts, pj=payload_json, tf_u=tf_name, s_u=sym, nr=need_remote, inds=ind_series, mir=mir):
                            if not self.chart_active:
                                return
                            self.mt5_ok = True
                            old_c = self.chart_candles
                            if old_c and c and self.chart_view_offset > 0 and c[-1][0] > old_c[-1][0]:
                                self.chart_view_offset += sum(1 for x in c[-5:] if x[0] > old_c[-1][0])
                            self.chart_candles = c
                            self.chart_digits = d
                            self.chart_bid = b
                            self.chart_ask = a
                            self.chart_updated = u
                            self.chart_close_ts = cts
                            self._mirror_ingest(mir)
                            self.chart_indicators_data = self._merged_inds(inds)
                            if nr:
                                self.chart_json = pj
                            self.lbl_price.config(text=f"{s_u}: {b:.{d}f} / {a:.{d}f}")
                            self._update_chart_tf_buttons()
                            self._update_ind_hint()
                            self._request_draw()

                        self.ui(apply_chart)
                except Exception as e:
                    logger.error("chart worker: %s", e)
                finally:
                    self.mt5_lock.release()
            self.chart_wake_ev.wait(3.0)

    def _draw_chart(self):
        if not hasattr(self, "chart_canvas"):
            return
        cv = self.chart_canvas
        w = max(1, cv.winfo_width())
        h = max(1, cv.winfo_height())
        cv.delete("all")
        BG = "#0b1220"

        candles = self.chart_candles
        if not candles:
            self.chart_geom = None
            cv.create_text(
                w / 2, h / 2,
                text="اضغط '📈 عرض الرسم البياني' لجلب وعرض الشموع المباشرة من MT5",
                fill="#64748b", font=("Segoe UI", 12, "bold")
            )
            return

        vis_inds = [x for x in (self.chart_indicators_data or []) if x.get("visible", True)]
        overlay_inds = [x for x in vis_inds if x.get("category") != "sub"]
        sub_inds = [x for x in vis_inds if x.get("category") == "sub" and _ind_has_data(x)]

        pad_l, pad_t, pad_r, pad_b = 14, 16, 78, 28
        plot_right = w - pad_r
        plot_w = max(40, plot_right - pad_l)
        total_plot_h = max(60, h - pad_t - pad_b)
        if sub_inds:
            main_h = max(40, int(total_plot_h * 0.70))
            sub_gap = 12
            sub_top = pad_t + main_h + sub_gap
            sub_h = max(36, total_plot_h - main_h - sub_gap)
        else:
            main_h = total_plot_h
            sub_top = 0
            sub_h = 0

        step = max(1.5, float(self.chart_candle_w))
        total = len(candles)
        off = self._clamp_view_offset(self.chart_view_offset, plot_w)
        self.chart_view_offset = off
        right_pos = total - off
        left_pos = right_pos - plot_w / step
        start_idx = max(0, int(math.floor(left_pos)))
        end_idx = min(total, int(math.ceil(right_pos)))
        if end_idx <= start_idx:
            start_idx, end_idx = max(0, total - 1), total
        vis = candles[start_idx:end_idx]

        def x_of(j):
            return plot_right - (right_pos - (j + 0.5)) * step

        hi_c = max(c[2] for c in vis)
        lo_c = min(c[3] for c in vis)
        if self.chart_price_auto:
            hi, lo = hi_c, lo_c
            if self.chart_bid > 0 and end_idx == total:
                hi = max(hi, self.chart_bid)
                lo = min(lo, self.chart_bid)
            for ind in overlay_inds:
                for series in ([ind.get("values") or []] + [el.get("values") or [] for el in (ind.get("extraLines") or [])]):
                    slen = len(series)
                    for i in range(len(vis)):
                        s_idx = (start_idx + i) - (total - slen)
                        if 0 <= s_idx < slen and series[s_idx] is not None:
                            val = float(series[s_idx])
                            if val > 0 and 0.5 * lo_c <= val <= 1.5 * hi_c:
                                hi = max(hi, val)
                                lo = min(lo, val)
            rng = hi - lo
            if rng <= 0:
                rng = max(abs(hi) * 0.001, 0.01)
            pad_p = rng * 0.08
            p_max = hi + pad_p
            p_min = lo - pad_p
        else:
            span = max(self.chart_pspan, 1e-9)
            p_max = self.chart_pcenter + span / 2.0
            p_min = self.chart_pcenter - span / 2.0
        p_rng = max(1e-9, p_max - p_min)

        def y_of(price):
            return max(-4000.0, min(h + 4000.0, pad_t + (p_max - price) / p_rng * main_h))

        digits = self.chart_digits
        self.chart_geom = {"w": w, "h": h, "pad_l": pad_l, "pad_t": pad_t, "pad_r": pad_r, "pad_b": pad_b,
                           "main_h": main_h, "p_min": p_min, "p_max": p_max,
                           "plot_right": plot_right, "plot_w": plot_w}

        # Grid (background)
        for i in range(6):
            yy = pad_t + (i / 5.0) * main_h
            cv.create_line(pad_l, yy, plot_right, yy, fill="#1e293b", dash=(2, 4))
        k_lbl = max(1, int(round(95.0 / step)))
        label_pts = []
        for j in range(start_idx, end_idx):
            if j % k_lbl == 0:
                cx = x_of(j)
                if pad_l + 12 <= cx <= plot_right - 12:
                    cv.create_line(cx, pad_t, cx, h - pad_b, fill="#141e33")
                    label_pts.append((cx, candles[j][0]))

        # Candles
        body_w = max(1.5, step * 0.66)
        for i, c in enumerate(vis):
            cx = x_of(start_idx + i)
            if cx < pad_l - step:
                continue
            if cx > plot_right + step:
                break
            ts_sec, op, ch, cl, cc, vol = c
            y_hi, y_lo, y_op, y_cl = y_of(ch), y_of(cl), y_of(op), y_of(cc)
            col = "#10b981" if cc >= op else "#ef4444"
            cv.create_line(cx, y_hi, cx, y_lo, fill=col, width=1)
            top_y, bot_y = min(y_op, y_cl), max(y_op, y_cl)
            if bot_y - top_y < 1.5:
                bot_y = top_y + 1.5
            cv.create_rectangle(cx - body_w / 2.0, top_y, cx + body_w / 2.0, bot_y, fill=col, outline=col)

        def draw_series(series, lcol, wd, style, yfn, x_min, x_max):
            slen = len(series)
            if not slen:
                return
            off_s = total - slen
            pts = []
            for i in range(len(vis)):
                j = start_idx + i
                cx = x_of(j)
                if cx < x_min:
                    continue
                if cx > x_max:
                    break
                si = j - off_s
                v = series[si] if 0 <= si < slen else None
                if v is None:
                    if style != "section":
                        if len(pts) >= 4:
                            cv.create_line(*pts, fill=lcol, width=wd)
                        pts = []
                    continue
                yy = yfn(float(v))
                if style == "dots":
                    cv.create_oval(cx - 2, yy - 2, cx + 2, yy + 2, fill=lcol, outline=lcol)
                else:
                    pts.extend((cx, yy))
            if style != "dots" and len(pts) >= 4:
                cv.create_line(*pts, fill=lcol, width=wd)

        # Overlay indicators
        for ind in overlay_inds:
            base_col = ind.get("color", "#F59E0B")
            style = ind.get("style", "line")
            bw = float(ind.get("width") or 1.6)
            draw_series(ind.get("values") or [], base_col, bw, style, y_of, pad_l - step, plot_right + step)
            for el in (ind.get("extraLines") or []):
                draw_series(el.get("values") or [], el.get("color") or base_col, float(el.get("width") or bw),
                            el.get("style") or style, y_of, pad_l - step, plot_right + step)

        # MT5 chart objects (mirror)
        try:
            self._draw_mirror_objects(cv, candles, x_of, y_of, step, pad_l, plot_right)
        except Exception as e:
            logger.error("mirror objects draw: %s", e)

        # Masks (clip everything that overflowed the plot area)
        cv.create_rectangle(0, 0, w, pad_t, fill=BG, outline="")
        cv.create_rectangle(0, 0, pad_l, h, fill=BG, outline="")
        cv.create_rectangle(plot_right, 0, w, h, fill=BG, outline="")
        cv.create_rectangle(0, pad_t + main_h, w, h, fill=BG, outline="")

        # Sub-window indicators
        if sub_inds and sub_h > 20:
            cv.create_rectangle(pad_l, sub_top, plot_right, sub_top + sub_h, fill="#080e1a", outline="#1e293b")
            for idx_s, sind in enumerate(sub_inds):
                scol = sind.get("color", "#38BDF8")
                s_vals = sind.get("values") or []
                hist = sind.get("histogram") or []
                extras = sind.get("extraLines") or []
                all_v = []
                for arr in ([s_vals, hist] + [e.get("values") or [] for e in extras]):
                    alen = len(arr)
                    for i in range(len(vis)):
                        si = (start_idx + i) - (total - alen)
                        if 0 <= si < alen and arr[si] is not None:
                            all_v.append(float(arr[si]))
                s_min = float(sind["min"]) if sind.get("min") is not None else (min(all_v) if all_v else 0.0)
                s_max = float(sind["max"]) if sind.get("max") is not None else (max(all_v) if all_v else 100.0)
                if s_max <= s_min:
                    s_max = s_min + 1.0
                s_rng = s_max - s_min

                def sy_of(v, sm=s_max, sr=s_rng):
                    yy = sub_top + 4 + (sm - v) / sr * max(10, sub_h - 8)
                    return max(sub_top, min(sub_top + sub_h, yy))

                if idx_s == 0:
                    for lvl in (sind.get("levels") or []):
                        if s_min <= lvl <= s_max:
                            ly = sy_of(float(lvl))
                            cv.create_line(pad_l, ly, plot_right, ly, fill="#334155", dash=(3, 3))
                            cv.create_text(plot_right + 6, ly, text=f"{lvl:g}", fill="#64748b", font=("Consolas", 7), anchor="w")
                    cv.create_text(plot_right + 6, sub_top + 8, text=f"{s_max:.1f}", fill="#64748b", font=("Consolas", 7), anchor="w")
                    cv.create_text(plot_right + 6, sub_top + sub_h - 6, text=f"{s_min:.1f}", fill="#64748b", font=("Consolas", 7), anchor="w")

                if hist:
                    hlen = len(hist)
                    zero_y = sy_of(max(s_min, min(s_max, 0.0)))
                    for i in range(len(vis)):
                        cx = x_of(start_idx + i)
                        if cx < pad_l + 1:
                            continue
                        if cx > plot_right - 1:
                            break
                        si = (start_idx + i) - (total - hlen)
                        if 0 <= si < hlen and hist[si] is not None:
                            hv = float(hist[si])
                            hy = sy_of(hv)
                            hcol = "#10b981" if hv >= 0 else "#ef4444"
                            cv.create_rectangle(cx - body_w * 0.35, min(hy, zero_y), cx + body_w * 0.35, max(hy, zero_y), fill=hcol, outline="")

                sw = float(sind.get("width") or 1.4)
                draw_series(s_vals, scol, sw, sind.get("style", "line"), sy_of, pad_l + 1, plot_right - 1)
                for e in extras:
                    draw_series(e.get("values") or [], e.get("color") or scol, float(e.get("width") or sw),
                                e.get("style") or "line", sy_of, pad_l + 1, plot_right - 1)

            sub_lbl = "  |  ".join(x.get("name", "") for x in sub_inds)
            cv.create_text(pad_l + 6, sub_top + 9, text=sub_lbl, fill="#94a3b8", font=("Segoe UI", 8, "bold"), anchor="w")

        # Axes
        cv.create_line(plot_right, pad_t, plot_right, h - pad_b, fill="#334155")
        cv.create_line(pad_l, pad_t + main_h, plot_right, pad_t + main_h, fill="#334155")
        if sub_inds:
            cv.create_line(pad_l, h - pad_b, plot_right, h - pad_b, fill="#334155")
        mx, my = self.chart_crosshair if self.chart_crosshair is not None else (-1, -1)
        if self.chart_crosshair is not None and self._chart_zone(mx, my) == "axis":
            cv.create_rectangle(plot_right + 1, pad_t, w, pad_t + main_h, fill="#0f1a2e", outline="")
        for i in range(6):
            frac = i / 5.0
            cv.create_text(plot_right + 6, pad_t + frac * main_h, text=f"{p_max - frac * p_rng:.{digits}f}",
                           fill="#94a3b8", font=("Consolas", 8), anchor="w")
        for cx, ts_sec in label_pts:
            cv.create_text(cx, h - pad_b + 12, text=datetime.fromtimestamp(ts_sec, tz=SAUDI_TZ).strftime(
                "%m-%d" if self.chart_tf in ("H4", "D1") else "%H:%M"), fill="#94a3b8", font=("Consolas", 8))

        # Overlay legend
        if vis_inds:
            lx, ly = pad_l + 6, pad_t + 6
            for ind in vis_inds[:6]:
                if ind.get("category") == "sub":
                    continue
                mark = " ⏳" if ind.get("mt5_only") else ""
                cv.create_text(lx, ly, text=f"● {ind.get('name', ind.get('id', ''))}{mark}", fill=ind.get("color", "#F59E0B"),
                               font=("Segoe UI", 8, "bold"), anchor="w")
                ly += 14

        # Live bid line + Candle close countdown
        cd_txt = _format_candle_countdown(getattr(self, "chart_close_ts", 0), self.chart_tf)
        if self.chart_bid > 0 and p_min <= self.chart_bid <= p_max:
            yb = y_of(self.chart_bid)
            cv.create_line(pad_l, yb, plot_right, yb, fill="#38bdf8", dash=(4, 3), width=1)
            cv.create_rectangle(plot_right + 2, yb - 9, w - 2, yb + 9, fill="#0284c7", outline="")
            cv.create_text(plot_right + 6, yb, text=f"{self.chart_bid:.{digits}f}", fill="#ffffff", font=("Consolas", 8, "bold"), anchor="w")
            cy = min(pad_t + main_h - 10, yb + 18)
            cv.create_rectangle(plot_right + 2, cy - 8, w - 2, cy + 8, fill="#0f172a", outline="#0284c7")
            cv.create_text(plot_right + 6, cy, text=f"⏱ {cd_txt}", fill="#38bdf8", font=("Consolas", 8, "bold"), anchor="w")
        else:
            cv.create_rectangle(plot_right + 2, pad_t + 4, w - 2, pad_t + 20, fill="#0f172a", outline="#0284c7")
            cv.create_text(plot_right + 6, pad_t + 12, text=f"⏱ {cd_txt}", fill="#38bdf8", font=("Consolas", 8, "bold"), anchor="w")

        try:
            self._draw_watch_levels(cv, y_of, p_min, p_max, pad_l, plot_right, w, digits)
        except Exception as e:
            logger.error("watch draw: %s", e)

        # Crosshair & HUD
        sel = candles[-1]
        if self.chart_crosshair is not None:
            if pad_l <= mx <= plot_right and pad_t <= my <= h - pad_b:
                j = int(math.floor(right_pos - (plot_right - mx) / step))
                if 0 <= j < total:
                    sel = candles[j]
                    sx = x_of(j)
                    cv.create_line(sx, pad_t, sx, h - pad_b, fill="#475569", dash=(3, 3))
                cv.create_line(pad_l, my, plot_right, my, fill="#475569", dash=(3, 3))
                if my <= pad_t + main_h:
                    hp = p_max - ((my - pad_t) / main_h) * p_rng
                    cv.create_rectangle(plot_right + 2, my - 8, w - 2, my + 8, fill="#334155", outline="")
                    cv.create_text(plot_right + 6, my, text=f"{hp:.{digits}f}", fill="#e2e8f0", font=("Consolas", 8), anchor="w")

        sym = self.v["symbol"].get().strip() or SYMBOL
        t_str = datetime.fromtimestamp(sel[0], tz=SAUDI_TZ).strftime("%Y-%m-%d %H:%M")
        self.lbl_chart_hud.config(
            text=(f"{sym} ({self.chart_tf}) ⏱{cd_txt} | {t_str} | "
                  f"O:{sel[1]:.{digits}f} H:{sel[2]:.{digits}f} L:{sel[3]:.{digits}f} C:{sel[4]:.{digits}f} "
                  f"V:{sel[5]} | Bid:{self.chart_bid:.{digits}f} ({self.chart_updated})")
        )

    # ---------- 🎯 المراقب الذكي للصفقات ----------
    def _build_watch_panel(self, fr):
        bg = "#0f172a"
        self.watch_panel = tk.Frame(fr, bg=bg, padx=8, pady=6)
        self.watch_panel_visible = False
        self.watch_tg = tk.BooleanVar(value=True)
        self.watch_sym = tk.StringVar(value="")
        self.watch_mode = tk.StringVar(value=WATCH_MODES[0])

        top = tk.Frame(self.watch_panel, bg=bg)
        top.pack(fill="x")
        tk.Label(top, text="🎯 المراقب الذكي — يفحص عند إغلاق كل شمعة دقيقة (شروط حرّة بالذكاء الاصطناعي)", bg=bg, fg="#fbbf24",
                 font=("Segoe UI", 10, "bold")).pack(side="left")
        self.lbl_watch_status = tk.Label(top, text=self.watcher.status, bg=bg, fg="#94a3b8", font=("Segoe UI", 9, "bold"))
        self.lbl_watch_status.pack(side="right")

        body = tk.Frame(self.watch_panel, bg=bg)
        body.pack(fill="x", pady=(4, 0))
        left = tk.Frame(body, bg=bg)
        left.pack(side="left", fill="y")
        tk.Label(left, text="الصق تحليلك أو اكتب شروطك بحرية (رفض، كسر، اختراق، تغير اتجاه، تأكيدات، مؤشرات...):", bg=bg, fg="#cbd5e1",
                 font=("Segoe UI", 8), anchor="w").pack(fill="x")
        wt_fr = tk.Frame(left, bg=bg)
        wt_fr.pack(fill="x")
        self.watch_text = tk.Text(wt_fr, width=56, height=8, bg="#111827", fg="#e2e8f0", insertbackground="#e2e8f0",
                                  font=("Segoe UI", 9), wrap="word", relief="flat", undo=True)
        wt_sb = ttk.Scrollbar(wt_fr, command=self.watch_text.yview)
        self.watch_text.config(yscrollcommand=wt_sb.set)
        wt_sb.pack(side="right", fill="y")
        self.watch_text.pack(side="left", fill="x", expand=True)
        prow = tk.Frame(left, bg=bg)
        prow.pack(fill="x", pady=(2, 0))
        tk.Button(prow, text="📋 لصق من الحافظة", bg="#1d4ed8", fg="#ffffff", relief="flat", padx=8, pady=2,
                  font=("Segoe UI", 9, "bold"), command=self.watch_paste_clipboard).pack(side="left", padx=(0, 4))
        tk.Button(prow, text="📄 نسخ النص", bg="#334155", fg="#e2e8f0", relief="flat", padx=8, pady=2,
                  font=("Segoe UI", 9), command=self.watch_copy_all).pack(side="left")
        ctrl = tk.Frame(left, bg=bg)
        ctrl.pack(fill="x", pady=(4, 0))
        tk.Label(ctrl, text="الرمز:", bg=bg, fg="#cbd5e1", font=("Segoe UI", 9)).pack(side="left")
        ttk.Entry(ctrl, textvariable=self.watch_sym, width=10).pack(side="left", padx=(3, 8))
        ttk.Combobox(ctrl, textvariable=self.watch_mode, values=WATCH_MODES, state="readonly", width=28).pack(side="left")
        self.btn_watch_add = tk.Button(ctrl, text="➕ تحليل النص وإضافته", bg="#059669", fg="#ffffff", relief="flat", padx=8, pady=3,
                                       font=("Segoe UI", 9, "bold"), command=self.watch_add_from_text)
        self.btn_watch_add.pack(side="left", padx=6)
        tk.Button(ctrl, text="🧹", bg="#334155", fg="#e2e8f0", relief="flat", padx=6, pady=3,
                  command=lambda: self.watch_text.delete("1.0", "end")).pack(side="left")

        right = tk.Frame(body, bg=bg)
        right.pack(side="left", fill="both", expand=True, padx=(10, 0))
        cols = ("sym", "side", "zone", "sl", "tps", "mode", "state")
        heads = {"sym": "الرمز", "side": "الاتجاه", "zone": "نطاق الدخول", "sl": "الوقف", "tps": "الأهداف",
                 "mode": "شرط الدخول", "state": "الحالة"}
        widths = {"sym": 70, "side": 52, "zone": 110, "sl": 70, "tps": 150, "mode": 230, "state": 140}
        self.watch_tree = ttk.Treeview(right, columns=cols, show="headings", height=6, selectmode="browse")
        for c in cols:
            self.watch_tree.heading(c, text=heads[c])
            self.watch_tree.column(c, width=widths[c], anchor="center")
        self.watch_tree.pack(fill="both", expand=True)
        self.watch_tree.bind("<<TreeviewSelect>>", self._on_watch_select)
        btns = tk.Frame(right, bg=bg)
        btns.pack(fill="x", pady=(4, 0))
        self.btn_watch_run = tk.Button(btns, text="▶ تشغيل المراقب", bg="#2563eb", fg="#ffffff", relief="flat", padx=8,
                                       pady=3, font=("Segoe UI", 9, "bold"), command=self.watch_toggle_run)
        self.btn_watch_run.pack(side="left", padx=2)
        for lbl, cmd in (("🧠 شرط إضافي", self.watch_add_condition), ("⏯ إيقاف/تفعيل الصفقة", self.watch_toggle_plan), ("👁 إظهار/إخفاء على الشارت", self.watch_toggle_chart_vis),
                         ("🗑 حذف", self.watch_delete),
                         ("🧹 مسح المنتهية", self.watch_clear_done), ("🔔 اختبار التنبيه", self.watch_test_alert)):
            tk.Button(btns, text=lbl, bg="#1e293b", fg="#e2e8f0", relief="flat", padx=8, pady=3,
                      font=("Segoe UI", 9), command=cmd).pack(side="left", padx=2)
        tk.Checkbutton(btns, text="📨 تيليجرام", variable=self.watch_tg, bg=bg, fg="#e2e8f0", selectcolor="#1e293b",
                       activebackground=bg, activeforeground="#e2e8f0",
                       command=lambda: (self.save_settings(), hasattr(self, "bridge") and self.bridge.tick(force=True))).pack(side="left", padx=8)
        self.lbl_watch_detail = ReadOnlyText(self.watch_panel, bg=bg, fg="#cbd5e1", font=("Segoe UI", 8), height=3)
        self.lbl_watch_detail.pack(fill="x", pady=(4, 0))

    def _watch_payload(self):
        plans = []
        for p in self.watcher.snapshot():
            plan_ensure_rules(p)
            cancels = [describe_node(c, False) for c in (p.get("cancel_rules") or [])]
            plans.append({
                "id": p.get("id", ""),
                "symbol": p.get("symbol", ""),
                "side": p.get("side", "buy"),
                "entry": p.get("entry"),
                "zone_lo": p.get("zone_lo"),
                "zone_hi": p.get("zone_hi"),
                "zone_txt": _wp_zone_txt(p),
                "sl": p.get("sl"),
                "tps": list(p.get("tps") or []),
                "state": p.get("state", "waiting"),
                "state_ar": WATCH_STATE_AR.get(p.get("state", "waiting"), p.get("state", "")),
                "active": bool(p.get("active", True)),
                "hits": list(p.get("hits") or []),
                "entry_price": p.get("entry_price"),
                "rules_short": rules_short(p),
                "entry_desc": describe_node(p["entry_rules"]),
                "cancel_desc": "، ".join(cancels) if cancels else "—",
                "brief": watch_plan_brief(p),
                "unsupported": list(p.get("unsupported") or []),
                "notes": list(p.get("notes") or []),
                "levels": _collect_plan_chart_levels(p),
                "added": float(p.get("added") or 0),
                "src": p.get("src", "auto"),
                "hidden_on_chart": (p.get("id", "") in getattr(self, "watch_hidden_ids", set())),
            })
        return {
            "running": bool(self.watcher.running),
            "status": str(self.watcher._status),
            "next_ts": int(self.watcher.next_ts or 0) if self.watcher.running else 0,
            "active_count": int(self.watcher.active_count()),
            "watch_tg": bool(self.watch_tg.get()) if hasattr(self, "watch_tg") else True,
            "watch_show": bool(getattr(self, "show_watch_on_chart", True)),
            "ai_ready": bool(ai_ready(self.cfg())),
            "modes": WATCH_MODES,
            "mode_keys": list(WATCH_MODE_KEYS),
            "plans": plans,
            "last_msg": str(getattr(self, "watch_remote_msg", "") or ""),
        }

    def _refresh_watch_state_json(self):
        try:
            self.watch_state_json = json.dumps(self._watch_payload(), ensure_ascii=False)
        except Exception:
            pass

    def toggle_watch_panel(self):
        if self.watch_panel_visible:
            self.watch_panel.pack_forget()
            self.watch_panel_visible = False
        else:
            if not self.watch_sym.get().strip():
                self.watch_sym.set(self.v["symbol"].get().strip() or "XAUUSD")
            self.watch_panel.pack(side="bottom", fill="x", before=self.chart_canvas)
            self.watch_panel_visible = True
        self.after(80, self._request_draw)

    def watch_update_status(self):
        try:
            self.lbl_watch_status.config(text=self.watcher.status)
            self.btn_watch_run.config(text=("⏸ إيقاف المراقب" if self.watcher.running else "▶ تشغيل المراقب"),
                                      bg=("#b91c1c" if self.watcher.running else "#2563eb"))
            n = self.watcher.active_count()
            self.btn_watch.config(text=(f"🎯 المراقب الذكي ({n})" if n else "🎯 المراقب الذكي"))
        except Exception:
            pass

    def refresh_watch_tree(self):
        tv = self.watch_tree
        sel = tv.selection()
        tv.delete(*tv.get_children())
        for p in self.watcher.snapshot():
            mode = rules_short(p)
            state = (WATCH_STATE_AR.get(p["state"], p["state"]) + ("" if p["active"] else " ⏸")
                     + (" 🙈" if p["id"] in self.watch_hidden_ids else ""))
            tv.insert("", "end", iid=p["id"], values=(
                p["symbol"], "بيع" if p["side"] == "sell" else "شراء", _wp_zone_txt(p), _wp_fmt(p["sl"]),
                ", ".join(_wp_fmt(x) for x in p["tps"]) or "-", mode, state))
        for s in sel:
            if tv.exists(s):
                tv.selection_set(s)
        self.watch_update_status()
        self._request_draw()
        if hasattr(self, "bridge"):
            self.bridge.tick()

    def _on_watch_select(self, event=None):
        sel = self.watch_tree.selection()
        txt = ""
        if sel:
            for p in self.watcher.snapshot():
                if p["id"] == sel[0]:
                    txt = watch_plan_brief(p).replace("\n", "   •   ")
                    break
        self.lbl_watch_detail.config(text=txt)

    def _watch_selected_id(self):
        sel = self.watch_tree.selection()
        return sel[0] if sel else None

    def watch_toggle_run(self):
        if self.watcher.running:
            self.watcher.stop()
        else:
            self.watcher.start()
        self.watch_update_status()
        self.save_settings()
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

    def watch_toggle_plan(self):
        pid = self._watch_selected_id()
        if pid:
            self.watcher.toggle(pid)
            self.refresh_watch_tree()
            self.save_settings()
            if hasattr(self, "bridge"):
                self.bridge.tick(force=True)

    def watch_delete(self):
        pid = self._watch_selected_id()
        if pid:
            self.watcher.remove(pid)
            self.refresh_watch_tree()
            self.save_settings()
            if hasattr(self, "bridge"):
                self.bridge.tick(force=True)

    def watch_clear_done(self):
        self.watcher.clear_finished()
        self.refresh_watch_tree()
        self.save_settings()
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

    def watch_test_alert(self):
        self.watch_alert_ui("trigger", "🔔 هذا اختبار للتنبيه — إذا وصلك هذا فالمراقب جاهز.\nTEST | النطاق: - | الوقف: - | الأهداف: -")

    def watch_clear_alerts(self):
        self.watch_alerts = []
        self.watch_json = "[]"
        self.watch_remote_msg = "🧹 تم مسح سجل التنبيهات"
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

    def _watch_ai_call_or_internal(self, c, prompt, internal_ai_url=""):
        if ai_ready(c):
            return ai_call_text(c, prompt, CancelToken())
        base = (internal_ai_url or "").strip() or DEFAULT_INTERNAL_AI_URL
        parse_url = base.replace("/api/gemini/analyze", "/api/gemini/watch-parse")
        if parse_url == base and base.endswith("/"):
            parse_url = base + "api/gemini/watch-parse"
        r = requests.post(parse_url, json={"prompt": prompt}, timeout=90)
        if r.status_code == 200:
            js = r.json()
            if js.get("ok") and js.get("text"):
                return str(js["text"])
            raise RuntimeError(js.get("error") or "تعذر الفهم عبر Gemini الداخلي")
        raise RuntimeError(f"AI غير متاح (HTTP {r.status_code})")

    def watch_add_remote(self, txt, sym_in="", mode_in="ai", internal_ai_url=""):
        txt = (txt or "").strip()
        if not txt:
            return {"ok": False, "error": "الصق نص التحليل أولاً."}
        sym = (sym_in.strip() or self.v["symbol"].get().strip() or "XAUUSD").upper()
        sym = self._watch_resolve_symbol(sym)
        m_str = (mode_in or "ai").strip()
        if m_str in WATCH_MODES:
            mode = WATCH_MODE_KEYS[WATCH_MODES.index(m_str)]
        elif m_str in WATCH_MODE_KEYS:
            mode = m_str
        else:
            mode = "ai"

        if mode != "ai":
            plans, warns = parse_trade_plans(txt, sym, mode)
            if not plans:
                msg = "لم يتم استخراج صفقة صالحة: " + ("؛ ".join(warns or ["تأكد من الدخول والوقف والأهداف."]))
                self.watch_remote_msg = "⚠ " + msg[:240]
                return {"ok": False, "error": msg}
            self.watcher.add_plans(plans)
            self.refresh_watch_tree()
            if not self.watcher.running:
                self.watcher.start()
            self.watch_update_status()
            self.save_settings()
            self.watch_remote_msg = f"✅ تمت إضافة {len(plans)} صفقة لـ {sym} وتشغيل المراقب"
            if hasattr(self, "bridge"):
                self.bridge.tick(force=True)
            return {"ok": True, "added": len(plans)}

        c = self.cfg()
        self.watch_remote_msg = f"⏳ الذكاء الاصطناعي يحلل نص {sym}..."
        self.lbl_status.config(text=self.watch_remote_msg)
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

        def work():
            plans, warns, err = [], [], None
            try:
                raw = self._watch_ai_call_or_internal(c, build_ai_plans_prompt(txt, sym), internal_ai_url)
                plans, warns = plans_from_ai(parse_ai_json(raw), sym, txt)
            except Exception as e:
                logger.warning("remote watch ai parse fallback: %s", e)
                err = str(e)
            if not plans:
                loc_plans, loc_warns = parse_trade_plans(txt, sym, "auto")
                if loc_plans:
                    plans = loc_plans
                    warns = (warns or []) + (loc_warns or [])
                    err = None
            def done():
                if plans:
                    self.watcher.add_plans(plans)
                    self.refresh_watch_tree()
                    if not self.watcher.running:
                        self.watcher.start()
                    self.watch_update_status()
                    self.save_settings()
                    self.watch_remote_msg = f"✅ تمت إضافة {len(plans)} صفقة لـ {sym} بالذكاء الاصطناعي"
                    self.lbl_status.config(text=self.watch_remote_msg)
                else:
                    why = err or "؛ ".join(warns or ["لم يجد المراقب صفقة صالحة"])
                    self.watch_remote_msg = f"❌ تعذر استخراج الصفقة: {why[:240]}"
                    self.lbl_status.config(text=self.watch_remote_msg)
                if hasattr(self, "bridge"):
                    self.bridge.tick(force=True)
            self.ui(done)

        threading.Thread(target=work, daemon=True).start()
        return {"ok": True}

    def watch_add_condition_remote(self, pid, cond_txt, replace=False, internal_ai_url=""):
        pid = (pid or "").strip()
        cond_txt = (cond_txt or "").strip()
        if not pid or not cond_txt:
            return {"ok": False, "error": "اختر الصفقة واكتب الشرط أولاً."}
        plan = next((p for p in self.watcher.snapshot() if p["id"] == pid), None)
        if not plan:
            return {"ok": False, "error": "لم يتم العثور على الصفقة المحددة."}
        c = self.cfg()
        self.watch_remote_msg = f"⏳ الذكاء الاصطناعي يحلل الشرط الإضافي لـ {plan['symbol']}..."
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

        def work():
            res, err = None, None
            try:
                raw = self._watch_ai_call_or_internal(c, build_ai_rule_prompt(cond_txt, plan), internal_ai_url)
                res = rules_from_ai(parse_ai_json(raw))
            except Exception as e:
                logger.exception("remote watch ai rule")
                err = str(e)

            def done():
                if err or not res:
                    self.watch_remote_msg = f"❌ تعذر فهم الشرط: {(err or 'غير صالح')[:220]}"
                else:
                    entry, cancels, unsup = res
                    if entry is None and not cancels:
                        self.watch_remote_msg = "⚠ لم يتحول الشرط إلى قاعدة قابلة للمراقبة: " + ("؛ ".join(unsup) or "")[:200]
                    else:
                        self.watcher.add_rules(plan["id"], entry, cancels, unsup, bool(replace))
                        self.refresh_watch_tree()
                        self.save_settings()
                        self.watch_remote_msg = f"✅ تمت إضافة الشرط الذكي لـ {plan['symbol']}"
                self.lbl_status.config(text=self.watch_remote_msg)
                if hasattr(self, "bridge"):
                    self.bridge.tick(force=True)
            self.ui(done)

        threading.Thread(target=work, daemon=True).start()
        return {"ok": True}

    def _watch_resolve_symbol(self, sym):
        try:
            if self.mt5_ok and self.mt5_lock.acquire(timeout=1.0):
                try:
                    if mt5.symbol_info(sym) is not None:
                        return sym
                    names = [s.name for s in (mt5.symbols_get() or [])]
                    for n in names:
                        if n.upper() == sym:
                            return n
                    for n in names:
                        if n.upper().startswith(sym):
                            return n
                finally:
                    self.mt5_lock.release()
        except Exception:
            pass
        return sym

    def watch_add_from_text(self):
        txt = self.watch_text.get("1.0", "end").strip()
        if not txt:
            messagebox.showwarning("المراقب الذكي", "الصق نص التحليل أولاً.")
            return
        sym = (self.watch_sym.get().strip() or self.v["symbol"].get().strip() or "XAUUSD").upper()
        sym = self._watch_resolve_symbol(sym)
        self.watch_sym.set(sym)
        mi = WATCH_MODES.index(self.watch_mode.get()) if self.watch_mode.get() in WATCH_MODES else 0
        mode = WATCH_MODE_KEYS[mi]
        if mode == "ai":
            c = self.cfg()
            if ai_ready(c):
                self._watch_ai_add(txt, sym, c)
                return
            info_ar("ℹ️ المراقب: لا يوجد مفتاح/مزوّد للذكاء الاصطناعي — استخدمت المحلّل المحلي.")
            mode = "auto"
        plans, warns = parse_trade_plans(txt, sym, mode)
        self._watch_confirm_add(plans, warns)

    def _watch_confirm_add(self, plans, warns):
        if not plans:
            messagebox.showwarning("المراقب الذكي", "لم أستطع استخراج صفقة صالحة من النص.\n\n" + "\n".join(warns or ["تأكد من وجود الدخول والوقف والأهداف."]))
            return
        summary = "\n\n".join(watch_plan_brief(p) for p in plans)
        if warns:
            summary += "\n\n⚠ " + "\n⚠ ".join(warns)
        if not messagebox.askyesno("تأكيد الصفقات المستخرجة", summary + "\n\nهل الأرقام والشروط صحيحة؟ هل تريد إضافتها للمراقبة؟"):
            return
        self.watcher.add_plans(plans)
        self.refresh_watch_tree()
        if not self.watcher.running:
            self.watcher.start()
        self.watch_update_status()
        self.save_settings()

    def _watch_ai_add(self, txt, sym, c):
        self.btn_watch_add.config(state="disabled", text="⏳ الذكاء الاصطناعي يحلل...")
        self.lbl_status.config(text=f"🧠 {provider_label(c)} يحوّل نصك إلى شروط مراقبة...")

        def work():
            plans, warns, err = [], [], None
            try:
                raw = ai_call_text(c, build_ai_plans_prompt(txt, sym), CancelToken())
                plans, warns = plans_from_ai(parse_ai_json(raw), sym, txt)
            except Exception as e:
                logger.exception("watch ai parse")
                err = str(e)
            self.ui(lambda: self._watch_ai_done(plans, warns, err, txt, sym))
        threading.Thread(target=work, daemon=True).start()

    def _watch_ai_done(self, plans, warns, err, txt, sym):
        self.btn_watch_add.config(state="normal", text="➕ تحليل النص وإضافته")
        if err or not plans:
            why = err or "\n".join(warns) or "لم يجد الذكاء الاصطناعي صفقة صالحة."
            if messagebox.askyesno("المراقب الذكي", f"تعذّر الفهم بالذكاء الاصطناعي:\n{why[:500]}\n\nهل تريد المحاولة بالمحلّل المحلي؟"):
                plans, warns = parse_trade_plans(txt, sym, "auto")
                self._watch_confirm_add(plans, warns)
            return
        self._watch_confirm_add(plans, warns)

    def watch_add_condition(self):
        """يضيف شرطاً حراً (يكتبه المستخدم بجملة عادية) إلى الصفقة المحددة."""
        pid = self._watch_selected_id()
        plan = next((p for p in self.watcher.snapshot() if p["id"] == pid), None) if pid else None
        if not plan:
            messagebox.showinfo("المراقب الذكي", "اختر صفقة من الجدول أولاً.")
            return
        c = self.cfg()
        if not ai_ready(c):
            messagebox.showwarning("المراقب الذكي", "إضافة شرط حرّ تحتاج ذكاءً اصطناعياً: أدخل مفتاح Gemini/Claude أو اختر Claude Code.")
            return
        top = tk.Toplevel(self)
        top.title("🧠 شرط إضافي للصفقة")
        top.configure(bg="#0f172a")
        top.attributes("-topmost", True)
        tk.Label(top, text=watch_plan_brief(plan), bg="#0f172a", fg="#cbd5e1", justify="right", wraplength=520,
                 font=("Segoe UI", 9)).pack(padx=12, pady=(10, 4))
        tk.Label(top, text="اكتب الشرط بجملتك (مثال: لا تدخل إلا بعد شمعة ابتلاعية M5 — ألغِ إذا كسر 2331 — أكّد بتقاطع EMA20 تحت EMA50):",
                 bg="#0f172a", fg="#fbbf24", wraplength=520, justify="right", font=("Segoe UI", 9, "bold")).pack(padx=12)
        box = tk.Text(top, width=64, height=5, bg="#111827", fg="#e2e8f0", insertbackground="#e2e8f0", wrap="word", relief="flat")
        box.pack(padx=12, pady=6)
        rep_v = tk.BooleanVar(value=False)
        tk.Checkbutton(top, text="استبدال شرط الدخول الحالي (بدل إضافته)", variable=rep_v, bg="#0f172a", fg="#e2e8f0",
                       selectcolor="#1e293b", activebackground="#0f172a", activeforeground="#e2e8f0").pack()
        lbl = tk.Label(top, text="", bg="#0f172a", fg="#94a3b8")
        lbl.pack()
        btn = tk.Button(top, text="تحليل وإضافة", bg="#059669", fg="#ffffff", relief="flat", padx=14, pady=4)
        btn.pack(pady=(2, 10))

        def go():
            cond = box.get("1.0", "end").strip()
            if not cond:
                return
            btn.config(state="disabled")
            lbl.config(text="⏳ الذكاء الاصطناعي يحلل الشرط...")

            def work():
                res, err = None, None
                try:
                    raw = ai_call_text(c, build_ai_rule_prompt(cond, plan), CancelToken())
                    res = rules_from_ai(parse_ai_json(raw))
                except Exception as e:
                    logger.exception("watch ai rule")
                    err = str(e)
                self.ui(lambda: done(res, err))

            def done(res, err):
                if not top.winfo_exists():
                    return
                btn.config(state="normal")
                if err or not res:
                    lbl.config(text="⚠ " + (err or "لم أفهم الشرط")[:200])
                    return
                entry, cancels, unsup = res
                if entry is None and not cancels:
                    lbl.config(text="⚠ لم أستطع تحويل الشرط إلى قاعدة قابلة للمراقبة: " + ("؛ ".join(unsup) or "")[:200])
                    return
                lines = []
                if entry is not None:
                    lines.append("شرط دخول جديد: " + describe_node(entry))
                for x in cancels:
                    lines.append("شرط إلغاء جديد: " + describe_node(x, False))
                for u in unsup:
                    lines.append("⚠ غير مُراقَب: " + u)
                if messagebox.askyesno("تأكيد الشرط", "\n".join(lines) + "\n\nهل تريد إضافته؟", parent=top):
                    self.watcher.add_rules(plan["id"], entry, cancels, unsup, rep_v.get())
                    self.refresh_watch_tree()
                    self.save_settings()
                    top.destroy()
            threading.Thread(target=work, daemon=True).start()
        btn.config(command=go)

    def _watch_beep(self):
        def run():
            try:
                import winsound
                for f in (1200, 1600, 1200):
                    winsound.Beep(f, 180)
            except Exception:
                try:
                    self.ui(self.bell)
                except Exception:
                    pass
        threading.Thread(target=run, daemon=True).start()

    def _watch_popup(self, title, text, color):
        try:
            top = tk.Toplevel(self)
            top.title(title)
            top.configure(bg="#0f172a")
            top.attributes("-topmost", True)
            tk.Label(top, text=title, bg=color, fg="#ffffff", font=("Segoe UI", 12, "bold"), padx=18, pady=6).pack(fill="x")
            tk.Label(top, text=text, bg="#0f172a", fg="#f8fafc", font=("Segoe UI", 10), justify="right",
                     wraplength=480, padx=18, pady=12).pack()
            tk.Button(top, text="حسناً", command=top.destroy, bg="#334155", fg="#ffffff", relief="flat",
                      padx=18, pady=4).pack(pady=(0, 12))
            top.after(120000, lambda: top.winfo_exists() and top.destroy())
        except Exception:
            pass

    def watch_alert_ui(self, kind, text):
        ts = datetime.now(SAUDI_TZ).strftime("%H:%M:%S")
        self.watch_alerts.append({"ts": ts, "kind": kind, "text": text})
        del self.watch_alerts[:-30]
        self.watch_json = json.dumps(self.watch_alerts, ensure_ascii=False)
        first = text.splitlines()[0] if text else ""
        self.lbl_status.config(text=f"🎯 {first[:150]}")
        info_ar(f"🎯 المراقب: {text}")
        if kind in ("trigger", "sl", "cancel", "tp"):
            self._watch_beep()
        if kind in ("trigger", "sl", "cancel"):
            colors = {"trigger": "#16a34a", "sl": "#dc2626", "cancel": "#b45309"}
            titles = {"trigger": "🔔 دخول الصفقة", "sl": "🛑 وقف الخسارة", "cancel": "🚫 إلغاء صفقة"}
            self._watch_popup(titles[kind], text, colors[kind])
        try:
            c = self.cfg()
            if self.watch_tg.get() and c["tg_token"] and c["tg_chat"]:
                msg = f"🎯 المراقب الذكي\n{text}"
                threading.Thread(target=lambda: send_telegram(c["tg_token"], c["tg_chat"], msg), daemon=True).start()
        except Exception as e:
            logger.error("watch telegram: %s", e)
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

    def _draw_watch_levels(self, cv, y_of, p_min, p_max, pad_l, plot_right, w, digits):
        if not getattr(self, "show_watch_on_chart", True):
            return
        sym = (self.v["symbol"].get().strip() or SYMBOL).upper()
        for p in self.watcher.snapshot():
            if not p.get("active") or p["symbol"].upper() != sym or p["state"] in ("cancelled", "done", "sl"):
                continue
            if p.get("id") in self.watch_hidden_ids:
                continue
            tag = "SELL" if p["side"] == "sell" else "BUY"
            if p["zone_hi"] - p["zone_lo"] > 1e-9:
                y1, y2 = y_of(p["zone_hi"]), y_of(p["zone_lo"])
                cv.create_rectangle(pad_l, y1, plot_right, y2, fill="#7c3aed", stipple="gray25", outline="#a78bfa")
            items = [(p["entry"], "#a78bfa", f"{tag} دخول")]
            items.append((p["sl"], "#ef4444", f"{tag} SL"))
            for i, tp in enumerate(p["tps"], 1):
                items.append((tp, "#22c55e", f"{tag} TP{i}"))
            try:
                lv = []
                _node_levels(p["entry_rules"], lv)
                items += [(x, "#22d3ee", f"{tag} شرط {tf}") for x, tf, _ in lv]
                lv = []
                for cn in p.get("cancel_rules") or []:
                    _node_levels(cn, lv)
                items += [(x, "#f59e0b", f"إلغاء {tf}") for x, tf, _ in lv]
            except Exception:
                pass
            for price, col, lbl in items:
                if price is None or not (p_min <= price <= p_max):
                    continue
                yy = y_of(price)
                cv.create_line(pad_l, yy, plot_right, yy, fill=col, dash=(6, 3), width=1)
                cv.create_text(pad_l + 4, yy - 7, text=f"{lbl} {price:.{digits}f}", fill=col,
                               font=("Consolas", 8, "bold"), anchor="w")

    # ---------- 🪞 مرآة شارت MT5 (مؤشرات + كائنات) ----------
    def _resync_bridge(self, bump=False):
        if bump:
            _BRIDGE_NONCE[0] = int(time.time())
        sym = self.v["symbol"].get().strip() or SYMBOL
        tf_name = self.chart_tf if self.chart_tf in TF_MAP else "M15"
        threading.Thread(target=sync_mt5_indicator_bridge,
                         args=(sym, tf_name, [dict(x) for x in self.active_indicators]), daemon=True).start()

    def _merged_inds(self, inds):
        self._base_inds = list(inds or [])
        return self._base_inds + list(self.mirror_entries)

    def _rebuild_mirror_entries(self):
        mir = self.mirror_data if self.mirror_enabled else None
        if not mir or mir.get("state") != "ok":
            self.mirror_entries, self.mirror_catalog = [], []
            return
        if self.chart_candles:
            lo = min(c[3] for c in self.chart_candles)
            hi = max(c[2] for c in self.chart_candles)
        else:
            lo, hi = 0.0, 1e12
        entries, catalog = build_mirror_entries(mir, self.mirror_cfg, lo, hi)
        self.mirror_catalog = catalog
        self.mirror_entries = entries if self.mirror_show else []

    def _mirror_refresh(self):
        self._rebuild_mirror_entries()
        self.chart_indicators_data = self._merged_inds(getattr(self, "_base_inds", []))
        self._update_mirror_label()
        self._request_draw()
        if self.chart_active:
            self.chart_push_remote_ev.set()
            self.chart_wake_ev.set()
        if hasattr(self, "bridge"):
            self.bridge.tick()

    def _mirror_ingest(self, mir):
        if not self.mirror_enabled:
            self.mirror_data = None
            self.mirror_entries, self.mirror_catalog = [], []
            self._update_mirror_label()
            return
        if mir is not None:
            self.mirror_data = mir
        self._rebuild_mirror_entries()
        self._update_mirror_label()
        m = self.mirror_data
        if m and m.get("state") == "period" and m.get("mt5_tf") in TF_MAP and m["mt5_tf"] != self.chart_tf:
            if time.time() - getattr(self, "_mir_last_switch", 0) > 10:
                self._mir_last_switch = time.time()
                self.lbl_status.config(text=f"🪞 مطابقة الفريم مع شارت MT5 ← {m['mt5_tf']}")
                self.set_chart_timeframe(m["mt5_tf"], force_remote=True)

    def _set_mirror(self, on, auto=False):
        self.mirror_enabled = bool(on)
        _MIRROR_FLAG[0] = self.mirror_enabled
        if self.mirror_enabled:
            write_mirror_flag(True)
            self._resync_bridge(bump=False)
            if not self.chart_active:
                self.start_live_chart(switch_tab=False, force_remote=True)
            self.lbl_status.config(text=("🪞 تم تفعيل مرآة MT5 تلقائياً (المؤشر يرسم بكائنات)" if auto
                                         else "🪞 تم تفعيل مرآة MT5 — أي مؤشر/كائن على شارت MT5 سيظهر هنا"))
        else:
            write_mirror_flag(False)
            self.mirror_data = None
            self.lbl_status.config(text="🪞 تم إيقاف مرآة MT5")
        self.chart_push_remote_ev.set()
        self.chart_wake_ev.set()
        self._mirror_refresh()
        self._update_mirror_btns()
        self.save_settings()
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

    def toggle_mirror(self):
        self._set_mirror(not self.mirror_enabled)

    def toggle_mirror_show(self):
        self.mirror_show = not self.mirror_show
        self._update_mirror_btns()
        self._mirror_refresh()
        self.save_settings()
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

    def _update_mirror_btns(self):
        if hasattr(self, "btn_mirror"):
            if self.mirror_enabled:
                self.btn_mirror.config(text="🪞 مرآة MT5: تعمل", bg="#047857")
            else:
                self.btn_mirror.config(text="🪞 مرآة MT5: متوقفة", bg="#475569")
        if hasattr(self, "btn_mirror_vis"):
            if self.mirror_show:
                self.btn_mirror_vis.config(text="👁 المرآة: ظاهرة", bg="#0f766e")
            else:
                self.btn_mirror_vis.config(text="🚫 المرآة: مخفية", bg="#475569")

    def _update_mirror_label(self):
        if not hasattr(self, "lbl_mirror_state"):
            return
        if not self.mirror_enabled:
            self.lbl_mirror_state.config(text="")
            return
        m = self.mirror_data
        st = (m or {}).get("state")
        if st == "ok":
            txt = f"🪞 متصلة: {len(m['inds'])} مؤشر • {len(m['objs'])} كائن من شارت MT5"
        elif st == "period":
            txt = f"🪞 شارت MT5 على فريم {m.get('mt5_tf')} — جارٍ مطابقة الفريم..."
        elif st == "nochart":
            txt = "⚠ لا يوجد شارت مفتوح في MT5 لهذا الرمز/الفريم — افتحه ثم أضف عليه المؤشرات"
        else:
            svc = bridge_service_status()
            txt = "⏳ بانتظار المرآة — " + (svc["msg"] or "الخدمة تعمل، انتظر بضع ثوانٍ...")
        self.lbl_mirror_state.config(text=txt)

    def open_mirror_settings(self):
        win = getattr(self, "_mir_win", None)
        if win is not None:
            try:
                if win.winfo_exists():
                    win.lift()
                    self._fill_mirror_settings()
                    return
            except Exception:
                pass
        bg = "#0f172a"
        top = tk.Toplevel(self)
        self._mir_win = top
        top.title("⚙ إعدادات مرآة MT5")
        top.configure(bg=bg)
        top.geometry("640x640")
        top.attributes("-topmost", True)
        bar = tk.Frame(top, bg=bg, padx=8, pady=6)
        bar.pack(fill="x")
        for lbl, cmd in (("🔄 تحديث القائمة", self._fill_mirror_settings),
                         ("👁 إظهار الكل", lambda: self._mirror_set_all(True)),
                         ("🚫 إخفاء الكل", lambda: self._mirror_set_all(False)),
                         ("♻ إعادة الضبط", self._mirror_reset_cfg)):
            tk.Button(bar, text=lbl, bg="#1e293b", fg="#e2e8f0", relief="flat", padx=8, pady=3,
                      command=cmd).pack(side="left", padx=2)
        wrap = tk.Frame(top, bg=bg)
        wrap.pack(fill="both", expand=True)
        cv = tk.Canvas(wrap, bg=bg, highlightthickness=0)
        sb = ttk.Scrollbar(wrap, orient="vertical", command=cv.yview)
        cv.configure(yscrollcommand=sb.set)
        sb.pack(side="right", fill="y")
        cv.pack(side="left", fill="both", expand=True)
        inner = tk.Frame(cv, bg=bg)
        cv.create_window((0, 0), window=inner, anchor="nw", tags="inner")
        inner.bind("<Configure>", lambda e: cv.configure(scrollregion=cv.bbox("all")))
        cv.bind("<Configure>", lambda e: cv.itemconfigure("inner", width=e.width))
        cv.bind_all("<MouseWheel>", lambda e: cv.yview_scroll(int(-e.delta / 120), "units") if top.winfo_exists() else None)
        self._mir_inner = inner

        def on_close():
            try:
                cv.unbind_all("<MouseWheel>")
            except Exception:
                pass
            self.save_settings()
            top.destroy()
        top.protocol("WM_DELETE_WINDOW", on_close)
        self._fill_mirror_settings()

    def _mirror_cfg_set(self, key, field, value):
        d = self.mirror_cfg.setdefault(key, {})
        d[field] = value
        self._mirror_refresh()

    def _mirror_set_all(self, vis):
        for g in self.mirror_catalog:
            self.mirror_cfg.setdefault(g["key"], {})["visible"] = bool(vis)
            for b in g["bufs"]:
                self.mirror_cfg.setdefault(b["key"], {})["visible"] = bool(vis)
        self.mirror_obj_show = bool(vis)
        self._mirror_refresh()
        self._fill_mirror_settings()

    def _mirror_reset_cfg(self):
        self.mirror_cfg = {}
        self.mirror_obj_show = True
        self.mirror_obj_types = {k: True for k, _ in MIRROR_OBJ_TYPES}
        self._mirror_refresh()
        self._fill_mirror_settings()

    def _fill_mirror_settings(self):
        inner = getattr(self, "_mir_inner", None)
        if inner is None:
            return
        try:
            if not inner.winfo_exists():
                return
        except Exception:
            return
        bg = "#0f172a"
        for ch in inner.winfo_children():
            ch.destroy()
        if not self.mirror_enabled:
            tk.Label(inner, text="المرآة متوقفة — فعّلها بزر «🪞 مرآة MT5» ثم اضغط تحديث.", bg=bg, fg="#fbbf24",
                     font=("Segoe UI", 10, "bold")).pack(padx=10, pady=10, anchor="w")
        # ----- المؤشرات -----
        tk.Label(inner, text="📊 مؤشرات شارت MT5", bg=bg, fg="#38bdf8", font=("Segoe UI", 10, "bold")).pack(anchor="w", padx=8, pady=(8, 2))
        if not self.mirror_catalog:
            tk.Label(inner, text="لا توجد مؤشرات مقروءة بعد (أضف مؤشراً على شارت MT5 وانتظر ثوانٍ).", bg=bg, fg="#94a3b8",
                     font=("Segoe UI", 9)).pack(anchor="w", padx=14)
        for g in self.mirror_catalog:
            box = tk.Frame(inner, bg="#111827", padx=6, pady=4)
            box.pack(fill="x", padx=8, pady=3)
            gv = tk.BooleanVar(value=g["vis"])
            tk.Checkbutton(box, text=f"{g['name']}  ({'الشارت الرئيسي' if g['win'] == 0 else 'نافذة فرعية ' + str(g['win'])})",
                           variable=gv, bg="#111827", fg="#f8fafc", selectcolor="#1e293b", activebackground="#111827",
                           activeforeground="#f8fafc", font=("Segoe UI", 9, "bold"),
                           command=lambda k=g["key"], v=gv: self._mirror_cfg_set(k, "visible", bool(v.get()))).pack(anchor="w")
            for b in g["bufs"]:
                row = tk.Frame(box, bg="#111827")
                row.pack(fill="x", padx=18, pady=1)
                bv = tk.BooleanVar(value=b["vis"])
                tk.Checkbutton(row, text=f"خط #{b['bi']}", variable=bv, bg="#111827", fg="#cbd5e1", selectcolor="#1e293b",
                               activebackground="#111827", activeforeground="#cbd5e1", width=10, anchor="w",
                               command=lambda k=b["key"], v=bv: self._mirror_cfg_set(k, "visible", bool(v.get()))).pack(side="left")
                cb = tk.Button(row, text="  لون  ", bg=b["color"], fg="#000000", relief="flat", padx=4)
                cb.config(command=lambda k=b["key"], btn=cb, cur=b["color"]: self._mirror_pick_color(k, btn, cur))
                cb.pack(side="left", padx=4)
                tk.Label(row, text="السماكة", bg="#111827", fg="#94a3b8", font=("Segoe UI", 8)).pack(side="left", padx=(8, 2))
                wv = tk.StringVar(value=f"{b['width']:g}")
                sp = tk.Spinbox(row, from_=0.5, to=6, increment=0.5, width=4, textvariable=wv,
                                command=lambda k=b["key"], v=wv: self._mirror_set_width(k, v))
                sp.pack(side="left")
                sp.bind("<Return>", lambda e, k=b["key"], v=wv: self._mirror_set_width(k, v))
                sp.bind("<FocusOut>", lambda e, k=b["key"], v=wv: self._mirror_set_width(k, v))
                tk.Label(row, text="النمط", bg="#111827", fg="#94a3b8", font=("Segoe UI", 8)).pack(side="left", padx=(8, 2))
                sv = tk.StringVar(value=b["style"])
                cbx = ttk.Combobox(row, textvariable=sv, values=["line", "dots", "hist"], width=6, state="readonly")
                cbx.pack(side="left")
                cbx.bind("<<ComboboxSelected>>", lambda e, k=b["key"], v=sv: self._mirror_cfg_set(k, "style", v.get()))
        # ----- الكائنات -----
        tk.Label(inner, text="🧱 كائنات شارت MT5 (خطوط / مناطق / نصوص)", bg=bg, fg="#38bdf8",
                 font=("Segoe UI", 10, "bold")).pack(anchor="w", padx=8, pady=(12, 2))
        ob = tk.Frame(inner, bg="#111827", padx=6, pady=4)
        ob.pack(fill="x", padx=8, pady=3)
        ov = tk.BooleanVar(value=self.mirror_obj_show)

        def set_obj_show():
            self.mirror_obj_show = bool(ov.get())
            self._request_draw()
            if self.chart_active:
                self.chart_push_remote_ev.set()
                self.chart_wake_ev.set()
            if hasattr(self, "bridge"):
                self.bridge.tick()
        tk.Checkbutton(ob, text="إظهار كائنات MT5 على الرسم", variable=ov, bg="#111827", fg="#f8fafc", selectcolor="#1e293b",
                       activebackground="#111827", activeforeground="#f8fafc", font=("Segoe UI", 9, "bold"),
                       command=set_obj_show).pack(anchor="w")
        for tag, label in MIRROR_OBJ_TYPES:
            tv = tk.BooleanVar(value=self.mirror_obj_types.get(tag, True))

            def set_type(t=tag, v=tv):
                self.mirror_obj_types[t] = bool(v.get())
                self._request_draw()
                if self.chart_active:
                    self.chart_push_remote_ev.set()
                    self.chart_wake_ev.set()
                if hasattr(self, "bridge"):
                    self.bridge.tick()
            tk.Checkbutton(ob, text=label, variable=tv, bg="#111827", fg="#cbd5e1", selectcolor="#1e293b",
                           activebackground="#111827", activeforeground="#cbd5e1", command=set_type).pack(anchor="w", padx=18)

    def _mirror_pick_color(self, key, btn, cur):
        try:
            self._mir_win.attributes("-topmost", False)
        except Exception:
            pass
        rgb, hx = colorchooser.askcolor(color=cur, title="اختر اللون", parent=self._mir_win)
        try:
            self._mir_win.attributes("-topmost", True)
        except Exception:
            pass
        if hx:
            btn.config(bg=hx)
            self._mirror_cfg_set(key, "color", hx)

    def _mirror_set_width(self, key, var):
        try:
            w = max(0.5, min(6.0, float(var.get())))
        except Exception:
            return
        if (self.mirror_cfg.get(key) or {}).get("width") != w:
            self._mirror_cfg_set(key, "width", w)

    def _draw_mirror_objects(self, cv, candles, x_of, y_of, step, pad_l, plot_right):
        mir = self.mirror_data
        if not (self.mirror_enabled and self.mirror_show and self.mirror_obj_show and mir and mir.get("state") == "ok" and mir.get("objs")):
            return
        times = [c[0] for c in candles]
        tf_sec = _TF_SECONDS.get(self.chart_tf, 900)
        right_edge = plot_right + step
        dashes = {0: None, 1: (6, 3), 2: (2, 3), 3: (6, 3, 2, 3), 4: (6, 3, 2, 3, 2, 3)}
        for o in mir["objs"]:
            tag = o["tag"]
            grp = "A" if tag in ("AU", "AD", "A") else tag
            if not self.mirror_obj_types.get(grp, True):
                continue
            col = o["color"]
            if not col:
                continue
            wd = max(1, min(6, int(o["width"] or 1)))
            dash = dashes.get(o["style"])
            try:
                x1 = x_of(_mir_t_to_j(o["t1"], times, tf_sec))
                y1 = y_of(o["p1"])
                if tag == "H":
                    cv.create_line(pad_l, y1, plot_right, y1, fill=col, width=wd, dash=dash)
                elif tag == "V":
                    cv.create_line(x1, 0, x1, 4000, fill=col, width=wd, dash=dash)
                elif tag == "T":
                    x2 = x_of(_mir_t_to_j(o["t2"], times, tf_sec))
                    y2 = y_of(o["p2"])
                    if x2 < x1:
                        x1, y1, x2, y2 = x2, y2, x1, y1
                    if o["ray"] and x2 > x1:
                        slope = (y2 - y1) / (x2 - x1)
                        y2 = y1 + slope * (right_edge - x1)
                        x2 = right_edge
                    if max(x1, x2) >= pad_l and min(x1, x2) <= right_edge:
                        cv.create_line(x1, y1, x2, y2, fill=col, width=wd, dash=dash)
                elif tag == "R":
                    x2 = x_of(_mir_t_to_j(o["t2"], times, tf_sec))
                    y2 = y_of(o["p2"])
                    if o["ray"]:
                        x2 = max(x2, right_edge)
                    xa, xb = min(x1, x2), max(x1, x2)
                    if xb < pad_l or xa > right_edge:
                        continue
                    if o["fill"]:
                        cv.create_rectangle(xa, min(y1, y2), xb, max(y1, y2), fill=col, stipple="gray25", outline=col)
                    else:
                        cv.create_rectangle(xa, min(y1, y2), xb, max(y1, y2), outline=col, width=wd, dash=dash)
                elif tag == "X":
                    if o["text"].strip() and pad_l <= x1 <= plot_right:
                        cv.create_text(x1 + 3, y1, text=o["text"][:60], fill=col, anchor="w", font=("Segoe UI", 8))
                elif grp == "A":
                    if pad_l <= x1 <= plot_right:
                        sym_t = "▲" if tag == "AU" else ("▼" if tag == "AD" else "◆")
                        cv.create_text(x1, y1, text=sym_t, fill=col, font=("Segoe UI", 9, "bold"))
            except Exception:
                continue

    # ---------- ترجمة المؤشر تلقائياً إذا كان "غير مترجم" ----------
    def _compile_custom_if_needed(self, meta):
        try:
            if not meta or meta.get("source") != "mt5" or "غير مترجم" not in str(meta.get("name", "")):
                return
            rel = str(meta.get("mt5_path") or "")
            src = None
            for r in _LAST_DISCOVERY.get("roots", []):
                cand = Path(r) / (rel.replace("\\", os.sep) + ".mq5")
                if cand.exists():
                    src = cand
                    break
            if not src:
                return
            self.lbl_status.config(text=f"🛠 جارٍ ترجمة المؤشر تلقائياً: {src.name} ...")

            def work():
                t0 = time.time()
                _compile_mq5_file(src, timeout=40)
                ex5 = src.with_suffix(".ex5")
                ok = ex5.exists() and ex5.stat().st_mtime >= t0 - 2

                def done():
                    if ok:
                        self.lbl_status.config(text=f"✅ تمت ترجمة {src.name} — جارٍ تحميله")
                        self.refresh_mt5_indicators(quiet=True)
                    else:
                        lg = src.with_suffix(".log")
                        err = _read_text_smart(lg).strip()[-200:] if lg.exists() else ""
                        self.lbl_status.config(text=f"❌ فشلت ترجمة {src.name} — افتحه في MetaEditor واضغط F7 لمعرفة الخطأ. {err}")
                self.ui(done)
            threading.Thread(target=work, daemon=True).start()
        except Exception as e:
            logger.error("compile custom: %s", e)

    # ---------- إظهار / إخفاء صفقة محددة على الشارت ----------
    def watch_toggle_chart_vis(self):
        pid = self._watch_selected_id()
        if not pid:
            messagebox.showinfo("المراقب الذكي", "اختر صفقة من الجدول أولاً.")
            return
        if pid in self.watch_hidden_ids:
            self.watch_hidden_ids.discard(pid)
        else:
            self.watch_hidden_ids.add(pid)
        self.refresh_watch_tree()
        self.save_settings()
        if hasattr(self, "bridge"):
            self.bridge.tick(force=True)

    def watch_toggle_plan_chart_vis_remote(self, pid):
        pid = str(pid or "").strip()
        if not pid or not any(p["id"] == pid for p in self.watcher.snapshot()):
            return {"ok": False, "error": "لم يتم العثور على الصفقة المحددة"}
        if pid in self.watch_hidden_ids:
            self.watch_hidden_ids.discard(pid)
            self.watch_remote_msg = "👁 تم إظهار الصفقة على الشارت"
        else:
            self.watch_hidden_ids.add(pid)
            self.watch_remote_msg = "🙈 تم إخفاء الصفقة من الشارت"
        self.refresh_watch_tree()
        self.save_settings()
        return {"ok": True}

    def watch_set_chart_vis_remote(self, show):
        self.show_watch_on_chart = bool(show)
        self._apply_watch_vis_btn()
        self._request_draw()
        self.save_settings()

    def watch_paste_clipboard(self):
        try:
            txt = self.clipboard_get()
        except tk.TclError:
            messagebox.showinfo("لصق", "الحافظة فارغة أو لا تحتوي نصاً.")
            return
        try:
            if self.watch_text.tag_ranges("sel"):
                self.watch_text.delete("sel.first", "sel.last")
        except Exception:
            pass
        self.watch_text.insert("insert", txt)
        self.watch_text.focus_set()

    def watch_copy_all(self):
        txt = self.watch_text.get("1.0", "end").strip()
        if txt:
            self.clipboard_clear()
            self.clipboard_append(txt)
            self.lbl_status.config(text="📄 تم نسخ نص المراقب إلى الحافظة")

    # ---------- نسخ / لصق يعمل مع أي لغة كيبورد + قائمة كليك يمين ----------
    def _install_clipboard_support(self):
        text_types = (tk.Text, tk.Entry, ttk.Entry, ttk.Combobox, tk.Spinbox)

        def on_ctrl(e):
            w = e.widget
            if not isinstance(w, text_types):
                return None
            ks = (e.keysym or "").lower()
            if ks in ("c", "v", "x", "a"):
                return None                      # لغة إنجليزية: ربط Tk الافتراضي يعمل
            kc = e.keycode
            try:
                if kc == 86:
                    w.event_generate("<<Paste>>")
                elif kc == 67:
                    w.event_generate("<<Copy>>")
                elif kc == 88:
                    w.event_generate("<<Cut>>")
                elif kc == 65:
                    if isinstance(w, tk.Text):
                        w.tag_add("sel", "1.0", "end-1c")
                    else:
                        w.select_range(0, "end")
                else:
                    return None
            except Exception:
                return None
            return "break"

        def popup(e):
            w = e.widget
            if not isinstance(w, text_types):
                return None
            try:
                st = str(w.cget("state"))
            except Exception:
                st = "normal"
            editable = st == "normal"
            m = tk.Menu(self, tearoff=0)
            if editable:
                m.add_command(label="✂ قص", command=lambda: w.event_generate("<<Cut>>"))
            m.add_command(label="📄 نسخ", command=lambda: w.event_generate("<<Copy>>"))
            if editable:
                m.add_command(label="📋 لصق", command=lambda: w.event_generate("<<Paste>>"))
            m.add_separator()

            def sel_all():
                if isinstance(w, tk.Text):
                    w.tag_add("sel", "1.0", "end-1c")
                else:
                    w.select_range(0, "end")
            m.add_command(label="تحديد الكل", command=sel_all)
            try:
                if not isinstance(w, ttk.Combobox):
                    w.focus_set()
                m.tk_popup(e.x_root, e.y_root)
            finally:
                m.grab_release()
            return "break"

        if os.name == "nt":
            self.bind_all("<Control-KeyPress>", on_ctrl, add="+")
        self.bind_all("<Button-3>", popup, add="+")

    # ---------- Settings ----------
    def save_settings(self):
        c = self.cfg()
        data = {
            "symbol": c["symbol"],
            "provider": c["provider"],
            "gem_model": c["gem_model"],
            "claude_model": c["claude_model"],
            "tg_mode": c["tg_mode"],
            "chain": bool(self.chain.get()),
            "save_keys": bool(self.save_keys.get()),
            "tfs": {n: bool(v.get()) for n, v in self.tf_vars.items()},
            "prompts": self.prompt_text.get("1.0", "end").rstrip("\n"),
            "br_code": c["br_code"],
            "br_fb_on": bool(self.br_fb_on.get()),
            "br_fb_url": c["br_fb_url"] or DEFAULT_FB_URL,
            "br_fb_secret": c["br_fb_secret"] or DEFAULT_FB_API_KEY,
            "chart_tf": self.chart_tf,
            "ind_folder": self.ind_folder,
            "active_indicators": list(self.active_indicators),
            "watch_plans": self.watcher.export_plans(),
            "watch_running": bool(getattr(self, "_watch_was_running", self.watcher.running)),
            "watch_tg": bool(self.watch_tg.get()),
            "watch_hidden": sorted(self.watch_hidden_ids),
            "watch_show": bool(getattr(self, "show_watch_on_chart", True)),
            "mirror_on": bool(self.mirror_enabled),
            "mirror_show": bool(self.mirror_show),
            "mirror_obj_show": bool(self.mirror_obj_show),
            "mirror_obj_types": dict(self.mirror_obj_types),
            "mirror_cfg": self.mirror_cfg,
        }
        if self.save_keys.get():
            for k in ("login", "password", "server", "gem_key", "claude_key", "tg_token", "tg_chat"):
                data[k] = c[k]
        try:
            SETTINGS_PATH.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
            self.lbl_status.config(text="💾 تم حفظ الإعدادات")
        except Exception as e:
            error_ar(f"❌ تعذر حفظ الإعدادات: {e}")

    def _load_settings(self):
        d = {}
        if SETTINGS_PATH.exists():
            try:
                d = json.loads(SETTINGS_PATH.read_text(encoding="utf-8"))
            except Exception:
                d = {}
        self.v["symbol"].set(d.get("symbol") or "XAUUSD")
        self.v["provider"].set(d.get("provider") if d.get("provider") in PROVIDERS else PROV_GEMINI)
        self.v["gem_model"].set(d.get("gem_model") or GEMINI_DEFAULT_MODEL)
        self.v["claude_model"].set(d.get("claude_model") or CLAUDE_DEFAULT_MODEL)
        self.v["tg_mode"].set(d.get("tg_mode") if d.get("tg_mode") in ("يدوي", "تلقائي") else "يدوي")
        self.v["br_code"].set(d.get("br_code") or DEFAULT_PAIR_CODE)
        self.v["br_fb_url"].set(d.get("br_fb_url") or DEFAULT_FB_URL)
        self.v["br_fb_secret"].set(d.get("br_fb_secret") or DEFAULT_FB_API_KEY)
        self.br_fb_on.set(bool(d.get("br_fb_on", True)))
        self.ind_folder = d.get("ind_folder") or ""
        EXTRA_IND_ROOTS[:] = [self.ind_folder] if self.ind_folder else []
        if d.get("chart_tf") in TF_MAP:
            self.chart_tf = d["chart_tf"]
            self._update_chart_tf_buttons()
        if isinstance(d.get("active_indicators"), list):
            self.active_indicators = list(d["active_indicators"])
            self._render_indicator_chips()
        self.chain.set(bool(d.get("chain", False)))
        self.mirror_show = bool(d.get("mirror_show", True))
        self.mirror_obj_show = bool(d.get("mirror_obj_show", True))
        if isinstance(d.get("mirror_obj_types"), dict):
            self.mirror_obj_types.update({k: bool(v) for k, v in d["mirror_obj_types"].items()})
        if isinstance(d.get("mirror_cfg"), dict):
            self.mirror_cfg = d["mirror_cfg"]
        self.mirror_enabled = bool(d.get("mirror_on", False))
        _MIRROR_FLAG[0] = self.mirror_enabled
        self.watch_hidden_ids = set(d.get("watch_hidden") or [])
        self.show_watch_on_chart = bool(d.get("watch_show", True))
        self._update_mirror_btns()
        self._apply_watch_vis_btn()
        try:
            self.watcher.import_plans(d.get("watch_plans"))
            self.watch_tg.set(bool(d.get("watch_tg", True)))
            self.refresh_watch_tree()
            if d.get("watch_running") and self.watcher.has_active():
                self.after(2500, self.watcher.start)
                self.after(2700, self.watch_update_status)
        except Exception as e:
            logger.error("watch load: %s", e)
        self.save_keys.set(bool(d.get("save_keys", False)))
        for k in ("login", "password", "server", "gem_key", "claude_key", "tg_token", "tg_chat"):
            if d.get(k):
                self.v[k].set(d[k])
        tfs = d.get("tfs")
        if isinstance(tfs, dict):
            for n, val in tfs.items():
                if n in self.tf_vars:
                    self.tf_vars[n].set(bool(val))
        sym = self.v["symbol"].get()
        self.prompt_symbol = sym
        prompts = d.get("prompts") or default_prompts(sym)
        old_line6 = "6. اكتب الإجابة بالعربية وبتنسيق مرتب: عناوين، قوائم نقطية، وجدول مختصر للصفقة."
        new_line6 = "6. اكتب الإجابة بالعربية وبتنسيق مرتب: عناوين، قوائم نقطية، وجدول مختصر للصفقة، واجعل النتيجة النهائية وتفاصيل الصفقة داخل تعليمة (Code Block) واضحة وجاهزة للنسخ بضغطة واحدة."
        if old_line6 in prompts:
            prompts = prompts.replace(old_line6, new_line6)
        self._set_box(self.prompt_text, prompts)
        self.prompt_text.tag_add("rtl", "1.0", "end")
        self._on_provider_change()

    def on_close(self):
        try:
            self._watch_was_running = self.watcher.running
            self.watcher.stop()
        except Exception:
            pass
        try:
            self.chart_active = False
            self.chart_stop_ev.set()
            self.chart_wake_ev.set()
        except Exception:
            pass
        try:
            if self.cancel_token is not None:
                self.cancel_token.cancel()
        except Exception:
            pass
        try:
            self.bridge.stop()
        except Exception:
            pass
        try:
            self.save_settings()
        except Exception:
            pass
        try:
            mt5.shutdown()
        except Exception:
            pass
        self.destroy()


if __name__ == "__main__":
    App().mainloop()