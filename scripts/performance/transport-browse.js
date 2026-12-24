import http from 'k6/http';
import { Trend } from 'k6/metrics';
import { check, fail } from 'k6';
import { ensureTransportSystem } from './transport-test-helpers.js';

const accessUrl = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/$/, '');
const transportUrl = (__ENV.TRANSPORT_URL || 'http://localhost:8081').replace(/\/$/, '');
const emails = (__ENV.LOGIN_EMAILS || __ENV.LOGIN_EMAIL || '').split(';').map((value) => value.trim()).filter(Boolean);
const email = emails[__VU - 1] || '';
const password = __ENV.LOGIN_PASSWORD;
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || 1);
const iterationsPerVu = iterations / vus;

const loginDuration = new Trend('transport_login_duration', true);
const menuDuration = new Trend('transport_menu_duration', true);
const cardsDuration = new Trend('transport_cards_duration', true);
const rechargePageDuration = new Trend('transport_recharge_page_duration', true);
const historyDuration = new Trend('transport_history_duration', true);
const browseDuration = new Trend('transport_browse_duration', true);
const transportSystemSetupDuration = new Trend('transport_sitm_setup_duration', true);
let authenticated = false;
let transportSystemReady = false;

if (emails.length < vus || !password) fail('Provide one unique LOGIN_EMAILS entry per VU and a shared LOGIN_PASSWORD.');
if (!Number.isInteger(vus) || vus < 1 || !Number.isInteger(iterations) || iterations < vus
    || iterations % vus !== 0) {
  fail('VUS and ITERATIONS must be positive integers, and ITERATIONS must be divisible by VUS and at least as large.');
}
const localUrl = /^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/;
if ((!localUrl.test(accessUrl) || !localUrl.test(transportUrl)) && __ENV.ALLOW_NONLOCAL !== 'true') {
  fail('Non-local targets are blocked by default.');
}
if ((vus > 5 || iterations > 5) && __ENV.ALLOW_HIGH_VOLUME !== 'true') {
  fail('This run creates sessions and login records. Set ALLOW_HIGH_VOLUME=true only for an authorized test account.');
}

export const options = {
  scenarios: {
    transport_browse: {
      executor: 'per-vu-iterations',
      vus,
      iterations: iterationsPerVu,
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
  for (const cookieName of ['JWT_TOKEN', 'JSESSIONID']) {
    jar.clear(accessUrl, cookieName);
    jar.clear(transportUrl, cookieName);
  }

  const page = http.get(`${accessUrl}/login`, { tags: { name: 'GET /login (Transporte)' } });
  const pageOk = check(page, { 'transport account login page returns 200': (res) => res.status === 200 });
  if (!pageOk) return false;

  const match = page.body.match(/name="_csrf"[^>]*value="([^"]+)"|value="([^"]+)"[^>]*name="_csrf"/);
  if (!match) fail('Could not find the CSRF token in the Acceso login form.');
  const csrf = match[1] || match[2];
  const body = `correo=${encodeURIComponent(email)}`
    + `&password=${encodeURIComponent(password)}`
    + `&_csrf=${encodeURIComponent(csrf)}`;
  const started = Date.now();
  const response = http.post(`${accessUrl}/login`, body, {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST /login (Transporte)' },
  });
  loginDuration.add(Date.now() - started);
  const location = response.headers.Location || response.headers.location || '';
  const authenticated = response.status === 302 && location.split('?')[0].endsWith('/servicios')
    && Boolean(response.cookies.JWT_TOKEN?.length);
  check(response, {
    'transport test account authenticates without MFA': () => authenticated,
  });
  return authenticated;
}

function readPage(path, label, metric) {
  const response = http.get(`${transportUrl}${path}`, {
    redirects: 0,
    tags: { name: `GET ${path}` },
  });
  metric.add(response.timings.duration);
  check(response, { [`transport ${label} returns 200`]: (res) => res.status === 200 });
}

export default function () {
  if (__ITER === 0) {
    authenticated = authenticate();
    if (authenticated) {
      const setupStarted = Date.now();
      transportSystemReady = ensureTransportSystem(transportUrl);
      transportSystemSetupDuration.add(Date.now() - setupStarted);
    }
  }
  if (!authenticated || !transportSystemReady) return;

  const started = Date.now();
  readPage('/menu', 'menu', menuDuration);
  readPage('/tarjetas', 'cards', cardsDuration);
  readPage('/recarga', 'recharge page', rechargePageDuration);
  readPage('/historial', 'history', historyDuration);
  browseDuration.add(Date.now() - started);
}
