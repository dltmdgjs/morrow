package com.example.myserver.service.exerciseguide;

import com.example.myserver.config.ExerciseGuideProperties;
import com.example.myserver.dto.exerciseguide.ExerciseGuideVideo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static com.example.myserver.service.exerciseguide.ExerciseVideoProviderException.Code.*;

/** Fixed, HTTPS-only API endpoint; no redirects, retries, logging, media fetching, or key discovery. */
@Component
public class KspoExerciseVideoClient implements ExerciseVideoProvider {
    static final URI ENDPOINT = URI.create(
            "https://apis.data.go.kr/B551014/SRVC_TODZ_VDO_PKG/TODZ_VDO_TRNG_VIDEO_I");
    static final String SOURCE = "국민체력100";
    static final String SOURCE_URL = "https://www.data.go.kr/data/15108846/openapi.do";
    private static final int MAX_INPUT_LENGTH = 100;
    private static final int MAX_ITEMS_INSPECTED = 100;
    private static final Set<String> VIDEO_EXTENSIONS = Set.of("mp4", "m4v", "webm", "mov", "avi", "mpeg", "mpg");
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif");
    private static final Pattern XML_CODE = Pattern.compile(
            "<(?:[\\w]+:)?(?:returnReasonCode|resultCode)\\b[^>]*>\\s*([0-9]{1,3})\\s*</", Pattern.CASE_INSENSITIVE);

    private final ObjectMapper json;
    private final boolean enabled;
    private final String key;
    private final String encodedKey;
    private final HttpClient client;
    private final URI endpoint;
    private final Duration timeout;
    private final Duration cacheTtl;
    private final int cacheMaxEntries;
    private final int maxResults;
    private final Clock clock;
    private final Map<String, CacheEntry> cache = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, CompletableFuture<List<ExerciseGuideVideo>>> pending = new ConcurrentHashMap<>();
    private final Semaphore inFlight = new Semaphore(4);

    @Autowired
    public KspoExerciseVideoClient(ObjectMapper json, ExerciseGuideProperties properties) {
        this(json, properties, HttpClient.newBuilder()
                .connectTimeout(bounded(properties.getConnectTimeout(), Duration.ofSeconds(3),
                        Duration.ofMillis(100), Duration.ofSeconds(5)))
                .followRedirects(HttpClient.Redirect.NEVER).build(), ENDPOINT, Clock.systemUTC());
    }

    // Package-private test fixture injection: a production deployment cannot configure another host.
    KspoExerciseVideoClient(ObjectMapper json, ExerciseGuideProperties properties, HttpClient client,
                            URI endpoint, Clock clock) {
        this.json = json;
        this.enabled = properties.isEnabled();
        // The environment must contain the Decoding key. Encoding once preserves '+', '/', and '='.
        this.key = properties.getServiceKey() == null ? "" : properties.getServiceKey().strip();
        this.encodedKey = encode(key);
        this.client = client;
        this.endpoint = endpoint;
        this.clock = clock;
        this.timeout = bounded(properties.getRequestTimeout(), Duration.ofSeconds(5),
                Duration.ofMillis(100), Duration.ofSeconds(10));
        this.cacheTtl = bounded(properties.getCacheTtl(), Duration.ofHours(6),
                Duration.ofSeconds(1), Duration.ofHours(24));
        this.cacheMaxEntries = Math.max(1, Math.min(1024, properties.getCacheMaxEntries()));
        this.maxResults = Math.max(1, Math.min(20, properties.getMaxResults()));
    }

    @Override public boolean isConfigured() { return enabled && !key.isBlank(); }

    @Override public List<ExerciseGuideVideo> search(String exerciseName) {
        if (!isConfigured()) return List.of();
        String query = normalize(exerciseName);
        if (query.isEmpty()) return List.of();
        List<ExerciseGuideVideo> cached = cached(query);
        if (cached != null) return cached;
        CompletableFuture<List<ExerciseGuideVideo>> existing = pending.get(query);
        if (existing != null) return await(existing);
        if (!inFlight.tryAcquire()) throw new ExerciseVideoProviderException(PROVIDER_LIMIT);
        CompletableFuture<List<ExerciseGuideVideo>> own = new CompletableFuture<>();
        existing = pending.putIfAbsent(query, own);
        if (existing != null) {
            inFlight.release();
            return await(existing);
        }
        try {
            // Recheck because another completed request may have populated the cache before registration.
            cached = cached(query);
            List<ExerciseGuideVideo> result = cached != null ? cached : fetch(query);
            if (cached == null) cache(query, result);
            own.complete(result);
            return result;
        } catch (ExerciseVideoProviderException failure) {
            own.completeExceptionally(failure);
            throw failure;
        } catch (Exception ignored) {
            var failure = new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
            own.completeExceptionally(failure);
            throw failure;
        } finally {
            pending.remove(query, own);
            inFlight.release();
        }
    }

    private List<ExerciseGuideVideo> await(CompletableFuture<List<ExerciseGuideVideo>> future) {
        try { return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
        } catch (Exception ignored) {
            // Do not attach ExecutionException: an underlying transport error may include the request URI.
            if (future.isCompletedExceptionally()) {
                try { future.join(); }
                catch (java.util.concurrent.CompletionException failure) {
                    if (failure.getCause() instanceof ExerciseVideoProviderException safe) throw safe;
                }
            }
            throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
        }
    }

    private List<ExerciseGuideVideo> fetch(String query) {
        try {
            URI requestUri = URI.create(endpoint + "?serviceKey=" + encodedKey
                    + "&pageNo=1&numOfRows=" + maxResults + "&resultType=json&trng_nm=" + encode(query));
            HttpRequest request = HttpRequest.newBuilder(requestUri).timeout(timeout)
                    .header("Accept", "application/json").GET().build();
            var responseFuture = client.sendAsync(request, ignored -> new BoundedExerciseVideoBody());
            HttpResponse<byte[]> response;
            try { response = responseFuture.get(timeout.toMillis(), TimeUnit.MILLISECONDS); }
            catch (Exception failure) { responseFuture.cancel(true); throw failure; }
            if (response.statusCode() == 401 || response.statusCode() == 403) throw new ExerciseVideoProviderException(PROVIDER_AUTH);
            if (response.statusCode() == 429) throw new ExerciseVideoProviderException(PROVIDER_LIMIT);
            if (response.statusCode() != 200) throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
            byte[] bytes = response.body();
            String body = new String(bytes, StandardCharsets.UTF_8).strip();
            if (body.startsWith("<")) {
                // Gateway XML is recognized without invoking an XML parser or resolving entities.
                var match = XML_CODE.matcher(body);
                throw new ExerciseVideoProviderException(match.find() ? errorCode(match.group(1)) : PROVIDER_UNAVAILABLE);
            }
            return parse(json.readTree(bytes));
        } catch (ExerciseVideoProviderException failure) { throw failure; }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
        } catch (Exception ignored) {
            // Never expose provider response text or any transport/JSON exception carrying secret data.
            throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
        }
    }

    private List<ExerciseGuideVideo> parse(JsonNode root) throws Exception {
        root = unwrap(root);
        if (root == null || !root.isObject()) throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
        JsonNode response = root.has("response") ? unwrap(root.get("response")) : root;
        if (response == null || !response.isObject()) throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
        JsonNode header = unwrap(response.path("header"));
        String resultCode = scalar(header, "resultCode", 20);
        if (resultCode == null) throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
        if (!Set.of("0", "00", "0000").contains(resultCode)) {
            if ("03".equals(resultCode)) return List.of(); // documented legacy no-data code
            throw new ExerciseVideoProviderException(errorCode(resultCode));
        }
        JsonNode body = unwrap(response.path("body"));
        if (body == null || body.isNull() || body.isMissingNode() || body.isTextual() && body.asText().isBlank()) return List.of();
        if (!body.isObject()) throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
        JsonNode items = unwrap(body.path("items"));
        if (items == null || items.isNull() || items.isMissingNode() || items.isTextual() && items.asText().isBlank()) return List.of();
        if (items.isObject() && items.has("item")) items = unwrap(items.get("item"));
        if (items == null || items.isNull() || items.isMissingNode() || items.isTextual() && items.asText().isBlank()) return List.of();
        if (items.isObject() && items.isEmpty()) return List.of();
        if (!items.isArray() && !items.isObject()) throw new ExerciseVideoProviderException(PROVIDER_UNAVAILABLE);
        List<ExerciseGuideVideo> videos = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int inspected = 0;
        for (JsonNode raw : items.isArray() ? items : List.of(items)) {
            if (++inspected > MAX_ITEMS_INSPECTED || videos.size() >= maxResults) break;
            JsonNode item = unwrap(raw);
            if (item == null || !item.isObject()) continue;
            String exerciseName = scalar(item, "trng_nm", 300);
            String title = scalar(item, "vdo_ttl_nm", 300);
            // The official API usually splits the media directory and filename into separate fields.
            String videoUrl = mediaFileUrl(scalar(item, "file_url", 4096),
                    scalar(item, "file_nm", 512), VIDEO_EXTENSIONS);
            if (videoUrl == null || !seen.add(videoUrl) || exerciseName == null && title == null) continue;
            videos.add(new ExerciseGuideVideo(exerciseName == null ? title : exerciseName,
                    title == null ? exerciseName : title, scalar(item, "vdo_desc", 4000), videoUrl,
                    mediaFileUrl(scalar(item, "img_file_url", 4096),
                            scalar(item, "img_file_nm", 512), IMAGE_EXTENSIONS), scalar(item, "vdo_len", 100),
                    scalar(item, "trng_mscl_part", 300), scalar(item, "tool_nm", 300),
                    scalar(item, "set_cnt_nm", 100), scalar(item, "rptt_tcnt_nm", 100), SOURCE, SOURCE_URL));
        }
        return List.copyOf(videos);
    }

    private JsonNode unwrap(JsonNode node) throws Exception {
        // Some gateways serialize response/body/items as JSON strings; never recursively decode without a bound.
        for (int i = 0; i < 3 && node != null && node.isTextual(); i++) {
            String text = node.asText().strip();
            if (!text.startsWith("{") && !text.startsWith("[")) break;
            node = json.readTree(text);
        }
        return node;
    }

    private String scalar(JsonNode node, String field, int maxLength) {
        if (node == null) return null;
        JsonNode value = node.path(field);
        if (!value.isTextual() && !value.isNumber()) return null;
        String text = value.asText().strip();
        if (text.isEmpty() || text.length() > maxLength || text.codePoints().anyMatch(codePoint ->
                Character.isISOControl(codePoint) && codePoint != '\n' && codePoint != '\r' && codePoint != '\t')
                || !key.isEmpty() && (text.contains(key)
                || text.toLowerCase(Locale.ROOT).contains(encodedKey.toLowerCase(Locale.ROOT)))) return null;
        return text;
    }

    static String safeMediaUrl(String value) {
        if (value == null) return null;
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            if (!Set.of("http", "https").contains(scheme) || uri.getRawUserInfo() != null
                    || uri.getRawFragment() != null || !host.contains(".") || host.indexOf(':') >= 0
                    || !host.matches("[a-z0-9.-]+\\.[a-z]{2,63}")
                    || Set.of("localhost", "localhost.localdomain").contains(host)
                    || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")
                    || host.endsWith(".lan") || host.endsWith(".home")
                    || uri.getPort() != -1 && !("http".equals(scheme) && uri.getPort() == 80)
                    && !("https".equals(scheme) && uri.getPort() == 443)) return null;
            // Preserve the provider's original media URL; HTTPS playback is not assumed for legacy hosts.
            return uri.toASCIIString();
        } catch (Exception ignored) { return null; }
    }

    private static String mediaFileUrl(String base, String filename, Set<String> extensions) {
        String safeBase = safeMediaUrl(base);
        if (safeBase == null) return null;
        try {
            URI directory = URI.create(safeBase);
            // Do not append a second filename to a complete (possibly signed) media URL.
            if (hasExtension(directory.getPath(), extensions)) return safeBase;
            String path = directory.getPath();
            String leaf = path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
            // A query endpoint or HTML file is not a directory or a playable media resource.
            if (directory.getRawQuery() != null || leaf.contains(".") || filename == null) return null;
            // Filenames must remain one path segment, never redirect or escape the supplied directory.
            if (filename.codePoints().anyMatch(Character::isISOControl)
                    || filename.indexOf('/') >= 0 || filename.indexOf('\\') >= 0
                    || filename.indexOf(':') >= 0 || filename.indexOf('?') >= 0 || filename.indexOf('#') >= 0) return null;
            URI file = URI.create(filename.replace(" ", "%20"));
            String decoded = file.getPath();
            if (decoded == null || decoded.indexOf('/') >= 0 || decoded.indexOf('\\') >= 0
                    || decoded.codePoints().anyMatch(Character::isISOControl)
                    || !hasExtension(decoded, extensions)) return null;
            String resolved = safeBase + (safeBase.endsWith("/") ? "" : "/") + file.toASCIIString();
            return resolved.length() > 4096 ? null : safeMediaUrl(resolved);
        } catch (IllegalArgumentException ignored) { return null; }
    }

    private static boolean hasExtension(String path, Set<String> extensions) {
        if (path == null || path.endsWith("/")) return false;
        int dot = path.lastIndexOf('.');
        return dot > path.lastIndexOf('/') && extensions.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static ExerciseVideoProviderException.Code errorCode(String code) {
        return switch (code) {
            case "20", "30", "31", "32" -> PROVIDER_AUTH;
            case "21", "22", "23" -> PROVIDER_LIMIT;
            default -> PROVIDER_UNAVAILABLE;
        };
    }

    private synchronized List<ExerciseGuideVideo> cached(String query) {
        CacheEntry entry = cache.get(query);
        if (entry == null) return null;
        if (!clock.instant().isBefore(entry.expiresAt())) { cache.remove(query); return null; }
        return entry.videos();
    }

    private synchronized void cache(String query, List<ExerciseGuideVideo> videos) {
        Instant now = clock.instant();
        cache.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
        cache.put(query, new CacheEntry(now.plus(cacheTtl), videos));
        while (cache.size() > cacheMaxEntries) cache.remove(cache.keySet().iterator().next());
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String normalized = value.strip().replaceAll("\\s+", " ");
        return normalized.length() > MAX_INPUT_LENGTH || normalized.codePoints().anyMatch(Character::isISOControl)
                ? "" : normalized;
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private static Duration bounded(Duration value, Duration fallback, Duration min, Duration max) {
        if (value == null) return fallback;
        if (value.compareTo(min) < 0) return min;
        return value.compareTo(max) > 0 ? max : value;
    }
    private record CacheEntry(Instant expiresAt, List<ExerciseGuideVideo> videos) { }
}
