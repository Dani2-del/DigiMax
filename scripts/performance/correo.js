import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Trend } from 'k6/metrics';

const correoUrl = (__ENV.CORREO_URL || 'http://127.0.0.1:8084').replace(/\/$/, '');
const mailpitUrl = (__ENV.MAILPIT_URL || 'http://127.0.0.1:8025').replace(/\/$/, '');
const apiKey = __ENV.MAIL_SERVICE_API_KEY;
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || 1);
const sendDuration = new Trend('correo_send_duration', true);
const deliveryWaitDuration = new Trend('correo_delivery_wait_duration', true);
const runId = Date.now().toString(36);

if (!/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(correoUrl)
    || !/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(mailpitUrl)) fail('Correo tests are restricted to local Correo and Mailpit.');
if (!apiKey) fail('Mail service key is not configured in Orquestador.');
if (!Number.isInteger(vus) || vus < 1 || !Number.isInteger(iterations) || iterations < vus || iterations % vus !== 0) {
  fail('VUS and ITERATIONS must be positive integers, divisible, with ITERATIONS at least VUS.');
}
if ((vus > 5 || iterations > 5) && __ENV.ALLOW_HIGH_VOLUME !== 'true') {
  fail('Set ALLOW_HIGH_VOLUME=true only for local Mailpit load tests.');
}

export const options = {
  scenarios: { correo_flow: { executor: 'per-vu-iterations', vus, iterations: iterations / vus, maxDuration: '10m' } },
  thresholds: { http_req_failed: ['rate<0.05'], checks: ['rate>0.95'] },
};

export function setup() {
  const response = http.get(`${mailpitUrl}/api/v1/messages?limit=1`, { tags: { name: 'GET Mailpit preflight' } });
  check(response, { 'Mailpit local API responds': (r) => r.status === 200 });
  if (response.status !== 200) fail('Mailpit local API is unavailable.');
}

export default function () {
  const recipient = `k6-${runId}-${__VU}-${__ITER}@example.test`;
  const payload = JSON.stringify({
    to: [recipient],
    subject: `DigiTrans local load test ${runId}`,
    text: `Local Mailpit delivery check for virtual user ${__VU}, iteration ${__ITER}.`,
    html: '',
    attachments: [],
  });
  const sentAt = Date.now();
  const sent = http.post(`${correoUrl}/api/emails`, payload, {
    headers: { 'Content-Type': 'application/json', 'X-Mail-Service-Key': apiKey },
    tags: { name: 'POST /api/emails' },
  });
  sendDuration.add(Date.now() - sentAt);
  if (!check(sent, { 'Correo accepts local message': (r) => r.status === 200 })) return;

  const waitStarted = Date.now();
  const deadline = waitStarted + 15000;
  let found = false;
  const search = `${mailpitUrl}/api/v1/search?query=${encodeURIComponent(`to:${recipient}`)}&limit=5`;
  while (Date.now() < deadline && !found) {
    const response = http.get(search, { tags: { name: 'GET Mailpit search' } });
    if (response.status === 200) {
      const messages = response.json('messages') || [];
      found = messages.some((message) => (message.To || []).some((to) => (to.Address || '').toLowerCase() === recipient));
    }
    if (!found) sleep(0.25);
  }
  deliveryWaitDuration.add(Date.now() - waitStarted);
  check(found, { 'Mailpit receives sent message': (value) => value === true });
}
