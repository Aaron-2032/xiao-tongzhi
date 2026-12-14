// 用 node:sqlite 假扮 D1、攔截對 Google 的連線，跑完整流程。
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { generateKeyPairSync } from 'node:crypto';
import app from '../src/index.js';
import { watch } from '../src/watch.js';
import { fmt, nextDue, parseDue } from '../src/time.js';

function d1() {
  const db = new DatabaseSync(':memory:');
  db.exec(readFileSync(new URL('../schema.sql', import.meta.url), 'utf8'));
  const prepare = (sql, args = []) => ({
    bind: (...a) => prepare(sql, a),
    first: async () => db.prepare(sql).get(...args) ?? null,
    all: async () => ({ results: db.prepare(sql).all(...args) }),
    run: async () => ({ meta: { changes: Number(db.prepare(sql).run(...args).changes) } }),
  });
  return { prepare, batch: async (l) => Promise.all(l.map((s) => s.all())) };
}

const pem = generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey.export({ type: 'pkcs8', format: 'pem' });
function setup() {
  const env = { DB: d1(), ADMIN_TOKEN: 'adm', MCP_TOKEN: 'mcp', FIREBASE_SA: JSON.stringify({ project_id: 'p', client_email: 'x@y', private_key: pem }) };
  const pushes = []; const st = { fail: false };
  globalThis.fetch = async (url, o) => {
    if (String(url).includes('oauth2')) return Response.json({ access_token: 't', expires_in: 3600 });
    if (st.fail) return new Response('down', { status: 503 });
    pushes.push(JSON.parse(o.body).message); return Response.json({});
  };
  const call = async (path, b, tok = 'adm', method = 'POST') => {
    const r = await app.fetch(new Request('https://w' + path, {
      method, headers: tok ? { Authorization: `Bearer ${tok}` } : {}, body: method === 'POST' ? JSON.stringify(b || {}) : undefined,
    }), env);
    return { status: r.status, j: await r.json().catch(() => null) };
  };
  const pairUp = async () => {
    const { j } = await call('/admin/pair-code');
    return (await call('/v1/pair', { code: j.code, name: 'S', fcmToken: 'f1' }, null)).j.deviceToken;
  };
  return { env, pushes, st, call, pairUp, tick: () => app.scheduled(null, env) };
}

test('配對碼只能用一次，錯太多次會鎖', async () => {
  const { call } = setup();
  const { j } = await call('/admin/pair-code');
  assert.match(j.code, /^\d{8}$/);
  assert.equal((await call('/v1/pair', { code: j.code }, null)).status, 200);
  assert.equal((await call('/v1/pair', { code: j.code }, null)).status, 403);
  for (let i = 0; i < 9; i++) await call('/v1/pair', { code: '1' }, null);
  assert.equal((await call('/v1/pair', { code: '1' }, null)).status, 429);
});

test('權限：沒權杖、錯權杖、手機都不能碰管理功能', async () => {
  const { call, pairUp } = setup(); const dev = await pairUp();
  for (const t of [null, 'bad', dev]) assert.equal((await call('/admin/pair-code', {}, t)).status, 401);
  assert.equal((await call('/v1/notify', { title: 'x' }, dev)).status, 401);
  assert.equal((await call('/v1/sync', {}, 'bad')).status, 401);
  assert.equal((await call('/mcp/wrong', {})).status, 404);
});

test('外部系統只能發自己的分類；同一把 key 不重複發', async () => {
  const { call, pairUp, pushes } = setup(); await pairUp();
  const { j } = await call('/admin/senders', { name: 'dingan', category: 'mingguang' });
  await call('/v1/notify', { title: '已上傳銷貨紀錄', category: 'done', dedupeKey: 'a' }, j.token);
  const again = await call('/v1/notify', { title: '已上傳銷貨紀錄', dedupeKey: 'a' }, j.token);
  assert.equal(again.j.duplicate, true);
  assert.equal(pushes.length, 1);
  assert.equal(pushes[0].data.category, 'mingguang');
  assert.equal(pushes[0].android.priority, 'HIGH');
});

test('提醒到期只推一次；重複提醒會排下一次', async () => {
  const { call, pairUp, pushes, tick } = setup(); const dev = await pairUp();
  const due = Date.now() - 1000;
  await call('/v1/sync', { ops: [{ op: 'saveReminder', reminder: { id: 'rem-00001', title: 'A', dueAt: due, repeat: 'daily' } }] }, dev);
  await tick(); await tick();
  const got = pushes.filter((p) => p.data.type === 'notice');
  assert.equal(got.length, 1);
  assert.equal(got[0].data.id, `r_rem-00001_${due}`);
  assert.equal((await call('/v1/sync', {}, dev)).j.reminders[0].dueAt, due + 86400e3);
});

test('手機先響並按完成：雲端補紀錄、不再推播', async () => {
  const { call, pairUp, pushes, tick } = setup(); const dev = await pairUp();
  const due = Date.now();
  const s = (await call('/v1/sync', { ops: [
    { op: 'saveReminder', reminder: { id: 'rem-00002', title: 'B', dueAt: due } },
    { op: '亂七八糟' }, null,
    { op: 'done', id: `r_rem-00002_${due}` }] }, dev)).j;
  await tick();
  assert.equal(pushes.length, 0);
  assert.equal(s.reminders.length, 0);
  assert.ok(s.notices[0].doneAt);
});

test('推播失敗會補送', async () => {
  const { env, call, pairUp, pushes, st, tick } = setup(); await pairUp();
  st.fail = true;
  assert.equal((await call('/v1/notify', { title: 'x' })).j.sent, 0);
  st.fail = false;
  await env.DB.prepare('UPDATE notices SET created_at=created_at-60000').run();
  await tick(); await tick();
  assert.equal(pushes.length, 1);
});

test('MCP 設提醒、列出、取消', async () => {
  const { call, pairUp } = setup(); await pairUp();
  const tool = async (name, args = {}) => (await call('/mcp/mcp', { jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name, arguments: args } })).j.result;
  const t = await tool('xiaotongzhi_remind', { title: '討論報價', when: '2099-01-02 20:00' });
  assert.match(t.content[0].text, /2099-01-02（五）20:00/);
  const id = /編號 ([\w-]+)/.exec(t.content[0].text)[1];
  assert.match((await tool('xiaotongzhi_list')).content[0].text, /討論報價/);
  assert.equal((await tool('xiaotongzhi_cancel', { id })).content[0].text, '已取消。');
  assert.equal((await tool('xiaotongzhi_remind', { title: 'x', when: '2020-01-01 08:00' })).isError, true);
});

test('時間計算', () => {
  const d = parseDue('2026-12-18 20:00'); // 週五
  assert.equal(fmt(nextDue(d, 'weekdays', d)), '2026-12-21（一）20:00');
  assert.equal(fmt(nextDue(d, 'weekly', d + 8 * 86400e3)), '2027-01-01（五）20:00');
  const j = parseDue('2027-01-31 09:00');
  assert.equal(fmt(nextDue(j, 'monthly', j)), '2027-02-28（日）09:00');
  assert.equal(nextDue(d, 'none', d), null);
  assert.equal(parseDue('2026-12-14T20:00:00+08:00'), parseDue('2026-12-14 20:00'));
});

test('監看：響一次、30 分鐘再提醒、恢復通知、連不上要連續兩次', async () => {
  const { env, pairUp, pushes } = setup(); await pairUp();
  Object.assign(env, { WATCH_URL: 'https://watch.test/api/health', WATCH_TOKEN: 'w' });
  let reply; const google = globalThis.fetch;
  globalThis.fetch = async (url, o) => {
    if (!String(url).startsWith('https://watch.test')) return google(url, o);
    assert.equal(o.headers['x-ding-token'], 'w');
    return reply ? Response.json(reply) : new Response('x', { status: 500 });
  };
  const M = 60e3; let now = Date.now();
  const step = async (r, min = 2) => { reply = r; now += min * M; const n = pushes.length; await watch(env, now); return pushes.slice(n).map((p) => p.data.title); };
  const jam = (on) => ({ open: true, alarms: [{ key: 'jam', title: '塞車', body: 'b', since: now, on }] });
  const ok = { open: true, alarms: [] };
  assert.deepEqual(await step(ok), []);
  assert.deepEqual(await step(jam(false)), []);
  assert.deepEqual(await step(jam(true)), ['塞車']);
  assert.deepEqual(await step(jam(true)), []);
  assert.deepEqual(await step(jam(false)), []);          // 門檻附近來回不重響、也不說恢復
  assert.deepEqual(await step(jam(true)), []);
  assert.deepEqual(await step(jam(true), 26), ['還沒好：塞車']);
  assert.deepEqual(await step(ok), ['已恢復：塞車']);
  assert.deepEqual(await step(jam(true)), ['塞車']);       // 好了又壞：重新算一次
  assert.deepEqual(await step({ open: false, alarms: [] }), []);   // 下班後恢復不吵
  assert.deepEqual(await step(null), []);
  assert.deepEqual(await step(ok), []);                  // 只斷一次不算
  assert.deepEqual(await step(null), []);
  assert.deepEqual(await step(null), ['訂安網站連不上']);
  assert.deepEqual(await step(null), []);
  assert.deepEqual(await step(ok), ['已恢復：訂安網站連不上']);
  assert.equal(pushes.at(-1).data.category, 'mingguang');
});
