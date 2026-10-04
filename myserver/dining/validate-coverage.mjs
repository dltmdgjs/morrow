import { createHash } from 'node:crypto';
import { readFileSync, statSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

// File-only inventory accounting. This does not crawl sites, approve reuse or activate menus.
const fail = message => { throw new Error(message); };
const nonempty = value => typeof value === 'string' && value.trim().length > 0;
const identifier = value => typeof value === 'string' && /^[A-Za-z0-9_.:-]{1,160}$/.test(value);
const array = (value, label) => Array.isArray(value) ? value : fail(`${label}: expected array`);
const unique = (values, label) => {
  const result = new Map();
  for (const value of values) {
    if (!value || !identifier(value.id) || result.has(value.id)) fail(`${label}: missing/duplicate ID`);
    result.set(value.id, value);
  }
  return result;
};
const https = (value, label) => {
  if (!nonempty(value)) fail(`${label}: expected public HTTPS URL`);
  try {
    const url = new URL(value);
    if (url.protocol !== 'https:' || url.username || url.password) fail('invalid URL');
  } catch { fail(`${label}: expected public HTTPS URL`); }
};
const date = value => {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const parsed = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(parsed.valueOf()) && parsed.toISOString().slice(0, 10) === value;
};

export function validateCoverage(catalog, coverage) {
  if (!catalog || !coverage || coverage.coverageSchemaVersion !== 1) fail('Unsupported coverage schema');
  if (!nonempty(catalog.catalogVersion) || coverage.catalogVersion !== catalog.catalogVersion)
    fail('Catalog/coverage version mismatch');
  if (!date(coverage.reviewedAt)) fail('Invalid reviewedAt date');
  const catalogBrands = unique(array(catalog.brands, 'catalog.brands'), 'catalog.brands');
  const menus = unique(array(catalog.menus, 'catalog.menus'), 'catalog.menus');
  for (const menu of menus.values()) {
    if (!catalogBrands.has(menu.brandId)) fail(`Unknown menu brand: ${menu.id}`);
  }
  const inventories = new Map();
  const seenInventoryIds = new Set();
  const references = new Set();
  const reports = [];
  for (const brand of array(coverage.brands, 'coverage.brands')) {
    if (!brand || !identifier(brand.brandId) || inventories.has(brand.brandId)) fail('Missing/duplicate inventory brand');
    if (!catalogBrands.has(brand.brandId)) fail(`Inventory brand is not registered: ${brand.brandId}`);
    inventories.set(brand.brandId, brand);
    if (typeof brand.inventoryComplete !== 'boolean') fail(`Missing completeness flag: ${brand.brandId}`);
    if (!brand.inventoryComplete && !nonempty(brand.incompleteReason)) fail(`Missing incomplete reason: ${brand.brandId}`);
    const sources = array(brand.inventorySources, `${brand.brandId}.inventorySources`);
    if (!sources.length) fail(`Missing inventory sources: ${brand.brandId}`);
    sources.forEach(source => https(source, `${brand.brandId}.inventorySources`));
    const items = array(brand.items, `${brand.brandId}.items`);
    if (!items.length && brand.inventoryComplete) fail(`Empty complete inventory: ${brand.brandId}`);
    let includedProducts = 0, excludedProducts = 0, pendingProducts = 0, catalogRecords = 0;
    for (const item of items) {
      if (!item || !identifier(item.inventoryId) || seenInventoryIds.has(item.inventoryId)) fail('Missing/duplicate inventory ID');
      seenInventoryIds.add(item.inventoryId);
      if (!nonempty(item.name) || !nonempty(item.category)) fail(`Missing inventory identity: ${item.inventoryId}`);
      https(item.sourceUrl, item.inventoryId);
      if (!nonempty(item.reason)) fail(`Missing disposition reason: ${item.inventoryId}`);
      const additional = item.additionalCatalogMenuIds === undefined ? []
        : array(item.additionalCatalogMenuIds, `${item.inventoryId}.additionalCatalogMenuIds`);
      if (item.disposition === 'INCLUDED') {
        includedProducts++;
        const ids = [item.catalogMenuId, ...additional];
        if (ids.some(id => !identifier(id)) || new Set(ids).size !== ids.length)
          fail(`Missing/duplicate included reference: ${item.inventoryId}`);
        for (const id of ids) {
          if (!menus.has(id) || menus.get(id).brandId !== brand.brandId) fail(`Invalid menu reference: ${id}`);
          if (references.has(id)) fail(`Duplicate primary menu reference; normalize aliases: ${id}`);
          references.add(id);
          catalogRecords++;
        }
      } else if (item.disposition === 'EXCLUDED' || item.disposition === 'PENDING') {
        if (item.catalogMenuId != null || additional.length) fail(`Non-included item has menu references: ${item.inventoryId}`);
        if (item.disposition === 'EXCLUDED') excludedProducts++;
        else pendingProducts++;
      } else fail(`Invalid disposition: ${item.inventoryId}`);
    }
    reports.push({ brandId: brand.brandId, name: catalogBrands.get(brand.brandId).name,
      inventoryComplete: brand.inventoryComplete, inventoryItems: items.length,
      includedProducts, catalogRecords, additionalRecords: catalogRecords - includedProducts,
      excludedProducts, pendingProducts });
  }
  for (const id of catalogBrands.keys()) if (!inventories.has(id)) fail(`Missing brand inventory: ${id}`);
  for (const id of menus.keys()) if (!references.has(id)) fail(`Unaccounted catalog menu: ${id}`);
  const deferredBrands = array(coverage.deferredBrands ?? [], 'coverage.deferredBrands');
  const deferredIds = new Set();
  for (const brand of deferredBrands) {
    if (!identifier(brand.brandId) || !nonempty(brand.name) || !nonempty(brand.reason)
      || brand.inventoryComplete !== false || catalogBrands.has(brand.brandId) || deferredIds.has(brand.brandId))
      fail('Invalid/duplicate deferred brand');
    deferredIds.add(brand.brandId);
    const sources = array(brand.inventorySources, `${brand.brandId}.inventorySources`);
    if (!sources.length) fail('Missing deferred brand source');
    sources.forEach(source => https(source, brand.brandId));
  }
  reports.sort((a, b) => a.brandId.localeCompare(b.brandId, 'en'));
  const sum = field => reports.reduce((total, brand) => total + brand[field], 0);
  return { valid: true, catalogVersion: catalog.catalogVersion, reviewedAt: coverage.reviewedAt,
    completenessIsReviewerAssertion: true,
    registeredBrands: reports.length, completeBrandInventories: reports.filter(b => b.inventoryComplete).length,
    deferredBrands: deferredBrands.length, inventoryItems: sum('inventoryItems'),
    includedProducts: sum('includedProducts'), catalogRecords: sum('catalogRecords'),
    additionalRecords: sum('additionalRecords'), excludedProducts: sum('excludedProducts'),
    pendingProducts: sum('pendingProducts'), brands: reports };
}

export function run(args, write = console.log) {
  try {
    if (args.length !== 2) fail('Usage: node dining/validate-coverage.mjs <catalog.json> <coverage.json>');
    const [catalogBytes, coverageBytes] = args.map(path => {
      let bytes;
      try {
        const stat = statSync(path);
        if (!stat.isFile() || stat.size > 4 * 1024 * 1024) fail('File must be local JSON <= 4 MiB');
        bytes = readFileSync(path);
        if (bytes.length > 4 * 1024 * 1024) fail('File exceeds size limit');
      } catch { fail('Could not read local JSON file <= 4 MiB'); }
      return bytes;
    });
    const result = validateCoverage(JSON.parse(catalogBytes.toString('utf8')), JSON.parse(coverageBytes.toString('utf8')));
    const hash = bytes => createHash('sha256').update(bytes).digest('hex');
    write(JSON.stringify({ ...result, catalogSha256: hash(catalogBytes), coverageSha256: hash(coverageBytes) }, null, 2));
    return 0;
  } catch (error) {
    write(JSON.stringify({ valid: false, error: error instanceof SyntaxError
      ? 'Could not parse catalog/coverage JSON' : error.message }));
    return 2;
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url))
  process.exitCode = run(process.argv.slice(2));
