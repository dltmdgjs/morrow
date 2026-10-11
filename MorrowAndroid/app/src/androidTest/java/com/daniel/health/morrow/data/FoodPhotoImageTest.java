package com.daniel.health.morrow.data;

import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Synthetic image files in the disposable package only. No HTTP, camera, user photo, or app-data reset. */
@RunWith(AndroidJUnit4.class)
public final class FoodPhotoImageTest {
    private Context context;
    private File cache;
    private final List<File> ownedSources = new ArrayList<>();
    private final List<FoodPhotoImage.Prepared> outputs = new ArrayList<>();

    @Before public void isolatedCache() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the disposable package may use synthetic image fixtures", "com.daniel.health.morrow.e2e", context.getPackageName());
        cache = Files.createTempDirectory(context.getCacheDir().toPath(), "photo-fixture-").toFile();
    }

    @After public void cleanOnlyOwnedSyntheticFiles() {
        for (FoodPhotoImage.Prepared output : outputs) output.delete();
        for (File source : ownedSources) if (source != null) source.delete();
        if (cache != null) {
            File directory = new File(cache, "meal-photos");
            File[] files = directory.listFiles(); if (files != null) for (File file : files) FoodPhotoImage.dispose(cache, file);
            directory.delete(); cache.delete();
        }
    }

    @Test public void boundsScalesTo1600ReencodesJpegAndPreservesOriginal() throws Exception {
        File source = image("source.png", 2400, 1200, Bitmap.CompressFormat.PNG);
        byte[] before = Files.readAllBytes(source.toPath());
        FoodPhotoImage.Prepared prepared = FoodPhotoImage.prepare(context.getContentResolver(), Uri.fromFile(source), cache); outputs.add(prepared);
        assertEquals(1600, prepared.width); assertEquals(800, prepared.height);
        assertTrue(prepared.file.length() > 0 && prepared.file.length() <= FoodPhotoImage.MAX_OUTPUT_BYTES);
        byte[] jpeg = Files.readAllBytes(prepared.file.toPath()); assertEquals(0xff, jpeg[0] & 0xff); assertEquals(0xd8, jpeg[1] & 0xff);
        assertArrayEquals(before, Files.readAllBytes(source.toPath()));
        prepared.delete(); assertFalse(prepared.file.exists()); assertTrue(source.exists());
    }

    @Test public void rotatesPixelsAndStripsGpsOrientationAndDateMetadata() throws Exception {
        File source = image("oriented.jpg", 100, 200, Bitmap.CompressFormat.JPEG);
        ExifInterface metadata = new ExifInterface(source.getAbsolutePath());
        metadata.setAttribute(ExifInterface.TAG_ORIENTATION, Integer.toString(ExifInterface.ORIENTATION_ROTATE_90));
        metadata.setAttribute(ExifInterface.TAG_GPS_LATITUDE, "37/1,30/1,0/1"); metadata.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N");
        metadata.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "127/1,0/1,0/1"); metadata.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E");
        metadata.setAttribute(ExifInterface.TAG_DATETIME, "2000:01:01 12:00:00"); metadata.saveAttributes();
        FoodPhotoImage.Prepared prepared = FoodPhotoImage.prepare(context.getContentResolver(), Uri.fromFile(source), cache); outputs.add(prepared);
        assertEquals(200, prepared.width); assertEquals(100, prepared.height);
        ExifInterface result = new ExifInterface(prepared.file.getAbsolutePath());
        assertNull(result.getAttribute(ExifInterface.TAG_GPS_LATITUDE)); assertNull(result.getAttribute(ExifInterface.TAG_GPS_LONGITUDE));
        assertNull(result.getAttribute(ExifInterface.TAG_DATETIME));
        assertEquals(ExifInterface.ORIENTATION_UNDEFINED, result.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED));
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, new ExifInterface(source.getAbsolutePath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0));
    }

    @Test public void allEightExifTransformsPreserveExpectedDimensions() throws Exception {
        for (int orientation = 1; orientation <= 8; orientation++) {
            File source = image("rotation-" + orientation + ".jpg", 80, 120, Bitmap.CompressFormat.JPEG);
            ExifInterface exif = new ExifInterface(source.getAbsolutePath()); exif.setAttribute(ExifInterface.TAG_ORIENTATION, Integer.toString(orientation)); exif.saveAttributes();
            FoodPhotoImage.Prepared prepared = FoodPhotoImage.prepare(context.getContentResolver(), Uri.fromFile(source), cache); outputs.add(prepared);
            assertEquals(orientation >= 5 ? 120 : 80, prepared.width); assertEquals(orientation >= 5 ? 80 : 120, prepared.height);
        }
    }

    @Test public void captureAndDisposalCannotDeleteOriginalForeignOrNestedFiles() throws Exception {
        File capture = FoodPhotoImage.createCapture(cache); assertTrue(capture.isFile());
        assertEquals(new File(cache, "meal-photos").getCanonicalFile(), capture.getParentFile());
        File source = image("original.jpg", 50, 50, Bitmap.CompressFormat.JPEG);
        FoodPhotoImage.dispose(cache, source); assertTrue(source.exists());
        File foreign = new File(capture.getParentFile(), "existing.jpg"); assertTrue(foreign.createNewFile()); ownedSources.add(foreign);
        FoodPhotoImage.dispose(cache, foreign); assertTrue(foreign.exists());
        File nestedDirectory = new File(capture.getParentFile(), "synthetic-nested"); assertTrue(nestedDirectory.mkdir());
        File nested = new File(nestedDirectory, "capture-12345678-1234-1234-1234-123456789abc.jpg");
        assertTrue(nested.createNewFile()); ownedSources.add(nested); ownedSources.add(nestedDirectory);
        FoodPhotoImage.dispose(cache, nested); assertTrue(nested.exists());
        FoodPhotoImage.dispose(new File(cache, "other-cache"), capture); assertTrue(capture.exists());
        FoodPhotoImage.dispose(cache, capture); assertFalse(capture.exists());
    }

    @Test public void corruptFileFailsWithoutRemovingItsSourceOrLeavingUpload() throws Exception {
        File source = new File(cache, "corrupt.jpg"); Files.write(source.toPath(), new byte[]{1, 2, 3, 4}); ownedSources.add(source);
        try { FoodPhotoImage.prepare(context.getContentResolver(), Uri.fromFile(source), cache); fail("Expected image validation"); }
        catch (IOException expected) { assertNotNull(expected.getMessage()); }
        assertTrue(source.exists()); File directory = new File(cache, "meal-photos"); assertTrue(!directory.exists() || directory.list().length == 0);
    }

    @Test public void contentProviderFailureHasSafeMessageAndNoProviderDetails() throws Exception {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 29);
        ContentResolver resolver = ContentResolver.wrap(new ContentProvider() {
            @Override public boolean onCreate() { return true; }
            @Override public String getType(Uri uri) { throw new SecurityException("SYNTHETIC_PRIVATE_PROVIDER_DETAIL"); }
            @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
            @Override public Uri insert(Uri uri, ContentValues values) { return null; }
            @Override public int delete(Uri uri, String selection, String[] args) { throw new AssertionError("Must not delete caller URI"); }
            @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
        });
        try { FoodPhotoImage.prepare(resolver, Uri.parse("content://synthetic.invalid/private"), cache); fail(); }
        catch (IOException expected) { assertEquals("사진에 접근하거나 처리하지 못했어요.", expected.getMessage()); assertNull(expected.getCause()); }
    }

    private File image(String name, int width, int height, Bitmap.CompressFormat format) throws Exception {
        File file = new File(cache, name); ownedSources.add(file);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888); bitmap.eraseColor(Color.rgb(200, 100, 30));
        try (FileOutputStream stream = new FileOutputStream(file)) { assertTrue(bitmap.compress(format, 95, stream)); }
        finally { bitmap.recycle(); }
        return file;
    }
}
