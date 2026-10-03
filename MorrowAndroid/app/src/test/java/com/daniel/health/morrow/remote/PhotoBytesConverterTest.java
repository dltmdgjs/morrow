package com.daniel.health.morrow.remote;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.GenericArrayType;
import okhttp3.MediaType;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic headers only. Image decoding is a separate Android boundary. */
public final class PhotoBytesConverterTest {
    @Test public void resolvesClassAndAndroidGenericArrayTypeBeforeJsonConverter() throws Exception {
        PhotoBytesConverter factory = new PhotoBytesConverter();
        GenericArrayType androidBytes = () -> byte.class;
        for (java.lang.reflect.Type type : new java.lang.reflect.Type[]{byte[].class, androidBytes}) {
            retrofit2.Converter<ResponseBody, ?> converter = factory.responseBodyConverter(type, new Annotation[0], null);
            assertNotNull("Primitive array reflection must select the binary converter", converter);
            byte[] bytes = fixture("image/jpeg");
            assertArrayEquals(bytes, (byte[]) converter.convert(ResponseBody.create(MediaType.get("image/jpeg"), bytes)));
        }
        assertNull(factory.responseBodyConverter((GenericArrayType) () -> Byte.class, new Annotation[0], null));
        assertNull(factory.responseBodyConverter((GenericArrayType) () -> byte[].class, new Annotation[0], null));
        assertNull(factory.responseBodyConverter(com.google.gson.JsonObject.class, new Annotation[0], null));
    }
    @Test public void acceptsSupportedMimeAndMatchingMagic() throws Exception {
        for (String mime : new String[]{"image/png", "image/jpeg", "image/webp"}) {
            byte[] bytes = fixture(mime);
            assertArrayEquals(bytes, PhotoBytesConverter.read(ResponseBody.create(MediaType.get(mime), bytes)));
        }
    }
    @Test public void rejectsJsonHtmlAndMissingContentTypeEvenWithImageMagic() {
        for (String mime : new String[]{"application/json", "text/html", "image/gif"})
            assertThrows(IOException.class, () -> PhotoBytesConverter.read(ResponseBody.create(MediaType.get(mime), fixture("image/png"))));
        assertThrows(IOException.class, () -> PhotoBytesConverter.read(ResponseBody.create(null, fixture("image/png"))));
    }
    @Test public void rejectsEmptyTruncatedAndMismatchedImageSignatures() {
        for (byte[] bytes : new byte[][]{new byte[0], new byte[]{(byte)137, 80}, fixture("image/jpeg"), "not an image".getBytes()})
            assertThrows(IOException.class, () -> PhotoBytesConverter.read(ResponseBody.create(MediaType.get("image/png"), bytes)));
    }
    @Test public void knownOversizeIsRejectedBeforeReadingBody() {
        ResponseBody body = ResponseBody.create(MediaType.get("image/png"), PhotoBytesConverter.MAX_BYTES + 1L, new Buffer());
        assertThrows(IOException.class, () -> PhotoBytesConverter.read(body));
    }
    @Test public void unknownLengthIsStillBoundedWhileStreaming() {
        byte[] bytes = new byte[PhotoBytesConverter.MAX_BYTES + 1];
        System.arraycopy(fixture("image/png"), 0, bytes, 0, 8);
        ResponseBody body = ResponseBody.create(MediaType.get("image/png"), -1, new Buffer().write(bytes));
        assertThrows(IOException.class, () -> PhotoBytesConverter.read(body));
    }
    @Test public void boundarySizeIsAllowedButDoesNotValidateImageDimensions() throws Exception {
        byte[] bytes = new byte[PhotoBytesConverter.MAX_BYTES];
        System.arraycopy(fixture("image/png"), 0, bytes, 0, 8);
        assertEquals(bytes.length, PhotoBytesConverter.read(ResponseBody.create(MediaType.get("image/png"), bytes)).length);
    }
    static byte[] fixture(String mime) {
        if ("image/png".equals(mime)) return new byte[]{(byte)137, 80, 78, 71, 13, 10, 26, 10};
        if ("image/jpeg".equals(mime)) return new byte[]{(byte)255, (byte)216, (byte)255};
        return new byte[]{82, 73, 70, 70, 4, 0, 0, 0, 87, 69, 66, 80};
    }
}
