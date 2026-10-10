package com.example.myserver.service.places;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class BoundedPlacesBodyTest {
    @Test void acceptsExactlySharedMetadataBoundAndCancelsBeforeAccumulatingOneByteMore() {
        var exact = new BoundedPlacesBody();
        var exactCanceled = new AtomicBoolean(); var requests = new AtomicLong();
        exact.onSubscribe(subscription(exactCanceled, requests));
        exact.onNext(List.of(ByteBuffer.wrap(new byte[GooglePlacesClient.MAX_METADATA_BYTES]))); exact.onComplete();
        assertThat(exact.getBody().toCompletableFuture().join()).hasSize(GooglePlacesClient.MAX_METADATA_BYTES);
        assertThat(exactCanceled).isFalse(); assertThat(requests.get()).isEqualTo(2);

        var tooLarge = new BoundedPlacesBody(); var canceled = new AtomicBoolean();
        tooLarge.onSubscribe(subscription(canceled, new AtomicLong()));
        tooLarge.onNext(List.of(ByteBuffer.wrap(new byte[GooglePlacesClient.MAX_METADATA_BYTES]), ByteBuffer.wrap(new byte[1])));
        assertThat(canceled).isTrue();
        assertThatThrownBy(() -> tooLarge.getBody().toCompletableFuture().join()).isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(PlacesUnavailableException.class);
    }
    private static Flow.Subscription subscription(AtomicBoolean canceled, AtomicLong requests) {
        return new Flow.Subscription() {
            @Override public void request(long n) { requests.addAndGet(n); }
            @Override public void cancel() { canceled.set(true); }
        };
    }
}
