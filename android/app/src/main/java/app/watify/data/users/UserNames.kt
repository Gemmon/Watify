package app.watify.data.users

import app.watify.api.apis.FollowsApi
import app.watify.core.ApiResult
import app.watify.core.network.apiCall
import app.watify.data.parseUuid
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope

/** Display names by user id. A track carries only its owner's id (T1). */
fun interface UserNames {
    /** Names of [ids]; an id whose name could not be read is missing. Never fails. */
    suspend fun resolve(ids: Collection<String>): Map<String, String>
}

/** `GET /users/{id}` once per user for the life of the process; failures are asked again. */
class CachedUserNames(
    private val api: FollowsApi,
    /** Outlives the screen that asked first, so others waiting for the same name still get it. */
    private val scope: CoroutineScope,
) : UserNames {
    private val names = ConcurrentHashMap<String, Deferred<String?>>()

    override suspend fun resolve(ids: Collection<String>): Map<String, String> = coroutineScope {
        ids.distinct()
            .map { id -> async { id to name(id) } }
            .awaitAll()
            .mapNotNull { (id, name) -> name?.let { id to it } }
            .toMap()
    }

    /** A name read elsewhere (the profile screen, the signed-in user after a rename). */
    fun remember(id: String, name: String) {
        names[id] = kotlinx.coroutines.CompletableDeferred(name)
    }

    private suspend fun name(id: String): String? {
        val fresh = scope.async(start = CoroutineStart.LAZY) { fetch(id) }
        val shared = names.putIfAbsent(id, fresh)
        if (shared != null) fresh.cancel()
        val asked = shared ?: fresh
        return asked.await().also { if (it == null) names.remove(id, asked) }
    }

    private suspend fun fetch(id: String): String? {
        val uuid = parseUuid(id) ?: return null
        return when (val result = apiCall { api.getUser(uuid) }) {
            is ApiResult.Success -> result.value.displayName
            is ApiResult.Failure -> null
        }
    }
}
