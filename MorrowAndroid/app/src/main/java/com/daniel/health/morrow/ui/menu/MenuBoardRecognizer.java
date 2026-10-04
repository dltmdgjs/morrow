package com.daniel.health.morrow.ui.menu;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.exifinterface.media.ExifInterface;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bundled Korean/Latin OCR. No network client, file output, analytics, or raw-text logging.
 * Call success/failure on the main thread. Cancel/close suppress callbacks, including queued ones.
 * Only one operation may own image/model memory at a time. A cancelled ML Kit task is allowed to
 * finish before recycling its bitmap: recycling while native inference still reads it is unsafe.
 * The caller owns the input content URI and must dispose of its temporary photo separately.
 */
public final class MenuBoardRecognizer implements AutoCloseable {
    public static final int MAX_INPUT_BYTES = 10 * 1024 * 1024;
    public static final int MAX_IMAGE_SIDE = 2048;
    public static final long TIMEOUT_MILLIS = 20_000L;
    private static final String FALLBACK = "메뉴 글자를 읽지 못했어요. 메뉴 이름을 직접 입력해 주세요.";
    private final ContentResolver resolver;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final Object lock = new Object();
    private final long timeoutMillis;
    private boolean closed;
    private Job active;

    public interface Cancellable { void cancel(); }
    public interface Callback {
        void success(List<String> candidates);
        void failure(String userMessage);
    }

    public MenuBoardRecognizer(Context context) {
        this(context, TIMEOUT_MILLIS);
    }

    MenuBoardRecognizer(Context context, long timeoutMillis) {
        if (timeoutMillis <= 0) throw new IllegalArgumentException("positive timeout required");
        this.timeoutMillis = timeoutMillis;
        resolver = context.getApplicationContext().getContentResolver();
    }

    /** Accepts a granted content URI only. Candidates are suggestions requiring user review. */
    public Cancellable recognize(Uri source, Callback callback) {
        if (callback == null) throw new IllegalArgumentException("callback required");
        Job job = new Job(callback);
        synchronized (lock) {
            if (closed) { job.cancel(); return job; }
            if (active != null) {
                job.fail("이전 사진을 처리하고 있어요. 잠시 뒤 다시 시도하거나 메뉴를 직접 입력해 주세요.");
                return job;
            }
            active = job;
        }
        main.postDelayed(job.timeout, timeoutMillis);
        try { decoder.execute(() -> job.decodeAndRecognize(source)); }
        catch (RejectedExecutionException error) { job.release(); job.fail(FALLBACK); }
        return job;
    }

    @Override public void close() {
        synchronized (lock) {
            if (closed) return;
            closed = true;
            if (active != null) active.cancel();
        }
        // Running decode observes interruption/cancellation; no bitmap is recycled under inference.
        decoder.shutdownNow();
    }

    private final class Job implements Cancellable {
        final Callback callback;
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicBoolean terminal = new AtomicBoolean();
        final Runnable timeout = () -> fail("사진 인식이 오래 걸려 중단했어요. 메뉴 이름을 직접 입력해 주세요.");
        Bitmap bitmap;
        TextRecognizer model;
        Job(Callback callback) { this.callback = callback; }

        @Override public void cancel() {
            cancelled.set(true);
            terminal.set(true);
            main.removeCallbacks(timeout);
        }

        boolean stopped() {
            synchronized (lock) { return closed || cancelled.get() || terminal.get(); }
        }

        void decodeAndRecognize(Uri source) {
            boolean inferenceOwnsBitmap = false;
            try {
                if (stopped()) return;
                if (source == null || !"content".equalsIgnoreCase(source.getScheme()))
                    throw new IOException("content image required");
                byte[] encoded = readBounded(source, this);
                if (stopped()) return;
                bitmap = decodeImage(encoded);
                if (stopped()) return;
                model = TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
                model.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener(task -> {
                    try {
                        if (stopped()) return;
                        if (!task.isSuccessful() || task.getResult() == null) { fail(FALLBACK); return; }
                        // Do not materialize or retain an unbounded full-page getText() string.
                        List<String> candidates = MenuBoardCandidateParser.parse(boundedText(task.getResult()));
                        if (candidates.isEmpty()) fail(FALLBACK); else succeed(candidates);
                    } finally { release(); }
                });
                inferenceOwnsBitmap = true;
            } catch (IOException | RuntimeException | OutOfMemoryError error) {
                fail(FALLBACK);
            } finally {
                if (!inferenceOwnsBitmap) release();
            }
        }

        void succeed(List<String> candidates) {
            if (!terminal.compareAndSet(false, true)) return;
            main.removeCallbacks(timeout);
            main.post(() -> { if (canDeliver()) callback.success(candidates); });
        }

        void fail(String message) {
            if (!terminal.compareAndSet(false, true)) return;
            main.removeCallbacks(timeout);
            main.post(() -> { if (canDeliver()) callback.failure(message); });
        }

        boolean canDeliver() {
            synchronized (lock) { return !closed && !cancelled.get(); }
        }

        void release() {
            try {
                if (model != null) model.close();
            } finally {
                model = null;
                if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
                bitmap = null;
                main.removeCallbacks(timeout);
                synchronized (lock) { if (active == this) active = null; }
            }
        }
    }

    private byte[] readBounded(Uri source, Job job) throws IOException {
        try (InputStream input = resolver.openInputStream(source);
             ByteArrayOutputStream output = new ByteArrayOutputStream(64 * 1024)) {
            if (input == null) throw new IOException("image unavailable");
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (job.stopped() || Thread.currentThread().isInterrupted()) throw new IOException("cancelled");
                total += count;
                if (total > MAX_INPUT_BYTES) throw new IOException("image too large");
                output.write(buffer, 0, count);
            }
            if (total == 0) throw new IOException("empty image");
            return output.toByteArray();
        }
    }

    static Bitmap decodeImage(byte[] encoded) throws IOException {
        if (encoded == null || encoded.length == 0 || encoded.length > MAX_INPUT_BYTES)
            throw new IOException("image too large or empty");
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(encoded, 0, encoded.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 30_000
                || bounds.outHeight > 30_000 || (long) bounds.outWidth * bounds.outHeight > 100_000_000L)
            throw new IOException("unsupported dimensions");
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inSampleSize = 1;
        while ((Math.max(bounds.outWidth, bounds.outHeight) + options.inSampleSize - 1)
                / options.inSampleSize > MAX_IMAGE_SIDE) options.inSampleSize *= 2;
        Bitmap decoded = BitmapFactory.decodeByteArray(encoded, 0, encoded.length, options);
        if (decoded == null) throw new IOException("unsupported image");
        try {
            int orientation;
            try (ByteArrayInputStream stream = new ByteArrayInputStream(encoded)) {
                orientation = new ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL);
            }
            Matrix transform = orientationMatrix(orientation);
            if (!transform.isIdentity()) {
                Bitmap oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), transform, true);
                if (oriented != decoded) { decoded.recycle(); decoded = oriented; }
            }
            if (Math.max(decoded.getWidth(), decoded.getHeight()) > MAX_IMAGE_SIDE) {
                double ratio = MAX_IMAGE_SIDE / (double) Math.max(decoded.getWidth(), decoded.getHeight());
                Bitmap scaled = Bitmap.createScaledBitmap(decoded, Math.max(1, (int) (decoded.getWidth() * ratio)),
                        Math.max(1, (int) (decoded.getHeight() * ratio)), true);
                if (scaled != decoded) { decoded.recycle(); decoded = scaled; }
            }
            return decoded;
        } catch (IOException | RuntimeException | OutOfMemoryError error) {
            decoded.recycle();
            throw error;
        }
    }

    private static Matrix orientationMatrix(int orientation) {
        Matrix result = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: result.setScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_180: result.setRotate(180); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: result.setScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: result.setRotate(90); result.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_90: result.setRotate(90); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: result.setRotate(-90); result.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_270: result.setRotate(-90); break;
            default: break;
        }
        return result;
    }

    private static String boundedText(Text text) {
        StringBuilder result = new StringBuilder();
        outer: for (Text.TextBlock block : text.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                int remaining = MenuBoardCandidateParser.MAX_RAW_CHARS - result.length();
                if (remaining <= 0) break outer;
                String value = line.getText();
                result.append(value, 0, Math.min(value.length(), remaining));
                if (result.length() < MenuBoardCandidateParser.MAX_RAW_CHARS) result.append('\n');
            }
        }
        return result.toString();
    }
}
