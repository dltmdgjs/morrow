package com.example.myserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.record.CalendarSummaryResponse;
import com.example.myserver.exception.MemberNotFoundException;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.CalendarSummaryService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CalendarSummaryIntegrationTest {
    private static final LocalDate AUGUST_START = LocalDate.of(2026, 8, 1);
    private static final LocalDate AUGUST_END = LocalDate.of(2026, 8, 31);

    @Autowired CalendarSummaryService summaries;
    @Autowired MemberRepository members;
    @Autowired WeightRecordRepository weights;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired MockMvc mvc;

    private Member target;
    private Statistics statistics;

    @BeforeEach
    void setUp() {
        target = members.save(new Member("calendar@example.com", "encoded", "달력회원"));
    }

    @AfterEach
    void disableHibernateStatistics() {
        if (statistics != null) {
            statistics.setStatisticsEnabled(false);
        }
    }

    @Test
    void combinesRecordTypesOmitsEmptyDatesAndSortsDays() {
        LocalDate weightAndFood = LocalDate.of(2026, 8, 3);
        LocalDate exerciseOnly = LocalDate.of(2026, 8, 7);
        LocalDate allTypes = LocalDate.of(2026, 8, 20);

        weight(target, weightAndFood);
        food(target, weightAndFood, "아침");
        exercise(target, exerciseOnly, "걷기");
        weight(target, allTypes);
        food(target, allTypes, "점심");
        exercise(target, allTypes, "러닝");

        assertThat(summaries.get(target.getId(), AUGUST_START, AUGUST_END).days())
                .containsExactly(
                        new CalendarSummaryResponse.Day(weightAndFood, true, true, false),
                        new CalendarSummaryResponse.Day(exerciseOnly, false, false, true),
                        new CalendarSummaryResponse.Day(allTypes, true, true, true));
    }

    @Test
    void multipleFoodAndExerciseRecordsOnOneDateProduceOneDay() {
        LocalDate date = LocalDate.of(2026, 8, 12);
        food(target, date, "아침");
        food(target, date, "점심");
        exercise(target, date, "걷기");
        exercise(target, date, "러닝");

        assertThat(summaries.get(target.getId(), AUGUST_START, AUGUST_END).days())
                .containsExactly(new CalendarSummaryResponse.Day(date, false, true, true));
    }

    @Test
    void rangeIsInclusiveAndExcludesOutsideDatesAndOtherMembers() {
        Member other = members.save(new Member("calendar-other@example.com", "encoded", "다른회원"));
        LocalDate first = AUGUST_START;
        LocalDate last = AUGUST_END;

        food(target, first.minusDays(1), "7월 기록");
        food(target, first, "8월 첫날");
        exercise(target, last, "8월 마지막날");
        exercise(target, last.plusDays(1), "9월 기록");
        weight(other, LocalDate.of(2026, 8, 15));
        food(other, LocalDate.of(2026, 8, 16), "다른 회원 음식");
        exercise(other, LocalDate.of(2026, 8, 17), "다른 회원 운동");

        assertThat(summaries.get(target.getId(), first, last).days())
                .containsExactly(
                        new CalendarSummaryResponse.Day(first, false, true, false),
                        new CalendarSummaryResponse.Day(last, false, false, true));
    }

    @Test
    void emptyRangeReturnsEmptyDaysAndMissingMemberIsRejected() {
        assertThat(summaries.get(target.getId(), AUGUST_START, AUGUST_END).days()).isEmpty();
        assertThatThrownBy(() -> summaries.get(Long.MAX_VALUE, AUGUST_START, AUGUST_END))
                .isInstanceOf(MemberNotFoundException.class);
    }

    @Test
    void httpContractReturnsFactsAndRejectsInvalidRangeAndMember() throws Exception {
        LocalDate date = LocalDate.of(2026, 8, 18);
        weight(target, date);
        food(target, date, "저녁");

        mvc.perform(get("/api/members/{memberId}/records/calendar", target.getId())
                        .with(asMember(target.getId()))
                        .param("startDate", AUGUST_START.toString())
                        .param("endDate", AUGUST_END.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days.length()").value(1))
                .andExpect(jsonPath("$.days[0].date").value(date.toString()))
                .andExpect(jsonPath("$.days[0].hasWeight").value(true))
                .andExpect(jsonPath("$.days[0].hasFood").value(true))
                .andExpect(jsonPath("$.days[0].hasExercise").value(false))
                .andExpect(jsonPath("$.days[0].color").doesNotExist());

        mvc.perform(get("/api/members/{memberId}/records/calendar", target.getId())
                        .with(asMember(target.getId()))
                        .param("startDate", AUGUST_END.toString())
                        .param("endDate", AUGUST_START.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "startDate와 endDate가 필요하며 startDate는 endDate보다 늦을 수 없습니다."));

        mvc.perform(get("/api/members/{memberId}/records/calendar", Long.MAX_VALUE)
                        .with(asMember(Long.MAX_VALUE))
                        .param("startDate", AUGUST_START.toString())
                        .param("endDate", AUGUST_END.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("회원이 존재하지 않습니다."));
    }

    @Test
    void queryCountStaysAtFourRegardlessOfDaysAndRecordCount() {
        for (int day = 1; day <= 20; day++) {
            LocalDate date = LocalDate.of(2026, 8, day);
            food(target, date, "음식 " + day + "-1");
            food(target, date, "음식 " + day + "-2");
            exercise(target, date, "운동 " + day + "-1");
            exercise(target, date, "운동 " + day + "-2");
            if (day <= 10) {
                weight(target, date);
            }
        }

        entityManager.flush();
        entityManager.clear();
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();

        CalendarSummaryResponse result =
                summaries.get(target.getId(), AUGUST_START, AUGUST_END);

        assertThat(result.days()).hasSize(20);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(4);
    }

    private void weight(Member member, LocalDate date) {
        weights.save(new WeightRecord(member, date, new BigDecimal("70.0")));
    }

    private void food(Member member, LocalDate date, String name) {
        foods.save(new FoodRecord(
                member,
                date,
                MealType.BREAKFAST,
                name,
                BigDecimal.ONE,
                100,
                BigDecimal.ONE,
                BigDecimal.ONE,
                BigDecimal.ONE));
    }

    private void exercise(Member member, LocalDate date, String name) {
        exercises.save(new ExerciseRecord(member, date, name, 30, 150));
    }
}
