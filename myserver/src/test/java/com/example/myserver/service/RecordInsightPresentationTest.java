package com.example.myserver.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.dto.chat.ChatPresentationResponse.*;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.Day;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.Totals;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** A persisted optional analysis card must stay bounded and compatible with historical cards. */
class RecordInsightPresentationTest {
    private static final LocalDate START = LocalDate.of(2026, 10, 19), END = START.plusDays(6);
    private final JsonMapper json = JsonMapper.builder().addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();

    @Test void insightIsIgnoredWithoutAFreshMemberBoundAnalysisRead() {
        var food = mock(FoodMasterService.class); var health = mock(AiHealthDataToolService.class);
        var attempt = new ChatPresentationAssembler(json, food, health).newAttempt(7L, null);
        attempt.showRecordInsight(insight());
        assertThat(attempt.presentation()).isNull(); verifyNoInteractions(food, health);
    }

    @Test void analysisInsightAndGraphRoundTripTogetherWithoutDuplicatingNumericEvidence() throws Exception {
        var food = mock(FoodMasterService.class); var health = mock(AiHealthDataToolService.class);
        var attempt = new ChatPresentationAssembler(json, food, health).newAttempt(7L, null);
        attempt.accept("getRecordAnalysis", json.writeValueAsString(data()));
        attempt.showRecordInsight(insight());
        var result = attempt.presentation();
        assertThat(result).isNotNull(); assertThat(result.isValid()).isTrue();
        assertThat(result.blocks()).extracting(Block::type).containsExactly("RECORD_INSIGHT", "ENERGY_TREND");
        assertThat(result.blocks().get(0).insight()).isEqualTo(insight());
        assertThat(result.blocks().get(1).points()).hasSize(7);
        assertThat(result.blocks().get(1).points().get(0).consumedCalories()).isEqualTo(500d);
        assertThat(result.blocks().get(1).points().get(1).consumedCalories()).isNull();
        assertThat(result.blocks().get(1).points().get(1).foodRecorded()).isFalse();
        String encoded = ChatPresentationCodec.encode(result);
        assertThat(encoded).isNotBlank(); assertThat(ChatPresentationCodec.decode(encoded)).isEqualTo(result);
        verifyNoInteractions(food, health);
    }

    @Test void oldBlockConstructorsAndHistoricalSnapshotsStayCompatible() {
        var old = new Block("NUTRIENT_PROGRESS", "섭취 기록", START.toString(), START.toString(),
                new Nutrition(0d, 0d, 0d, 0d), null, List.of(), List.of());
        assertThat(old.insight()).isNull();
        var result = new ChatPresentationResponse(1, List.of(old));
        assertThat(result.isValid()).isTrue();
        assertThat(ChatPresentationCodec.decode(ChatPresentationCodec.encode(result))).isEqualTo(result);
        String legacy = "{\"version\":1,\"blocks\":[{\"type\":\"NUTRIENT_PROGRESS\",\"title\":\"섭취 기록\","
                + "\"startDate\":\"2026-10-19\",\"endDate\":\"2026-10-19\",\"consumed\":{\"calories\":0}}]}";
        assertThat(ChatPresentationCodec.decode(legacy)).isNotNull();
    }

    @Test void insightCoverageCannotExceedThePersistedDateRangeOrBeNegative() {
        var source = insight();
        for (int total : new int[]{0, 6, 8, 32}) reject(new RecordInsight(source.headline(), source.meaning(), source.evidence(), source.nextStep(), total, 1, 1, source.detailNotes()));
        reject(new RecordInsight(source.headline(), source.meaning(), source.evidence(), source.nextStep(), 7, -1, 1, source.detailNotes()));
        reject(new RecordInsight(source.headline(), source.meaning(), source.evidence(), source.nextStep(), 7, 1, 8, source.detailNotes()));
    }

    @Test void evidenceAndDetailBoundsRejectMissingDuplicatedOrOversizedPayloads() {
        var source = insight();
        for (List<String> facts : List.of(List.<String>of(), List.of("중복", "중복"), List.of("첫째", "둘째", "셋째"), List.of("가".repeat(181))))
            reject(new RecordInsight(source.headline(), source.meaning(), facts, source.nextStep(), 7, 1, 1, source.detailNotes()));
        reject(new RecordInsight("가".repeat(121), source.meaning(), source.evidence(), source.nextStep(), 7, 1, 1, source.detailNotes()));
        reject(new RecordInsight(source.headline(), "가".repeat(181), source.evidence(), source.nextStep(), 7, 1, 1, source.detailNotes()));
        reject(new RecordInsight(source.headline(), source.meaning(), source.evidence(), "가".repeat(161), 7, 1, 1, source.detailNotes()));
        reject(new RecordInsight(source.headline(), source.meaning(), source.evidence(), source.nextStep(), 7, 1, 1, List.of("하나", "둘", "셋", "넷", "다섯")));
        reject(new RecordInsight(source.headline(), source.meaning(), source.evidence(), source.nextStep(), 7, 1, 1, List.of("가".repeat(181))));
    }

    @Test void insightCannotCarryAlternativeModelSuppliedNutritionPointsOrActions() {
        assertThat(new ChatPresentationResponse(1, List.of(new Block("RECORD_INSIGHT", "기록 분석", START.toString(), END.toString(),
                new Nutrition(999d, null, null, null), null, List.of(), List.of(), List.of(), List.of(), insight()))).isValid()).isFalse();
        assertThat(new ChatPresentationResponse(1, List.of(new Block("RECORD_INSIGHT", "기록 분석", START.toString(), END.toString(),
                null, null, List.of(new EnergyPoint(START.toString(), 1d, null, null, null, null, true, false)), List.of(), List.of(), List.of(), insight()))).isValid()).isFalse();
        assertThat(new ChatPresentationResponse(1, List.of(new Block("NUTRIENT_PROGRESS", "섭취 기록", START.toString(), START.toString(),
                new Nutrition(0d, null, null, null), null, List.of(), List.of(), List.of(), List.of(), insight()))).isValid()).isFalse();
        assertThat(new ChatPresentationResponse(1, List.of(block(null))).isValid()).isFalse();
    }

    private static void reject(RecordInsight insight) {
        var presentation = new ChatPresentationResponse(1, List.of(block(insight)));
        assertThat(presentation.isValid()).isFalse(); assertThat(ChatPresentationCodec.encode(presentation)).isNull();
    }
    private static Block block(RecordInsight insight) {
        return new Block("RECORD_INSIGHT", "기록 분석", START.toString(), END.toString(), null, null,
                List.of(), List.of(), List.of(), List.of(), insight);
    }
    private static RecordInsight insight() {
        return new RecordInsight("기록한 선택부터 살펴볼게요.", "확인된 내용을 다음 식사와 운동에 참고해 보세요.",
                List.of("합성 식사와 운동 기록에서 확인한 내용이에요."), "다음 식사는 이전에 먹었던 음식 구성을 살펴보세요.",
                7, 1, 1, List.of("기록된 값만 비교했어요.", "미기록은 결식이나 운동 여부를 뜻하지 않아요."));
    }
    private static RecordAnalysisToolResult data() {
        List<Day> days = new ArrayList<>();
        days.add(new Day(START, 1, 1, 500L, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, 30L, 100L));
        days.addAll(IntStream.range(1, 7).mapToObj(n -> new Day(START.plusDays(n), 0, 0, null, null, null, null, null, null)).toList());
        return new RecordAnalysisToolResult(START, END, 7, null, days, new Totals(1, 1, 500L, BigDecimal.ONE,
                BigDecimal.ONE, BigDecimal.ONE, 30L, 100L, 1, 1));
    }
}
