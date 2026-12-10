package com.nechemya.glassagenda.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import com.nechemya.glassagenda.R
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

data class HourWx(val time: LocalDateTime, val temp: Int, val code: Int, val isDay: Boolean, val rainChance: Int = 0)
data class DayWx(
    val date: LocalDate, val code: Int, val max: Int, val min: Int, val rainChance: Int,
    val sunrise: LocalDateTime? = null, val sunset: LocalDateTime? = null,
)
sealed interface WxItem {
    data class Hour(val h: HourWx, val now: Boolean) : WxItem
    data class Sun(val time: LocalDateTime, val rise: Boolean) : WxItem
}

data class Weather(
    val temp: Int,
    val code: Int,
    val isDay: Boolean,
    val hours: List<HourWx>,
    val days: List<DayWx>,
    val fetchedAt: Long,
) {
    fun day(date: LocalDate): DayWx? = days.firstOrNull { it.date == date }

    /** Next [count] hours plus any sunrise/sunset that falls between them, in time order. */
    fun timeline(count: Int): List<WxItem> {
        val hrs = nextHours(count)
        if (hrs.isEmpty()) return emptyList()
        val from = LocalDateTime.now()
        val to = hrs.last().time.plusHours(1)
        val sun = days.flatMap { d -> listOfNotNull(d.sunrise?.let { WxItem.Sun(it, true) }, d.sunset?.let { WxItem.Sun(it, false) }) }
            .filter { it.time.isAfter(from) && it.time.isBefore(to) }
        val items: List<WxItem> = hrs.mapIndexed { i, h -> WxItem.Hour(h, i == 0) } + sun
        return items.sortedBy { if (it is WxItem.Hour) it.h.time else (it as WxItem.Sun).time }
    }

    /** The next [count] hours, starting with the current hour. */
    fun nextHours(count: Int): List<HourWx> {
        val now = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
        return hours.filter { !it.time.isBefore(now) }.take(count)
    }
}

object WeatherRepo {
    private const val PREFS = "weather"
    private const val KEY_JSON = "json"
    private const val KEY_AT = "at"
    private const val KEY_LAT = "lat"
    private const val KEY_LON = "lon"
    private const val KEY_DEFAULT = "isDefault"
    private const val KEY_PLACE = "place"

    // Herzliya, used until location permission is given.
    private const val DEFAULT_LAT = 32.1663
    private const val DEFAULT_LON = 34.8436

    fun cached(context: Context): Weather? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = p.getString(KEY_JSON, null) ?: return null
        return runCatching { parse(JSONObject(json), p.getLong(KEY_AT, 0)) }.getOrNull()
    }

    /** Returns fresh weather if the cache is older than [maxAgeMs], falling back to the cache when offline. */
    fun get(context: Context, maxAgeMs: Long = 30 * 60 * 1000L): Weather? {
        val c = cached(context)
        val complete = c != null && c.days.firstOrNull()?.sunset != null
        // Refetch when you've moved, not only when the cache is old: the old forecast was for wherever
        // the phone last reported (or Herzliya when no location was available).
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val here = lastLocation(context)
        val moved = here != null && p.contains(KEY_LAT) && distanceKm(
            here.latitude, here.longitude, p.getFloat(KEY_LAT, 0f).toDouble(), p.getFloat(KEY_LON, 0f).toDouble(),
        ) > 3.0
        val wasDefault = here != null && p.getBoolean(KEY_DEFAULT, true)
        if (c != null && complete && !moved && !wasDefault && System.currentTimeMillis() - c.fetchedAt < maxAgeMs) return c
        return fetch(context) ?: c
    }

    /** Town name for the last forecast, e.g. "Jerusalem", so you can see where the weather is for. */
    fun place(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PLACE, null)

    private fun distanceKm(a1: Double, o1: Double, a2: Double, o2: Double): Double {
        val r = FloatArray(1)
        Location.distanceBetween(a1, o1, a2, o2, r)
        return r[0] / 1000.0
    }

    fun fetch(context: Context): Weather? = runCatching {
        val loc = currentLocation(context) ?: lastLocation(context)
        val lat = loc?.latitude ?: DEFAULT_LAT
        val lon = loc?.longitude ?: DEFAULT_LON
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code,is_day" +
                "&hourly=temperature_2m,weather_code,is_day,precipitation_probability" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset" +
                "&timezone=auto&forecast_days=7"
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
        }
        val body = try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val now = System.currentTimeMillis()
        val weather = parse(JSONObject(body), now)
        val place = loc?.let { l ->
            runCatching {
                @Suppress("DEPRECATION")
                android.location.Geocoder(context).getFromLocation(l.latitude, l.longitude, 1)
                    ?.firstOrNull()?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
            }.getOrNull()
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_JSON, body).putLong(KEY_AT, now)
            .putFloat(KEY_LAT, lat.toFloat()).putFloat(KEY_LON, lon.toFloat())
            .putBoolean(KEY_DEFAULT, loc == null)
            .putString(KEY_PLACE, place ?: if (loc == null) "Herzliya (no location)" else null)
            .apply()
        weather
    }.getOrNull()

    /** A fresh fix (up to 6 s), so the forecast isn't for a stale last-known spot. Runs off the main thread. */
    private fun currentLocation(context: Context): Location? {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) } ?: return null
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: Location? = null
        return try {
            lm.getCurrentLocation(provider, null, java.util.concurrent.Executors.newSingleThreadExecutor()) {
                result = it; latch.countDown()
            }
            latch.await(6, java.util.concurrent.TimeUnit.SECONDS)
            result
        } catch (_: Exception) {
            null
        }
    }

    private fun lastLocation(context: Context): Location? {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        return try {
            listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun parse(o: JSONObject, at: Long): Weather {
        val cur = o.getJSONObject("current")
        val h = o.getJSONObject("hourly")
        val ht = h.getJSONArray("time")
        val htemp = h.getJSONArray("temperature_2m")
        val hcode = h.getJSONArray("weather_code")
        val hday = h.getJSONArray("is_day")
        val hrain = h.optJSONArray("precipitation_probability")
        val hours = (0 until ht.length()).map {
            HourWx(
                LocalDateTime.parse(ht.getString(it)), htemp.getDouble(it).roundToInt(), hcode.getInt(it), hday.getInt(it) == 1,
                if (hrain == null || hrain.isNull(it)) 0 else hrain.getInt(it),
            )
        }
        val d = o.getJSONObject("daily")
        val dt = d.getJSONArray("time")
        val dcode = d.getJSONArray("weather_code")
        val dmax = d.getJSONArray("temperature_2m_max")
        val dmin = d.getJSONArray("temperature_2m_min")
        val drain = d.getJSONArray("precipitation_probability_max")
        val dsr = d.optJSONArray("sunrise")
        val dss = d.optJSONArray("sunset")
        val days = (0 until dt.length()).map {
            DayWx(
                LocalDate.parse(dt.getString(it)), dcode.getInt(it),
                dmax.getDouble(it).roundToInt(), dmin.getDouble(it).roundToInt(),
                if (drain.isNull(it)) 0 else drain.getInt(it),
                dsr?.optString(it)?.takeIf { s -> s.isNotEmpty() }?.let { s -> LocalDateTime.parse(s) },
                dss?.optString(it)?.takeIf { s -> s.isNotEmpty() }?.let { s -> LocalDateTime.parse(s) },
            )
        }
        return Weather(
            cur.getDouble("temperature_2m").roundToInt(), cur.getInt("weather_code"),
            cur.getInt("is_day") == 1, hours, days, at
        )
    }
}

/** WMO weather codes, as used by Open-Meteo. */
object WxCode {
    fun isRain(code: Int) = code in 51..67 || code in 80..82 || code >= 95

    fun icon(code: Int, isDay: Boolean): Int = when (code) {
        0 -> if (isDay) R.drawable.ic_wx_clear else R.drawable.ic_wx_clear_night
        1, 2 -> if (isDay) R.drawable.ic_wx_partly else R.drawable.ic_wx_partly_night
        45, 48 -> R.drawable.ic_wx_fog
        51, 53, 55 -> R.drawable.ic_wx_drizzle
        56, 57, 66, 67 -> R.drawable.ic_wx_sleet
        61, 63, 80, 81 -> R.drawable.ic_wx_rain
        65, 82 -> R.drawable.ic_wx_heavy_rain
        in 71..77, 85, 86 -> R.drawable.ic_wx_snow
        in 95..99 -> R.drawable.ic_wx_thunder
        else -> R.drawable.ic_wx_cloudy
    }

    fun label(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        51, 53, 55, 56, 57 -> "Drizzle"
        61, 80 -> "Light rain"
        63, 81 -> "Moderate rain"
        65, 82 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        in 71..77, 85, 86 -> "Snow"
        in 95..99 -> "Thunderstorms"
        else -> "Cloudy"
    }
}
