package com.example.myserver.service.places;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscription;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseCookie;
import org.springframework.http.client.reactive.AbstractClientHttpRequest;
import org.springframework.http.client.reactive.ClientHttpConnector;
import org.springframework.http.client.reactive.ClientHttpRequest;
import org.springframework.http.client.reactive.ClientHttpResponse;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Dedicated menu-comparison transport. Unlike Spring 6.2's JDK response adapter, its body has no cache(0):
 * a downstream absolute generation deadline cancels the native HTTP body subscription, not merely its reader.
 * Headers have their own deadline; the generator must retain its complete-response absolute deadline too.
 */
public final class BoundedMenuHttpConnector implements ClientHttpConnector {
    static final int MAX_REQUEST_BYTES = 131072;
    static final int MAX_RESPONSE_BYTES = 262144;
    private static final DataBufferFactory BUFFERS = DefaultDataBufferFactory.sharedInstance;
    private final HttpClient client;
    private final Duration timeout;

    public BoundedMenuHttpConnector(Duration timeout) {
        if (timeout == null || timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(20)) > 0)
            throw new IllegalArgumentException("Invalid menu transport deadline");
        this.timeout = timeout;
        Duration connectTimeout = timeout.compareTo(Duration.ofSeconds(3)) < 0 ? timeout : Duration.ofSeconds(3);
        client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(connectTimeout).build();
    }

    @Override public Mono<ClientHttpResponse> connect(HttpMethod method, URI uri,
            Function<? super ClientHttpRequest, Mono<Void>> requestCallback) {
        return Mono.defer(() -> {
            Request request = new Request(method, uri, timeout);
            return requestCallback.apply(request).then(Mono.defer(() -> {
                var future = client.sendAsync(request.<HttpRequest>getNativeRequest(), HttpResponse.BodyHandlers.ofPublisher());
                return Mono.fromFuture(future).map(Response::new)
                        .doOnCancel(() -> future.cancel(true))
                        .doOnDiscard(HttpResponse.class, BoundedMenuHttpConnector::discardNativeResponse)
                        .doOnDiscard(Response.class, Response::abort)
                        .cast(ClientHttpResponse.class);
            })).timeout(timeout);
        }).onErrorMap(failure -> unavailable(DiningAiDiagnostics.reason(failure)));
    }

    private static final class Request extends AbstractClientHttpRequest {
        private final HttpMethod method;
        private final URI uri;
        private final HttpRequest.Builder builder;
        private byte[] payload = new byte[0];
        Request(HttpMethod method, URI uri, Duration timeout) {
            this.method = method; this.uri = uri; builder = HttpRequest.newBuilder(uri).timeout(timeout);
        }
        @Override public HttpMethod getMethod() { return method; }
        @Override public URI getURI() { return uri; }
        @Override public DataBufferFactory bufferFactory() { return BUFFERS; }
        @Override @SuppressWarnings("unchecked") public <T> T getNativeRequest() {
            if (!isCommitted()) throw unavailable();
            return (T) builder.method(method.name(), HttpRequest.BodyPublishers.ofByteArray(payload)).build();
        }
        @Override protected void applyHeaders() {
            getHeaders().forEach((name, values) -> {
                if (HttpHeaders.COOKIE.equalsIgnoreCase(name) || HttpHeaders.SET_COOKIE.equalsIgnoreCase(name)) throw unavailable();
                if (!HttpHeaders.CONTENT_LENGTH.equalsIgnoreCase(name) && !HttpHeaders.TRANSFER_ENCODING.equalsIgnoreCase(name))
                    values.forEach(value -> builder.header(name, value));
            });
        }
        @Override protected void applyCookies() { if (!getCookies().isEmpty()) throw unavailable(); }
        @Override public Mono<Void> writeWith(Publisher<? extends DataBuffer> body) {
            return doCommit(() -> DataBufferUtils.join(body, MAX_REQUEST_BYTES).map(buffer -> {
                try {
                    // join's Mono fast path does not enforce its limit, so check the resulting buffer too.
                    if (buffer.readableByteCount() > MAX_REQUEST_BYTES) throw unavailable();
                    payload = new byte[buffer.readableByteCount()]; buffer.read(payload);
                }
                finally { DataBufferUtils.release(buffer); }
                return Boolean.TRUE; // Do not pass the released DataBuffer to then()'s discard hook.
            }).doOnDiscard(DataBuffer.class, DataBufferUtils::release).then());
        }
        @Override public Mono<Void> writeAndFlushWith(Publisher<? extends Publisher<? extends DataBuffer>> body) {
            return writeWith(Flux.from(body).concatMap(Flux::from));
        }
        @Override public Mono<Void> setComplete() { return doCommit(); }
    }

    private static final class Response implements ClientHttpResponse {
        private final HttpStatusCode status;
        private final HttpHeaders headers;
        private final Flow.Publisher<List<ByteBuffer>> publisher;
        private final AtomicBoolean consumed = new AtomicBoolean(), aborted = new AtomicBoolean();
        private final AtomicReference<Subscription> subscription = new AtomicReference<>();
        private final AtomicLong bytes = new AtomicLong();
        private final Flux<DataBuffer> body;

        Response(HttpResponse<Flow.Publisher<List<ByteBuffer>>> response) {
            status = HttpStatusCode.valueOf(response.statusCode());
            DiningAiDiagnostics.httpStatus(response.statusCode());
            HttpHeaders copy = new HttpHeaders(); response.headers().map().forEach(copy::put);
            headers = HttpHeaders.readOnlyHttpHeaders(copy); publisher = response.body();
            body = Flux.defer(() -> {
                if (!consumed.compareAndSet(false, true)) return Flux.error(unavailable());
                if (aborted.get()) { cancelPublisher(publisher); return Flux.error(unavailable()); }
                return JdkFlowAdapter.flowPublisherToFlux(publisher)
                        .doOnSubscribe(active -> { subscription.set(active); if (aborted.get()) active.cancel(); })
                        .flatMapIterable(Function.identity())
                        .<DataBuffer>handle((buffer, sink) -> {
                            if (bytes.addAndGet(buffer.remaining()) > MAX_RESPONSE_BYTES) sink.error(unavailable());
                            else sink.next(BUFFERS.wrap(buffer));
                        })
                        .doOnCancel(this::abort).doOnError(failure -> abort())
                        .onErrorMap(failure -> unavailable(DiningAiDiagnostics.reason(failure)))
                        .doOnDiscard(DataBuffer.class, DataBufferUtils::release);
            });
        }
        @Override public HttpStatusCode getStatusCode() { return status; }
        @Override public HttpHeaders getHeaders() { return headers; }
        @Override public MultiValueMap<String, ResponseCookie> getCookies() {
            return new LinkedMultiValueMap<>(); // This purpose never receives or replays cookies.
        }
        @Override public Flux<DataBuffer> getBody() { return body; }
        void abort() {
            aborted.set(true);
            Subscription active = subscription.get();
            if (active != null) active.cancel();
            else if (consumed.compareAndSet(false, true)) cancelPublisher(publisher);
        }
    }

    private static void discardNativeResponse(HttpResponse<?> response) {
        if (response.body() instanceof Flow.Publisher<?> publisher) cancelPublisher(publisher);
    }
    private static <T> void cancelPublisher(Flow.Publisher<T> publisher) {
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override public void onSubscribe(Flow.Subscription subscription) { subscription.cancel(); }
            @Override public void onNext(T item) { }
            @Override public void onError(Throwable failure) { }
            @Override public void onComplete() { }
        });
    }
    private static IllegalStateException unavailable() { return new IllegalStateException("Menu comparison transport unavailable"); }
    private static IllegalStateException unavailable(DiningAiDiagnostics.Reason reason) {
        return DiningAiDiagnostics.failure("Menu comparison transport unavailable", reason);
    }
}
