package app.watify.ui.update

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.watify.BuildConfig
import app.watify.R
import app.watify.data.update.ReleaseInfo
import app.watify.ui.common.LinkButton

/** V4: the stable link that `/download` and the app open; the API answers it with a 302 to the APK. */
fun apkDownloadUrl(webBaseUrl: String): String = webBaseUrl.trimEnd('/') + "/api/app/android/apk"

/** D-103: where the source code is published (AGPL-3.0-or-later). */
const val SOURCE_CODE_URL: String = "https://github.com/Gemmon/Watify"

/** D-103: the web page with the licence and the third-party notices. */
fun licensesUrl(webBaseUrl: String): String = webBaseUrl.trimEnd('/') + "/legal/licenses"

/** Opens [url] in the phone's browser; false when nothing on the phone can (V4). */
fun openInBrowser(open: (String) -> Unit, url: String): Boolean = try {
    open(url)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: IllegalArgumentException) {
    false
}

/** V3: never blocks the app; back and "Later" close it. */
@Composable
fun UpdateDialog(
    release: ReleaseInfo,
    onDownload: () -> Unit,
    onLater: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_available_title)) },
        text = {
            Column {
                Text(stringResource(R.string.update_available_message, release.versionName, BuildConfig.VERSION_NAME))
                if (release.notes.isNotBlank()) {
                    Text(
                        stringResource(R.string.update_whats_new),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    // Release notes are English only.
                    Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                        Text(release.notes.trim(), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { LinkButton(onClick = onDownload) { Text(stringResource(R.string.update_download)) } },
        dismissButton = { LinkButton(onClick = onLater) { Text(stringResource(R.string.update_later)) } },
    )
}
