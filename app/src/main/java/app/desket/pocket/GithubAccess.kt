package app.desket.pocket

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

internal enum class GithubAccessMode { Auto, Official, Proxy }

internal class GithubAccess(private val context: Context) {
    companion object {
        private const val PREFS = "github-access"
        private const val TTL_MS = 7 * 86_400_000L
        private val defaults = listOf("https://ghproxy.net/", "https://gh-proxy.com/", "https://gh-proxy.org/", "https://ghfile.geekertao.top/")
        private val proxyPattern = Regex("^https://(?:[a-z0-9-]+\\.)+[a-z]{2,}(?:/[a-z0-9_-]+)*/?$", RegexOption.IGNORE_CASE)
    }
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    var mode: GithubAccessMode
        get() = runCatching { GithubAccessMode.valueOf(prefs.getString("mode", "Auto")!!) }.getOrDefault(GithubAccessMode.Auto)
        private set(value) { prefs.edit().putString("mode", value.name).apply() }
    var proxies: List<String>
        get() = prefs.getStringSet("proxies", null)?.toList()?.ifEmpty { defaults } ?: defaults
        private set(value) { prefs.edit().putStringSet("proxies", value.toSet()).apply() }

    fun configure(nextMode: GithubAccessMode, rawProxies: String) {
        val list = rawProxies.lines().map { it.trim().trimEnd('/') + "/" }.filter { proxyPattern.matches(it) }.distinct()
        if (nextMode == GithubAccessMode.Proxy && list.isEmpty()) return
        mode = nextMode
        proxies = if (list.isEmpty()) defaults else list
    }

    private fun sources(url: String): List<String> {
        val direct = listOf(url)
        val proxy = proxies.map { it + url }
        val ordered = when (mode) { GithubAccessMode.Official -> direct; GithubAccessMode.Proxy -> proxy; GithubAccessMode.Auto -> direct + proxy }
        val cached = prefs.getString("route:$url", null)
        val at = prefs.getLong("route-time:$url", 0)
        return if (cached != null && System.currentTimeMillis() - at < TTL_MS && ordered.contains(cached)) listOf(cached) + ordered.filter { it != cached } else ordered
    }

    fun open(url: String, headers: Map<String, String> = emptyMap()): HttpURLConnection {
        var failure: Exception? = null
        for (source in sources(url)) {
            try {
                val connection = URL(source).openConnection() as HttpURLConnection
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                if (connection.responseCode in 200..299) {
                    prefs.edit().putString("route:$url", source).putLong("route-time:$url", System.currentTimeMillis()).apply()
                    return connection
                }
                connection.disconnect()
            } catch (error: Exception) { failure = error }
        }
        throw failure ?: IllegalStateException("github-request-failed")
    }
}
