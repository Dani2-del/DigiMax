import http from 'k6/http';
import { check, fail } from 'k6';
import { Trend } from 'k6/metrics';

const accessUrl = (__ENV.BASE_URL || 'http://127.0.0.1:8180').replace(/\/$/, '');
const communicationsUrl = (__ENV.COMMUNICATIONS_URL || 'http://127.0.0.1:8189').replace(/\/$/, '');
const email = __ENV.LOGIN_EMAIL || '';
const password = __ENV.LOGIN_PASSWORD || '';
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || vus);
const highVolumeAllowed = __ENV.ALLOW_HIGH_VOLUME === 'true';
const inboxDuration = new Trend('communications_inbox_duration', true);

if (!/^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(accessUrl)
    || !/^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(communicationsUrl)) {
  fail('Communications tests are restricted to local URLs.');
}
if (!email || !password) fail('Provide an isolated Access test account and password.');
if (!Number.isInteger(vus) || !Number.isInteger(iterations) || vus < 1 || iterations < vus
    || iterations > 100 || iterations % vus !== 0) {
  fail('Use 1 to 100 iterations, divisible by VUs, with at least one iteration per VU.');
}
if ((vus > 5 || iterations > 5) && !highVolumeAllowed) {
  fail('Set ALLOW_HIGH_VOLUME=true to confirm a local high-volume test.');
}

export const options = {
  scenarios: { communications_inbox: { executor: 'per-vu-iterations', vus, iterations: iterations / vus, maxDuration: '10m' } },
  thresholds: { checks: ['rate>0.95'], http_req_failed: ['rate<0.05'] },
};

export function setup() {
  const page = http.get(`${accessUrl}/login`, { tags: { name: 'GET /login (Comunicaciones)' } });
  if (!check(page, { 'Access login page returns 200': (res) => res.status === 200 })) {
    fail('Acceso did not provide the isolated test login page.');
  }
  const match = page.body.match(/name="_csrf"[^>]*value="([^"]+)"|value="([^"]+)"[^>]*name="_csrf"/);
  if (!match) fail('Could not find the CSRF token in the Access login form.');
  const csrf = match[1] || match[2];
  const login = http.post(`${accessUrl}/login`,
    `correo=${encodeURIComponent(email)}&password=${encodeURIComponent(password)}&_csrf=${encodeURIComponent(csrf)}`,
    { headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, redirects: 0,
      tags: { name: 'POST /login (Comunicaciones)' } });
  const location = login.headers.Location || login.headers.location || '';
  const token = login.cookies.JWT_TOKEN?.[0]?.value || '';
  const signedIn = login.status === 302 && location.split('?')[0].endsWith('/servicios') && Boolean(token);
  if (!check(login, { 'Isolated Access account signs in': () => signedIn })) {
    fail('Use an active, verified Access load-test account without an MFA challenge.');
  }
  return { token };
}

export default function (data) {
  const started = Date.now();
  const params = { headers: { Cookie: `JWT_TOKEN=${data.token}` } };
  const inbox = http.get(`${communicationsUrl}/`, { ...params, tags: { name: 'GET / (Comunicaciones inbox)' } });
  const unread = http.get(`${communicationsUrl}/api/inbox/unread-status`, { ...params,
    tags: { name: 'GET /api/inbox/unread-status' } });
  const preferences = http.get(`${communicationsUrl}/api/inbox/preferences`, { ...params,
    tags: { name: 'GET /api/inbox/preferences' } });
  const inboxOk = inbox.status === 200 && (inbox.body || '').includes('Tu bandeja de entrada');
  const unreadJson = unread.status === 200 ? unread.json() : null;
  const preferencesJson = preferences.status === 200 ? preferences.json() : null;
  const ok = check(null, {
    'Communications inbox returns 200': () => inboxOk,
    'Unread message status loads': () => unreadJson !== null && Number.isFinite(unreadJson.unreadCount),
    'Inbox preferences load': () => preferencesJson !== null && typeof preferencesJson.newMessageAlertsEnabled === 'boolean',
  });
  inboxDuration.add(Date.now() - started);
  if (!ok) fail(`Communications inbox check failed (inbox ${inbox.status}, unread ${unread.status}, preferences ${preferences.status}).`);
}
