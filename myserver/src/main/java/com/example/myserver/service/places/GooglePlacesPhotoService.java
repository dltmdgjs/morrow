package com.example.myserver.service.places;

import com.example.myserver.dto.places.RestaurantPhotoRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

/** On-demand, authenticated proxy. No image/photo-name persistence, cache, retries, redirects or request logging. */
@Service
public class GooglePlacesPhotoService {
    private static final URI MEDIA_BASE = URI.create("https://places.googleapis.com/v1/");
    private static final int MAX_IMAGE_BYTES = 1024 * 1024;
    private final ObjectMapper json;
    private final boolean enabled;
    private final String apiKey;
    private final HttpClient client;
    private final URI mediaBase;
    private final UnaryOperator<URI> imageEndpoint;
    private final Duration timeout;
    private final Semaphore inFlight = new Semaphore(4);

    @Autowired
    public GooglePlacesPhotoService(ObjectMapper json, @Value("${app.places.enabled:false}") boolean enabled,
                                    @Value("${GOOGLE_PLACES_API_KEY:}") String apiKey) {
        this(json, enabled, apiKey, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build(), MEDIA_BASE, UnaryOperator.identity(), Duration.ofSeconds(8));
    }

    // Test-only transport seam, never read from application properties or a caller-supplied URL.
    GooglePlacesPhotoService(ObjectMapper json, boolean enabled, String apiKey, HttpClient client, URI mediaBase,
                             UnaryOperator<URI> imageEndpoint, Duration timeout) {
        this.json = json; this.enabled = enabled; this.apiKey = apiKey; this.client = client;
        this.mediaBase = mediaBase; this.imageEndpoint = imageEndpoint; this.timeout = timeout;
    }

    public PhotoBytes fetch(String photoName) {
        if (!RestaurantPhotoRequest.validName(photoName) || !enabled || apiKey == null || apiKey.isBlank()
                || !inFlight.tryAcquire()) throw new RestaurantPhotoUnavailableException();
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            URI media = mediaBase.resolve(photoName + "/media?maxWidthPx=800&maxHeightPx=520&skipHttpRedirect=true");
            HttpRequest metadataRequest = HttpRequest.newBuilder(media).timeout(remaining(deadline))
                    .header("X-Goog-Api-Key", apiKey).header("Accept", "application/json").GET().build();
            HttpResponse<byte[]> metadata = send(metadataRequest, 32768, deadline);
            if (metadata.statusCode() != 200) throw new RestaurantPhotoUnavailableException();
            JsonNode root = json.readTree(metadata.body());
            if (root == null || !root.isObject() || !root.path("name").isTextual()
                    || !(photoName + "/media").equals(root.path("name").asText())
                    || !root.path("photoUri").isTextual()) throw new RestaurantPhotoUnavailableException();
            URI photoUri = safeImageUri(root.path("photoUri").asText());
            // New independent request: never forward X-Goog-Api-Key, Authorization, cookies or incoming headers to CDN.
            HttpRequest imageRequest = HttpRequest.newBuilder(imageEndpoint.apply(photoUri)).timeout(remaining(deadline))
                    .header("Accept", "image/jpeg,image/png,image/webp").GET().build();
            HttpResponse<byte[]> image = send(imageRequest, MAX_IMAGE_BYTES, deadline);
            if (image.statusCode() != 200 || image.body().length == 0) throw new RestaurantPhotoUnavailableException();
            String declared = image.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
            MediaType type = verifyImage(image.body());
            if (!declared.equals(type.toString())) throw new RestaurantPhotoUnavailableException();
            return new PhotoBytes(image.body(), type);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); throw new RestaurantPhotoUnavailableException();
        } catch (Exception failure) {
            // Provider messages may contain secrets and resource identifiers. Keep them out of logs and responses.
            throw new RestaurantPhotoUnavailableException();
        } finally { inFlight.release(); }
    }

    private HttpResponse<byte[]> send(HttpRequest request, int limit, long deadline) throws Exception {
        var pending = client.sendAsync(request, ignored -> new BoundedPhotoBody(limit));
        try { return pending.get(remaining(deadline).toNanos(), TimeUnit.NANOSECONDS); }
        catch (Exception failure) { pending.cancel(true); throw failure; }
    }

    private static Duration remaining(long deadline) {
        long left = deadline - System.nanoTime();
        if (left <= 0) throw new RestaurantPhotoUnavailableException();
        return Duration.ofNanos(left);
    }

    static URI safeImageUri(String value) {
        if (value == null || value.length() > 8192) throw new RestaurantPhotoUnavailableException();
        try {
            URI uri = URI.create(value);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!"https".equals(uri.getScheme()) || !host.endsWith(".googleusercontent.com")
                    || host.length() <= ".googleusercontent.com".length() || uri.getPort() != -1
                    || uri.getUserInfo() != null || uri.getFragment() != null || uri.getRawPath().isBlank()) {
                throw new RestaurantPhotoUnavailableException();
            }
            return uri;
        } catch (IllegalArgumentException invalid) { throw new RestaurantPhotoUnavailableException(); }
    }

    /** Header/container bounds checks, not a full pixel decode. The client must still reject decode failures. */
    static MediaType verifyImage(byte[] bytes) {
        if (bytes == null || bytes.length > MAX_IMAGE_BYTES) throw new RestaurantPhotoUnavailableException();
        if (bytes.length >= 45 && matches(bytes, 0, 137, 80, 78, 71, 13, 10, 26, 10)
                && matches(bytes, 8, 0, 0, 0, 13) && matches(bytes, 12, 'I', 'H', 'D', 'R')
                && matches(bytes, bytes.length - 8, 'I', 'E', 'N', 'D')) {
            dimensions(big32(bytes, 16), big32(bytes, 20));
            return MediaType.IMAGE_PNG;
        }
        if (bytes.length >= 20 && matches(bytes, 0, 255, 216) && matches(bytes, bytes.length - 2, 255, 217)) {
            int offset = 2;
            while (offset + 4 <= bytes.length - 2) {
                if ((bytes[offset] & 255) != 255) break;
                while (offset < bytes.length && (bytes[offset] & 255) == 255) offset++;
                if (offset + 3 >= bytes.length) break;
                int marker = bytes[offset++] & 255;
                if (marker == 0xda || marker == 0xd9 || marker == 0x00) break;
                if (marker == 0x01 || marker >= 0xd0 && marker <= 0xd7) continue;
                int size = big16(bytes, offset);
                if (size < 2 || offset + size > bytes.length - 2) break;
                if ((marker >= 0xc0 && marker <= 0xc3 || marker >= 0xc5 && marker <= 0xc7
                        || marker >= 0xc9 && marker <= 0xcb || marker >= 0xcd && marker <= 0xcf) && size >= 8) {
                    dimensions(big16(bytes, offset + 5), big16(bytes, offset + 3));
                    return MediaType.IMAGE_JPEG;
                }
                offset += size;
            }
        }
        if (bytes.length >= 30 && matches(bytes, 0, 'R', 'I', 'F', 'F') && matches(bytes, 8, 'W', 'E', 'B', 'P')
                && little32(bytes, 4) == bytes.length - 8) {
            verifyWebpChunks(bytes);
            return MediaType.parseMediaType("image/webp");
        }
        throw new RestaurantPhotoUnavailableException();
    }

    private static void verifyWebpChunks(byte[] bytes) {
        int offset = 12;
        long canvasWidth = -1, canvasHeight = -1;
        boolean imageSeen = false, alphaSeen = false;
        while (offset < bytes.length) {
            if (bytes.length - offset < 8) throw new RestaurantPhotoUnavailableException();
            long size = little32(bytes, offset + 4);
            int payload = offset + 8;
            // Check unsigned size before narrowing or indexing; odd-sized RIFF chunks require zero padding.
            long paddedSize = size + (size & 1);
            if (paddedSize > bytes.length - payload) throw new RestaurantPhotoUnavailableException();
            int next = payload + (int) paddedSize;
            if ((size & 1) != 0 && bytes[next - 1] != 0) throw new RestaurantPhotoUnavailableException();
            if (matches(bytes, offset, 'V', 'P', '8', 'X')) {
                if (offset != 12 || size != 10 || canvasWidth != -1 || imageSeen
                        || (bytes[payload] & 0xc3) != 0 || little24(bytes, payload + 1) != 0) {
                    throw new RestaurantPhotoUnavailableException(); // No animation, reserved bits, duplicate/late headers.
                }
                canvasWidth = 1 + little24(bytes, payload + 4);
                canvasHeight = 1 + little24(bytes, payload + 7);
                dimensions(canvasWidth, canvasHeight);
            } else if (matches(bytes, offset, 'A', 'N', 'I', 'M') || matches(bytes, offset, 'A', 'N', 'M', 'F')) {
                throw new RestaurantPhotoUnavailableException(); // Restaurant cards accept one still image only.
            } else if (matches(bytes, offset, 'A', 'L', 'P', 'H')) {
                if (canvasWidth == -1 || imageSeen || alphaSeen || size <= 1 || (bytes[payload] & 0xc3) > 1) {
                    throw new RestaurantPhotoUnavailableException();
                }
                alphaSeen = true;
            } else if (matches(bytes, offset, 'I', 'C', 'C', 'P') && (imageSeen || canvasWidth == -1)) {
                throw new RestaurantPhotoUnavailableException();
            } else if (matches(bytes, offset, 'V', 'P', '8', ' ') || matches(bytes, offset, 'V', 'P', '8', 'L')) {
                if (imageSeen) throw new RestaurantPhotoUnavailableException();
                long width, height;
                if (matches(bytes, offset, 'V', 'P', '8', ' ')) {
                    if (size <= 10 || (bytes[payload] & 1) != 0 || !matches(bytes, payload + 3, 157, 1, 42)) {
                        throw new RestaurantPhotoUnavailableException();
                    }
                    width = little16(bytes, payload + 6) & 0x3fff;
                    height = little16(bytes, payload + 8) & 0x3fff;
                } else {
                    if (size <= 5 || alphaSeen || (bytes[payload] & 255) != 47) throw new RestaurantPhotoUnavailableException();
                    long bits = little32(bytes, payload + 1);
                    if ((bits >>> 29) != 0) throw new RestaurantPhotoUnavailableException();
                    width = 1 + (bits & 0x3fff);
                    height = 1 + (bits >>> 14 & 0x3fff);
                }
                dimensions(width, height);
                if (canvasWidth != -1 && (canvasWidth != width || canvasHeight != height)) throw new RestaurantPhotoUnavailableException();
                imageSeen = true;
            }
            offset = next;
        }
        if (!imageSeen) throw new RestaurantPhotoUnavailableException();
    }

    private static void dimensions(long width, long height) {
        if (width < 1 || width > 800 || height < 1 || height > 520) throw new RestaurantPhotoUnavailableException();
    }
    private static boolean matches(byte[] bytes, int offset, int... signature) {
        if (offset < 0 || offset + signature.length > bytes.length) return false;
        for (int i = 0; i < signature.length; i++) if ((bytes[offset + i] & 255) != signature[i]) return false;
        return true;
    }
    private static int big16(byte[] bytes, int offset) { return (bytes[offset] & 255) << 8 | bytes[offset + 1] & 255; }
    private static long big32(byte[] bytes, int offset) { return (long) big16(bytes, offset) << 16 | big16(bytes, offset + 2); }
    private static int little16(byte[] bytes, int offset) { return bytes[offset] & 255 | (bytes[offset + 1] & 255) << 8; }
    private static int little24(byte[] bytes, int offset) { return little16(bytes, offset) | (bytes[offset + 2] & 255) << 16; }
    private static long little32(byte[] bytes, int offset) { return little16(bytes, offset) | (long) little16(bytes, offset + 2) << 16; }

    public record PhotoBytes(byte[] bytes, MediaType contentType) { }

    private static final class BoundedPhotoBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;
        BoundedPhotoBody(int limit) { this.limit = limit; }
        @Override public CompletionStage<byte[]> getBody() { return result; }
        @Override public void onSubscribe(Flow.Subscription value) { subscription = value; value.request(1); }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > limit - bytes.size()) {
                    subscription.cancel(); result.completeExceptionally(new RestaurantPhotoUnavailableException()); return;
                }
                byte[] chunk = new byte[buffer.remaining()]; buffer.get(chunk); bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable failure) { result.completeExceptionally(failure); }
        @Override public void onComplete() { result.complete(bytes.toByteArray()); }
    }
}
