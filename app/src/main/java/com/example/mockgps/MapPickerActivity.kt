package com.example.mockgps

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.EditorInfo
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

class MapPickerActivity : AppCompatActivity() {

    private lateinit var etMapSearch: TextInputEditText
    private lateinit var btnMapSearch: MaterialButton
    private lateinit var webViewMap: WebView
    private lateinit var tvMapSelectedCoords: TextView
    private lateinit var etMapLocationName: TextInputEditText
    private lateinit var btnConfirmMapLocation: MaterialButton

    private val mainHandler = Handler(Looper.getMainLooper())
    private val searchExecutor = Executors.newSingleThreadExecutor()

    // Default center: Bourj Hammoud, Lebanon (33.8938, 35.5418)
    private var selectedLat: Double = 33.8938
    private var selectedLon: Double = 35.5418

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_picker)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        etMapSearch = findViewById(R.id.etMapSearch)
        btnMapSearch = findViewById(R.id.btnMapSearch)
        webViewMap = findViewById(R.id.webViewMap)
        tvMapSelectedCoords = findViewById(R.id.tvMapSelectedCoords)
        etMapLocationName = findViewById(R.id.etMapLocationName)
        btnConfirmMapLocation = findViewById(R.id.btnConfirmMapLocation)

        selectedLat = intent.getDoubleExtra(EXTRA_INIT_LAT, 33.8938)
        selectedLon = intent.getDoubleExtra(EXTRA_INIT_LON, 35.5418)
        updateCoordsLabel()

        webViewMap.settings.javaScriptEnabled = true
        webViewMap.settings.domStorageEnabled = true
        webViewMap.webViewClient = WebViewClient()
        webViewMap.webChromeClient = WebChromeClient()
        webViewMap.addJavascriptInterface(MapBridge(), "AndroidMap")
        webViewMap.loadDataWithBaseURL(
            "https://openstreetmap.org",
            buildLeafletHtml(selectedLat, selectedLon),
            "text/html",
            "UTF-8",
            null
        )

        btnMapSearch.setOnClickListener { performSearch() }
        etMapSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch()
                true
            } else {
                false
            }
        }

        btnConfirmMapLocation.setOnClickListener {
            val name = etMapLocationName.text?.toString()?.trim().orEmpty()
            val result = Intent().apply {
                putExtra(RESULT_NAME, name)
                putExtra(RESULT_LAT, selectedLat)
                putExtra(RESULT_LON, selectedLon)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        searchExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun updateCoordsLabel() {
        tvMapSelectedCoords.text = String.format(Locale.US, "%.6f, %.6f", selectedLat, selectedLon)
    }

    private fun performSearch() {
        val query = etMapSearch.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) return

        btnMapSearch.isEnabled = false
        searchExecutor.execute {
            var foundLat: Double? = null
            var foundLon: Double? = null
            var displayName: String? = null
            var conn: HttpURLConnection? = null
            try {
                val encoded = URLEncoder.encode(query, "UTF-8")
                val url = URL("https://nominatim.openstreetmap.org/search?format=json&limit=1&q=$encoded")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", "LocationPinAndroidApp/1.7")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONArray(body)
                if (arr.length() > 0) {
                    val obj = arr.getJSONObject(0)
                    foundLat = obj.optString("lat").toDoubleOrNull()
                    foundLon = obj.optString("lon").toDoubleOrNull()
                    displayName = obj.optString("name").ifBlank { query }
                }
            } catch (_: Exception) {
                // Handled on UI thread below.
            } finally {
                conn?.disconnect()
            }

            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                btnMapSearch.isEnabled = true
                if (foundLat != null && foundLon != null) {
                    selectedLat = foundLat
                    selectedLon = foundLon
                    updateCoordsLabel()
                    if (etMapLocationName.text.isNullOrBlank() && !displayName.isNullOrBlank()) {
                        etMapLocationName.setText(displayName)
                    }
                    webViewMap.evaluateJavascript("setPin($foundLat, $foundLon, 16);", null)
                } else {
                    Toast.makeText(
                        this,
                        "لم يتم العثور على المكان، يمكنك الضغط مباشرة على الخريطة",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    inner class MapBridge {
        @JavascriptInterface
        fun onPinMoved(lat: Double, lon: Double) {
            mainHandler.post {
                selectedLat = lat
                selectedLon = lon
                updateCoordsLabel()
            }
        }
    }

    private fun buildLeafletHtml(lat: Double, lon: Double): String {
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
              <link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />
              <script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
              <style>
                html, body, #map { margin: 0; padding: 0; width: 100%; height: 100%; }
              </style>
            </head>
            <body>
              <div id="map"></div>
              <script>
                var map = L.map('map').setView([$lat, $lon], 14);
                L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
                  maxZoom: 19,
                  attribution: '© OpenStreetMap'
                }).addTo(map);
                var marker = L.marker([$lat, $lon], { draggable: true }).addTo(map);
                function notify(latlng) {
                  if (window.AndroidMap) {
                    window.AndroidMap.onPinMoved(latlng.lat, latlng.lng);
                  }
                }
                marker.on('dragend', function(e) {
                  notify(marker.getLatLng());
                });
                map.on('click', function(e) {
                  marker.setLatLng(e.latlng);
                  notify(e.latlng);
                });
                function setPin(lat, lon, zoom) {
                  var ll = L.latLng(lat, lon);
                  marker.setLatLng(ll);
                  map.setView(ll, zoom || 15);
                  notify(ll);
                }
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    companion object {
        const val EXTRA_INIT_LAT = "extra_init_lat"
        const val EXTRA_INIT_LON = "extra_init_lon"
        const val RESULT_NAME = "result_name"
        const val RESULT_LAT = "result_lat"
        const val RESULT_LON = "result_lon"
    }
}
