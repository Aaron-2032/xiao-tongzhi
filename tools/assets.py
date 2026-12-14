"""產生圖示（向量）與三種內建鈴聲。改完重跑一次：python tools/assets.py"""
import math, struct, wave
from pathlib import Path

RES = Path(__file__).resolve().parent.parent / "app/src/main/res"

# ---- 向量圖示：線條粗細一致、圓角端點 ----
BELL = "M12,3.2C8.7,3.2 6.4,5.7 6.4,8.9C6.4,13.2 4.6,14.6 4.1,16.1C3.9,16.8 4.4,17.4 5.1,17.4H18.9C19.6,17.4 20.1,16.8 19.9,16.1C19.4,14.6 17.6,13.2 17.6,8.9C17.6,5.7 15.3,3.2 12,3.2Z"
CLAP = "M9.6,19.2C10,20.3 10.9,21 12,21C13.1,21 14,20.3 14.4,19.2Z"
def stroke(*paths, w=1.8):
    return "".join(f'    <path android:pathData="{p}" android:strokeColor="#FFFFFFFF" android:strokeWidth="{w}" android:strokeLineCap="round" android:strokeLineJoin="round"/>\n' for p in paths)
def fill(*paths):
    return "".join(f'    <path android:pathData="{p}" android:fillColor="#FFFFFFFF"/>\n' for p in paths)
def vec(name, inner, size=24, vp=24):
    (RES / "drawable").mkdir(parents=True, exist_ok=True)
    (RES / f"drawable/{name}.xml").write_text(
        f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{size}dp" android:height="{size}dp" android:viewportWidth="{vp}" android:viewportHeight="{vp}">\n{inner}</vector>\n', "utf-8")

def gear():
    # 8 齒：每齒由外圈與內圈交錯的點組成
    pts = []
    for k in range(8):
        for a, r in ((-13, 7.3), (-8, 9.4), (8, 9.4), (13, 7.3)):
            t = math.radians(k * 45 + a)
            pts.append((12 + r * math.sin(t), 12 - r * math.cos(t)))
    return "M" + "L".join(f"{x:.2f},{y:.2f}" for x, y in pts) + "Z"

vec("ic_bell", fill(BELL, CLAP))
vec("ic_clock", stroke("M12,3.5A8.5,8.5 0 1,1 11.99,3.5Z", "M12,7.5V12L15,14"))
vec("ic_gear", stroke(gear(), "M12,9A3,3 0 1,1 11.99,9Z"))
vec("ic_plus", stroke("M12,5V19M5,12H19", w=2.4))
vec("ic_check", stroke("M5.5,12.5L10,17L18.5,7.5", w=2.6))
vec("ic_chevron", stroke("M9,5L16,12L9,19", w=2.8))
vec("ic_box", stroke("M4,8L12,4L20,8V16L12,20L4,16Z", "M4,8L12,12L20,8M12,12V20"))

# App 圖示：藍色漸層底＋白色鈴鐺＋橘色提示點，三層分開
def group(inner, scale, dx, dy):
    return f'    <group android:scaleX="{scale}" android:scaleY="{scale}" android:translateX="{dx}" android:translateY="{dy}">\n{inner}    </group>\n'
S = 2.0
bell = group(fill(BELL, CLAP), S, 54 - 12 * S, 54 - 12.1 * S)
dot = '    <path android:pathData="M67,30.5A7.5,7.5 0 1,1 66.99,30.5Z" android:fillColor="#FFFF8D28"/>\n'
vec("ic_launcher_foreground", bell + dot, 108, 108)
vec("ic_launcher_mono", bell, 108, 108)
(RES / "drawable/ic_launcher_bg.xml").write_text(
    '<shape xmlns:android="http://schemas.android.com/apk/res/android"><gradient android:angle="270" android:startColor="#FF3DA9FF" android:endColor="#FF0070F0"/></shape>\n', "utf-8")
d = RES / "mipmap-anydpi-v26"; d.mkdir(parents=True, exist_ok=True)
(d / "ic_launcher.xml").write_text(
    '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n    <background android:drawable="@drawable/ic_launcher_bg"/>\n    <foreground android:drawable="@drawable/ic_launcher_foreground"/>\n    <monochrome android:drawable="@drawable/ic_launcher_mono"/>\n</adaptive-icon>\n', "utf-8")
for q, bg in (("values", "#F2F2F7"), ("values-night", "#000000")):
    (RES / q).mkdir(parents=True, exist_ok=True)
    parent = "android:Theme.Material.Light.NoActionBar" if q == "values" else "android:Theme.Material.NoActionBar"
    (RES / q / "theme.xml").write_text(
        f'<resources>\n    <style name="AppTheme" parent="{parent}">\n        <item name="android:windowBackground">{bg}</item>\n    </style>\n</resources>\n'.replace(f">{bg}<", ">@color/window_bg<"), "utf-8")
    (RES / q / "colors.xml").write_text(f'<resources>\n    <color name="window_bg">{bg}</color>\n</resources>\n', "utf-8")
# 圖示與鈴聲只用名稱查找，避免縮減資源時被刪掉
(RES / "raw").mkdir(exist_ok=True)
(RES / "raw/keep.xml").write_text('<resources xmlns:tools="http://schemas.android.com/tools" tools:keep="@raw/chime_*"/>\n', "utf-8")

# ---- 鈴聲：木琴／鐘聲質感，三種旋律一聽就分得出來 ----
RATE = 44100
def note(buf, start, freq, dur, vol):
    for i in range(int(dur * RATE)):
        t = i / RATE
        env = min(1, t / 0.004) * math.exp(-t * 5.2 / dur)
        s = math.sin(2 * math.pi * freq * t) + 0.35 * math.sin(2 * math.pi * freq * 2 * t) * math.exp(-t * 6) + 0.18 * math.sin(2 * math.pi * freq * 3.93 * t) * math.exp(-t * 14)
        j = int(start * RATE) + i
        if j < len(buf): buf[j] += s * env * vol
def chime(name, length, notes):
    buf = [0.0] * int(length * RATE)
    for n in notes: note(buf, *n)
    peak = max(abs(x) for x in buf)
    tail = int(0.03 * RATE)
    data = b"".join(struct.pack("<h", int(x / peak * 26000 * min(1, (len(buf) - i) / tail))) for i, x in enumerate(buf))
    with wave.open(str(RES / f"raw/{name}.wav"), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE); w.writeframes(data)
C5, E5, G5, A5, C6, D6, E6, G6 = 523.25, 659.26, 783.99, 880.0, 1046.5, 1174.66, 1318.5, 1567.98
chime("chime_mingguang", 1.3, [(0, G5, .7, .8), (.16, C6, 1.1, 1)])                                   # 兩聲往上：有新東西進來
chime("chime_reminder", 2.2, [(0, E6, .5, 1), (.18, C6, .5, .9), (.36, E6, .8, 1), (1.0, E6, .5, 1), (1.18, C6, .5, .9), (1.36, E6, .8, 1)])  # 重複兩次：要你注意
chime("chime_done", 1.6, [(0, C5, .6, .7), (.11, E5, .6, .75), (.22, G5, .7, .85), (.35, C6, 1.2, 1)])  # 上行和弦：完成
print("ok", [p.name for p in sorted((RES / "raw").iterdir())])
