// 小通知後端：配對手機、收通知、排提醒、推播。
// Secrets：FIREBASE_SA（推播）、ADMIN_TOKEN（Claude Code 與管理）、MCP_TOKEN（連接器網址）。
import { applyOp, Bad, CATEGORIES, nudge, saveReminder, sendNotice, sha, snapshot, tick } from './core.js';
import { handleMcp } from './mcp.js';
import { parseDue } from './time.js';
import { watch } from './watch.js';

const bearer = (req) => (req.headers.get('Authorization') || '').replace(/^Bearer /, '');
const hex = (n) => [...crypto.getRandomValues(new Uint8Array(n))].map((b) => b.toString(16).padStart(2, '0')).join('');
const same = async (a, b) => !!a && !!b && (await sha(a)) === (await sha(b));

async function body(req) {
  const t = await req.text();
  if (t.length > 200_000) throw new Bad('內容太大', 413);
  let j;
  try { j = JSON.parse(t || '{}'); } catch { throw new Bad('JSON 格式不對'); }
  return j && typeof j === 'object' ? j : {};
}

async function pair(env, b) {
  const now = Date.now();
  const f = await env.DB.prepare('SELECT COUNT(*) c FROM pair_failures WHERE at>?').bind(now - 3600e3).first();
  if (f.c >= 10) throw new Bad('輸入錯誤太多次，請一小時後再試', 429);
  const hit = await env.DB.prepare('DELETE FROM pair_codes WHERE code_hash=? AND expires_at>?')
    .bind(await sha(String(b.code || '').replace(/\D/g, '')), now).run();
  if (!hit.meta.changes) {
    await env.DB.prepare('INSERT INTO pair_failures(at) VALUES(?)').bind(now).run();
    throw new Bad('配對碼不對或已過期', 403);
  }
  const token = hex(32), id = crypto.randomUUID();
  await env.DB.prepare('INSERT INTO devices(id,name,token_hash,fcm_token,created_at,last_seen) VALUES(?,?,?,?,?,?)')
    .bind(id, String(b.name || 'Android').slice(0, 60), await sha(token), b.fcmToken || null, now, now).run();
  return { deviceId: id, deviceToken: token };
}

async function admin(req, env, key) {
  if (key === 'POST /admin/pair-code') {
    const code = String(crypto.getRandomValues(new Uint32Array(1))[0] % 1e8).padStart(8, '0');
    const exp = Date.now() + 24 * 3600e3;
    await env.DB.prepare('INSERT OR REPLACE INTO pair_codes(code_hash,expires_at) VALUES(?,?)').bind(await sha(code), exp).run();
    return { code, expiresAt: exp };
  }
  if (key === 'POST /admin/senders') {
    const b = await body(req);
    if (!b.name || !Object.hasOwn(CATEGORIES, b.category || '')) throw new Bad('缺少 name 或 category');
    const token = hex(32);
    await env.DB.prepare('INSERT INTO senders(token_hash,name,category,created_at) VALUES(?,?,?,?)')
      .bind(await sha(token), b.name, b.category, Date.now()).run();
    return { token };
  }
  if (key === 'POST /admin/remind') {
    const b = await body(req);
    let due = b.dueAt;
    if (!due) try { due = parseDue(b.when); } catch (e) { throw new Bad(e.message); }
    const r = await saveReminder(env, { title: b.title, body: b.body, repeat: b.repeat, dueAt: due });
    await nudge(env);
    return r;
  }
  if (key === 'GET /admin/state') {
    const { results } = await env.DB.prepare('SELECT id,name,fcm_token IS NOT NULL ready,created_at,last_seen FROM devices').all();
    return { devices: results, ...(await snapshot(env)) };
  }
  throw new Bad('Not Found', 404);
}

async function route(req, env) {
  const { pathname: p } = new URL(req.url);
  const key = `${req.method} ${p}`;
  if (key === 'GET /health') return { ok: true };
  if (p.startsWith('/mcp/')) return (await same(p.slice(5), env.MCP_TOKEN)) ? handleMcp(req, env) : new Response('Not Found', { status: 404 });
  if (key === 'POST /v1/pair') return pair(env, await body(req));

  const tok = bearer(req);
  if (!tok) throw new Bad('未授權', 401);
  const isAdmin = await same(tok, env.ADMIN_TOKEN);

  if (p.startsWith('/admin/')) {
    if (!isAdmin) throw new Bad('未授權', 401);
    return admin(req, env, key);
  }
  if (key === 'POST /v1/notify') {
    const b = await body(req);
    const n = { category: b.category, title: b.title, body: b.body, link: b.link, dedupeKey: b.dedupeKey };
    if (isAdmin) return sendNotice(env, { ...n, source: 'admin' });
    const s = await env.DB.prepare('SELECT * FROM senders WHERE token_hash=?').bind(await sha(tok)).first();
    if (!s) throw new Bad('未授權', 401);
    return sendNotice(env, { ...n, category: s.category, source: s.name });   // 外部系統只能發自己的分類
  }

  // 以下為手機
  const dev = await env.DB.prepare('SELECT id FROM devices WHERE token_hash=?').bind(await sha(tok)).first();
  if (!dev) throw new Bad('這支手機還沒配對', 401);
  if (key === 'POST /v1/sync') {
    const b = await body(req);
    await env.DB.prepare('UPDATE devices SET last_seen=?, fcm_token=COALESCE(?,fcm_token) WHERE id=?').bind(Date.now(), b.fcmToken || null, dev.id).run();
    for (const op of Array.isArray(b.ops) ? b.ops.slice(0, 100) : []) {
      try { await applyOp(env, op); } catch (e) { if (!(e instanceof Bad)) throw e; }   // 壞掉的單筆不擋後面的
    }
    return snapshot(env);
  }
  if (key === 'POST /v1/test') return sendNotice(env, { category: 'general', title: '測試通知', body: '收到這則就代表推播正常。', source: 'device' });
  if (key === 'POST /v1/unpair') {
    await env.DB.prepare('DELETE FROM devices WHERE id=?').bind(dev.id).run();
    return { ok: true };
  }
  throw new Bad('Not Found', 404);
}

export default {
  async fetch(req, env) {
    try {
      const r = await route(req, env);
      return r instanceof Response ? r : Response.json(r);
    } catch (e) {
      if (e instanceof Bad) return Response.json({ error: e.message }, { status: e.status });
      console.error(e.message);   // 只記錯誤，不記通知內容
      return Response.json({ error: '伺服器錯誤' }, { status: 500 });
    }
  },
  async scheduled(event, env) {
    // 監看出錯不能影響提醒
    const w = new Date(event?.scheduledTime ?? 0).getUTCMinutes() % 2 === 0 ? watch(env).catch((e) => console.error('監看：' + e.message)) : null;
    await tick(env);
    await w;
  },
};
