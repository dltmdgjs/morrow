package com.example.myserver.service.places;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

class GooglePlacesPhotoServiceTest {
    private static final String NAME = "places/fixture-place/photos/fixture_photo_1";
    // Real 2×2 RGB fixture encoded with libwebp via Pillow; no external/photo-provider content.
    private static final byte[] LOSSY_WEBP = java.util.Base64.getDecoder().decode("UklGRjAAAABXRUJQVlA4ICQAAABwAQCdASoCAAIAAUAmJYwCdAGIQAD+8JtAGW2xUa4ubIbwAAA=");
    private static final byte[] LOSSLESS_WEBP = java.util.Base64.getDecoder().decode("UklGRh4AAABXRUJQVlA4TBEAAAAvAUAAAAfQrSoVrf+BiOh/AAA=");
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger metadataCalls = new AtomicInteger(), imageCalls = new AtomicInteger();
    private final AtomicReference<String> mediaKey = new AtomicReference<>(), imageKey = new AtomicReference<>(), imageAuth = new AtomicReference<>();
    private final AtomicReference<String> mediaQuery = new AtomicReference<>();
    private HttpServer server;
    private ExecutorService executor;
    private String photoUri = "https://lh3.googleusercontent.com/fixture-photo";
    private String mediaName = NAME + "/media";
    private int metadataStatus = 200, imageStatus = 200;
    private String imageType = "image/png";
    private byte[] image;
    private long metadataDelay, imageDelay;

    @BeforeEach void start() throws Exception {
        image = encodedImage("png", 2, 2);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool(); server.setExecutor(executor);
        server.createContext("/v1/", exchange -> {
            metadataCalls.incrementAndGet(); mediaKey.set(exchange.getRequestHeaders().getFirst("X-Goog-Api-Key"));
            mediaQuery.set(exchange.getRequestURI().getRawQuery()); sleep(metadataDelay);
            byte[] body = json.writeValueAsBytes(java.util.Map.of("name", mediaName, "photoUri", photoUri));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Location", endpoint("/image").toString());
            try { exchange.sendResponseHeaders(metadataStatus, body.length); exchange.getResponseBody().write(body); }
            finally { exchange.close(); }
        });
        server.createContext("/image", exchange -> {
            imageCalls.incrementAndGet(); imageKey.set(exchange.getRequestHeaders().getFirst("X-Goog-Api-Key"));
            imageAuth.set(exchange.getRequestHeaders().getFirst("Authorization")); sleep(imageDelay);
            exchange.getResponseHeaders().set("Content-Type", imageType);
            exchange.getResponseHeaders().set("Location", endpoint("/image").toString());
            try { exchange.sendResponseHeaders(imageStatus, image.length); exchange.getResponseBody().write(image); }
            finally { exchange.close(); }
        });
        server.start();
    }
    @AfterEach void stop() { server.stop(0); executor.shutdownNow(); }

    @Test void onDemandPhotoRequestReturnsBoundedImageAndNeverForwardsKeyToCdn() {
        var result = service(true, "fixture-not-a-key", Duration.ofSeconds(2)).fetch(NAME);
        assertThat(result.contentType().toString()).isEqualTo("image/png"); assertThat(result.bytes()).isEqualTo(image);
        assertThat(metadataCalls.get()).isEqualTo(1); assertThat(imageCalls.get()).isEqualTo(1);
        assertThat(mediaKey.get()).isEqualTo("fixture-not-a-key"); assertThat(imageKey.get()).isNull(); assertThat(imageAuth.get()).isNull();
        assertThat(mediaQuery.get()).isEqualTo("maxWidthPx=800&maxHeightPx=520&skipHttpRedirect=true").doesNotContain("key");
    }

    @Test void missingConfigurationOrInvalidNameMakesNoExternalRequests() {
        assertThatThrownBy(() -> service(false, "fixture", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        assertThatThrownBy(() -> service(true, "", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        for (String name : List.of("https://evil.invalid/photo", "places/x/photos/../secret", "places/x/photos/ref?key=bad",
                "places/x/photos/ref%2Fother", "places/x/photos/ref#fragment", "places/x/photos/" + "x".repeat(4100))) {
            assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(name)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        }
        assertThat(metadataCalls.get()).isZero(); assertThat(imageCalls.get()).isZero();
    }

    @Test void providerPhotoResourceMismatchNeverDownloadsAnImage() {
        mediaName = "places/another/photos/fixture_photo_1/media";
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        assertThat(imageCalls.get()).isZero();
    }

    @Test void onlyStrictGoogleCdnHostsAreAccepted() {
        for (String unsafe : List.of("http://lh3.googleusercontent.com/photo", "https://127.0.0.1/photo", "https://googleusercontent.com.evil.invalid/photo",
                "https://evilgoogleusercontent.com/photo", "https://lh3.googleusercontent.com:443/photo", "https://secret@lh3.googleusercontent.com/photo",
                "https://lh3.googleusercontent.com/photo#fragment", "https://lh3.googleusercontent.com", "file:///tmp/photo")) {
            assertThatThrownBy(() -> GooglePlacesPhotoService.safeImageUri(unsafe)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        }
        assertThat(GooglePlacesPhotoService.safeImageUri(photoUri + "?signed=temporary").getHost()).isEqualTo("lh3.googleusercontent.com");
        photoUri = "https://evil.invalid/must-not-be-requested";
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        assertThat(imageCalls.get()).isZero();
    }

    @Test void neitherMetadataNorCdnRedirectIsFollowed() {
        metadataStatus = 302;
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        assertThat(metadataCalls.get()).isEqualTo(1); assertThat(imageCalls.get()).isZero();
        metadataStatus = 200; imageStatus = 302;
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        assertThat(metadataCalls.get()).isEqualTo(2); assertThat(imageCalls.get()).isEqualTo(1);
    }

    @Test void oversizedOrNonImageResponsesAreRejectedWithoutLeakingProviderDetails() {
        image = "secret-provider-body-not-image".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME))
                .isInstanceOf(RestaurantPhotoUnavailableException.class).hasMessageNotContaining("secret-provider-body");
        image = new byte[1024 * 1024 + 1];
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
    }

    @Test void imageDimensionsAndDeclaredMimeTypeMustMatchSafeBounds() throws Exception {
        image = encodedImage("png", 801, 2);
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        image = encodedImage("png", 2, 521);
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        image = encodedImage("png", 2, 2); imageType = "text/html";
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        image = encodedImage("jpeg", 2, 2); imageType = "image/jpeg";
        assertThat(service(true, "fixture", Duration.ofSeconds(2)).fetch(NAME).contentType().toString()).isEqualTo("image/jpeg");
    }

    @Test void twoHopRequestUsesOneSharedDeadlineRatherThanTwoTimeouts() {
        metadataDelay = 100; imageDelay = 1000;
        long started = System.nanoTime();
        assertThatThrownBy(() -> service(true, "fixture", Duration.ofMillis(250)).fetch(NAME)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(900);
    }

    @Test void webpDimensionsAreParsedAndUnsupportedImageFormatsAreRejected() {
        assertThat(GooglePlacesPhotoService.verifyImage(LOSSY_WEBP).toString()).isEqualTo("image/webp");
        assertThat(GooglePlacesPhotoService.verifyImage(LOSSLESS_WEBP).toString()).isEqualTo("image/webp");
        byte[] webp = new byte[30];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, webp, 0, 4); webp[4] = 22;
        System.arraycopy("WEBPVP8X".getBytes(StandardCharsets.US_ASCII), 0, webp, 8, 8); webp[16] = 10;
        webp[24] = 1; webp[27] = 1;
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(webp)).isInstanceOf(RestaurantPhotoUnavailableException.class); // Header-only is not an image.
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage("GIF89a".getBytes(StandardCharsets.US_ASCII)))
                .isInstanceOf(RestaurantPhotoUnavailableException.class);
    }

    @Test void extendedWebpRequiresMatchingCanvasAndOneActualImageChunk() {
        assertThat(GooglePlacesPhotoService.verifyImage(extendedWebp(LOSSY_WEBP, 2, 2)).toString()).isEqualTo("image/webp");
        assertThat(GooglePlacesPhotoService.verifyImage(extendedWebp(LOSSLESS_WEBP, 2, 2)).toString()).isEqualTo("image/webp");
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(extendedWebp(LOSSY_WEBP, 3, 2)))
                .isInstanceOf(RestaurantPhotoUnavailableException.class);
        byte[] oversizedFrame = LOSSY_WEBP.clone(); oversizedFrame[26] = 33; oversizedFrame[27] = 3; // Encoded width 801.
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(extendedWebp(oversizedFrame, 2, 2)))
                .isInstanceOf(RestaurantPhotoUnavailableException.class);
        byte[] duplicate = java.util.Arrays.copyOf(LOSSY_WEBP, LOSSY_WEBP.length + LOSSY_WEBP.length - 12);
        System.arraycopy(LOSSY_WEBP, 12, duplicate, LOSSY_WEBP.length, LOSSY_WEBP.length - 12); putLittle32(duplicate, 4, duplicate.length - 8);
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(duplicate)).isInstanceOf(RestaurantPhotoUnavailableException.class);
    }

    @Test void webpRejectsUnsignedChunkOverflowTruncationAndMissingOddPadding() {
        byte[] chunkOverflow = LOSSY_WEBP.clone(); putLittle32(chunkOverflow, 16, 0xffffffffL);
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(chunkOverflow)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        byte[] truncated = java.util.Arrays.copyOf(LOSSY_WEBP, LOSSY_WEBP.length - 2); putLittle32(truncated, 4, truncated.length - 8);
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(truncated)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        byte[] badPadding = LOSSLESS_WEBP.clone(); badPadding[badPadding.length - 1] = 1;
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(badPadding)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        byte[] missingPadding = java.util.Arrays.copyOf(LOSSLESS_WEBP, LOSSLESS_WEBP.length - 1); putLittle32(missingPadding, 4, missingPadding.length - 8);
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(missingPadding)).isInstanceOf(RestaurantPhotoUnavailableException.class);
    }

    @Test void webpRejectsAnimationReservedBitsAndTruncatedBitstreamHeaders() {
        byte[] animated = extendedWebp(LOSSY_WEBP, 2, 2); animated[20] = 2;
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(animated)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        byte[] reserved = extendedWebp(LOSSY_WEBP, 2, 2); reserved[21] = 1;
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(reserved)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        byte[] badVersion = LOSSLESS_WEBP.clone(); badVersion[24] |= 32;
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(badVersion)).isInstanceOf(RestaurantPhotoUnavailableException.class);
        byte[] badFrame = LOSSY_WEBP.clone(); badFrame[23] = 0;
        assertThatThrownBy(() -> GooglePlacesPhotoService.verifyImage(badFrame)).isInstanceOf(RestaurantPhotoUnavailableException.class);
    }

    private GooglePlacesPhotoService service(boolean enabled, String key, Duration timeout) {
        return new GooglePlacesPhotoService(json, enabled, key, HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                endpoint("/v1/"), ignored -> endpoint("/image"), timeout);
    }
    private URI endpoint(String path) { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path); }
    private static byte[] encodedImage(String format, int width, int height) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), format, bytes); return bytes.toByteArray();
    }
    private static byte[] extendedWebp(byte[] simple, int width, int height) {
        byte[] extended = new byte[simple.length + 18];
        System.arraycopy(simple, 0, extended, 0, 12); putLittle32(extended, 4, extended.length - 8);
        System.arraycopy("VP8X".getBytes(StandardCharsets.US_ASCII), 0, extended, 12, 4); extended[16] = 10;
        extended[24] = (byte) (width - 1); extended[25] = (byte) ((width - 1) >>> 8); extended[26] = (byte) ((width - 1) >>> 16);
        extended[27] = (byte) (height - 1); extended[28] = (byte) ((height - 1) >>> 8); extended[29] = (byte) ((height - 1) >>> 16);
        System.arraycopy(simple, 12, extended, 30, simple.length - 12); return extended;
    }
    private static void putLittle32(byte[] bytes, int offset, long value) {
        for (int i = 0; i < 4; i++) bytes[offset + i] = (byte) (value >>> (8 * i));
    }
    private static void sleep(long delay) {
        if (delay == 0) return;
        try { Thread.sleep(delay); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
    }
}
