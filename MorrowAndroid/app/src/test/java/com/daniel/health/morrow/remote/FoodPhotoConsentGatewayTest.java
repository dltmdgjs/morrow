package com.daniel.health.morrow.remote;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import java.io.File;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.time.Instant;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import retrofit2.Call;

/** Independent photo permission at the real HTTP boundary. Synthetic accounts/JPEG bytes and loopback only. */
public final class FoodPhotoConsentGatewayTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private MockWebServer server;
    private MemorySessions sessions;
    private FoodPhotoConsentStore.Memory consents;
    private HealthGateway gateway;

    @Before public void setUp() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        sessions = new MemorySessions(); seed(17); consents = new FoodPhotoConsentStore.Memory();
        gateway = gateway(Runnable::run, consents);
    }
    @After public void tearDown() throws Exception { server.shutdown(); }

    @Test public void absentWithdrawnAndOtherVersionRejectBeforeFileAccessOrNetwork() throws Exception {
        for (int version : new int[]{0, -1, HealthGateway.FOOD_PHOTO_CONSENT_VERSION + 1}) {
            consents.write(base(), 17, version);
            Result<JsonObject> result = new Result<>();
            gateway.analyzeFoodPhoto(null, result);
            assertEquals("FOOD_PHOTO_CONSENT_REQUIRED", result.failure().code);
            assertFalse(gateway.hasFoodPhotoConsent()); assertTrue(gateway.hasSession());
        }
        assertEquals(0, server.getRequestCount());
    }

    @Test public void legacyDiningPermissionsAndFreshFourArgumentConstructorNeverGrantPhotoTransmission() throws Exception {
        sessions.replace(sessions.current().withMenuComparisonConsent(HealthGateway.MENU_COMPARISON_CONSENT_VERSION)
                .withMealGuidanceConsent(HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION));
        HealthGateway legacy = new HealthGateway(base(), true, sessions, Runnable::run);
        assertTrue(legacy.hasMenuComparisonConsent()); assertTrue(legacy.hasMealGuidanceConsent());
        assertFalse(legacy.hasFoodPhotoConsent());
        Result<JsonObject> result = new Result<>(); legacy.analyzeFoodPhoto(jpeg(), result);
        assertEquals("FOOD_PHOTO_CONSENT_REQUIRED", result.failure().code);
        assertEquals(0, server.getRequestCount());
    }

    @Test public void explicitGrantAllowsOnlyTheExistingImageMultipartAndNoRecordWrite() throws Exception {
        assertTrue(gateway.grantFoodPhotoConsent()); server.enqueue(success());
        Result<JsonObject> result = new Result<>(); gateway.analyzeFoodPhoto(jpeg(), result); result.success();
        RecordedRequest request = take();
        assertEquals("/api/members/17/food-vision/analyze", request.getPath()); assertEquals("POST", request.getMethod());
        assertNotNull(request.getHeader("Authorization"));
        String body = request.getBody().readUtf8();
        assertTrue(body.contains("name=\"image\"; filename=\"meal.jpg\""));
        assertFalse(body.contains("foodPhotoConsent")); assertFalse(body.contains("menuComparison"));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void theActualHttpBoundaryRejectsEvenATypedApiCallThatOmitsThePurposeScope() throws Exception {
        assertTrue(gateway.grantFoodPhotoConsent());
        java.lang.reflect.Field field = HealthGateway.class.getDeclaredField("api"); field.setAccessible(true);
        HealthApi api = (HealthApi) field.get(gateway); CountDownLatch done = new CountDownLatch(1);
        AtomicInteger failures = new AtomicInteger(), successes = new AtomicInteger();
        Call<JsonObject> call = api.analyzeFoodPhoto(17,
                okhttp3.MultipartBody.Part.createFormData("image", "meal.jpg", okhttp3.RequestBody.create(
                        okhttp3.MediaType.get("image/jpeg"), new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff})),
                sessions.current(), null);
        call.enqueue(new retrofit2.Callback<JsonObject>() {
            @Override public void onResponse(Call<JsonObject> issued, retrofit2.Response<JsonObject> response) { successes.incrementAndGet(); done.countDown(); }
            @Override public void onFailure(Call<JsonObject> issued, Throwable failure) { failures.incrementAndGet(); done.countDown(); }
        });
        assertTrue(done.await(5, TimeUnit.SECONDS)); assertEquals(1, failures.get()); assertEquals(0, successes.get());
        assertEquals(0, server.getRequestCount());
    }

    @Test public void logoutReloginAndGatewayRecreationRememberOnlyTheSameAccountAndBaseUrl() throws Exception {
        assertTrue(gateway.grantFoodPhotoConsent()); BooleanSupplier previousRequest = gateway.foodPhotoConsentValidity();
        server.enqueue(new MockResponse().setResponseCode(204)); Result<Void> signedOut = new Result<>();
        gateway.logout(signedOut); signedOut.success(); assertEquals("/api/auth/logout", take().getPath());
        assertFalse(gateway.hasFoodPhotoConsent()); assertFalse(previousRequest.getAsBoolean());
        assertEquals(HealthGateway.FOOD_PHOTO_CONSENT_VERSION, consents.read(base(), 17));
        server.enqueue(json(authentication(17))); Result<JsonObject> signedIn = new Result<>();
        gateway.login("fixture@example.invalid", "synthetic-password", signedIn); signedIn.success();
        assertEquals("/api/auth/login", take().getPath()); assertTrue(gateway.hasFoodPhotoConsent());
        assertFalse(previousRequest.getAsBoolean());
        gateway = gateway(Runnable::run, consents); assertTrue(gateway.hasFoodPhotoConsent());
        seed(18); assertFalse(gateway.hasFoodPhotoConsent()); seed(17); assertTrue(gateway.hasFoodPhotoConsent());
        String otherEnvironment = server.url("/").newBuilder()
                .port(server.getPort() == 65535 ? 65534 : server.getPort() + 1).build().toString();
        HealthGateway otherServer = new HealthGateway(otherEnvironment, true, sessions, Runnable::run, consents);
        assertFalse(otherServer.hasFoodPhotoConsent());
    }

    @Test public void staleDialogScopeCannotGrantOrRevokePermissionForAReplacementAccount() {
        assertTrue(gateway.grantFoodPhotoConsent()); BooleanSupplier oldSession = gateway.sessionValidity();
        seed(18);
        assertFalse(gateway.grantFoodPhotoConsent(oldSession)); assertFalse(gateway.revokeFoodPhotoConsent(oldSession));
        assertEquals(0, consents.read(base(), 18));
        assertEquals(HealthGateway.FOOD_PHOTO_CONSENT_VERSION, consents.read(base(), 17));
        assertEquals(0, server.getRequestCount());
    }

    @Test public void revokeBeforeNetworkExchangeCancelsTheUploadAndTheBodyCannotEmitImageBytes() throws Exception {
        assertTrue(gateway.grantFoodPhotoConsent()); File photo = jpeg();
        synchronized (sessions) {
            Call<?> call = gateway.analyzeFoodPhoto(photo, new Result<>());
            assertTrue(gateway.revokeFoodPhotoConsent());
            Buffer body = new Buffer();
            assertThrows(java.io.IOException.class, () -> call.request().body().writeTo(body));
            assertEquals(-1, body.snapshot().indexOf(okio.ByteString.of((byte) 0xff, (byte) 0xd8, (byte) 0xff)));
            assertTrue(call.isCanceled());
        }
        assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS)); assertEquals(0, server.getRequestCount());
    }

    @Test public void revokeDuringStreamingStopsBeforeTheNextImageChunk() throws Exception {
        assertTrue(gateway.grantFoodPhotoConsent());
        synchronized (sessions) {
            Call<?> call = gateway.analyzeFoodPhoto(jpeg(), new Result<>());
            okhttp3.MultipartBody multipart = (okhttp3.MultipartBody) call.request().body();
            AtomicInteger checks = new AtomicInteger();
            okio.BufferedSink sink = okio.Okio.buffer(new okio.ForwardingSink(new Buffer()) {
                @Override public void write(Buffer source, long byteCount) throws java.io.IOException {
                    super.write(source, byteCount);
                    if (checks.getAndIncrement() == 0) gateway.revokeFoodPhotoConsent();
                }
            });
            // The direct image body is large enough to flush the first segment.
            assertThrows(java.io.IOException.class, () -> multipart.part(0).body().writeTo(sink));
            assertFalse(gateway.hasFoodPhotoConsent()); call.cancel();
        }
        assertEquals(0, server.getRequestCount());
    }

    @Test public void queuedResultCannotReviveAfterWithdrawalAndANewGrant() throws Exception {
        QueuedExecutor queue = new QueuedExecutor(); gateway = gateway(queue, consents);
        assertTrue(gateway.grantFoodPhotoConsent()); AtomicInteger delivered = new AtomicInteger();
        server.enqueue(success()); gateway.analyzeFoodPhoto(jpeg(), counter(delivered)); take();
        Runnable previousReply = queue.take();
        assertTrue(gateway.revokeFoodPhotoConsent()); assertTrue(gateway.grantFoodPhotoConsent());
        previousReply.run(); assertEquals(0, delivered.get()); assertTrue(gateway.hasFoodPhotoConsent());
    }

    @Test public void imageChunksUseCheapGenerationChecksRatherThanDecryptingTheLedgerForEveryChunk() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        FoodPhotoConsentStore counted = new FoodPhotoConsentStore() {
            @Override public int read(String base, long member) { reads.incrementAndGet(); return consents.read(base, member); }
            @Override public void write(String base, long member, int version) { consents.write(base, member, version); }
        };
        gateway = gateway(Runnable::run, counted); assertTrue(gateway.grantFoodPhotoConsent());
        synchronized (sessions) {
            Call<?> call = gateway.analyzeFoodPhoto(jpeg(), new Result<>());
            okhttp3.MultipartBody multipart = (okhttp3.MultipartBody) call.request().body();
            int before = reads.get(); multipart.part(0).body().writeTo(new Buffer());
            assertEquals("Full persistent checks run before the image body and its first bytes, not per 8 KiB chunk", 2, reads.get() - before);
            call.cancel();
        }
        assertEquals(0, server.getRequestCount());
    }

    @Test public void withdrawalDuringRefreshPreventsASecondImageExchange() throws Exception {
        CountDownLatch refreshing = new CountDownLatch(1), release = new CountDownLatch(1);
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                if ("/api/auth/refresh".equals(request.getPath())) {
                    refreshing.countDown(); release.await(5, TimeUnit.SECONDS);
                    JsonObject rotated = authentication(17); rotated.addProperty("accessToken", "rotated-access");
                    rotated.addProperty("refreshToken", "rotated-refresh"); return json(rotated);
                }
                return new MockResponse().setResponseCode(401);
            }
        });
        assertTrue(gateway.grantFoodPhotoConsent()); Call<?> call = gateway.analyzeFoodPhoto(jpeg(), new Result<>());
        try {
            assertEquals("/api/members/17/food-vision/analyze", take().getPath());
            assertTrue(refreshing.await(5, TimeUnit.SECONDS)); assertEquals("/api/auth/refresh", take().getPath());
            assertTrue(gateway.revokeFoodPhotoConsent()); release.countDown();
            assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS)); assertTrue(call.isCanceled());
            assertEquals(2, server.getRequestCount());
        } finally { release.countDown(); call.cancel(); }
    }

    @Test public void withdrawingPhotoConsentDoesNotCancelOrReplayAnIndependentRecordSave() throws Exception {
        CountDownLatch saving = new CountDownLatch(1), release = new CountDownLatch(1);
        JsonObject record = new JsonObject(); record.addProperty("id", 700); record.addProperty("foodMasterId", 7);
        record.addProperty("date", "2026-11-07"); record.addProperty("mealType", "LUNCH"); record.addProperty("amount", "125.50");
        JsonArray records = new JsonArray(); records.add(record);
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                if ("POST".equals(request.getMethod()) && "/api/members/17/foods/from-master/batch".equals(request.getPath())) {
                    saving.countDown(); release.await(5, TimeUnit.SECONDS);
                    return new MockResponse().setResponseCode(201).setHeader("Content-Type", "application/json").setBody(records.toString());
                }
                return new MockResponse().setResponseCode(400);
            }
        });
        assertTrue(gateway.grantFoodPhotoConsent()); BooleanSupplier photoScope = gateway.foodPhotoConsentValidity();
        JsonObject item = new JsonObject(); item.addProperty("foodMasterId", 7); item.addProperty("amount", "125.50");
        JsonArray items = new JsonArray(); items.add(item); JsonObject body = new JsonObject();
        body.addProperty("date", "2026-11-07"); body.addProperty("mealType", "LUNCH"); body.add("items", items);
        Result<JsonArray> result = new Result<>(); Call<?> save = gateway.createFoodsFromMasterBatch(body, result);
        try {
            assertTrue(saving.await(5, TimeUnit.SECONDS));
            RecordedRequest request = take(); assertEquals("/api/members/17/foods/from-master/batch", request.getPath());
            assertEquals(body, com.google.gson.JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject());
            assertTrue(gateway.revokeFoodPhotoConsent()); assertFalse(photoScope.getAsBoolean());
            assertFalse("Withdrawing photo transmission cannot cancel an independent record save", save.isCanceled());
            release.countDown(); assertEquals(records, result.success());
            assertFalse(save.isCanceled()); assertTrue(gateway.hasSession()); assertFalse(gateway.hasFoodPhotoConsent());
            assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS));
            assertEquals("Neither withdrawal nor save completion may send an additional request", 1, server.getRequestCount());
        } finally { release.countDown(); save.cancel(); }
    }

    @Test public void failedPhotoPersistenceBlocksOnlyPhotoAndCannotClearLoginOrDiningChoices() {
        sessions.replace(sessions.current().withMenuComparisonConsent(HealthGateway.MENU_COMPARISON_CONSENT_VERSION)
                .withMealGuidanceConsent(HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION));
        FaultyConsents faulty = new FaultyConsents(); gateway = gateway(Runnable::run, faulty);
        assertTrue(gateway.grantFoodPhotoConsent()); String sessionKey = sessions.current().sessionKey;
        faulty.failWrites = true; assertFalse(gateway.revokeFoodPhotoConsent());
        assertFalse(gateway.hasFoodPhotoConsent()); assertTrue(gateway.hasSession());
        assertEquals(sessionKey, sessions.current().sessionKey);
        assertTrue(gateway.hasMenuComparisonConsent()); assertTrue(gateway.hasMealGuidanceConsent());
        gateway = gateway(Runnable::run, faulty); assertFalse(gateway.hasFoodPhotoConsent());
        assertEquals(0, server.getRequestCount());
    }

    @Test public void unavailablePhotoReadsFailClosedWithoutClearingTheSessionOrOtherPurposeGrants() throws Exception {
        sessions.replace(sessions.current().withMenuComparisonConsent(HealthGateway.MENU_COMPARISON_CONSENT_VERSION)
                .withMealGuidanceConsent(HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION));
        FaultyConsents faulty = new FaultyConsents(); gateway = gateway(Runnable::run, faulty);
        assertTrue(gateway.grantFoodPhotoConsent()); faulty.failReads = true;
        assertFalse(gateway.hasFoodPhotoConsent()); Result<JsonObject> denied = new Result<>();
        gateway.analyzeFoodPhoto(null, denied); assertEquals("FOOD_PHOTO_CONSENT_REQUIRED", denied.failure().code);
        assertTrue(gateway.hasSession()); assertTrue(gateway.hasMenuComparisonConsent()); assertTrue(gateway.hasMealGuidanceConsent());
        faulty.failReads = false; assertFalse("An unavailable read does not silently revive an old grant", gateway.hasFoodPhotoConsent());
        assertTrue(gateway.grantFoodPhotoConsent()); assertEquals(0, server.getRequestCount());
    }

    @Test public void observerRunsOnlyForChangesAndAnUnsubscribedQueuedListenerCannotTouchAView() throws Exception {
        QueuedExecutor queue = new QueuedExecutor(); gateway = gateway(queue, consents);
        AtomicInteger observed = new AtomicInteger(); Runnable remove = gateway.observeFoodPhotoConsent(observed::incrementAndGet);
        assertTrue(gateway.grantFoodPhotoConsent()); Runnable pending = queue.take(); remove.run(); pending.run();
        assertEquals(0, observed.get());
        remove = gateway.observeFoodPhotoConsent(observed::incrementAndGet);
        assertTrue(gateway.revokeFoodPhotoConsent()); queue.take().run(); assertEquals(1, observed.get());
        remove.run(); assertTrue(gateway.grantFoodPhotoConsent()); assertEquals(1, observed.get());
        assertNull(queue.queue.poll(100, TimeUnit.MILLISECONDS));
    }

    private HealthGateway gateway(Executor executor, FoodPhotoConsentStore ledger) {
        return new HealthGateway(base(), true, sessions, executor, ledger);
    }
    private String base() { return server.url("/").toString(); }
    private void seed(long memberId) { sessions.replace(SessionSnapshot.validate(authentication(memberId), null)); }
    private File jpeg() throws Exception {
        File file = files.newFile();
        try (RandomAccessFile bytes = new RandomAccessFile(file, "rw")) {
            bytes.setLength(24_000); bytes.seek(0); bytes.write(new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff});
        }
        return file;
    }
    private RecordedRequest take() throws Exception { RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull(request); return request; }
    private static MockResponse success() { JsonObject body = new JsonObject(); body.add("detections", new com.google.gson.JsonArray()); return json(body); }
    private static MockResponse json(JsonObject body) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString()); }
    private static JsonObject authentication(long id) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", true);
        JsonObject body = new JsonObject(); body.add("member", member); body.addProperty("accessToken", "synthetic-access-" + id);
        body.addProperty("refreshToken", "synthetic-refresh-" + id); body.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(600).toString());
        body.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return body;
    }
    private static HealthGateway.Callback<JsonObject> counter(AtomicInteger delivered) {
        return new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) { delivered.incrementAndGet(); }
            @Override public void onError(ApiError error) { delivered.incrementAndGet(); }
        };
    }
    private static final class Result<T> implements HealthGateway.Callback<T> {
        private final CountDownLatch ready = new CountDownLatch(1); private T value; private ApiError error;
        @Override public void onSuccess(T value) { this.value = value; ready.countDown(); }
        @Override public void onError(ApiError error) { this.error = error; ready.countDown(); }
        T success() throws Exception { assertTrue(ready.await(8, TimeUnit.SECONDS)); assertNull(error); return value; }
        ApiError failure() throws Exception { assertTrue(ready.await(8, TimeUnit.SECONDS)); assertNotNull(error); return error; }
    }
    private static final class QueuedExecutor implements Executor {
        final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        @Override public void execute(Runnable task) { queue.add(task); }
        Runnable take() throws Exception { Runnable task = queue.poll(5, TimeUnit.SECONDS); assertNotNull(task); return task; }
    }
    private static final class FaultyConsents implements FoodPhotoConsentStore {
        private final FoodPhotoConsentStore.Memory delegate = new FoodPhotoConsentStore.Memory(); boolean failWrites, failReads;
        @Override public int read(String base, long member) {
            if (failReads) throw new IllegalStateException("synthetic read failure"); return delegate.read(base, member);
        }
        @Override public void write(String base, long member, int version) {
            if (failWrites) { delegate.write(base, member, 0); throw new IllegalStateException("synthetic persistence failure"); }
            delegate.write(base, member, version);
        }
    }
    private static final class MemorySessions implements SessionStore {
        private SessionSnapshot current;
        @Override public synchronized SessionSnapshot current() { return current; }
        @Override public synchronized void replace(SessionSnapshot next) { current = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (current == null || !current.sameTokens(expected)) return false; current = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (current == null || !current.sameTokens(expected)) return false; current = null; return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot before = current; current = null; return before; }
    }
}
