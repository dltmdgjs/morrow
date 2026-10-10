package com.daniel.health.morrow;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.daniel.health.morrow.data.ExerciseMediaUrls;
import com.daniel.health.morrow.remote.ExerciseMediaHttp;
import com.daniel.health.morrow.ui.IconView;

/** Foreground-only, in-app playback of public exercise media. No download or disk cache. */
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class ExerciseVideoActivity extends AppCompatActivity {
    public static final String EXTRA_VIDEO_URL = "exercise_video_url";
    public static final String EXTRA_IMAGE_URL = "exercise_video_image_url";
    public static final String EXTRA_TITLE = "exercise_video_title";
    public static final String EXTRA_DESCRIPTION = "exercise_video_description";
    public static final String EXTRA_SOURCE = "exercise_video_source";
    public static final String EXTRA_DURATION = "exercise_video_duration";
    private static final String STATE_POSITION = "exercise_video_position";
    private static final String STATE_PLAY = "exercise_video_play";
    private static final int BACKGROUND = 0xFF0B1220;
    private static final int SURFACE = 0xFF172238;
    private static final int MUTED = 0xFFADBBD0;
    private static final int ACCENT = 0xFF7995FF;

    private PlayerView playerView;
    private ExoPlayer player;
    private View loading;
    private LinearLayout errorSection;
    private TextView errorText, retry;
    private String videoUrl;
    private long playbackPosition;
    private boolean playbackRequested = true;
    private boolean started, resumed;

    /** Explicit, app-private navigation. Video URLs never become external browser intents. */
    public static Intent intent(Context context, ExerciseGuides.Exercise exercise) {
        Intent intent = new Intent(context, ExerciseVideoActivity.class);
        if (exercise != null) {
            intent.putExtra(EXTRA_VIDEO_URL, ExerciseMediaUrls.videoUrl(exercise.videoUrl));
            intent.putExtra(EXTRA_IMAGE_URL, ExerciseMediaUrls.imageUrl(exercise.imageUrl));
            intent.putExtra(EXTRA_TITLE, exercise.title);
            intent.putExtra(EXTRA_DESCRIPTION, exercise.description);
            intent.putExtra(EXTRA_SOURCE, exercise.source);
            intent.putExtra(EXTRA_DURATION, exercise.duration);
        }
        return intent;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        videoUrl = ExerciseMediaUrls.videoUrl(rawVideoExtra());
        if (state != null) {
            playbackPosition = Math.max(0, state.getLong(STATE_POSITION, 0));
            playbackRequested = state.getBoolean(STATE_PLAY, false);
        }
        createScreen();
        if (videoUrl == null) showError("재생할 수 없는 영상 주소입니다.", false);
    }

    private void createScreen() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        root.setTag("exercise-video-screen");
        setContentView(root);
        WindowCompat.getInsetsController(getWindow(), root).setAppearanceLightStatusBars(false);
        WindowCompat.getInsetsController(getWindow(), root).setAppearanceLightNavigationBars(false);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            Insets safe = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(root);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(8), dp(20), dp(8));
        FrameLayout back = new FrameLayout(this);
        back.setTag("exercise-video-back");
        back.setContentDescription("운동 영상 닫기");
        back.setFocusable(true);
        back.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, rounded(Color.WHITE, 24)));
        IconView arrow = new IconView(this, "arrow-left", Color.WHITE);
        back.addView(arrow, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView heading = text("운동 자세", 17, Color.WHITE, true);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(0, -2, 1);
        headingParams.leftMargin = dp(8);
        header.addView(heading, headingParams);
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(14), dp(20), dp(28));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        String title = extra(EXTRA_TITLE, 300);
        TextView titleView = text(title.isEmpty() ? "운동 영상" : title, 26, Color.WHITE, true);
        titleView.setTag("exercise-video-title");
        add(content, titleView, 0);
        String source = extra(EXTRA_SOURCE, 100);
        String duration = extra(EXTRA_DURATION, 100);
        if (source.isEmpty()) source = ExerciseGuides.SOURCE;
        TextView metadata = text(source + (duration.isEmpty() ? "" : " · " + duration), 13, MUTED, false);
        add(content, metadata, 10);

        AspectVideoFrame video = new AspectVideoFrame(this);
        video.setBackground(rounded(Color.BLACK, 18));
        video.setClipToOutline(true);
        playerView = (PlayerView) getLayoutInflater().inflate(R.layout.exercise_video_player, video, false);
        playerView.setTag("exercise-video-player");
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER);
        playerView.setControllerHideOnTouch(true);
        video.addView(playerView, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout loadingPanel = new LinearLayout(this);
        loadingPanel.setTag("exercise-video-loading");
        loadingPanel.setOrientation(LinearLayout.VERTICAL);
        loadingPanel.setGravity(Gravity.CENTER);
        loadingPanel.setBackgroundColor(0xA6000000);
        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        loadingPanel.addView(progress, new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView loadingText = text("영상을 불러오는 중", 13, Color.WHITE, false);
        LinearLayout.LayoutParams loadingTextParams = new LinearLayout.LayoutParams(-2, -2);
        loadingTextParams.topMargin = dp(12);
        loadingPanel.addView(loadingText, loadingTextParams);
        loadingPanel.setVisibility(View.GONE);
        video.addView(loadingPanel, new FrameLayout.LayoutParams(-1, -1));
        loading = loadingPanel;
        add(content, video, 24);

        errorSection = new LinearLayout(this);
        errorSection.setOrientation(LinearLayout.VERTICAL);
        errorSection.setPadding(dp(18), dp(18), dp(18), dp(18));
        errorSection.setBackground(rounded(SURFACE, 16));
        errorText = text("", 14, Color.WHITE, false);
        errorText.setTag("exercise-video-error");
        errorText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        errorSection.addView(errorText, new LinearLayout.LayoutParams(-1, -2));
        retry = text("다시 재생", 14, Color.WHITE, true);
        retry.setTag("exercise-video-retry");
        retry.setGravity(Gravity.CENTER);
        retry.setPadding(dp(20), 0, dp(20), 0);
        retry.setFocusable(true);
        retry.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(0xFF3458DB, 12), null));
        retry.setOnClickListener(view -> retryPlayback());
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(-2, dp(48));
        retryParams.topMargin = dp(14);
        errorSection.addView(retry, retryParams);
        errorSection.setVisibility(View.GONE);
        add(content, errorSection, 14);

        String description = extra(EXTRA_DESCRIPTION, 4000);
        if (!description.isEmpty()) {
            add(content, text("동작 안내", 15, Color.WHITE, true), 26);
            TextView descriptionView = text(description, 15, MUTED, false);
            descriptionView.setTextIsSelectable(true);
            descriptionView.setLineSpacing(dp(5), 1f);
            add(content, descriptionView, 10);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        if (videoUrl != null) initializePlayer();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (player != null) player.setPlayWhenReady(playbackRequested);
    }

    @Override protected void onPause() {
        rememberPlayback();
        resumed = false;
        if (player != null) player.pause();
        clearKeepScreenOn();
        super.onPause();
    }

    @Override protected void onStop() {
        started = false;
        releasePlayer();
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        rememberPlayback();
        state.putLong(STATE_POSITION, playbackPosition);
        state.putBoolean(STATE_PLAY, playbackRequested);
        super.onSaveInstanceState(state);
    }

    private void initializePlayer() {
        if (player != null || !started || videoUrl == null) return;
        hideError();
        OkHttpDataSource.Factory dataSource = new OkHttpDataSource.Factory(ExerciseMediaHttp.client());
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(dataSource))
                .setSeekBackIncrementMs(10_000)
                .setSeekForwardIncrementMs(10_000)
                .build();
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        player.setHandleAudioBecomingNoisy(true);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                loading.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                if (state == Player.STATE_ENDED) playbackRequested = false;
            }

            @Override public void onIsPlayingChanged(boolean isPlaying) {
                if (isPlaying && resumed) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else clearKeepScreenOn();
            }

            @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                if (resumed) playbackRequested = playWhenReady;
            }

            @Override public void onPlayerError(PlaybackException error) {
                // Never display raw upstream URLs, response bodies or network exception messages.
                playbackRequested = false;
                showError("영상을 재생하지 못했어요. 연결을 확인한 뒤 다시 시도해 주세요.", true);
            }
        });
        playerView.setPlayer(player);
        MediaItem.Builder item = new MediaItem.Builder().setUri(videoUrl);
        String mimeType = ExerciseMediaUrls.mimeType(videoUrl);
        if (mimeType != null) item.setMimeType(mimeType);
        player.setMediaItem(item.build());
        player.seekTo(playbackPosition);
        player.setPlayWhenReady(resumed && playbackRequested);
        player.prepare();
    }

    private void retryPlayback() {
        if (videoUrl == null || !started || !resumed) return;
        hideError();
        playbackRequested = true;
        if (player == null) initializePlayer();
        if (player != null) {
            player.setPlayWhenReady(true);
            player.prepare();
        }
    }

    private void rememberPlayback() {
        if (player == null) return;
        playbackPosition = Math.max(0, player.getCurrentPosition());
        if (resumed) playbackRequested = player.getPlaybackState() != Player.STATE_ENDED
                && player.getPlayerError() == null && player.getPlayWhenReady();
    }

    private void releasePlayer() {
        rememberPlayback();
        if (player != null) {
            playerView.setPlayer(null);
            player.release();
            player = null;
        }
        loading.setVisibility(View.GONE);
        clearKeepScreenOn();
    }

    private void showError(String message, boolean canRetry) {
        loading.setVisibility(View.GONE);
        playerView.hideController();
        errorText.setText(message);
        retry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
        errorSection.setVisibility(View.VISIBLE);
        clearKeepScreenOn();
    }

    private void hideError() { errorSection.setVisibility(View.GONE); }
    private void clearKeepScreenOn() { getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }

    private String rawVideoExtra() {
        try {
            String value = getIntent().getStringExtra(EXTRA_VIDEO_URL);
            // Unlike display text, a URL must be validated exactly as received.
            return value != null && value.length() <= 4096 ? value : null;
        } catch (RuntimeException invalid) { return null; }
    }

    private String extra(String name, int max) {
        try {
            String value = getIntent().getStringExtra(name);
            if (value == null || value.length() > max) return "";
            return value.trim().replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "");
        } catch (RuntimeException invalid) { return ""; }
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setFontFeatureSettings("kern");
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private void add(LinearLayout parent, View child, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topMargin);
        parent.addView(child, params);
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private static final class AspectVideoFrame extends FrameLayout {
        AspectVideoFrame(Context context) { super(context); }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int height = Math.round(width * 9f / 16f);
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        }
    }
}
