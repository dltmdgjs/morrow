package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.daniel.health.morrow.data.ExerciseMediaUrls;
import com.daniel.health.morrow.remote.ExerciseMediaHttp;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Source-provided preview plus a single accessible play action. Images stay in memory only. */
@SuppressLint("ViewConstructor")
public final class ExerciseThumbnailView extends FrameLayout {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final LruCache<String, Bitmap> PREVIEWS = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
    };
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ImageView image;
    private final View placeholder;
    private final String imageUrl;
    private Call request;
    private int generation;
    private boolean loaded;

    public ExerciseThumbnailView(Context context, ExerciseGuides.Exercise exercise, int index) {
        super(context);
        imageUrl = ExerciseMediaUrls.imageUrl(exercise.imageUrl);
        setTag("exercise-guide-video-" + index);
        setMinimumHeight(dp(context, 148));
        setBackground(round(context, INK, 12, 0)); setClipToOutline(true);
        setClickable(true); setFocusable(true);
        setContentDescription(exercise.title + " 자세 영상 보기 · 앱에서 재생"
                + (exercise.duration.isEmpty() ? "" : " · 재생시간 " + exercise.duration));

        placeholder = new Placeholder(context);
        placeholder.setTag("exercise-guide-preview-placeholder-" + index);
        addView(placeholder, new LayoutParams(-1, -1));
        image = new ImageView(context); image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setTag("exercise-guide-thumbnail-" + index);
        image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setVisibility(INVISIBLE); addView(image, new LayoutParams(-1, -1));

        View shade = new View(context);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x3010192B, 0x0010192B, 0xCA10192B}));
        addView(shade, new LayoutParams(-1, -1));
        View play = new PlaySymbol(context); play.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(play, new LayoutParams(dp(context, 60), dp(context, 60), Gravity.CENTER));
        TextView label = text(context, "자세 영상 보기", 13, WHITE, true);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams labelParams = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        labelParams.leftMargin = dp(context, 14); labelParams.bottomMargin = dp(context, 12);
        addView(label, labelParams);
        if (!exercise.duration.isEmpty()) {
            TextView duration = text(context, exercise.duration, 11, WHITE, false);
            duration.setSingleLine(true); duration.setMaxWidth(dp(context, 108));
            duration.setEllipsize(android.text.TextUtils.TruncateAt.END);
            duration.setPadding(dp(context, 7), dp(context, 4), dp(context, 7), dp(context, 4));
            duration.setBackground(round(context, 0xAA10192B, 6, 0));
            duration.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams params = new LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            params.topMargin = dp(context, 10); params.rightMargin = dp(context, 10);
            addView(duration, params);
        }
        // All decorative children share this one button's accessibility action.
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setFocusable(false);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) width = dp(getContext(), 320);
        int height = Math.max(getMinimumHeight(), Math.round(width * 9f / 16f));
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info); info.setClassName("android.widget.Button");
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); loadPreview(); }

    @Override protected void onDetachedFromWindow() {
        generation++;
        if (request != null) request.cancel();
        request = null;
        super.onDetachedFromWindow();
    }

    private void loadPreview() {
        if (loaded || request != null || imageUrl == null) return;
        Bitmap cached = PREVIEWS.get(imageUrl);
        if (cached != null) { show(cached); return; }
        int active = ++generation;
        Call call = ExerciseMediaHttp.client().newCall(new Request.Builder().url(imageUrl).get().build());
        call.timeout().timeout(12, java.util.concurrent.TimeUnit.SECONDS);
        request = call;
        call.enqueue(new Callback() {
            @Override public void onFailure(Call ignored, IOException failure) { completed(active, null); }
            @Override public void onResponse(Call ignored, Response response) {
                Bitmap preview = null;
                try (Response owned = response) {
                    ResponseBody body = owned.body();
                    if (owned.isSuccessful() && body != null && body.contentLength() <= MAX_BYTES) {
                        preview = decode(read(body.byteStream()));
                    }
                } catch (IOException | RuntimeException ignoredError) { /* Keep the playable placeholder. */ }
                completed(active, preview);
            }
        });
    }

    private void completed(int active, Bitmap preview) {
        main.post(() -> {
            if (active != generation || !isAttachedToWindow()) {
                if (preview != null) preview.recycle();
                return;
            }
            request = null;
            if (preview != null) { PREVIEWS.put(imageUrl, preview); show(preview); }
        });
    }

    private void show(Bitmap preview) {
        loaded = true; image.setImageBitmap(preview); image.setVisibility(VISIBLE); placeholder.setVisibility(GONE);
    }

    private static byte[] read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int length;
        while ((length = input.read(chunk)) != -1) {
            if (output.size() + length > MAX_BYTES) throw new IOException("Preview too large");
            output.write(chunk, 0, length);
        }
        return output.toByteArray();
    }

    private static Bitmap decode(byte[] bytes) {
        BitmapFactory.Options dimensions = new BitmapFactory.Options(); dimensions.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, dimensions);
        if (dimensions.outWidth <= 0 || dimensions.outHeight <= 0
                || (long) dimensions.outWidth * dimensions.outHeight > 16_000_000L) return null;
        BitmapFactory.Options options = new BitmapFactory.Options(); options.inPreferredConfig = Bitmap.Config.RGB_565;
        options.inSampleSize = 1;
        while (dimensions.outWidth / options.inSampleSize > 1280 || dimensions.outHeight / options.inSampleSize > 720) {
            options.inSampleSize *= 2;
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private static final class Placeholder extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Placeholder(Context context) { super(context); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xFF253B58);
            paint.setColor(0xFF354F70); canvas.drawCircle(getWidth() * .16f, getHeight() * .34f, getHeight() * .64f, paint);
            paint.setColor(0xFF314766); canvas.drawCircle(getWidth() * .98f, getHeight() * 1.02f, getHeight() * .65f, paint);
            paint.setColor(0xFFCBD8ED); paint.setTextSize(dp(getContext(), 11));
            paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            canvas.drawText("영상 미리보기", dp(getContext(), 14), dp(getContext(), 24), paint);
        }
    }

    private static final class PlaySymbol extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path triangle = new Path();
        PlaySymbol(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            paint.setColor(0xF2FFFFFF);
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) * .47f, paint);
            paint.setColor(BLUE); triangle.reset();
            triangle.moveTo(getWidth() * .42f, getHeight() * .31f);
            triangle.lineTo(getWidth() * .42f, getHeight() * .69f);
            triangle.lineTo(getWidth() * .70f, getHeight() * .50f); triangle.close();
            canvas.drawPath(triangle, paint);
        }
    }
}
