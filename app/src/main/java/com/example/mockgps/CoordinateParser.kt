package com.example.mockgps

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.Locale

data class ParsedLocationResult(
    val latitude: Double,
    val longitude: Double,
    val suggestedName: String? = null
)

object CoordinateParser {

    fun isValidLatLon(lat: Double, lon: Double): Boolean {
        return lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
    }

    fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                '٫' -> sb.append('.')
                '،', '؛' -> sb.append(',')
                '−', '–', '—' -> sb.append('-')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun extractFirstUrl(text: String): String? {
        return Regex("""https?://\S+""").find(text)?.value?.trimEnd(')', ']', '.', ',', ';', '"', '\'')
    }

    fun extractPlaceNameFromShareText(text: String): String? {
        val beforeUrl = text.substringBefore("http://").substringBefore("https://").trim()
        val firstLine = beforeUrl.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (firstLine.length in 2..80 && !firstLine.matches(Regex("""^[-+0-9.,°\s'"NSEWnsew]+$"""))) {
            return firstLine
        }
        return null
    }

    private fun stripBidiAndControl(text: String): String {
        return text.replace(Regex("""[\u200E\u200F\u202A-\u202E\u2066-\u2069\uFEFF]"""), "").trim()
    }

    fun shortenPlaceName(raw: String?): String? {
        val cleaned = stripBidiAndControl(raw.orEmpty())
            .substringBefore(" - Google Maps")
            .substringBefore(" - خرائط Google")
            .substringBefore(" ·")
            .substringBefore(",")
            .substringBefore("،")
            .trim()
        val lower = cleaned.lowercase(Locale.US)
        if (cleaned.length < 2 ||
            lower == "google maps" ||
            lower == "maps" ||
            cleaned.contains("خرائط Google") ||
            cleaned.contains("خرائط جوجل")
        ) {
            return null
        }
        return if (cleaned.length > 34) cleaned.take(34).trim() else cleaned
    }

    fun extractPlaceNameFromHtml(html: String): String? {
        val patterns = listOf(
            Regex("""property=["']og:title["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""content=["']([^"']+)["']\s+property=["']og:title["']""", RegexOption.IGNORE_CASE),
            Regex("""itemprop=["']name["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""content=["']([^"']+)["']\s+itemprop=["']name["']""", RegexOption.IGNORE_CASE),
            Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val raw = p.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                .replace("&amp;", "&")
                .replace("&#39;", "'")
                .replace("&quot;", "\"")
            val shortName = shortenPlaceName(raw)
            if (shortName != null) return shortName
        }
        return null
    }

    fun extractPlaceNameFromUrl(url: String): String? {
        val patterns = listOf(
            Regex("""/maps/place/([^/@?]+)"""),
            Regex("""[?&]q=([^&]+)""")
        )
        for (p in patterns) {
            val m = p.find(url) ?: continue
            val decoded = try {
                URLDecoder.decode(m.groupValues[1].replace('+', ' '), "UTF-8").trim()
            } catch (_: Exception) {
                ""
            }
            if (!decoded.matches(Regex("""^-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?$"""))) {
                val shortName = shortenPlaceName(decoded)
                if (shortName != null) return shortName
            }
        }
        return null
    }

    fun parseCoordinatesFromUrlOrHtml(text: String): Pair<Double, Double>? {
        val decoded = try {
            URLDecoder.decode(text, "UTF-8")
        } catch (_: Exception) {
            text
        }
        val candidates = listOf(text, decoded)
        val patterns = listOf(
            // Google Maps exact pin !3dLAT!4dLON (most accurate!)
            Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)"""),
            // Google Maps viewport @LAT,LON
            Regex("""@(-?\d+\.\d+)\s*,\s*(-?\d+\.\d+)"""),
            // Query parameters (Google Maps, Apple Maps, Waze, Bing)
            Regex("""[?&](?:q|ll|center|destination|sll|daddr|saddr|cp)=(-?\d+\.\d+)\s*[,~]\s*(-?\d+\.\d+)"""),
            // Google Maps /search/LAT,LON
            Regex("""/search/(-?\d+\.\d+)\s*,\s*\+?(-?\d+\.\d+)"""),
            // OpenStreetMap #map=zoom/LAT/LON
            Regex("""#map=\d+/(-?\d+\.\d+)/(-?\d+\.\d+)"""),
            // Google Maps internal place entity JSON (NOT IP-based viewport!)
            Regex("""\[null,null,(-?\d+\.\d+),(-?\d+\.\d+)\]"""),
            Regex("""\\"latitude\\"\s*:\s*(-?\d+\.\d+)\s*,\s*\\"longitude\\"\s*:\s*(-?\d+\.\d+)"""),
            Regex(""""latitude"\s*:\s*(-?\d+\.\d+)\s*,\s*"longitude"\s*:\s*(-?\d+\.\d+)"""),
            Regex("""geo:(-?\d+\.\d+)\s*,\s*(-?\d+\.\d+)""")
        )
        for (candidate in candidates) {
            for (pattern in patterns) {
                val m = pattern.find(candidate) ?: continue
                val lat = m.groupValues[1].toDoubleOrNull() ?: continue
                val lon = m.groupValues[2].toDoubleOrNull() ?: continue
                if (isValidLatLon(lat, lon)) return lat to lon
            }
        }
        return null
    }

    /**
     * Parses ONLY exact place pin coordinates from an HTML page (never IP-based viewport defaults).
     */
    fun parseExactPinFromHtml(html: String): Pair<Double, Double>? {
        val exactPinPatterns = listOf(
            Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)"""),
            Regex("""markers=[^"'&]*?(?:%7C|\|)?(-?\d+\.\d+)(?:%2C|,)(-?\d+\.\d+)""", RegexOption.IGNORE_CASE),
            Regex("""\[null,null,(-?\d+\.\d+),(-?\d+\.\d+)\]"""),
            Regex("""\\"latitude\\"\s*:\s*(-?\d+\.\d+)\s*,\s*\\"longitude\\"\s*:\s*(-?\d+\.\d+)"""),
            Regex(""""latitude"\s*:\s*(-?\d+\.\d+)\s*,\s*"longitude"\s*:\s*(-?\d+\.\d+)""")
        )
        for (pattern in exactPinPatterns) {
            val m = pattern.find(html) ?: continue
            val lat = m.groupValues[1].toDoubleOrNull() ?: continue
            val lon = m.groupValues[2].toDoubleOrNull() ?: continue
            if (isValidLatLon(lat, lon)) return lat to lon
        }
        return null
    }

    fun parsePlainCoordinates(rawInput: String): Pair<Double, Double>? {
        val normalized = normalizeDigits(rawInput).trim()
        if (normalized.isEmpty()) return null

        parseCoordinatesFromUrlOrHtml(normalized)?.let { return it }

        // DMS format: e.g. 33°53'37.7"N 35°32'30.5"E
        val dmsRegex = Regex(
            """(\d{1,3})[°\s]+(\d{1,2})['′\s]+(\d{1,2}(?:\.\d+)?)["″\s]*([NnSsEeWw])"""
        )
        val dmsMatches = dmsRegex.findAll(normalized).toList()
        if (dmsMatches.size >= 2) {
            fun toDecimal(m: MatchResult): Double {
                val deg = m.groupValues[1].toDouble()
                val min = m.groupValues[2].toDouble()
                val sec = m.groupValues[3].toDouble()
                val dir = m.groupValues[4].uppercase(Locale.US)
                val value = deg + min / 60.0 + sec / 3600.0
                return if (dir == "S" || dir == "W") -value else value
            }
            val lat = toDecimal(dmsMatches[0])
            val lon = toDecimal(dmsMatches[1])
            if (isValidLatLon(lat, lon)) return lat to lon
        }

        // Plain decimal numbers with optional N/S/E/W
        val numberWithDirRegex = Regex("""(-?\d+(?:\.\d+)?)\s*°?\s*([NnSsEeWw])?""")
        val numMatches = numberWithDirRegex.findAll(normalized).toList()
        if (numMatches.size >= 2) {
            fun parseVal(m: MatchResult): Double? {
                val base = m.groupValues[1].toDoubleOrNull() ?: return null
                val dir = m.groupValues[2].uppercase(Locale.US)
                return when (dir) {
                    "S", "W" -> -kotlin.math.abs(base)
                    "N", "E" -> kotlin.math.abs(base)
                    else -> base
                }
            }
            val lat = parseVal(numMatches[0])
            val lon = parseVal(numMatches[1])
            if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
        }

        return null
    }

    /**
     * Resolves any international short map URL (maps.app.goo.gl, goo.gl/maps, waze, apple maps, etc.)
     * across up to 10 HTTP/HTML redirect hops, bypassing Google EU/international consent walls.
     */
    fun resolveShortUrlNetwork(initialUrl: String): Pair<ParsedLocationResult?, String?> {
        var currentUrl = initialUrl
        var discoveredName: String? = extractPlaceNameFromUrl(initialUrl)

        for (hop in 0 until 10) {
            discoveredName = discoveredName ?: extractPlaceNameFromUrl(currentUrl)
            parseCoordinatesFromUrlOrHtml(currentUrl)?.let { (lat, lon) ->
                return ParsedLocationResult(lat, lon, discoveredName) to discoveredName
            }

            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 10000
                    readTimeout = 10000
                    requestMethod = "GET"
                    // Use Desktop Chrome UA so maps.app.goo.gl redirects to full Google Maps URL/HTML
                    // instead of an Android app-deeplink shell.
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                    )
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
                    setRequestProperty("Cookie", "CONSENT=YES+cb.20210720-07-p0.en+FX+410; SOCS=CAI")
                }

                val code = conn.responseCode
                if (code in 300..399) {
                    val locationHeader = conn.getHeaderField("Location") ?: break
                    val nextUrl = URL(URL(currentUrl), locationHeader).toString()
                    val continueMatch = Regex("""[?&]continue=([^&]+)""").find(nextUrl)
                    currentUrl = if (continueMatch != null) {
                        try {
                            URLDecoder.decode(continueMatch.groupValues[1], "UTF-8")
                        } catch (_: Exception) {
                            nextUrl
                        }
                    } else {
                        nextUrl
                    }
                    discoveredName = discoveredName ?: extractPlaceNameFromUrl(currentUrl)
                    parseCoordinatesFromUrlOrHtml(currentUrl)?.let { (lat, lon) ->
                        return ParsedLocationResult(lat, lon, discoveredName) to discoveredName
                    }
                    continue
                }

                val sb = StringBuilder()
                conn.inputStream.bufferedReader().use { reader ->
                    val chunk = CharArray(8192)
                    var total = 0
                    while (total < 450_000) {
                        val n = reader.read(chunk)
                        if (n <= 0) break
                        sb.append(chunk, 0, n)
                        total += n
                    }
                }
                val body = sb.toString()

                // Check <meta http-equiv="refresh" content="0;url=...">
                val metaRefresh = Regex(
                    """content=["']\d+;\s*url=([^"']+)["']""",
                    RegexOption.IGNORE_CASE
                ).find(body)
                if (metaRefresh != null) {
                    currentUrl = metaRefresh.groupValues[1].replace("&amp;", "&")
                    discoveredName = discoveredName ?: extractPlaceNameFromUrl(currentUrl)
                    continue
                }

                // Extract place name from HTML metadata (<meta property="og:title">, <meta itemprop="name">, <title>)
                if (discoveredName.isNullOrBlank()) {
                    discoveredName = extractPlaceNameFromHtml(body)
                }

                // Only trust exact place pin coordinates from HTML (NEVER IP viewport!)
                parseExactPinFromHtml(body)?.let { (lat, lon) ->
                    return ParsedLocationResult(lat, lon, discoveredName) to discoveredName
                }

                // Follow embedded Google Maps URL if short-link returned an HTML landing page.
                val embeddedMapsUrl = Regex("""https://(?:www\.)?google\.[^"'\s<>]+/maps/[^"'\s<>]+""")
                    .find(body)?.value?.replace("&amp;", "&")
                if (embeddedMapsUrl != null && embeddedMapsUrl != currentUrl) {
                    currentUrl = embeddedMapsUrl
                    discoveredName = discoveredName ?: extractPlaceNameFromUrl(currentUrl)
                    continue
                }
                break
            } catch (_: Exception) {
                break
            } finally {
                conn?.disconnect()
            }
        }

        val finalCoords = parseCoordinatesFromUrlOrHtml(currentUrl)
        return if (finalCoords != null) {
            ParsedLocationResult(finalCoords.first, finalCoords.second, discoveredName) to discoveredName
        } else {
            null to discoveredName
        }
    }

    fun compareVersions(remoteTag: String, localVersion: String): Int {
        val remoteParts = remoteTag.removePrefix("v").removePrefix("V").split(".")
            .map { it.toIntOrNull() ?: 0 }
        val localParts = localVersion.removePrefix("v").removePrefix("V").split(".")
            .map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }
}
