import test from 'node:test';
import assert from 'node:assert/strict';
import { permissionAlternatives, scanEndpoints, buildMatrix, mergeEndpoints } from './gen-perm-endpoint-matrix.mjs';

test('unified admission preserves all three independent permission alternatives', () => {
  const endpoint=scanEndpoints().find(e=>e.path==='/ops/merchants/admissions');
  assert.deepEqual(permissionAlternatives(endpoint.perm),['MERCHANT_APPLY_AUDIT','MERCHANT_APPLY_ONBEHALF','MERCHANT_SELFOP_CREATE']);
});

test('multiline conditional permission retains both action branches', () => {
  const endpoint = scanEndpoints().find(e => e.path === '/ops/points/statement-change');
  assert.deepEqual(permissionAlternatives(endpoint.perm), ['FINANCE_PAYOUT_EXECUTE', 'FINANCE_SETTLE_EXECUTE']);
  const { matrix } = buildMatrix();
  assert.ok(matrix.FINANCE.includes('POST /ops/points/statement-change'));
  for (const role of ['BD', 'CUSTOMER_SERVICE']) {
    if (matrix[role]) assert.ok(!matrix[role].includes('POST /ops/points/statement-change'));
  }
});

test('single permission and unguarded remain distinct', () => {
  assert.deepEqual(permissionAlternatives('FINANCE_SETTLE_READ'), ['FINANCE_SETTLE_READ']);
  assert.deepEqual(permissionAlternatives(null), []);
  const endpoints = scanEndpoints();
  assert.equal(endpoints.find(e => e.path === '/ops/captcha').perm, null);
});


test('literal production permissions stay guarded and runtime fixtures are excluded', () => {
  const endpoints = scanEndpoints();
  const key = e => `${e.method} ${e.path}`;
  assert.equal(endpoints.filter(e => key(e) === 'GET /ops/menu').length, 1);
  const conditional=endpoints.filter(e=>key(e)==='GET /ops/promotion/activities');
  assert.equal(conditional.length,2);
  assert.deepEqual(new Set(conditional.map(e=>e.condition)),new Set(['model!=unified','model=unified']));
  assert.equal(endpoints.find(e => key(e) === 'GET /ops/platform-mall/orders').perm, '=commerce:platform:orders:read');
  assert.equal(endpoints.find(e => key(e) === 'GET /ops/platform-mall/claims').perm, '=commerce:platform:claims:read');
  assert.equal(endpoints.find(e => key(e) === 'GET /ops/platform-mall/cash').perm, '=commerce:platform:cash:read');
  const { matrix } = buildMatrix();
  assert.ok(!matrix.ANALYST.includes('GET /ops/platform-mall/orders'));
  assert.equal(endpoints.find(e => key(e) === 'POST /ops/stores/{storeNo}/operational-review/decide').perm, 'MERCHANT_APPLY_AUDIT');
});

test('alternative implementations of one endpoint with the same permission are one matrix row', () => {
  const rows = mergeEndpoints([
    { method: 'POST', path: '/ops/inventory/repair-projection', perm: 'INVENTORY_PROJECTION_REPAIR', condition: '' },
    { method: 'POST', path: '/ops/inventory/repair-projection', perm: 'INVENTORY_PROJECTION_REPAIR', condition: '' },
  ]);
  assert.equal(rows.length, 1);
  assert.equal(rows[0].perm, 'INVENTORY_PROJECTION_REPAIR');
});

test('one endpoint declared with different permissions still fails', () => {
  assert.throws(() => mergeEndpoints([
    { method: 'GET', path: '/ops/x', perm: 'A', condition: '' },
    { method: 'GET', path: '/ops/x', perm: 'B', condition: '' },
  ]), /Duplicate production endpoint with different permissions: GET \/ops\/x/);
});

test('the inventory local and remote-unavailable controllers no longer break the scan', () => {
  const paths = scanEndpoints().filter(e => e.path.startsWith('/ops/inventory/')).map(e => `${e.method} ${e.path}`);
  for (const p of ['POST /ops/inventory/repair-projection', 'GET /ops/inventory/recon', 'GET /ops/inventory/link-health'])
    assert.equal(paths.filter(x => x === p).length, 1, p);
});
