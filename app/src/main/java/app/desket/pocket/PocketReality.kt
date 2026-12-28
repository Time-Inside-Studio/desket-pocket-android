package app.desket.pocket

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.provider.CalendarContract.Instances
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.location.LocationManagerCompat
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal enum class RealityOption(val label: Int, val permission: String? = null) {
    TIME(R.string.reality_time),
    CITY(R.string.reality_city, Manifest.permission.ACCESS_COARSE_LOCATION),
    WEATHER(R.string.reality_weather),
    CALENDAR(R.string.reality_calendar, Manifest.permission.READ_CALENDAR),
    IMPORTANT(R.string.reality_important),
    CARE(R.string.reality_care),
}

internal class PocketReality(private val context: Context) {
    private val preferences = context.getSharedPreferences("daily-reality", Context.MODE_PRIVATE)
    private data class Place(val role: String, val at: Long, val weatherEnabled: Boolean, val city: String?, val weather: JSONObject?)
    private var cached: Place? = null
    var revision = 0L
        private set

    fun allowed(option: RealityOption) = option.permission?.let {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    } ?: true

    fun options(role: String) = RealityOption.entries.filterTo(mutableSetOf()) {
        preferences.getBoolean("$role:${it.name}", false) && allowed(it)
    }

    fun update(role: String, option: RealityOption, enabled: Boolean) {
        preferences.edit { putBoolean("$role:${option.name}", enabled && allowed(option)) }
        revision++
        if (cached?.role == role) cached = null
    }

    suspend fun snapshot(role: String, session: String, foreground: Boolean, care: Boolean): JSONObject? {
        val flags = options(role)
        if (session.isBlank() || RealityOption.TIME !in flags || (care && RealityOption.CARE !in flags)) return null
        val version = revision
        val zone = ZoneId.systemDefault()
        val weather = RealityOption.WEATHER in flags
        val previous = cached?.takeIf { it.role == role && it.weatherEnabled == weather &&
            SystemClock.elapsedRealtime() - it.at in 0L until cacheMs }
        val (calendar, place) = coroutineScope {
            val event = async {
                if (RealityOption.CALENDAR in flags) boundedRead { nextEvent(zone) } else null
            }
            val local = async {
                if (RealityOption.CITY !in flags) null
                else previous ?: if (foreground) optional { lookup(role, weather, version) } else null
            }
            event.await() to local.await()
        }
        if (version != revision || flags != options(role) || zone != ZoneId.systemDefault()) return null
        if (place != null) cached = place
        val now = Instant.now()
        return json("characterId" to role, "sessionId" to session, "care" to care,
            "generatedAt" to now.toEpochMilli(), "timezone" to zone.id,
            "offsetMinutes" to zone.rules.getOffset(now).totalSeconds / 60,
            "important" to (RealityOption.IMPORTANT in flags))
            .put("calendar", calendar).put("city", place?.city).put("weather", place?.weather)
    }

    private inline fun <T> optional(read: () -> T): T? = try { read() }
    catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }

    // Legacy geocoders and calendar providers can block even after the caller times out.
    private suspend fun <T> boundedRead(read: () -> T): T? = withTimeoutOrNull(providerTimeoutMs) {
        suspendCancellableCoroutine { continuation ->
            providerExecutor.execute {
                if (continuation.isActive) continuation.resume(optional(read))
            }
        }
    }

    @SuppressLint("MissingPermission") // The per-character options include only currently granted permissions.
    private suspend fun lookup(role: String, weather: Boolean, version: Long): Place? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val provider = if (Build.VERSION.SDK_INT >= 31 && manager.hasProvider(LocationManager.FUSED_PROVIDER)) {
            LocationManager.FUSED_PROVIDER
        } else LocationManager.NETWORK_PROVIDER
        val location = withTimeoutOrNull(locationTimeoutMs) {
            suspendCancellableCoroutine<Location?> { continuation ->
                val cancel = android.os.CancellationSignal()
                continuation.invokeOnCancellation { cancel.cancel() }
                LocationManagerCompat.getCurrentLocation(manager, provider, cancel,
                    ContextCompat.getMainExecutor(context)) { continuation.resume(it) }
            }
        } ?: return null
        if (version != revision || !allowed(RealityOption.CITY)) return null
        return coroutineScope {
            val city = async {
                boundedRead {
                    @Suppress("DEPRECATION")
                    val address = Geocoder(context).getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()
                    address?.locality ?: address?.subAdminArea
                }
            }
            val current = if (weather) boundedRead { forecast(location) } else null
            Place(role, SystemClock.elapsedRealtime(), weather, city.await(), current)
        }
    }

    private fun forecast(location: Location): JSONObject {
        val query = String.format(Locale.ROOT, "latitude=%.1f&longitude=%.1f", location.latitude, location.longitude)
        val url = URL("$forecastUrl?$query&current=temperature_2m,weather_code&timeformat=unixtime")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = networkTimeoutMs
            connection.readTimeout = networkTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            check(connection.responseCode == 200)
            val current = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }.getJSONObject("current")
            return json("observedAt" to current.getLong("time") * 1000L,
                "code" to current.getInt("weather_code"), "temperatureC" to current.getDouble("temperature_2m"))
        } finally { connection.disconnect() }
    }

    @SuppressLint("MissingPermission")
    private fun nextEvent(zone: ZoneId): JSONObject? {
        val now = System.currentTimeMillis()
        val uri = Instances.CONTENT_URI.buildUpon()
        // All-day dates are stored at UTC midnight. Include both boundary days before conversion.
        ContentUris.appendId(uri, now - dayMs)
        ContentUris.appendId(uri, now + 8 * dayMs)
        val fields = arrayOf(Instances.BEGIN, Instances.ALL_DAY, Instances.TITLE)
        val selection = "${Instances.VISIBLE}=1 AND (${Instances.STATUS} IS NULL OR ${Instances.STATUS}!=${Instances.STATUS_CANCELED})"
        var earliest = Long.MAX_VALUE
        var result: JSONObject? = null
        context.contentResolver.query(uri.build(), fields, selection, null, null)?.use { rows ->
            while (rows.moveToNext()) {
                val begin = rows.getLong(0)
                val allDay = rows.getInt(1) == 1
                val start = if (allDay) Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
                    .atStartOfDay(zone).toInstant().toEpochMilli() else begin
                if (start !in now..(now + 7 * dayMs) || start >= earliest) continue
                val title = rows.getString(2)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                earliest = start
                result = json("title" to title.take(100), "start" to start, "allDay" to allDay)
            }
        }
        return result
    }

    private companion object {
        const val dayMs = 86_400_000L
        const val cacheMs = 15 * 60_000L
        val providerExecutor = Dispatchers.IO.limitedParallelism(4).asExecutor()
        const val providerTimeoutMs = 2000L
        const val locationTimeoutMs = 1800L
        const val networkTimeoutMs = 1500
        const val forecastUrl = "https://api.open-meteo.com/v1/forecast"
    }
}
