package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class PreviousDayDiningEvidenceTest {
    @Test void noPreviousRecordsNeverBecomeZeroIntakeOrActivityEvidence() {
        assertThat(PreviousDayDiningEvidence.describe(null)).isNull();
        assertThat(PreviousDayDiningEvidence.describe(new PreviousDayContext(false,0,null,null,null,null,
                false,0,null,null,List.of(),false,List.of(),false))).isNull();
    }
    @Test void incompleteTotalsRemainUnknownAndRecordedZerosStayZeros() {
        var day = day(null, null, null, List.of(new FoodObservation(1,"LUNCH","합성 전날 식사")),
                List.of(new ExerciseObservation(1,"합성 운동",30,null,null)));
        assertThat(PreviousDayDiningEvidence.describe(day)).contains("열량 미확인", "단백질 미확인", "예상 소모량 미확인",
                "합성 운동 30분 (소모 칼로리 미기록)", "오늘 기록과 합산하거나 부족분을 이월하지 않아요")
                .doesNotContain("0 kcal", "0 g");
        assertThat(PreviousDayDiningEvidence.describe(day(0L,BigDecimal.ZERO,0L,List.of(),
                List.of(new ExerciseObservation(1,"합성 운동",30,0,null)))))
                .contains("열량 0 kcal", "단백질 0 g", "기록된 예상 소모량 0 kcal");
    }
    @Test void namesAreSampledByDayBoundedAndNeverMistakenForTheWholeDay() {
        var foods = IntStream.range(0,6).mapToObj(i -> new FoodObservation(1,"LUNCH","합성 음식"+i)).toList();
        var exercises = IntStream.range(0,6).mapToObj(i -> new ExerciseObservation(1,"합성 운동"+i,10,50,null)).toList();
        String text = PreviousDayDiningEvidence.describe(day(600L,new BigDecimal("30"),300L,foods,exercises));
        assertThat(text).contains("살펴본 어제 음식", "살펴본 어제 운동", "합성 음식0", "합성 운동0", "일부 기록일 수")
                .doesNotContain("합성 음식1", "합성 운동1");
        var wrongDay = day(600L,new BigDecimal("30"),300L,List.of(new FoodObservation(0,"LUNCH","오늘 음식")),
                List.of(new ExerciseObservation(0,"오늘 운동",10,50,null)));
        assertThat(PreviousDayDiningEvidence.describe(wrongDay)).doesNotContain("오늘 음식", "오늘 운동");
    }
    @Test void maximumUnicodeNamesAndStoredIntegerTotalsFitOlderClientEvidenceRows() {
        var largest = new PreviousDayContext(true,Long.MAX_VALUE,Long.MAX_VALUE,new BigDecimal("999999999999"),
                new BigDecimal("999999999999"),new BigDecimal("999999999999"),true,Long.MAX_VALUE,Long.MAX_VALUE,Long.MAX_VALUE,
                List.of(new FoodObservation(1,"LUNCH","🧠".repeat(80))),true,
                List.of(new ExerciseObservation(1,"🧠".repeat(80),Integer.MAX_VALUE,Integer.MAX_VALUE,null)),true);
        assertThat(PreviousDayDiningEvidence.describe(largest)).hasSizeLessThanOrEqualTo(500);
    }
    private static PreviousDayContext day(Long calories, BigDecimal protein, Long burn,
            List<FoodObservation> foods, List<ExerciseObservation> exercises) {
        return new PreviousDayContext(true,6,calories,null,protein,null,true,6,60L,burn,foods,true,exercises,true);
    }
}
