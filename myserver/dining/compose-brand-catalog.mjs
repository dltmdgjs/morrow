import { readFileSync, statSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

// Mechanical composition only. Does not approve sources, renew dates, fetch data or write files.
// The server's independent Java validator remains authoritative for publication eligibility.
const fields = ['sources', 'brands', 'menus', 'branches', 'brandMenuScopes'];
const required = ['schemaVersion', 'catalogVersion', 'allowedSourceHosts', ...fields];
const fail = message => { throw new Error(message); };
const read = path => {
  if (!statSync(path).isFile() || statSync(path).size > 4 * 1024 * 1024) fail('Expected local JSON <= 4 MiB');
  return JSON.parse(readFileSync(path, 'utf8'));
};

export function composeBrandCatalog(catalogVersion, documents) {
  if (typeof catalogVersion !== 'string' || !/^[A-Za-z0-9][A-Za-z0-9_.-]{0,79}$/.test(catalogVersion))
    fail('Invalid target catalog version');
  if (!Array.isArray(documents) || documents.length < 2) fail('A base and at least one reviewed fragment are required');
  const registries = Object.fromEntries(fields.map(field => [field, new Map()]));
  const hosts = new Set();
  for (const document of documents) {
    if (!document || document.schemaVersion !== 2 || Object.keys(document).some(key => !required.includes(key))
        || required.some(key => !Object.hasOwn(document, key))) fail('Expected strict schema-2 catalog/fragment');
    if (typeof document.catalogVersion !== 'string' || !document.catalogVersion.trim()) fail('Missing input catalog version');
    if (!Array.isArray(document.allowedSourceHosts) || document.allowedSourceHosts.some(host =>
        typeof host !== 'string' || !/^[a-z0-9]+(?:[.-][a-z0-9]+)+$/.test(host))) fail('Invalid source host list');
    document.allowedSourceHosts.forEach(host => hosts.add(host));
    for (const field of fields) {
      if (!Array.isArray(document[field])) fail(`Expected array: ${field}`);
      for (const value of document[field]) {
        if (!value || typeof value.id !== 'string' || !/^[A-Za-z0-9_.-]{1,80}$/.test(value.id)) fail(`Invalid identity: ${field}`);
        // Even identical duplicate identities must be explicitly resolved by the reviewer.
        if (registries[field].has(value.id)) fail(`Conflicting identity: ${field}/${value.id}`);
        registries[field].set(value.id, structuredClone(value));
      }
    }
  }
  const output = { schemaVersion: 2, catalogVersion, allowedSourceHosts: [...hosts].sort() };
  for (const field of fields) output[field] = [...registries[field].values()].sort((a, b) => a.id < b.id ? -1 : a.id > b.id ? 1 : 0);
  return output;
}

export function run(args, write = console.log) {
  try {
    if (args.length < 3) fail('Usage: node dining/compose-brand-catalog.mjs <new-version> <base.json> <fragment.json> [...]');
    write(JSON.stringify(composeBrandCatalog(args[0], args.slice(1).map(read)), null, 2));
    return 0;
  } catch (error) {
    write(JSON.stringify({ valid: false, error: error instanceof SyntaxError ? 'Could not parse local JSON' : error.message }));
    return 2;
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url))
  process.exitCode = run(process.argv.slice(2));
