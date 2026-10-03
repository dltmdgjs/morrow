package com.example.myserver.service;

import com.example.myserver.domain.food.FoodUnit;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FoodMasterCsvImporter {
    public static final String SOURCE_DATASET = "food-db-v1";
    public static final int EXPECTED_ROWS = 19_495;
    private static final int BATCH_SIZE = 500;
    private static final Pattern AMOUNT_PATTERN = Pattern.compile("^([0-9]+(?:\\.[0-9]+)?)(g|ml)$", Pattern.CASE_INSENSITIVE);
    private static final List<String> EXPECTED_HEADERS = List.of(
            "식품명",
            "영양성분함량기준량",
            "에너지(kcal)",
            "수분(g)",
            "단백질(g)",
            "지방(g)",
            "탄수화물(g)",
            "당류(g)",
            "식이섬유(g)",
            "나트륨(mg)",
            "콜레스테롤(mg)",
            "포화지방산(g)",
            "트랜스지방산(g)",
            "식품중량");

    private static final String INSERT_SQL = """
            insert into food_masters (
                source_dataset, source_row_number, name, search_name,
                base_amount, base_unit, serving_weight, calories,
                carbohydrate, protein, fat, sugar, fiber, sodium
            ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbc;

    public FoodMasterCsvImporter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public ImportResult importResource(Resource resource) {
        List<FoodMasterRow> parsed = parse(resource);
        if (parsed.size() != EXPECTED_ROWS) {
            throw new IllegalStateException(
                    "FoodMaster CSV 행 수가 올바르지 않습니다. expected=" + EXPECTED_ROWS + ", actual=" + parsed.size());
        }

        Set<Long> existingRows = new HashSet<>(jdbc.queryForList(
                "select source_row_number from food_masters where source_dataset = ?",
                Long.class,
                SOURCE_DATASET));
        List<FoodMasterRow> missing = parsed.stream()
                .filter(row -> !existingRows.contains(row.sourceRowNumber()))
                .toList();

        for (int start = 0; start < missing.size(); start += BATCH_SIZE) {
            int end = Math.min(start + BATCH_SIZE, missing.size());
            insertBatch(missing.subList(start, end));
        }

        Long stored = jdbc.queryForObject(
                "select count(*) from food_masters where source_dataset = ?",
                Long.class,
                SOURCE_DATASET);
        if (stored == null || stored != EXPECTED_ROWS) {
            throw new IllegalStateException(
                    "FoodMaster 저장 개수가 올바르지 않습니다. expected=" + EXPECTED_ROWS + ", actual=" + stored);
        }
        return new ImportResult(parsed.size(), missing.size(), stored.intValue());
    }

    public List<FoodMasterRow> parse(Resource resource) {
        try (InputStream input = resource.getInputStream();
                InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8);
                CSVParser parser = CSVFormat.DEFAULT.builder()
                        .setHeader()
                        .setSkipHeaderRecord(true)
                        .get()
                        .parse(reader)) {
            if (!parser.getHeaderNames().equals(EXPECTED_HEADERS)) {
                throw new IllegalStateException(
                        "FoodMaster CSV 헤더가 올바르지 않습니다. actual=" + parser.getHeaderNames());
            }
            List<FoodMasterRow> rows = new ArrayList<>(EXPECTED_ROWS);
            for (CSVRecord record : parser) {
                rows.add(parseRow(record));
            }
            return List.copyOf(rows);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("FoodMaster CSV를 읽을 수 없습니다.", e);
        }
    }

    public static BigDecimal effectiveServingWeight(FoodMasterRow row) {
        return row.servingWeight() == null ? row.baseAmount() : row.servingWeight();
    }

    private static FoodMasterRow parseRow(CSVRecord record) {
        Amount base = amount(required(record, "영양성분함량기준량"), record, "영양성분함량기준량");
        String servingText = nullable(record, "식품중량");
        Amount serving = servingText == null ? null : amount(servingText, record, "식품중량");
        if (serving != null && serving.unit() != base.unit()) {
            throw rowError(record, "영양성분 기준량과 식품중량 단위가 다릅니다.");
        }

        String name = required(record, "식품명").strip();
        return new FoodMasterRow(
                record.getRecordNumber(),
                name,
                FoodMasterService.normalizeKeyword(name),
                base.value(),
                base.unit(),
                serving == null ? null : serving.value(),
                decimalRequired(record, "에너지(kcal)"),
                decimalNullable(record, "탄수화물(g)"),
                decimalRequired(record, "단백질(g)"),
                decimalNullable(record, "지방(g)"),
                decimalNullable(record, "당류(g)"),
                decimalNullable(record, "식이섬유(g)"),
                decimalNullable(record, "나트륨(mg)"));
    }

    private void insertBatch(List<FoodMasterRow> rows) {
        jdbc.batchUpdate(INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement statement, int index) throws SQLException {
                FoodMasterRow row = rows.get(index);
                statement.setString(1, SOURCE_DATASET);
                statement.setLong(2, row.sourceRowNumber());
                statement.setString(3, row.name());
                statement.setString(4, row.searchName());
                statement.setBigDecimal(5, row.baseAmount());
                statement.setString(6, row.baseUnit().name());
                statement.setBigDecimal(7, row.servingWeight());
                statement.setBigDecimal(8, row.calories());
                statement.setBigDecimal(9, row.carbohydrate());
                statement.setBigDecimal(10, row.protein());
                statement.setBigDecimal(11, row.fat());
                statement.setBigDecimal(12, row.sugar());
                statement.setBigDecimal(13, row.fiber());
                statement.setBigDecimal(14, row.sodium());
            }

            @Override
            public int getBatchSize() {
                return rows.size();
            }
        });
    }

    private static String required(CSVRecord record, String header) {
        String value = nullable(record, header);
        if (value == null) {
            throw rowError(record, header + " 값이 필요합니다.");
        }
        return value;
    }

    private static String nullable(CSVRecord record, String header) {
        String value = record.get(header);
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BigDecimal decimalRequired(CSVRecord record, String header) {
        String value = required(record, header);
        return decimal(value, record, header);
    }

    private static BigDecimal decimalNullable(CSVRecord record, String header) {
        String value = nullable(record, header);
        return value == null ? null : decimal(value, record, header);
    }

    private static BigDecimal decimal(String value, CSVRecord record, String header) {
        try {
            BigDecimal decimal = new BigDecimal(value);
            if (decimal.signum() < 0) {
                throw rowError(record, header + " 값은 음수일 수 없습니다.");
            }
            return decimal;
        } catch (NumberFormatException exception) {
            throw rowError(record, header + " 값이 숫자가 아닙니다.");
        }
    }

    private static Amount amount(String value, CSVRecord record, String header) {
        Matcher matcher = AMOUNT_PATTERN.matcher(value);
        if (!matcher.matches()) {
            throw rowError(record, header + " 형식이 올바르지 않습니다.");
        }
        BigDecimal amount = new BigDecimal(matcher.group(1));
        if (amount.signum() <= 0) {
            throw rowError(record, header + " 값은 0보다 커야 합니다.");
        }
        return new Amount(amount, FoodUnit.parse(matcher.group(2)));
    }

    private static IllegalArgumentException rowError(CSVRecord record, String message) {
        return new IllegalArgumentException("CSV 데이터 " + record.getRecordNumber() + "행: " + message);
    }

    public record ImportResult(int parsedRows, int insertedRows, int storedRows) {}

    public record FoodMasterRow(
            long sourceRowNumber,
            String name,
            String searchName,
            BigDecimal baseAmount,
            FoodUnit baseUnit,
            BigDecimal servingWeight,
            BigDecimal calories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat,
            BigDecimal sugar,
            BigDecimal fiber,
            BigDecimal sodium) {
        public boolean nutritionComplete() {
            return calories != null && carbohydrate != null && protein != null && fat != null;
        }
    }

    private record Amount(BigDecimal value, FoodUnit unit) {}
}
