import http from 'k6/http';
import { Trend } from 'k6/metrics';
import { check, fail, sleep } from 'k6';

const accessUrl = (__ENV.BASE_URL || 'http://127.0.0.1:8180').replace(/\/$/, '');
const mobileUrl = (__ENV.MOBILE_URL || 'http://127.0.0.1:8183').replace(/\/$/, '');
const emails = (__ENV.LOGIN_EMAILS || '').split(';').map((value) => value.trim()).filter(Boolean);
const email = emails[__VU - 1] || '';
const password = __ENV.LOGIN_PASSWORD;
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || 1);
const iterationsPerVu = iterations / vus;
const loginDuration = new Trend('mobile_login_duration', true);
const pageDuration = new Trend('mobile_page_duration', true);
const rechargeSubmitDuration = new Trend('mobile_recharge_submit_duration', true);
const confirmationDuration = new Trend('mobile_confirmation_duration', true);
const confirmationAttempts = 5;
const confirmationRetryDelaySeconds = 3;

if (emails.length < vus || !password) fail('Provide one unique LOGIN_EMAILS entry per VU and a shared LOGIN_PASSWORD.');
const localOriginPattern = /^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/;
if (!localOriginPattern.test(accessUrl) || !localOriginPattern.test(mobileUrl)) fail('Mobile recharge load tests only allow local URLs.');
if (!Number.isInteger(vus) || vus < 1 || !Number.isInteger(iterations) || iterations < vus
    || iterations % vus !== 0) fail('ITERATIONS must be divisible by VUS and at least as large.');
if ((vus > 5 || iterations > 5) && __ENV.ALLOW_HIGH_VOLUME !== 'true') {
  fail('High volume requires explicit authorization for the isolated test stack.');
}

export const options = {
  scenarios: { mobile_recharge: { executor: 'per-vu-iterations', vus, iterations: iterationsPerVu, maxDuration: '10m' } },
  thresholds: { http_req_failed: ['rate<0.05'], checks: ['rate>0.95'] },
};

let authenticated = false;

function csrfFrom(body) {
  const match = body.match(/name="_csrf"[^>]*value="([^"]+)"|value="([^"]+)"[^>]*name="_csrf"/);
  return match ? (match[1] || match[2]) : '';
}

function signIn() {
  const page = http.get(`${accessUrl}/login`, { tags: { name: 'GET test login' } });
  if (!check(page, { 'mobile test login page returns 200': (res) => res.status === 200 })) return false;
  const csrf = csrfFrom(page.body);
  if (!csrf) fail('Could not find the Access CSRF token.');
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
    'mobile test account signs in without MFA': (res) => res.status === 302
      && location.split('?')[0].endsWith('/servicios') && Boolean(res.cookies.JWT_TOKEN?.length),
  });
}

function extractFixtureForm(body) {
  const forms = [...body.matchAll(/<form\b[^>]*action="\/recargar"[^>]*>[\s\S]*?<\/form>/gi)];
  for (const match of forms) {
    const form = match[0];
    const packageId = form.match(/name="paqueteId"[^>]*value="([^"]+)"/i);
    const operationId = form.match(/name="operationId"[^>]*value="([^"]+)"/i);
    const line = form.match(/<option[^>]*value="([^"]+)"[^>]*>\s*Prueba K6\b/i);
    if (packageId && operationId && line) return { packageId: packageId[1], operationId: operationId[1], lineId: line[1] };
  }
  return null;
}

function localUrl(location) {
  if (location.startsWith('/')) return `${mobileUrl}${location}`;
  if (location.startsWith(`${mobileUrl}/`)) return location;
  return '';
}

export default function () {
  if (__ITER === 0) authenticated = signIn();
  if (!authenticated) return;

  const pageStarted = Date.now();
  const page = http.get(`${mobileUrl}/`, { tags: { name: 'GET mobile recharge catalog' } });
  pageDuration.add(Date.now() - pageStarted);
  if (!check(page, { 'mobile recharge catalog returns 200': (res) => res.status === 200 })) return;
  const fixture = extractFixtureForm(page.body);
  const csrf = csrfFrom(page.body);
  if (!fixture || !csrf) {
    check(page, { 'test account has a seeded SIM line and package': () => false });
    return;
  }

  const started = Date.now();
  const result = http.post(`${mobileUrl}/recargar`, `lineaId=${encodeURIComponent(fixture.lineId)}`
      + `&paqueteId=${encodeURIComponent(fixture.packageId)}`
      + `&operationId=${encodeURIComponent(fixture.operationId)}&_csrf=${encodeURIComponent(csrf)}`, {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST /recargar (Pagos simulado)' },
  });
  rechargeSubmitDuration.add(Date.now() - started);
  const location = result.headers.Location || result.headers.location || '';
  if (!check(result, {
    'mobile package purchase starts with simulated Payments': (res) => res.status === 302
      && location.includes(`/transacciones/${fixture.operationId}`),
  })) return;

  const receiptUrl = localUrl(location);
  if (!receiptUrl) {
    check(result, { 'mobile transaction redirect stays on the local service': () => false });
    return;
  }
  const receiptStarted = Date.now();
  let receipt = http.get(receiptUrl, { tags: { name: 'GET mobile transaction status' } });
  let finalReceipt = receipt;
  let confirmationOk = receipt.status === 200 && receipt.body.includes('Recarga exitosa')
    && receipt.body.includes('APROBADO');
  const retryPath = `/recargar/${encodeURIComponent(fixture.operationId)}/reintentar`;
  for (let attempt = 0; attempt < confirmationAttempts; attempt += 1) {
    if (finalReceipt.status === 200 && finalReceipt.body.includes('Recarga exitosa')
        && finalReceipt.body.includes('APROBADO')) break;
    const statusCsrf = csrfFrom(receipt.body);
    if (!statusCsrf) break;
    const confirmed = http.post(`${mobileUrl}${retryPath}`, `_csrf=${encodeURIComponent(statusCsrf)}`, {
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      redirects: 0,
      tags: { name: 'POST mobile transaction confirmation' },
    });
    const confirmedLocation = confirmed.headers.Location || confirmed.headers.location || '';
    const finalUrl = localUrl(confirmedLocation);
    confirmationOk = confirmationOk || (confirmed.status === 302
      && confirmedLocation.split('?')[0].endsWith(`/transacciones/${fixture.operationId}`));
    if (!finalUrl) break;
    finalReceipt = http.get(finalUrl, { tags: { name: 'GET confirmed mobile receipt' } });
    if (finalReceipt.status === 200 && finalReceipt.body.includes('Recarga exitosa')
        && finalReceipt.body.includes('APROBADO')) break;
    receipt = finalReceipt;
    if (attempt + 1 < confirmationAttempts) sleep(confirmationRetryDelaySeconds);
  }
  confirmationDuration.add(Date.now() - receiptStarted);
  check(receipt, { 'mobile transaction status returns 200': (res) => res.status === 200 });
  check(confirmationOk, { 'mobile transaction status can be confirmed': (ok) => ok });
  const receiptOk = Boolean(finalReceipt && finalReceipt.status === 200
    && finalReceipt.body.includes('Recarga exitosa') && finalReceipt.body.includes('APROBADO'));
  check(receiptOk, { 'mobile receipt confirms simulated approval': (ok) => ok });
}
