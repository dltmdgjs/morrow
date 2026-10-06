/**
 * Read-only food-data audit. These pure functions perform no I/O and propose no
 * database mutations, identity changes, nutrition fills, or unit corrections.
 * Decimal values remain strings so CSV precision is not lost through floats.
 */
const HEADERS = Object.freeze([
  '식품명', '영양성분함량기준량', '에너지(kcal)', '수분(g)', '단백질(g)',
  '지방(g)', '탄수화물(g)', '당류(g)', '식이섬유(g)', '나트륨(mg)',
  '콜레스테롤(mg)', '포화지방산(g)', '트랜스지방산(g)', '식품중량',
]);
const DATASET = 'food-db-v1';
const DECIMAL_PATTERN = /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/;
const AMOUNT_PATTERN = /^(\d+(?:\.\d+)?)(g|ml)$/i;
const SOLID_NAME_PATTERN = /(?:덮밥|김밥|볶음밥|햄버거|감자\s*볶음|돼지고기\s*볶음|샌드위치|피자|돈까스|돈가스|탕수육|불고기|비빔밥|떡볶이|잡채|스테이크|닭강정|주먹밥|순대|만두|생선\s*구이|삼겹살|갈비\s*구이)/u;
const DB_DECIMAL_FIELDS = Object.freeze([
  'baseAmount', 'servingWeight', 'calories', 'carbohydrate', 'protein',
  'fat', 'sugar', 'fiber', 'sodium',
]);
const DB_FIELDS = Object.freeze(['name', 'searchName', 'baseUnit', ...DB_DECIMAL_FIELDS]);

function canonicalDecimal(value) {
  const text = String(value).trim();
  if (!DECIMAL_PATTERN.test(text) || !Number.isFinite(Number(text))) return null;
  const match = /^([+-]?)(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$/.exec(text);
  let coefficient = `${match[2]}${match[3] ?? ''}`.replace(/^0+/, '');
  if (coefficient === '') return '0';
  let exponent = BigInt(match[4] ?? '0') - BigInt((match[3] ?? '').length);
  const trailing = /0+$/.exec(coefficient)?.[0].length ?? 0;
  if (trailing) {
    coefficient = coefficient.slice(0, -trailing);
    exponent += BigInt(trailing);
  }
  return `${match[1] === '-' ? '-' : ''}${coefficient}e${exponent}`;
}

function decimal(value, required, label, sourceRowNumber, csvLine) {
  const trimmed = value.trim();
  if (trimmed === '') {
    if (!required) return null;
    throw rowError(sourceRowNumber, csvLine, `${label} 값이 필요합니다.`);
  }
  const canonical = canonicalDecimal(trimmed);
  if (canonical === null || canonical.startsWith('-')) {
    throw rowError(sourceRowNumber, csvLine, `${label} 값은 비음수 유한 십진수여야 합니다.`);
  }
  return trimmed;
}

function rowError(sourceRowNumber, csvLine, message) {
  return new Error(`CSV 데이터 ${sourceRowNumber}행 (실제 ${csvLine}줄): ${message}`);
}

function amount(value, required, label, sourceRowNumber, csvLine) {
  const trimmed = value.trim();
  if (trimmed === '' && !required) return null;
  const match = AMOUNT_PATTERN.exec(trimmed);
  if (!match || !Number.isFinite(Number(match[1])) || Number(match[1]) <= 0) {
    throw rowError(sourceRowNumber, csvLine, `${label} 값은 양수 g 또는 ml 규격이어야 합니다.`);
  }
  return { value: match[1], unit: match[2].toLowerCase() };
}

/** RFC-style CSV parsing, including quoted CRLF and multiline field contents. */
function csvRecords(csvText) {
  if (typeof csvText !== 'string') throw new TypeError('csvText는 문자열이어야 합니다.');
  const text = csvText.startsWith('\uFEFF') ? csvText.slice(1) : csvText;
  const records = [];
  let fields = [];
  let field = '';
  let inQuotes = false;
  let closedQuote = false;
  let line = 1;
  let firstLine = 1;
  let pending = false;
  const finishRecord = () => {
    records.push({ raw: [...fields, field], csvLine: firstLine });
    fields = [];
    field = '';
    closedQuote = false;
    pending = false;
    firstLine = line + 1;
  };
  for (let index = 0; index < text.length; index += 1) {
    const char = text[index];
    const newline = char === '\n' || char === '\r';
    if (inQuotes) {
      if (char === '"') {
        if (text[index + 1] === '"') { field += '"'; index += 1; }
        else { inQuotes = false; closedQuote = true; }
      } else if (newline) {
        const isCrLf = char === '\r' && text[index + 1] === '\n';
        field += isCrLf ? '\r\n' : char;
        if (isCrLf) index += 1;
        line += 1;
      } else field += char;
      pending = true;
      continue;
    }
    if (newline) {
      finishRecord();
      if (char === '\r' && text[index + 1] === '\n') index += 1;
      line += 1;
      continue;
    }
    if (char === ',') {
      fields.push(field);
      field = '';
      closedQuote = false;
      pending = true;
      continue;
    }
    if (char === '"') {
      if (field !== '' || closedQuote) throw new Error(`CSV 실제 ${line}줄: 따옴표 위치가 올바르지 않습니다.`);
      inQuotes = true;
      pending = true;
      continue;
    }
    if (closedQuote) throw new Error(`CSV 실제 ${line}줄: 닫힌 따옴표 뒤에 잘못된 문자가 있습니다.`);
    field += char;
    pending = true;
  }
  if (inQuotes) throw new Error(`CSV 실제 ${firstLine}줄: 따옴표가 닫히지 않았습니다.`);
  if (pending || fields.length || field !== '') finishRecord();
  // Ignore only bare, empty trailing lines. An empty 14-column data row is invalid.
  while (records.length && records.at(-1).raw.length === 1 && records.at(-1).raw[0] === '') records.pop();
  return records;
}

/** Return validated source rows, preserving all 14 decoded CSV field strings. */
export function parseFoodCsv(csvText) {
  const records = csvRecords(csvText);
  const header = records.shift()?.raw;
  if (!header || header.length !== HEADERS.length || header.some((value, index) => value !== HEADERS[index])) {
    throw new Error(`CSV 헤더는 정해진 14열과 정확히 일치해야 합니다: ${HEADERS.join(',')}`);
  }
  return records.map(({ raw, csvLine }, index) => {
    const sourceRowNumber = index + 1;
    if (raw.length !== HEADERS.length) throw rowError(sourceRowNumber, csvLine, `14열이 필요합니다. 실제 ${raw.length}열입니다.`);
    const name = raw[0].trim();
    if (name === '') throw rowError(sourceRowNumber, csvLine, '식품명 값이 필요합니다.');
    const base = amount(raw[1], true, HEADERS[1], sourceRowNumber, csvLine);
    if (canonicalDecimal(base.value) !== canonicalDecimal('100')) {
      throw rowError(sourceRowNumber, csvLine, '영양성분 기준량은 100g 또는 100ml여야 합니다.');
    }
    const serving = amount(raw[13], false, HEADERS[13], sourceRowNumber, csvLine);
    if (serving && serving.unit !== base.unit) throw rowError(sourceRowNumber, csvLine, '기준량과 식품중량의 단위가 다릅니다.');
    const values = raw.slice(2, 13).map((value, fieldIndex) => decimal(
      value, fieldIndex === 0 || fieldIndex === 2, HEADERS[fieldIndex + 2], sourceRowNumber, csvLine,
    ));
    return {
      sourceRowNumber, csvLine, name, baseAmount: base.value, baseUnit: base.unit,
      servingWeight: serving?.value ?? null, calories: values[0], carbohydrate: values[4],
      protein: values[2], fat: values[3], sugar: values[5], fiber: values[6], sodium: values[7],
      raw: [...raw],
    };
  });
}

function normalizedName(name) {
  return name.normalize('NFC').trim().replace(/\s+/gu, '').toLowerCase();
}

function expectedSearchName(name) {
  // Matches Java String.trim(), NFC, replaceAll("\\s+", ""), Locale.ROOT lower-case.
  return name.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, '')
    .normalize('NFC').replace(/[ \t\n\x0B\f\r]+/g, '').toLowerCase();
}

function nutritionVariant(row) {
  return JSON.stringify([
    canonicalDecimal(row.baseAmount), row.baseUnit,
    row.servingWeight === null ? null : canonicalDecimal(row.servingWeight),
    ...row.raw.slice(2, 13).map(value => value.trim() === '' ? null : canonicalDecimal(value)),
  ]);
}

function sourceNumber(value) {
  if (typeof value !== 'number' && typeof value !== 'string') return null;
  if (typeof value === 'string' && !/^\d+$/.test(value)) return null;
  const number = Number(value);
  return Number.isSafeInteger(number) && number > 0 ? number : null;
}

function rowLink(dbRow) {
  return {
    dbId: typeof dbRow.id === 'string' ? dbRow.id : null,
    sourceDataset: dbRow.sourceDataset ?? null,
    sourceRowNumber: sourceNumber(dbRow.sourceRowNumber),
  };
}

function compareDatabase(rows, snapshot) {
  const links = new Map(rows.map(row => [row.sourceRowNumber, {
    dbId: null, dbIds: [], recordCount: null, dbMatch: 'not-checked', dbKeyConflict: false, drifts: [],
  }]));
  const result = {
    status: 'not-checked', target: null, sourceDataset: DATASET, rowsMatched: 0,
    unmatched: [], extra: [], fieldDrifts: [], invalidKeys: [], otherDatasetRows: [],
    sourceDatasetRows: 0, sourceRowsChecked: rows.length, recordReferences: [],
  };
  if (snapshot === null) return { links, result };
  if (!snapshot || !Array.isArray(snapshot.rows) || !Array.isArray(snapshot.recordReferences)) {
    throw new TypeError('DB 스냅샷에는 rows와 recordReferences 배열이 필요합니다.');
  }
  result.target = snapshot.target ?? null;
  const bySource = new Map();
  const byId = new Map();
  const badIds = new Set();
  const counts = new Map();
  const invalidReferenceIds = new Set();
  for (const reference of snapshot.recordReferences) {
    const id = reference?.foodMasterId;
    const count = reference?.recordCount;
    if (typeof id !== 'string' || !id.trim() || !Number.isSafeInteger(count) || count < 0) {
      result.invalidKeys.push({ type: 'INVALID_RECORD_REFERENCE', dbId: typeof id === 'string' ? id : null, recordCount: count ?? null });
      if (typeof id === 'string') invalidReferenceIds.add(id);
      continue;
    }
    if (counts.has(id)) {
      result.invalidKeys.push({ type: 'DUPLICATE_RECORD_REFERENCE', dbId: id });
      invalidReferenceIds.add(id);
    } else counts.set(id, count);
    result.recordReferences.push({ foodMasterId: id, recordCount: count });
  }
  for (const dbRow of snapshot.rows) {
    if (!dbRow || typeof dbRow !== 'object') {
      result.invalidKeys.push({ type: 'INVALID_DB_ROW', dbId: null, sourceRowNumber: null });
      continue;
    }
    const id = dbRow.id;
    if (typeof id !== 'string' || !id.trim()) {
      result.invalidKeys.push({ type: 'INVALID_DB_ID', ...rowLink(dbRow) });
      if (typeof id === 'string') badIds.add(id);
    } else {
      const bucket = byId.get(id) ?? [];
      bucket.push(dbRow);
      byId.set(id, bucket);
    }
    if (dbRow.sourceDataset !== DATASET) {
      result.otherDatasetRows.push(rowLink(dbRow));
      continue;
    }
    result.sourceDatasetRows += 1;
    const source = sourceNumber(dbRow.sourceRowNumber);
    if (source === null) {
      result.invalidKeys.push({ type: 'INVALID_SOURCE_ROW_NUMBER', ...rowLink(dbRow), actualSourceRowNumber: dbRow.sourceRowNumber ?? null });
      continue;
    }
    const bucket = bySource.get(source) ?? [];
    bucket.push(dbRow);
    bySource.set(source, bucket);
  }
  for (const [id, bucket] of byId) {
    if (bucket.length > 1) {
      badIds.add(id);
      result.invalidKeys.push({ type: 'DUPLICATE_DB_ID', dbId: id, rows: bucket.map(rowLink) });
    }
  }
  const sourceRows = new Set(rows.map(row => row.sourceRowNumber));
  for (const [source, bucket] of bySource) {
    if (bucket.length > 1) result.invalidKeys.push({
      type: 'DUPLICATE_SOURCE_KEY', sourceDataset: DATASET, sourceRowNumber: source,
      dbIds: bucket.map(dbRow => typeof dbRow.id === 'string' ? dbRow.id : null),
    });
    if (!sourceRows.has(source)) result.extra.push(...bucket.map(rowLink));
  }
  for (const row of rows) {
    const link = links.get(row.sourceRowNumber);
    const matches = bySource.get(row.sourceRowNumber) ?? [];
    if (matches.length === 0) {
      link.dbMatch = 'missing';
      result.unmatched.push({ sourceRowNumber: row.sourceRowNumber, name: row.name });
      continue;
    }
    link.dbIds = matches.map(dbRow => typeof dbRow.id === 'string' ? dbRow.id : null);
    link.dbId = matches.length === 1 && typeof matches[0].id === 'string' && matches[0].id.trim() ? matches[0].id : null;
    link.recordCount = link.dbId === null || invalidReferenceIds.has(link.dbId) ? null : (counts.get(link.dbId) ?? 0);
    link.dbKeyConflict = matches.length !== 1 || matches.some(dbRow =>
      typeof dbRow.id !== 'string' || !dbRow.id.trim() || badIds.has(dbRow.id) || invalidReferenceIds.has(dbRow.id));
    result.rowsMatched += 1;
    for (const dbRow of matches) {
      const expected = { ...row, searchName: expectedSearchName(row.name) };
      for (const field of DB_FIELDS) {
        const expectedValue = expected[field];
        const actualValue = Object.hasOwn(dbRow, field) ? dbRow[field] : undefined;
        const isDecimal = DB_DECIMAL_FIELDS.includes(field);
        const same = isDecimal
          ? (expectedValue === null ? actualValue === null :
            actualValue !== null && actualValue !== undefined && canonicalDecimal(actualValue) !== null &&
            canonicalDecimal(expectedValue) === canonicalDecimal(actualValue))
          : expectedValue === actualValue;
        if (!same) {
          const drift = { ...rowLink(dbRow), field, expected: expectedValue, actual: actualValue ?? null, actualFieldPresent: Object.hasOwn(dbRow, field) };
          result.fieldDrifts.push(drift);
          link.drifts.push(drift);
        }
      }
    }
    link.dbMatch = link.drifts.length || link.dbKeyConflict ? 'drift' : 'same';
  }
  for (const id of counts.keys()) {
    if (!byId.has(id)) result.invalidKeys.push({ type: 'ORPHAN_RECORD_REFERENCE', dbId: id });
  }
  result.status = result.unmatched.length || result.extra.length || result.fieldDrifts.length || result.invalidKeys.length ? 'differences' : 'same';
  return { links, result };
}

/**
 * Audit every source row. Flags are nonexclusive; a disposition is merely the
 * review-list priority. Complete raw-14 equality alone creates merge candidates.
 */
export function auditFoodRows(rows, dbSnapshot = null) {
  if (!Array.isArray(rows)) throw new TypeError('rows는 배열이어야 합니다.');
  const seenSources = new Set();
  for (const row of rows) {
    if (!row || sourceNumber(row.sourceRowNumber) !== row.sourceRowNumber || seenSources.has(row.sourceRowNumber) ||
        !Array.isArray(row.raw) || row.raw.length !== 14 || row.raw.some(value => typeof value !== 'string') ||
        typeof row.name !== 'string' || !['g', 'ml'].includes(row.baseUnit)) {
      throw new TypeError('감사 입력은 고유한 원본 행 번호와 raw 14열을 가진 parseFoodCsv 결과여야 합니다.');
    }
    seenSources.add(row.sourceRowNumber);
  }
  const sortedRows = [...rows].sort((a, b) => a.sourceRowNumber - b.sourceRowNumber);
  const { links, result: dbComparison } = compareDatabase(sortedRows, dbSnapshot);
  const items = sortedRows.map(row => {
    const link = links.get(row.sourceRowNumber);
    const missingNutritionFields = ['calories', 'carbohydrate', 'protein', 'fat', 'sugar', 'fiber', 'sodium'].filter(field => row[field] === null);
    return {
      ...row, raw: [...row.raw], normalizedName: normalizedName(row.name),
      searchable: ['calories', 'carbohydrate', 'protein', 'fat'].every(field => row[field] !== null),
      missingNutritionFields, dbId: link.dbId, dbIds: [...link.dbIds], recordCount: link.recordCount, dbMatch: link.dbMatch,
      dbDrifts: link.drifts.map(drift => ({ ...drift })),
      flags: { unitReview: false, exactDuplicate: false, namedVariant: false, missingNutrition: missingNutritionFields.length > 0,
        dbDrift: link.drifts.length > 0, dbMissing: link.dbMatch === 'missing', dbKeyConflict: link.dbKeyConflict },
      reasonCodes: [], reasons: [], disposition: '유지', proposedUnit: null,
      exactDuplicateGroupId: null, representativeSourceRowNumber: null, namedVariantGroupId: null,
      unitReviewCode: null, unitReviewBlockId: null,
    };
  });
  const addReason = (item, code, reason) => { item.reasonCodes.push(code); item.reasons.push(reason); };
  const exactBuckets = new Map();
  const nameBuckets = new Map();
  for (const item of items) {
    const exactKey = JSON.stringify(item.raw);
    if (!exactBuckets.has(exactKey)) exactBuckets.set(exactKey, []);
    exactBuckets.get(exactKey).push(item);
    if (!nameBuckets.has(item.normalizedName)) nameBuckets.set(item.normalizedName, []);
    nameBuckets.get(item.normalizedName).push(item);
    if (item.flags.missingNutrition) addReason(item, 'MISSING_NUTRITION', `영양값 누락: ${item.missingNutritionFields.join(', ')}. 누락값은 null로 유지합니다.`);
    if (item.flags.dbMissing) addReason(item, 'DB_MISSING', '원본 행에 대응하는 food-db-v1 DB 행이 없습니다.');
    if (item.flags.dbDrift) addReason(item, 'DB_FIELD_DRIFT', `실제 DB 값 차이: ${[...new Set(item.dbDrifts.map(drift => drift.field))].join(', ')}. ID ${item.dbIds.join(', ')}.`);
    if (item.flags.dbKeyConflict) addReason(item, 'DB_KEY_CONFLICT', `DB ID, 원본 행 매핑 또는 기록 참조 집계가 중복/유효하지 않습니다. 관련 ID ${item.dbIds.join(', ')}.`);
  }
  const duplicateGroups = [];
  for (const bucket of exactBuckets.values()) {
    if (bucket.length < 2) continue;
    const representative = bucket[0];
    const groupId = `exact-${String(duplicateGroups.length + 1).padStart(6, '0')}`;
    duplicateGroups.push({
      groupId, sourceRows: bucket.map(item => item.sourceRowNumber), names: [...new Set(bucket.map(item => item.name))],
      searchableCount: bucket.filter(item => item.searchable).length, rowCount: bucket.length, excessRowCount: bucket.length - 1,
      representativeSourceRowNumber: representative.sourceRowNumber, representativeDbId: representative.dbId,
      representativeRecordCount: representative.recordCount, dbIds: bucket.flatMap(item => item.dbIds),
      action: 'HIDE_CANDIDATE_ONLY', applied: false,
    });
    for (const item of bucket) {
      item.flags.exactDuplicate = true;
      item.exactDuplicateGroupId = groupId;
      item.representativeSourceRowNumber = representative.sourceRowNumber;
      addReason(item, 'EXACT_DUPLICATE', item === representative ?
        'raw 14열이 완전히 같은 그룹의 최소 원본 행 대표입니다. 기존 음식 ID와 기록 연결을 보존합니다.' :
        `raw 14열이 원본 ${representative.sourceRowNumber}행과 완전히 같습니다. 숨김/통합 검토 후보이며 적용하지 않습니다.`);
    }
  }
  const variantGroups = [];
  for (const [name, bucket] of nameBuckets) {
    const variants = new Map();
    for (const item of bucket) {
      const key = nutritionVariant(item);
      if (!variants.has(key)) variants.set(key, []);
      variants.get(key).push(item.sourceRowNumber);
    }
    if (variants.size < 2) continue;
    const groupId = `variant-${String(variantGroups.length + 1).padStart(6, '0')}`;
    variantGroups.push({
      groupId, name, names: [...new Set(bucket.map(item => item.name))], normalizedName: name,
      sourceRows: bucket.map(item => item.sourceRowNumber), variantCount: variants.size, rowCount: bucket.length,
      searchableCount: bucket.filter(item => item.searchable).length, variants: [...variants.values()].map((sourceRows, index) => ({ variantNumber: index + 1, sourceRows })),
      dbIds: bucket.flatMap(item => item.dbIds), action: 'KEEP_VARIANTS', applied: false,
    });
    for (const item of bucket) {
      item.flags.namedVariant = true;
      item.namedVariantGroupId = groupId;
      addReason(item, 'NAMED_VARIANT', '이름 정규화는 같지만 영양값 또는 분량이 다릅니다. 다른 음식 변형으로 구분 유지합니다.');
    }
  }
  const reviewBlocks = [];
  const markBlock = run => {
    const solidRows = run.filter(item => SOLID_NAME_PATTERN.test(item.name));
    const evidenceNames = [...new Set(solidRows.map(item => normalizedName(item.name)))];
    if (run.length < 100 || evidenceNames.length < 2) return;
    const groupId = `unit-block-${String(reviewBlocks.length + 1).padStart(6, '0')}`;
    reviewBlocks.push({
      groupId, startSourceRow: run[0].sourceRowNumber, endSourceRow: run.at(-1).sourceRowNumber, rowCount: run.length,
      evidence: solidRows.map(item => ({ sourceRowNumber: item.sourceRowNumber, name: item.name })),
      rule: 'CONSECUTIVE_ML_AT_LEAST_100_AND_MULTIPLE_SOLID_NAMES', confirmed: false,
    });
    for (const item of run) {
      item.flags.unitReview = true;
      item.unitReviewCode = 'REVIEW_BLOCK';
      item.unitReviewBlockId = groupId;
      addReason(item, 'REVIEW_BLOCK', `${run.length}개 연속 ml 행에 여러 고형 음식명이 있습니다. 블록 단위를 확인할 근거이며 g 정정 확정이 아닙니다.`);
    }
  };
  let mlRun = [];
  for (const item of items) {
    if (item.baseUnit === 'ml') {
      if (mlRun.length && item.sourceRowNumber !== mlRun.at(-1).sourceRowNumber + 1) { markBlock(mlRun); mlRun = []; }
      mlRun.push(item);
    } else { markBlock(mlRun); mlRun = []; }
  }
  markBlock(mlRun);
  const dispositions = { '보류': 0, '통합 후보': 0, '구분 유지': 0, '유지': 0 };
  for (const item of items) {
    if (item.baseUnit === 'ml' && SOLID_NAME_PATTERN.test(item.name)) {
      item.flags.unitReview = true;
      item.unitReviewCode ??= 'REVIEW_SOLID_ML';
      addReason(item, 'REVIEW_SOLID_ML', '고형 음식명으로 보이는 ml 행입니다. 원자료 단위 확인이 필요하며 g 정정을 제안하지 않습니다.');
    }
    if (item.flags.unitReview || item.flags.dbDrift || item.flags.dbMissing || item.flags.dbKeyConflict) item.disposition = '보류';
    else if (item.flags.exactDuplicate && item.sourceRowNumber !== item.representativeSourceRowNumber) item.disposition = '통합 후보';
    else if (item.flags.namedVariant) item.disposition = '구분 유지';
    dispositions[item.disposition] += 1;
  }
  const unitCandidates = items.filter(item => item.flags.unitReview).map(item => ({
    sourceRowNumber: item.sourceRowNumber, csvLine: item.csvLine, name: item.name, currentUnit: item.baseUnit,
    proposedUnit: null, reviewCode: item.unitReviewCode, reviewBlockId: item.unitReviewBlockId,
    reason: item.reasons.filter((reason, index) => ['REVIEW_BLOCK', 'REVIEW_SOLID_ML'].includes(item.reasonCodes[index])).join(' '),
    dbId: item.dbId, dbIds: [...item.dbIds], recordCount: item.recordCount, dbMatch: item.dbMatch,
    disposition: item.disposition, confirmed: false, applied: false,
  }));
  const summary = {
    totalRows: items.length, searchableRows: items.filter(item => item.searchable).length,
    units: { g: items.filter(item => item.baseUnit === 'g').length, ml: items.filter(item => item.baseUnit === 'ml').length },
    exactDuplicateGroups: duplicateGroups.length,
    exactDuplicateExcessRows: duplicateGroups.reduce((sum, group) => sum + group.excessRowCount, 0),
    namedVariantGroups: variantGroups.length, unitReviewRows: unitCandidates.length,
    missingNutritionRows: items.filter(item => item.flags.missingNutrition).length,
    missingServingWeightRows: items.filter(item => item.servingWeight === null).length,
    confirmedCorrections: 0, dispositions, reviewBlocks,
  };
  return { summary, items, unitCandidates, duplicateGroups, variantGroups, dbComparison };
}
