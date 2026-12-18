package app.watify.ui.testing

import app.watify.core.ApiResult
import app.watify.core.settings.SettingsStore
import app.watify.core.settings.TempoTickStore
import app.watify.core.settings.ThemeChoice
import app.watify.data.Page
import app.watify.data.home.HomeRepository
import app.watify.data.home.Shelf
import app.watify.data.home.ShelfKind
import app.watify.data.playlists.Playlist
import app.watify.data.playlists.PlaylistEntry
import app.watify.data.playlists.PlaylistVisibility
import app.watify.data.playlists.PlaylistsRepository
import app.watify.data.safety.ReportReason
import app.watify.data.safety.ReportTarget
import app.watify.data.safety.SafetyRepository
import app.watify.data.safety.SubmittedReport
import app.watify.data.social.Comment
import app.watify.data.social.CommentsRepository
import app.watify.data.social.LikesRepository
import app.watify.data.tracks.Track
import app.watify.data.tracks.TrackSort
import app.watify.data.upload.UploadForm
import app.watify.data.upload.UploadJob
import app.watify.data.upload.UploadsRepository
import app.watify.data.users.FollowList
import app.watify.data.users.ListedUser
import app.watify.data.users.UserProfile
import app.watify.data.users.UsersRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Every call lands in [calls] as text, for example `move(p1,3,0)`. */
class FakePlaylistsRepository : PlaylistsRepository {
    override val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val calls = mutableListOf<String>()
    val mineResponses = Responses<ApiResult<Page<Playlist>>>()
    val ofUserResponses = Responses<ApiResult<Page<Playlist>>>()
    val getResponses = Responses<ApiResult<Playlist>>()
    val entriesResponses = Responses<ApiResult<List<PlaylistEntry>>>()
    val createResponses = Responses<ApiResult<Playlist>>()
    val updateResponses = Responses<ApiResult<Playlist>>()
    val deleteResponses = Responses<ApiResult<Unit>>()
    val addTrackResponses = Responses<ApiResult<Int>>()
    val removeAtResponses = Responses<ApiResult<Unit>>()
    val moveResponses = Responses<ApiResult<Unit>>()

    override suspend fun mine(limit: Int, cursor: String?) = record("mine($cursor)", mineResponses)
    override suspend fun ofUser(userId: String, limit: Int, cursor: String?) = record("ofUser($userId,$cursor)", ofUserResponses)
    override suspend fun get(id: String) = record("get($id)", getResponses)
    override suspend fun entries(id: String) = record("entries($id)", entriesResponses)
    override suspend fun create(title: String, visibility: PlaylistVisibility) = record("create($title,$visibility)", createResponses)
    override suspend fun update(id: String, title: String?, visibility: PlaylistVisibility?) =
        record("update($id,$title,$visibility)", updateResponses)
    override suspend fun delete(id: String) = record("delete($id)", deleteResponses)
    override suspend fun addTrack(id: String, trackId: String) = record("addTrack($id,$trackId)", addTrackResponses)
    override suspend fun removeAt(id: String, position: Int) = record("removeAt($id,$position)", removeAtResponses)
    override suspend fun move(id: String, from: Int, to: Int) = record("move($id,$from,$to)", moveResponses)

    private suspend fun <T> record(call: String, responses: Responses<T>): T {
        calls += call
        return responses.next()
    }
}

fun playlist(
    id: String = "p1",
    ownerId: String = "u1",
    title: String = "Playlist $id",
    visibility: PlaylistVisibility = PlaylistVisibility.Public,
    trackCount: Int = 0,
    isRemoved: Boolean = false,
) = Playlist(id, title, visibility, ownerId, trackCount, isRemoved)

class FakeLikesRepository(liked: Set<String>? = null) : LikesRepository {
    override val likedIds = MutableStateFlow(liked)
    val setLikedCalls = mutableListOf<Pair<String, Boolean>>()
    val listCalls = mutableListOf<String?>()
    var ensureLoadedCount = 0
    val ensureLoadedResponses = Responses<ApiResult<Unit>>()
    val setLikedResponses = Responses<ApiResult<Unit>>()
    val listResponses = Responses<ApiResult<Page<Track>>>()

    override suspend fun ensureLoaded(): ApiResult<Unit> {
        ensureLoadedCount++
        return ensureLoadedResponses.next()
    }

    /** Like the real one: [likedIds] changes at once and goes back on failure. */
    override suspend fun setLiked(trackId: String, liked: Boolean): ApiResult<Unit> {
        setLikedCalls += trackId to liked
        val before = likedIds.value
        likedIds.value = if (liked) before.orEmpty() + trackId else before.orEmpty() - trackId
        return setLikedResponses.next().also { if (it is ApiResult.Failure) likedIds.value = before }
    }

    override suspend fun list(limit: Int, cursor: String?): ApiResult<Page<Track>> {
        listCalls += cursor
        return listResponses.next()
    }
}

class FakeCommentsRepository : CommentsRepository {
    val calls = mutableListOf<String>()
    val listResponses = Responses<ApiResult<Page<Comment>>>()
    val addResponses = Responses<ApiResult<Comment>>()
    val editResponses = Responses<ApiResult<Comment>>()
    val deleteResponses = Responses<ApiResult<Unit>>()

    override suspend fun list(trackId: String, limit: Int, cursor: String?): ApiResult<Page<Comment>> {
        calls += "list($trackId,$cursor)"
        return listResponses.next()
    }

    override suspend fun add(trackId: String, content: String, parentId: String?): ApiResult<Comment> {
        calls += "add($trackId,$content,$parentId)"
        return addResponses.next()
    }

    override suspend fun edit(commentId: String, content: String): ApiResult<Comment> {
        calls += "edit($commentId,$content)"
        return editResponses.next()
    }

    override suspend fun delete(commentId: String): ApiResult<Unit> {
        calls += "delete($commentId)"
        return deleteResponses.next()
    }
}

fun comment(
    id: String,
    authorId: String = "u2",
    content: String = "Comment $id",
    parentId: String? = null,
    replies: List<Comment> = emptyList(),
    removed: Boolean = false,
) = Comment(id, "t1", authorId, "Author $authorId", content, 0, parentId = parentId, isRemoved = removed, replies = replies)

class FakeUsersRepository : UsersRepository {
    val calls = mutableListOf<String>()
    val profileResponses = Responses<ApiResult<UserProfile>>()
    val tracksResponses = Responses<ApiResult<Page<Track>>>()
    val setFollowedResponses = Responses<ApiResult<Unit>>()
    val followsResponses = Responses<ApiResult<Page<ListedUser>>>()

    override suspend fun profile(userId: String): ApiResult<UserProfile> {
        calls += "profile($userId)"
        return profileResponses.next()
    }

    override suspend fun tracks(userId: String, sort: TrackSort, limit: Int, cursor: String?): ApiResult<Page<Track>> {
        calls += "tracks($userId,$sort,$cursor)"
        return tracksResponses.next()
    }

    override suspend fun setFollowed(userId: String, followed: Boolean): ApiResult<Unit> {
        calls += "setFollowed($userId,$followed)"
        return setFollowedResponses.next()
    }

    override suspend fun follows(
        userId: String, list: FollowList, limit: Int, cursor: String?,
    ): ApiResult<Page<ListedUser>> {
        calls += "follows($userId,$list,$cursor)"
        return followsResponses.next()
    }
}

fun profile(id: String = "u2", followers: Int = 3, followedByMe: Boolean = false) =
    UserProfile(id, "User $id", followers, 1, followedByMe)

class FakeSafetyRepository : SafetyRepository {
    override val justBlocked = MutableStateFlow<Set<String>>(emptySet())
    val calls = mutableListOf<String>()
    val reportResponses = Responses<ApiResult<Unit>>()
    val blockResponses = Responses<ApiResult<Unit>>()
    val unblockResponses = Responses<ApiResult<Unit>>()
    val blockedResponses = Responses<ApiResult<Page<ListedUser>>>()
    val myReportsResponses = Responses<ApiResult<Page<SubmittedReport>>>()

    override suspend fun report(
        target: ReportTarget, id: String, reason: ReportReason, details: String?,
    ): ApiResult<Unit> {
        calls += "report($target,$id,$reason,$details)"
        return reportResponses.next()
    }

    override suspend fun block(userId: String): ApiResult<Unit> {
        calls += "block($userId)"
        return blockResponses.next().also { if (it is ApiResult.Success) justBlocked.value += userId }
    }

    override suspend fun unblock(userId: String): ApiResult<Unit> {
        calls += "unblock($userId)"
        return unblockResponses.next().also { if (it is ApiResult.Success) justBlocked.value -= userId }
    }

    override suspend fun blocked(limit: Int, cursor: String?): ApiResult<Page<ListedUser>> {
        calls += "blocked($cursor)"
        return blockedResponses.next()
    }

    override suspend fun myReports(limit: Int, cursor: String?): ApiResult<Page<SubmittedReport>> {
        calls += "myReports($cursor)"
        return myReportsResponses.next()
    }
}

class FakeHomeRepository : HomeRepository {
    val shelfCalls = mutableListOf<ShelfKind>()
    val feedCalls = mutableListOf<String?>()
    val setGenresCalls = mutableListOf<List<String>>()

    /** One queue per shelf, as the screen may ask for them at the same time. */
    val shelfResponses = ShelfKind.entries.associateWith { Responses<ApiResult<Shelf>>() }
    val feedResponses = Responses<ApiResult<Page<Track>>>()
    val genresResponses = Responses<ApiResult<List<String>>>()
    val setGenresResponses = Responses<ApiResult<List<String>>>()

    override suspend fun shelf(kind: ShelfKind, limit: Int): ApiResult<Shelf> {
        shelfCalls += kind
        return shelfResponses.getValue(kind).next()
    }

    override suspend fun feed(limit: Int, cursor: String?): ApiResult<Page<Track>> {
        feedCalls += cursor
        return feedResponses.next()
    }

    override suspend fun onboardingGenres(): ApiResult<List<String>> = genresResponses.next()

    override suspend fun setOnboardingGenres(genres: List<String>): ApiResult<List<String>> {
        setGenresCalls += genres
        return setGenresResponses.next()
    }
}

class FakeUploadsRepository : UploadsRepository {
    override val uploads = MutableStateFlow<List<UploadJob>>(emptyList())
    val started = mutableListOf<UploadForm>()
    val calls = mutableListOf<String>()

    override suspend fun start(form: UploadForm): String {
        started += form
        return "job${started.size}"
    }

    override suspend fun retry(id: String) {
        calls += "retry($id)"
    }

    override suspend fun dismiss(id: String) {
        calls += "dismiss($id)"
    }

    override suspend fun onPublished(trackId: String) {
        calls += "onPublished($trackId)"
    }

    override suspend fun resume() {
        calls += "resume"
    }
}

/** [load] answers [loadResult], after [loadGate] when there is one. */
class FakeSettingsStore(var loadResult: ThemeChoice = ThemeChoice.System) : SettingsStore {
    override val theme = MutableStateFlow<ThemeChoice?>(null)
    var loadCount = 0
    var loadGate: CompletableDeferred<Unit>? = null
    val setThemeCalls = mutableListOf<ThemeChoice>()

    override suspend fun load(): ThemeChoice {
        loadCount++
        loadGate?.await()
        theme.value = loadResult
        return loadResult
    }

    override suspend fun setTheme(choice: ThemeChoice) {
        setThemeCalls += choice
        theme.value = choice
    }
}

/** Remembers what was set, as the DataStore one would; [stored] is what [load] finds. */
class FakeTempoTickStore(var stored: Boolean = true) : TempoTickStore {
    override val on = MutableStateFlow(true)
    val setCalls = mutableListOf<Boolean>()

    override suspend fun load(): Boolean = stored.also { on.value = it }

    override suspend fun set(on: Boolean) {
        setCalls += on
        stored = on
        this.on.value = on
    }
}
