package com.daniel.health.morrow.ui.menu;

import static org.junit.Assert.*;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Looper;
import androidx.core.content.FileProvider;
import androidx.exifinterface.media.ExifInterface;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.remote.HealthGateway;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.Before;
import org.junit.After;
import org.junit.runner.RunWith;

/**
 * Synthetic local Canvas pixels only; no camera Intent, Activity, GPS, Maps, session write or
 * application HTTP method is invoked. HealthGateway getters below only inspect local state.
 * Bundled ML Kit runs inference locally; SDK/system operational telemetry is not an HTTP fixture
 * assertion and must not be described as a guarantee of zero device-wide network traffic.
 */
@RunWith(AndroidJUnit4.class)
public class MenuBoardRecognizerTest {
    private final Context context = ApplicationProvider.getApplicationContext();

    @Before public void onlyIsolatedBuildMayRun() {
        requireIsolatedSignedOutFixture();
    }

    @After public void fixtureMustNotGainSessionConsentOrLocationPermissions() {
        requireIsolatedSignedOutFixture();
    }

    private void requireIsolatedSignedOutFixture() {
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(HealthGateway.get(context).hasSession());
        assertFalse(HealthGateway.get(context).hasMenuComparisonConsent());
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    @Test public void bundledKoreanAndEnglishOcrReadsSyntheticMenuOnDevice() throws Exception {
        assertNotEquals("Never test against the user's installed app", "com.daniel.health.morrow", context.getPackageName());
        File input = syntheticMenu();
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<List<String>> result = new AtomicReference<>();
        AtomicReference<String> error = new AtomicReference<>();
        AtomicBoolean mainThread = new AtomicBoolean();
        try (MenuBoardRecognizer recognizer = new MenuBoardRecognizer(context)) {
            recognizer.recognize(contentUri(input), new MenuBoardRecognizer.Callback() {
                @Override public void success(List<String> candidates) {
                    mainThread.set(Looper.myLooper() == Looper.getMainLooper()); result.set(candidates); done.countDown();
                }
                @Override public void failure(String message) { error.set(message); done.countDown(); }
            });
            assertTrue("OCR must finish or safely fail before timeout", done.await(25, TimeUnit.SECONDS));
            assertNull("Bundled OCR on high-contrast synthetic input", error.get());
            assertNotNull(result.get());
            assertTrue(mainThread.get());
            String joined = String.join("|", result.get()).replace(" ", "").toLowerCase();
            assertTrue("Korean menu recognized", joined.contains("김치찌개"));
            assertTrue("Second Korean menu recognized", joined.contains("비빔밥"));
            assertTrue("Latin menu recognized", joined.contains("chickensalad"));
            assertFalse(joined.contains("9000"));
            assertFalse(joined.contains("5678"));
            assertTrue(result.get().size() <= 20);
        } finally { assertTrue(input.delete()); }
    }

    @Test public void tooLargeInputFailsOnMainThreadAndOffersManualEntry() throws Exception {
        File input = newInput(".png");
        try (FileOutputStream output = new FileOutputStream(input)) {
            byte[] bytes = new byte[1024 * 1024];
            for (int i = 0; i < 11; i++) output.write(bytes);
        }
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> error = new AtomicReference<>();
        AtomicBoolean mainThread = new AtomicBoolean();
        try (MenuBoardRecognizer recognizer = new MenuBoardRecognizer(context)) {
            recognizer.recognize(contentUri(input), new MenuBoardRecognizer.Callback() {
                @Override public void success(List<String> candidates) { done.countDown(); }
                @Override public void failure(String message) {
                    mainThread.set(Looper.myLooper() == Looper.getMainLooper()); error.set(message); done.countDown();
                }
            });
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertNotNull(error.get()); assertTrue(error.get().contains("직접 입력")); assertTrue(mainThread.get());
        } finally { assertTrue(input.delete()); }
    }

    @Test public void cancelAndCloseSuppressQueuedOrLateCallbacks() throws Exception {
        File input = syntheticMenu();
        AtomicBoolean delivered = new AtomicBoolean();
        CountDownLatch unexpected = new CountDownLatch(1);
        MenuBoardRecognizer recognizer = new MenuBoardRecognizer(context);
        try {
            MenuBoardRecognizer.Cancellable request = recognizer.recognize(contentUri(input), new MenuBoardRecognizer.Callback() {
                @Override public void success(List<String> candidates) { delivered.set(true); unexpected.countDown(); }
                @Override public void failure(String message) { delivered.set(true); unexpected.countDown(); }
            });
            request.cancel(); recognizer.close();
            assertFalse(unexpected.await(1500, TimeUnit.MILLISECONDS));
            assertFalse(delivered.get());
        } finally { recognizer.close(); assertTrue(input.delete()); }
    }

    @Test public void decodeIsBoundedTo2048PixelsWithoutDiskOutput() throws Exception {
        Bitmap source = Bitmap.createBitmap(5000, 2500, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.WHITE);
        byte[] encoded;
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, output)); encoded = output.toByteArray();
        } finally { source.recycle(); }
        Bitmap result = MenuBoardRecognizer.decodeImage(encoded);
        try { assertTrue(result.getWidth() <= 2048); assertTrue(result.getHeight() <= 2048); }
        finally { result.recycle(); }
    }

    @Test public void cameraExifOrientationIsApplied() throws Exception {
        File input = newInput(".jpg");
        Bitmap source = Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.WHITE);
        try (FileOutputStream output = new FileOutputStream(input)) { assertTrue(source.compress(Bitmap.CompressFormat.JPEG, 95, output)); }
        finally { source.recycle(); }
        try {
            ExifInterface exif = new ExifInterface(input.getAbsolutePath());
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(ExifInterface.ORIENTATION_ROTATE_90)); exif.saveAttributes();
            Bitmap result = MenuBoardRecognizer.decodeImage(Files.readAllBytes(input.toPath()));
            try { assertEquals(240, result.getWidth()); assertEquals(120, result.getHeight()); }
            finally { result.recycle(); }
        } finally { assertTrue(input.delete()); }
    }

    @Test public void remoteOrFileUrisAreRejectedWithoutAccess() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> error = new AtomicReference<>();
        try (MenuBoardRecognizer recognizer = new MenuBoardRecognizer(context)) {
            recognizer.recognize(Uri.parse("https://example.invalid/private-photo.jpg"), new MenuBoardRecognizer.Callback() {
                @Override public void success(List<String> candidates) { done.countDown(); }
                @Override public void failure(String message) { error.set(message); done.countDown(); }
            });
            assertTrue(done.await(5, TimeUnit.SECONDS)); assertNotNull(error.get());
        }
    }

    @Test public void timeoutOffersManualEntryAndDoesNotDeliverLateSuccess() throws Exception {
        File input = syntheticMenu();
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> error = new AtomicReference<>();
        java.util.concurrent.atomic.AtomicInteger callbacks = new java.util.concurrent.atomic.AtomicInteger();
        try (MenuBoardRecognizer recognizer = new MenuBoardRecognizer(context, 1)) {
            recognizer.recognize(contentUri(input), new MenuBoardRecognizer.Callback() {
                @Override public void success(List<String> candidates) { callbacks.incrementAndGet(); done.countDown(); }
                @Override public void failure(String message) { error.set(message); callbacks.incrementAndGet(); done.countDown(); }
            });
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertNotNull(error.get()); assertTrue(error.get().contains("직접 입력"));
            assertTrue(error.get().contains("오래 걸려"));
            // Closing after timeout suppresses any native inference completion that arrives later.
            recognizer.close();
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(1, callbacks.get());
        } finally { assertTrue(input.delete()); }
    }

    private File syntheticMenu() throws IOException {
        Bitmap image = Bitmap.createBitmap(1600, 1000, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image); canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG); paint.setColor(Color.BLACK);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL)); paint.setTextSize(70);
        canvas.drawText("김치찌개 9,000원", 80, 170, paint);
        canvas.drawText("비빔밥 8,000원", 80, 350, paint);
        canvas.drawText("Chicken Salad 12,000", 80, 530, paint);
        canvas.drawText("02-1234-5678", 80, 710, paint);
        File input = newInput(".png");
        try (FileOutputStream output = new FileOutputStream(input)) {
            if (!image.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("fixture encoding failed");
        } finally { image.recycle(); }
        return input;
    }
    private File newInput(String suffix) throws IOException {
        File directory = new File(context.getCacheDir(), "menu-board-captures");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("fixture cache unavailable");
        return new File(directory, "menu-ocr-test-" + UUID.randomUUID() + suffix);
    }
    private Uri contentUri(File input) {
        return FileProvider.getUriForFile(context, context.getPackageName() + ".menu-board.files", input);
    }
}
