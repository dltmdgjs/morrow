package com.example.myserver.config;

import com.google.api.client.http.HttpTransport;
import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.http.LowLevelHttpResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Public-certificate-only transport with a hard total timeout; ID tokens are never transmitted. */
final class GoogleCertificateTransport extends HttpTransport {
    private static final String CERTIFICATES_URL = "https://www.googleapis.com/oauth2/v1/certs";
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @Override public boolean supportsMethod(String method) { return "GET".equals(method); }

    @Override protected LowLevelHttpRequest buildRequest(String method, String url) throws IOException {
        if (!"GET".equals(method) || !CERTIFICATES_URL.equals(url)) {
            throw new IOException("Only the fixed Google public certificate endpoint is allowed");
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5)).GET();
        return new LowLevelHttpRequest() {
            @Override public void addHeader(String name, String value) {
                // java.net.http supplies these transport-level headers itself.
                if (!List.of("content-length", "host", "connection", "expect", "upgrade")
                        .contains(name.toLowerCase(java.util.Locale.ROOT))) request.header(name, value);
            }
            @Override public LowLevelHttpResponse execute() throws IOException {
                try {
                    HttpResponse<byte[]> response = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
                    if (response.body().length > 1024 * 1024) throw new IOException("Certificate response too large");
                    return new CertificateResponse(response);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Certificate request interrupted");
                }
            }
        };
    }

    private static final class CertificateResponse extends LowLevelHttpResponse {
        private final HttpResponse<byte[]> response;
        private final List<Map.Entry<String, String>> headers = new ArrayList<>();
        CertificateResponse(HttpResponse<byte[]> response) {
            this.response = response;
            response.headers().map().forEach((name, values) ->
                    values.forEach(value -> headers.add(Map.entry(name, value))));
        }
        @Override public InputStream getContent() { return new ByteArrayInputStream(response.body()); }
        @Override public String getContentEncoding() { return response.headers().firstValue("content-encoding").orElse(null); }
        @Override public long getContentLength() { return response.body().length; }
        @Override public String getContentType() { return response.headers().firstValue("content-type").orElse(null); }
        @Override public String getStatusLine() { return "HTTP " + response.statusCode(); }
        @Override public int getStatusCode() { return response.statusCode(); }
        @Override public String getReasonPhrase() { return ""; }
        @Override public int getHeaderCount() { return headers.size(); }
        @Override public String getHeaderName(int index) { return headers.get(index).getKey(); }
        @Override public String getHeaderValue(int index) { return headers.get(index).getValue(); }
    }
}
