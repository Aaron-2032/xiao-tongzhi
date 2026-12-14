import { CATEGORIES, cancelReminder, nudge, saveReminder, sendNotice, snapshot } from './core.js';
import { fmt, parseDue, REPEATS } from './time.js';

const VERSIONS = ['2025-11-25', '2025-06-18', '2025-03-26'];
const str = (description) => ({ type: 'string', description });
const TOOLS = [
  {
    name: 'xiaotongzhi_notify',
    description: '用「小通知」立刻發一則通知到使用者手機。只在使用者要求通知時使用（例如「做完用小通知通知我」）。',
    inputSchema: {
      type: 'object', required: ['title'],
      properties: {
        title: str('一句話講清楚發生什麼事'), body: str('補充說明，可省略；不要放密碼、金鑰或客戶金額'),
        category: { type: 'string', enum: Object.keys(CATEGORIES), description: 'done＝任務做完（預設）、mingguang＝明光、reminder＝提醒、general＝一般' },
        link: str('點通知要開的 https 網址，可省略'),
      },
    },
  },
  {
    name: 'xiaotongzhi_remind',
    description: '設定定時提醒，時間到會在使用者手機響。使用者說「今晚八點提醒我…」「用小通知提醒我…」時使用。',
    inputSchema: {
      type: 'object', required: ['title', 'when'],
      properties: {
        title: str('要提醒的事'), body: str('補充說明，可省略'),
        when: str('台灣時間，格式 2026-12-14 20:00'),
        repeat: { type: 'string', enum: REPEATS, description: '重複方式，預設 none' },
      },
    },
  },
  { name: 'xiaotongzhi_list', description: '列出還沒到時間的提醒，以及最近的通知。', inputSchema: { type: 'object', properties: {} } },
  {
    name: 'xiaotongzhi_cancel', description: '取消一則提醒（先用 xiaotongzhi_list 查編號）。',
    inputSchema: { type: 'object', required: ['id'], properties: { id: str('提醒編號') } },
  },
];

async function call(env, name, a) {
  if (name === 'xiaotongzhi_notify') {
    const r = await sendNotice(env, { category: a.category || 'done', title: a.title, body: a.body, link: a.link, source: 'claude' });
    return r.sent ? '已送出到手機。' : `已記錄，但還沒送到手機：${r.error}。系統會自動重送。`;
  }
  if (name === 'xiaotongzhi_remind') {
    const due = parseDue(a.when);
    if (due < Date.now()) throw new Error(`${fmt(due)} 已經過了`);
    const r = await saveReminder(env, { title: a.title, body: a.body, dueAt: due, repeat: a.repeat });
    await nudge(env);
    return `已設定：${fmt(due)}「${r.title}」（編號 ${r.id}）`;
  }
  if (name === 'xiaotongzhi_list') {
    const s = await snapshot(env);
    const rs = s.reminders.map((r) => `- ${fmt(r.dueAt)}${r.repeat !== 'none' ? `［${r.repeat}］` : ''} ${r.title}（編號 ${r.id}）`);
    const ns = s.notices.slice(0, 15).map((n) => `- ${fmt(n.createdAt)} ${CATEGORIES[n.category]}｜${n.title}${n.doneAt ? '（已完成）' : ''}`);
    return `待提醒：\n${rs.join('\n') || '（沒有）'}\n\n最近通知：\n${ns.join('\n') || '（沒有）'}`;
  }
  if (name === 'xiaotongzhi_cancel') {
    const ok = await cancelReminder(env, String(a.id));
    if (ok) await nudge(env);
    return ok ? '已取消。' : '找不到這則提醒，或已經提醒過了。';
  }
  throw new Error('沒有這個工具');
}

export async function handleMcp(request, env) {
  if (request.method !== 'POST') return new Response(null, { status: 405 });
  let m;
  try { m = await request.json(); } catch {
    return Response.json({ jsonrpc: '2.0', id: null, error: { code: -32700, message: 'Parse error' } }, { status: 400 });
  }
  const one = async ({ id, method, params = {} }) => {
    if (id === undefined) return null;
    const ok = (result) => ({ jsonrpc: '2.0', id, result });
    if (method === 'initialize') {
      return ok({
        protocolVersion: VERSIONS.includes(params.protocolVersion) ? params.protocolVersion : VERSIONS[0],
        capabilities: { tools: {} }, serverInfo: { name: '小通知', version: '1.0.0' },
        instructions: '「小通知」是使用者自己的手機通知 App。使用者說「用小通知通知我／提醒我」時用這組工具。時間一律用台灣時間。',
      });
    }
    if (method === 'ping') return ok({});
    if (method === 'tools/list') return ok({ tools: TOOLS });
    if (method === 'tools/call') {
      try { return ok({ content: [{ type: 'text', text: await call(env, params.name, params.arguments || {}) }] }); }
      catch (e) { return ok({ isError: true, content: [{ type: 'text', text: e.message }] }); }
    }
    return { jsonrpc: '2.0', id, error: { code: -32601, message: 'Method not found' } };
  };
  const out = Array.isArray(m) ? (await Promise.all(m.map(one))).filter(Boolean) : await one(m);
  if (!out || (Array.isArray(out) && !out.length)) return new Response(null, { status: 202 });
  return Response.json(out);
}
