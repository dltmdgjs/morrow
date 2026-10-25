package com.daniel.health.morrow.remote;

import static org.junit.Assert.*;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.GenericArrayType;
import okhttp3.MediaType;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.Test;

public final class CommunityImageConverterTest {
    @Test public void selectsJvmAndArtPrimitiveByteArraysButNotJsonOrBoxedArrays() {
        CommunityGateway.ImageConverter factory = new CommunityGateway.ImageConverter();
        assertNotNull(factory.responseBodyConverter(byte[].class, new Annotation[0], null));
        assertNotNull(factory.responseBodyConverter((GenericArrayType) () -> byte.class, new Annotation[0], null));
        assertNull(factory.responseBodyConverter((GenericArrayType) () -> Byte.class, new Annotation[0], null));
        assertNull(factory.responseBodyConverter(com.google.gson.JsonObject.class, new Annotation[0], null));
    }
    @Test public void onlyJpegMimeAndMatchingMagicAreAccepted() throws Exception {
        byte[] jpeg = PhotoBytesConverterTest.fixture("image/jpeg");
        assertArrayEquals(jpeg, CommunityGateway.ImageConverter.read(ResponseBody.create(MediaType.get("image/jpeg"), jpeg)));
        for (String mime : new String[] {"text/html", "application/json", "image/png", "image/gif"})
            assertThrows(IOException.class, () -> CommunityGateway.ImageConverter.read(ResponseBody.create(MediaType.get(mime), jpeg)));
        assertThrows(IOException.class, () -> CommunityGateway.ImageConverter.read(ResponseBody.create(null, jpeg)));
        assertThrows(IOException.class, () -> CommunityGateway.ImageConverter.read(ResponseBody.create(MediaType.get("image/jpeg"), "not an image")));
    }
    @Test public void bothKnownAndUnknownLengthResponsesAreBounded() {
        assertThrows(IOException.class, () -> CommunityGateway.ImageConverter.read(ResponseBody.create(MediaType.get("image/jpeg"), CommunityGateway.MAX_PHOTO_BYTES + 1L, new Buffer())));
        byte[] value = new byte[CommunityGateway.MAX_PHOTO_BYTES + 1]; value[0] = (byte)255; value[1] = (byte)216; value[2] = (byte)255;
        assertThrows(IOException.class, () -> CommunityGateway.ImageConverter.read(ResponseBody.create(MediaType.get("image/jpeg"), -1L, new Buffer().write(value))));
    }
}
