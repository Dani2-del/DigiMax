import http from 'k6/http';
import { check } from 'k6';

const testSystem = (__ENV.TRANSPORT_SITM || 'TRANSCARIBE').toUpperCase();

function formBody(fields) {
  return Object.entries(fields)
    .map(([key, value]) => `${encodeURIComponent(key)}=${encodeURIComponent(value)}`)
    .join('&');
}

export function ensureTransportSystem(transportUrl) {
  if (!['TRANSCARIBE', 'TRANSMILENIO', 'TRANSMETRO'].includes(testSystem)) {
    check(null, { 'test SITM is supported': () => false });
    return false;
  }

  const menu = http.get(`${transportUrl}/menu`, {
    redirects: 0,
    tags: { name: 'GET /menu (SITM preflight)' },
  });
  if (!check(menu, { 'SITM preflight returns a page': (res) => res.status === 200 })) return false;
  if (!menu.body.includes('id="sitmChoiceForm"')) return true;

  const first = http.post(`${transportUrl}/menu/sistema`, formBody({
    sistema: testSystem,
    primeraConfirmacion: 'true',
  }), {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST /menu/sistema (SITM setup)' },
  });
  const firstLocation = first.headers.Location || first.headers.location || '';
  if (!check(first, {
    'first SITM confirmation is accepted': (res) => res.status === 302
      && firstLocation.includes('/menu?confirmarSITM=true'),
  })) return false;

  const confirmation = http.get(`${transportUrl}/menu?confirmarSITM=true`, {
    redirects: 0,
    tags: { name: 'GET /menu (SITM confirmation)' },
  });
  if (!check(confirmation, {
    'second SITM confirmation page returns 200': (res) => res.status === 200
      && res.body.includes('name="segundaConfirmacion"'),
  })) return false;
  const second = http.post(`${transportUrl}/menu/sistema/confirmar`, formBody({
    sistema: testSystem,
    segundaConfirmacion: 'true',
  }), {
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    redirects: 0,
    tags: { name: 'POST /menu/sistema/confirmar (SITM setup)' },
  });
  const secondLocation = second.headers.Location || second.headers.location || '';
  return check(second, {
    'SITM is saved for the test account': (res) => res.status === 302
      && secondLocation.endsWith('/menu'),
  });
}
