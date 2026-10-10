package com.daniel.health.morrow.remote;

import com.daniel.health.morrow.data.ExerciseMediaUrls;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.Dispatcher;
import okhttp3.Dns;
import okhttp3.OkHttpClient;

/** Public media only: no app authorization, HTTP logging, disk cache or download manager. */
public final class ExerciseMediaHttp {
    private static final OkHttpClient CLIENT = create();
    private ExerciseMediaHttp() { }

    public static OkHttpClient client() { return CLIENT; }

    private static OkHttpClient create() {
        Dispatcher dispatcher = new Dispatcher();
        dispatcher.setMaxRequests(4);
        dispatcher.setMaxRequestsPerHost(4);
        return new OkHttpClient.Builder()
                .dispatcher(dispatcher).connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
                // No call-wide limit: a stream can be longer than a network read timeout.
                .retryOnConnectionFailure(false).followRedirects(true).followSslRedirects(false)
                .cache(null).dns(ExerciseMediaHttp::publicAddresses)
                .addNetworkInterceptor(chain -> {
                    if (ExerciseMediaUrls.httpsUrl(chain.request().url().toString()) == null
                            || !chain.request().url().isHttps()) throw new IOException("Invalid media address");
                    return chain.proceed(chain.request().newBuilder()
                            .removeHeader("Authorization").removeHeader("Cookie")
                            .header("Cache-Control", "no-store").build());
                }).build();
    }

    private static List<InetAddress> publicAddresses(String hostname) throws UnknownHostException {
        List<InetAddress> result = new ArrayList<>();
        for (InetAddress address : Dns.SYSTEM.lookup(hostname)) {
            if (isPublicAddress(address)) result.add(address);
        }
        if (result.isEmpty()) throw new UnknownHostException("No public media address");
        return result;
    }

    static boolean isPublicAddress(InetAddress address) {
        return !address.isAnyLocalAddress() && !address.isLoopbackAddress() && !address.isLinkLocalAddress()
                && !address.isSiteLocalAddress() && !address.isMulticastAddress() && !reserved(address.getAddress());
    }

    private static boolean reserved(byte[] bytes) {
        if (bytes.length == 16) return (bytes[0] & 0xfe) == 0xfc; // IPv6 unique-local.
        int first = bytes[0] & 0xff, second = bytes[1] & 0xff, third = bytes[2] & 0xff;
        return first == 0 || first == 100 && second >= 64 && second <= 127
                || first == 192 && second == 0
                || first == 198 && (second == 18 || second == 19 || second == 51 && third == 100)
                || first == 203 && second == 0 && third == 113 || first >= 224;
    }
}
