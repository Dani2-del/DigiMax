import http from 'k6/http';
import { check, fail } from 'k6';
import { Trend } from 'k6/metrics';

const accessUrl = (__ENV.BASE_URL || 'http://127.0.0.1:8180').replace(/\/$/, '');
const lectorUrl = (__ENV.LECTOR_URL || 'http://127.0.0.1:8186').replace(/\/$/, '');
const email = __ENV.LOGIN_EMAIL || '';
const password = __ENV.LOGIN_PASSWORD || '';
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || vus);
const highVolumeAllowed = __ENV.ALLOW_HIGH_VOLUME === 'true';
const browseDuration = new Trend('lector_browse_duration', true);

if (!/^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(accessUrl)
    || !/^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(lectorUrl)) {
  fail('Lector tests are restricted to local URLs.');
}
if (!email || !password) fail('Provide a Lector-authorized test account and password.');
if (!Number.isInteger(vus) || !Number.isInteger(iterations) || vus < 1 || iterations < vus
    || iterations > 100 || iterations % vus !== 0) {
  fail('Use 1 to 100 iterations, divisible by VUs, with at least one iteration per VU.');
}
if ((vus > 5 || iterations > 5) && !highVolumeAllowed) {
  fail('Set ALLOW_HIGH_VOLUME=true to confirm a local high-volume test.');
}

export const options = {
  scenarios: { lector_browse: { executor: 'per-vu-iterations', vus, iterations: iterations / vus, maxDuration: '10m' } },
  thresholds: { checks: ['rate>0.95'], http_req_failed: ['rate<0.05'] },
};

export function setup() {
  const page = http.get(`${accessUrl}/login`, { tags: { name: 'GET /login (Lector)' } });
  const pageOk = check(page, { 'Lector admin login page returns 200': (res) => res.status === 200 });
  if (!pageOk) fail('Acceso did not provide the Lector test login page.');
  const match = page.body.match(/name="_csrf"[^>]*value="([^"]+)"|value="([^"]+)"[^>]*name="_csrf"/);
  if (!match) fail('Could not find the CSRF token in the Acceso login form.');
  const csrf = match[1] || match[2];
  const body = `correo=${encodeURIComponent(email)}&password=${encodeURIComponent(password)}&_csrf=${encodeURIComponent(csrf)}`;
  const login = http.post(`${accessUrl}/login`, body, {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST /login (Lector)' },
  });
  const location = login.headers.Location || login.headers.location || '';
  const token = login.cookies.JWT_TOKEN?.[0]?.value || '';
  const signedIn = login.status === 302 && location.split('?')[0].endsWith('/servicios') && Boolean(token);
  check(login, { 'Lector test account signs in': () => signedIn });
  if (!signedIn) fail('Lector test account could not sign in without MFA.');

  const inventory = http.get(`${lectorUrl}/api/rfid/tarjetas`, {
    headers: { Cookie: `JWT_TOKEN=${token}` },
    tags: { name: 'GET /api/rfid/tarjetas (authorization preflight)' },
  });
  if (inventory.status === 403) {
    fail('Use an isolated Access account with ROLE_ADMIN or ROLE_MODERATOR assigned to BILLETERA.');
  }
  const authorized = check(inventory, { 'Lector account can access the RFID inventory': (res) => res.status === 200 });
  if (!authorized) fail(`Lector authorization preflight failed (HTTP ${inventory.status}).`);
  return { token };
}

export default function (data) {
  const started = Date.now();
  const response = http.get(`${lectorUrl}/api/rfid/tarjetas`, {
    headers: { Cookie: `JWT_TOKEN=${data.token}` },
    tags: { name: 'GET /api/rfid/tarjetas' },
  });
  const isArray = response.status === 200 && Array.isArray(response.json());
  const fixtureCount = isArray
    ? response.json().filter((card) => String(card.uid || '').startsWith('K6RFID')).length : 0;
  const ok = check(response, {
    'RFID inventory returns 200': (res) => res.status === 200,
    'RFID inventory is an array': () => isArray,
    '100 test cards are linked': () => fixtureCount >= 100,
  });
  browseDuration.add(Date.now() - started);
  if (!ok) fail(`Lector inventory check failed (HTTP ${response.status}, fixtures ${fixtureCount}).`);
}
