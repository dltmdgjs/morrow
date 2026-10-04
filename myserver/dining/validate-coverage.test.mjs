import { test } from 'node:test';
import assert from 'node:assert/strict';
import { run, validateCoverage } from './validate-coverage.mjs';

// Synthetic facts only: these are not real brand or nutrition data.
function fixture() {
  return {
    catalog: { catalogVersion: 'synthetic-1', brands: [{ id: 'demo', name: 'Demo' }],
      menus: [{ id: 'meal-a', brandId: 'demo' }, { id: 'meal-a-large', brandId: 'demo' }] },
    coverage: { coverageSchemaVersion: 1, catalogVersion: 'synthetic-1', reviewedAt: '2026-10-04',
      brands: [{ brandId: 'demo', inventoryComplete: true, inventorySources: ['https://example.com/menu'],
        items: [
          { inventoryId: 'demo:a', name: 'A', category: 'meal', sourceUrl: 'https://example.com/menu',
            disposition: 'INCLUDED', catalogMenuId: 'meal-a', additionalCatalogMenuIds: ['meal-a-large'], reason: 'Named portions' },
          { inventoryId: 'demo:drink', name: 'Drink', category: 'drink', sourceUrl: 'https://example.com/menu',
            disposition: 'EXCLUDED', catalogMenuId: null, reason: 'Outside meal scope' },
          { inventoryId: 'demo:b', name: 'B', category: 'meal', sourceUrl: 'https://example.com/menu',
            disposition: 'PENDING', catalogMenuId: null, reason: 'Identity not confirmed' }
        ] }], deferredBrands: [] }
  };
}
const check = ({ catalog, coverage }) => validateCoverage(catalog, coverage);

test('separates original products, portion records, exclusions and pending items', () => {
  const report = check(fixture());
  assert.equal(report.includedProducts, 1);
  assert.equal(report.catalogRecords, 2);
  assert.equal(report.additionalRecords, 1);
  assert.equal(report.excludedProducts, 1);
  assert.equal(report.pendingProducts, 1);
  assert.equal(report.completenessIsReviewerAssertion, true);
});
test('rejects silent omitted catalog menus', () => {
  const f = fixture(); f.coverage.brands[0].items[0].additionalCatalogMenuIds = [];
  assert.throws(() => check(f), /Unaccounted catalog menu/);
});
test('rejects duplicate catalog IDs', () => {
  const f = fixture(); f.catalog.menus.push(f.catalog.menus[0]);
  assert.throws(() => check(f), /duplicate ID/);
});
test('rejects duplicate inventory and primary references rather than inflating counts', () => {
  const f = fixture(); f.coverage.brands[0].items.push({ ...f.coverage.brands[0].items[0] });
  assert.throws(() => check(f), /duplicate inventory ID/);
  f.coverage.brands[0].items.at(-1).inventoryId = 'demo:alias';
  assert.throws(() => check(f), /normalize aliases/);
});
test('rejects references to missing or other brand menus', () => {
  const f = fixture(); f.catalog.menus[0].brandId = 'missing';
  assert.throws(() => check(f), /Unknown menu brand/);
  f.catalog.menus[0].brandId = 'other'; f.catalog.brands.push({ id: 'other', name: 'Other' });
  assert.throws(() => check(f), /Invalid menu reference/);
});
test('requires each registered brand to have an inventory', () => {
  const f = fixture(); f.catalog.brands.push({ id: 'other', name: 'Other' });
  assert.throws(() => check(f), /Missing brand inventory/);
});
test('rejects excluded references, unknown disposition and blank reasons', () => {
  const f = fixture(); const item = f.coverage.brands[0].items[1]; item.catalogMenuId = 'meal-a';
  assert.throws(() => check(f), /Non-included item/);
  item.catalogMenuId = null; item.disposition = 'IGNORED';
  assert.throws(() => check(f), /Invalid disposition/);
  item.disposition = 'EXCLUDED'; item.reason = ' ';
  assert.throws(() => check(f), /Missing disposition reason/);
});
test('rejects invalid dates and mismatched versions', () => {
  const f = fixture(); f.coverage.reviewedAt = '2026-02-30';
  assert.throws(() => check(f), /Invalid reviewedAt/);
  f.coverage.reviewedAt = ['2026-10-04'];
  assert.throws(() => check(f), /Invalid reviewedAt/);
  f.coverage.reviewedAt = '2026-10-04'; f.coverage.catalogVersion = 'different';
  assert.throws(() => check(f), /version mismatch/);
});
test('requires explicit incomplete reason and public HTTPS inventory sources', () => {
  const f = fixture(); f.coverage.brands[0].inventoryComplete = false;
  assert.throws(() => check(f), /Missing incomplete reason/);
  f.coverage.brands[0].incompleteReason = 'Last page unavailable';
  assert.equal(check(f).completeBrandInventories, 0);
  f.coverage.brands[0].inventorySources = ['http://example.com/menu'];
  assert.throws(() => check(f), /HTTPS/);
  f.coverage.brands[0].inventorySources = ['https://user:secret@example.com/menu'];
  assert.throws(() => check(f), /HTTPS/);
  f.coverage.brands[0].inventorySources = [['https://example.com/menu']];
  assert.throws(() => check(f), /HTTPS/);
  f.coverage.brands[0].inventorySources = ['https://example.com/menu'];
  f.coverage.brands[0].items[0].sourceUrl = ['https://example.com/menu'];
  assert.throws(() => check(f), /HTTPS/);
});
test('does not count deferred inaccessible brands as registered', () => {
  const f = fixture(); f.coverage.deferredBrands = [{ brandId: 'held', name: 'Held',
    inventoryComplete: false, inventorySources: ['https://example.com/held'], reason: 'Public access failed' }];
  assert.equal(check(f).registeredBrands, 1);
  assert.equal(check(f).deferredBrands, 1);
  f.coverage.deferredBrands[0].brandId = 'demo';
  assert.throws(() => check(f), /Invalid\/duplicate deferred brand/);
});
test('same inputs produce the same report without mutations', () => {
  const f = fixture(); const before = JSON.stringify(f);
  assert.deepEqual(check(f), check(f));
  assert.equal(JSON.stringify(f), before);
});
test('CLI returns errors for missing files and invalid arguments without starting services', () => {
  const lines = [];
  assert.equal(run([], line => lines.push(line)), 2);
  assert.equal(JSON.parse(lines[0]).valid, false);
  assert.equal(run(['/nonexistent/catalog.json', '/nonexistent/coverage.json'], line => lines.push(line)), 2);
  assert.equal(JSON.parse(lines[1]).valid, false);
});
test('synthetic checked-in files validate and return stable byte hashes', () => {
  const args = ['example-catalog.json', 'example-coverage.json'].map(name => new URL(name, import.meta.url).pathname);
  const lines = [];
  assert.equal(run(args, line => lines.push(line)), 0);
  assert.equal(run(args, line => lines.push(line)), 0);
  assert.equal(lines[0], lines[1]);
  const report = JSON.parse(lines[0]);
  assert.equal(report.catalogRecords, 3);
  assert.match(report.catalogSha256, /^[a-f0-9]{64}$/);
  assert.match(report.coverageSha256, /^[a-f0-9]{64}$/);
});
test('unparseable file errors never expose its contents', () => {
  const lines = [];
  assert.equal(run([new URL('validate-coverage.mjs', import.meta.url).pathname,
    new URL('example-coverage.json', import.meta.url).pathname], line => lines.push(line)), 2);
  assert.deepEqual(JSON.parse(lines[0]), { valid: false, error: 'Could not parse catalog/coverage JSON' });
});
test('invalid unbounded identifiers fail without echoing their contents', () => {
  const f = fixture(); f.coverage.brands[0].items[0].inventoryId = 'x'.repeat(161);
  assert.throws(() => check(f), /^Error: Missing\/duplicate inventory ID$/);
});
