package com.forthing.dashcam

import android.location.Location
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.net.URLEncoder
import java.util.Locale

data class Place(val name: String, val lat: Double, val lon: Double)

data class RouteResult(
    val points: List<GeoPoint>,
    val distanceM: Double,
    val durationS: Double,
    val steps: List<String>,
    val foot: Boolean
)

/**
 * Place search (OpenStreetMap Nominatim) and routing (OSRM on routing.openstreetmap.de).
 * Both are free community services with fair-use limits – no API key needed.
 */
object MapsApi {
    private val headers = mapOf("Accept" to "application/json", "Accept-Language" to "ar,en")

    fun fmtDist(m: Double): String =
        if (m >= 1000.0) String.format(Locale.US, "%.1f km", m / 1000.0) else String.format(Locale.US, "%d m", m.toInt())

    fun search(query: String, near: Location?): List<Place> {
        val sb = StringBuilder("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=10&countrycodes=eg&q=")
        sb.append(URLEncoder.encode(query, "UTF-8"))
        if (near != null) {
            sb.append(
                String.format(
                    Locale.US, "&viewbox=%.4f,%.4f,%.4f,%.4f",
                    near.longitude - 0.6, near.latitude + 0.6, near.longitude + 0.6, near.latitude - 0.6
                )
            )
        }
        val arr = JSONArray(Net.call("GET", sb.toString(), null, headers))
        val out = mutableListOf<Place>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lat = o.optString("lat").toDoubleOrNull() ?: continue
            val lon = o.optString("lon").toDoubleOrNull() ?: continue
            val name = o.optString("display_name", "Place").take(140)
            out.add(Place(name, lat, lon))
        }
        return out
    }

    fun route(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, foot: Boolean): RouteResult {
        val profile = if (foot) "routed-foot" else "routed-car"
        val url = String.format(
            Locale.US,
            "https://routing.openstreetmap.de/%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&steps=true",
            profile, fromLon, fromLat, toLon, toLat
        )
        val j = JSONObject(Net.call("GET", url, null, headers))
        if (j.optString("code") != "Ok") throw RuntimeException(j.optString("message", "No route found"))
        val r = j.getJSONArray("routes").getJSONObject(0)
        val coords = r.getJSONObject("geometry").getJSONArray("coordinates")
        val pts = mutableListOf<GeoPoint>()
        for (i in 0 until coords.length()) {
            val c = coords.optJSONArray(i) ?: continue
            pts.add(GeoPoint(c.optDouble(1), c.optDouble(0)))
        }
        val steps = mutableListOf<String>()
        val legs = r.optJSONArray("legs") ?: JSONArray()
        for (i in 0 until legs.length()) {
            val st = legs.optJSONObject(i)?.optJSONArray("steps") ?: continue
            for (k in 0 until st.length()) {
                val s = st.optJSONObject(k) ?: continue
                steps.add(stepText(s))
            }
        }
        return RouteResult(pts, r.optDouble("distance", 0.0), r.optDouble("duration", 0.0), steps, foot)
    }

    private fun stepText(s: JSONObject): String {
        val m = s.optJSONObject("maneuver") ?: JSONObject()
        val type = m.optString("type", "")
        val mod = m.optString("modifier", "")
        val name = s.optString("name", "")
        val dist = s.optDouble("distance", 0.0)
        val action = when (type) {
            "depart" -> "Start"
            "arrive" -> "Arrive at your destination"
            "turn" -> "Turn $mod"
            "roundabout", "rotary" -> "At the roundabout take exit ${m.optInt("exit", 1)}"
            "fork" -> "Keep $mod at the fork"
            "merge" -> "Merge $mod"
            "on ramp" -> "Take the ramp $mod"
            "off ramp" -> "Take the exit $mod"
            "end of road" -> "At the end of the road turn $mod"
            else -> if (mod.isNotBlank()) "Continue $mod" else "Continue"
        }.trim()
        val onto = if (name.isNotBlank() && type != "arrive") " onto $name" else ""
        return if (type == "arrive") action else "$action$onto · ${fmtDist(dist)}"
    }
}
