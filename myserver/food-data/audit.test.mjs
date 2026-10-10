import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { inspectFiles } from './audit.mjs';

const run = promisify(execFile);
const cli = fileURLToPath(new URL('./audit.mjs', import.meta.url));
const csv = [
  '식품명,영양성분함량기준량,에너지(kcal),수분(g),단백질(g),지방(g),탄수화물(g),당류(g),식이섬유(g),나트륨(mg),콜레스테롤(mg),포화지방산(g),트랜스지방산(g),식품중량',
  '합성 음식,100g,165,50,10,5,20,,,12,,,,200g',
  '합성 음식,100g,165,50,10,5,20,,,12,,,,200g',
].join('\n') + '\n';

async function fixture(t) {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'food-audit-test-'));
  t.after(() => fs.rm(directory, { recursive: true, force: true }));
  const source = path.join(directory, 'synthetic.csv');
  await fs.writeFile(source, csv);
  return { directory, source, out: path.join(directory, 'review.json') };
}

test('file inspection is deterministic and records source bytes without changing them', async t => {
  const { source } = await fixture(t);
  const first = await inspectFiles({ source });
  assert.deepEqual(first, await inspectFiles({ source }));
  assert.deepEqual(first.source, { file: 'synthetic.csv',
    sha256: createHash('sha256').update(csv).digest('hex'), rows: 2 });
  assert.equal(first.operation, 'inspection-only');
  assert.equal(first.approvalRequired, true);
  assert.equal(first.snapshot, null);
  assert.equal(first.dbComparison.status, 'not-checked');
  assert.equal(first.summary.exactDuplicateExcessRows, 1);
  assert.equal(first.items[0].sugar, null);
  assert.equal(await fs.readFile(source, 'utf8'), csv);
});

test('a supplied snapshot is a local file input, not a database connection', async t => {
  const { directory, source } = await fixture(t);
  const report = await inspectFiles({ source });
  const snapshot = path.join(directory, 'snapshot.json');
  const data = { schemaVersion: 1, capturedAt: '2026-10-06T12:00:00Z',
    target: { host: 'not-a-real-host.invalid', database: 'synthetic', readOnly: true },
    rows: report.items.map(row => ({ ...row, id: String(row.sourceRowNumber + 50),
      sourceDataset: 'food-db-v1', searchName: '합성음식' })),
    recordReferences: [{ foodMasterId: '51', recordCount: 2 }], foodRecordCount: 2 };
  const bytes = JSON.stringify(data);
  await fs.writeFile(snapshot, bytes);
  const checked = await inspectFiles({ source, snapshot });
  assert.equal(checked.dbComparison.status, 'same');
  assert.equal(checked.dbComparison.rowsMatched, 2);
  assert.deepEqual(checked.items.map(row => row.recordCount), [2, 0]);
  assert.equal(checked.snapshot.foodRecordCount, 2);
  assert.equal(checked.snapshot.sha256, createHash('sha256').update(bytes).digest('hex'));
  assert.equal(await fs.readFile(snapshot, 'utf8'), bytes);
});

test('the CLI prints compact totals and creates no output when --out is absent', async t => {
  const { directory, source } = await fixture(t);
  const before = await fs.readdir(directory);
  const result = await run(process.execPath, [cli, '--source', source]);
  const totals = JSON.parse(result.stdout);
  assert.equal(result.stderr, '');
  assert.equal(totals.source.rows, 2);
  assert.equal(totals.output, null);
  assert.equal(totals.dbComparison.status, 'not-checked');
  assert.equal(Object.hasOwn(totals, 'items'), false);
  assert.deepEqual(await fs.readdir(directory), before);
});

test('a new report contains review decisions but no applied corrections', async t => {
  const { source, out } = await fixture(t);
  const result = await run(process.execPath, [cli, '--source', source, '--out', out]);
  assert.equal(JSON.parse(result.stdout).output, 'review.json');
  const saved = JSON.parse(await fs.readFile(out, 'utf8'));
  assert.equal(saved.summary.confirmedCorrections, 0);
  assert.ok(saved.items.every(item => item.proposedUnit === null));
  assert.ok(saved.duplicateGroups.every(group => group.applied === false));
  assert.equal(await fs.readFile(source, 'utf8'), csv);
});

test('an existing review is never overwritten', async t => {
  const { source, out } = await fixture(t);
  const original = 'user-edited review';
  await fs.writeFile(out, original);
  await assert.rejects(run(process.execPath, [cli, '--source', source, '--out', out]), error => {
    assert.match(error.stderr, /EEXIST/); return true;
  });
  assert.equal(await fs.readFile(out, 'utf8'), original);
  assert.equal(await fs.readFile(source, 'utf8'), csv);
});

test('a report cannot replace the source CSV', async t => {
  const { source } = await fixture(t);
  await assert.rejects(run(process.execPath, [cli, '--source', source, '--out', source]), error => {
    assert.match(error.stderr, /must not replace an input/); return true;
  });
  assert.equal(await fs.readFile(source, 'utf8'), csv);
});

test('a report cannot replace the database snapshot', async t => {
  const { directory, source } = await fixture(t);
  const snapshot = path.join(directory, 'snapshot.json');
  const bytes = JSON.stringify({ rows: [], recordReferences: [] });
  await fs.writeFile(snapshot, bytes);
  await assert.rejects(run(process.execPath, [cli, '--source', source,
    '--db-snapshot', snapshot, '--out', snapshot]), error => {
    assert.match(error.stderr, /must not replace an input/); return true;
  });
  assert.equal(await fs.readFile(snapshot, 'utf8'), bytes);
});

test('invalid inputs and CLI options fail without producing a report', async t => {
  const { source, out } = await fixture(t);
  await fs.writeFile(source, 'invalid header\n');
  await assert.rejects(run(process.execPath, [cli, '--source', source, '--out', out]), error => {
    assert.match(error.stderr, /헤더/); return true;
  });
  await assert.rejects(fs.access(out), { code: 'ENOENT' });
  await assert.rejects(run(process.execPath, [cli, '--unexpected', 'value']), error => {
    assert.match(error.stderr, /Usage:/); return true;
  });
});
