package com.daniel.health.morrow.remote;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.Base64;
import android.view.View;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.data.ChatPresentation;
import com.daniel.health.morrow.ui.ChatPresentationView;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/**
 * Opt-in verification against the already signed-in development app and real server.
 * Enable only after human approval to send record aggregates and the existing health profile
 * to the configured AI provider. It creates one verification room and messages, never health
 * records or sign-in/out requests. Normal app navigation may reencrypt the cached member;
 * authentication material is compared separately. Tokens, identifiers, user text, profiles and raw bodies are not logged
 * or exported. No authenticator is installed: a 401 fails without clearing or replacing a session.
 * Pass liveRecordAnalysis=true explicitly; diagOnly=true performs WEEK only without claiming
 * provider success. resumeVerification=true verifies the same completed room without new
 * generation. These modes leave the verification chat available for manual inspection.
 */
@RunWith(AndroidJUnit4.class)
public final class LiveRecordAnalysisVerificationTest {
    public static final String REPORT = "live-record-analysis-verification.json";
    private static final String ENTRY = "식사와 운동 기록을 분석해줘.";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final JsonObject report = new JsonObject();
    private Context context;
    private SessionSnapshot session;
    private HttpUrl origin;
    private OkHttpClient client;
    private ActivityScenario<LiveActivity> appScenario;
    private boolean resumeOnly;
    private final Map<String, String> completedRequests = new LinkedHashMap<>();
    private int lastStatus;

    @Test public void currentAccountCalendarPeriodsMatchIndependentReadsAndPersistWithoutRecordChanges() throws Exception {
        Assume.assumeTrue("Live tests require explicit opt-in", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("liveRecordAnalysis", "false")));
        boolean diagnostic = "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("diagOnly", "false"));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the existing development app is in scope", "com.daniel.health.morrow", context.getPackageName());
        assertEquals("Only the local development server is in scope", "http://10.0.2.2:8080/", BuildConfig.API_BASE_URL);
        assertTrue("A debug app is required", BuildConfig.DEBUG);
        origin = Transport.baseUrl(BuildConfig.API_BASE_URL, true);
        Map<String, ?> originalSessionPreferences = new LinkedHashMap<>(context.getSharedPreferences(
                "morrow_remote_session_v1", Context.MODE_PRIVATE).getAll());
        // Never instantiate AndroidSessionStore here: its invalid-session recovery may clear data.
        // This test-only loader reads the existing ciphertext/key and cannot create or erase either.
        session = readOnlySession();
        assertNotNull("An existing valid sign-in is required; this test never signs in", session);
        assertTrue("Access token has expired; reopen the app normally before running", session.accessExpiresAt > System.currentTimeMillis());
        // Keep the production replay boundary (including 503 Retry-After:0 suppression),
        // but do not install any authenticator or mutable session transport.
        client = Transport.client(false).readTimeout(180, TimeUnit.SECONDS)
                .callTimeout(210, TimeUnit.SECONDS).build();
        resumeOnly = "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("resumeVerification", "false"));
        if (resumeOnly) {
            verifyCompletedHistoryWithoutProvider();
            return;
        }
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDate baselineStart = weekStart.isBefore(monthStart) ? weekStart : monthStart;
        report.addProperty("date", today.toString());
        report.addProperty("mode", diagnostic ? "DIAGNOSTIC_WEEK_ONLY" : "FULL_LIVE_VERIFICATION");
        report.addProperty("providerSuccessRequired", !diagnostic);
        report.addProperty("healthRecordWritesIssued", 0);
        report.addProperty("authenticationWritesIssued", 0);
        JsonArray checks = new JsonArray(); report.add("periods", checks);
        JsonArray failures = new JsonArray(); report.add("failedChecks", failures);
        JsonObject beforeMember = getObject("");
        JsonArray beforeFoods = records("foods", baselineStart, today);
        JsonArray beforeExercises = records("exercises", baselineStart, today);
        JsonArray beforeWeights = records("weights", baselineStart, today);
        try {
            String roomTitle = "기록 분석 적용 검증 · " + today + " · " + UUID.randomUUID().toString().substring(0, 8);
            JsonObject roomRequest = new JsonObject(); roomRequest.addProperty("title", roomTitle);
            JsonObject room = post("chat/rooms", roomRequest);
            assertEquals("A new verification room must be created", 201, lastStatus);
            long roomId = positiveId(room, "id");
            report.addProperty("verificationRoomTitle", roomTitle);
            String roomPath = "chat/rooms/" + roomId + "/messages";
            JsonObject entryRequest = message(ENTRY);
            JsonObject entry = sendAndAwait(roomPath, entryRequest);
            JsonObject entryAssistant = assistant(entry);
            assertEquals("The selection response must complete without provider input", "SUCCEEDED", string(object(entry, "userMessage"), "responseStatus"));
            JsonObject choicePresentation = object(entryAssistant, "presentation");
            assertTrue("The actual server choice card must parse in Android", ChatPresentation.parse(choicePresentation).available());
            Map<String, JsonObject> choices = options(choicePresentation);
            assertEquals("Exactly TODAY, WEEK, MONTH are required", 3, choices.size());
            verifyOption(choices.get("TODAY"), "TODAY", today, today);
            verifyOption(choices.get("WEEK"), "WEEK", weekStart, today);
            verifyOption(choices.get("MONTH"), "MONTH", monthStart, today);
            report.addProperty("selectionDatesVerified", true);
            List<String> periods = new java.util.ArrayList<>(diagnostic ? List.of("WEEK") : List.of("TODAY", "WEEK", "MONTH"));
            if (!diagnostic && onDate(beforeFoods, today).isEmpty() && onDate(beforeExercises, today).isEmpty()) {
                LocalDate observed = observedHistoricalDate(beforeFoods, beforeExercises, today);
                if (observed != null) {
                    JsonObject extra = new JsonObject(); extra.addProperty("startDate", observed.toString());
                    extra.addProperty("prompt", observed + "부터 " + observed + "까지 식사와 운동 기록을 분석해줘.");
                    choices.put("HISTORICAL_DAY", extra); periods.add("HISTORICAL_DAY");
                }
            }
            for (String period : periods) {
                JsonObject option = choices.get(period);
                LocalDate start = LocalDate.parse(string(option, "startDate"));
                LocalDate end = "HISTORICAL_DAY".equals(period) ? start : today;
                JsonObject check = new JsonObject(); checks.add(check);
                check.addProperty("period", period); check.addProperty("startDate", start.toString());
                check.addProperty("endDate", end.toString());
                JsonArray foods = records("foods", start, end);
                JsonArray exercises = records("exercises", start, end);
                check.addProperty("foodRecordCount", foods.size());
                check.addProperty("exerciseRecordCount", exercises.size());
                boolean empty = foods.isEmpty() && exercises.isEmpty();
                check.addProperty("emptyRecords", empty);
                check.add("independentFoodTotals", totals(foods, "calories", "carbohydrate", "protein", "fat"));
                check.add("independentExerciseTotals", totals(exercises, "duration", "caloriesBurned"));
                try {
                    check.addProperty("stage", "SEND_ANALYSIS");
                    JsonObject request = message(string(option, "prompt"));
                    JsonObject reply = sendAndAwait(roomPath, request);
                    check.addProperty("httpStatus", lastStatus);
                    String status = string(object(reply, "userMessage"), "responseStatus");
                    JsonObject answer = reply.has("assistantMessage") && reply.get("assistantMessage").isJsonObject()
                            ? reply.getAsJsonObject("assistantMessage") : null;
                    String content = answer == null ? "" : string(answer, "content");
                    check.addProperty("responseStatus", status);
                    check.addProperty("providerSucceeded", "SUCCEEDED".equals(status) && !empty);
                    check.addProperty("answerCharacterCount", content.length());
                    check.addProperty("answerMentionsFood", content.contains("식사") || content.contains("섭취") || content.contains("식단"));
                    check.addProperty("answerMentionsExercise", content.contains("운동") || content.contains("활동"));
                    if ("SUCCEEDED".equals(status)) {
                        check.addProperty("stage", "VERIFY_PRESENTATION");
                        verifyPresentation(answer, start, end, foods, exercises);
                        check.addProperty("presentationMatchesIndependentRecords", true);
                        if (empty) {
                            assertTrue("Empty records must be identified, not manufactured as actual inactivity", content.contains("저장된 식사·운동 기록이 없어요"));
                            check.addProperty("emptyRecordNoticeVerified", true);
                        } else {
                            assertTrue("Nonempty analysis must mention diet", check.get("answerMentionsFood").getAsBoolean());
                            assertTrue("Nonempty analysis must mention exercise", check.get("answerMentionsExercise").getAsBoolean());
                            assertTrue("Nonempty analysis needs actual explanatory text", content.length() >= 50);
                            verifyExplanation(content, start, end, foods, exercises, check);
                        }
                    } else if (!diagnostic) {
                        fail("A live period analysis failed instead of returning a valid answer");
                    }
                    check.addProperty("stage", "VERIFY_HISTORY");
                    JsonObject history = getObject(roomPath + "?size=20");
                    verifyStored(history, reply);
                    check.addProperty("historySnapshotMatches", true);
                    if ("SUCCEEDED".equals(status)) {
                        check.addProperty("stage", "VERIFY_IDEMPOTENCY");
                        JsonObject replay = post(roomPath, request);
                        assertEquals("Completed requests must replay without provider work", 200, lastStatus);
                        assertTrue("An idempotent replay must preserve the same response", reply.equals(replay));
                        JsonObject replayHistory = getObject(roomPath + "?size=20");
                        assertTrue("Idempotency must not add duplicate messages", history.equals(replayHistory));
                        check.addProperty("idempotencyVerified", true);
                    } else check.addProperty("idempotencyNotAttemptedForFailedAnalysis", true);
                    if (!diagnostic && "SUCCEEDED".equals(status)) {
                        check.addProperty("stage", "VERIFY_REOPENED_APP_GUI");
                        verifyReopenedAppGui(roomId, positiveId(answer, "id"), period,
                                ChatPresentation.parse(object(answer, "presentation")).available());
                        check.addProperty("reopenedAppHistoryVerified", true);
                        check.addProperty("actualGuiSnapshot", "live-record-analysis-" + period.toLowerCase(java.util.Locale.ROOT) + ".png");
                    }
                    check.addProperty("stage", "COMPLETE");
                    check.addProperty("checksPassed", true);
                } catch (AssertionError failure) {
                    check.addProperty("lastHttpStatus", lastStatus);
                    check.addProperty("checksPassed", false);
                    failures.add(period);
                } finally {
                    boolean unchanged = foods.equals(records("foods", start, end))
                            && exercises.equals(records("exercises", start, end));
                    check.addProperty("independentRecordsUnchanged", unchanged);
                    if (!unchanged) failures.add(period + "_RECORDS_CHANGED");
                }
            }
        } catch (AssertionError unexpected) {
            report.addProperty("terminalCheckFailed", true);
            failures.add("SETUP_OR_CHOICE_CHECK");
        } finally {
            if (appScenario != null) appScenario.close();
            boolean unchanged = beforeMember.equals(getObject(""))
                    && beforeFoods.equals(records("foods", baselineStart, today))
                    && beforeExercises.equals(records("exercises", baselineStart, today))
                    && beforeWeights.equals(records("weights", baselineStart, today));
            report.addProperty("profileAndAllHealthRecordsUnchanged", unchanged);
            if (!unchanged) failures.add("HEALTH_RECORDS_CHANGED");
            boolean sessionUnchanged = sameAuthentication(session, readOnlySession());
            boolean storageChanged = !originalSessionPreferences.equals(context.getSharedPreferences(
                    "morrow_remote_session_v1", Context.MODE_PRIVATE).getAll());
            report.addProperty("authenticationSessionUnchanged", sessionUnchanged);
            report.addProperty("encryptedStorageBytesChanged", storageChanged);
            report.addProperty("normalMemberCacheReencrypted", storageChanged && sessionUnchanged);
            if (!sessionUnchanged) failures.add("AUTHENTICATION_SESSION_CHANGED");
            report.addProperty("verificationPassed", failures.isEmpty());
            writeSafeReport();
            client.connectionPool().evictAll();
        }
        assertTrue("Live verification failed; inspect the safe cache report for affected periods", failures.isEmpty());
    }

    private JsonObject sendAndAwait(String roomPath, JsonObject request) {
        JsonObject value = post(roomPath, request);
        JsonObject user = object(value, "userMessage");
        long userMessageId = positiveId(user, "id");
        long until = SystemClock.uptimeMillis() + 180_000;
        while ("PENDING".equals(string(user, "responseStatus")) && SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(750);
            value = getObject(roomPath + "/" + userMessageId + "/status");
            user = object(value, "userMessage");
        }
        assertFalse("Live analysis did not settle within its bounded wait", "PENDING".equals(string(user, "responseStatus")));
        return value;
    }

    private JsonArray records(String resource, LocalDate start, LocalDate end) {
        JsonElement value = exchange("GET", resource + "?startDate=" + start + "&endDate=" + end, null);
        assertTrue("Independent record reads must return arrays", value.isJsonArray());
        JsonArray records = value.getAsJsonArray();
        for (JsonElement item : records) {
            LocalDate day = LocalDate.parse(string(item.getAsJsonObject(), "date"));
            assertTrue("Independent read returned a record outside its requested period", !day.isBefore(start) && !day.isAfter(end));
        }
        return records;
    }

    private JsonObject getObject(String suffix) { return exchange("GET", suffix, null).getAsJsonObject(); }
    private JsonObject post(String suffix, JsonObject body) { return exchange("POST", suffix, body).getAsJsonObject(); }

    private JsonElement exchange(String method, String suffix, JsonObject body) {
        String path = suffix.split("\\?", 2)[0];
        boolean allowed = "GET".equals(method) && (path.isEmpty() || List.of("foods", "exercises", "weights", "chat/rooms").contains(path)
                || path.matches("chat/rooms/[1-9][0-9]*/messages(?:/[1-9][0-9]*/status)?"))
                || "POST".equals(method) && (path.equals("chat/rooms") || path.matches("chat/rooms/[1-9][0-9]*/messages"));
        assertTrue("This live test may only read health data and create its own chat", allowed);
        if (resumeOnly && "POST".equals(method)) {
            assertTrue("Resume mode never creates a room or generates a new reply", path.matches("chat/rooms/[1-9][0-9]*/messages")
                    && body != null && completedRequests.containsKey(string(body, "clientRequestId"))
                    && completedRequests.get(string(body, "clientRequestId")).equals(string(body, "message")));
        }
        assertTrue("The original access token expired; normal app refresh is required", session.accessExpiresAt > System.currentTimeMillis());
        assertTrue("The original session must remain valid", session.sameTokens(readOnlySession()));
        HttpUrl url = origin.resolve("api/members/" + session.memberId + (suffix.isEmpty() ? "" : "/" + suffix));
        assertNotNull("Invalid scoped URL", url);
        assertTrue("Credentials may only go to the configured local server", Transport.sameOrigin(origin, url));
        Request.Builder builder = new Request.Builder().url(url).header("Authorization", "Bearer " + session.accessToken);
        if ("POST".equals(method)) builder.post(RequestBody.create(body.toString(), JSON)); else builder.get();
        try (Response response = client.newCall(builder.build()).execute()) {
            lastStatus = response.code();
            assertTrue("Live scoped request failed with HTTP " + lastStatus + "; session was left unchanged", response.isSuccessful());
            assertNotNull("Live response body is missing", response.body());
            String raw = response.body().string();
            try { return JsonParser.parseString(raw); }
            catch (RuntimeException malformed) { throw new AssertionError("Live response was not valid JSON; raw body was not logged"); }
        } catch (IOException failure) {
            throw new AssertionError("Live request did not complete; " + failure.getClass().getSimpleName());
        }
    }

    private static JsonObject message(String content) {
        JsonObject body = new JsonObject(); body.addProperty("message", content);
        body.addProperty("clientRequestId", UUID.randomUUID().toString()); return body;
    }

    private static Map<String, JsonObject> options(JsonObject presentation) {
        Map<String, JsonObject> choices = new LinkedHashMap<>();
        JsonArray blocks = presentation.getAsJsonArray("blocks");
        assertEquals("The choice response has one block", 1, blocks.size());
        JsonObject block = blocks.get(0).getAsJsonObject();
        assertEquals("RECORD_ANALYSIS_OPTIONS", string(block, "type"));
        for (JsonElement value : block.getAsJsonArray("analysisOptions")) {
            JsonObject option = value.getAsJsonObject();
            assertNull("Duplicate period choice", choices.put(string(option, "period"), option));
        }
        return choices;
    }

    private static void verifyOption(JsonObject option, String period, LocalDate start, LocalDate end) {
        assertNotNull("The requested period choice is missing", option);
        assertEquals(period, string(option, "period"));
        assertEquals(start.toString(), string(option, "startDate"));
        assertEquals(end.toString(), string(option, "endDate"));
        assertEquals(start + "부터 " + end + "까지 식사와 운동 기록을 분석해줘.", string(option, "prompt"));
    }

    private static void verifyPresentation(JsonObject answer, LocalDate start, LocalDate end, JsonArray foods, JsonArray exercises) {
        JsonObject presentation = object(answer, "presentation");
        boolean shouldRender = !start.equals(end) || List.of("calories", "carbohydrate", "protein", "fat")
                .stream().anyMatch(field -> sum(foods, field) != null);
        assertEquals("Unknown daily intake should stay text-only; known data must render", shouldRender, ChatPresentation.parse(presentation).available());
        JsonArray blocks = presentation.getAsJsonArray("blocks");
        assertEquals("The exact period analysis has one data block", 1, blocks.size());
        JsonObject block = blocks.get(0).getAsJsonObject();
        assertEquals(start.toString(), string(block, "startDate"));
        assertEquals(end.toString(), string(block, "endDate"));
        if (start.equals(end)) {
            assertEquals("NUTRIENT_PROGRESS", string(block, "type"));
            JsonObject consumed = object(block, "consumed");
            for (String field : List.of("calories", "carbohydrate", "protein", "fat"))
                sameMeasurement(sum(foods, field), consumed.get(field), field);
        } else {
            assertEquals("ENERGY_TREND", string(block, "type"));
            JsonArray points = block.getAsJsonArray("points");
            assertEquals(ChronoUnit.DAYS.between(start, end) + 1, points.size());
            for (int index = 0; index < points.size(); index++) {
                LocalDate date = start.plusDays(index); JsonObject point = points.get(index).getAsJsonObject();
                assertEquals(date.toString(), string(point, "date"));
                JsonArray foodDay = onDate(foods, date), exerciseDay = onDate(exercises, date);
                assertEquals(!foodDay.isEmpty(), point.get("foodRecorded").getAsBoolean());
                assertEquals(!exerciseDay.isEmpty(), point.get("exerciseRecorded").getAsBoolean());
                sameMeasurement(sum(foodDay, "calories"), point.get("consumedCalories"), "consumedCalories");
                sameMeasurement(sum(exerciseDay, "caloriesBurned"), point.get("burnedCalories"), "burnedCalories");
                for (String field : List.of("carbohydrate", "protein", "fat")) sameMeasurement(sum(foodDay, field), point.get(field), field);
            }
        }
    }

    private static void verifyStored(JsonObject history, JsonObject reply) {
        JsonArray stored = history.getAsJsonArray("messages");
        for (String kind : List.of("userMessage", "assistantMessage")) {
            if (!reply.has(kind) || reply.get(kind).isJsonNull()) continue;
            JsonObject expected = object(reply, kind); long id = positiveId(expected, "id");
            boolean found = false;
            for (JsonElement item : stored) {
                JsonObject candidate = item.getAsJsonObject();
                if (positiveId(candidate, "id") == id) {
                    assertTrue("Stored message and presentation must match the completed response", candidate.equals(expected));
                    found = true;
                }
            }
            assertTrue("The completed message must be retrievable from the same room", found);
        }
    }

    private static JsonArray onDate(JsonArray records, LocalDate date) {
        JsonArray result = new JsonArray();
        for (JsonElement item : records) if (date.toString().equals(string(item.getAsJsonObject(), "date"))) result.add(item);
        return result;
    }

    /** Read-only replica of the persisted envelope format, not the production recovery path. */
    private SessionSnapshot readOnlySession() {
        try {
            String encrypted = context.getSharedPreferences("morrow_remote_session_v1", Context.MODE_PRIVATE)
                    .getString("encrypted_session", null);
            if (encrypted == null || encrypted.isEmpty()) throw new IllegalStateException();
            ByteBuffer payload = ByteBuffer.wrap(Base64.decode(encrypted, Base64.NO_WRAP));
            if (payload.remaining() < 4) throw new IllegalStateException();
            int ivLength = payload.getInt();
            if (ivLength != 12 || payload.remaining() <= ivLength + 16) throw new IllegalStateException();
            byte[] iv = new byte[ivLength]; payload.get(iv);
            byte[] ciphertext = new byte[payload.remaining()]; payload.get(ciphertext);
            KeyStore keys = KeyStore.getInstance("AndroidKeyStore"); keys.load(null);
            java.security.Key existing = keys.getKey("morrow_remote_session_aes_v1", null);
            if (!(existing instanceof SecretKey)) throw new IllegalStateException();
            Cipher decrypt = Cipher.getInstance("AES/GCM/NoPadding");
            decrypt.init(Cipher.DECRYPT_MODE, existing, new GCMParameterSpec(128, iv));
            decrypt.updateAAD(("morrow-session-v1|" + origin).getBytes(StandardCharsets.UTF_8));
            String json = new String(decrypt.doFinal(ciphertext), StandardCharsets.UTF_8);
            SessionSnapshot snapshot = new com.google.gson.Gson().fromJson(json, SessionSnapshot.class);
            if (snapshot == null || snapshot.memberId <= 0 || snapshot.member == null
                    || snapshot.sessionKey == null || snapshot.sessionKey.isEmpty()
                    || !validToken(snapshot.accessToken) || !validToken(snapshot.refreshToken)
                    || snapshot.refreshExpiresAt <= System.currentTimeMillis()) throw new IllegalStateException();
            return snapshot;
        } catch (Exception invalid) {
            // No key creation/deletion, preference edit, refresh, logout, raw body or credential output.
            throw new AssertionError("Existing secure session is unavailable; it was not changed");
        }
    }

    private static boolean validToken(String token) {
        if (token == null || token.isEmpty() || token.length() > 16_384) return false;
        for (int index = 0; index < token.length(); index++) if (token.charAt(index) <= 32 || token.charAt(index) >= 127) return false;
        return true;
    }

    private static LocalDate observedHistoricalDate(JsonArray foods, JsonArray exercises, LocalDate today) {
        LocalDate latest = null;
        for (JsonArray rows : List.of(foods, exercises)) for (JsonElement row : rows) {
            LocalDate date = LocalDate.parse(string(row.getAsJsonObject(), "date"));
            if (date.isBefore(today) && (latest == null || date.isAfter(latest))) latest = date;
        }
        return latest;
    }

    private void verifyReopenedAppGui(long room, long assistantId, String period, boolean hasGraphics) {
        assertTrue("A valid session is required before normal app navigation", session.sameTokens(readOnlySession()));
        if (appScenario == null) appScenario = ActivityScenario.launch(LiveActivity.class);
        AtomicBoolean ready = new AtomicBoolean();
        long until = SystemClock.uptimeMillis() + 20_000;
        while (!ready.get() && SystemClock.uptimeMillis() < until) {
            appScenario.onActivity(activity -> {
                LiveState state = new ViewModelProvider(activity).get(LiveState.class);
                ready.set(!state.loading && !state.unauthorized && state.member != null);
            });
            if (!ready.get()) SystemClock.sleep(40);
        }
        assertTrue("The existing signed-in app must load before reopening history", ready.get());
        appScenario.onActivity(activity -> {
            activity.findViewById(android.R.id.content).findViewWithTag("nav-coach").performClick();
            LiveState state = new ViewModelProvider(activity).get(LiveState.class);
            state.openChat(room, "기록 분석 확인");
        });
        ready.set(false); until = SystemClock.uptimeMillis() + 20_000;
        while (!ready.get() && SystemClock.uptimeMillis() < until) {
            appScenario.onActivity(activity -> {
                LiveState state = new ViewModelProvider(activity).get(LiveState.class);
                ready.set(!state.chatLoading && state.chatError.isEmpty()
                        && activity.findViewById(android.R.id.content).findViewWithTag("chat-message-" + assistantId) != null);
            });
            if (!ready.get()) SystemClock.sleep(40);
        }
        assertTrue("The actual saved analysis must reopen in the same room", ready.get());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        appScenario.onActivity(activity -> {
            View root = activity.findViewById(android.R.id.content);
            View message = root.findViewWithTag("chat-message-" + assistantId);
            View graphics = message.findViewWithTag(ChatPresentationView.TAG);
            if (!hasGraphics) {
                assertNull("No fabricated nutrient chart may be displayed for an unknown day", graphics);
                graphics = root.findViewWithTag("chat-block-RECORD_ANALYSIS_OPTIONS");
            } else assertNotNull("The stored actual analysis GUI must display", graphics);
            assertNotNull("The stored choice card remains visible in the room", root.findViewWithTag("chat-analysis-TODAY"));
            assertNotNull("A safe numeric GUI snapshot is required", graphics);
            assertTrue("The actual GUI has completed layout", graphics.getWidth() > 0 && graphics.getHeight() > 0);
            // Capture only the numeric widget/choice card, never the private assistant explanation.
            Bitmap image = Bitmap.createBitmap(graphics.getWidth(), graphics.getHeight(), Bitmap.Config.ARGB_8888);
            try {
                graphics.draw(new Canvas(image));
                try (FileOutputStream file = new FileOutputStream(new File(context.getCacheDir(),
                        "live-record-analysis-" + period.toLowerCase(java.util.Locale.ROOT) + ".png"))) {
                    assertTrue("GUI screenshot must save", image.compress(Bitmap.CompressFormat.PNG, 100, file));
                } catch (IOException error) { throw new AssertionError("Numeric GUI snapshot could not be saved"); }
            } finally { image.recycle(); }
        });
    }

    /** Inspect the private explanation in memory; export only factual pass flags and claim counts. */
    private static void verifyExplanation(String content, LocalDate start, LocalDate end, JsonArray foods,
                                          JsonArray exercises, JsonObject check) {
        boolean range = mentionsDate(content, start) && mentionsDate(content, end);
        check.addProperty("explanationUsesExactPeriod", range);
        assertTrue("The explanation must identify the exact requested range", range);
        String normalized = content.replaceAll("(?<=\\d),(?=\\d)", "");
        check.addProperty("explanationIncludesFoodCalorieTotal", mentionsNumber(normalized, sum(foods, "calories")));
        check.addProperty("explanationIncludesExerciseDurationTotal", mentionsNumber(normalized, sum(exercises, "duration")));
        check.addProperty("explanationIncludesBurnedCalorieTotal", mentionsNumber(normalized, sum(exercises, "caloriesBurned")));
        int explicitClaims = 0;
        Matcher claim = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*(kcal|분)").matcher(normalized);
        while (claim.find()) {
            String prefix = normalized.substring(Math.max(0, claim.start() - 70), claim.start());
            int breakAt = Math.max(prefix.lastIndexOf('\n'), prefix.lastIndexOf('。'));
            prefix = prefix.substring(breakAt + 1);
            if (!(prefix.contains("총") || prefix.contains("합계") || prefix.contains("전체")) || prefix.contains("목표") || prefix.contains("평균")) continue;
            BigDecimal expected = null;
            if ("분".equals(claim.group(2)) && prefix.contains("운동")) expected = sum(exercises, "duration");
            else if ("kcal".equals(claim.group(2))) {
                int intake = Math.max(prefix.lastIndexOf("섭취"), prefix.lastIndexOf("식사"));
                int burned = Math.max(prefix.lastIndexOf("소모"), prefix.lastIndexOf("운동"));
                if (intake >= 0 && intake > burned) expected = sum(foods, "calories");
                else if (burned >= 0) expected = sum(exercises, "caloriesBurned");
            }
            if (expected != null) {
                explicitClaims++;
                assertTrue("An explicitly claimed period total must match independent records",
                        expected.compareTo(new BigDecimal(claim.group(1))) == 0);
            }
        }
        check.addProperty("explicitPeriodTotalsChecked", explicitClaims);
        check.addProperty("explicitPeriodTotalsVerified", explicitClaims > 0);
        boolean hasMissingDates = ChronoUnit.DAYS.between(start, end) + 1 > recordedDates(foods)
                || ChronoUnit.DAYS.between(start, end) + 1 > recordedDates(exercises);
        boolean caveat = Pattern.compile("기록.{0,18}(없|누락|비어|미기록|저장|확인|한 날|된 날)|미기록|누락|기록되지").matcher(content).find();
        check.addProperty("missingDateCaveatRequired", hasMissingDates);
        check.addProperty("missingDateCaveatPresent", caveat);
        boolean fabricatedAbsence = fabricatedAbsence(content);
        check.addProperty("noInventedActualInactivity", !fabricatedAbsence);
        assertFalse("Missing app entries must not be treated as actual absence of food or exercise", fabricatedAbsence);
        if (hasMissingDates) assertTrue("Missing record dates need an app-record caveat", caveat);
    }

    private static int recordedDates(JsonArray records) {
        java.util.Set<String> dates = new java.util.HashSet<>();
        for (JsonElement row : records) dates.add(string(row.getAsJsonObject(), "date"));
        return dates.size();
    }
    private static boolean mentionsDate(String content, LocalDate date) {
        for (String representation : List.of(date.toString(), date.getMonthValue() + "/" + date.getDayOfMonth(),
                String.format(java.util.Locale.ROOT, "%02d/%02d", date.getMonthValue(), date.getDayOfMonth()),
                date.getMonthValue() + "월 " + date.getDayOfMonth() + "일", date.getMonthValue() + "월" + date.getDayOfMonth() + "일"))
            if (Pattern.compile("(?<![0-9])" + Pattern.quote(representation) + "(?![0-9])").matcher(content).find()) return true;
        return false;
    }
    private static boolean mentionsNumber(String content, BigDecimal number) {
        if (number == null) return false;
        Matcher match = Pattern.compile("(?<![0-9.])([0-9]+(?:\\.[0-9]+)?)(?![0-9.])").matcher(content);
        while (match.find()) if (number.compareTo(new BigDecimal(match.group(1))) == 0) return true;
        return false;
    }

    private static boolean fabricatedAbsence(String content) {
        Matcher absence = Pattern.compile("먹지\\s*않|식사를?\\s*안\\s*(했|한|먹)|운동을?\\s*(하지\\s*않|안\\s*(했|한))").matcher(content);
        while (absence.find()) {
            int before = Math.max(0, absence.start() - 80), after = Math.min(content.length(), absence.end() + 100);
            String context = content.substring(before, after);
            // A caution that missing records do NOT imply inactivity is not an inactivity claim.
            boolean negatedCaveat = Pattern.compile("뜻.{0,15}(아니|않|없)|의미.{0,15}(아니|않|없)|단정.{0,15}(없|않|아니)|판단.{0,15}(없|않)|알\\s*수\\s*없").matcher(context).find();
            if (!negatedCaveat) return true;
        }
        return false;
    }

    private static boolean sameAuthentication(SessionSnapshot first, SessionSnapshot second) {
        return first != null && second != null && first.memberId == second.memberId
                && first.sessionKey.equals(second.sessionKey) && first.accessToken.equals(second.accessToken)
                && first.refreshToken.equals(second.refreshToken) && first.accessExpiresAt == second.accessExpiresAt
                && first.refreshExpiresAt == second.refreshExpiresAt
                && first.menuComparisonConsentVersion == second.menuComparisonConsentVersion;
    }

    /** Resume validates already successful saved messages; it cannot create a new provider request. */
    private void verifyCompletedHistoryWithoutProvider() throws IOException {
        JsonObject previous;
        try (java.io.InputStreamReader source = new java.io.InputStreamReader(
                new java.io.FileInputStream(new File(context.getCacheDir(), REPORT)), StandardCharsets.UTF_8)) {
            previous = JsonParser.parseReader(source).getAsJsonObject();
        }
        assertEquals("A full existing run is required before resume", "FULL_LIVE_VERIFICATION", string(previous, "mode"));
        LocalDate today = LocalDate.parse(string(previous, "date"));
        assertEquals("Resume must keep the original calendar date", LocalDate.now(ZoneId.of("Asia/Seoul")), today);
        LocalDate start = today.withDayOfMonth(1);
        JsonArray beforeFoods = records("foods", start, today), beforeExercises = records("exercises", start, today);
        JsonArray beforeWeights = records("weights", start, today); JsonObject beforeMember = getObject("");
        Map<String, ?> beforeEncrypted = new LinkedHashMap<>(context.getSharedPreferences(
                "morrow_remote_session_v1", Context.MODE_PRIVATE).getAll());
        report.addProperty("date", today.toString()); report.addProperty("mode", "RESUME_SUCCESSFUL_SAVED_ANALYSES_NO_PROVIDER");
        report.addProperty("additionalProviderRequestsIssued", 0); report.addProperty("healthRecordWritesIssued", 0);
        report.addProperty("authenticationWritesIssued", 0); report.addProperty("originalProviderRunRetained", true);
        report.addProperty("originalVerificationPassed", previous.get("verificationPassed").getAsBoolean());
        report.add("originalFailedChecks", previous.getAsJsonArray("failedChecks").deepCopy());
        report.addProperty("authenticationBaseline", "AFTER_NORMAL_APP_REFRESH");
        JsonArray checks = new JsonArray(); report.add("periods", checks);
        JsonArray failures = new JsonArray(); report.add("failedChecks", failures);
        long room = 0; JsonObject savedHistory = null;
        for (JsonElement candidate : getObject("chat/rooms?size=30").getAsJsonArray("rooms")) {
            if (!string(previous, "verificationRoomTitle").equals(string(candidate.getAsJsonObject(), "title"))) continue;
            long id = positiveId(candidate.getAsJsonObject(), "id");
            JsonObject history = getObject("chat/rooms/" + id + "/messages?size=20");
            boolean matches = true;
            for (JsonElement oldCheck : previous.getAsJsonArray("periods")) {
                JsonObject check = oldCheck.getAsJsonObject();
                String prompt = string(check, "startDate") + "부터 " + string(check, "endDate") + "까지 식사와 운동 기록을 분석해줘.";
                boolean found = false;
                for (JsonElement message : history.getAsJsonArray("messages")) {
                    JsonObject value = message.getAsJsonObject();
                    if ("USER".equals(string(value, "role")) && prompt.equals(string(value, "content"))
                            && "SUCCEEDED".equals(string(value, "responseStatus"))) found = true;
                }
                matches &= found;
            }
            if (matches) { room = id; savedHistory = history; break; }
        }
        assertNotNull("Existing successful verification history must be available; no replacement room is created", savedHistory);
        final long roomId = room; final String roomPath = "chat/rooms/" + roomId + "/messages";
        try {
            JsonArray messages = savedHistory.getAsJsonArray("messages");
            for (JsonElement item : messages) {
                JsonObject value = item.getAsJsonObject();
                if ("ASSISTANT".equals(string(value, "role")) && value.has("presentation") && value.get("presentation").isJsonObject()) {
                    JsonObject snapshot = value.getAsJsonObject("presentation");
                    if (snapshot.getAsJsonArray("blocks").get(0).getAsJsonObject().get("type").getAsString().equals("RECORD_ANALYSIS_OPTIONS")) {
                        Map<String, JsonObject> options = options(snapshot);
                        verifyOption(options.get("TODAY"), "TODAY", today, today);
                        verifyOption(options.get("WEEK"), "WEEK", today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), today);
                        verifyOption(options.get("MONTH"), "MONTH", today.withDayOfMonth(1), today);
                        report.addProperty("selectionDatesVerified", true);
                    }
                }
            }
            for (JsonElement old : previous.getAsJsonArray("periods")) {
                JsonObject check = old.getAsJsonObject().deepCopy(); checks.add(check);
                check.remove("lastHttpStatus"); check.addProperty("stage", "VERIFY_SAVED_RESPONSE");
                String period = string(check, "period");
                LocalDate from = LocalDate.parse(string(check, "startDate")), to = LocalDate.parse(string(check, "endDate"));
                JsonArray foods = records("foods", from, to), exercises = records("exercises", from, to);
                String prompt = from + "부터 " + to + "까지 식사와 운동 기록을 분석해줘.";
                try {
                    JsonObject user = null, answer = null;
                    for (int index = 0; index + 1 < messages.size(); index++) {
                        JsonObject item = messages.get(index).getAsJsonObject();
                        if ("USER".equals(string(item, "role")) && prompt.equals(string(item, "content"))) {
                            user = item; answer = messages.get(index + 1).getAsJsonObject(); break;
                        }
                    }
                    assertNotNull("Saved successful user request is required", user);
                    assertNotNull("Saved assistant answer is required", answer);
                    assertEquals("Never retry an incomplete or failed generation in resume mode", "SUCCEEDED", string(user, "responseStatus"));
                    assertEquals("ASSISTANT", string(answer, "role"));
                    verifyPresentation(answer, from, to, foods, exercises);
                    boolean empty = foods.isEmpty() && exercises.isEmpty();
                    if (!empty) verifyExplanation(string(answer, "content"), from, to, foods, exercises, check);
                    JsonObject reply = new JsonObject(); reply.add("userMessage", user); reply.add("assistantMessage", answer);
                    verifyStored(savedHistory, reply); check.addProperty("historySnapshotMatches", true);
                    String uuid = string(user, "clientRequestId"); completedRequests.put(uuid, prompt);
                    JsonObject request = new JsonObject(); request.addProperty("message", prompt); request.addProperty("clientRequestId", uuid);
                    JsonObject replay = post(roomPath, request);
                    assertEquals("A previously completed request only replays", 200, lastStatus);
                    assertTrue("Completed replay must not alter persisted answers", reply.equals(replay));
                    assertTrue("Completed replay must not add messages", savedHistory.equals(getObject(roomPath + "?size=20")));
                    check.addProperty("idempotencyVerified", true);
                    verifyReopenedAppGui(roomId, positiveId(answer, "id"), period, ChatPresentation.parse(object(answer, "presentation")).available());
                    check.addProperty("reopenedAppHistoryVerified", true);
                    check.addProperty("actualGuiSnapshot", "live-record-analysis-" + period.toLowerCase(java.util.Locale.ROOT) + ".png");
                    check.addProperty("checksPassed", true); check.addProperty("stage", "COMPLETE_FROM_SAVED_REPLY");
                } catch (AssertionError failure) {
                    check.addProperty("checksPassed", false); check.addProperty("lastHttpStatus", lastStatus); failures.add(period);
                }
                boolean unchanged = foods.equals(records("foods", from, to)) && exercises.equals(records("exercises", from, to));
                check.addProperty("independentRecordsUnchanged", unchanged); if (!unchanged) failures.add(period + "_RECORDS_CHANGED");
            }
        } finally {
            if (appScenario != null) appScenario.close();
            boolean unchanged = beforeMember.equals(getObject("")) && beforeFoods.equals(records("foods", start, today))
                    && beforeExercises.equals(records("exercises", start, today)) && beforeWeights.equals(records("weights", start, today));
            report.addProperty("profileAndAllHealthRecordsUnchanged", unchanged); if (!unchanged) failures.add("HEALTH_RECORDS_CHANGED");
            boolean authUnchanged = sameAuthentication(session, readOnlySession());
            boolean storageChanged = !beforeEncrypted.equals(context.getSharedPreferences("morrow_remote_session_v1", Context.MODE_PRIVATE).getAll());
            report.addProperty("authenticationSessionUnchanged", authUnchanged); if (!authUnchanged) failures.add("AUTH_SESSION_CHANGED");
            report.addProperty("encryptedStorageBytesChanged", storageChanged);
            report.addProperty("normalMemberCacheReencrypted", storageChanged && authUnchanged);
            report.addProperty("verificationPassed", failures.isEmpty()); writeSafeReport(); client.connectionPool().evictAll();
        }
        assertTrue("Saved-analysis verification failed; inspect the safe report", failures.isEmpty());
    }

    private static BigDecimal sum(JsonArray records, String field) {
        if (records.isEmpty()) return null;
        BigDecimal sum = BigDecimal.ZERO;
        for (JsonElement item : records) {
            JsonElement value = item.getAsJsonObject().get(field);
            if (value == null || value.isJsonNull()) return null;
            sum = sum.add(value.getAsBigDecimal());
        }
        return sum;
    }

    private static JsonObject totals(JsonArray records, String... fields) {
        JsonObject result = new JsonObject();
        for (String field : fields) { BigDecimal value = sum(records, field);
            if (value == null) result.add(field, JsonNull.INSTANCE); else result.addProperty(field, value); }
        return result;
    }

    private static void sameMeasurement(BigDecimal expected, JsonElement actual, String field) {
        if (expected == null) assertTrue("Missing " + field + " must stay unknown, never zero", actual == null || actual.isJsonNull());
        else { assertTrue("Observed " + field + " must be present", actual != null && !actual.isJsonNull());
            assertTrue("The chart must equal the independent record sum for " + field,
                    expected.subtract(actual.getAsBigDecimal()).abs().compareTo(new BigDecimal("0.00001")) <= 0); }
    }

    private static JsonObject assistant(JsonObject reply) { return object(reply, "assistantMessage"); }
    private static JsonObject object(JsonObject value, String field) {
        assertTrue("Expected a structured live response field", value.has(field) && value.get(field).isJsonObject());
        return value.getAsJsonObject(field);
    }
    private static String string(JsonObject value, String field) {
        assertTrue("Expected a textual live response field", value.has(field) && !value.get(field).isJsonNull());
        return value.get(field).getAsString();
    }
    private static long positiveId(JsonObject value, String field) {
        assertTrue("A server-generated identifier is required", value.has(field) && !value.get(field).isJsonNull());
        long result = value.get(field).getAsLong(); assertTrue("The server identifier must be positive", result > 0); return result;
    }
    private void writeSafeReport() throws IOException {
        byte[] json = new GsonBuilder().setPrettyPrinting().create().toJson(report).getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), REPORT))) { output.write(json); }
    }
}
