import http from 'k6/http';
import { check, fail } from 'k6';
import { Trend } from 'k6/metrics';

const paymentsUrl = (__ENV.PAYMENTS_URL || 'http://127.0.0.1:8185').replace(/\/$/, '');
const apiKey = __ENV.PAGOS_SERVICE_API_KEY;
const amount = Number(__ENV.PAYMENT_AMOUNT || 1000);
const vus = Number(__ENV.VUS || 1);
const iterations = Number(__ENV.ITERATIONS || 1);
const startedDuration = new Trend('payments_start_duration', true);
const statusDuration = new Trend('payments_status_duration', true);
const idempotencyDuration = new Trend('payments_idempotency_duration', true);
const runId = Date.now().toString(36);

if (!/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(paymentsUrl)) fail('Pagos load tests are restricted to localhost.');
if (!apiKey) fail('Pagos service key is not configured in Orquestador.');
if (!Number.isInteger(amount) || amount < 1 || amount > 1000000) fail('PAYMENT_AMOUNT must be between 1 and 1000000 COP.');
if (!Number.isInteger(vus) || vus < 1 || !Number.isInteger(iterations) || iterations < vus || iterations % vus !== 0) {
  fail('VUS and ITERATIONS must be positive integers, divisible, with ITERATIONS at least VUS.');
}
if ((vus > 5 || iterations > 5) && __ENV.ALLOW_HIGH_VOLUME !== 'true') {
  fail('Set ALLOW_HIGH_VOLUME=true only for an isolated Payments load-test database.');
}

export const options = {
  scenarios: { payment_flow: { executor: 'per-vu-iterations', vus, iterations: iterations / vus, maxDuration: '10m' } },
  thresholds: { http_req_failed: ['rate<0.05'], checks: ['rate>0.95'] },
};

export default function () {
  const reference = `k6-${runId}-${__VU}-${__ITER}`;
  const payload = JSON.stringify({
    referencia: reference,
    monto: amount,
    moneda: 'COP',
    descripcion: 'Pago simulado de prueba de rendimiento',
    pagador: `loadtest-${__VU}-${__ITER}@example.test`,
    metodoPago: 'PSE',
  });
  const params = { headers: { 'Content-Type': 'application/json', 'X-Pagos-Service-Key': apiKey }, tags: { module: 'payments' } };
  const start = Date.now();
  const created = http.post(`${paymentsUrl}/api/pagos`, payload, { ...params, tags: { name: 'POST /api/pagos' } });
  startedDuration.add(Date.now() - start);
  const createdOk = check(created, {
    'payment request is created': (r) => r.status === 201 && !!r.json('idProveedor'),
    'simulated payment is approved': (r) => r.status === 201 && r.json('estado') === 'APROBADO',
  });
  if (!createdOk) return;

  const providerId = created.json('idProveedor');
  const statusStarted = Date.now();
  const status = http.get(`${paymentsUrl}/api/pagos/${encodeURIComponent(providerId)}`, {
    headers: { 'X-Pagos-Service-Key': apiKey }, tags: { name: 'GET /api/pagos/:id' },
  });
  statusDuration.add(Date.now() - statusStarted);
  if (!check(status, { 'payment status is approved': (r) => r.status === 200 && r.json('estado') === 'APROBADO' })) return;

  const replayStarted = Date.now();
  const replay = http.post(`${paymentsUrl}/api/pagos`, payload, { ...params, tags: { name: 'POST /api/pagos idempotent replay' } });
  idempotencyDuration.add(Date.now() - replayStarted);
  check(replay, {
    'idempotent replay returns the original payment': (r) => r.status === 201 && r.json('idProveedor') === providerId,
  });
}
