package kr.ai.cw.music.data

import kr.ai.cw.music.shared.model.ServerKind
import kr.ai.cw.music.shared.model.Track
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON backup / restore (spec 9.2, phase 7).
 *
 * Export includes registered servers (name/address), usernames,
 * playback/quality settings, user EQ presets, theme/accent,
 * download/cache settings and the downloaded-track list. Passwords,
 * auth tokens, search history, audio files and cache files are
 * never exported; restored accounts need a fresh login unless the
 * same account is already registered on this device.
 *
 * Restore applies settings, registers only downloads whose file
 * actually exists here (missing ones are reported, never fetched
 * automatically), and is idempotent for the same backup.
 */
object Backup {

    const val FORMAT_VERSION: Int = 1

    data class ImportResult(
        val accountsAlreadyRegistered: Int,
        val accountsNeedingLogin: List<String>,
        val downloadsRegistered: Int,
        val downloadsMissing: List<String>,
    )

    fun export(
        accounts: List<SavedAccount>,
        settings: SettingsStore,
        downloads: List<DownloadedTrack>,
    ): String {
        val root = JSONObject()
        root.put("app", "cwMusic Player")
        root.put("formatVersion", FORMAT_VERSION)
        root.put("exportedAtMs", System.currentTimeMillis())

        val accountArray = JSONArray()
        accounts.forEach { account ->
            accountArray.put(
                JSONObject()
                    .put("serverName", account.server.name)
                    .put("baseUrl", account.server.baseUrl)
                    .put("kind", account.server.kind.name)
                    // Username only; password is never exported.
                    .put("username", account.credentials.username),
            )
        }
        root.put("accounts", accountArray)

        val audio = settings.audioSettings
        val eq = audio.eq.normalized()
        val bands = JSONArray()
        eq.bandGainsDb.forEach { bands.put(it.toDouble()) }
        val presets = JSONArray()
        settings.userEqPresets().forEach { preset ->
            val presetBands = JSONArray()
            preset.bandGainsDb.forEach { presetBands.put(it.toDouble()) }
            presets.put(
                JSONObject()
                    .put("name", preset.name)
                    .put("bands", presetBands)
                    .put("preamp", preset.preampDb.toDouble()),
            )
        }
        root.put(
            "settings",
            JSONObject()
                .put("themeMode", settings.themeMode.name)
                .put("accentPreset", settings.accentPreset.name)
                .put("customAccentArgb", settings.customAccentArgb)
                .put("streamQualityKbps", settings.wifiQualityKbps)
                .put("wifiQualityKbps", settings.wifiQualityKbps)
                .put("mobileQualityKbps", settings.mobileQualityKbps)
                .put("roamingPolicy", settings.roamingPolicy.name)
                .put(
                    "downloadNetworkPolicy",
                    settings.downloadNetworkPolicy.name,
                )
                .put("concurrentDownloads", settings.concurrentDownloads)
                .put("keepScreenOn", settings.keepScreenOn)
                .put("orientationLock", settings.orientationLock.name)
                .put("lyricsFontScale", settings.lyricsFontScale.toDouble())
                .put("lyricsSyncOffsetMs", settings.lyricsSyncOffsetMs)
                .put("startScreen", settings.startScreen.name)
                .put("doubleTapFavorite", settings.doubleTapFavorite)
                .put("previousAlways", settings.previousAlways)
                .put("offlineMode", settings.offlineMode)
                .put("downloadLocation", settings.downloadLocation.name)
                .put("cacheEnabled", settings.cacheEnabled)
                .put("cacheLimitGb", settings.cacheLimitGb)
                .put("coverLimitMb", settings.coverLimitMb)
                .put("coverRefreshDays", settings.coverRefreshDays)
                // Home configuration (spec 9.2) and the external
                // lyrics opt-in choice; no lyrics content itself.
                .put(
                    "homeSections",
                    serializeHomeSections(settings.homeSections),
                )
                .put(
                    "autoSelect",
                    settings.autoSelectEnabled,
                )
                .put(
                    "externalLyrics",
                    settings.externalLyricsChoice ?: JSONObject.NULL,
                )
                .put("replayGainMode", audio.replayGainMode.name)
                .put(
                    "eq",
                    JSONObject()
                        .put("enabled", eq.enabled)
                        .put("bands", bands)
                        .put("preamp", eq.preampDb.toDouble())
                        .put("presetName", eq.presetName),
                )
                .put("userEqPresets", presets),
        )

        val downloadArray = JSONArray()
        downloads.forEach { entry ->
            val track = entry.track
            downloadArray.put(
                JSONObject()
                    .put("serverKey", entry.serverKey)
                    .put("fileName", entry.fileName)
                    .put("sizeBytes", entry.sizeBytes)
                    .put("downloadedAtMs", entry.downloadedAtMs)
                    .put("mediaStoreUri", entry.mediaStoreUri ?: JSONObject.NULL)
                    .put("relativePath", entry.relativePath ?: JSONObject.NULL)
                    .put("serverName", entry.serverName)
                    .put("id", track.id)
                    .put("title", track.title)
                    .put("artist", track.artist ?: JSONObject.NULL)
                    .put("albumArtist", track.albumArtist ?: JSONObject.NULL)
                    .put("album", track.album ?: JSONObject.NULL)
                    .put("albumId", track.albumId ?: JSONObject.NULL)
                    .put("durationSeconds", track.durationSeconds ?: JSONObject.NULL)
                    .put("trackNumber", track.trackNumber ?: JSONObject.NULL)
                    .put("discNumber", track.discNumber ?: JSONObject.NULL)
                    .put("suffix", track.suffix ?: JSONObject.NULL)
                    .put("coverArtId", track.coverArtId ?: JSONObject.NULL)
                    .put("starred", track.starred),
            )
        }
        root.put("downloads", downloadArray)
        return root.toString(2)
    }

    /**
     * Applies a backup. Throws [IllegalArgumentException] with a
     * user-facing message when the file is not a cwMusic backup.
     * [existingAccountIds] are SavedAccount.id values already on
     * this device (their stored passwords are kept untouched).
     */
    fun import(
        text: String,
        existingAccountIds: Set<String>,
        settings: SettingsStore,
        downloadManager: DownloadManager,
    ): ImportResult {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("백업 파일을 읽지 못했습니다.")
        }
        if (root.optString("app") != "cwMusic Player" ||
            root.optInt("formatVersion", -1) != FORMAT_VERSION
        ) {
            throw IllegalArgumentException("cwMusic Player 백업 파일이 아닙니다.")
        }

        var alreadyRegistered = 0
        val needingLogin = mutableListOf<String>()
        val accountArray = root.optJSONArray("accounts") ?: JSONArray()
        for (i in 0 until accountArray.length()) {
            val obj = accountArray.optJSONObject(i) ?: continue
            val baseUrl = obj.optString("baseUrl")
            val username = obj.optString("username")
            if (baseUrl.isEmpty() || username.isEmpty()) continue
            // Same identity rule as SavedAccount.id.
            val id = baseUrl.trimEnd('/').lowercase() + "|" + username
            if (id in existingAccountIds) {
                alreadyRegistered++
            } else {
                val name = obj.optString("serverName").ifEmpty { baseUrl }
                val kind = try {
                    ServerKind.valueOf(obj.optString("kind"))
                } catch (e: IllegalArgumentException) {
                    ServerKind.GENERIC_NAVIDROME
                }
                val label = if (kind == ServerKind.CW_MUSIC) {
                    kr.ai.cw.music.shared.model.MusicServer.CW_MUSIC_NAME
                } else {
                    name
                }
                needingLogin += "$label · $username"
            }
        }

        root.optJSONObject("settings")?.let { obj ->
            applySettings(obj, settings)
        }

        val entries = mutableListOf<DownloadedTrack>()
        val downloadArray = root.optJSONArray("downloads") ?: JSONArray()
        for (i in 0 until downloadArray.length()) {
            val obj = downloadArray.optJSONObject(i) ?: continue
            fun optString(key: String): String? =
                if (obj.isNull(key)) null else obj.optString(key).ifEmpty { null }
            val serverKey = obj.optString("serverKey")
            val trackId = obj.optString("id")
            if (serverKey.isEmpty() || trackId.isEmpty()) continue
            entries += DownloadedTrack(
                serverKey = serverKey,
                fileName = obj.optString("fileName"),
                sizeBytes = obj.optLong("sizeBytes"),
                downloadedAtMs = obj.optLong("downloadedAtMs"),
                mediaStoreUri = optString("mediaStoreUri"),
                relativePath = optString("relativePath"),
                serverName = obj.optString("serverName"),
                track = Track(
                    id = trackId,
                    title = obj.optString("title"),
                    artist = optString("artist"),
                    albumArtist = optString("albumArtist"),
                    album = optString("album"),
                    albumId = optString("albumId"),
                    durationSeconds = if (obj.isNull("durationSeconds")) {
                        null
                    } else {
                        obj.optLong("durationSeconds")
                    },
                    trackNumber = if (obj.isNull("trackNumber")) {
                        null
                    } else {
                        obj.optInt("trackNumber")
                    },
                    discNumber = if (obj.isNull("discNumber")) {
                        null
                    } else {
                        obj.optInt("discNumber")
                    },
                    suffix = optString("suffix"),
                    coverArtId = optString("coverArtId"),
                    starred = obj.optBoolean("starred"),
                ),
            )
        }
        val missing = downloadManager.registerRestored(entries)

        return ImportResult(
            accountsAlreadyRegistered = alreadyRegistered,
            accountsNeedingLogin = needingLogin,
            downloadsRegistered = entries.size - missing.size,
            downloadsMissing = missing.map { it.track.title },
        )
    }

    private fun applySettings(obj: JSONObject, settings: SettingsStore) {
        try {
            settings.themeMode = ThemeMode.valueOf(obj.optString("themeMode"))
        } catch (e: IllegalArgumentException) {
            // Keep current value for unknown/missing entries.
        }
        try {
            settings.accentPreset =
                AccentPreset.valueOf(obj.optString("accentPreset"))
        } catch (e: IllegalArgumentException) {
            // Keep current value.
        }
        if (obj.has("customAccentArgb")) {
            settings.customAccentArgb = obj.optLong("customAccentArgb", -1L)
        }
        if (obj.has("wifiQualityKbps")) {
            settings.wifiQualityKbps = obj.optInt("wifiQualityKbps")
        } else if (obj.has("streamQualityKbps")) {
            settings.wifiQualityKbps = obj.optInt("streamQualityKbps")
        }
        if (obj.has("mobileQualityKbps")) {
            settings.mobileQualityKbps = obj.optInt("mobileQualityKbps")
        }
        try {
            settings.roamingPolicy =
                RoamingPolicy.valueOf(obj.optString("roamingPolicy"))
        } catch (e: IllegalArgumentException) {
            // Keep current value.
        }
        try {
            settings.downloadNetworkPolicy = DownloadNetworkPolicy
                .valueOf(obj.optString("downloadNetworkPolicy"))
        } catch (e: IllegalArgumentException) {
            // Keep current value.
        }
        if (obj.has("concurrentDownloads")) {
            settings.concurrentDownloads =
                obj.optInt("concurrentDownloads", 3)
        }
        if (obj.has("keepScreenOn")) {
            settings.keepScreenOn = obj.optBoolean("keepScreenOn")
        }
        try {
            settings.orientationLock =
                OrientationLock.valueOf(obj.optString("orientationLock"))
        } catch (e: IllegalArgumentException) {
            // Keep current value.
        }
        if (obj.has("lyricsFontScale")) {
            settings.lyricsFontScale =
                obj.optDouble("lyricsFontScale", 1.0).toFloat()
        }
        if (obj.has("lyricsSyncOffsetMs")) {
            settings.lyricsSyncOffsetMs =
                obj.optLong("lyricsSyncOffsetMs", 0L)
        }
        try {
            settings.startScreen =
                StartScreen.valueOf(obj.optString("startScreen"))
        } catch (e: IllegalArgumentException) {
            // Keep current value.
        }
        if (obj.has("doubleTapFavorite")) {
            settings.doubleTapFavorite =
                obj.optBoolean("doubleTapFavorite", true)
        }
        if (obj.has("previousAlways")) {
            settings.previousAlways = obj.optBoolean("previousAlways")
        }
        if (obj.has("offlineMode")) {
            settings.offlineMode = obj.optBoolean("offlineMode")
        }
        try {
            settings.downloadLocation =
                DownloadLocation.valueOf(obj.optString("downloadLocation"))
        } catch (e: IllegalArgumentException) {
            // Keep current value.
        }
        if (obj.has("cacheEnabled")) {
            settings.cacheEnabled = obj.optBoolean("cacheEnabled")
        }
        if (obj.has("cacheLimitGb")) {
            settings.cacheLimitGb = obj.optInt("cacheLimitGb")
        }
        // Older backups omit cover settings. Keep current values for unsupported options.
        (obj.opt("coverLimitMb") as? Int)?.let { limit ->
            if (limit in listOf(128, 256, 512, 1024, 2048, 4096)) settings.coverLimitMb = limit
        }
        (obj.opt("coverRefreshDays") as? Int)?.let { days ->
            if (days in listOf(0, 1, 7, 30)) settings.coverRefreshDays = days
        }
        if (obj.has("homeSections")) {
            settings.homeSections =
                parseHomeSections(obj.optString("homeSections"))
        }
        if (obj.has("autoSelect")) {
            settings.autoSelectEnabled = obj.optBoolean("autoSelect", true)
        }
        if (obj.has("externalLyrics") && !obj.isNull("externalLyrics")) {
            settings.externalLyricsChoice = obj.optBoolean("externalLyrics")
        }

        val current = settings.audioSettings
        var eq = current.eq
        obj.optJSONObject("eq")?.let { eqObj ->
            val bandsArray = eqObj.optJSONArray("bands") ?: JSONArray()
            eq = EqSettings(
                enabled = eqObj.optBoolean("enabled"),
                bandGainsDb = List(EQ_BAND_COUNT) { index ->
                    bandsArray.optDouble(index, 0.0).toFloat()
                },
                preampDb = eqObj.optDouble("preamp", 0.0).toFloat(),
                presetName = eqObj.optString("presetName")
                    .ifEmpty { EQ_PRESET_CUSTOM },
            ).normalized()
        }
        val mode = try {
            kr.ai.cw.music.shared.model.ReplayGainMode
                .valueOf(obj.optString("replayGainMode"))
        } catch (e: IllegalArgumentException) {
            current.replayGainMode
        }
        settings.audioSettings = AudioSettings(eq = eq, replayGainMode = mode)

        val presets = obj.optJSONArray("userEqPresets") ?: JSONArray()
        for (i in 0 until presets.length()) {
            val preset = presets.optJSONObject(i) ?: continue
            val name = preset.optString("name")
            if (name.isEmpty()) continue
            val bandsArray = preset.optJSONArray("bands") ?: JSONArray()
            settings.saveUserEqPreset(
                UserEqPreset(
                    name = name,
                    bandGainsDb = List(EQ_BAND_COUNT) { index ->
                        bandsArray.optDouble(index, 0.0).toFloat()
                            .coerceIn(-12f, 12f)
                    },
                    preampDb = preset.optDouble("preamp", 0.0).toFloat()
                        .coerceIn(-12f, 12f),
                ),
            )
        }
    }
}
