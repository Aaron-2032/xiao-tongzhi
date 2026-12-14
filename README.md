# 小通知

個人用的 Android 通知 App：事件通知、定時提醒、任務做完通知。

- `app/`：Android App（Kotlin、Compose）。推播走 Firebase，提醒另存手機鬧鐘，沒網路也會響。
- `worker/`：Cloudflare Worker＋D1。部署一律用 `bash worker/cf.sh deploy`，不要直接跑 wrangler。
- 發新版：GitHub Actions 的 build 手動執行，填版本號與更新說明，手機會自動更新。

App 需要配對碼才能使用。金鑰、簽章檔、通知內容都不在這個 repo。
