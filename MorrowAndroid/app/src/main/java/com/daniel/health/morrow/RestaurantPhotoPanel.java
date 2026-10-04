package com.daniel.health.morrow;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.ChoiceSheet;
import com.daniel.health.morrow.ui.DesignUi;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.BiConsumer;
import retrofit2.Call;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Visible-card-only, bounded, memory-only photo surface. No preview prefetch or saved state. */
@SuppressLint("ViewConstructor") // Programmatic-only: requires an authenticated source and lifecycle owner, never XML-inflated.
final class RestaurantPhotoPanel extends LinearLayout {
    private static final int MAX_BYTES = 1_048_576;
    private static final long MAX_PIXELS = 2_000_000;
    interface PhotoSource {
        Call<?> request(String photoName, HealthGateway.Callback<byte[]> callback);
        BooleanSupplier sessionValidity();
    }
    private final PhotoSource source;
    private final List<NearbyRestaurantsActivity.Photo> photos;
    private final ExecutorService decoder;
    private final BooleanSupplier ownerActive;
    private final BiConsumer<String, String> openExternal;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ImageView image;
    private final LinearLayout placeholder, credits;
    private final TextView status, retry;
    private final DesignUi.ActionButton choose;
    private final String restaurant;
    private Call<?> request;
    private Future<?> decodeTask;
    private Bitmap bitmap;
    private BooleanSupplier sessionValid;
    private int selected, generation;
    private boolean disposed, loading, automaticAttempted;
    private final Runnable verifySession = new Runnable() {
        @Override public void run() {
            if (disposed || bitmap == null) return;
            if (!visibleOwner()) clear();
            else if (sessionValid == null || !sessionValid.getAsBoolean()) abandon(generation);
            else main.postDelayed(this, 750);
        }
    };

    RestaurantPhotoPanel(NearbyRestaurantsActivity activity, HealthGateway gateway, String restaurant,
                         List<NearbyRestaurantsActivity.Photo> photos, ExecutorService decoder,
                         BooleanSupplier ownerActive, BiConsumer<String, String> openExternal) {
        this(activity, new PhotoSource() {
            @Override public Call<?> request(String name, HealthGateway.Callback<byte[]> callback) { return gateway.nearbyRestaurantPhoto(name, callback); }
            @Override public BooleanSupplier sessionValidity() { return gateway.sessionValidity(); }
        }, restaurant, photos, decoder, ownerActive, openExternal);
    }

    RestaurantPhotoPanel(NearbyRestaurantsActivity activity, PhotoSource source, String restaurant,
                         List<NearbyRestaurantsActivity.Photo> photos, ExecutorService decoder,
                         BooleanSupplier ownerActive, BiConsumer<String, String> openExternal) {
        super(activity);
        this.source = source; this.restaurant = restaurant; this.photos = photos; this.decoder = decoder;
        this.ownerActive = ownerActive; this.openExternal = openExternal;
        setOrientation(VERTICAL); setSaveEnabled(false); setSaveFromParentEnabled(false);
        FrameLayout frame = new FrameLayout(activity);
        frame.setBackground(round(activity, SOFT, 16, 0)); frame.setClipToOutline(true);
        image = new ImageView(activity); image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setContentDescription(restaurant + " · Google Maps 식당 사진"); image.setSaveEnabled(false);
        image.setVisibility(GONE); frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        placeholder = column(activity); placeholder.setGravity(Gravity.CENTER);
        placeholder.setPadding(dp(activity, 20), dp(activity, 16), dp(activity, 20), dp(activity, 16));
        placeholder.addView(text(activity, "식당 사진", 18, INK, true));
        add(placeholder, text(activity, "카드가 보이면 사진을 불러와요.", 12, MUTED, false), 7);
        retry = text(activity, "사진 다시 보기", 12, BLUE, true);
        retry.setGravity(Gravity.CENTER); retry.setMinHeight(dp(activity, 48));
        retry.setPadding(dp(activity, 12), 0, dp(activity, 12), 0);
        retry.setPaintFlags(retry.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        retry.setContentDescription(restaurant + " 사진 다시 불러오기");
        retry.setFocusable(true); retry.setOnClickListener(unused -> loadSelected()); retry.setVisibility(GONE);
        add(placeholder, retry, 6); frame.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
        addView(frame, new LinearLayout.LayoutParams(-1, dp(activity, 160)));
        status = text(activity, "", 12, MUTED, false); status.setVisibility(GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); add(this, status, 6);
        credits = column(activity); add(this, credits, 7);
        choose = button(activity, "다른 사진 보기", false, () -> {
            String[] labels = new String[photos.size()];
            for (int i = 0; i < labels.length; i++) labels[i] = "사진 " + (i + 1) + " · " + photos.get(i).authorLabel();
            ChoiceSheet.show(activity, "식당 사진", "보고 싶은 사진을 선택하세요.", labels, selected, index -> {
                if (disposed || !visibleOwner()) return;
                clear(); selected = index; renderCredits(); loadSelected();
            });
        });
        choose.setVisibility(photos.size() > 1 ? VISIBLE : GONE); add(this, choose, 4);
        renderCredits();
    }

    private void renderCredits() {
        credits.removeAllViews();
        NearbyRestaurantsActivity.Photo photo = photos.get(selected);
        if (photo.authors.isEmpty()) credits.addView(text(getContext(), "사진 제공 · Google Maps", 12, MUTED, false));
        for (NearbyRestaurantsActivity.PhotoAuthor author : photo.authors) {
            TextView credit = text(getContext(), "사진 제공 · " + author.displayName, 12,
                    author.uri.isEmpty() ? MUTED : BLUE, false);
            if (!author.uri.isEmpty()) {
                // Small typography keeps attribution unobtrusive; the whole 48dp row remains tappable.
                credit.setMinHeight(dp(getContext(), 48)); credit.setGravity(Gravity.CENTER_VERTICAL);
                credit.setPaintFlags(credit.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
                credit.setFocusable(true);
                credit.setContentDescription(restaurant + " 사진 제공자 " + author.displayName + "의 프로필 열기");
                credit.setOnClickListener(unused -> {
                    if (!disposed && visibleOwner()) openExternal.accept("사진 제공자 정보", author.uri);
                });
            }
            credits.addView(credit, new LinearLayout.LayoutParams(-1, -2));
        }
        boolean hasSource = !photo.googleMapsUri.isEmpty();
        image.setClickable(hasSource); image.setFocusable(hasSource);
        image.setContentDescription(restaurant + " · Google Maps 식당 사진"
                + (hasSource ? " · Google Maps에서 이 사진 열기" : ""));
        image.setOnClickListener(hasSource ? unused -> {
            if (!disposed && visibleOwner()) openExternal.accept("Google Maps 사진 열기", photo.googleMapsUri);
        } : null);
    }

    /** Idempotent until the owner clears this display; previews and unattached cards never load. */
    public void ensureLoaded() {
        if (disposed || loading || bitmap != null || automaticAttempted || !visibleOwner()) return;
        loadSelected();
    }

    private boolean visibleOwner() {
        return isAttachedToWindow() && isShown() && ownerActive.getAsBoolean();
    }

    private void loadSelected() {
        if (disposed || loading || !visibleOwner()) return;
        clearState(false); automaticAttempted = true; loading = true;
        final int epoch = generation;
        sessionValid = source.sessionValidity();
        retry.setVisibility(GONE); choose.setEnabled(false);
        status.setText("사진을 불러오고 있어요…"); status.setVisibility(VISIBLE);
        if (sessionValid == null || !sessionValid.getAsBoolean()) { abandon(epoch); return; }
        request = source.request(photos.get(selected).photoName, new HealthGateway.Callback<byte[]>() {
            @Override public void onSuccess(byte[] data) {
                if (generation == epoch) request = null;
                if (!current(epoch)) { abandon(epoch); return; }
                decodeTask = decoder.submit(() -> {
                    Bitmap decoded = decode(data);
                    main.post(() -> {
                        if (!current(epoch)) { if (decoded != null) decoded.recycle(); abandon(epoch); return; }
                        decodeTask = null; loading = false; choose.setEnabled(true);
                        if (decoded == null) { failed(epoch); return; }
                        bitmap = decoded; image.setImageBitmap(decoded); image.setVisibility(VISIBLE);
                        placeholder.setVisibility(GONE); status.setVisibility(GONE);
                        main.postDelayed(verifySession, 750);
                    });
                });
            }
            @Override public void onError(ApiError failure) {
                if (generation == epoch) request = null;
                if (current(epoch)) failed(epoch); else abandon(epoch);
            }
        });
    }

    private void abandon(int epoch) {
        if (generation != epoch || disposed) return;
        boolean ownerVisible = visibleOwner();
        // Leaving the display permits a fresh attempt on return; an invalid session while
        // still visible requires manual retry and must not create a request loop.
        clearState(!ownerVisible);
        if (ownerVisible) {
            status.setText("로그인 후 사진을 다시 확인해 주세요."); status.setVisibility(VISIBLE);
            retry.setVisibility(VISIBLE);
        }
    }

    private boolean current(int epoch) {
        return !disposed && generation == epoch && visibleOwner()
                && sessionValid != null && sessionValid.getAsBoolean();
    }

    private void failed(int epoch) {
        if (generation != epoch || disposed) return;
        loading = false; retry.setVisibility(VISIBLE); choose.setEnabled(true);
        status.setText("사진을 불러오지 못했어요. 다시 확인해 주세요."); status.setVisibility(VISIBLE);
    }

    void clear() {
        clearState(true);
    }

    private void clearState(boolean resetAutomaticAttempt) {
        generation++;
        if (request != null) request.cancel(); request = null;
        if (decodeTask != null) decodeTask.cancel(true); decodeTask = null;
        main.removeCallbacks(verifySession); sessionValid = null; loading = false;
        image.setImageDrawable(null); image.setVisibility(GONE); placeholder.setVisibility(VISIBLE);
        if (bitmap != null) bitmap.recycle(); bitmap = null;
        status.setText(""); status.setVisibility(GONE); retry.setVisibility(GONE); choose.setEnabled(true);
        if (resetAutomaticAttempt) automaticAttempted = false;
    }

    void dispose() { clear(); disposed = true; }

    @Override protected void onDetachedFromWindow() {
        clear();
        super.onDetachedFromWindow();
    }

    /** Must run on decoder workers. Both encoded input and decoded allocation are bounded. */
    static Bitmap decode(byte[] data) {
        if (data == null || data.length == 0 || data.length > MAX_BYTES) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 20_000 || bounds.outHeight > 20_000
                    || !("image/jpeg".equals(bounds.outMimeType) || "image/png".equals(bounds.outMimeType) || "image/webp".equals(bounds.outMimeType))) return null;
            BitmapFactory.Options options = new BitmapFactory.Options(); options.inPreferredConfig = Bitmap.Config.RGB_565;
            options.inSampleSize = 1;
            while ((long) Math.ceil(bounds.outWidth / (double) options.inSampleSize)
                    * (long) Math.ceil(bounds.outHeight / (double) options.inSampleSize) > MAX_PIXELS) options.inSampleSize *= 2;
            Bitmap decoded = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (decoded != null && (long) decoded.getWidth() * decoded.getHeight() > MAX_PIXELS) { decoded.recycle(); return null; }
            return decoded;
        } catch (RuntimeException | OutOfMemoryError unsupported) { return null; }
    }
}
