package com.daniel.health.morrow.remote;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.data.ChatPresentation;
import com.daniel.health.morrow.ui.ChatPresentationView;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Explicitly opted-in, live-provider screenshot fixture. This test is NOT a mock-provider test.
 * Run only against a disposable H2 server on port 18090, never a real member or normal app.
 * The caller must dispose of that database afterward: the public API has no account deletion.
 * Credentials live only in this test's memory; no persisted app session is read or replaced.
 */
@RunWith(AndroidJUnit4.class)
public final class SyntheticMonthlyAnalysisCaptureTest {
    private static final String BASE = "http://10.0.2.2:18090/";
    private static final String REPORT = "synthetic-monthly-analysis-report.json";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final JsonObject report = new JsonObject();
    private final Map<String, Set<Long>> created = new LinkedHashMap<>();
    private Context context;
    private OkHttpClient client;
    private SessionSnapshot session;
    private MemoryStore memory;
    private Field singleton;
    private HealthGateway previousGateway;
    private ActivityScenario<LiveActivity> scenario;
    private PreferenceSnapshot preferences;
    private long roomId;
    private LocalDate start, end;
    private JsonObject reply;
    private int lastStatus;

    @Test public void syntheticMonthRendersActualSavedAnalysisAndCapturesBothStates() throws Exception {
        assumeTrue("Opt-in only: this fixture calls the configured real AI provider",
                "true".equals(InstrumentationRegistry.getArguments().getString("syntheticMonthlyAnalysis")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Never run this fixture in the normal app", "com.daniel.health.morrow.e2e", context.getPackageName());
        assertTrue("Only debuggable isolated builds are supported", BuildConfig.DEBUG);
        assertEquals("Only the disposable local server is permitted", BASE, BuildConfig.API_BASE_URL);
        assertFalse("No Google Maps calls belong in this capture", BuildConfig.MAPS_CONFIGURED);
        assertFalse("No Google authentication belongs in this capture", BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        String requestedEnd = InstrumentationRegistry.getArguments().getString("endDate");
        LocalDate seoulToday = LocalDate.now(ZoneId.of("Asia/Seoul"));
        end = requestedEnd == null ? seoulToday : LocalDate.parse(requestedEnd);
        assertEquals("The fixture date must equal the actual Seoul day; never seed future records", seoulToday, end);
        start = end.withDayOfMonth(1);
        assumeTrue("Weight-change capture needs multiple real measurement dates in this month",
                ChronoUnit.DAYS.between(start, end) >= 2);
        client = Transport.client(false).readTimeout(180, TimeUnit.SECONDS)
                .callTimeout(210, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build();
        preferences = new PreferenceSnapshot(context);
        report.addProperty("syntheticOnly", true);
        report.addProperty("normalPackageNeverAccessed", true);
        report.addProperty("realProviderRequested", true);
        report.addProperty("providerOutcomeRequiresServerAudit", true);
        report.addProperty("startDate", start.toString());
        report.addProperty("endDate", end.toString());
        report.addProperty("isolatedDatabaseDisposalRequired", true);
        created.put("foods", new LinkedHashSet<>());
        created.put("exercises", new LinkedHashSet<>());
        created.put("weights", new LinkedHashSet<>());
        boolean passed = false;
        try {
            phase("CREATE_SYNTHETIC_ACCOUNT");
            JsonObject signup = new JsonObject();
            signup.addProperty("email", "monthly-capture-" + UUID.randomUUID() + "@example.invalid");
            signup.addProperty("password", "Fixture-" + UUID.randomUUID());
            signup.addProperty("name", "가상 월간 분석");
            session = SessionSnapshot.validate(request("POST", "api/auth/signup", signup, false, false).getAsJsonObject(), null);
            report.addProperty("syntheticMemberId", session.memberId);
            assertFalse("A brand-new fixture must not have profile or existing goals", session.member.get("profileCompleted").getAsBoolean());
            assertEquals(0, records("foods", start.minusDays(31), end).size());
            assertEquals(0, records("exercises", start.minusDays(31), end).size());
            assertEquals(0, records("weights", start.minusDays(31), end).size());

            // Empty initial context produces only BASIC policy missions, without an AI selector.
            // Persist these before profile/records so LiveActivity does not auto-generate missions.
            phase("PREPARE_BASIC_MISSIONS_WITH_EMPTY_CONTEXT");
            JsonObject missions = scoped("POST", "daily-missions/today/collection", new JsonObject());
            assertEquals("ACTIVE", string(missions, "status"));
            assertEquals("Only a policy-only initial collection is permitted", "POLICY", string(missions, "generationSource"));
            assertEquals("Empty incomplete profile must not invoke a personalized selector", 0,
                    missions.get("personalCount").getAsInt());
            for (JsonElement item : missions.getAsJsonArray("items"))
                assertEquals("Only policy BASIC missions may precede fixture seeding", "BASIC", string(item.getAsJsonObject(), "kind"));
            report.addProperty("basicMissionsPreparedBeforeHealthData", true);

            phase("SEED_SYNTHETIC_MONTH_AND_COMPARISON_PERIOD");
            JsonObject profile = new JsonObject();
            profile.addProperty("name", "가상 월간 분석"); profile.addProperty("gender", "FEMALE");
            profile.addProperty("age", 31); profile.addProperty("height", 167);
            profile.addProperty("currentWeight", 71.2); profile.addProperty("goalWeight", 67);
            profile.addProperty("dailyCalorieGoal", 1900); profile.addProperty("activityLevel", "LIGHT");
            profile.addProperty("automaticGoals", false); profile.addProperty("professionalGuidanceRequired", false);
            session = session.withMember(scoped("PATCH", "profile", profile));
            assertTrue(session.member.get("profileCompleted").getAsBoolean());
            int days = (int) ChronoUnit.DAYS.between(start, end) + 1;
            seedPeriod(start.minusDays(days), start.minusDays(1), false);
            seedPeriod(start, end, true);
            LocalDate comparisonStart = start.minusDays(days);
            JsonArray foods = records("foods", start, end), exercise = records("exercises", start, end);
            JsonArray weights = records("weights", comparisonStart, end);
            for (JsonElement row : weights) created.get("weights").add(id(row.getAsJsonObject()));
            JsonArray monthlyWeights = between(weights, start, end);
            report.addProperty("foodRecordsInMonth", foods.size());
            report.addProperty("exerciseRecordsInMonth", exercise.size());
            report.addProperty("weightRecordsAcrossFixture", weights.size());
            report.addProperty("weightRecordsInMonth", monthlyWeights.size());
            report.add("independentlyCalculatedWeightChange", weightChange(monthlyWeights));
            report.addProperty("comparisonStartDate", comparisonStart.toString());
            report.addProperty("comparisonEndDate", start.minusDays(1).toString());
            report.addProperty("foodRecordedDays", days);
            report.addProperty("exerciseRecordedDays", recordedDays(exercise));
            report.addProperty("allFixtureDatesAtOrBeforeToday", true);
            report.add("foodTotalsInMonth", totals(foods, "calories", "carbohydrate", "protein", "fat"));
            report.add("exerciseTotalsInMonth", totals(exercise, "duration", "caloriesBurned"));
            assertEquals(days * 3, foods.size());

            phase("REQUEST_REAL_MONTHLY_ANALYSIS");
            JsonObject room = new JsonObject(); room.addProperty("title", "가상 기록 월간 분석");
            roomId = id(scoped("POST", "chat/rooms", room)); report.addProperty("roomId", roomId);
            String roomPath = "chat/rooms/" + roomId + "/messages";
            JsonObject choicesReply = sendAndAwait(roomPath, "식사와 운동 기록을 분석해줘.");
            JsonObject month = monthOption(object(choicesReply, "assistantMessage"));
            assertEquals(start.toString(), string(month, "startDate"));
            assertEquals(end.toString(), string(month, "endDate"));
            reply = sendAndAwait(roomPath, string(month, "prompt"));
            JsonObject answer = object(reply, "assistantMessage");
            report.addProperty("monthlyUserMessageId", id(object(reply, "userMessage")));
            report.addProperty("assistantMessageId", id(answer));
            // Only imaginary fixture information is exported. No member/authentication DTOs.
            report.addProperty("actualStoredAnswer", string(answer, "content"));
            report.add("actualStoredPresentation", object(answer, "presentation").deepCopy());
            verifyPresentation(answer, foods, exercise, monthlyWeights, days);
            JsonObject beforeUi = scoped("GET", roomPath + "?size=20", null);
            assertStoredAnswer(beforeUi, answer);

            phase("RENDER_ACTUAL_SAVED_REPLY_IN_APP");
            installMemoryGateway();
            scenario = ActivityScenario.launch(LiveActivity.class);
            awaitUi(false, 0);
            scenario.onActivity(activity -> {
                View coach = activity.findViewById(android.R.id.content).findViewWithTag("nav-coach");
                assertNotNull(coach); coach.performClick();
                new ViewModelProvider(activity).get(LiveState.class).openChat(roomId, "가상 기록 월간 분석");
            });
            awaitUi(true, id(answer));
            captureUi(answer, false, "synthetic-monthly-analysis-collapsed");
            captureUi(answer, true, "synthetic-monthly-analysis-expanded");
            captureUi(answer, true, "synthetic-monthly-analysis-protein", 2,
                    sum(onDate(foods, end), "protein"));
            assertEquals("Rendering must not regenerate or mutate saved replies", beforeUi,
                    scoped("GET", roomPath + "?size=20", null));
            report.addProperty("savedReplyUnchangedAfterUi", true);
            report.addProperty("recordInsightAndGraphVerified", true);
            report.addProperty("actualActivityRenderingCaptured", true);
            passed = true;
        } finally {
            boolean cleanupCompleted = false;
            try {
                try {
                    if (scenario != null) { scenario.close(); scenario = null; }
                } finally {
                    restoreMemoryGateway();
                    cleanupSyntheticHealthAndChat();
                }
                cleanupCompleted = true;
            } finally {
                boolean restored = false;
                try {
                    preferences.restore();
                    restored = preferences.matches();
                } finally {
                    boolean verified = passed && cleanupCompleted && restored
                            && report.has("cleanupFailures") && report.getAsJsonArray("cleanupFailures").isEmpty();
                    report.addProperty("isolatedPreferencesRestored", restored);
                    report.addProperty("verificationPassed", verified);
                    report.addProperty("phase", verified ? "COMPLETE" : "STOPPED_WITH_FAILURE");
                    try { writeReport(); } finally { client.connectionPool().evictAll(); }
                }
            }
        }
        assertTrue("Fixture cleanup/settings restoration must complete", report.get("verificationPassed").getAsBoolean());
    }

    private void seedPeriod(LocalDate first, LocalDate last, boolean current) {
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            int index = (int) ChronoUnit.DAYS.between(first, day);
            boolean improved = current && index >= 10;
            createFood(day, "BREAKFAST", improved ? "오트밀과 삶은 달걀" : "식빵과 딸기잼",
                    improved ? 300 : 200, improved ? 450 : 380,
                    improved ? 49 : 66, improved ? 25 : 10, improved ? 17 : 8);
            String[] lunches = {"닭가슴살 현미 비빔밥", "연어 덮밥", "두부 채소 정식", "소고기 채소 볶음밥"};
            createFood(day, "LUNCH", improved ? lunches[index % lunches.length] : "김치볶음밥",
                    450, improved ? 620 + index % 3 * 20 : 680,
                    improved ? 76 : 101, improved ? 34 : 18, improved ? 20 : 23);
            boolean lateMeal = current && index % 7 == 5;
            createFood(day, "DINNER", lateMeal ? "치킨과 감자튀김" : improved ? "구운 생선과 잡곡밥" : "라면과 김밥",
                    lateMeal ? 510 : 480, lateMeal ? 930 : improved ? 650 : 870,
                    lateMeal ? 78 : improved ? 72 : 126, lateMeal ? 37 : improved ? 33 : 22,
                    lateMeal ? 51 : improved ? 25 : 31);
            int weekly = index % 7;
            if (current ? weekly <= 4 : weekly == 0 || weekly == 3) {
                String name = weekly == 1 || weekly == 4 ? "전신 근력 운동" : weekly == 3 ? "실내 자전거" : "빠르게 걷기";
                int duration = name.equals("전신 근력 운동") ? 25 : name.equals("실내 자전거") ? 35 : 30;
                int burned = name.equals("전신 근력 운동") ? 145 : name.equals("실내 자전거") ? 225 : 132;
                JsonObject body = new JsonObject(); body.addProperty("date", day.toString());
                body.addProperty("exerciseName", name); body.addProperty("duration", duration);
                body.addProperty("caloriesBurned", burned); remember("exercises", scoped("POST", "exercises", body));
            }
            // Every other day and both boundaries: an intentionally sparse but gradual weight series.
            if (index % 2 == 0 || day.equals(last)) {
                double weight = current ? 72.4 - 1.2 * index / Math.max(1, ChronoUnit.DAYS.between(first, last))
                        : 72.9 - .4 * index / Math.max(1, ChronoUnit.DAYS.between(first, last));
                JsonObject body = new JsonObject(); body.addProperty("date", day.toString());
                body.addProperty("weight", BigDecimal.valueOf(weight).setScale(1, java.math.RoundingMode.HALF_UP));
                remember("weights", scoped("POST", "weights", body));
            }
        }
    }

    private void createFood(LocalDate date, String meal, String name, int amount, int kcal, int carbs, int protein, int fat) {
        JsonObject body = new JsonObject(); body.addProperty("date", date.toString()); body.addProperty("mealType", meal);
        body.addProperty("foodName", name); body.addProperty("amount", amount); body.addProperty("calories", kcal);
        body.addProperty("carbohydrate", carbs); body.addProperty("protein", protein); body.addProperty("fat", fat);
        remember("foods", scoped("POST", "foods", body));
    }
    private void remember(String resource, JsonObject row) { created.get(resource).add(id(row)); }

    private void verifyPresentation(JsonObject answer, JsonArray foods, JsonArray exercise,
            JsonArray monthlyWeights, int days) {
        JsonObject presentation = object(answer, "presentation");
        ChatPresentation parsed = ChatPresentation.parse(presentation);
        assertTrue("Actual server response needs the concise record insight", parsed.hasRecordInsight());
        JsonObject insight = null, graph = null;
        for (JsonElement item : presentation.getAsJsonArray("blocks")) {
            JsonObject block = item.getAsJsonObject();
            assertEquals(start.toString(), string(block, "startDate"));
            assertEquals(end.toString(), string(block, "endDate"));
            if ("RECORD_INSIGHT".equals(string(block, "type"))) insight = object(block, "insight");
            if ("ENERGY_TREND".equals(string(block, "type"))) graph = block;
        }
        assertNotNull("Missing actual insight", insight); assertNotNull("Missing actual graph", graph);
        assertTrue(string(insight, "headline").length() >= 4);
        assertTrue(string(insight, "meaning").length() >= 10);
        assertTrue(string(insight, "nextStep").length() >= 5);
        assertEquals(days, insight.get("totalDays").getAsInt());
        assertEquals(days, insight.get("foodRecordedDays").getAsInt());
        assertEquals(recordedDays(exercise), insight.get("exerciseRecordedDays").getAsInt());
        assertTrue(insight.getAsJsonArray("evidence").size() >= 1 && insight.getAsJsonArray("evidence").size() <= 2);
        assertTrue(insight.getAsJsonArray("detailNotes").size() <= 4);
        verifyConcreteWeightConnection(insight, monthlyWeights);
        JsonArray points = graph.getAsJsonArray("points"); assertEquals(days, points.size());
        for (int index = 0; index < days; index++) {
            LocalDate date = start.plusDays(index); JsonObject point = points.get(index).getAsJsonObject();
            assertEquals(date.toString(), string(point, "date"));
            JsonArray foodDay = onDate(foods, date), exerciseDay = onDate(exercise, date);
            assertTrue(point.get("foodRecorded").getAsBoolean());
            assertEquals(!exerciseDay.isEmpty(), point.get("exerciseRecorded").getAsBoolean());
            equalNumber(sum(foodDay, "calories"), point.get("consumedCalories"));
            equalNumber(sum(exerciseDay, "caloriesBurned"), point.get("burnedCalories"));
            for (String macro : List.of("carbohydrate", "protein", "fat")) equalNumber(sum(foodDay, macro), point.get(macro));
        }
        report.addProperty("graphPointCount", points.size());
        report.addProperty("dailyGraphAmountsMatchIndependentRecords", true);
        report.addProperty("recordCoverageMatchesIndependentRecords", true);
    }

    /** Compare displayed evidence with independently fetched fixture records, not a canned reply. */
    private void verifyConcreteWeightConnection(JsonObject insight, JsonArray monthlyWeights) {
        String prose = string(insight, "headline") + " " + string(insight, "meaning") + " " + string(insight, "nextStep");
        String headline = string(insight, "headline");
        assertTrue("The compact headline must describe weight relative to the stored goal",
                headline.contains("체중") && headline.contains("목표"));
        assertFalse("Meal/exercise interpretation belongs in meaning, not a vague combined headline",
                has(headline, "식사|섭취|단백질|탄수|지방|운동|걷|근력|자전거"));
        assertFalse("The actual answer must not use abstract progress wording",
                Pattern.compile("흐름|리듬|살아났|선순환|흔들지\\s*않는\\s*방향|잘\\s*맞아요").matcher(prose).find());
        assertTrue("The actual interpretation must discuss the observed weight", has(prose, "체중|몸무게"));
        assertTrue("The actual interpretation must relate observations to the stored goal", has(prose, "목표|감량|증량|유지"));
        assertTrue("The actual interpretation must consider the observed meals", has(prose, "식사|섭취|단백질|탄수|지방|달걀|두부|생선|현미|잡곡"));
        assertTrue("The actual interpretation must consider the observed exercise", has(prose, "운동|걷|근력|자전거"));
        assertFalse("Missing exercise entries must not be described as known inactivity",
                has(prose, "운동(?:이)?\\s*없는\\s*날|운동하지\\s*않은\\s*날"));
        assertFalse("A recorded association must not be presented as proven weight-loss causation",
                has(prose, "(?:식사|섭취|운동).{0,30}(?:덕분에|때문에|효과로).{0,30}(?:체중|감량|빠졌|줄었)"
                        + "|체중.{0,20}(?:줄|감소|빠졌).{0,25}(?:이유|원인)은.{0,20}(?:섭취|운동|식사)"));
        String action = string(insight, "nextStep");
        assertTrue("One next action should remain concise", action.length() <= 90);
        boolean mealAction = has(action, "식사|점심|저녁|달걀|두부|생선|현미|잡곡|단백질");
        boolean exerciseAction = has(action, "걷|근력|자전거|운동|러닝");
        assertFalse("Do not turn the next step into both a meal and an exercise list", mealAction && exerciseAction);
        assertTrue("The next step must name a concrete food or movement choice",
                has(action, "걷|근력|자전거|달걀|두부|생선|현미|잡곡|단백질"));
        JsonObject independentlyComputed = weightChange(monthlyWeights);
        String weightEvidence = null, recordEvidence = null;
        for (JsonElement value : insight.getAsJsonArray("evidence")) {
            String text = value.getAsString();
            if (has(text, "체중|몸무게") && text.contains("kg")) weightEvidence = text;
            if (has(text, "식사|섭취|단백질") && has(text, "운동|걷|근력|자전거")) recordEvidence = text;
        }
        assertNotNull("The displayed facts must include the actual period weight change", weightEvidence);
        assertNotNull("The compact displayed facts must connect meals and exercise", recordEvidence);
        assertNumericFact(weightEvidence, independentlyComputed.get("firstWeight").getAsBigDecimal());
        assertNumericFact(weightEvidence, independentlyComputed.get("lastWeight").getAsBigDecimal());
        assertNumericFact(weightEvidence, independentlyComputed.get("change").getAsBigDecimal());
        assertNumericFact(weightEvidence, independentlyComputed.get("goalWeight").getAsBigDecimal());
        assertTrue("The weight evidence must identify the current stored goal", weightEvidence.contains("목표"));
        report.addProperty("abstractWordingAbsent", true);
        report.addProperty("weightGoalMealsAndExerciseConnected", true);
        report.addProperty("weightEvidenceMatchesIndependentRecords", true);
        report.addProperty("concreteNextStepVerified", true);
        report.addProperty("weightFocusedHeadlineVerified", true);
        report.addProperty("singleConciseActionVerified", true);
    }

    private JsonObject weightChange(JsonArray weights) {
        assertTrue("The fixture needs distinct actual weight dates", weights.size() >= 2);
        JsonObject first = null, last = null;
        Set<String> dates = new LinkedHashSet<>();
        for (JsonElement row : weights) {
            JsonObject value = row.getAsJsonObject(); LocalDate date = LocalDate.parse(string(value, "date"));
            assertFalse(date.isBefore(start)); assertFalse(date.isAfter(end));
            assertTrue("Weight dates must be unique", dates.add(date.toString()));
            assertTrue(value.get("weight").getAsBigDecimal().signum() > 0);
            if (first == null || date.isBefore(LocalDate.parse(string(first, "date")))) first = value;
            if (last == null || date.isAfter(LocalDate.parse(string(last, "date")))) last = value;
        }
        assertNotNull(first); assertNotNull(last);
        BigDecimal firstValue = first.get("weight").getAsBigDecimal(), lastValue = last.get("weight").getAsBigDecimal();
        BigDecimal goal = session.member.get("goalWeight").getAsBigDecimal();
        JsonObject result = new JsonObject();
        result.addProperty("firstDate", string(first, "date")); result.addProperty("firstWeight", firstValue);
        result.addProperty("lastDate", string(last, "date")); result.addProperty("lastWeight", lastValue);
        result.addProperty("recordedDays", dates.size()); result.addProperty("change", lastValue.subtract(firstValue));
        result.addProperty("goalWeight", goal);
        result.addProperty("distanceToGoalAtStart", firstValue.subtract(goal).abs());
        result.addProperty("distanceToGoalAtEnd", lastValue.subtract(goal).abs());
        return result;
    }

    private static boolean has(String text, String regex) { return Pattern.compile(regex).matcher(text).find(); }
    private static void assertNumericFact(String text, BigDecimal value) {
        String number = value.stripTrailingZeros().toPlainString();
        assertTrue("Displayed weight evidence must contain the independently calculated numeric fact",
                has(text, "(?<![\\d.])" + Pattern.quote(number) + "(?![\\d.])"));
    }

    private void installMemoryGateway() throws Exception {
        memory = new MemoryStore(); memory.replace(session);
        HealthGateway gateway = new HealthGateway(BASE, true, memory, runnable -> new Handler(Looper.getMainLooper()).post(runnable));
        singleton = HealthGateway.class.getDeclaredField("instance"); singleton.setAccessible(true);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { previousGateway = (HealthGateway) singleton.get(null); singleton.set(null, gateway); }
            catch (IllegalAccessException error) { throw new AssertionError("Cannot install isolated memory session"); }
        });
    }
    private void restoreMemoryGateway() {
        if (singleton == null) return;
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { singleton.set(null, previousGateway); }
            catch (IllegalAccessException error) { throw new AssertionError("Cannot restore original gateway"); }
        });
        if (memory != null) memory.clear();
        report.addProperty("memoryOnlySessionRemoved", true);
    }
    private void awaitUi(boolean room, long assistantId) {
        AtomicBoolean ready = new AtomicBoolean(); long until = SystemClock.uptimeMillis() + 30_000;
        while (!ready.get() && SystemClock.uptimeMillis() < until) {
            scenario.onActivity(activity -> {
                LiveState state = new ViewModelProvider(activity).get(LiveState.class);
                ready.set(room ? !state.chatLoading && state.chatError.isEmpty()
                        && activity.findViewById(android.R.id.content).findViewWithTag("chat-message-" + assistantId) != null
                        : !state.loading && !state.unauthorized && state.member != null);
            });
            if (!ready.get()) SystemClock.sleep(60);
        }
        assertTrue("Actual signed-in synthetic activity did not become ready", ready.get());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private void captureUi(JsonObject answer, boolean expanded, String fileName) {
        captureUi(answer, expanded, fileName, 0, null);
    }
    private void captureUi(JsonObject answer, boolean expanded, String fileName,
            int selectedNutrient, BigDecimal expectedSelectedAmount) {
        scenario.onActivity(activity -> {
            View root = activity.findViewById(android.R.id.content);
            View message = root.findViewWithTag("chat-message-" + id(answer)); assertNotNull(message);
            ChatPresentationView graphics = message.findViewWithTag(ChatPresentationView.TAG); assertNotNull(graphics);
            View toggle = graphics.findViewWithTag("chat-insight-details-toggle"); assertNotNull(toggle);
            if (graphics.isInsightDetailsExpanded() != expanded) assertTrue("Actual details control should respond", toggle.performClick());
            if (expanded) {
                DesignUi.SegmentControl selector = graphics.findViewWithTag("chat-trend-selector"); assertNotNull(selector);
                assertTrue("Actual nutrient selector should respond", selector.getChildAt(selectedNutrient).performClick());
                assertEquals(selectedNutrient, selector.getSelectedIndex());
            }
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        scenario.onActivity(activity -> {
            View root = activity.findViewById(android.R.id.content);
            View message = root.findViewWithTag("chat-message-" + id(answer));
            ChatPresentationView graphics = message.findViewWithTag(ChatPresentationView.TAG);
            assertEquals(expanded, graphics.isInsightDetailsExpanded());
            TextView headline = graphics.findViewWithTag("chat-insight-headline"); assertNotNull(headline);
            JsonObject insight = null;
            for (JsonElement item : object(answer, "presentation").getAsJsonArray("blocks"))
                if ("RECORD_INSIGHT".equals(string(item.getAsJsonObject(), "type"))) insight = object(item.getAsJsonObject(), "insight");
            assertNotNull(insight); assertEquals(string(insight, "headline"), headline.getText().toString());
            assertEquals(expanded ? View.VISIBLE : View.GONE, graphics.findViewWithTag("chat-insight-details").getVisibility());
            if (expectedSelectedAmount != null) {
                TextView details = graphics.findViewWithTag("chat-trend-details"); assertNotNull(details);
                assertNumericFact(details.getText().toString(), expectedSelectedAmount);
                assertTrue(details.getText().toString().contains(" g"));
            }
            ScrollView scroll = ancestorScroll(message);
            if (scroll != null) {
                Rect bounds = new Rect(); graphics.getDrawingRect(bounds);
                scroll.offsetDescendantRectToMyCoords(graphics, bounds); scroll.scrollTo(0, Math.max(0, bounds.top - 8));
            }
            assertTrue("Actual rendered view must be fully laid out", graphics.getWidth() > 0 && graphics.getHeight() > 0);
            Bitmap full = Bitmap.createBitmap(graphics.getWidth(), graphics.getHeight(), Bitmap.Config.ARGB_8888);
            try { graphics.draw(new Canvas(full)); saveBitmap(full, fileName + "-full.png"); }
            finally { full.recycle(); }
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("Native device screenshot unavailable", screenshot);
        try { saveBitmap(screenshot, fileName + ".png"); } finally { screenshot.recycle(); }
        String state = selectedNutrient == 2 ? "protein" : expanded ? "expanded" : "collapsed";
        report.addProperty(state + "Screenshot", fileName + ".png");
        report.addProperty(state + "FullContent", fileName + "-full.png");
        if (selectedNutrient == 2) report.addProperty("proteinTabMatchesIndependentRecords", true);
        writeReport();
    }
    private static ScrollView ancestorScroll(View view) {
        android.view.ViewParent parent = view.getParent();
        while (parent instanceof View) { if (parent instanceof ScrollView) return (ScrollView) parent; parent = parent.getParent(); }
        return null;
    }
    private void saveBitmap(Bitmap bitmap, String fileName) {
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), fileName))) {
            assertTrue("Screenshot save failed", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } catch (IOException failure) { throw new AssertionError("Cannot save synthetic screenshot"); }
    }

    private JsonObject sendAndAwait(String roomPath, String prompt) {
        JsonObject request = new JsonObject(); request.addProperty("message", prompt);
        request.addProperty("clientRequestId", UUID.randomUUID().toString());
        JsonObject value = scoped("POST", roomPath, request); long userId = id(object(value, "userMessage"));
        long until = SystemClock.uptimeMillis() + 180_000;
        while ("PENDING".equals(string(object(value, "userMessage"), "responseStatus")) && SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(750); value = scoped("GET", roomPath + "/" + userId + "/status", null);
        }
        assertEquals("Actual analysis must finish successfully", "SUCCEEDED", string(object(value, "userMessage"), "responseStatus"));
        assertNotNull(object(value, "assistantMessage")); return value;
    }
    private static JsonObject monthOption(JsonObject answer) {
        for (JsonElement item : object(answer, "presentation").getAsJsonArray("blocks")) {
            JsonObject block = item.getAsJsonObject();
            if (!"RECORD_ANALYSIS_OPTIONS".equals(string(block, "type"))) continue;
            for (JsonElement option : block.getAsJsonArray("analysisOptions"))
                if ("MONTH".equals(string(option.getAsJsonObject(), "period"))) return option.getAsJsonObject();
        }
        throw new AssertionError("Actual period selector did not provide MONTH");
    }
    private JsonArray records(String resource, LocalDate first, LocalDate last) {
        return request("GET", memberPath(resource + "?startDate=" + first + "&endDate=" + last), null, true, false)
                .getAsJsonArray();
    }
    private JsonObject scoped(String method, String suffix, JsonObject body) {
        return request(method, memberPath(suffix), body, true, false).getAsJsonObject();
    }
    private String memberPath(String suffix) {
        assertNotNull("Synthetic signup must complete before member requests", session);
        return "api/members/" + session.memberId + (suffix.isEmpty() ? "" : "/" + suffix);
    }
    private JsonElement request(String method, String path, JsonObject body, boolean authenticated, boolean allowNotFound) {
        HttpUrl origin = HttpUrl.get(BASE), url = origin.resolve(path); assertNotNull(url);
        assertTrue("No request may escape the disposable server", Transport.sameOrigin(origin, url));
        if (authenticated) assertTrue("Requests must be scoped to the freshly created synthetic member",
                path.startsWith("api/members/" + session.memberId + "/"));
        else assertEquals("Only signup is unauthenticated", "api/auth/signup", path);
        Request.Builder request = new Request.Builder().url(url);
        if (authenticated) request.header("Authorization", "Bearer " + session.accessToken);
        switch (method) {
            case "GET": request.get(); break;
            case "POST": request.post(RequestBody.create(body == null ? "{}" : body.toString(), JSON)); break;
            case "PATCH": request.patch(RequestBody.create(body.toString(), JSON)); break;
            case "DELETE": request.delete(); break;
            default: throw new AssertionError("Unsupported fixture operation");
        }
        try (Response response = client.newCall(request.build()).execute()) {
            lastStatus = response.code();
            if (allowNotFound && response.code() == 404) return JsonNull.INSTANCE;
            assertTrue("Synthetic request failed: " + method + " " + path.split("\\?", 2)[0] + " HTTP " + lastStatus,
                    response.isSuccessful());
            if (response.code() == 204) return JsonNull.INSTANCE;
            assertNotNull(response.body()); String value = response.body().string();
            try { return JsonParser.parseString(value); }
            catch (RuntimeException malformed) { throw new AssertionError("Synthetic response JSON malformed; body not logged"); }
        } catch (IOException failure) { throw new AssertionError("Synthetic request unavailable: " + failure.getClass().getSimpleName()); }
    }

    private void cleanupSyntheticHealthAndChat() {
        JsonArray failures = new JsonArray(); report.add("cleanupFailures", failures);
        if (session == null) return;
        LocalDate comparisonStart = start.minusDays(ChronoUnit.DAYS.between(start, end) + 1);
        int removed = 0;
        if (roomId > 0) try {
            request("DELETE", memberPath("chat/rooms/" + roomId), null, true, true);
            report.addProperty("syntheticRoomDeleted", true);
        } catch (AssertionError | RuntimeException failure) { failures.add("chat/rooms/" + roomId); }
        // Profile initialization may itself create today's weight. Only this freshly registered
        // account is read, and its IDs are added before cleanup. Existing members are unreachable.
        try {
            for (JsonElement row : records("weights", comparisonStart, end)) created.get("weights").add(id(row.getAsJsonObject()));
        } catch (AssertionError | RuntimeException failure) { failures.add("weight-cleanup-discovery"); }
        for (Map.Entry<String, Set<Long>> resource : created.entrySet()) for (long recordId : resource.getValue()) try {
            request("DELETE", memberPath(resource.getKey() + "/" + recordId), null, true, true); removed++;
        } catch (AssertionError | RuntimeException failure) { failures.add(resource.getKey() + "/" + recordId); }
        report.addProperty("syntheticHealthRecordsDeleted", removed);
        JsonObject remaining = new JsonObject(); report.add("healthRecordsAfterCleanup", remaining);
        report.addProperty("cleanupStartDate", comparisonStart.toString());
        report.addProperty("cleanupEndDate", end.toString());
        boolean empty = true;
        for (String resource : created.keySet()) try {
            int count = records(resource, comparisonStart, end).size();
            remaining.addProperty(resource, count);
            assertEquals("Synthetic records must be absent after cleanup: " + resource, 0, count);
        } catch (AssertionError | RuntimeException failure) {
            empty = false;
            failures.add(resource + "-cleanup-verification");
        }
        report.addProperty("allSyntheticHealthRecordsRemoved", empty);
        if (roomId > 0) try {
            // The API has no GET room resource; its real history endpoint checks room ownership
            // and existence, so a deleted room must return 404 rather than an empty success.
            JsonElement absent = request("GET", memberPath("chat/rooms/" + roomId + "/messages?size=20"), null, true, true);
            assertEquals("Deleted synthetic room must no longer exist", 404, lastStatus);
            assertTrue(absent.isJsonNull());
            report.addProperty("deletedRoomHistoryHttpStatus", lastStatus);
            report.addProperty("syntheticRoomAbsenceVerified", true);
        } catch (AssertionError | RuntimeException failure) {
            report.addProperty("syntheticRoomAbsenceVerified", false);
            failures.add("chat-room-cleanup-verification");
        }
        report.addProperty("syntheticAccountAndMissionsRequireDatabaseDisposal", true);
    }
    private void phase(String phase) { report.addProperty("phase", phase); writeReport(); }
    private void writeReport() {
        try (OutputStreamWriter output = new OutputStreamWriter(new FileOutputStream(new File(context.getCacheDir(), REPORT)), StandardCharsets.UTF_8)) {
            new GsonBuilder().setPrettyPrinting().create().toJson(report, output);
        } catch (IOException failure) { throw new AssertionError("Cannot save sanitized synthetic report"); }
    }
    private static JsonObject object(JsonObject value, String field) {
        assertTrue("Required object missing: " + field, value.has(field) && value.get(field).isJsonObject());
        return value.getAsJsonObject(field);
    }
    private static String string(JsonObject value, String field) {
        return value.has(field) && !value.get(field).isJsonNull() ? value.get(field).getAsString() : "";
    }
    private static long id(JsonObject row) { long id = row.get("id").getAsLong(); assertTrue(id > 0); return id; }
    private static int recordedDays(JsonArray rows) {
        Set<String> days = new LinkedHashSet<>(); for (JsonElement row : rows) days.add(string(row.getAsJsonObject(), "date")); return days.size();
    }
    private static JsonArray onDate(JsonArray rows, LocalDate date) {
        JsonArray selected = new JsonArray(); for (JsonElement row : rows)
            if (date.toString().equals(string(row.getAsJsonObject(), "date"))) selected.add(row); return selected;
    }
    private static JsonArray between(JsonArray rows, LocalDate first, LocalDate last) {
        JsonArray selected = new JsonArray();
        for (JsonElement row : rows) {
            LocalDate date = LocalDate.parse(string(row.getAsJsonObject(), "date"));
            if (!date.isBefore(first) && !date.isAfter(last)) selected.add(row);
        }
        return selected;
    }
    private static BigDecimal sum(JsonArray rows, String field) {
        BigDecimal sum = null; for (JsonElement item : rows) {
            JsonElement value = item.getAsJsonObject().get(field);
            if (value != null && !value.isJsonNull()) sum = (sum == null ? BigDecimal.ZERO : sum).add(value.getAsBigDecimal());
        } return sum;
    }
    private static JsonObject totals(JsonArray rows, String... fields) {
        JsonObject totals = new JsonObject(); for (String field : fields) {
            BigDecimal value = sum(rows, field); if (value == null) totals.add(field, JsonNull.INSTANCE); else totals.addProperty(field, value);
        } return totals;
    }
    private static void equalNumber(BigDecimal expected, JsonElement actual) {
        if (expected == null) assertTrue(actual == null || actual.isJsonNull());
        else { assertNotNull(actual); assertFalse(actual.isJsonNull()); assertEquals(0, expected.compareTo(actual.getAsBigDecimal())); }
    }
    private static void assertStoredAnswer(JsonObject history, JsonObject expected) {
        for (JsonElement row : history.getAsJsonArray("messages")) if (id(row.getAsJsonObject()) == id(expected)) {
            assertEquals(expected, row); return;
        } fail("The actual server answer is not stored in the created room");
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) { value = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false; value = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameSession(expected)) return false; value = null; return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot old = value; value = null; return old; }
    }
    /** Snapshot only this isolated package's settings, never a normal-app preference or key. */
    private static final class PreferenceSnapshot {
        private final Context context;
        private final Map<String, Map<String, ?>> original = new LinkedHashMap<>();
        PreferenceSnapshot(Context context) {
            assertEquals("com.daniel.health.morrow.e2e", context.getPackageName()); this.context = context;
            for (String name : names()) original.put(name, new LinkedHashMap<>(prefs(name).getAll()));
        }
        private SharedPreferences prefs(String name) { return context.getSharedPreferences(name, Context.MODE_PRIVATE); }
        private Set<String> names() {
            Set<String> names = new LinkedHashSet<>();
            File[] files = new File(context.getApplicationInfo().dataDir, "shared_prefs").listFiles();
            if (files != null) for (File file : files) if (file.getName().endsWith(".xml")) names.add(file.getName().substring(0, file.getName().length() - 4));
            return names;
        }
        @SuppressWarnings("unchecked") void restore() {
            Set<String> all = names(); all.addAll(original.keySet());
            for (String name : all) {
                Map<String, ?> old = original.get(name); SharedPreferences.Editor edit = prefs(name).edit().clear();
                if (old != null) for (Map.Entry<String, ?> entry : old.entrySet()) {
                    Object value = entry.getValue(); String key = entry.getKey();
                    if (value instanceof String) edit.putString(key, (String) value);
                    else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
                    else if (value instanceof Integer) edit.putInt(key, (Integer) value);
                    else if (value instanceof Long) edit.putLong(key, (Long) value);
                    else if (value instanceof Float) edit.putFloat(key, (Float) value);
                    else if (value instanceof Set) edit.putStringSet(key, new LinkedHashSet<>((Set<String>) value));
                    else throw new AssertionError("Unsupported isolated preference value");
                }
                assertTrue("Isolated preference restore failed", edit.commit());
            }
        }
        boolean matches() {
            for (Map.Entry<String, Map<String, ?>> entry : original.entrySet()) if (!entry.getValue().equals(prefs(entry.getKey()).getAll())) return false;
            for (String name : names()) if (!original.containsKey(name) && !prefs(name).getAll().isEmpty()) return false;
            return true;
        }
    }
}
