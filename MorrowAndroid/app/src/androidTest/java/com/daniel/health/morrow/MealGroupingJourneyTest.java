package com.daniel.health.morrow;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.daniel.health.morrow.ui.DesignUi.SegmentControl;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Read-only production home/record/editor navigation in the disposable .e2e package.
 * Every HTTP read is synthetic loopback data. Writes, AI, Google, user preferences,
 * GPS and the application database are deliberately outside this test boundary. */
@RunWith(AndroidJUnit4.class)
public final class MealGroupingJourneyTest {
    private static final String[] MEALS = {"BREAKFAST", "LUNCH", "DINNER", "SNACK"};
    private Context context;
    private Fixture fixture;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<LiveActivity> scenario;
    private ActivityScenario<RecordActivity> directEditor;

    @Before public void isolateSessionAndAllRequestsFromTheRealApplication() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        fixture = new Fixture();
        server = new MockWebServer(); server.setDispatcher(fixture);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        onMain(memory::install);
    }

    @After public void closeOnlyTheDisposableSessionAndRequireZeroWrites() throws Exception {
        if (context == null || !"com.daniel.health.morrow.e2e".equals(context.getPackageName())) return;
        try {
            if (directEditor != null) directEditor.close();
            onMain(() -> {
                for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)))
                    if (activity instanceof RecordActivity) activity.finish();
            });
            if (scenario != null) scenario.close();
        } finally {
            try { if (memory != null) onMain(memory::discard); }
            finally { if (server != null) server.shutdown(); }
        }
        assertEquals("Grouping and navigation must never save, delete or request AI generation", 0, fixture.writes.get());
        assertEquals("Only the explicitly seeded loopback routes may be used", 0, fixture.unexpected.get());
        assertEquals("A seeded collection must avoid automatic mission creation", 0, fixture.missions.ensures.get());
    }

    @Test public void homeShowsOneRecordedMealCardWithItsSumAndBothFoodRows() throws Exception {
        launch();
        scenario.onActivity(activity -> {
            View root = root(activity), groups = required(root, "meal-record-groups");
            View breakfast = required(groups, "meal-group-BREAKFAST");
            assertTrue(text(required(breakfast, "meal-total-BREAKFAST")).contains("522"));
            assertNotNull(exactText(breakfast, "김치볶음"));
            assertNotNull(exactText(breakfast, "국밥"));
            assertTrue(allText(required(breakfast, "meal-record-702")).contains("106"));
            assertTrue(allText(required(breakfast, "meal-record-703")).contains("416"));
            assertTrue(allText(required(breakfast, "meal-record-703")).contains("800"));
            assertTrue(allText(required(breakfast, "meal-record-703")).contains("g"));
            for (String type : new String[]{"LUNCH", "DINNER", "SNACK"}) assertNull(groups.findViewWithTag("meal-group-" + type));
            assertEquals(2, countPrefix(groups, "meal-record-"));
        });
        scrollTo("meal-record-groups"); capture("meal-groups-home.png");
    }

    @Test public void homeUsesMealOrderInsteadOfResponseOrderAndKeepsDuplicateNamesAsSeparateRecords() {
        fixture.allMeals = true; fixture.duplicateName = true; launch();
        scenario.onActivity(activity -> {
            View groups = required(root(activity), "meal-record-groups");
            int previous = -1;
            for (String type : MEALS) {
                int here = order(groups, required(groups, "meal-group-" + type));
                assertTrue("Response order must not affect breakfast/lunch/dinner/snack order", here > previous); previous = here;
            }
            View breakfast = required(groups, "meal-group-BREAKFAST");
            assertEquals(3, countPrefix(breakfast, "meal-record-"));
            assertEquals(2, countExactText(breakfast, "국밥"));
            assertNotSame(required(breakfast, "meal-record-703"), required(breakfast, "meal-record-707"));
            assertTrue(text(required(breakfast, "meal-total-BREAKFAST")).contains("592"));
        });
    }

    @Test public void recordsShowsAllFourMealsAndSeparatesExerciseAndWeightFromThem() throws Exception {
        launch(); openRecords();
        scenario.onActivity(activity -> {
            View root = root(activity), groups = required(root, "meal-record-groups");
            int previous = -1;
            for (String type : MEALS) {
                View group = required(groups, "meal-group-" + type);
                int here = order(groups, group); assertTrue(here > previous); previous = here;
                assertTrue(required(group, "meal-add-" + type).isEnabled());
                if (!"BREAKFAST".equals(type)) {
                    assertNotNull("Empty meals must be available without a large placeholder", exactText(group, "미기록"));
                    assertEquals(0, countPrefix(group, "meal-record-"));
                }
            }
            View exercise = required(root, "records-exercise-section"), weight = required(root, "records-weight-section");
            assertTrue(order(root, groups) < order(root, exercise));
            assertTrue(order(root, exercise) < order(root, weight));
            assertFalse(allText(groups).contains("러닝"));
            assertTrue(allText(exercise).contains("러닝"));
            assertTrue(allText(weight).contains("62.0"));
            assertTrue(text(required(groups, "meal-total-BREAKFAST")).contains("522"));
        });
        scrollTo("meal-record-groups"); capture("meal-groups-records.png");
    }

    @Test public void dailyFoodTotalIsOneClearLabelWithoutASecondAddAction() throws Exception {
        launch(); openRecords();
        scenario.onActivity(activity -> {
            View root = root(activity), total = required(root, "records-food-total");
            assertEquals("식사 총섭취 칼로리 522 kcal", text(required(total, "records-food-total-value")));
            assertEquals("The daily aggregate must remain one compact label", 1, countTextViews(total));
            assertEquals("Food entry remains on each meal, not on the aggregate", 0, countClickables(total));
            assertFalse(allText(total).contains("추가"));
            assertFalse(allText(total).contains("＋"));
            assertFalse(allText(total).contains("+"));
            for (String meal : MEALS) assertTrue(required(root, "meal-add-" + meal).isEnabled());
            assertTrue(order(root, total) < order(root, required(root, "meal-record-groups")));
        });
        scrollTo("records-food-total"); capture("records-food-total.png");
    }

    @Test public void weightHasOneKilogramValueAndStillOpensTheSelectedExistingRecord() throws Exception {
        launch(); openRecords();
        LocalDate selected = fixture.missions.day.get().minusDays(2);
        scenario.onActivity(activity -> state(activity).select(selected));
        awaitState(state -> ready(state) && state.dayRecord != null && selected.toString().equals(state.dayRecord.get("date").getAsString()));
        scenario.onActivity(activity -> {
            View weight = required(root(activity), "records-weight-section"), row = required(weight, "records-weight-row");
            TextView value = required(row, "records-weight-value");
            assertEquals("The section title must not be repeated inside the row", 1, countExactText(weight, "체중"));
            assertEquals("The weight row needs only its primary kilogram value", 1, countTextViews(row));
            assertEquals("62.0 kg", value.getText().toString());
            assertEquals(21, value.getTextSize() / value.getResources().getDisplayMetrics().scaledDensity, .1);
            assertNull(exactText(row, "체중"));
            assertEquals(1, countExactText(weight, "62.0 kg"));
            TextView edit = exactText(weight, "수정"); assertNotNull(edit);
            assertTrue("The section-level edit action remains available", edit.isClickable());
            assertTrue("The kilogram row remains an editor entry point", row.isClickable());
        });
        scrollTo("records-weight-row"); capture("records-weight-value.png");
        scenario.onActivity(activity -> assertTrue(required(root(activity), "records-weight-row").performClick()));
        awaitEditor();
        onMain(() -> {
            RecordActivity editor = editor(); assertNotNull(editor);
            assertEquals("WEIGHT", editor.getIntent().getStringExtra("type"));
            assertEquals(selected.toString(), editor.getIntent().getStringExtra("date"));
            JsonObject record = JsonParser.parseString(editor.getIntent().getStringExtra("record")).getAsJsonObject();
            assertEquals(901, record.get("id").getAsLong());
            assertEquals(selected.toString(), record.get("date").getAsString());
            assertEquals(62, record.get("weight").getAsDouble(), .001);
        });
    }

    @Test public void tappingOneOfTheSameNamedFoodsOpensOnlyThatExistingRecord() {
        fixture.duplicateName = true; launch();
        scenario.onActivity(activity -> assertTrue(required(root(activity), "meal-record-707").performClick()));
        awaitEditor();
        onMain(() -> {
            RecordActivity editor = editor(); assertNotNull(editor);
            assertEquals("FOOD", editor.getIntent().getStringExtra("type"));
            JsonObject record = JsonParser.parseString(editor.getIntent().getStringExtra("record")).getAsJsonObject();
            assertEquals(707, record.get("id").getAsLong());
            assertEquals(150, record.get("amount").getAsDouble(), .001);
            assertEquals(70, record.get("calories").getAsDouble(), .001);
            assertEquals(0, ((SegmentControl) required(root(editor), "record-meal")).getSelectedIndex());
        });
    }

    @Test public void mealPlusUsesTheSelectedHistoricalDateAndPreselectsThatMeal() {
        launch(); openRecords();
        LocalDate selected = fixture.missions.day.get().minusDays(2);
        scenario.onActivity(activity -> state(activity).select(selected));
        awaitState(state -> ready(state) && state.dayRecord != null && selected.toString().equals(state.dayRecord.get("date").getAsString()));
        scenario.onActivity(activity -> assertTrue(required(root(activity), "meal-add-DINNER").performClick()));
        awaitEditor();
        onMain(() -> {
            RecordActivity editor = editor(); assertNotNull(editor);
            assertEquals("FOOD", editor.getIntent().getStringExtra("type"));
            assertEquals(selected.toString(), editor.getIntent().getStringExtra("date"));
            assertEquals("DINNER", editor.getIntent().getStringExtra("mealType"));
            assertNull(editor.getIntent().getStringExtra("record"));
            assertEquals(2, ((SegmentControl) required(root(editor), "record-meal")).getSelectedIndex());
        });
    }

    @Test public void homeMealPlusAlwaysUsesTodayAndDoesNotAccidentallyReuseTheSelectedHistoryDate() {
        launch();
        LocalDate past = fixture.missions.day.get().minusDays(2);
        scenario.onActivity(activity -> state(activity).select(past));
        awaitState(state -> ready(state) && state.dayRecord != null && past.toString().equals(state.dayRecord.get("date").getAsString()));
        scenario.onActivity(activity -> assertTrue(required(root(activity), "meal-add-BREAKFAST").performClick()));
        awaitEditor();
        onMain(() -> {
            RecordActivity editor = editor(); assertNotNull(editor);
            assertEquals(fixture.missions.day.get().toString(), editor.getIntent().getStringExtra("date"));
            assertEquals("BREAKFAST", editor.getIntent().getStringExtra("mealType"));
            assertNull(editor.getIntent().getStringExtra("record"));
            assertEquals(0, ((SegmentControl) required(root(editor), "record-meal")).getSelectedIndex());
        });
    }

    @Test public void emptyHomeKeepsAnHonestEmptyStateAndExistingRecordMealOverridesAConflictingSeed() {
        fixture.empty = true; launch();
        scenario.onActivity(activity -> {
            View root = root(activity); assertNotNull(exactText(root, "아직 식사 기록이 없습니다."));
            assertNull(root.findViewWithTag("meal-group-BREAKFAST"));
        });
        openRecords();
        scenario.onActivity(activity -> {
            for (String meal : MEALS) {
                View group = required(root(activity), "meal-group-" + meal);
                assertNotNull(exactText(group, "미기록")); assertTrue(required(group, "meal-add-" + meal).isEnabled());
            }
        });
        JsonObject existing = Fixture.food(880, "기존 점심", "LUNCH", 120, 240, fixture.missions.day.get());
        directEditor = ActivityScenario.launch(new Intent(context, RecordActivity.class).putExtra("type", "FOOD")
                .putExtra("date", fixture.missions.day.get().toString()).putExtra("mealType", "DINNER")
                .putExtra("record", existing.toString()));
        directEditor.onActivity(activity -> assertEquals(1, ((SegmentControl) required(root(activity), "record-meal")).getSelectedIndex()));
        directEditor.recreate();
        directEditor.onActivity(activity -> assertEquals("Existing meals, including after rotation, must never be moved by a navigation seed", 1,
                ((SegmentControl) required(root(activity), "record-meal")).getSelectedIndex()));
    }

    private void launch() { scenario = ActivityScenario.launch(LiveActivity.class); awaitState(MealGroupingJourneyTest::ready); }
    private void openRecords() {
        scenario.onActivity(activity -> assertTrue(required(root(activity), "nav-records").performClick()));
        awaitState(state -> ready(state) && state.tab == 1 && state.dayRecord != null);
    }
    private static boolean ready(LiveState state) {
        return !state.loading && state.member != null && state.todayRecord != null && state.missionCollection != null && !state.missionBusy;
    }
    private void awaitState(Predicate<LiveState> predicate) {
        long deadline = SystemClock.uptimeMillis() + 10_000; AtomicBoolean result = new AtomicBoolean();
        do {
            scenario.onActivity(activity -> result.set(predicate.test(state(activity))));
            if (result.get()) { idle(); return; } SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Synthetic grouping reads did not reach the expected state");
    }
    private static void awaitEditor() {
        long deadline = SystemClock.uptimeMillis() + 5000; AtomicBoolean result = new AtomicBoolean();
        do { onMain(() -> result.set(editor() != null)); if (result.get()) { idle(); return; } SystemClock.sleep(20); }
        while (SystemClock.uptimeMillis() < deadline);
        fail("A meal action did not launch the production editor");
    }
    private void scrollTo(String tag) {
        scenario.onActivity(activity -> {
            View target = required(root(activity), tag), ancestor = target;
            while (ancestor != null && !(ancestor instanceof ScrollView)) ancestor = ancestor.getParent() instanceof View ? (View) ancestor.getParent() : null;
            if (ancestor instanceof ScrollView) {
                ScrollView scroll = (ScrollView) ancestor; Rect bounds = new Rect(0, 0, target.getWidth(), target.getHeight());
                scroll.offsetDescendantRectToMyCoords(target, bounds); scroll.scrollTo(0, Math.max(0, bounds.top - 12));
            }
        }); idle();
    }
    private void capture(String name) throws Exception {
        idle(); AtomicReference<Bitmap> image = new AtomicReference<>();
        scenario.onActivity(activity -> {
            View decor = activity.getWindow().getDecorView();
            Bitmap bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
            decor.draw(new Canvas(bitmap)); image.set(bitmap);
        });
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), name))) {
            assertTrue(image.get().compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { image.get().recycle(); }
    }
    private static RecordActivity editor() {
        for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            if (activity instanceof RecordActivity) return (RecordActivity) activity;
        return null;
    }
    private static LiveState state(LiveActivity activity) { return new ViewModelProvider(activity).get(LiveState.class); }
    private static View root(Activity activity) { return activity.findViewById(android.R.id.content); }
    @SuppressWarnings("unchecked") private static <T extends View> T required(View parent, String tag) {
        T view = parent.findViewWithTag(tag); assertNotNull("Missing view: " + tag, view); return view;
    }
    private static String text(View view) { assertTrue(view instanceof TextView); return ((TextView) view).getText().toString(); }
    private static String allText(View view) {
        StringBuilder result = new StringBuilder();
        if (view instanceof TextView) result.append(((TextView) view).getText()).append(' ');
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) result.append(allText(((ViewGroup) view).getChildAt(index)));
        return result.toString();
    }
    private static TextView exactText(View view, String target) {
        if (view instanceof TextView && target.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) {
            TextView found = exactText(((ViewGroup) view).getChildAt(index), target); if (found != null) return found;
        }
        return null;
    }
    private static int countExactText(View view, String target) {
        int count = view instanceof TextView && target.contentEquals(((TextView) view).getText()) ? 1 : 0;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) count += countExactText(((ViewGroup) view).getChildAt(index), target);
        return count;
    }
    private static int countTextViews(View view) {
        int count = view instanceof TextView ? 1 : 0;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) count += countTextViews(((ViewGroup) view).getChildAt(index));
        return count;
    }
    private static int countClickables(View view) {
        int count = view.isClickable() ? 1 : 0;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) count += countClickables(((ViewGroup) view).getChildAt(index));
        return count;
    }
    private static int countPrefix(View view, String prefix) {
        String tag = view.getTag() instanceof String ? (String) view.getTag() : "";
        int count = tag.startsWith(prefix) && tag.length() > prefix.length() && Character.isDigit(tag.charAt(prefix.length())) ? 1 : 0;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) count += countPrefix(((ViewGroup) view).getChildAt(index), prefix);
        return count;
    }
    private static int order(View parent, View target) { return order(parent, target, new int[]{0}); }
    private static int order(View view, View target, int[] counter) {
        int here = counter[0]++; if (view == target) return here;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) {
            int found = order(((ViewGroup) view).getChildAt(index), target, counter); if (found >= 0) return found;
        }
        return -1;
    }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    private static final class Fixture extends Dispatcher {
        final MissionCollectionFixture missions = new MissionCollectionFixture();
        final AtomicInteger writes = new AtomicInteger(), unexpected = new AtomicInteger();
        volatile boolean allMeals, duplicateName, empty;
        @Override public MockResponse dispatch(RecordedRequest request) {
            if (!"GET".equals(request.getMethod())) { writes.incrementAndGet(); return error(); }
            String path = request.getRequestUrl().encodedPath();
            if (path.equals("/api/members/17")) {
                JsonObject member = new JsonObject(); member.addProperty("id", 17); member.addProperty("profileCompleted", true);
                member.addProperty("dailyCalorieGoal", 2000); member.addProperty("goalWeight", 60); member.addProperty("initialWeight", 65); return json(member);
            }
            if (path.equals("/api/members/17/daily-records")) {
                String requested = request.getRequestUrl().queryParameter("date");
                return json(daily(requested == null ? missions.day.get() : LocalDate.parse(requested)));
            }
            if (path.equals("/api/members/17/weights/latest")) return json(empty ? new JsonObject() : weight(missions.day.get()));
            if (path.equals("/api/members/17/gamification/progress")) {
                JsonObject progress = new JsonObject(); progress.addProperty("currentStreak", 2); progress.addProperty("longestStreak", 7); return json(progress);
            }
            if (path.equals("/api/members/17/records/calendar")) { JsonObject calendar = new JsonObject(); calendar.add("days", new JsonArray()); return json(calendar); }
            if (path.equals("/api/members/17/statistics") || path.equals("/api/members/17/health-summary")) return json(new JsonObject());
            if (path.equals("/api/members/17/daily-missions/today/collection") || path.equals("/api/members/17/workout-plans")) return missions.dispatch(request);
            unexpected.incrementAndGet(); return error();
        }
        private JsonObject daily(LocalDate date) {
            JsonObject daily = new JsonObject(); daily.addProperty("date", date.toString());
            JsonArray foods = new JsonArray(), exercises = new JsonArray();
            if (!empty) {
                // Deliberately scrambled meal order; repeated names retain separate record IDs.
                if (allMeals) foods.add(food(706, "간식 요거트", "SNACK", 90, 80, date));
                foods.add(food(703, "국밥", "BREAKFAST", 800, 416, date));
                if (allMeals) foods.add(food(705, "저녁 샐러드", "DINNER", 220, 300, date));
                if (allMeals) foods.add(food(704, "점심 덮밥", "LUNCH", 250, 450, date));
                foods.add(food(702, "김치볶음", "BREAKFAST", 100, 106, date));
                if (duplicateName) foods.add(food(707, "국밥", "BREAKFAST", 150, 70, date));
                JsonObject exercise = new JsonObject(); exercise.addProperty("id", 801); exercise.addProperty("date", date.toString());
                exercise.addProperty("exerciseName", "러닝"); exercise.addProperty("duration", 30); exercise.addProperty("caloriesBurned", 200); exercises.add(exercise);
            }
            double total = 0; for (com.google.gson.JsonElement food : foods) total += food.getAsJsonObject().get("calories").getAsDouble();
            daily.add("foods", foods); daily.add("exercises", exercises); daily.add("weight", empty ? JsonNull.INSTANCE : weight(date));
            JsonObject nutrition = new JsonObject(); nutrition.addProperty("totalCalories", total);
            nutrition.addProperty("carbohydrate", empty ? 0 : 66); nutrition.addProperty("protein", empty ? 0 : 29); nutrition.addProperty("fat", empty ? 0 : 16); daily.add("nutritionSummary", nutrition);
            JsonObject exercise = new JsonObject(); exercise.addProperty("totalDuration", empty ? 0 : 30); exercise.addProperty("totalCaloriesBurned", empty ? 0 : 200); daily.add("exerciseSummary", exercise);
            return daily;
        }
        static JsonObject food(long id, String name, String meal, double amount, double calories, LocalDate date) {
            JsonObject food = new JsonObject(); food.addProperty("id", id); food.addProperty("foodName", name); food.addProperty("date", date.toString());
            food.addProperty("mealType", meal); food.addProperty("amount", amount); food.addProperty("amountUnit", "g");
            food.addProperty("calories", calories); food.addProperty("carbohydrate", 10); food.addProperty("protein", 5); food.addProperty("fat", 2); return food;
        }
        private static JsonObject weight(LocalDate date) { JsonObject weight = new JsonObject(); weight.addProperty("id", 901); weight.addProperty("date", date.toString()); weight.addProperty("weight", 62); return weight; }
        private static MockResponse json(JsonObject body) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString()); }
        private static MockResponse error() { return new MockResponse().setResponseCode(422).setHeader("Content-Type", "application/json").setBody("{\"message\":\"합성 조회 오류\"}"); }
    }
}
