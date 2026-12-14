"""模擬器離線測「複製」按鈕：不配對、不連正式後端，通知內容全是假的。"""
import json, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path("shots"); OUT.mkdir(exist_ok=True); PKG = "app.xiaotongzhi"; fails = []
def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=90); return r.stdout if binary else (r.stdout + r.stderr).decode("utf-8", "replace")
def sh(c): return adb("shell", c)
def shot(n): time.sleep(1.2); (OUT / f"{n}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))
def check(n, ok, extra=""):
    print("✔" if ok else "✖", n, extra)
    if not ok: fails.append(n)
def nodes():
    for _ in range(4):
        sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml")
        try: return list(ET.fromstring(x[x.index("<?xml"):]).iter("node"))
        except Exception: time.sleep(1)
    return []
def texts(): return [n.get(k) or "" for n in nodes() for k in ("text", "content-desc")]
def tap(text, exact=True, wait=15, must=True):
    end = time.time() + wait
    while time.time() < end:
        for n in nodes():
            if any(v == text or (not exact and text in v) for v in (n.get("text") or "", n.get("content-desc") or "")):
                a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds"))); sh(f"input tap {(a+c)//2} {(b+d)//2}"); time.sleep(1); return True
        time.sleep(1)
    if must: check(f"找得到「{text}」", False)
    return False
def push(i, cat, title, body, at):
    """假裝雲端推播送到：直接丟給 Firebase 的接收器，走 App 真正的收通知流程。"""
    q = lambda s: "'" + s + "'"
    return sh(f"am broadcast -a com.google.android.c2dm.intent.RECEIVE -n {PKG}/com.google.firebase.iid.FirebaseInstanceIdReceiver "
              f"--es google.message_id {i} --es type notice --es id {i} --es category {cat} --es title {q(title)} --es body {q(body)} --es createdAt {at}")
def on_shade(title): return title in sh("dumpsys notification --noredact").split("mArchive")[0]
def pasted():
    """開「新增提醒」把剪貼簿貼進去，看真的貼出什麼。"""
    sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(2); tap("提醒"); tap("新增提醒"); time.sleep(1); tap("要提醒什麼？")
    sh("input keyevent 279"); time.sleep(1.5); t = texts(); shot(f"貼上-{int(time.time())}"); sh("input keyevent 111"); sh("input keyevent 4"); time.sleep(1); return t

print(adb("root")); time.sleep(4); adb("wait-for-device")
sh("svc wifi disable; svc data disable; cmd locale set-app-locales app.xiaotongzhi --locales zh-TW")
print(adb("install", "-r", sys.argv[1])); sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(4); sh(f"am force-stop {PKG}")
Path("state.json").write_text(json.dumps(dict(notices=[], reminders=[], ops=[], shown=[], token="fake", pairedAt=1)))
d = f"/data/data/{PKG}/files"; adb("push", "state.json", f"{d}/state.json"); sh(f"chown $(stat -c %u:%g {d}) {d}/state.json; restorecon {d}/state.json")
sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(4); check("App 開得起來", bool(sh(f"pidof {PKG}").strip())); shot("01-開啟")
sh("input keyevent 3"); time.sleep(1)

at = int(time.mktime(time.strptime("2026-12-14 01:12", "%Y-%m-%d %H:%M"))) * 1000   # 執行機是 UTC，台灣 09:12
print(push("t1", "mingguang", "測試警報", "目前排隊 8 封", at)); time.sleep(1.5); shot("02-橫幅"); time.sleep(6)
check("收得到通知", on_shade("測試警報"))
sh("cmd statusbar expand-notifications"); time.sleep(2); shot("03-通知欄")
if not tap("複製", wait=6, must=False): tap("Expand", exact=False, wait=5, must=False); tap("複製")
shot("04-按了複製"); check("複製後通知還在", on_shade("測試警報")); sh("cmd statusbar collapse"); time.sleep(1)
t = pasted(); got = [x for x in t if "測試警報" in x]
check("通知按鈕：貼出時間、標題、內容", any("2026-12-14 09:12｜測試警報" in x and "目前排隊 8 封" in x for x in got), str(got))

push("t2", "general", "第二則", "第二則內容", at + 60_000); time.sleep(5)
sh(f"am start -W -n {PKG}/.MainActivity"); time.sleep(2)
tap("通知"); tap("第二則", exact=False); time.sleep(1); shot("05-內容頁"); tap("複製內容和時間"); sh("input keyevent 4"); time.sleep(1)
t = pasted(); check("內容頁按鈕：複製第二則", any("09:13｜第二則" in x for x in t), str([x for x in t if "第二則" in x]))
log = adb("logcat", "-d", "-b", "crash"); (OUT / "crash.txt").write_text(log, "utf-8"); check("沒有當機紀錄", PKG not in log)
print("\n失敗：" + "、".join(fails) if fails else "\n全部通過"); sys.exit(bool(fails))
