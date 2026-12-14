// 監看：每 2 分鐘問一次外部系統的狀態網址，有問題就推播。要不要算問題由對方判斷，這裡只管什麼時候響。
// Secrets：WATCH_URL、WATCH_TOKEN（沒設就不監看）。對方回 { open: 上班時間嗎, alarms: [{ key, title, body, since, on }] }
//   on=true 要通知；on=false 還沒完全好但不用通知；清單裡沒有＝好了。
import { sendNotice } from './core.js';

const AGAIN = 30 * 60e3;   // 還沒好，隔多久再提醒
const DOWN_TIMES = 2;      // 連續幾次問不到才算連不上

export async function watch(env, now = Date.now()) {
  if (!env.WATCH_URL || !env.WATCH_TOKEN) return;
  const db = env.DB;
  const rows = new Map((await db.prepare('SELECT * FROM watch').all()).results.map((r) => [r.key, r]));
  const link = new URL('/review', env.WATCH_URL).href;
  const mins = (since) => Math.max(1, Math.round((now - since) / 60e3));

  const raise = async (a) => {
    const r = rows.get(a.key);
    if (r?.sent && now - r.sent_at < AGAIN - 60e3) return;
    const n = r?.sent || 0, since = r?.sent ? r.since : a.since || now;
    await sendNotice(env, {
      category: 'mingguang', source: 'watch', link, dedupeKey: `${a.key}:${since}:${n}`,
      title: n ? `還沒好：${a.title}` : a.title, body: n ? `已經 ${mins(since)} 分鐘。${a.body}` : a.body,
    });
    await db.prepare('INSERT OR REPLACE INTO watch(key,title,since,sent_at,sent,misses) VALUES(?,?,?,?,?,0)').bind(a.key, r?.title || a.title, since, now, n + 1).run();
  };
  const clear = async (r, tell) => {
    if (tell && r.sent) await sendNotice(env, { category: 'mingguang', source: 'watch', link, dedupeKey: `${r.key}:${r.since}:ok`, title: `已恢復：${r.title}`, body: `前後約 ${mins(r.since)} 分鐘。` });
    await db.prepare('DELETE FROM watch WHERE key=?').bind(r.key).run();
  };

  let s;
  try {
    const r = await fetch(env.WATCH_URL, { headers: { 'x-ding-token': env.WATCH_TOKEN }, signal: AbortSignal.timeout(20e3) });
    if (!r.ok) throw new Error(`HTTP ${r.status}`);
    s = await r.json();
    if (!Array.isArray(s.alarms)) throw new Error('格式不對');
  } catch (e) {
    console.error('監看問不到：' + e.message);
    const r = rows.get('down'), misses = (r?.misses || 0) + 1;
    if (r?.sent || misses >= DOWN_TIMES) return raise({ key: 'down', title: '訂安網站連不上', body: '收信、讀單、打單可能都停了，請人員先手動處理。', since: r?.since || now });
    return db.prepare('INSERT OR REPLACE INTO watch(key,title,since,sent_at,sent,misses) VALUES(?,?,?,0,0,?)').bind('down', '', now, misses).run();
  }

  if (rows.has('down')) await clear(rows.get('down'), true);
  const live = new Set(s.alarms.map((a) => a.key));
  for (const r of rows.values()) if (r.key !== 'down' && !live.has(r.key)) await clear(r, s.open || r.key === 'mail');
  for (const a of s.alarms) if (a.on) await raise(a);
}
