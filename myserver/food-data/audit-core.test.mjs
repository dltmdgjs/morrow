import test from 'node:test';
import assert from 'node:assert/strict';
import { parseFoodCsv, auditFoodRows } from './audit-core.mjs';

const HEADERS = [
  '식품명', '영양성분함량기준량', '에너지(kcal)', '수분(g)', '단백질(g)',
  '지방(g)', '탄수화물(g)', '당류(g)', '식이섬유(g)', '나트륨(mg)',
  '콜레스테롤(mg)', '포화지방산(g)', '트랜스지방산(g)', '식품중량',
];

function cells(name, { unit = 'g', calories = '165', protein = '10', carbohydrate = '20', fat = '5', serving = '100', ...overrides } = {}) {
  const result = [name, `100${unit}`, calories, '0', protein, fat, carbohydrate, '0', '0', '0', '0', '0', '0', serving === null ? '' : `${serving}${unit}`];
  for (const [index, value] of Object.entries(overrides)) result[Number(index)] = value;
  return result;
}

function escaped(value) {
  return /[",\r\n]/.test(value) ? `"${value.replaceAll('"', '""')}"` : value;
}

function csv(records, { newline = '\n', bom = false, trailing = true } = {}) {
  return `${bom ? '\uFEFF' : ''}${[HEADERS, ...records].map(record => record.map(escaped).join(',')).join(newline)}${trailing ? newline : ''}`;
}

function dbRow(row, id = `food-${row.sourceRowNumber}`) {
  const { sourceRowNumber, name, baseAmount, baseUnit, servingWeight, calories, carbohydrate, protein, fat, sugar, fiber, sodium } = row;
  return {
    id, sourceDataset: 'food-db-v1', sourceRowNumber, name,
    searchName: name.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, '').normalize('NFC').replace(/[ \t\n\x0B\f\r]+/g, '').toLowerCase(),
    baseAmount, baseUnit, servingWeight, calories, carbohydrate, protein, fat, sugar, fiber, sodium,
  };
}

function deepFreeze(value) {
  if (value !== null && typeof value === 'object') {
    Object.freeze(value);
    for (const nested of Object.values(value)) deepFreeze(nested);
  }
  return value;
}

test('BOM, CRLF, commas, escaped quotes, and multiline fields preserve raw content and first physical line', () => {
  const records = [cells('계란, "특선"\r\n덮밥'), cells('두 번째 음식', { serving: null })];
  const rows = parseFoodCsv(`${csv(records, { newline: '\r\n', bom: true })}\r\n`);
  assert.equal(rows.length, 2);
  assert.equal(rows[0].name, '계란, "특선"\r\n덮밥');
  assert.deepEqual(rows[0].raw, records[0]);
  assert.deepEqual(rows.map(row => row.sourceRowNumber), [1, 2]);
  assert.deepEqual(rows.map(row => row.csvLine), [2, 4]);
  assert.equal(rows[1].servingWeight, null);
});

test('bare final empty lines are ignored, but internal or explicit 14-column empty data rows are rejected', () => {
  assert.equal(parseFoodCsv(`${csv([cells('음식')])}\n\n`).length, 1);
  assert.throws(() => parseFoodCsv(`${HEADERS.join(',')}\n\n${cells('음식').join(',')}\n`), /14열/);
  assert.throws(() => parseFoodCsv(`${csv([cells('음식')])}${','.repeat(13)}\n`), /식품명/);
});

test('headers require the exact 14 names and order, and record widths must match', () => {
  assert.throws(() => parseFoodCsv(csv([cells('음식')]).replace('식품명,', '식품 이름,')), /헤더/);
  assert.throws(() => parseFoodCsv(`${HEADERS.slice(0, 13).join(',')}\n`), /헤더/);
  const swapped = [...HEADERS];
  [swapped[2], swapped[3]] = [swapped[3], swapped[2]];
  assert.throws(() => parseFoodCsv(swapped.join(',')), /헤더/);
  assert.throws(() => parseFoodCsv(csv([cells('음식').slice(0, 13)])), /14열/);
  assert.throws(() => parseFoodCsv(csv([[...cells('음식'), 'extra']])), /14열/);
});

test('malformed quote sequences fail rather than misaligning logical source rows', () => {
  assert.throws(() => parseFoodCsv(`${HEADERS.join(',')}\n"unfinished`), /닫히지/);
  assert.throws(() => parseFoodCsv(`${HEADERS.join(',')}\nbad"name,100g,1`), /따옴표 위치/);
  assert.throws(() => parseFoodCsv(`${HEADERS.join(',')}\n"closed"x,100g,1`), /닫힌 따옴표/);
});

test('required calories/protein and every present nutrition field must be nonnegative finite decimals', () => {
  for (const index of [2, 4]) assert.throws(() => parseFoodCsv(csv([cells('음식', { [index]: '' })])), /필요/);
  for (const index of Array.from({ length: 11 }, (_, offset) => offset + 2)) {
    for (const invalid of ['-1', 'NaN', 'Infinity', '1e309', '2mg', '1,000']) {
      assert.throws(() => parseFoodCsv(csv([cells('음식', { [index]: invalid })])), /비음수 유한/);
    }
  }
  const row = parseFoodCsv(csv([cells('음식', { calories: '9007199254740993.1', protein: '.5', fat: '-0', carbohydrate: '2e1' })]))[0];
  assert.equal(row.calories, '9007199254740993.1');
  assert.equal(row.protein, '.5');
  assert.equal(row.fat, '-0');
  assert.equal(row.carbohydrate, '2e1');
});

test('base quantity is exactly 100g/ml, and optional serving amount is positive with a matching unit', () => {
  for (const base of ['99g', '0g', '100kg', '100 g', '100', '-100g']) {
    assert.throws(() => parseFoodCsv(csv([cells('음식', { 1: base })])), /기준량|규격/);
  }
  assert.equal(parseFoodCsv(csv([cells('음식', { 1: '100.00G', serving: '25.50' })]))[0].baseAmount, '100.00');
  assert.throws(() => parseFoodCsv(csv([cells('음식', { 13: '100ml' })])), /단위가 다릅니다/);
  assert.throws(() => parseFoodCsv(csv([cells('음식', { serving: '0' })])), /양수/);
  assert.equal(parseFoodCsv(csv([cells('음식', { serving: null })]))[0].servingWeight, null);
});

test('missing optional macros remain null; searchability requires all four core nutrition fields', () => {
  const rows = parseFoodCsv(csv([
    cells('탄수화물 없음', { carbohydrate: '' }), cells('지방 없음', { fat: '' }),
    cells('당류 없음', { 7: '' }), cells('실제 0', { carbohydrate: '0', fat: '0' }),
  ]));
  const report = auditFoodRows(rows);
  assert.equal(rows[0].carbohydrate, null);
  assert.equal(rows[1].fat, null);
  assert.deepEqual(report.items.map(item => item.searchable), [false, false, true, true]);
  assert.equal(report.summary.searchableRows, 2);
  assert.equal(report.summary.missingNutritionRows, 3);
  assert.equal(report.items[3].flags.missingNutrition, false);
  assert.equal(report.dbComparison.status, 'not-checked');
  assert.ok(report.items.every(item => item.dbMatch === 'not-checked' && item.recordCount === null));
});

test('only raw-14 exact equality creates duplicate candidates and the lowest source number stays representative', () => {
  const source = cells('같은 음식');
  const rows = parseFoodCsv(csv([source, [...source], cells('같은 음식', { calories: '165.0' }), cells(' 같은 음식 ')]));
  const report = auditFoodRows([...rows].reverse());
  assert.equal(report.summary.exactDuplicateGroups, 1);
  assert.equal(report.summary.exactDuplicateExcessRows, 1);
  assert.deepEqual(report.duplicateGroups[0].sourceRows, [1, 2]);
  assert.equal(report.duplicateGroups[0].representativeSourceRowNumber, 1);
  assert.equal(report.duplicateGroups[0].applied, false);
  assert.equal(report.summary.namedVariantGroups, 0);
  assert.deepEqual(report.items.map(item => item.disposition), ['유지', '통합 후보', '유지', '유지']);
});

test('NFC, whitespace and case normalize names without combining different portions or nutrition', () => {
  const rows = parseFoodCsv(csv([
    cells('CAFÉ 김밥'), cells('cafe\u0301김밥', { calories: '200' }),
    cells(' Café\t김밥 ', { serving: '200' }), cells('CAFÉ 김밥'),
  ]));
  const report = auditFoodRows(rows);
  assert.equal(report.variantGroups.length, 1);
  assert.equal(report.variantGroups[0].variantCount, 3);
  assert.deepEqual(report.variantGroups[0].sourceRows, [1, 2, 3, 4]);
  assert.deepEqual(report.items.map(item => item.disposition), ['구분 유지', '구분 유지', '구분 유지', '통합 후보']);
  assert.ok(report.items.every(item => item.flags.namedVariant));
  assert.equal(report.items[3].flags.exactDuplicate, true);
});

test('large ml blocks require multiple solid food names and mark the entire run, never a fixed source number', () => {
  const run = Array.from({ length: 100 }, (_, index) => cells(index === 3 ? '계란덮밥' : index === 77 ? '돼지고기볶음' : `음료 ${index}`, { unit: 'ml' }));
  const report = auditFoodRows(parseFoodCsv(csv([cells('이전 김밥', { unit: 'ml' }), cells('앞의 g'), ...run, cells('끝의 g')])));
  assert.equal(report.summary.unitReviewRows, 101);
  assert.equal(report.summary.reviewBlocks.length, 1);
  assert.equal(report.summary.reviewBlocks[0].startSourceRow, 3);
  assert.equal(report.summary.reviewBlocks[0].endSourceRow, 102);
  assert.equal(report.summary.reviewBlocks[0].rowCount, 100);
  assert.equal(report.items[0].unitReviewCode, 'REVIEW_SOLID_ML');
  assert.ok(report.items.slice(2, 102).every(item => item.unitReviewCode === 'REVIEW_BLOCK' && item.disposition === '보류'));
  assert.ok(report.unitCandidates.every(candidate => candidate.proposedUnit === null && candidate.confirmed === false && candidate.applied === false));
  assert.equal(report.summary.confirmedCorrections, 0);
  for (const [length, names] of [[99, ['김밥', '볶음밥']], [100, ['김밥', '김밥']], [100, ['물', '우유']]]) {
    const local = Array.from({ length }, (_, index) => cells(index < 2 ? names[index] : `음료 ${index}`, { unit: 'ml' }));
    assert.equal(auditFoodRows(parseFoodCsv(csv(local))).summary.reviewBlocks.length, 0);
  }
});

test('unit review, raw duplicate, named variant and nutrition gaps remain independent with review priority', () => {
  const source = cells('김밥', { unit: 'ml', carbohydrate: '' });
  const report = auditFoodRows(parseFoodCsv(csv([source, [...source], cells('김밥', { unit: 'ml', carbohydrate: '30' })])));
  assert.deepEqual(report.items[1].flags, {
    unitReview: true, exactDuplicate: true, namedVariant: true, missingNutrition: true,
    dbDrift: false, dbMissing: false, dbKeyConflict: false,
  });
  assert.equal(report.items[1].disposition, '보류');
});

test('database comparison preserves real IDs/references and treats equivalent precise decimals as equal', () => {
  const rows = parseFoodCsv(csv([cells('CaFe\u0301 음식', { calories: '9007199254740993.1', serving: null }), cells('다른 음식', { fat: '2.00', carbohydrate: '' })]));
  const stored = rows.map(row => dbRow(row));
  Object.assign(stored[0], { id: '9223372036854775807', baseAmount: '1e2', protein: '10.000', calories: '9007199254740993.10' });
  Object.assign(stored[1], { fat: 2, sourceRowNumber: '2' });
  const snapshot = { target: 'synthetic-only', rows: stored, recordReferences: [{ foodMasterId: stored[0].id, recordCount: 9 }] };
  const report = auditFoodRows(rows, snapshot);
  assert.equal(report.dbComparison.status, 'same');
  assert.equal(report.dbComparison.rowsMatched, 2);
  assert.deepEqual(report.dbComparison.fieldDrifts, []);
  assert.equal(report.items[0].dbId, '9223372036854775807');
  assert.equal(report.items[0].recordCount, 9);
  assert.equal(report.items[1].recordCount, 0);
  assert.deepEqual(report.items.map(item => item.dbMatch), ['same', 'same']);
});

test('DB unit/field drift, missing/extra rows, and other datasets remain tied to actual IDs and source rows', () => {
  const rows = parseFoodCsv(csv([cells('김밥', { unit: 'ml' }), cells('누락 음식'), cells('보존 음식')]));
  const stored = [dbRow(rows[0], 'existing-a'), dbRow(rows[2], 'existing-c')];
  Object.assign(stored[0], { baseUnit: 'g', searchName: 'wrong', carbohydrate: '999' });
  stored.push({ ...dbRow(rows[2], 'extra-v1'), sourceRowNumber: 99 });
  stored.push({ ...dbRow(rows[0], 'other-dataset'), sourceDataset: 'another-source', sourceRowNumber: 700 });
  const snapshot = { rows: stored, recordReferences: [{ foodMasterId: 'existing-a', recordCount: 4 }] };
  const report = auditFoodRows(rows, snapshot);
  assert.equal(report.dbComparison.status, 'differences');
  assert.equal(report.dbComparison.rowsMatched, 2);
  assert.deepEqual(report.dbComparison.unmatched, [{ sourceRowNumber: 2, name: '누락 음식' }]);
  assert.deepEqual(report.dbComparison.extra, [{ dbId: 'extra-v1', sourceDataset: 'food-db-v1', sourceRowNumber: 99 }]);
  assert.equal(report.dbComparison.otherDatasetRows[0].dbId, 'other-dataset');
  assert.equal(report.dbComparison.fieldDrifts.length, 3);
  assert.ok(report.dbComparison.fieldDrifts.every(drift => drift.dbId === 'existing-a' && drift.sourceRowNumber === 1));
  assert.equal(report.items[0].disposition, '보류');
  assert.equal(report.items[0].dbMatch, 'drift');
  assert.equal(report.items[1].dbMatch, 'missing');
  assert.equal(report.items[1].disposition, '보류');
  assert.equal(report.unitCandidates[0].dbId, 'existing-a');
  assert.equal(report.unitCandidates[0].recordCount, 4);
});

test('duplicate source keys and duplicate actual IDs are flagged without choosing or changing representatives', () => {
  const rows = parseFoodCsv(csv([cells('음식 하나'), cells('음식 둘')]));
  const first = dbRow(rows[0], 'real-1');
  const second = dbRow(rows[0], 'real-2');
  const duplicateId = dbRow(rows[1], 'real-1');
  const report = auditFoodRows(rows, { rows: [first, second, duplicateId], recordReferences: [] });
  assert.ok(report.dbComparison.invalidKeys.some(key => key.type === 'DUPLICATE_SOURCE_KEY' && key.sourceRowNumber === 1));
  assert.ok(report.dbComparison.invalidKeys.some(key => key.type === 'DUPLICATE_DB_ID' && key.dbId === 'real-1'));
  assert.deepEqual(report.items[0].dbIds, ['real-1', 'real-2']);
  assert.equal(report.items[0].dbId, null);
  assert.equal(report.items[1].dbId, 'real-1');
  assert.ok(report.items.every(item => item.flags.dbKeyConflict && item.dbMatch === 'drift' && item.disposition === '보류'));
});

test('null is not zero, absent DB fields are drift, and large nearby decimals never compare equal by rounding', () => {
  const rows = parseFoodCsv(csv([cells('정밀도', { calories: '9007199254740993.1', carbohydrate: '', serving: null })]));
  const stored = dbRow(rows[0], 'precise-id');
  Object.assign(stored, { calories: '9007199254740993.2', carbohydrate: 0 });
  delete stored.servingWeight;
  const report = auditFoodRows(rows, { rows: [stored], recordReferences: [] });
  assert.deepEqual(report.dbComparison.fieldDrifts.map(drift => drift.field), ['servingWeight', 'calories', 'carbohydrate']);
  assert.equal(report.dbComparison.fieldDrifts[0].actualFieldPresent, false);
});

test('invalid keys and record reference counts are explicitly reported and never silently coerced', () => {
  const rows = parseFoodCsv(csv([cells('하나')]));
  const report = auditFoodRows(rows, {
    rows: [{ ...dbRow(rows[0], 'key'), sourceRowNumber: -1 }, { ...dbRow(rows[0], 'key'), sourceRowNumber: 1 }, { ...dbRow(rows[0], ''), sourceRowNumber: 2 }],
    recordReferences: [{ foodMasterId: 'key', recordCount: 2 }, { foodMasterId: 'key', recordCount: 3 }, { foodMasterId: 'key', recordCount: '4' }, { foodMasterId: 'orphan', recordCount: 1 }],
  });
  const types = new Set(report.dbComparison.invalidKeys.map(key => key.type));
  for (const type of ['INVALID_SOURCE_ROW_NUMBER', 'INVALID_DB_ID', 'DUPLICATE_DB_ID', 'DUPLICATE_RECORD_REFERENCE', 'INVALID_RECORD_REFERENCE', 'ORPHAN_RECORD_REFERENCE']) assert.ok(types.has(type), type);
  assert.equal(report.items[0].recordCount, null);
});

test('same immutable input produces the same output with no input or original CSV changes', () => {
  const originalText = csv([cells('김밥', { unit: 'ml' }), cells('누락값', { fat: '' })]);
  const rows = deepFreeze(parseFoodCsv(originalText));
  const snapshot = deepFreeze({ rows: rows.map(row => dbRow(row)), recordReferences: [] });
  const before = JSON.stringify({ rows, snapshot });
  const first = auditFoodRows(rows, snapshot);
  const second = auditFoodRows(rows, snapshot);
  assert.deepEqual(first, second);
  assert.equal(JSON.stringify({ rows, snapshot }), before);
  assert.equal(csv([cells('김밥', { unit: 'ml' }), cells('누락값', { fat: '' })]), originalText);
  first.items[0].raw[0] = 'only output changed';
  assert.equal(rows[0].raw[0], '김밥');
});

test('synthetic local-policy fixture reproduces row/disposition counts without reading the real source', () => {
  const exact = cells('중복 원본');
  const records = [exact, [...exact], cells('변형 음식'), cells('변형 음식', { serving: '200' }),
    cells('누락 영양', { carbohydrate: '', serving: null }), cells('이른 감자볶음', { unit: 'ml' }), cells('g 경계')];
  for (let index = 0; index < 100; index += 1) records.push(cells(index === 1 ? '김밥' : index === 80 ? '볶음밥' : `블록 음료 ${index}`, { unit: 'ml' }));
  for (let index = 0; index < 4; index += 1) records.push(cells(`합성 음식 ${index}`));
  const report = auditFoodRows(parseFoodCsv(csv(records)));
  assert.deepEqual({ ...report.summary, reviewBlocks: report.summary.reviewBlocks.length }, {
    totalRows: 111, searchableRows: 110, units: { g: 10, ml: 101 },
    exactDuplicateGroups: 1, exactDuplicateExcessRows: 1, namedVariantGroups: 1, unitReviewRows: 101,
    missingNutritionRows: 1, missingServingWeightRows: 1, confirmedCorrections: 0,
    dispositions: { '보류': 101, '통합 후보': 1, '구분 유지': 2, '유지': 7 }, reviewBlocks: 1,
  });
});
