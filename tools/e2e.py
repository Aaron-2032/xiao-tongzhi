"""在模擬器上操作正式版 App 並截圖。只用測試資料；截圖會公開，正式使用後不要拿真實資料跑。"""
import os, re, subprocess, sys, time
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path("shots"); OUT.mkdir(exist_ok=True)
PKG = "app.xiaotongzhi"
fails = []

def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=90)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")
def sh(c): return adb("shell", c)
def shot(name):
    time.sleep(1.2); (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True)); print("截圖", name)
def nodes():
    for _ in range(4):
        sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml")
        try: return list(ET.fromstring(x[x.index("<?xml"):]).iter("node"))
        except Exception: time.sleep(1)
    return []
def find(text, exact=True):
    for n in nodes():
        for k in ("text", "content-desc"):
            v = n.get(k) or ""
            if v == text or (not exact and text in v):
                a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds"))); return (a + c) // 2, (b + d) // 2
def tap(text, exact=True, wait=15):
    end = time.time() + wait
    while time.time() < end:
        p = find(text, exact)
        if p: sh(f"input tap {p[0]} {p[1]}"); time.sleep(1); return True
        time.sleep(1)
    check(f"找得到「{text}」", False); return False
def tab(text):
    """點下方分頁列（畫面上可能有同名的列）。"""
    for n in reversed(nodes()):
        a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds")))
        if text in ((n.get("text") or ""), (n.get("content-desc") or "").split("，")[0]) and b > 2400 * 0.85:
            sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(1); return
    check(f"找得到分頁「{text}」", False)
def check(name, ok, extra=""):
    print("✔" if ok else "✖", name, extra)
    if not ok: fails.append(name)
def wait(f, secs, step=3):
    end = time.time() + secs
    while time.time() < end:
        r = f()
        if r: return r
        time.sleep(step)
def shown():
    """目前通知欄裡小通知的標題與頻道。"""
    d = sh("dumpsys notification --noredact"); d = d.split("mArchive")[0]
    out = []
    for rec in re.split(r"\n\s+NotificationRecord\(", d)[1:]:
        if f"pkg={PKG}" not in rec: continue
        t = re.search(r"android\.title=String \((.*)\)", rec); ch = re.search(r"channel=(\w+)", rec)
        out.append((t.group(1) if t else "?", ch.group(1) if ch else "?"))
    return out
def alive(): return sh(f"pidof {PKG}").strip()

sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 1")
sh("cmd locale set-app-locales app.xiaotongzhi --locales zh-TW")
print(adb("install", "-r", sys.argv[1]))
sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(5)
check("App 開得起來", bool(alive()))
shot("01-配對")

tap("配對碼")
sh(f"input text {os.environ['E2E_CODE']}"); time.sleep(1); sh("input keyevent 111")
tap("配對")
check("配對成功", bool(wait(lambda: find("設定"), 60)))
shot("02-通知")

sh("input keyevent 3")   # 回桌面，確認 App 不在畫面上也收得到
got = wait(lambda: [x for x in shown() if x[1] == "mingguang"], 180)
check("雲端推播：App 不在畫面上也收到", bool(got), str(got))
sh("cmd statusbar expand-notifications"); shot("03-通知欄"); time.sleep(8); tap("Clear all"); sh("cmd statusbar collapse")

got = wait(lambda: [x for x in shown() if x[1] == "reminder"], 420)
check("定時提醒準時跳出", bool(got), f"{got} {time.strftime('%H:%M:%S')}")
time.sleep(75)   # 等雲端那一次推播也進來，確認沒有重複
rs = [x for x in shown() if x[1] == "reminder"]
check("同一則提醒沒有重複", len(rs) == 1, str(rs))

sh("cmd statusbar expand-notifications"); time.sleep(1); shot("04-提醒通知")
if got:
    if tap("完成"):
        time.sleep(3)
        check("按「完成」後通知消失", not [x for x in shown() if x[1] == "reminder"])
sh("cmd statusbar collapse")

sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(3)
shot("05-通知清單")
tap("銷貨紀錄", exact=False); time.sleep(1); shot("06-通知內容"); sh("input keyevent 4"); time.sleep(1)
tab("提醒"); shot("07-提醒清單")
tap("新增提醒"); time.sleep(1.5); shot("08-新增提醒")
tap("要提醒什麼？"); sh("input text Test"); sh("input keyevent 111"); time.sleep(1)
p = find("明早 9 點");
if p: sh(f"input tap {p[0]} {p[1]}"); time.sleep(2)
shot("09-填好提醒"); tap("儲存"); time.sleep(1)
check("新提醒出現在清單", bool(find("Test")) and bool(find("9:00")))
shot("10-提醒已新增")
tab("設定"); shot("11-設定")
sh("input swipe 500 1500 500 500 300"); shot("12-設定下半")
tap("傳一則測試通知")
check("App 內測試通知送得到", bool(wait(lambda: [x for x in shown() if x[0] == "測試通知"], 60)))
sh("input swipe 500 500 500 1500 300"); tap("明光"); time.sleep(3); shot("13-系統鈴聲頁"); sh("input keyevent 4"); time.sleep(1)

sh(f"am start -W -n {PKG}/.MainActivity"); tab("通知"); tap("全部已讀"); time.sleep(3)
check("全部已讀後通知欄也清空", not shown(), str(shown()))
sh("cmd uimode night yes"); time.sleep(3)
sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(2)
for i, t in enumerate(("通知", "提醒", "設定")): tab(t); shot(f"2{i}-深色{t}")
tab("提醒"); tap("新增提醒"); time.sleep(1); shot("23-深色新增"); sh("input keyevent 4")

if len(sys.argv) > 2:   # 從舊版按「檢查更新」升級到 GitHub 上的最新版
    old = re.search(r"versionCode=(\d+)", sh(f"dumpsys package {PKG}")).group(1)
    sh(f"appops set {PKG} REQUEST_INSTALL_PACKAGES allow")
    tab("設定"); sh("input swipe 500 1500 500 500 300"); time.sleep(1)
    tap("檢查"); time.sleep(4); shot("30-有新版"); tap("下載並安裝")
    def upgraded(): return re.search(r"versionCode=(\d+)", sh(f"dumpsys package {PKG}")).group(1) != old
    ok = wait(upgraded, 40)
    print("不用按確認就更新了" if ok else "系統要求確認")
    if not ok:
        shot("31-更新確認")
        for b in ("Update", "更新", "Install"):
            if find(b): tap(b); break
        ok = wait(upgraded, 60)
    check("App 自己更新成功", bool(ok), sh(f"dumpsys package {PKG} | grep version").strip())
    sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(4)
    check("更新後還是配對狀態", bool(find("設定"))); shot("32-更新後")

log = adb("logcat", "-d", "-b", "crash"); (OUT / "crash.txt").write_text(log, "utf-8")
check("沒有當機紀錄", PKG not in log)
print("\n失敗：" + "、".join(fails) if fails else "\n全部通過"); sys.exit(bool(fails))
