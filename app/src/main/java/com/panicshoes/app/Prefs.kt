package com.panicshoes.app

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("panic", Context.MODE_PRIVATE)

    fun number(c: Context): String = sp(c).getString("number", "") ?: ""
    fun setNumber(c: Context, n: String) = sp(c).edit().putString("number", n).apply()

    fun state(c: Context): String = sp(c).getString("state", "Not started") ?: "Not started"
    fun setState(c: Context, s: String) = sp(c).edit().putString("state", s).apply()

    fun saveLocation(c: Context, lat: Double, lon: Double, src: String) {
        sp(c).edit()
            .putString("lat", lat.toString())
            .putString("lon", lon.toString())
            .putString("src", src)
            .putLong("time", System.currentTimeMillis())
            .apply()
    }

    fun lastLatLon(c: Context): Pair<Double, Double>? {
        val s = sp(c)
        val la = s.getString("lat", null)?.toDoubleOrNull()
        val lo = s.getString("lon", null)?.toDoubleOrNull()
        return if (la != null && lo != null) Pair(la, lo) else null
    }

    fun lastLocationText(c: Context): String {
        val ll = lastLatLon(c) ?: return "No location received yet"
        val s = sp(c)
        val t = SimpleDateFormat("dd MMM, HH:mm:ss", Locale.getDefault()).format(Date(s.getLong("time", 0)))
        return String.format(
            Locale.US,
            "%.6f, %.6f\nSource: %s\nUpdated: %s\n(tap to open in Google Maps)",
            ll.first, ll.second, s.getString("src", "?"), t
        )
    }
}
