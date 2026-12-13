package kr.ai.cw.music.data

import android.content.Context
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Developer diagnostics (spec 9.6): an opt-in detailed log kept
 * for 7 days / 50MB (spec 9.11) and a user-requested ZIP report.
 * Passwords and auth tokens are redacted before anything is
 * written and never included in the report; nothing is sent
 * automatically.
 */
object DiagnosticsLog {
    private const val MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    private const val MAX_BYTES = 50L * 1024L * 1024L

    private fun logFile(context: Context): File =
        File(context.applicationContext.filesDir, "devlog/detailed.log")

    /** Appends one line when detailed recording is on. */
    fun record(context: Context, line: String) {
        val settings = SettingsStore(context)
        if (!settings.developerMode || !settings.detailedLogEnabled) return
        try {
            val file = logFile(context)
            file.parentFile?.mkdirs()
            prune(file)
            file.appendText(
                System.currentTimeMillis().toString() + " " +
                    redact(line) + "\n",
            )
        } catch (e: Exception) {
            // Logging must never break playback.
        }
    }

    fun read(context: Context): String = try {
        val file = logFile(context)
        if (file.isFile) redact(file.readText()) else ""
    } catch (e: Exception) {
        ""
    }

    fun clear(context: Context) {
        try {
            logFile(context).delete()
        } catch (e: Exception) {
            // Already gone.
        }
    }

    /** 7-day and 50MB caps, oldest lines first (spec 9.11). */
    private fun prune(file: File) {
        if (!file.isFile) return
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        var lines = file.readLines().filter { line ->
            val stamp = line.substringBefore(" ").toLongOrNull()
            stamp == null || stamp >= cutoff
        }
        var bytes = lines.sumOf { it.length + 1L }
        while (bytes > MAX_BYTES && lines.isNotEmpty()) {
            bytes -= lines.first().length + 1L
            lines = lines.drop(1)
        }
        file.writeText(
            if (lines.isEmpty()) "" else lines.joinToString("\n") + "\n",
        )
    }

    /** Strips credential-shaped values from any diagnostic text. */
    fun redact(text: String): String = text
        .replace(
            Regex("(?i)(password|passwd|token|authorization|jwt|api[_-]?key)" +
                "(\\s*[:=]\\s*)\\S+"),
            "$1$2<redacted>",
        )
        .replace(Regex("(?i)([?&](?:p|t|s|u|jwt)=)[^&\\s]+"), "$1<redacted>")
        .replace(Regex("(?i)Bearer\\s+\\S+"), "Bearer <redacted>")
}

/**
 * Builds the diagnostic ZIP (spec 9.6): app/OS/device versions,
 * non-secret settings summary, diagnostics text and the detailed
 * log. The caller saves it through the system file picker.
 */
fun buildDiagnosticsZip(
    context: Context,
    diagnostics: String,
    settingsSummary: String,
): ByteArray {
    val appContext = context.applicationContext
    val versionName = try {
        appContext.packageManager
            .getPackageInfo(appContext.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }
    val device = buildString {
        appendLine("app=cwMusic Player $versionName")
        appendLine("package=${appContext.packageName}")
        appendLine("android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("generatedMs=${System.currentTimeMillis()}")
    }
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        fun entry(name: String, text: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(DiagnosticsLog.redact(text).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        entry("device.txt", device)
        entry("diagnostics.txt", diagnostics)
        entry("settings.txt", settingsSummary)
        entry("detailed-log.txt", DiagnosticsLog.read(appContext))
    }
    return output.toByteArray()
}

/** Non-secret settings summary for the report (spec 9.6). */
fun settingsSummary(settings: SettingsStore): String = buildString {
    appendLine("offlineMode=${settings.offlineMode}")
    appendLine("theme=${settings.themeMode}")
    appendLine("accent=${settings.accentPreset}")
    appendLine("wifiQualityKbps=${settings.wifiQualityKbps}")
    appendLine("mobileQualityKbps=${settings.mobileQualityKbps}")
    appendLine("roaming=${settings.roamingPolicy}")
    appendLine("downloadLocation=${settings.downloadLocation}")
    appendLine("downloadNetwork=${settings.downloadNetworkPolicy}")
    appendLine("concurrentDownloads=${settings.concurrentDownloads}")
    appendLine("cacheEnabled=${settings.cacheEnabled}")
    appendLine("cacheLimitGb=${settings.cacheLimitGb}")
    appendLine("autoSelect=${settings.autoSelectEnabled}")
    appendLine("gapless=${settings.gaplessEnabled}")
    appendLine("endPolicy=${settings.endPolicy}")
    appendLine("language=${settings.appLanguage}")
    appendLine("developerMode=${settings.developerMode}")
    appendLine("detailedLog=${settings.detailedLogEnabled}")
}
