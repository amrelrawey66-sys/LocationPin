package com.example.mockgps

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

data class SavedLocation(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val timestamp: Long,
    val isFavorite: Boolean = false
)

data class ActiveMockState(
    val isActive: Boolean,
    val locationId: String,
    val name: String,
    val latitude: Double,
    val longitude: Double
)

class LocationStorage(context: Context) {

    val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSavedLocations(): List<SavedLocation> {
        val raw = prefs.getString(KEY_SAVED_LOCATIONS, null) ?: return emptyList()
        val result = mutableListOf<SavedLocation>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString(FIELD_ID, "")
                val name = obj.optString(FIELD_NAME, "")
                if (id.isBlank() || name.isBlank()) continue
                val lat = obj.optDouble(FIELD_LATITUDE, Double.NaN)
                val lon = obj.optDouble(FIELD_LONGITUDE, Double.NaN)
                if (lat.isNaN() || lon.isNaN()) continue
                val timestamp = obj.optLong(FIELD_TIMESTAMP, System.currentTimeMillis())
                val isFavorite = obj.optBoolean(FIELD_FAVORITE, false)
                result.add(
                    SavedLocation(
                        id = id,
                        name = name,
                        latitude = lat,
                        longitude = lon,
                        timestamp = timestamp,
                        isFavorite = isFavorite
                    )
                )
            }
        } catch (_: JSONException) {
            return emptyList()
        }
        return result.sortedWith(
            compareByDescending<SavedLocation> { it.isFavorite }
                .thenByDescending { it.timestamp }
        )
    }

    fun findLocationById(id: String): SavedLocation? {
        return getSavedLocations().firstOrNull { it.id == id }
    }

    fun saveOrUpdateLocation(name: String, latitude: Double, longitude: Double): SavedLocation {
        val now = System.currentTimeMillis()
        val list = getSavedLocations().toMutableList()
        val existingNames = list.map { it.name.lowercase() }.toSet()

        val requestedName = name.trim()
        val finalName = when {
            requestedName.isEmpty() -> {
                if (!existingNames.contains(DEFAULT_LOCATION_NAME.lowercase())) {
                    DEFAULT_LOCATION_NAME
                } else {
                    var idx = list.size + 1
                    while (existingNames.contains("موقع $idx")) {
                        idx++
                    }
                    "موقع $idx"
                }
            }
            !existingNames.contains(requestedName.lowercase()) -> requestedName
            else -> {
                var suffix = 2
                while (existingNames.contains("$requestedName ($suffix)".lowercase())) {
                    suffix++
                }
                "$requestedName ($suffix)"
            }
        }

        val created = SavedLocation(
            id = UUID.randomUUID().toString(),
            name = finalName,
            latitude = latitude,
            longitude = longitude,
            timestamp = now,
            isFavorite = false
        )
        list.add(0, created)
        persistLocations(list)
        return created
    }

    fun updateExistingLocation(id: String, newName: String, newLat: Double, newLon: Double): SavedLocation? {
        val list = getSavedLocations().toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val old = list[idx]
        val updated = old.copy(
            name = newName.trim().ifBlank { old.name },
            latitude = newLat,
            longitude = newLon,
            timestamp = System.currentTimeMillis()
        )
        list[idx] = updated
        persistLocations(list)
        return updated
    }

    fun toggleFavorite(id: String): Boolean {
        val list = getSavedLocations().toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val newFav = !list[idx].isFavorite
        list[idx] = list[idx].copy(isFavorite = newFav)
        persistLocations(list)
        return newFav
    }

    fun deleteLocation(id: String) {
        val updated = getSavedLocations().filterNot { it.id == id }
        persistLocations(updated)
    }

    fun exportLocationsJson(): String {
        return serializeLocations(getSavedLocations())
    }

    fun importLocationsJson(json: String): Int {
        val existing = getSavedLocations().toMutableList()
        val existingIds = existing.map { it.id }.toMutableSet()
        var importedCount = 0
        val array = JSONArray(json)
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.optString(FIELD_NAME, "").trim()
            val lat = obj.optDouble(FIELD_LATITUDE, Double.NaN)
            val lon = obj.optDouble(FIELD_LONGITUDE, Double.NaN)
            if (name.isEmpty() || lat.isNaN() || lon.isNaN()) continue
            var id = obj.optString(FIELD_ID, "")
            if (id.isBlank() || existingIds.contains(id)) {
                id = UUID.randomUUID().toString()
            }
            existingIds.add(id)
            existing.add(
                SavedLocation(
                    id = id,
                    name = name,
                    latitude = lat,
                    longitude = lon,
                    timestamp = obj.optLong(FIELD_TIMESTAMP, System.currentTimeMillis()),
                    isFavorite = obj.optBoolean(FIELD_FAVORITE, false)
                )
            )
            importedCount++
        }
        if (importedCount > 0) {
            persistLocations(existing)
        }
        return importedCount
    }

    fun isMockActive(): Boolean {
        return prefs.getBoolean(KEY_IS_MOCK_ACTIVE, false)
    }

    fun setActiveMock(locationId: String, name: String, latitude: Double, longitude: Double) {
        prefs.edit()
            .putBoolean(KEY_IS_MOCK_ACTIVE, true)
            .putString(KEY_ACTIVE_LOCATION_ID, locationId)
            .putString(KEY_ACTIVE_NAME, name)
            .putLong(KEY_ACTIVE_LAT, java.lang.Double.doubleToRawLongBits(latitude))
            .putLong(KEY_ACTIVE_LON, java.lang.Double.doubleToRawLongBits(longitude))
            // Also remember last used location for Quick Settings Tile & Auto-Start on Boot.
            .putString(KEY_LAST_LOCATION_ID, locationId)
            .putString(KEY_LAST_NAME, name)
            .putLong(KEY_LAST_LAT, java.lang.Double.doubleToRawLongBits(latitude))
            .putLong(KEY_LAST_LON, java.lang.Double.doubleToRawLongBits(longitude))
            .apply()
    }

    fun setMockDiagnostic(status: String) {
        prefs.edit().putString(KEY_MOCK_DIAGNOSTIC, status).apply()
    }

    fun getMockDiagnostic(): String {
        return prefs.getString(KEY_MOCK_DIAGNOSTIC, "") ?: ""
    }

    fun clearActiveMock() {
        prefs.edit()
            .putBoolean(KEY_IS_MOCK_ACTIVE, false)
            .remove(KEY_ACTIVE_LOCATION_ID)
            .remove(KEY_ACTIVE_NAME)
            .remove(KEY_ACTIVE_LAT)
            .remove(KEY_ACTIVE_LON)
            .remove(KEY_MOCK_DIAGNOSTIC)
            .apply()
    }

    fun getActiveMockState(): ActiveMockState {
        val active = prefs.getBoolean(KEY_IS_MOCK_ACTIVE, false)
        val id = prefs.getString(KEY_ACTIVE_LOCATION_ID, "") ?: ""
        val name = prefs.getString(KEY_ACTIVE_NAME, "") ?: ""
        val latBits = prefs.getLong(KEY_ACTIVE_LAT, java.lang.Double.doubleToRawLongBits(0.0))
        val lonBits = prefs.getLong(KEY_ACTIVE_LON, java.lang.Double.doubleToRawLongBits(0.0))
        return ActiveMockState(
            isActive = active,
            locationId = id,
            name = name,
            latitude = java.lang.Double.longBitsToDouble(latBits),
            longitude = java.lang.Double.longBitsToDouble(lonBits)
        )
    }

    fun getLastUsedLocation(): SavedLocation? {
        val lastName = prefs.getString(KEY_LAST_NAME, null)
        if (!lastName.isNullOrBlank()) {
            val id = prefs.getString(KEY_LAST_LOCATION_ID, "") ?: ""
            val lat = java.lang.Double.longBitsToDouble(
                prefs.getLong(KEY_LAST_LAT, java.lang.Double.doubleToRawLongBits(0.0))
            )
            val lon = java.lang.Double.longBitsToDouble(
                prefs.getLong(KEY_LAST_LON, java.lang.Double.doubleToRawLongBits(0.0))
            )
            return SavedLocation(id = id, name = lastName, latitude = lat, longitude = lon, timestamp = 0L)
        }
        return getSavedLocations().firstOrNull()
    }

    fun isNaturalDriftEnabled(): Boolean = prefs.getBoolean(KEY_NATURAL_DRIFT, true)

    fun setNaturalDriftEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NATURAL_DRIFT, enabled).apply()
    }

    fun isAutoStartOnBootEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_START_BOOT, false)

    fun setAutoStartOnBootEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_START_BOOT, enabled).apply()
    }

    fun getThemeMode(): Int = prefs.getInt(KEY_THEME_MODE, THEME_SYSTEM)

    fun setThemeMode(mode: Int) {
        prefs.edit().putInt(KEY_THEME_MODE, mode).apply()
        applySavedTheme()
    }

    fun applySavedTheme() {
        val delegateMode = when (getThemeMode()) {
            THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            THEME_DARK, THEME_DARK_GLASS -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(delegateMode)
    }

    fun isDarkGlassMode(): Boolean = getThemeMode() == THEME_DARK_GLASS

    /**
     * Transparency percentage (15..90): higher = more transparent glass cards.
     */
    fun getGlassTransparency(): Int = prefs.getInt(KEY_GLASS_TRANSPARENCY, 55).coerceIn(15, 90)

    fun setGlassTransparency(percent: Int) {
        prefs.edit().putInt(KEY_GLASS_TRANSPARENCY, percent.coerceIn(15, 90)).apply()
    }

    fun getAppLanguage(): String = prefs.getString(KEY_APP_LANGUAGE, LANG_AR) ?: LANG_AR

    fun setAppLanguage(lang: String) {
        prefs.edit().putString(KEY_APP_LANGUAGE, lang).apply()
        applySavedLanguage()
    }

    fun applySavedLanguage() {
        val tag = getAppLanguage()
        val desired = LocaleListCompat.forLanguageTags(tag)
        if (AppCompatDelegate.getApplicationLocales() != desired) {
            AppCompatDelegate.setApplicationLocales(desired)
        }
    }

    fun getUpdateIntervalMs(): Long = prefs.getLong(KEY_UPDATE_INTERVAL_MS, 500L)

    fun setUpdateIntervalMs(intervalMs: Long) {
        prefs.edit().putLong(KEY_UPDATE_INTERVAL_MS, intervalMs).apply()
    }

    fun getAccentTheme(): Int = prefs.getInt(KEY_ACCENT_THEME, ACCENT_BLUE)

    fun setAccentTheme(accent: Int) {
        prefs.edit().putInt(KEY_ACCENT_THEME, accent).apply()
    }

    fun applyAccentTheme(activity: Activity, noActionBar: Boolean = false) {
        val themeRes = when (getAccentTheme()) {
            ACCENT_EMERALD -> if (noActionBar) R.style.Theme_LocationPin_Emerald_NoActionBar else R.style.Theme_LocationPin_Emerald
            ACCENT_PURPLE -> if (noActionBar) R.style.Theme_LocationPin_Purple_NoActionBar else R.style.Theme_LocationPin_Purple
            ACCENT_AMBER -> if (noActionBar) R.style.Theme_LocationPin_Amber_NoActionBar else R.style.Theme_LocationPin_Amber
            else -> if (noActionBar) R.style.Theme_LocationPin_NoActionBar else R.style.Theme_LocationPin
        }
        activity.setTheme(themeRes)
    }

    private fun serializeLocations(locations: List<SavedLocation>): String {
        val array = JSONArray()
        for (item in locations) {
            val obj = JSONObject().apply {
                put(FIELD_ID, item.id)
                put(FIELD_NAME, item.name)
                put(FIELD_LATITUDE, item.latitude)
                put(FIELD_LONGITUDE, item.longitude)
                put(FIELD_TIMESTAMP, item.timestamp)
                put(FIELD_FAVORITE, item.isFavorite)
            }
            array.put(obj)
        }
        return array.toString(2)
    }

    private fun persistLocations(locations: List<SavedLocation>) {
        prefs.edit().putString(KEY_SAVED_LOCATIONS, serializeLocations(locations)).apply()
    }

    companion object {
        private const val PREFS_NAME = "location_pin_prefs"
        private const val KEY_SAVED_LOCATIONS = "saved_locations"

        const val KEY_IS_MOCK_ACTIVE = "is_mock_active"
        const val KEY_ACTIVE_LOCATION_ID = "active_location_id"
        const val KEY_ACTIVE_NAME = "active_name"
        const val KEY_ACTIVE_LAT = "active_lat"
        const val KEY_ACTIVE_LON = "active_lon"
        const val KEY_MOCK_DIAGNOSTIC = "mock_diagnostic"

        private const val KEY_LAST_LOCATION_ID = "last_location_id"
        private const val KEY_LAST_NAME = "last_name"
        private const val KEY_LAST_LAT = "last_lat"
        private const val KEY_LAST_LON = "last_lon"

        private const val KEY_NATURAL_DRIFT = "natural_drift_enabled"
        private const val KEY_AUTO_START_BOOT = "auto_start_boot_enabled"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_UPDATE_INTERVAL_MS = "update_interval_ms"
        private const val KEY_ACCENT_THEME = "accent_theme"
        private const val KEY_GLASS_TRANSPARENCY = "glass_transparency"
        private const val KEY_APP_LANGUAGE = "app_language"

        const val LANG_AR = "ar"
        const val LANG_EN = "en"

        const val THEME_SYSTEM = 0
        const val THEME_LIGHT = 1
        const val THEME_DARK = 2
        const val THEME_DARK_GLASS = 3

        const val ACCENT_BLUE = 0
        const val ACCENT_EMERALD = 1
        const val ACCENT_PURPLE = 2
        const val ACCENT_AMBER = 3

        private const val FIELD_ID = "id"
        private const val FIELD_NAME = "name"
        private const val FIELD_LATITUDE = "latitude"
        private const val FIELD_LONGITUDE = "longitude"
        private const val FIELD_TIMESTAMP = "timestamp"
        private const val FIELD_FAVORITE = "is_favorite"

        const val DEFAULT_LOCATION_NAME = "برج حمود"
    }
}
