package app.watify.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.foundation.lazy.items
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.watify.MainActivity
import app.watify.R
import app.watify.WatifyApp
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The only player of the app. ExoPlayer and [PlaybackEngine] live from `onCreate` to `onDestroy`; the
 * screens connect through [MediaControllerMusicPlayer]. Media3 runs the notification and the
 * foreground mode from the state of [EnginePlayer].
 */
@OptIn(UnstableApi::class)
class WatifyPlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var exo: ExoPlayer? = null
    private var low: ExoLowLevelPlayer? = null
    private var engine: PlaybackEngine? = null
    private var sessionPlayer: EnginePlayer? = null
    private var session: MediaSession? = null

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        // By default Media3 keeps the service in the foreground for about 10 minutes after a pause, with a
        // notification that cannot be swiped away. This one leaves at once and the notification can go.
        setForegroundServiceTimeoutMs(0)
        // The small icon of the notification: the mark of Watify.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) },
        )
        val container = (application as WatifyApp).container

        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(container.audioCache.dataSourceFactory))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        val low = ExoLowLevelPlayer(exo)
        val engine = PlaybackEngine(
            low = low,
            tracks = container.tracksRepository,
            store = container.playerStateStore,
            translator = container.errorTranslator,
            clock = container.clock,
            scope = scope,
            listens = container.listenTracker,
            preloader = container.trackPreloader,
        )
        // Closing the notification, or a stop from outside while paused, ends the service.
        val sessionPlayer = EnginePlayer(engine, exo, getString(R.string.app_name), onStop = { mainHandler.post { stopIfIdle() } })
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, sessionPlayer)
            .setCallback(SessionCallback(engine))
            .setSessionActivity(openApp)
            .build()
        this.exo = exo
        this.low = low
        this.engine = engine
        this.sessionPlayer = sessionPlayer

        // The state of the engine for the screens and for the session.
        scope.launch {
            engine.state.collect {
                container.playerStateHolder.publish(it)
                sessionPlayer.refresh()
            }
        }
        scope.launch { engine.restore() }
        // The speed from the settings (D-085), now and whenever the player screen changes it.
        scope.launch {
            container.playbackSpeedStore.load()
            container.playbackSpeedStore.speed.collect {
                engine.setSpeed(it)
                sessionPlayer.refresh()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** The app was swiped away. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // That always ends the playback, also while it plays.
        val engine = engine ?: return
        engine.pause()
        persistBlocking(engine)
        pauseAllPlayersAndStopSelf()
    }

    /**
     * While paused: stores the state and ends the service. `pauseAllPlayersAndStopSelf`, unlike `stopSelf`,
     * also frees the notification controller of Media3, which would keep the service alive.
     */
    private fun stopIfIdle() {
        val engine = engine ?: return
        if (engine.state.value.isActive) return
        persistBlocking(engine)
        pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        engine?.let { engine ->
            persistBlocking(engine)
            // Until restore() after the next connection the screens see it paused and without a link.
            val last = engine.state.value
            (application as WatifyApp).container.playerStateHolder.publish(
                last.copy(
                    status = if (last.current == null) PlaybackStatus.Idle else PlaybackStatus.Paused,
                    isPreparing = false,
                ),
            )
        }
        engine?.release()
        session?.release()
        sessionPlayer?.release()
        low?.release()
        exo?.release()
        scope.cancel()
        session = null
        sessionPlayer = null
        engine = null
        low = null
        exo = null
        super.onDestroy()
    }

    /** A short blocking write; DataStore writes on its own thread, so the main one only waits. */
    private fun persistBlocking(engine: PlaybackEngine) {
        runBlocking { withTimeoutOrNull(PERSIST_TIMEOUT_MS) { engine.persistNow() } }
    }

    /** Custom commands only for controllers from this package; others get the standard ones. */
    private inner class SessionCallback(private val engine: PlaybackEngine) : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            if (controller.packageName != packageName) {
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session).build()
            }
            val commands = PlayerSessionCommands
                .addTo(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon())
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val command = if (controller.packageName == packageName) {
                PlayerSessionCommands.decode(customCommand.customAction, args)
            } else {
                null
            }
            command ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            command.applyTo(engine)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private companion object {
        const val PERSIST_TIMEOUT_MS = 1_000L
    }
}

/**
 * The player as the session sees it (notification, lock screen, headphones). Its state comes from the
 * engine: the whole queue as a playlist, the current track, and play or pause as the wish to play.
 * Commands go to the engine, as ExoPlayer only has the current item. The position is ExoPlayer's once a link is loaded.
 */
@OptIn(UnstableApi::class)
private class EnginePlayer(
    private val engine: PlaybackEngine,
    private val exo: ExoPlayer,
    private val appName: String,
    /** A stop from outside, for example swiping the notification away; after a pause it ends the service. */
    private val onStop: () -> Unit,
) : SimpleBasePlayer(Looper.getMainLooper()) {

    fun refresh() = invalidateState()

    override fun getState(): State {
        val ui = engine.state.value
        val current = ui.current
        val commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_PREPARE,
                Player.COMMAND_STOP,
                Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_METADATA,
                Player.COMMAND_RELEASE,
            )
        if (current == null) {
            // Without a current track, play (for example from headphones) starts the queue from its beginning.
            return State.Builder()
                .setAvailableCommands(commands.build())
                .setPlayWhenReady(ui.isActive, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackState(Player.STATE_IDLE)
                .build()
        }
        commands.addAll(
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_MEDIA_ITEM,
        )
        if (ui.hasNext) commands.addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)

        val playlist = ui.queue.items.mapIndexed { i, track ->
            val metadata = MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.ownerName)
                .setAlbumTitle(appName)
                .build()
            val durationMs = if (i == ui.queue.index) ui.durationMs else track.durationSeconds?.let { Math.round(it * 1000) }
            MediaItemData.Builder(track.uid)
                .setMediaItem(MediaItem.Builder().setMediaId(track.id).setMediaMetadata(metadata).build())
                .setMediaMetadata(metadata)
                .setDurationUs(durationMs?.let { it * 1000 } ?: C.TIME_UNSET)
                .setIsSeekable(true)
                .build()
        }
        val playbackState = when (ui.status) {
            PlaybackStatus.Ended -> Player.STATE_ENDED
            PlaybackStatus.Buffering -> Player.STATE_BUFFERING
            else -> if (ui.isPreparing) Player.STATE_BUFFERING else Player.STATE_READY
        }
        return State.Builder()
            .setAvailableCommands(commands.build())
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(ui.queue.index)
            .setPlayWhenReady(ui.isActive, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(playbackState)
            .setContentPositionMs { livePositionMs() }
            // So the notification's progress moves at the speed the music plays.
            .setPlaybackParameters(exo.playbackParameters)
            .build()
    }

    /** From ExoPlayer when it has the current track loaded, else from the engine (restored, before play). */
    private fun livePositionMs(): Long {
        val ui = engine.state.value
        return if (exo.mediaItemCount > 0 && ui.status != PlaybackStatus.Ended) {
            exo.currentPosition.coerceAtLeast(0)
        } else {
            ui.positionMs
        }
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        // Also without a loaded link (after a restore): the engine asks for one.
        if (playWhenReady) engine.play() else engine.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleStop(): ListenableFuture<*> {
        engine.pause()
        onStop()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM ->
                if (mediaItemIndex != C.INDEX_UNSET) engine.next()
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> engine.previous()
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM ->
                if (positionMs != C.TIME_UNSET) engine.seekTo(positionMs)
            Player.COMMAND_SEEK_TO_MEDIA_ITEM ->
                if (mediaItemIndex != C.INDEX_UNSET) {
                    if (mediaItemIndex == engine.state.value.queue.index) {
                        if (positionMs != C.TIME_UNSET) engine.seekTo(positionMs)
                    } else {
                        engine.jumpTo(mediaItemIndex)
                    }
                }
            // Other seek commands are not offered.
            else -> Unit
        }
        return Futures.immediateVoidFuture()
    }

    private companion object {
    }
}
