package com.daniel.health.morrow.data;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Private image preparation: bounded decode, EXIF orientation, and metadata-free JPEG output. */
public final class FoodPhotoImage {
    public static final int MAX_LONG_SIDE = 1600;
    public static final long MAX_OUTPUT_BYTES = 10L * 1024L * 1024L;
    private static final int MAX_SOURCE_DIMENSION = 30_000;
    private static final long MAX_SOURCE_PIXELS = 100_000_000L;
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/jpg", "image/png", "image/webp", "image/heic", "image/heif");
    private FoodPhotoImage() {}

    public static File createCapture(File appCache) throws IOException { return createOwnFile(appCache, "capture-"); }

    /** Run off the main thread. The original ContentResolver URI is opened read-only and never deleted. */
    public static Prepared prepare(ContentResolver resolver, Uri source, File appCache) throws IOException {
        Bitmap decoded = null, oriented = null, scaled = null;
        File output = null;
        try {
            if (resolver == null || source == null) throw new IOException("사진을 선택해주세요.");
            String type = resolver.getType(source);
            if (type != null && !type.trim().isEmpty() && !TYPES.contains(type.trim().toLowerCase(Locale.ROOT)))
                throw new IOException("지원하지 않는 사진 형식이에요.");
            BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
            try (InputStream stream = open(resolver, source)) { BitmapFactory.decodeStream(stream, null, bounds); }
            validateBounds(bounds.outWidth, bounds.outHeight);
            int orientation = orientation(resolver, source);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_LONG_SIDE);
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            try (InputStream stream = open(resolver, source)) { decoded = BitmapFactory.decodeStream(stream, null, options); }
            if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) throw new IOException("사진을 읽을 수 없어요.");
            oriented = orient(decoded, orientation);
            int longest = Math.max(oriented.getWidth(), oriented.getHeight());
            if (longest > MAX_LONG_SIDE) {
                float ratio = MAX_LONG_SIDE / (float) longest;
                scaled = Bitmap.createScaledBitmap(oriented, Math.max(1, Math.round(oriented.getWidth() * ratio)),
                        Math.max(1, Math.round(oriented.getHeight() * ratio)), true);
            } else scaled = oriented;
            output = createOwnFile(appCache, "upload-");
            // Re-encoding pixels does not copy source EXIF (including GPS, date, or device metadata).
            try (OutputStream stream = new LimitedOutput(new FileOutputStream(output))) {
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, stream)) throw new IOException("사진을 압축하지 못했어요.");
                stream.flush();
            }
            if (!output.isFile() || output.length() <= 0 || output.length() > MAX_OUTPUT_BYTES)
                throw new IOException("사진 파일을 준비하지 못했어요.");
            return new Prepared(appCache, output, scaled.getWidth(), scaled.getHeight());
        } catch (OutOfMemoryError tooLarge) {
            dispose(appCache, output); throw new IOException("사진이 너무 커요. 다른 사진을 선택해주세요.");
        } catch (IOException failure) {
            dispose(appCache, output); throw failure;
        } catch (RuntimeException unavailable) {
            dispose(appCache, output); throw new IOException("사진에 접근하거나 처리하지 못했어요.");
        } finally {
            Set<Bitmap> unique = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Bitmap value : Arrays.asList(scaled, oriented, decoded))
                if (value != null && unique.add(value) && !value.isRecycled()) value.recycle();
        }
    }

    /** Only app-owned UUID JPEGs immediately inside the validated meal-photos cache may be removed. */
    public static void dispose(File appCache, File file) {
        if (appCache == null || file == null) return;
        try {
            File cache = appCache.getCanonicalFile();
            File directory = new File(cache, "meal-photos");
            if (!directory.getCanonicalFile().equals(directory) || !file.getCanonicalFile().equals(file.getAbsoluteFile())
                    || !directory.equals(file.getCanonicalFile().getParentFile())
                    || !file.getName().matches("(?:capture|upload)-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg")) return;
            if (file.isFile()) file.delete();
        } catch (IOException | RuntimeException ignored) { /* Never broaden deletion to caller URI/parent. */ }
    }

    static int sampleSize(int width, int height, int maxLongSide) {
        int sample = 1; int longest = Math.max(width, height);
        while ((long) longest / sample > (long) maxLongSide * 2 && sample <= 1 << 28) sample *= 2;
        return sample;
    }

    static void validateBounds(int width, int height) throws IOException {
        if (width <= 0 || height <= 0) throw new IOException("지원하지 않거나 손상된 사진이에요.");
        if (width > MAX_SOURCE_DIMENSION || height > MAX_SOURCE_DIMENSION || (long) width * height > MAX_SOURCE_PIXELS)
            throw new IOException("사진 해상도가 너무 커요. 다른 사진을 선택해주세요.");
    }

    private static InputStream open(ContentResolver resolver, Uri source) throws IOException {
        try {
            InputStream stream = resolver.openInputStream(source);
            if (stream != null) return stream;
        } catch (IOException | RuntimeException ignored) { /* Do not retain provider URI/error text. */ }
        throw new IOException("사진을 열 수 없어요.");
    }

    private static int orientation(ContentResolver resolver, Uri source) {
        try (InputStream stream = open(resolver, source)) {
            return new ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException ignored) { return ExifInterface.ORIENTATION_NORMAL; }
    }

    private static Bitmap orient(Bitmap source, int orientation) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1f, 1f); break;
            case ExifInterface.ORIENTATION_ROTATE_180: matrix.setRotate(180f); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.setRotate(180f); matrix.postScale(-1f, 1f); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: matrix.setRotate(90f); matrix.postScale(-1f, 1f); break;
            case ExifInterface.ORIENTATION_ROTATE_90: matrix.setRotate(90f); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: matrix.setRotate(-90f); matrix.postScale(-1f, 1f); break;
            case ExifInterface.ORIENTATION_ROTATE_270: matrix.setRotate(-90f); break;
            default: return source;
        }
        return Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
    }

    private static File createOwnFile(File appCache, String prefix) throws IOException {
        if (appCache == null) throw new IOException("임시 저장소를 사용할 수 없어요.");
        File cache = appCache.getCanonicalFile();
        if (!cache.isDirectory()) throw new IOException("임시 저장소를 사용할 수 없어요.");
        File directory = new File(cache, "meal-photos");
        if (!directory.getCanonicalFile().equals(directory) || (!directory.exists() && !directory.mkdir()) || !directory.isDirectory())
            throw new IOException("임시 저장소를 만들지 못했어요.");
        File file = new File(directory, prefix + UUID.randomUUID() + ".jpg");
        if (!file.createNewFile()) throw new IOException("사진 파일을 만들지 못했어요.");
        file.setReadable(false, false); file.setWritable(false, false);
        file.setReadable(true, true); file.setWritable(true, true);
        return file;
    }

    private static final class LimitedOutput extends FilterOutputStream {
        private long written;
        LimitedOutput(OutputStream output) { super(output); }
        @Override public void write(int value) throws IOException { bound(1); out.write(value); }
        @Override public void write(byte[] bytes, int offset, int length) throws IOException { bound(length); out.write(bytes, offset, length); }
        private void bound(int length) throws IOException {
            if (length < 0 || written + length > MAX_OUTPUT_BYTES) throw new IOException("사진 파일이 너무 커요.");
            written += length;
        }
    }

    public static final class Prepared {
        public final File file;
        public final int width, height;
        private final File cache;
        private Prepared(File cache, File file, int width, int height) { this.cache = cache; this.file = file; this.width = width; this.height = height; }
        public void delete() { dispose(cache, file); }
    }
}
