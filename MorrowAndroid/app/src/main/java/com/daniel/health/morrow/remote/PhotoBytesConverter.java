package com.daniel.health.morrow.remote;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import okhttp3.ResponseBody;
import retrofit2.Converter;
import retrofit2.Retrofit;

/** Reads image responses on Retrofit's network worker, with no disk cache or arbitrary image URL. */
final class PhotoBytesConverter extends Converter.Factory {
    static final int MAX_BYTES = 1_048_576;

    @Override public Converter<ResponseBody, ?> responseBodyConverter(Type type, Annotation[] annotations, Retrofit retrofit) {
        // ART can expose Call<byte[]> as GenericArrayType, while the desktop JVM returns Class.
        // Resolve the raw array class so a valid image never falls through to Gson's JSON parser.
        return getRawType(type) == byte[].class ? PhotoBytesConverter::read : null;
    }

    static byte[] read(ResponseBody body) throws IOException {
        try (ResponseBody response = body) {
            if (response.contentLength() > MAX_BYTES || response.contentType() == null) invalid();
            String media = response.contentType().type() + "/" + response.contentType().subtype();
            if (!"image/jpeg".equals(media) && !"image/png".equals(media) && !"image/webp".equals(media)) invalid();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            InputStream input = response.byteStream();
            byte[] chunk = new byte[8192];
            for (int count; (count = input.read(chunk)) != -1;) {
                if (count > MAX_BYTES - output.size()) invalid();
                output.write(chunk, 0, count);
            }
            byte[] bytes = output.toByteArray();
            if (!matches(bytes, media)) invalid();
            return bytes;
        }
    }

    private static boolean matches(byte[] bytes, String media) {
        if ("image/png".equals(media)) return prefix(bytes, new int[]{137, 80, 78, 71, 13, 10, 26, 10});
        if ("image/jpeg".equals(media)) return prefix(bytes, new int[]{255, 216, 255});
        return bytes.length >= 12 && prefix(bytes, new int[]{82, 73, 70, 70})
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
    }

    private static boolean prefix(byte[] bytes, int[] prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if ((bytes[i] & 255) != prefix[i]) return false;
        return true;
    }
    private static void invalid() throws IOException { throw new IOException("Unsupported or oversized photo response"); }
}
