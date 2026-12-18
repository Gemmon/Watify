package app.watify.data.legal

import app.watify.R
import app.watify.api.apis.LegalApi
import app.watify.core.ApiResult
import app.watify.core.map
import app.watify.core.network.apiCall
import kotlinx.serialization.Serializable

@Serializable
enum class LegalDoc(val titleRes: Int) { Terms(R.string.account_terms_of_use), Privacy(R.string.account_privacy_policy), Copyright(R.string.legal_copyright_policy) }

/** The legal texts, in Markdown. */
fun interface LegalRepository {
    suspend fun text(doc: LegalDoc): ApiResult<String>
}

class DefaultLegalRepository(private val api: LegalApi) : LegalRepository {
    override suspend fun text(doc: LegalDoc): ApiResult<String> =
        apiCall { api.getLegalDocument(doc.name.lowercase()) }.map { it.content }
}
