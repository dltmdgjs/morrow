package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExerciseMasterCsvImporter {
    public static final int EXPECTED_ROWS = 80;
    private static final List<String> EXPECTED_HEADERS =
            List.of("id", "name", "category", "met", "input_type");
    private static final String INSERT_SQL = """
            insert into exercise_masters (id, name, search_name, category, met, input_type, active)
            values (?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbc;

    public ExerciseMasterCsvImporter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public ImportResult importResource(Resource resource) {
        List<ExerciseMasterRow> parsed = parse(resource);
        Set<Long> existingIds = new HashSet<>(
                jdbc.queryForList("select id from exercise_masters", Long.class));
        List<ExerciseMasterRow> missing = parsed.stream()
                .filter(row -> !existingIds.contains(row.id()))
                .toList();
        if (!missing.isEmpty()) {
            insertBatch(missing);
        }

        Map<Long, ExerciseMasterRow> stored = storedRows();
        for (ExerciseMasterRow expected : parsed) {
            ExerciseMasterRow actual = stored.get(expected.id());
            if (!same(expected, actual)) {
                throw new IllegalStateException(
                        "ExerciseMaster 저장 데이터가 CSV와 일치하지 않습니다. id=" + expected.id());
            }
        }
        return new ImportResult(parsed.size(), missing.size(), parsed.size());
    }

    public List<ExerciseMasterRow> parse(Resource resource) {
        try (InputStream input = resource.getInputStream();
                InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8);
                CSVParser parser = CSVFormat.DEFAULT.builder()
                        .setHeader()
                        .setSkipHeaderRecord(true)
                        .get()
                        .parse(reader)) {
            if (!parser.getHeaderNames().equals(EXPECTED_HEADERS)) {
                throw new IllegalStateException(
                        "ExerciseMaster CSV 헤더가 올바르지 않습니다. actual=" + parser.getHeaderNames());
            }
            List<ExerciseMasterRow> rows = new ArrayList<>(EXPECTED_ROWS);
            Set<Long> ids = new HashSet<>();
            Set<String> names = new HashSet<>();
            for (CSVRecord record : parser) {
                ExerciseMasterRow row = parseRow(record);
                if (!ids.add(row.id())) {
                    throw rowError(record, "id가 중복됩니다.");
                }
                if (!names.add(row.searchName())) {
                    throw rowError(record, "정규화한 운동명이 중복됩니다.");
                }
                rows.add(row);
            }
            if (rows.size() != EXPECTED_ROWS) {
                throw new IllegalStateException(
                        "ExerciseMaster CSV 행 수가 올바르지 않습니다. expected="
                                + EXPECTED_ROWS + ", actual=" + rows.size());
            }
            for (long expectedId = 1; expectedId <= EXPECTED_ROWS; expectedId++) {
                if (!ids.contains(expectedId)) {
                    throw new IllegalStateException("ExerciseMaster CSV id가 연속적이지 않습니다. missing=" + expectedId);
                }
            }
            return List.copyOf(rows);
        } catch (IOException | IllegalArgumentException exception) {
            throw new IllegalStateException("ExerciseMaster CSV를 읽을 수 없습니다.", exception);
        }
    }

    private static ExerciseMasterRow parseRow(CSVRecord record) {
        long id;
        BigDecimal met;
        ExerciseCategory category;
        ExerciseInputType inputType;
        try {
            id = Long.parseLong(required(record, "id"));
            met = new BigDecimal(required(record, "met"));
            category = ExerciseCategory.valueOf(required(record, "category"));
            inputType = ExerciseInputType.valueOf(required(record, "input_type"));
        } catch (IllegalArgumentException exception) {
            throw rowError(record, "id, category, met 또는 input_type 값이 올바르지 않습니다.");
        }
        if (id <= 0) {
            throw rowError(record, "id는 0보다 커야 합니다.");
        }
        if (met.signum() <= 0) {
            throw rowError(record, "MET 값은 0보다 커야 합니다.");
        }
        String name = required(record, "name").strip();
        return new ExerciseMasterRow(
                id,
                name,
                ExerciseMasterService.normalizeKeyword(name),
                category,
                met,
                inputType,
                true);
    }

    private void insertBatch(List<ExerciseMasterRow> rows) {
        jdbc.batchUpdate(INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement statement, int index) throws SQLException {
                ExerciseMasterRow row = rows.get(index);
                statement.setLong(1, row.id());
                statement.setString(2, row.name());
                statement.setString(3, row.searchName());
                statement.setString(4, row.category().name());
                statement.setBigDecimal(5, row.met());
                statement.setString(6, row.inputType().name());
                statement.setBoolean(7, row.active());
            }

            @Override
            public int getBatchSize() {
                return rows.size();
            }
        });
    }

    private Map<Long, ExerciseMasterRow> storedRows() {
        Map<Long, ExerciseMasterRow> result = new HashMap<>();
        jdbc.query(
                "select id, name, search_name, category, met, input_type, active "
                        + "from exercise_masters where id between 1 and ?",
                resultSet -> {
                    long id = resultSet.getLong("id");
                    result.put(id, new ExerciseMasterRow(
                            id,
                            resultSet.getString("name"),
                            resultSet.getString("search_name"),
                            ExerciseCategory.valueOf(resultSet.getString("category")),
                            resultSet.getBigDecimal("met"),
                            ExerciseInputType.valueOf(resultSet.getString("input_type")),
                            resultSet.getBoolean("active")));
                },
                EXPECTED_ROWS);
        return result;
    }

    private static boolean same(ExerciseMasterRow expected, ExerciseMasterRow actual) {
        return actual != null
                && expected.id().equals(actual.id())
                && expected.name().equals(actual.name())
                && expected.searchName().equals(actual.searchName())
                && expected.category() == actual.category()
                && expected.met().compareTo(actual.met()) == 0
                && expected.inputType() == actual.inputType()
                && expected.active() == actual.active();
    }

    private static String required(CSVRecord record, String header) {
        String value = record.get(header);
        if (value == null || value.isBlank()) {
            throw rowError(record, header + " 값이 필요합니다.");
        }
        return value.strip();
    }

    private static IllegalArgumentException rowError(CSVRecord record, String message) {
        return new IllegalArgumentException("CSV 데이터 " + record.getRecordNumber() + "행: " + message);
    }

    public record ImportResult(int parsedRows, int insertedRows, int storedRows) {}

    public record ExerciseMasterRow(
            Long id,
            String name,
            String searchName,
            ExerciseCategory category,
            BigDecimal met,
            ExerciseInputType inputType,
            boolean active) {}
}
