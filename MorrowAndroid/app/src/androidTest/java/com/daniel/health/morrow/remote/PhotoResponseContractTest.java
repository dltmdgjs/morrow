package com.daniel.health.morrow.remote;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import okhttp3.MediaType;
import okhttp3.ResponseBody;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import retrofit2.Call;
import retrofit2.Converter;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import static org.junit.Assert.*;

/** ART reflection and synthetic response bodies only: no HTTP, activity, location or session access. */
@RunWith(AndroidJUnit4.class)
public final class PhotoResponseContractTest {
    private static final Annotation[] NO_ANNOTATIONS = new Annotation[0];
    private Retrofit retrofit;

    @Before public void requireDisposableApp() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse("Contract tests must not configure Google Maps", BuildConfig.MAPS_CONFIGURED);
        retrofit = new Retrofit.Builder().baseUrl("https://fixture.example.invalid/")
                .addConverterFactory(new PhotoBytesConverter())
                .addConverterFactory(GsonConverterFactory.create()).build();
    }

    @Test public void actualArtPhotoReturnTypeSelectsBinaryConverterForJpegAndPng() throws Exception {
        Converter<ResponseBody, byte[]> converter = retrofit.responseBodyConverter(photoResponseType(), NO_ANNOTATIONS);
        for (Bitmap.CompressFormat format : new Bitmap.CompressFormat[]{Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG}) {
            byte[] expected = syntheticImage(format);
            String mime = format == Bitmap.CompressFormat.JPEG ? "image/jpeg" : "image/png";
            assertArrayEquals("Image bytes must not fall through to Gson", expected,
                    converter.convert(ResponseBody.create(MediaType.get(mime), expected)));
        }
    }

    @Test public void nonPhotoObjectsAndArraysStillUseJsonConversion() throws Exception {
        PhotoBytesConverter photos = new PhotoBytesConverter();
        GenericArrayType boxedBytes = () -> Byte.class;
        for (Type type : new Type[]{JsonObject.class, int[].class, boxedBytes}) {
            assertNull("Non-photo response types must remain available to Gson",
                    photos.responseBodyConverter(type, NO_ANNOTATIONS, retrofit));
        }
        Converter<ResponseBody, JsonObject> objectConverter = retrofit.responseBodyConverter(JsonObject.class, NO_ANNOTATIONS);
        JsonObject object = objectConverter.convert(json("{\"kind\":\"synthetic-contract-fixture\"}"));
        assertEquals("synthetic-contract-fixture", object.get("kind").getAsString());
        Converter<ResponseBody, int[]> numbers = retrofit.responseBodyConverter(int[].class, NO_ANNOTATIONS);
        assertArrayEquals(new int[]{1, 2, 3}, numbers.convert(json("[1,2,3]")));
        Converter<ResponseBody, Byte[]> boxed = retrofit.responseBodyConverter(boxedBytes, NO_ANNOTATIONS);
        assertArrayEquals(new Byte[]{1, 2, 3}, boxed.convert(json("[1,2,3]")));
    }

    @Test public void actualArtPhotoReturnTypeStillRejectsJsonAndMalformedImages() throws Exception {
        Converter<ResponseBody, byte[]> converter = retrofit.responseBodyConverter(photoResponseType(), NO_ANNOTATIONS);
        assertThrows(IOException.class, () -> converter.convert(json("[1,2,3]")));
        assertThrows(IOException.class, () -> converter.convert(
                ResponseBody.create(MediaType.get("image/jpeg"), new byte[]{1, 2, 3})));
        byte[] jpeg = syntheticImage(Bitmap.CompressFormat.JPEG);
        assertThrows(IOException.class, () -> converter.convert(
                ResponseBody.create(MediaType.get("image/png"), jpeg)));
    }

    private static Type photoResponseType() throws Exception {
        Type declaration = HealthApi.class.getDeclaredMethod("nearbyRestaurantPhoto",
                long.class, JsonObject.class, SessionSnapshot.class).getGenericReturnType();
        assertTrue("The real API must declare a parameterized Call", declaration instanceof ParameterizedType);
        ParameterizedType call = (ParameterizedType) declaration;
        assertSame(Call.class, call.getRawType());
        return call.getActualTypeArguments()[0];
    }

    private static ResponseBody json(String text) {
        return ResponseBody.create(MediaType.get("application/json"), text);
    }

    private static byte[] syntheticImage(Bitmap.CompressFormat format) throws IOException {
        Bitmap bitmap = Bitmap.createBitmap(16, 12, Bitmap.Config.RGB_565);
        bitmap.eraseColor(Color.rgb(65, 95, 145));
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            assertTrue(bitmap.compress(format, 100, output));
            return output.toByteArray();
        } finally {
            bitmap.recycle();
        }
    }
}
