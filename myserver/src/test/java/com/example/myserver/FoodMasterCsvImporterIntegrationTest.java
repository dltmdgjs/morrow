package com.example.myserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.example.myserver.repository.FoodMasterRepository;
import com.example.myserver.service.FoodMasterCsvImporter;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class FoodMasterCsvImporterIntegrationTest {
    @Autowired FoodMasterCsvImporter importer;
    @Autowired FoodMasterRepository masters;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanImportedDataset() {
        jdbc.update("delete from food_masters where source_dataset = ?", FoodMasterCsvImporter.SOURCE_DATASET);
    }

    @Test
    void parsesAndImportsAllRowsThenReimportsIdempotently() {
        var resource = new ClassPathResource("data/food-master-v1.csv");
        assumeTrue(resource.exists(), "Optional operator-provided food dataset is not available in this checkout");
        masters.deleteAll();

        var parsed = importer.parse(resource);
        assertThat(parsed).hasSize(FoodMasterCsvImporter.EXPECTED_ROWS);
        assertThat(parsed.stream().filter(FoodMasterCsvImporter.FoodMasterRow::nutritionComplete).count())
                .isEqualTo(6_090);
        assertThat(parsed).anySatisfy(row -> {
            assertThat(row.name()).isEqualTo("크림빵_순,딸기산도");
        });
        assertThat(parsed.stream().filter(row -> row.servingWeight() == null).count()).isEqualTo(12);
        var missingServing = parsed.stream().filter(row -> row.name().equals("모듬찰떡")).findFirst().orElseThrow();
        assertThat(FoodMasterCsvImporter.effectiveServingWeight(missingServing)).isEqualByComparingTo("100");
        assertThat(parsed.stream().filter(row -> row.baseUnit().name().equals("G")).count()).isEqualTo(13_755);
        assertThat(parsed.stream().filter(row -> row.baseUnit().name().equals("ML")).count()).isEqualTo(5_740);
        var missing = parsed.stream()
                .filter(row -> row.name().equals("리소토/리조또_스파이시 씨푸드 리조또"))
                .findFirst().orElseThrow();
        assertThat(missing.carbohydrate()).isNull();
        assertThat(missing.fat()).isNull();
        var explicitZero = parsed.stream().filter(row -> row.name().equals("와플_와플")).findFirst().orElseThrow();
        assertThat(explicitZero.carbohydrate()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(explicitZero.fat()).isEqualByComparingTo(BigDecimal.ZERO);

        var first = importer.importResource(resource);
        var second = importer.importResource(resource);

        assertThat(first.insertedRows()).isEqualTo(FoodMasterCsvImporter.EXPECTED_ROWS);
        assertThat(first.storedRows()).isEqualTo(FoodMasterCsvImporter.EXPECTED_ROWS);
        assertThat(second.insertedRows()).isZero();
        assertThat(second.storedRows()).isEqualTo(FoodMasterCsvImporter.EXPECTED_ROWS);
    }

    @Test
    void importsSyntheticRowsThenReimportsIdempotentlyWithoutProvidedDataset() {
        cleanImportedDataset();
        StringBuilder csv = new StringBuilder("식품명,영양성분함량기준량,에너지(kcal),수분(g),단백질(g),지방(g),탄수화물(g),당류(g),식이섬유(g),나트륨(mg),콜레스테롤(mg),포화지방산(g),트랜스지방산(g),식품중량\n");
        // The production importer requires its fixed row count. Generate fictional rows in memory,
        // rather than copying or publishing any operator-provided nutrition dataset.
        for (int row = 1; row <= FoodMasterCsvImporter.EXPECTED_ROWS; row++) {
            csv.append("Synthetic food ").append(row).append(",100g,165,0,10,5,20,0,0,0,0,0,0,100g\n");
        }
        var resource = new ByteArrayResource(csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));

        var first = importer.importResource(resource);
        var second = importer.importResource(resource);

        assertThat(first.parsedRows()).isEqualTo(FoodMasterCsvImporter.EXPECTED_ROWS);
        assertThat(first.insertedRows()).isEqualTo(FoodMasterCsvImporter.EXPECTED_ROWS);
        assertThat(first.storedRows()).isEqualTo(FoodMasterCsvImporter.EXPECTED_ROWS);
        assertThat(second.insertedRows()).isZero();
        assertThat(second.storedRows()).isEqualTo(FoodMasterCsvImporter.EXPECTED_ROWS);
        assertThat(jdbc.queryForObject("select name from food_masters where source_dataset = ? and source_row_number = 1",
                String.class, FoodMasterCsvImporter.SOURCE_DATASET)).isEqualTo("Synthetic food 1");
    }

    @Test
    void rejectsUnexpectedHeaders() {
        var wrong = new ByteArrayResource("잘못된헤더,값\n음식,100g\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThatThrownBy(() -> importer.parse(wrong))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("헤더");
    }
}
