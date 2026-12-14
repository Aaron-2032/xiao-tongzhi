import { push } from './fcm.js';
import { nextDue, REPEATS } from './time.js';

export const CATEGORIES = { mingguang: '明光', reminder: '提醒', done: '做完', general: '一般' };
const MAX_LATE = 24 * 3600e3;   // 推播失敗最多補送一天
const clip = (s, n) => String(s ?? '').trim().slice(0, n);

export class Bad extends Error { constructor(m, status = 400) { super(m); this.status = status; } }

export async function sha(s) {
  const h = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(s));
  return [...new Uint8Array(h)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

export async function sendNotice(env, n, { pushNow = true } = {}) {
  const category = n.category || 'general';
  if (!Object.hasOwn(CATEGORIES, category)) throw new Bad('沒有這個分類');
  const title = clip(n.title, 120);
  if (!title) throw new Bad('缺少標題');
  const link = n.link ? clip(n.link, 500) : null;
  if (link && !/^https:\/\//.test(link)) throw new Bad('連結必須是 https');
  const id = n.id || (n.dedupeKey ? 'k_' + (await sha(`${n.source || ''}:${n.dedupeKey}`)).slice(0, 32) : crypto.randomUUID());
  const r = await env.DB.prepare(
    'INSERT OR IGNORE INTO notices(id,category,title,body,link,source,created_at,push_state) VALUES(?,?,?,?,?,?,?,?)'
  ).bind(id, category, title, clip(n.body, 800), link, n.source || null, n.createdAt || Date.now(), pushNow ? 'pending' : 'sent').run();
  if (!r.meta.changes) return { id, duplicate: true };
  return { id, ...(pushNow ? await deliver(env, id) : {}) };
}

async function deliver(env, id) {
  const n = await env.DB.prepare('SELECT * FROM notices WHERE id=?').bind(id).first();
  let res;
  try {
    res = await push(env, {
      type: 'notice', id: n.id, category: n.category, title: n.title, body: n.body,
      link: n.link || '', createdAt: String(n.created_at),
    });
  } catch (e) { res = { devices: 0, sent: 0, error: e.message }; }
  await env.DB.prepare('UPDATE notices SET push_state=?, push_attempts=push_attempts+1, push_error=? WHERE id=?')
    .bind(res.sent ? 'sent' : 'pending', res.error, id).run();
  return res;
}

export async function saveReminder(env, r) {
  const title = clip(r?.title, 120);
  if (!title) throw new Bad('缺少提醒內容');
  const due = Number(r.dueAt);
  if (!Number.isFinite(due) || due <= 0) throw new Bad('缺少提醒時間');
  const repeat = r.repeat || 'none';
  if (!REPEATS.includes(repeat)) throw new Bad('沒有這個重複方式');
  const id = r.id || crypto.randomUUID();
  if (!/^[\w-]{8,64}$/.test(id)) throw new Bad('編號格式不對');
  const now = Date.now();
  await env.DB.prepare(
    `INSERT INTO reminders(id,title,body,due_at,repeat,status,created_at,updated_at) VALUES(?,?,?,?,?,'pending',?,?)
     ON CONFLICT(id) DO UPDATE SET title=excluded.title, body=excluded.body, due_at=excluded.due_at,
       repeat=excluded.repeat, status='pending', updated_at=excluded.updated_at`
  ).bind(id, title, clip(r.body, 800), due, repeat, now, now).run();
  return { id, title, dueAt: due, repeat };
}

export async function cancelReminder(env, id) {
  const r = await env.DB.prepare("UPDATE reminders SET status='cancelled', updated_at=? WHERE id=? AND status='pending'")
    .bind(Date.now(), id).run();
  return r.meta.changes > 0;
}

export const noticeIdOf = (reminderId, due) => `r_${reminderId}_${due}`;

/**
 * 讓提醒到期：先寫紀錄、再推進到下一次。
 * 紀錄編號固定，重跑不會重複；手機本機已響過同一個編號時也會自動略過。
 */
async function fire(env, r, pushNow) {
  await sendNotice(env, {
    id: noticeIdOf(r.id, r.due_at), category: 'reminder', title: r.title, body: r.body, source: 'reminder', createdAt: r.due_at,
  }, { pushNow });
  const next = nextDue(r.due_at, r.repeat, Date.now());
  await env.DB.prepare(
    "UPDATE reminders SET due_at=?, status=?, updated_at=? WHERE id=? AND status='pending' AND due_at=?"
  ).bind(next ?? r.due_at, next ? 'pending' : 'sent', Date.now(), r.id, r.due_at).run();
}

export async function tick(env) {
  const now = Date.now();
  // 先挑出要補送的，避免跟本輪剛送的重疊：前幾次每分鐘，之後每 15 分鐘
  const { results: retry } = await env.DB.prepare(
    "SELECT id, push_attempts a FROM notices WHERE push_state='pending' AND created_at BETWEEN ? AND ? ORDER BY created_at LIMIT 20"
  ).bind(now - MAX_LATE, now - 50e3).all();
  const { results: due } = await env.DB.prepare("SELECT * FROM reminders WHERE status='pending' AND due_at<=? ORDER BY due_at LIMIT 20").bind(now).all();
  for (const r of due) await fire(env, r, true);
  const m = new Date(now).getUTCMinutes();
  for (const n of retry) if (n.a < 5 || m % 15 === 0) await deliver(env, n.id);
  if (new Date(now).getUTCHours() === 19 && m === 0) {   // 台灣凌晨三點清舊資料
    await env.DB.batch([
      env.DB.prepare('DELETE FROM notices WHERE created_at<?').bind(now - 180 * 86400e3),
      env.DB.prepare("DELETE FROM reminders WHERE status<>'pending' AND updated_at<?").bind(now - 180 * 86400e3),
      env.DB.prepare('DELETE FROM pair_codes WHERE expires_at<?').bind(now),
      env.DB.prepare('DELETE FROM pair_failures WHERE at<?').bind(now - 86400e3),
    ]);
  }
}

/** 手機送來的操作；可重複執行，離線補送也安全。 */
export async function applyOp(env, op) {
  const now = Date.now();
  switch (op?.op) {
    case 'saveReminder': return saveReminder(env, op.reminder);
    case 'cancelReminder': return cancelReminder(env, String(op.id));
    case 'readAll':
      return env.DB.prepare('UPDATE notices SET read_at=? WHERE read_at IS NULL AND created_at<=?').bind(now, Number(op.before) || now).run();
    case 'shown': case 'read': case 'done': case 'undone': {
      const id = String(op.id);
      // 手機先響、雲端還沒跑到：補上紀錄，但不再推播
      const m = /^r_([\w-]+)_(\d+)$/.exec(id);
      if (m) {
        const r = await env.DB.prepare("SELECT * FROM reminders WHERE id=? AND due_at=? AND status='pending'").bind(m[1], +m[2]).first();
        if (r && r.due_at <= now + 60e3) await fire(env, r, false);
      }
      if (op.op === 'shown') return null;
      const set = {
        undone: 'done_at=NULL',
        done: `done_at=COALESCE(done_at,${now}), read_at=COALESCE(read_at,${now})`,
        read: `read_at=COALESCE(read_at,${now})`,
      }[op.op];
      return env.DB.prepare(`UPDATE notices SET ${set} WHERE id=?`).bind(id).run();
    }
    case 'deleteNotice':
      return env.DB.prepare('DELETE FROM notices WHERE id=?').bind(String(op.id)).run();
    default: throw new Bad('不認得的操作');
  }
}

export async function snapshot(env) {
  const [n, r] = await env.DB.batch([
    env.DB.prepare('SELECT id,category,title,body,link,created_at createdAt,read_at readAt,done_at doneAt FROM notices ORDER BY created_at DESC LIMIT 200'),
    env.DB.prepare("SELECT id,title,body,due_at dueAt,repeat FROM reminders WHERE status='pending' ORDER BY due_at LIMIT 200"),
  ]);
  return { notices: n.results, reminders: r.results, serverTime: Date.now() };
}

/** 提醒清單有變時，請手機在背景更新本機鬧鐘。 */
export const nudge = (env) => push(env, { type: 'sync' }, { high: false, ttl: 3600 }).catch(() => null);
