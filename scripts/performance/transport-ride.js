import http from 'k6/http';
import { Trend } from 'k6/metrics';
import { check, fail } from 'k6';
import { ensureTransportSystem } from './transport-test-helpers.js';

const accessUrl = (__ENV.BASE_URL || 'http://127.0.0.1:8180').replace(/\/$/, '');
const transportUrl = (__ENV.TRANSPORT_URL || 'http://127.0.0.1:8181').replace(/\/$/, '');
const emails = (__ENV.LOGIN_EMAILS || __ENV.LOGIN_EMAIL || '').split(';').map((value) => value.trim()).filter(Boolean);
const email = emails[__VU - 1] || '';
const password = __ENV.LOGIN_PASSWORD;
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || 1);
const iterationsPerVu = iterations / vus;
const loginDuration = new Trend('transport_login_duration', true);
const rideDuration = new Trend('transport_ride_duration', true);

if (emails.length < vus || !password) fail('Provide one unique LOGIN_EMAILS entry per VU and a shared LOGIN_PASSWORD.');
const localUrl = /^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/;
if (!localUrl.test(accessUrl) || !localUrl.test(transportUrl)) fail('Transport load tests only allow local URLs.');
if (!Number.isInteger(vus) || vus < 1 || !Number.isInteger(iterations) || iterations < vus
    || iterations % vus !== 0) fail('ITERATIONS must be divisible by VUS and at least as large.');
if ((vus > 5 || iterations > 5) && __ENV.ALLOW_HIGH_VOLUME !== 'true') {
  fail('High volume requires explicit authorization for the isolated test stack.');
}

export const options = {
  scenarios: { transport_ride: { executor: 'per-vu-iterations', vus, iterations: iterationsPerVu, maxDuration: '10m' } },
  thresholds: { http_req_failed: ['rate<0.05'], checks: ['rate>0.95'] },
};

let authenticated = false;
let transportSystemReady = false;

function csrfFrom(body) {
  const match = body.match(/name="_csrf"[^>]*value="([^"]+)"|value="([^"]+)"[^>]*name="_csrf"/);
  if (!match) fail('Could not find the CSRF token in the page.');
  return match[1] || match[2];
}

function signIn() {
  const page = http.get(`${accessUrl}/login`, { tags: { name: 'GET test login' } });
  if (!check(page, { 'test login page returns 200': (res) => res.status === 200 })) return false;
  const csrf = csrfFrom(page.body);
  const started = Date.now();
  const result = http.post(`${accessUrl}/login`, `correo=${encodeURIComponent(email)}`
      + `&password=${encodeURIComponent(password)}&_csrf=${encodeURIComponent(csrf)}`, {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST test login' },
  });
  loginDuration.add(Date.now() - started);
  const location = result.headers.Location || result.headers.location || '';
  return check(result, {
    'test account signs in without MFA': (res) => res.status === 302
      && location.split('?')[0].endsWith('/servicios') && Boolean(res.cookies.JWT_TOKEN?.length),
  });
}

export default function () {
  if (__ITER === 0) {
    authenticated = signIn();
    if (authenticated) transportSystemReady = ensureTransportSystem(transportUrl);
  }
  if (!authenticated || !transportSystemReady) return;

  const page = http.get(`${transportUrl}/menu`, { tags: { name: 'GET /menu (viaje)' } });
  if (!check(page, { 'transport menu returns 200': (res) => res.status === 200 })) return;
  const cardMatch = page.body.match(/<select[^>]*id="rideCard"[^>]*>[\s\S]*?<option[^>]*value="([0-9]{10})"/i);
  const operationMatch = page.body.match(/name="operationId"[^>]*value="([^"]+)"/i);
  if (!cardMatch || !operationMatch) fail('The test account needs a linked transport card; the menu must expose its card and operation ID.');
  const started = Date.now();
  const response = http.post(`${transportUrl}/api/buses/simular-viaje`,
    `usuarioId=test&numeroTarjeta=${encodeURIComponent(cardMatch[1])}&modoPago=NORMAL`
      + `&operationId=${encodeURIComponent(operationMatch[1])}`, {
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      redirects: 0,
      tags: { name: 'POST /api/buses/simular-viaje' },
    });
  rideDuration.add(Date.now() - started);
  const location = response.headers.Location || response.headers.location || '';
  check(response, {
    'simulated ride completes successfully': (res) => res.status === 302
      && location.includes('/pago-exitoso'),
  });
}
