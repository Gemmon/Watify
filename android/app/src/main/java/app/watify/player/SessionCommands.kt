package app.watify.player

import android.os.Bundle
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import app.watify.data.playlists.Playlist
import app.watify.player.queue.QueueSource
import app.watify.player.queue.QueueTrack
import app.watify.player.queue.clearManual
import app.watify.player.queue.enqueue
import app.watify.player.queue.playList
import app.watify.player.queue.playNow
import app.watify.player.queue.removeAt
import app.watify.player.queue.tracksFromJson
import app.watify.player.queue.tracksToJson

/**
 * The operations of [MusicPlayer], sent from the screens to the service as custom [SessionCommand]s.
 *
 * All of them go this way, also play, pause, next and seeking, which keeps their order and the meaning
 * the engine gives them (for example "previous" after 3 s). The standard player commands are for the
 * notification, the lock screen and headphones.
 */
sealed interface PlayerCommand {
    data class PlayList(val tracks: List<QueueTrack>, val start: Int, val source: QueueSource?) : PlayerCommand
    data class PlayNow(val track: QueueTrack) : PlayerCommand
    data class Enqueue(val track: QueueTrack) : PlayerCommand
    data class JumpTo(val index: Int) : PlayerCommand
    data class RemoveAt(val index: Int) : PlayerCommand
    data class Move(val from: Int, val to: Int) : PlayerCommand
    data object ClearManual : PlayerCommand
    data class PlaylistItemsAdded(val playlistId: String, val tracks: List<QueueTrack>) : PlayerCommand
    data object DismissNotice : PlayerCommand
    data class SeekTo(val positionMs: Long) : PlayerCommand
    data object Play : PlayerCommand
    data object Pause : PlayerCommand
    data object TogglePlayPause : PlayerCommand
    data object Next : PlayerCommand
    data object Previous : PlayerCommand

    /** Runs the command on a player (in the service: the engine). */
    fun applyTo(player: MusicPlayer) {
        when (this) {
            is PlayList -> player.playList(tracks, start, source)
            is PlayNow -> player.playNow(track)
            is Enqueue -> player.enqueue(track)
            is JumpTo -> player.jumpTo(index)
            is RemoveAt -> player.removeAt(index)
            is Move -> player.move(from, to)
            ClearManual -> player.clearManual()
            is PlaylistItemsAdded -> player.playlistItemsAdded(playlistId, tracks)
            DismissNotice -> player.dismissNotice()
            is SeekTo -> player.seekTo(positionMs)
            Play -> player.play()
            Pause -> player.pause()
            TogglePlayPause -> player.togglePlayPause()
            Next -> player.next()
            Previous -> player.previous()
        }
    }
}

object PlayerSessionCommands {
    private const val PREFIX = "app.watify.player."

    const val PLAY_LIST = PREFIX + "PLAY_LIST"
    const val PLAY_NOW = PREFIX + "PLAY_NOW"
    const val ENQUEUE = PREFIX + "ENQUEUE"
    const val JUMP_TO = PREFIX + "JUMP_TO"
    const val REMOVE_AT = PREFIX + "REMOVE_AT"
    const val MOVE = PREFIX + "MOVE"
    const val CLEAR_MANUAL = PREFIX + "CLEAR_MANUAL"
    const val PLAYLIST_ITEMS_ADDED = PREFIX + "PLAYLIST_ITEMS_ADDED"
    const val DISMISS_NOTICE = PREFIX + "DISMISS_NOTICE"
    const val SEEK_TO = PREFIX + "SEEK_TO"
    const val PLAY = PREFIX + "PLAY"
    const val PAUSE = PREFIX + "PAUSE"
    const val TOGGLE_PLAY_PAUSE = PREFIX + "TOGGLE_PLAY_PAUSE"
    const val NEXT = PREFIX + "NEXT"
    const val PREVIOUS = PREFIX + "PREVIOUS"

    private const val KEY_TRACKS = "tracks"
    private const val KEY_START = "start"
    private const val KEY_SOURCE_PLAYLIST = "sourcePlaylistId"
    private const val KEY_INDEX = "index"
    private const val KEY_FROM = "from"
    private const val KEY_TO = "to"
    private const val KEY_PLAYLIST_ID = "playlistId"
    private const val KEY_POSITION_MS = "positionMs"

    private val ACTIONS = listOf(
        PLAY_LIST, PLAY_NOW, ENQUEUE, JUMP_TO, REMOVE_AT, MOVE, CLEAR_MANUAL, PLAYLIST_ITEMS_ADDED,
        DISMISS_NOTICE, SEEK_TO, PLAY, PAUSE, TOGGLE_PLAY_PAUSE, NEXT, PREVIOUS,
    )

    /** The commands given to controllers from this package (onConnect of the service). */
    fun addTo(builder: SessionCommands.Builder): SessionCommands.Builder {
        ACTIONS.forEach { builder.add(SessionCommand(it, Bundle.EMPTY)) }
        return builder
    }

    /** The session command and its arguments. */
    fun encode(command: PlayerCommand): Pair<SessionCommand, Bundle> {
        val args = Bundle()
        val action = when (command) {
            is PlayerCommand.PlayList -> {
                args.putString(KEY_TRACKS, tracksToJson(command.tracks))
                args.putInt(KEY_START, command.start)
                (command.source as? QueueSource.Playlist)?.let { args.putString(KEY_SOURCE_PLAYLIST, it.id) }
                PLAY_LIST
            }
            is PlayerCommand.PlayNow -> {
                args.putString(KEY_TRACKS, tracksToJson(listOf(command.track)))
                PLAY_NOW
            }
            is PlayerCommand.Enqueue -> {
                args.putString(KEY_TRACKS, tracksToJson(listOf(command.track)))
                ENQUEUE
            }
            is PlayerCommand.JumpTo -> {
                args.putInt(KEY_INDEX, command.index)
                JUMP_TO
            }
            is PlayerCommand.RemoveAt -> {
                args.putInt(KEY_INDEX, command.index)
                REMOVE_AT
            }
            is PlayerCommand.Move -> {
                args.putInt(KEY_FROM, command.from)
                args.putInt(KEY_TO, command.to)
                MOVE
            }
            PlayerCommand.ClearManual -> CLEAR_MANUAL
            is PlayerCommand.PlaylistItemsAdded -> {
                args.putString(KEY_PLAYLIST_ID, command.playlistId)
                args.putString(KEY_TRACKS, tracksToJson(command.tracks))
                PLAYLIST_ITEMS_ADDED
            }
            PlayerCommand.DismissNotice -> DISMISS_NOTICE
            is PlayerCommand.SeekTo -> {
                args.putLong(KEY_POSITION_MS, command.positionMs)
                SEEK_TO
            }
            PlayerCommand.Play -> PLAY
            PlayerCommand.Pause -> PAUSE
            PlayerCommand.TogglePlayPause -> TOGGLE_PLAY_PAUSE
            PlayerCommand.Next -> NEXT
            PlayerCommand.Previous -> PREVIOUS
        }
        return SessionCommand(action, Bundle.EMPTY) to args
    }

    /** Reads a command in the service; null for an unknown action or bad arguments. */
    fun decode(action: String, args: Bundle): PlayerCommand? {
        fun tracks() = tracksFromJson(args.getString(KEY_TRACKS))
        fun single() = tracks().singleOrNull()
        return when (action) {
            PLAY_LIST -> PlayerCommand.PlayList(
                tracks = tracks(),
                start = args.getInt(KEY_START, 0),
                source = args.getString(KEY_SOURCE_PLAYLIST)?.let { QueueSource.Playlist(it) },
            )
            PLAY_NOW -> single()?.let { PlayerCommand.PlayNow(it) }
            ENQUEUE -> single()?.let { PlayerCommand.Enqueue(it) }
            JUMP_TO -> PlayerCommand.JumpTo(args.getInt(KEY_INDEX, -1))
            REMOVE_AT -> PlayerCommand.RemoveAt(args.getInt(KEY_INDEX, -1))
            MOVE -> PlayerCommand.Move(args.getInt(KEY_FROM, -1), args.getInt(KEY_TO, -1))
            CLEAR_MANUAL -> PlayerCommand.ClearManual
            PLAYLIST_ITEMS_ADDED -> args.getString(KEY_PLAYLIST_ID)?.let {
                PlayerCommand.PlaylistItemsAdded(it, tracks())
            }
            DISMISS_NOTICE -> PlayerCommand.DismissNotice
            SEEK_TO -> PlayerCommand.SeekTo(args.getLong(KEY_POSITION_MS, 0L))
            PLAY -> PlayerCommand.Play
            PAUSE -> PlayerCommand.Pause
            TOGGLE_PLAY_PAUSE -> PlayerCommand.TogglePlayPause
            NEXT -> PlayerCommand.Next
            PREVIOUS -> PlayerCommand.Previous
            else -> null
        }
    }
}
