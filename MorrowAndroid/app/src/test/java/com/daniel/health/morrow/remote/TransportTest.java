package com.daniel.health.morrow.remote;

import java.net.InetAddress;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.Test;
import static org.junit.Assert.*;

public final class TransportTest {
    @Test public void productionRequiresHttps() {
        assertEquals("https://api.example.invalid/", Transport.baseUrl("https://api.example.invalid/", false).toString());
        invalid("http://api.example.invalid/", false);
        invalid("http://10.0.2.2:8080/", false);
    }

    @Test public void debugHttpIsLimitedToLocalDevelopmentHosts() {
        assertEquals("10.0.2.2", Transport.baseUrl("http://10.0.2.2:8080/", true).host());
        assertEquals("127.0.0.1", Transport.baseUrl("http://127.0.0.1:18090/", true).host());
        assertEquals("192.168.0.4", Transport.baseUrl("http://192.168.0.4:8080/", true).host());
        invalid("http://example.invalid/", true);
        invalid("http://192.168.attacker.invalid/", true);
        invalid("http://172.32.0.1/", true);
    }

    @Test public void credentialsPathsAndQueriesAreRejected() {
        invalid("https://user:synthetic@example.invalid/", false);
        invalid("https://example.invalid/api/", false);
        invalid("https://example.invalid/?key=synthetic", false);
        invalid("https://example.invalid/#fragment", false);
    }

    @Test public void originIncludesSchemeAndPort() {
        assertTrue(Transport.sameOrigin(Transport.baseUrl("https://example.invalid/", false),
                Transport.baseUrl("https://example.invalid/", false)));
        assertFalse(Transport.sameOrigin(Transport.baseUrl("https://example.invalid/", false),
                Transport.baseUrl("https://example.invalid:8443/", false)));
    }

    @Test public void aColdReadCanRecoverAfterServerDisconnectsBeforeHeaders() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.start(InetAddress.getByName("127.0.0.1"), 0);
            server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
            server.enqueue(new MockResponse().setBody("recovered"));
            OkHttpClient client = Transport.client(true).build();
            try (Response response = client.newCall(new Request.Builder().url(server.url("/read").newBuilder().host("127.0.0.1").build()).build()).execute()) {
                assertEquals("recovered", response.body().string());
            }
            assertEquals(2, server.getRequestCount());
        }
    }

    @Test public void separateExplicitPostAfterDisconnectCanReceiveItsOwnResponse() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.start(InetAddress.getByName("127.0.0.1"), 0);
            server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
            OkHttpClient client = Transport.client(true).build();
            Request request = new Request.Builder().url(server.url("/write").newBuilder().host("127.0.0.1").build()).post(RequestBody.create("{}", null)).build();
            try { client.newCall(request).execute().close(); fail("Disconnected write must fail"); }
            catch (java.io.IOException expected) { }
            assertEquals(1, server.getRequestCount());
            server.enqueue(new MockResponse().setResponseCode(503).setBody("unavailable"));
            try (Response response = client.newCall(request).execute()) { assertEquals(503, response.code()); }
            assertEquals(2, server.getRequestCount());
        }
    }

    private static void invalid(String value, boolean debug) {
        try { Transport.baseUrl(value, debug); fail("Unsafe endpoint accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
