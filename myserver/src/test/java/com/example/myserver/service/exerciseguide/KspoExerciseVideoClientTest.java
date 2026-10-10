package com.example.myserver.service.exerciseguide;

import com.example.myserver.config.ExerciseGuideProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static com.example.myserver.service.exerciseguide.ExerciseVideoProviderException.Code.*;
import static org.assertj.core.api.Assertions.*;

/** Entirely offline: all HTTP interactions use a loopback fixture and fabricated credentials. */
class KspoExerciseVideoClientTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> query = new AtomicReference<>();
    private final MutableClock clock = new MutableClock();
    private HttpServer server;
    private ExecutorService executor;
    private volatile String payload = "";
    private volatile int status = 200;
    private volatile long delay;

    @BeforeEach void start() throws Exception {
        payload = envelope(List.of(item("스쿼트", "https://nfa.kspo.or.kr/media/squat.mp4")));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            query.set(exchange.getRequestURI().getRawQuery());
            try {
                if (delay > 0) Thread.sleep(delay);
                byte[] body = payload.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Location", endpoint().toString());
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        server.start();
    }

    @AfterEach void stop() { server.stop(0); executor.shutdownNow(); }

    @Test void sendsExactlyOnceEncodedDecodingKeyAndOnlyTheExerciseQuery() {
        var settings = settings();
        settings.setServiceKey("fixture+A/B==");
        var results = client(settings).search("  팔굽혀펴기 & 스트레칭  ");
        assertThat(results).hasSize(1);
        assertThat(query.get()).contains("serviceKey=fixture%2BA%2FB%3D%3D")
                .doesNotContain("%252B", "memberId", "calorie", "weight");
        var parameters = parameters(query.get());
        assertThat(parameters).containsExactlyInAnyOrderEntriesOf(Map.of(
                "serviceKey", "fixture+A/B==", "pageNo", "1", "numOfRows", "8",
                "resultType", "json", "trng_nm", "팔굽혀펴기 & 스트레칭"));
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void mapsOfficialMetadataAndKeepsAbsentFieldsNull() throws Exception {
        payload = envelope(List.of(Map.ofEntries(
                Map.entry("trng_nm", "스쿼트"), Map.entry("vdo_ttl_nm", "올바른 스쿼트"),
                Map.entry("file_url", "https://nfa.kspo.or.kr/media/squat.mp4"),
                Map.entry("vdo_desc", "무릎 정렬을 확인하세요.\n천천히 반복합니다."),
                Map.entry("img_file_url", "http://nfa.kspo.or.kr/media/thumb%2Fone.jpg?name=a%26b"),
                Map.entry("vdo_len", 45), Map.entry("trng_mscl_part", "하체"),
                Map.entry("tool_nm", "맨몸"), Map.entry("set_cnt_nm", "2세트"),
                Map.entry("rptt_tcnt_nm", "10회")), item("팔굽혀펴기", "https://cdn.example.com/pushup.mp4")));
        var results = client(settings()).search("스쿼트");
        var full = results.get(0);
        assertThat(full.exerciseName()).isEqualTo("스쿼트");
        assertThat(full.title()).isEqualTo("올바른 스쿼트");
        assertThat(full.description()).isEqualTo("무릎 정렬을 확인하세요.\n천천히 반복합니다.");
        assertThat(full.duration()).isEqualTo("45");
        assertThat(full.bodyPart()).isEqualTo("하체");
        assertThat(full.equipment()).isEqualTo("맨몸");
        assertThat(full.sets()).isEqualTo("2세트");
        assertThat(full.repetitions()).isEqualTo("10회");
        assertThat(full.imageUrl()).isEqualTo("http://nfa.kspo.or.kr/media/thumb%2Fone.jpg?name=a%26b");
        assertThat(full.source()).isEqualTo("국민체력100");
        assertThat(full.sourceUrl()).isEqualTo("https://www.data.go.kr/data/15108846/openapi.do");
        var partial = results.get(1);
        assertThat(partial.title()).isEqualTo("팔굽혀펴기");
        assertThat(partial.description()).isNull();
        assertThat(partial.imageUrl()).isNull();
        assertThat(partial.duration()).isNull();
        assertThat(partial.bodyPart()).isNull();
        assertThat(partial.equipment()).isNull();
        assertThat(partial.sets()).isNull();
        assertThat(partial.repetitions()).isNull();
        assertThatThrownBy(() -> results.clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void joinsProviderDirectoryAndSeparateVideoAndImageFileNames() throws Exception {
        payload = envelope(List.of(Map.of(
                "trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                "file_nm", "0AUDLJ08S_00248.mp4",
                "img_file_url", "http://openapi.kspo.or.kr/web/image/",
                "img_file_nm", "0AUDLJ08S_00248.jpg")));

        var results = client(settings()).search("스쿼트");

        assertThat(results).hasSize(1);
        assertThat(results.get(0).videoUrl()).isEqualTo(
                "http://openapi.kspo.or.kr/web/video/0AUDLJ08S_00248.mp4");
        assertThat(results.get(0).imageUrl()).isEqualTo(
                "http://openapi.kspo.or.kr/web/image/0AUDLJ08S_00248.jpg");
    }

    @Test void differentFileNamesUnderOneDirectoryRemainDifferentVideos() throws Exception {
        payload = envelope(List.of(
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "0AUDLJ08S_00248.mp4"),
                Map.of("trng_nm", "팔굽혀펴기", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "0AUDLJ08S_00249.mp4"),
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "0AUDLJ08S_00248.mp4")));

        var results = client(settings()).search("스쿼트");

        assertThat(results).extracting(video -> video.videoUrl()).containsExactly(
                "http://openapi.kspo.or.kr/web/video/0AUDLJ08S_00248.mp4",
                "http://openapi.kspo.or.kr/web/video/0AUDLJ08S_00249.mp4");
    }

    @Test void completeMediaUrlsStayUnchangedWithoutAppendingSeparateFileNames() throws Exception {
        String video = "https://nfa.kspo.or.kr/media/squat%20basic.mp4?download=1&file=a%26b";
        String image = "http://nfa.kspo.or.kr/media/thumb%2Fone.jpg?name=a%26b";
        payload = envelope(List.of(Map.of(
                "trng_nm", "스쿼트", "file_url", video, "file_nm", "another.mp4",
                "img_file_url", image, "img_file_nm", "another.jpg")));

        var results = client(settings()).search("스쿼트");

        assertThat(results).hasSize(1);
        assertThat(results.get(0).videoUrl()).isEqualTo(video);
        assertThat(results.get(0).imageUrl()).isEqualTo(image);
    }

    @Test void directoriesMissingFileNamesAndNonMediaPagesCannotBecomeVideoCards() throws Exception {
        payload = envelope(List.of(
                item("스쿼트", "http://openapi.kspo.or.kr/web/video/"),
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", ""),
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "no-extension"),
                item("스쿼트", "https://openapi.kspo.or.kr/web/index.html"),
                item("스쿼트", "https://openapi.kspo.or.kr/web/view.do?id=248"),
                item("스쿼트", "https://openapi.kspo.or.kr/api/videos"),
                Map.of("trng_nm", "스쿼트", "file_url", "https://nfa.kspo.or.kr/media/squat.mp4",
                        "img_file_url", "http://openapi.kspo.or.kr/web/image/")));

        var results = client(settings()).search("스쿼트");

        assertThat(results).hasSize(1);
        assertThat(results.get(0).videoUrl()).isEqualTo("https://nfa.kspo.or.kr/media/squat.mp4");
        assertThat(results.get(0).imageUrl()).isNull();
    }

    @Test void unsafeSeparateFileNamesCannotEscapeTheProviderDirectory() throws Exception {
        var items = new java.util.ArrayList<Map<String, Object>>();
        for (String fileName : List.of("../squat.mp4", "..\\squat.mp4", "nested/squat.mp4",
                "nested\\squat.mp4", "/squat.mp4", "//other.example.org/squat.mp4",
                "https://other.example.org/squat.mp4", "%2e%2e%2fsquat.mp4",
                "nested%2Fsquat.mp4", "nested%2fsquat.mp4", "nested%5Csquat.mp4",
                "squat\nvideo.mp4", "squat\tvideo.mp4", "squat" + (char) 0 + "video.mp4",
                "squat%0Avideo.mp4", "squat%00video.mp4", "squat.mp4?redirect=elsewhere",
                "squat.mp4#fragment")) {
            items.add(Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                    "file_nm", fileName));
        }
        payload = envelope(items);

        assertThat(client(settings()).search("스쿼트")).isEmpty();
    }

    @Test void separateFileNamesEncodeKoreanAndSpacesOnceWhilePreservingValidEscapes() throws Exception {
        String encodedVideo = "%EC%8A%A4%EC%BF%BC%ED%8A%B8%20%EA%B8%B0%EB%B3%B8%20%EC%9E%90%EC%84%B8.mp4";
        String encodedImage = "%EC%8A%A4%EC%BF%BC%ED%8A%B8%20%EC%8D%B8%EB%84%A4%EC%9D%BC.jpg";
        payload = envelope(List.of(
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "스쿼트 기본%20자세.mp4",
                        "img_file_url", "http://openapi.kspo.or.kr/web/image/",
                        "img_file_nm", "스쿼트 썸네일.jpg"),
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", encodedVideo)));

        var results = client(settings()).search("스쿼트");

        assertThat(results).hasSize(1);
        assertThat(results.get(0).videoUrl()).isEqualTo("http://openapi.kspo.or.kr/web/video/" + encodedVideo)
                .doesNotContain("%2520", "%25EC");
        assertThat(results.get(0).imageUrl()).isEqualTo("http://openapi.kspo.or.kr/web/image/" + encodedImage);
    }

    @Test void separateFileNamesCannotExposeTheRawOrEncodedCredential() throws Exception {
        var properties = settings();
        properties.setServiceKey("fixture+A==");
        payload = envelope(List.of(
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "fixture+A==.mp4"),
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "fixture%2BA%3D%3D.mp4"),
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "fixture%2bA%3d%3d.mp4"),
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "safe.mp4", "img_file_url", "http://openapi.kspo.or.kr/web/image/",
                        "img_file_nm", "fixture%2BA%3D%3D.jpg"),
                Map.of("trng_nm", "스쿼트", "file_url", "http://openapi.kspo.or.kr/web/video/",
                        "file_nm", "safe-lowercase.mp4", "img_file_url", "http://openapi.kspo.or.kr/web/image/",
                        "img_file_nm", "fixture%2bA%3d%3d.jpg")));

        var results = client(properties).search("스쿼트");

        assertThat(results).extracting(video -> video.videoUrl()).containsExactly(
                "http://openapi.kspo.or.kr/web/video/safe.mp4",
                "http://openapi.kspo.or.kr/web/video/safe-lowercase.mp4");
        assertThat(results).allSatisfy(video -> assertThat(video.imageUrl()).isNull());
        assertThat(json.writeValueAsString(results)).doesNotContain(
                "fixture+A==", "fixture%2BA%3D%3D", "fixture%2bA%3d%3d");
    }

    @Test void acceptsSingletonArrayAndSerializedJsonWrappersWithoutInventingMetadata() throws Exception {
        for (Object items : List.of(Map.of("item", item("스쿼트", "https://cdn.example.com/a.mp4")),
                List.of(item("스쿼트", "https://cdn.example.com/a.mp4")),
                json.writeValueAsString(Map.of("item", List.of(item("스쿼트", "https://cdn.example.com/a.mp4")))))) {
            payload = json.writeValueAsString(Map.of("response", json.writeValueAsString(Map.of(
                    "header", Map.of("resultCode", "00"), "body", json.writeValueAsString(Map.of("items", items))))));
            assertThat(client(settings()).search("스쿼트")).hasSize(1);
        }
        payload = json.writeValueAsString(Map.of("header", Map.of("resultCode", 0),
                "body", Map.of("items", Map.of("item", item("스쿼트", "https://cdn.example.com/a.mp4")))));
        assertThat(client(settings()).search("스쿼트")).hasSize(1);
    }

    @Test void handlesKnownEmptyRepresentationsAndNoDataCode() throws Exception {
        for (Object items : List.of("", Map.of(), List.of(), Map.of("item", ""), Map.of("item", List.of()))) {
            payload = json.writeValueAsString(Map.of("response", Map.of("header", Map.of("resultCode", "00"),
                    "body", Map.of("items", items))));
            assertThat(client(settings()).search("스쿼트")).isEmpty();
        }
        payload = "{\"response\":{\"header\":{\"resultCode\":\"00\"},\"body\":{\"items\":null}}}";
        assertThat(client(settings()).search("스쿼트")).isEmpty();
        payload = "{\"response\":{\"header\":{\"resultCode\":\"03\",\"resultMsg\":\"NODATA_ERROR\"}}}";
        assertThat(client(settings()).search("스쿼트")).isEmpty();
    }

    @ParameterizedTest @ValueSource(strings = {"{}", "null", "[]", "not-json", "{\"response\":\"broken\"}",
            "{\"response\":{\"header\":{\"resultCode\":\"00\"},\"body\":{\"items\":12}}}"})
    void rejectsMalformedResponsesSafely(String malformed) {
        payload = malformed;
        assertFailure(client(settings()), PROVIDER_UNAVAILABLE);
    }

    @Test void mapsJsonAndXmlGatewayAuthenticationAndLimitErrorsWithoutReflectingMessages() throws Exception {
        Map<String, ExerciseVideoProviderException.Code> codes = Map.of("20", PROVIDER_AUTH,
                "30", PROVIDER_AUTH, "31", PROVIDER_AUTH, "22", PROVIDER_LIMIT, "23", PROVIDER_LIMIT, "05", PROVIDER_UNAVAILABLE);
        for (var entry : codes.entrySet()) {
            payload = json.writeValueAsString(Map.of("response", Map.of("header", Map.of(
                    "resultCode", entry.getKey(), "resultMsg", "fixture-not-real-key sensitive gateway message"))));
            assertFailure(client(settings()), entry.getValue());
            payload = "<OpenAPI_ServiceResponse><cmmMsgHeader><errMsg>fixture-not-real-key</errMsg>"
                    + "<returnReasonCode>" + entry.getKey() + "</returnReasonCode></cmmMsgHeader></OpenAPI_ServiceResponse>";
            assertFailure(client(settings()), entry.getValue());
        }
        payload = "<!DOCTYPE error [<!ENTITY ex SYSTEM 'file:///etc/passwd'>]><error>&ex;</error>";
        assertFailure(client(settings()), PROVIDER_UNAVAILABLE);
    }

    @Test void mapsHttpFailuresAndNeverFollowsRedirects() {
        for (var entry : Map.of(401, PROVIDER_AUTH, 403, PROVIDER_AUTH, 429, PROVIDER_LIMIT,
                302, PROVIDER_UNAVAILABLE, 500, PROVIDER_UNAVAILABLE).entrySet()) {
            int before = requests.get();
            status = entry.getKey();
            payload = "fixture-not-real-key private provider body";
            assertFailure(client(settings()), entry.getValue());
            assertThat(requests.get()).isEqualTo(before + 1);
        }
    }

    @Test void missingAndDisabledConfigurationsNeverContactTheProvider() {
        var disabled = settings();
        disabled.setEnabled(false);
        assertThat(client(disabled).isConfigured()).isFalse();
        assertThat(client(disabled).search("스쿼트")).isEmpty();
        for (String missing : new String[] {null, "", "  "}) {
            var empty = settings();
            empty.setServiceKey(missing);
            assertThat(client(empty).isConfigured()).isFalse();
            assertThat(client(empty).search("스쿼트")).isEmpty();
        }
        assertThat(client(new ExerciseGuideProperties()).search("스쿼트")).isEmpty();
        assertThat(requests.get()).isZero();
    }

    @Test void rejectsEmptyOrOversizedInputWithoutRequests() {
        var client = client(settings());
        for (String value : new String[] {null, "", "  ", "x".repeat(101), "squat\u0000secret"}) {
            assertThat(client.search(value)).isEmpty();
        }
        assertThat(requests.get()).isZero();
    }

    @Test void boundsResponseBodyAndTimeWithSanitizedFailures() {
        var settings = settings();
        settings.setRequestTimeout(Duration.ofMillis(150));
        delay = 800;
        long start = System.nanoTime();
        assertFailure(client(settings), PROVIDER_UNAVAILABLE);
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(700);
        delay = 0;
        payload = "x".repeat(BoundedExerciseVideoBody.MAX_BYTES + 1);
        assertFailure(client(settings()), PROVIDER_UNAVAILABLE);
    }

    @Test void cachesNormalizedQueriesAndEmptyResultsUntilTtlExpiry() throws Exception {
        var settings = settings();
        settings.setCacheTtl(Duration.ofSeconds(2));
        var client = client(settings);
        assertThat(client.search("  스쿼트  ")).hasSize(1);
        assertThat(client.search("스쿼트")).hasSize(1);
        assertThat(requests.get()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(2));
        payload = envelope(List.of());
        assertThat(client.search("스쿼트")).isEmpty();
        assertThat(client.search("스쿼트")).isEmpty();
        assertThat(requests.get()).isEqualTo(2);
        clock.advance(Duration.ofSeconds(2));
        assertThat(client.search("스쿼트")).isEmpty();
        assertThat(requests.get()).isEqualTo(3);
    }

    @Test void cacheIsBoundedAndEvictsLeastRecentlyUsedEntries() {
        var settings = settings();
        settings.setCacheMaxEntries(2);
        var client = client(settings);
        client.search("a"); client.search("b"); client.search("a"); client.search("c");
        assertThat(requests.get()).isEqualTo(3);
        client.search("a");
        assertThat(requests.get()).isEqualTo(3);
        client.search("b");
        assertThat(requests.get()).isEqualTo(4);
    }

    @Test void failuresAreNotCachedAndConcurrentIdenticalSearchesShareOneRequest() throws Exception {
        var client = client(settings());
        status = 429;
        assertFailure(client, PROVIDER_LIMIT);
        assertFailure(client, PROVIDER_LIMIT);
        assertThat(requests.get()).isEqualTo(2);
        status = 200;
        delay = 250;
        ExecutorService callers = Executors.newFixedThreadPool(6);
        try {
            var results = callers.invokeAll(IntStream.range(0, 6)
                    .mapToObj(index -> (java.util.concurrent.Callable<Integer>) () -> client.search("스쿼트").size()).toList());
            for (var result : results) assertThat(result.get()).isEqualTo(1);
            assertThat(requests.get()).isEqualTo(3);
        } finally { callers.shutdownNow(); }
    }

    @Test void validatesLinksDropsDuplicatesAndBoundsReturnedItems() throws Exception {
        var items = new java.util.ArrayList<Map<String, Object>>();
        for (String value : List.of("javascript:alert(1)", "file:///tmp/video.mp4", "http://127.0.0.1/x",
                "http://10.0.0.1/x", "http://[::1]/x", "http://2130706433/x", "http://localhost/x",
                "https://localhost.localdomain/x", "https://server.internal/x", "https://media.local/x",
                "https://user:password@cdn.example.com/x", "https://cdn.example.com:8443/x", "//cdn.example.com/x")) {
            items.add(item("스쿼트", value));
        }
        items.add(item("스쿼트", "http://nfa.kspo.or.kr/media/squat.mp4"));
        items.add(item("스쿼트", "http://nfa.kspo.or.kr/media/squat.mp4"));
        items.add(Map.of("file_url", "https://cdn.example.com/unnamed.mp4"));
        items.addAll(IntStream.range(0, 30).mapToObj(index -> item("스쿼트", "https://cdn.example.com/" + index + ".mp4")).toList());
        payload = envelope(items);
        var settings = settings();
        settings.setMaxResults(3);
        var result = client(settings).search("스쿼트");
        assertThat(result).hasSize(3);
        assertThat(result).extracting(video -> video.videoUrl()).containsExactly(
                "http://nfa.kspo.or.kr/media/squat.mp4", "https://cdn.example.com/0.mp4", "https://cdn.example.com/1.mp4");
        assertThat(parameters(query.get()).get("numOfRows")).isEqualTo("3");
    }

    @Test void providerCannotEchoTheCredentialIntoReturnedMetadata() throws Exception {
        payload = envelope(List.of(Map.of("trng_nm", "스쿼트", "vdo_ttl_nm", "fixture-not-real-key",
                "vdo_desc", "secret=fixture-not-real-key", "file_url", "https://cdn.example.com/video.mp4",
                "img_file_url", "https://cdn.example.com/fixture-not-real-key.jpg"),
                item("스쿼트", "https://cdn.example.com/file?serviceKey=fixture-not-real-key")));
        var results = client(settings()).search("스쿼트");
        assertThat(results).hasSize(1);
        assertThat(results.get(0).title()).isEqualTo("스쿼트");
        assertThat(results.get(0).description()).isNull();
        assertThat(results.get(0).imageUrl()).isNull();
    }

    @Test void defaultsAndExtremeSettingsStayBounded() {
        var defaults = new ExerciseGuideProperties();
        assertThat(defaults.isEnabled()).isFalse();
        assertThat(defaults.getServiceKey()).isEmpty();
        assertThat(KspoExerciseVideoClient.ENDPOINT.getScheme()).isEqualTo("https");
        assertThat(KspoExerciseVideoClient.ENDPOINT.getHost()).isEqualTo("apis.data.go.kr");
        var settings = settings();
        settings.setMaxResults(Integer.MAX_VALUE);
        settings.setCacheMaxEntries(Integer.MAX_VALUE);
        settings.setRequestTimeout(Duration.ofDays(7));
        assertThat(client(settings).search("스쿼트")).hasSize(1);
        assertThat(parameters(query.get()).get("numOfRows")).isEqualTo("20");
    }

    private void assertFailure(KspoExerciseVideoClient client, ExerciseVideoProviderException.Code code) {
        var failure = catchThrowable(() -> client.search("스쿼트"));
        assertThat(failure).isInstanceOf(ExerciseVideoProviderException.class)
                .hasNoCause();
        assertThat(failure.getMessage()).doesNotContain("fixture", "serviceKey", "http", "private", "sensitive", "provider body");
        assertThat(((ExerciseVideoProviderException) failure).code()).isEqualTo(code);
        StringWriter stack = new StringWriter();
        failure.printStackTrace(new PrintWriter(stack));
        assertThat(stack.toString()).doesNotContain("fixture-not-real-key", "serviceKey=", "private provider body");
    }

    private ExerciseGuideProperties settings() {
        var settings = new ExerciseGuideProperties();
        settings.setEnabled(true);
        settings.setServiceKey("fixture-not-real-key");
        settings.setRequestTimeout(Duration.ofSeconds(2));
        return settings;
    }

    private KspoExerciseVideoClient client(ExerciseGuideProperties settings) {
        return new KspoExerciseVideoClient(json, settings, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(1)).followRedirects(HttpClient.Redirect.NEVER).build(), endpoint(), clock);
    }

    private URI endpoint() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/videos"); }
    private Map<String, Object> item(String name, String url) { return Map.of("trng_nm", name, "file_url", url); }
    private String envelope(Object items) throws Exception {
        return json.writeValueAsString(Map.of("response", Map.of("header", Map.of("resultCode", "00", "resultMsg", "NORMAL SERVICE"),
                "body", Map.of("items", Map.of("item", items)))));
    }
    private Map<String, String> parameters(String rawQuery) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String value : rawQuery.split("&")) {
            String[] entry = value.split("=", 2);
            result.put(URLDecoder.decode(entry[0], StandardCharsets.UTF_8), URLDecoder.decode(entry[1], StandardCharsets.UTF_8));
        }
        return result;
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-10-01T00:00:00Z");
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
