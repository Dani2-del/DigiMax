import http from 'k6/http';
import { Trend } from 'k6/metrics';
import { check, fail, sleep } from 'k6';

const baseUrl = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/$/, '');
const mailpitUrl = (__ENV.MAILPIT_URL || 'http://localhost:8025').replace(/\/$/, '');
const emailDomain = (__ENV.REGISTRATION_EMAIL_DOMAIN || 'example.test').toLowerCase();
const password = __ENV.REGISTRATION_PASSWORD;
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || 1);
const iterationsPerVu = iterations / vus;
const runId = Date.now().toString(36);
const mailWaitMs = Number(__ENV.MAIL_WAIT_MS || 30000);

const registrationPageDuration = new Trend('registration_page_duration', true);
const registrationSubmitDuration = new Trend('registration_submit_duration', true);
const verificationEmailWaitDuration = new Trend('verification_email_wait_duration', true);
const verificationSubmitDuration = new Trend('verification_submit_duration', true);
const registrationFlowDuration = new Trend('registration_flow_duration', true);

if (!password || password.length < 8) {
  fail('Set REGISTRATION_PASSWORD to a test password of at least 8 characters.');
}
if (!/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(baseUrl)
    || !/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(mailpitUrl)) {
  fail('Registration load tests are restricted to local Acceso and Mailpit instances.');
}
if (!/^[a-z0-9.-]+\.test$/.test(emailDomain)) {
  fail('REGISTRATION_EMAIL_DOMAIN must end in the reserved .test domain, for example example.test.');
}
if (__ENV.ALLOW_REGISTRATION_TEST_DATA !== 'true') {
  fail('This test writes user accounts. Set ALLOW_REGISTRATION_TEST_DATA=true only when Acceso uses an isolated test database.');
}
if (!Number.isInteger(vus) || vus < 1 || !Number.isInteger(iterations)
    || iterations < vus || iterations % vus !== 0) {
  fail('VUS and ITERATIONS must be positive integers, with ITERATIONS divisible by VUS and at least as large.');
}
if ((vus > 5 || iterations > 5) && __ENV.ALLOW_HIGH_VOLUME !== 'true') {
  fail('This run creates accounts and verification emails. Set ALLOW_HIGH_VOLUME=true only for an isolated test database.');
}
if (!Number.isInteger(mailWaitMs) || mailWaitMs < 1000 || mailWaitMs > 120000) {
  fail('MAIL_WAIT_MS must be between 1000 and 120000 milliseconds.');
}

export const options = {
  scenarios: {
    registration_flow: {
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

function csrfFrom(html, pageName) {
  const match = html.match(/name="_csrf"[^>]*value="([^"]+)"|value="([^"]+)"[^>]*name="_csrf"/);
  if (!match) fail(`Could not find the CSRF token on ${pageName}.`);
  return match[1] || match[2];
}

function formBody(fields) {
  return Object.entries(fields)
    .map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(value)}`)
    .join('&');
}

function waitForVerificationCode(email) {
  const search = `${mailpitUrl}/api/v1/search?query=${encodeURIComponent(`to:${email}`)}&limit=10`;
  const deadline = Date.now() + mailWaitMs;
  while (Date.now() < deadline) {
    const response = http.get(search, { tags: { name: 'GET Mailpit search' } });
    if (response.status === 200) {
      const messages = response.json('messages') || [];
      if (messages.length > 0) {
        const message = http.get(`${mailpitUrl}/view/${encodeURIComponent(messages[0].ID)}.txt`, {
          tags: { name: 'GET Mailpit message' },
        });
        if (message.status === 200) {
          const code = message.body.match(/\b\d{6}\b/);
          if (code) return code[0];
        }
      }
    }
    sleep(0.5);
  }
  return null;
}

export function setup() {
  const response = http.get(`${mailpitUrl}/api/v1/messages?limit=1`, {
    tags: { name: 'GET Mailpit preflight' },
  });
  if (response.status !== 200) {
    fail('Mailpit API is unavailable. Start local Mailpit before running the test.');
  }
}

export default function () {
  const cookieJar = http.cookieJar();
  cookieJar.clear(baseUrl, 'JSESSIONID');

  const startedAt = Date.now();
  const email = `k6-${runId}-${__VU}-${__ITER}@${emailDomain}`;
  const name = `Prueba k6 ${runId}-${__VU}-${__ITER}`;

  const pageStartedAt = Date.now();
  const registrationPage = http.get(`${baseUrl}/registro`, { tags: { name: 'GET /registro' } });
  registrationPageDuration.add(Date.now() - pageStartedAt);
  if (!check(registrationPage, { 'registration page returns 200': (r) => r.status === 200 })) return;
  const registrationCsrf = csrfFrom(registrationPage.body, 'registration page');

  const submitStartedAt = Date.now();
  const registrationResponse = http.post(`${baseUrl}/registro`, formBody({
    username: name,
    correo: email,
    password,
    confirmPassword: password,
    _csrf: registrationCsrf,
  }), {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST /registro' },
  });
  registrationSubmitDuration.add(Date.now() - submitStartedAt);
  const registrationLocation = registrationResponse.headers.Location || registrationResponse.headers.location || '';
  const created = registrationResponse.status === 302 && registrationLocation.includes('/verificar-otp');
  if (!check(registrationResponse, { 'registration creates a pending account': () => created })) {
    console.error(`Registration failed: HTTP ${registrationResponse.status}, redirect=${registrationLocation.split('?')[0] || '(none)'}`);
    registrationFlowDuration.add(Date.now() - startedAt);
    return;
  }

  const emailWaitStartedAt = Date.now();
  const code = waitForVerificationCode(email);
  verificationEmailWaitDuration.add(Date.now() - emailWaitStartedAt);
  if (!check({ code }, { 'verification email arrives in Mailpit': (r) => Boolean(r.code) })) {
    console.error(`No verification email arrived in Mailpit for ${email} within ${mailWaitMs} ms.`);
    registrationFlowDuration.add(Date.now() - startedAt);
    return;
  }

  const verificationPage = http.get(`${baseUrl}/verificar-otp?correo=${encodeURIComponent(email)}`, {
    tags: { name: 'GET /verificar-otp' },
  });
  const verificationPageOk = check(verificationPage, {
    'verification page returns 200': (r) => r.status === 200,
  });
  if (!verificationPageOk) {
    registrationFlowDuration.add(Date.now() - startedAt);
    return;
  }

  const verifyStartedAt = Date.now();
  const verificationResponse = http.post(`${baseUrl}/verificar-otp`, formBody({
    correo: email,
    codigo: code,
    _csrf: csrfFrom(verificationPage.body, 'verification page'),
  }), {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST /verificar-otp' },
  });
  verificationSubmitDuration.add(Date.now() - verifyStartedAt);
  const verificationLocation = verificationResponse.headers.Location || verificationResponse.headers.location || '';
  const verified = check(verificationResponse, {
    'verification completes account registration': (r) =>
      r.status === 302 && verificationLocation.includes('/registro/verificado'),
  });
  if (verified) console.log(`TEST_ACCOUNT_READY email=${email}`);
  registrationFlowDuration.add(Date.now() - startedAt);
}
