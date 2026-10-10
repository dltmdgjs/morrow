package com.example.myserver;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.when;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.dto.weight.WeightRecordRequest;
import com.example.myserver.repository.ExerciseMasterRepository;
import com.example.myserver.service.ExerciseMasterService;
import com.example.myserver.service.MemberService;
import com.example.myserver.service.WeightRecordService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:exercise-weight-http;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureMockMvc
@Transactional
class ExerciseMasterHttpIntegrationTest {
    private static final LocalDate DATE = LocalDate.of(2026, 8, 12);
    private static final LocalDate TODAY = DATE.plusDays(10);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired ExerciseMasterRepository masters;
    @Autowired MemberService members;
    @Autowired WeightRecordService weights;
    @MockitoBean Clock clock;

    Long memberId;
    Long otherId;
    Long noWeightMemberId;
    ExerciseMaster running;

    @BeforeEach
    void setUp() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
        memberId = member("exercise-http@example.com", "HTTP회원");
        otherId = member("exercise-http-other@example.com", "다른회원");
        noWeightMemberId = member("exercise-http-no-weight@example.com", "체중없는회원");
        weights.save(memberId, new WeightRecordRequest(DATE, new BigDecimal("70")));
        running = masters.save(master(2_001L, "러닝", ExerciseCategory.CARDIO, "8.5"));
    }

    @Test
    void searchNormalizesWhitespaceAndCaseAndReturnsStableContract() throws Exception {
        masters.save(master(2_002L, "가벼운 러닝", ExerciseCategory.CARDIO, "6.5"));
        masters.save(master(2_003L, "Zumba", ExerciseCategory.DANCE, "8.0"));

        mvc.perform(get("/api/exercises/search").with(asMember(memberId)).param("keyword", " 러 닝 "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(running.getId()))
                .andExpect(jsonPath("$[0].name").value("러닝"))
                .andExpect(jsonPath("$[0].category").value("CARDIO"))
                .andExpect(jsonPath("$[0].met").value(8.5))
                .andExpect(jsonPath("$[0].inputType").value("DURATION"));
        mvc.perform(get("/api/exercises/search").with(asMember(memberId)).param("keyword", "zUmBa"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Zumba"));
        mvc.perform(get("/api/exercises/search").with(asMember(memberId)).param("keyword", "존재하지않음"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void searchTreatsWildcardsLiterallyLimitsResultsAndRejectsInvalidKeyword() throws Exception {
        masters.save(master(2_010L, "100% 운동", ExerciseCategory.OTHER, "3.0"));
        masters.save(master(2_011L, "1000 운동", ExerciseCategory.OTHER, "3.0"));
        for (int index = 0; index < 25; index++) {
            masters.save(master(
                    2_100L + index,
                    "검색운동" + index,
                    ExerciseCategory.OTHER,
                    "3.0"));
        }

        mvc.perform(get("/api/exercises/search").with(asMember(memberId)).param("keyword", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("100% 운동"));
        mvc.perform(get("/api/exercises/search").with(asMember(memberId)).param("keyword", "검색운동"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(20));
        mvc.perform(get("/api/exercises/search").with(asMember(memberId)).param("keyword", "   "))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/exercises/search").with(asMember(memberId)).param("keyword", "가".repeat(101)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void estimateAndCatalogSaveUseServerCalculatedValuesThenUpdateRecalculates() throws Exception {
        String manipulatedBody = """
                {"date":"2026-08-12","exerciseMasterId":%d,"durationMinutes":30,
                 "met":999,"bodyWeightUsed":999,"estimatedCalories":999999}
                """.formatted(running.getId());

        mvc.perform(post("/api/members/{memberId}/exercises/estimate", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(manipulatedBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exerciseMasterId").value(running.getId()))
                .andExpect(jsonPath("$.exerciseName").value("러닝"))
                .andExpect(jsonPath("$.met").value(8.5))
                .andExpect(jsonPath("$.durationMinutes").value(30))
                .andExpect(jsonPath("$.bodyWeightUsed").value(70))
                .andExpect(jsonPath("$.estimatedCalories").value(312))
                .andExpect(jsonPath("$.bodyWeightRecordedDate").value(DATE.toString()))
                .andExpect(jsonPath("$.bodyWeightSource").value("SAME_DAY"));

        String createResponse = mvc.perform(post(
                                "/api/members/{memberId}/exercises/from-master", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(manipulatedBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.exerciseName").value("러닝"))
                .andExpect(jsonPath("$.duration").value(30))
                .andExpect(jsonPath("$.caloriesBurned").value(312))
                .andExpect(jsonPath("$.exerciseMasterId").value(running.getId()))
                .andExpect(jsonPath("$.metSnapshot").value(8.5))
                .andExpect(jsonPath("$.bodyWeightUsed").value(70))
                .andExpect(jsonPath("$.bodyWeightRecordedDate").doesNotExist())
                .andExpect(jsonPath("$.bodyWeightSource").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        long recordId = objectMapper.readTree(createResponse).get("id").asLong();

        mvc.perform(put("/api/members/{memberId}/exercises/{id}/from-master", memberId, recordId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 60)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duration").value(60))
                .andExpect(jsonPath("$.caloriesBurned").value(625));

        mvc.perform(put("/api/members/{memberId}/exercises/{id}/from-master", otherId, recordId)
                        .with(asMember(otherId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 30)))
                .andExpect(status().isNotFound());
    }

    @Test
    void laterWeightFallbackReportsMetadataAndSupportsCatalogCreateAndUpdate() throws Exception {
        weights.save(noWeightMemberId, new WeightRecordRequest(DATE.plusDays(3), new BigDecimal("80")));
        var measurement = weights.save(noWeightMemberId,
                new WeightRecordRequest(DATE.plusDays(1), new BigDecimal("70")));

        mvc.perform(post("/api/members/{memberId}/exercises/estimate", noWeightMemberId)
                        .with(asMember(noWeightMemberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 30)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bodyWeightUsed").value(70))
                .andExpect(jsonPath("$.estimatedCalories").value(312))
                .andExpect(jsonPath("$.bodyWeightRecordedDate").value(DATE.plusDays(1).toString()))
                .andExpect(jsonPath("$.bodyWeightSource").value("NEXT_RECORD"));

        String createResponse = mvc.perform(post("/api/members/{memberId}/exercises/from-master", noWeightMemberId)
                        .with(asMember(noWeightMemberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 30)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.bodyWeightUsed").value(70))
                .andExpect(jsonPath("$.caloriesBurned").value(312))
                .andExpect(jsonPath("$.bodyWeightRecordedDate").doesNotExist())
                .andExpect(jsonPath("$.bodyWeightSource").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        long recordId = objectMapper.readTree(createResponse).get("id").asLong();

        mvc.perform(put("/api/members/{memberId}/exercises/{id}/from-master", noWeightMemberId, recordId)
                        .with(asMember(noWeightMemberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 60)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bodyWeightUsed").value(70))
                .andExpect(jsonPath("$.caloriesBurned").value(625))
                .andExpect(jsonPath("$.bodyWeightRecordedDate").doesNotExist())
                .andExpect(jsonPath("$.bodyWeightSource").doesNotExist());

        weights.delete(noWeightMemberId, measurement.id());
        mvc.perform(get("/api/members/{memberId}/exercises", noWeightMemberId)
                        .with(asMember(noWeightMemberId)).param("date", DATE.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bodyWeightUsed").value(70))
                .andExpect(jsonPath("$[0].caloriesBurned").value(625))
                .andExpect(jsonPath("$[0].bodyWeightRecordedDate").doesNotExist())
                .andExpect(jsonPath("$[0].bodyWeightSource").doesNotExist());
    }

    @Test
    void weightRequiredCodeIsAlsoReturnedByCatalogCreateAndUpdate() throws Exception {
        mvc.perform(post("/api/members/{memberId}/exercises/from-master", noWeightMemberId)
                        .with(asMember(noWeightMemberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 30)))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.errors").isMap())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.code").value("EXERCISE_WEIGHT_REQUIRED"));

        String manualResponse = mvc.perform(post("/api/members/{memberId}/exercises", noWeightMemberId)
                        .with(asMember(noWeightMemberId)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"date":"2026-08-12","exerciseName":"직접 입력","duration":20,
                                 "caloriesBurned":100}
                                """))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long recordId = objectMapper.readTree(manualResponse).get("id").asLong();
        mvc.perform(put("/api/members/{memberId}/exercises/{id}/from-master", noWeightMemberId, recordId)
                        .with(asMember(noWeightMemberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 30)))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.errors").isMap())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.code").value("EXERCISE_WEIGHT_REQUIRED"));

        // The failed recalculation must not mutate the existing manual snapshot.
        mvc.perform(get("/api/members/{memberId}/exercises", noWeightMemberId)
                        .with(asMember(noWeightMemberId)).param("date", DATE.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].exerciseName").value("직접 입력"))
                .andExpect(jsonPath("$[0].caloriesBurned").value(100))
                .andExpect(jsonPath("$[0].bodyWeightUsed").doesNotExist());
    }

    @Test
    void laterFallbackRejectsOnlyMeasurementsBeyondTodayAndDoesNotBorrowOtherMemberWeight() throws Exception {
        weights.save(noWeightMemberId, new WeightRecordRequest(TODAY.plusDays(1), new BigDecimal("90")));
        weights.save(otherId, new WeightRecordRequest(DATE.plusDays(1), new BigDecimal("70")));

        mvc.perform(post("/api/members/{memberId}/exercises/estimate", noWeightMemberId)
                        .with(asMember(noWeightMemberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 30)))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("EXERCISE_WEIGHT_REQUIRED"));
    }

    @Test
    void catalogEndpointsRejectMissingWeightMasterMemberAndInvalidDuration() throws Exception {
        mvc.perform(post("/api/members/{memberId}/exercises/estimate", noWeightMemberId)
                        .with(asMember(noWeightMemberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 30)))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("체중 기록")))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.errors").isMap())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.code").value("EXERCISE_WEIGHT_REQUIRED"));
        mvc.perform(post("/api/members/{memberId}/exercises/estimate", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(999_999L, 30)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").doesNotExist());
        mvc.perform(post("/api/members/{memberId}/exercises/estimate", 999_999L)
                        .with(asMember(999_999L))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 30)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").doesNotExist());
        mvc.perform(post("/api/members/{memberId}/exercises/from-master", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 0)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());
        mvc.perform(post("/api/members/{memberId}/exercises/from-master", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(running.getId(), 1441)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").doesNotExist());
    }

    @Test
    void legacyManualCreateContractRemainsAvailable() throws Exception {
        mvc.perform(post("/api/members/{memberId}/exercises", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"date":"2026-08-12","exerciseName":"직접 입력","duration":20,
                                 "caloriesBurned":100}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.exerciseName").value("직접 입력"))
                .andExpect(jsonPath("$.exerciseMasterId").doesNotExist())
                .andExpect(jsonPath("$.metSnapshot").doesNotExist())
                .andExpect(jsonPath("$.bodyWeightUsed").doesNotExist());
    }

    private static String body(long masterId, int durationMinutes) {
        return """
                {"date":"2026-08-12","exerciseMasterId":%d,"durationMinutes":%d}
                """.formatted(masterId, durationMinutes);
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

    private static ExerciseMaster master(
            Long id, String name, ExerciseCategory category, String met) {
        return new ExerciseMaster(
                id,
                name,
                ExerciseMasterService.normalizeKeyword(name),
                category,
                new BigDecimal(met),
                ExerciseInputType.DURATION,
                true);
    }
}
