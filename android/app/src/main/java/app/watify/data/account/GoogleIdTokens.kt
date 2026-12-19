package app.watify.data.account

import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException

/** What Credential Manager gave for a "Continue with Google" tap (S16). */
sealed interface GoogleIdTokenResult {
    data class Token(val idToken: String) : GoogleIdTokenResult

    /** The user closed the account picker: nothing to show. */
    data object Cancelled : GoogleIdTokenResult

    /** Anything else; the details go to the debug log only (D-100). */
    data object Failed : GoogleIdTokenResult
}

/** Asks for a Google ID token whose audience is [serverClientId], the web client id from `GET /auth/google`. */
fun interface GoogleIdTokens {
    suspend fun request(serverClientId: String): GoogleIdTokenResult
}

/**
 * [GoogleIdTokens] over Credential Manager. [activity] must be an activity: the account picker is
 * shown over it.
 *
 * `GetSignInWithGoogleOption` is the option for an explicit button: it always opens Google's
 * account picker, also for a user who has never signed in to Watify with Google, where
 * `GetGoogleIdOption` with authorized accounts only would fail with no credential.
 */
class CredentialManagerGoogleIdTokens(private val activity: Context) : GoogleIdTokens {
    override suspend fun request(serverClientId: String): GoogleIdTokenResult {
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(serverClientId).build())
            .build()
        return try {
            val credential = CredentialManager.create(activity).getCredential(activity, request).credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                GoogleIdTokenResult.Token(GoogleIdTokenCredential.createFrom(credential.data).idToken)
            } else {
                Log.d(TAG, "unexpected credential type ${credential.type}")
                GoogleIdTokenResult.Failed
            }
        } catch (_: GetCredentialCancellationException) {
            GoogleIdTokenResult.Cancelled
        } catch (e: NoCredentialException) {
            // No Google account on the device, or Play services could not offer one.
            Log.d(TAG, "no Google credential: ${e.message}")
            GoogleIdTokenResult.Failed
        } catch (e: GetCredentialException) {
            // For example a developer build whose signing key has no Android client of its own (D-100).
            Log.d(TAG, "Credential Manager refused: ${e.type}: ${e.message}")
            GoogleIdTokenResult.Failed
        } catch (e: GoogleIdTokenParsingException) {
            Log.d(TAG, "unreadable Google ID token credential", e)
            GoogleIdTokenResult.Failed
        }
    }

    private companion object {
        const val TAG = "WatifyGoogleSignIn"
    }
}
