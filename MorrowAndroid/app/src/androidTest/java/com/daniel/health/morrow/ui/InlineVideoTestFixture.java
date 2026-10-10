package com.daniel.health.morrow.ui;

import android.content.Context;
import android.os.Looper;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.SimpleBasePlayer;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Per-instance, in-memory native Player. No DataSource, DNS lookup, account or socket exists. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class InlineVideoTestFixture {
    private final List<MemoryPlayer> created = new ArrayList<>();

    public ExerciseGuidesView guides(Context context, ExerciseGuides guides, Runnable retry) {
        return new ExerciseGuidesView(context, guides, retry, this::createPlayer);
    }

    public InlineExerciseVideoView video(Context context, ExerciseGuides.Exercise exercise, int index) {
        return new InlineExerciseVideoView(context, exercise, index, this::createPlayer);
    }

    private Player createPlayer(Context unused) {
        MemoryPlayer player = new MemoryPlayer(); created.add(player); return player;
    }

    public int createdCount() { return created.size(); }
    public Player player(int index) { return created.get(index); }
    public boolean released(int index) { return created.get(index).released; }

    private static final class MemoryPlayer extends SimpleBasePlayer {
        private State state = new State.Builder()
                .setAvailableCommands(new Player.Commands.Builder().addAllCommands().build())
                .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build();
        private boolean released;

        MemoryPlayer() { super(Looper.getMainLooper()); }
        @Override protected State getState() { return state; }

        @Override protected ListenableFuture<?> handleSetMediaItems(List<MediaItem> items,
                int startIndex, long startPositionMs) {
            List<MediaItemData> playlist = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                playlist.add(new MediaItemData.Builder(i).setMediaItem(items.get(i))
                        .setDurationUs(60_000_000).setIsSeekable(true).build());
            }
            state = state.buildUpon().setPlaylist(playlist).setCurrentMediaItemIndex(Math.max(0, startIndex))
                    .setContentPositionMs(startPositionMs == C.TIME_UNSET ? 0 : Math.max(0, startPositionMs)).build();
            return Futures.immediateVoidFuture();
        }

        @Override protected ListenableFuture<?> handlePrepare() {
            state = state.buildUpon().setPlaybackState(Player.STATE_READY).build();
            return Futures.immediateVoidFuture();
        }

        @Override protected ListenableFuture<?> handleSetPlayWhenReady(boolean playWhenReady) {
            state = state.buildUpon().setPlayWhenReady(playWhenReady,
                    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build();
            return Futures.immediateVoidFuture();
        }

        @Override protected ListenableFuture<?> handleSeek(int index, long positionMs, int command) {
            state = state.buildUpon().setCurrentMediaItemIndex(index)
                    .setContentPositionMs(positionMs == C.TIME_UNSET ? 0 : Math.max(0, positionMs)).build();
            return Futures.immediateVoidFuture();
        }

        @Override protected ListenableFuture<?> handleSetAudioAttributes(AudioAttributes attributes,
                boolean handleAudioFocus) {
            state = state.buildUpon().setAudioAttributes(attributes).build();
            return Futures.immediateVoidFuture();
        }

        @Override protected ListenableFuture<?> handleSetVideoOutput(Object output) {
            return Futures.immediateVoidFuture();
        }

        @Override protected ListenableFuture<?> handleClearVideoOutput(Object output) {
            return Futures.immediateVoidFuture();
        }

        @Override protected ListenableFuture<?> handleRelease() {
            released = true;
            state = state.buildUpon().setPlaybackState(Player.STATE_IDLE)
                    .setPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    .setPlaylist(Collections.emptyList()).setCurrentMediaItemIndex(C.INDEX_UNSET)
                    .setAvailableCommands(Player.Commands.EMPTY).build();
            return Futures.immediateVoidFuture();
        }
    }
}
