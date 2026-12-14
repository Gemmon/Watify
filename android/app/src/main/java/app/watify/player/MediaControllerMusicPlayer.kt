package app.watify.player

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueTrack
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.StateFlow

/**
 * SV5: komendy do serwisu przez MediaController (własne komendy sesji, [PlayerSessionCommands]);
 * stan z [holder]. Komendy wysłane przed połączeniem są buforowane i wysyłane po nim w tej samej
 * kolejności. Wywołania na wątku głównym.
 */
class MediaControllerMusicPlayer(
    context: Context,
    private val holder: PlayerStateHolder,
) : MusicPlayer {
    private val appContext = context.applicationContext
    override val state: StateFlow<PlayerUiState> get() = holder.state

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val pending = ArrayDeque<PlayerCommand>()

    /** Łączy z serwisem (MainActivity.onStart); bezpieczne przy wielokrotnym wywołaniu. */
    fun connect() {
        if (future != null) return
        val token = SessionToken(appContext, ComponentName(appContext, WatifyPlaybackService::class.java))
        val request = MediaController.Builder(appContext, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (this@MediaControllerMusicPlayer.controller === controller) reset()
                }
            })
            .buildAsync()
        future = request
        request.addListener(
            {
                if (future !== request) return@addListener
                val connected = runCatching { request.get() }.getOrNull()
                if (connected == null) {
                    // Serwis niedostępny — kolejna komenda lub connect() spróbuje ponownie.
                    future = null
                    return@addListener
                }
                controller = connected
                while (pending.isNotEmpty()) send(connected, pending.removeFirst())
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    /**
     * Rozłącza (MainActivity.onStop poza zmianą konfiguracji). Bez połączenia z UI serwis żyje tylko,
     * gdy gra (foreground), więc zamknięcie zadania w pauzie może go zatrzymać razem z powiadomieniem.
     */
    fun disconnect() {
        val request = future ?: return
        reset()
        MediaController.releaseFuture(request)
    }

    private fun reset() {
        future = null
        controller = null
    }

    private fun dispatch(command: PlayerCommand) {
        val connected = controller
        if (connected != null && connected.isConnected) {
            send(connected, command)
        } else {
            pending.addLast(command)
            connect()
        }
    }

    private fun send(controller: MediaController, command: PlayerCommand) {
        val (sessionCommand, args) = PlayerSessionCommands.encode(command)
        controller.sendCustomCommand(sessionCommand, args)
    }

    override fun playList(tracks: List<QueueTrack>, start: Int, source: QueueSource?) =
        dispatch(PlayerCommand.PlayList(tracks, start, source))

    override fun playNow(track: QueueTrack) = dispatch(PlayerCommand.PlayNow(track))
    override fun enqueue(track: QueueTrack) = dispatch(PlayerCommand.Enqueue(track))
    override fun jumpTo(index: Int) = dispatch(PlayerCommand.JumpTo(index))
    override fun next() = dispatch(PlayerCommand.Next)
    override fun previous() = dispatch(PlayerCommand.Previous)
    override fun removeAt(index: Int) = dispatch(PlayerCommand.RemoveAt(index))
    override fun move(from: Int, to: Int) = dispatch(PlayerCommand.Move(from, to))
    override fun clearManual() = dispatch(PlayerCommand.ClearManual)

    override fun playlistItemsAdded(playlistId: String, tracks: List<QueueTrack>) =
        dispatch(PlayerCommand.PlaylistItemsAdded(playlistId, tracks))

    override fun play() = dispatch(PlayerCommand.Play)
    override fun pause() = dispatch(PlayerCommand.Pause)
    override fun togglePlayPause() = dispatch(PlayerCommand.TogglePlayPause)
    override fun seekTo(positionMs: Long) = dispatch(PlayerCommand.SeekTo(positionMs))
    override fun dismissNotice() = dispatch(PlayerCommand.DismissNotice)
}
