import http from 'k6/http';
import { Trend } from 'k6/metrics';
import { check, fail } from 'k6';

const baseUrl = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/$/, '');
const email = __ENV.LOGIN_EMAIL;
const password = __ENV.LOGIN_PASSWORD;
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || 1);
const iterationsPerVu = iterations / vus;
const loginFlowDuration = new Trend('login_flow_duration', true);
const loginPageDuration = new Trend('login_page_duration', true);
const loginSubmitDuration = new Trend('login_submit_duration', true);

if (!email || !password) {
  fail('Set LOGIN_EMAIL and LOGIN_PASSWORD for a dedicated test account.');
}
if (!Number.isInteger(vus) || vus < 1 || !Number.isInteger(iterations) || iterations < vus
    || iterations % vus !== 0) {
  fail('VUS and ITERATIONS must be positive integers, and ITERATIONS must be divisible by VUS and at least as large.');
}
if (!/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(baseUrl)
    && __ENV.ALLOW_NONLOCAL !== 'true') {
  fail('Non-local targets are blocked by default. Set ALLOW_NONLOCAL=true only for an authorized test environment.');
}
if ((vus > 5 || iterations > 5) && __ENV.ALLOW_HIGH_VOLUME !== 'true') {
  fail('This run can create many sessions and login alerts. Set ALLOW_HIGH_VOLUME=true only for an isolated test environment.');
}

export const options = {
  scenarios: {
    login_flow: {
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

export default function () {
  // Each iteration must represent a fresh login, not an already-authenticated session.
  const cookieJar = http.cookieJar();
  cookieJar.clear(baseUrl, 'JWT_TOKEN');
  cookieJar.clear(baseUrl, 'JSESSIONID');

  const startedAt = Date.now();
  const pageStartedAt = Date.now();
  const loginPage = http.get(`${baseUrl}/login`);
  loginPageDuration.add(Date.now() - pageStartedAt);
  const pageOk = check(loginPage, {
    'login page returns 200': (response) => response.status === 200,
  });
  if (!pageOk) return;

  const csrfMatch = loginPage.body.match(/name="_csrf"[^>]*value="([^"]+)"|value="([^"]+)"[^>]*name="_csrf"/);
  if (!csrfMatch) {
    fail('Could not find the CSRF token in the login form.');
  }
  const csrf = csrfMatch[1] || csrfMatch[2];
  const form = `correo=${encodeURIComponent(email)}`
    + `&password=${encodeURIComponent(password)}`
    + `&_csrf=${encodeURIComponent(csrf)}`;

  const submitStartedAt = Date.now();
  const response = http.post(`${baseUrl}/login`, form, {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST /login' },
  });
  loginSubmitDuration.add(Date.now() - submitStartedAt);

  const location = response.headers.Location || response.headers.location || '';
  const redirectPath = location.split('?')[0];
  const hasJwtCookie = Boolean(response.cookies.JWT_TOKEN?.length);
  if (response.status !== 302 || !redirectPath.endsWith('/servicios') || !hasJwtCookie) {
    console.error(`Login result: HTTP ${response.status}, redirect=${redirectPath || '(none)'}, JWT cookie=${hasJwtCookie}`);
  }
  check(response, {
    'login redirects after authentication': (res) => res.status === 302,
    'login reaches services (test account must not require MFA)': () =>
      location.endsWith('/servicios'),
    'login issues the JWT cookie': () => hasJwtCookie,
  });
  loginFlowDuration.add(Date.now() - startedAt);
}
