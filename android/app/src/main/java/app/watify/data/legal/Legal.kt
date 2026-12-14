package app.watify.data.legal

import app.watify.api.apis.LegalApi
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import kotlinx.serialization.Serializable

@Serializable
enum class LegalDoc(val title: String) { Terms("Terms of use"), Privacy("Privacy policy"), Copyright("Copyright policy") }

/** The legal texts, in Markdown. */
fun interface LegalRepository {
    suspend fun text(doc: LegalDoc): ApiResult<String>
}

class DefaultLegalRepository(private val api: LegalApi) : LegalRepository {
    override suspend fun text(doc: LegalDoc): ApiResult<String> =
        apiCall { api.getLegalDocument(doc.name.lowercase()) }.map { it.content }
}
