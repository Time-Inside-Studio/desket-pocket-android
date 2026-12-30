package app.desket.pocket

import android.app.Application
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.os.Environment
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray

private const val REPOSITORY = "Time-Inside-Studio/desket-pocket-android"
private const val DAY_MS = 86_400_000L
private const val APK_MIME = "application/vnd.android.package-archive"
private val versionPattern = Regex("""(\d+)\.(\d+)\.(\d+)(?:-(dev|alpha|beta|rc)(?:\.(\d+))?)?""")

internal data class PocketRelease(val version: String, val sha256: String, val notes: String) {
    val fileName get() = "Desket-Pocket-$version-universal.apk"
    val url get() = "https://github.com/$REPOSITORY/releases/download/v$version/$fileName"
}

private fun rank(version: String): List<Int>? {
    val parts = versionPattern.matchEntire(version)?.groupValues ?: return null
    val stage = listOf("dev", "alpha", "beta", "rc", "").indexOf(parts[4])
    return listOf(parts[1], parts[2], parts[3], stage.toString(), parts[5].ifEmpty { "0" }).map { it.toIntOrNull() ?: return null }
}

internal fun selectPocketRelease(releases: JSONArray, current: String): PocketRelease? {
    var best = rank(current) ?: return null
    var result: PocketRelease? = null
    for (i in 0 until releases.length()) {
        val release = releases.optJSONObject(i) ?: continue
        val tag = release.optString("tag_name")
        if (!tag.startsWith('v') || release.optBoolean("draft")) continue
        val version = tag.drop(1)
        if ('-' !in current && (release.optBoolean("prerelease") || '-' in version)) continue
        val candidate = rank(version) ?: continue
        val first = best.indices.firstOrNull { best[it] != candidate[it] } ?: continue
        if (candidate[first] < best[first]) continue
        val assets = release.optJSONArray("assets") ?: continue
        for (j in 0 until assets.length()) {
            val asset = assets.optJSONObject(j) ?: continue
            val digest = asset.optString("digest")
            if (!digest.matches(Regex("sha256:[a-f0-9]{64}"))) continue
            val update = PocketRelease(version, digest.substringAfter(':'), release.optString("body").take(4096))
            if (asset.optString("name") == update.fileName && asset.optString("state") == "uploaded") {
                result = update
                best = candidate
                break
            }
        }
    }
    return result
}

internal enum class UpdatePhase { Idle, Checking, Current, Available, Downloading, Ready, Failed }
internal data class PocketUpdateState(
    val phase: UpdatePhase = UpdatePhase.Idle,
    val release: PocketRelease? = null,
    val progress: Int = 0,
    val automatic: Boolean = !BuildConfig.DEBUG,
)

internal class PocketUpdates(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager by lazy { requireNotNull(app.getSystemService(DownloadManager::class.java)) }
    private val prefs by lazy { app.getSharedPreferences("app-update", 0) }
    private val status = MutableStateFlow(PocketUpdateState())
    val state = status.asStateFlow()
    private var task: Job? = null
    private val current = BuildConfig.VERSION_NAME.removeSuffix("-debug")

    init {
        runTask {
            status.value = PocketUpdateState(automatic = prefs.getBoolean("auto", !BuildConfig.DEBUG))
            val id = prefs.getLong("id", -1)
            val cachedVersion = prefs.getString("available", null)
            if (id < 0 && cachedVersion != null && prefs.getString("checkedSource", null) == current &&
                rank(cachedVersion) != null && System.currentTimeMillis() - prefs.getLong("checked", 0) in 0 until DAY_MS
            ) {
                val release = PocketRelease(cachedVersion, prefs.getString("availableDigest", null).orEmpty(), prefs.getString("notes", null).orEmpty())
                status.value = status.value.copy(phase = UpdatePhase.Available, release = release)
            }
            if (id >= 0) {
                val version = prefs.getString("version", null).orEmpty()
                if (prefs.getString("source", null) == current && rank(version) != null) {
                    observe(id, PocketRelease(version, prefs.getString("digest", null).orEmpty(), ""))
                } else {
                    manager.remove(id)
                    prefs.edit().remove("id").apply()
                }
            }
        }
    }

    private fun runTask(action: suspend () -> Unit) {
        if (task?.isActive == true) return
        task = scope.launch {
            try {
                action()
            } catch (_: Exception) {
                if (status.value.phase != UpdatePhase.Ready) status.value = status.value.copy(phase = UpdatePhase.Failed)
                else launch(Dispatchers.Main) {
                    android.widget.Toast.makeText(app, R.string.update_failed, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun onForeground() {
        scope.launch(Dispatchers.Main) {
            delay(3000)
            checkUpdates(automatic = true)
        }
    }

    fun setAutomatic(enabled: Boolean) {
        prefs.edit().putBoolean("auto", enabled).apply()
        status.value = status.value.copy(automatic = enabled)
    }

    fun checkUpdates(automatic: Boolean = false) {
        if (status.value.phase in listOf(UpdatePhase.Downloading, UpdatePhase.Ready)) return
        runTask {
            val now = System.currentTimeMillis()
            val recent = prefs.getString("checkedSource", null) == current && now - prefs.getLong("checked", 0) in 0 until DAY_MS
            if (automatic && (!status.value.automatic || recent)) return@runTask
            status.value = status.value.copy(phase = UpdatePhase.Checking, release = null)
            val connection = GithubAccess(app).open("https://api.github.com/repos/$REPOSITORY/releases?per_page=100", mapOf("User-Agent" to "Desket-Pocket", "Accept" to "application/vnd.github+json"))
            val release = try {
                connection.inputStream.bufferedReader().use { selectPocketRelease(JSONArray(it.readText()), current) }
            } finally {
                connection.disconnect()
            }
            prefs.edit().putLong("checked", now).putString("checkedSource", current)
                .putString("available", release?.version).putString("availableDigest", release?.sha256)
                .putString("notes", release?.notes).apply()
            status.value = status.value.copy(phase = if (release == null) UpdatePhase.Current else UpdatePhase.Available, release = release)
        }
    }

    fun download() {
        if (status.value.phase != UpdatePhase.Available) return
        val release = status.value.release ?: return
        runTask {
            val route = GithubAccess(app).open(release.url).let { connection ->
                val resolved = connection.url.toString()
                connection.disconnect()
                resolved
            }
            val request = DownloadManager.Request(Uri.parse(route))
                .setTitle(release.fileName)
                .setMimeType(APK_MIME)
                .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, release.fileName)
            val id = manager.enqueue(request)
            prefs.edit().putLong("id", id).putString("source", current).putString("version", release.version)
                .putString("digest", release.sha256).apply()
            observe(id, release)
        }
    }

    fun discard() {
        if (status.value.phase != UpdatePhase.Ready) return
        runTask {
            manager.remove(prefs.getLong("id", -1))
            prefs.edit().remove("id").apply()
            status.value = PocketUpdateState(automatic = status.value.automatic)
        }
    }

    private suspend fun observe(id: Long, release: PocketRelease) {
        try {
            status.value = status.value.copy(phase = UpdatePhase.Downloading, release = release, progress = 0)
            while (true) {
                val finished = manager.query(DownloadManager.Query().setFilterById(id)).use { row ->
                    check(row.moveToFirst())
                    val phase = row.getInt(row.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    check(phase != DownloadManager.STATUS_FAILED)
                    val size = row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val bytes = row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    if (size > 0) status.value = status.value.copy(progress = (100 * bytes / size).toInt().coerceIn(0, 99))
                    phase == DownloadManager.STATUS_SUCCESSFUL
                }
                if (finished) break
                delay(1500)
            }
            val file = java.io.File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), release.fileName)
            val hash = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    hash.update(buffer, 0, count)
                }
            }
            check(hash.digest().joinToString("") { "%02x".format(it) } == release.sha256)
            val info = requireNotNull(app.packageManager.getPackageArchiveInfo(file.absolutePath, 0))
            check(info.packageName == "app.desket.pocket" && info.versionName == release.version)
            check(BuildConfig.DEBUG || info.longVersionCode > BuildConfig.VERSION_CODE)
            status.value = status.value.copy(phase = UpdatePhase.Ready, progress = 100)
        } catch (error: Exception) {
            prefs.edit().remove("id").apply()
            manager.remove(id)
            throw error
        }
    }

    fun install() {
        if (status.value.phase != UpdatePhase.Ready) return
        runTask {
            val uri = requireNotNull(manager.getUriForDownloadedFile(prefs.getLong("id", -1)))
            app.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }
}
