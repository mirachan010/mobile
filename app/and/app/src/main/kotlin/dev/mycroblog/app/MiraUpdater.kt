package dev.mycroblog.app

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Separate provider component so update and camera paths cannot collide. */
class MiraUpdateFileProvider : FileProvider()

private const val RELEASE_ROOT = "https://github.com/mirachan010/mobile/releases/download"
private const val RELEASE_API = "https://api.github.com/repos/mirachan010/mobile/releases/latest"
private const val APK_NAME = "Mira-Timeline.apk"
private const val MAX_APK_BYTES = 200L * 1024 * 1024
private const val CHECK_INTERVAL = 12L * 60 * 60 * 1000

internal data class MiraRelease(
    val code: Long,
    val url: String,
    val bytes: Long,
    val sha256: String,
    val versionLabel: String = "",
    val notes: String = "",
)

/** Only a release from the fixed repository, with our exact tag/asset and a SHA-256 digest, is eligible. */
internal fun parseMiraRelease(body: String, installedCode: Long): MiraRelease? {
    val release = Json.parseToJsonElement(body).jsonObject
    if (release["draft"]?.jsonPrimitive?.booleanOrNull != false ||
        release["prerelease"]?.jsonPrimitive?.booleanOrNull != false
    ) return null
    val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
    val code = Regex("^mira-([1-9][0-9]{0,8})$").matchEntire(tag)?.groupValues?.get(1)?.toLongOrNull()
        ?: return null
    if (code <= installedCode) return null
    val asset = release["assets"]?.jsonArray?.map { it.jsonObject }?.singleOrNull {
        it["name"]?.jsonPrimitive?.contentOrNull == APK_NAME
    } ?: throw IOException("Missing unique APK")
    val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull
    val size = asset["size"]?.jsonPrimitive?.longOrNull ?: 0
    val digest = asset["digest"]?.jsonPrimitive?.contentOrNull.orEmpty()
    if (url != "$RELEASE_ROOT/$tag/$APK_NAME" || size !in 1..MAX_APK_BYTES ||
        !Regex("^sha256:[a-fA-F0-9]{64}$").matches(digest)
    ) throw IOException("Invalid release metadata")
    val versionLabel = release["name"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(100)
    // Untrusted release notes are displayed as plain text only, with a bounded length.
    val notes = release["body"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(4000)
    return MiraRelease(code, url, size, digest.substringAfter(':').lowercase(), versionLabel, notes)
}

internal sealed interface UpdateUi {
    data object Idle : UpdateUi
    data class Checking(val manual: Boolean) : UpdateUi
    data class Available(val release: MiraRelease) : UpdateUi
    data class Downloading(val release: MiraRelease) : UpdateUi
    data class Ready(val release: MiraRelease, val file: File) : UpdateUi
    data class Message(val resource: Int) : UpdateUi
}

/** Updates never run in the background or install anything silently. Only the metadata is checked automatically. */
internal class MiraUpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val prefs = app.getSharedPreferences("mira-update", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow<UpdateUi>(UpdateUi.Idle)
    internal val state = mutable.asStateFlow()
    private var job: Job? = null

    @Suppress("DEPRECATION")
    private fun installedCode() = app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode

    fun check(manual: Boolean) {
        if (job?.isActive == true || mutable.value != UpdateUi.Idle) return
        if (!manual && (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 ||
                System.currentTimeMillis() - prefs.getLong("checked", 0) in 0 until CHECK_INTERVAL)
        ) return
        mutable.value = UpdateUi.Checking(manual)
        job = viewModelScope.launch {
            try {
                val code = installedCode()
                val offer = withContext(Dispatchers.IO) {
                    val c = openHttps(URL(RELEASE_API))
                    try {
                        c.setRequestProperty("Accept", "application/vnd.github+json")
                        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                        when (c.responseCode) {
                            404 -> null
                            200 -> parseMiraRelease(c.inputStream.use { stream ->
                                val result = ByteArrayOutputStream()
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val n = stream.read(buffer)
                                    if (n < 0) break
                                    if (result.size() + n > 512 * 1024) throw IOException("Oversize metadata")
                                    result.write(buffer, 0, n)
                                }
                                result.toString(Charsets.UTF_8.name())
                            }, code)
                            else -> throw IOException("Update server response")
                        }
                    } finally {
                        c.disconnect()
                    }
                }
                prefs.edit { putLong("checked", System.currentTimeMillis()) }
                mutable.value = when {
                    offer != null -> UpdateUi.Available(offer)
                    manual -> UpdateUi.Message(R.string.mira_update_latest)
                    else -> UpdateUi.Idle
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.value = if (manual) UpdateUi.Message(R.string.mira_update_check_error) else UpdateUi.Idle
            }
        }
    }

    fun download(release: MiraRelease) {
        if (job?.isActive == true || mutable.value != UpdateUi.Available(release)) return
        mutable.value = UpdateUi.Downloading(release)
        job = viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { downloadVerified(release) }
                mutable.value = UpdateUi.Ready(release, file)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.value = UpdateUi.Message(R.string.mira_update_verify_error)
            }
        }
    }

    fun dismiss() {
        job?.cancel()
        mutable.value = UpdateUi.Idle
    }

    /** The requested URL came from parseMiraRelease; redirects must stay on GitHub's HTTPS asset hosts. */
    private fun downloadConnection(start: String): HttpsURLConnection {
        var url = URL(start)
        repeat(6) {
            if (url.protocol != "https" || url.userInfo != null || url.port !in listOf(-1, 443) ||
                url.host !in setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
            ) throw IOException("Untrusted APK destination")
            val c = openHttps(url)
            val status = c.responseCode
            if (status == 200) return c
            val next = c.getHeaderField("Location")
            c.disconnect()
            if (status !in setOf(301, 302, 303, 307, 308) || next.isNullOrBlank()) {
                throw IOException("Could not download APK")
            }
            url = URL(url, next)
        }
        throw IOException("Too many redirects")
    }

    @Suppress("DEPRECATION")
    private suspend fun downloadVerified(release: MiraRelease): File {
        val dir = File(app.cacheDir, "mira-updates").apply { mkdirs() }
        val partial = File(dir, "update-${release.code}.partial.apk")
        val apk = File(dir, "update-${release.code}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        val c = downloadConnection(release.url)
        try {
            c.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        bytes += n
                        if (bytes > release.bytes || bytes > MAX_APK_BYTES) throw IOException("Oversize APK")
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (bytes != release.bytes || hash != release.sha256) throw IOException("APK digest mismatch")

            val pm = app.packageManager
            val archive = pm.getPackageArchiveInfo(partial.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
                ?: throw IOException("Not an Android package")
            val installed = pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            if (archive.packageName != app.packageName || archive.longVersionCode != release.code ||
                archive.longVersionCode <= installed.longVersionCode
            ) throw IOException("Wrong package or version")
            val installedSigners = installed.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
            val newSigners = archive.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
            if (installedSigners.isNullOrEmpty() || newSigners != installedSigners) throw IOException("Wrong signer")

            if (apk.exists() && !apk.delete()) throw IOException("Could not replace cached update")
            if (!partial.renameTo(apk)) throw IOException("Could not store verified update")
            // Only the verified APK in this app-private directory is exposed to the system installer.
            return apk
        } finally {
            c.disconnect()
            partial.delete()
        }
    }

    private fun openHttps(url: URL) = (url.openConnection() as HttpsURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 30_000
        instanceFollowRedirects = false
        setRequestProperty("User-Agent", "Mira-Timeline-Updater")
    }

    fun install(context: Context, ready: UpdateUi.Ready) {
        if (mutable.value != ready) return
        try {
            if (!context.packageManager.canRequestPackageInstalls()) {
                // The user must grant this permission themselves, return, then tap Install again.
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.update", ready.file)
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        } catch (_: ActivityNotFoundException) {
            mutable.value = UpdateUi.Message(R.string.mira_update_install_error)
        } catch (_: SecurityException) {
            mutable.value = UpdateUi.Message(R.string.mira_update_install_error)
        }
    }
}

@Composable
internal fun MiraUpdateDialog(view: MiraUpdateViewModel) {
    val context = LocalContext.current
    val ui by view.state.collectAsStateWithLifecycle()
    val status = ui
    if (status == UpdateUi.Idle || status is UpdateUi.Checking && !status.manual) return
    AlertDialog(
        onDismissRequest = view::dismiss,
        title = { Text(stringResource(R.string.mira_update_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (status) {
                    UpdateUi.Idle -> Unit
                    is UpdateUi.Checking -> {
                        Text(stringResource(R.string.mira_update_checking))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is UpdateUi.Available -> {
                        if (status.release.versionLabel.isNotBlank()) {
                            Text(status.release.versionLabel, style = MaterialTheme.typography.titleMedium)
                        }
                        Text(stringResource(R.string.mira_update_available, status.release.code))
                        if (status.release.notes.isNotBlank()) {
                            Text(stringResource(R.string.mira_update_changes), style = MaterialTheme.typography.titleSmall)
                            Text(status.release.notes)
                        }
                    }
                    is UpdateUi.Downloading -> {
                        Text(stringResource(R.string.mira_update_downloading))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is UpdateUi.Ready -> Text(stringResource(R.string.mira_update_ready))
                    is UpdateUi.Message -> Text(stringResource(status.resource))
                }
            }
        },
        confirmButton = {
            when (status) {
                is UpdateUi.Available -> TextButton({ view.download(status.release) }) {
                    Text(stringResource(R.string.mira_update_download))
                }
                is UpdateUi.Ready -> TextButton({ view.install(context, status) }) {
                    Text(stringResource(R.string.mira_update_install))
                }
                is UpdateUi.Message -> TextButton(view::dismiss) { Text(stringResource(android.R.string.ok)) }
                else -> Unit
            }
        },
        dismissButton = {
            if (status !is UpdateUi.Message) {
                TextButton(view::dismiss) { Text(stringResource(android.R.string.cancel)) }
            }
        },
    )
}
