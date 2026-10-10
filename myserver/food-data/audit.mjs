#!/usr/bin/env node
/** Offline inspection only: this command never connects to a DB or changes source data. */
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';
import { parseFoodCsv, auditFoodRows } from './audit-core.mjs';

const root = path.dirname(fileURLToPath(import.meta.url));
const hash = bytes => createHash('sha256').update(bytes).digest('hex');

export async function inspectFiles({ source, snapshot = null }) {
  const bytes = await fs.readFile(source);
  const rows = parseFoodCsv(bytes.toString('utf8'));
  const snapshotBytes = snapshot ? await fs.readFile(snapshot) : null;
  const db = snapshotBytes ? JSON.parse(snapshotBytes.toString('utf8')) : null;
  const report = auditFoodRows(rows, db);
  return {
    schemaVersion: 1,
    policyVersion: 'food-review-2026-10-06-v1',
    operation: 'inspection-only',
    approvalRequired: true,
    source: { file: path.basename(source), sha256: hash(bytes), rows: rows.length },
    snapshot: db ? { file: path.basename(snapshot), sha256: hash(snapshotBytes),
      capturedAt: db.capturedAt, target: db.target, foodRecordCount: db.foodRecordCount,
      runtimeDatabaseEvidence: db.runtimeDatabaseEvidence ?? null } : null,
    sourceEvidence: [
      { id: 'local-csv', scope: '원본 14열과 행 번호', confirmedUnitCorrections: 0,
        limitation: '식품코드·업체명·출처명·자료 기준일이 없어 공식 식품과의 동일성을 아직 확정하지 못했습니다.' },
      { id: 'public-standard', url: 'https://www.data.go.kr/data/15100064/standard.do', checkedOn: '2026-10-06',
        scope: '공식 데이터의 표기 사례와 제공 필드',
        observation: '공개 표의 흑미밥 D501-052000000-0001도 100ml/250ml로 표기됩니다. 이 사례는 로컬 햄버거의 올바른 단위에 대한 근거가 아닙니다.' },
      { id: 'mfds-api', url: 'https://www.data.go.kr/data/15127578/openapi.do', checkedOn: '2026-10-06',
        scope: '대조에 필요한 식품코드·업체명·출처·자료 기준일의 제공 여부',
        observation: '공식 서비스는 식별·출처 필드를 제공합니다. 현재 로컬 CSV에 이 필드가 없어 이름이나 일부 숫자만으로 연결하지 않습니다.' },
    ],
    ...report,
  };
}

async function main(args) {
  const options = { source: path.join(root, '../src/main/resources/data/food-master-v1.csv') };
  for (let i = 0; i < args.length; i++) {
    const flag = args[i], value = args[++i];
    if (!value || !['--source', '--db-snapshot', '--out'].includes(flag))
      throw new Error('Usage: node food-data/audit.mjs [--source file.csv] [--db-snapshot file.json] [--out new-report.json]');
    options[flag === '--db-snapshot' ? 'snapshot' : flag === '--out' ? 'out' : 'source'] = path.resolve(value);
  }
  const report = await inspectFiles(options);
  if (options.out) {
    if ([options.source, options.snapshot].filter(Boolean).some(input => path.resolve(input) === options.out))
      throw new Error('Report must not replace an input file');
    // Refuse to overwrite a previous review or a user's edits.
    await fs.writeFile(options.out, JSON.stringify(report, null, 2) + '\n', { flag: 'wx' });
  }
  const { reviewBlocks, ...totals } = report.summary;
  console.log(JSON.stringify({ operation: report.operation, source: report.source,
    summary: { ...totals, reviewBlocks: reviewBlocks.map(block => ({
      ...block, evidence: block.evidence.slice(0, 3), evidenceCount: block.evidence.length })) },
    dbComparison: { status: report.dbComparison.status, rowsMatched: report.dbComparison.rowsMatched,
      missingRows: report.dbComparison.unmatched.length, extraRows: report.dbComparison.extra.length,
      changedFields: report.dbComparison.fieldDrifts.length, invalidKeys: report.dbComparison.invalidKeys.length,
      otherDatasetRows: report.dbComparison.otherDatasetRows.length },
    output: options.out ? path.basename(options.out) : null }, null, 2));
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main(process.argv.slice(2)).catch(error => {
    console.error('Food review failed: ' + error.message); process.exitCode = 1;
  });
}
