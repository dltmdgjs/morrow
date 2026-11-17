package com.daniel.health.morrow;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.core.view.ViewCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.ChatPresentation;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.daniel.health.morrow.ui.ChatPresentationView;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Actual room journey against synthetic loopback responses, never user preferences or records. */
@RunWith(AndroidJUnit4.class)
public final class RecordAnalysisChoicesUiTest {
    private static final String ENTRY = "식사와 운동 기록을 분석해줘.";
    private static final String DUPLICATE_BODY = "중복 본문 검증용: 그래프 수치를 본문에서 반복하지 않아요.";
    private static final String[] PERIODS = {"TODAY", "WEEK", "MONTH"};
    private static final String[] STARTS = {"2026-10-09", "2026-10-05", "2026-10-01"};
    private CoachHomeFixture home;
    private AnalysisFixture chat;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<LiveActivity> scenario;

    @Before public void installDisposableLoopbackOnly() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        home = new CoachHomeFixture(); chat = new AnalysisFixture(home);
        server = new MockWebServer(); server.setDispatcher(chat); server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        main(memory::install);
    }
    @After public void restorePreviousGateway() throws Exception {
        if (chat != null) chat.release(); if (home != null) home.releaseAll();
        try { if (scenario != null) scenario.close(); }
        finally { main(() -> { if (memory != null) memory.discard(); }); if (server != null) server.shutdown(); }
    }
    @Test public void coachShortcutStartsOneNewRoomWithCanonicalSelectionPrompt() {
        launchCoach();
        onView(withTagValue(is("coach-record-analysis-button"))).perform(scrollTo(), click());
        await(state -> !state.chatSending && state.messages.size() == 2 && Long.valueOf(901).equals(state.roomId));
        assertEquals(1, home.roomCreates.get()); assertEquals(1, chat.posts.get()); assertEquals(ENTRY, chat.contents.get(0));
        scenario.onActivity(activity -> {
            assertNotNull(root(activity).findViewWithTag("chat-analysis-TODAY"));
            assertNotNull(root(activity).findViewWithTag("chat-analysis-WEEK"));
            assertNotNull(root(activity).findViewWithTag("chat-analysis-MONTH"));
            assertTrue(allText(root(activity)).contains("오늘의 식사/운동 분석"));
        });
        assertNoRecordWrites();
    }
    @Test public void eachChoiceSendsExactStoredPromptToTheSameRoomAndShowsExistingGraph() {
        openRoom();
        for (int index = 0; index < PERIODS.length; index++) {
            final String period = PERIODS[index]; final int expected = index + 1;
            scenario.onActivity(activity -> root(activity).findViewWithTag("chat-analysis-" + period).performClick());
            await(state -> !state.chatSending && chat.posts.get() == expected && state.messages.size() == 2 + 2 * expected);
            assertEquals(prompt(STARTS[index], "2026-10-09"), chat.contents.get(index)); assertEquals(Long.valueOf(201), chat.rooms.get(index));
            scenario.onActivity(activity -> {
                assertEquals(Long.valueOf(201), state(activity).roomId);
                assertNotNull(root(activity).findViewWithTag("chat-macros"));
            });
        }
        assertEquals(0, home.roomCreates.get()); assertNoRecordWrites();
    }
    @Test public void pendingSelectionKeepsAllCardsVisibleButBlocksRepeatedStaleClicks() {
        openRoom(); chat.hold.set(true);
        scenario.onActivity(activity -> {
            View week = root(activity).findViewWithTag("chat-analysis-WEEK"), month = root(activity).findViewWithTag("chat-analysis-MONTH");
            week.performClick(); month.performClick(); week.performClick();
        });
        await(state -> state.chatSending && chat.started.getCount() == 0);
        scenario.onActivity(activity -> {
            for (String period : PERIODS) {
                View choice = root(activity).findViewWithTag("chat-analysis-" + period);
                assertNotNull(choice); assertFalse(choice.isEnabled()); assertTrue(choice.getAlpha() < 1);
                choice.performClick();
            }
        });
        assertEquals(1, chat.posts.get()); chat.release();
        await(state -> !state.chatSending && state.messages.size() == 4);
        assertEquals(prompt("2026-10-05", "2026-10-09"), chat.contents.get(0));
        assertEquals(0, home.roomCreates.get()); assertNoRecordWrites();
    }
    @Test public void popupReopenAndRotationKeepStoredDatesAndSameRoomChoice() {
        launchCoach();
        onView(withTagValue(is("coach-chat-list-button"))).perform(scrollTo(), click());
        await(state -> !state.roomsLoading && !state.rooms.isEmpty());
        onView(withText(CoachHomeFixture.FIRST_TITLE)).perform(click());
        await(state -> state.chatOpen && !state.chatLoading && state.messages.size() == 2);
        scenario.recreate(); await(state -> state.chatOpen && !state.chatLoading && state.messages.size() == 2);
        scenario.onActivity(activity -> {
            assertTrue(allText(root(activity)).contains("2026-10-01 – 2026-10-09"));
            root(activity).findViewWithTag("chat-analysis-MONTH").performClick();
        });
        await(state -> !state.chatSending && chat.posts.get() == 1);
        assertEquals(prompt("2026-10-01", "2026-10-09"), chat.contents.get(0)); assertEquals(Long.valueOf(201), chat.rooms.get(0));
        assertEquals(0, home.roomCreates.get()); assertNoRecordWrites();
    }
    @Test public void detachedChoiceFromAnotherRoomCannotSendIntoTheCurrentConversation() {
        openRoom(); AtomicReference<View> previousChoice = new AtomicReference<>();
        scenario.onActivity(activity -> {
            previousChoice.set(root(activity).findViewWithTag("chat-analysis-WEEK"));
            state(activity).closeChat(); state(activity).openChat(202L, CoachHomeFixture.SECOND_TITLE);
        });
        await(state -> state.chatOpen && !state.chatLoading && Long.valueOf(202).equals(state.roomId));
        scenario.onActivity(activity -> previousChoice.get().performClick());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertEquals(0, chat.posts.get()); assertEquals(0, home.roomCreates.get()); assertNoRecordWrites();
    }
    @Test public void unknownPresentationKeepsHistoryTextWithoutUnsupportedButtons() {
        chat.presentation.addProperty("version", 50);
        chat.history.get(201L).get(1).getAsJsonObject().add("presentation", chat.presentation.deepCopy());
        openRoom();
        scenario.onActivity(activity -> {
            assertNull(root(activity).findViewWithTag("chat-analysis-TODAY"));
            assertTrue(allText(root(activity)).contains("분석할 기간을 골라주세요."));
        });
        assertEquals(0, chat.posts.get()); assertNoRecordWrites();
    }
    @Test public void existingExerciseMealAndBlankNewChatShortcutsRemainAvailable() {
        launchCoach();
        onView(withContentDescription("운동 추천")).perform(scrollTo(), click());
        await(state -> state.chatOpen && !state.chatSending && chat.posts.get() == 1);
        assertEquals("오늘 기록과 건강 목표를 참고해서 할 수 있는 운동을 추천해줘.", chat.contents.get(0));
        scenario.onActivity(activity -> state(activity).closeChat());
        await(state -> !state.chatOpen && !state.roomsLoading);
        onView(withContentDescription("식단 추천")).perform(scrollTo(), click());
        await(state -> state.chatOpen && !state.chatSending && chat.posts.get() == 2);
        assertEquals("오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘.", chat.contents.get(1));
        scenario.onActivity(activity -> state(activity).closeChat()); await(state -> !state.chatOpen && !state.roomsLoading);
        onView(withTagValue(is("coach-new-chat-button"))).perform(scrollTo(), click());
        await(state -> state.chatOpen && state.roomId == null && state.messages.isEmpty());
        assertEquals(2, home.roomCreates.get()); assertEquals(2, chat.posts.get()); assertNoRecordWrites();
    }
    @Test public void choiceCardsFitLargeFontsAndCallbacksReceiveTheExactSnapshotOnce() {
        main(() -> {
            Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
            ContextThemeWrapper context = new ContextThemeWrapper(target, R.style.Theme_Morrow);
            Configuration configuration = new Configuration(target.getResources().getConfiguration()); configuration.fontScale = 1.8f;
            context.applyOverrideConfiguration(configuration);
            AtomicInteger selected = new AtomicInteger(); AtomicReference<String> submitted = new AtomicReference<>();
            ChatPresentationView view = new ChatPresentationView(context, ChatPresentation.parse(presentation()), null,
                    option -> { selected.incrementAndGet(); submitted.set(option.prompt); });
            int width = DesignUi.dp(context, 272);
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            view.layout(0, 0, width, view.getMeasuredHeight()); assertFits(view);
            capture(view, "chat-record-analysis-large-font-synthetic.png");
            View today = view.findViewWithTag("chat-analysis-TODAY"), week = view.findViewWithTag("chat-analysis-WEEK");
            assertTrue(today.getHeight() >= DesignUi.dp(context, 48)); assertTrue(today.getContentDescription().toString().contains("2026-10-09"));
            today.performClick(); week.performClick(); assertEquals(1, selected.get()); assertEquals(prompt("2026-10-09", "2026-10-09"), submitted.get());
            assertFalse(week.isEnabled()); view.setAnalysisEnabled(true); week.performClick(); assertEquals(2, selected.get());
            assertEquals(prompt("2026-10-05", "2026-10-09"), submitted.get());
        });
    }
    @Test public void callbackFreeLegacyConstructorKeepsChoiceLayoutButDisablesActions() {
        main(() -> {
            ContextThemeWrapper context = new ContextThemeWrapper(InstrumentationRegistry.getInstrumentation().getTargetContext(), R.style.Theme_Morrow);
            ChatPresentationView view = new ChatPresentationView(context, ChatPresentation.parse(presentation()), null);
            int width = DesignUi.dp(context, 344);
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            view.layout(0, 0, width, view.getMeasuredHeight()); assertFits(view);
            for (String period : PERIODS) { View card = view.findViewWithTag("chat-analysis-" + period); assertNotNull(card); assertFalse(card.isEnabled()); }
            capture(view, "chat-record-analysis-choices-synthetic.png");
        });
    }
    @Test public void insightReplyHidesDuplicateBodyAndKeepsExpandedDetailsAcrossHistoryReload() throws Exception {
        chat.selectedPresentation = insightPresentation(); chat.selectedBody = DUPLICATE_BODY;
        openRoom();
        scenario.onActivity(activity -> root(activity).findViewWithTag("chat-analysis-WEEK").performClick());
        await(state -> !state.chatSending && state.messages.size() == 4);
        scenario.onActivity(activity -> {
            View page = root(activity);
            assertFalse("The structured insight replaces duplicate body text", allText(page).contains(DUPLICATE_BODY));
            assertTrue(allText(page).contains("저녁 식사와 운동을 함께 살펴봤어요."));
            assertTrue(allText(page).contains("식사 2/5일 · 운동 1/5일"));
            assertNotNull(page.findViewWithTag("chat-insight-evidence-card-0"));
            assertEquals("65분", ((TextView) page.findViewWithTag("chat-insight-evidence-card-0-value")).getText().toString());
            assertEquals("기록 소모량 443 kcal", ((TextView) page.findViewWithTag("chat-insight-evidence-card-0-detail-1")).getText().toString());
            assertEquals(View.GONE, page.findViewWithTag("chat-insight-details").getVisibility());
            assertEquals("접힘", ViewCompat.getStateDescription(page.findViewWithTag("chat-insight-details-toggle")));
        });
        onView(withTagValue(is((Object) "chat-insight-details-toggle"))).perform(scrollTo(), click());
        scenario.onActivity(activity -> {
            assertEquals(View.VISIBLE, root(activity).findViewWithTag("chat-insight-details").getVisibility());
            assertEquals("펼쳐짐", ViewCompat.getStateDescription(root(activity).findViewWithTag("chat-insight-details-toggle")));
        });
        captureChatIfRequested("record-insight-live-chat-synthetic.png");
        // Change only the server-stored fallback text to force a rebuilt answer view for the same
        // assistant message. Expansion must survive through the owner's per-message state, not
        // merely because a previously attached custom view happened to be reused.
        JsonArray history = chat.history.get(201L);
        synchronized (history) { history.get(3).getAsJsonObject().addProperty("content", DUPLICATE_BODY + " 갱신"); }
        scenario.onActivity(activity -> state(activity).loadChat(false));
        await(state -> !state.chatLoading && state.messages.size() == 4
                && state.messages.get(3).get("content").getAsString().endsWith("갱신"));
        scenario.onActivity(activity -> {
            assertFalse(allText(root(activity)).contains(DUPLICATE_BODY));
            assertEquals(View.VISIBLE, root(activity).findViewWithTag("chat-insight-details").getVisibility());
            assertEquals("펼쳐짐", ViewCompat.getStateDescription(root(activity).findViewWithTag("chat-insight-details-toggle")));
            assertNotNull(root(activity).findViewWithTag("chat-block-ENERGY_TREND"));
            assertNotNull(root(activity).findViewWithTag("chat-insight-evidence-card-0"));
            assertEquals("65분", ((TextView) root(activity).findViewWithTag("chat-insight-evidence-card-0-value")).getText().toString());
            assertEquals("기록 소모량 443 kcal", ((TextView) root(activity).findViewWithTag("chat-insight-evidence-card-0-detail-1")).getText().toString());
        });
        assertEquals(1, chat.posts.get()); assertEquals(0, home.roomCreates.get()); assertNoRecordWrites();
    }
    @Test public void malformedInsightReplyKeepsTheOriginalBodyAndOrdinaryGraphVisible() {
        JsonObject malformed = insightPresentation();
        malformed.getAsJsonArray("blocks").get(0).getAsJsonObject().getAsJsonObject("insight").addProperty("foodRecordedDays", -1);
        chat.selectedPresentation = malformed; chat.selectedBody = DUPLICATE_BODY;
        openRoom(); scenario.onActivity(activity -> root(activity).findViewWithTag("chat-analysis-WEEK").performClick());
        await(state -> !state.chatSending && state.messages.size() == 4);
        scenario.onActivity(activity -> {
            assertTrue("Unusable optional data must never hide a readable reply", allText(root(activity)).contains(DUPLICATE_BODY));
            assertNull(root(activity).findViewWithTag("chat-block-RECORD_INSIGHT"));
            assertNull(root(activity).findViewWithTag("chat-insight-details-toggle"));
            View graph = root(activity).findViewWithTag("chat-block-ENERGY_TREND");
            assertNotNull(graph); assertEquals(View.VISIBLE, graph.getVisibility());
        });
        assertEquals(1, chat.posts.get()); assertNoRecordWrites();
    }
    private void launchCoach() {
        scenario = ActivityScenario.launch(LiveActivity.class);
        await(state -> !state.loading && state.missionCollection != null && !state.missionBusy);
        onView(withTagValue(is("nav-coach"))).perform(click());
    }
    private void openRoom() {
        launchCoach(); scenario.onActivity(activity -> state(activity).openChat(201L, CoachHomeFixture.FIRST_TITLE));
        await(state -> state.chatOpen && !state.chatLoading && state.messages.size() == 2);
    }
    private void await(Predicate<LiveState> condition) {
        AtomicBoolean done = new AtomicBoolean(); AtomicReference<String> debug = new AtomicReference<>("");
        long until = SystemClock.uptimeMillis() + 8000;
        while (!done.get() && SystemClock.uptimeMillis() < until) {
            scenario.onActivity(activity -> { LiveState state = state(activity); done.set(condition.test(state));
                debug.set("room=" + state.roomId + ", sending=" + state.chatSending + ", loading=" + state.chatLoading
                        + ", messages=" + state.messages.size() + ", posts=" + chat.posts.get() + ", error=" + state.chatError); });
            if (!done.get()) SystemClock.sleep(20);
        }
        assertTrue("synthetic state did not settle: " + debug.get(), done.get()); InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private void assertNoRecordWrites() { assertEquals(0, chat.unexpectedWrites.get()); assertEquals(0, home.missions.recordWrites.get()); assertEquals(0, home.missions.completes.get()); }
    private static LiveState state(LiveActivity activity) { return new ViewModelProvider(activity).get(LiveState.class); }
    private static View root(LiveActivity activity) { return activity.findViewById(android.R.id.content); }
    private static void main(Runnable work) { InstrumentationRegistry.getInstrumentation().runOnMainSync(work); }
    private static String allText(View view) {
        StringBuilder text = new StringBuilder(); if (view instanceof TextView) text.append(((TextView)view).getText());
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++) text.append(' ').append(allText(((ViewGroup)view).getChildAt(i)));
        return text.toString();
    }
    private static void assertFits(View view) {
        if (view instanceof TextView) { Layout layout = ((TextView)view).getLayout(); if (layout != null) for (int i = 0; i < layout.getLineCount(); i++)
            assertTrue("Overflow: " + ((TextView)view).getText(), layout.getLineWidth(i) <= layout.getWidth() + 2); }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++) assertFits(((ViewGroup)view).getChildAt(i));
    }
    private static void capture(View view, String name) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap); canvas.drawColor(DesignUi.BG); view.draw(canvas);
            try (FileOutputStream file = new FileOutputStream(new File(view.getContext().getCacheDir(), name))) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, file));
            } catch (java.io.IOException error) { throw new AssertionError(error); }
        } finally { bitmap.recycle(); }
    }
    private static void captureChatIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("recordInsightScreenshots"))) return;
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(), name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
    private static String prompt(String start, String end) { return start + "부터 " + end + "까지 식사와 운동 기록을 분석해줘."; }
    private static JsonObject presentation() {
        JsonObject value = new JsonObject(); value.addProperty("version", 1); JsonArray blocks = new JsonArray(); JsonObject block = new JsonObject();
        block.addProperty("type", "RECORD_ANALYSIS_OPTIONS"); block.addProperty("title", "분석할 기간을 선택하세요");
        block.addProperty("startDate", "2026-10-01"); block.addProperty("endDate", "2026-10-09");
        JsonArray options = new JsonArray(); String[] labels = {"오늘의 식사/운동 분석", "주간 식사/운동 분석", "월간 식사/운동 분석"};
        for (int index = 0; index < 3; index++) { JsonObject option = new JsonObject(); option.addProperty("period", PERIODS[index]); option.addProperty("label", labels[index]);
            option.addProperty("startDate", STARTS[index]); option.addProperty("endDate", "2026-10-09"); option.addProperty("prompt", prompt(STARTS[index], "2026-10-09")); options.add(option); }
        block.add("analysisOptions", options); blocks.add(block); value.add("blocks", blocks); return value;
    }
    private static JsonObject insightPresentation() {
        return JsonParser.parseString("{\"version\":1,\"blocks\":["
                + "{\"type\":\"RECORD_INSIGHT\",\"title\":\"이번 주 기록\",\"startDate\":\"2026-10-05\",\"endDate\":\"2026-10-09\","
                + "\"evidenceCards\":[{\"category\":\"EXERCISE\",\"title\":\"운동 기록\",\"value\":\"65분\","
                + "\"details\":[\"10/8 · 운동 1일 기록\",\"기록 소모량 443 kcal\"]}],"
                + "\"insight\":{\"headline\":\"저녁 식사와 운동을 함께 살펴봤어요.\","
                + "\"meaning\":\"식사 기록은 이틀이어서 주간 섭취 부족을 단정하지 않았어요.\","
                + "\"evidence\":[\"8일 저녁에는 달걀이 기록돼 있어요.\",\"8일에는 운동 65분이 기록돼 있어요.\"],"
                + "\"nextStep\":\"다음 식사는 평소 먹던 메뉴와 목표를 함께 비교해 골라보세요.\","
                + "\"totalDays\":5,\"foodRecordedDays\":2,\"exerciseRecordedDays\":1,"
                + "\"detailNotes\":[\"기록한 식사만 합산했어요.\",\"미기록일을 실제 섭취나 운동 없음으로 보지 않았어요.\"]}},"
                + "{\"type\":\"ENERGY_TREND\",\"title\":\"기록 비교\",\"startDate\":\"2026-10-05\",\"endDate\":\"2026-10-09\","
                + "\"points\":[{\"date\":\"2026-10-07\",\"foodRecorded\":true,\"exerciseRecorded\":false,\"consumedCalories\":446},"
                + "{\"date\":\"2026-10-08\",\"foodRecorded\":true,\"exerciseRecorded\":true,\"consumedCalories\":1085,\"burnedCalories\":443},"
                + "{\"date\":\"2026-10-09\",\"foodRecorded\":false,\"exerciseRecorded\":false}]}]}").getAsJsonObject();
    }
    private static final class AnalysisFixture extends Dispatcher {
        final CoachHomeFixture home;
        final AtomicInteger posts = new AtomicInteger(), unexpectedWrites = new AtomicInteger();
        final CopyOnWriteArrayList<String> contents = new CopyOnWriteArrayList<>(); final CopyOnWriteArrayList<Long> rooms = new CopyOnWriteArrayList<>();
        final Map<Long, JsonArray> history = new ConcurrentHashMap<>(); final AtomicBoolean hold = new AtomicBoolean();
        final CountDownLatch started = new CountDownLatch(1), released = new CountDownLatch(1);
        final JsonObject presentation = RecordAnalysisChoicesUiTest.presentation();
        volatile JsonObject selectedPresentation;
        volatile String selectedBody;
        AnalysisFixture(CoachHomeFixture home) { this.home = home; JsonArray initial = new JsonArray(); initial.add(message(11, "USER", ENTRY)); initial.add(assistant(12, presentation)); history.put(201L, initial); }
        @Override public MockResponse dispatch(RecordedRequest request) {
            String path = request.getPath().split("\\?")[0]; String method = request.getMethod();
            if (path.matches("/api/members/17/chat/rooms/\\d+/messages")) {
                long room = Long.parseLong(path.split("/")[6]);
                if ("GET".equals(method)) { JsonObject reply = new JsonObject(); reply.add("messages", history.getOrDefault(room, new JsonArray()).deepCopy());
                    reply.addProperty("hasMore", false); reply.add("nextBeforeId", JsonNull.INSTANCE); return json(reply); }
                if ("POST".equals(method)) {
                    JsonObject submitted = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject(); String content = submitted.get("message").getAsString();
                    contents.add(content); rooms.add(room); int index = posts.incrementAndGet();
                    if (hold.get()) { started.countDown(); try { if (!released.await(30, TimeUnit.SECONDS)) return new MockResponse().setResponseCode(503); }
                        catch (InterruptedException error) { Thread.currentThread().interrupt(); return new MockResponse().setResponseCode(503); } }
                    JsonObject user = message(1000 + index * 2L, "USER", content);
                    JsonObject answer = assistant(1001 + index * 2L, ENTRY.equals(content) ? presentation
                            : selectedPresentation == null ? nutrition() : selectedPresentation);
                    if (!ENTRY.equals(content) && selectedBody != null) answer.addProperty("content", selectedBody);
                    JsonArray rows = history.computeIfAbsent(room, unused -> new JsonArray()); synchronized (rows) { rows.add(user); rows.add(answer); }
                    JsonObject result = new JsonObject(); result.add("userMessage", user); result.add("assistantMessage", answer); return json(result);
                }
            }
            if (!"GET".equals(method) && !path.equals("/api/members/17/chat/rooms")) { unexpectedWrites.incrementAndGet(); return new MockResponse().setResponseCode(400); }
            return home.dispatch(request);
        }
        void release() { hold.set(false); released.countDown(); }
        private static JsonObject message(long id, String role, String content) {
            JsonObject value = new JsonObject(); value.addProperty("id", id); value.addProperty("role", role); value.addProperty("content", content);
            value.addProperty("responseStatus", "COMPLETED"); value.addProperty("createdAt", "2026-10-09T03:00:00"); return value;
        }
        private static JsonObject assistant(long id, JsonObject presentation) { JsonObject value = message(id, "ASSISTANT", "분석할 기간을 골라주세요."); value.add("presentation", presentation.deepCopy()); return value; }
        private static JsonObject nutrition() { return JsonParser.parseString("{\"version\":1,\"blocks\":[{\"type\":\"NUTRIENT_PROGRESS\",\"title\":\"기간별 기록 분석\",\"startDate\":\"2026-10-09\",\"endDate\":\"2026-10-09\",\"consumed\":{\"calories\":1500,\"carbohydrate\":180,\"protein\":80,\"fat\":45},\"targets\":{\"calories\":2000,\"carbohydrate\":250,\"protein\":100,\"fat\":66.7}}]}").getAsJsonObject(); }
        private static MockResponse json(JsonObject value) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(value.toString()); }
    }
}
