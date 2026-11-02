package com.example.myserver;

import com.example.myserver.domain.chat.ChatConversation;
import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.domain.workout.WorkoutPlan;
import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.dto.workout.WorkoutPlanCompleteRequest;
import com.example.myserver.dto.workout.WorkoutPlanCreateRequest;
import com.example.myserver.repository.*;
import com.example.myserver.service.AiChatPersistenceService;
import com.example.myserver.service.ChatPresentationCodec;
import com.example.myserver.service.ExerciseRecordService;
import com.example.myserver.service.WorkoutPlanService;
import com.example.myserver.support.FixedMissionClockConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import static com.example.myserver.support.FixedMissionClockConfiguration.TODAY;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Actual authenticated HTTP/persistence/MET/rewards, isolated H2, no provider or user database. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:workout-plan-http;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.google-auth.enabled=false"
})
@AutoConfigureMockMvc
@Import(FixedMissionClockConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkoutPlanHttpIntegrationTest {
    private static final AtomicLong MASTER_IDS = new AtomicLong(9_880_000);
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired ExerciseMasterRepository masters;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired WeightRecordRepository weights;
    @Autowired WorkoutPlanRepository plans;
    @Autowired WorkoutPlanItemRepository items;
    @Autowired RewardEventRepository rewards;
    @Autowired ChatMessageRepository messages;
    @Autowired ChatConversationRepository conversations;
    @Autowired AiChatPersistenceService chats;
    @Autowired WorkoutPlanService service;
    @Autowired ExerciseRecordService records;
    @Autowired Clock clock;
    private Member member;
    private ExerciseMaster walking;
    private ExerciseMaster stretching;

    @BeforeEach void setup() {
        member = member();
        walking = master("걷기", "3.5", true);
        stretching = master("스트레칭", "2.3", true);
    }

    @Test void emptyGetIsReadOnlyAndAuthenticationAndOwnershipAreEnforced() throws Exception {
        mvc.perform(get(base()).param("date", TODAY.toString())).andExpect(status().isUnauthorized());
        var other = member();
        mvc.perform(get(base()).param("date", TODAY.toString()).with(asMember(other.getId())))
                .andExpect(status().isForbidden());
        mvc.perform(get(base()).param("date", TODAY.toString()).with(asMember(member.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.date").value(TODAY.toString()))
                .andExpect(jsonPath("$.plans").isEmpty());
        assertThat(plans.countByMemberIdAndDate(member.getId(), TODAY)).isZero();
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).isEmpty();
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.EXERCISE_RECORDED)).isZero();
    }

    @Test void creatingFromSavedRecommendationReplaysAndNeverRecordsAnUnperformedWorkout() throws Exception {
        Source source = source(member, TODAY, options(), "함께 걸어볼까요?");
        assertThat(plans.countByMemberIdAndDate(member.getId(), TODAY)).isZero();
        JsonNode first = create(source.messageId(), TODAY);
        assertThat(first.path("date").asText()).isEqualTo(TODAY.toString());
        var plan = first.path("plans").get(0);
        assertThat(plan.path("sourceMessageId").asLong()).isEqualTo(source.messageId());
        assertThat(plan.path("totalCount").asInt()).isEqualTo(2);
        assertThat(plan.path("completedCount").asInt()).isZero();
        assertThat(plan.path("totalMinutes").asInt()).isEqualTo(30);
        assertThat(plan.path("items").get(0).path("name").asText()).isEqualTo(walking.getName());
        assertThat(plan.path("items").get(0).path("exerciseMasterId").asLong()).isEqualTo(walking.getId());
        assertThat(plan.path("items").get(0).path("exerciseRecordId").isNull()).isTrue();
        assertThat(plan.path("items").get(0).path("caloriesBurned").isNull()).isTrue();
        assertThat(plan.path("items").get(0).path("completedAt").isNull()).isTrue();
        assertThat(create(source.messageId(), TODAY)).isEqualTo(first);
        assertThat(read(TODAY)).isEqualTo(first);
        assertThat(plans.countByMemberIdAndDate(member.getId(), TODAY)).isOne();
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).isEmpty();
    }

    @Test void previouslyStoredWalkingAndCyclingCardsAndPlansAreNotRefilteredByTheGenerationRolePolicy() throws Exception {
        ExerciseMaster cycling = master("자전거", "7.0", true);
        var oldOptions = List.of(new ChatPresentationResponse.WorkoutOption(walking.getId(), walking.getName(), 20, "기존 걷기 추천"),
                new ChatPresentationResponse.WorkoutOption(cycling.getId(), cycling.getName(), 15, "기존 자전거 추천"),
                new ChatPresentationResponse.WorkoutOption(stretching.getId(), stretching.getName(), 5, "기존 스트레칭 추천"));
        Source old = source(member, TODAY, oldOptions, "이전 버전 추천");
        var created = create(old.messageId(), TODAY);
        assertThat(created.path("plans").get(0).path("items"))
                .extracting(item -> item.path("exerciseMasterId").asLong())
                .containsExactly(walking.getId(), cycling.getId(), stretching.getId());
        assertThat(created.path("plans").get(0).path("totalMinutes").asInt()).isEqualTo(40);
        assertThat(create(old.messageId(), TODAY)).isEqualTo(created);
        assertThat(read(TODAY)).isEqualTo(created);
        var stored = com.example.myserver.service.ChatPresentationCodec.decode(messages.findById(old.messageId()).orElseThrow().getPresentationJson());
        assertThat(stored.blocks().get(0).workouts()).isEqualTo(oldOptions);
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).isEmpty();
    }

    @Test void checkingWritesThePlannedDurationWithServerCaloriesExactlyOnceAndNormalRecordRewards() throws Exception {
        weight(member);
        var created = create(source(member, TODAY, options(), "합성 추천").messageId(), TODAY);
        var plan = created.path("plans").get(0);
        long planId = plan.path("id").asLong(), itemId = plan.path("items").get(0).path("id").asLong();
        var completed = complete(planId, itemId, TODAY);
        var savedItem = completed.path("plans").get(0).path("items").get(0);
        assertThat(savedItem.path("completed").asBoolean()).isTrue();
        assertThat(savedItem.path("caloriesBurned").asInt()).isEqualTo(86);
        assertThat(savedItem.path("completedAt").asText()).isEqualTo(clock.instant().toString());
        assertThat(completed.path("plans").get(0).path("completedCount").asInt()).isOne();
        assertThat(completed.path("plans").get(0).path("items").get(1).path("completed").asBoolean()).isFalse();
        assertThat(completed.path("recordFeedback").path("kind").asText()).isEqualTo("FIRST_DAILY");
        assertThat(completed.path("recordFeedback").path("firstEver").asBoolean()).isFalse();
        assertThat(completed.path("recordFeedback").path("currentStreak").asInt()).isOne();
        var replay = complete(planId, itemId, TODAY);
        assertThat(replay.has("recordFeedback")).isFalse();
        assertThat(replay).isEqualTo(withoutFeedback(completed));
        assertThat(read(TODAY)).isEqualTo(withoutFeedback(completed));
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).singleElement().satisfies(record -> {
            assertThat(record.getId()).isEqualTo(savedItem.path("exerciseRecordId").asLong());
            assertThat(record.getExerciseMasterId()).isEqualTo(walking.getId());
            assertThat(record.getDuration()).isEqualTo(20);
            assertThat(record.getCaloriesBurned()).isEqualTo(86);
            assertThat(record.getMetSnapshot()).isEqualByComparingTo("3.5");
            assertThat(record.getBodyWeightUsed()).isEqualByComparingTo("70");
        });
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.EXERCISE_RECORDED)).isOne();
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isZero();
    }

    @Test void missingWeightRollsBackTheRecordAndCompletionAndCanBeRetriedAfterWeightIsAdded() throws Exception {
        var plan = create(source(member, TODAY, options(), "합성 추천").messageId(), TODAY).path("plans").get(0);
        long planId = plan.path("id").asLong(), itemId = plan.path("items").get(0).path("id").asLong();
        mvc.perform(post(base() + "/" + planId + "/items/" + itemId + "/complete")
                        .with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("date", TODAY.toString()))))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("EXERCISE_WEIGHT_REQUIRED"));
        assertThat(items.findById(itemId).orElseThrow().isCompleted()).isFalse();
        assertThat(items.findById(itemId).orElseThrow().getExerciseRecordId()).isNull();
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).isEmpty();
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.EXERCISE_RECORDED)).isZero();
        weight(member);
        assertThat(complete(planId, itemId, TODAY).path("plans").get(0).path("completedCount").asInt()).isOne();
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).hasSize(1);
    }

    @Test void otherOwnersMessagesUserMessagesAndTextOnlyMessagesCannotBeUsedAsSources() throws Exception {
        var other = member();
        Source privateSource = source(other, TODAY, options(), "다른 계정의 추천");
        expectCreateStatus(privateSource.messageId(), TODAY, 404);
        Source text = source(member, TODAY, List.of(), "걷기 30분은 텍스트일 뿐입니다");
        expectCreateStatus(text.messageId(), TODAY, 400);
        expectCreateStatus(text.userMessageId(), TODAY, 400);
        expectCreateStatus(Long.MAX_VALUE, TODAY, 404);
        assertThat(plans.countByMemberIdAndDate(member.getId(), TODAY)).isZero();
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).isEmpty();
    }

    @Test void expiredRecommendationInvalidCatalogNameInactiveCatalogAndOversizedProposalAreRejected() throws Exception {
        expectCreateStatus(source(member, TODAY.minusDays(1), options(), "지난 추천").messageId(), TODAY, 409);
        expectCreateStatus(source(member, TODAY, List.of(new ChatPresentationResponse.WorkoutOption(
                walking.getId(), "이름을 임의로 바꿈", 20, "합성 이유")), "이름 불일치").messageId(), TODAY, 409);
        ExerciseMaster inactive = master("비활성 운동", "4", false);
        expectCreateStatus(source(member, TODAY, List.of(new ChatPresentationResponse.WorkoutOption(
                inactive.getId(), inactive.getName(), 20, "합성 이유")), "비활성 추천").messageId(), TODAY, 404);
        expectCreateStatus(source(member, TODAY, List.of(
                new ChatPresentationResponse.WorkoutOption(walking.getId(), walking.getName(), 180, "합성 이유"),
                new ChatPresentationResponse.WorkoutOption(stretching.getId(), stretching.getName(), 70, "합성 이유")),
                "250분 추천").messageId(), TODAY, 400);
        assertThat(plans.countByMemberIdAndDate(member.getId(), TODAY)).isZero();
    }

    @Test void inactiveRoomAndAnAssistantWithoutSuccessfulOriginCannotCreateAPlan() throws Exception {
        Source inactive = source(member, TODAY, options(), "비활성 방 추천");
        ChatConversation room = conversations.findById(inactive.roomId()).orElseThrow();
        room.deactivate(LocalDateTime.now(clock));
        conversations.saveAndFlush(room);
        expectCreateStatus(inactive.messageId(), TODAY, 400);

        long roomId = chats.createRoom(member.getId(), null).id();
        ChatConversation legacyRoom = conversations.findById(roomId).orElseThrow();
        ChatMessage legacyUser = messages.saveAndFlush(ChatMessage.user(legacyRoom, "미완료 질문", LocalDateTime.now(clock)));
        var snapshot = new ChatPresentationResponse(1, List.of(new ChatPresentationResponse.Block(
                "WORKOUT_OPTIONS", "추천 운동", TODAY.toString(), TODAY.toString(), null, null,
                List.of(), List.of(), List.of(), options())));
        ChatMessage unsupportedAssistant = messages.saveAndFlush(ChatMessage.assistant(legacyRoom, legacyUser,
                "상태 없는 이전 메시지", LocalDateTime.now(clock), ChatPresentationCodec.encode(snapshot)));
        expectCreateStatus(unsupportedAssistant.getId(), TODAY, 400);
        assertThat(plans.countByMemberIdAndDate(member.getId(), TODAY)).isZero();
    }

    @Test void dailyCapacityRejectsAnotherPlanWhileAnExistingRequestStillReplays() throws Exception {
        Source original = source(member, TODAY, options(), "기존 추천");
        create(original.messageId(), TODAY);
        // Synthetic persisted plans exercise only the bounded collection guard; no provider is used.
        var capacityFixtures = new ArrayList<WorkoutPlan>();
        for (int i = 1; i < 100; i++) capacityFixtures.add(new WorkoutPlan(member, TODAY,
                Long.MAX_VALUE - i, "합성 한도 검사", clock.instant()));
        plans.saveAllAndFlush(capacityFixtures);
        var before = read(TODAY);
        assertThat(before.path("plans")).hasSize(100);
        assertThat(create(original.messageId(), TODAY)).isEqualTo(before);
        expectCreateStatus(source(member, TODAY, options(), "한도 이후 추천").messageId(), TODAY, 409);
        assertThat(plans.countByMemberIdAndDate(member.getId(), TODAY)).isEqualTo(100);
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).isEmpty();
    }

    @Test void dateFenceAndPlanItemOwnershipRejectStaleOrWrongRequestsWithoutRecording() throws Exception {
        Source source = source(member, TODAY, options(), "합성 추천");
        expectCreateStatus(source.messageId(), TODAY.minusDays(1), 409);
        expectCreateStatus(source.messageId(), TODAY.plusDays(1), 409);
        var a = create(source.messageId(), TODAY).path("plans").get(0);
        create(source(member, TODAY, options(), "다른 추천").messageId(), TODAY);
        var second = read(TODAY).path("plans").get(1);
        long aId = a.path("id").asLong(), aItem = a.path("items").get(0).path("id").asLong();
        expectCompleteStatus(aId, aItem, TODAY.minusDays(1), member.getId(), 409);
        expectCompleteStatus(aId, second.path("items").get(0).path("id").asLong(), TODAY, member.getId(), 404);
        var other = member();
        expectCompleteStatus(aId, aItem, TODAY, other.getId(), 403);
        mvc.perform(post("/api/members/" + other.getId() + "/workout-plans/" + aId + "/items/" + aItem + "/complete")
                        .with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("date", TODAY.toString()))))
                .andExpect(status().isNotFound());
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).isEmpty();
    }

    @Test void severalConfirmedAnswersAppearInOneCollectionAndClientWorkoutFieldsCannotInjectAnActivity() throws Exception {
        Source first = source(member, TODAY, options(), "첫 추천");
        mvc.perform(post(base()).with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("sourceMessageId", first.messageId(), "date", TODAY.toString(),
                                "items", List.of(Map.of("exerciseMasterId", 999999, "name", "주입 운동", "durationMinutes", 1440,
                                        "caloriesBurned", 999999))))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.plans[0].items[0].name").value(walking.getName()))
                .andExpect(jsonPath("$.plans[0].items[0].durationMinutes").value(20));
        Source second = source(member, TODAY, List.of(options().get(1)), "다음 추천");
        var collection = create(second.messageId(), TODAY);
        assertThat(collection.path("plans")).hasSize(2);
        assertThat(collection.path("plans").get(1).path("sourceMessageId").asLong()).isEqualTo(second.messageId());
        assertThat(read(TODAY)).isEqualTo(collection);
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).isEmpty();
    }

    @Test void deletingChatDoesNotDeleteThePlanAndDeletingRecordDoesNotResurrectCompletedItem() throws Exception {
        weight(member);
        Source source = source(member, TODAY, options(), "삭제할 채팅의 추천");
        var original = create(source.messageId(), TODAY);
        chats.deleteRoom(member.getId(), source.roomId());
        assertThat(messages.findById(source.messageId())).isEmpty();
        assertThat(read(TODAY)).isEqualTo(original);
        assertThat(create(source.messageId(), TODAY)).isEqualTo(original);
        var plan = original.path("plans").get(0);
        long planId = plan.path("id").asLong(), itemId = plan.path("items").get(0).path("id").asLong();
        var completed = complete(planId, itemId, TODAY);
        long recordId = completed.path("plans").get(0).path("items").get(0).path("exerciseRecordId").asLong();
        records.delete(member.getId(), recordId);
        assertThat(exercises.findById(recordId)).isEmpty();
        assertThat(complete(planId, itemId, TODAY)).isEqualTo(withoutFeedback(completed));
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).isEmpty();
        assertThat(items.findById(itemId).orElseThrow().isCompleted()).isTrue();
    }

    @Test void concurrentCreationAndCompletionAreSerializedAndProduceOnePlanAndOneRecord() throws Exception {
        weight(member);
        long sourceId = source(member, TODAY, options(), "동시 요청 합성 추천").messageId();
        var created = parallel(() -> service.create(member.getId(), new WorkoutPlanCreateRequest(sourceId, TODAY)));
        assertThat(created.get(0)).isEqualTo(created.get(1));
        assertThat(plans.countByMemberIdAndDate(member.getId(), TODAY)).isOne();
        var plan = created.get(0).plans().get(0);
        long itemId = plan.items().get(0).id();
        var completed = parallel(() -> service.complete(member.getId(), plan.id(), itemId, new WorkoutPlanCompleteRequest(TODAY)));
        assertThat(completed.get(0).plans()).isEqualTo(completed.get(1).plans());
        assertThat(completed.stream().filter(response -> response.recordFeedback() != null)).hasSize(1);
        assertThat(completed.stream().filter(response -> response.recordFeedback() != null)
                .findFirst().orElseThrow().recordFeedback().kind().name()).isEqualTo("FIRST_DAILY");
        assertThat(completed.get(0).plans().get(0).completedCount()).isOne();
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).hasSize(1);
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.EXERCISE_RECORDED)).isOne();
    }

    @Test void malformedInputAndRequiredDateAreRejectedBeforeAnyWrite() throws Exception {
        mvc.perform(get(base()).with(asMember(member.getId()))).andExpect(status().isBadRequest());
        for (String body : List.of("{}", "{\"sourceMessageId\":-1,\"date\":\"2026-10-09\"}",
                "{\"sourceMessageId\":1,\"date\":\"not-a-date\"}")) {
            mvc.perform(post(base()).with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(plans.countByMemberIdAndDate(member.getId(), TODAY)).isZero();
    }

    private List<ChatPresentationResponse.WorkoutOption> options() {
        return List.of(new ChatPresentationResponse.WorkoutOption(walking.getId(), walking.getName(), 20, "편안한 속도로 시작해요"),
                new ChatPresentationResponse.WorkoutOption(stretching.getId(), stretching.getName(), 10, "활동 후 가볍게 풀어주세요"));
    }

    private Source source(Member owner, LocalDate date, List<ChatPresentationResponse.WorkoutOption> workouts, String text) {
        long roomId = chats.createRoom(owner.getId(), null).id();
        var pending = chats.prepareSend(owner.getId(), roomId, "오늘 운동 추천", UUID.randomUUID().toString());
        ChatPresentationResponse visual = workouts.isEmpty() ? null : new ChatPresentationResponse(1, List.of(
                new ChatPresentationResponse.Block("WORKOUT_OPTIONS", "추천 운동", date.toString(), date.toString(),
                        null, null, List.of(), List.of(), List.of(), workouts)));
        var completed = chats.completeAttempt(owner.getId(), roomId, pending.userMessage().id(), pending.attemptToken(), text, visual);
        return new Source(roomId, pending.userMessage().id(), completed.response().assistantMessage().id());
    }

    private Member member() {
        return members.saveAndFlush(new Member("workout-plan-" + UUID.randomUUID() + "@example.invalid", "fixture-unused", "합성 운동 회원"));
    }

    private ExerciseMaster master(String name, String met, boolean active) {
        return masters.saveAndFlush(new ExerciseMaster(MASTER_IDS.incrementAndGet(), name,
                name.replaceAll("\\s+", ""), ExerciseCategory.CARDIO, new BigDecimal(met), ExerciseInputType.DURATION, active));
    }

    private void weight(Member owner) { weights.saveAndFlush(new WeightRecord(owner, TODAY.minusDays(2), new BigDecimal("70"))); }
    private String base() { return "/api/members/" + member.getId() + "/workout-plans"; }

    private JsonNode create(long sourceId, LocalDate date) throws Exception {
        return body(mvc.perform(post(base()).with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("sourceMessageId", sourceId, "date", date.toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode complete(long planId, long itemId, LocalDate date) throws Exception {
        return body(mvc.perform(post(base() + "/" + planId + "/items/" + itemId + "/complete")
                .with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("date", date.toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode read(LocalDate date) throws Exception {
        return body(mvc.perform(get(base()).param("date", date.toString()).with(asMember(member.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void expectCreateStatus(long sourceId, LocalDate date, int statusCode) throws Exception {
        mvc.perform(post(base()).with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("sourceMessageId", sourceId, "date", date.toString()))))
                .andExpect(status().is(statusCode));
    }

    private void expectCompleteStatus(long planId, long itemId, LocalDate date, long callerId, int statusCode) throws Exception {
        mvc.perform(post(base() + "/" + planId + "/items/" + itemId + "/complete")
                .with(asMember(callerId)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("date", date.toString()))))
                .andExpect(status().is(statusCode));
    }

    private JsonNode body(String encoded) throws Exception { return json.readTree(encoded); }

    private JsonNode withoutFeedback(JsonNode response) {
        com.fasterxml.jackson.databind.node.ObjectNode copy = response.deepCopy();
        copy.remove("recordFeedback");
        return copy;
    }

    private static <T> List<T> parallel(Supplier<T> operation) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<T>>();
            for (int i = 0; i < 2; i++) futures.add(executor.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("isolated workout concurrency timeout");
                return operation.get();
            }));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var result = new ArrayList<T>();
            for (var future : futures) result.add(future.get(20, TimeUnit.SECONDS));
            return result;
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    private record Source(long roomId, long userMessageId, long messageId) {}
}
