package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.time.Instant;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import retrofit2.Call;
import static org.junit.Assert.*;

/** Loopback HTTP and synthetic JPEG headers only. Never uploads a user photo or calls a provider. */
public final class FoodVisionGatewayTest {
    @Rule public TemporaryFolder photos = new TemporaryFolder();
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway gateway;

    @Before public void setUp() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore(); seed(17); gateway = gateway(Runnable::run);
    }
    @After public void tearDown() throws Exception { server.shutdown(); }

    @Test public void multipartUsesAccountPathConstantFilenameAndJpegMimeWithoutSaving() throws Exception {
        File photo = jpeg("private-location-original-name.jpeg", 48);
        String before = gateway.currentMember().toString();
        server.enqueue(success()); Result result = new Result();
        gateway.analyzeFoodPhoto(photo, result);
        assertTrue(result.success().has("detections"));
        RecordedRequest request = take();
        assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/food-vision/analyze", request.getPath());
        assertNull(request.getRequestUrl().query());
        assertEquals("Bearer fixture-access-17", request.getHeader("Authorization"));
        assertTrue(request.getHeader("Content-Type").startsWith("multipart/form-data; boundary="));
        byte[] body = request.getBody().readByteArray();
        String multipart = new String(body, java.nio.charset.StandardCharsets.ISO_8859_1);
        assertTrue(multipart.contains("name=\"image\"; filename=\"meal.jpg\""));
        assertTrue(multipart.contains("Content-Type: image/jpeg"));
        assertTrue(multipart.contains("Content-Length: 48"));
        assertFalse(multipart.contains(photo.getName())); assertFalse(multipart.contains(photo.getAbsolutePath()));
        assertFalse(multipart.contains("latitude")); assertFalse(multipart.contains("email"));
        assertEquals(before, gateway.currentMember().toString()); assertEquals(1, server.getRequestCount());
    }

    @Test public void missingEmptyDirectoryAndNonJpegFilesAreRejectedBeforeNetwork() throws Exception {
        File empty = photos.newFile("empty.jpg");
        File notJpeg = photos.newFile("wrong-content.jpg");
        try (FileOutputStream output = new FileOutputStream(notJpeg)) { output.write(new byte[]{1, 2, 3, 4}); }
        for (File invalid : new File[]{null, new File(photos.getRoot(), "missing.jpg"), empty, photos.getRoot(), notJpeg}) {
            Result result = new Result(); gateway.analyzeFoodPhoto(invalid, result);
            ApiError error = result.failure(); assertEquals(400, error.status); assertEquals("FOOD_PHOTO_INVALID", error.code);
            assertFalse(error.message.contains(photos.getRoot().getAbsolutePath()));
        }
        assertEquals(0, server.getRequestCount());
    }

    @Test public void oversizeIsRejectedBeforeOpeningOrUploading() throws Exception {
        File photo = jpeg("oversize.jpeg", HealthGateway.MAX_FOOD_PHOTO_BYTES + 1L);
        Result result = new Result(); gateway.analyzeFoodPhoto(photo, result);
        ApiError error = result.failure(); assertEquals(413, error.status); assertEquals("FOOD_PHOTO_TOO_LARGE", error.code);
        assertEquals(0, server.getRequestCount()); assertTrue(gateway.hasSession());
    }

    @Test public void exactTenMiBBoundaryIsAllowedAndStreamedWithKnownLength() throws Exception {
        File photo = jpeg("boundary.jpeg", HealthGateway.MAX_FOOD_PHOTO_BYTES);
        server.enqueue(success()); Result result = new Result(); gateway.analyzeFoodPhoto(photo, result); result.success();
        RecordedRequest request = take();
        assertTrue(request.getBodySize() > HealthGateway.MAX_FOOD_PHOTO_BYTES);
        assertTrue(request.getBodySize() < HealthGateway.MAX_FOOD_PHOTO_BYTES + 1024);
        assertEquals(Long.toString(request.getBodySize()), request.getHeader("Content-Length"));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void noSessionRejectsBeforePhotoAccessOrNetwork() throws Exception {
        store.clear(); Result result = new Result(); gateway.analyzeFoodPhoto(null, result);
        assertTrue(result.failure().isUnauthorized()); assertEquals(0, server.getRequestCount());
    }

    @Test public void providerAndImageErrorsUseFixedSafeCodesWithoutRawBodyMessages() throws Exception {
        File photo = jpeg("fixture.jpg", 24);
        int[] statuses = {400, 403, 404, 413, 415, 502, 503};
        String[] codes = {"FOOD_PHOTO_INVALID", "FOOD_VISION_FORBIDDEN", "FOOD_VISION_UNAVAILABLE",
                "FOOD_PHOTO_TOO_LARGE", "FOOD_PHOTO_UNSUPPORTED", "FOOD_VISION_INVALID_RESPONSE", "FOOD_VISION_UNAVAILABLE"};
        for (int i = 0; i < statuses.length; i++) {
            server.enqueue(new MockResponse().setResponseCode(statuses[i]).setHeader("Content-Type", "application/json")
                    .setBody("{\"message\":\"DO_NOT_SHOW_RAW_PROVIDER_OR_FILENAME\",\"code\":\"untrusted\"}"));
            Result result = new Result(); gateway.analyzeFoodPhoto(photo, result);
            ApiError error = result.failure(); assertEquals(statuses[i], error.status); assertEquals(codes[i], error.code);
            assertFalse(error.message.contains("DO_NOT_SHOW")); assertFalse(error.message.contains(photo.getName())); take();
        }
        assertEquals(statuses.length, server.getRequestCount()); assertTrue(gateway.hasSession());
    }

    @Test public void retryAfterZeroDoesNotReplayTheProviderUpload() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(503).setHeader("Retry-After", "0")
                .setHeader("Content-Type", "application/json").setBody("{\"message\":\"raw provider failure\"}"));
        Result result = new Result(); gateway.analyzeFoodPhoto(jpeg("fixture.jpg", 16), result);
        assertEquals("FOOD_VISION_UNAVAILABLE", result.failure().code); take(); assertEquals(1, server.getRequestCount());
    }

    @Test public void disconnectedUploadIsNotAutomaticallyRetried() throws Exception {
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        Result result = new Result(); gateway.analyzeFoodPhoto(jpeg("fixture.jpg", 16), result);
        assertEquals("FOOD_VISION_NETWORK_ERROR", result.failure().code); take(); assertEquals(1, server.getRequestCount());
    }

    @Test public void redirectCannotForwardThePhotoOrCredentials() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(307).setHeader("Location", "/not-our-upload"));
        Result result = new Result(); gateway.analyzeFoodPhoto(jpeg("fixture.jpg", 16), result);
        assertEquals(307, result.failure().status); take(); assertEquals(1, server.getRequestCount());
    }

    @Test public void emptySuccessfulBodyGetsASafeAnalysisFailure() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(204));
        Result result = new Result(); gateway.analyzeFoodPhoto(jpeg("fixture.jpg", 16), result);
        assertEquals("FOOD_VISION_INVALID_RESPONSE", result.failure().code); take(); assertEquals(1, server.getRequestCount());
    }

    @Test public void oneUnauthorizedResponseAllowsOnlyExistingSingleRefreshReplay() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(401));
        JsonObject rotated = authentication(17); rotated.addProperty("accessToken", "fixture-rotated-access");
        rotated.addProperty("refreshToken", "fixture-rotated-refresh");
        server.enqueue(new MockResponse().setHeader("Content-Type", "application/json").setBody(rotated.toString()));
        server.enqueue(success()); Result result = new Result(); gateway.analyzeFoodPhoto(jpeg("fixture.jpg", 16), result);
        result.success(); RecordedRequest first = take(); RecordedRequest refresh = take(); RecordedRequest retry = take();
        assertEquals("/api/auth/refresh", refresh.getPath()); assertEquals(first.getPath(), retry.getPath());
        assertEquals("Bearer fixture-rotated-access", retry.getHeader("Authorization"));
        assertArrayEquals(first.getBody().readByteArray(), retry.getBody().readByteArray());
        assertEquals(3, server.getRequestCount());
    }

    @Test public void delayedSuccessIsNotDeliveredToAnotherAccount() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks);
        server.enqueue(success()); Result result = new Result(); gateway.analyzeFoodPhoto(jpeg("fixture.jpg", 16), result);
        take(); Runnable callback = callbacks.take(); seed(18); callback.run();
        assertEquals("SESSION_CHANGED", result.failure().code); assertEquals(18, gateway.memberId());
    }

    @Test public void cancelBeforeQueuedDeliverySuppressesSuccessAndFailure() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks); AtomicInteger delivered = new AtomicInteger();
        HealthGateway.Callback<JsonObject> counter = new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) { delivered.incrementAndGet(); }
            @Override public void onError(ApiError error) { delivered.incrementAndGet(); }
        };
        server.enqueue(success()); Call<?> call = gateway.analyzeFoodPhoto(jpeg("fixture.jpg", 16), counter);
        take(); Runnable callback = callbacks.take(); call.cancel(); callback.run(); assertEquals(0, delivered.get());
        Call<?> invalid = gateway.analyzeFoodPhoto(null, counter); invalid.cancel(); callbacks.take().run();
        assertEquals(0, delivered.get()); assertEquals(1, server.getRequestCount());
    }

    @Test public void fileGrowingAfterValidationCannotExceedTheDeclaredBound() throws Exception {
        File photo = jpeg("fixture.jpg", 16);
        AtomicInteger delivered = new AtomicInteger();
        HealthGateway.Callback<JsonObject> counter = new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) { delivered.incrementAndGet(); }
            @Override public void onError(ApiError error) { delivered.incrementAndGet(); }
        };
        // request().body() is built synchronously, while the asynchronous call is held before I/O.
        synchronized (store) {
            Call<?> call = gateway.analyzeFoodPhoto(photo, counter);
            try (RandomAccessFile file = new RandomAccessFile(photo, "rw")) { file.setLength(HealthGateway.MAX_FOOD_PHOTO_BYTES + 1L); }
            assertThrows(java.io.IOException.class, () -> call.request().body().writeTo(new okio.Buffer()));
            call.cancel();
        }
        assertEquals(0, delivered.get());
    }

    @Test public void sameSizeReplacementCannotUploadANonJpegAfterValidation() throws Exception {
        File photo = jpeg("fixture.jpg", 16);
        synchronized (store) {
            Call<?> call = gateway.analyzeFoodPhoto(photo, new Result());
            try (RandomAccessFile file = new RandomAccessFile(photo, "rw")) { file.seek(0); file.write(new byte[]{1, 2, 3}); }
            assertThrows(java.io.IOException.class, () -> call.request().body().writeTo(new okio.Buffer()));
            call.cancel();
        }
    }

    private File jpeg(String name, long size) throws Exception {
        File photo = photos.newFile(name);
        try (RandomAccessFile file = new RandomAccessFile(photo, "rw")) {
            file.setLength(size); file.seek(0); file.write(new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff});
        }
        return photo;
    }
    private static MockResponse success() {
        return new MockResponse().setHeader("Content-Type", "application/json")
                .setBody("{\"detections\":[{\"detectedName\":\"합성 음식\",\"confidence\":\"HIGH\",\"candidates\":[]}]}");
    }
    private HealthGateway gateway(Executor callbacks) {
        HealthGateway fixture = new HealthGateway(server.url("/").toString(), true, store, callbacks);
        assertTrue("Every upload fixture explicitly agrees to this independent photo purpose", fixture.grantFoodPhotoConsent());
        return fixture;
    }
    private RecordedRequest take() throws Exception { RecordedRequest value = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull(value); return value; }
    private void seed(long id) { store.replace(SessionSnapshot.validate(authentication(id), null)); }
    private static JsonObject authentication(long id) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", true);
        JsonObject response = new JsonObject(); response.add("member", member);
        response.addProperty("accessToken", "fixture-access-" + id); response.addProperty("refreshToken", "fixture-refresh-" + id);
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(600).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return response;
    }
    private static final class Result implements HealthGateway.Callback<JsonObject> {
        final CountDownLatch done = new CountDownLatch(1); volatile JsonObject value; volatile ApiError error;
        @Override public void onSuccess(JsonObject value) { this.value = value; done.countDown(); }
        @Override public void onError(ApiError error) { this.error = error; done.countDown(); }
        JsonObject success() throws Exception { assertTrue(done.await(8, TimeUnit.SECONDS)); assertNull(error); assertNotNull(value); return value; }
        ApiError failure() throws Exception { assertTrue(done.await(8, TimeUnit.SECONDS)); assertNull(value); assertNotNull(error); return error; }
    }
    private static final class QueuedExecutor implements Executor {
        final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        @Override public void execute(Runnable command) { queue.add(command); }
        Runnable take() throws Exception { Runnable value = queue.poll(5, TimeUnit.SECONDS); assertNotNull(value); return value; }
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) { value = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false; value = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false; value = null; return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
    }
}
