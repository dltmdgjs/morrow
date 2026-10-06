package com.example.myserver;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.repository.FoodMasterRepository;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;

@DataJpaTest(showSql = false)
class FoodMasterReviewedSearchRepositoryIntegrationTest {
    private static final String DATASET = "food-db-v1";
    @Autowired FoodMasterRepository masters;

    @Test
    void hidesReviewedDuplicateRowsBeforeApplyingTwentyResultLimit() {
        Set<Long> hiddenRows = new HashSet<>();
        FoodMaster firstDuplicate = null;
        for (int index = 0; index < 22; index++) {
            long row = 9_100_000L + index;
            hiddenRows.add(row);
            FoodMaster duplicate = masters.save(complete(DATASET, row, "중복음식"));
            if (firstDuplicate == null) firstDuplicate = duplicate;
        }
        FoodMaster representative = masters.save(complete(DATASET, 9_200_000L, "중복음식"));
        for (int index = 0; index < 23; index++) {
            masters.save(complete(DATASET, 9_300_000L + index, "중복음식항목%02d".formatted(index)));
        }

        List<FoodMaster> result = masters.searchCompleteReviewed(
                "중복음식", "중복음식", DATASET, hiddenRows, PageRequest.of(0, 20));

        assertThat(result).hasSize(20);
        assertThat(result.get(0)).isEqualTo(representative);
        assertThat(result).noneMatch(food -> hiddenRows.contains(food.getSourceRowNumber()));
        assertThat(result).extracting(FoodMaster::getId).doesNotHaveDuplicates();
        assertThat(masters.findByIdAndCarbohydrateIsNotNullAndFatIsNotNull(firstDuplicate.getId()))
                .contains(firstDuplicate);
        assertThat(masters.countBySourceDataset(DATASET)).isEqualTo(46);
    }

    @Test
    void neverHidesOtherDatasetsEvenWithMatchingSourceRowNumbersAndNames() {
        long hiddenRow = 9_100_001L;
        FoodMaster hidden = masters.save(complete(DATASET, hiddenRow, "중복음식"));
        FoodMaster otherDataset = masters.save(complete("unreviewed-synthetic", hiddenRow, "중복음식"));
        FoodMaster representative = masters.save(complete(DATASET, 9_200_000L, "중복음식"));

        List<FoodMaster> result = masters.searchCompleteReviewed(
                "중복음식", "중복음식", DATASET, Set.of(hiddenRow), PageRequest.of(0, 20));

        assertThat(result).containsExactly(otherDataset, representative).doesNotContain(hidden);
        assertThat(masters.findById(hidden.getId())).contains(hidden);
    }

    @Test
    void boundedReviewLookupReadsOnlyRequestedSourceRowsInReviewedDataset() {
        FoodMaster representative = masters.save(complete(DATASET, 9_200_000L, "중복음식"));
        FoodMaster duplicate = masters.save(complete(DATASET, 9_200_001L, "중복음식"));
        masters.save(complete(DATASET, 9_200_002L, "다른음식"));
        masters.save(complete("unreviewed-synthetic", 9_200_000L, "중복음식"));

        assertThat(masters.findAllBySourceDatasetAndSourceRowNumberIn(
                DATASET, Set.of(9_200_000L, 9_200_001L, 9_200_099L)))
                .containsExactlyInAnyOrder(representative, duplicate);
    }

    @Test
    void reviewedSearchKeepsCompletenessAndLiteralWildcardSemantics() {
        FoodMaster literal = masters.save(complete(DATASET, 9_300_000L, "100%_!주스"));
        masters.save(complete(DATASET, 9_300_001L, "1000주스"));
        masters.save(new FoodMaster(
                DATASET, 9_300_002L, "100%_!주스불완전", "100%_!주스불완전", new BigDecimal("100"), FoodUnit.G,
                null, new BigDecimal("100"), null, new BigDecimal("5"),
                new BigDecimal("4"), null, null, null));

        assertThat(masters.searchCompleteReviewed(
                "100%_!주스", "100!%!_!!주스", DATASET, Set.of(9_399_999L), PageRequest.of(0, 20)))
                .containsExactly(literal);
    }

    private static FoodMaster complete(String dataset, long sourceRowNumber, String name) {
        return new FoodMaster(
                dataset, sourceRowNumber, name, name, new BigDecimal("100"), FoodUnit.G,
                null, new BigDecimal("100"), new BigDecimal("10"), new BigDecimal("5"),
                new BigDecimal("4"), null, null, null);
    }
}
