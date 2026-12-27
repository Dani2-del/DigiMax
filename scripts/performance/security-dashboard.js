import http from 'k6/http';
import { check, fail } from 'k6';
import { Trend } from 'k6/metrics';

const accessUrl = (__ENV.BASE_URL || 'http://127.0.0.1:8180').replace(/\/$/, '');
const securityUrl = (__ENV.SECURITY_URL || 'http://127.0.0.1:8188').replace(/\/$/, '');
const email = __ENV.LOGIN_EMAIL || '';
const password = __ENV.LOGIN_PASSWORD || '';
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || vus);
const highVolumeAllowed = __ENV.ALLOW_HIGH_VOLUME === 'true';
const dashboardDuration = new Trend('security_dashboard_duration', true);

if (!/^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(accessUrl)
    || !/^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(securityUrl)) {
  fail('Security tests are restricted to local URLs.');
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
  scenarios: { security_dashboard: { executor: 'per-vu-iterations', vus, iterations: iterations / vus, maxDuration: '10m' } },
  thresholds: { checks: ['rate>0.95'], http_req_failed: ['rate<0.05'] },
};

export function setup() {
  const loginPage = http.get(`${accessUrl}/login`, { tags: { name: 'GET /login (Seguridad)' } });
  if (!check(loginPage, { 'Access login page returns 200': (res) => res.status === 200 })) {
    fail('Access did not provide the isolated test login page.');
  }
  const match = loginPage.body.match(/name="_csrf"[^>]*value="([^"]+)"|value="([^"]+)"[^>]*name="_csrf"/);
  if (!match) fail('Could not find the CSRF token in the Access login form.');
  const csrf = match[1] || match[2];
  const login = http.post(`${accessUrl}/login`,
    `correo=${encodeURIComponent(email)}&password=${encodeURIComponent(password)}&_csrf=${encodeURIComponent(csrf)}`,
    {
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      redirects: 0,
      tags: { name: 'POST /login (Seguridad)' },
    });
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
  const response = http.get(`${securityUrl}/`, {
    headers: { Cookie: `JWT_TOKEN=${data.token}` },
    tags: { name: 'GET / (Seguridad dashboard)' },
  });
  const body = response.body || '';
  const sectionsPresent = body.includes('Sesiones activas')
    && body.includes('Estado de protecci')
    && body.includes('Historial de seguridad');
  const sessionsAvailable = !body.includes('No pudimos consultar las sesiones');
  const protectionAvailable = body.includes('Segundo factor') && !body.includes('No disponible');
  const activityAvailable = !body.includes('No pudimos consultar el historial');
  const ok = check(response, {
    'Security dashboard returns 200': (res) => res.status === 200,
    'Dashboard sections are present': () => sectionsPresent,
    'Active sessions load': () => sessionsAvailable,
    'Protection status loads': () => protectionAvailable,
    'Security activity loads': () => activityAvailable,
  });
  dashboardDuration.add(Date.now() - started);
  if (!ok) {
    const unavailable = [];
    if (!sectionsPresent) unavailable.push('dashboard sections missing');
    if (!sessionsAvailable) unavailable.push('sessions unavailable');
    if (!protectionAvailable) unavailable.push('MFA status unavailable');
    if (!activityAvailable) unavailable.push('security activity unavailable');
    fail(`Security dashboard failed (HTTP ${response.status}; ${unavailable.join(', ') || 'request failed'}).`);
  }
}
