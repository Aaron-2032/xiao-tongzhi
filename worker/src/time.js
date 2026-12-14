// 台灣固定 UTC+8、沒有日光節約，用位移計算即可。
export const TZ = 8 * 3600e3;
const DAY = 86400e3;

export const REPEATS = ['none', 'daily', 'weekdays', 'weekly', 'monthly'];

/** 下一次提醒時間（一定晚於 now）；不重複則回傳 null。App 端 Repeat.kt 用同一套規則。 */
export function nextDue(due, repeat, now) {
  if (repeat === 'none') return null;
  if (repeat === 'monthly') {
    const base = new Date(due + TZ);
    const day = base.getUTCDate();
    for (let i = 1; ; i++) {
      const last = new Date(Date.UTC(base.getUTCFullYear(), base.getUTCMonth() + i + 1, 0)).getUTCDate();
      const t = Date.UTC(base.getUTCFullYear(), base.getUTCMonth() + i, Math.min(day, last),
        base.getUTCHours(), base.getUTCMinutes()) - TZ;
      if (t > now) return t;
    }
  }
  const step = repeat === 'weekly' ? 7 * DAY : DAY;
  let t = due + step * Math.max(1, Math.floor((now - due) / step) + 1);
  if (repeat === 'weekdays') while ([0, 6].includes(new Date(t + TZ).getUTCDay())) t += DAY;
  return t;
}

/** 接受含時區的 ISO，或不含時區的「2026-12-14 20:00」（視為台灣時間）。 */
export function parseDue(s) {
  const m = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?$/.exec(String(s).trim());
  const t = m ? Date.UTC(+m[1], m[2] - 1, +m[3], +m[4], +m[5], +(m[6] || 0)) - TZ : Date.parse(s);
  if (!Number.isFinite(t)) throw new Error('時間格式不對，請用 2026-12-14 20:00（台灣時間）');
  return t;
}

export function fmt(t) {
  const d = new Date(t + TZ);
  return `${d.toISOString().slice(0, 10)}（${'日一二三四五六'[d.getUTCDay()]}）${d.toISOString().slice(11, 16)}`;
}
