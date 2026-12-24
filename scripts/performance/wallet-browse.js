import http from 'k6/http';
import { Trend } from 'k6/metrics';
import { check, fail } from 'k6';

const accessUrl = (__ENV.BASE_URL || 'http://127.0.0.1:8180').replace(/\/$/, '');
const walletUrl = (__ENV.WALLET_URL || 'http://127.0.0.1:8199').replace(/\/$/, '');
const emails = (__ENV.LOGIN_EMAILS || '').split(';').map((value) => value.trim()).filter(Boolean);
const email = emails[__VU - 1] || '';
const password = __ENV.LOGIN_PASSWORD || '';
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || 1);

const loginDuration = new Trend('wallet_login_duration', true);
const balanceDuration = new Trend('wallet_balance_duration', true);
const movementsDuration = new Trend('wallet_movements_duration', true);
const browseDuration = new Trend('wallet_browse_duration', true);
let authenticated = false;

if (emails.length < vus || !password) fail('Provide one unique LOGIN_EMAILS entry per VU and a shared LOGIN_PASSWORD.');
if (!Number.isInteger(vus) || vus < 1 || !Number.isInteger(iterations) || iterations < vus || iterations % vus !== 0) {
  fail('VUS and ITERATIONS must be positive integers, divisible, and ITERATIONS must be at least VUS.');
}
const localUrl = /^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/;
if ((!localUrl.test(accessUrl) || !localUrl.test(walletUrl)) && __ENV.ALLOW_NONLOCAL !== 'true') {
  fail('Non-local targets are blocked by default.');
}
if ((vus > 5 || iterations > 5) && __ENV.ALLOW_HIGH_VOLUME !== 'true') {
  fail('Set ALLOW_HIGH_VOLUME=true only for an authorized isolated load test.');
}

export const options = {
  scenarios: {
    wallet_browse: {
      executor: 'per-vu-iterations',
      vus,
      iterations: iterations / vus,
      maxDuration: '10m',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.05'],
    checks: ['rate>0.95'],
  },
};

function authenticate() {
  const jar = http.cookieJar();
  for (const name of ['JWT_TOKEN', 'JSESSIONID']) {
    jar.clear(accessUrl, name);
    jar.clear(walletUrl, name);
  }
  const page = http.get(`${accessUrl}/login`, { tags: { name: 'GET /login (Billetera)' } });
  if (!check(page, { 'wallet account login page returns 200': (res) => res.status === 200 })) return false;
  const match = page.body.match(/name="_csrf"[^>]*value="([^"]+)"|value="([^"]+)"[^>]*name="_csrf"/);
  if (!match) fail('Could not find the CSRF token in the Acceso login form.');
  const csrf = match[1] || match[2];
  const body = `correo=${encodeURIComponent(email)}&password=${encodeURIComponent(password)}&_csrf=${encodeURIComponent(csrf)}`;
  const started = Date.now();
  const response = http.post(`${accessUrl}/login`, body, {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST /login (Billetera)' },
  });
  loginDuration.add(Date.now() - started);
  const location = response.headers.Location || response.headers.location || '';
  const ok = response.status === 302 && location.split('?')[0].endsWith('/servicios')
    && Boolean(response.cookies.JWT_TOKEN?.length);
  check(response, { 'wallet test account authenticates without MFA': () => ok });
  return ok;
}

export default function () {
  if (__ITER === 0) authenticated = authenticate();
  if (!authenticated) return;

  const started = Date.now();
  const balanceStarted = Date.now();
  const wallet = http.get(`${walletUrl}/api/wallet/me`, { tags: { name: 'GET /api/wallet/me' } });
  balanceDuration.add(Date.now() - balanceStarted);
  const walletJson = wallet.status === 200 ? wallet.json() : {};
  check(wallet, {
    'wallet balance endpoint returns 200': (res) => res.status === 200,
    'wallet fixture is active and has numeric balance': () => walletJson.status === 'ACTIVA'
      && typeof walletJson.balance === 'number' && walletJson.balance >= 0,
  });

  const movementsStarted = Date.now();
  const movements = http.get(`${walletUrl}/api/wallet/me/movements`, { tags: { name: 'GET /api/wallet/me/movements' } });
  movementsDuration.add(Date.now() - movementsStarted);
  check(movements, {
    'wallet movement history returns an array': (res) => res.status === 200 && Array.isArray(res.json()),
  });
  browseDuration.add(Date.now() - started);
}
