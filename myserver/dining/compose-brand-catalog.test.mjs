import { test } from 'node:test';
import assert from 'node:assert/strict';
import { composeBrandCatalog, run } from './compose-brand-catalog.mjs';

const fragment = (id, overrides = {}) => ({ schemaVersion: 2, catalogVersion: `input-${id}`,
  allowedSourceHosts: ['menus.example.com'], sources: [{ id, useApproval: 'PENDING',
    checkedAt: '2026-10-04', expiresAt: '2026-11-03', factsOnlyReview: { scopes: ['MENU_FACTS'] } }],
  brands: [{ id, name: id }], menus: [{ id, brandId: id, portion: null, calories: null, protein: 8,
    sourceId: id, supportingSourceIds: [id], checkedAt: '2026-10-04', expiresAt: '2026-11-03' }],
  branches: [], brandMenuScopes: [{ id, brandId: id, menuIds: [id] }], ...overrides });

test('composition is deterministic, file-only and does not change prior snapshots or partial facts', () => {
  const documents = [fragment('b'), fragment('a')], before = JSON.stringify(documents);
  const first = composeBrandCatalog('next.1', documents);
  assert.deepEqual(first, composeBrandCatalog('next.1', documents));
  assert.deepEqual(first, composeBrandCatalog('next.1', [...documents].reverse()));
  assert.equal(JSON.stringify(documents), before);
  assert.deepEqual(first.brands.map(brand => brand.id), ['a', 'b']);
  assert.deepEqual(first.allowedSourceHosts, ['menus.example.com']);
  assert.equal(first.menus[0].calories, null);
  assert.equal(first.menus[0].protein, 8);
  assert.equal(first.menus[0].portion, null);
  assert.equal(first.menus[0].expiresAt, '2026-11-03');
  assert.deepEqual(first.menus[0].supportingSourceIds, ['a']);
  assert.equal(first.sources[0].useApproval, 'PENDING');
  first.menus[0].protein = 0;
  assert.equal(documents[1].menus[0].protein, 8);
});

test('every duplicate identity fails, including identical data; no silent replacement', () => {
  for (const field of ['sources', 'brands', 'menus', 'branches', 'brandMenuScopes']) {
    const first = fragment('a', { [field]: [{ id: 'duplicate' }] });
    const second = fragment('b', { [field]: [{ id: 'duplicate' }] });
    assert.throws(() => composeBrandCatalog('next', [first, second]), new RegExp(`Conflicting identity: ${field}/duplicate`));
  }
});

test('legacy/malformed/unknown content is not silently promoted into a new reviewed catalog', () => {
  for (const malformed of [fragment('b', { schemaVersion: 1 }), fragment('b', { rawOriginalPhoto: 'excluded' }),
    fragment('b', { menus: null }), fragment('b', { sources: [{ id: 'bad/id' }] }),
    fragment('b', { allowedSourceHosts: ['https://menus.example.com'] })])
    assert.throws(() => composeBrandCatalog('next', [fragment('a'), malformed]));
  assert.throws(() => composeBrandCatalog('../unsafe', [fragment('a'), fragment('b')]));
  assert.throws(() => composeBrandCatalog('a'.repeat(81), [fragment('a'), fragment('b')]));
  assert.throws(() => composeBrandCatalog('-invalid', [fragment('a'), fragment('b')]));
  assert.throws(() => composeBrandCatalog('next', [fragment('a')]));
});

test('CLI argument errors are machine-readable and do not write files', () => {
  const output = [];
  assert.equal(run([], value => output.push(value)), 2);
  assert.equal(JSON.parse(output[0]).valid, false);
});
