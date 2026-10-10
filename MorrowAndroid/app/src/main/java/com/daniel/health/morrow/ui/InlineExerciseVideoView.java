package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;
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
import com.daniel.health.morrow.R;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.daniel.health.morrow.data.ExerciseMediaUrls;
import com.daniel.health.morrow.remote.ExerciseMediaHttp;
import java.lang.ref.WeakReference;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Tap-to-play native media in the chat card. No activity navigation, download, or background audio. */
@SuppressLint("ViewConstructor")
@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class InlineExerciseVideoView extends FrameLayout {
    // Weak ownership prevents an old card or its Activity from being retained after navigation.
    private static WeakReference<InlineExerciseVideoView> active = new WeakReference<>(null);
    interface PlayerFactory { Player create(Context context); }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExerciseThumbnailView thumbnail;
    private final PlayerView playerView;
    private final View loading;
    private final LinearLayout errorPanel;
    private final TextView errorText;
    private final View retry;
    private final PlayerFactory playerFactory;
    private final LifecycleOwner lifecycleOwner;
    private final String videoUrl;
    private Player player;
    private long playbackPosition;
    private boolean observingLifecycle;
    private ViewTreeObserver observedTree;

    private final Runnable detachedCleanup = () -> {
        if (!isAttachedToWindow()) suspendPlayback();
    };
    private final Runnable visibilityCheck = () -> {
        if (player != null && isAttachedToWindow() && !canPlay()) suspendPlayback();
    };
    private final ViewTreeObserver.OnScrollChangedListener scrollObserver = this::scheduleVisibilityCheck;
    private final ViewTreeObserver.OnGlobalLayoutListener layoutObserver = this::scheduleVisibilityCheck;
    private final LifecycleEventObserver lifecycleObserver = (owner, event) -> {
        if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP
                || event == Lifecycle.Event.ON_DESTROY) suspendPlayback();
    };

    public InlineExerciseVideoView(Context context, ExerciseGuides.Exercise exercise, int index) {
        this(context, exercise, index, InlineExerciseVideoView::nativePlayer);
    }

    /** Per-instance seam for deterministic in-memory media tests; never a process-wide override. */
    InlineExerciseVideoView(Context context, ExerciseGuides.Exercise exercise, int index, PlayerFactory factory) {
        super(context);
        playerFactory = factory;
        lifecycleOwner = lifecycleOwner(context);
        videoUrl = ExerciseMediaUrls.videoUrl(exercise.videoUrl);
        setTag("exercise-inline-video-" + index);
        setMinimumHeight(dp(context, 148));
        setBackground(round(context, INK, 12, 0));
        setClipToOutline(true);

        playerView = (PlayerView) LayoutInflater.from(context).inflate(R.layout.exercise_video_player, this, false);
        playerView.setTag("exercise-inline-player-" + index);
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER);
        playerView.setControllerHideOnTouch(true);
        playerView.setVisibility(GONE);
        addView(playerView, new LayoutParams(-1, -1));

        thumbnail = new ExerciseThumbnailView(context, exercise, index);
        thumbnail.setOnClickListener(unused -> playInPlace());
        addView(thumbnail, new LayoutParams(-1, -1));

        LinearLayout loadingPanel = column(context);
        loadingPanel.setTag("exercise-inline-loading-" + index);
        loadingPanel.setGravity(Gravity.CENTER);
        loadingPanel.setBackgroundColor(0x990B1220);
        ProgressBar progress = new ProgressBar(context);
        progress.setIndeterminateTintList(ColorStateList.valueOf(WHITE));
        loadingPanel.addView(progress, new LinearLayout.LayoutParams(dp(context, 26), dp(context, 26)));
        TextView loadingLabel = text(context, "영상을 불러오는 중", 12, WHITE, false);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-2, -2);
        labelParams.topMargin = dp(context, 8);
        loadingPanel.addView(loadingLabel, labelParams);
        loadingPanel.setVisibility(GONE);
        addView(loadingPanel, new LayoutParams(-1, -1));
        loading = loadingPanel;

        errorPanel = column(context);
        errorPanel.setGravity(Gravity.CENTER);
        errorPanel.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));
        errorPanel.setBackgroundColor(0xF20B1220);
        errorText = text(context, "", 12, WHITE, false);
        errorText.setTag("exercise-inline-error-" + index);
        errorText.setGravity(Gravity.CENTER);
        errorText.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        errorPanel.addView(errorText, new LinearLayout.LayoutParams(-1, -2));
        ActionButton retryButton = button(context, "다시 재생", true, this::playInPlace);
        retryButton.setTag("exercise-inline-retry-" + index);
        retryButton.setTextSize(12);
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(-2, dp(context, 48));
        retryParams.topMargin = dp(context, 8);
        errorPanel.addView(retryButton, retryParams);
        retry = retryButton;
        errorPanel.setVisibility(GONE);
        addView(errorPanel, new LayoutParams(-1, -1));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) width = dp(getContext(), 320);
        int height = Math.max(getMinimumHeight(), Math.round(width * 9f / 16f));
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        main.removeCallbacks(detachedCleanup);
        if (lifecycleOwner != null && !observingLifecycle) {
            observingLifecycle = true;
            lifecycleOwner.getLifecycle().addObserver(lifecycleObserver);
        }
        observedTree = getViewTreeObserver();
        observedTree.addOnScrollChangedListener(scrollObserver);
        observedTree.addOnGlobalLayoutListener(layoutObserver);
        scheduleVisibilityCheck();
    }

    @Override protected void onDetachedFromWindow() {
        if (observingLifecycle) {
            lifecycleOwner.getLifecycle().removeObserver(lifecycleObserver);
            observingLifecycle = false;
        }
        if (observedTree != null && observedTree.isAlive()) {
            observedTree.removeOnScrollChangedListener(scrollObserver);
            observedTree.removeOnGlobalLayoutListener(layoutObserver);
        }
        observedTree = null;
        main.removeCallbacks(visibilityCheck);
        // LiveActivity may reparent the same answer during one render. Real navigation still releases.
        main.removeCallbacks(detachedCleanup);
        main.post(detachedCleanup);
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        // Detaching a View also dispatches GONE before onDetachedFromWindow. Defer this check so
        // a same-frame reparent keeps playback; lifecycle pause still releases immediately.
        if (isAttachedToWindow() && visibility != VISIBLE) scheduleVisibilityCheck();
    }

    private void playInPlace() {
        if (!canPlay()) return;
        if (videoUrl == null) {
            showError("재생할 수 없는 영상이에요.", false);
            return;
        }
        releasePlayer();
        suspendOtherPlayback();
        errorPanel.setVisibility(GONE);
        try {
            Player created = playerFactory.create(getContext().getApplicationContext());
            if (created == null) throw new IllegalStateException("Missing player");
            player = created;
            created.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (player != created) return;
                    loading.setVisibility(state == Player.STATE_BUFFERING ? VISIBLE : GONE);
                    if (state == Player.STATE_ENDED) setKeepScreenOn(false);
                }
                @Override public void onPlayWhenReadyChanged(boolean ready, int reason) {
                    if (player != created || !ready) return;
                    if (!canPlay()) { suspendPlayback(); return; }
                    suspendOtherPlayback();
                }
                @Override public void onIsPlayingChanged(boolean playing) {
                    if (player != created) return;
                    if (playing && !canPlay()) { suspendPlayback(); return; }
                    setKeepScreenOn(playing);
                }
                @Override public void onPlayerError(PlaybackException failure) {
                    if (player != created) return;
                    releasePlayer();
                    showError("영상을 재생하지 못했어요. 연결을 확인한 뒤 다시 시도해 주세요.", true);
                }
            });
            playerView.setPlayer(created);
            playerView.setVisibility(VISIBLE);
            thumbnail.setVisibility(GONE);
            loading.setVisibility(VISIBLE);
            MediaItem.Builder item = new MediaItem.Builder().setUri(videoUrl);
            String mime = ExerciseMediaUrls.mimeType(videoUrl);
            if (mime != null) item.setMimeType(mime);
            created.setMediaItem(item.build());
            created.seekTo(playbackPosition);
            created.setPlayWhenReady(true);
            created.prepare();
            playerView.showController();
        } catch (RuntimeException unavailable) {
            releasePlayer();
            showError("영상을 재생하지 못했어요. 다시 시도해 주세요.", true);
        }
    }

    private void suspendOtherPlayback() {
        InlineExerciseVideoView previous = active.get();
        if (previous != null && previous != this) previous.suspendPlayback();
        active = new WeakReference<>(this);
    }

    private boolean canPlay() {
        if (!isAttachedToWindow() || !isShown() || getWindowVisibility() != VISIBLE
                || lifecycleOwner == null
                || !lifecycleOwner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return false;
        Rect visible = new Rect();
        return getGlobalVisibleRect(visible) && visible.height() >= Math.min(dp(getContext(), 48), getHeight());
    }

    private void scheduleVisibilityCheck() {
        main.removeCallbacks(visibilityCheck);
        main.post(visibilityCheck);
    }

    private void suspendPlayback() {
        releasePlayer();
        loading.setVisibility(GONE);
        errorPanel.setVisibility(GONE);
        playerView.setVisibility(GONE);
        thumbnail.setVisibility(VISIBLE);
    }

    private void releasePlayer() {
        Player owned = player;
        player = null;
        if (owned != null) {
            playbackPosition = owned.getPlaybackState() == Player.STATE_ENDED
                    ? 0 : Math.max(0, owned.getCurrentPosition());
            playerView.setPlayer(null);
            owned.pause();
            owned.release();
        }
        if (active.get() == this) active = new WeakReference<>(null);
        setKeepScreenOn(false);
    }

    private void showError(String message, boolean canRetry) {
        loading.setVisibility(GONE);
        playerView.hideController();
        errorText.setText(message);
        retry.setVisibility(canRetry ? VISIBLE : GONE);
        errorPanel.setVisibility(VISIBLE);
        setKeepScreenOn(false);
    }

    private static LifecycleOwner lifecycleOwner(Context context) {
        Context current = context;
        for (int i = 0; current != null && i < 16; i++) {
            if (current instanceof LifecycleOwner) return (LifecycleOwner) current;
            if (!(current instanceof ContextWrapper)) break;
            Context base = ((ContextWrapper) current).getBaseContext();
            if (base == current) break;
            current = base;
        }
        return null;
    }

    private static Player nativePlayer(Context context) {
        OkHttpDataSource.Factory dataSource = new OkHttpDataSource.Factory(ExerciseMediaHttp.client());
        ExoPlayer player = new ExoPlayer.Builder(context)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(dataSource))
                .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build();
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        player.setHandleAudioBecomingNoisy(true);
        return player;
    }
}
