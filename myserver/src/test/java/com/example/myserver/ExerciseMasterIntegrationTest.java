package com.example.myserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.exercise.ExerciseBodyWeightSource;
import com.example.myserver.dto.exercise.ExerciseMasterRecordRequest;
import com.example.myserver.dto.exercise.ExerciseRecordRequest;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.dto.weight.WeightRecordRequest;
import com.example.myserver.exception.ExerciseWeightRequiredException;
import com.example.myserver.exception.RecordNotFoundException;
import com.example.myserver.repository.ExerciseMasterRepository;
import com.example.myserver.service.ExerciseRecordService;
import com.example.myserver.service.MemberService;
import com.example.myserver.service.WeightRecordService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:exercise-weight-service;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@Transactional
class ExerciseMasterIntegrationTest {
    private static final LocalDate DATE = LocalDate.of(2026, 8, 12);
    private static final LocalDate TODAY = DATE.plusDays(10);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired ExerciseMasterRepository masters;
    @Autowired ExerciseRecordService records;
    @Autowired MemberService members;
    @Autowired WeightRecordService weights;
    @MockitoBean Clock clock;

    Long memberId;
    Long otherId;
    ExerciseMaster running;

    @BeforeEach
    void setUp() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
        memberId = member("exercise-main@example.com", "운동회원");
        otherId = member("exercise-other@example.com", "다른회원");
        running = masters.save(master(1_001L, "러닝", "러닝", "8.5"));
    }

    @Test
    void estimateUsesLatestWeightOnOrBeforeExerciseDateBeforeConsideringLaterWeight() {
        weights.save(memberId, new WeightRecordRequest(DATE.minusDays(2), new BigDecimal("70")));
        weights.save(memberId, new WeightRecordRequest(DATE, new BigDecimal("77.5")));
        weights.save(memberId, new WeightRecordRequest(DATE.plusDays(1), new BigDecimal("99")));

        var sameDay = records.estimate(memberId, request(running.getId(), DATE, 30));
        var previousOnly = records.estimate(memberId, request(running.getId(), DATE.minusDays(1), 30));

        assertThat(sameDay.bodyWeightUsed()).isEqualByComparingTo("77.5");
        assertThat(sameDay.estimatedCalories()).isEqualTo(346);
        assertThat(sameDay.bodyWeightRecordedDate()).isEqualTo(DATE);
        assertThat(sameDay.bodyWeightSource()).isEqualTo(ExerciseBodyWeightSource.SAME_DAY);
        assertThat(previousOnly.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(previousOnly.estimatedCalories()).isEqualTo(312);
        assertThat(previousOnly.bodyWeightRecordedDate()).isEqualTo(DATE.minusDays(2));
        assertThat(previousOnly.bodyWeightSource()).isEqualTo(ExerciseBodyWeightSource.PREVIOUS_RECORD);
    }

    @Test
    void estimateUsesEarliestLaterMeasurementWhenNoPreviousWeightExists() {
        weights.save(memberId, new WeightRecordRequest(DATE.plusDays(4), new BigDecimal("80")));
        weights.save(memberId, new WeightRecordRequest(DATE.plusDays(1), new BigDecimal("70")));
        weights.save(memberId, new WeightRecordRequest(TODAY.plusDays(1), new BigDecimal("90")));

        var estimate = records.estimate(memberId, request(running.getId(), DATE, 30));

        assertThat(estimate.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(estimate.estimatedCalories()).isEqualTo(312);
        assertThat(estimate.bodyWeightRecordedDate()).isEqualTo(DATE.plusDays(1));
        assertThat(estimate.bodyWeightSource()).isEqualTo(ExerciseBodyWeightSource.NEXT_RECORD);
    }

    @Test
    void estimateRequiresWeightWhenNoMeasurementsExist() {
        assertThatThrownBy(() -> records.estimate(memberId, request(running.getId(), DATE, 30)))
                .isInstanceOfSatisfying(ExerciseWeightRequiredException.class, error -> {
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(error.getMessage()).contains("체중 기록");
                });
    }

    @Test
    void laterFallbackIncludesTodayButExcludesMeasurementsAfterRealToday() {
        var scheduled = weights.save(memberId, new WeightRecordRequest(TODAY.plusDays(1), new BigDecimal("90")));

        assertThatThrownBy(() -> records.estimate(memberId, request(running.getId(), DATE, 30)))
                .isInstanceOfSatisfying(ExerciseWeightRequiredException.class, error -> {
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                });
        weights.save(memberId, new WeightRecordRequest(TODAY, new BigDecimal("70")));

        var estimate = records.estimate(memberId, request(running.getId(), DATE, 30));
        assertThat(estimate.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(estimate.bodyWeightRecordedDate()).isEqualTo(TODAY);
        assertThat(estimate.bodyWeightSource()).isEqualTo(ExerciseBodyWeightSource.NEXT_RECORD);
        // The lookup is read-only and does not erase or move scheduled measurements.
        assertThat(weights.getDate(memberId, scheduled.date())).isPresent();
    }

    @Test
    void laterFallbackCannotUseAnotherMembersWeight() {
        weights.save(otherId, new WeightRecordRequest(DATE.plusDays(1), new BigDecimal("70")));

        assertThatThrownBy(() -> records.estimate(memberId, request(running.getId(), DATE, 30)))
                .isInstanceOf(ExerciseWeightRequiredException.class);
    }

    @Test
    void catalogCreateAndUpdateBothUseSameLaterWeightFallback() {
        weights.save(memberId, new WeightRecordRequest(DATE.plusDays(1), new BigDecimal("70")));

        var saved = records.createFromMaster(memberId, request(running.getId(), DATE, 30));
        var updated = records.updateFromMaster(memberId, saved.id(), request(running.getId(), DATE, 60));

        assertThat(saved.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(saved.caloriesBurned()).isEqualTo(312);
        assertThat(updated.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(updated.caloriesBurned()).isEqualTo(625);
        assertThat(updated.metSnapshot()).isEqualByComparingTo("8.5");
        assertThat(updated.exerciseMasterId()).isEqualTo(running.getId());
    }

    @Test
    void laterFallbackSnapshotDoesNotDependOnMeasurementAfterSaving() {
        var measurement = weights.save(memberId, new WeightRecordRequest(DATE.plusDays(1), new BigDecimal("70")));
        var saved = records.createFromMaster(memberId, request(running.getId(), DATE, 30));

        weights.update(memberId, measurement.id(), new WeightRecordRequest(DATE.plusDays(1), new BigDecimal("80")));
        running.reviseMet(new BigDecimal("10"));
        masters.flush();
        var afterEdit = records.date(memberId, DATE).get(0);
        assertThat(afterEdit.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(afterEdit.metSnapshot()).isEqualByComparingTo("8.5");
        assertThat(afterEdit.caloriesBurned()).isEqualTo(saved.caloriesBurned());

        weights.delete(memberId, measurement.id());
        var afterDelete = records.date(memberId, DATE).get(0);
        assertThat(afterDelete.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(afterDelete.metSnapshot()).isEqualByComparingTo("8.5");
        assertThat(afterDelete.caloriesBurned()).isEqualTo(saved.caloriesBurned());
    }

    @Test
    void createFromMasterStoresServerCalculatedSnapshotAndLink() {
        weights.save(memberId, new WeightRecordRequest(DATE, new BigDecimal("77.5")));

        var saved = records.createFromMaster(memberId, request(running.getId(), DATE, 30));

        assertThat(saved.exerciseName()).isEqualTo("러닝");
        assertThat(saved.duration()).isEqualTo(30);
        assertThat(saved.caloriesBurned()).isEqualTo(346);
        assertThat(saved.exerciseMasterId()).isEqualTo(running.getId());
        assertThat(saved.metSnapshot()).isEqualByComparingTo("8.5");
        assertThat(saved.bodyWeightUsed()).isEqualByComparingTo("77.5");
    }

    @Test
    void snapshotDoesNotChangeWhenMasterMetOrLaterWeightChanges() {
        weights.save(memberId, new WeightRecordRequest(DATE, new BigDecimal("70")));
        var saved = records.createFromMaster(memberId, request(running.getId(), DATE, 30));

        running.reviseMet(new BigDecimal("10.0"));
        weights.save(memberId, new WeightRecordRequest(DATE, new BigDecimal("80")));
        masters.flush();

        var loaded = records.date(memberId, DATE).get(0);
        assertThat(loaded.metSnapshot()).isEqualByComparingTo("8.5");
        assertThat(loaded.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(loaded.caloriesBurned()).isEqualTo(saved.caloriesBurned());
    }

    @Test
    void catalogUpdateRecalculatesAndKeepsOwnership() {
        weights.save(memberId, new WeightRecordRequest(DATE, new BigDecimal("70")));
        var saved = records.createFromMaster(memberId, request(running.getId(), DATE, 30));

        var updated = records.updateFromMaster(
                memberId, saved.id(), request(running.getId(), DATE, 60));

        assertThat(updated.duration()).isEqualTo(60);
        assertThat(updated.caloriesBurned()).isEqualTo(625);
        assertThatThrownBy(() -> records.updateFromMaster(
                otherId, saved.id(), request(running.getId(), DATE, 30)))
                .isInstanceOf(RecordNotFoundException.class);
    }

    @Test
    void legacyCreateRemainsCompatibleAndManualUpdateClearsCatalogLineage() {
        weights.save(memberId, new WeightRecordRequest(DATE, new BigDecimal("70")));
        var catalog = records.createFromMaster(memberId, request(running.getId(), DATE, 30));
        var manual = new ExerciseRecordRequest(DATE, "직접 입력 운동", 20, 100);

        var updated = records.update(memberId, catalog.id(), manual);
        var legacy = records.create(memberId, manual);

        assertThat(updated.exerciseMasterId()).isNull();
        assertThat(updated.metSnapshot()).isNull();
        assertThat(updated.bodyWeightUsed()).isNull();
        assertThat(updated.exerciseName()).isEqualTo("직접 입력 운동");
        assertThat(legacy.exerciseMasterId()).isNull();
        records.delete(memberId, legacy.id());
        assertThat(records.date(memberId, DATE)).extracting(record -> record.id())
                .containsExactly(updated.id());
    }

    private Long member(String email, String name) {
        return members.create(new MemberRequest(
                email,
                "password",
                name,
                Gender.FEMALE,
                30,
                new BigDecimal("165"),
                new BigDecimal("55"),
                1800,
                ActivityLevel.LIGHT)).id();
    }

    private static ExerciseMasterRecordRequest request(
            Long masterId, LocalDate date, int durationMinutes) {
        return new ExerciseMasterRecordRequest(date, masterId, durationMinutes);
    }

    private static ExerciseMaster master(
            Long id, String name, String searchName, String met) {
        return new ExerciseMaster(
                id,
                name,
                searchName,
                ExerciseCategory.CARDIO,
                new BigDecimal(met),
                ExerciseInputType.DURATION,
                true);
    }
}
