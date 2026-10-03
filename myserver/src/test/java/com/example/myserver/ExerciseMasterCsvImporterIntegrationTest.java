package com.example.myserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.service.ExerciseMasterCsvImporter;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ExerciseMasterCsvImporterIntegrationTest {
    @Autowired ExerciseMasterCsvImporter importer;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanImportedDataset() {
        jdbc.update("delete from exercise_records where exercise_master_id between 1 and 80");
        jdbc.update("delete from exercise_masters where id between 1 and 80");
    }

    @Test
    void parsesAndImportsAllProvidedRowsThenReimportsIdempotently() {
        var resource = new ClassPathResource("data/exercise-master-v1.csv");
        assumeTrue(resource.exists(), "Optional operator-provided exercise dataset is not available in this checkout");
        var parsed = importer.parse(resource);

        assertThat(parsed).hasSize(ExerciseMasterCsvImporter.EXPECTED_ROWS);
        assertThat(parsed).extracting(row -> row.id()).containsExactlyElementsOf(
                java.util.stream.LongStream.rangeClosed(1, 80).boxed().toList());
        assertThat(parsed).allMatch(row -> row.inputType() == ExerciseInputType.DURATION);
        assertThat(parsed).extracting(row -> row.name()).contains("러닝", "웨이트 트레이닝", "Zumba");
        assertThat(parsed.stream().filter(row -> row.category() == ExerciseCategory.CARDIO).count())
                .isEqualTo(26);
        assertThat(parsed.stream().filter(row -> row.category() == ExerciseCategory.SPORTS).count())
                .isEqualTo(25);

        var first = importer.importResource(resource);
        var second = importer.importResource(resource);

        assertThat(first.insertedRows()).isEqualTo(80);
        assertThat(first.storedRows()).isEqualTo(80);
        assertThat(second.insertedRows()).isZero();
        assertThat(second.storedRows()).isEqualTo(80);
        assertThat(jdbc.queryForObject(
                "select count(*) from exercise_masters where id between 1 and 80", Integer.class))
                .isEqualTo(80);
    }

    @Test
    void importsSyntheticRowsThenReimportsIdempotentlyWithoutProvidedDataset() {
        cleanImportedDataset();
        StringBuilder csv = new StringBuilder("id,name,category,met,input_type\n");
        // Only fictional labels and test numbers; no real exercise source is redistributed.
        // Contiguous IDs and the fixed count are required by the unchanged production parser.
        for (int id = 1; id <= ExerciseMasterCsvImporter.EXPECTED_ROWS; id++) {
            csv.append(id).append(",Synthetic exercise ").append(id).append(",CARDIO,2.0,DURATION\n");
        }
        var resource = new ByteArrayResource(csv.toString().getBytes(StandardCharsets.UTF_8));

        var first = importer.importResource(resource);
        var second = importer.importResource(resource);

        assertThat(first.parsedRows()).isEqualTo(ExerciseMasterCsvImporter.EXPECTED_ROWS);
        assertThat(first.insertedRows()).isEqualTo(ExerciseMasterCsvImporter.EXPECTED_ROWS);
        assertThat(first.storedRows()).isEqualTo(ExerciseMasterCsvImporter.EXPECTED_ROWS);
        assertThat(second.insertedRows()).isZero();
        assertThat(second.storedRows()).isEqualTo(ExerciseMasterCsvImporter.EXPECTED_ROWS);
        assertThat(jdbc.queryForObject("select name from exercise_masters where id = 1", String.class))
                .isEqualTo("Synthetic exercise 1");
    }

    @Test
    void rejectsUnexpectedHeadersAndWrongRowCount() {
        var wrongHeaders = new ByteArrayResource(
                "wrong,name,category,met,input_type\n1,걷기,CARDIO,3.5,DURATION\n"
                        .getBytes(StandardCharsets.UTF_8));
        var tooShort = new ByteArrayResource(
                "id,name,category,met,input_type\n1,걷기,CARDIO,3.5,DURATION\n"
                        .getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> importer.parse(wrongHeaders))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("헤더");
        assertThatThrownBy(() -> importer.parse(tooShort))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("행 수");
    }
}
