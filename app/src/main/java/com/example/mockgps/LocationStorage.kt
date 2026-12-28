package com.example.mockgps

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

data class SavedLocation(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val timestamp: Long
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
                result.add(
                    SavedLocation(
                        id = id,
                        name = name,
                        latitude = lat,
                        longitude = lon,
                        timestamp = timestamp
                    )
                )
            }
        } catch (_: JSONException) {
            return emptyList()
        }
        return result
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
            timestamp = now
        )
        list.add(0, created)
        persistLocations(list)
        return created
    }

    fun deleteLocation(id: String) {
        val updated = getSavedLocations().filterNot { it.id == id }
        persistLocations(updated)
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

    private fun persistLocations(locations: List<SavedLocation>) {
        val array = JSONArray()
        for (item in locations) {
            val obj = JSONObject().apply {
                put(FIELD_ID, item.id)
                put(FIELD_NAME, item.name)
                put(FIELD_LATITUDE, item.latitude)
                put(FIELD_LONGITUDE, item.longitude)
                put(FIELD_TIMESTAMP, item.timestamp)
            }
            array.put(obj)
        }
        prefs.edit().putString(KEY_SAVED_LOCATIONS, array.toString()).apply()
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

        private const val FIELD_ID = "id"
        private const val FIELD_NAME = "name"
        private const val FIELD_LATITUDE = "latitude"
        private const val FIELD_LONGITUDE = "longitude"
        private const val FIELD_TIMESTAMP = "timestamp"

        const val DEFAULT_LOCATION_NAME = "برج حمود"
    }
}
