package app.watify.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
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
 * Jedyny odtwarzacz aplikacji (SV1–SV6 w docs/mobile-spec.md). ExoPlayer i [PlaybackEngine] żyją od
 * `onCreate` do `onDestroy`; UI łączy się przez [MediaControllerMusicPlayer]. Powiadomienie i tryb
 * foreground prowadzi Media3 (DefaultMediaNotificationProvider) na podstawie stanu [EnginePlayer].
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
        // Media3 domyślnie trzyma serwis na pierwszym planie jeszcze ~10 min po pauzie (powiadomienie nie do
        // odsunięcia). Po pauzie schodzimy z pierwszego planu od razu — powiadomienie zostaje, ale da się je odsunąć.
        setForegroundServiceTimeoutMs(0)
        // Mała ikona powiadomienia: znak Watify (fale), jak ikona aplikacji i favicon webu.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) },
        )
        val container = (application as WatifyApp).container

        // Zwykły HTTP: link do S3 jest podpisany, więc bez nagłówka Authorization; brak CacheDataSource.
        val httpFactory = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, httpFactory)))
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
            recordings = container.recordingsRepository,
            store = container.playerStateStore,
            translator = container.errorTranslator,
            clock = container.clock,
            scope = scope,
        )
        // Zamknięcie powiadomienia / stop z zewnątrz w pauzie → koniec serwisu (powiadomienie znika).
        val sessionPlayer = EnginePlayer(engine, exo, onStop = { mainHandler.post { stopIfIdle() } })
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

        // SV2: stan silnika dla UI i dla sesji (powiadomienie, ekran blokady).
        scope.launch {
            engine.state.collect {
                container.playerStateHolder.publish(it)
                sessionPlayer.refresh()
            }
        }
        scope.launch { engine.restore() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** SV3: zamknięcie zadania — gra dalej, gdy gra; inaczej zapis i koniec (powiadomienie znika). */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // Zamknięcie aplikacji (usunięcie z ostatnich zadań) zawsze kończy odtwarzanie — także gdy gra (29.11).
        val engine = engine ?: return
        engine.pause()
        persistBlocking(engine)
        pauseAllPlayersAndStopSelf()
    }

    /**
     * W pauzie: zapis stanu i zakończenie serwisu. `pauseAllPlayersAndStopSelf` (zamiast samego `stopSelf`) zwalnia też
     * kontroler powiadomienia Media3, który inaczej trzyma serwis przy życiu.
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
            // UI (po ponownym połączeniu) dostanie stan z restore(); do tego czasu — wstrzymany, bez linku.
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

    /** Krótki, blokujący zapis (DataStore pisze na własnym wątku, więc główny wątek tylko czeka). */
    private fun persistBlocking(engine: PlaybackEngine) {
        runBlocking { withTimeoutOrNull(PERSIST_TIMEOUT_MS) { engine.persistNow() } }
    }

    /** SV4: własne komendy tylko dla kontrolerów z tego pakietu; reszta dostaje standardowe komendy odtwarzacza. */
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
 * SV1: odtwarzacz widziany przez sesję (powiadomienie, ekran blokady, słuchawki). Stan pochodzi z silnika:
 * cała kolejka jako playlista, bieżący utwór, Play/Pauza = chęć grania. Komendy idą do silnika, bo
 * ExoPlayer ma tylko jeden (bieżący) element. Pozycja na żywo z ExoPlayera, gdy ma wczytany link.
 */
@OptIn(UnstableApi::class)
private class EnginePlayer(
    private val engine: PlaybackEngine,
    private val exo: ExoPlayer,
    /** Stop z zewnątrz (np. odsunięcie powiadomienia) — po pauzie serwis się kończy. */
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
            // Bez bieżącego: Play (np. z słuchawek) startuje kolejkę od początku (EN10).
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
                .setAlbumTitle(ALBUM)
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
            .build()
    }

    /** Z ExoPlayera, gdy ma wczytany bieżący utwór; inaczej pozycja silnika (restore, przed Play). */
    private fun livePositionMs(): Long {
        val ui = engine.state.value
        return if (exo.mediaItemCount > 0 && ui.status != PlaybackStatus.Ended) {
            exo.currentPosition.coerceAtLeast(0)
        } else {
            ui.positionMs
        }
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        // Także bez wczytanego linku (po restore): silnik pobiera link.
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
            // Pozostałe komendy przewijania nie są udostępniane.
            else -> Unit
        }
        return Futures.immediateVoidFuture()
    }

    private companion object {
        const val ALBUM = "Watify"
    }
}
