package dev.jakob.flights

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class Aircraft(
    val hex: String,
    val callsign: String?,
    val registration: String?,
    val type: String?,
    val description: String?,
    val lat: Double,
    val lon: Double,
    /** Height above the WGS84 ellipsoid where known, else pressure altitude, in metres. */
    val altM: Double,
    /** Ground speed, m/s. */
    val speedMps: Double?,
    /** Track over ground, degrees true. */
    val trackDeg: Double?,
    /** Vertical rate, m/s. */
    val vertRateMps: Double?,
    val squawk: String?,
    /** Wall-clock time (ms) at which [lat]/[lon] were valid. */
    val posTimeMs: Long,
) {
    val label: String get() = callsign ?: registration ?: hex.uppercase(Locale.ROOT)

    /** Dead-reckons the position forward to [nowMs] so labels glide between polls. */
    fun extrapolated(nowMs: Long): Triple<Double, Double, Double> {
        val dt = ((nowMs - posTimeMs) / 1000.0).coerceIn(0.0, 30.0)
        if (speedMps == null || trackDeg == null) return Triple(lat, lon, altM)
        val (la, lo) = Geo.offset(lat, lon, trackDeg, speedMps * dt)
        return Triple(la, lo, altM + (vertRateMps ?: 0.0) * dt)
    }
}

/**
 * Pulls live ADS-B positions from community feeder networks. Both speak the
 * readsb JSON format and need no account or API key. adsb.lol is tried first,
 * adsb.fi's open data API is the fallback.
 */
object AircraftSource {
    private const val FT = 0.3048
    private const val KT = 0.514444
    private const val FPM = 0.00508

    data class Result(val aircraft: List<Aircraft>, val provider: String)

    fun fetch(lat: Double, lon: Double, radiusKm: Int): Result {
        val nm = (radiusKm / 1.852).toInt().coerceIn(1, 250)
        val la = String.format(Locale.ROOT, "%.4f", lat)
        val lo = String.format(Locale.ROOT, "%.4f", lon)
        val endpoints = listOf(
            "adsb.lol" to "https://api.adsb.lol/v2/lat/$la/lon/$lo/dist/$nm",
            "adsb.fi" to "https://opendata.adsb.fi/api/v2/lat/$la/lon/$lo/dist/$nm",
        )
        var last: Exception? = null
        for ((name, url) in endpoints) {
            try {
                return Result(parse(get(url)), name)
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("no data source")
    }

    /** Tries each provider in turn and returns the first answer (possibly empty). */
    private fun query(paths: (String) -> List<String>): List<Aircraft> {
        val bases = listOf("https://api.adsb.lol/v2", "https://opendata.adsb.fi/api/v2")
        var last: Exception? = null
        for (base in bases) {
            try {
                for (path in paths(base)) {
                    val found = parse(get(path))
                    if (found.isNotEmpty()) return found
                }
                return emptyList()
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("no data source")
    }

    /** Current position of one aircraft by its ICAO hex code, anywhere in the world. */
    fun byHex(hex: String): Aircraft? = query { listOf("$it/hex/$hex") }.firstOrNull()

    /**
     * Looks up a flight by what a person would type: an ICAO callsign (DLH726),
     * an airline flight number (LH726, which is turned into DLH726) or a
     * registration (D-AIXX).
     */
    fun find(input: String): Aircraft? {
        val q = input.uppercase(Locale.ROOT).replace(" ", "")
        if (q.isEmpty()) return null
        val callsigns = LinkedHashSet<String>()
        callsigns += q
        Regex("^([A-Z0-9]{2})0*(\\d{1,4}[A-Z]{0,2})$").find(q)?.let { m ->
            Airlines.iataToIcao[m.groupValues[1]]?.let { callsigns += it + m.groupValues[2] }
        }
        Regex("^([A-Z]{3})0*(\\d{1,4}[A-Z]{0,2})$").find(q)?.let { m -> callsigns += m.groupValues[1] + m.groupValues[2] }
        val found = query { base ->
            val regPath = if (base.contains("adsb.fi")) "registration" else "reg"
            callsigns.map { cs -> "$base/callsign/$cs" } + "$base/$regPath/$q"
        }
        return found.firstOrNull()
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "Overhead-Android/1.0")
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun parse(body: String): List<Aircraft> {
        val root = JSONObject(body)
        val arr = root.optJSONArray("ac") ?: root.optJSONArray("aircraft") ?: return emptyList()
        val now = System.currentTimeMillis()
        val out = ArrayList<Aircraft>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (!o.has("lat") || !o.has("lon")) continue
            // alt_baro is the string "ground" for taxiing aircraft: skip those.
            val baro = o.opt("alt_baro")
            if (baro is String) continue
            val altFt = when {
                o.has("alt_geom") -> o.optDouble("alt_geom")
                baro is Number -> baro.toDouble()
                else -> continue
            }
            val seenPos = o.optDouble("seen_pos", 0.0).let { if (it.isNaN()) 0.0 else it }
            val rate = when {
                o.has("geom_rate") -> o.optDouble("geom_rate")
                o.has("baro_rate") -> o.optDouble("baro_rate")
                else -> Double.NaN
            }
            out += Aircraft(
                hex = o.optString("hex"),
                callsign = o.optString("flight").trim().ifEmpty { null },
                registration = o.optString("r").trim().ifEmpty { null },
                type = o.optString("t").trim().ifEmpty { null },
                description = o.optString("desc").trim().ifEmpty { null },
                lat = o.getDouble("lat"),
                lon = o.getDouble("lon"),
                altM = altFt * FT,
                speedMps = if (o.has("gs")) o.optDouble("gs") * KT else null,
                trackDeg = if (o.has("track")) o.optDouble("track") else null,
                vertRateMps = if (rate.isNaN()) null else rate * FPM,
                squawk = o.optString("squawk").ifEmpty { null },
                posTimeMs = now - (seenPos * 1000).toLong(),
            )
        }
        return out
    }
}
