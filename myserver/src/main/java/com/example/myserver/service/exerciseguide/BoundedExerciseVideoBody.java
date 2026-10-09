package com.example.myserver.service.exerciseguide;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** Stops downloading before buffering more than the fixed provider response budget. */
final class BoundedExerciseVideoBody implements HttpResponse.BodySubscriber<byte[]> {
    static final int MAX_BYTES = 262144;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final CompletableFuture<byte[]> result = new CompletableFuture<>();
    private Flow.Subscription subscription;

    @Override public CompletionStage<byte[]> getBody() { return result; }
    @Override public void onSubscribe(Flow.Subscription subscription) {
        this.subscription = subscription;
        subscription.request(1);
    }
    @Override public void onNext(List<ByteBuffer> buffers) {
        for (ByteBuffer buffer : buffers) {
            if (buffer.remaining() > MAX_BYTES - bytes.size()) {
                subscription.cancel();
                result.completeExceptionally(new ExerciseVideoProviderException(
                        ExerciseVideoProviderException.Code.PROVIDER_UNAVAILABLE));
                return;
            }
            byte[] chunk = new byte[buffer.remaining()];
            buffer.get(chunk);
            bytes.writeBytes(chunk);
        }
        subscription.request(1);
    }
    @Override public void onError(Throwable failure) {
        // The HTTP client's exception may contain the credential-bearing request URI.
        result.completeExceptionally(new ExerciseVideoProviderException(
                ExerciseVideoProviderException.Code.PROVIDER_UNAVAILABLE));
    }
    @Override public void onComplete() { result.complete(bytes.toByteArray()); }
}
