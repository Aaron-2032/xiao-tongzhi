// FCM HTTP v1：用服務帳戶金鑰（secret FIREBASE_SA）換短期權杖，再送 data-only 訊息。
const b64u = (buf) => btoa(String.fromCharCode(...new Uint8Array(buf))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const enc = (s) => new TextEncoder().encode(s);

async function accessToken(env, sa) {
  const now = Date.now();
  const hit = await env.DB.prepare("SELECT v FROM kv WHERE k='fcm_token' AND expires_at>?").bind(now).first();
  if (hit) return hit.v;
  const der = Uint8Array.from(atob(sa.private_key.replace(/-----[^-]+-----|\s/g, '')), (c) => c.charCodeAt(0));
  const key = await crypto.subtle.importKey('pkcs8', der, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign']);
  const iat = Math.floor(now / 1000);
  const head = b64u(enc(JSON.stringify({ alg: 'RS256', typ: 'JWT' })));
  const claim = b64u(enc(JSON.stringify({
    iss: sa.client_email, scope: 'https://www.googleapis.com/auth/firebase.messaging',
    aud: 'https://oauth2.googleapis.com/token', iat, exp: iat + 3600,
  })));
  const sig = b64u(await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, enc(`${head}.${claim}`)));
  const r = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: `grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=${head}.${claim}.${sig}`,
  });
  if (!r.ok) throw new Error(`Google 權杖失敗 ${r.status}`);
  const j = await r.json();
  await env.DB.prepare("INSERT OR REPLACE INTO kv(k,v,expires_at) VALUES('fcm_token',?,?)")
    .bind(j.access_token, now + (j.expires_in - 300) * 1000).run();
  return j.access_token;
}

/** 送給所有已配對裝置。回傳 { devices, sent, error }。 */
export async function push(env, data, { high = true, ttl = 86400 } = {}) {
  const { results: devs } = await env.DB.prepare('SELECT id, fcm_token FROM devices WHERE fcm_token IS NOT NULL').all();
  if (!devs.length) return { devices: 0, sent: 0, error: '還沒有配對的手機' };
  const sa = JSON.parse(env.FIREBASE_SA);
  const token = await accessToken(env, sa);
  let sent = 0, error = null;
  for (const d of devs) {
    const r = await fetch(`https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`, {
      method: 'POST', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ message: { token: d.fcm_token, data, android: { priority: high ? 'HIGH' : 'NORMAL', ttl: `${ttl}s` } } }),
    });
    if (r.ok) { sent++; continue; }
    const t = await r.text();
    error = `FCM ${r.status} ${t.slice(0, 200)}`;
    // App 已移除或權杖失效：清掉，等手機下次開啟時重新登記
    if (r.status === 404 || t.includes('UNREGISTERED')) {
      await env.DB.prepare('UPDATE devices SET fcm_token=NULL WHERE id=? AND fcm_token=?').bind(d.id, d.fcm_token).run();
    }
  }
  return { devices: devs.length, sent, error };
}
